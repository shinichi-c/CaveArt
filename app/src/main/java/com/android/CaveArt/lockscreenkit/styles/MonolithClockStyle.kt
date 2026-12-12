package com.android.CaveArt.lockscreenkit.styles

import android.graphics.*
import android.text.TextPaint
import android.text.TextUtils
import com.android.CaveArt.lockscreenkit.*
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

class MonolithClockStyle : BaseClockStyle() {

    override val id: String = "monolith"
    override val name: String = "Monolith"
    override val subtitle: String = "Glass-split depth numerals & horizontal collapse"

    override fun datePolicy(config: LockscreenConfig): ClockDatePolicy =
        ClockDatePolicy.INTEGRATED_BY_STYLE

    override fun layoutRules(config: LockscreenConfig): ClockLayoutRuleSpec {
        val hasSideTicker = config.getString(id, "date_mode", "inline_pill") == "edge_ticker"
        return ClockLayoutRuleSpec(
            respectFingerprintBottomEdge = true,
            reserveNotificationBand = true,
            clampZoomToSafeBounds = true,
            minFreeNotifBandDp = LockscreenLayoutSpec.MIN_FREE_NOTIF_BAND_DP,
            extraRightReserveDp = if (hasSideTicker) 34f else 0f,
            bypassLayoutRules = false
        )
    }

    override fun applyScaleToFitBounds(config: LockscreenConfig, fitRatio: Float): LockscreenConfig =
        config.copy(scale = (config.scale * fitRatio).coerceAtLeast(0.45f))

