package io.github.aoguai.sesameag.guard

import android.content.Context
import io.github.aoguai.sesameag.data.General
import io.github.aoguai.sesameag.hook.HookReadyChecker
import io.github.aoguai.sesameag.util.CommandUtil
import io.github.aoguai.sesameag.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * 进程的失活检测与重启。
 *
 * 失活判定复用好友中心的 Hook 就绪探测：向目标应用发送 HOOK_READY 广播，若在规定时间内没有回包，
 * 说明 Hook 侧已不存在或不可用，即视为失活。重启行为仅为「结束进程 + 重新拉起」，
 * 已持久化的任务进度与调度计划由后续流程自行接续，不重新开始整个流程。
 */
object AlipayProcessGuard {
    private const val TAG = "AlipayProcessGuard"

    /** 两次重启之间的最小间隔：放宽到 3 分钟，避开上游拉起确认窗口（30 秒）与前台拉起冷却（5 分钟） */
    private const val MIN_RESTART_GAP_MS = 180_000L
    private const val PROBE_TIMEOUT_MS = 1_200L

    /** 单轮失活判定内的探测次数：任意一次回包即视为存活，避免后台放行抖动误判 */
    private const val PROBE_ATTEMPTS = 2
    private const val PROBE_RETRY_DELAY_MS = 500L

    /** 连续多少轮探测都失败才允许判定失活，避免「刚就绪又被判死」的反复重启 */
    const val FAIL_STREAK_THRESHOLD = 3

    /** 重启成功后的一段观察期，期间即使探测失败也不再次重启 */
    private const val POST_RESTART_GRACE_MS = 8 * 60_000L
    private const val FORCE_STOP_SETTLE_MS = 700L
    private const val PREFS_NAME = "sesame-ag-guard"
    private const val KEY_LAST_RESTART = "last_restart_at"
    private const val KEY_RESTART_COUNT = "restart_count"
    private const val KEY_LAST_READY = "last_ready_at"
    private const val KEY_FAIL_STREAK = "fail_streak"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @JvmStatic
    fun lastRestartAt(context: Context): Long = prefs(context).getLong(KEY_LAST_RESTART, 0L)

    @JvmStatic
    fun restartCount(context: Context): Int = prefs(context).getInt(KEY_RESTART_COUNT, 0)

    /** 把「上次重启时刻」重置为当前时间，用于开启定时重启时建立计时基线，避免立即触发一次重启。 */
    @JvmStatic
    fun markBaseline(context: Context) {
        prefs(context).edit().putLong(KEY_LAST_RESTART, System.currentTimeMillis()).apply()
    }

    @JvmStatic
    fun lastReadyAt(context: Context): Long = prefs(context).getLong(KEY_LAST_READY, 0L)

    /** 重启成功、Hook 重新就绪后记录时间，作为观察期基线。 */
    @JvmStatic
    fun markReady(context: Context) {
        prefs(context).edit().putLong(KEY_LAST_READY, System.currentTimeMillis()).commit()
    }

    /** 是否处于「刚重启完成」的观察期内。 */
    @JvmStatic
    fun inPostRestartGrace(context: Context): Boolean {
        // 以「最近一次重启」与「最近一次就绪」中较晚者为基线：重启后即使还没等到回包，
        // 也不会因为基线过旧而立刻被再次判死重启。
        val baseline = maxOf(lastReadyAt(context), lastRestartAt(context))
        if (baseline <= 0L) return false
        return System.currentTimeMillis() - baseline < POST_RESTART_GRACE_MS
    }

    @JvmStatic
    fun failStreak(context: Context): Int = prefs(context).getInt(KEY_FAIL_STREAK, 0)

    @JvmStatic
    fun bumpFailStreak(context: Context): Int {
        val next = failStreak(context) + 1
        prefs(context).edit().putInt(KEY_FAIL_STREAK, next).commit()
        return next
    }

    @JvmStatic
    fun resetFailStreak(context: Context) {
        if (failStreak(context) == 0) return
        prefs(context).edit().putInt(KEY_FAIL_STREAK, 0).commit()
    }

