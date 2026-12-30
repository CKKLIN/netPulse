package com.muerzhi.app

import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

private data class FormattedReleaseLine(
    val text: String,
    val isHeading: Boolean = false
)

private fun formatReleaseNotes(raw: String): List<FormattedReleaseLine> {
    if (raw.isBlank()) return emptyList()
    val result = mutableListOf<FormattedReleaseLine>()
    for (rawLine in raw.lines()) {
        var line = rawLine.trim()
        if (line.isEmpty()) continue
        if (line.startsWith("**Full Changelog**", ignoreCase = true) ||
            line.startsWith("Full Changelog:", ignoreCase = true) ||
            line == "---"
        ) {
            continue
        }
        if (line.startsWith("#")) {
            val heading = line.trimStart('#').trim()
                .replace("**", "")
                .let { if (it.equals("What's Changed", ignoreCase = true)) "更新内容" else it }
            if (heading.isNotBlank()) {
                result.add(FormattedReleaseLine(heading, isHeading = true))
            }
            continue
        }
        line = line.removePrefix("- ").removePrefix("* ").removePrefix("• ").trim()
        line = line
            .replace(Regex("\\s+by\\s+@\\S+\\s+in\\s+https?://\\S+"), "")
            .replace(Regex("\\s+in\\s+https?://\\S+"), "")
            .replace(Regex("\\s*\\(@[^)]+\\)$"), "")
            .replace("**", "")
            .replace("`", "")
            .trim()
        if (line.isNotBlank()) {
            result.add(FormattedReleaseLine(line, isHeading = false))
        }
    }
    return result
}

@Composable
fun AppUpdateDialog(
    currentVersion: String,
    release: ReleaseInfo?,
    isChecking: Boolean,
    isDownloading: Boolean,
    downloadProgress: Float,
    downloadedApk: File?,
    needInstallPermission: Boolean,
    errorMessage: String?,
    fallbackUrl: String,
    onStartDownload: (ReleaseInfo) -> Unit,
    onInstallApk: (File) -> Unit,
    onOpenInstallPermission: () -> Unit,
    onOpenBrowser: (String) -> Unit,
    onIgnoreVersion: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val formattedNotes = remember(release?.releaseNotes) {
        formatReleaseNotes(release?.releaseNotes.orEmpty())
    }
    val sizeLabel = remember(release?.apkSizeBytes) {
        val bytes = release?.apkSizeBytes ?: 0L
        if (bytes > 0L) Formatter.formatShortFileSize(context, bytes) else null
    }

    AlertDialog(
        onDismissRequest = {
            if (!isDownloading) onDismiss()
        },
        containerColor = Color(0xFFFFFDF9),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = when {
                        isChecking -> "正在检查更新"
                        release != null -> "发现新版本"
                        else -> "检查更新"
                    },
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = MuerzhiColors.TextPrimary
                )
                if (!isChecking && release != null) {
                    Text(
                        text = buildString {
                            append("v$currentVersion → v${release.versionName}")
                            if (sizeLabel != null) append(" · $sizeLabel")
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MuerzhiColors.LogoAmberDeep
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isChecking) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MuerzhiColors.LogoAmber
                        )
                        Text(
                            text = "正在获取最新版本信息…",
                            fontSize = 13.sp,
                            color = MuerzhiColors.TextSecondary
                        )
                    }
                } else if (release != null) {
                    if (!errorMessage.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MuerzhiColors.StatusError.copy(alpha = 0.08f),
                            border = BorderStroke(1.dp, MuerzhiColors.StatusError.copy(alpha = 0.25f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = errorMessage,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = MuerzhiColors.StatusError,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    if (needInstallPermission) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MuerzhiColors.LogoCream.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "请先授予「允许安装未知应用」权限，再返回点击「立即安装」。",
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = MuerzhiColors.LogoAmberDeep,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    if (formattedNotes.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 190.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MuerzhiColors.LogoCream.copy(alpha = 0.35f))
                                .padding(12.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (!formattedNotes.first().isHeading) {
                                Text(
                                    text = "更新内容",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MuerzhiColors.TextSecondary
                                )
                            }
                            formattedNotes.forEach { item ->
                                if (item.isHeading) {
                                    Text(
                                        text = item.text,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MuerzhiColors.TextSecondary,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "•",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MuerzhiColors.LogoAmber
                                        )
                                        Text(
                                            text = item.text,
                                            fontSize = 12.5.sp,
                                            lineHeight = 18.sp,
                                            color = MuerzhiColors.TextPrimary,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (isDownloading) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (downloadProgress >= 0f) {
                                LinearProgressIndicator(
                                    progress = { downloadProgress },
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                                    color = MuerzhiColors.LogoAmber,
                                    trackColor = MuerzhiColors.LogoCream.copy(alpha = 0.5f)
                                )
                                Text(
                                    text = "正在下载安装包… ${(downloadProgress * 100).toInt()}%",
                                    fontSize = 12.sp,
                                    color = MuerzhiColors.TextSecondary
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                                    color = MuerzhiColors.LogoAmber,
                                    trackColor = MuerzhiColors.LogoCream.copy(alpha = 0.5f)
                                )
                                Text(
                                    text = "正在下载安装包…",
                                    fontSize = 12.sp,
                                    color = MuerzhiColors.TextSecondary
                                )
                            }
                        }
                    }
                } else if (!errorMessage.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MuerzhiColors.StatusError.copy(alpha = 0.08f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = errorMessage,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = MuerzhiColors.StatusError,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            when {
                isChecking || isDownloading -> Unit
                downloadedApk != null && downloadedApk.exists() -> {
                    if (needInstallPermission && !AppUpdater.canInstallPackages(context)) {
                        Button(
                            onClick = onOpenInstallPermission,
                            colors = ButtonDefaults.buttonColors(containerColor = MuerzhiColors.LogoAmber)
                        ) {
                            Text("去授权安装", color = Color.White)
                        }
                    } else {
                        Button(
                            onClick = { onInstallApk(downloadedApk) },
                            colors = ButtonDefaults.buttonColors(containerColor = MuerzhiColors.LogoAmber)
                        ) {
                            Text("立即安装", color = Color.White)
                        }
                    }
                }
                release != null -> {
                    Button(
                        onClick = { onStartDownload(release) },
                        colors = ButtonDefaults.buttonColors(containerColor = MuerzhiColors.LogoAmber)
                    ) {
                        Text(if (errorMessage != null) "重试下载" else "立即更新", color = Color.White)
                    }
                }
                else -> {
                    Button(
                        onClick = { onOpenBrowser(fallbackUrl) },
                        colors = ButtonDefaults.buttonColors(containerColor = MuerzhiColors.LogoAmber)
                    ) {
                        Text("前往 GitHub", color = Color.White)
                    }
                }
            }
        },
        dismissButton = {
            if (!isDownloading) {
                Row {
                    if (release != null) {
                        TextButton(onClick = { onOpenBrowser(release.htmlUrl) }) {
                            Text("浏览器下载", color = MuerzhiColors.TextSecondary)
                        }
                        if (downloadedApk == null) {
                            TextButton(onClick = { onIgnoreVersion(release.versionName) }) {
                                Text("忽略此版", color = MuerzhiColors.TextSecondary)
                            }
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text("关闭", color = MuerzhiColors.TextSecondary)
                    }
                }
            }
        }
    )
}
