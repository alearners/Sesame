package io.github.aoguai.sesameag.guard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.aoguai.sesameag.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 进程守护的后台触发入口：系统闹钟唤醒与开机恢复。
 */
class AlipayGuardReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val appContext = context.applicationContext ?: context
        when (intent?.action) {
            AlipayGuardScheduler.ACTION_CHECK -> {
                val pending = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        // 广播有严格的执行时限：无论检查走到哪一步，都必须在预算内 finish，
                        // 否则会 ANR 并占住本进程广播队列，连 Hook 探测回包都收不到。
                        val completed = withTimeoutOrNull(CHECK_BUDGET_MS) {
                            AlipayGuardScheduler.runCheck(appContext)
                            true
                        }
                        if (completed == null) {
                            Log.keepaliveError("AlipayGuardReceiver", "失活检查超出 ${CHECK_BUDGET_MS / 1000}s 预算，已放弃本轮等待", null)
                        }
                    } catch (t: Throwable) {
                        Log.printStackTrace("AlipayGuardReceiver", "失活检查执行失败", t)
                    } finally {
                        runCatching { pending.finish() }
                    }
                }
            }
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                runCatching { AlipayGuardScheduler.ensureScheduled(appContext) }
                    .onFailure { Log.printStackTrace("AlipayGuardReceiver", "恢复守护调度失败", it) }
            }
        }
    }

    private companion object {
        /** 单轮失活检查的执行预算，必须明显低于广播 ANR 时限。 */
        const val CHECK_BUDGET_MS = 8_000L
    }
}

