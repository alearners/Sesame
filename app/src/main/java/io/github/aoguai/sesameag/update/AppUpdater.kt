package io.github.aoguai.sesameag.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.content.edit
import io.github.aoguai.sesameag.BuildConfig
import io.github.aoguai.sesameag.SesameApplication.Companion.PREFERENCES_KEY
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 版本检测与自动更新（官方线）。
 *
 * 数据源：本 Fork 的 GitHub Releases 中官方线产物（资产名 `Sesame-AG-<版本>-<abi>.apk`）。
 * 兼容两种 tag：
 *  - `v<构建号>-<版本>`，如 `v4447-0.2.9`（旧的本机/手动发布）
 *  - `<版本>-<日期>-<短SHA>`，如 `0.2.9-20261220-abcd1234`（build-sesame-ag 自动发布）
 * 比较规则：先比 versionName，同版本再比构建号（versionCode）。
 */
object AppUpdater {

    const val AUTO_CHECK_KEY = "update_auto_check"
    private const val LAST_CHECK_KEY = "update_last_check_at"
    private const val AUTO_CHECK_INTERVAL_MS = 12L * 60 * 60 * 1000L
    private const val RELEASES_API = "https://api.github.com/repos/alearners/Sesame/releases?per_page=30"
    private const val ASSET_PREFIX = "Sesame-AG-"
    private const val CHANNEL_ID = "mods_update"
    private const val NOTIFICATION_ID = 1001
    private const val USER_AGENT = "Sesame-AG-Updater"

    private val TAG_WITH_BUILD = Regex("^v?(\\d+)-(\\d+(?:\\.\\d+)*)$")
    private val TAG_VERSION_FIRST = Regex("^(\\d+(?:\\.\\d+)*)-\\d{8}-[0-9a-fA-F]{7,}$")
    private val TRAILING_NUMBER = Regex("(\\d+)\\s*$")

    sealed interface UpdateState {
        data object Idle : UpdateState
        data object Checking : UpdateState
        data object UpToDate : UpdateState
        data class Available(val version: String) : UpdateState
        data class Downloading(
            val version: String,
            val progress: Int,
            val downloadedBytes: Long,
            val totalBytes: Long,
        ) : UpdateState

        data class Downloaded(val version: String, val filePath: String) : UpdateState
        data class Failed(val message: String) : UpdateState
    }

    private data class ReleaseAsset(val name: String, val url: String, val size: Long)