    /** Hook 侧是否有回包，用于判断进程内的模块是否仍然工作。 */
    @JvmStatic
    suspend fun isAlive(context: Context, timeoutMs: Long = PROBE_TIMEOUT_MS): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                HookReadyChecker.probe(context, "", timeoutMs).replied
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.printStackTrace(TAG, "进程失活探测异常", t)
                false
            }
        }
    }

    /**
     * 带重试的存活判定。
     *
     * 判定顺序改为「先看进程、再看 Hook」：pidof 查不到进程才是真失活；进程在、Hook 广播只是
     * 没回包（后台冻结 / 广播被延迟）时按存活处理，避免刚就绪又被判死导致反复重启。
     */
    @JvmStatic
    suspend fun isAliveWithRetry(context: Context): Boolean {
        val processRunning = isProcessRunning(context)
        if (processRunning == false) {
            Log.keepalive(TAG, "目标进程不存在（pidof 无输出）")
            return false
        }
        repeat(PROBE_ATTEMPTS) { attempt ->
            if (isAlive(context)) {
                ensureReadyMarked(context)
                return true
            }
            if (attempt < PROBE_ATTEMPTS - 1) delay(PROBE_RETRY_DELAY_MS)
        }
        if (processRunning == true) {
            Log.keepalive(TAG, "进程存在但 Hook 无回包（可能处于后台冻结），按存活处理，不重启")
            return true
        }
        return false
    }

    /** 进程是否存在；命令通道不可用时返回 null（判定为未知，交给 Hook 探测兜底）。 */
    private suspend fun isProcessRunning(context: Context): Boolean? {
        val output = try {
            CommandUtil.executeCommand(context, "pidof ${General.PACKAGE_NAME}")
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            null
        }
        if (output == null) return null
        val text = output.trim()
        return when {
            text.isEmpty() -> false
            text.any { it.isDigit() } -> true
            else -> null
        }
    }

    /** 重启后第一次确认已就绪时补记就绪时间，让观察期从「真正恢复」起算。 */
    private fun ensureReadyMarked(context: Context) {
        if (lastReadyAt(context) < lastRestartAt(context)) {
            markReady(context)
        }
    }

    /**
     * 结束进程并重新拉起，随后立即返回（不阻塞等待 Hook 就绪）。
     *
     * @param reason 触发原因，写入守护日志用于区分「失活重启」与「定时重启」
     * @param forceStop 是否先结束进程；为 false 时只下发拉起命令
     * @return 已成功下发结束与拉起命令返回 true
     */
    @JvmStatic
    suspend fun restart(
        context: Context,
        reason: String,
        forceStop: Boolean = true,
    ): Boolean = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val last = lastRestartAt(context)
        if (now - last < MIN_RESTART_GAP_MS) {
            Log.keepalive(TAG, "重启请求已节流跳过：距上次重启 ${(now - last) / 1000} 秒（原因：$reason）")
            return@withContext false
        }

        Log.keepalive(TAG, "检测到进程异常，开始重启：$reason")
        if (forceStop) {
            val stopResult = try {
                CommandUtil.executeCommand(context, "am force-stop --user 0 ${General.PACKAGE_NAME}")
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.printStackTrace(TAG, "结束进程失败", t)
                null
            }
            if (stopResult == null) {
                Log.keepaliveError(TAG, "结束进程失败：Root 或 Shizuku 命令通道不可用", null)
                return@withContext false
            }
            Log.keepalive(TAG, "已结束进程，准备重新拉起")
        } else {
            Log.keepalive(TAG, "已关闭「重启前先结束进程」，直接下发拉起命令")
        }

        prefs(context).edit()
            .putLong(KEY_LAST_RESTART, now)
            .putInt(KEY_RESTART_COUNT, restartCount(context) + 1)
            .commit()

        delay(FORCE_STOP_SETTLE_MS)

        val startResult = try {
            CommandUtil.executeCommand(context, buildStartCommand(context))
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.printStackTrace(TAG, "拉起进程失败", t)
            null
        }
        if (startResult == null) {
            Log.keepaliveError(TAG, "拉起进程失败：命令通道不可用", null)
            return@withContext false
        }
        Log.keepalive(TAG, "已下发拉起命令（累计重启 ${restartCount(context)} 次），就绪由下一次检查确认，不在此阻塞等待")
        // 广播内不再长等待：拉起后立即返回，避免 goAsync 超过广播时限触发 ANR 并占住本进程广播队列；
        // 是否真正恢复由下一次定时检查（isAliveWithRetry）确认，观察期内不会重复重启。
        resetFailStreak(context)
        true
    }

    private fun buildStartCommand(context: Context): String {
        val component = runCatching {
            context.packageManager.getLaunchIntentForPackage(General.PACKAGE_NAME)
                ?.resolveActivity(context.packageManager)
                ?.flattenToString()
        }.getOrNull() ?: "${General.PACKAGE_NAME}/${General.CURRENT_USING_ACTIVITY}"
        val userId = android.os.Process.myUserHandle().hashCode()
        return "/system/bin/am start --user $userId -n $component " +
            "-a android.intent.action.MAIN -f 268435456"
    }
}
