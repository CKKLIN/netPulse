package com.muerzhi.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.security.KeyChain
import android.util.LruCache
import android.widget.MediaController
import android.widget.Toast
import android.widget.VideoView
import androidx.core.graphics.drawable.toBitmap
import java.io.File
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// Palette derived directly from the MUERZHI  扒手 Kangaroo Logo (golden amber, cream, warm brown) + pure white
internal object MuerzhiColors {
    val CanvasTop = Color(0xFFFFFDF9)
    val CanvasBottom = Color(0xFFFFF6E3)
    val LogoAmber = Color(0xFFE8A642)
    val LogoAmberDeep = Color(0xFFD18A22)
    val LogoCream = Color(0xFFF6DCA8)
    val LogoBrown = Color(0xFF4A2E0E)
    val TextPrimary = Color(0xFF2B1D0E)
    val TextSecondary = Color(0xFF7D6A54)
    val GlassFill = Color(0xB8FFFFFF)
    val GlassFillStrong = Color(0xD9FFFFFF)
    val GlassBorderTop = Color(0xF2FFFFFF)
    val GlassBorderBottom = Color(0x66E8A642)
    val StatusSuccess = Color(0xFF2E9E5B)
    val StatusRedirect = Color(0xFF2E7DE9)
    val StatusError = Color(0xFFD94343)
}

enum class CaptureSupportLevel {
    SUPPORTED,
    LIMITED,
    UNSUPPORTED
}

data class InstalledAppInfo(
    val uid: Int,
    val packageName: String,
    val appName: String,
    val isSystem: Boolean,
    val supportLevel: CaptureSupportLevel = CaptureSupportLevel.LIMITED,
    val supportReason: String = "仅HTTP/需系统CA"
)

class MainActivity : ComponentActivity() {
    private var pendingAllowedPackages: ArrayList<String> = arrayListOf()
    private val previewCaptureIdState = mutableStateOf<Long?>(null)

