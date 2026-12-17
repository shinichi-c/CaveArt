package com.android.CaveArt.lockscreenkit

import android.app.WallpaperColors
import android.content.Context
import android.graphics.*
import android.text.format.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt


object LockscreenLayoutSpec {
    const val DEFAULT_WALLPAPER_ZOOM = 1.10f
    const val SIDE_SAFE_MARGIN_DP = 18f
    const val MIN_SAFE_TOP_FALLBACK_DP = 38f
    const val NOTIF_CLOCK_TOP_DP = 84f
    const val COMPACT_DATE_TOP_DP = 46f
    const val COMPACT_DATE_SIZE_SP = 14.5f
    const val COMPACT_DATE_CLOCK_GAP_DP = 10f
    const val DETACHED_OVERLAP_MARGIN_DP = 16f
    const val MAGNETIC_SNAP_WIDTH_RATIO = 0.025f
    const val UDFPS_HIT_BUFFER_RATIO = 0.15f
    const val UDFPS_CLEARANCE_DP = 16f
    const val MIN_FREE_NOTIF_BAND_DP = 58f
    const val NOTIF_PUSH_MARGIN_DP = 22f
    const val DATE_HIT_PAD_DP = 14f
    const val SYSTEMUI_BOTTOM_SAFE_DP = 120f
    const val EDITOR_BOTTOM_SAFE_DP = 8f
}


object LockscreenControlSpec {
    val OCCLUSION_RANGE = 0.10f..0.85f
    val ZOOM_RANGE = 1.0f..1.35f
    val VIBRANCE_RANGE = -1.0f..1.0f
    val OPACITY_RANGE = 0.10f..1.0f
    val GRAVITY_INTENSITY_RANGE = 0.2f..2.5f

    fun formatPercent(v: Float): String = "${(v * 100).toInt()}%"
    fun formatZoom(v: Float): String = String.format("%.2fx", v)
    fun formatVibrance(v: Float): String {
        val n = (v * 50).toInt()
        return if (n > 0) "+$n" else "$n"
    }
    fun formatGravity(v: Float): String = String.format("%.1fx", v)
}

enum class BackdropStyle(val id: Int, val label: String) {
    OFF(0, "Solid"),
    AMBIENT_GLOW(1, "Ambient Glow"),
    BLUR_BACKGROUND(2, "Blur Background");

    companion object {
        fun fromId(id: Int): BackdropStyle = values().firstOrNull { it.id == id } ?: BLUR_BACKGROUND
    }
}


object BackdropSpec {
    const val AMBIENT_BLUR_DP = 85f
    const val BLUR_BG_DP = 28f

    const val AMBIENT_SCRIM_ALPHA_DARK = 0.68f
    const val AMBIENT_SCRIM_ALPHA_LIGHT = 0.72f

    const val BLUR_BG_SCRIM_ALPHA_DARK = 0.34f
    const val BLUR_BG_SCRIM_ALPHA_LIGHT = 0.38f
    const val BLUR_BG_BOTTOM_SCRIM_DARK = 0.50f
    const val BLUR_BG_BOTTOM_SCRIM_LIGHT = 0.56f

    const val BLUR_BG_SATURATION = 1.15f
    const val BLUR_BG_PREVIEW_SCALE = 1.08f

    const val XPOSED_AMBIENT_WIDTH = 96
    const val XPOSED_AMBIENT_RADIUS = 14
    const val XPOSED_BLUR_WIDTH = 180
    const val XPOSED_BLUR_RADIUS = 10
}

data class LockscreenSceneParams(
    val screenW: Float,
    val screenH: Float,
    val density: Float,
    val wallpaperBitmap: Bitmap?,
    val depthMaskBitmap: Bitmap?,
    val rawDepthBitmap: Bitmap?,
    val collisionMap: FloatArray?,
    val config: LockscreenConfig,
    val isDepthEnabled: Boolean,
    val wallpaperZoom: Float,
    val bgVibrance: Float = 0f,
    val bgOpacity: Float = 1f,
    val subjectOpacity: Float = 1f,
    val showUdfps: Boolean = false,
    val udfpsX: Float = -1f,
    val udfpsY: Float = -1f,
    val udfpsRadius: Float = 0f,
    val atGlanceSnapshot: AtAGlanceSnapshot? = null,
    val showBackground: Boolean = true,
    val showClock: Boolean = true,
    val showSubject: Boolean = true,
    val depthHeatMap: Bitmap? = null,
    val depthHeatMapOpacity: Float = 0f,
    val depthHeatMapBlendMode: PorterDuff.Mode? = null,
    val notificationShelfTop: Float = -1f,
    val showNotificationShelfGuide: Boolean = false,
    val timeMillis: Long = System.currentTimeMillis(),
    val is24Hour: Boolean? = null,
    val customTypeface: Typeface? = null,
    val fallbackWallpaperColors: WallpaperColors? = null,
    val notificationProgress: Float = 0f,
    val previewNotifications: List<LockNotifAppGroup>? = null,
    val previewExpandedGroupId: String? = null,
    val previewCollapsingGroupId: String? = null,
    val previewExpandProgress: Float = 1f,
    val previewPeekGroupId: String? = null,
    val previewClosingPeekGroupId: String? = null,
    val previewPeekProgress: Float = 0f,
    val previewPeekAlpha: Float = 1f,
    val isPreviewMode: Boolean = false,
    val mediaSnapshot: MediaPlaybackSnapshot? = null,
    val mediaExpandProgress: Float = 0f,
    val mediaWavePhase: Float = 0f,
    val mediaArtRotationDeg: Float = 0f,
    val mediaScrubbingPositionMs: Long? = null,
    val showMediaResizeOverlay: Boolean = false,
    val mediaOverrideRect: RectF? = null
)

data class NotifPlacementResult(
    val topY: Float,
    val fitsWithoutOverlap: Boolean
)

data class ResolvedLockscreenLayout(
    val safeTopPx: Float,
    val safeBottomPx: Float,
    val notifMaxBottomPx: Float,
    val shouldCollapseClock: Boolean,
    val clockMeasuredIdle: ClockMeasureResult,
    val clockMeasuredCurrent: ClockMeasureResult,
    val clockCenterX: Float,
    val clockTopY: Float,
    val clockBoundsEst: RectF,
    val hasExternalDate: Boolean,
    val dateSizeSp: Float,
    val dateMeasured: AtAGlanceMeasureResult?,
    val dateCenterX: Float,
    val dateTopY: Float,
    val dateBoundsEst: RectF?,
    val notifHeightPx: Float,
    val notifTopY: Float,
    val notifFitsWithoutOverlap: Boolean,
    val notifIsCollapsingMode: Boolean,
    val maxClockStretchBottomPx: Float,
    val targetCollapseProgress: Float = if (shouldCollapseClock) 1f else 0f,
    val clockSizeProgress: Float = 0f,
    val aodIconTopY: Float = 0f,
    val notifCenterX: Float = 0f,
    val maxNotifClockTopPx: Float = notifMaxBottomPx,
    val minNotifTopBelowCompactPx: Float = safeTopPx,
    val customClockAboveBlock: Boolean = true,
    val effectiveConfig: LockscreenConfig = LockscreenConfig(),
    val mediaRect: RectF = RectF(),
    val effectiveMediaPreset: Int = 1,
    val effectiveNotifStyleOverride: NotificationStyle? = null,
    val effectivePillMode: Boolean = false
)

data class LockscreenSceneDrawResult(
    val clockBoundsOnScreen: RectF,
    val elevatedAboveSubject: Boolean,
    val notificationBoundsOnScreen: RectF = RectF(),
    val notificationHitLayout: NotificationHitLayout = NotificationHitLayout(),
    val mediaBoundsOnScreen: RectF = RectF(),
    val mediaHitLayout: MediaHitLayout = MediaHitLayout()
)

object LockscreenLayoutSolver {

