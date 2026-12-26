package io.github.aoguai.sesameag.util

import android.app.NotificationManager
import android.content.Context
import android.os.Build

/**
 * 清理改名之前遗留的通知渠道。
 *
 * Android 的渠道名称一旦创建就不会随应用更新刷新，旧版本建过的「Sesame-AG 命令服务」等渠道
 * 会一直挂在系统通知设置里；单靠新建同 id 渠道改名也覆盖不掉。这里在模块进程启动时扫描一遍，
 * 把渠道 id 或渠道名里还带 sesame 的历史渠道删掉，只保留当前 Mods 渠道。
 */
object NotificationChannelCleanup {
    private const val TAG = "NotificationChannelCleanup"
    private const val LEGACY_COMMAND_CHANNEL_ID = "SesameCommandService"

    /**
     * 当前版本仍在用的渠道 id。
     *
     * 这两个渠道的 id 沿用上游命名（含 sesame），但它们不是历史遗留渠道；如果不排除，
     * 每次冷启动都会把自己的运行状态/告警渠道删掉，用户的渠道设置跟着重置。
     */
    private val IN_USE_CHANNEL_IDS = setOf(
        "io.github.aoguai.sesameag.RUNNING_STATUS",
        "io.github.aoguai.sesameag.ALERTS",
    )

    @JvmStatic
    fun run(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channels = runCatching { manager.notificationChannels }.getOrNull() ?: return
        for (channel in channels) {
            val id = channel.id ?: continue
            if (IN_USE_CHANNEL_IDS.contains(id)) continue
            val name = channel.name?.toString().orEmpty()
            val isLegacy = id.equals(LEGACY_COMMAND_CHANNEL_ID, ignoreCase = true) ||
                id.contains("sesame", ignoreCase = true) ||
                name.contains("sesame", ignoreCase = true)
            if (!isLegacy) continue
            runCatching { manager.deleteNotificationChannel(id) }
                .onSuccess { Log.keepalive(TAG, "已删除旧通知渠道：$id / $name") }
                .onFailure { Log.printStackTrace(TAG, "删除旧通知渠道失败：$id", it) }
        }
    }
}
