package com.android.CaveArt.xposed

import android.content.Context
import android.graphics.*
import android.os.Build
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.widget.OverScroller
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.android.CaveArt.lockscreenkit.*
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class EditorLayerScope { ALL, BACKGROUND, CLOCK, SUBJECT }

internal enum class ActionKind { SLIDER, CHOICE, QUICK_CHIPS, TOGGLE, FONT, COLOR }

internal data class OverlayAction(
    val id: String,
    val label: String,
    val iconKind: ToolbarIconKind,
    val kind: ActionKind,
    val getVal: () -> Float = { 0f },
    val setVal: (Float) -> Unit = {},
    val range: ClosedFloatingPointRange<Float> = 0f..1f,
    val formatter: (Float) -> String = { String.format("%.1f", it) },
    val control: ClockControl? = null
)

internal data class OverlayTheme(
    val isNight: Boolean,
    val accentColor: Int,
    val surfaceOverlayColor: Int,
    val onSurfaceColor: Int,
    val onSurfaceMuted: Int,
    val activePillBg: Int,
    val sheetBgColor: Int,
    val chipBgColor: Int
)

internal class UnifiedLineIconView(
    ctx: Context,
    private val kind: ToolbarIconKind,
    private val tint: Int,
    private val targetSizePx: Int
) : View(ctx) {
    private val strokePx = 1.85f * resources.displayMetrics.density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(targetSizePx, targetSizePx)
    }

    override fun onDraw(canvas: Canvas) {
        val sz = min(width, height).toFloat()
        if (sz <= 0f) return
        LockscreenToolbarIcons.draw(canvas, kind, tint, sz, strokePx)
    }
}

internal class FastScrollIndicatorView(ctx: Context) : View(ctx) {
    private val density = resources.displayMetrics.density
    private var scrollStyle = 0
    private var count = 1
    private var activePage = 0
    private var pageOffset = 0f
    private var isDragging = false
    private var rawDragOffset = 0f
    private var initialPage = 0
    private var lastX = 0f
    private var animatedOffsetPx = 0f
    private var accent = Color.parseColor("#0F5D73")
    private var base = Color.parseColor("#191C1E")

    private val springHolder = FloatValueHolder(0f)
    private val springAnim = SpringAnimation(springHolder).apply {
        spring = SpringForce(0f).apply {
            dampingRatio = 0.75f
            stiffness = 320f
        }
        addUpdateListener { _, value, _ ->
            animatedOffsetPx = value
            invalidate()
        }
    }

    var onPageSelected: ((Int) -> Unit)? = null

    fun setScrollStyle(style: Int) {
        scrollStyle = style
        invalidate()
    }

    fun setPageCount(c: Int) {
        count = c.coerceAtLeast(1)
        invalidate()
    }

    fun setPage(page: Int, frac: Float) {
        activePage = page.coerceIn(0, count - 1)
        pageOffset = frac
        if (!isDragging) {
            val target = frac * 38f * density
            springAnim.cancel()
            animatedOffsetPx = target
            springHolder.value = target
        }
        invalidate()
    }

    fun setColors(accentCol: Int, baseCol: Int) {
        accent = accentCol
        base = baseCol
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        LockscreenToolbarIcons.drawFastScrollIndicator(
            canvas = canvas,
            width = width.toFloat(),
            height = height.toFloat(),
            density = density,
            scrollStyle = scrollStyle,
            count = count,
            activePage = activePage,
            animatedOffsetPx = animatedOffsetPx,
            isDragging = isDragging,
            accent = accent,
            baseColor = base
        )
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (count <= 1 || width <= 0) return false
        val maxDragPx = ((width / 2f) - (16f * density)).coerceAtLeast(1f)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isDragging = true
                initialPage = activePage
                rawDragOffset = 0f
                lastX = ev.x
                springAnim.cancel()
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - lastX
                lastX = ev.x
                rawDragOffset = (rawDragOffset + dx).coerceIn(-maxDragPx, maxDragPx)
                springAnim.animateToFinalPosition(rawDragOffset)

                val dragFraction = rawDragOffset / maxDragPx
                val calculated = if (dragFraction > 0f) {
                    initialPage + dragFraction * (count - 1 - initialPage)
                } else {
                    initialPage + dragFraction * initialPage
                }
                val target = calculated.roundToInt().coerceIn(0, count - 1)
                if (target != activePage) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    activePage = target
                    onPageSelected?.invoke(target)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                rawDragOffset = 0f
                springAnim.animateToFinalPosition(pageOffset * 38f * density)
                return true
            }
        }
        return super.onTouchEvent(ev)
    }

    override fun onDetachedFromWindow() {
        springAnim.cancel()
        super.onDetachedFromWindow()
    }
}

internal class SlimRulerSliderView(ctx: Context) : View(ctx) {
    private val density = resources.displayMetrics.density
    private fun dpf(v: Float): Float = v * density

    private var labelText = ""
    private var minVal = 0f
    private var maxVal = 1f
    private var curVal = 0f
    private var valueFormatter: (Float) -> String = { String.format("%.1f", it) }
    private var accent = Color.parseColor("#0F5D73")
    private var onSurface = Color.parseColor("#191C1E")
    private var normalTickColor = Color.argb(65, 25, 28, 30)
    private var majorTickColor = Color.argb(155, 25, 28, 30)
    private var iconKind = ToolbarIconKind.OPTIONS
    private var lastTickIdx = -1

