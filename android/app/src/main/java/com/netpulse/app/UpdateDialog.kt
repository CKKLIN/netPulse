package com.netpulse.app

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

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

    AlertDialog(
        onDismissRequest = {
            if (!isDownloading) onDismiss()
        },
        containerColor = Color(0xFFFFFDF9),
        title = {
            Text(
                text = when {
                    isChecking -> "正在检查更新"
                    release != null -> "发现新版本 v${release.versionName}"
                    else -> "检查更新"
                },
                fontWeight = FontWeight.Bold,
                color = NetPulseColors.TextPrimary
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isChecking) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = NetPulseColors.LogoAmber
                        )
                        Text(
                            text = "正在从 GitHub Releases 获取最新版本信息...",
                            fontSize = 13.sp,
                            color = NetPulseColors.TextSecondary
                        )
                    }
                } else if (release != null) {
                    val sizeText = if (release.apkSizeBytes > 0L) {
                        " · ${Formatter.formatShortFileSize(context, release.apkSizeBytes)}"
                    } else {
                        ""
                    }
                    Text(
                        text = "当前版本：v$currentVersion → 最新版本：v${release.versionName}$sizeText",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = NetPulseColors.LogoAmberDeep
                    )

                    if (release.releaseNotes.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = NetPulseColors.LogoCream.copy(alpha = 0.35f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = release.releaseNotes,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                color = NetPulseColors.TextPrimary,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    if (isDownloading) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (downloadProgress >= 0f) {
                                LinearProgressIndicator(
                                    progress = { downloadProgress },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = NetPulseColors.LogoAmber,
                                    trackColor = NetPulseColors.LogoCream.copy(alpha = 0.5f)
                                )
                                Text(
                                    text = "正在下载安装包... ${(downloadProgress * 100).toInt()}%",
                                    fontSize = 12.sp,
                                    color = NetPulseColors.TextSecondary
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = NetPulseColors.LogoAmber,
                                    trackColor = NetPulseColors.LogoCream.copy(alpha = 0.5f)
                                )
                                Text(
                                    text = "正在下载安装包...",
                                    fontSize = 12.sp,
                                    color = NetPulseColors.TextSecondary
                                )
                            }
                        }
                    }

                    if (needInstallPermission) {
                        Text(
                            text = "安装包已下载完成。请先授予「允许安装未知应用」权限，再返回点击「立即安装」。",
                            fontSize = 12.sp,
                            color = NetPulseColors.LogoAmberDeep
                        )
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        fontSize = 12.sp,
                        color = NetPulseColors.StatusError
                    )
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
                            colors = ButtonDefaults.buttonColors(containerColor = NetPulseColors.LogoAmber)
                        ) {
                            Text("去授权安装", color = Color.White)
                        }
                    } else {
                        Button(
                            onClick = { onInstallApk(downloadedApk) },
                            colors = ButtonDefaults.buttonColors(containerColor = NetPulseColors.LogoAmber)
                        ) {
                            Text("立即安装", color = Color.White)
                        }
                    }
                }
                release != null -> {
                    Button(
                        onClick = { onStartDownload(release) },
                        colors = ButtonDefaults.buttonColors(containerColor = NetPulseColors.LogoAmber)
                    ) {
                        Text(if (errorMessage != null) "重试下载" else "立即更新", color = Color.White)
                    }
                }
                else -> {
                    Button(
                        onClick = { onOpenBrowser(fallbackUrl) },
                        colors = ButtonDefaults.buttonColors(containerColor = NetPulseColors.LogoAmber)
                    ) {
                        Text("前往 GitHub 下载", color = Color.White)
                    }
                }
            }
        },
        dismissButton = {
            if (!isDownloading) {
                Row {
                    if (release != null) {
                        TextButton(onClick = { onOpenBrowser(release.htmlUrl) }) {
                            Text("浏览器下载", color = NetPulseColors.TextSecondary)
                        }
                        if (downloadedApk == null) {
                            TextButton(onClick = { onIgnoreVersion(release.versionName) }) {
                                Text("忽略此版", color = NetPulseColors.TextSecondary)
                            }
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text("关闭", color = NetPulseColors.TextSecondary)
                    }
                }
            }
        }
    )
}