    private class Scratch {
        val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.LEFT
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        val dateTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
        }
        val weatherRect = RectF()
        val secBadgeBounds = RectF()
        val badgeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        val badgeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        val emptyPath = Path()
        val hourPath = Path()
        val colonPath = Path()
        val minPath = Path()
        val tmpPath = Path()
        val hourBounds = RectF()
        val minBounds = RectF()
        val badgeBounds = RectF()
        val textRect = Rect()
        val cal: Calendar = Calendar.getInstance()
    }

    private val scratch = ThreadLocal.withInitial { Scratch() }
    
    override fun describeControls(config: LockscreenConfig): List<ClockControl> = listOf(
        ClockControl.Slider(
            id = "tallness", label = "Condensed Width", icon = ClockIcon.SPACING,
            min = 0.45f, max = 0.95f, defaultValue = 0.62f,
            formatter = { "${(it * 100).toInt()}%" }
        ),
        ClockControl.Slider(
            id = "stroke", label = "Glass Outline", icon = ClockIcon.THICKNESS,
            min = 1.5f, max = 9.0f, defaultValue = 3.5f
        ),
        ClockControl.Slider(
            id = "row_gap", label = "Row Overlap", icon = ClockIcon.ROUNDNESS,
            min = -0.18f, max = 0.22f, defaultValue = -0.02f,
            formatter = { "${(it * 100).toInt()}%" }
        ),
        ClockControl.Choice(
            id = "minute_style", label = "Minute Surface", icon = ClockIcon.EFFECTS,
            options = listOf(
                ClockControl.ChoiceOption("glass", "Frosted Glass"),
                ClockControl.ChoiceOption("double", "Double Rim"),
                ClockControl.ChoiceOption("outline", "Pure Outline")
            ),
            defaultKey = "glass"
        ),
        ClockControl.Choice(
            id = "layout_mode", label = "Composition", icon = ClockIcon.LAYOUT,
            options = listOf(
                ClockControl.ChoiceOption("center", "Centered"),
                ClockControl.ChoiceOption("offset", "Offset"),
                ClockControl.ChoiceOption("split", "Wide Split")
            ),
            defaultKey = "center"
        ),
        ClockControl.Choice(
            id = "date_mode", label = "Date Tag", icon = ClockIcon.DATE,
            options = listOf(
                ClockControl.ChoiceOption("inline_pill", "Inline Pill"),
                ClockControl.ChoiceOption("edge_ticker", "Side Ticker"),
                ClockControl.ChoiceOption("hidden", "None")
            ),
            defaultKey = "inline_pill"
        ),
        ClockControl.FontPicker(),
        ClockControl.ColorPicker(),
        ClockControl.QuickChips(
            id = "options", label = "Options", icon = ClockIcon.OPTIONS,
            items = listOf(
                QuickChipItem.ToggleChip("split_depth", "Split Depth", true),
                QuickChipItem.ToggleChip("outline_glow", "Glass Glow", true),
                QuickChipItem.ToggleChip("depth", "Depth", true, globalBinding = "depth"),
                QuickChipItem.ToggleChip("gravity", "Gravity 3D", false, globalBinding = "gravity"),
                QuickChipItem.ActionChip("at_a_glance", "At a Glance", ClockIcon.DATE)
            )
        )
    )

    private fun resolveMonolithTypeface(frameFont: Typeface, config: LockscreenConfig): Typeface {
        return if (config.font == "default" || config.font.isEmpty()) {
            Typeface.create("sans-serif-condensed", Typeface.BOLD)
        } else {
            frameFont
        }
    }

    private fun buildCleanGlyphPath(
        paint: Paint,
        text: String,
        targetCenterX: Float,
        targetTopY: Float,
        emptyPath: Path,
        tmpPath: Path,
        bounds: RectF,
        outPath: Path
    ) {
        outPath.rewind()
        if (text.isEmpty()) {
            bounds.setEmpty()
            return
        }
        paint.getTextPath(text, 0, text.length, 0f, 0f, tmpPath)
        tmpPath.fillType = Path.FillType.WINDING

        if (!outPath.op(tmpPath, emptyPath, Path.Op.UNION)) {
            outPath.set(tmpPath)
        }
        outPath.computeBounds(bounds, true)
        if (!bounds.isEmpty) {
            val dx = targetCenterX - bounds.centerX()
            val dy = targetTopY - bounds.top
            outPath.offset(dx, dy)
            outPath.computeBounds(bounds, true)
        }
    }

    private data class LayoutPlan(
        val digitSizePx: Float,
        val textScaleX: Float,
        val hourCenterX: Float,
        val hourTopY: Float,
        val minCenterX: Float,
        val minTopY: Float,
        val colonCenterX: Float,
        val colonTopY: Float,
        val visualRowHeight: Float
    )

    private fun computeLayoutPlan(
        screenW: Float,
        density: Float,
        clockCenterX: Float,
        clockTopY: Float,
        notificationProgress: Float,
        tf: Typeface,
        hText: String,
        mText: String,
        config: LockscreenConfig,
        s: Scratch
    ): LayoutPlan {
        val p = notificationProgress.coerceIn(0f, 1f)
        val userScale = config.scale

        val posterDigitPx = (screenW * 0.64f) * userScale
        val posterScaleX = config.getFloat(id, "tallness", 0.62f)
        val rowGapRatio = config.getFloat(id, "row_gap", -0.02f)
        val collapsedDigitPx = 88f * density
        val collapsedScaleX = 0.88f

        val horizP = ((p - 0.72f) / 0.28f).coerceIn(0f, 1f)
        val curDigitPx = posterDigitPx + (collapsedDigitPx - posterDigitPx) * p
        val curScaleX = posterScaleX + (collapsedScaleX - posterScaleX) * horizP

        s.glyphPaint.typeface = tf
        s.glyphPaint.textSize = curDigitPx
        s.glyphPaint.textScaleX = curScaleX
        s.glyphPaint.getTextBounds(hText, 0, hText.length, s.textRect)
        val visualInkH = s.textRect.height().toFloat().coerceAtLeast(curDigitPx * 0.72f)

        val layoutMode = config.getString(id, "layout_mode", "center")
        val posterHorizOffset = when (layoutMode) {
            "offset" -> screenW * 0.055f
            "split" -> screenW * 0.11f
            else -> 0f
        }
        
        val safeRowGap = if (p > 0.02f) {
            max(rowGapRatio, 0.04f * (p / 0.45f).coerceIn(0f, 1f))
        } else rowGapRatio

        val posterHourCX = clockCenterX - posterHorizOffset
        val posterMinCX = clockCenterX + posterHorizOffset
        val posterHourTopY = clockTopY
        val posterMinTopY = clockTopY + visualInkH * (1f + safeRowGap)

        val wH = s.glyphPaint.measureText(hText)
        val wColon = s.glyphPaint.measureText(":")
        val wM = s.glyphPaint.measureText(mText)
        val totalHorizW = wH + wColon + wM
        val horizStartX = clockCenterX - (totalHorizW / 2f)

        val horizHourCX = horizStartX + (wH / 2f)
        val horizColonCX = horizStartX + wH + (wColon / 2f)
        val horizMinCX = horizStartX + wH + wColon + (wM / 2f)

        return LayoutPlan(
            digitSizePx = curDigitPx,
            textScaleX = curScaleX,
            hourCenterX = posterHourCX + (horizHourCX - posterHourCX) * horizP,
            hourTopY = posterHourTopY,
            minCenterX = posterMinCX + (horizMinCX - posterMinCX) * horizP,
            minTopY = posterMinTopY + (clockTopY - posterMinTopY) * horizP,
            colonCenterX = horizColonCX,
            colonTopY = clockTopY + (visualInkH * 0.14f),
            visualRowHeight = visualInkH
        )
    }

    override fun measure(ctx: ClockMeasureContext, config: LockscreenConfig): ClockMeasureResult {
        val s = scratch.get()!!
        val tf = resolveMonolithTypeface(ctx.typeface, config)
        val parts = ctx.timeString.split(":")
        val hText = parts.getOrElse(0) { "08" }
        val mText = parts.getOrElse(1) { "34" }

        val plan = computeLayoutPlan(
            screenW = ctx.screenW,
            density = ctx.density,
            clockCenterX = ctx.screenW / 2f,
            clockTopY = 0f,
            notificationProgress = ctx.notificationProgress,
            tf = tf,
            hText = hText,
            mText = mText,
            config = config,
            s = s
        )

        s.glyphPaint.typeface = tf
        s.glyphPaint.textSize = plan.digitSizePx
        s.glyphPaint.textScaleX = plan.textScaleX

        val wH = s.glyphPaint.measureText(hText)
        val wM = s.glyphPaint.measureText(mText)
        val p = ctx.notificationProgress.coerceIn(0f, 1f)
        val horizP = ((p - 0.72f) / 0.28f).coerceIn(0f, 1f)
        val layoutMode = config.getString(id, "layout_mode", "center")
        val offsetSpread = when (layoutMode) {
            "offset" -> ctx.screenW * 0.11f
            "split" -> ctx.screenW * 0.22f
            else -> 0f
        } * (1f - horizP)

        val posterW = max(wH, wM) + offsetSpread
        val horizW = wH + s.glyphPaint.measureText(":") + wM
        val strokePad = config.getFloat(id, "stroke", 3.5f) * ctx.density * 2f
        val totalW = (posterW + (horizW - posterW) * horizP) + strokePad

        val dateMode = config.getString(id, "date_mode", "inline_pill")
        val snap = ctx.atGlanceSnapshot
        val glanceStyle = AtAGlanceStyle.fromId(config.atGlanceStyle)
        val hasCtxSignal = config.atGlanceEnabled && snap != null &&
            (AtAGlanceRenderer.extractContextSignal(snap).first != null ||
                (glanceStyle == AtAGlanceStyle.TWO_LINE && config.atGlanceWeather && snap.weather != null))
        val inlineBaseH = if (hasCtxSignal) 68f * ctx.density else 40f * ctx.density
        val inlineDateExtra = if (dateMode == "inline_pill" && p < 0.35f) {
            inlineBaseH * (1f - (p / 0.35f))
        } else 0f
        val strokeOverhang = config.getFloat(id, "stroke", 3.5f) * ctx.density * 0.5f
        val totalH = (plan.minTopY + plan.visualRowHeight) + inlineDateExtra + strokeOverhang

        return ClockMeasureResult(
            contentWidthPx = totalW.coerceAtLeast(ctx.screenW * 0.35f),
            contentHeightPx = totalH,
            topPadPx = 22f * ctx.density,
            bottomPadPx = 32f * ctx.density,
            wantsFullScreenBounds = false,
            notificationCollapsedHeightPx = max(72f * ctx.density, plan.visualRowHeight)
        )
    }

    override fun render(canvas: Canvas, frame: ClockFrameContext, config: LockscreenConfig): ClockRenderResult {
        val s = scratch.get()!!
        val tf = resolveMonolithTypeface(frame.typeface, config)
        val parts = frame.timeString.split(":")
        val hText = parts.getOrElse(0) { "08" }
        val mText = parts.getOrElse(1) { "34" }

        val plan = computeLayoutPlan(
            screenW = frame.screenW,
            density = frame.density,
            clockCenterX = frame.clockCenterX,
            clockTopY = frame.clockTopY,
            notificationProgress = frame.notificationProgress,
            tf = tf,
            hText = hText,
            mText = mText,
            config = config,
            s = s
        )

        s.glyphPaint.typeface = tf
        s.glyphPaint.textSize = plan.digitSizePx
        s.glyphPaint.textScaleX = plan.textScaleX

        buildCleanGlyphPath(
            paint = s.glyphPaint,
            text = hText,
            targetCenterX = plan.hourCenterX,
            targetTopY = plan.hourTopY,
            emptyPath = s.emptyPath,
            tmpPath = s.tmpPath,
            bounds = s.hourBounds,
            outPath = s.hourPath
        )

        s.fillPaint.color = config.color
        s.fillPaint.clearShadowLayer()
        canvas.drawPath(s.hourPath, s.fillPaint)

        s.badgeBounds.setEmpty()
        s.secBadgeBounds.setEmpty()
        s.weatherRect.setEmpty()
        val splitDepth = config.getBool(id, "split_depth", true) && frame.notificationProgress < 0.2f
        if (!splitDepth) {
            drawMinutesAndDate(canvas, frame, config, plan, mText, s)
            s.hourPath.addPath(s.minPath)
            s.hourBounds.union(s.minBounds)
            if (!s.badgeBounds.isEmpty) {
                s.hourBounds.union(s.badgeBounds)
            }
        }

        val glanceHitRect = if (!splitDepth && !s.badgeBounds.isEmpty) RectF(s.badgeBounds) else null
        return ClockRenderResult(
            boundsOnScreen = RectF(s.hourBounds),
            occlusionPath = Path(s.hourPath),
            interactiveGlanceBounds = glanceHitRect
        )
    }

    override fun renderOverlay(canvas: Canvas, frame: ClockFrameContext, config: LockscreenConfig): ClockRenderResult? {
        val splitDepth = config.getBool(id, "split_depth", true) && frame.notificationProgress < 0.2f
        if (!splitDepth) return null

        val s = scratch.get()!!
        val tf = resolveMonolithTypeface(frame.typeface, config)
        val parts = frame.timeString.split(":")
        val hText = parts.getOrElse(0) { "08" }
        val mText = parts.getOrElse(1) { "34" }

        val plan = computeLayoutPlan(
            screenW = frame.screenW,
            density = frame.density,
            clockCenterX = frame.clockCenterX,
            clockTopY = frame.clockTopY,
            notificationProgress = frame.notificationProgress,
            tf = tf,
            hText = hText,
            mText = mText,
            config = config,
            s = s
        )

        s.glyphPaint.typeface = tf
        s.glyphPaint.textSize = plan.digitSizePx
        s.glyphPaint.textScaleX = plan.textScaleX

        s.badgeBounds.setEmpty()
        s.secBadgeBounds.setEmpty()
        s.weatherRect.setEmpty()
        drawMinutesAndDate(canvas, frame, config, plan, mText, s)

        val overlayBounds = RectF(s.minBounds)
        if (!s.badgeBounds.isEmpty) {
            overlayBounds.union(s.badgeBounds)
        }
        val glanceHitRect = if (!s.badgeBounds.isEmpty) RectF(s.badgeBounds) else null
        return ClockRenderResult(
            boundsOnScreen = overlayBounds,
            occlusionPath = null,
            interactiveGlanceBounds = glanceHitRect
        )
    }

    private fun drawMinutesAndDate(
        canvas: Canvas,
        frame: ClockFrameContext,
        config: LockscreenConfig,
        plan: LayoutPlan,
        mText: String,
        s: Scratch
    ) {
        val p = frame.notificationProgress.coerceIn(0f, 1f)

        if (p > 0.82f) {
            val colonAlpha = (((p - 0.82f) / 0.18f) * 255f).toInt().coerceIn(0, 255)
            buildCleanGlyphPath(
                paint = s.glyphPaint,
                text = ":",
                targetCenterX = plan.colonCenterX,
                targetTopY = plan.colonTopY,
                emptyPath = s.emptyPath,
                tmpPath = s.tmpPath,
                bounds = s.minBounds,
                outPath = s.colonPath
            )
            s.fillPaint.color = Color.argb(
                colonAlpha,
                Color.red(config.color),
                Color.green(config.color),
                Color.blue(config.color)
            )
            canvas.drawPath(s.colonPath, s.fillPaint)
        }

        buildCleanGlyphPath(
            paint = s.glyphPaint,
            text = mText,
            targetCenterX = plan.minCenterX,
            targetTopY = plan.minTopY,
            emptyPath = s.emptyPath,
            tmpPath = s.tmpPath,
            bounds = s.minBounds,
            outPath = s.minPath
        )

        val minuteStyle = config.getString(id, "minute_style", "glass")
        val glow = config.getBool(id, "outline_glow", true)
        val baseStrokePx = config.getFloat(id, "stroke", 3.5f) * frame.density

        val baseGlassAlpha = when (minuteStyle) {
            "glass" -> 34
            "double" -> 22
            else -> 0
        }
        val effectiveFillAlpha = (baseGlassAlpha + ((255 - baseGlassAlpha) * p)).toInt().coerceIn(0, 255)
        if (effectiveFillAlpha > 0) {
            s.fillPaint.color = Color.argb(
                effectiveFillAlpha,
                Color.red(config.color),
                Color.green(config.color),
                Color.blue(config.color)
            )
            s.fillPaint.clearShadowLayer()
            canvas.drawPath(s.minPath, s.fillPaint)
        }

        val strokeFade = (1f - (p * 0.75f)).coerceIn(0f, 1f)
        val strokeAlpha = (255f * strokeFade).toInt().coerceIn(0, 255)
        if (strokeAlpha > 8) {
            s.strokePaint.strokeWidth = baseStrokePx * (1f - 0.55f * p)
            s.strokePaint.color = Color.argb(
                strokeAlpha,
                Color.red(config.color),
                Color.green(config.color),
                Color.blue(config.color)
            )

            if (glow && p < 0.4f) {
                s.strokePaint.setShadowLayer(
                    14f * frame.density,
                    0f,
                    0f,
                    Color.argb(135, Color.red(config.color), Color.green(config.color), Color.blue(config.color))
                )
            } else {
                s.strokePaint.setShadowLayer(
                    6f * frame.density,
                    0f,
                    2f * frame.density,
                    Color.argb(110, 0, 0, 0)
                )
            }
            canvas.drawPath(s.minPath, s.strokePaint)

            if (minuteStyle == "double" && p < 0.35f) {
                s.innerRimPaint.strokeWidth = (baseStrokePx * 0.32f).coerceAtLeast(1.2f * frame.density)
                s.innerRimPaint.color = Color.argb(180, 255, 255, 255)
                canvas.drawPath(s.minPath, s.innerRimPaint)
            }
            val halfStroke = (baseStrokePx * (1f - 0.55f * p)) * 0.5f
            s.minBounds.inset(-halfStroke, -halfStroke)
        }

        s.badgeBounds.setEmpty()
        val dateMode = config.getString(id, "date_mode", "inline_pill")
        if (dateMode != "hidden" && p < 0.35f) {
            drawMonolithDate(canvas, frame, config, dateMode, plan, s)
        }
    }

    private fun drawMonolithDate(
        canvas: Canvas,
        frame: ClockFrameContext,
        config: LockscreenConfig,
        dateMode: String,
        plan: LayoutPlan,
        s: Scratch
    ) {
        val alpha = ((1f - (frame.notificationProgress / 0.35f)) * 255).toInt().coerceIn(0, 255)
        if (alpha <= 5) return

        val snap = frame.atGlanceSnapshot
        val weather = if (config.atGlanceEnabled && config.atGlanceWeather) snap?.weather else null
        val tempStr = weather?.let { AtAGlanceRenderer.formatTemp(it.tempC, config.atGlanceFahrenheit).uppercase(Locale.getDefault()) }
        val weatherIcon = weather?.let { AtAGlanceDataCollector.weatherIconForCode(it.weatherCode, it.isDay) } ?: GlanceIconKind.NONE
        val (ctxText, ctxIcon) = if (config.atGlanceEnabled && snap != null) {
            AtAGlanceRenderer.extractContextSignal(snap)
        } else (null to GlanceIconKind.NONE)

        val lum = (0.299 * Color.red(config.color) + 0.587 * Color.green(config.color) + 0.114 * Color.blue(config.color)) / 255.0
        val contrastText = if (lum > 0.55) Color.BLACK else Color.WHITE
        val accentWithAlpha = Color.argb(alpha, Color.red(config.color), Color.green(config.color), Color.blue(config.color))
        val minuteStyle = config.getString(id, "minute_style", "glass")
        val glow = config.getBool(id, "outline_glow", true)

        fun drawArchitecturalPlaque(rect: RectF, cornerR: Float, borderScale: Float = 1f) {
            val fillA = when (minuteStyle) {
                "glass" -> 0.54f
                "double" -> 0.44f
                else -> 0.24f
            }
            s.badgeFillPaint.color = Color.argb((alpha * fillA).roundToInt(), 12, 13, 18)
            s.badgeFillPaint.clearShadowLayer()
            canvas.drawRoundRect(rect, cornerR, cornerR, s.badgeFillPaint)

            s.badgeBorderPaint.strokeWidth = (1.35f * borderScale) * frame.density
            s.badgeBorderPaint.color = Color.argb(
                (alpha * 0.88f).roundToInt(),
                Color.red(config.color), Color.green(config.color), Color.blue(config.color)
            )
            if (glow) {
                s.badgeBorderPaint.setShadowLayer(
                    7f * frame.density, 0f, 0f,
                    Color.argb((alpha * 0.45f).roundToInt(), Color.red(config.color), Color.green(config.color), Color.blue(config.color))
                )
            } else {
                s.badgeBorderPaint.clearShadowLayer()
            }
            canvas.drawRoundRect(rect, cornerR, cornerR, s.badgeBorderPaint)
            s.badgeBorderPaint.clearShadowLayer()

            if (minuteStyle == "double") {
                val inset = 2.2f * frame.density
                s.badgeBorderPaint.strokeWidth = 0.7f * frame.density
                s.badgeBorderPaint.color = Color.argb((alpha * 0.45f).roundToInt(), 255, 255, 255)
                canvas.drawRoundRect(
                    rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset,
                    (cornerR - inset).coerceAtLeast(2f), (cornerR - inset).coerceAtLeast(2f),
                    s.badgeBorderPaint
                )
            }
        }

        if (dateMode == "edge_ticker") {
            s.cal.timeInMillis = frame.timeMillis
            val monthStr = (s.cal.get(Calendar.MONTH) + 1).toString().padStart(2, '0')
            val dayStr = s.cal.get(Calendar.DAY_OF_MONTH).toString().padStart(2, '0')
            val dayShort = SimpleDateFormat("EEE", Locale.ENGLISH)
                .format(Date(frame.timeMillis))
                .uppercase(Locale.ENGLISH)
                .take(3)

            val safeTopY = max(frame.clockTopY + 12f * frame.density, 64f * frame.density)
            val colCenterX = frame.screenW - (24f * frame.density)
            var cursorY = safeTopY

            s.dateTextPaint.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
            s.dateTextPaint.textAlign = Paint.Align.CENTER
            s.dateTextPaint.textSize = 12.5f * frame.density
            s.dateTextPaint.color = accentWithAlpha
            s.dateTextPaint.setShadowLayer(4f * frame.density, 0f, 1f * frame.density, Color.argb(110, 0, 0, 0))

            val lineStep = 15.5f * frame.density
            canvas.drawText(monthStr, colCenterX, cursorY, s.dateTextPaint)
            cursorY += lineStep * 0.85f
            canvas.drawText("•", colCenterX, cursorY, s.dateTextPaint)
            cursorY += lineStep * 0.95f
            canvas.drawText(dayStr, colCenterX, cursorY, s.dateTextPaint)
            cursorY += 10f * frame.density

            val pillW = 22f * frame.density
            val pillH = 38f * frame.density
            s.badgeBounds.set(colCenterX - pillW / 2f, cursorY, colCenterX + pillW / 2f, cursorY + pillH)
            s.badgeFillPaint.color = accentWithAlpha
            canvas.drawRoundRect(s.badgeBounds, 6f * frame.density, 6f * frame.density, s.badgeFillPaint)

            s.dateTextPaint.textSize = 10.5f * frame.density
            s.dateTextPaint.clearShadowLayer()
            s.dateTextPaint.color = Color.argb(alpha, Color.red(contrastText), Color.green(contrastText), Color.blue(contrastText))
            canvas.save()
            canvas.rotate(90f, s.badgeBounds.centerX(), s.badgeBounds.centerY())
            val textY = s.badgeBounds.centerY() - (s.dateTextPaint.descent() + s.dateTextPaint.ascent()) / 2f
            canvas.drawText(dayShort, s.badgeBounds.centerX(), textY, s.dateTextPaint)
            canvas.restore()

            var extraY = s.badgeBounds.bottom + 8f * frame.density
            if (tempStr != null || ctxIcon != GlanceIconKind.NONE) {
                s.badgeFillPaint.color = Color.argb((alpha * 0.40f).roundToInt(), 255, 255, 255)
                canvas.drawRect(colCenterX - 6f * frame.density, extraY, colCenterX + 6f * frame.density, extraY + 1f * frame.density, s.badgeFillPaint)
                extraY += 8f * frame.density
            }
            if (tempStr != null) {
                if (weatherIcon != GlanceIconKind.NONE) {
                    val icSz = 14.5f * frame.density
                    AtAGlanceRenderer.drawGlanceIcon(
                        canvas, weatherIcon, colCenterX - icSz / 2f, extraY, icSz, accentWithAlpha, frame.density
                    )
                    extraY += icSz + 11f * frame.density
                }
                s.dateTextPaint.textSize = 11.2f * frame.density
                s.dateTextPaint.color = Color.argb(alpha, 255, 255, 255)
                s.dateTextPaint.setShadowLayer(4f * frame.density, 0f, 1f * frame.density, Color.argb(120, 0, 0, 0))
                canvas.drawText(tempStr, colCenterX, extraY, s.dateTextPaint)
                s.dateTextPaint.clearShadowLayer()
                s.badgeBounds.union(colCenterX - pillW / 2f, s.badgeBounds.bottom, colCenterX + pillW / 2f, extraY + 4f * frame.density)
                extraY += 10f * frame.density
            }
            if (ctxIcon != GlanceIconKind.NONE) {
                val icSz = 13.5f * frame.density
                AtAGlanceRenderer.drawGlanceIcon(
                    canvas, ctxIcon, colCenterX - icSz / 2f, extraY, icSz, accentWithAlpha, frame.density
                )
                s.badgeBounds.union(colCenterX - icSz / 2f, extraY, colCenterX + icSz / 2f, extraY + icSz)
            }
            return
        }

        val dateLabel = (snap?.dateText ?: frame.dateString).uppercase(Locale.getDefault())
        s.dateTextPaint.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        s.dateTextPaint.textSize = 12.2f * frame.density
        s.dateTextPaint.clearShadowLayer()

        val plaqueCorner = 8f * frame.density
        val pillH = 28f * frame.density
        val pillTop = s.minBounds.bottom + (14f * frame.density)
        val maxRowW = (frame.screenW - 40f * frame.density).coerceAtLeast(140f * frame.density)
        val glanceStyle = AtAGlanceStyle.fromId(config.atGlanceStyle)

        if (!config.atGlanceEnabled) {
            val padH = 14f * frame.density
            val barW = 2.6f * frame.density
            val barGap = 8f * frame.density
            val ellipDate = TextUtils.ellipsize(dateLabel, s.dateTextPaint, (maxRowW - padH * 2f - barW - barGap).coerceAtLeast(60f * frame.density), TextUtils.TruncateAt.END).toString()
            val pillW = s.dateTextPaint.measureText(ellipDate) + padH * 2f + barW + barGap
            val minCx = (pillW / 2f) + 20f * frame.density
            val maxCx = (frame.screenW - (pillW / 2f) - 20f * frame.density).coerceAtLeast(minCx)
            val safeCx = plan.minCenterX.coerceIn(minCx, maxCx)

            s.badgeBounds.set(safeCx - pillW / 2f, pillTop, safeCx + pillW / 2f, pillTop + pillH)
            drawArchitecturalPlaque(s.badgeBounds, plaqueCorner)
            s.badgeFillPaint.color = accentWithAlpha
            canvas.drawRoundRect(
                s.badgeBounds.left + padH, s.badgeBounds.top + 7f * frame.density,
                s.badgeBounds.left + padH + barW, s.badgeBounds.bottom - 7f * frame.density,
                barW / 2f, barW / 2f, s.badgeFillPaint
            )
            s.dateTextPaint.color = Color.argb(alpha, 255, 255, 255)
            s.dateTextPaint.textAlign = Paint.Align.LEFT
            val textCenterY = s.badgeBounds.centerY() - (s.dateTextPaint.descent() + s.dateTextPaint.ascent()) / 2f
            canvas.drawText(ellipDate, s.badgeBounds.left + padH + barW + barGap, textCenterY, s.dateTextPaint)
            return
        }

        when (glanceStyle) {
            AtAGlanceStyle.MINIMAL -> {
                // Box-free open architectural line: [| Weather 20°  •  DATE] + clean kicker below
                val barW = 2.8f * frame.density
                val barGap = 9f * frame.density
                val hasWeather = weatherIcon != GlanceIconKind.NONE && tempStr != null
                val wIconSz = if (hasWeather) 14.5f * frame.density else 0f
                val wIconGap = if (hasWeather) 5f * frame.density else 0f
                val tempPrefix = if (hasWeather) "$tempStr  •  " else ""
                val tempPrefixW = if (hasWeather) s.dateTextPaint.measureText(tempPrefix) else 0f

                val availDateW = (maxRowW - barW - barGap - wIconSz - wIconGap - tempPrefixW).coerceAtLeast(60f * frame.density)
                val ellipDate = TextUtils.ellipsize(dateLabel, s.dateTextPaint, availDateW, TextUtils.TruncateAt.END).toString()
                val rowW = barW + barGap + wIconSz + wIconGap + tempPrefixW + s.dateTextPaint.measureText(ellipDate)
                val minCx = (rowW / 2f) + 20f * frame.density
                val maxCx = (frame.screenW - (rowW / 2f) - 20f * frame.density).coerceAtLeast(minCx)
                val safeCx = plan.minCenterX.coerceIn(minCx, maxCx)

                s.badgeBounds.set(safeCx - rowW / 2f, pillTop, safeCx + rowW / 2f, pillTop + 24f * frame.density)
                s.badgeFillPaint.color = accentWithAlpha
                s.badgeFillPaint.clearShadowLayer()
                canvas.drawRoundRect(
                    s.badgeBounds.left, s.badgeBounds.top + 4f * frame.density,
                    s.badgeBounds.left + barW, s.badgeBounds.bottom - 4f * frame.density,
                    barW / 2f, barW / 2f, s.badgeFillPaint
                )

                var cx = s.badgeBounds.left + barW + barGap
                val ty = s.badgeBounds.centerY() - (s.dateTextPaint.descent() + s.dateTextPaint.ascent()) / 2f
                s.dateTextPaint.textAlign = Paint.Align.LEFT
                s.dateTextPaint.setShadowLayer(4.5f * frame.density, 0f, 1.5f * frame.density, Color.argb((alpha * 0.55f).roundToInt(), 0, 0, 0))

                if (hasWeather) {
                    AtAGlanceRenderer.drawGlanceIcon(
                        canvas, weatherIcon, cx, s.badgeBounds.centerY() - wIconSz / 2f,
                        wIconSz, accentWithAlpha, frame.density
                    )
                    cx += wIconSz + wIconGap
                    s.dateTextPaint.color = accentWithAlpha
                    canvas.drawText(tempPrefix, cx, ty, s.dateTextPaint)
                    cx += tempPrefixW
                }
                s.dateTextPaint.color = Color.argb(alpha, 255, 255, 255)
                canvas.drawText(ellipDate, cx, ty, s.dateTextPaint)
                s.dateTextPaint.clearShadowLayer()

                if (ctxText != null) {
                    s.dateTextPaint.textSize = 10.6f * frame.density
                    val kIconSz = if (ctxIcon != GlanceIconKind.NONE) 12.5f * frame.density else 0f
                    val kIconGap = if (ctxIcon != GlanceIconKind.NONE) 5f * frame.density else 0f
                    val availKW = (maxRowW - kIconSz - kIconGap).coerceAtLeast(60f * frame.density)
                    val kEllip = TextUtils.ellipsize(ctxText.uppercase(Locale.getDefault()), s.dateTextPaint, availKW, TextUtils.TruncateAt.END).toString()
                    val kW = kIconSz + kIconGap + s.dateTextPaint.measureText(kEllip)
                    val kMinCx = (kW / 2f) + 20f * frame.density
                    val kMaxCx = (frame.screenW - (kW / 2f) - 20f * frame.density).coerceAtLeast(kMinCx)
                    val kCx = s.badgeBounds.centerX().coerceIn(kMinCx, kMaxCx)
                    val kTop = s.badgeBounds.bottom + 4f * frame.density
                    s.secBadgeBounds.set(kCx - kW / 2f, kTop, kCx + kW / 2f, kTop + 18f * frame.density)

                    if (ctxIcon != GlanceIconKind.NONE) {
                        AtAGlanceRenderer.drawGlanceIcon(
                            canvas, ctxIcon, s.secBadgeBounds.left, s.secBadgeBounds.centerY() - kIconSz / 2f,
                            kIconSz, accentWithAlpha, frame.density
                        )
                    }
                    s.dateTextPaint.color = Color.argb((alpha * 0.90f).roundToInt(), 255, 255, 255)
                    s.dateTextPaint.setShadowLayer(4f * frame.density, 0f, 1.2f * frame.density, Color.argb((alpha * 0.50f).roundToInt(), 0, 0, 0))
                    val kTy = s.secBadgeBounds.centerY() - (s.dateTextPaint.descent() + s.dateTextPaint.ascent()) / 2f
                    canvas.drawText(kEllip, s.secBadgeBounds.left + kIconSz + kIconGap, kTy, s.dateTextPaint)
                    s.dateTextPaint.clearShadowLayer()
                    s.badgeBounds.union(s.secBadgeBounds)
                }
            }

            AtAGlanceStyle.TWO_LINE -> {
                // Line 1: open architectural header ([| DATE]), Line 2: architectural telemetry plaque ([Weather] • [Signal])
                val barW = 2.8f * frame.density
                val barGap = 9f * frame.density
                val availDateW = (maxRowW - barW - barGap).coerceAtLeast(60f * frame.density)
                val ellipDate = TextUtils.ellipsize(dateLabel, s.dateTextPaint, availDateW, TextUtils.TruncateAt.END).toString()
                val rowW = barW + barGap + s.dateTextPaint.measureText(ellipDate)
                val minCx = (rowW / 2f) + 20f * frame.density
                val maxCx = (frame.screenW - (rowW / 2f) - 20f * frame.density).coerceAtLeast(minCx)
                val safeCx = plan.minCenterX.coerceIn(minCx, maxCx)

                s.badgeBounds.set(safeCx - rowW / 2f, pillTop, safeCx + rowW / 2f, pillTop + 22f * frame.density)
                s.badgeFillPaint.color = accentWithAlpha
                canvas.drawRoundRect(
                    s.badgeBounds.left, s.badgeBounds.top + 3.5f * frame.density,
                    s.badgeBounds.left + barW, s.badgeBounds.bottom - 3.5f * frame.density,
                    barW / 2f, barW / 2f, s.badgeFillPaint
                )
                s.dateTextPaint.color = Color.argb(alpha, 255, 255, 255)
                s.dateTextPaint.textAlign = Paint.Align.LEFT
                s.dateTextPaint.setShadowLayer(4.5f * frame.density, 0f, 1.5f * frame.density, Color.argb((alpha * 0.55f).roundToInt(), 0, 0, 0))
                val ty = s.badgeBounds.centerY() - (s.dateTextPaint.descent() + s.dateTextPaint.ascent()) / 2f
                canvas.drawText(ellipDate, s.badgeBounds.left + barW + barGap, ty, s.dateTextPaint)
                s.dateTextPaint.clearShadowLayer()

                val weatherSummary = weather?.let { "${tempStr} ${it.summary.uppercase(Locale.getDefault())}" }
                val line2Text = when {
                    weatherSummary != null && ctxText != null -> "$weatherSummary  •  ${ctxText.uppercase(Locale.getDefault())}"
                    ctxText != null -> ctxText.uppercase(Locale.getDefault())
                    weatherSummary != null -> weatherSummary
                    else -> null
                }
                val line2Icon = if (weatherIcon != GlanceIconKind.NONE) weatherIcon else ctxIcon
                if (line2Text != null) {
                    s.dateTextPaint.textSize = 10.6f * frame.density
                    val secIconSz = if (line2Icon != GlanceIconKind.NONE) 13f * frame.density else 0f
                    val secIconGap = if (line2Icon != GlanceIconKind.NONE) 5.5f * frame.density else 0f
                    val secPadH = 12f * frame.density
                    val secH = 24f * frame.density
                    val availSecW = (maxRowW - secPadH * 2f - secIconSz - secIconGap).coerceAtLeast(60f * frame.density)
                    val secEllip = TextUtils.ellipsize(line2Text, s.dateTextPaint, availSecW, TextUtils.TruncateAt.END).toString()
                    val secW = s.dateTextPaint.measureText(secEllip) + secPadH * 2f + secIconSz + secIconGap
                    val sMinCx = (secW / 2f) + 20f * frame.density
                    val sMaxCx = (frame.screenW - (secW / 2f) - 20f * frame.density).coerceAtLeast(sMinCx)
                    val sSafeCx = s.badgeBounds.centerX().coerceIn(sMinCx, sMaxCx)
                    val secTop = s.badgeBounds.bottom + 6f * frame.density

                    s.secBadgeBounds.set(sSafeCx - secW / 2f, secTop, sSafeCx + secW / 2f, secTop + secH)
                    drawArchitecturalPlaque(s.secBadgeBounds, 7f * frame.density, borderScale = 0.88f)
                    val innerL = s.secBadgeBounds.left + secPadH
                    if (line2Icon != GlanceIconKind.NONE) {
                        AtAGlanceRenderer.drawGlanceIcon(
                            canvas, line2Icon, innerL, s.secBadgeBounds.centerY() - secIconSz / 2f,
                            secIconSz, accentWithAlpha, frame.density
                        )
                    }
                    s.dateTextPaint.color = Color.argb((alpha * 0.94f).roundToInt(), 255, 255, 255)
                    val secTy = s.secBadgeBounds.centerY() - (s.dateTextPaint.descent() + s.dateTextPaint.ascent()) / 2f
                    canvas.drawText(secEllip, innerL + secIconSz + secIconGap, secTy, s.dateTextPaint)
                    s.badgeBounds.union(s.secBadgeBounds)
                }
            }

            AtAGlanceStyle.SPLIT_PILLS -> {
                if (tempStr != null) {
                    val padH = 12f * frame.density
                    val barW = 2.6f * frame.density
                    val barGap = 8f * frame.density
                    val pillGap = 7f * frame.density
                    val wIconSz = if (weatherIcon != GlanceIconKind.NONE) 14f * frame.density else 0f
                    val wIconGap = if (weatherIcon != GlanceIconKind.NONE) 5f * frame.density else 0f
                    val wPillW = s.dateTextPaint.measureText(tempStr) + wIconSz + wIconGap + padH * 1.6f
                    val availDateW = (maxRowW - wPillW - pillGap - padH * 2f - barW - barGap).coerceAtLeast(60f * frame.density)
                    val ellipDate = TextUtils.ellipsize(dateLabel, s.dateTextPaint, availDateW, TextUtils.TruncateAt.END).toString()
                    val dPillW = s.dateTextPaint.measureText(ellipDate) + padH * 2f + barW + barGap
                    val rowW = dPillW + pillGap + wPillW
                    val minCx = (rowW / 2f) + 20f * frame.density
                    val maxCx = (frame.screenW - (rowW / 2f) - 20f * frame.density).coerceAtLeast(minCx)
                    val safeCx = plan.minCenterX.coerceIn(minCx, maxCx)
                    val startX = safeCx - rowW / 2f

                    s.badgeBounds.set(startX, pillTop, startX + dPillW, pillTop + pillH)
                    drawArchitecturalPlaque(s.badgeBounds, plaqueCorner)
                    s.badgeFillPaint.color = accentWithAlpha
                    canvas.drawRoundRect(
                        s.badgeBounds.left + padH, s.badgeBounds.top + 7f * frame.density,
                        s.badgeBounds.left + padH + barW, s.badgeBounds.bottom - 7f * frame.density,
                        barW / 2f, barW / 2f, s.badgeFillPaint
                    )
                    s.dateTextPaint.color = Color.argb(alpha, 255, 255, 255)
                    s.dateTextPaint.textAlign = Paint.Align.LEFT
                    val textCenterY = s.badgeBounds.centerY() - (s.dateTextPaint.descent() + s.dateTextPaint.ascent()) / 2f
                    canvas.drawText(ellipDate, s.badgeBounds.left + padH + barW + barGap, textCenterY, s.dateTextPaint)

                    val wLeft = startX + dPillW + pillGap
                    s.weatherRect.set(wLeft, pillTop, wLeft + wPillW, pillTop + pillH)
                    drawArchitecturalPlaque(s.weatherRect, plaqueCorner)
                    val wInnerL = wLeft + padH * 0.8f
                    if (weatherIcon != GlanceIconKind.NONE) {
                        AtAGlanceRenderer.drawGlanceIcon(
                            canvas, weatherIcon, wInnerL, s.weatherRect.centerY() - wIconSz / 2f,
                            wIconSz, accentWithAlpha, frame.density
                        )
                    }
                    canvas.drawText(tempStr, wInnerL + wIconSz + wIconGap, textCenterY, s.dateTextPaint)
                    s.badgeBounds.union(s.weatherRect)
                } else {
                    val padH = 12f * frame.density
                    val barW = 2.6f * frame.density
                    val barGap = 8f * frame.density
                    val ellipDate = TextUtils.ellipsize(dateLabel, s.dateTextPaint, (maxRowW - padH * 2f - barW - barGap).coerceAtLeast(60f * frame.density), TextUtils.TruncateAt.END).toString()
                    val pillW = s.dateTextPaint.measureText(ellipDate) + padH * 2f + barW + barGap
                    val minCx = (pillW / 2f) + 20f * frame.density
                    val maxCx = (frame.screenW - (pillW / 2f) - 20f * frame.density).coerceAtLeast(minCx)
                    val safeCx = plan.minCenterX.coerceIn(minCx, maxCx)
                    s.badgeBounds.set(safeCx - pillW / 2f, pillTop, safeCx + pillW / 2f, pillTop + pillH)
                    drawArchitecturalPlaque(s.badgeBounds, plaqueCorner)
                    s.badgeFillPaint.color = accentWithAlpha
                    canvas.drawRoundRect(
                        s.badgeBounds.left + padH, s.badgeBounds.top + 7f * frame.density,
                        s.badgeBounds.left + padH + barW, s.badgeBounds.bottom - 7f * frame.density,
                        barW / 2f, barW / 2f, s.badgeFillPaint
                    )
                    s.dateTextPaint.color = Color.argb(alpha, 255, 255, 255)
                    s.dateTextPaint.textAlign = Paint.Align.LEFT
                    val textCenterY = s.badgeBounds.centerY() - (s.dateTextPaint.descent() + s.dateTextPaint.ascent()) / 2f
                    canvas.drawText(ellipDate, s.badgeBounds.left + padH + barW + barGap, textCenterY, s.dateTextPaint)
                }

                if (ctxText != null) {
                    s.dateTextPaint.textSize = 10.6f * frame.density
                    val secIconSz = if (ctxIcon != GlanceIconKind.NONE) 12.5f * frame.density else 0f
                    val secIconGap = if (ctxIcon != GlanceIconKind.NONE) 5.5f * frame.density else 0f
                    val secPadH = 11f * frame.density
                    val secH = 22f * frame.density
                    val availSecW = (maxRowW - secPadH * 2f - secIconSz - secIconGap).coerceAtLeast(60f * frame.density)
                    val secEllip = TextUtils.ellipsize(ctxText.uppercase(Locale.getDefault()), s.dateTextPaint, availSecW, TextUtils.TruncateAt.END).toString()
                    val secW = s.dateTextPaint.measureText(secEllip) + secPadH * 2f + secIconSz + secIconGap
                    val minCx = (secW / 2f) + 20f * frame.density
                    val maxCx = (frame.screenW - (secW / 2f) - 20f * frame.density).coerceAtLeast(minCx)
                    val safeCx = s.badgeBounds.centerX().coerceIn(minCx, maxCx)
                    val secTop = s.badgeBounds.bottom + 6f * frame.density

                    s.secBadgeBounds.set(safeCx - secW / 2f, secTop, safeCx + secW / 2f, secTop + secH)
                    drawArchitecturalPlaque(s.secBadgeBounds, 7f * frame.density, borderScale = 0.82f)
                    val innerL = s.secBadgeBounds.left + secPadH
                    if (ctxIcon != GlanceIconKind.NONE) {
                        AtAGlanceRenderer.drawGlanceIcon(
                            canvas, ctxIcon, innerL, s.secBadgeBounds.centerY() - secIconSz / 2f,
                            secIconSz, accentWithAlpha, frame.density
                        )
                    }
                    s.dateTextPaint.color = Color.argb((alpha * 0.92f).roundToInt(), 255, 255, 255)
                    s.dateTextPaint.textAlign = Paint.Align.LEFT
                    val secTextY = s.secBadgeBounds.centerY() - (s.dateTextPaint.descent() + s.dateTextPaint.ascent()) / 2f
                    canvas.drawText(secEllip, innerL + secIconSz + secIconGap, secTextY, s.dateTextPaint)
                    s.badgeBounds.union(s.secBadgeBounds)
                }
            }

            AtAGlanceStyle.FROSTED_PILL -> {
                // Segmented Monolith architectural plaque: [Weather 20° | DATE] + matching sub-plaque
                val padH = 12f * frame.density
                val hasWeather = weatherIcon != GlanceIconKind.NONE && tempStr != null
                val wIconSz = if (hasWeather) 14f * frame.density else 0f
                val wIconGap = if (hasWeather) 5f * frame.density else 0f
                val tempW = if (hasWeather) s.dateTextPaint.measureText(tempStr!!) else 0f
                val sepBlockW = if (hasWeather) (wIconSz + wIconGap + tempW + 16f * frame.density) else (2.6f * frame.density + 8f * frame.density)

                val availDateW = (maxRowW - padH * 2f - sepBlockW).coerceAtLeast(60f * frame.density)
                val ellipDate = TextUtils.ellipsize(dateLabel, s.dateTextPaint, availDateW, TextUtils.TruncateAt.END).toString()
                val dateW = s.dateTextPaint.measureText(ellipDate)
                val pillW = padH * 2f + sepBlockW + dateW
                val minCx = (pillW / 2f) + 20f * frame.density
                val maxCx = (frame.screenW - (pillW / 2f) - 20f * frame.density).coerceAtLeast(minCx)
                val safeCx = plan.minCenterX.coerceIn(minCx, maxCx)

                s.badgeBounds.set(safeCx - pillW / 2f, pillTop, safeCx + pillW / 2f, pillTop + pillH)
                drawArchitecturalPlaque(s.badgeBounds, plaqueCorner)

                var cursorX = s.badgeBounds.left + padH
                val textCenterY = s.badgeBounds.centerY() - (s.dateTextPaint.descent() + s.dateTextPaint.ascent()) / 2f
                s.dateTextPaint.textAlign = Paint.Align.LEFT

                if (hasWeather) {
                    AtAGlanceRenderer.drawGlanceIcon(
                        canvas, weatherIcon, cursorX, s.badgeBounds.centerY() - wIconSz / 2f,
                        wIconSz, accentWithAlpha, frame.density
                    )
                    cursorX += wIconSz + wIconGap
                    s.dateTextPaint.color = accentWithAlpha
                    canvas.drawText(tempStr!!, cursorX, textCenterY, s.dateTextPaint)
                    cursorX += tempW + 7.5f * frame.density
                    s.badgeFillPaint.color = Color.argb((alpha * 0.30f).roundToInt(), 255, 255, 255)
                    canvas.drawRect(
                        cursorX, s.badgeBounds.top + 6.5f * frame.density,
                        cursorX + 1f * frame.density, s.badgeBounds.bottom - 6.5f * frame.density,
                        s.badgeFillPaint
                    )
                    cursorX += 8.5f * frame.density
                } else {
                    val barW = 2.6f * frame.density
                    s.badgeFillPaint.color = accentWithAlpha
                    canvas.drawRoundRect(
                        cursorX, s.badgeBounds.top + 7f * frame.density,
                        cursorX + barW, s.badgeBounds.bottom - 7f * frame.density,
                        barW / 2f, barW / 2f, s.badgeFillPaint
                    )
                    cursorX += barW + 8f * frame.density
                }

                s.dateTextPaint.color = Color.argb(alpha, 255, 255, 255)
                canvas.drawText(ellipDate, cursorX, textCenterY, s.dateTextPaint)

                if (ctxText != null) {
                    s.dateTextPaint.textSize = 10.6f * frame.density
                    val secIconSz = if (ctxIcon != GlanceIconKind.NONE) 12.5f * frame.density else 0f
                    val secIconGap = if (ctxIcon != GlanceIconKind.NONE) 5.5f * frame.density else 0f
                    val secPadH = 11f * frame.density
                    val secH = 22f * frame.density
                    val availSecW = (maxRowW - secPadH * 2f - secIconSz - secIconGap).coerceAtLeast(60f * frame.density)
                    val secEllip = TextUtils.ellipsize(ctxText.uppercase(Locale.getDefault()), s.dateTextPaint, availSecW, TextUtils.TruncateAt.END).toString()
                    val secW = s.dateTextPaint.measureText(secEllip) + secPadH * 2f + secIconSz + secIconGap
                    val sMinCx = (secW / 2f) + 20f * frame.density
                    val sMaxCx = (frame.screenW - (secW / 2f) - 20f * frame.density).coerceAtLeast(sMinCx)
                    val sSafeCx = s.badgeBounds.centerX().coerceIn(sMinCx, sMaxCx)
                    val secTop = s.badgeBounds.bottom + 6f * frame.density

                    s.secBadgeBounds.set(sSafeCx - secW / 2f, secTop, sSafeCx + secW / 2f, secTop + secH)
                    drawArchitecturalPlaque(s.secBadgeBounds, 7f * frame.density, borderScale = 0.82f)
                    val innerL = s.secBadgeBounds.left + secPadH
                    if (ctxIcon != GlanceIconKind.NONE) {
                        AtAGlanceRenderer.drawGlanceIcon(
                            canvas, ctxIcon, innerL, s.secBadgeBounds.centerY() - secIconSz / 2f,
                            secIconSz, accentWithAlpha, frame.density
                        )
                    }
                    s.dateTextPaint.color = Color.argb((alpha * 0.92f).roundToInt(), 255, 255, 255)
                    s.dateTextPaint.textAlign = Paint.Align.LEFT
                    val secTextY = s.secBadgeBounds.centerY() - (s.dateTextPaint.descent() + s.dateTextPaint.ascent()) / 2f
                    canvas.drawText(secEllip, innerL + secIconSz + secIconGap, secTextY, s.dateTextPaint)
                    s.badgeBounds.union(s.secBadgeBounds)
                }
            }
        }
    }
}