    var onValueChanged: ((Float) -> Unit)? = null

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun configure(
        iconKind: ToolbarIconKind,
        label: String,
        value: Float,
        min: Float,
        max: Float,
        formatter: (Float) -> String,
        accent: Int,
        textColor: Int,
        tickMuted: Int,
        tickMajor: Int
    ) {
        this.iconKind = iconKind
        this.labelText = label
        this.curVal = value
        this.minVal = min
        this.maxVal = max
        this.valueFormatter = formatter
        this.accent = accent
        this.onSurface = textColor
        this.normalTickColor = tickMuted
        this.majorTickColor = tickMajor
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()

        canvas.save()
        canvas.translate(dpf(4f), dpf(2f))
        LockscreenToolbarIcons.draw(canvas, iconKind, accent, dpf(15f), dpf(1.4f))
        canvas.restore()

        textPaint.textSize = dpf(12.5f)
        textPaint.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        textPaint.color = onSurface
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(labelText, dpf(26f), dpf(14f), textPaint)

        textPaint.color = accent
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        canvas.drawText(valueFormatter(curVal), w - dpf(4f), dpf(14f), textPaint)

        val progress = ((curVal - minVal) / (maxVal - minVal).coerceAtLeast(0.0001f)).coerceIn(0f, 1f)
        val trackTop = dpf(24f)
        LockscreenToolbarIcons.drawRulerTrack(
            canvas = canvas,
            width = w,
            trackTop = trackTop,
            trackHeight = (height - trackTop).coerceAtLeast(dpf(24f)),
            density = density,
            progress = progress,
            accent = accent,
            normalTickColor = normalTickColor,
            majorTickColor = majorTickColor
        )
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (width <= 0) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val w = width.toFloat()
                val progress = (ev.x / w).coerceIn(0f, 1f)
                curVal = minVal + progress * (maxVal - minVal)
                onValueChanged?.invoke(curVal)

                val totalTicks = (w / dpf(5f)).toInt().coerceAtLeast(1)
                val tickIdx = (progress * totalTicks).toInt()
                if (tickIdx != lastTickIdx) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                    } else {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                    lastTickIdx = tickIdx
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(ev)
    }
}

internal class LockscreenPreviewCanvasView(ctx: Context) : View(ctx) {
    private val density = resources.displayMetrics.density
    private fun dpf(v: Float): Float = v * density

    var sceneProvider: (() -> LockscreenSceneParams)? = null
    var getConfig: () -> LockscreenConfig = { LockscreenConfig() }
    var getStatusBarPadPx: () -> Int = { 0 }
    var getNavBarPadPx: () -> Int = { 0 }
    var isClockFocused: () -> Boolean = { true }
    var onConfigChanged: (LockscreenConfig) -> Unit = {}
    var onTapClockFocus: () -> Unit = {}
    var onTapMediaFocus: () -> Unit = {}
    var onPeekChanged: () -> Unit = {}

    fun currentPeekGroupId(): String? = previewPeekGroupId
    fun currentExpandedGroupId(): String? = previewExpandedGroupId
    fun currentHeroPosterProgress(): Float = heroPosterProgress
    fun currentMediaResizeOverrideRect(): RectF? = mediaResizeOverrideRect

    private var isHeroPosterOpen = false
    private var heroPosterProgress = 0f
    private val heroPosterHolder = FloatValueHolder(0f)
    private var heroPosterSpring: SpringAnimation? = null
    private var mediaResizeOverrideRect: RectF? = null

    private val clockBounds = RectF()
    private var lastSceneResult: LockscreenSceneDrawResult? = null
    private var lastPreviewNotifStyleId: Int = -1
    private var previewExpandedGroupId: String? = null
    private var previewCollapsingGroupId: String? = null
    private var previewExpandProgress: Float = 0f
    private val previewExpandHolder = FloatValueHolder(0f)
    private var previewExpandSpring: SpringAnimation? = null
    private var previewPeekGroupId: String? = null
    private var previewPeekProgress: Float = 0f
    private var previewPeekAlpha: Float = 0f
    private val previewPeekHolder = FloatValueHolder(0f)
    private val previewPeekAlphaHolder = FloatValueHolder(0f)
    private var previewPeekSpring: SpringAnimation? = null
    private var previewPeekAlphaSpring: SpringAnimation? = null

    private var isCardDragging = false
    private var isDraggingNotifs = false
    private var isResizingMedia = false
    private var mediaHitAtDown: MediaHitTarget? = null
    private var rawMediaX = 0f
    private var rawMediaY = 0f
    private var resizeStartP = 0f
    private var resizeAnchorCx = 0f
    private var resizeAnchorBottom = 0f
    private var lastSnappedPresetId = -1
    private var dragMode = "CLOCK"
    private var downXView = 0f
    private var downYView = 0f
    private var notifTouchMoved = false
    private var lastX = 0f
    private var lastY = 0f
    private var rawClockX = 0f
    private var rawClockY = 0f
    private var rawNotifClockX = 0f
    private var rawNotifClockY = 0f
    private var rawDateX = 0f
    private var rawDateY = 0f
    private var rawNotifX = 0f
    private var rawNotifY = 0f
    private var isCollapsedModeAtDown = false
    private var wasNotifBelowClockAtDown = true
    private var isSnappedCenter = false

