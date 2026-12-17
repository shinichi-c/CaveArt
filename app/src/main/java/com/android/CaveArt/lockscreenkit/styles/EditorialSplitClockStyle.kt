package com.android.CaveArt.lockscreenkit.styles

import android.graphics.*
import android.text.TextPaint
import android.text.TextUtils
import com.android.CaveArt.lockscreenkit.*
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class EditorialSplitClockStyle : BaseClockStyle() {

    override val id: String = "editorial_split"
    override val name: String = "Editorial Stack"
    override val subtitle: String = "Bold typographic stack with built-in pill date"

    override fun datePolicy(config: LockscreenConfig): ClockDatePolicy =
        ClockDatePolicy.INTEGRATED_BY_STYLE

    override fun layoutRules(config: LockscreenConfig): ClockLayoutRuleSpec = ClockLayoutRuleSpec(
        respectFingerprintBottomEdge = true,
        reserveNotificationBand = true,
        clampZoomToSafeBounds = true,
        minFreeNotifBandDp = LockscreenLayoutSpec.MIN_FREE_NOTIF_BAND_DP,
        bypassLayoutRules = false
    )

    override fun applyScaleToFitBounds(config: LockscreenConfig, fitRatio: Float): LockscreenConfig =
        config.copy(scale = (config.scale * fitRatio).coerceAtLeast(0.45f))

    private class Scratch {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val datePaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val secPillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val secBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val secTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        val path = Path()
        val tmpPath = Path()
        val bounds = RectF()
        val pillRect = RectF()
        val weatherRect = RectF()
        val secPillRect = RectF()
    }

    private val scratch = ThreadLocal.withInitial { Scratch() }

    override fun describeControls(config: LockscreenConfig): List<ClockControl> = listOf(
        ClockControl.Slider(
            id = "overlap", label = "Row Overlap", icon = ClockIcon.SPACING,
            min = -0.35f, max = 0.25f, defaultValue = -0.14f,
            formatter = { "${(it * 100).toInt()}%" }
        ),
        ClockControl.Choice(
            id = "align", label = "Alignment", icon = ClockIcon.LAYOUT,
            options = listOf(
                ClockControl.ChoiceOption("stagger", "Diagonal"),
                ClockControl.ChoiceOption("left", "Left"),
                ClockControl.ChoiceOption("center", "Center")
            ),
            defaultKey = "stagger"
        ),
        ClockControl.FontPicker(),
        ClockControl.ColorPicker(),
        ClockControl.QuickChips(
            id = "options", label = "Options", icon = ClockIcon.OPTIONS,
            items = listOf(
                QuickChipItem.ToggleChip("outline_hours", "Outline Hours", true),
                QuickChipItem.ToggleChip("depth", "Depth", true, globalBinding = "depth"),
                QuickChipItem.ToggleChip("gravity", "Gravity 3D", false, globalBinding = "gravity"),
                QuickChipItem.ActionChip("at_a_glance", "At a Glance", ClockIcon.DATE)
            )
        )
    )

    override fun measure(ctx: ClockMeasureContext, config: LockscreenConfig): ClockMeasureResult {
        val s = scratch.get()!!
        val p = ctx.notificationProgress.coerceIn(0f, 1f)
        val horizP = ((p - 0.72f) / 0.28f).coerceIn(0f, 1f)
        val styleScale = config.scale
        val collapsedScale = kotlin.math.min(styleScale, 1.0f)
        val effScale = styleScale + (collapsedScale - styleScale) * p
        val shrink = 1f - (0.32f * p)
        val baseDigitPx = 124f * ctx.density * effScale * shrink
        val targetHorizDigitPx = min(baseDigitPx, 70f * ctx.density)
        val digitPx = baseDigitPx + (targetHorizDigitPx - baseDigitPx) * horizP
        val rawOverlap = config.getFloat(id, "overlap", -0.14f)
        val overlap = if (p > 0.02f) max(rawOverlap, -0.14f + 0.14f * p) else rawOverlap
        val align = config.getString(id, "align", "stagger")
        val rowStep = digitPx * (0.86f + overlap) * (1f - horizP)
        val snap = ctx.atGlanceSnapshot
        val glanceStyle = AtAGlanceStyle.fromId(config.atGlanceStyle)
        val hasCtxSignal = config.atGlanceEnabled && snap != null &&
            AtAGlanceRenderer.extractContextSignal(snap).first != null &&
            p < 0.35f
        val isTwoLineMasthead = config.atGlanceEnabled &&
            (glanceStyle == AtAGlanceStyle.MINIMAL || glanceStyle == AtAGlanceStyle.TWO_LINE) &&
            (hasCtxSignal || (glanceStyle == AtAGlanceStyle.TWO_LINE && config.atGlanceWeather && snap?.weather != null))
        val extraGlanceH = when {
            isTwoLineMasthead && p < 0.35f -> 26f * ctx.density * shrink
            hasCtxSignal -> 28f * ctx.density * shrink
            else -> 0f
        }
        val datePillTotalH = (44f * ctx.density * shrink * (1f - 0.12f * horizP)) + extraGlanceH

        val parts = ctx.timeString.split(":")
        val hText = parts.getOrElse(0) { "09" }
        val mText = parts.getOrElse(1) { "41" }
        s.paint.typeface = ctx.typeface
        s.paint.textSize = digitPx
        val capHeight = -s.paint.fontMetrics.ascent * 0.85f
        val hW = s.paint.measureText(hText)
        val mW = s.paint.measureText(mText)
        val cW = s.paint.measureText(":")
        val staggerShift = if (align == "stagger") digitPx * 0.34f * (1f - horizP) else 0f
        val strokePad = if (config.getBool(id, "outline_hours", true)) 3.5f * ctx.density else 0f

        val baseDateStr = (snap?.dateText ?: ctx.dateString).uppercase(Locale.getDefault())
        val weather = if (config.atGlanceEnabled && config.atGlanceWeather) snap?.weather else null
        val tempStr = weather?.let { AtAGlanceRenderer.formatTemp(it.tempC, config.atGlanceFahrenheit).uppercase(Locale.getDefault()) }
        s.datePaint.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        s.datePaint.textSize = 13f * ctx.density * shrink
        val pillText = if (tempStr != null) "$tempStr  •  $baseDateStr" else baseDateStr
        val pillEstW = min(
            ctx.screenW - 36f * ctx.density,
            s.datePaint.measureText(pillText) + (if (weather != null) 22f * ctx.density * shrink else 0f) + 28f * ctx.density * shrink
        )
        val stackedW = max(hW, mW) + staggerShift + (8f * ctx.density) + strokePad
        val horizW = hW + cW * 1.30f + mW + (8f * ctx.density) + strokePad
        val clockRowW = stackedW + (horizW - stackedW) * horizP
        val measuredW = maxOf(clockRowW, pillEstW)

        val w = max(digitPx * 1.6f, measuredW)
        val h = capHeight + rowStep + datePillTotalH + strokePad

        val collapsedDigitPx = min(124f * ctx.density * collapsedScale * 0.68f, 70f * ctx.density)
        s.paint.textSize = collapsedDigitPx
        val collapsedCap = -s.paint.fontMetrics.ascent * 0.85f
        val collapsedH = collapsedCap + (38f * ctx.density) + strokePad

        return ClockMeasureResult(
            contentWidthPx = w,
            contentHeightPx = h,
            topPadPx = 16f * ctx.density,
            bottomPadPx = 24f * ctx.density,
            notificationCollapsedHeightPx = max(84f * ctx.density, collapsedH)
        )
    }

    override fun render(canvas: Canvas, frame: ClockFrameContext, config: LockscreenConfig): ClockRenderResult {
        val s = scratch.get()!!
        val p = frame.notificationProgress.coerceIn(0f, 1f)
        val horizP = ((p - 0.72f) / 0.28f).coerceIn(0f, 1f)
        val styleScale = config.scale
        val collapsedScale = kotlin.math.min(styleScale, 1.0f)
        val effScale = styleScale + (collapsedScale - styleScale) * p
        val shrink = 1f - (0.32f * p)
        val baseDigitPx = 124f * frame.density * effScale * shrink
        val targetHorizDigitPx = min(baseDigitPx, 70f * frame.density)
        val digitPx = baseDigitPx + (targetHorizDigitPx - baseDigitPx) * horizP
        val rawOverlap = config.getFloat(id, "overlap", -0.14f)
        val overlap = if (p > 0.02f) max(rawOverlap, -0.14f + 0.14f * p) else rawOverlap
        val align = config.getString(id, "align", "stagger")
        val outlineHours = config.getBool(id, "outline_hours", true)

        val parts = frame.timeString.split(":")
        val hText = parts.getOrElse(0) { "09" }
        val mText = parts.getOrElse(1) { "41" }

        s.paint.typeface = frame.typeface
        s.paint.textSize = digitPx

        val hW = s.paint.measureText(hText)
        val mW = s.paint.measureText(mText)
        val cW = s.paint.measureText(":")
        val staggerShift = if (align == "stagger") digitPx * 0.34f else 0f
        val maxRowW = max(hW, mW) + staggerShift

        val stackedLeftX = when (align) {
            "left" -> frame.clockCenterX - (maxRowW / 2f)
            "stagger" -> frame.clockCenterX - (maxRowW / 2f)
            else -> frame.clockCenterX - (hW / 2f)
        }
        val stackedMinX = when (align) {
            "left" -> stackedLeftX
            "stagger" -> frame.clockCenterX + (maxRowW / 2f) - mW
            else -> frame.clockCenterX - (mW / 2f)
        }

        val colonPad = cW * 0.14f
        val totalHorizW = hW + cW + colonPad * 2f + mW
        val horizStartX = frame.clockCenterX - (totalHorizW / 2f)
        val horizColonX = horizStartX + hW + colonPad
        val horizMinX = horizColonX + cW + colonPad

        val leftX = stackedLeftX + (horizStartX - stackedLeftX) * horizP
        val minX = stackedMinX + (horizMinX - stackedMinX) * horizP

        val fm = s.paint.fontMetrics
        val capHeight = -fm.ascent * 0.85f
        val hourBaseline = frame.clockTopY + capHeight
        val stackedMinBaseline = hourBaseline + (digitPx * (0.86f + overlap))
        val minBaseline = stackedMinBaseline + (hourBaseline - stackedMinBaseline) * horizP

        s.path.rewind()
        s.tmpPath.rewind()
        s.paint.getTextPath(hText, 0, hText.length, leftX, hourBaseline, s.tmpPath)
        s.path.addPath(s.tmpPath)

        if (outlineHours) {
            s.paint.style = Paint.Style.STROKE
            s.paint.strokeWidth = 3.5f * frame.density
            s.paint.color = Color.WHITE
            canvas.drawText(hText, leftX, hourBaseline, s.paint)
        } else {
            s.paint.style = Paint.Style.FILL
            s.paint.color = Color.WHITE
            canvas.drawText(hText, leftX, hourBaseline, s.paint)
        }

        if (horizP > 0.20f) {
            val cAlpha = (((horizP - 0.20f) / 0.80f) * 255f).roundToInt().coerceIn(0, 255)
            val colonY = hourBaseline - (capHeight * 0.08f)
            s.paint.style = Paint.Style.FILL
            s.paint.color = Color.argb(cAlpha, 255, 255, 255)
            canvas.drawText(":", horizColonX, colonY, s.paint)
        }

        s.paint.style = Paint.Style.FILL
        s.paint.color = config.color
        s.tmpPath.rewind()
        s.paint.getTextPath(mText, 0, mText.length, minX, minBaseline, s.tmpPath)
        s.path.addPath(s.tmpPath)
        canvas.drawText(mText, minX, minBaseline, s.paint)

        val snap = frame.atGlanceSnapshot
        val baseDate = (snap?.dateText ?: frame.dateString).uppercase(Locale.getDefault())
        val glanceStyle = AtAGlanceStyle.fromId(config.atGlanceStyle)
        val weather = if (config.atGlanceEnabled && config.atGlanceWeather) snap?.weather else null
        val tempStr = weather?.let { AtAGlanceRenderer.formatTemp(it.tempC, config.atGlanceFahrenheit).uppercase(Locale.getDefault()) }
        val weatherIcon = weather?.let { AtAGlanceDataCollector.weatherIconForCode(it.weatherCode, it.isDay) } ?: GlanceIconKind.NONE
        val (ctxText, ctxIcon) = if (config.atGlanceEnabled && snap != null) {
            AtAGlanceRenderer.extractContextSignal(snap)
        } else (null to GlanceIconKind.NONE)

        s.datePaint.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        s.datePaint.textSize = 13f * frame.density * shrink
        s.datePaint.clearShadowLayer()
        val pillPadH = 14f * frame.density * shrink
        val pillH = 28f * frame.density * shrink
        val pillTop = max(hourBaseline, minBaseline) + (16f * frame.density * shrink * (1f - 0.22f * horizP))
        val maxGlanceRowW = (frame.screenW - 36f * frame.density).coerceAtLeast(120f * frame.density)

        s.pillPaint.color = Color.argb(
            215,
            Color.red(config.color),
            Color.green(config.color),
            Color.blue(config.color)
        )
        val lum = (0.299 * Color.red(config.color) + 0.587 * Color.green(config.color) + 0.114 * Color.blue(config.color)) / 255.0
        val contrastInk = if (lum > 0.55) Color.BLACK else Color.WHITE

        s.weatherRect.setEmpty()
        s.secPillRect.setEmpty()

        val anchorLeftX = minX.coerceIn(18f * frame.density, (frame.screenW - 140f * frame.density).coerceAtLeast(18f * frame.density))
        fun resolveAlignedStart(rowW: Float): Float {
            return if (align == "left" && horizP < 0.35f) {
                anchorLeftX.coerceAtMost((frame.screenW - 18f * frame.density - rowW).coerceAtLeast(18f * frame.density))
            } else {
                val minCx = (rowW / 2f) + 18f * frame.density
                val maxCx = (frame.screenW - (rowW / 2f) - 18f * frame.density).coerceAtLeast(minCx)
                frame.clockCenterX.coerceIn(minCx, maxCx) - (rowW / 2f)
            }
        }

        val useMasthead = config.atGlanceEnabled &&
            (glanceStyle == AtAGlanceStyle.MINIMAL || glanceStyle == AtAGlanceStyle.TWO_LINE)

        if (useMasthead) {
            val barW = 3.2f * frame.density * shrink
            val barGap = 9f * frame.density * shrink
            val wTagPadH = 8.5f * frame.density * shrink
            val wIconSz = if (weatherIcon != GlanceIconKind.NONE) 13.5f * frame.density * shrink else 0f
            val wIconGap = if (weatherIcon != GlanceIconKind.NONE) 4.5f * frame.density * shrink else 0f
            val wTagW = if (tempStr != null) {
                s.datePaint.measureText(tempStr) + wIconSz + wIconGap + wTagPadH * 2f
            } else 0f
            val wTagGap = if (wTagW > 0f) 9f * frame.density * shrink else 0f

            val availDateW = (maxGlanceRowW - barW - barGap - wTagW - wTagGap).coerceAtLeast(60f * frame.density)
            val ellipDate = TextUtils.ellipsize(baseDate, s.datePaint, availDateW, TextUtils.TruncateAt.END).toString()
            val dateW = s.datePaint.measureText(ellipDate)
            val rowW = barW + barGap + dateW + wTagGap + wTagW
            val startX = resolveAlignedStart(rowW)

            s.pillRect.set(startX, pillTop, startX + rowW, pillTop + pillH)
            s.secPillPaint.color = Color.argb(245, Color.red(config.color), Color.green(config.color), Color.blue(config.color))
            canvas.drawRoundRect(
                startX, pillTop + 4f * frame.density * shrink,
                startX + barW, pillTop + pillH - 4f * frame.density * shrink,
                barW / 2f, barW / 2f, s.secPillPaint
            )

            s.datePaint.color = Color.WHITE
            s.datePaint.textAlign = Paint.Align.LEFT
            s.datePaint.setShadowLayer(5f * frame.density, 0f, 1.5f * frame.density, Color.argb(120, 0, 0, 0))
            val textY = s.pillRect.centerY() - (s.datePaint.descent() + s.datePaint.ascent()) / 2f
            canvas.drawText(ellipDate, startX + barW + barGap, textY, s.datePaint)
            s.datePaint.clearShadowLayer()

            if (tempStr != null && wTagW > 0f) {
                val wLeft = startX + barW + barGap + dateW + wTagGap
                val wH = 22f * frame.density * shrink
                val wTop = s.pillRect.centerY() - wH / 2f
                s.weatherRect.set(wLeft, wTop, wLeft + wTagW, wTop + wH)
                canvas.drawRoundRect(s.weatherRect, 6f * frame.density * shrink, 6f * frame.density * shrink, s.pillPaint)
                val innerL = wLeft + wTagPadH
                if (weatherIcon != GlanceIconKind.NONE) {
                    AtAGlanceRenderer.drawGlanceIcon(
                        canvas, weatherIcon, innerL, s.weatherRect.centerY() - wIconSz / 2f,
                        wIconSz, contrastInk, frame.density * shrink
                    )
                }
                s.datePaint.color = contrastInk
                canvas.drawText(tempStr, innerL + wIconSz + wIconGap, textY, s.datePaint)
            }

            val kickerRaw = when {
                ctxText != null -> ctxText
                glanceStyle == AtAGlanceStyle.TWO_LINE && weather != null -> weather.summary
                else -> null
            }
            val kickerIcon = when {
                ctxText != null -> ctxIcon
                glanceStyle == AtAGlanceStyle.TWO_LINE && weather != null -> weatherIcon
                else -> GlanceIconKind.NONE
            }
            if (kickerRaw != null && frame.notificationProgress < 0.35f) {
                val fade = ((1f - frame.notificationProgress / 0.35f) * 255f).roundToInt().coerceIn(0, 255)
                if (fade > 5) {
                    s.secTextPaint.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    s.secTextPaint.textSize = 11.4f * frame.density * shrink
                    val kIconSz = if (kickerIcon != GlanceIconKind.NONE) 12.5f * frame.density * shrink else 0f
                    val kIconGap = if (kickerIcon != GlanceIconKind.NONE) 5.5f * frame.density * shrink else 0f
                    val availKW = (maxGlanceRowW - barW - barGap - kIconSz - kIconGap).coerceAtLeast(60f * frame.density)
                    val ellipK = TextUtils.ellipsize(kickerRaw.uppercase(Locale.getDefault()), s.secTextPaint, availKW, TextUtils.TruncateAt.END).toString()
                    val kW = barW + barGap + kIconSz + kIconGap + s.secTextPaint.measureText(ellipK)
                    val kStartX = resolveAlignedStart(kW)
                    val kTop = s.pillRect.bottom + 3f * frame.density * shrink
                    val kH = 18f * frame.density * shrink
                    s.secPillRect.set(kStartX, kTop, kStartX + kW, kTop + kH)

                    val accentFade = Color.argb(fade, Color.red(config.color), Color.green(config.color), Color.blue(config.color))
                    s.secPillPaint.color = Color.argb((fade * 0.72f).roundToInt(), Color.red(config.color), Color.green(config.color), Color.blue(config.color))
                    canvas.drawRoundRect(
                        kStartX, kTop + 3f * frame.density * shrink,
                        kStartX + barW, kTop + kH - 3f * frame.density * shrink,
                        barW / 2f, barW / 2f, s.secPillPaint
                    )
                    val kInnerL = kStartX + barW + barGap
                    if (kickerIcon != GlanceIconKind.NONE) {
                        AtAGlanceRenderer.drawGlanceIcon(
                            canvas, kickerIcon, kInnerL, s.secPillRect.centerY() - kIconSz / 2f,
                            kIconSz, accentFade, frame.density * shrink
                        )
                    }
                    s.secTextPaint.color = Color.argb((fade * 0.92f).roundToInt(), 255, 255, 255)
                    s.secTextPaint.setShadowLayer(4f * frame.density, 0f, 1f * frame.density, Color.argb((fade * 0.45f).roundToInt(), 0, 0, 0))
                    val ky = s.secPillRect.centerY() - (s.secTextPaint.descent() + s.secTextPaint.ascent()) / 2f
                    canvas.drawText(ellipK, kInnerL + kIconSz + kIconGap, ky, s.secTextPaint)
                    s.secTextPaint.clearShadowLayer()
                }
            }
        } else {
            if (config.atGlanceEnabled && glanceStyle == AtAGlanceStyle.SPLIT_PILLS && tempStr != null) {
                val pillGap = 7f * frame.density * shrink
                val wIconSz = if (weatherIcon != GlanceIconKind.NONE) 14.5f * frame.density * shrink else 0f
                val wIconGap = if (weatherIcon != GlanceIconKind.NONE) 5f * frame.density * shrink else 0f
                val wPillW = s.datePaint.measureText(tempStr) + wIconSz + wIconGap + pillPadH * 1.7f
                val maxDateW = (maxGlanceRowW - wPillW - pillGap - pillPadH * 2f).coerceAtLeast(60f * frame.density)
                val ellipDate = TextUtils.ellipsize(baseDate, s.datePaint, maxDateW, TextUtils.TruncateAt.END).toString()
                val dPillW = s.datePaint.measureText(ellipDate) + pillPadH * 2f
                val rowW = dPillW + pillGap + wPillW
                val startX = resolveAlignedStart(rowW)

                s.pillRect.set(startX, pillTop, startX + dPillW, pillTop + pillH)
                canvas.drawRoundRect(s.pillRect, pillH / 2f, pillH / 2f, s.pillPaint)
                s.datePaint.color = contrastInk
                s.datePaint.textAlign = Paint.Align.CENTER
                val textY = s.pillRect.centerY() - (s.datePaint.descent() + s.datePaint.ascent()) / 2f
                canvas.drawText(ellipDate, s.pillRect.centerX(), textY, s.datePaint)

                val wLeft = startX + dPillW + pillGap
                s.weatherRect.set(wLeft, pillTop, wLeft + wPillW, pillTop + pillH)
                s.secPillPaint.color = Color.argb(150, 14, 16, 22)
                s.secBorderPaint.strokeWidth = 1.25f * frame.density
                s.secBorderPaint.color = Color.argb(210, Color.red(config.color), Color.green(config.color), Color.blue(config.color))
                canvas.drawRoundRect(s.weatherRect, pillH / 2f, pillH / 2f, s.secPillPaint)
                canvas.drawRoundRect(s.weatherRect, pillH / 2f, pillH / 2f, s.secBorderPaint)
                val wInnerLeft = wLeft + pillPadH * 0.85f
                if (weatherIcon != GlanceIconKind.NONE) {
                    AtAGlanceRenderer.drawGlanceIcon(
                        canvas, weatherIcon, wInnerLeft, s.weatherRect.centerY() - wIconSz / 2f,
                        wIconSz, Color.WHITE, frame.density * shrink
                    )
                }
                s.datePaint.color = Color.WHITE
                s.datePaint.textAlign = Paint.Align.LEFT
                canvas.drawText(tempStr, wInnerLeft + wIconSz + wIconGap, textY, s.datePaint)
            } else {
                val rawLabel = if (tempStr != null) "$tempStr  •  $baseDate" else baseDate
                val wIconSz = if (weatherIcon != GlanceIconKind.NONE) 14.5f * frame.density * shrink else 0f
                val wIconGap = if (weatherIcon != GlanceIconKind.NONE) 6f * frame.density * shrink else 0f
                val availTextW = (maxGlanceRowW - pillPadH * 2f - wIconSz - wIconGap).coerceAtLeast(60f * frame.density)
                val label = TextUtils.ellipsize(rawLabel, s.datePaint, availTextW, TextUtils.TruncateAt.END).toString()
                val labelW = s.datePaint.measureText(label)
                val pillW = labelW + pillPadH * 2f + wIconSz + wIconGap
                val startX = resolveAlignedStart(pillW)

                s.pillRect.set(startX, pillTop, startX + pillW, pillTop + pillH)
                canvas.drawRoundRect(s.pillRect, pillH / 2f, pillH / 2f, s.pillPaint)

                val contentLeft = s.pillRect.left + pillPadH
                if (weatherIcon != GlanceIconKind.NONE) {
                    AtAGlanceRenderer.drawGlanceIcon(
                        canvas, weatherIcon, contentLeft, s.pillRect.centerY() - wIconSz / 2f,
                        wIconSz, contrastInk, frame.density * shrink
                    )
                }
                s.datePaint.color = contrastInk
                s.datePaint.textAlign = Paint.Align.LEFT
                val textY = s.pillRect.centerY() - (s.datePaint.descent() + s.datePaint.ascent()) / 2f
                canvas.drawText(label, contentLeft + wIconSz + wIconGap, textY, s.datePaint)
            }

            if (ctxText != null && frame.notificationProgress < 0.35f) {
                val fade = ((1f - frame.notificationProgress / 0.35f) * 255f).roundToInt().coerceIn(0, 255)
                if (fade > 5) {
                    s.secTextPaint.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    s.secTextPaint.textSize = 11.2f * frame.density * shrink
                    val secIconSz = if (ctxIcon != GlanceIconKind.NONE) 12.5f * frame.density * shrink else 0f
                    val secIconGap = if (ctxIcon != GlanceIconKind.NONE) 5f * frame.density * shrink else 0f
                    val secPadH = 11f * frame.density * shrink
                    val secPillH = 22f * frame.density * shrink
                    val secAvailW = (maxGlanceRowW - secPadH * 2f - secIconSz - secIconGap).coerceAtLeast(60f * frame.density)
                    val secEllip = TextUtils.ellipsize(ctxText.uppercase(Locale.getDefault()), s.secTextPaint, secAvailW, TextUtils.TruncateAt.END).toString()
                    val secPillW = s.secTextPaint.measureText(secEllip) + secPadH * 2f + secIconSz + secIconGap
                    val secStartX = resolveAlignedStart(secPillW)
                    val secTop = s.pillRect.bottom + 6f * frame.density * shrink

                    s.secPillRect.set(secStartX, secTop, secStartX + secPillW, secTop + secPillH)
                    s.secPillPaint.color = Color.argb((fade * 0.52f).roundToInt(), 14, 16, 22)
                    canvas.drawRoundRect(s.secPillRect, secPillH / 2f, secPillH / 2f, s.secPillPaint)
                    s.secBorderPaint.strokeWidth = 1.15f * frame.density
                    s.secBorderPaint.color = Color.argb(
                        (fade * 0.80f).roundToInt(),
                        Color.red(config.color), Color.green(config.color), Color.blue(config.color)
                    )
                    canvas.drawRoundRect(s.secPillRect, secPillH / 2f, secPillH / 2f, s.secBorderPaint)

                    val innerL = s.secPillRect.left + secPadH
                    if (ctxIcon != GlanceIconKind.NONE) {
                        val iconTint = Color.argb(fade, Color.red(config.color), Color.green(config.color), Color.blue(config.color))
                        AtAGlanceRenderer.drawGlanceIcon(
                            canvas, ctxIcon, innerL, s.secPillRect.centerY() - secIconSz / 2f,
                            secIconSz, iconTint, frame.density * shrink
                        )
                    }
                    s.secTextPaint.color = Color.argb(fade, 255, 255, 255)
                    val secTextY = s.secPillRect.centerY() - (s.secTextPaint.descent() + s.secTextPaint.ascent()) / 2f
                    canvas.drawText(secEllip, innerL + secIconSz + secIconGap, secTextY, s.secTextPaint)
                }
            }
        }

        s.path.computeBounds(s.bounds, true)
        if (outlineHours) {
            val halfStroke = 1.75f * frame.density
            s.bounds.inset(-halfStroke, -halfStroke)
        }
        s.bounds.union(s.pillRect)
        if (!s.weatherRect.isEmpty) s.bounds.union(s.weatherRect)
        if (!s.secPillRect.isEmpty) s.bounds.union(s.secPillRect)

        val glanceHitRect = RectF().apply {
            if (!s.pillRect.isEmpty) set(s.pillRect)
            if (!s.weatherRect.isEmpty) union(s.weatherRect)
            if (!s.secPillRect.isEmpty) union(s.secPillRect)
        }.takeIf { !it.isEmpty }

        return ClockRenderResult(
            boundsOnScreen = RectF(s.bounds),
            occlusionPath = Path(s.path),
            interactiveGlanceBounds = glanceHitRect
        )
    }
}
