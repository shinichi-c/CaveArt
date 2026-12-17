package com.android.CaveArt.lockscreenkit

import android.graphics.*
import android.text.TextPaint
import android.text.TextUtils
import java.lang.ref.WeakReference
import java.util.Locale
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

enum class LockscreenMediaStyle(val id: Int, val label: String) {
    DISABLED(0, "Off"),
    DYNAMIC_ISLAND(1, "Pill"),
    HERO_POSTER(2, "Hero Poster"),
    AUTO_STEPPED(3, "Auto Adaptive");

    companion object {
        fun fromId(id: Int): LockscreenMediaStyle =
            values().firstOrNull { it.id == id } ?: DYNAMIC_ISLAND
    }
}

enum class MediaSizePreset(val id: Int, val label: String) {
    PILL(0, "Pill"),
    MEDIUM(1, "Medium"),
    BIG(2, "Big");

    companion object {
        fun fromId(id: Int): MediaSizePreset =
            values().firstOrNull { it.id == id } ?: MEDIUM
    }
}

enum class MediaHitKind {
    PILL_BODY,
    PLAY_PAUSE,
    NEXT,
    PREV,
    SEEKBAR,
    OUTPUT_SELECTOR,
    FAVORITE,
    SHUFFLE_REPEAT,
    ARTWORK_CARD,
    RESIZE_HANDLE
}

data class MediaHitTarget(
    val kind: MediaHitKind,
    val bounds: RectF
)

data class MediaHitLayout(
    val totalBounds: RectF = RectF(),
    val cardBounds: RectF = RectF(),
    val seekbarBounds: RectF = RectF(),
    val resizeHandleBounds: RectF = RectF(),
    val targets: List<MediaHitTarget> = emptyList()
)

object LockscreenMediaKitRenderer {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val timePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private val clipPath = Path()
    private val wavePath = Path()
    private val glyphPath = Path()
    private val scratchMatrix = Matrix()

    @Volatile
    private var blurredArtSourceRef: WeakReference<Bitmap>? = null

    @Volatile
    private var cachedBlurredArt: Bitmap? = null

    @Synchronized
    private fun getOrCreateBlurredArt(art: Bitmap?): Bitmap? {
        if (art == null || art.isRecycled) return null
        val existing = cachedBlurredArt
        if (blurredArtSourceRef?.get() === art && existing != null && !existing.isRecycled) {
            return existing
        }
        val blurred = LockscreenSceneRenderer.createBlurredBackdrop(art, BackdropStyle.AMBIENT_GLOW)
        blurredArtSourceRef = WeakReference(art)
        if (existing != null && existing !== blurred && !existing.isRecycled) {
            existing.recycle()
        }
        cachedBlurredArt = blurred
        return blurred
    }

    fun resolveSizePreset(config: LockscreenConfig): MediaSizePreset {
        return MediaSizePreset.fromId(config.lockscreenMediaSizePreset)
    }

    fun measureCardSizePx(
        preset: MediaSizePreset,
        scale: Float,
        screenW: Float,
        density: Float
    ): Pair<Float, Float> {
        val s = scale.coerceIn(0.75f, 1.30f)
        val maxAvailW = (screenW - 36f * density).coerceAtLeast(180f * density)
        return when (preset) {
            MediaSizePreset.PILL -> {
                val w = ((screenW - 76f * density).coerceIn(216f * density, 310f * density) * s)
                    .coerceAtMost(maxAvailW)
                val h = (52f * density * s).coerceIn(44f * density, 66f * density)
                w to h
            }
            MediaSizePreset.MEDIUM -> {
                val w = ((screenW - 36f * density) * s).coerceIn(230f * density, maxAvailW)
                val h = (114f * density * s).coerceIn(96f * density, 146f * density)
                w to h
            }
            MediaSizePreset.BIG -> {
                val w = ((screenW - 44f * density) * s).coerceIn(244f * density, maxAvailW)
                val pad = 15f * density * s
                val artW = (w - pad * 2f).coerceAtLeast(120f * density)
                val artH = min(artW * 0.88f, 234f * density * s)
                val deckH = (138f * density * s).coerceIn(118f * density, 160f * density)
                w to (pad * 2f + artH + deckH)
            }
        }
    }

    fun measureMinBigCardHeightPx(scale: Float, density: Float): Float {
        val s = scale.coerceIn(0.75f, 1.10f)
        return (208f * density * s).coerceIn(194f * density, 232f * density)
    }

    fun measureHeroPosterSizePx(
        scale: Float,
        screenW: Float,
        density: Float
    ): Pair<Float, Float> {
        val s = scale.coerceIn(0.75f, 1.30f)
        val maxAvailW = (screenW - 36f * density).coerceAtLeast(180f * density)
        val w = ((screenW - 44f * density) * s).coerceIn(244f * density, maxAvailW)
        val artSide = min(w * 0.88f, 306f * density * s)
        val deckH = (146f * density * s).coerceIn(124f * density, 168f * density)
        val gap = 14f * density * s
        return w to (artSide + gap + deckH)
    }

    fun computeHeroPosterRect(
        config: LockscreenConfig,
        screenW: Float,
        screenH: Float,
        density: Float,
        udfpsY: Float = -1f,
        udfpsRadius: Float = 0f,
        minTopBoundPx: Float = 148f * density
    ): RectF {
        val (rawW, rawH) = measureHeroPosterSizePx(config.lockscreenMediaScale, screenW, density)
        val safeBottom = LockscreenSceneRenderer.computeNotificationsMaxBottomPx(
            screenH, density, udfpsY, udfpsRadius
        ) - 10f * density
        val availH = (safeBottom - minTopBoundPx).coerceAtLeast(160f * density)
        val fitScale = if (rawH > availH) (availH / rawH).coerceIn(0.66f, 1f) else 1f
        val w = rawW * fitScale
        val h = rawH * fitScale
        val sidePad = 18f * density
        val maxShiftX = ((screenW - sidePad * 2f - w) * 0.5f).coerceAtLeast(0f)
        val cx = (screenW * 0.5f) + (config.lockscreenMediaX * density).coerceIn(-maxShiftX, maxShiftX)
        val extraSpace = (availH - h).coerceAtLeast(0f)
        val topY = minTopBoundPx + (extraSpace * 0.42f)
        return RectF(cx - w * 0.5f, topY, cx + w * 0.5f, topY + h)
    }

    fun computeLiveResizedMediaRect(
        liveProgress: Float,
        anchorCenterX: Float,
        anchorBottomY: Float,
        scale: Float,
        screenW: Float,
        screenH: Float,
        density: Float,
        udfpsY: Float = -1f,
        udfpsRadius: Float = 0f,
        minTopBoundPx: Float = 96f * density
    ): RectF {
        val p = liveProgress.coerceIn(0f, 2f)
        val (wP, hP) = measureCardSizePx(MediaSizePreset.PILL, scale, screenW, density)
        val (wM, hM) = measureCardSizePx(MediaSizePreset.MEDIUM, scale, screenW, density)
        val (wB, hB) = measureCardSizePx(MediaSizePreset.BIG, scale, screenW, density)
        val (w, h) = if (p <= 1f) {
            (wP + (wM - wP) * p) to (hP + (hM - hP) * p)
        } else {
            val t = p - 1f
            (wM + (wB - wM) * t) to (hM + (hB - hM) * t)
        }
        val sidePad = 18f * density
        val minCx = sidePad + w * 0.5f
        val maxCx = (screenW - sidePad - w * 0.5f).coerceAtLeast(minCx)
        val cx = anchorCenterX.coerceIn(minCx, maxCx)
        val safeBottom = LockscreenSceneRenderer.computeNotificationsMaxBottomPx(
            screenH, density, udfpsY, udfpsRadius
        ) - 10f * density
        val maxTop = (safeBottom - h).coerceAtLeast(minTopBoundPx)
        val topY = (anchorBottomY - h).coerceIn(minTopBoundPx, maxTop)
        return RectF(cx - w * 0.5f, topY, cx + w * 0.5f, topY + h)
    }