    fun solve(
        context: Context,
        config: LockscreenConfig,
        screenW: Float,
        screenH: Float,
        density: Float,
        statusBarPadPx: Int = 0,
        navBarPadPx: Int = 0,
        timeMillis: Long = System.currentTimeMillis(),
        is24Hour: Boolean? = null,
        typeface: Typeface? = null,
        snapshot: AtAGlanceSnapshot? = null,
        groups: List<LockNotifAppGroup> = emptyList(),
        collapseProgress: Float = 0f,
        peekGroupId: String? = null,
        peekProgress: Float = 0f,
        expandedGroupId: String? = null,
        expandProgress: Float = 1f,
        dismissingGroupId: String? = null,
        dismissCollapseScale: Float = 1f,
        udfpsY: Float = -1f,
        udfpsRadius: Float = 0f,
        collisionMap: FloatArray? = null,
        isEditMode: Boolean = false,
        isAmbient: Boolean = false,
        actualIdleClockBounds: RectF? = null,
        isPreviewMode: Boolean = false,
        mediaSnapshot: MediaPlaybackSnapshot? = null,
        mediaExpandProgress: Float = 0f,
        mediaOverrideRect: RectF? = null
    ): ResolvedLockscreenLayout {
        val safeW = screenW.coerceAtLeast(1f)
        val safeH = screenH.coerceAtLeast(1f)
        val safeD = density.coerceAtLeast(0.5f)
        val hour24 = is24Hour ?: DateFormat.is24HourFormat(context)
        val timeStr = SimpleDateFormat(if (hour24) "HH:mm" else "hh:mm", Locale.getDefault())
            .format(Date(timeMillis)).ifEmpty { "09:41" }
        val dateStr = ClockTypefaceResolver.formatDate(timeMillis, config.dateFormat).ifEmpty { "Wednesday, 14 October" }
        val tf = typeface ?: ClockTypefaceResolver.resolve(context, config.font)
        val clockStyle = ClockEngine.getStyle(config.styleId)
        val rules = clockStyle.layoutRules(config)

        val mediaStyle = LockscreenMediaStyle.fromId(config.lockscreenMediaStyle)
        val hasActiveMedia = mediaStyle != LockscreenMediaStyle.DISABLED && mediaSnapshot?.isActive == true
        val rawNotifStyle = NotificationStyle.fromId(config.notificationStyle)
        val hasActiveNotifsForMedia = (!isEditMode || isPreviewMode) && !isAmbient && groups.isNotEmpty() &&
            ((rawNotifStyle != NotificationStyle.STOCK && rawNotifStyle != NotificationStyle.HIDDEN) || isPreviewMode)

        val safeTopPx = LockscreenSceneRenderer.computeMinSafeTopDp(statusBarPadPx.toFloat(), safeD) * safeD
        val rawSafeBottomPx = if (!rules.bypassLayoutRules && rules.respectFingerprintBottomEdge) {
            LockscreenSceneRenderer.computeSafeBottomPx(safeH, safeD, navBarPadPx, udfpsY, udfpsRadius)
        } else {
            (safeH - navBarPadPx.toFloat()).coerceAtLeast(160f * safeD)
        }
        val baseNotifMaxBottomPx = LockscreenSceneRenderer.computeNotificationsMaxBottomPx(safeH, safeD, udfpsY, udfpsRadius)

        val snap = snapshot ?: AtAGlanceDataCollector.collect(context, config, timeMillis)
        val hasExternalDate = clockStyle.datePolicy(config) == ClockDatePolicy.EXTERNAL_STANDARD && config.atGlanceEnabled
        val idleDateSp = LockscreenSceneRenderer.computeDateSizeSp(config)
        val idleDateM = if (hasExternalDate) AtAGlanceRenderer.measure(config, snap, safeD, idleDateSp, safeW, suppressMedia = hasActiveMedia) else null
        val compactDateM = if (hasExternalDate) {
            AtAGlanceRenderer.measure(config, snap, safeD, LockscreenLayoutSpec.COMPACT_DATE_SIZE_SP, safeW, suppressMedia = hasActiveMedia)
        } else null

        val compactDateTopPre = LockscreenLayoutSpec.COMPACT_DATE_TOP_DP * safeD
        val compactDateHPre = compactDateM?.heightPx ?: 0f
        val compactClockTopPre = if (hasExternalDate && config.dateAttached) {
            max(safeTopPx, compactDateTopPre) + compactDateHPre + LockscreenLayoutSpec.COMPACT_DATE_CLOCK_GAP_DP * safeD
        } else if (hasExternalDate) {
            max(safeTopPx, compactDateTopPre + compactDateHPre + 10f * safeD)
        } else {
            max(safeTopPx, (LockscreenLayoutSpec.COMPACT_DATE_TOP_DP + 6f) * safeD)
        }
        val preCompactMeasure = clockStyle.measure(
            ClockMeasureContext(
                context = context,
                screenW = safeW,
                screenH = safeH,
                density = safeD,
                typeface = tf,
                timeString = timeStr,
                dateString = dateStr,
                notificationProgress = 1f,
                clockTopY = compactClockTopPre,
                safeBottomPx = rawSafeBottomPx,
                collisionMap = null,
                atGlanceSnapshot = snap
            ),
            config
        )
        val compactClockHPre = max(preCompactMeasure.contentHeightPx, preCompactMeasure.notificationCollapsedHeightPx)
        val minCompactHeaderBottomPx = compactClockTopPre + compactClockHPre +
            (if (hasExternalDate && !config.dateAttached) (compactDateHPre + 10f * safeD) else 0f) + 6f * safeD

        val requestedPreset = LockscreenMediaKitRenderer.resolveSizePreset(config)
        val effectiveNotifStyleOverride: NotificationStyle? = null
        val notifStylePre = rawNotifStyle
        val hasVisibleNotifsPre = (!isEditMode || isPreviewMode) && !isAmbient && groups.isNotEmpty() &&
            ((notifStylePre != NotificationStyle.STOCK && notifStylePre != NotificationStyle.HIDDEN) || isPreviewMode)
        val autoPillForBigMedia = hasActiveMedia && requestedPreset == MediaSizePreset.BIG
        val effectivePillMode = NotificationKitRenderer.isPillModeActive(config, hasActiveBigMedia = autoPillForBigMedia)
        val solvedNotifConfig = if (effectivePillMode != config.notificationPillMode) {
            config.copy(notificationPillMode = effectivePillMode)
        } else config
        val isPeekCapablePre = effectivePillMode

        val targetNotifHForMedia = if (hasVisibleNotifsPre) {
            val baseTargetH = NotificationKitRenderer.measureTotalHeightPx(
                groups = groups,
                config = solvedNotifConfig,
                density = safeD,
                expandedGroupId = expandedGroupId,
                expandProgress = if (expandedGroupId != null) 1f else 0f,
                dismissingGroupId = dismissingGroupId,
                dismissCollapseScale = dismissCollapseScale,
                screenW = safeW,
                isPreviewMode = isPreviewMode
            )
            val peekTargetH = if (isPeekCapablePre && peekGroupId != null) {
                groups.firstOrNull { it.groupId == peekGroupId }?.let { grp ->
                    NotificationKitRenderer.measurePeekCardHeightPx(
                        grp, min(safeW - 32f * safeD, 344f * safeD), solvedNotifConfig, safeD
                    ) + 14f * safeD
                } ?: 0f
            } else 0f
            baseTargetH + peekTargetH
        } else 0f

        val (_, medCardH) = LockscreenMediaKitRenderer.measureCardSizePx(MediaSizePreset.MEDIUM, config.lockscreenMediaScale, safeW, safeD)
        val (_, idealBigCardH) = LockscreenMediaKitRenderer.measureCardSizePx(MediaSizePreset.BIG, config.lockscreenMediaScale, safeW, safeD)
        val minBigCardH = LockscreenMediaKitRenderer.measureMinBigCardHeightPx(config.lockscreenMediaScale, safeD)

        val minHeaderAndNotifsBottom = minCompactHeaderBottomPx + 16f * safeD + targetNotifHForMedia + 18f * safeD
        val availForMedia = (baseNotifMaxBottomPx - 12f * safeD - minHeaderAndNotifsBottom).coerceAtLeast(0f)

        val effectivePreset: MediaSizePreset = if (hasActiveMedia && hasVisibleNotifsPre) {
            when (requestedPreset) {
                MediaSizePreset.BIG -> MediaSizePreset.BIG
                MediaSizePreset.MEDIUM -> if (availForMedia >= medCardH) MediaSizePreset.MEDIUM else MediaSizePreset.PILL
                MediaSizePreset.PILL -> MediaSizePreset.PILL
            }
        } else {
            requestedPreset
        }

        val dynamicBigHeightPx: Float? = if (hasActiveMedia && effectivePreset == MediaSizePreset.BIG && hasVisibleNotifsPre) {
            availForMedia.coerceIn(minBigCardH, idealBigCardH)
        } else null

        val minAutoMediaTopPx = if (hasVisibleNotifsPre) {
            val desiredTop = minCompactHeaderBottomPx + 16f * safeD + targetNotifHForMedia + 18f * safeD
            val maxAllowedMediaTop = if (effectivePreset == MediaSizePreset.BIG) {
                (baseNotifMaxBottomPx - 10f * safeD - minBigCardH).coerceAtLeast(safeTopPx + 76f * safeD)
            } else {
                (baseNotifMaxBottomPx - 10f * safeD - medCardH).coerceAtLeast(safeTopPx + 76f * safeD)
            }
            desiredTop.coerceIn(safeTopPx + 76f * safeD, maxAllowedMediaTop)
        } else {
            (minCompactHeaderBottomPx + 14f * safeD).coerceAtLeast(safeTopPx + 76f * safeD)
        }
        val minManualMediaTopPx = max(safeTopPx, LockscreenLayoutSpec.COMPACT_DATE_TOP_DP * safeD)
        val mediaRect = if (hasActiveMedia) {
            val baseRect = LockscreenMediaKitRenderer.computeDefaultMediaCardRect(
                preset = effectivePreset,
                config = config,
                screenW = safeW,
                screenH = safeH,
                density = safeD,
                navBarPadPx = navBarPadPx,
                udfpsY = udfpsY,
                udfpsRadius = udfpsRadius,
                minTopBoundPx = if (hasVisibleNotifsPre) max(minManualMediaTopPx, minAutoMediaTopPx) else if (config.lockscreenMediaY >= 0f) minManualMediaTopPx else minAutoMediaTopPx,
                anchorBottomWhenBig = hasVisibleNotifsPre,
                overrideHeightPx = dynamicBigHeightPx
            )
            val heroP = mediaExpandProgress.coerceIn(0f, 1f)
            if (heroP > 0.01f) {
                val heroRect = LockscreenMediaKitRenderer.computeHeroPosterRect(
                    config = config,
                    screenW = safeW,
                    screenH = safeH,
                    density = safeD,
                    udfpsY = udfpsY,
                    udfpsRadius = udfpsRadius,
                    minTopBoundPx = (minCompactHeaderBottomPx + 16f * safeD).coerceAtLeast(safeTopPx + 88f * safeD)
                )
                RectF(
                    baseRect.left + (heroRect.left - baseRect.left) * heroP,
                    baseRect.top + (heroRect.top - baseRect.top) * heroP,
                    baseRect.right + (heroRect.right - baseRect.right) * heroP,
                    baseRect.bottom + (heroRect.bottom - baseRect.bottom) * heroP
                )
            } else {
                baseRect
            }
        } else RectF()

        val activeMediaObsRect = if (hasActiveMedia && mediaOverrideRect != null && !mediaOverrideRect.isEmpty) {
            mediaOverrideRect
        } else {
            mediaRect
        }
        val mediaIsBelowClock = hasActiveMedia && (activeMediaObsRect.top >= minCompactHeaderBottomPx - 8f * safeD)
        val safeBottomPx = if (mediaIsBelowClock && !rules.bypassLayoutRules) {
            min(rawSafeBottomPx, activeMediaObsRect.top - 14f * safeD).coerceAtLeast(140f * safeD)
        } else {
            rawSafeBottomPx
        }
        val mediaAdjustedNotifBottom = if (hasActiveMedia && activeMediaObsRect.top > safeTopPx + 66f * safeD) {
            min(baseNotifMaxBottomPx, activeMediaObsRect.top - 16f * safeD).coerceAtLeast(110f * safeD)
        } else {
            baseNotifMaxBottomPx
        }
        val hasClearFooter = groups.size > 1 && groups.any { it.isClearable }
        val notifMaxBottomPx = if (hasClearFooter && udfpsRadius <= 0f && !hasActiveMedia) {
            mediaAdjustedNotifBottom + 18f * safeD
        } else {
            mediaAdjustedNotifBottom
        }

        val sideSafePx = LockscreenLayoutSpec.SIDE_SAFE_MARGIN_DP * safeD
        val extraRightPx = if (rules.bypassLayoutRules) 0f else rules.extraRightReserveDp * safeD

        val idleTopRaw = config.clockY * safeD
        val baseMeasureCtx = ClockMeasureContext(
            context = context,
            screenW = safeW,
            screenH = safeH,
            density = safeD,
            typeface = tf,
            timeString = timeStr,
            dateString = dateStr,
            notificationProgress = 0f,
            clockTopY = idleTopRaw,
            safeBottomPx = rawSafeBottomPx,
            collisionMap = collisionMap,
            atGlanceSnapshot = snap
        )
        val fittedIdleConfig = config
        val mCtxIdle = baseMeasureCtx
        val clockMIdle = clockStyle.measure(mCtxIdle, fittedIdleConfig)
        val halfClockW = clockMIdle.contentWidthPx / 2f
        val minClockX = if (rules.bypassLayoutRules) -safeW / 2f else (-safeW / 2f + halfClockW + sideSafePx).coerceAtMost(0f)
        val maxClockX = if (rules.bypassLayoutRules) safeW / 2f else (safeW / 2f - halfClockW - sideSafePx - extraRightPx).coerceAtLeast(minClockX)
        val idleClockOffsetX = (config.clockX * safeD).coerceIn(minClockX, maxClockX)
        val idleClockCenterX = (safeW / 2f) + idleClockOffsetX

        val idleDateH = idleDateM?.heightPx ?: 0f
        val attachedGapPx = if (hasExternalDate) LockscreenSceneRenderer.computeAttachedDateGapDp(config, idleDateSp) * safeD else 0f
        val minIdleClockTop = if (!rules.bypassLayoutRules && hasExternalDate && config.dateAttached) {
            safeTopPx + idleDateH + attachedGapPx
        } else {
            safeTopPx
        }
        val maxIdleClockTop = if (rules.bypassLayoutRules) {
            (safeH - clockMIdle.contentHeightPx * 0.4f).coerceAtLeast(minIdleClockTop)
        } else {
            (safeBottomPx - clockMIdle.contentHeightPx).coerceAtLeast(minIdleClockTop)
        }
        val idleClockTopY = idleTopRaw.coerceIn(minIdleClockTop, maxIdleClockTop)

        val fallbackIdleClockRect = RectF(
            idleClockCenterX - halfClockW,
            idleClockTopY,
            idleClockCenterX + halfClockW,
            idleClockTopY + clockMIdle.contentHeightPx
        )
        val idleClockRect = if (actualIdleClockBounds != null && !actualIdleClockBounds.isEmpty) {
            RectF(
                min(actualIdleClockBounds.left, fallbackIdleClockRect.left),
                min(actualIdleClockBounds.top, fallbackIdleClockRect.top),
                max(actualIdleClockBounds.right, fallbackIdleClockRect.right),
                max(actualIdleClockBounds.bottom, fallbackIdleClockRect.bottom)
            )
        } else {
            fallbackIdleClockRect
        }

        var idleDateCenterX = safeW / 2f
        var idleDateTopY = safeTopPx
        val idleDateRect: RectF? = if (hasExternalDate && idleDateM != null) {
            val halfDateW = idleDateM.widthPx / 2f
            val minDateX = (-safeW / 2f + halfDateW + sideSafePx).coerceAtMost(0f)
            val maxDateX = (safeW / 2f - halfDateW - sideSafePx).coerceAtLeast(0f)
            if (config.dateAttached) {
                idleDateCenterX = (safeW / 2f) + idleClockOffsetX.coerceIn(minDateX, maxDateX)
                idleDateTopY = (idleClockTopY - idleDateH - attachedGapPx).coerceAtLeast(safeTopPx)
            } else {
                idleDateCenterX = (safeW / 2f) + (config.dateX * safeD).coerceIn(minDateX, maxDateX)
                val maxDateTop = (safeBottomPx - idleDateH).coerceAtLeast(safeTopPx)
                val rawDateTop = (config.dateY * safeD).coerceIn(safeTopPx, maxDateTop)
                val resolvedYDp = LockscreenSceneRenderer.resolveDetachedOverlapTargetYDp(
                    dateLeftDp = (idleDateCenterX - halfDateW) / safeD,
                    dateTopDp = rawDateTop / safeD,
                    dateWidthDp = idleDateM.widthPx / safeD,
                    dateHeightDp = idleDateH / safeD,
                    clockLeftDp = idleClockRect.left / safeD,
                    clockTopDp = idleClockRect.top / safeD,
                    clockWidthDp = idleClockRect.width() / safeD,
                    clockHeightDp = idleClockRect.height() / safeD,
                    minSafeTopDp = safeTopPx / safeD,
                    maxSafeDateYDp = maxDateTop / safeD
                )
                idleDateTopY = if (resolvedYDp != null) resolvedYDp * safeD else rawDateTop
            }
            RectF(idleDateCenterX - halfDateW, idleDateTopY, idleDateCenterX + halfDateW, idleDateTopY + idleDateH)
        } else null

        val isDetachedBelow = hasExternalDate && !config.dateAttached && idleDateTopY >= (idleClockRect.bottom - 4f * safeD)
        val detachedGapPx = 12f * safeD

        val notifStyle = effectiveNotifStyleOverride ?: NotificationStyle.fromId(config.notificationStyle)
        val effectiveNotifConfig = if (effectiveNotifStyleOverride != null) {
            solvedNotifConfig.copy(notificationStyle = effectiveNotifStyleOverride.id)
        } else solvedNotifConfig
        val hasVisibleNotifs = (!isEditMode || isPreviewMode) && !isAmbient && groups.isNotEmpty() &&
            ((notifStyle != NotificationStyle.STOCK && notifStyle != NotificationStyle.HIDDEN) || isPreviewMode)

        val isStackCardStyle = !isPeekCapablePre && (notifStyle == NotificationStyle.GROUPED_CARDS ||
            notifStyle == NotificationStyle.CAPSULE_PILLS ||
            notifStyle == NotificationStyle.FLUID_STEPPED ||
            notifStyle == NotificationStyle.STOCK)

        val baseNotifH = if (hasVisibleNotifs) {
            NotificationKitRenderer.measureTotalHeightPx(
                groups = groups,
                config = effectiveNotifConfig,
                density = safeD,
                expandedGroupId = expandedGroupId,
                expandProgress = expandProgress,
                dismissingGroupId = dismissingGroupId,
                dismissCollapseScale = dismissCollapseScale,
                screenW = safeW,
                isPreviewMode = isPreviewMode
            )
        } else 0f

        val marginPx = LockscreenLayoutSpec.NOTIF_PUSH_MARGIN_DP * safeD
        val compactDateTopY = LockscreenLayoutSpec.COMPACT_DATE_TOP_DP * safeD
        val compactDateH = compactDateM?.heightPx ?: 0f
        val autoCompactClockTopY = if (isDetachedBelow || !hasExternalDate) {
            max(safeTopPx, (LockscreenLayoutSpec.COMPACT_DATE_TOP_DP + 6f) * safeD)
        } else {
            LockscreenSceneRenderer.computeCompactClockTopPx(hasExternalDate, compactDateH, safeD)
        }

        val clockMVertMin = clockStyle.measure(
            mCtxIdle.copy(notificationProgress = 0.72f, clockTopY = autoCompactClockTopY, collisionMap = null),
            config
        )
        val vertMinClockH = clockMVertMin.contentHeightPx

        val clockMCompact = clockStyle.measure(
            mCtxIdle.copy(notificationProgress = 1f, clockTopY = autoCompactClockTopY, collisionMap = null),
            config
        )
        val compactClockH = max(clockMCompact.contentHeightPx, clockMCompact.notificationCollapsedHeightPx)
        val compactHalfW = clockMCompact.contentWidthPx / 2f

        val isPeekCapableStyle = NotificationKitRenderer.isPillModeActive(effectiveNotifConfig)
        val targetOpenPeekH = if (hasVisibleNotifs && isPeekCapableStyle && peekGroupId != null) {
            groups.firstOrNull { it.groupId == peekGroupId }?.let { grp ->
                NotificationKitRenderer.measurePeekCardHeightPx(
                    grp, min(safeW - 32f * safeD, 344f * safeD), effectiveNotifConfig, safeD
                ) + 14f * safeD
            } ?: 0f
        } else 0f
        val animatedOpenPeekH = targetOpenPeekH * peekProgress.coerceIn(0f, 1f)
        val minAllowedNotifTop = max(safeTopPx, LockscreenLayoutSpec.COMPACT_DATE_TOP_DP * safeD)

        var customNotifPillTop = 0f
        var customNotifBlockTop = 0f
        var customNotifBlockBottom = 0f
        var customPeekAbove = false
        if (hasVisibleNotifs && config.notificationY >= 0f) {
            val maxPillTop = (notifMaxBottomPx - baseNotifH).coerceAtLeast(minAllowedNotifTop)
            customNotifPillTop = (config.notificationY * safeD).coerceIn(minAllowedNotifTop, maxPillTop)
            if (isPeekCapableStyle && targetOpenPeekH > 0f) {
                if (customNotifPillTop + baseNotifH + targetOpenPeekH <= notifMaxBottomPx + 0.5f) {
                    customNotifBlockTop = customNotifPillTop
                    customNotifBlockBottom = customNotifPillTop + baseNotifH + targetOpenPeekH
                    customPeekAbove = false
                } else {
                    customNotifBlockTop = (customNotifPillTop - targetOpenPeekH).coerceAtLeast(minAllowedNotifTop)
                    customNotifBlockBottom = customNotifPillTop + baseNotifH
                    customPeekAbove = true
                }
            } else {
                customNotifBlockTop = customNotifPillTop
                customNotifBlockBottom = (customNotifPillTop + baseNotifH).coerceAtMost(notifMaxBottomPx)
            }
        }

        val minCompactClockTop = when {
            hasExternalDate && config.dateAttached -> max(safeTopPx, compactDateTopY) + compactDateH + LockscreenLayoutSpec.COMPACT_DATE_CLOCK_GAP_DP * safeD
            hasExternalDate && !config.dateAttached && !isDetachedBelow -> max(safeTopPx, compactDateTopY + compactDateH + 10f * safeD)
            else -> max(safeTopPx, LockscreenLayoutSpec.COMPACT_DATE_TOP_DP * safeD)
        }
        val compactBodyH = if (isDetachedBelow) (compactClockH + detachedGapPx + compactDateH) else compactClockH
        val totalNotifBlockTargetH = baseNotifH + targetOpenPeekH
        val customClockAboveBlock = hasVisibleNotifs && config.notificationY >= 0f &&
            (customNotifBlockTop - marginPx - minCompactClockTop) >= (compactBodyH - 4f * safeD)

        val reserveBelowCompact = if (hasVisibleNotifs) {
            if (config.notificationY >= 0f) {
                if (customClockAboveBlock) {
                    val customReserve = (notifMaxBottomPx - customNotifBlockTop + marginPx).coerceAtLeast(0f)
                    val styleMinReserve = if (notifStyle.collapsesClockWhenNotifsPresent || hasActiveMedia) {
                        baseNotifH + 12f * safeD + if (isDetachedBelow) (compactDateH + detachedGapPx) else 0f
                    } else 0f
                    max(styleMinReserve, customReserve)
                } else 0f
            } else if (notifStyle.collapsesClockWhenNotifsPresent || targetOpenPeekH > 0f || hasActiveMedia) {
                totalNotifBlockTargetH + 12f * safeD + if (isDetachedBelow) (compactDateH + detachedGapPx) else 0f
            } else 0f
        } else 0f

        val maxCompactClockTop = (notifMaxBottomPx - reserveBelowCompact - compactClockH).coerceAtLeast(minCompactClockTop)
        val hasCustomNotifClock = notifStyle.collapsesClockWhenNotifsPresent &&
            (config.notifClockY >= 0f || abs(config.notifClockX) > 0.01f)
        val targetCompactClockTopY = if (isPeekCapableStyle && !hasActiveMedia && targetOpenPeekH <= 0f) {
            if (hasVisibleNotifs && config.notificationY >= 0f && !customClockAboveBlock) {
                (customNotifBlockBottom + marginPx).coerceIn(minCompactClockTop, (safeBottomPx - compactClockH).coerceAtLeast(minCompactClockTop))
            } else {
                idleClockTopY.coerceIn(minCompactClockTop, maxCompactClockTop)
            }
        } else if (config.notifClockY >= 0f) {
            (config.notifClockY * safeD).coerceIn(minCompactClockTop, maxCompactClockTop)
        } else {
            autoCompactClockTopY.coerceIn(minCompactClockTop, maxCompactClockTop)
        }

        val minCompactX = (-safeW / 2f + compactHalfW + sideSafePx).coerceAtMost(0f)
        val maxCompactX = (safeW / 2f - compactHalfW - sideSafePx - extraRightPx).coerceAtLeast(minCompactX)
        val targetCompactOffsetX = if (!isPeekCapableStyle && hasCustomNotifClock) {
            (config.notifClockX * safeD).coerceIn(minCompactX, maxCompactX)
        } else {
            idleClockOffsetX.coerceIn(minCompactX, maxCompactX)
        }
        val targetCompactClockCenterX = (safeW / 2f) + targetCompactOffsetX

        val compactClockBottomY = targetCompactClockTopY + compactClockH
        val compactHeaderBottom = if (isDetachedBelow) {
            compactClockBottomY + detachedGapPx + compactDateH
        } else {
            max(compactClockBottomY, if (hasExternalDate) compactDateTopY + compactDateH else 0f)
        }
        val idleHeaderBottom = max(idleClockRect.bottom, idleDateRect?.bottom ?: 0f)

        val minClockTopWhenLifted = when {
            hasExternalDate && config.dateAttached -> max(safeTopPx, compactDateTopY) + idleDateH + attachedGapPx
            hasExternalDate && !config.dateAttached && !isDetachedBelow -> max(safeTopPx, compactDateTopY + idleDateH + 10f * safeD)
            else -> max(safeTopPx, LockscreenLayoutSpec.COMPACT_DATE_TOP_DP * safeD)
        }
        val unusedTopSpace = (idleClockTopY - minClockTopWhenLifted).coerceAtLeast(0f)
        val shrinkRange = ((idleHeaderBottom - unusedTopSpace) - compactHeaderBottom).coerceAtLeast(0f)
        val totalRecoverable = (unusedTopSpace + shrinkRange).coerceAtLeast(1f)
        val liftSplit = if (!isPeekCapableStyle && unusedTopSpace > 2f * safeD) {
            (unusedTopSpace / totalRecoverable).coerceIn(0f, 0.85f)
        } else 0f

        val stretchEvalRect: RectF = if (clockStyle.needsCollisionMap(config)) {
            val unstretchedM = clockStyle.measure(mCtxIdle.copy(collisionMap = null), config)
            RectF(
                idleClockCenterX - unstretchedM.contentWidthPx / 2f,
                idleClockTopY,
                idleClockCenterX + unstretchedM.contentWidthPx / 2f,
                idleClockTopY + unstretchedM.contentHeightPx
            )
        } else {
            idleClockRect
        }
        val unstretchedHeaderBottom = max(stretchEvalRect.bottom, idleDateRect?.bottom ?: 0f)
        val evalHeaderBottom = if (isPeekCapableStyle && clockStyle.needsCollisionMap(config)) {
            unstretchedHeaderBottom
        } else {
            idleHeaderBottom
        }

        val idleBodyH = (evalHeaderBottom - idleClockTopY).coerceAtLeast(compactClockH)
        val vertMinBodyH = if (isDetachedBelow) (vertMinClockH + detachedGapPx + compactDateH) else vertMinClockH

        fun computeCollapseFromAvailClockBodyH(availH: Float): Float {
            val sizeTarget = when {
                availH >= idleBodyH -> 0f
                availH >= vertMinBodyH -> {
                    val frac = ((idleBodyH - availH) / (idleBodyH - vertMinBodyH).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    frac * 0.72f
                }
                hasActiveMedia -> 1f
                else -> {
                    val frac = ((vertMinBodyH - availH) / (vertMinBodyH - compactBodyH).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    0.72f + frac * 0.28f
                }
            }
            return (liftSplit + sizeTarget * (1f - liftSplit)).coerceIn(0f, 1f)
        }

        fun computeCollapseFromShortfall(shortfall: Float): Float {
            if (shortfall <= 0f) return 0f
            return if (shortfall <= unusedTopSpace && unusedTopSpace > 2f * safeD && liftSplit > 0.01f) {
                ((shortfall / unusedTopSpace).coerceIn(0f, 1f)) * liftSplit
            } else {
                val effShortfall = if (liftSplit > 0.01f) (shortfall - unusedTopSpace).coerceAtLeast(0f) else shortfall
                val vertShrinkCap = (idleBodyH - vertMinBodyH).coerceAtLeast(1f)
                val horizShrinkCap = (vertMinBodyH - compactBodyH).coerceAtLeast(1f)
                val sizeTarget = if (effShortfall <= vertShrinkCap) {
                    (effShortfall / vertShrinkCap).coerceIn(0f, 1f) * 0.72f
                } else if (hasActiveMedia) {
                    1f
                } else {
                    val extra = effShortfall - vertShrinkCap
                    0.72f + (extra / horizShrinkCap).coerceIn(0f, 1f) * 0.28f
                }
                (liftSplit + sizeTarget * (1f - liftSplit)).coerceIn(0f, 1f)
            }
        }

        val baseNotifCollapseTarget: Float = if (!hasVisibleNotifs || notifStyle == NotificationStyle.HIDDEN) {
            0f
        } else if (notifStyle.collapsesClockWhenNotifsPresent && !isPeekCapableStyle) {
            val neededH = baseNotifH + marginPx
            val effectiveCeiling = if (config.notificationY >= 0f && customClockAboveBlock) {
                min(notifMaxBottomPx - neededH, customNotifBlockTop - marginPx)
            } else {
                notifMaxBottomPx - neededH
            }
            if (config.notifClockY >= 0f) {
                val availClockBodyH = (effectiveCeiling - targetCompactClockTopY).coerceAtLeast(compactBodyH)
                computeCollapseFromAvailClockBodyH(availClockBodyH)
            } else {
                if (effectiveCeiling >= idleHeaderBottom) {
                    0f
                } else {
                    computeCollapseFromShortfall((idleHeaderBottom - effectiveCeiling).coerceAtLeast(0f))
                }
            }
        } else {
            val neededH = totalNotifBlockTargetH + marginPx
            if (config.notificationY >= 0f) {
                if (customClockAboveBlock) {
                    val ceilingBottom = customNotifBlockTop - marginPx
                    val clockAlreadyClearBelow = (idleClockTopY >= customNotifBlockBottom + marginPx) &&
                        (evalHeaderBottom <= safeBottomPx + 0.5f)
                    if (clockAlreadyClearBelow || evalHeaderBottom <= ceilingBottom + 0.5f) {
                        0f
                    } else {
                        val availClockBodyH = (ceilingBottom - targetCompactClockTopY).coerceAtLeast(compactBodyH)
                        computeCollapseFromAvailClockBodyH(availClockBodyH)
                    }
                } else {
                    val floorTop = customNotifBlockBottom + marginPx
                    if (idleClockTopY >= floorTop - 0.5f && evalHeaderBottom <= safeBottomPx + 0.5f) {
                        0f
                    } else {
                        val availBelow = (safeBottomPx - floorTop).coerceAtLeast(compactBodyH)
                        computeCollapseFromAvailClockBodyH(availBelow)
                    }
                }
            } else {
                val freeBelowIdle = (notifMaxBottomPx - evalHeaderBottom).coerceAtLeast(0f)
                val minAboveTop = max(safeTopPx, LockscreenLayoutSpec.COMPACT_DATE_TOP_DP * safeD)
                val topObstacle = min(stretchEvalRect.top, idleDateRect?.top ?: stretchEvalRect.top)
                val freeAboveIdle = if (hasActiveMedia) 0f else (topObstacle - minAboveTop).coerceAtLeast(0f)
                if (max(freeBelowIdle, freeAboveIdle) >= neededH) {
                    0f
                } else {
                    val availClockBodyH = (notifMaxBottomPx - neededH - targetCompactClockTopY).coerceAtLeast(compactBodyH)
                    computeCollapseFromAvailClockBodyH(availClockBodyH)
                }
            }
        }

        val mediaCollapseNeed = if (!hasActiveMedia) {
            0f
        } else {
            val mediaFloor = activeMediaObsRect.top - 14f * safeD
            if (mediaExpandProgress > 0.01f) {
                mediaExpandProgress.coerceIn(0f, 1f)
            } else if (mediaFloor >= evalHeaderBottom) {
                0f
            } else {
                val availClockBodyH = (mediaFloor - targetCompactClockTopY).coerceAtLeast(compactBodyH)
                max(
                    computeCollapseFromShortfall((evalHeaderBottom - mediaFloor).coerceAtLeast(0f)),
                    computeCollapseFromAvailClockBodyH(availClockBodyH)
                ).coerceIn(0f, 1f)
            }
        }
        val targetCollapseProgress: Float = maxOf(baseNotifCollapseTarget, mediaExpandProgress.coerceIn(0f, 1f), mediaCollapseNeed)
        val shouldCollapse = targetCollapseProgress > 0.01f

        val rawP = collapseProgress.coerceIn(0f, 1.05f)
        val pClamped = rawP.coerceIn(0f, 1f)
        val liftP: Float
        val sizeP: Float
        if (liftSplit > 0.01f) {
            liftP = (rawP / liftSplit).coerceIn(0f, 1.04f)
            sizeP = ((pClamped - liftSplit) / (1f - liftSplit).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
        } else {
            liftP = rawP
            sizeP = pClamped
        }

        val hasAnyCollapseDriver = hasVisibleNotifs || mediaExpandProgress > 0.01f || mediaCollapseNeed > 0.01f
        val posP = if (hasAnyCollapseDriver && shouldCollapse) {
            (rawP / targetCollapseProgress.coerceAtLeast(0.01f)).coerceIn(0f, 1f)
        } else if (hasAnyCollapseDriver && rawP > 0.01f) {
            rawP.coerceIn(0f, 1f)
        } else {
            0f
        }

        val liftedClockTopY = idleClockTopY - (unusedTopSpace * liftP.coerceIn(0f, 1f))
        var curClockTopY = if ((hasCustomNotifClock || (isPeekCapableStyle && !hasActiveMedia)) && hasVisibleNotifs) {
            idleClockTopY + (targetCompactClockTopY - idleClockTopY) * posP
        } else {
            liftedClockTopY + (targetCompactClockTopY - liftedClockTopY) * max(sizeP, if (hasActiveMedia && hasVisibleNotifs) posP else 0f)
        }
        val curClockCenterX = idleClockCenterX + (targetCompactClockCenterX - idleClockCenterX) * posP

        var curDateSp = idleDateSp
        var curDateM: AtAGlanceMeasureResult? = null
        var curDateCenterX = safeW / 2f
        var curDateTopY = compactDateTopY
        if (hasExternalDate) {
            curDateSp = idleDateSp + (LockscreenLayoutSpec.COMPACT_DATE_SIZE_SP - idleDateSp) * sizeP
            curDateM = AtAGlanceRenderer.measure(config, snap, safeD, curDateSp, safeW)
            val targetDateCX = if (config.dateAttached) targetCompactClockCenterX else (safeW / 2f)
            val halfDateW = curDateM.widthPx / 2f
            val minDateX = halfDateW + sideSafePx
            val maxDateX = (safeW - halfDateW - sideSafePx).coerceAtLeast(minDateX)
            curDateCenterX = (idleDateCenterX + (targetDateCX - idleDateCenterX) * posP).coerceIn(minDateX, maxDateX)

            if (config.dateAttached) {
                val curGap = LockscreenSceneRenderer.computeAttachedDateGapDp(config, curDateSp) * safeD
                val minClockWithCurDate = max(safeTopPx, compactDateTopY * liftP.coerceIn(0f, 1f) + safeTopPx * (1f - liftP.coerceIn(0f, 1f))) + curDateM.heightPx + curGap
                curClockTopY = max(curClockTopY, minClockWithCurDate)
                curDateTopY = (curClockTopY - curDateM.heightPx - curGap).coerceAtLeast(safeTopPx)
            } else if (!isDetachedBelow) {
                curDateTopY = (idleDateTopY + (compactDateTopY - idleDateTopY) * liftP.coerceIn(0f, 1f)).coerceAtLeast(safeTopPx)
                val minClockBelowDate = curDateTopY + curDateM.heightPx + 10f * safeD
                if (curClockTopY < minClockBelowDate) {
                    val pushNeed = minClockBelowDate - curClockTopY
                    val roomAboveDate = (curDateTopY - safeTopPx).coerceAtLeast(0f)
                    val dateLift = min(roomAboveDate, pushNeed)
                    curDateTopY -= dateLift
                    curClockTopY = max(curClockTopY, curDateTopY + curDateM.heightPx + 10f * safeD)
                }
            }
        }

        val mediaStretchLimit = if (hasActiveMedia && mediaIsBelowClock) (activeMediaObsRect.top - 14f * safeD) else safeBottomPx
        val baseStretchFloor = (min(safeBottomPx - rules.minFreeNotifBandDp * safeD, mediaStretchLimit)).coerceAtLeast(curClockTopY + 48f * safeD)
        var maxClockStretchBottomPx = baseStretchFloor
        if (hasVisibleNotifs && clockStyle.needsCollisionMap(config)) {
            val dateBelowReserve = if (isDetachedBelow && curDateM != null) (curDateM.heightPx + detachedGapPx + 8f * safeD) else 0f
            if (config.notificationY >= 0f) {
                if (customClockAboveBlock) {
                    val customCeiling = customNotifBlockTop - marginPx - dateBelowReserve
                    if (customCeiling > curClockTopY + 48f * safeD) {
                        maxClockStretchBottomPx = min(baseStretchFloor, customCeiling)
                    }
                }
            } else {
                val totalReservedBelow = baseNotifH + animatedOpenPeekH + marginPx + dateBelowReserve
                val fullBelowSpace = notifMaxBottomPx - totalReservedBelow
                val notifsSitBelow = shouldCollapse || (notifMaxBottomPx - evalHeaderBottom) >= (totalNotifBlockTargetH + marginPx)
                if (notifsSitBelow && fullBelowSpace > curClockTopY + 48f * safeD) {
                    maxClockStretchBottomPx = min(baseStretchFloor, fullBelowSpace)
                }
            }
        } else if (isAmbient && groups.isNotEmpty() && clockStyle.needsCollisionMap(config)) {
            val dateBelowReserve = if (isDetachedBelow && curDateM != null) (curDateM.heightPx + detachedGapPx) else 0f
            maxClockStretchBottomPx = min(baseStretchFloor, notifMaxBottomPx - 46f * safeD - dateBelowReserve).coerceAtLeast(curClockTopY + 48f * safeD)
        } else if (isDetachedBelow && curDateM != null && clockStyle.needsCollisionMap(config)) {
            maxClockStretchBottomPx = min(baseStretchFloor, safeBottomPx - curDateM.heightPx - detachedGapPx)
        }

        val mCtxCurrent = mCtxIdle.copy(
            notificationProgress = sizeP,
            clockTopY = curClockTopY,
            safeBottomPx = maxClockStretchBottomPx
        )
        val clockMCur = clockStyle.measure(mCtxCurrent, config)
        val curClockHeight = if (sizeP > 0.95f) max(clockMCur.contentHeightPx, clockMCur.notificationCollapsedHeightPx) else clockMCur.contentHeightPx
        val curClockRect = RectF(
            curClockCenterX - clockMCur.contentWidthPx / 2f,
            curClockTopY,
            curClockCenterX + clockMCur.contentWidthPx / 2f,
            curClockTopY + curClockHeight
        )
        val effectiveClockBounds = if (pClamped <= 0.001f && actualIdleClockBounds != null && !actualIdleClockBounds.isEmpty) {
            RectF(
                min(actualIdleClockBounds.left, curClockRect.left),
                min(actualIdleClockBounds.top, curClockRect.top),
                max(actualIdleClockBounds.right, curClockRect.right),
                max(actualIdleClockBounds.bottom, curClockRect.bottom)
            )
        } else {
            curClockRect
        }

        var curDateRect: RectF? = null
        if (hasExternalDate && curDateM != null) {
            if (isDetachedBelow) {
                val idleGapBelow = (idleDateTopY - idleClockRect.bottom).coerceAtLeast(detachedGapPx)
                val targetGapBelow = detachedGapPx + (idleGapBelow - detachedGapPx) * (1f - sizeP)
                val idealDetachedBelowY = effectiveClockBounds.bottom + targetGapBelow
                curDateTopY = idealDetachedBelowY.coerceAtMost((safeBottomPx - curDateM.heightPx).coerceAtLeast(effectiveClockBounds.bottom + 8f * safeD))
            }
            curDateRect = RectF(
                curDateCenterX - curDateM.widthPx / 2f,
                curDateTopY,
                curDateCenterX + curDateM.widthPx / 2f,
                curDateTopY + curDateM.heightPx
            )
        }

        val isCollapsingNotifMode = notifStyle.collapsesClockWhenNotifsPresent || shouldCollapse || pClamped > 0.02f
        var notifH = 0f
        var placement = NotifPlacementResult(notifMaxBottomPx, true)
        var finalNotifCenterX = safeW / 2f

        if (hasVisibleNotifs) {
            val notifW = NotificationKitRenderer.measureContentWidthPx(groups, effectiveNotifConfig, safeD, safeW, isPreviewMode)
            finalNotifCenterX = if (notifStyle == NotificationStyle.CAPSULE_PILLS || notifStyle == NotificationStyle.FLUID_STEPPED) {
                val maxSpan = ((safeW - 2f * sideSafePx - notifW) / 2f).coerceAtLeast(16f * safeD)
                (safeW / 2f) + (config.notificationX * safeD).coerceIn(-maxSpan, maxSpan)
            } else {
                val maxNotifShiftX = ((safeW - 2f * sideSafePx - notifW) / 2f).coerceAtLeast(0f)
                (safeW / 2f) + (config.notificationX * safeD).coerceIn(-maxNotifShiftX, maxNotifShiftX)
            }

            notifH = baseNotifH + if (config.notificationY >= 0f && isPeekCapableStyle && customPeekAbove) 0f else animatedOpenPeekH

            placement = if (config.notificationY >= 0f) {
                if (isPeekCapableStyle) {
                    val safeClockFloor = (if (curDateRect != null) max(effectiveClockBounds.bottom, curDateRect.bottom) else effectiveClockBounds.bottom) + 14f * safeD
                    val maxPillWithPeek = (notifMaxBottomPx - baseNotifH - targetOpenPeekH).coerceAtLeast(safeClockFloor)
                    val adjustedPillTop = if (hasActiveMedia && targetOpenPeekH > 0f && customNotifPillTop > maxPillWithPeek) {
                        maxPillWithPeek
                    } else if (hasActiveMedia && customNotifPillTop < safeClockFloor) {
                        safeClockFloor.coerceAtMost((notifMaxBottomPx - baseNotifH).coerceAtLeast(safeClockFloor))
                    } else {
                        customNotifPillTop
                    }
                    NotifPlacementResult(adjustedPillTop, true)
                } else if (!customClockAboveBlock) {
                    NotifPlacementResult(customNotifBlockTop, true)
                } else {
                    val maxAllowedTop = (notifMaxBottomPx - notifH).coerceAtLeast(minAllowedNotifTop)
                    val desiredTop = (config.notificationY * safeD).coerceIn(minAllowedNotifTop, maxAllowedTop)
                    if (isCollapsingNotifMode) {
                        val minBelow = (compactHeaderBottom + 12f * safeD).coerceAtMost(maxAllowedTop)
                        val clampedTop = desiredTop.coerceIn(minBelow, maxAllowedTop)
                        NotifPlacementResult(clampedTop, clampedTop >= compactHeaderBottom + 6f * safeD)
                    } else {
                        val pad = 10f * safeD
                        val obsTop = if (curDateRect != null) min(effectiveClockBounds.top, curDateRect.top) else effectiveClockBounds.top
                        val obsBot = if (curDateRect != null) max(effectiveClockBounds.bottom, curDateRect.bottom) else effectiveClockBounds.bottom
                        val overlaps = (desiredTop + notifH + pad > obsTop) && (desiredTop - pad < obsBot)
                        if (!overlaps) {
                            NotifPlacementResult(desiredTop, true)
                        } else {
                            val obsCenter = (obsTop + obsBot) * 0.5f
                            val candCenter = desiredTop + notifH * 0.5f
                            val aboveTop = obsTop - pad - notifH
                            val belowTop = obsBot + pad
                            val resolvedTop = if (candCenter < obsCenter) {
                                if (aboveTop >= minAllowedNotifTop) aboveTop else belowTop.coerceIn(minAllowedNotifTop, maxAllowedTop)
                            } else {
                                if (belowTop <= maxAllowedTop) belowTop else aboveTop.coerceIn(minAllowedNotifTop, maxAllowedTop)
                            }
                            NotifPlacementResult(resolvedTop, (resolvedTop + notifH + 4f * safeD <= obsTop) || (resolvedTop >= obsBot + 4f * safeD))
                        }
                    }
                }
            } else if (hasActiveMedia) {
                val headerFloor = (if (curDateRect != null) max(effectiveClockBounds.bottom, curDateRect.bottom) else effectiveClockBounds.bottom) + 15f * safeD
                val availBelowClock = (notifMaxBottomPx - headerFloor).coerceAtLeast(0f)
                if (availBelowClock >= notifH) {
                    val extra = (availBelowClock - notifH).coerceAtLeast(0f)
                    val centeredTop = headerFloor + (if (isStackCardStyle) extra * 0.25f else 0f)
                    NotifPlacementResult(centeredTop, true)
                } else {
                    NotifPlacementResult(headerFloor.coerceAtMost((notifMaxBottomPx - baseNotifH).coerceAtLeast(headerFloor)), false)
                }
            } else {
                LockscreenSceneRenderer.resolveNonOverlappingNotifTopPx(
                    notifHeightPx = notifH,
                    maxBottomPx = notifMaxBottomPx,
                    density = safeD,
                    clockTopPx = effectiveClockBounds.top,
                    clockBottomPx = effectiveClockBounds.bottom,
                    dateTopPx = curDateRect?.top ?: -1f,
                    dateBottomPx = curDateRect?.bottom ?: -1f,
                    isCollapsingStyle = isCollapsingNotifMode,
                    clockRect = effectiveClockBounds,
                    dateRect = curDateRect,
                    centerInFreeSpace = isStackCardStyle
                )
            }
        }

        val aodStripH = 30f * safeD
        val aodPlacement = if (groups.isNotEmpty()) {
            LockscreenSceneRenderer.resolveNonOverlappingNotifTopPx(
                notifHeightPx = aodStripH,
                maxBottomPx = notifMaxBottomPx,
                density = safeD,
                clockTopPx = effectiveClockBounds.top,
                clockBottomPx = effectiveClockBounds.bottom,
                dateTopPx = curDateRect?.top ?: -1f,
                dateBottomPx = curDateRect?.bottom ?: -1f,
                isCollapsingStyle = false,
                clockRect = effectiveClockBounds,
                dateRect = curDateRect
            ).topY
        } else {
            notifMaxBottomPx - aodStripH
        }

        return ResolvedLockscreenLayout(
            safeTopPx = safeTopPx,
            safeBottomPx = safeBottomPx,
            notifMaxBottomPx = notifMaxBottomPx,
            shouldCollapseClock = shouldCollapse,
            clockMeasuredIdle = clockMIdle,
            clockMeasuredCurrent = clockMCur,
            clockCenterX = curClockCenterX,
            clockTopY = curClockTopY,
            clockBoundsEst = effectiveClockBounds,
            hasExternalDate = hasExternalDate,
            dateSizeSp = curDateSp,
            dateMeasured = curDateM,
            dateCenterX = curDateCenterX,
            dateTopY = curDateTopY,
            dateBoundsEst = curDateRect,
            notifHeightPx = notifH,
            notifTopY = placement.topY,
            notifFitsWithoutOverlap = placement.fitsWithoutOverlap,
            notifIsCollapsingMode = isCollapsingNotifMode,
            maxClockStretchBottomPx = maxClockStretchBottomPx,
            targetCollapseProgress = targetCollapseProgress,
            clockSizeProgress = sizeP,
            aodIconTopY = aodPlacement,
            notifCenterX = finalNotifCenterX,
            maxNotifClockTopPx = maxCompactClockTop,
            minNotifTopBelowCompactPx = minCompactClockTop + compactBodyH + marginPx + (4f * safeD) +
                if (isPeekCapableStyle && customPeekAbove) targetOpenPeekH else 0f,
            customClockAboveBlock = if (hasVisibleNotifs && config.notificationY >= 0f) customClockAboveBlock else true,
            effectiveConfig = fittedIdleConfig,
            mediaRect = mediaRect,
            effectiveMediaPreset = effectivePreset.id,
            effectiveNotifStyleOverride = effectiveNotifStyleOverride,
            effectivePillMode = effectivePillMode
        )
    }
}

object LockscreenSceneRenderer {

    fun computeDateSizeSp(cfg: LockscreenConfig): Float {
        return if (cfg.styleId == "adaptive_vector") {
            (cfg.getFloat("adaptive_vector", "hour_size", 100f) * 0.17f).coerceIn(14f, 20f)
        } else {
            (16.5f * cfg.scale).coerceIn(14f, 20f)
        }
    }

    fun computeMinSafeTopDp(statusBarHeightPx: Float, density: Float): Float {
        val statusDp = if (density > 0f) statusBarHeightPx / density else 0f
        return if (statusDp > 0f) {
            statusDp + (statusDp * 0.12f)
        } else {
            LockscreenLayoutSpec.MIN_SAFE_TOP_FALLBACK_DP
        }
    }

    fun computeAttachedDateGapDp(
        cfg: LockscreenConfig,
        dateSizeSp: Float = computeDateSizeSp(cfg)
    ): Float {
        val strokeW = cfg.getFloat("adaptive_vector", "stroke_width", 8f)
        return (strokeW * 0.4f) + (dateSizeSp * 0.35f)
    }

    fun computeCompactClockTopPx(
        hasExternalDate: Boolean,
        compactDateHeightPx: Float,
        density: Float
    ): Float {
        if (!hasExternalDate) return (LockscreenLayoutSpec.COMPACT_DATE_TOP_DP + 6f) * density
        val dateTop = LockscreenLayoutSpec.COMPACT_DATE_TOP_DP * density
        val gap = LockscreenLayoutSpec.COMPACT_DATE_CLOCK_GAP_DP * density
        return max(LockscreenLayoutSpec.NOTIF_CLOCK_TOP_DP * density, dateTop + compactDateHeightPx + gap)
    }

    fun computeEffectiveMarginsPx(
        clockTopMarginPx: Int,
        dateTopMarginPx: Int,
        cfg: LockscreenConfig,
        isExternalDate: Boolean,
        needsCollisionMap: Boolean,
        dateHeightPx: Float,
        clockHeightPx: Float,
        density: Float
    ): Pair<Int, Int> {
        if (!isExternalDate || !cfg.dateAttached) {
            return clockTopMarginPx to dateTopMarginPx
        }
        val gapPx = computeAttachedDateGapDp(cfg) * density
        val compoundOffsetPx = dateHeightPx + gapPx
        val minSafeTopPx = LockscreenLayoutSpec.MIN_SAFE_TOP_FALLBACK_DP * density

        val effectiveClockTopPx = max(clockTopMarginPx.toFloat(), minSafeTopPx + compoundOffsetPx).toInt()
        val effectiveDateTopPx = max(minSafeTopPx, effectiveClockTopPx - compoundOffsetPx).toInt()
        return effectiveClockTopPx to effectiveDateTopPx
    }

    fun computeSafeBottomPx(
        screenH: Float,
        density: Float,
        navBarPadPx: Int,
        udfpsY: Float,
        udfpsRadius: Float
    ): Float {
        val navSafe = screenH - max(navBarPadPx.toFloat() + 16f * density, LockscreenLayoutSpec.SYSTEMUI_BOTTOM_SAFE_DP * density)
        return if (udfpsRadius > 0f && udfpsY > 0f) {
            min(screenH - (navBarPadPx + 16f * density), udfpsY - udfpsRadius - (LockscreenLayoutSpec.UDFPS_CLEARANCE_DP * density))
        } else {
            navSafe
        }.coerceAtLeast(160f * density)
    }

    fun computeNotificationsMaxBottomPx(
        screenH: Float,
        density: Float,
        udfpsY: Float,
        udfpsRadius: Float
    ): Float {
        val defaultSafeBottom = screenH - (LockscreenLayoutSpec.SYSTEMUI_BOTTOM_SAFE_DP * density)
        return if (udfpsRadius > 0f && udfpsY > 0f) {
            min(defaultSafeBottom, udfpsY - udfpsRadius - (LockscreenLayoutSpec.UDFPS_CLEARANCE_DP * density))
        } else {
            defaultSafeBottom
        }.coerceAtLeast(120f * density)
    }

    fun resolveNonOverlappingNotifTopPx(
        notifHeightPx: Float,
        maxBottomPx: Float,
        density: Float,
        clockTopPx: Float,
        clockBottomPx: Float,
        dateTopPx: Float = -1f,
        dateBottomPx: Float = -1f,
        isCollapsingStyle: Boolean = true,
        minTopPx: Float = LockscreenLayoutSpec.COMPACT_DATE_TOP_DP * density,
        clockRect: RectF? = null,
        dateRect: RectF? = null,
        centerInFreeSpace: Boolean = false
    ): NotifPlacementResult {
        val margin = LockscreenLayoutSpec.NOTIF_PUSH_MARGIN_DP * density
        val tightMargin = 10f * density
        val effClockTop = clockRect?.top ?: clockTopPx
        val effClockBottom = clockRect?.bottom ?: clockBottomPx
        val hasDate = (dateRect != null && !dateRect.isEmpty) || (dateTopPx >= 0f && dateBottomPx > dateTopPx)
        val effDateTop = dateRect?.top ?: dateTopPx
        val effDateBottom = dateRect?.bottom ?: dateBottomPx
        val anchorBottom = if (hasDate) max(effClockBottom, effDateBottom) else effClockBottom

        if (isCollapsingStyle) {
            val ideal = anchorBottom + margin
            if (ideal + notifHeightPx <= maxBottomPx) {
                if (centerInFreeSpace) {
                    val extraFree = (maxBottomPx - (ideal + notifHeightPx)).coerceAtLeast(0f)
                    val balancedTop = ideal + (extraFree * 0.30f)
                    return NotifPlacementResult(balancedTop, true)
                }
                return NotifPlacementResult(ideal, true)
            }
            val tight = anchorBottom + tightMargin
            if (tight + notifHeightPx <= maxBottomPx) return NotifPlacementResult(tight, true)
            val fallback = (maxBottomPx - notifHeightPx).coerceAtLeast(LockscreenLayoutSpec.NOTIF_CLOCK_TOP_DP * density)
            return NotifPlacementResult(fallback, fallback >= anchorBottom + tightMargin)
        }

        fun isClear(y: Float, pad: Float): Boolean {
            if (y < minTopPx - 0.5f || y + notifHeightPx > maxBottomPx + 0.5f) return false
            val clearClock = (y + notifHeightPx + pad <= effClockTop) || (y >= effClockBottom + pad)
            if (!clearClock) return false
            if (hasDate) {
                val clearDate = (y + notifHeightPx + pad <= effDateTop) || (y >= effDateBottom + pad)
                if (!clearDate) return false
            }
            return true
        }

        val candidates = buildList {
            add(effClockBottom + margin)
            add(anchorBottom + margin)
            add(effClockBottom + tightMargin)
            add(anchorBottom + tightMargin)
            if (hasDate) {
                add(effDateBottom + margin)
                add(effDateBottom + tightMargin)
                add(effDateTop - margin - notifHeightPx)
                add(effDateTop - tightMargin - notifHeightPx)
            }
            add(effClockTop - margin - notifHeightPx)
            add(effClockTop - tightMargin - notifHeightPx)
            add(minTopPx)
            add(maxBottomPx - notifHeightPx)
        }

        candidates.firstOrNull { isClear(it, tightMargin) }?.let { return NotifPlacementResult(it, true) }
        candidates.firstOrNull { isClear(it, 4f * density) }?.let { return NotifPlacementResult(it, true) }

        val fallback = (maxBottomPx - notifHeightPx).coerceAtLeast(LockscreenLayoutSpec.NOTIF_CLOCK_TOP_DP * density)
        return NotifPlacementResult(fallback, false)
    }

    internal fun shouldCollapseClockForObstacles(
        groups: List<LockNotifAppGroup>,
        config: LockscreenConfig,
        screenW: Float,
        notifMaxBottomPx: Float,
        density: Float,
        clockRect: RectF,
        dateRect: RectF?,
        peekGroupId: String? = null
    ): Boolean {
        if (groups.isEmpty()) return false
        val style = NotificationStyle.fromId(config.notificationStyle)
        if (style == NotificationStyle.STOCK || style == NotificationStyle.HIDDEN) return false
        if (style.collapsesClockWhenNotifsPresent) return true

        val stripH = NotificationKitRenderer.measureTotalHeightPx(groups, config, density, screenW = screenW)
        val stripPlacement = resolveNonOverlappingNotifTopPx(
            notifHeightPx = stripH,
            maxBottomPx = notifMaxBottomPx,
            density = density,
            clockTopPx = clockRect.top,
            clockBottomPx = clockRect.bottom,
            dateTopPx = dateRect?.top ?: -1f,
            dateBottomPx = dateRect?.bottom ?: -1f,
            isCollapsingStyle = false,
            clockRect = clockRect,
            dateRect = dateRect
        )
        if (!stripPlacement.fitsWithoutOverlap) return true
        if (peekGroupId == null) return false

        val peekGrp = groups.firstOrNull { it.groupId == peekGroupId } ?: return false
        val peekCardH = NotificationKitRenderer.measurePeekCardHeightPx(
            peekGrp, min(screenW - 32f * density, 344f * density), config, density
        )
        val peekGap = 10f * density
        val minTop = LockscreenLayoutSpec.COMPACT_DATE_TOP_DP * density
        val obsPad = 6f * density

        fun isClearOfObstacles(top: Float, bottom: Float): Boolean {
            if (top < minTop - 0.5f || bottom > notifMaxBottomPx + 0.5f) return false
            if (bottom + obsPad > clockRect.top && top - obsPad < clockRect.bottom) return false
            if (dateRect != null && !dateRect.isEmpty) {
                if (bottom + obsPad > dateRect.top && top - obsPad < dateRect.bottom) return false
            }
            return true
        }

        val belowTop = stripPlacement.topY + stripH + peekGap
        if (isClearOfObstacles(belowTop, belowTop + peekCardH)) return false

        val aboveBottom = stripPlacement.topY - peekGap
        if (isClearOfObstacles(aboveBottom - peekCardH, aboveBottom)) return false

        return true
    }

    fun shouldCollapseClockForStyleAndBounds(
        groups: List<LockNotifAppGroup>,
        config: LockscreenConfig,
        screenW: Float,
        screenH: Float,
        density: Float,
        clockTopPx: Float,
        clockBottomPx: Float,
        dateTopPx: Float = -1f,
        dateBottomPx: Float = -1f,
        udfpsY: Float = -1f,
        udfpsRadius: Float = 0f,
        peekGroupId: String? = null
    ): Boolean {
        val maxBottom = computeNotificationsMaxBottomPx(screenH, density, udfpsY, udfpsRadius)
        val clockRect = RectF(0f, clockTopPx, screenW, clockBottomPx)
        val dateRect = if (dateTopPx >= 0f && dateBottomPx > dateTopPx) RectF(0f, dateTopPx, screenW, dateBottomPx) else null
        return shouldCollapseClockForObstacles(
            groups = groups,
            config = config,
            screenW = screenW,
            notifMaxBottomPx = maxBottom,
            density = density,
            clockRect = clockRect,
            dateRect = dateRect,
            peekGroupId = peekGroupId
        )
    }

    fun computeNotificationsTopPx(
        anchorBottomPx: Float,
        notifHeightPx: Float,
        maxBottomPx: Float,
        density: Float,
        isCollapsingStyle: Boolean = true,
        isIconsOnly: Boolean = false,
        clockTopPx: Float = -1f,
        dateBottomPx: Float = -1f,
        dateTopPx: Float = -1f
    ): Float {
        val effClockTop = if (clockTopPx > 0f) clockTopPx else LockscreenLayoutSpec.NOTIF_CLOCK_TOP_DP * density
        return resolveNonOverlappingNotifTopPx(
            notifHeightPx = notifHeightPx,
            maxBottomPx = maxBottomPx,
            density = density,
            clockTopPx = effClockTop,
            clockBottomPx = anchorBottomPx,
            dateTopPx = dateTopPx,
            dateBottomPx = dateBottomPx,
            isCollapsingStyle = isCollapsingStyle
        ).topY
    }

    fun resolveDetachedOverlapTargetYDp(
        dateLeftDp: Float,
        dateTopDp: Float,
        dateWidthDp: Float,
        dateHeightDp: Float,
        clockLeftDp: Float,
        clockTopDp: Float,
        clockWidthDp: Float,
        clockHeightDp: Float,
        minSafeTopDp: Float,
        maxSafeDateYDp: Float
    ): Float? {
        val dateRightDp = dateLeftDp + dateWidthDp
        val dateBottomDp = dateTopDp + dateHeightDp
        val clockRightDp = clockLeftDp + clockWidthDp
        val clockBottomDp = clockTopDp + clockHeightDp

        val marginDp = LockscreenLayoutSpec.DETACHED_OVERLAP_MARGIN_DP
        val xOverlap = max(dateLeftDp, clockLeftDp) < min(dateRightDp, clockRightDp)
        val yOverlap = (dateBottomDp + marginDp > clockTopDp) && (dateTopDp < clockBottomDp + marginDp)
        if (!xOverlap || !yOverlap) return null

        val clockCenterY = (clockTopDp + clockBottomDp) / 2f
        val dateCenterY = (dateTopDp + dateBottomDp) / 2f

        val targetY = if (dateCenterY < clockCenterY) {
            val above = clockTopDp - dateHeightDp - marginDp
            if (above >= minSafeTopDp) above else clockBottomDp + marginDp
        } else {
            val below = clockBottomDp + marginDp
            if (below <= maxSafeDateYDp) below else clockTopDp - dateHeightDp - marginDp
        }
        return targetY.coerceIn(minSafeTopDp, maxSafeDateYDp.coerceAtLeast(minSafeTopDp))
    }

    fun clampConfigToScreen(
        context: Context,
        cfg: LockscreenConfig,
        screenW: Float,
        screenH: Float,
        density: Float,
        statusBarPadPx: Int,
        navBarPadPx: Int,
        resolveDetachedOverlap: Boolean = true,
        drawnClockBoundsPx: RectF? = null,
        snapshotOverride: AtAGlanceSnapshot? = null,
        udfpsY: Float = -1f,
        udfpsRadius: Float = 0f
    ): LockscreenConfig {
        if (screenW <= 0f || screenH <= 0f || density <= 0f) return cfg
        val clockStyle = ClockEngine.getStyle(cfg.styleId)
        val now = System.currentTimeMillis()
        val is24 = DateFormat.is24HourFormat(context)
        val timeStr = SimpleDateFormat(if (is24) "HH:mm" else "hh:mm", Locale.getDefault())
            .format(Date(now)).ifEmpty { "09:41" }
        val dateStr = ClockTypefaceResolver.formatDate(now, cfg.dateFormat).ifEmpty { "Wednesday, 14 October" }
        val tf = ClockTypefaceResolver.resolve(context, cfg.font)
        val sideSafeMarginDp = LockscreenLayoutSpec.SIDE_SAFE_MARGIN_DP
        val minSafeYDp = computeMinSafeTopDp(statusBarPadPx.toFloat(), density)
        val rules = clockStyle.layoutRules(cfg)
        val bypass = rules.bypassLayoutRules
        val enforceBottomEdge = !bypass && rules.respectFingerprintBottomEdge
        val enforceNotifBand = !bypass && rules.reserveNotificationBand
        val enforceZoomClamp = !bypass && rules.clampZoomToSafeBounds

        val safeBottomPx = if (enforceBottomEdge) {
            computeSafeBottomPx(screenH, density, navBarPadPx, udfpsY, udfpsRadius)
        } else {
            screenH - navBarPadPx.toFloat()
        }
        val safeBottomDp = safeBottomPx / density
        val minFreeNotifDp = if (enforceNotifBand) rules.minFreeNotifBandDp else 0f
        val extraRightDp = if (bypass) 0f else rules.extraRightReserveDp

        val snapshot = snapshotOverride ?: AtAGlanceDataCollector.collect(context, cfg, now)
        val mCtx = ClockMeasureContext(
            context = context,
            screenW = screenW,
            screenH = screenH,
            density = density,
            typeface = tf,
            timeString = timeStr,
            dateString = dateStr,
            clockTopY = cfg.clockY * density,
            safeBottomPx = safeBottomPx,
            atGlanceSnapshot = snapshot
        )
        val isExternalDate = clockStyle.datePolicy(cfg) == ClockDatePolicy.EXTERNAL_STANDARD && cfg.atGlanceEnabled

        var workingCfg = cfg
        var measured = clockStyle.measure(mCtx, workingCfg)
        var dateSp = computeDateSizeSp(workingCfg)
        var glanceMeasured = AtAGlanceRenderer.measure(workingCfg, snapshot, density, dateSp, screenW)
        var dateLineHeightDp = glanceMeasured.heightPx / density
        var dynamicGapDp = computeAttachedDateGapDp(workingCfg, dateSp)
        var compoundDateOffsetDp = dateLineHeightDp + dynamicGapDp

        if (enforceZoomClamp) {
            val attachedReserveDp = if (isExternalDate && workingCfg.dateAttached) compoundDateOffsetDp else 0f
            val maxAllowedWidthPx = (screenW - ((2f * sideSafeMarginDp + extraRightDp) * density)).coerceAtLeast(100f * density)
            val maxAllowedHeightPx = ((safeBottomDp - minSafeYDp - minFreeNotifDp - attachedReserveDp) * density)
                .coerceAtLeast(64f * density)

            if (measured.contentWidthPx > maxAllowedWidthPx || measured.contentHeightPx > maxAllowedHeightPx) {
                val fitRatio = min(
                    maxAllowedWidthPx / measured.contentWidthPx.coerceAtLeast(1f),
                    maxAllowedHeightPx / measured.contentHeightPx.coerceAtLeast(1f)
                ).coerceIn(0.25f, 1.0f)

                workingCfg = clockStyle.applyScaleToFitBounds(workingCfg, fitRatio)
                measured = clockStyle.measure(mCtx, workingCfg)
                dateSp = computeDateSizeSp(workingCfg)
                glanceMeasured = AtAGlanceRenderer.measure(workingCfg, snapshot, density, dateSp, screenW)
                dateLineHeightDp = glanceMeasured.heightPx / density
                dynamicGapDp = computeAttachedDateGapDp(workingCfg, dateSp)
                compoundDateOffsetDp = dateLineHeightDp + dynamicGapDp
            }
        }

        val halfScreenDp = screenW / density / 2f
        val clockWidthDp = measured.contentWidthPx / density
        val clockHeightDp = measured.contentHeightPx / density
        val halfClockWDp = clockWidthDp / 2f

        val minSafeClockX = if (bypass) -halfScreenDp else (-halfScreenDp + halfClockWDp + sideSafeMarginDp).coerceAtMost(0f)
        val maxSafeClockX = if (bypass) halfScreenDp else (halfScreenDp - halfClockWDp - sideSafeMarginDp - extraRightDp).coerceAtLeast(minSafeClockX)

        val dateWidthDp = glanceMeasured.widthPx / density
        val halfDateWDp = dateWidthDp / 2f
        val minSafeDateX = (-halfScreenDp + halfDateWDp + sideSafeMarginDp).coerceAtMost(0f)
        val maxSafeDateX = (halfScreenDp - halfDateWDp - sideSafeMarginDp).coerceAtLeast(0f)

        val effectiveMinClockYDp = when {
            bypass -> 0f
            isExternalDate && workingCfg.dateAttached -> minSafeYDp + compoundDateOffsetDp
            else -> minSafeYDp
        }

        val maxClockSafeYDp = if (bypass) {
            (screenH / density - clockHeightDp * 0.4f).coerceAtLeast(effectiveMinClockYDp)
        } else {
            (safeBottomDp - clockHeightDp).coerceAtLeast(effectiveMinClockYDp)
        }

        val clampedClockX = workingCfg.clockX.coerceIn(minSafeClockX, maxSafeClockX)
        var clampedClockY = workingCfg.clockY.coerceIn(effectiveMinClockYDp, maxClockSafeYDp)

        if (enforceNotifBand && resolveDetachedOverlap) {
            val topBoundaryDp = if (isExternalDate && workingCfg.dateAttached) {
                minSafeYDp + compoundDateOffsetDp
            } else {
                minSafeYDp
            }
            val freeTopDp = clampedClockY - topBoundaryDp
            val freeBottomDp = safeBottomDp - (clampedClockY + clockHeightDp)
            if (freeTopDp < minFreeNotifDp && freeBottomDp < minFreeNotifDp) {
                val keepBottomFreeY = (safeBottomDp - minFreeNotifDp - clockHeightDp).coerceIn(effectiveMinClockYDp, maxClockSafeYDp)
                val keepTopFreeY = (topBoundaryDp + minFreeNotifDp).coerceIn(effectiveMinClockYDp, maxClockSafeYDp)
                clampedClockY = if (abs(clampedClockY - keepBottomFreeY) <= abs(clampedClockY - keepTopFreeY)) {
                    keepBottomFreeY
                } else {
                    keepTopFreeY
                }
            }
        }

        var finalDateX = workingCfg.dateX.coerceIn(minSafeDateX, maxSafeDateX)
        var finalDateY = workingCfg.dateY

        if (isExternalDate && workingCfg.dateAttached) {
            finalDateX = clampedClockX.coerceIn(minSafeDateX, maxSafeDateX)
            finalDateY = max(minSafeYDp, clampedClockY - compoundDateOffsetDp)
        } else if (isExternalDate) {
            val maxDateSafeYDp = (safeBottomDp - dateLineHeightDp).coerceAtLeast(minSafeYDp)
            finalDateY = workingCfg.dateY.coerceIn(minSafeYDp, maxDateSafeYDp)
            if (resolveDetachedOverlap) {
                val fallbackLeftDp = halfScreenDp + clampedClockX - halfClockWDp
                val fallbackTopDp = clampedClockY
                val hasDrawn = drawnClockBoundsPx != null && drawnClockBoundsPx.width() > 0f && drawnClockBoundsPx.height() > 0f
                val clockLeftDp = if (hasDrawn) min(drawnClockBoundsPx!!.left / density, fallbackLeftDp) else fallbackLeftDp
                val clockRightDp = if (hasDrawn) max(drawnClockBoundsPx!!.right / density, fallbackLeftDp + clockWidthDp) else (fallbackLeftDp + clockWidthDp)
                val clockTopDp = if (hasDrawn) min(drawnClockBoundsPx!!.top / density, fallbackTopDp) else fallbackTopDp
                val clockBottomDp = if (hasDrawn) max(drawnClockBoundsPx!!.bottom / density, fallbackTopDp + clockHeightDp) else (fallbackTopDp + clockHeightDp)

                resolveDetachedOverlapTargetYDp(
                    dateLeftDp = halfScreenDp + finalDateX - halfDateWDp,
                    dateTopDp = finalDateY,
                    dateWidthDp = dateWidthDp,
                    dateHeightDp = dateLineHeightDp,
                    clockLeftDp = clockLeftDp,
                    clockTopDp = clockTopDp,
                    clockWidthDp = clockRightDp - clockLeftDp,
                    clockHeightDp = clockBottomDp - clockTopDp,
                    minSafeTopDp = minSafeYDp,
                    maxSafeDateYDp = maxDateSafeYDp
                )?.let { resolvedY ->
                    finalDateY = resolvedY
                }
            }
        }

        val clampedNotifClockX = if (workingCfg.notifClockY >= 0f || abs(workingCfg.notifClockX) > 0.01f) {
            workingCfg.notifClockX.coerceIn(minSafeClockX, maxSafeClockX)
        } else workingCfg.notifClockX

        val clampedNotifClockY = if (workingCfg.notifClockY >= 0f) {
            val minNotifClkY = if (isExternalDate && workingCfg.dateAttached) {
                minSafeYDp + dateLineHeightDp + dynamicGapDp
            } else {
                minSafeYDp
            }
            val maxNotifClkY = (safeBottomDp - 64f).coerceAtLeast(minNotifClkY)
            workingCfg.notifClockY.coerceIn(minNotifClkY, maxNotifClkY)
        } else workingCfg.notifClockY

        val clampedNotifY = if (workingCfg.notificationY >= 0f) {
            val maxNotifBottomDp = computeNotificationsMaxBottomPx(screenH, density, udfpsY, udfpsRadius) / density
            workingCfg.notificationY.coerceIn(minSafeYDp, (maxNotifBottomDp - 36f).coerceAtLeast(minSafeYDp))
        } else workingCfg.notificationY

        val clampedNotifX = workingCfg.notificationX.coerceIn(-halfScreenDp * 0.70f, halfScreenDp * 0.70f)

        return workingCfg.copy(
            clockX = clampedClockX,
            clockY = clampedClockY,
            dateX = finalDateX,
            dateY = finalDateY,
            notifClockX = clampedNotifClockX,
            notifClockY = clampedNotifClockY,
            notificationX = clampedNotifX,
            notificationY = clampedNotifY
        )
    }

    fun syncAttachedDatePosition(
        context: Context,
        cfg: LockscreenConfig,
        statusBarPadPx: Int,
        density: Float,
        screenW: Float,
        screenH: Float,
        navBarPadPx: Int = 0,
        udfpsY: Float = -1f,
        udfpsRadius: Float = 0f
    ): LockscreenConfig = clampConfigToScreen(
        context, cfg, screenW, screenH, density, statusBarPadPx, navBarPadPx,
        resolveDetachedOverlap = true,
        udfpsY = udfpsY,
        udfpsRadius = udfpsRadius
    )

    fun drawScene(
        context: Context,
        canvas: Canvas,
        viewW: Float,
        params: LockscreenSceneParams,
        outClockBounds: RectF? = null
    ): LockscreenSceneDrawResult {
        val realW = params.screenW.coerceAtLeast(1f)
        val realH = params.screenH.coerceAtLeast(1f)
        val previewScale = viewW / realW
        val cfg = params.config
        val frameNow = params.timeMillis
        val is24 = params.is24Hour ?: DateFormat.is24HourFormat(context)
        val timeStr = SimpleDateFormat(if (is24) "HH:mm" else "hh:mm", Locale.getDefault()).format(Date(frameNow))
        val dateStr = ClockTypefaceResolver.formatDate(frameNow, cfg.dateFormat)
        val tf = params.customTypeface ?: ClockTypefaceResolver.resolve(context, cfg.font)
        val clockStyle = ClockEngine.getStyle(cfg.styleId)
        val notifStyle = NotificationStyle.fromId(cfg.notificationStyle)
        val rawNotifP = if (notifStyle == NotificationStyle.HIDDEN) 0f else params.notificationProgress.coerceIn(0f, 1.05f)
        val notifP = max(rawNotifP, params.mediaExpandProgress.coerceIn(0f, 1f))
        val snapshot = params.atGlanceSnapshot ?: AtAGlanceDataCollector.collect(context, cfg, frameNow)
        val resolved = LockscreenLayoutSolver.solve(
            context = context,
            config = cfg,
            screenW = realW,
            screenH = realH,
            density = params.density,
            timeMillis = frameNow,
            is24Hour = is24,
            typeface = tf,
            snapshot = snapshot,
            groups = params.previewNotifications.orEmpty(),
            collapseProgress = notifP,
            peekGroupId = params.previewPeekGroupId,
            peekProgress = params.previewPeekProgress,
            expandedGroupId = params.previewExpandedGroupId ?: params.previewCollapsingGroupId,
            expandProgress = params.previewExpandProgress,
            udfpsY = params.udfpsY,
            udfpsRadius = params.udfpsRadius,
            collisionMap = params.collisionMap,
            isPreviewMode = params.isPreviewMode,
            mediaSnapshot = params.mediaSnapshot,
            mediaExpandProgress = params.mediaExpandProgress,
            mediaOverrideRect = params.mediaOverrideRect
        )

        val localBounds = RectF()
        val notifBounds = RectF()
        var elevatedAboveSubject = false

        canvas.drawColor(Color.BLACK)
        canvas.save()
        canvas.scale(previewScale, previewScale)

        val wp = params.wallpaperBitmap
        val bgMatrix = Matrix()
        val maskMatrix = Matrix()
        val destRect = RectF(0f, 0f, realW, realH)

        if (wp != null && !wp.isRecycled) {
            val baseScale = max(realW / wp.width.toFloat(), realH / wp.height.toFloat()) * params.wallpaperZoom
            val destW = wp.width * baseScale
            val destH = wp.height * baseScale
            val tx = (realW - destW) / 2f
            val ty = (realH - destH) / 2f
            destRect.set(tx, ty, tx + destW, ty + destH)

            bgMatrix.postScale(baseScale, baseScale)
            bgMatrix.postTranslate(tx, ty)

            if (params.showBackground) {
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    alpha = (params.bgOpacity * 255).toInt().coerceIn(0, 255)
                    if (params.bgVibrance != 0f) {
                        colorFilter = ColorMatrixColorFilter(
                            ColorMatrix().apply { setSaturation((1f + params.bgVibrance * 0.5f).coerceIn(0f, 2f)) }
                        )
                    }
                }
                canvas.drawBitmap(wp, bgMatrix, bgPaint)
            }

            val mask = params.depthMaskBitmap
            if (mask != null && !mask.isRecycled) {
                maskMatrix.postScale(destW / mask.width.toFloat(), destH / mask.height.toFloat())
                maskMatrix.postTranslate(tx, ty)
            }
        }

        val heatMap = params.depthHeatMap
        if (heatMap != null && !heatMap.isRecycled && params.depthHeatMapOpacity > 0.05f) {
            val depthMatrix = Matrix().apply {
                postScale(destRect.width() / heatMap.width.toFloat(), destRect.height() / heatMap.height.toFloat())
                postTranslate(destRect.left, destRect.top)
            }
            val depthPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                alpha = (params.depthHeatMapOpacity.coerceIn(0f, 1f) * 255).toInt().coerceIn(0, 255)
                params.depthHeatMapBlendMode?.let { mode ->
                    xfermode = PorterDuffXfermode(mode)
                }
            }
            canvas.drawBitmap(heatMap, depthMatrix, depthPaint)
        }

        val mask = params.depthMaskBitmap
        fun drawSubjectCutout() {
            if (wp != null && !wp.isRecycled && mask != null && !mask.isRecycled) {
                val layerId = canvas.saveLayer(0f, 0f, realW, realH, null)
                val mPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    alpha = (params.subjectOpacity * 255).toInt().coerceIn(0, 255)
                }
                canvas.drawBitmap(mask, maskMatrix, mPaint)
                val xfer = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
                }
                canvas.drawBitmap(wp, bgMatrix, xfer)
                canvas.restoreToCount(layerId)
            }
        }

