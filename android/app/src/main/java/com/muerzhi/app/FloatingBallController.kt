package com.muerzhi.app

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import kotlin.math.abs

/**
 * Manages the system overlay floating ball and expandable mini capture-list + preview window.
 */
object FloatingBallController {
    const val EXTRA_PREVIEW_CAPTURE_ID = "preview_capture_id"
    private const val PREFS_NAME = "muerzhi_prefs"
    private const val KEY_FLOATING_ENABLED = "floating_ball_enabled"

    private var windowManager: WindowManager? = null
    private var ballView: FrameLayout? = null
    private var statusBadge: TextView? = null
    private var bubbleBackground: GradientDrawable? = null

    private var panelView: LinearLayout? = null
    private var panelTitleText: TextView? = null
    private var panelStatusText: TextView? = null
    private var panelBackBtn: TextView? = null
    private var panelHomeBtn: TextView? = null
    private var panelListContainer: LinearLayout? = null
    private var panelScrollView: ScrollView? = null

    private var lastCaptureSignature: String = ""
    private var selectedDetailItem: CaptureItem? = null
    private var selectedDetailTab: Int = 0
    private var cachedAllCaptures: List<CaptureItem> = emptyList()

    private var lastX: Int? = null
    private var lastY: Int? = null
    private var panelX: Int? = null
    private var panelY: Int? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val refreshRunnable = object : Runnable {
        override fun run() {
            updateBallState()
            if (selectedDetailItem == null) {
                updatePanelList()
            }
            if (ballView != null || panelView != null) {
                mainHandler.postDelayed(this, 900L)
            }
        }
    }

