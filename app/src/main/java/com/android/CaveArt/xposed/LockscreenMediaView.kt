package com.android.CaveArt.xposed

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.android.CaveArt.lockscreenkit.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max

class LockscreenMediaBackdropView(context: Context) : View(context) {
    var clockConfig: LockscreenConfig = LockscreenConfig()
    var snapshot: MediaPlaybackSnapshot = MediaPlaybackSnapshot()
    var isDozingState: Boolean = false
    var dozeAmount: Float = 0f
    var expandProgress: Float = 0f
    var wallpaperBitmap: Bitmap? = null

    private val screenPos = IntArray(2)

    init {
        isClickable = false
        isFocusable = false
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val exactW = MeasureSpec.makeMeasureSpec(CaveArtXposedModule.screenW.toInt().coerceAtLeast(1), MeasureSpec.EXACTLY)
        val exactH = MeasureSpec.makeMeasureSpec(CaveArtXposedModule.screenH.toInt().coerceAtLeast(1), MeasureSpec.EXACTLY)
        super.onMeasure(exactW, exactH)
    }

    override fun onDraw(canvas: Canvas) {
        val style = LockscreenMediaStyle.fromId(clockConfig.lockscreenMediaStyle)
        if (visibility != View.VISIBLE || !snapshot.isActive || style == LockscreenMediaStyle.DISABLED ||
            isDozingState || dozeAmount > 0.5f || expandProgress <= 0.01f
        ) {
            return
        }
        val zoom = CaveArtXposedModule.activeClock?.telemetryZoom ?: LockscreenLayoutSpec.DEFAULT_WALLPAPER_ZOOM
        getLocationOnScreen(screenPos)
        canvas.save()
        canvas.translate(-screenPos[0].toFloat(), -screenPos[1].toFloat())
        LockscreenMediaKitRenderer.drawBackdropOnly(
            canvas = canvas,
            snapshot = snapshot,
            config = clockConfig,
            screenW = CaveArtXposedModule.screenW,
            screenH = CaveArtXposedModule.screenH,
            expandProgress = expandProgress,
            wallpaperBitmap = wallpaperBitmap,
            wallpaperZoom = zoom,
            alphaScale = (1f - dozeAmount * 2f).coerceIn(0f, 1f)
        )
        canvas.restore()
    }
}

class LockscreenMediaView(context: Context) : View(context) {

    var clockConfig: LockscreenConfig = LockscreenConfig()
    var snapshot: MediaPlaybackSnapshot = MediaPlaybackSnapshot()
    var isDozingState: Boolean = false
    var dozeAmount: Float = 0f

    private var activePreset: MediaSizePreset = MediaSizePreset.MEDIUM
    private var heroPosterOpen: Boolean = false
    private var heroPosterProgress: Float = 0f
    private val heroPosterHolder = FloatValueHolder(0f)
    private var heroPosterSpring: SpringAnimation? = null

    private var runtimeResizeMode: Boolean = false
    private var liveResizeOverrideRect: RectF? = null
    private var isResizingWithArc: Boolean = false
    private var resizeStartP: Float = 0f
    private var resizeAnchorCx: Float = 0f
    private var resizeAnchorBottom: Float = 0f
    private var lastSnappedPresetId: Int = -1
    private val longPressHandler = Handler(Looper.getMainLooper())
    private var longPressRunnable: Runnable? = null

    private val currentCardRect = RectF()
    private val targetCardRect = RectF()
    private val animStartRect = RectF()
    private val morphHolder = FloatValueHolder(100f)
    private var morphSpring: SpringAnimation? = null

    private var artRotationDeg: Float = 0f
    private var wavePhaseRad: Float = 0f
    private var marqueeElapsedSec: Float = 0f
    private var lastFrameNanos: Long = 0L
    private var tickerRunning: Boolean = false

    private var lastHitLayout = MediaHitLayout()
    private var pressedKind: MediaHitKind? = null
    private var downTargetKind: MediaHitKind? = null
    private var isScrubbingSeekbar = false
    private var scrubPosMs: Long? = null
    private var downX = 0f
    private var downY = 0f
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val screenPos = IntArray(2)
    private val density = resources.displayMetrics.density

    private var cachedWallpaperThumb: Bitmap? = null
    private var colorsChangedListener: Any? = null
    internal var backdropViewRef: LockscreenMediaBackdropView? = null