        if (params.showSubject && (!params.isDepthEnabled || !params.showClock) && (!params.showBackground || params.subjectOpacity < 0.999f)) {
            drawSubjectCutout()
        }

        val mediaSnap = params.mediaSnapshot
        val drawMediaActive = mediaSnap != null && mediaSnap.isActive &&
            LockscreenMediaStyle.fromId(cfg.lockscreenMediaStyle) != LockscreenMediaStyle.DISABLED
        val heroPosterP = params.mediaExpandProgress.coerceIn(0f, 1f)
        val showOneUiHeroBackdrop = drawMediaActive && heroPosterP > 0.01f
        if (showOneUiHeroBackdrop) {
            LockscreenMediaKitRenderer.drawBackdropOnly(
                canvas = canvas,
                snapshot = mediaSnap!!,
                config = cfg,
                screenW = realW,
                screenH = realH,
                expandProgress = heroPosterP,
                wallpaperBitmap = if (params.showBackground) wp else null,
                wallpaperZoom = params.wallpaperZoom
            )
        }

        val frameCtx = ClockFrameContext(
            context = context,
            screenW = realW,
            screenH = realH,
            density = params.density,
            clockCenterX = resolved.clockCenterX,
            clockTopY = resolved.clockTopY,
            timeMillis = frameNow,
            timeString = timeStr,
            dateString = dateStr,
            is24Hour = is24,
            typeface = tf,
            notificationProgress = resolved.clockSizeProgress,
            collisionMap = params.collisionMap,
            depthMask = mask,
            rawDepthMap = params.rawDepthBitmap,
            zoomFactor = params.wallpaperZoom,
            safeBottomPx = resolved.maxClockStretchBottomPx,
            atGlanceSnapshot = snapshot
        )

