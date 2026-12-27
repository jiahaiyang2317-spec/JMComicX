package dev.jmx.client

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
internal fun AppUpdateDialog(
    info: AppUpdateInfo?,
    phase: AppUpdatePhase,
    onLater: () -> Unit,
    onSkip: () -> Unit,
    onUpdate: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: (String) -> Unit,
    onOpenBrowser: (String) -> Unit,
) {
    val activeTransfer = phase is AppUpdatePhase.Resolving || phase is AppUpdatePhase.Downloading
    WindowDialog(
        show = info != null,
        title = when (phase) {
            is AppUpdatePhase.ReadyToInstall -> "更新包已就绪"
            is AppUpdatePhase.Failed -> "更新下载失败"
            else -> "发现新版本"
        },
        summary = info?.let { "JMComicX v${it.versionName}" },
        onDismissRequest = { if (!activeTransfer) onLater() },
    ) {
        val update = info ?: return@WindowDialog
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when (phase) {
                AppUpdatePhase.Available -> {
                    Text(
                        text = update.title,
                        style = MiuixTheme.textStyles.title3,
                        fontWeight = FontWeight.SemiBold,
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                    UpdateChangelogBox(update.body)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        TextButton(
                            text = "稍后提醒",
                            onClick = onLater,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            text = "立即更新",
                            onClick = onUpdate,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                    TextButton(
                        text = "跳过此版本",
                        onClick = onSkip,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                AppUpdatePhase.Resolving -> {
                    UpdateChangelogBox(update.body)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = "正在选择最快下载线路…",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    TextButton(
                        text = "取消",
                        onClick = onCancelDownload,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                is AppUpdatePhase.Downloading -> {
                    val progress = if (phase.totalBytes > 0L) {
                        (phase.downloadedBytes.toFloat() / phase.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        null
                    }
                    LinearProgressIndicator(
                        progress = progress,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = progress?.let { "${(it * 100f).roundToInt()}%" } ?: "正在下载…",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = if (phase.totalBytes > 0L) {
                                "${formatUpdateBytes(phase.downloadedBytes)} / ${formatUpdateBytes(phase.totalBytes)}"
                            } else {
                                formatUpdateBytes(phase.downloadedBytes)
                            },
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    TextButton(
                        text = "取消",
                        onClick = onCancelDownload,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                is AppUpdatePhase.ReadyToInstall -> {
                    Text(
                        text = if (phase.needsInstallPermission) {
                            "安装包已下载并校验通过。请先前往系统设置允许“安装未知应用”，返回后可直接点击安装，无需重新下载。"
                        } else {
                            "安装包已下载并校验通过，可直接调起系统安装器覆盖更新。"
                        },
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        TextButton(
                            text = "稍后安装",
                            onClick = onLater,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            text = if (phase.needsInstallPermission) "前往授权" else "立即安装",
                            onClick = { onInstall(phase.apkFilePath) },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                }
                is AppUpdatePhase.Failed -> {
                    Text(
                        text = phase.message,
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        TextButton(
                            text = "改用浏览器下载",
                            onClick = {
                                onOpenBrowser(phase.fallbackUrl.ifBlank { update.releaseUrl })
                            },
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            text = "重试",
                            onClick = onUpdate,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                    TextButton(
                        text = "稍后提醒",
                        onClick = onLater,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun UpdateChangelogBox(body: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 260.dp)
            .background(
                color = MiuixTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(8.dp),
            )
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
    ) {
        Text(
            text = body,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
internal fun UpdateResultDialog(message: String?, onDismiss: () -> Unit) {
    WindowDialog(
        show = message != null,
        title = "获取更新",
        summary = message,
        onDismissRequest = onDismiss,
    ) {
        TextButton(
            text = "知道了",
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.textButtonColorsPrimary(),
        )
    }
}