    fun computeDefaultMediaCardRect(
        preset: MediaSizePreset,
        config: LockscreenConfig,
        screenW: Float,
        screenH: Float,
        density: Float,
        navBarPadPx: Int = 0,
        udfpsY: Float = -1f,
        udfpsRadius: Float = 0f,
        minTopBoundPx: Float = 148f * density,
        anchorBottomWhenBig: Boolean = false,
        overrideHeightPx: Float? = null
    ): RectF {
        val (rawW, rawH) = measureCardSizePx(preset, config.lockscreenMediaScale, screenW, density)
        val safeBottom = LockscreenSceneRenderer.computeNotificationsMaxBottomPx(
            screenH, density, udfpsY, udfpsRadius
        ) - 10f * density
        val availH = (safeBottom - minTopBoundPx).coerceAtLeast(52f * density)
        val minBigH = measureMinBigCardHeightPx(config.lockscreenMediaScale, density)
        val w: Float
        val h: Float
        if (preset == MediaSizePreset.BIG && overrideHeightPx != null) {
            w = rawW
            h = overrideHeightPx.coerceIn(minBigH, rawH)
        } else if (preset == MediaSizePreset.BIG && rawH > availH) {
            w = rawW
            h = availH.coerceIn(minBigH, rawH)
        } else {
            w = rawW
            h = rawH
        }
        val sidePad = 18f * density
        val maxShiftX = ((screenW - sidePad * 2f - w) * 0.5f).coerceAtLeast(0f)
        val cx = (screenW * 0.5f) + (config.lockscreenMediaX * density).coerceIn(-maxShiftX, maxShiftX)
        val maxTop = (safeBottom - h).coerceAtLeast(minTopBoundPx)

        val topY = if (anchorBottomWhenBig && preset == MediaSizePreset.BIG) {
            if (config.lockscreenMediaY >= 0f) {
                max(config.lockscreenMediaY * density, minTopBoundPx).coerceIn(minTopBoundPx, maxTop)
            } else {
                maxTop
            }
        } else if (config.lockscreenMediaY >= 0f) {
            (config.lockscreenMediaY * density).coerceIn(minTopBoundPx, maxTop)
        } else {
            if (preset == MediaSizePreset.BIG) {
                (minTopBoundPx + ((maxTop - minTopBoundPx) * 0.68f)).coerceIn(minTopBoundPx, maxTop)
            } else {
                maxTop
            }
        }
        return RectF(cx - w * 0.5f, topY, cx + w * 0.5f, topY + h)
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return String.format(Locale.getDefault(), "%02d:%02d", mins, secs)
    }

    fun drawBackdropOnly(
        canvas: Canvas,
        snapshot: MediaPlaybackSnapshot,
        config: LockscreenConfig,
        screenW: Float,
        screenH: Float,
        expandProgress: Float,
        wallpaperBitmap: Bitmap? = null,
        wallpaperZoom: Float = LockscreenLayoutSpec.DEFAULT_WALLPAPER_ZOOM,
        alphaScale: Float = 1f
    ) {
        val style = LockscreenMediaStyle.fromId(config.lockscreenMediaStyle)
        if (!snapshot.isActive || style == LockscreenMediaStyle.DISABLED) return
        val p = expandProgress.coerceIn(0f, 1f)
        if (p <= 0.01f) return
        val surfaceMode = NotificationSurfaceMode.fromId(config.notificationSurfaceMode)
        val frostBmp = NotificationKitRenderer.resolveFrostForMedia(wallpaperBitmap, surfaceMode)
        val frostMatrix = NotificationKitRenderer.buildFrostMatrixForMedia(
            frostBmp, wallpaperBitmap, screenW, screenH, wallpaperZoom
        )
        val scrimAlpha = M3NotifPhysicsMath.windowedProgress(p, 0.0f, 0.72f) * alphaScale.coerceIn(0f, 1f)
        drawExpandedBackdrop(canvas, snapshot, frostBmp, frostMatrix, screenW, screenH, scrimAlpha)
    }