    fun isEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_FLOATING_ENABLED, true)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_FLOATING_ENABLED, enabled)
            .apply()
        AppLogger.i("FloatingBall", "setEnabled=$enabled")
        if (!enabled) {
            hide()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun show(context: Context) {
        val appCtx = context.applicationContext
        val canDraw = Settings.canDrawOverlays(appCtx)
        val enabled = isEnabled(appCtx)
        if (!canDraw || !enabled) {
            AppLogger.i("FloatingBall", "show skipped: canDraw=$canDraw, enabled=$enabled")
            return
        }
        if (panelView != null) {
            if (selectedDetailItem == null) updatePanelList()
            return
        }
        if (ballView != null) {
            updateBallState()
            return
        }

        val wm = appCtx.getSystemService(WindowManager::class.java) ?: return
        val metrics = appCtx.resources.displayMetrics
        val density = metrics.density
        val ballSize = (56 * density).toInt()
        val edgeMargin = (12 * density).toInt()

        val bgDrawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#FAFFFDF9"))
            setStroke((2.5f * density).toInt(), Color.parseColor("#E8A642"))
        }
        bubbleBackground = bgDrawable

        val container = FrameLayout(appCtx).apply {
            clipToPadding = false
            clipChildren = false
        }

        val circleView = FrameLayout(appCtx).apply {
            background = bgDrawable
            elevation = 8 * density
        }

        val iconView = ImageView(appCtx).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.CENTER_CROP
            val pad = (9 * density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        circleView.addView(
            iconView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val badgeBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 10 * density
            setColor(Color.parseColor("#2E9E5B"))
        }
        val badge = TextView(appCtx).apply {
            background = badgeBg
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            setPadding((6 * density).toInt(), (1 * density).toInt(), (6 * density).toInt(), (1 * density).toInt())
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        statusBadge = badge

        val circleLp = FrameLayout.LayoutParams(ballSize, ballSize).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            bottomMargin = (8 * density).toInt()
        }
        container.addView(circleView, circleLp)

        val badgeLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        }
        container.addView(badge, badgeLp)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = lastX ?: (metrics.widthPixels - ballSize - edgeMargin)
            y = lastY ?: (metrics.heightPixels / 3)
        }

        val touchSlop = ViewConfiguration.get(appCtx).scaledTouchSlop
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false

        container.setOnTouchListener { _: View, event: MotionEvent ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        moved = true
                    }
                    params.x = (initialX + dx).coerceIn(0, metrics.widthPixels - ballSize)
                    params.y = (initialY + dy).coerceIn(0, metrics.heightPixels - ballSize)
                    runCatching { wm.updateViewLayout(container, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        showMiniWindow(appCtx)
                    } else {
                        val mid = metrics.widthPixels / 2
                        params.x = if (params.x + ballSize / 2 < mid) {
                            edgeMargin
                        } else {
                            metrics.widthPixels - ballSize - edgeMargin
                        }
                        lastX = params.x
                        lastY = params.y
                        runCatching { wm.updateViewLayout(container, params) }
                    }
                    true
                }
                else -> false
            }
        }

        runCatching {
            wm.addView(container, params)
            windowManager = wm
            ballView = container
            updateBallState()
            mainHandler.removeCallbacks(refreshRunnable)
            mainHandler.postDelayed(refreshRunnable, 900L)
            AppLogger.i("FloatingBall", "Floating ball added to WindowManager")
        }.onFailure { err ->
            AppLogger.e("FloatingBall", "Failed to add floating ball", err)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showMiniWindow(appCtx: Context) {
        removeBallOnly()
        if (panelView != null) return

        val wm = windowManager ?: appCtx.getSystemService(WindowManager::class.java) ?: return
        windowManager = wm
        val metrics = appCtx.resources.displayMetrics
        val density = metrics.density
        val panelWidth = (324 * density).toInt().coerceAtMost((metrics.widthPixels * 0.90f).toInt())
        val panelHeight = (400 * density).toInt().coerceAtMost((metrics.heightPixels * 0.65f).toInt())

        val cardBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 22 * density
            setColor(Color.parseColor("#FAFFFDF9"))
            setStroke((1.5f * density).toInt(), Color.parseColor("#E8A642"))
        }

        val root = LinearLayout(appCtx).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            elevation = 14 * density
            val pad = (12 * density).toInt()
            setPadding(pad, pad, pad, pad)
        }

        // Draggable header bar
        val header = LinearLayout(appCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (8 * density).toInt())
        }

        val backBtn = makeMiniPillButton(appCtx, density, "← 返回", "#F6DCA8", "#4A2E0E") {
            selectedDetailItem = null
            selectedDetailTab = 0
            lastCaptureSignature = ""
            renderHeaderMode()
            updatePanelList()
            panelScrollView?.scrollTo(0, 0)
        }.apply {
            visibility = View.GONE
        }
        panelBackBtn = backBtn
        val backLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = (8 * density).toInt() }
        header.addView(backBtn, backLp)

        val titleCol = LinearLayout(appCtx).apply {
            orientation = LinearLayout.VERTICAL
        }
        val titleText = TextView(appCtx).apply {
            text = "MUERZHI  扒手 实时抓包"
            setTextColor(Color.parseColor("#2B1D0E"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
        }
        panelTitleText = titleText
        val statusText = TextView(appCtx).apply {
            setTextColor(Color.parseColor("#7D6A54"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        panelStatusText = statusText
        titleCol.addView(titleText)
        titleCol.addView(statusText)
        header.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val homeBtn = makeMiniPillButton(appCtx, density, "主页", "#E8A642", "#FFFFFF") {
            openMainActivity(appCtx)
        }
        panelHomeBtn = homeBtn
        header.addView(homeBtn)

        val closeBtn = makeMiniPillButton(appCtx, density, "收起", "#F6DCA8", "#4A2E0E") {
            selectedDetailItem = null
            removePanelOnly()
            show(appCtx)
        }
        val closeLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = (6 * density).toInt() }
        header.addView(closeBtn, closeLp)

        root.addView(header)

        val divider = View(appCtx).apply {
            setBackgroundColor(Color.parseColor("#55E8A642"))
        }
        root.addView(divider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (1 * density).toInt()))

        val scrollView = ScrollView(appCtx).apply {
            isVerticalScrollBarEnabled = true
        }
        panelScrollView = scrollView
        val listContainer = LinearLayout(appCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (8 * density).toInt(), 0, (4 * density).toInt())
        }
        panelListContainer = listContainer
        scrollView.addView(listContainer)
        root.addView(scrollView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val params = WindowManager.LayoutParams(
            panelWidth,
            panelHeight,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = panelX ?: ((metrics.widthPixels - panelWidth) / 2)
            y = panelY ?: (metrics.heightPixels / 5)
        }

        val touchSlop = ViewConfiguration.get(appCtx).scaledTouchSlop
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        header.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        params.x = (initialX + dx).coerceIn(0, (metrics.widthPixels - panelWidth).coerceAtLeast(0))
                        params.y = (initialY + dy).coerceIn(0, (metrics.heightPixels - panelHeight).coerceAtLeast(0))
                        panelX = params.x
                        panelY = params.y
                        runCatching { wm.updateViewLayout(root, params) }
                    }
                    true
                }
                else -> false
            }
        }

        runCatching {
            wm.addView(root, params)
            panelView = root
            selectedDetailItem = null
            selectedDetailTab = 0
            lastCaptureSignature = ""
            renderHeaderMode()
            updatePanelList()
            mainHandler.removeCallbacks(refreshRunnable)
            mainHandler.postDelayed(refreshRunnable, 900L)
            AppLogger.i("FloatingBall", "Mini capture window opened")
        }.onFailure { err ->
            AppLogger.e("FloatingBall", "Failed to open mini capture window", err)
        }
    }

    private fun renderHeaderMode() {
        val detail = selectedDetailItem
        if (detail == null) {
            panelBackBtn?.visibility = View.GONE
            panelHomeBtn?.visibility = View.VISIBLE
            panelTitleText?.text = "MUERZHI  扒手 实时抓包"
        } else {
            panelBackBtn?.visibility = View.VISIBLE
            panelHomeBtn?.visibility = View.GONE
            panelTitleText?.text = "${detail.method} · ${detail.status}"
            panelStatusText?.text = detail.host
        }
    }

    private fun makeMiniPillButton(
        context: Context,
        density: Float,
        label: String,
        bgHex: String,
        textHex: String,
        onClick: () -> Unit
    ): TextView {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14 * density
            setColor(Color.parseColor(bgHex))
        }
        return TextView(context).apply {
            text = label
            background = bg
            setTextColor(Color.parseColor(textHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(null, Typeface.BOLD)
            setPadding((10 * density).toInt(), (5 * density).toInt(), (10 * density).toInt(), (5 * density).toInt())
            setOnClickListener { onClick() }
        }
    }

    private fun updatePanelList() {
        if (selectedDetailItem != null) return
        val container = panelListContainer ?: return
        val appCtx = container.context
        val density = appCtx.resources.displayMetrics.density
        val captures = if (NativeBridge.isLoaded) {
            runCatching { NativeBridge.listCaptures(limit = 60) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        cachedAllCaptures = captures

        val running = MuerzhiVpnService.isRunning
        panelStatusText?.text = if (running) {
            "抓包运行中 · 最新 ${captures.size} 条 (点击条目预览)"
        } else {
            "待机中 · 最新 ${captures.size} 条 (点击条目预览)"
        }

        val sig = "${captures.size}:${captures.firstOrNull()?.id ?: 0}:${captures.lastOrNull()?.id ?: 0}"
        if (sig == lastCaptureSignature) return
        lastCaptureSignature = sig

        container.removeAllViews()
        if (captures.isEmpty()) {
            val emptyTv = TextView(appCtx).apply {
                text = "暂无抓包数据，切换到目标应用操作即可捕获"
                setTextColor(Color.parseColor("#7D6A54"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, (24 * density).toInt(), 0, 0)
                gravity = Gravity.CENTER
            }
            container.addView(emptyTv)
            return
        }

        for (item in captures) {
            val rowBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12 * density
                setColor(Color.WHITE)
                setStroke((1 * density).toInt(), Color.parseColor("#55F6DCA8"))
            }
            val row = LinearLayout(appCtx).apply {
                orientation = LinearLayout.VERTICAL
                background = rowBg
                setPadding((10 * density).toInt(), (7 * density).toInt(), (10 * density).toInt(), (7 * density).toInt())
                setOnClickListener {
                    selectedDetailItem = item
                    selectedDetailTab = 0
                    renderHeaderMode()
                    renderMiniDetail(item)
                    panelScrollView?.scrollTo(0, 0)
                }
            }

            val topRow = LinearLayout(appCtx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val topLine = TextView(appCtx).apply {
                val statusColor = when {
                    item.status in 200..299 -> "#2E9E5B"
                    item.status in 300..399 -> "#2E7DE9"
                    item.status >= 400 -> "#D94343"
                    else -> "#7D6A54"
                }
                text = "${item.method} · ${item.status} · ${item.protocol} · ${item.resSize}B"
                setTextColor(Color.parseColor(statusColor))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                setTypeface(null, Typeface.BOLD)
            }
            val copyBadge = TextView(appCtx).apply {
                text = "复制"
                setTextColor(Color.parseColor("#D18A22"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                setTypeface(null, Typeface.BOLD)
                setPadding((6 * density).toInt(), (1 * density).toInt(), (2 * density).toInt(), (1 * density).toInt())
                setOnClickListener {
                    copyUrl(appCtx, item.fullSchemeUrl)
                }
            }
            topRow.addView(topLine, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            topRow.addView(copyBadge)
            val urlLine = TextView(appCtx).apply {
                text = item.fullSchemeUrl
                setTextColor(Color.parseColor("#2B1D0E"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            row.addView(topRow)
            row.addView(urlLine)

            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (6 * density).toInt()
            }
            container.addView(row, lp)
        }
    }

    private fun renderMiniDetail(item: CaptureItem) {
        val container = panelListContainer ?: return
        val appCtx = container.context
        val density = appCtx.resources.displayMetrics.density
        container.removeAllViews()

        val resBytes = item.resBodyRef?.let {
            if (NativeBridge.isLoaded) NativeBridge.nativeReadPayloadBytes(it.offset, it.len) else ByteArray(0)
        } ?: ByteArray(0)
        val reqBody = item.reqBodyRef?.let {
            if (NativeBridge.isLoaded) NativeBridge.nativeReadPayloadText(it.offset, it.len) else ""
        } ?: ""

        // URL card
        val urlText = TextView(appCtx).apply {
            text = item.fullSchemeUrl
            setTextColor(Color.parseColor("#2B1D0E"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 0, 0, (8 * density).toInt())
        }
        container.addView(urlText)

        // Action row: Copy | Download
        val actionRow = LinearLayout(appCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, (8 * density).toInt())
        }
        val copyBtn = makeMiniPillButton(appCtx, density, "复制链接", "#FFF8EB", "#D18A22") {
            copyUrl(appCtx, item.fullSchemeUrl)
        }.apply { gravity = Gravity.CENTER }
        val mergedVideo = if (item.isVideo) {
            mergeVideoSegments(appCtx, item, cachedAllCaptures, resBytes)
        } else {
            null
        }
        val dlBtn = makeMiniPillButton(appCtx, density, "下载内容", "#E8A642", "#FFFFFF") {
            if (item.isVideo && mergedVideo != null && mergedVideo.file.exists() && mergedVideo.mergedBytes > 0L) {
                saveFileToDownloads(appCtx, item, mergedVideo.file, isMerged = mergedVideo.segmentCount > 1)
            } else if (resBytes.isEmpty()) {
                Toast.makeText(appCtx, "响应体为空，无可下载内容", Toast.LENGTH_SHORT).show()
            } else {
                saveBytesToDownloads(appCtx, item, resBytes)
            }
        }.apply { gravity = Gravity.CENTER }
        actionRow.addView(copyBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        actionRow.addView(
            dlBtn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (8 * density).toInt()
            }
        )
        container.addView(actionRow)

        // Tab switcher: 预览 | 请求 | 响应
        val tabRow = LinearLayout(appCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16 * density
                setColor(Color.parseColor("#66F6DCA8"))
            }
            background = bg
            val p = (3 * density).toInt()
            setPadding(p, p, p, p)
        }
        listOf("预览", "请求", "响应").forEachIndexed { idx, label ->
            val active = selectedDetailTab == idx
            val tabBtn = makeMiniPillButton(
                appCtx,
                density,
                label,
                if (active) "#FFFFFF" else "#00000000",
                if (active) "#D18A22" else "#7D6A54"
            ) {
                selectedDetailTab = idx
                renderMiniDetail(item)
            }.apply { gravity = Gravity.CENTER }
            tabRow.addView(tabBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        container.addView(
            tabRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * density).toInt()
            }
        )

        when (selectedDetailTab) {
            0 -> renderMiniPreviewTab(container, appCtx, density, item, resBytes, mergedVideo)
            1 -> renderMiniTextTab(
                container,
                appCtx,
                density,
                buildString {
                    appendLine("${item.method} ${item.fullSchemeUrl}")
                    appendLine()
                    appendLine("— 请求头 (${item.reqHeaders.size}) —")
                    item.reqHeaders.forEach { (k, v) -> appendLine("$k: $v") }
                    appendLine()
                    appendLine("— 请求体 —")
                    append(reqBody.ifBlank { "(空)" })
                }
            )
            2 -> {
                val resText = if (item.isImage || item.isVideo) {
                    "[媒体二进制内容: ${resBytes.size} 字节]"
                } else {
                    String(resBytes, Charsets.UTF_8).take(12000).ifBlank { "(空)" }
                }
                renderMiniTextTab(
                    container,
                    appCtx,
                    density,
                    buildString {
                        appendLine("状态: ${item.status} · 耗时: ${item.latencyMs}ms · 大小: ${item.resSize}B")
                        appendLine()
                        appendLine("— 响应头 (${item.resHeaders.size}) —")
                        item.resHeaders.forEach { (k, v) -> appendLine("$k: $v") }
                        appendLine()
                        appendLine("— 响应体 —")
                        append(resText)
                    }
                )
            }
        }
    }

    private fun renderMiniPreviewTab(
        container: LinearLayout,
        appCtx: Context,
        density: Float,
        item: CaptureItem,
        resBytes: ByteArray,
        merged: MergedVideoResult?
    ) {
        if (item.isImage && resBytes.isNotEmpty()) {
            val bmp = BitmapFactory.decodeByteArray(resBytes, 0, resBytes.size)
            if (bmp != null) {
                val iv = ImageView(appCtx).apply {
                    setImageBitmap(bmp)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    adjustViewBounds = true
                }
                container.addView(
                    iv,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (180 * density).toInt()).apply {
                        bottomMargin = (8 * density).toInt()
                    }
                )
            }
        } else if (item.isVideo) {
            val isLocalComplete = merged != null &&
                merged.file.exists() &&
                merged.mergedBytes > 0L &&
                merged.startsFromZero &&
                !merged.hasGap &&
                (merged.totalBytes == null || merged.mergedBytes >= merged.totalBytes)

            val infoTv = TextView(appCtx).apply {
                val sizeMb = merged?.let { String.format("%.2f MB", it.mergedBytes / (1024.0 * 1024.0)) } ?: "0 MB"
                val totalStr = merged?.totalBytes?.let { String.format(" / %.2f MB", it / (1024.0 * 1024.0)) } ?: ""
                text = if (isLocalComplete) {
                    "已拼接 ${merged?.segmentCount ?: 1} 段 · $sizeMb$totalStr"
                } else {
                    "本地仅抓到 ${merged?.segmentCount ?: 0} 段 ($sizeMb$totalStr)，尝试原链接播放"
                }
                setTextColor(Color.parseColor(if (isLocalComplete) "#2E9E5B" else "#D18A22"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                setPadding(0, 0, 0, (4 * density).toInt())
            }
            container.addView(infoTv)

            val statusErrTv = TextView(appCtx).apply {
                visibility = View.GONE
                setTextColor(Color.parseColor("#D94343"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding((8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
            }

            val streamHeaders = item.reqHeaders
                .filter { (k, _) ->
                    k.equals("user-agent", true) ||
                        k.equals("referer", true) ||
                        k.equals("cookie", true) ||
                        k.equals("origin", true)
                }
                .toMap()

            val videoView = VideoView(appCtx).apply {
                setZOrderMediaOverlay(true)
                val mc = MediaController(appCtx)
                mc.setAnchorView(this)
                setMediaController(mc)
                if (isLocalComplete && merged != null) {
                    setVideoPath(merged.file.absolutePath)
                } else {
                    setVideoURI(Uri.parse(item.fullSchemeUrl), streamHeaders)
                }
                setOnPreparedListener {
                    it.isLooping = false
                    start()
                }
                setOnErrorListener { _, what, extra ->
                    AppLogger.e("MiniVideoPreview", "MediaPlayer error what=$what extra=$extra uri=${item.fullSchemeUrl}")
                    visibility = View.GONE
                    statusErrTv.visibility = View.VISIBLE
                    statusErrTv.text = "小窗播放器无法解码 (code=$what/$extra)，可点击上方「复制链接」或「下载内容」。"
                    true
                }
            }
            container.addView(
                videoView,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (170 * density).toInt()).apply {
                    bottomMargin = (8 * density).toInt()
                }
            )
            container.addView(statusErrTv)
        }

        val textBody = if (item.isImage || item.isVideo) "" else String(resBytes, Charsets.UTF_8)
        val links = LinkedHashSet<String>().apply {
            add(item.fullSchemeUrl)
            Regex("""https?://[^\s"'<>\\]+""").findAll(textBody).take(15).forEach { add(it.value) }
        }
        val linkHeader = TextView(appCtx).apply {
            text = "提取链接 (${links.size}) · 点击复制"
            setTextColor(Color.parseColor("#D18A22"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, (4 * density).toInt(), 0, (4 * density).toInt())
        }
        container.addView(linkHeader)
        for (link in links) {
            val linkTv = TextView(appCtx).apply {
                text = link
                setTextColor(Color.parseColor("#2B1D0E"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                val bg = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 10 * density
                    setColor(Color.parseColor("#FFF8EB"))
                }
                background = bg
                setPadding((8 * density).toInt(), (6 * density).toInt(), (8 * density).toInt(), (6 * density).toInt())
                setOnClickListener { copyUrl(appCtx, link) }
            }
            container.addView(
                linkTv,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (5 * density).toInt()
                }
            )
        }
    }

    private fun renderMiniTextTab(
        container: LinearLayout,
        appCtx: Context,
        density: Float,
        content: String
    ) {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12 * density
            setColor(Color.parseColor("#FFF8EB"))
        }
        val tv = TextView(appCtx).apply {
            text = content
            background = bg
            setTextColor(Color.parseColor("#2B1D0E"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            val p = (10 * density).toInt()
            setPadding(p, p, p, p)
        }
        container.addView(tv)
    }

    private fun copyUrl(context: Context, url: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("MUERZHI  扒手 URL", url))
        Toast.makeText(context, "已复制链接", Toast.LENGTH_SHORT).show()
    }

    fun hide() {
        mainHandler.removeCallbacks(refreshRunnable)
        removeBallOnly()
        removePanelOnly()
    }

    private fun removeBallOnly() {
        val view = ballView
        val wm = windowManager
        if (view != null && wm != null) {
            runCatching { wm.removeViewImmediate(view) }
        }
        ballView = null
        statusBadge = null
        bubbleBackground = null
    }

    private fun removePanelOnly() {
        val view = panelView
        val wm = windowManager
        if (view != null && wm != null) {
            runCatching { wm.removeViewImmediate(view) }
        }
        panelView = null
        panelTitleText = null
        panelStatusText = null
        panelBackBtn = null
        panelHomeBtn = null
        panelListContainer = null
        panelScrollView = null
        selectedDetailItem = null
        lastCaptureSignature = ""
    }

    private fun updateBallState() {
        val running = MuerzhiVpnService.isRunning
        val density = ballView?.resources?.displayMetrics?.density ?: return
        val accentColor = if (running) Color.parseColor("#2E9E5B") else Color.parseColor("#E8A642")

        bubbleBackground?.setStroke((2.5f * density).toInt(), accentColor)
        statusBadge?.apply {
            text = if (running) "抓包中" else "待机"
            (background as? GradientDrawable)?.setColor(accentColor)
        }
    }

    private fun openMainActivity(context: Context, previewCaptureId: Long? = null) {
        hide()
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            if (previewCaptureId != null) {
                putExtra(EXTRA_PREVIEW_CAPTURE_ID, previewCaptureId)
            }
        }
        context.startActivity(intent)
    }
}