    private val vpnLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            startVpnService(pendingAllowedPackages)
        } else {
            Toast.makeText(this, "需要授权 VPN 权限才能抓包", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLogger.init(this)
        UsageStatsReporter.reportLaunchAsync(this)
        handlePreviewIntent(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )
        if (NativeBridge.isLoaded) {
            NativeBridge.nativeInit(filesDir.absolutePath)
            BypassRuleStore.syncToNative(this)
        }

        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = MuerzhiColors.LogoAmber,
                    onPrimary = Color.White,
                    background = MuerzhiColors.CanvasTop,
                    surface = Color.White,
                    onBackground = MuerzhiColors.TextPrimary,
                    onSurface = MuerzhiColors.TextPrimary
                )
            ) {
                MuerzhiLiquidGlassScreen(
                    previewCaptureId = previewCaptureIdState.value,
                    onConsumePreviewCaptureId = { previewCaptureIdState.value = null },
                    onToggleCapture = { running, selectedApps ->
                        if (running) {
                            val stopIntent = Intent(this, MuerzhiVpnService::class.java).apply {
                                action = MuerzhiVpnService.ACTION_STOP
                            }
                            startService(stopIntent)
                        } else {
                            pendingAllowedPackages = ArrayList(selectedApps.map { it.packageName })
                            val prep = VpnService.prepare(this)
                            if (prep != null) {
                                vpnLauncher.launch(prep)
                            } else {
                                startVpnService(pendingAllowedPackages)
                            }
                        }
                    },
                    onUpdatePackages = { apps ->
                        val pkgs = ArrayList(apps.map { it.packageName })
                        if (MuerzhiVpnService.isRunning) {
                            startVpnService(pkgs)
                        }
                    },
                    onInstallCa = { installCaCertificate() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePreviewIntent(intent)
    }

    private fun handlePreviewIntent(intent: Intent?) {
        val id = intent?.getLongExtra(FloatingBallController.EXTRA_PREVIEW_CAPTURE_ID, -1L) ?: -1L
        if (id > 0L) {
            previewCaptureIdState.value = id
            intent?.removeExtra(FloatingBallController.EXTRA_PREVIEW_CAPTURE_ID)
        }
    }

    override fun onStart() {
        super.onStart()
        FloatingBallController.hide()
    }

    override fun onResume() {
        super.onResume()
        FloatingBallController.hide()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            FloatingBallController.show(applicationContext)
        }
    }

    private fun startVpnService(allowedPackages: ArrayList<String>) {
        val intent = Intent(this, MuerzhiVpnService::class.java).apply {
            action = MuerzhiVpnService.ACTION_START
            if (allowedPackages.isNotEmpty()) {
                putStringArrayListExtra(MuerzhiVpnService.EXTRA_ALLOWED_PACKAGES, allowedPackages)
            }
        }
        startForegroundService(intent)
    }

    private fun installCaCertificate() {
        if (!NativeBridge.isLoaded) {
            Toast.makeText(this, "Rust 内核未加载 (需先编译 libmuerzhi_core.so)", Toast.LENGTH_SHORT).show()
            return
        }
        val pem = NativeBridge.nativeGetCaPem()
        if (pem.isBlank()) {
            Toast.makeText(this, "CA 证书尚未初始化", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = KeyChain.createInstallIntent().apply {
            putExtra(KeyChain.EXTRA_NAME, "MUERZHI Root CA")
            putExtra(KeyChain.EXTRA_CERTIFICATE, pem.toByteArray(Charsets.UTF_8))
        }
        startActivity(intent)
    }
}

/**
 * Apple Liquid Glass surface: translucent white fill, specular highlight border, and soft ambient elevation.
 */
@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    fillColor: Color = MuerzhiColors.GlassFill,
    elevation: Dp = 10.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val borderBrush = remember {
        Brush.linearGradient(
            colors = listOf(
                MuerzhiColors.GlassBorderTop,
                Color.White.copy(alpha = 0.55f),
                MuerzhiColors.GlassBorderBottom
            )
        )
    }

    Box(
        modifier = modifier
            .shadow(
                elevation = elevation,
                shape = shape,
                ambientColor = MuerzhiColors.LogoAmber.copy(alpha = 0.22f),
                spotColor = MuerzhiColors.LogoBrown.copy(alpha = 0.14f)
            )
            .clip(shape)
            .background(fillColor)
            .border(width = 1.dp, brush = borderBrush, shape = shape),
        content = content
    )
}

@Composable
fun MuerzhiLiquidGlassScreen(
    previewCaptureId: Long?,
    onConsumePreviewCaptureId: () -> Unit,
    onToggleCapture: (Boolean, List<InstalledAppInfo>) -> Unit,
    onUpdatePackages: (List<InstalledAppInfo>) -> Unit,
    onInstallCa: () -> Unit
) {
    val context = LocalContext.current
    var isRunning by remember { mutableStateOf(MuerzhiVpnService.isRunning) }
    var isProxyHealthy by remember { mutableStateOf(false) }
    var isCaInstalled by remember { mutableStateOf(false) }
    var hasOverlayPermission by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var floatingEnabled by remember { mutableStateOf(FloatingBallController.isEnabled(context)) }
    var showOverlayPrompt by remember { mutableStateOf(false) }
    var overlayPromptDismissed by remember { mutableStateOf(false) }
    var uptimeSec by remember { mutableLongStateOf(0L) }
    var filterText by remember { mutableStateOf("") }
    var activeChip by remember { mutableStateOf("全部") }
    var selectedApps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }
    var showAppPicker by remember { mutableStateOf(false) }
    var showGuide by remember { mutableStateOf(false) }
    var showCertSheet by remember { mutableStateOf(false) }
    var showLogSheet by remember { mutableStateOf(false) }
    var showBypassSheet by remember { mutableStateOf(false) }
    var bypassRuleCount by remember { mutableIntStateOf(0) }
    var installedApps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }
    var captures by remember { mutableStateOf<List<CaptureItem>>(emptyList()) }
    var tlsFailedUids by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var selectedItem by remember { mutableStateOf<CaptureItem?>(null) }

    val updaterScope = rememberCoroutineScope()
    var availableRelease by remember { mutableStateOf<ReleaseInfo?>(null) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var isDownloadingUpdate by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf(0f) }
    var downloadedApkFile by remember { mutableStateOf<java.io.File?>(null) }
    var needInstallPermission by remember { mutableStateOf(false) }
    var updateError by remember { mutableStateOf<String?>(null) }
    var updateFallbackUrl by remember { mutableStateOf(AppUpdater.releasesPageUrl()) }

    fun triggerManualUpdateCheck() {
        if (isCheckingUpdate || isDownloadingUpdate) {
            showUpdateDialog = true
            return
        }
        if (availableRelease != null) {
            updateError = null
            showUpdateDialog = true
            return
        }
        isCheckingUpdate = true
        updateError = null
        showUpdateDialog = true
        updaterScope.launch {
            when (val res = AppUpdater.checkForUpdate()) {
                is UpdateCheckResult.UpdateAvailable -> {
                    availableRelease = res.release
                    updateFallbackUrl = res.release.htmlUrl
                }
                is UpdateCheckResult.UpToDate -> {
                    showUpdateDialog = false
                    Toast.makeText(
                        context,
                        "当前已是最新版本 v${res.currentVersion}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                is UpdateCheckResult.Error -> {
                    updateError = res.message
                    updateFallbackUrl = res.fallbackUrl
                }
            }
            isCheckingUpdate = false
        }
    }

    LaunchedEffect(Unit) {
        if (AppUpdater.shouldAutoCheck(context)) {
            AppUpdater.markAutoChecked(context)
            val res = AppUpdater.checkForUpdate()
            if (res is UpdateCheckResult.UpdateAvailable) {
                availableRelease = res.release
                updateFallbackUrl = res.release.htmlUrl
                if (!AppUpdater.isVersionIgnored(context, res.release.versionName)) {
                    showUpdateDialog = true
                }
            }
        }
    }

    LaunchedEffect(previewCaptureId, captures) {
        if (previewCaptureId != null) {
            val found = captures.firstOrNull { it.id == previewCaptureId }
                ?: if (NativeBridge.isLoaded) {
                    NativeBridge.listCaptures(limit = 500).firstOrNull { it.id == previewCaptureId }
                } else {
                    null
                }
            if (found != null) {
                selectedItem = found
                onConsumePreviewCaptureId()
            }
        }
    }

    LaunchedEffect(Unit) {
        installedApps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            pm.getInstalledApplications(PackageManager.GET_META_DATA)
                .filter { it.packageName != context.packageName }
                .map { info ->
                    val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    val label = runCatching { pm.getApplicationLabel(info).toString() }
                        .getOrDefault(info.packageName)
                    val (supportLevel, supportReason) = analyzeAppCaptureSupport(info)
                    InstalledAppInfo(
                        uid = info.uid,
                        packageName = info.packageName,
                        appName = label,
                        isSystem = isSys,
                        supportLevel = supportLevel,
                        supportReason = supportReason
                    )
                }
                .sortedWith(compareBy<InstalledAppInfo> { it.isSystem }.thenBy { it.appName.lowercase() })
        }
    }

    val uidToAppMap = remember(installedApps) {
        installedApps.associateBy { it.uid }
    }

    LaunchedEffect(filterText) {
        while (true) {
            isRunning = MuerzhiVpnService.isRunning
            hasOverlayPermission = Settings.canDrawOverlays(context)
            floatingEnabled = FloatingBallController.isEnabled(context)
            isProxyHealthy = NativeBridge.isLoaded && NativeBridge.nativeIsProxyActive()
            if (NativeBridge.isLoaded) {
                val pem = NativeBridge.nativeGetCaPem()
                isCaInstalled = withContext(Dispatchers.IO) { isCaCertificateInstalled(pem) }
                captures = NativeBridge.listCaptures(limit = 300, filter = filterText)
                tlsFailedUids = NativeBridge.getTlsFailedUids()
                bypassRuleCount = BypassRuleStore.getManualDomains(context).size +
                    NativeBridge.getAutoBypassDomains().size
            }
            uptimeSec = if (isRunning && MuerzhiVpnService.startedAtMs > 0L) {
                (System.currentTimeMillis() - MuerzhiVpnService.startedAtMs) / 1000L
            } else {
                0L
            }
            delay(500)
        }
    }

    val selectedUids = remember(selectedApps) {
        selectedApps.map { it.uid }.toSet()
    }

    val displayedCaptures = remember(captures, activeChip, selectedUids, filterText, uidToAppMap) {
        val query = filterText.trim().lowercase()
        captures
            .asSequence()
            .filter { item ->
                selectedUids.isEmpty() || item.uid in selectedUids
            }
            .filter { item ->
                when (activeChip) {
                    "HTTPS" -> item.protocol.equals("HTTPS", ignoreCase = true)
                    "HTTP" -> item.protocol.equals("HTTP", ignoreCase = true)
                    "透传" -> item.isBypass || item.isTlsFailure
                    "媒体" -> item.isImage || item.isVideo
                    "2xx" -> item.status in 200..299
                    "4xx/5xx" -> item.status >= 400
                    else -> true
                }
            }
            .filter { item ->
                if (query.isEmpty()) {
                    true
                } else {
                    val app = uidToAppMap[item.uid]
                    item.fullUrl.lowercase().contains(query) ||
                        item.method.lowercase().contains(query) ||
                        item.status.toString().contains(query) ||
                        (app?.appName?.lowercase()?.contains(query) == true) ||
                        (app?.packageName?.lowercase()?.contains(query) == true) ||
                        item.reqHeaders.any { (k, v) ->
                            k.lowercase().contains(query) || v.lowercase().contains(query)
                        }
                }
            }
            .toList()
    }

    val statusDotColor = when {
        !NativeBridge.isLoaded -> MuerzhiColors.StatusError
        isRunning && isProxyHealthy -> MuerzhiColors.StatusSuccess
        isRunning && !isProxyHealthy -> MuerzhiColors.StatusError
        else -> MuerzhiColors.LogoAmber
    }
    val statusText = when {
        !NativeBridge.isLoaded -> "异常 · 内核未加载"
        isRunning && isProxyHealthy -> {
            val mins = uptimeSec / 60
            val secs = uptimeSec % 60
            val timeStr = "%02d:%02d".format(mins, secs)
            val lockInfo = if (MuerzhiVpnService.lockedPackages.isNotEmpty()) " · 仅抓指定应用" else ""
            "正常运行中 · 端口 ${MuerzhiVpnService.activePort} · $timeStr$lockInfo"
        }
        isRunning && !isProxyHealthy -> "异常 · 代理端口未响应"
        else -> "待机中 · 内核就绪"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(MuerzhiColors.CanvasTop, MuerzhiColors.CanvasBottom)
                )
            )
    ) {
        // Ambient luminous golden-yellow blobs behind glass layers for Liquid Glass refraction
        Box(
            modifier = Modifier
                .size(280.dp)
                .offset(x = (-60).dp, y = (-30).dp)
                .blur(70.dp)
                .background(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            MuerzhiColors.LogoAmber.copy(alpha = 0.34f),
                            Color.Transparent
                        )
                    ),
                    shape = CircleShape
                )
        )
        Box(
            modifier = Modifier
                .size(320.dp)
                .align(Alignment.TopEnd)
                .offset(x = 90.dp, y = 140.dp)
                .blur(80.dp)
                .background(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            MuerzhiColors.LogoCream.copy(alpha = 0.65f),
                            Color.Transparent
                        )
                    ),
                    shape = CircleShape
                )
        )
        Box(
            modifier = Modifier
                .size(260.dp)
                .align(Alignment.BottomCenter)
                .offset(y = 80.dp)
                .blur(75.dp)
                .background(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            MuerzhiColors.LogoAmber.copy(alpha = 0.28f),
                            Color.Transparent
                        )
                    ),
                    shape = CircleShape
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            // Floating Liquid Glass Top Header (2-row layout so status never truncates)
            LiquidGlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(26.dp),
                fillColor = MuerzhiColors.GlassFillStrong,
                elevation = 12.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    var showMoreMenu by remember { mutableStateOf(false) }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Image(
                            painter = painterResource(id = R.mipmap.ic_launcher),
                            contentDescription = "MUERZHI  扒手 Logo",
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MuerzhiColors.LogoCream.copy(alpha = 0.45f))
                                .padding(2.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "MUERZHI  扒手",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = MuerzhiColors.TextPrimary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        GlassIconButton(
                            onClick = { showGuide = true },
                            icon = Icons.AutoMirrored.Rounded.HelpOutline,
                            contentDescription = "使用指南",
                            tint = MuerzhiColors.LogoAmberDeep
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        GlassIconButton(
                            onClick = {
                                if (NativeBridge.isLoaded) NativeBridge.nativeClearCaptures()
                                captures = emptyList()
                            },
                            icon = Icons.Rounded.DeleteOutline,
                            contentDescription = "清空记录",
                            tint = MuerzhiColors.TextSecondary
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Box {
                            GlassIconButton(
                                onClick = { showMoreMenu = true },
                                icon = Icons.Rounded.MoreVert,
                                contentDescription = "更多功能",
                                tint = MuerzhiColors.TextPrimary
                            )
                            if (availableRelease != null) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 2.dp, end = 2.dp)
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(MuerzhiColors.StatusSuccess)
                                )
                            }
                            DropdownMenu(
                                expanded = showMoreMenu,
                                onDismissRequest = { showMoreMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (isCaInstalled) "CA 证书管理（已安装）" else "CA 证书管理（未安装）",
                                            fontSize = 14.sp
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Security,
                                            contentDescription = null,
                                            tint = if (isCaInstalled) MuerzhiColors.StatusSuccess else MuerzhiColors.StatusError
                                        )
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        showCertSheet = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (bypassRuleCount > 0) "防断网旁路规则（${bypassRuleCount}条）" else "防断网旁路规则",
                                            fontSize = 14.sp
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.SwapHoriz,
                                            contentDescription = null,
                                            tint = MuerzhiColors.LogoAmberDeep
                                        )
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        showBypassSheet = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        val active = hasOverlayPermission && floatingEnabled
                                        Text(
                                            text = if (active) "后台悬浮球（已开启）" else "后台悬浮球（已关闭）",
                                            fontSize = 14.sp
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.PictureInPictureAlt,
                                            contentDescription = null,
                                            tint = if (hasOverlayPermission && floatingEnabled) MuerzhiColors.StatusSuccess else MuerzhiColors.TextSecondary
                                        )
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        if (!Settings.canDrawOverlays(context)) {
                                            openOverlayPermissionSettings(context)
                                        } else {
                                            val next = !floatingEnabled
                                            FloatingBallController.setEnabled(context, next)
                                            floatingEnabled = next
                                            Toast.makeText(
                                                context,
                                                if (next) "后台悬浮球已开启" else "后台悬浮球已关闭",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("运行日志", fontSize = 14.sp) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.BugReport,
                                            contentDescription = null,
                                            tint = MuerzhiColors.LogoBrown
                                        )
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        showLogSheet = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (availableRelease != null) "检查更新（发现新版本）" else "检查更新",
                                            fontSize = 14.sp
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.SystemUpdate,
                                            contentDescription = null,
                                            tint = if (availableRelease != null) MuerzhiColors.StatusSuccess else MuerzhiColors.TextSecondary
                                        )
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        triggerManualUpdateCheck()
                                    }
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Full-width status + CA cert status strip
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(statusDotColor)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = statusText,
                            fontSize = 11.sp,
                            color = MuerzhiColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        val bgCaptureActive = hasOverlayPermission && floatingEnabled
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    if (bgCaptureActive) MuerzhiColors.StatusSuccess.copy(alpha = 0.14f)
                                    else MuerzhiColors.LogoAmber.copy(alpha = 0.16f)
                                )
                                .clickable {
                                    if (!bgCaptureActive) {
                                        FloatingBallController.setEnabled(context, true)
                                        floatingEnabled = true
                                        if (!Settings.canDrawOverlays(context)) {
                                            openOverlayPermissionSettings(context)
                                        } else {
                                            Toast.makeText(
                                                context,
                                                "已开启后台抓包悬浮球，切到后台自动显示",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    } else {
                                        FloatingBallController.setEnabled(context, false)
                                        floatingEnabled = false
                                        Toast.makeText(
                                            context,
                                            "已关闭后台抓包悬浮球",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = if (bgCaptureActive) "✓ 后台抓包" else "开启后台抓包",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (bgCaptureActive) MuerzhiColors.StatusSuccess else MuerzhiColors.LogoAmberDeep
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    if (isCaInstalled) MuerzhiColors.StatusSuccess.copy(alpha = 0.14f)
                                    else MuerzhiColors.StatusError.copy(alpha = 0.14f)
                                )
                                .clickable { showCertSheet = true }
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = if (isCaInstalled) "✓ 证书已装" else "⚠ 未装证书",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isCaInstalled) MuerzhiColors.StatusSuccess else MuerzhiColors.StatusError
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Liquid Glass Pill Search Bar (searches full URL, query params, headers, app name)
            LiquidGlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = CircleShape,
                fillColor = MuerzhiColors.GlassFill,
                elevation = 6.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MuerzhiColors.LogoAmberDeep,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (filterText.isEmpty()) {
                            Text(
                                text = "搜索完整链接、参数、软件名...",
                                color = MuerzhiColors.TextSecondary.copy(alpha = 0.7f),
                                fontSize = 14.sp
                            )
                        }
                        BasicTextField(
                            value = filterText,
                            onValueChange = { filterText = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = MuerzhiColors.TextPrimary,
                                fontSize = 14.sp
                            ),
                            cursorBrush = SolidColor(MuerzhiColors.LogoAmberDeep),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (filterText.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "清除",
                            tint = MuerzhiColors.TextSecondary,
                            modifier = Modifier
                                .size(18.dp)
                                .clickable { filterText = "" }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Pinned App Category Pill + Scrollable Protocol/Media/Status Filter Pills
            val chips = listOf("全部", "媒体", "HTTPS", "HTTP", "透传", "2xx", "4xx/5xx")
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val appSelected = selectedApps.isNotEmpty()
                val appPillLabel = when (selectedApps.size) {
                    0 -> "全部软件"
                    1 -> "仅: ${selectedApps.first().appName}"
                    else -> "已选 ${selectedApps.size} 个软件"
                }
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (appSelected) MuerzhiColors.LogoBrown else MuerzhiColors.GlassFillStrong)
                        .border(
                            width = 1.dp,
                            color = if (appSelected) MuerzhiColors.LogoAmber else MuerzhiColors.GlassBorderTop,
                            shape = CircleShape
                        )
                        .clickable { showAppPicker = true }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (selectedApps.size == 1) {
                        AppIcon(
                            packageName = selectedApps.first().packageName,
                            size = 15.dp,
                            cornerRadius = 4.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Apps,
                            contentDescription = null,
                            tint = if (appSelected) MuerzhiColors.LogoCream else MuerzhiColors.LogoAmberDeep,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = appPillLabel,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (appSelected) Color.White else MuerzhiColors.TextPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 110.dp)
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = if (appSelected) MuerzhiColors.LogoCream else MuerzhiColors.TextSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    chips.forEach { label ->
                        val selected = activeChip == label
                        val bgColor by animateColorAsState(
                            targetValue = if (selected) MuerzhiColors.LogoAmber else MuerzhiColors.GlassFill,
                            label = "chipBg"
                        )
                        val textColor by animateColorAsState(
                            targetValue = if (selected) Color.White else MuerzhiColors.TextPrimary,
                            label = "chipText"
                        )
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(bgColor)
                                .border(
                                    width = 1.dp,
                                    color = if (selected) MuerzhiColors.LogoAmberDeep.copy(alpha = 0.4f)
                                    else MuerzhiColors.GlassBorderTop,
                                    shape = CircleShape
                                )
                                .clickable { activeChip = label }
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = textColor,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            if (NativeBridge.isLoaded && !isCaInstalled) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFFFFF0D9))
                        .border(1.dp, MuerzhiColors.LogoAmber.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                        .clickable { showCertSheet = true }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = MuerzhiColors.LogoAmberDeep,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "未检测到 CA 证书，HTTPS 将无法解密。点击导出并安装 →",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MuerzhiColors.LogoBrown,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Main Capture List or Empty Hero Card
            if (displayedCaptures.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(bottom = 96.dp),
                    contentAlignment = Alignment.Center
                ) {
                    LiquidGlassCard(
                        modifier = Modifier.fillMaxWidth(0.9f),
                        shape = RoundedCornerShape(30.dp),
                        fillColor = MuerzhiColors.GlassFillStrong,
                        elevation = 14.dp
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Image(
                                painter = painterResource(id = R.mipmap.ic_launcher),
                                contentDescription = "MUERZHI  扒手",
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(MuerzhiColors.LogoCream.copy(alpha = 0.35f))
                                    .padding(6.dp)
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = if (NativeBridge.isLoaded) "暂无匹配抓包记录" else "内核未加载",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = MuerzhiColors.TextPrimary
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = if (NativeBridge.isLoaded)
                                    "可点击「全部软件」只抓特定应用或按软件分类；\n点击右上角「?」可查看完整使用指南。"
                                else
                                    "未检测到 libmuerzhi_core.so，请先编译原生内核。",
                                fontSize = 13.sp,
                                color = MuerzhiColors.TextSecondary,
                                lineHeight = 19.sp
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 104.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(displayedCaptures, key = { it.id }) { item ->
                        CaptureGlassRow(
                            item = item,
                            appName = uidToAppMap[item.uid]?.appName,
                            onClick = { selectedItem = item }
                        )
                    }
                }
            }
        }

        // Floating Apple Liquid Glass Bottom Control Dock
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = 16.dp)
        ) {
            LiquidGlassCard(
                shape = CircleShape,
                fillColor = MuerzhiColors.GlassFillStrong,
                elevation = 16.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.padding(horizontal = 10.dp)) {
                        Text(
                            text = "${displayedCaptures.size} 条请求",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MuerzhiColors.TextSecondary
                        )
                    }

                    val btnColor by animateColorAsState(
                        targetValue = if (isRunning) MuerzhiColors.StatusError else MuerzhiColors.LogoAmber,
                        label = "dockBtn"
                    )
                    Surface(
                        onClick = {
                            if (!isRunning && !Settings.canDrawOverlays(context) && !overlayPromptDismissed) {
                                showOverlayPrompt = true
                            } else {
                                onToggleCapture(isRunning, selectedApps)
                            }
                        },
                        shape = CircleShape,
                        color = btnColor,
                        shadowElevation = 6.dp,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.55f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (isRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = when {
                                    isRunning -> "停止抓包"
                                    selectedApps.size == 1 -> "只抓此软件"
                                    selectedApps.size > 1 -> "抓选定(${selectedApps.size})"
                                    else -> "开始抓包"
                                },
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAppPicker) {
        AppCategorySheet(
            apps = installedApps,
            captures = captures,
            tlsFailedUids = tlsFailedUids,
            selectedApps = selectedApps,
            onOpenBypass = {
                showAppPicker = false
                showBypassSheet = true
            },
            onConfirmSelection = { apps ->
                val changed = apps.map { it.packageName }.toSet() != selectedApps.map { it.packageName }.toSet()
                selectedApps = apps
                showAppPicker = false
                if (isRunning && changed) {
                    onUpdatePackages(apps)
                    Toast.makeText(
                        context,
                        if (apps.isEmpty()) "已自动切换为抓取全部软件" else "已自动切换为仅抓选定软件",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            },
            onDismiss = { showAppPicker = false }
        )
    }

    if (showGuide) {
        UserGuideSheet(onDismiss = { showGuide = false })
    }

    if (showCertSheet) {
        CertManagerSheet(
            isCaInstalled = isCaInstalled,
            onDirectInstall = onInstallCa,
            onOpenBypass = {
                showCertSheet = false
                showBypassSheet = true
            },
            onDismiss = { showCertSheet = false }
        )
    }

    if (showLogSheet) {
        LogViewerSheet(onDismiss = { showLogSheet = false })
    }

    if (showBypassSheet) {
        BypassManagerSheet(onDismiss = { showBypassSheet = false })
    }

    if (showUpdateDialog) {
        AppUpdateDialog(
            currentVersion = BuildConfig.VERSION_NAME,
            release = availableRelease,
            isChecking = isCheckingUpdate,
            isDownloading = isDownloadingUpdate,
            downloadProgress = downloadProgress,
            downloadedApk = downloadedApkFile,
            needInstallPermission = needInstallPermission,
            errorMessage = updateError,
            fallbackUrl = updateFallbackUrl,
            onStartDownload = { release ->
                isDownloadingUpdate = true
                downloadProgress = 0f
                updateError = null
                needInstallPermission = false
                updaterScope.launch {
                    when (val dl = AppUpdater.downloadApk(context, release) { p ->
                        downloadProgress = p
                    }) {
                        is DownloadResult.Success -> {
                            downloadedApkFile = dl.apkFile
                            isDownloadingUpdate = false
                            if (AppUpdater.isApkSignatureCompatible(context, dl.apkFile) == false) {
                                updateError = "当前版本与新版本签名不同（如调试版升级正式版），无法直接覆盖。请先卸载旧版后再安装。"
                            } else if (AppUpdater.canInstallPackages(context)) {
                                AppUpdater.installApk(context, dl.apkFile)
                            } else {
                                needInstallPermission = true
                            }
                        }
                        is DownloadResult.Failure -> {
                            isDownloadingUpdate = false
                            updateError = dl.message
                            updateFallbackUrl = dl.fallbackUrl
                        }
                    }
                }
            },
            onInstallApk = { apkFile ->
                if (AppUpdater.isApkSignatureCompatible(context, apkFile) == false) {
                    updateError = "当前版本与新版本签名不同（如调试版升级正式版），无法直接覆盖。请先卸载旧版后再安装。"
                } else if (AppUpdater.canInstallPackages(context)) {
                    needInstallPermission = false
                    if (!AppUpdater.installApk(context, apkFile)) {
                        updateError = "无法调起系统安装器，请尝试通过浏览器下载安装"
                    }
                } else {
                    needInstallPermission = true
                    context.startActivity(AppUpdater.buildInstallPermissionIntent(context))
                }
            },
            onOpenInstallPermission = {
                context.startActivity(AppUpdater.buildInstallPermissionIntent(context))
            },
            onOpenBrowser = { url ->
                AppUpdater.openUrlInBrowser(context, url)
            },
            onIgnoreVersion = { ver ->
                AppUpdater.ignoreVersion(context, ver)
                showUpdateDialog = false
            },
            onDismiss = {
                if (!isDownloadingUpdate) {
                    showUpdateDialog = false
                }
            }
        )
    }

    if (showOverlayPrompt) {
        AlertDialog(
            onDismissRequest = { showOverlayPrompt = false },
            containerColor = Color(0xFFFFFDF9),
            title = {
                Text(
                    text = "开启后台悬浮球",
                    fontWeight = FontWeight.Bold,
                    color = MuerzhiColors.TextPrimary
                )
            },
            text = {
                Text(
                    text = "授予「显示在其他应用上层」权限后，切到其他软件时 MUERZHI  扒手 会自动以悬浮球形式出现，方便随时点回查看抓包。",
                    fontSize = 13.sp,
                    color = MuerzhiColors.TextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showOverlayPrompt = false
                        openOverlayPermissionSettings(context)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MuerzhiColors.LogoAmber)
                ) {
                    Text("去授权", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showOverlayPrompt = false
                        overlayPromptDismissed = true
                        onToggleCapture(isRunning, selectedApps)
                    }
                ) {
                    Text("暂不，直接抓包", color = MuerzhiColors.TextSecondary)
                }
            }
        )
    }

    selectedItem?.let { item ->
        CaptureDetailSheet(
            item = item,
            appInfo = uidToAppMap[item.uid],
            allCaptures = captures,
            onDismiss = { selectedItem = null }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CertManagerSheet(
    isCaInstalled: Boolean,
    onDirectInstall: () -> Unit,
    onOpenBypass: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var exportedPath by remember { mutableStateOf<String?>(null) }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFAFFFDF9),
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "CA 证书管理与安装",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = MuerzhiColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(
                            if (isCaInstalled) MuerzhiColors.StatusSuccess.copy(alpha = 0.14f)
                            else MuerzhiColors.StatusError.copy(alpha = 0.14f)
                        )
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (isCaInstalled) "✓ 已安装" else "⚠ 未安装",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isCaInstalled) MuerzhiColors.StatusSuccess else MuerzhiColors.StatusError
                    )
                }
            }

            Text(
                text = "Android 11 及以上系统出于安全限制，通常禁止弹窗直接安装证书。请先点击下方「导出证书文件」，再到系统「设置 -> 安全 -> 加密与凭据 -> 安装证书 -> CA 证书」中选择导出的 MUERZHI_CA.crt。",
                fontSize = 13.sp,
                color = MuerzhiColors.TextSecondary,
                lineHeight = 19.sp
            )

            Button(
                onClick = {
                    val path = exportCaCertificateToDownloads(context)
                    if (path != null) {
                        exportedPath = path
                    }
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = MuerzhiColors.LogoAmber),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("1. 导出证书文件 (MUERZHI_CA.crt)", color = Color.White, fontWeight = FontWeight.Bold)
            }

            if (exportedPath != null) {
                Text(
                    text = "✓ 已导出至：$exportedPath",
                    fontSize = 12.sp,
                    color = MuerzhiColors.StatusSuccess,
                    fontWeight = FontWeight.Medium
                )
            }

            OutlinedButton(
                onClick = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                    }.onFailure {
                        context.startActivity(Intent(Settings.ACTION_SETTINGS))
                    }
                },
                shape = CircleShape,
                border = BorderStroke(1.dp, MuerzhiColors.LogoAmber),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.Settings, contentDescription = null, tint = MuerzhiColors.LogoAmberDeep, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("2. 打开系统安全设置去安装", color = MuerzhiColors.LogoAmberDeep, fontWeight = FontWeight.SemiBold)
            }

            TextButton(
                onClick = onDirectInstall,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Text("尝试直接弹窗安装（仅旧版安卓/模拟器可用）", fontSize = 12.sp, color = MuerzhiColors.TextSecondary)
            }

            HorizontalDivider(color = MuerzhiColors.LogoCream)

            OutlinedButton(
                onClick = onOpenBypass,
                shape = CircleShape,
                border = BorderStroke(1.dp, MuerzhiColors.LogoCream),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.SwapHoriz, contentDescription = null, tint = MuerzhiColors.LogoAmberDeep, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("未 Root 防断网 · 管理旁路规则", color = MuerzhiColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

private fun isCaCertificateInstalled(expectedPem: String): Boolean {
    if (expectedPem.isBlank()) return false
    return try {
        val ks = KeyStore.getInstance("AndroidCAStore")
        ks.load(null, null)
        val cf = CertificateFactory.getInstance("X.509")
        val expectedCert = cf.generateCertificate(expectedPem.byteInputStream()) as X509Certificate
        val expectedDer = expectedCert.encoded
        val aliases = ks.aliases()
        while (aliases.hasMoreElements()) {
            val alias = aliases.nextElement()
            val cert = ks.getCertificate(alias) as? X509Certificate
            if (cert != null && cert.encoded.contentEquals(expectedDer)) {
                return true
            }
        }
        false
    } catch (_: Exception) {
        false
    }
}

private fun exportCaCertificateToDownloads(context: Context): String? {
    if (!NativeBridge.isLoaded) {
        Toast.makeText(context, "Rust 内核未加载", Toast.LENGTH_SHORT).show()
        return null
    }
    val pem = NativeBridge.nativeGetCaPem()
    if (pem.isBlank()) {
        Toast.makeText(context, "CA 证书尚未初始化", Toast.LENGTH_SHORT).show()
        return null
    }
    val fileName = "MUERZHI_CA.crt"
    return try {
        val bytes = pem.toByteArray(Charsets.UTF_8)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/x-x509-ca-cert")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/MUERZHI")
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore insert failed")
            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "MUERZHI"
            )
            dir.mkdirs()
            File(dir, fileName).writeBytes(bytes)
        }
        val path = "Downloads/MUERZHI/$fileName"
        Toast.makeText(context, "证书已导出到 $path", Toast.LENGTH_LONG).show()
        path
    } catch (e: Exception) {
        Toast.makeText(context, "导出失败: ${e.message}", Toast.LENGTH_SHORT).show()
        null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserGuideSheet(onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFAFFFDF9),
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "MUERZHI  扒手 使用指南",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MuerzhiColors.TextPrimary
            )
            GuideStepCard(
                step = "1",
                title = "查看运行状态",
                desc = "顶部状态栏显示实时健康状态：绿点代表「正常运行中」（VPN 与 Rust 代理均已激活并计时），黄点代表「待机中」，红点表示异常。"
            )
            GuideStepCard(
                step = "2",
                title = "按软件分类 / 只抓特定软件",
                desc = "点击「全部软件」胶囊按钮，可按软件名过滤已抓包记录；选中特定软件后再点「只抓此软件」，VPN 将只接管该软件流量，其他软件不受影响。"
            )
            GuideStepCard(
                step = "3",
                title = "安装 CA 证书解密 HTTPS",
                desc = "点击顶部盾牌图标安装「MUERZHI Root CA」。注：Android 7.0+ 默认仅信任系统证书，部分第三方商业 App 如有证书绑定可能无法解密明文。"
            )
            GuideStepCard(
                step = "4",
                title = "预览图片/视频、复制链接与下载",
                desc = "搜索框支持直接搜链接、参数或软件名。点开任意请求，可在「预览」页直接查看图片、播放视频、提取并复制链接，或点击「下载文件」保存到手机 Downloads/MUERZHI 目录。"
            )
        }
    }
}

