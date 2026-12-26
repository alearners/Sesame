package io.github.aoguai.sesameag.guard

import android.content.Context
import android.content.SharedPreferences

/**
 * 守护状态偏好文件。
 *
 * 只保存「运行态」——上次重启时刻、重启次数、连续失败轮数、维护窗口；
 * 开关与节奏的真相在模型配置里（[AlipayGuardSettings]），这里不做第二份配置。
 *
 * 文件名已从 `sesame-ag-guard` 改为 `mods-guard`：首次读取时若新文件为空，就把旧文件里的
 * 运行态搬过来，避免改名后把「上次重启时刻」当成从未重启过而立刻触发一次定时重启。
 */
internal object GuardPrefs {
    private const val PREFS_NAME = "mods-guard"
    private const val LEGACY_PREFS_NAME = "sesame-ag-guard"

    fun open(context: Context): SharedPreferences {
        val app = context.applicationContext
        val current = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        migrateIfNeeded(app, current)
        return current
    }

    private fun migrateIfNeeded(app: Context, current: SharedPreferences) {
        if (current.all.isNotEmpty()) return
        runCatching {
            val legacy = app.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE).all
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
        }
    }
}
