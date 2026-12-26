package io.github.aoguai.sesameag

import android.app.Application
import android.content.Context
import io.github.aoguai.sesameag.ui.theme.ThemeManager
import io.github.aoguai.sesameag.util.Log
import io.github.aoguai.sesameag.util.ToastUtil

/**
 * 芝麻粒应用主类
 *
 * 负责应用初始化
 */
class SesameApplication : Application() {

    companion object {
        const val PREFERENCES_KEY = "mods"

        /** 旧版本的偏好文件名；启动时把里面的键值搬到 [PREFERENCES_KEY]，旧文件保留以便回滚 */
        const val LEGACY_PREFERENCES_KEY = "sesame-ag"
        var hasPermissions: Boolean = false
        @JvmStatic
        @Volatile
        var appContext: Context? = null
    }

    override fun onCreate() {
        super.onCreate()
        appContext = applicationContext
        migrateLegacyPreferences()
        ToastUtil.init(this)
        io.github.aoguai.sesameag.storage.PrivateStorage.initialize(this)
        Log.init(this)
        // 清掉改名之前遗留的通知渠道，避免系统通知设置里仍显示旧名字
        io.github.aoguai.sesameag.util.NotificationChannelCleanup.run(this)
        io.github.aoguai.sesameag.util.ModuleDiagnostics.event("application", "created")
        ThemeManager.init(this)
        // 进程守护：进程启动时按已持久化的生效值恢复失活检查调度；
        // 开机 / 时间变更 / 换包后的恢复统一由上游 ScheduleReconcileReceiver 触发，此处只补进程冷启动一条。
        runCatching { io.github.aoguai.sesameag.guard.AlipayGuardScheduler.ensureScheduled(this) }
            .onFailure { Log.printStackTrace("SesameApplication", "恢复进程守护调度失败", it) }
    }

    /**
     * 偏好文件名从 `sesame-ag` 改为 `mods` 后的一次性迁移。
     *
     * 旧文件里的主题、图标隐藏、日志过滤等设置整份搬到新文件；新文件已存在内容时跳过，
     * 避免每次启动都把用户后来改过的值覆盖回去。旧文件不删除，回滚旧版本仍能读到原设置。
     */
    private fun migrateLegacyPreferences() {
        runCatching {
            val current = getSharedPreferences(PREFERENCES_KEY, MODE_PRIVATE)
            if (current.all.isNotEmpty()) return
            val legacy = getSharedPreferences(LEGACY_PREFERENCES_KEY, MODE_PRIVATE).all
            if (legacy.isEmpty()) return
            current.edit().apply {
                legacy.forEach { (key, value) ->
                    when (value) {
                        is Boolean -> putBoolean(key, value)
                        is Int -> putInt(key, value)
                        is Long -> putLong(key, value)
                        is Float -> putFloat(key, value)
                        is String -> putString(key, value)
                        is Set<*> -> @Suppress("UNCHECKED_CAST") putStringSet(key, value as Set<String>)
                    }
                }
            }.apply()
        }.onFailure { Log.printStackTrace("SesameApplication", "迁移旧偏好文件失败", it) }
    }
}
