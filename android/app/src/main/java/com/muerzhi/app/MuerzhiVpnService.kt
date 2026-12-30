package com.muerzhi.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.net.ProxyInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor

class MuerzhiVpnService : VpnService() {
    private var tunInterface: ParcelFileDescriptor? = null

    companion object {
        const val ACTION_START = "com.muerzhi.app.START"
        const val ACTION_STOP = "com.muerzhi.app.STOP"
        const val EXTRA_ALLOWED_PACKAGES = "allowed_packages"
        private const val CHANNEL_ID = "muerzhi_capture"
        private const val NOTIF_ID = 1001

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var activePort: Int = 0
            private set

        @Volatile
        var startedAtMs: Long = 0L
            private set

        @Volatile
        var lockedPackages: List<String> = emptyList()
            private set
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopCapture()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                val allowed = intent?.getStringArrayListExtra(EXTRA_ALLOWED_PACKAGES) ?: emptyList()
                startCapture(allowed)
            }
        }
        return START_STICKY
    }

    private fun startCapture(allowedPackages: List<String>) {
        AppLogger.init(this)
        if (isRunning) {
            if (lockedPackages == allowedPackages) return
            AppLogger.i("VPN", "Hot-switching allowedPackages=$allowedPackages")
            tunInterface?.close()
            tunInterface = null
            tunInterface = buildVpnInterface(allowedPackages)
            lockedPackages = allowedPackages
            return
        }
        AppLogger.i("VPN", "Starting capture, allowedPackages=$allowedPackages, nativeLoaded=${NativeBridge.isLoaded}")
        ensureNotificationChannel()
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("MUERZHI  扒手 抓包运行中")
            .setContentText("本地 Rust 引擎正在分析流量")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, notif)

        if (NativeBridge.isLoaded) {
            val initCode = if (NativeBridge.isEngineReady()) {
                0
            } else {
                NativeBridge.nativeInit(filesDir.absolutePath)
            }
            BypassRuleStore.syncToNative(this)
            val port = NativeBridge.nativeStartProxy("127.0.0.1:0")
            AppLogger.i("VPN", "nativeInit=$initCode, proxyPort=$port")
            if (port > 0) {
                activePort = port
            }
        }

        tunInterface = buildVpnInterface(allowedPackages)
        AppLogger.i("VPN", "tunInterface established=${tunInterface != null}, activePort=$activePort")
        lockedPackages = allowedPackages
        startedAtMs = System.currentTimeMillis()
        isRunning = true
    }

    private fun buildVpnInterface(allowedPackages: List<String>): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession("MUERZHI  扒手")
            .addAddress("10.10.0.2", 32)
            .setMtu(1500)

        if (allowedPackages.isNotEmpty()) {
            for (pkg in allowedPackages) {
                if (pkg != packageName) {
                    runCatching { builder.addAllowedApplication(pkg) }
                }
            }
        } else {
            builder.addDisallowedApplication(packageName)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && activePort > 0) {
            builder.setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", activePort))
        }

        return builder.establish()
    }

    private fun stopCapture() {
        AppLogger.i("VPN", "Stopping capture")
        isRunning = false
        activePort = 0
        startedAtMs = 0L
        lockedPackages = emptyList()
        if (NativeBridge.isLoaded) {
            NativeBridge.nativeStop()
        }
        tunInterface?.close()
        tunInterface = null
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "MUERZHI  扒手 抓包服务",
            NotificationManager.IMPORTANCE_LOW
        )
        mgr.createNotificationChannel(channel)
    }
}