        var dateBoundsRect: RectF? = null
        val clockRenderCfg = run {
            val baseEff = resolved.effectiveConfig
            if (showOneUiHeroBackdrop && AtAGlanceColorResolver.colorLuminance(baseEff.color) < 0.35f) {
                baseEff.copy(color = Color.WHITE)
            } else baseEff
        }

        if (params.showClock) {
            if (resolved.hasExternalDate) {
                val effectiveBgOpacity = if (params.showBackground) params.bgOpacity else 0f
                val glanceDrawn = AtAGlanceRenderer.drawAuto(
                    canvas = canvas,
                    centerX = resolved.dateCenterX,
                    topY = resolved.dateTopY,
                    config = clockRenderCfg,
                    snapshot = snapshot,
                    density = params.density,
                    dateSizeSp = resolved.dateSizeSp,
                    maxScreenWidthPx = realW,
                    wallpaperBitmap = if (params.showBackground && !showOneUiHeroBackdrop) wp else null,
                    screenW = realW,
                    screenH = realH,
                    wallpaperZoom = params.wallpaperZoom,
                    bgOpacity = if (showOneUiHeroBackdrop) 0f else effectiveBgOpacity,
                    fallbackColors = params.fallbackWallpaperColors,
                    suppressMedia = drawMediaActive
                )
                dateBoundsRect = RectF(
                    resolved.dateCenterX - glanceDrawn.widthPx / 2f,
                    resolved.dateTopY,
                    resolved.dateCenterX + glanceDrawn.widthPx / 2f,
                    resolved.dateTopY + glanceDrawn.heightPx
                )
            }

            if (timeStr.isNotEmpty()) {
                val (renderRes, elevate) = ClockEngine.renderForPreview(canvas, clockStyle, frameCtx, clockRenderCfg)
                localBounds.set(renderRes.boundsOnScreen)
                elevatedAboveSubject = elevate
            }
        }