    private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(175, 255, 255, 255)
        setStyle(Paint.Style.STROKE)
        strokeWidth = dpf(1.8f)
        pathEffect = DashPathEffect(floatArrayOf(dpf(6f), dpf(5f)), 0f)
    }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 120, 200, 255)
        setStyle(Paint.Style.STROKE)
        strokeWidth = dpf(1.5f)
    }

    private fun clamp(cfg: LockscreenConfig, resolveOverlap: Boolean): LockscreenConfig =
        LockscreenSceneRenderer.clampConfigToScreen(
            context = context,
            cfg = cfg,
            screenW = CaveArtXposedModule.screenW,
            screenH = CaveArtXposedModule.screenH,
            density = density,
            statusBarPadPx = getStatusBarPadPx(),
            navBarPadPx = getNavBarPadPx(),
            resolveDetachedOverlap = resolveOverlap,
            drawnClockBoundsPx = if (resolveOverlap) clockBounds else null,
            udfpsY = CaveArtXposedModule.cachedUdfpsY,
            udfpsRadius = CaveArtXposedModule.cachedUdfpsRadius
        )

    private val pinchDetector = ScaleGestureDetector(
        ctx,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val cfg = getConfig()
                val clockStyle = ClockEngine.getStyle(cfg.styleId)
                val zoomed = clockStyle.onPinchZoom(cfg, detector.scaleFactor)
                onConfigChanged(clamp(zoomed, true))
                return true
            }
        }
    )

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val rawParams = sceneProvider?.invoke() ?: return
        val hasNotifs = !rawParams.previewNotifications.isNullOrEmpty()
        if (!hasNotifs || rawParams.config.notificationStyle != lastPreviewNotifStyleId) {
            lastPreviewNotifStyleId = rawParams.config.notificationStyle
            previewExpandedGroupId = null
            previewCollapsingGroupId = null
            previewExpandProgress = 0f
            previewPeekGroupId = null
            previewPeekProgress = 0f
        }
        val params = if (hasNotifs) {
            rawParams.copy(
                previewExpandedGroupId = previewExpandedGroupId,
                previewCollapsingGroupId = previewCollapsingGroupId,
                previewExpandProgress = previewExpandProgress,
                previewPeekGroupId = previewPeekGroupId,
                previewPeekProgress = previewPeekProgress,
                previewPeekAlpha = previewPeekAlpha
            )
        } else rawParams
        lastSceneResult = LockscreenSceneRenderer.drawScene(context, canvas, width.toFloat(), params, clockBounds)

        val scale = width / CaveArtXposedModule.screenW.coerceAtLeast(1f)
        if ((isCardDragging || isDraggingNotifs) && isSnappedCenter) {
            canvas.drawLine(width / 2f, 0f, width / 2f, height.toFloat(), guidePaint)
        }
        val minLineGap = dpf(4f) * scale
        val mb = lastSceneResult?.mediaHitLayout?.cardBounds
        val mediaTopLimit = if (mb != null && !mb.isEmpty && !isHeroPosterOpen) (mb.top - dpf(4f)) * scale - minLineGap else Float.MAX_VALUE
        val nb = lastSceneResult?.notificationBoundsOnScreen
        val hasNotifBox = nb != null && !nb.isEmpty
        val nPadX = dpf(7f) * scale
        val nPadY = dpf(4f) * scale
        val notifTop = if (hasNotifBox) nb!!.top * scale - nPadY else Float.MAX_VALUE
        val notifBot = if (hasNotifBox) (nb!!.bottom * scale + nPadY).coerceAtMost(mediaTopLimit) else Float.MAX_VALUE

        if (!clockBounds.isEmpty) {
            val padX = dpf(10f) * scale
            val padY = dpf(5f) * scale
            val clockTop = clockBounds.top * scale - padY
            val nextTop = if (hasNotifBox && notifTop > clockTop + dpf(12f) * scale) notifTop - minLineGap else mediaTopLimit
            val clockBot = (clockBounds.bottom * scale + padY).coerceAtMost(nextTop)
            dashPaint.color = Color.argb(if (isCardDragging && dragMode == "CLOCK") 230 else if (isClockFocused()) 165 else 70, 255, 255, 255)
            dashPaint.strokeWidth = dpf(if (isCardDragging && dragMode == "CLOCK") 2.0f else 1.5f)
            if (clockBot > clockTop + dpf(8f) * scale) {
                canvas.drawRoundRect(
                    clockBounds.left * scale - padX, clockTop,
                    clockBounds.right * scale + padX, clockBot,
                    dpf(16f), dpf(16f), dashPaint
                )
            }
        }
        if (hasNotifBox && notifBot > notifTop + dpf(8f) * scale) {
            dashPaint.color = Color.argb(if (isDraggingNotifs) 235 else 150, 255, 255, 255)
            dashPaint.strokeWidth = dpf(if (isDraggingNotifs) 2.0f else 1.5f)
            canvas.drawRoundRect(
                nb!!.left * scale - nPadX, notifTop,
                nb.right * scale + nPadX, notifBot,
                dpf(18f), dpf(18f), dashPaint
            )
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        pinchDetector.onTouchEvent(event)
        if (pinchDetector.isInProgress) {
            isCardDragging = false
            return true
        }

        val previewScale = (width / CaveArtXposedModule.screenW.coerceAtLeast(1f)).coerceAtLeast(0.1f)
        val cfg = getConfig()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                val sceneNow = sceneProvider?.invoke()
                val styleNow = NotificationStyle.fromId(cfg.notificationStyle)
                isCollapsedModeAtDown = styleNow.collapsesClockWhenNotifsPresent &&
                    (sceneNow?.notificationProgress ?: 0f) > 0.05f
                rawClockX = cfg.clockX
                rawClockY = cfg.clockY
                rawNotifClockX = if (cfg.notifClockY >= 0f || abs(cfg.notifClockX) > 0.01f) {
                    cfg.notifClockX
                } else if (!clockBounds.isEmpty) {
                    (clockBounds.centerX() - (CaveArtXposedModule.screenW / 2f)) / density
                } else 0f
                rawNotifClockY = if (cfg.notifClockY >= 0f) {
                    cfg.notifClockY
                } else if (!clockBounds.isEmpty) {
                    clockBounds.top / density
                } else LockscreenLayoutSpec.NOTIF_CLOCK_TOP_DP
                rawDateX = cfg.dateX
                rawDateY = cfg.dateY
                rawNotifX = cfg.notificationX
                val curNotifRect = lastSceneResult?.notificationBoundsOnScreen
                rawNotifY = if (cfg.notificationY >= 0f) {
                    cfg.notificationY
                } else if (curNotifRect != null && !curNotifRect.isEmpty) {
                    curNotifRect.top / density
                } else (CaveArtXposedModule.screenH * 0.45f) / density
                isCardDragging = false
                isDraggingNotifs = false

                val clockStyle = ClockEngine.getStyle(cfg.styleId)
                val extDate = clockStyle.datePolicy(cfg) == ClockDatePolicy.EXTERNAL_STANDARD && cfg.atGlanceEnabled
                val dateSp = LockscreenSceneRenderer.computeDateSizeSp(cfg)
                val snap = AtAGlanceDataCollector.collect(context, cfg)
                val glanceM = AtAGlanceRenderer.measure(cfg, snap, density, dateSp, CaveArtXposedModule.screenW)

                val scaledDateTop = (cfg.dateY * density) * previewScale
                val scaledDateBottom = ((cfg.dateY * density) + glanceM.heightPx) * previewScale
                val scaledDateCenterX = ((CaveArtXposedModule.screenW / 2f) + cfg.dateX * density) * previewScale
                val scaledDateHalfW = (glanceM.widthPx / 2f) * previewScale
                val hitPad = dpf(LockscreenLayoutSpec.DATE_HIT_PAD_DP) * previewScale

                val hitDate = extDate && !cfg.dateAttached &&
                    event.y in (scaledDateTop - hitPad)..(scaledDateBottom + hitPad) &&
                    event.x in (scaledDateCenterX - scaledDateHalfW - hitPad)..(scaledDateCenterX + scaledDateHalfW + hitPad)

                val nativeTapX = event.x / previewScale
                val nativeTapY = event.y / previewScale
                val mediaHitLayout = lastSceneResult?.mediaHitLayout
                mediaHitAtDown = mediaHitLayout?.targets?.firstOrNull { it.bounds.contains(nativeTapX, nativeTapY) }
                val mediaCardBounds = mediaHitLayout?.cardBounds
                val mediaPad = 10f * density
                val hitMedia = mediaHitAtDown != null || (mediaCardBounds != null && !mediaCardBounds.isEmpty &&
                    nativeTapX in (mediaCardBounds.left - mediaPad)..(mediaCardBounds.right + mediaPad) &&
                    nativeTapY in (mediaCardBounds.top - mediaPad)..(mediaCardBounds.bottom + mediaPad))

                val notifBounds = lastSceneResult?.notificationBoundsOnScreen
                val notifPad = dpf(10f) * previewScale
                val hitNotif = !hitMedia && notifBounds != null && !notifBounds.isEmpty &&
                    event.x in (notifBounds.left * previewScale - notifPad)..(notifBounds.right * previewScale + notifPad) &&
                    event.y in (notifBounds.top * previewScale - notifPad)..(notifBounds.bottom * previewScale + notifPad)

                rawMediaX = cfg.lockscreenMediaX
                rawMediaY = if (cfg.lockscreenMediaY >= 0f) cfg.lockscreenMediaY
                else if (mediaCardBounds != null && !mediaCardBounds.isEmpty) mediaCardBounds.top / density
                else (CaveArtXposedModule.screenH * 0.56f) / density
                val curMediaPreset = LockscreenMediaKitRenderer.resolveSizePreset(cfg)
                resizeStartP = curMediaPreset.id.toFloat()
                lastSnappedPresetId = curMediaPreset.id
                resizeAnchorCx = if (mediaCardBounds != null && !mediaCardBounds.isEmpty) mediaCardBounds.centerX() else CaveArtXposedModule.screenW * 0.5f
                resizeAnchorBottom = if (mediaCardBounds != null && !mediaCardBounds.isEmpty) mediaCardBounds.bottom else CaveArtXposedModule.screenH * 0.72f
                isResizingMedia = false

                downXView = event.x
                downYView = event.y
                notifTouchMoved = false
                dragMode = when {
                    hitMedia -> "MEDIA"
                    hitNotif -> "NOTIFS"
                    hitDate -> "DATE"
                    else -> "CLOCK"
                }
                if (dragMode == "MEDIA") onTapMediaFocus()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount > 1) return true
                val dx = event.x - lastX
                val dy = event.y - lastY
                if (dragMode == "NOTIFS") {
                    if (!notifTouchMoved && (abs(event.x - downXView) > 6f || abs(event.y - downYView) > 6f)) {
                        notifTouchMoved = true
                        isDraggingNotifs = true
                    }
                    if (isDraggingNotifs) {
                        val dxDp = (dx / previewScale) / density
                        val dyDp = (dy / previewScale) / density
                        rawNotifX += dxDp
                        rawNotifY += dyDp
                        val stEnum = NotificationStyle.fromId(cfg.notificationStyle)
                        val maxShiftDp = if (stEnum == NotificationStyle.CAPSULE_PILLS) {
                            ((CaveArtXposedModule.screenW / density) - 2f * LockscreenLayoutSpec.SIDE_SAFE_MARGIN_DP) * 0.45f
                        } else {
                            val nb = lastSceneResult?.notificationBoundsOnScreen
                            val nwDp = if (nb != null && !nb.isEmpty) nb.width() / density else 180f
                            (((CaveArtXposedModule.screenW / density) - 2f * LockscreenLayoutSpec.SIDE_SAFE_MARGIN_DP - nwDp) / 2f).coerceAtLeast(0f)
                        }
                        rawNotifX = rawNotifX.coerceIn(-maxShiftDp, maxShiftDp)
                        val minBelowDp = LockscreenLayoutSpec.COMPACT_DATE_TOP_DP + 24f + 84f + LockscreenLayoutSpec.NOTIF_PUSH_MARGIN_DP + 4f
                        if (!wasNotifBelowClockAtDown && rawNotifY >= minBelowDp) {
                            wasNotifBelowClockAtDown = true
                        }
                        val minNotifTopDp = if (wasNotifBelowClockAtDown) {
                            minBelowDp
                        } else {
                            LockscreenLayoutSpec.COMPACT_DATE_TOP_DP
                        }
                        val maxBottomDp = LockscreenSceneRenderer.computeNotificationsMaxBottomPx(
                            CaveArtXposedModule.screenH, density, CaveArtXposedModule.cachedUdfpsY, CaveArtXposedModule.cachedUdfpsRadius
                        ) / density
                        val nbRect = lastSceneResult?.notificationBoundsOnScreen
                        val notifHStripDp = if (stEnum == NotificationStyle.ICONS_ONLY || stEnum == NotificationStyle.FROSTED_PILL) {
                            (if (stEnum == NotificationStyle.FROSTED_PILL) 42f else if (cfg.notificationIconsBackdrop) 40f else 30f)
                        } else if (nbRect != null && !nbRect.isEmpty) {
                            nbRect.height() / density
                        } else 48f
                        val maxNotifTopDp = (maxBottomDp - notifHStripDp).coerceAtLeast(minNotifTopDp)
                        rawNotifY = rawNotifY.coerceIn(minNotifTopDp, maxNotifTopDp)
                        val clamped = clamp(cfg.copy(notificationX = rawNotifX, notificationY = rawNotifY), resolveOverlap = false)
                        rawNotifX = clamped.notificationX
                        rawNotifY = clamped.notificationY
                        val snapThresholdDp = (CaveArtXposedModule.screenW * LockscreenLayoutSpec.MAGNETIC_SNAP_WIDTH_RATIO) / density
                        val snapped = abs(clamped.notificationX) < snapThresholdDp
                        if (snapped && !isSnappedCenter) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        isSnappedCenter = snapped
                        onConfigChanged(clamped)
                    }
                    lastX = event.x
                    lastY = event.y
                    return true
                }

                if (!isCardDragging && (abs(dx) > 3f || abs(dy) > 3f)) isCardDragging = true

                if (isCardDragging) {
                    val dxDp = (dx / previewScale) / density
                    val dyDp = (dy / previewScale) / density

                    if (dragMode == "MEDIA") {
                        if (mediaHitAtDown?.kind == MediaHitKind.RESIZE_HANDLE) {
                            isResizingMedia = true
                            val totalDx = (event.x - downXView) / previewScale
                            val totalDy = (event.y - downYView) / previewScale
                            val stepPx = 92f * density
                            val liveP = (resizeStartP + (totalDx * 0.65f + totalDy * 0.85f) / stepPx).coerceIn(0f, 2f)
                            val nextPreset = when {
                                liveP < 0.50f -> MediaSizePreset.PILL
                                liveP <= 1.50f -> MediaSizePreset.MEDIUM
                                else -> MediaSizePreset.BIG
                            }
                            if (nextPreset.id != lastSnappedPresetId) {
                                lastSnappedPresetId = nextPreset.id
                                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                setHeroPosterPreview(false)
                                onConfigChanged(
                                    cfg.copy(
                                        lockscreenMediaStyle = LockscreenMediaStyle.DYNAMIC_ISLAND.id,
                                        lockscreenMediaSizePreset = nextPreset.id,
                                        lockscreenMediaExpandedOnStart = false,
                                        lockscreenMediaY = -1f
                                    )
                                )
                            }
                            mediaResizeOverrideRect = LockscreenMediaKitRenderer.computeLiveResizedMediaRect(
                                liveProgress = liveP,
                                anchorCenterX = resizeAnchorCx,
                                anchorBottomY = resizeAnchorBottom,
                                scale = cfg.lockscreenMediaScale,
                                screenW = CaveArtXposedModule.screenW,
                                screenH = CaveArtXposedModule.screenH,
                                density = density,
                                udfpsY = CaveArtXposedModule.cachedUdfpsY,
                                udfpsRadius = CaveArtXposedModule.cachedUdfpsRadius
                            )
                            invalidate()
                        } else {
                            rawMediaX += dxDp
                            rawMediaY += dyDp
                            val presetNow = LockscreenMediaKitRenderer.resolveSizePreset(cfg)
                            val (mwPx, mhPx) = LockscreenMediaKitRenderer.measureCardSizePx(
                                presetNow, cfg.lockscreenMediaScale, CaveArtXposedModule.screenW, density
                            )
                            val maxShiftDp = (((CaveArtXposedModule.screenW / density) - 2f * LockscreenLayoutSpec.SIDE_SAFE_MARGIN_DP - (mwPx / density)) / 2f).coerceAtLeast(0f)
                            rawMediaX = rawMediaX.coerceIn(-maxShiftDp, maxShiftDp)
                            val maxBotDp = LockscreenSceneRenderer.computeNotificationsMaxBottomPx(
                                CaveArtXposedModule.screenH, density, CaveArtXposedModule.cachedUdfpsY, CaveArtXposedModule.cachedUdfpsRadius
                            ) / density - 8f
                            val minTopDp = LockscreenSceneRenderer.computeMinSafeTopDp(getStatusBarPadPx().toFloat(), density)
                            rawMediaY = rawMediaY.coerceIn(minTopDp, (maxBotDp - (mhPx / density)).coerceAtLeast(minTopDp))
                            onConfigChanged(cfg.copy(lockscreenMediaX = rawMediaX, lockscreenMediaY = rawMediaY))
                        }
                    } else if (dragMode == "DATE") {
                        rawDateX += dxDp
                        rawDateY += dyDp
                        val clamped = clamp(cfg.copy(dateX = rawDateX, dateY = rawDateY), resolveOverlap = false)
                        rawDateX = clamped.dateX
                        rawDateY = clamped.dateY
                        onConfigChanged(clamped)
                    } else {
                        val styleNow = NotificationStyle.fromId(cfg.notificationStyle)
                        val liveCollapsed = styleNow.collapsesClockWhenNotifsPresent &&
                            ((sceneProvider?.invoke()?.notificationProgress ?: 0f) > 0.05f)
                        if (liveCollapsed != isCollapsedModeAtDown) {
                            if (liveCollapsed) {
                                rawNotifClockX = rawClockX
                                rawNotifClockY = rawClockY
                            } else {
                                rawClockX = rawNotifClockX
                                rawClockY = rawNotifClockY
                            }
                            isCollapsedModeAtDown = liveCollapsed
                        }
                        if (isCollapsedModeAtDown) {
                            rawNotifClockX += dxDp
                            rawNotifClockY += dyDp
                            val clamped = clamp(cfg.copy(notifClockX = rawNotifClockX, notifClockY = rawNotifClockY), resolveOverlap = false)
                            rawNotifClockX = clamped.notifClockX
                            rawNotifClockY = clamped.notifClockY
                            val snapThresholdDp = (CaveArtXposedModule.screenW * LockscreenLayoutSpec.MAGNETIC_SNAP_WIDTH_RATIO) / density
                            val snapped = abs(clamped.notifClockX) < snapThresholdDp
                            if (snapped && !isSnappedCenter) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            isSnappedCenter = snapped
                            onConfigChanged(clamped)
                        } else {
                            rawClockX += dxDp
                            rawClockY += dyDp
                            val clamped = clamp(cfg.copy(clockX = rawClockX, clockY = rawClockY), resolveOverlap = false)
                            rawClockX = clamped.clockX
                            rawClockY = clamped.clockY
                            val snapThresholdDp = (CaveArtXposedModule.screenW * LockscreenLayoutSpec.MAGNETIC_SNAP_WIDTH_RATIO) / density
                            val snapped = abs(clamped.clockX) < snapThresholdDp
                            if (snapped && !isSnappedCenter) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            isSnappedCenter = snapped
                            onConfigChanged(clamped)
                        }
                    }
                }
                lastX = event.x
                lastY = event.y
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isResizingMedia) {
                    isResizingMedia = false
                    mediaResizeOverrideRect = null
                    performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    invalidate()
                }
                if (event.actionMasked == MotionEvent.ACTION_UP && !isCardDragging && dragMode == "MEDIA") {
                    val tapKind = mediaHitAtDown?.kind
                    val curPresetTap = LockscreenMediaKitRenderer.resolveSizePreset(cfg)
                    if (tapKind == MediaHitKind.PILL_BODY && curPresetTap == MediaSizePreset.PILL) {
                        setHeroPosterPreview(true)
                    } else if (tapKind == MediaHitKind.ARTWORK_CARD && isHeroPosterOpen) {
                        setHeroPosterPreview(false)
                    }
                } else if (event.actionMasked == MotionEvent.ACTION_UP && dragMode == "NOTIFS" && !notifTouchMoved) {
                    handleNotifPreviewTap(event.x / previewScale, event.y / previewScale, cfg)
                } else if (isCardDragging || isDraggingNotifs) {
                    val snapThresholdDp = (CaveArtXposedModule.screenW * LockscreenLayoutSpec.MAGNETIC_SNAP_WIDTH_RATIO) / density
                    val snapClockX = if (abs(cfg.clockX) < snapThresholdDp) 0f else cfg.clockX
                    val snapNotifClockX = if (abs(cfg.notifClockX) < snapThresholdDp) 0f else cfg.notifClockX
                    val snapDateX = if (!cfg.dateAttached && abs(cfg.dateX) < snapThresholdDp) 0f else cfg.dateX
                    val snapNotifX = if (abs(cfg.notificationX) < snapThresholdDp) 0f else cfg.notificationX
                    onConfigChanged(
                        clamp(
                            cfg.copy(
                                clockX = snapClockX,
                                notifClockX = snapNotifClockX,
                                dateX = snapDateX,
                                notificationX = snapNotifX
                            ),
                            resolveOverlap = true
                        )
                    )
                } else if (dragMode != "NOTIFS") {
                    if (isHeroPosterOpen) {
                        setHeroPosterPreview(false)
                    } else if (previewExpandedGroupId != null) {
                        togglePreviewExpand(previewExpandedGroupId!!)
                    } else if (previewPeekGroupId != null) {
                        animatePreviewPeek(null)
                    } else if (!isClockFocused()) {
                        onTapClockFocus()
                    }
                }
                isCardDragging = false
                isDraggingNotifs = false
                isSnappedCenter = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun handleNotifPreviewTap(tapNativeX: Float, tapNativeY: Float, cfg: LockscreenConfig) {
        val targets = lastSceneResult?.notificationHitLayout?.targets ?: return
        val hit = targets.firstOrNull { it.bounds.contains(tapNativeX, tapNativeY) } ?: return
        val style = NotificationStyle.fromId(cfg.notificationStyle)
        val samples = sceneProvider?.invoke()?.previewNotifications ?: return

        if (hit.kind == NotificationHitKind.ACTION_PILL) {
            performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        } else if (NotificationKitRenderer.isPillModeActive(
                cfg,
                hasActiveBigMedia = LockscreenMediaStyle.fromId(cfg.lockscreenMediaStyle) != LockscreenMediaStyle.DISABLED &&
                    LockscreenMediaKitRenderer.resolveSizePreset(cfg) == MediaSizePreset.BIG
            ) &&
            hit.kind == NotificationHitKind.ICON_PEEK && hit.groupId != null
        ) {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            animatePreviewPeek(if (previewPeekGroupId == hit.groupId) null else hit.groupId)
        } else if ((style == NotificationStyle.GROUPED_CARDS ||
                style == NotificationStyle.CAPSULE_PILLS ||
                style == NotificationStyle.FLUID_STEPPED) &&
            (hit.kind == NotificationHitKind.GROUP_CARD || hit.kind == NotificationHitKind.MESSAGE_ROW) &&
            hit.groupId != null
        ) {
            val grp = samples.firstOrNull { it.groupId == hit.groupId } ?: return
            if (grp.canExpand) {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                togglePreviewExpand(grp.groupId)
            }
        }
    }

    private fun togglePreviewExpand(groupId: String) {
        previewExpandSpring?.cancel()
        if (previewExpandedGroupId == groupId) {
            previewCollapsingGroupId = groupId
            previewExpandedGroupId = null
            onPeekChanged()
            previewExpandHolder.value = previewExpandProgress * 100f
            previewExpandSpring = SpringAnimation(previewExpandHolder).apply {
                spring = SpringForce(0f).apply {
                    stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
                    dampingRatio = 0.85f
                }
                addUpdateListener { _, value, _ ->
                    previewExpandProgress = (value / 100f).coerceIn(0f, 1f)
                    invalidate()
                }
                addEndListener { _, _, _, _ ->
                    previewCollapsingGroupId = null
                    previewExpandProgress = 0f
                    invalidate()
                }
                start()
            }
        } else {
            previewCollapsingGroupId = null
            previewExpandedGroupId = groupId
            onPeekChanged()
            val startP = if (previewExpandProgress > 0.01f) 0f else previewExpandProgress
            previewExpandHolder.value = startP * 100f
            previewExpandSpring = SpringAnimation(previewExpandHolder).apply {
                spring = SpringForce(100f).apply {
                    stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
                    dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING
                }
                addUpdateListener { _, value, _ ->
                    previewExpandProgress = (value / 100f).coerceIn(0f, 1f)
                    invalidate()
                }
                start()
            }
        }
    }

    private fun animatePreviewPeek(targetId: String?) {
        previewPeekSpring?.cancel()
        previewPeekAlphaSpring?.cancel()
        if (targetId == null) {
            onPeekChanged()
            previewPeekHolder.value = previewPeekProgress * 100f
            previewPeekSpring = SpringAnimation(previewPeekHolder).apply {
                minimumVisibleChange = 0.2f
                spring = SpringForce(0f).apply {
                    stiffness = M3MotionTokens.FAST_SPATIAL_STIFFNESS
                    dampingRatio = 0.86f
                }
                addUpdateListener { _, value, _ ->
                    previewPeekProgress = (value / 100f).coerceIn(0f, 1f)
                    invalidate()
                }
                addEndListener { _, _, _, _ ->
                    previewPeekGroupId = null
                    previewPeekProgress = 0f
                    previewPeekAlpha = 0f
                    onPeekChanged()
                    invalidate()
                }
                start()
            }
            previewPeekAlphaHolder.value = previewPeekAlpha * 100f
            previewPeekAlphaSpring = SpringAnimation(previewPeekAlphaHolder).apply {
                minimumVisibleChange = 0.2f
                spring = SpringForce(0f).apply {
                    stiffness = M3MotionTokens.DEFAULT_EFFECTS_STIFFNESS
                    dampingRatio = M3MotionTokens.DEFAULT_EFFECTS_DAMPING
                }
                addUpdateListener { _, value, _ ->
                    previewPeekAlpha = (value / 100f).coerceIn(0f, 1f)
                    invalidate()
                }
                start()
            }
        } else {
            previewPeekGroupId = targetId
            onPeekChanged()
            previewPeekHolder.value = previewPeekProgress * 100f
            previewPeekSpring = SpringAnimation(previewPeekHolder).apply {
                minimumVisibleChange = 0.2f
                spring = SpringForce(100f).apply {
                    stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
                    dampingRatio = 0.78f
                }
                addUpdateListener { _, value, _ ->
                    previewPeekProgress = (value / 100f).coerceIn(0f, 1.06f)
                    invalidate()
                }
                start()
            }
            previewPeekAlphaHolder.value = previewPeekAlpha * 100f
            previewPeekAlphaSpring = SpringAnimation(previewPeekAlphaHolder).apply {
                minimumVisibleChange = 0.2f
                spring = SpringForce(100f).apply {
                    stiffness = M3MotionTokens.DEFAULT_EFFECTS_STIFFNESS
                    dampingRatio = M3MotionTokens.DEFAULT_EFFECTS_DAMPING
                }
                addUpdateListener { _, value, _ ->
                    previewPeekAlpha = (value / 100f).coerceIn(0f, 1f)
                    invalidate()
                }
                start()
            }
        }
    }

    private fun setHeroPosterPreview(open: Boolean) {
        if (isHeroPosterOpen == open) return
        isHeroPosterOpen = open
        heroPosterSpring?.cancel()
        heroPosterHolder.value = heroPosterProgress * 100f
        heroPosterSpring = SpringAnimation(heroPosterHolder).apply {
            minimumVisibleChange = 0.2f
            spring = SpringForce(if (open) 100f else 0f).apply {
                stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
                dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING
            }
            addUpdateListener { _, value, _ ->
                heroPosterProgress = (value / 100f).coerceIn(0f, 1.05f)
                invalidate()
            }
            addEndListener { _, _, _, _ ->
                heroPosterProgress = if (open) 1f else 0f
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        heroPosterSpring?.cancel()
        previewExpandSpring?.cancel()
        previewPeekSpring?.cancel()
        previewPeekAlphaSpring?.cancel()
        super.onDetachedFromWindow()
    }
}

internal class StyleCarouselPagerView(ctx: Context) : ViewGroup(ctx) {
    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * density).roundToInt()
    private fun dpf(v: Float): Float = v * density

    private val styles = ClockEngine.styles
    private val cardViews = mutableListOf<View>()
    private val scroller = OverScroller(ctx, DecelerateInterpolator())
    private var velocityTracker: VelocityTracker? = null
    private val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop

    var sceneProviderForStyle: ((String) -> LockscreenSceneParams)? = null
    var onStyleSettled: ((ClockStyle) -> Unit)? = null
    var onStyleConfirmed: ((ClockStyle) -> Unit)? = null
    var onScrollProgress: ((Int, Float) -> Unit)? = null

    private var currentPage = 0
    private var cardWidth = 1
    private var cardHeight = 1
    private var pageStep = 1
    private var downX = 0f
    private var lastDragX = 0f
    private var isSwiping = false

    init {
        clipChildren = false
        clipToPadding = false
        styles.forEach { style ->
            val card = object : View(ctx) {
                init {
                    elevation = 0f
                    outlineProvider = object : ViewOutlineProvider() {
                        override fun getOutline(v: View, outline: Outline) {
                            outline.setRoundRect(0, 0, v.width, v.height, dpf(26f))
                        }
                    }
                    clipToOutline = true
                }

                override fun onDraw(canvas: Canvas) {
                    if (width <= 0 || height <= 0) return
                    val params = sceneProviderForStyle?.invoke(style.id) ?: return
                    LockscreenSceneRenderer.drawScene(context, canvas, width.toFloat(), params)
                }
            }
            cardViews.add(card)
            addView(card)
        }
    }

    fun setCurrentStyle(styleId: String) {
        val idx = styles.indexOfFirst { it.id == styleId }.coerceAtLeast(0)
        currentPage = idx
        scroller.abortAnimation()
        if (pageStep > 0) {
            scrollTo(idx * pageStep, 0)
            updateTransforms()
        }
        invalidateActiveCard()
    }

    fun smoothScrollToPage(page: Int) {
        val clamped = page.coerceIn(0, styles.size - 1)
        currentPage = clamped
        scroller.abortAnimation()
        scroller.startScroll(scrollX, 0, clamped * pageStep - scrollX, 0, 280)
        postInvalidateOnAnimation()
    }

    fun notifyAssetsLoaded() {
        cardViews.forEach { it.invalidate() }
    }

    fun invalidateActiveCard() {
        cardViews.getOrNull(currentPage)?.invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val aspect = (CaveArtXposedModule.screenW / CaveArtXposedModule.screenH.coerceAtLeast(1f)).coerceIn(0.35f, 0.75f)
        cardHeight = (h * 0.94f).roundToInt().coerceAtLeast(1)
        cardWidth = (cardHeight * aspect).roundToInt().coerceAtLeast(1)
        pageStep = cardWidth + dp(18f)
        val cw = MeasureSpec.makeMeasureSpec(cardWidth, MeasureSpec.EXACTLY)
        val ch = MeasureSpec.makeMeasureSpec(cardHeight, MeasureSpec.EXACTLY)
        cardViews.forEach { it.measure(cw, ch) }
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val top = ((b - t) - cardHeight) / 2
        val startLeft = ((r - l) - cardWidth) / 2
        cardViews.forEachIndexed { i, child ->
            val left = startLeft + i * pageStep
            child.layout(left, top, left + cardWidth, top + cardHeight)
        }
        scrollTo((currentPage * pageStep).coerceIn(0, max(0, (styles.size - 1) * pageStep)), 0)
        updateTransforms()
    }

    private fun updateTransforms() {
        if (pageStep <= 0) return
        val exactPage = scrollX.toFloat() / pageStep.toFloat()
        cardViews.forEachIndexed { i, child ->
            val offset = abs(exactPage - i).coerceIn(0f, 1f)
            val s = 0.88f + (1f - offset) * 0.12f
            child.scaleX = s
            child.scaleY = s
            child.alpha = 0.45f + (1f - offset) * 0.55f
        }
        val nearest = exactPage.roundToInt().coerceIn(0, styles.size - 1)
        onScrollProgress?.invoke(nearest, exactPage - nearest)
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.currX, 0)
            updateTransforms()
            postInvalidateOnAnimation()
        } else if (!isSwiping && pageStep > 0) {
            val settled = (scrollX.toFloat() / pageStep).roundToInt().coerceIn(0, styles.size - 1)
            if (settled != currentPage) {
                currentPage = settled
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onStyleSettled?.invoke(styles[settled])
                invalidateActiveCard()
            }
        }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain()
        velocityTracker?.addMovement(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.abortAnimation()
                downX = ev.x
                lastDragX = ev.x
                isSwiping = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = lastDragX - ev.x
                if (!isSwiping && abs(ev.x - downX) > touchSlop) isSwiping = true
                if (isSwiping) {
                    scrollTo((scrollX + dx.roundToInt()).coerceIn(0, max(0, (styles.size - 1) * pageStep)), 0)
                    updateTransforms()
                }
                lastDragX = ev.x
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isSwiping) {
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    var targetPage = (scrollX.toFloat() / pageStep).roundToInt()
                    if (abs(vx) > 650f) targetPage = if (vx < 0) (currentPage + 1) else (currentPage - 1)
                    targetPage = targetPage.coerceIn(0, styles.size - 1)
                    if (targetPage != currentPage) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onStyleSettled?.invoke(styles[targetPage])
                    }
                    smoothScrollToPage(targetPage)
                } else {
                    val tapOffset = ev.x - width / 2f
                    if (abs(tapOffset) < cardWidth * 0.52f) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        onStyleConfirmed?.invoke(styles[currentPage])
                    } else {
                        val next = if (tapOffset > 0) currentPage + 1 else currentPage - 1
                        if (next in styles.indices) {
                            onStyleSettled?.invoke(styles[next])
                            smoothScrollToPage(next)
                        }
                    }
                }
                velocityTracker?.recycle()
                velocityTracker = null
                isSwiping = false
                return true
            }
        }
        return super.onTouchEvent(ev)
    }
}