    private fun drawExpandedBackdrop(
        canvas: Canvas,
        snapshot: MediaPlaybackSnapshot,
        frostBmp: Bitmap?,
        frostMatrix: Matrix?,
        screenW: Float,
        screenH: Float,
        alphaScale: Float
    ) {
        val alphaInt = (alphaScale.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        if (alphaInt <= 2) return

        val blurredArt = getOrCreateBlurredArt(snapshot.albumArt)
        if (blurredArt != null && !blurredArt.isRecycled) {
            val scale = max(screenW / blurredArt.width.toFloat(), screenH / blurredArt.height.toFloat()) * 1.15f
            val dw = blurredArt.width * scale
            val dh = blurredArt.height * scale
            scratchMatrix.reset()
            scratchMatrix.postScale(scale, scale)
            scratchMatrix.postTranslate((screenW - dw) * 0.5f, (screenH - dh) * 0.5f)
            artPaint.colorFilter = null
            artPaint.alpha = (alphaInt * 0.68f).roundToInt()
            canvas.drawBitmap(blurredArt, scratchMatrix, artPaint)
        } else if (frostBmp != null && !frostBmp.isRecycled && frostMatrix != null) {
            artPaint.colorFilter = null
            artPaint.alpha = (alphaInt * 0.78f).roundToInt()
            canvas.drawBitmap(frostBmp, frostMatrix, artPaint)
        }

        val acc = snapshot.accentColor
        val sec = snapshot.secondaryColor
        fillPaint.clearShadowLayer()
        fillPaint.shader = LinearGradient(
            0f, 0f, 0f, screenH,
            intArrayOf(
                Color.argb((alphaInt * 0.62f).roundToInt(), (Color.red(acc) * 0.16f + 12f).roundToInt(), (Color.green(acc) * 0.16f + 12f).roundToInt(), (Color.blue(acc) * 0.20f + 18f).roundToInt()),
                Color.argb((alphaInt * 0.52f).roundToInt(), (Color.red(sec) * 0.14f + 12f).roundToInt(), (Color.green(sec) * 0.14f + 12f).roundToInt(), (Color.blue(sec) * 0.18f + 18f).roundToInt()),
                Color.argb((alphaInt * 0.76f).roundToInt(), 10, 11, 16)
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, screenW, screenH, fillPaint)
        fillPaint.shader = null
    }

    fun draw(
        canvas: Canvas,
        snapshot: MediaPlaybackSnapshot,
        config: LockscreenConfig,
        screenW: Float,
        screenH: Float,
        density: Float,
        cardRect: RectF,
        preset: MediaSizePreset,
        artRotationDeg: Float,
        wavePhaseRad: Float,
        marqueeElapsedSec: Float,
        wallpaperBitmap: Bitmap? = null,
        wallpaperZoom: Float = LockscreenLayoutSpec.DEFAULT_WALLPAPER_ZOOM,
        scrubOverridePosMs: Long? = null,
        isNightMode: Boolean = true,
        alphaScale: Float = 1f,
        pressedKind: MediaHitKind? = null,
        showResizeOverlay: Boolean = false,
        drawBackdrop: Boolean = false,
        isHeroPoster: Boolean = false
    ): MediaHitLayout {
        val style = LockscreenMediaStyle.fromId(config.lockscreenMediaStyle)
        if (!snapshot.isActive || style == LockscreenMediaStyle.DISABLED || cardRect.isEmpty) {
            return MediaHitLayout()
        }

        val alphaInt = (alphaScale.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        if (alphaInt <= 2) return MediaHitLayout()

        val surfaceMode = NotificationSurfaceMode.fromId(config.notificationSurfaceMode)
        val frostBmp = NotificationKitRenderer.resolveFrostForMedia(wallpaperBitmap, surfaceMode)
        val frostMatrix = NotificationKitRenderer.buildFrostMatrixForMedia(
            frostBmp, wallpaperBitmap, screenW, screenH, wallpaperZoom
        )

        if (drawBackdrop && isHeroPoster) {
            drawExpandedBackdrop(canvas, snapshot, frostBmp, frostMatrix, screenW, screenH, alphaInt / 255f)
        }

        val targets = mutableListOf<MediaHitTarget>()
        val scale = if (!isHeroPoster && preset == MediaSizePreset.BIG) {
            val refW = (screenW - 44f * density).coerceAtLeast(220f * density)
            (cardRect.width() / refW).coerceIn(0.86f, 1.18f)
        } else {
            val refHeight = when {
                isHeroPoster -> 390f * density
                preset == MediaSizePreset.PILL -> 52f * density
                else -> 114f * density
            }
            (cardRect.height() / refHeight).coerceIn(0.84f, 1.18f)
        }
        val d = density * scale

        val seekRectOut = if (isHeroPoster) {
            drawOneUiHeroPoster(
                canvas, snapshot, config, cardRect, d, wavePhaseRad, marqueeElapsedSec,
                scrubOverridePosMs, frostBmp, frostMatrix, isNightMode, alphaScale, pressedKind, targets
            )
        } else when (preset) {
            MediaSizePreset.PILL -> {
                drawCompactPill(
                    canvas, snapshot, cardRect, d, artRotationDeg, marqueeElapsedSec,
                    scrubOverridePosMs, frostBmp, frostMatrix, isNightMode, alphaScale, pressedKind, targets
                )
                RectF()
            }
            MediaSizePreset.MEDIUM -> drawMediumCard(
                canvas, snapshot, config, cardRect, d, wavePhaseRad, marqueeElapsedSec,
                scrubOverridePosMs, frostBmp, frostMatrix, isNightMode, alphaScale, pressedKind, targets
            )
            MediaSizePreset.BIG -> drawBigCard(
                canvas, snapshot, config, cardRect, d, wavePhaseRad, marqueeElapsedSec,
                scrubOverridePosMs, frostBmp, frostMatrix, isNightMode, alphaScale, pressedKind, targets
            )
        }

        val resizeRect = if (showResizeOverlay && !isHeroPoster) {
            drawCornerArcResizerBorder(canvas, cardRect, preset, density)
        } else RectF()

        if (!resizeRect.isEmpty) {
            targets.add(0, MediaHitTarget(MediaHitKind.RESIZE_HANDLE, resizeRect))
        }

        return MediaHitLayout(
            totalBounds = RectF(cardRect),
            cardBounds = RectF(cardRect),
            seekbarBounds = seekRectOut,
            resizeHandleBounds = resizeRect,
            targets = targets
        )
    }

    /**
     * Draws the clean thin rounded-rectangle selection border + thick curved corner-arc
     * resizer handle at the bottom-right corner (matching Screenshot #1).
     */
    private fun drawCornerArcResizerBorder(
        canvas: Canvas,
        cardRect: RectF,
        preset: MediaSizePreset,
        density: Float
    ): RectF {
        val pad = 4f * density
        val box = RectF(cardRect.left - pad, cardRect.top - pad, cardRect.right + pad, cardRect.bottom + pad)
        val cornerR = when (preset) {
            MediaSizePreset.PILL -> (box.height() * 0.5f).coerceAtMost(32f * density)
            else -> 28f * density
        }

        strokePaint.shader = null
        strokePaint.setShadowLayer(4f * density, 0f, 1f * density, Color.argb(90, 0, 0, 0))
        strokePaint.strokeWidth = 1.25f * density
        strokePaint.color = Color.argb(190, 255, 255, 255)
        canvas.drawRoundRect(box, cornerR, cornerR, strokePaint)

        val arcR = cornerR.coerceIn(16f * density, 30f * density)
        val arcRect = RectF(box.right - arcR * 2f, box.bottom - arcR * 2f, box.right, box.bottom)
        strokePaint.strokeWidth = 4.2f * density
        strokePaint.color = Color.WHITE
        canvas.drawArc(arcRect, 8f, 74f, false, strokePaint)
        strokePaint.clearShadowLayer()

        val hitIn = 34f * density
        val hitOut = 20f * density
        return RectF(box.right - hitIn, box.bottom - hitIn, box.right + hitOut, box.bottom + hitOut)
    }

    private fun drawFrostedSurface(
        canvas: Canvas,
        rect: RectF,
        cornerR: Float,
        accentColor: Int,
        frostBmp: Bitmap?,
        frostMatrix: Matrix?,
        isNightMode: Boolean,
        alphaInt: Int,
        d: Float,
        isPressed: Boolean = false
    ) {
        fillPaint.clearShadowLayer()
        fillPaint.color = Color.argb((alphaInt * 0.22f).roundToInt(), 0, 0, 0)
        fillPaint.setShadowLayer(14f * d, 0f, 5f * d, Color.argb((alphaInt * 0.30f).roundToInt(), 0, 0, 0))
        canvas.drawRoundRect(rect, cornerR, cornerR, fillPaint)
        fillPaint.clearShadowLayer()

        if (frostBmp != null && !frostBmp.isRecycled && frostMatrix != null) {
            clipPath.rewind()
            clipPath.addRoundRect(rect, cornerR, cornerR, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)
            artPaint.colorFilter = null
            artPaint.alpha = alphaInt
            canvas.drawBitmap(frostBmp, frostMatrix, artPaint)
            val tintA = if (isPressed) 0.56f else if (isNightMode) 0.44f else 0.38f
            fillPaint.color = Color.argb(
                (alphaInt * tintA).roundToInt(),
                (Color.red(accentColor) * 0.16f + 16f).roundToInt(),
                (Color.green(accentColor) * 0.16f + 16f).roundToInt(),
                (Color.blue(accentColor) * 0.20f + 24f).roundToInt()
            )
            canvas.drawRect(rect, fillPaint)
            canvas.restore()
        } else {
            val fillA = if (isPressed) 0.84f else 0.72f
            fillPaint.color = Color.argb(
                (alphaInt * fillA).roundToInt(),
                (Color.red(accentColor) * 0.16f + 18f).roundToInt(),
                (Color.green(accentColor) * 0.16f + 18f).roundToInt(),
                (Color.blue(accentColor) * 0.20f + 26f).roundToInt()
            )
            canvas.drawRoundRect(rect, cornerR, cornerR, fillPaint)
        }

    }

    private fun drawCompactPill(
        canvas: Canvas,
        snapshot: MediaPlaybackSnapshot,
        rect: RectF,
        d: Float,
        artRotationDeg: Float,
        marqueeElapsedSec: Float,
        scrubOverridePosMs: Long?,
        frostBmp: Bitmap?,
        frostMatrix: Matrix?,
        isNightMode: Boolean,
        alphaScale: Float,
        pressedKind: MediaHitKind?,
        outTargets: MutableList<MediaHitTarget>
    ) {
        val alphaInt = (alphaScale.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val cornerR = rect.height() * 0.5f

        drawFrostedSurface(canvas, rect, cornerR, snapshot.accentColor, frostBmp, frostMatrix, isNightMode, alphaInt, d, pressedKind == MediaHitKind.PILL_BODY)

        val padH = 8f * d
        val artSz = (rect.height() - 14f * d).coerceAtLeast(26f * d)
        val artCx = rect.left + padH + artSz * 0.5f
        val artCy = rect.centerY()
        val artDst = RectF(artCx - artSz * 0.5f, artCy - artSz * 0.5f, artCx + artSz * 0.5f, artCy + artSz * 0.5f)

        canvas.save()
        canvas.rotate(artRotationDeg, artCx, artCy)
        clipPath.rewind()
        clipPath.addOval(artDst, Path.Direction.CW)
        canvas.clipPath(clipPath)
        val art = snapshot.albumArt
        if (art != null && !art.isRecycled) {
            artPaint.colorFilter = null
            artPaint.alpha = alphaInt
            canvas.drawBitmap(art, null, artDst, artPaint)
        } else {
            fillPaint.color = scaleAlpha(snapshot.accentColor, alphaScale)
            canvas.drawOval(artDst, fillPaint)
            drawMusicNoteGlyph(canvas, artCx, artCy, 15f * d, Color.argb(alphaInt, 255, 255, 255), d)
        }
        canvas.restore()

        val nextCx = rect.right - padH - 15f * d
        val playCx = nextCx - 30f * d
        val btnCy = rect.centerY()
        val nextHit = RectF(nextCx - 15f * d, rect.top, rect.right, rect.bottom)
        val playHit = RectF(playCx - 16f * d, rect.top, nextHit.left, rect.bottom)

        val inkPrimary = Color.argb(alphaInt, 255, 255, 255)
        val inkSub = Color.argb((alphaInt * 0.74f).roundToInt(), 230, 234, 245)

        if (pressedKind == MediaHitKind.PLAY_PAUSE) {
            fillPaint.color = Color.argb((alphaInt * 0.16f).roundToInt(), 255, 255, 255)
            canvas.drawCircle(playCx, btnCy, 15f * d, fillPaint)
        }
        if (snapshot.isPlaying) {
            drawPauseGlyph(canvas, playCx, btnCy, 15f * d, inkPrimary)
        } else {
            drawPlayGlyph(canvas, playCx, btnCy, 15f * d, inkPrimary)
        }

        if (pressedKind == MediaHitKind.NEXT) {
            fillPaint.color = Color.argb((alphaInt * 0.16f).roundToInt(), 255, 255, 255)
            canvas.drawCircle(nextCx, btnCy, 14f * d, fillPaint)
        }
        drawSkipGlyph(canvas, nextCx, btnCy, 14f * d, isNext = true, tint = inkPrimary)

        val textLeft = artDst.right + 10f * d
        val textRight = playHit.left - 4f * d
        val availW = (textRight - textLeft).coerceAtLeast(40f * d)

        titlePaint.textSize = 12.8f * d
        titlePaint.color = inkPrimary
        subPaint.textSize = 10.6f * d
        subPaint.color = inkSub

        canvas.save()
        canvas.clipRect(textLeft, rect.top + 4f * d, textRight, rect.bottom - 5f * d)
        if (snapshot.artist.isNotBlank()) {
            drawMarqueeText(canvas, snapshot.title, textLeft, rect.centerY() - 3f * d, availW, marqueeElapsedSec, titlePaint)
            drawMarqueeText(canvas, snapshot.artist, textLeft, rect.centerY() + 11.5f * d, availW, marqueeElapsedSec * 0.9f, subPaint)
        } else {
            val ty = rect.centerY() - (titlePaint.descent() + titlePaint.ascent()) * 0.5f
            drawMarqueeText(canvas, snapshot.title, textLeft, ty, availW, marqueeElapsedSec, titlePaint)
        }
        canvas.restore()

        val curPos = scrubOverridePosMs ?: snapshot.computeInterpolatedPositionMs()
        if (snapshot.durationMs > 0L) {
            val frac = (curPos.toFloat() / snapshot.durationMs.toFloat()).coerceIn(0f, 1f)
            val barY = rect.bottom - 4.5f * d
            fillPaint.color = Color.argb((alphaInt * 0.22f).roundToInt(), 255, 255, 255)
            canvas.drawRoundRect(textLeft, barY, textRight, barY + 2f * d, 1f * d, 1f * d, fillPaint)
            fillPaint.color = scaleAlpha(snapshot.accentColor, alphaScale)
            canvas.drawRoundRect(textLeft, barY, textLeft + (textRight - textLeft) * frac, barY + 2f * d, 1f * d, 1f * d, fillPaint)
        }

        outTargets.add(MediaHitTarget(MediaHitKind.PLAY_PAUSE, playHit))
        outTargets.add(MediaHitTarget(MediaHitKind.NEXT, nextHit))
        outTargets.add(MediaHitTarget(MediaHitKind.PILL_BODY, RectF(rect.left, rect.top, playHit.left, rect.bottom)))
    }

    private fun drawMediumCard(
        canvas: Canvas,
        snapshot: MediaPlaybackSnapshot,
        config: LockscreenConfig,
        rect: RectF,
        d: Float,
        wavePhaseRad: Float,
        marqueeElapsedSec: Float,
        scrubOverridePosMs: Long?,
        frostBmp: Bitmap?,
        frostMatrix: Matrix?,
        isNightMode: Boolean,
        alphaScale: Float,
        pressedKind: MediaHitKind?,
        outTargets: MutableList<MediaHitTarget>
    ): RectF {
        val alphaInt = (alphaScale.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val cornerR = 24f * d
        drawFrostedSurface(canvas, rect, cornerR, snapshot.accentColor, frostBmp, frostMatrix, isNightMode, alphaInt, d)
        clipPath.rewind()
        clipPath.addRoundRect(rect, cornerR, cornerR, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)

        val pad = 13f * d
        val artSz = (rect.height() - pad * 2f).coerceIn(58f * d, 96f * d)
        val artRect = RectF(rect.left + pad, rect.centerY() - artSz * 0.5f, rect.left + pad + artSz, rect.centerY() + artSz * 0.5f)
        drawRoundedArtwork(canvas, snapshot, artRect, 16f * d, alphaInt, d)
        outTargets.add(MediaHitTarget(MediaHitKind.ARTWORK_CARD, artRect))

        val rightLeft = artRect.right + 13f * d
        val rightEdge = rect.right - pad
        val inkPrimary = Color.argb(alphaInt, 255, 255, 255)
        val inkSecondary = Color.argb((alphaInt * 0.80f).roundToInt(), 230, 234, 244)
        val inkMuted = Color.argb((alphaInt * 0.62f).roundToInt(), 210, 216, 228)
        val activeColor = scaleAlpha(snapshot.accentColor, alphaScale)

        val routeSz = 24f * d
        val routeCx = rightEdge - routeSz * 0.5f
        val routeCy = rect.top + 24f * d
        fillPaint.color = if (pressedKind == MediaHitKind.OUTPUT_SELECTOR) Color.argb((alphaInt * 0.28f).roundToInt(), 255, 255, 255) else Color.argb((alphaInt * 0.14f).roundToInt(), 255, 255, 255)
        canvas.drawCircle(routeCx, routeCy, routeSz * 0.5f, fillPaint)
        drawOutputRouteGlyph(canvas, snapshot.outputDeviceType, routeCx, routeCy, 13f * d, activeColor, d)
        outTargets.add(MediaHitTarget(MediaHitKind.OUTPUT_SELECTOR, RectF(routeCx - 16f * d, rect.top + 4f * d, rightEdge + 4f * d, routeCy + 16f * d)))

        val textAvailW = (routeCx - routeSz * 0.5f - 8f * d - rightLeft).coerceAtLeast(60f * d)
        titlePaint.textSize = 14.2f * d
        titlePaint.color = inkPrimary
        subPaint.textSize = 11.6f * d
        subPaint.color = inkSecondary

        canvas.save()
        canvas.clipRect(rightLeft, rect.top + 8f * d, routeCx - routeSz * 0.5f - 6f * d, rect.top + 44f * d)
        drawMarqueeText(canvas, snapshot.title, rightLeft, rect.top + 23f * d, textAvailW, marqueeElapsedSec, titlePaint)
        if (snapshot.artist.isNotBlank()) {
            drawMarqueeText(canvas, snapshot.artist, rightLeft, rect.top + 38f * d, textAvailW, marqueeElapsedSec * 0.9f, subPaint)
        }
        canvas.restore()

        val seekTrackY = rect.centerY() + 6f * d
        val seekRect = drawSeekbarWithTimes(
            canvas, snapshot, config, rightLeft, rightEdge, seekTrackY, d,
            wavePhaseRad, scrubOverridePosMs, activeColor, inkPrimary, inkMuted, alphaInt, pressedKind
        )
        outTargets.add(MediaHitTarget(MediaHitKind.SEEKBAR, seekRect))

        val ctrlCy = rect.bottom - 20f * d
        val spanCx = (rightLeft + rightEdge) * 0.5f
        val playCx = spanCx
        val prevCx = spanCx - 44f * d
        val nextCx = spanCx + 44f * d
        val favCx = rightEdge - 14f * d

        if (pressedKind == MediaHitKind.PREV) {
            fillPaint.color = Color.argb((alphaInt * 0.16f).roundToInt(), 255, 255, 255)
            canvas.drawCircle(prevCx, ctrlCy, 15f * d, fillPaint)
        }
        drawSkipGlyph(canvas, prevCx, ctrlCy, 15f * d, isNext = false, tint = inkPrimary)
        outTargets.add(MediaHitTarget(MediaHitKind.PREV, RectF(prevCx - 18f * d, ctrlCy - 18f * d, prevCx + 18f * d, ctrlCy + 18f * d)))

        if (pressedKind == MediaHitKind.PLAY_PAUSE) {
            fillPaint.color = Color.argb((alphaInt * 0.18f).roundToInt(), 255, 255, 255)
            canvas.drawCircle(playCx, ctrlCy, 17f * d, fillPaint)
        }
        if (snapshot.isPlaying) drawPauseGlyph(canvas, playCx, ctrlCy, 17f * d, inkPrimary)
        else drawPlayGlyph(canvas, playCx, ctrlCy, 17f * d, inkPrimary)
        outTargets.add(MediaHitTarget(MediaHitKind.PLAY_PAUSE, RectF(playCx - 20f * d, ctrlCy - 18f * d, playCx + 20f * d, ctrlCy + 18f * d)))

        if (pressedKind == MediaHitKind.NEXT) {
            fillPaint.color = Color.argb((alphaInt * 0.16f).roundToInt(), 255, 255, 255)
            canvas.drawCircle(nextCx, ctrlCy, 15f * d, fillPaint)
        }
        drawSkipGlyph(canvas, nextCx, ctrlCy, 15f * d, isNext = true, tint = inkPrimary)
        outTargets.add(MediaHitTarget(MediaHitKind.NEXT, RectF(nextCx - 18f * d, ctrlCy - 18f * d, nextCx + 18f * d, ctrlCy + 18f * d)))

        val favActive = snapshot.isFavorite == true
        drawHeartGlyph(canvas, favCx, ctrlCy, 15f * d, filled = favActive, tint = if (favActive) activeColor else inkSecondary, density = d)
        outTargets.add(MediaHitTarget(MediaHitKind.FAVORITE, RectF(favCx - 16f * d, ctrlCy - 16f * d, favCx + 16f * d, ctrlCy + 16f * d)))

        canvas.restore()
        return seekRect
    }

    /**
     * Unified Big Media Player card (Screenshot #2):
     * Single frosted tinted card with large square/rounded album art on top,
     * Title/Artist + circular output route button below, seekbar with times,
     * and Prev / Play-Pause / Next / Favorite controls along the bottom.
     */
    private fun drawBigCard(
        canvas: Canvas,
        snapshot: MediaPlaybackSnapshot,
        config: LockscreenConfig,
        rect: RectF,
        d: Float,
        wavePhaseRad: Float,
        marqueeElapsedSec: Float,
        scrubOverridePosMs: Long?,
        frostBmp: Bitmap?,
        frostMatrix: Matrix?,
        isNightMode: Boolean,
        alphaScale: Float,
        pressedKind: MediaHitKind?,
        outTargets: MutableList<MediaHitTarget>
    ): RectF {
        val alphaInt = (alphaScale.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val cornerR = 26f * d
        drawFrostedSurface(canvas, rect, cornerR, snapshot.accentColor, frostBmp, frostMatrix, isNightMode, alphaInt, d)
        clipPath.rewind()
        clipPath.addRoundRect(rect, cornerR, cornerR, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)

        val pad = 14f * d
        val controlsDeckH = 128f * d
        val artW = (rect.width() - pad * 2f).coerceAtLeast(100f * d)
        val artH = (rect.height() - pad * 2f - controlsDeckH).coerceIn(66f * d, artW * 0.94f)
        val artRect = RectF(
            rect.left + pad,
            rect.top + pad,
            rect.right - pad,
            rect.top + pad + artH
        )
        drawRoundedArtwork(canvas, snapshot, artRect, 16f * d, alphaInt, d)
        outTargets.add(MediaHitTarget(MediaHitKind.ARTWORK_CARD, artRect))

        val contentLeft = rect.left + pad
        val contentRight = rect.right - pad
        val inkPrimary = Color.argb(alphaInt, 255, 255, 255)
        val inkSecondary = Color.argb((alphaInt * 0.80f).roundToInt(), 230, 234, 244)
        val inkMuted = Color.argb((alphaInt * 0.65f).roundToInt(), 210, 216, 228)
        val activeColor = scaleAlpha(snapshot.accentColor, alphaScale)

        val metaTop = artRect.bottom + 10f * d
        val routeSz = 28f * d
        val routeCx = contentRight - routeSz * 0.5f
        val routeCy = metaTop + 17f * d
        fillPaint.clearShadowLayer()
        fillPaint.color = if (pressedKind == MediaHitKind.OUTPUT_SELECTOR) {
            Color.argb((alphaInt * 0.28f).roundToInt(), 255, 255, 255)
        } else {
            Color.argb((alphaInt * 0.14f).roundToInt(), 255, 255, 255)
        }
        canvas.drawCircle(routeCx, routeCy, routeSz * 0.5f, fillPaint)
        drawOutputRouteGlyph(canvas, snapshot.outputDeviceType, routeCx, routeCy, 14.5f * d, activeColor, d)
        outTargets.add(
            MediaHitTarget(
                MediaHitKind.OUTPUT_SELECTOR,
                RectF(routeCx - 18f * d, metaTop - 2f * d, contentRight + 4f * d, routeCy + 18f * d)
            )
        )

        val textAvailW = (routeCx - routeSz * 0.5f - 10f * d - contentLeft).coerceAtLeast(80f * d)
        titlePaint.textSize = 15.2f * d
        titlePaint.color = inkPrimary
        subPaint.textSize = 12.2f * d
        subPaint.color = inkSecondary

        canvas.save()
        canvas.clipRect(contentLeft, metaTop - 2f * d, routeCx - routeSz * 0.5f - 6f * d, metaTop + 40f * d)
        drawMarqueeText(canvas, snapshot.title, contentLeft, metaTop + 13.5f * d, textAvailW, marqueeElapsedSec, titlePaint)
        if (snapshot.artist.isNotBlank()) {
            drawMarqueeText(canvas, snapshot.artist, contentLeft, metaTop + 31.5f * d, textAvailW, marqueeElapsedSec * 0.9f, subPaint)
        }
        canvas.restore()

        val seekTrackY = metaTop + 50f * d
        val seekRect = drawSeekbarWithTimes(
            canvas, snapshot, config, contentLeft, contentRight, seekTrackY, d,
            wavePhaseRad, scrubOverridePosMs, activeColor, inkPrimary, inkMuted, alphaInt, pressedKind
        )
        outTargets.add(MediaHitTarget(MediaHitKind.SEEKBAR, seekRect))

        val ctrlCy = (rect.bottom - 21f * d).coerceAtLeast(seekTrackY + 32f * d)
        val span = (contentRight - contentLeft).coerceAtLeast(120f * d)
        val prevCx = contentLeft + span * 0.14f
        val playCx = contentLeft + span * 0.40f
        val nextCx = contentLeft + span * 0.66f
        val favCx = contentLeft + span * 0.89f

        if (pressedKind == MediaHitKind.PREV) {
            fillPaint.color = Color.argb((alphaInt * 0.16f).roundToInt(), 255, 255, 255)
            canvas.drawCircle(prevCx, ctrlCy, 18f * d, fillPaint)
        }
        drawSkipGlyph(canvas, prevCx, ctrlCy, 18f * d, isNext = false, tint = inkPrimary)
        outTargets.add(MediaHitTarget(MediaHitKind.PREV, RectF(prevCx - 22f * d, ctrlCy - 20f * d, prevCx + 22f * d, ctrlCy + 20f * d)))

        if (pressedKind == MediaHitKind.PLAY_PAUSE) {
            fillPaint.color = Color.argb((alphaInt * 0.18f).roundToInt(), 255, 255, 255)
            canvas.drawCircle(playCx, ctrlCy, 21f * d, fillPaint)
        }
        if (snapshot.isPlaying) {
            drawPauseGlyph(canvas, playCx, ctrlCy, 21f * d, inkPrimary)
        } else {
            drawPlayGlyph(canvas, playCx, ctrlCy, 21f * d, inkPrimary)
        }
        outTargets.add(MediaHitTarget(MediaHitKind.PLAY_PAUSE, RectF(playCx - 24f * d, ctrlCy - 22f * d, playCx + 24f * d, ctrlCy + 22f * d)))

        if (pressedKind == MediaHitKind.NEXT) {
            fillPaint.color = Color.argb((alphaInt * 0.16f).roundToInt(), 255, 255, 255)
            canvas.drawCircle(nextCx, ctrlCy, 18f * d, fillPaint)
        }
        drawSkipGlyph(canvas, nextCx, ctrlCy, 18f * d, isNext = true, tint = inkPrimary)
        outTargets.add(MediaHitTarget(MediaHitKind.NEXT, RectF(nextCx - 22f * d, ctrlCy - 20f * d, nextCx + 22f * d, ctrlCy + 20f * d)))

        val favActive = snapshot.isFavorite == true
        if (pressedKind == MediaHitKind.FAVORITE) {
            fillPaint.color = Color.argb((alphaInt * 0.16f).roundToInt(), 255, 255, 255)
            canvas.drawCircle(favCx, ctrlCy, 18f * d, fillPaint)
        }
        drawHeartGlyph(canvas, favCx, ctrlCy, 17f * d, filled = favActive, tint = if (favActive) activeColor else inkSecondary, density = d)
        outTargets.add(MediaHitTarget(MediaHitKind.FAVORITE, RectF(favCx - 20f * d, ctrlCy - 20f * d, favCx + 20f * d, ctrlCy + 20f * d)))

        canvas.restore()
        return seekRect
    }

    /**
     * Restores the exact One UI 9.0 / ColorOS 16.1 Hero Poster layout for the Big state:
     * Square Hero Artwork Card with overlaid Title/Artist + Frosted Control Deck underneath.
     */
    private fun drawOneUiHeroPoster(
        canvas: Canvas,
        snapshot: MediaPlaybackSnapshot,
        config: LockscreenConfig,
        cardRect: RectF,
        d: Float,
        wavePhaseRad: Float,
        marqueeElapsedSec: Float,
        scrubOverridePosMs: Long?,
        frostBmp: Bitmap?,
        frostMatrix: Matrix?,
        isNightMode: Boolean,
        alphaScale: Float,
        pressedKind: MediaHitKind?,
        outTargets: MutableList<MediaHitTarget>
    ): RectF {
        val alphaInt = (alphaScale.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val deckH = (146f * d).coerceAtMost(cardRect.height() * 0.44f)
        val gap = 14f * d
        val artSide = min(cardRect.width(), (cardRect.height() - deckH - gap).coerceAtLeast(140f * d))
        val artRect = RectF(
            cardRect.centerX() - artSide * 0.5f,
            cardRect.top,
            cardRect.centerX() + artSide * 0.5f,
            cardRect.top + artSide
        )
        val deckRect = RectF(
            cardRect.left,
            artRect.bottom + gap,
            cardRect.right,
            artRect.bottom + gap + deckH
        )
        
        fillPaint.color = Color.argb((alphaInt * 0.35f).roundToInt(), 0, 0, 0)
        fillPaint.setShadowLayer(
            24f * d, 0f, 10f * d,
            Color.argb((alphaInt * 0.45f).roundToInt(), Color.red(snapshot.accentColor), Color.green(snapshot.accentColor), Color.blue(snapshot.accentColor))
        )
        val artCorner = 26f * d
        canvas.drawRoundRect(artRect, artCorner, artCorner, fillPaint)
        fillPaint.clearShadowLayer()

        drawRoundedArtwork(canvas, snapshot, artRect, artCorner, alphaInt, d)

        clipPath.rewind()
        clipPath.addRoundRect(artRect, artCorner, artCorner, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        val scrimTop = artRect.top + artRect.height() * 0.52f
        fillPaint.shader = LinearGradient(
            0f, scrimTop, 0f, artRect.bottom,
            intArrayOf(Color.TRANSPARENT, Color.argb((alphaInt * 0.62f).roundToInt(), 8, 9, 14), Color.argb((alphaInt * 0.86f).roundToInt(), 8, 9, 14)),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(artRect.left, scrimTop, artRect.right, artRect.bottom, fillPaint)
        fillPaint.shader = null

        val padX = 18f * d
        val availW = (artRect.width() - padX * 2f).coerceAtLeast(80f * d)
        titlePaint.textSize = 16.5f * d
        titlePaint.color = Color.argb(alphaInt, 255, 255, 255)
        subPaint.textSize = 13.0f * d
        subPaint.color = Color.argb((alphaInt * 0.84f).roundToInt(), 236, 240, 248)

        val hasArtist = snapshot.artist.isNotBlank()
        val titleY = if (hasArtist) artRect.bottom - 36f * d else artRect.bottom - 20f * d
        drawCenteredOrMarqueeText(canvas, snapshot.title, artRect.left + padX, artRect.centerX(), titleY, availW, marqueeElapsedSec, titlePaint)
        if (hasArtist) {
            drawCenteredOrMarqueeText(canvas, snapshot.artist, artRect.left + padX, artRect.bottom - 16f * d, artRect.centerX(), availW, marqueeElapsedSec * 0.9f, subPaint)
        }
        canvas.restore()
        outTargets.add(MediaHitTarget(MediaHitKind.ARTWORK_CARD, artRect))
        
        val deckCorner = 26f * d
        drawFrostedSurface(canvas, deckRect, deckCorner, snapshot.accentColor, frostBmp, frostMatrix, isNightMode, alphaInt, d)

        val padH = 18f * d
        val contentLeft = deckRect.left + padH
        val contentRight = deckRect.right - padH
        val inkPrimary = Color.argb(alphaInt, 255, 255, 255)
        val inkSecondary = Color.argb((alphaInt * 0.80f).roundToInt(), 230, 234, 244)
        val inkMuted = Color.argb((alphaInt * 0.65f).roundToInt(), 210, 216, 228)
        val activeColor = scaleAlpha(snapshot.accentColor, alphaScale)
        val outLabel = snapshot.outputDeviceName.ifBlank { "Phone Speaker" }
        val routeBtnSz = 26f * d
        val routeCx = contentRight - routeBtnSz * 0.5f
        val routeCy = deckRect.top + 23f * d
        val routeRowHit = RectF(contentLeft, deckRect.top + 6f * d, contentRight, deckRect.top + 38f * d)

        fillPaint.color = if (pressedKind == MediaHitKind.OUTPUT_SELECTOR) Color.argb((alphaInt * 0.30f).roundToInt(), 255, 255, 255) else Color.argb((alphaInt * 0.14f).roundToInt(), 255, 255, 255)
        canvas.drawCircle(routeCx, routeCy, routeBtnSz * 0.5f, fillPaint)
        drawOutputRouteGlyph(canvas, snapshot.outputDeviceType, routeCx, routeCy, 14f * d, activeColor, d)

        timePaint.textSize = 12.2f * d
        timePaint.color = inkSecondary
        val outAvailW = (routeCx - routeBtnSz * 0.5f - 10f * d - contentLeft).coerceAtLeast(80f * d)
        val outEllip = TextUtils.ellipsize(outLabel, timePaint, outAvailW, TextUtils.TruncateAt.END).toString()
        val outTy = routeCy - (timePaint.descent() + timePaint.ascent()) * 0.5f
        canvas.drawText(outEllip, contentLeft, outTy, timePaint)
        outTargets.add(MediaHitTarget(MediaHitKind.OUTPUT_SELECTOR, routeRowHit))
        
        val seekTrackY = deckRect.top + 56f * d
        val seekRect = drawSeekbarWithTimes(
            canvas, snapshot, config, contentLeft, contentRight, seekTrackY, d,
            wavePhaseRad, scrubOverridePosMs, activeColor, inkPrimary, inkMuted, alphaInt, pressedKind
        )
        outTargets.add(MediaHitTarget(MediaHitKind.SEEKBAR, seekRect))
        
        val controlsCy = deckRect.bottom - 31f * d
        val playW = 54f * d
        val playH = 40f * d
        val playRect = RectF(deckRect.centerX() - playW * 0.5f, controlsCy - playH * 0.5f, deckRect.centerX() + playW * 0.5f, controlsCy + playH * 0.5f)
        val prevCx = deckRect.centerX() - 64f * d
        val nextCx = deckRect.centerX() + 64f * d
        val favCx = contentLeft + 19f * d
        val shufCx = contentRight - 19f * d
        val pillBtnR = 18.5f * d

        val playScale = if (pressedKind == MediaHitKind.PLAY_PAUSE) 0.91f else 1f
        canvas.save()
        if (playScale != 1f) canvas.scale(playScale, playScale, playRect.centerX(), playRect.centerY())
        fillPaint.color = activeColor
        canvas.drawRoundRect(playRect, playH * 0.5f, playH * 0.5f, fillPaint)
        val onPlayInk = if (AtAGlanceColorResolver.colorLuminance(snapshot.accentColor) > 0.55f) {
            Color.argb(alphaInt, 20, 22, 26)
        } else {
            inkPrimary
        }
        if (snapshot.isPlaying) {
            drawPauseGlyph(canvas, playRect.centerX(), playRect.centerY(), 19f * d, onPlayInk)
        } else {
            drawPlayGlyph(canvas, playRect.centerX(), playRect.centerY(), 19f * d, onPlayInk)
        }
        canvas.restore()
        outTargets.add(MediaHitTarget(MediaHitKind.PLAY_PAUSE, RectF(playRect.left - 5f * d, playRect.top - 5f * d, playRect.right + 5f * d, playRect.bottom + 5f * d)))

        fun drawFrostedPillCircle(cx: Float, isPressed: Boolean) {
            fillPaint.color = Color.argb((alphaInt * (if (isPressed) 0.28f else 0.13f)).roundToInt(), 255, 255, 255)
            canvas.drawCircle(cx, controlsCy, pillBtnR, fillPaint)
        }

        val prevHit = RectF(prevCx - 21f * d, controlsCy - 21f * d, prevCx + 21f * d, controlsCy + 21f * d)
        drawFrostedPillCircle(prevCx, pressedKind == MediaHitKind.PREV)
        drawSkipGlyph(canvas, prevCx, controlsCy, 16.5f * d, isNext = false, tint = inkPrimary)
        outTargets.add(MediaHitTarget(MediaHitKind.PREV, prevHit))

        val nextHit = RectF(nextCx - 21f * d, controlsCy - 21f * d, nextCx + 21f * d, controlsCy + 21f * d)
        drawFrostedPillCircle(nextCx, pressedKind == MediaHitKind.NEXT)
        drawSkipGlyph(canvas, nextCx, controlsCy, 16.5f * d, isNext = true, tint = inkPrimary)
        outTargets.add(MediaHitTarget(MediaHitKind.NEXT, nextHit))

        val favHit = RectF(favCx - 20f * d, controlsCy - 20f * d, favCx + 20f * d, controlsCy + 20f * d)
        drawFrostedPillCircle(favCx, pressedKind == MediaHitKind.FAVORITE)
        val favActive = snapshot.isFavorite == true
        drawHeartGlyph(canvas, favCx, controlsCy, 16f * d, filled = favActive, tint = if (favActive) activeColor else inkSecondary, density = d)
        outTargets.add(MediaHitTarget(MediaHitKind.FAVORITE, favHit))

        val shufHit = RectF(shufCx - 20f * d, controlsCy - 20f * d, shufCx + 20f * d, controlsCy + 20f * d)
        drawFrostedPillCircle(shufCx, pressedKind == MediaHitKind.SHUFFLE_REPEAT)
        drawShuffleGlyph(canvas, shufCx, controlsCy, 16f * d, tint = if (snapshot.shuffleActive) activeColor else inkSecondary, density = d)
        outTargets.add(MediaHitTarget(MediaHitKind.SHUFFLE_REPEAT, shufHit))

        return seekRect
    }

    private fun drawRoundedArtwork(
        canvas: Canvas,
        snapshot: MediaPlaybackSnapshot,
        rect: RectF,
        cornerR: Float,
        alphaInt: Int,
        d: Float
    ) {
        clipPath.rewind()
        clipPath.addRoundRect(rect, cornerR, cornerR, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        val art = snapshot.albumArt
        if (art != null && !art.isRecycled) {
            val bw = art.width.toFloat().coerceAtLeast(1f)
            val bh = art.height.toFloat().coerceAtLeast(1f)
            val scale = max(rect.width() / bw, rect.height() / bh)
            scratchMatrix.reset()
            scratchMatrix.postScale(scale, scale)
            scratchMatrix.postTranslate(
                rect.left + (rect.width() - bw * scale) * 0.5f,
                rect.top + (rect.height() - bh * scale) * 0.5f
            )
            artPaint.colorFilter = null
            artPaint.alpha = alphaInt
            canvas.drawBitmap(art, scratchMatrix, artPaint)
        } else {
            fillPaint.shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                Color.argb(alphaInt, Color.red(snapshot.accentColor), Color.green(snapshot.accentColor), Color.blue(snapshot.accentColor)),
                Color.argb(alphaInt, Color.red(snapshot.secondaryColor), Color.green(snapshot.secondaryColor), Color.blue(snapshot.secondaryColor)),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(rect, fillPaint)
            fillPaint.shader = null
            drawMusicNoteGlyph(canvas, rect.centerX(), rect.centerY(), rect.height() * 0.32f, Color.argb(alphaInt, 255, 255, 255), d)
        }
        canvas.restore()
    }

    private fun drawSeekbarWithTimes(
        canvas: Canvas,
        snapshot: MediaPlaybackSnapshot,
        config: LockscreenConfig,
        left: Float,
        right: Float,
        trackY: Float,
        d: Float,
        wavePhaseRad: Float,
        scrubOverridePosMs: Long?,
        activeColor: Int,
        inkPrimary: Int,
        inkMuted: Int,
        alphaInt: Int,
        pressedKind: MediaHitKind?
    ): RectF {
        val curPosMs = scrubOverridePosMs ?: snapshot.computeInterpolatedPositionMs()
        val durMs = snapshot.durationMs.coerceAtLeast(1L)
        val progress = (curPosMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
        val thumbX = left + (right - left) * progress

        strokePaint.strokeWidth = 2.8f * d
        strokePaint.color = Color.argb((alphaInt * 0.24f).roundToInt(), 255, 255, 255)
        canvas.drawLine(thumbX, trackY, right, trackY, strokePaint)

        strokePaint.color = activeColor
        strokePaint.strokeWidth = 3.0f * d
        if (config.lockscreenMediaShowWaveform && snapshot.durationMs > 0L && (thumbX - left) > 8f * d) {
            val amp = if (snapshot.isPlaying && scrubOverridePosMs == null) 3.1f * d else 1.1f * d
            val waveLen = 21f * d
            val stepPx = 2.5f * d
            wavePath.rewind()
            var x = left
            wavePath.moveTo(x, trackY)
            while (x < thumbX) {
                val distFromEnd = min(x - left, thumbX - x)
                val taper = (distFromEnd / (9f * d)).coerceIn(0f, 1f)
                val angle = ((x - left) / waveLen) * (2.0 * PI).toFloat() - wavePhaseRad
                wavePath.lineTo(x, trackY + sin(angle) * amp * taper)
                x += stepPx
            }
            wavePath.lineTo(thumbX, trackY)
            canvas.drawPath(wavePath, strokePaint)
        } else {
            canvas.drawLine(left, trackY, thumbX, trackY, strokePaint)
        }

        fillPaint.color = inkPrimary
        val thumbHalfW = 2.2f * d
        val thumbHalfH = if (pressedKind == MediaHitKind.SEEKBAR) 9.0f * d else 7.0f * d
        canvas.drawRoundRect(thumbX - thumbHalfW, trackY - thumbHalfH, thumbX + thumbHalfW, trackY + thumbHalfH, thumbHalfW, thumbHalfW, fillPaint)

        timePaint.textSize = 10.2f * d
        timePaint.color = inkMuted
        val elapsedStr = formatDuration(curPosMs)
        val durStr = formatDuration(snapshot.durationMs)
        val durW = timePaint.measureText(durStr)
        canvas.drawText(elapsedStr, left, trackY + 16.5f * d, timePaint)
        canvas.drawText(durStr, right - durW, trackY + 16.5f * d, timePaint)

        return RectF(left, trackY - 14f * d, right, trackY + 18f * d)
    }

    private fun drawCenteredOrMarqueeText(
        canvas: Canvas,
        text: String,
        leftBound: Float,
        centerX: Float,
        baselineY: Float,
        availWidth: Float,
        elapsedSec: Float,
        paint: TextPaint
    ) {
        val textW = paint.measureText(text)
        if (textW <= availWidth) {
            canvas.drawText(text, centerX - textW * 0.5f, baselineY, paint)
        } else {
            val fm = paint.fontMetrics
            canvas.save()
            canvas.clipRect(leftBound, baselineY + fm.ascent - 6f, leftBound + availWidth, baselineY + fm.descent + 6f)
            drawMarqueeText(canvas, text, leftBound, baselineY, availWidth, elapsedSec, paint)
            canvas.restore()
        }
    }

    private fun drawMarqueeText(
        canvas: Canvas,
        text: String,
        left: Float,
        baselineY: Float,
        availWidth: Float,
        elapsedSec: Float,
        paint: TextPaint
    ) {
        val textW = paint.measureText(text)
        if (textW <= availWidth || elapsedSec <= 0f) {
            val ellip = TextUtils.ellipsize(text, paint, availWidth, TextUtils.TruncateAt.END).toString()
            canvas.drawText(ellip, left, baselineY, paint)
            return
        }
        val gap = 42f
        val cycleDist = textW + gap
        val speedPxPerSec = 28f
        val pauseSec = 1.4f
        val totalCycleSec = pauseSec + (cycleDist / speedPxPerSec)
        val t = elapsedSec % totalCycleSec
        val offset = if (t < pauseSec) 0f else (t - pauseSec) * speedPxPerSec
        val x1 = left - offset
        canvas.drawText(text, x1, baselineY, paint)
        if (x1 + textW + gap < left + availWidth) {
            canvas.drawText(text, x1 + cycleDist, baselineY, paint)
        }
    }

    private fun drawPlayGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float, tint: Int) {
        val r = size * 0.38f
        fillPaint.clearShadowLayer()
        fillPaint.color = tint
        glyphPath.rewind()
        glyphPath.moveTo(cx - r * 0.55f, cy - r * 0.95f)
        glyphPath.lineTo(cx + r * 0.98f, cy)
        glyphPath.lineTo(cx - r * 0.55f, cy + r * 0.95f)
        glyphPath.close()
        canvas.drawPath(glyphPath, fillPaint)
    }

    private fun drawPauseGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float, tint: Int) {
        val barW = size * 0.22f
        val barH = size * 0.68f
        val gap = size * 0.16f
        val r = barW * 0.45f
        fillPaint.clearShadowLayer()
        fillPaint.color = tint
        canvas.drawRoundRect(cx - gap * 0.5f - barW, cy - barH * 0.5f, cx - gap * 0.5f, cy + barH * 0.5f, r, r, fillPaint)
        canvas.drawRoundRect(cx + gap * 0.5f, cy - barH * 0.5f, cx + gap * 0.5f + barW, cy + barH * 0.5f, r, r, fillPaint)
    }

    private fun drawSkipGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float, isNext: Boolean, tint: Int) {
        val r = size * 0.36f
        val barW = size * 0.12f
        fillPaint.clearShadowLayer()
        fillPaint.color = tint
        glyphPath.rewind()
        if (isNext) {
            glyphPath.moveTo(cx - r * 0.95f, cy - r * 0.85f)
            glyphPath.lineTo(cx + r * 0.40f, cy)
            glyphPath.lineTo(cx - r * 0.95f, cy + r * 0.85f)
            glyphPath.close()
            canvas.drawPath(glyphPath, fillPaint)
            canvas.drawRoundRect(cx + r * 0.52f, cy - r * 0.85f, cx + r * 0.52f + barW, cy + r * 0.85f, barW * 0.5f, barW * 0.5f, fillPaint)
        } else {
            canvas.drawRoundRect(cx - r * 0.52f - barW, cy - r * 0.85f, cx - r * 0.52f, cy + r * 0.85f, barW * 0.5f, barW * 0.5f, fillPaint)
            glyphPath.moveTo(cx + r * 0.95f, cy - r * 0.85f)
            glyphPath.lineTo(cx - r * 0.40f, cy)
            glyphPath.lineTo(cx + r * 0.95f, cy + r * 0.85f)
            glyphPath.close()
            canvas.drawPath(glyphPath, fillPaint)
        }
    }

    private fun drawHeartGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float, filled: Boolean, tint: Int, density: Float) {
        val u = size / 24f
        glyphPath.rewind()
        glyphPath.moveTo(12f * u, 20.2f * u)
        glyphPath.cubicTo(6f * u, 15.6f * u, 3.2f * u, 12.2f * u, 3.2f * u, 8.4f * u)
        glyphPath.cubicTo(3.2f * u, 5.5f * u, 5.5f * u, 3.6f * u, 8.2f * u, 3.6f * u)
        glyphPath.cubicTo(10.0f * u, 3.6f * u, 11.4f * u, 4.6f * u, 12f * u, 6.0f * u)
        glyphPath.cubicTo(12.6f * u, 4.6f * u, 14.0f * u, 3.6f * u, 15.8f * u, 3.6f * u)
        glyphPath.cubicTo(18.5f * u, 3.6f * u, 20.8f * u, 5.5f * u, 20.8f * u, 8.4f * u)
        glyphPath.cubicTo(20.8f * u, 12.2f * u, 18f * u, 15.6f * u, 12f * u, 20.2f * u)
        glyphPath.close()
        canvas.save()
        canvas.translate(cx - size * 0.5f, cy - size * 0.5f)
        if (filled) {
            fillPaint.clearShadowLayer()
            fillPaint.color = tint
            canvas.drawPath(glyphPath, fillPaint)
        } else {
            strokePaint.strokeWidth = 1.8f * density
            strokePaint.color = tint
            canvas.drawPath(glyphPath, strokePaint)
        }
        canvas.restore()
    }

    private fun drawShuffleGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float, tint: Int, density: Float) {
        val u = size / 24f
        strokePaint.strokeWidth = 1.8f * density
        strokePaint.color = tint
        canvas.save()
        canvas.translate(cx - size * 0.5f, cy - size * 0.5f)
        canvas.drawPath(Path().apply {
            moveTo(3.5f * u, 7f * u); lineTo(8.5f * u, 7f * u)
            lineTo(15.5f * u, 17f * u); lineTo(20.2f * u, 17f * u)
            moveTo(3.5f * u, 17f * u); lineTo(8.5f * u, 17f * u)
            lineTo(15.5f * u, 7f * u); lineTo(20.2f * u, 7f * u)
            moveTo(17.8f * u, 4.8f * u); lineTo(20.5f * u, 7f * u); lineTo(17.8f * u, 9.2f * u)
            moveTo(17.8f * u, 14.8f * u); lineTo(20.5f * u, 17f * u); lineTo(17.8f * u, 19.2f * u)
        }, strokePaint)
        canvas.restore()
    }

    private fun drawOutputRouteGlyph(canvas: Canvas, type: MediaOutputType, cx: Float, cy: Float, size: Float, tint: Int, density: Float) {
        val u = size / 24f
        strokePaint.strokeWidth = 1.7f * density
        strokePaint.color = tint
        canvas.save()
        canvas.translate(cx - size * 0.5f, cy - size * 0.5f)
        when (type) {
            MediaOutputType.BLUETOOTH, MediaOutputType.WIRED -> {
                canvas.drawPath(Path().apply {
                    moveTo(4.5f * u, 15f * u); lineTo(4.5f * u, 11.5f * u)
                    cubicTo(4.5f * u, 6.2f * u, 19.5f * u, 6.2f * u, 19.5f * u, 11.5f * u)
                    lineTo(19.5f * u, 15f * u)
                }, strokePaint)
                canvas.drawRoundRect(3.5f * u, 13.5f * u, 7.5f * u, 19f * u, 1.5f * u, 1.5f * u, strokePaint)
                canvas.drawRoundRect(16.5f * u, 13.5f * u, 20.5f * u, 19f * u, 1.5f * u, 1.5f * u, strokePaint)
            }
            MediaOutputType.CAST -> {
                canvas.drawRoundRect(3.5f * u, 5.5f * u, 20.5f * u, 18.5f * u, 2.2f * u, 2.2f * u, strokePaint)
                canvas.drawArc(RectF(1f * u, 13f * u, 9f * u, 21f * u), -90f, 90f, false, strokePaint)
            }
            MediaOutputType.SPEAKER -> {
                canvas.drawPath(Path().apply {
                    moveTo(4.5f * u, 10f * u); lineTo(8.5f * u, 10f * u)
                    lineTo(14f * u, 5.5f * u); lineTo(14f * u, 18.5f * u)
                    lineTo(8.5f * u, 14f * u); lineTo(4.5f * u, 14f * u); close()
                    moveTo(17.2f * u, 9.2f * u); cubicTo(19.2f * u, 10.8f * u, 19.2f * u, 13.2f * u, 17.2f * u, 14.8f * u)
                }, strokePaint)
            }
        }
        canvas.restore()
    }

    private fun drawMusicNoteGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float, tint: Int, density: Float) {
        val u = size / 24f
        fillPaint.clearShadowLayer()
        fillPaint.color = tint
        strokePaint.strokeWidth = 1.9f * density
        strokePaint.color = tint
        canvas.save()
        canvas.translate(cx - size * 0.5f, cy - size * 0.5f)
        canvas.drawCircle(7.5f * u, 17.5f * u, 2.5f * u, fillPaint)
        canvas.drawCircle(16.5f * u, 15.8f * u, 2.5f * u, fillPaint)
        canvas.drawLine(9.5f * u, 17.2f * u, 9.5f * u, 6.2f * u, strokePaint)
        canvas.drawLine(18.5f * u, 15.5f * u, 18.5f * u, 4.8f * u, strokePaint)
        canvas.drawLine(9.5f * u, 6.2f * u, 18.5f * u, 4.8f * u, strokePaint)
        canvas.restore()
    }

    private fun scaleAlpha(color: Int, factor: Float): Int {
        val a = (Color.alpha(color) * factor.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }
}