        if (params.showSubject && params.showClock && params.isDepthEnabled && !elevatedAboveSubject && notifP < 0.2f) {
            drawSubjectCutout()
        }

        if (params.showClock && timeStr.isNotEmpty()) {
            val overlayRes = ClockEngine.renderPreviewOverlay(canvas, clockStyle, frameCtx, clockRenderCfg)
            if (overlayRes != null) {
                localBounds.union(overlayRes.boundsOnScreen)
            }
        }

        outClockBounds?.set(localBounds)

        var hitLayoutOut = NotificationHitLayout()
        val previewNotifs = params.previewNotifications
        val notifDrawConfig = cfg.copy(
            notificationStyle = resolved.effectiveNotifStyleOverride?.id ?: cfg.notificationStyle,
            notificationPillMode = resolved.effectivePillMode
        )
        val effNotifDrawStyle = NotificationStyle.fromId(notifDrawConfig.notificationStyle)
        if (!previewNotifs.isNullOrEmpty() && params.showClock && heroPosterP < 0.72f &&
            (params.isPreviewMode || (effNotifDrawStyle != NotificationStyle.STOCK && effNotifDrawStyle != NotificationStyle.HIDDEN))
        ) {
            val effClockRect = if (!localBounds.isEmpty) localBounds else resolved.clockBoundsEst
            val effDateRect = dateBoundsRect ?: resolved.dateBoundsEst
            val notifPlacement = if (cfg.notificationY >= 0f || (drawMediaActive && resolved.notifHeightPx > 0f)) {
                NotifPlacementResult(resolved.notifTopY, resolved.notifFitsWithoutOverlap)
            } else {
                resolveNonOverlappingNotifTopPx(
                    notifHeightPx = resolved.notifHeightPx,
                    maxBottomPx = resolved.notifMaxBottomPx,
                    density = params.density,
                    clockTopPx = effClockRect.top,
                    clockBottomPx = effClockRect.bottom,
                    dateTopPx = effDateRect?.top ?: -1f,
                    dateBottomPx = effDateRect?.bottom ?: -1f,
                    isCollapsingStyle = resolved.notifIsCollapsingMode,
                    clockRect = effClockRect,
                    dateRect = effDateRect,
                    centerInFreeSpace = (notifStyle == NotificationStyle.CAPSULE_PILLS ||
                        notifStyle == NotificationStyle.FLUID_STEPPED ||
                        notifStyle == NotificationStyle.GROUPED_CARDS ||
                        notifStyle == NotificationStyle.STOCK)
                )
            }

            val effectiveBgOpacity = if (params.showBackground) params.bgOpacity else 0f
            val collapseRatio = if (resolved.targetCollapseProgress > 0.01f) {
                (notifP / resolved.targetCollapseProgress).coerceIn(0f, 1f)
            } else 1f
            val gatedPeekAlpha = if (resolved.shouldCollapseClock && collapseRatio < 0.78f) {
                params.previewPeekAlpha * M3NotifPhysicsMath.windowedProgress(collapseRatio, 0.15f, 0.78f)
            } else {
                params.previewPeekAlpha
            }

            hitLayoutOut = NotificationKitRenderer.draw(
                canvas = canvas,
                groups = previewNotifs,
                config = notifDrawConfig,
                screenW = realW,
                screenH = realH,
                topY = notifPlacement.topY,
                maxBottomY = resolved.notifMaxBottomPx,
                density = params.density,
                nowMillis = frameNow,
                wallpaperBitmap = if (params.showBackground) wp else null,
                wallpaperZoom = params.wallpaperZoom,
                bgOpacity = effectiveBgOpacity,
                fallbackColors = params.fallbackWallpaperColors,
                expandedGroupId = params.previewExpandedGroupId,
                collapsingGroupId = params.previewCollapsingGroupId,
                expandProgress = params.previewExpandProgress,
                peekGroupId = params.previewPeekGroupId ?: params.previewClosingPeekGroupId,
                peekProgress = params.previewPeekProgress,
                isNightMode = NotificationKitRenderer.isSystemNightMode(context),
                clockAvoidRect = effClockRect,
                alphaScale = (1f - heroPosterP * 1.6f).coerceIn(0f, 1f),
                peekAlphaScale = gatedPeekAlpha,
                dateAvoidRect = effDateRect,
                isPreviewMode = params.isPreviewMode,
                offsetX = resolved.notifCenterX - (realW / 2f)
            )
            notifBounds.set(hitLayoutOut.totalBounds)
        }

