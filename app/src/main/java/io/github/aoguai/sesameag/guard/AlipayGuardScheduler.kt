package io.github.aoguai.sesameag.guard

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import io.github.aoguai.sesameag.util.Log
import io.github.aoguai.sesameag.util.PermissionUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 进程守护的后台调度。
 *
 * 使用系统闹钟单向续排：每次触发完成一次失活探测（以及到期的定时重启）后重新排下一次，
 * 因此模块进程被回收或设备重启后仍可由 [AlipayGuardReceiver] 与开机广播恢复。
 */
object AlipayGuardScheduler {
    private const val TAG = "AlipayGuardScheduler"

    const val ACTION_CHECK = "io.github.aoguai.sesameag.action.ALIPAY_GUARD_CHECK"

    private const val REQUEST_CODE = 0x47535447

    private fun alarmIntent(context: Context): PendingIntent {
        val intent = Intent(context, AlipayGuardReceiver::class.java).apply {
            action = ACTION_CHECK
            data = Uri.Builder().scheme("sesameag").authority("alipay-guard").appendPath("check").build()
        }
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun alarmManager(context: Context): AlarmManager? =
        context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

    /** 设置变更后同步：把当前模型值落盘并重排下一次检查。 */
    @JvmStatic
    fun applySettings(context: Context) {
        applyConfig(context, AlipayGuardSettings.resolve(context))
    }

    /**
     * 直接按给定配置落盘并重排调度。
     *
     * 账号设置页保存时会以「页面上的草稿值」为准调用本方法，避免依赖模型反序列化链路导致
     * 开关改了却不生效、prefs 里也没有记录。
     */
    @JvmStatic
    fun applyConfig(context: Context, config: AlipayGuardConfig) {
        AlipayGuardSettings.persist(context, config)
        resetFailStreakIfDisabled(context, config)
        // 守护开启时同步拉起常驻前台服务：MIUI / HyperOS 会冻结普通后台进程，
        // 只靠闹钟唤醒不可靠，必须先把进程抬到前台优先级。
        GuardKeepAliveService.syncWithConfig(context, config.enabled)
        if (config.enabled) {
            // 首次开启定时重启时建立计时基线，避免配置保存后立刻触发一次重启
            if (config.periodicRestart && AlipayProcessGuard.lastRestartAt(context) == 0L) {
                AlipayProcessGuard.markBaseline(context)
            }
            scheduleNext(context, config)
        } else {
            cancel(context)
        }
        Log.keepalive(
            TAG,
            "守护配置已保存：开关=${config.enabled} 自动重启=${config.autoRestart} " +
                "先结束=${config.forceStopBeforeRestart} 间隔=${config.checkIntervalSec}s " +
                "定时重启=${config.periodicRestart}/${config.periodicRestartMinutes}min " +
                "条件=${describeConditions(config)}"
        )
    }

    private fun describeConditions(config: AlipayGuardConfig): String {
        if (!config.hasConditions) return "无"
        val list = mutableListOf<String>()
        if (config.requireScreenOff) list.add("熄屏")
        return list.joinToString("+")
    }

    private fun resetFailStreakIfDisabled(context: Context, config: AlipayGuardConfig) {
        if (!config.enabled) {
            AlipayProcessGuard.resetFailStreak(context)
        }
    }

    /** 进程启动或开机后恢复调度，只依赖已持久化的生效值。 */
    @JvmStatic
    fun ensureScheduled(context: Context) {
        val config = AlipayGuardSettings.persisted(context)
        GuardKeepAliveService.syncWithConfig(context, config.enabled)
        if (config.enabled) scheduleNext(context, config) else cancel(context)
    }

    @JvmStatic
    fun cancel(context: Context) {
        runCatching { alarmManager(context)?.cancel(alarmIntent(context)) }
            .onFailure { Log.printStackTrace(TAG, "取消进程守护闹钟失败", it) }
    }

    @JvmStatic
    fun scheduleNext(context: Context, config: AlipayGuardConfig) {
        val manager = alarmManager(context) ?: return
        val triggerAt = System.currentTimeMillis() + config.checkIntervalMs
        val token = alarmIntent(context)
        try {
            if (PermissionUtil.checkAlarmPermissions(context)) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, token)
            } else {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, token)
            }
            Log.keepalive(TAG, "已排定下一次失活检查：${config.checkIntervalSec} 秒后")
        } catch (t: Throwable) {
            Log.printStackTrace(TAG, "排定失活检查失败", t)
        }
    }

    /** 单次检查：失活则重启；到达定时重启周期则主动重启；结束后续排。 */
    @JvmStatic
    suspend fun runCheck(context: Context) = withContext(Dispatchers.IO) {
        val config = AlipayGuardSettings.resolve(context)
        if (!config.enabled) {
            cancel(context)
            return@withContext
        }
        try {
            // 执行条件优先于一切动作：不满足时只记录跳过，不做探测也不重启。
            val unmet = GuardConditions.unmetReason(context, config)
            if (unmet != null) {
                Log.keepalive(TAG, "执行条件不满足（$unmet），本轮跳过")
                return@withContext
            }
            val alive = AlipayProcessGuard.isAliveWithRetry(context)
            val now = System.currentTimeMillis()
            if (alive) {
                AlipayProcessGuard.resetFailStreak(context)
                val dueForPeriodic = config.periodicRestart &&
                    now - AlipayProcessGuard.lastRestartAt(context) >= config.periodicRestartMs
                if (dueForPeriodic) {
                    AlipayProcessGuard.restart(
                        context,
                        "到达定时重启周期（${config.periodicRestartMinutes} 分钟）",
                        forceStop = config.forceStopBeforeRestart,
                    )
                } else {
                    Log.keepalive(TAG, "进程 Hook 正常")
                }
            } else {
                val streak = AlipayProcessGuard.bumpFailStreak(context)
                when {
                    !config.autoRestart ->
                        Log.keepalive(TAG, "检测到进程 Hook 失活（连续 ${streak} 轮无回包），但未开启自动重启，已跳过")
                    AlipayProcessGuard.inPostRestartGrace(context) ->
                        Log.keepalive(TAG, "进程 Hook 无回包（连续 ${streak} 轮），但处于重启后观察期，暂不重复重启")
                    streak < AlipayProcessGuard.FAIL_STREAK_THRESHOLD ->
                        Log.keepalive(
                            TAG,
                            "进程 Hook 无回包（连续 ${streak}/${AlipayProcessGuard.FAIL_STREAK_THRESHOLD} 轮），继续观察"
                        )
                    else -> AlipayProcessGuard.restart(
                        context,
                        "Hook 连续 ${streak} 轮失活，自动重启",
                        forceStop = config.forceStopBeforeRestart,
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.printStackTrace(TAG, "失活检查异常", t)
        } finally {
            scheduleNext(context, config)
        }
    }
}
