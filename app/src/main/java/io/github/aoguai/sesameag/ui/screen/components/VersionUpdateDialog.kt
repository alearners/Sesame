package io.github.aoguai.sesameag.ui.screen.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.aoguai.sesameag.BuildConfig
import io.github.aoguai.sesameag.update.AppUpdater
import java.io.File
import java.util.Locale

/**
 * 「更多 > 版本」子菜单：展示当前版本、自动检测更新开关与手动更新入口。
 */
@Composable
fun VersionUpdateDialog(
    show: Boolean,
    onDismiss: () -> Unit,
) {
    if (!show) return
    val context = LocalContext.current
    AppUpdater.init(context)
    val autoCheck by AppUpdater.autoCheckEnabled.collectAsStateWithLifecycle()
    val state by AppUpdater.state.collectAsStateWithLifecycle()
    val busy = state is AppUpdater.UpdateState.Checking || state is AppUpdater.UpdateState.Downloading

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Refresh, contentDescription = null) },
        title = { Text("版本与更新") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "当前版本 ${BuildConfig.VERSION_NAME}（构建号 ${BuildConfig.VERSION_CODE}）",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "构建时间 ${BuildConfig.BUILD_DATE} ${BuildConfig.BUILD_TIME}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("自动检测更新", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = "启动时检测最新版本，发现新版自动下载并拉起安装",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = autoCheck,
                        onCheckedChange = { AppUpdater.setAutoCheckEnabled(context, it) },
                    )
                }
                Text(
                    text = statusText(state),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (state is AppUpdater.UpdateState.Failed) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                val downloading = state as? AppUpdater.UpdateState.Downloading
                if (downloading != null) {
                    LinearProgressIndicator(
                        progress = { downloading.progress / 100f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    when (val current = state) {
                        is AppUpdater.UpdateState.Downloaded ->
                            AppUpdater.installApk(context, File(current.filePath), current.version)
                        else -> AppUpdater.requestCheck(context, automatic = false)
                    }
                },
            ) {
                Text(
                    when (val current = state) {
                        is AppUpdater.UpdateState.Checking -> "检查中…"
                        is AppUpdater.UpdateState.Downloading -> "下载中 ${current.progress}%"
                        is AppUpdater.UpdateState.Downloaded -> "立即安装"
                        else -> "检查更新"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

private fun statusText(state: AppUpdater.UpdateState): String = when (state) {
    AppUpdater.UpdateState.Idle -> "尚未检查更新"
    AppUpdater.UpdateState.Checking -> "正在检查最新版本…"
    AppUpdater.UpdateState.UpToDate -> "已是最新版本"
    is AppUpdater.UpdateState.Available -> "发现新版本 ${state.version}，准备下载"
    is AppUpdater.UpdateState.Downloading ->
        "正在下载 ${state.version}：${state.progress}%（${formatSize(state.downloadedBytes)} / ${formatSize(state.totalBytes)}）"
    is AppUpdater.UpdateState.Downloaded -> "更新包已下载，等待安装"
    is AppUpdater.UpdateState.Failed -> "更新失败：${state.message}"
}

private fun formatSize(bytes: Long): String = when {
    bytes <= 0L -> "--"
    bytes < 1024 * 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024f)
    else -> String.format(Locale.US, "%.1f MB", bytes / 1024f / 1024f)
}