        if (params.showNotificationShelfGuide && params.notificationShelfTop > 0f && localBounds.bottom > params.notificationShelfTop) {
            val notificationPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(200, 255, 183, 77)
                strokeWidth = 3f
                pathEffect = DashPathEffect(floatArrayOf(20f, 20f), 0f)
            }
            canvas.drawLine(
                16f * params.density, params.notificationShelfTop,
                realW - (16f * params.density), params.notificationShelfTop,
                notificationPaint
            )
        }

        if (params.showUdfps && params.udfpsRadius > 0f && params.udfpsX > 0f) {
            val ur = params.udfpsRadius
            val ux = params.udfpsX
            val uy = params.udfpsY
            val buf = ur * LockscreenLayoutSpec.UDFPS_HIT_BUFFER_RATIO
            val overlapping = !localBounds.isEmpty &&
                (ux in (localBounds.left - buf)..(localBounds.right + buf)) &&
                (uy in (localBounds.top - buf)..(localBounds.bottom + buf))
            val udfpsPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                setStyle(Paint.Style.STROKE)
                strokeWidth = (if (overlapping) 2.5f else 1.5f) * params.density
                color = if (overlapping) Color.argb(230, 255, 82, 82) else Color.argb(100, 255, 255, 255)
                pathEffect = DashPathEffect(floatArrayOf(15f, 15f), 0f)
            }
            canvas.drawCircle(ux, uy, ur, udfpsPaint)
        }

        val mediaBounds = RectF()
        var mediaHitOut = MediaHitLayout()
        val mediaDrawRect = params.mediaOverrideRect ?: resolved.mediaRect
        if (drawMediaActive && params.showClock && !mediaDrawRect.isEmpty) {
            val elapsedSec = (frameNow % 3600_000L) / 1000f
            mediaHitOut = LockscreenMediaKitRenderer.draw(
                canvas = canvas,
                snapshot = mediaSnap!!,
                config = cfg,
                screenW = realW,
                screenH = realH,
                density = params.density,
                cardRect = mediaDrawRect,
                preset = MediaSizePreset.fromId(resolved.effectiveMediaPreset),
                artRotationDeg = params.mediaArtRotationDeg,
                wavePhaseRad = params.mediaWavePhase,
                marqueeElapsedSec = elapsedSec,
                wallpaperBitmap = if (params.showBackground) wp else null,
                wallpaperZoom = params.wallpaperZoom,
                scrubOverridePosMs = params.mediaScrubbingPositionMs,
                isNightMode = NotificationKitRenderer.isSystemNightMode(context),
                showResizeOverlay = params.showMediaResizeOverlay && heroPosterP < 0.05f,
                isHeroPoster = heroPosterP > 0.28f
            )
            mediaBounds.set(mediaHitOut.totalBounds)
        }

        canvas.restore()
        return LockscreenSceneDrawResult(
            clockBoundsOnScreen = localBounds,
            elevatedAboveSubject = elevatedAboveSubject,
            notificationBoundsOnScreen = notifBounds,
            notificationHitLayout = hitLayoutOut,
            mediaBoundsOnScreen = mediaBounds,
            mediaHitLayout = mediaHitOut
        )
    }

    fun createNotificationFrostBitmap(src: Bitmap): Bitmap {
        val targetW = 240
        val targetH = ((src.height.toFloat() / src.width.coerceAtLeast(1)) * targetW)
            .roundToInt().coerceIn(130, 520)
        val small = Bitmap.createScaledBitmap(src, targetW, targetH, true)
        fastBoxBlurInPlace(small, radius = 8, passes = 2)

        val boosted = Bitmap.createBitmap(small.width, small.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(boosted)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.38f) })
        }
        canvas.drawBitmap(small, 0f, 0f, paint)
        small.recycle()
        return boosted
    }

    fun createNotificationAmbientBitmap(src: Bitmap): Bitmap {
        val targetW = BackdropSpec.XPOSED_AMBIENT_WIDTH
        val targetH = ((src.height.toFloat() / src.width.coerceAtLeast(1)) * targetW)
            .roundToInt().coerceIn(64, 240)
        val small = Bitmap.createScaledBitmap(src, targetW, targetH, true)
        fastBoxBlurInPlace(small, radius = BackdropSpec.XPOSED_AMBIENT_RADIUS, passes = 3)

        val boosted = Bitmap.createBitmap(small.width, small.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(boosted)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.35f) })
        }
        canvas.drawBitmap(small, 0f, 0f, paint)
        small.recycle()
        return boosted
    }

    fun createBlurredBackdrop(
        src: Bitmap,
        style: BackdropStyle = BackdropStyle.BLUR_BACKGROUND
    ): Bitmap {
        if (style == BackdropStyle.OFF) {
            return Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        }
        val targetW = if (style == BackdropStyle.BLUR_BACKGROUND) {
            BackdropSpec.XPOSED_BLUR_WIDTH
        } else {
            BackdropSpec.XPOSED_AMBIENT_WIDTH
        }
        val radius = if (style == BackdropStyle.BLUR_BACKGROUND) {
            BackdropSpec.XPOSED_BLUR_RADIUS
        } else {
            BackdropSpec.XPOSED_AMBIENT_RADIUS
        }
        val targetH = ((src.height.toFloat() / src.width.coerceAtLeast(1)) * targetW)
            .roundToInt().coerceIn(96, 420)
        val small = Bitmap.createScaledBitmap(src, targetW, targetH, true)
        fastBoxBlurInPlace(small, radius = radius, passes = 3)

        if (style == BackdropStyle.BLUR_BACKGROUND && BackdropSpec.BLUR_BG_SATURATION != 1f) {
            val saturated = Bitmap.createBitmap(small.width, small.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(saturated)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(
                    ColorMatrix().apply { setSaturation(BackdropSpec.BLUR_BG_SATURATION) }
                )
            }
            canvas.drawBitmap(small, 0f, 0f, paint)
            small.recycle()
            return saturated
        }
        return small
    }

    private fun fastBoxBlurInPlace(bmp: Bitmap, radius: Int, passes: Int) {
        val w = bmp.width
        val h = bmp.height
        val pix = IntArray(w * h)
        val tmp = IntArray(w * h)
        bmp.getPixels(pix, 0, w, 0, 0, w, h)
        val div = radius * 2 + 1

        repeat(passes) {
            for (y in 0 until h) {
                val row = y * w
                var rSum = 0; var gSum = 0; var bSum = 0
                for (i in -radius..radius) {
                    val c = pix[row + i.coerceIn(0, w - 1)]
                    rSum += (c shr 16) and 0xFF
                    gSum += (c shr 8) and 0xFF
                    bSum += c and 0xFF
                }
                for (x in 0 until w) {
                    tmp[row + x] = Color.argb(255, rSum / div, gSum / div, bSum / div)
                    val addIdx = (x + radius + 1).coerceAtMost(w - 1)
                    val remIdx = (x - radius).coerceAtLeast(0)
                    val cAdd = pix[row + addIdx]
                    val cRem = pix[row + remIdx]
                    rSum += ((cAdd shr 16) and 0xFF) - ((cRem shr 16) and 0xFF)
                    gSum += ((cAdd shr 8) and 0xFF) - ((cRem shr 8) and 0xFF)
                    bSum += (cAdd and 0xFF) - (cRem and 0xFF)
                }
            }
            for (x in 0 until w) {
                var rSum = 0; var gSum = 0; var bSum = 0
                for (i in -radius..radius) {
                    val c = tmp[i.coerceIn(0, h - 1) * w + x]
                    rSum += (c shr 16) and 0xFF
                    gSum += (c shr 8) and 0xFF
                    bSum += c and 0xFF
                }
                for (y in 0 until h) {
                    pix[y * w + x] = Color.argb(255, rSum / div, gSum / div, bSum / div)
                    val addIdx = (y + radius + 1).coerceAtMost(h - 1)
                    val remIdx = (y - radius).coerceAtLeast(0)
                    val cAdd = tmp[addIdx * w + x]
                    val cRem = tmp[remIdx * w + x]
                    rSum += ((cAdd shr 16) and 0xFF) - ((cRem shr 16) and 0xFF)
                    gSum += ((cAdd shr 8) and 0xFF) - ((cRem shr 8) and 0xFF)
                    bSum += (cAdd and 0xFF) - (cRem and 0xFF)
                }
            }
        }
        bmp.setPixels(pix, 0, w, 0, 0, w, h)
    }
}