    private val mediaListener: (MediaPlaybackSnapshot) -> Unit = { next ->
        val wasActive = snapshot.isActive
        if (next.title != snapshot.title || next.artist != snapshot.artist) {
            marqueeElapsedSec = 0f
        }
        snapshot = next
        if (!next.isActive) {
            heroPosterOpen = false
            heroPosterProgress = 0f
            heroPosterSpring?.cancel()
            runtimeResizeMode = false
            liveResizeOverrideRect = null
        }
        updateVisibilityState()
        syncBackdropView()
        syncFrameLoop()
        CaveArtXposedModule.refreshClockCollapseState(context)
        CaveArtXposedModule.activeStage?.applySynchronizedFrame()
        CaveArtXposedModule.activeNotifsView?.let { nv ->
            nv.updateVisibilityState()
            nv.invalidate()
        }
        CaveArtXposedModule.activeRootLayout?.let { root ->
            SystemUIHider.syncKeyguardMediaVisibility(root, CaveArtXposedModule.shouldHideStockMedia())
        }
        invalidate()
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!tickerRunning) return
            if (lastFrameNanos != 0L) {
                val dt = ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                marqueeElapsedSec += dt
                if (snapshot.isPlaying) {
                    artRotationDeg = (artRotationDeg + 18f * dt) % 360f
                    wavePhaseRad = (wavePhaseRad + 3.8f * dt) % (2.0 * PI).toFloat()
                }
            }
            lastFrameNanos = frameTimeNanos
            invalidate()
            if (shouldRunTicker()) {
                Choreographer.getInstance().postFrameCallback(this)
            } else {
                tickerRunning = false
                lastFrameNanos = 0L
            }
        }
    }

    init {
        isClickable = false
        isFocusable = false
    }

    fun effectiveSizePreset(): Int = activePreset.id

    fun effectiveConfigForSolver(): LockscreenConfig = clockConfig

    fun isHeroPosterOpen(): Boolean = heroPosterOpen || heroPosterProgress > 0.01f

    fun heroPosterExpandProgress(): Float = heroPosterProgress

    fun isRuntimeResizeActive(): Boolean = runtimeResizeMode

    fun currentLiveResizeRect(): RectF? = liveResizeOverrideRect

    fun closeHeroPoster() {
        if (heroPosterOpen) setHeroPosterOpen(false)
    }

    fun exitRuntimeResizeMode() {
        if (runtimeResizeMode || isResizingWithArc) {
            runtimeResizeMode = false
            isResizingWithArc = false
            liveResizeOverrideRect = null
            invalidate()
        }
    }

    private fun setHeroPosterOpen(open: Boolean) {
        if (heroPosterOpen == open) return
        heroPosterOpen = open
        if (open) runtimeResizeMode = false
        CaveArtXposedModule.refreshClockCollapseState(context)
        val target = if (open) 100f else 0f
        heroPosterSpring?.cancel()
        heroPosterHolder.value = heroPosterProgress * 100f
        heroPosterSpring = SpringAnimation(heroPosterHolder).apply {
            minimumVisibleChange = 0.2f
            spring = SpringForce(target).apply {
                stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
                dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING
            }
            addUpdateListener { _, value, _ ->
                heroPosterProgress = (value / 100f).coerceIn(0f, 1.05f)
                syncBackdropView()
                CaveArtXposedModule.activeStage?.applySynchronizedFrame()
                CaveArtXposedModule.activeNotifsView?.invalidate()
                invalidate()
            }
            addEndListener { _, _, _, _ ->
                heroPosterProgress = if (open) 1f else 0f
                syncBackdropView()
                CaveArtXposedModule.activeStage?.applySynchronizedFrame()
                CaveArtXposedModule.activeNotifsView?.invalidate()
                invalidate()
            }
            start()
        }
    }

    fun syncBackdropView() {
        backdropViewRef?.let { bv ->
            bv.clockConfig = clockConfig
            bv.snapshot = snapshot
            bv.isDozingState = isDozingState
            bv.dozeAmount = dozeAmount
            bv.expandProgress = heroPosterProgress.coerceIn(0f, 1f)
            bv.wallpaperBitmap = cachedWallpaperThumb
            bv.visibility = if (visibility == View.VISIBLE && heroPosterProgress > 0.01f) View.VISIBLE else View.GONE
            bv.invalidate()
        }
    }

    fun applySolvedCardRect(rect: RectF, solvedPreset: MediaSizePreset) {
        if (rect.isEmpty) return
        val presetChanged = activePreset != solvedPreset
        activePreset = solvedPreset
        if (currentCardRect.isEmpty) {
            currentCardRect.set(rect)
            targetCardRect.set(rect)
            syncBackdropView()
            invalidate()
            return
        }
        if (!presetChanged &&
            abs(targetCardRect.left - rect.left) < 1.5f &&
            abs(targetCardRect.top - rect.top) < 1.5f &&
            abs(targetCardRect.right - rect.right) < 1.5f &&
            abs(targetCardRect.bottom - rect.bottom) < 1.5f
        ) {
            syncBackdropView()
            return
        }

        targetCardRect.set(rect)
        animStartRect.set(currentCardRect)
        morphSpring?.cancel()
        morphHolder.value = 0f
        morphSpring = SpringAnimation(morphHolder).apply {
            minimumVisibleChange = 0.25f
            spring = SpringForce(100f).apply {
                stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
                dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING
            }
            addUpdateListener { _, value, _ ->
                val t = (value / 100f).coerceIn(0f, 1.06f)
                currentCardRect.set(
                    animStartRect.left + (targetCardRect.left - animStartRect.left) * t,
                    animStartRect.top + (targetCardRect.top - animStartRect.top) * t,
                    animStartRect.right + (targetCardRect.right - animStartRect.right) * t,
                    animStartRect.bottom + (targetCardRect.bottom - animStartRect.bottom) * t
                )
                invalidate()
            }
            addEndListener { _, _, _, _ ->
                currentCardRect.set(targetCardRect)
                syncBackdropView()
                invalidate()
            }
            start()
        }
    }

    fun updateConfig(cfg: LockscreenConfig) {
        clockConfig = cfg
        if (LockscreenMediaKitRenderer.resolveSizePreset(cfg) != MediaSizePreset.PILL) {
            heroPosterOpen = false
            heroPosterProgress = 0f
            heroPosterSpring?.cancel()
        }
        updateVisibilityState()
        syncBackdropView()
        syncFrameLoop()
        CaveArtXposedModule.activeStage?.applySynchronizedFrame()
        invalidate()
    }

    fun updateVisibilityState() {
        val style = LockscreenMediaStyle.fromId(clockConfig.lockscreenMediaStyle)
        val shouldShow = !CaveArtXposedModule.isEditModeActive &&
            !CaveArtXposedModule.isEditorDismissing &&
            !CaveArtXposedModule.isBouncerShowing &&
            !CaveArtXposedModule.isQsExpanded &&
            !isDozingState &&
            dozeAmount < 0.5f &&
            CaveArtXposedModule.isKeyguardActive(context) &&
            style != LockscreenMediaStyle.DISABLED &&
            snapshot.isActive
        if (shouldShow && alpha < 1f && !CaveArtXposedModule.isEditModeActive && !CaveArtXposedModule.isEditorDismissing) {
            alpha = 1f
        }
        visibility = if (shouldShow) View.VISIBLE else View.GONE
        syncBackdropView()
        syncFrameLoop()
    }

    fun containsScreenPoint(sx: Float, sy: Float): Boolean {
        if (visibility != View.VISIBLE || !snapshot.isActive) return false
        if (runtimeResizeMode && !lastHitLayout.resizeHandleBounds.isEmpty &&
            lastHitLayout.resizeHandleBounds.contains(sx, sy)
        ) {
            return true
        }
        val card = liveResizeOverrideRect ?: if (!currentCardRect.isEmpty) currentCardRect else lastHitLayout.cardBounds
        if (card.isEmpty) return false
        val pad = if (runtimeResizeMode) 18f * density else 6f * density
        return sx in (card.left - pad)..(card.right + pad) &&
            sy in (card.top - pad)..(card.bottom + pad)
    }

    private fun shouldRunTicker(): Boolean {
        return isAttachedToWindow &&
            visibility == View.VISIBLE &&
            snapshot.isActive &&
            (snapshot.isPlaying || morphSpring?.isRunning == true)
    }

    private fun syncFrameLoop() {
        val want = shouldRunTicker()
        if (want && !tickerRunning) {
            tickerRunning = true
            lastFrameNanos = 0L
            Choreographer.getInstance().postFrameCallback(frameCallback)
        } else if (!want && tickerRunning) {
            tickerRunning = false
            lastFrameNanos = 0L
            Choreographer.getInstance().removeFrameCallback(frameCallback)
        }
    }

    private fun decodeSampledFd(fd: java.io.FileDescriptor, maxDim: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFileDescriptor(fd, null, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        while ((opts.outWidth / sample) > maxDim && (opts.outHeight / sample) > maxDim) sample *= 2
        opts.inSampleSize = sample
        opts.inJustDecodeBounds = false
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888
        return BitmapFactory.decodeFileDescriptor(fd, null, opts)
    }

    fun reloadWallpaperAppearanceAsync() {
        Thread {
            var thumb: Bitmap? = null
            try {
                val wm = WallpaperManager.getInstance(context)
                val isOtherLive = wm.wallpaperInfo != null && wm.wallpaperInfo?.packageName != "com.android.CaveArt"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    val lockFd = try { wm.getWallpaperFile(WallpaperManager.FLAG_LOCK) } catch (_: Throwable) { null }
                    if (lockFd != null) {
                        lockFd.use { thumb = decodeSampledFd(it.fileDescriptor, 320) }
                    } else if (!isOtherLive && wm.wallpaperInfo == null) {
                        val sysFd = try { wm.getWallpaperFile(WallpaperManager.FLAG_SYSTEM) } catch (_: Throwable) { null }
                        sysFd?.use { thumb = decodeSampledFd(it.fileDescriptor, 320) }
                    }
                }
                if (thumb == null && !isOtherLive) {
                    try {
                        context.contentResolver.openFileDescriptor(
                            Uri.parse("content://com.android.CaveArt.settings/lock_wallpaper"), "r"
                        )?.use { pfd -> thumb = decodeSampledFd(pfd.fileDescriptor, 320) }
                    } catch (_: Exception) {}
                }
                if (thumb == null && !isOtherLive) {
                    try {
                        val d = wm.peekDrawable() ?: wm.drawable
                        if (d is BitmapDrawable && d.bitmap != null && !d.bitmap.isRecycled) {
                            val src = d.bitmap
                            val sw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && src.config == Bitmap.Config.HARDWARE) {
                                src.copy(Bitmap.Config.ARGB_8888, false)
                            } else src
                            if (sw != null) {
                                val maxSide = maxOf(sw.width, sw.height).coerceAtLeast(1)
                                val scale = 320f / maxSide.toFloat()
                                thumb = if (scale < 1f) {
                                    Bitmap.createScaledBitmap(sw, (sw.width * scale).toInt().coerceAtLeast(1), (sw.height * scale).toInt().coerceAtLeast(1), true)
                                } else sw.copy(Bitmap.Config.ARGB_8888, false)
                                if (sw !== src && sw !== thumb) sw.recycle()
                            }
                        }
                    } catch (_: Throwable) {}
                }
                if (thumb == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    val cols = wm.getWallpaperColors(WallpaperManager.FLAG_LOCK) ?: wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                    if (cols != null) {
                        val bmp = Bitmap.createBitmap(128, 256, Bitmap.Config.ARGB_8888)
                        val c = Canvas(bmp)
                        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            shader = LinearGradient(
                                0f, 0f, 128f, 256f,
                                intArrayOf(cols.primaryColor.toArgb(), cols.secondaryColor?.toArgb() ?: cols.primaryColor.toArgb()),
                                null, Shader.TileMode.CLAMP
                            )
                        }
                        c.drawRect(0f, 0f, 128f, 256f, p)
                        thumb = bmp
                    }
                }
            } catch (_: Throwable) {}

            post {
                if (!isAttachedToWindow) {
                    thumb?.takeIf { !it.isRecycled }?.recycle()
                    return@post
                }
                val old = cachedWallpaperThumb
                cachedWallpaperThumb = thumb
                if (old != null && old !== thumb && !old.isRecycled) old.recycle()
                syncBackdropView()
                invalidate()
            }
        }.start()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        LockscreenMediaSessionController.start(context)
        LockscreenMediaSessionController.addListener(mediaListener)
        snapshot = LockscreenMediaSessionController.currentSnapshot
        reloadWallpaperAppearanceAsync()
        updateVisibilityState()
        syncBackdropView()
        syncFrameLoop()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 && colorsChangedListener == null) {
            try {
                val wm = WallpaperManager.getInstance(context)
                val listener = WallpaperManager.OnColorsChangedListener { _, which ->
                    if ((which and (WallpaperManager.FLAG_LOCK or WallpaperManager.FLAG_SYSTEM)) != 0) {
                        reloadWallpaperAppearanceAsync()
                    }
                }
                colorsChangedListener = listener
                wm.addOnColorsChangedListener(listener, Handler(Looper.getMainLooper()))
            } catch (_: Throwable) {}
        }
    }

    override fun onDetachedFromWindow() {
        longPressRunnable?.let { longPressHandler.removeCallbacks(it) }
        longPressRunnable = null
        tickerRunning = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        morphSpring?.cancel()
        heroPosterSpring?.cancel()
        LockscreenMediaSessionController.removeListener(mediaListener)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            (colorsChangedListener as? WallpaperManager.OnColorsChangedListener)?.let { listener ->
                try { WallpaperManager.getInstance(context).removeOnColorsChangedListener(listener) } catch (_: Throwable) {}
            }
        }
        colorsChangedListener = null
        val oldThumb = cachedWallpaperThumb
        cachedWallpaperThumb = null
        oldThumb?.takeIf { !it.isRecycled }?.recycle()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val exactW = MeasureSpec.makeMeasureSpec(CaveArtXposedModule.screenW.toInt().coerceAtLeast(1), MeasureSpec.EXACTLY)
        val exactH = MeasureSpec.makeMeasureSpec(CaveArtXposedModule.screenH.toInt().coerceAtLeast(1), MeasureSpec.EXACTLY)
        super.onMeasure(exactW, exactH)
    }

    override fun onDraw(canvas: Canvas) {
        val style = LockscreenMediaStyle.fromId(clockConfig.lockscreenMediaStyle)
        if (visibility != View.VISIBLE || !snapshot.isActive || style == LockscreenMediaStyle.DISABLED) {
            lastHitLayout = MediaHitLayout()
            return
        }

        val sw = CaveArtXposedModule.screenW
        val sh = CaveArtXposedModule.screenH
        val zoom = CaveArtXposedModule.activeClock?.telemetryZoom ?: LockscreenLayoutSpec.DEFAULT_WALLPAPER_ZOOM

        val rectToDraw = liveResizeOverrideRect ?: if (!currentCardRect.isEmpty) {
            currentCardRect
        } else {
            LockscreenMediaKitRenderer.computeDefaultMediaCardRect(
                preset = activePreset,
                config = clockConfig,
                screenW = sw,
                screenH = sh,
                density = density,
                udfpsY = CaveArtXposedModule.cachedUdfpsY,
                udfpsRadius = CaveArtXposedModule.cachedUdfpsRadius
            )
        }

        getLocationOnScreen(screenPos)
        canvas.save()
        canvas.translate(-screenPos[0].toFloat(), -screenPos[1].toFloat())

        lastHitLayout = LockscreenMediaKitRenderer.draw(
            canvas = canvas,
            snapshot = snapshot,
            config = clockConfig,
            screenW = sw,
            screenH = sh,
            density = density,
            cardRect = rectToDraw,
            preset = activePreset,
            artRotationDeg = artRotationDeg,
            wavePhaseRad = wavePhaseRad,
            marqueeElapsedSec = marqueeElapsedSec,
            wallpaperBitmap = cachedWallpaperThumb,
            wallpaperZoom = zoom,
            scrubOverridePosMs = scrubPosMs,
            isNightMode = NotificationKitRenderer.isSystemNightMode(context),
            alphaScale = (1f - dozeAmount * 2f).coerceIn(0f, 1f),
            pressedKind = pressedKind,
            showResizeOverlay = runtimeResizeMode && !isHeroPosterOpen(),
            drawBackdrop = false,
            isHeroPoster = heroPosterProgress > 0.28f
        )

        canvas.restore()
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (visibility != View.VISIBLE || !snapshot.isActive) return false
        getLocationOnScreen(screenPos)
        val sx = ev.x + screenPos[0].toFloat()
        val sy = ev.y + screenPos[1].toFloat()

        fun cancelLongPress() {
            longPressRunnable?.let { longPressHandler.removeCallbacks(it) }
            longPressRunnable = null
        }

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelLongPress()
                downX = sx
                downY = sy
                val hit = lastHitLayout.targets.firstOrNull { it.bounds.contains(sx, sy) }
                downTargetKind = hit?.kind
                pressedKind = hit?.kind
                if (runtimeResizeMode && hit?.kind == MediaHitKind.RESIZE_HANDLE) {
                    isResizingWithArc = true
                    resizeStartP = activePreset.id.toFloat()
                    lastSnappedPresetId = activePreset.id
                    val card = if (!currentCardRect.isEmpty) currentCardRect else lastHitLayout.cardBounds
                    resizeAnchorCx = if (!card.isEmpty) card.centerX() else CaveArtXposedModule.screenW * 0.5f
                    resizeAnchorBottom = if (!card.isEmpty) card.bottom else CaveArtXposedModule.screenH * 0.72f
                    parent?.requestDisallowInterceptTouchEvent(true)
                } else if (hit?.kind == MediaHitKind.SEEKBAR && snapshot.durationMs > 0L) {
                    isScrubbingSeekbar = true
                    updateScrubFromX(sx)
                    parent?.requestDisallowInterceptTouchEvent(true)
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                } else if (!isHeroPosterOpen() && hit != null && !runtimeResizeMode) {
                    val r = Runnable {
                        longPressRunnable = null
                        runtimeResizeMode = true
                        downTargetKind = null
                        pressedKind = null
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        invalidate()
                    }
                    longPressRunnable = r
                    longPressHandler.postDelayed(r, 380L)
                }
                invalidate()
                return hit != null || runtimeResizeMode
            }
            MotionEvent.ACTION_MOVE -> {
                if (isResizingWithArc) {
                    val stepPx = 92f * density
                    val deltaSteps = ((sx - downX) * 0.65f + (sy - downY) * 0.85f) / stepPx
                    val liveP = (resizeStartP + deltaSteps).coerceIn(0f, 2f)
                    val nextPreset = when {
                        liveP < 0.50f -> MediaSizePreset.PILL
                        liveP <= 1.50f -> MediaSizePreset.MEDIUM
                        else -> MediaSizePreset.BIG
                    }
                    if (nextPreset.id != lastSnappedPresetId) {
                        lastSnappedPresetId = nextPreset.id
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        applyRuntimePresetChange(nextPreset, persist = false)
                    }
                    liveResizeOverrideRect = LockscreenMediaKitRenderer.computeLiveResizedMediaRect(
                        liveProgress = liveP,
                        anchorCenterX = resizeAnchorCx,
                        anchorBottomY = resizeAnchorBottom,
                        scale = clockConfig.lockscreenMediaScale,
                        screenW = CaveArtXposedModule.screenW,
                        screenH = CaveArtXposedModule.screenH,
                        density = density,
                        udfpsY = CaveArtXposedModule.cachedUdfpsY,
                        udfpsRadius = CaveArtXposedModule.cachedUdfpsRadius
                    )
                    CaveArtXposedModule.refreshClockCollapseState(context)
                    invalidate()
                    return true
                }
                if (isScrubbingSeekbar) {
                    updateScrubFromX(sx)
                    invalidate()
                    return true
                }
                val dx = abs(sx - downX)
                val dy = abs(sy - downY)
                if (dx > touchSlop || dy > touchSlop) {
                    cancelLongPress()
                    if (pressedKind != null) {
                        pressedKind = null
                        invalidate()
                    }
                    if (dy > touchSlop * 2f && dy > dx * 1.4f) {
                        val deltaY = sy - downY
                        if (activePreset == MediaSizePreset.PILL) {
                            if (deltaY < -36f * density && !isHeroPosterOpen()) {
                                setHeroPosterOpen(true)
                                downTargetKind = null
                                return true
                            } else if (deltaY > 36f * density && isHeroPosterOpen()) {
                                setHeroPosterOpen(false)
                                downTargetKind = null
                                return true
                            }
                        } else {
                            if (deltaY > 36f * density) {
                                stepSizeDown()
                                downTargetKind = null
                                return true
                            } else if (deltaY < -36f * density) {
                                stepSizeUp()
                                downTargetKind = null
                                return true
                            }
                        }
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                cancelLongPress()
                parent?.requestDisallowInterceptTouchEvent(false)
                if (isResizingWithArc) {
                    isResizingWithArc = false
                    liveResizeOverrideRect = null
                    pressedKind = null
                    performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    applyRuntimePresetChange(activePreset, persist = true)
                    CaveArtXposedModule.refreshClockCollapseState(context)
                    invalidate()
                    return true
                }
                if (isScrubbingSeekbar) {
                    val targetMs = scrubPosMs
                    isScrubbingSeekbar = false
                    scrubPosMs = null
                    pressedKind = null
                    if (targetMs != null) {
                        LockscreenMediaSessionController.seekTo(targetMs)
                    }
                    performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    invalidate()
                    return true
                }

                val wasKind = downTargetKind
                downTargetKind = null
                pressedKind = null
                invalidate()

                val dx = abs(sx - downX)
                val dy = abs(sy - downY)
                if (dx < touchSlop && dy < touchSlop) {
                    if (wasKind != null) {
                        handleMediaTap(wasKind)
                    } else if (runtimeResizeMode) {
                        exitRuntimeResizeMode()
                    }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelLongPress()
                parent?.requestDisallowInterceptTouchEvent(false)
                if (isResizingWithArc) {
                    isResizingWithArc = false
                    liveResizeOverrideRect = null
                }
                isScrubbingSeekbar = false
                scrubPosMs = null
                downTargetKind = null
                pressedKind = null
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(ev)
    }

    private fun applyRuntimePresetChange(next: MediaSizePreset, persist: Boolean) {
        val nextCfg = clockConfig.copy(
            lockscreenMediaStyle = LockscreenMediaStyle.DYNAMIC_ISLAND.id,
            lockscreenMediaSizePreset = next.id,
            lockscreenMediaExpandedOnStart = false,
            lockscreenMediaY = -1f
        )
        clockConfig = nextCfg
        activePreset = next
        CaveArtXposedModule.activeClock?.clockConfig = nextCfg
        CaveArtXposedModule.refreshClockCollapseState(context)
        CaveArtXposedModule.activeStage?.applySynchronizedFrame()
        if (persist) {
            Thread {
                try {
                    context.contentResolver.call(
                        Uri.parse("content://com.android.CaveArt.settings"),
                        "saveClockKitConfig",
                        null,
                        android.os.Bundle().apply {
                            putString("clockkit_config", LockscreenConfigStore.toJson(nextCfg))
                        }
                    )
                } catch (_: Throwable) {}
            }.start()
        }
    }

    private fun stepSizeUp() {
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        val next = when (activePreset) {
            MediaSizePreset.PILL -> MediaSizePreset.MEDIUM
            MediaSizePreset.MEDIUM -> MediaSizePreset.BIG
            MediaSizePreset.BIG -> MediaSizePreset.BIG
        }
        if (next != activePreset) applyRuntimePresetChange(next, persist = true)
    }

    private fun stepSizeDown() {
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        val next = when (activePreset) {
            MediaSizePreset.BIG -> MediaSizePreset.MEDIUM
            MediaSizePreset.MEDIUM -> MediaSizePreset.PILL
            MediaSizePreset.PILL -> MediaSizePreset.PILL
        }
        if (next != activePreset) applyRuntimePresetChange(next, persist = true)
    }

    private fun updateScrubFromX(sx: Float) {
        val sb = lastHitLayout.seekbarBounds
        if (sb.width() <= 1f || snapshot.durationMs <= 0L) return
        val frac = ((sx - sb.left) / sb.width()).coerceIn(0f, 1f)
        scrubPosMs = (snapshot.durationMs * frac).toLong()
    }

    private fun handleMediaTap(kind: MediaHitKind) {
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        when (kind) {
            MediaHitKind.PILL_BODY -> {
                if (activePreset == MediaSizePreset.PILL) {
                    setHeroPosterOpen(true)
                }
            }
            MediaHitKind.ARTWORK_CARD -> {
                if (isHeroPosterOpen()) {
                    setHeroPosterOpen(false)
                } else if (snapshot.sessionActivity != null) {
                    CaveArtNotifSystemBridge.launchPendingIntent(context, snapshot.sessionActivity)
                }
            }
            MediaHitKind.PLAY_PAUSE -> LockscreenMediaSessionController.togglePlayPause(context)
            MediaHitKind.NEXT -> LockscreenMediaSessionController.skipToNext()
            MediaHitKind.PREV -> LockscreenMediaSessionController.skipToPrevious()
            MediaHitKind.FAVORITE -> LockscreenMediaSessionController.triggerFavorite()
            MediaHitKind.SHUFFLE_REPEAT -> LockscreenMediaSessionController.triggerShuffleOrRepeat()
            MediaHitKind.OUTPUT_SELECTOR -> LockscreenMediaSessionController.openOutputSwitcher(context) { pi ->
                CaveArtNotifSystemBridge.launchPendingIntent(context, pi)
            }
            MediaHitKind.SEEKBAR, MediaHitKind.RESIZE_HANDLE -> {}
        }
    }
}