@Composable
private fun GuideStepCard(step: String, title: String, desc: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFFFFF8EB))
            .border(1.dp, MuerzhiColors.LogoCream, RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(MuerzhiColors.LogoAmber),
            contentAlignment = Alignment.Center
        ) {
            Text(step, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MuerzhiColors.TextPrimary)
            Spacer(modifier = Modifier.height(4.dp))
            Text(desc, fontSize = 12.sp, color = MuerzhiColors.TextSecondary, lineHeight = 18.sp)
        }
    }
}

private object AppIconCache {
    private val cache = LruCache<String, androidx.compose.ui.graphics.ImageBitmap>(256)

    fun get(packageName: String): androidx.compose.ui.graphics.ImageBitmap? = cache.get(packageName)

    fun put(packageName: String, bitmap: androidx.compose.ui.graphics.ImageBitmap) {
        cache.put(packageName, bitmap)
    }
}

@Composable
private fun AppIcon(
    packageName: String,
    size: Dp = 36.dp,
    cornerRadius: Dp = 10.dp
) {
    val context = LocalContext.current
    val bitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(
        initialValue = AppIconCache.get(packageName),
        key1 = packageName
    ) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val drawable = context.packageManager.getApplicationIcon(packageName)
                    val px = (size.value * context.resources.displayMetrics.density).toInt().coerceIn(48, 144)
                    drawable.toBitmap(width = px, height = px).asImageBitmap().also {
                        AppIconCache.put(packageName, it)
                    }
                }.getOrNull()
            }
        }
    }

    val shape = RoundedCornerShape(cornerRadius)
    val loaded = bitmap
    if (loaded != null) {
        Image(
            bitmap = loaded,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(size)
                .clip(shape)
        )
    } else {
        Box(
            modifier = Modifier
                .size(size)
                .clip(shape)
                .background(MuerzhiColors.LogoCream.copy(alpha = 0.45f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Apps,
                contentDescription = null,
                tint = MuerzhiColors.LogoAmberDeep,
                modifier = Modifier.size(size * 0.55f)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppCategorySheet(
    apps: List<InstalledAppInfo>,
    captures: List<CaptureItem>,
    tlsFailedUids: Set<Int>,
    selectedApps: List<InstalledAppInfo>,
    onOpenBypass: () -> Unit,
    onConfirmSelection: (List<InstalledAppInfo>) -> Unit,
    onDismiss: () -> Unit
) {
    var appQuery by remember { mutableStateOf("") }
    var showSystem by remember { mutableStateOf(false) }
    var supportFilter by remember { mutableStateOf("全部") }
    var draftSelectedPackages by remember(selectedApps) {
        mutableStateOf(selectedApps.map { it.packageName }.toSet())
    }

    val countByUid = remember(captures) {
        captures.groupingBy { it.uid }.eachCount()
    }

    val effectiveApps = remember(apps, tlsFailedUids) {
        apps.map { app ->
            if (app.uid in tlsFailedUids) {
                app.copy(supportLevel = CaptureSupportLevel.UNSUPPORTED, supportReason = "实测握手失败")
            } else {
                app
            }
        }
    }

    val filteredApps = remember(effectiveApps, appQuery, showSystem, supportFilter, countByUid) {
        val q = appQuery.trim().lowercase()
        effectiveApps.filter { app ->
            val matchesSystem = showSystem || !app.isSystem || (countByUid[app.uid] ?: 0) > 0
            val matchesQuery = q.isEmpty() || app.appName.lowercase().contains(q) || app.packageName.lowercase().contains(q)
            val matchesSupport = when (supportFilter) {
                "可抓包" -> app.supportLevel == CaptureSupportLevel.SUPPORTED
                "不支持/受限" -> app.supportLevel != CaptureSupportLevel.SUPPORTED
                else -> true
            }
            matchesSystem && matchesQuery && matchesSupport
        }.sortedByDescending { countByUid[it.uid] ?: 0 }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFAFFFDF9),
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.80f)
                .padding(horizontal = 18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "按软件分类 / 多选抓包",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = MuerzhiColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { showSystem = !showSystem }) {
                    Text(
                        text = if (showSystem) "隐藏系统应用" else "显示系统应用",
                        fontSize = 12.sp,
                        color = MuerzhiColors.LogoAmberDeep
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            LiquidGlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = CircleShape,
                fillColor = Color(0xFFFFF8EB),
                elevation = 2.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MuerzhiColors.LogoAmberDeep,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (appQuery.isEmpty()) {
                            Text("搜索软件名或包名...", fontSize = 13.sp, color = MuerzhiColors.TextSecondary)
                        }
                        BasicTextField(
                            value = appQuery,
                            onValueChange = { appQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(color = MuerzhiColors.TextPrimary, fontSize = 13.sp),
                            cursorBrush = SolidColor(MuerzhiColors.LogoAmberDeep),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("全部", "可抓包", "不支持/受限").forEach { tab ->
                    val active = supportFilter == tab
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (active) MuerzhiColors.LogoAmber else Color(0xFFFFF8EB))
                            .border(
                                1.dp,
                                if (active) MuerzhiColors.LogoAmber else MuerzhiColors.LogoCream,
                                CircleShape
                            )
                            .clickable { supportFilter = tab }
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = tab,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (active) Color.White else MuerzhiColors.TextSecondary
                        )
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(MuerzhiColors.LogoAmber.copy(alpha = 0.14f))
                        .clickable { onOpenBypass() }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "防断网旁路",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MuerzhiColors.LogoAmberDeep
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 12.dp)
            ) {
                item {
                    AppCategoryRow(
                        title = "全部软件",
                        subtitle = "查看并捕获本机所有应用的流量",
                        packageName = null,
                        count = captures.size,
                        selected = draftSelectedPackages.isEmpty(),
                        onClick = { draftSelectedPackages = emptySet() }
                    )
                }
                items(filteredApps, key = { it.packageName }) { app ->
                    val isChecked = app.packageName in draftSelectedPackages
                    AppCategoryRow(
                        title = app.appName,
                        subtitle = app.packageName,
                        packageName = app.packageName,
                        count = countByUid[app.uid] ?: 0,
                        supportLevel = app.supportLevel,
                        supportReason = app.supportReason,
                        selected = isChecked,
                        onClick = {
                            draftSelectedPackages = if (isChecked) {
                                draftSelectedPackages - app.packageName
                            } else {
                                draftSelectedPackages + app.packageName
                            }
                        }
                    )
                }
            }

            HorizontalDivider(color = MuerzhiColors.LogoCream.copy(alpha = 0.7f))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { draftSelectedPackages = emptySet() },
                    enabled = draftSelectedPackages.isNotEmpty(),
                    shape = CircleShape,
                    border = BorderStroke(
                        1.dp,
                        if (draftSelectedPackages.isNotEmpty()) MuerzhiColors.LogoAmber else MuerzhiColors.LogoCream
                    )
                ) {
                    Text(
                        text = "清空 (${draftSelectedPackages.size})",
                        fontSize = 13.sp,
                        color = if (draftSelectedPackages.isNotEmpty()) MuerzhiColors.LogoAmberDeep else MuerzhiColors.TextSecondary
                    )
                }
                Button(
                    onClick = {
                        val chosen = apps.filter { it.packageName in draftSelectedPackages }
                        onConfirmSelection(chosen)
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MuerzhiColors.LogoAmber,
                        contentColor = Color.White
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = if (draftSelectedPackages.isEmpty()) "确定 (全部软件)"
                        else "确定 (已选 ${draftSelectedPackages.size} 个)",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun AppCategoryRow(
    title: String,
    subtitle: String,
    packageName: String?,
    count: Int,
    supportLevel: CaptureSupportLevel? = null,
    supportReason: String? = null,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) MuerzhiColors.LogoCream.copy(alpha = 0.55f) else Color.White)
            .border(
                width = 1.dp,
                color = if (selected) MuerzhiColors.LogoAmber else MuerzhiColors.LogoCream.copy(alpha = 0.6f),
                shape = RoundedCornerShape(18.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (packageName != null) {
            AppIcon(packageName = packageName, size = 36.dp, cornerRadius = 10.dp)
        } else {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MuerzhiColors.LogoAmber.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Apps,
                    contentDescription = null,
                    tint = MuerzhiColors.LogoAmberDeep,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = MuerzhiColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = MuerzhiColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (supportLevel != null && !supportReason.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(3.dp))
                val (badgeBg, badgeFg, prefix) = when (supportLevel) {
                    CaptureSupportLevel.SUPPORTED -> Triple(
                        MuerzhiColors.StatusSuccess.copy(alpha = 0.12f),
                        MuerzhiColors.StatusSuccess,
                        "✓ "
                    )
                    CaptureSupportLevel.LIMITED -> Triple(
                        MuerzhiColors.LogoAmber.copy(alpha = 0.16f),
                        MuerzhiColors.LogoAmberDeep,
                        "⚠ "
                    )
                    CaptureSupportLevel.UNSUPPORTED -> Triple(
                        MuerzhiColors.StatusError.copy(alpha = 0.12f),
                        MuerzhiColors.StatusError,
                        "✕ "
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(badgeBg)
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "$prefix$supportReason",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeFg
                    )
                }
            }
        }
        if (count > 0) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(MuerzhiColors.LogoAmber.copy(alpha = 0.18f))
                    .padding(horizontal = 9.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "$count",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = MuerzhiColors.LogoAmberDeep
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
        }
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(if (selected) MuerzhiColors.LogoAmberDeep else Color.Transparent)
                .border(
                    width = 1.5.dp,
                    color = if (selected) MuerzhiColors.LogoAmberDeep else MuerzhiColors.TextSecondary.copy(alpha = 0.4f),
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun GlassIconButton(
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    tint: Color
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.72f))
            .border(1.dp, Color.White.copy(alpha = 0.9f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
fun CaptureGlassRow(item: CaptureItem, appName: String?, onClick: () -> Unit) {
    val statusLabel = when {
        item.isBypass -> "直通"
        item.isTlsFailure -> "已旁路"
        item.status > 0 -> item.status.toString()
        else -> "-"
    }
    val statusColor = when {
        item.isBypass -> MuerzhiColors.StatusSuccess
        item.isTlsFailure -> MuerzhiColors.LogoAmberDeep
        item.status in 200..299 -> MuerzhiColors.StatusSuccess
        item.status in 300..399 -> MuerzhiColors.StatusRedirect
        item.status in 400..599 -> MuerzhiColors.StatusError
        else -> MuerzhiColors.TextSecondary
    }

    LiquidGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(22.dp),
        fillColor = MuerzhiColors.GlassFill,
        elevation = 6.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.width(58.dp),
                horizontalAlignment = Alignment.Start
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MuerzhiColors.LogoCream.copy(alpha = 0.65f))
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = item.method,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = MuerzhiColors.LogoBrown
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = statusLabel,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = statusColor
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = item.host,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = MuerzhiColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (item.isImage) {
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Rounded.Image,
                            contentDescription = "图片",
                            tint = MuerzhiColors.LogoAmberDeep,
                            modifier = Modifier.size(14.dp)
                        )
                    } else if (item.isVideo) {
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Rounded.Videocam,
                            contentDescription = "视频",
                            tint = MuerzhiColors.LogoAmberDeep,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    if (!appName.isNullOrBlank()) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(MuerzhiColors.LogoAmber.copy(alpha = 0.16f))
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = appName,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                color = MuerzhiColors.LogoAmberDeep,
                                maxLines = 1
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = item.path,
                    fontSize = 12.sp,
                    color = MuerzhiColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${item.latencyMs}ms",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = MuerzhiColors.LogoAmberDeep
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${item.resSize}B",
                    fontSize = 11.sp,
                    color = MuerzhiColors.TextSecondary
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureDetailSheet(
    item: CaptureItem,
    appInfo: InstalledAppInfo?,
    allCaptures: List<CaptureItem>,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var tabIndex by remember { mutableIntStateOf(0) }
    var videoPlayError by remember(item.id) { mutableStateOf<String?>(null) }
    var showDecryptDialog by remember { mutableStateOf(false) }
    var decodeKeyInput by remember(item.id) { mutableStateOf("") }
    var isDecrypting by remember(item.id) { mutableStateOf(false) }
    var decryptedVideoFile by remember(item.id) { mutableStateOf<File?>(null) }
    val coroutineScope = rememberCoroutineScope()

    val reqBody = remember(item.id) {
        item.reqBodyRef?.let { NativeBridge.nativeReadPayloadText(it.offset, it.len) } ?: ""
    }
    val resBytes = remember(item.id) {
        item.resBodyRef?.let {
            if (NativeBridge.isLoaded) NativeBridge.nativeReadPayloadBytes(it.offset, it.len) else ByteArray(0)
        } ?: ByteArray(0)
    }
    val mergedVideo by produceState<MergedVideoResult?>(initialValue = null, key1 = item.id) {
        if (item.isVideo) {
            value = withContext(Dispatchers.IO) {
                mergeVideoSegments(context, item, allCaptures, resBytes)
            }
        }
    }
    val resBodyText = remember(item.id, resBytes) {
        if (item.isImage || item.isVideo) "" else String(resBytes, Charsets.UTF_8)
    }
    val extractedLinks = remember(item.id, resBodyText) {
        val regex = Regex("""https?://[^\s"'<>\\]+""")
        val found = LinkedHashSet<String>()
        found.add(item.fullSchemeUrl)
        regex.findAll(resBodyText).take(30).forEach { found.add(it.value) }
        found.toList()
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFAFFFDF9),
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                .padding(horizontal = 18.dp)
        ) {
            if (appInfo != null) {
                Text(
                    text = "${appInfo.appName} (${appInfo.packageName})",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MuerzhiColors.LogoAmberDeep
                )
                Spacer(modifier = Modifier.height(4.dp))
            }
            Text(
                text = "${item.method} ${item.fullSchemeUrl}",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = MuerzhiColors.TextPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Copy Link & Download Action Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { copyToClipboard(context, item.fullSchemeUrl) },
                    shape = CircleShape,
                    border = BorderStroke(1.dp, MuerzhiColors.LogoAmber),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        tint = MuerzhiColors.LogoAmberDeep,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("复制链接", color = MuerzhiColors.LogoAmberDeep, fontSize = 13.sp)
                }

                Button(
                    onClick = {
                        val merged = mergedVideo
                        val decFile = decryptedVideoFile
                        if (item.isVideo && decFile != null && decFile.exists() && decFile.length() > 0L) {
                            saveFileToDownloads(context, item, decFile, isMerged = true)
                        } else if (item.isVideo && merged != null && merged.file.exists() && merged.mergedBytes > 0L) {
                            saveFileToDownloads(context, item, merged.file, isMerged = merged.segmentCount > 1)
                        } else if (resBytes.isEmpty()) {
                            Toast.makeText(context, "响应体为空，无可下载内容", Toast.LENGTH_SHORT).show()
                        } else {
                            saveBytesToDownloads(context, item, resBytes)
                        }
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = MuerzhiColors.LogoAmber),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("下载内容", color = Color.White, fontSize = 13.sp)
                }
            }

            val cleanHost = remember(item.host) { BypassRuleStore.normalizeDomainPattern(item.host) }
            if (cleanHost.isNotEmpty()) {
                var isManualBypassed by remember(cleanHost) {
                    mutableStateOf(BypassRuleStore.getManualDomains(context).any { it == cleanHost })
                }
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        if (isManualBypassed) {
                            BypassRuleStore.removeManualDomain(context, cleanHost)
                            NativeBridge.removeAutoBypassDomain(cleanHost)
                            isManualBypassed = false
                            Toast.makeText(context, "已恢复对 $cleanHost 的抓包", Toast.LENGTH_SHORT).show()
                        } else {
                            BypassRuleStore.addManualDomain(context, cleanHost)
                            isManualBypassed = true
                            Toast.makeText(context, "已永久旁路 $cleanHost（直通防断网）", Toast.LENGTH_SHORT).show()
                        }
                    },
                    shape = CircleShape,
                    border = BorderStroke(
                        1.dp,
                        if (isManualBypassed) MuerzhiColors.StatusSuccess else MuerzhiColors.LogoCream
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SwapHoriz,
                        contentDescription = null,
                        tint = if (isManualBypassed) MuerzhiColors.StatusSuccess else MuerzhiColors.LogoAmberDeep,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isManualBypassed) "已永久旁路 $cleanHost（点击恢复抓包）" else "旁路此域名 $cleanHost（直通防断网）",
                        fontSize = 12.sp,
                        color = if (isManualBypassed) MuerzhiColors.StatusSuccess else MuerzhiColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Liquid Glass Segmented Pill Switcher: Preview | Request | Response
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .background(MuerzhiColors.LogoCream.copy(alpha = 0.45f))
                    .padding(4.dp)
            ) {
                listOf("预览", "请求", "响应").forEachIndexed { index, title ->
                    val selected = tabIndex == index
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .background(if (selected) Color.White else Color.Transparent)
                            .clickable { tabIndex = index }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = title,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) MuerzhiColors.LogoAmberDeep else MuerzhiColors.TextSecondary
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 14.dp)
            ) {
                when (tabIndex) {
                    0 -> {
                        // Media & Link Preview
                        if (item.isImage && resBytes.isNotEmpty()) {
                            val bmp = remember(item.id) {
                                BitmapFactory.decodeByteArray(resBytes, 0, resBytes.size)
                            }
                            if (bmp != null) {
                                Text("图片预览", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MuerzhiColors.LogoAmberDeep)
                                Spacer(modifier = Modifier.height(8.dp))
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "抓包图片预览",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 320.dp)
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(Color(0xFFFFF8EB))
                                        .border(1.dp, MuerzhiColors.LogoCream, RoundedCornerShape(18.dp))
                                )
                                Spacer(modifier = Modifier.height(14.dp))
                            }
                        } else if (item.isVideo) {
                            val merged = mergedVideo
                            val isLocalComplete = merged != null &&
                                merged.file.exists() &&
                                merged.mergedBytes > 0L &&
                                merged.startsFromZero &&
                                !merged.hasGap &&
                                (merged.totalBytes == null || merged.mergedBytes >= merged.totalBytes)

                            val streamHeaders = remember(item.id) {
                                item.reqHeaders
                                    .filter { (k, _) ->
                                        k.equals("user-agent", true) ||
                                            k.equals("referer", true) ||
                                            k.equals("cookie", true) ||
                                            k.equals("origin", true)
                                    }
                                    .toMap()
                            }

                            Text("视频预览", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MuerzhiColors.LogoAmberDeep)
                            if (merged != null && (merged.segmentCount > 1 || !isLocalComplete)) {
                                Spacer(modifier = Modifier.height(6.dp))
                                val sizeMb = String.format("%.2f MB", merged.mergedBytes / (1024.0 * 1024.0))
                                val totalStr = merged.totalBytes?.let {
                                    String.format(" / %.2f MB", it / (1024.0 * 1024.0))
                                } ?: ""
                                val statusMsg = if (isLocalComplete) {
                                    "共拼接 ${merged.segmentCount} 个分段 · $sizeMb$totalStr (分段已完整拼接)"
                                } else {
                                    "本地仅抓到 ${merged.segmentCount} 个分段 ($sizeMb$totalStr)，已自动切换原链接在线播放"
                                }
                                Text(
                                    text = statusMsg,
                                    fontSize = 11.sp,
                                    color = if (isLocalComplete) MuerzhiColors.StatusSuccess else MuerzhiColors.LogoAmberDeep
                                )
                            }
                            if (decryptedVideoFile != null || videoPlayError != null || item.fullSchemeUrl.contains("encfilekey", true)) {
                                Spacer(modifier = Modifier.height(6.dp))
                                OutlinedButton(
                                    onClick = { showDecryptDialog = true },
                                    enabled = !isDecrypting,
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, MuerzhiColors.LogoAmber),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = if (isDecrypting) "正在下载并解密..." else if (decryptedVideoFile != null) "重新输入 decodeKey 解密" else "输入 decodeKey 解密视频",
                                        fontSize = 12.sp,
                                        color = MuerzhiColors.LogoAmberDeep
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            if (videoPlayError != null) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(MuerzhiColors.StatusError.copy(alpha = 0.08f))
                                        .border(1.dp, MuerzhiColors.StatusError.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
                                        .padding(14.dp)
                                ) {
                                    Text(
                                        text = "播放器无法解码该视频（${videoPlayError}）。如果是微信视频号加密流（encfilekey），可点击上方「输入 decodeKey 解密视频」；或复制链接到外部工具处理。",
                                        fontSize = 12.sp,
                                        color = MuerzhiColors.StatusError
                                    )
                                }
                            } else {
                                val decFile = decryptedVideoFile
                                val playUri = remember(item.id, isLocalComplete, merged, decFile) {
                                    if (decFile != null && decFile.exists()) {
                                        Uri.fromFile(decFile)
                                    } else if (isLocalComplete && merged != null) {
                                        Uri.fromFile(merged.file)
                                    } else {
                                        Uri.parse(item.fullSchemeUrl)
                                    }
                                }
                                key(playUri.toString(), isLocalComplete, decFile?.lastModified()) {
                                    AndroidView(
                                        factory = { ctx ->
                                            VideoView(ctx).apply {
                                                val mc = MediaController(ctx)
                                                mc.setAnchorView(this)
                                                setMediaController(mc)
                                                if (decFile != null && decFile.exists()) {
                                                    AppLogger.i("VideoPreview", "Playing decrypted file: ${decFile.absolutePath} (${decFile.length()} bytes)")
                                                    setVideoPath(decFile.absolutePath)
                                                } else if (isLocalComplete && merged != null) {
                                                    AppLogger.i("VideoPreview", "Playing local merged file: ${merged.file.absolutePath} (${merged.mergedBytes} bytes)")
                                                    setVideoPath(merged.file.absolutePath)
                                                } else {
                                                    AppLogger.i("VideoPreview", "Streaming remote URL: $playUri (headers=${streamHeaders.keys})")
                                                    setVideoURI(playUri, streamHeaders)
                                                }
                                                setOnPreparedListener {
                                                    AppLogger.i("VideoPreview", "Video prepared successfully")
                                                    it.isLooping = false
                                                    start()
                                                }
                                                setOnErrorListener { _, what, extra ->
                                                    AppLogger.e("VideoPreview", "MediaPlayer error what=$what extra=$extra uri=$playUri localComplete=$isLocalComplete")
                                                    if (!isLocalComplete) {
                                                        Thread {
                                                            runCatching {
                                                                val conn = java.net.URL(playUri.toString()).openConnection() as java.net.HttpURLConnection
                                                                conn.requestMethod = "GET"
                                                                conn.connectTimeout = 5000
                                                                conn.readTimeout = 5000
                                                                streamHeaders.forEach { (k, v) -> conn.setRequestProperty(k, v) }
                                                                conn.setRequestProperty("Range", "bytes=0-1023")
                                                                val code = conn.responseCode
                                                                val ctype = conn.contentType
                                                                val firstBytes = conn.inputStream?.readNBytes(16)?.joinToString("") { "%02x".format(it) } ?: ""
                                                                conn.disconnect()
                                                                AppLogger.i("VideoProbe", "HTTP code=$code ctype=$ctype first16Hex=$firstBytes")
                                                            }.onFailure { err ->
                                                                AppLogger.e("VideoProbe", "HTTP probe failed", err)
                                                            }
                                                        }.start()
                                                    }
                                                    videoPlayError = "code=$what/$extra"
                                                    true
                                                }
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(240.dp)
                                            .clip(RoundedCornerShape(18.dp))
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                        }

                        Text("提取的链接 (${extractedLinks.size})", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MuerzhiColors.LogoAmberDeep)
                        Spacer(modifier = Modifier.height(6.dp))
                        extractedLinks.forEach { link ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0xFFFFF8EB))
                                    .border(1.dp, MuerzhiColors.LogoCream, RoundedCornerShape(14.dp))
                                    .clickable { copyToClipboard(context, link) }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = link,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MuerzhiColors.TextPrimary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "复制",
                                    tint = MuerzhiColors.LogoAmberDeep,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }

                        if (!item.isImage && !item.isVideo && resBodyText.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(14.dp))
                            Text("内容预览", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MuerzhiColors.LogoAmberDeep)
                            Spacer(modifier = Modifier.height(6.dp))
                            val prettyText = remember(item.id, resBodyText) {
                                formatJsonIfPossible(resBodyText)
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0xFFFFF8EB))
                                    .border(1.dp, MuerzhiColors.LogoCream, RoundedCornerShape(16.dp))
                                    .padding(12.dp)
                                    .horizontalScroll(rememberScrollState())
                            ) {
                                Text(
                                    text = prettyText,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MuerzhiColors.TextPrimary
                                )
                            }
                        }
                    }

                    1, 2 -> {
                        val headers = if (tabIndex == 1) item.reqHeaders else item.resHeaders
                        val body = if (tabIndex == 1) reqBody else resBodyText.ifEmpty {
                            if (resBytes.isNotEmpty()) "[二进制媒体数据: ${resBytes.size} 字节，请切换到「预览」查看或点击「下载内容」]" else ""
                        }
                        Text("Headers", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MuerzhiColors.LogoAmberDeep)
                        Spacer(modifier = Modifier.height(6.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0xFFFFF8EB))
                                .border(1.dp, MuerzhiColors.LogoCream, RoundedCornerShape(16.dp))
                                .padding(12.dp)
                        ) {
                            if (headers.isEmpty()) {
                                Text("(无)", fontSize = 12.sp, color = MuerzhiColors.TextSecondary)
                            } else {
                                headers.forEach { (k, v) ->
                                    Text(
                                        text = "$k: $v",
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = MuerzhiColors.TextPrimary
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        Text("Body", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MuerzhiColors.LogoAmberDeep)
                        Spacer(modifier = Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0xFFFFF8EB))
                                .border(1.dp, MuerzhiColors.LogoCream, RoundedCornerShape(16.dp))
                                .padding(12.dp)
                                .horizontalScroll(rememberScrollState())
                        ) {
                            Text(
                                text = body.ifEmpty { "(空)" },
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MuerzhiColors.TextPrimary
                            )
                        }
                    }
                }
            }
        }
    }

    if (showDecryptDialog) {
        AlertDialog(
            onDismissRequest = { if (!isDecrypting) showDecryptDialog = false },
            containerColor = Color(0xFFFFFDF9),
            title = {
                Text("输入 decodeKey 解密视频", fontWeight = FontWeight.Bold, color = MuerzhiColors.TextPrimary)
            },
            text = {
                Column {
                    Text(
                        text = "微信视频号仅加密前 128 KB，输入对应的数字 decodeKey 后将通过 ISAAC-64 算法解密并播放。",
                        fontSize = 12.sp,
                        color = MuerzhiColors.TextSecondary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = decodeKeyInput,
                        onValueChange = { decodeKeyInput = it },
                        singleLine = true,
                        placeholder = { Text("例如 1234567890123") }
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val key = decodeKeyInput.trim()
                        if (key.toULongOrNull() == null) {
                            Toast.makeText(context, "请输入有效的数字 decodeKey", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        showDecryptDialog = false
                        isDecrypting = true
                        coroutineScope.launch {
                            val resultFile = withContext(Dispatchers.IO) {
                                runCatching {
                                    val merged = mergedVideo
                                    val isLocalFull = merged != null &&
                                        merged.file.exists() &&
                                        merged.startsFromZero &&
                                        !merged.hasGap &&
                                        (merged.totalBytes == null || merged.mergedBytes >= merged.totalBytes)
                                    val rawBytes = if (isLocalFull && merged != null) {
                                        merged.file.readBytes()
                                    } else {
                                        val conn = java.net.URL(item.fullSchemeUrl).openConnection() as java.net.HttpURLConnection
                                        conn.connectTimeout = 10000
                                        conn.readTimeout = 20000
                                        item.reqHeaders
                                            .filter { (k, _) ->
                                                k.equals("user-agent", true) || k.equals("referer", true) || k.equals("cookie", true)
                                            }
                                            .forEach { (k, v) -> conn.setRequestProperty(k, v) }
                                        conn.inputStream.use { it.readBytes() }.also { conn.disconnect() }
                                    }
                                    val dec = NativeBridge.nativeDecryptWeChatVideo(rawBytes, key)
                                    if (dec.isEmpty()) error("解密返回空数据")
                                    val outFile = File(context.cacheDir, "preview_${item.id}_decrypted.mp4")
                                    outFile.writeBytes(dec)
                                    val headerHex = dec.take(12).joinToString("") { "%02x".format(it) }
                                    AppLogger.i("VideoDecrypt", "Decrypted ${dec.size} bytes, first12Hex=$headerHex")
                                    outFile
                                }
                            }
                            isDecrypting = false
                            resultFile.onSuccess { file ->
                                decryptedVideoFile = file
                                videoPlayError = null
                                Toast.makeText(context, "解密完成，正在尝试播放", Toast.LENGTH_SHORT).show()
                            }.onFailure { err ->
                                AppLogger.e("VideoDecrypt", "Decrypt failed", err)
                                Toast.makeText(context, "解密失败: ${err.message}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MuerzhiColors.LogoAmber)
                ) {
                    Text("解密并播放", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDecryptDialog = false }) {
                    Text("取消", color = MuerzhiColors.TextSecondary)
                }
            }
        )
    }
}

private fun analyzeAppCaptureSupport(info: ApplicationInfo): Pair<CaptureSupportLevel, String> {
    val apkPath = info.sourceDir ?: return CaptureSupportLevel.LIMITED to "仅HTTP/需系统CA"
    var hasFlutter = false
    var hasCronet = false
    var hasPinSet = false
    var hasUserCert = false

    runCatching {
        java.util.zip.ZipFile(apkPath).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val name = entry.name.lowercase()
                if (name.endsWith("/libflutter.so")) {
                    hasFlutter = true
                    break
                }
                if (name.endsWith("/libttnet.so") ||
                    name.endsWith("/libsscronet.so") ||
                    (name.contains("/libcronet") && name.endsWith(".so"))
                ) {
                    hasCronet = true
                }
                if (name.startsWith("res/xml/") && name.endsWith(".xml") && entry.size in 1..32768) {
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    if (containsAsciiOrUtf16Le(bytes, "pin-set")) {
                        hasPinSet = true
                    }
                    if (containsAsciiOrUtf16Le(bytes, "network-security-config") &&
                        containsAsciiOrUtf16Le(bytes, "user")
                    ) {
                        hasUserCert = true
                    }
                }
            }
        }
    }

    return when {
        hasFlutter -> CaptureSupportLevel.UNSUPPORTED to "不支持(Flutter栈)"
        hasCronet -> CaptureSupportLevel.UNSUPPORTED to "不支持(Cronet/锁定)"
        hasPinSet -> CaptureSupportLevel.UNSUPPORTED to "不支持(证书锁定)"
        info.targetSdkVersion < 24 -> CaptureSupportLevel.SUPPORTED to "可抓包"
        hasUserCert -> CaptureSupportLevel.SUPPORTED to "可抓包(信任用户CA)"
        else -> CaptureSupportLevel.LIMITED to "受限(仅HTTP/需Root)"
    }
}

private fun containsAsciiOrUtf16Le(haystack: ByteArray, needle: String): Boolean {
    val ascii = needle.toByteArray(Charsets.US_ASCII)
    if (containsSubarray(haystack, ascii)) return true
    val utf16 = needle.toByteArray(Charsets.UTF_16LE)
    return containsSubarray(haystack, utf16)
}

private fun containsSubarray(haystack: ByteArray, needle: ByteArray): Boolean {
    if (needle.isEmpty() || haystack.size < needle.size) return false
    outer@ for (i in 0..(haystack.size - needle.size)) {
        for (j in needle.indices) {
            if (haystack[i + j] != needle[j]) continue@outer
        }
        return true
    }
    return false
}

private fun openOverlayPermissionSettings(context: Context) {
    Toast.makeText(
        context,
        "请在设置中开启「显示在其他应用上层」权限",
        Toast.LENGTH_SHORT
    ).show()
    val pkgIntent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}")
    ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    val fallbackIntent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(pkgIntent) }
        .onFailure { runCatching { context.startActivity(fallbackIntent) } }
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("MUERZHI  扒手 URL", text))
    Toast.makeText(context, "已复制链接", Toast.LENGTH_SHORT).show()
}

private fun formatJsonIfPossible(raw: String): String {
    val trimmed = raw.trim()
    return try {
        when {
            trimmed.startsWith("{") -> JSONObject(trimmed).toString(2)
            trimmed.startsWith("[") -> JSONArray(trimmed).toString(2)
            else -> raw
        }
    } catch (_: Exception) {
        raw
    }
}

internal data class ByteRangeSpec(val start: Long, val end: Long?, val total: Long?)

internal data class MergedVideoResult(
    val file: File,
    val totalBytes: Long?,
    val mergedBytes: Long,
    val segmentCount: Int,
    val hasGap: Boolean,
    val startsFromZero: Boolean
)

private fun parseByteRange(item: CaptureItem): ByteRangeSpec? {
    val contentRange = item.resHeaders
        .firstOrNull { it.first.equals("content-range", ignoreCase = true) }
        ?.second
    if (contentRange != null) {
        val m = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE).find(contentRange)
        if (m != null) {
            val start = m.groupValues[1].toLongOrNull() ?: return null
            val end = m.groupValues[2].toLongOrNull()
            val total = m.groupValues[3].toLongOrNull()
            return ByteRangeSpec(start, end, total)
        }
    }
    val reqRange = item.reqHeaders
        .firstOrNull { it.first.equals("range", ignoreCase = true) }
        ?.second
    if (reqRange != null) {
        val m = Regex("""bytes=(\d+)-(\d*)""", RegexOption.IGNORE_CASE).find(reqRange)
        if (m != null) {
            val start = m.groupValues[1].toLongOrNull() ?: return null
            val end = m.groupValues[2].toLongOrNull()
            return ByteRangeSpec(start, end, null)
        }
    }
    return null
}

internal fun mergeVideoSegments(
    context: Context,
    target: CaptureItem,
    allCaptures: List<CaptureItem>,
    fallbackBytes: ByteArray
): MergedVideoResult? {
    val targetEtag = target.resHeaders
        .firstOrNull { it.first.equals("etag", ignoreCase = true) }
        ?.second
        ?.takeIf { it.isNotBlank() }

    val candidates = allCaptures.filter { candidate ->
        candidate.resBodyRef != null &&
            candidate.host.equals(target.host, ignoreCase = true) &&
            (
                candidate.path == target.path ||
                    (targetEtag != null && candidate.resHeaders.any {
                        it.first.equals("etag", ignoreCase = true) && it.second == targetEtag
                    })
                )
    }

    val rangedSegments = candidates.mapNotNull { seg ->
        val range = parseByteRange(seg) ?: return@mapNotNull null
        seg to range
    }.sortedWith(compareBy<Pair<CaptureItem, ByteRangeSpec>> { it.second.start }.thenBy { it.first.id })

    if (rangedSegments.isEmpty()) {
        if (fallbackBytes.isEmpty()) return null
        val outFile = File(context.cacheDir, "preview_${target.id}.mp4")
        outFile.writeBytes(fallbackBytes)
        return MergedVideoResult(
            file = outFile,
            totalBytes = fallbackBytes.size.toLong(),
            mergedBytes = fallbackBytes.size.toLong(),
            segmentCount = 1,
            hasGap = false,
            startsFromZero = true
        )
    }

    val outFile = File(context.cacheDir, "preview_${target.id}_merged.mp4")
    var cursor = 0L
    var hasGap = false
    var usedSegments = 0
    val firstStart = rangedSegments.first().second.start
    val totalBytes = rangedSegments.firstNotNullOfOrNull { it.second.total }

    var first16Hex = ""
    outFile.outputStream().buffered().use { out ->
        for ((seg, range) in rangedSegments) {
            val ref = seg.resBodyRef ?: continue
            val bytes = if (NativeBridge.isLoaded) {
                NativeBridge.nativeReadPayloadBytes(ref.offset, ref.len)
            } else {
                ByteArray(0)
            }
            if (bytes.isEmpty()) continue
            if (first16Hex.isEmpty()) {
                first16Hex = bytes.take(16).joinToString("") { "%02x".format(it) }
            }

            if (usedSegments == 0) {
                cursor = range.start
            } else if (range.start > cursor) {
                hasGap = true
                cursor = range.start
            }

            val skip = (cursor - range.start).toInt().coerceAtLeast(0)
            if (skip < bytes.size) {
                out.write(bytes, skip, bytes.size - skip)
                cursor += (bytes.size - skip)
                usedSegments++
            }
        }
    }

    val mergedSize = outFile.length()
    AppLogger.i(
        "VideoMerge",
        "url=${target.fullSchemeUrl} candidates=${candidates.size} ranged=${rangedSegments.size} used=$usedSegments merged=$mergedSize total=$totalBytes startsFromZero=${firstStart == 0L} hasGap=$hasGap first16Hex=$first16Hex"
    )
    if (mergedSize == 0L) return null
    return MergedVideoResult(
        file = outFile,
        totalBytes = totalBytes,
        mergedBytes = mergedSize,
        segmentCount = usedSegments.coerceAtLeast(1),
        hasGap = hasGap,
        startsFromZero = firstStart == 0L
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogViewerSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var logs by remember { mutableStateOf(AppLogger.snapshot()) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    LaunchedEffect(Unit) {
        while (true) {
            logs = AppLogger.snapshot()
            delay(800)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFAFFFDF9),
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .padding(horizontal = 18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "运行与诊断日志 (${logs.size} 条)",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = MuerzhiColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = {
                        AppLogger.clear()
                        logs = emptyList()
                    }
                ) {
                    Text("清空", fontSize = 12.sp, color = MuerzhiColors.TextSecondary)
                }
                Button(
                    onClick = {
                        val text = AppLogger.dumpText().ifBlank { "(暂无日志)" }
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("MUERZHI  扒手 Logs", text))
                        Toast.makeText(context, "已复制全部诊断日志", Toast.LENGTH_SHORT).show()
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = MuerzhiColors.LogoAmber),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text("复制日志", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(bottom = 18.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFFFFF8EB))
                    .border(1.dp, MuerzhiColors.LogoCream, RoundedCornerShape(16.dp))
                    .padding(12.dp)
            ) {
                if (logs.isEmpty()) {
                    Text(
                        text = "暂无运行日志。启动抓包、切后台或预览视频后，详细运行信息与报错会记录在这里。",
                        fontSize = 12.sp,
                        color = MuerzhiColors.TextSecondary
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(logs.asReversed()) { line ->
                            val lineColor = when {
                                "[E/" in line -> MuerzhiColors.StatusError
                                "[W/" in line -> MuerzhiColors.LogoAmberDeep
                                else -> MuerzhiColors.TextPrimary
                            }
                            Text(
                                text = line,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = lineColor
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun saveFileToDownloads(
    context: Context,
    item: CaptureItem,
    sourceFile: File,
    isMerged: Boolean
) {
    val suffix = if (isMerged) "_merged" else ""
    val fileName = "muerzhi_${item.id}$suffix.mp4"
    try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, item.contentType.ifBlank { "video/mp4" })
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/MUERZHI")
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore insert failed")
            context.contentResolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { it.copyTo(out) }
            }
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "MUERZHI"
            )
            dir.mkdirs()
            sourceFile.copyTo(File(dir, fileName), overwrite = true)
        }
        Toast.makeText(context, "已保存到 Downloads/MUERZHI/$fileName", Toast.LENGTH_LONG).show()
    } catch (e: Exception) {
        Toast.makeText(context, "保存失败: ${e.message}", Toast.LENGTH_SHORT).show()
    }
}

internal fun saveBytesToDownloads(context: Context, item: CaptureItem, bytes: ByteArray) {
    val ext = when {
        item.contentType.contains("png", true) -> "png"
        item.contentType.contains("jpeg", true) || item.contentType.contains("jpg", true) -> "jpg"
        item.contentType.contains("webp", true) -> "webp"
        item.contentType.contains("gif", true) -> "gif"
        item.contentType.contains("mp4", true) || item.isVideo -> "mp4"
        item.contentType.contains("json", true) -> "json"
        item.contentType.contains("html", true) -> "html"
        else -> "bin"
    }
    val fileName = "muerzhi_${item.id}.$ext"
    try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, item.contentType.ifBlank { "application/octet-stream" })
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/MUERZHI")
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore insert failed")
            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "MUERZHI"
            )
            dir.mkdirs()
            File(dir, fileName).writeBytes(bytes)
        }
        Toast.makeText(context, "已保存到 Downloads/MUERZHI/$fileName", Toast.LENGTH_LONG).show()
    } catch (e: Exception) {
        Toast.makeText(context, "保存失败: ${e.message}", Toast.LENGTH_SHORT).show()
    }
}
