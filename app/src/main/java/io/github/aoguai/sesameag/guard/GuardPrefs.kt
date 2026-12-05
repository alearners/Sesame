package io.github.aoguai.sesameag.guard

import android.content.Context
import android.content.SharedPreferences

/**
 * 守护状态偏好文件。
 *
 * 文件名已从 `sesame-ag-guard` 改为 `mods-guard`：首次读取时若新文件为空，就把旧文件里的
 * 键值整份搬到新文件，保证升级后「上次重启时刻 / 重启次数 / 连续失败次数」等运行态不丢。
 * 旧文件保留不删除，方便回滚到旧版本继续使用。
 */
internal object GuardPrefs {
    private const val PREFS_NAME = "mods-guard"
    private const val LEGACY_PREFS_NAME = "sesame-ag-guard"

    fun open(context: Context): SharedPreferences {
        val app = context.applicationContext
        val current = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (current.all.isNotEmpty()) return current
        val legacy = runCatching {
            app.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull() ?: return current
        val snapshot = legacy.all
        if (snapshot.isEmpty()) return current
        current.edit().apply {
            snapshot.forEach { (key, value) ->
                when (value) {
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    is Long -> putLong(key, value)
                    is Float -> putFloat(key, value)
                    is String -> putString(key, value)
                }
            }
        }.apply()
        return current
    }
}