    private data class ReleaseInfo(
        val version: String,
        val buildNumber: Int,
        val asset: ReleaseAsset,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val _autoCheckEnabled = MutableStateFlow(true)
    val autoCheckEnabled: StateFlow<Boolean> = _autoCheckEnabled.asStateFlow()

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.MINUTES)
            .build()
    }

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        _autoCheckEnabled.value = prefs(context).getBoolean(AUTO_CHECK_KEY, true)
    }

    fun setAutoCheckEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(AUTO_CHECK_KEY, enabled) }
        _autoCheckEnabled.value = enabled
    }

    /**
     * 触发一次检查（不阻塞调用方）。[automatic] 为 true 时受 12 小时间隔限制，
     * 用于启动时的自动检测；手动更新每次都会真正请求网络。
     */
    fun requestCheck(context: Context, automatic: Boolean) {
        val appContext = context.applicationContext
        scope.launch { checkForUpdate(appContext, automatic) }
    }

    private suspend fun checkForUpdate(context: Context, automatic: Boolean) {
        if (_state.value is UpdateState.Downloading) return
        if (automatic) {
            val last = prefs(context).getLong(LAST_CHECK_KEY, 0L)
            if (System.currentTimeMillis() - last < AUTO_CHECK_INTERVAL_MS) return
        }
        _state.value = UpdateState.Checking
        val release = try {
            withContext(Dispatchers.IO) { fetchLatestRelease() }
        } catch (t: Throwable) {
            _state.value = UpdateState.Failed(t.message?.takeIf { it.isNotBlank() } ?: "网络请求失败")
            return
        }
        prefs(context).edit { putLong(LAST_CHECK_KEY, System.currentTimeMillis()) }
        if (release == null) {
            _state.value = UpdateState.Failed("未找到 ${ASSET_PREFIX}* 发布记录")
            return
        }
        if (!isNewerThanCurrent(release.version, release.buildNumber)) {
            _state.value = UpdateState.UpToDate
            return
        }
        _state.value = UpdateState.Available(release.version)
        downloadAndInstall(context, release)
    }

    private suspend fun downloadAndInstall(context: Context, release: ReleaseInfo) {
        _state.value = UpdateState.Downloading(release.version, 0, 0L, release.asset.size)
        val file = try {
            withContext(Dispatchers.IO) { download(context, release) }
        } catch (t: Throwable) {
            _state.value = UpdateState.Failed("下载失败：${t.message ?: "未知错误"}")
            return
        }
        _state.value = UpdateState.Downloaded(release.version, file.absolutePath)
        installApk(context, file, release.version)
    }

    private fun download(context: Context, release: ReleaseInfo): File {
        val dir = File(context.filesDir, "update").apply { mkdirs() }
        val target = File(dir, "Sesame-AG-${release.version}.apk")
        if (target.exists() && !target.delete()) throw IOException("无法清理旧安装包")
        val request = Request.Builder()
            .url(release.asset.url)
            .header("User-Agent", USER_AGENT)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body
            val total = if (release.asset.size > 0) release.asset.size else body.contentLength()
            var downloaded = 0L
            var lastEmit = 0L
            body.byteStream().use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 150) {
                            lastEmit = now
                            _state.value = UpdateState.Downloading(
                                release.version,
                                progressOf(downloaded, total),
                                downloaded,
                                total,
                            )
                        }
                    }
                }
            }
            _state.value = UpdateState.Downloading(release.version, 100, downloaded, total)
            if (total > 0 && downloaded != total) throw IOException("下载不完整（$downloaded/$total 字节）")
            if (downloaded < 1024 * 1024) throw IOException("安装包异常（仅 $downloaded 字节）")
        }
        return target
    }

    fun installApk(context: Context, file: File, version: String = BuildConfig.VERSION_NAME) {
        if (!file.exists()) {
            toast(context, "安装包不存在，请重新检查更新")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            toast(context, "请先允许「安装未知应用」，再重新检查更新")
            return
        }
        val uri = try {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } catch (t: Throwable) {
            toast(context, "无法读取安装包：${t.message}")
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = runCatching { context.startActivity(intent) }.isSuccess
        if (!launched) notifyInstallReady(context, intent, version)
    }

    private fun notifyInstallReady(context: Context, installIntent: Intent, version: String) {
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "应用更新", NotificationManager.IMPORTANCE_DEFAULT)
            )
            val pending = PendingIntent.getActivity(
                context,
                NOTIFICATION_ID,
                installIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = android.app.Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Sesame-AG $version 更新包已下载")
                .setContentText("点击安装更新")
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()
            manager.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun fetchLatestRelease(): ReleaseInfo? {
        val request = Request.Builder()
            .url(RELEASES_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", USER_AGENT)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val array = JSONArray(response.body.string())
            var best: ReleaseInfo? = null
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                if (item.optBoolean("draft")) continue
                val tag = item.optString("tag_name").trim()
                val name = item.optString("name")
                val version: String
                val buildNumber: Int
                val withBuild = TAG_WITH_BUILD.find(tag)
                val versionFirst = if (withBuild == null) TAG_VERSION_FIRST.find(tag) else null
                when {
                    withBuild != null -> {
                        buildNumber = withBuild.groupValues[1].toIntOrNull() ?: 0
                        version = withBuild.groupValues[2]
                    }

                    versionFirst != null -> {
                        version = versionFirst.groupValues[1]
                        buildNumber = TRAILING_NUMBER.find(name)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    }

                    else -> continue
                }
                val assetsJson = item.optJSONArray("assets") ?: JSONArray()
                val assets = ArrayList<ReleaseAsset>()
                for (j in 0 until assetsJson.length()) {
                    val asset = assetsJson.optJSONObject(j) ?: continue
                    val assetName = asset.optString("name")
                    if (!assetName.endsWith(".apk", ignoreCase = true)) continue
                    if (!assetName.startsWith(ASSET_PREFIX, ignoreCase = true)) continue
                    assets.add(
                        ReleaseAsset(
                            name = assetName,
                            url = asset.optString("browser_download_url"),
                            size = asset.optLong("size"),
                        )
                    )
                }
                val picked = pickAsset(assets) ?: continue
                val candidate = ReleaseInfo(version, buildNumber, picked)
                if (best == null || isNewer(candidate, best)) best = candidate
            }
            return best
        }
    }

    private fun pickAsset(assets: List<ReleaseAsset>): ReleaseAsset? {
        if (assets.isEmpty()) return null
        assets.firstOrNull { it.name.contains("universal", ignoreCase = true) }?.let { return it }
        for (abi in Build.SUPPORTED_ABIS) {
            assets.firstOrNull { it.name.contains(abi, ignoreCase = true) }?.let { return it }
        }
        return assets.first()
    }

    private fun isNewerThanCurrent(version: String, buildNumber: Int): Boolean {
        val compared = compareVersions(version, BuildConfig.VERSION_NAME)
        return compared > 0 || (compared == 0 && buildNumber > BuildConfig.VERSION_CODE)
    }

    private fun isNewer(candidate: ReleaseInfo, current: ReleaseInfo): Boolean {
        val compared = compareVersions(candidate.version, current.version)
        return compared > 0 || (compared == 0 && candidate.buildNumber > current.buildNumber)
    }

    private fun compareVersions(left: String, right: String): Int {
        val a = left.trim().removePrefix("v").split('.', '-', '_', '+')
        val b = right.trim().removePrefix("v").split('.', '-', '_', '+')
        for (index in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrNull(index)?.toIntOrNull() ?: 0
            val y = b.getOrNull(index)?.toIntOrNull() ?: 0
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    private fun progressOf(downloaded: Long, total: Long): Int =
        if (total <= 0) 0 else ((downloaded * 100) / total).toInt().coerceIn(0, 100)

    private fun toast(context: Context, message: String) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFERENCES_KEY, Context.MODE_PRIVATE)
}
