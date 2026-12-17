package com.android.CaveArt

import android.graphics.Bitmap
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.RenderNode
import android.graphics.Typeface
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.android.CaveArt.lockscreenkit.*
import com.android.CaveArt.layer.DepthBlendStyle
import com.android.CaveArt.layer.LayerType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Composable
fun ClockStudioPreviewCard(
    state: ClockStudioState,
    wallpaper: Wallpaper,
    viewModel: WallpaperViewModel,
    isMlLoading: Boolean,
    displayGeometry: NativeDisplayGeometry,
    previewOriginal: Bitmap?,
    previewMask: Bitmap?,
    timeString: String,
    dateText: String,
    customTypeface: Typeface,
    collisionMapArray: FloatArray?,
    focusedLayerType: LayerType?,
    sharedElementModifier: Modifier = Modifier,
    atGlanceRefreshTick: Int = 0,
    showNotificationPreview: Boolean = false,
    showMediaPreview: Boolean = true,
    isEditingNotifications: Boolean = false,
    isClockSelected: Boolean = true,
    isMediaSelected: Boolean = false,
    onDateClick: () -> Unit,
    onClockClick: () -> Unit,
    onNotificationsClick: () -> Unit = {},
    onMediaClick: () -> Unit = {}
) {
    val context = LocalContext.current
    val view = LocalView.current
    val realW = displayGeometry.widthPx
    val realH = displayGeometry.heightPx
    val densityVal = displayGeometry.density
    val statusBarPxInt = displayGeometry.statusBarHeightPx.toInt()
    val navBarPxInt = displayGeometry.navBarHeightPx.toInt()
    val navBarDp = displayGeometry.navBarHeightPx / densityVal
    val minSafeYDp = LockscreenSceneRenderer.computeMinSafeTopDp(displayGeometry.statusBarHeightPx, densityVal)
    val magneticSnapThresholdDp = (realW * LockscreenLayoutSpec.MAGNETIC_SNAP_WIDTH_RATIO) / densityVal
    val cardCornerRadiusDp = (displayGeometry.physicalCornerRadiusPx / densityVal).coerceAtLeast(0f)

    var isDraggingClock by remember { mutableStateOf(false) }
    var isDraggingDate by remember { mutableStateOf(false) }
    var isDraggingNotifs by remember { mutableStateOf(false) }
    var isDraggingMedia by remember { mutableStateOf(false) }
    var isResizingMedia by remember { mutableStateOf(false) }
    val latestIsEditingNotifs by rememberUpdatedState(isEditingNotifications)

    val activeStyle = remember(state.lockscreenConfig.styleId) {
        ClockEngine.getStyle(state.lockscreenConfig.styleId)
    }
    val latestStyle by rememberUpdatedState(activeStyle)
    val latestTime by rememberUpdatedState(timeString)
    val latestDate by rememberUpdatedState(dateText)
    val latestTypeface by rememberUpdatedState(customTypeface)

    val notifStyle = NotificationStyle.fromId(state.lockscreenConfig.notificationStyle)
    val previewNotifGroups = remember(showNotificationPreview) {
        if (showNotificationPreview) NotificationKitSampleProvider.getSamples() else null
    }
    val currentNotifStyleId = state.lockscreenConfig.notificationStyle
    var previewExpandedGroupId by remember(showNotificationPreview, currentNotifStyleId) { mutableStateOf<String?>(null) }
    var previewCollapsingGroupId by remember(showNotificationPreview, currentNotifStyleId) { mutableStateOf<String?>(null) }
    val animatedExpandProgress by animateFloatAsState(
        targetValue = if (previewExpandedGroupId != null) 1f else 0f,
        animationSpec = spring(
            dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING,
            stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
        ),
        finishedListener = { v -> if (v == 0f) previewCollapsingGroupId = null },
        label = "previewNotifExpand"
    )
    var previewPeekGroupId by remember(showNotificationPreview, currentNotifStyleId) { mutableStateOf<String?>(null) }
    var previewClosingPeekGroupId by remember(showNotificationPreview, currentNotifStyleId) { mutableStateOf<String?>(null) }
    val animatedPeekProgress by animateFloatAsState(
        targetValue = if (previewPeekGroupId != null) 1f else 0f,
        animationSpec = spring(
            dampingRatio = 0.78f,
            stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
        ),
        finishedListener = { v -> if (v == 0f) previewClosingPeekGroupId = null },
        label = "previewNotifPeek"
    )
    val animatedPeekAlpha by animateFloatAsState(
        targetValue = if (previewPeekGroupId != null) 1f else 0f,
        animationSpec = spring(
            dampingRatio = M3MotionTokens.DEFAULT_EFFECTS_DAMPING,
            stiffness = M3MotionTokens.DEFAULT_EFFECTS_STIFFNESS
        ),
        label = "previewNotifPeekAlpha"
    )
    val glanceSnapshot = remember(state.lockscreenConfig, dateText, timeString, atGlanceRefreshTick) {
        AtAGlanceDataCollector.collect(context, state.lockscreenConfig)
    }
    val mediaStyle = LockscreenMediaStyle.fromId(state.lockscreenConfig.lockscreenMediaStyle)
    var sampleTrackIdx by remember { mutableIntStateOf(0) }
    var previewMediaPlaying by remember { mutableStateOf(true) }
    var previewMediaFav by remember { mutableStateOf(true) }
    var previewMediaScrubMs by remember { mutableStateOf<Long?>(null) }
    val effPreviewMediaPreset = LockscreenMediaKitRenderer.resolveSizePreset(state.lockscreenConfig)
    var isHeroPosterOpen by remember(mediaStyle, effPreviewMediaPreset, showMediaPreview) { mutableStateOf(false) }
    val animatedMediaExpand by animateFloatAsState(
        targetValue = if (mediaStyle != LockscreenMediaStyle.DISABLED && effPreviewMediaPreset == MediaSizePreset.PILL && isHeroPosterOpen) 1f else 0f,
        animationSpec = spring(
            dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING,
            stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
        ),
        label = "previewHeroPosterExpand"
    )
    var mediaResizeOverrideRect by remember { mutableStateOf<RectF?>(null) }
    val animMediaL = remember { Animatable(0f) }
    val animMediaT = remember { Animatable(0f) }
    val animMediaR = remember { Animatable(0f) }
    val animMediaB = remember { Animatable(0f) }
    var hasAnimatedMediaRect by remember { mutableStateOf(false) }
    val previewMediaSnapshot = remember(mediaStyle, showMediaPreview, sampleTrackIdx, previewMediaPlaying, previewMediaFav) {
        if (!showMediaPreview || mediaStyle == LockscreenMediaStyle.DISABLED) null
        else NotificationKitSampleProvider.getMediaSamples(sampleTrackIdx).copy(
            isPlaying = previewMediaPlaying,
            isFavorite = previewMediaFav
        )
    }
    val latestSnapshot by rememberUpdatedState(glanceSnapshot)
    val previewMeasureContext = remember(realW, realH, densityVal, customTypeface, timeString, dateText) {
        ClockMeasureContext(
            context = context,
            screenW = realW,
            screenH = realH,
            density = densityVal,
            typeface = customTypeface,
            timeString = timeString.ifEmpty { "00:00" },
            dateString = dateText.ifEmpty { "Wednesday, 14 October" }
        )
    }
    val solvedPreviewLayout = remember(
        showNotificationPreview,
        state.lockscreenConfig,
        previewNotifGroups,
        previewPeekGroupId,
        animatedPeekProgress,
        previewExpandedGroupId,
        previewCollapsingGroupId,
        animatedExpandProgress,
        glanceSnapshot,
        timeString,
        customTypeface,
        collisionMapArray,
        state.udfpsY.floatValue,
        state.udfpsRadius.floatValue,
        previewMediaSnapshot,
        animatedMediaExpand,
        mediaResizeOverrideRect
    ) {
        LockscreenLayoutSolver.solve(
            context = context,
            config = state.lockscreenConfig,
            screenW = realW,
            screenH = realH,
            density = densityVal,
            statusBarPadPx = statusBarPxInt,
            navBarPadPx = navBarPxInt,
            typeface = customTypeface,
            snapshot = glanceSnapshot,
            groups = if (showNotificationPreview) previewNotifGroups.orEmpty() else emptyList(),
            peekGroupId = previewPeekGroupId,
            peekProgress = animatedPeekProgress,
            expandedGroupId = previewExpandedGroupId ?: previewCollapsingGroupId,
            expandProgress = animatedExpandProgress,
            udfpsY = state.udfpsY.floatValue,
            udfpsRadius = state.udfpsRadius.floatValue,
            collisionMap = collisionMapArray,
            isPreviewMode = true,
            mediaSnapshot = previewMediaSnapshot,
            mediaExpandProgress = animatedMediaExpand,
            mediaOverrideRect = mediaResizeOverrideRect
        )
    }
    LaunchedEffect(solvedPreviewLayout.effectivePillMode) {
        if (!solvedPreviewLayout.effectivePillMode) {
            previewPeekGroupId = null
            previewClosingPeekGroupId = null
        } else {
            previewExpandedGroupId = null
            previewCollapsingGroupId = null
        }
    }
    val solvedMediaRect = solvedPreviewLayout.mediaRect
    LaunchedEffect(
        solvedMediaRect.left,
        solvedMediaRect.top,
        solvedMediaRect.right,
        solvedMediaRect.bottom,
        mediaResizeOverrideRect,
        isDraggingMedia,
        isResizingMedia
    ) {
        val snapTarget = mediaResizeOverrideRect ?: solvedMediaRect
        if (solvedMediaRect.isEmpty && mediaResizeOverrideRect == null) {
            hasAnimatedMediaRect = false
        } else if (!hasAnimatedMediaRect || isDraggingMedia || isResizingMedia || mediaResizeOverrideRect != null) {
            animMediaL.snapTo(snapTarget.left)
            animMediaT.snapTo(snapTarget.top)
            animMediaR.snapTo(snapTarget.right)
            animMediaB.snapTo(snapTarget.bottom)
            hasAnimatedMediaRect = true
        } else {
            val spec = spring<Float>(
                dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING,
                stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
            )
            kotlinx.coroutines.coroutineScope {
                launch { animMediaL.animateTo(solvedMediaRect.left, spec) }
                launch { animMediaT.animateTo(solvedMediaRect.top, spec) }
                launch { animMediaR.animateTo(solvedMediaRect.right, spec) }
                launch { animMediaB.animateTo(solvedMediaRect.bottom, spec) }
            }
        }
    }
    val targetNotifProgress = if (mediaStyle != LockscreenMediaStyle.DISABLED || (showNotificationPreview && !previewNotifGroups.isNullOrEmpty())) {
        solvedPreviewLayout.targetCollapseProgress
    } else {
        0f
    }
    val animatedNotifProgress by animateFloatAsState(
        targetValue = targetNotifProgress,
        animationSpec = spring(
            dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING,
            stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
        ),
        label = "previewNotifCollapse"
    )
    val latestNotifGroups by rememberUpdatedState(previewNotifGroups)
    val latestShowNotifPreview by rememberUpdatedState(showNotificationPreview)
    val latestNotifCollapseP by rememberUpdatedState(targetNotifProgress)
    val latestSolvedLayout by rememberUpdatedState(solvedPreviewLayout)



    val effectivePreviewCollapse = max(animatedNotifProgress, animatedMediaExpand)
    var mediaWavePhase by remember { mutableFloatStateOf(0f) }
    var mediaArtRotationDeg by remember { mutableFloatStateOf(0f) }
    val needsContinuous = activeStyle.needsContinuousFrames(state.lockscreenConfig, effectivePreviewCollapse) ||
        (mediaStyle != LockscreenMediaStyle.DISABLED && previewMediaPlaying)
    var animFrameMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(needsContinuous, isMlLoading, previewMediaPlaying) {
        if (needsContinuous && !isMlLoading) {
            var lastNs = 0L
            while (true) {
                withFrameNanos { frameNs ->
                    animFrameMillis = System.currentTimeMillis()
                    if (lastNs != 0L && previewMediaPlaying) {
                        val dt = ((frameNs - lastNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                        mediaArtRotationDeg = (mediaArtRotationDeg + 18f * dt) % 360f
                        mediaWavePhase = (mediaWavePhase + 3.8f * dt) % (2.0 * PI).toFloat()
                    }
                    lastNs = frameNs
                }
            }
        }
    }

    val sharedPathBounds = remember { RectF() }
    val sharedNotifBounds = remember { RectF() }
    val sharedNotifHitRef = remember { arrayOf(NotificationHitLayout()) }
    val sharedMediaHitRef = remember { arrayOf(MediaHitLayout()) }

    val hardwareRenderNode = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            RenderNode("LockscreenPreviewHardwareNode").apply {
                setHasOverlappingRendering(false)
                clipToBounds = false
            }
        } else null
    }

    val measureContext = previewMeasureContext

    LaunchedEffect(
        state.lockscreenConfig.clockX,
        state.lockscreenConfig.clockY,
        state.lockscreenConfig.dateAttached,
        state.lockscreenConfig.atGlanceEnabled,
        state.lockscreenConfig.atGlanceStyle,
        state.lockscreenConfig.styleId,
        state.lockscreenConfig.scale,
        state.lockscreenConfig.styleFloats,
        state.lockscreenConfig,
        state.dateSize.floatValue,
        glanceSnapshot,
        timeString,
        customTypeface
    ) {
        val cfg = state.lockscreenConfig
        val clamped = LockscreenSceneRenderer.clampConfigToScreen(
            context = context,
            cfg = cfg,
            screenW = realW,
            screenH = realH,
            density = densityVal,
            statusBarPadPx = statusBarPxInt,
            navBarPadPx = navBarPxInt,
            resolveDetachedOverlap = false,
            snapshotOverride = glanceSnapshot,
            udfpsY = state.udfpsY.floatValue,
            udfpsRadius = state.udfpsRadius.floatValue
        )
        if (abs(clamped.clockX - cfg.clockX) > 0.01f ||
            abs(clamped.dateX - cfg.dateX) > 0.01f ||
            abs(clamped.dateY - cfg.dateY) > 0.01f
        ) {
            state.updateConfig {
                it.copy(clockX = clamped.clockX, dateX = clamped.dateX, dateY = clamped.dateY)
            }
        }
    }

    val datePhysicsSpringY = remember { Animatable(state.lockscreenConfig.dateY) }
    val latestDateX by rememberUpdatedState(state.lockscreenConfig.dateX)
    val latestDateY by rememberUpdatedState(state.lockscreenConfig.dateY)

    LaunchedEffect(
        isDraggingDate,
        isDraggingClock,
        state.lockscreenConfig.dateAttached,
        state.lockscreenConfig.atGlanceEnabled,
        state.lockscreenConfig.atGlanceStyle,
        state.lockscreenConfig.clockX,
        state.lockscreenConfig.clockY,
        state.lockscreenConfig.styleId,
        state.lockscreenConfig.scale,
        state.lockscreenConfig.styleFloats,
        state.lockscreenConfig.styleStrings,
        state.dateSize.floatValue,
        glanceSnapshot,
        customTypeface,
        timeString
    ) {
        val cfg = state.lockscreenConfig
        if (activeStyle.datePolicy(cfg) == ClockDatePolicy.EXTERNAL_STANDARD &&
            cfg.atGlanceEnabled && !cfg.dateAttached && !isDraggingDate && !isDraggingClock
        ) {
            val glanceM = AtAGlanceRenderer.measure(cfg, glanceSnapshot, densityVal, state.dateSize.floatValue, realW)
            val dateWDp = glanceM.widthPx / densityVal
            val dateHDp = glanceM.heightPx / densityVal
            val curDateX = latestDateX
            val curDateY = latestDateY
            val halfScreenDp = realW / densityVal / 2f

            val measured = activeStyle.measure(measureContext, cfg)
            val clockWDp = measured.contentWidthPx / densityVal
            val clockHDp = measured.contentHeightPx / densityVal
            val fallbackLeft = halfScreenDp + cfg.clockX - (clockWDp / 2f)
            val fallbackRight = fallbackLeft + clockWDp
            val fallbackTop = cfg.clockY
            val fallbackBottom = fallbackTop + clockHDp

            val hasDrawn = sharedPathBounds.width() > 0f && sharedPathBounds.height() > 0f
            val clockLeft = if (hasDrawn) min(sharedPathBounds.left / densityVal, fallbackLeft) else fallbackLeft
            val clockRight = if (hasDrawn) max(sharedPathBounds.right / densityVal, fallbackRight) else fallbackRight
            val clockTop = if (hasDrawn) min(sharedPathBounds.top / densityVal, fallbackTop) else fallbackTop
            val clockBottom = if (hasDrawn) max(sharedPathBounds.bottom / densityVal, fallbackBottom) else fallbackBottom
            val maxDateSafeYDp = ((realH / densityVal) - navBarDp - dateHDp - LockscreenLayoutSpec.EDITOR_BOTTOM_SAFE_DP)
                .coerceAtLeast(minSafeYDp)

            val resolvedY = LockscreenSceneRenderer.resolveDetachedOverlapTargetYDp(
                dateLeftDp = halfScreenDp + curDateX - (dateWDp / 2f),
                dateTopDp = curDateY,
                dateWidthDp = dateWDp,
                dateHeightDp = dateHDp,
                clockLeftDp = clockLeft,
                clockTopDp = clockTop,
                clockWidthDp = clockRight - clockLeft,
                clockHeightDp = clockBottom - clockTop,
                minSafeTopDp = minSafeYDp,
                maxSafeDateYDp = maxDateSafeYDp
            )

            if (resolvedY != null && abs(curDateY - resolvedY) > 1.0f) {
                datePhysicsSpringY.snapTo(curDateY)
                datePhysicsSpringY.animateTo(
                    targetValue = resolvedY,
                    animationSpec = spring(
                        dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING,
                        stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
                    )
                ) {
                    state.updateConfig { it.copy(dateY = value) }
                }
            }
        }
    }

    val gestureModifier = if (!isMlLoading) {
        Modifier.pointerInput(realW, realH) {
            var rawClockX = state.lockscreenConfig.clockX
            var rawClockY = state.lockscreenConfig.clockY
            var rawNotifClockX = state.lockscreenConfig.notifClockX
            var rawNotifClockY = state.lockscreenConfig.notifClockY
            var rawDateX = state.lockscreenConfig.dateX
            var rawDateY = state.lockscreenConfig.dateY
            var rawNotifX = state.lockscreenConfig.notificationX
            var rawNotifY = state.lockscreenConfig.notificationY
            var rawMediaX = state.lockscreenConfig.lockscreenMediaX
            var rawMediaY = state.lockscreenConfig.lockscreenMediaY
            var rawMediaScale = state.lockscreenConfig.lockscreenMediaScale
            var resizeStartP = 0f
            var resizeTotalDx = 0f
            var resizeTotalDy = 0f
            var resizeAnchorCx = realW * 0.5f
            var resizeAnchorBottom = realH * 0.7f
            var lastSnappedPresetId = -1

            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true)
                if (down.isConsumed) return@awaitEachGesture
                val timeStart = System.currentTimeMillis()
                var dragged = false

                val styleAtDown = latestStyle
                val cfgAtDown = state.lockscreenConfig
                val previewScale = size.width / realW
                val tapNativeX = down.position.x / previewScale
                val tapNativeY = down.position.y / previewScale
                val notifHitPad = 12f * densityVal

                val mediaHitAtDown = sharedMediaHitRef[0].targets.firstOrNull {
                    it.bounds.contains(tapNativeX, tapNativeY)
                }
                val mediaCardBoundsAtDown = sharedMediaHitRef[0].cardBounds
                val mediaHitPad = 10f * densityVal
                val hitMediaCard = !mediaCardBoundsAtDown.isEmpty &&
                    tapNativeX in (mediaCardBoundsAtDown.left - mediaHitPad)..(mediaCardBoundsAtDown.right + mediaHitPad) &&
                    tapNativeY in (mediaCardBoundsAtDown.top - mediaHitPad)..(mediaCardBoundsAtDown.bottom + mediaHitPad)
                val hitMediaControl = mediaHitAtDown != null || hitMediaCard

                val hitNotifications = !hitMediaControl &&
                    latestShowNotifPreview &&
                    !sharedNotifBounds.isEmpty &&
                    tapNativeX in (sharedNotifBounds.left - notifHitPad)..(sharedNotifBounds.right + notifHitPad) &&
                    tapNativeY in (sharedNotifBounds.top - notifHitPad)..(sharedNotifBounds.bottom + notifHitPad)

                val externalDateActive = styleAtDown.datePolicy(cfgAtDown) == ClockDatePolicy.EXTERNAL_STANDARD && cfgAtDown.atGlanceEnabled
                val glanceM = AtAGlanceRenderer.measure(cfgAtDown, latestSnapshot, densityVal, state.dateSize.floatValue, realW)

                val scaledDateTop = (cfgAtDown.dateY * densityVal) * previewScale
                val scaledDateBottom = ((cfgAtDown.dateY * densityVal) + glanceM.heightPx) * previewScale
                val scaledDateCenterX = ((realW / 2f) + cfgAtDown.dateX * densityVal) * previewScale
                val scaledDateHalfW = (glanceM.widthPx / 2f) * previewScale
                val hitPad = LockscreenLayoutSpec.DATE_HIT_PAD_DP * densityVal * previewScale

                val hitDate = !hitNotifications && externalDateActive &&
                    down.position.y in (scaledDateTop - hitPad)..(scaledDateBottom + hitPad) &&
                    down.position.x in (scaledDateCenterX - scaledDateHalfW - hitPad)..(scaledDateCenterX + scaledDateHalfW + hitPad)
                val tappedIntegratedDate = !hitNotifications && !hitDate &&
                    styleAtDown.datePolicy(cfgAtDown) == ClockDatePolicy.INTEGRATED_BY_STYLE &&
                    !sharedPathBounds.isEmpty &&
                    tapNativeX in sharedPathBounds.left..sharedPathBounds.right &&
                    tapNativeY in (sharedPathBounds.bottom - 68f * densityVal)..(sharedPathBounds.bottom + 8f * densityVal)
                val activeDrag = when {
                    hitMediaControl -> "MEDIA"
                    hitNotifications -> "NOTIFS"
                    hitDate -> "DATE"
                    else -> "CLOCK"
                }

                val curSolvedAtDown = latestSolvedLayout
                var wasInNotifClockBranch = latestShowNotifPreview &&
                    NotificationStyle.fromId(cfgAtDown.notificationStyle).collapsesClockWhenNotifsPresent &&
                    latestNotifCollapseP > 0.05f
                var wasNotifBelowClockAtDown = curSolvedAtDown.customClockAboveBlock ||
                    NotificationStyle.fromId(cfgAtDown.notificationStyle).collapsesClockWhenNotifsPresent
                rawClockX = cfgAtDown.clockX
                rawClockY = cfgAtDown.clockY
                rawNotifClockX = if (cfgAtDown.notifClockY >= 0f || abs(cfgAtDown.notifClockX) > 0.01f) {
                    cfgAtDown.notifClockX
                } else {
                    ((curSolvedAtDown.clockCenterX) - (realW / 2f)) / densityVal
                }
                rawNotifClockY = if (cfgAtDown.notifClockY >= 0f) {
                    cfgAtDown.notifClockY
                } else {
                    curSolvedAtDown.clockTopY / densityVal
                }
                rawDateX = cfgAtDown.dateX
                rawDateY = cfgAtDown.dateY
                rawMediaX = cfgAtDown.lockscreenMediaX
                rawMediaY = if (cfgAtDown.lockscreenMediaY >= 0f) {
                    cfgAtDown.lockscreenMediaY
                } else if (!mediaCardBoundsAtDown.isEmpty) {
                    mediaCardBoundsAtDown.top / densityVal
                } else {
                    (realH * 0.56f) / densityVal
                }
                rawMediaScale = cfgAtDown.lockscreenMediaScale
                val curPresetAtDown = LockscreenMediaKitRenderer.resolveSizePreset(cfgAtDown)
                resizeStartP = curPresetAtDown.id.toFloat()
                lastSnappedPresetId = curPresetAtDown.id
                resizeTotalDx = 0f
                resizeTotalDy = 0f
                if (!mediaCardBoundsAtDown.isEmpty) {
                    resizeAnchorCx = mediaCardBoundsAtDown.centerX()
                    resizeAnchorBottom = mediaCardBoundsAtDown.bottom
                } else {
                    resizeAnchorCx = realW * 0.5f
                    resizeAnchorBottom = realH * 0.72f
                }
                if (activeDrag == "MEDIA" && !isMediaSelected) {
                    onMediaClick()
                }
                rawNotifX = cfgAtDown.notificationX
                rawNotifY = if (cfgAtDown.notificationY >= 0f) {
                    cfgAtDown.notificationY
                } else if (curSolvedAtDown.notifHeightPx > 0f) {
                    curSolvedAtDown.notifTopY / densityVal
                } else if (!sharedNotifBounds.isEmpty) {
                    sharedNotifBounds.top / densityVal
                } else {
                    (realH * 0.45f) / densityVal
                }

                do {
                    val event = awaitPointerEvent()
                    val pan = event.calculatePan()
                    val zoom = event.calculateZoom()

                    if (pan.getDistance() > 2f || abs(zoom - 1f) > 0.01f) dragged = true

                    if (dragged) {
                        val curStyle = latestStyle
                        val curCfg = state.lockscreenConfig
                        val deltaNativeDpX = (pan.x / previewScale) / densityVal
                        val deltaNativeDpY = (pan.y / previewScale) / densityVal

                        if (activeDrag == "MEDIA") {
                            if (mediaHitAtDown?.kind == MediaHitKind.RESIZE_HANDLE) {
                                isResizingMedia = true
                                resizeTotalDx += pan.x / previewScale
                                resizeTotalDy += pan.y / previewScale
                                val stepPx = 92f * densityVal
                                val deltaSteps = (resizeTotalDx * 0.65f + resizeTotalDy * 0.85f) / stepPx
                                val liveP = (resizeStartP + deltaSteps).coerceIn(0f, 2f)
                                val nextPreset = when {
                                    liveP < 0.50f -> MediaSizePreset.PILL
                                    liveP <= 1.50f -> MediaSizePreset.MEDIUM
                                    else -> MediaSizePreset.BIG
                                }
                                if (nextPreset.id != lastSnappedPresetId) {
                                    lastSnappedPresetId = nextPreset.id
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    isHeroPosterOpen = false
                                    state.updateConfig {
                                        it.copy(
                                            lockscreenMediaStyle = LockscreenMediaStyle.DYNAMIC_ISLAND.id,
                                            lockscreenMediaSizePreset = nextPreset.id,
                                            lockscreenMediaExpandedOnStart = false,
                                            lockscreenMediaY = -1f
                                        )
                                    }
                                }
                                mediaResizeOverrideRect = LockscreenMediaKitRenderer.computeLiveResizedMediaRect(
                                    liveProgress = liveP,
                                    anchorCenterX = resizeAnchorCx,
                                    anchorBottomY = resizeAnchorBottom,
                                    scale = curCfg.lockscreenMediaScale,
                                    screenW = realW,
                                    screenH = realH,
                                    density = densityVal,
                                    udfpsY = state.udfpsY.floatValue,
                                    udfpsRadius = state.udfpsRadius.floatValue
                                )
                            } else if (abs(zoom - 1f) > 0.005f) {
                                rawMediaScale = (rawMediaScale * zoom).coerceIn(0.75f, 1.30f)
                                state.updateConfig { it.copy(lockscreenMediaScale = rawMediaScale) }
                            } else if (mediaHitAtDown?.kind == MediaHitKind.SEEKBAR) {
                                val sb = sharedMediaHitRef[0].seekbarBounds
                                val dur = previewMediaSnapshot?.durationMs ?: 0L
                                if (sb.width() > 1f && dur > 0L) {
                                    val latestX = (event.changes.firstOrNull()?.position?.x ?: down.position.x) / previewScale
                                    val frac = ((latestX - sb.left) / sb.width()).coerceIn(0f, 1f)
                                    previewMediaScrubMs = (dur * frac).toLong()
                                }
                            } else {
                                isDraggingMedia = true
                                rawMediaX += deltaNativeDpX
                                rawMediaY += deltaNativeDpY
                                val presetNow = LockscreenMediaKitRenderer.resolveSizePreset(curCfg)
                                val (mwPx, mhPx) = LockscreenMediaKitRenderer.measureCardSizePx(presetNow, rawMediaScale, realW, densityVal)
                                val maxShiftDp = (((realW / densityVal) - 2f * LockscreenLayoutSpec.SIDE_SAFE_MARGIN_DP - (mwPx / densityVal)) / 2f).coerceAtLeast(0f)
                                rawMediaX = rawMediaX.coerceIn(-maxShiftDp, maxShiftDp)
                                val maxBotDp = LockscreenSceneRenderer.computeNotificationsMaxBottomPx(
                                    realH, densityVal, state.udfpsY.floatValue, state.udfpsRadius.floatValue
                                ) / densityVal - 8f
                                val maxTopDp = (maxBotDp - (mhPx / densityVal)).coerceAtLeast(minSafeYDp)
                                rawMediaY = rawMediaY.coerceIn(minSafeYDp, maxTopDp)
                                state.updateConfig {
                                    it.copy(lockscreenMediaX = rawMediaX, lockscreenMediaY = rawMediaY)
                                }
                            }
                        } else if (activeDrag == "NOTIFS") {
                            if (!isDraggingNotifs) {
                                isDraggingNotifs = true
                                if (!latestIsEditingNotifs) onNotificationsClick()
                            }
                            rawNotifX += deltaNativeDpX
                            rawNotifY += deltaNativeDpY

                            val curStyleEnum = NotificationStyle.fromId(curCfg.notificationStyle)
                            val hasBigMediaNow = LockscreenMediaStyle.fromId(curCfg.lockscreenMediaStyle) != LockscreenMediaStyle.DISABLED &&
                                LockscreenMediaKitRenderer.resolveSizePreset(curCfg) == MediaSizePreset.BIG
                            val isPeekStyle = NotificationKitRenderer.isPillModeActive(curCfg, hasActiveBigMedia = hasBigMediaNow)
                            val groupsNow = latestNotifGroups
                            val maxNotifShiftDp = if (curStyleEnum == NotificationStyle.CAPSULE_PILLS) {
                                ((realW / densityVal) - 2f * LockscreenLayoutSpec.SIDE_SAFE_MARGIN_DP) * 0.45f
                            } else {
                                val nw = if (isPeekStyle && groupsNow != null) {
                                    NotificationKitRenderer.measureContentWidthPx(
                                        groupsNow, curCfg, densityVal, realW, isPreviewMode = true
                                    ) / densityVal
                                } else if (!sharedNotifBounds.isEmpty) {
                                    sharedNotifBounds.width() / densityVal
                                } else 180f
                                (((realW / densityVal) - 2f * LockscreenLayoutSpec.SIDE_SAFE_MARGIN_DP - nw) / 2f).coerceAtLeast(0f)
                            }
                            rawNotifX = rawNotifX.coerceIn(-maxNotifShiftDp, maxNotifShiftDp)

                            val solvedNow = latestSolvedLayout
                            val minBelowDp = (solvedNow.minNotifTopBelowCompactPx / densityVal).coerceAtLeast(minSafeYDp)
                            if (!wasNotifBelowClockAtDown && rawNotifY >= minBelowDp) {
                                wasNotifBelowClockAtDown = true
                            }
                            val minNotifTopDp = if (wasNotifBelowClockAtDown) {
                                minBelowDp
                            } else {
                                max(minSafeYDp, LockscreenLayoutSpec.COMPACT_DATE_TOP_DP)
                            }
                            val notifHPx = if (isPeekStyle && groupsNow != null) {
                                NotificationKitRenderer.measureTotalHeightPx(
                                    groupsNow, curCfg, densityVal, screenW = realW, isPreviewMode = true
                                )
                            } else if (!sharedNotifBounds.isEmpty) {
                                sharedNotifBounds.height()
                            } else {
                                solvedNow.notifHeightPx
                            }
                            val maxNotifTopDp = ((solvedNow.notifMaxBottomPx - notifHPx) / densityVal).coerceAtLeast(minNotifTopDp)
                            rawNotifY = rawNotifY.coerceIn(minNotifTopDp, maxNotifTopDp)

                            val clamped = LockscreenSceneRenderer.clampConfigToScreen(
                                context = context,
                                cfg = curCfg.copy(notificationX = rawNotifX, notificationY = rawNotifY),
                                screenW = realW,
                                screenH = realH,
                                density = densityVal,
                                statusBarPadPx = statusBarPxInt,
                                navBarPadPx = navBarPxInt,
                                resolveDetachedOverlap = false,
                                snapshotOverride = latestSnapshot,
                                udfpsY = state.udfpsY.floatValue,
                                udfpsRadius = state.udfpsRadius.floatValue
                            )
                            rawNotifX = clamped.notificationX
                            rawNotifY = clamped.notificationY
                            state.updateConfig { clamped }
                        } else if (activeDrag == "DATE" &&
                            curStyle.datePolicy(curCfg) == ClockDatePolicy.EXTERNAL_STANDARD &&
                            curCfg.atGlanceEnabled &&
                            !curCfg.dateAttached
                        ) {
                            isDraggingDate = true
                            rawDateX += deltaNativeDpX
                            rawDateY += deltaNativeDpY
                            val clamped = LockscreenSceneRenderer.clampConfigToScreen(
                                context = context,
                                cfg = curCfg.copy(dateX = rawDateX, dateY = rawDateY),
                                screenW = realW,
                                screenH = realH,
                                density = densityVal,
                                statusBarPadPx = statusBarPxInt,
                                navBarPadPx = navBarPxInt,
                                resolveDetachedOverlap = false,
                                snapshotOverride = latestSnapshot,
                                udfpsY = state.udfpsY.floatValue,
                                udfpsRadius = state.udfpsRadius.floatValue
                            )
                            rawDateX = clamped.dateX
                            rawDateY = clamped.dateY
                            state.updateConfig { clamped }
                        } else {
                            if (!isDraggingClock) {
                                isDraggingClock = true
                                if (latestIsEditingNotifs) onClockClick()
                            }
                            val zoomedCfg = if (abs(zoom - 1f) > 0.005f) {
                                curStyle.onPinchZoom(curCfg, zoom)
                            } else curCfg

                            val useNotifClockBranch = latestShowNotifPreview &&
                                NotificationStyle.fromId(curCfg.notificationStyle).collapsesClockWhenNotifsPresent &&
                                latestNotifCollapseP > 0.05f
                            if (useNotifClockBranch != wasInNotifClockBranch) {
                                if (useNotifClockBranch) {
                                    rawNotifClockX = rawClockX
                                    rawNotifClockY = rawClockY
                                } else {
                                    rawClockX = rawNotifClockX
                                    rawClockY = rawNotifClockY
                                }
                                wasInNotifClockBranch = useNotifClockBranch
                            }

                            if (useNotifClockBranch) {
                                rawNotifClockX += deltaNativeDpX
                                rawNotifClockY += deltaNativeDpY
                                val solvedNow = latestSolvedLayout
                                val minClkY = if (solvedNow.hasExternalDate && zoomedCfg.dateAttached) {
                                    (max(solvedNow.safeTopPx, LockscreenLayoutSpec.COMPACT_DATE_TOP_DP * densityVal) +
                                        (solvedNow.dateMeasured?.heightPx ?: 0f) +
                                        LockscreenLayoutSpec.COMPACT_DATE_CLOCK_GAP_DP * densityVal) / densityVal
                                } else {
                                    max(minSafeYDp, LockscreenLayoutSpec.COMPACT_DATE_TOP_DP)
                                }
                                val maxClkY = (solvedNow.maxNotifClockTopPx / densityVal).coerceAtLeast(minClkY)
                                rawNotifClockY = rawNotifClockY.coerceIn(minClkY, maxClkY)

                                val clamped = LockscreenSceneRenderer.clampConfigToScreen(
                                    context = context,
                                    cfg = zoomedCfg.copy(notifClockX = rawNotifClockX, notifClockY = rawNotifClockY),
                                    screenW = realW,
                                    screenH = realH,
                                    density = densityVal,
                                    statusBarPadPx = statusBarPxInt,
                                    navBarPadPx = navBarPxInt,
                                    resolveDetachedOverlap = false,
                                    snapshotOverride = latestSnapshot,
                                    udfpsY = state.udfpsY.floatValue,
                                    udfpsRadius = state.udfpsRadius.floatValue
                                )
                                rawNotifClockX = clamped.notifClockX
                                rawNotifClockY = clamped.notifClockY
                                state.updateConfig { clamped }
                            } else {
                                rawClockX += deltaNativeDpX
                                rawClockY += deltaNativeDpY
                                val solvedNow = latestSolvedLayout
                                if (latestShowNotifPreview && curCfg.notificationY >= 0f &&
                                    solvedNow.customClockAboveBlock && solvedNow.notifHeightPx > 0f
                                ) {
                                    val maxClkY = (solvedNow.maxNotifClockTopPx / densityVal).coerceAtLeast(minSafeYDp)
                                    rawClockY = rawClockY.coerceAtMost(maxClkY)
                                }
                                val clamped = LockscreenSceneRenderer.clampConfigToScreen(
                                    context = context,
                                    cfg = zoomedCfg.copy(clockX = rawClockX, clockY = rawClockY),
                                    screenW = realW,
                                    screenH = realH,
                                    density = densityVal,
                                    statusBarPadPx = statusBarPxInt,
                                    navBarPadPx = navBarPxInt,
                                    resolveDetachedOverlap = false,
                                    snapshotOverride = latestSnapshot,
                                    udfpsY = state.udfpsY.floatValue,
                                    udfpsRadius = state.udfpsRadius.floatValue
                                )
                                rawClockX = clamped.clockX
                                rawClockY = clamped.clockY
                                state.updateConfig { clamped }
                            }
                        }
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                } while (event.changes.any { it.pressed })

                previewMediaScrubMs = null
                if (isResizingMedia) {
                    mediaResizeOverrideRect = null
                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                }
                if (!dragged && (System.currentTimeMillis() - timeStart) < 300L) {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    val tapMediaHit = sharedMediaHitRef[0].targets.firstOrNull {
                        it.bounds.contains(tapNativeX, tapNativeY)
                    }
                    if (activeDrag == "MEDIA") {
                        onMediaClick()
                        val curPresetTap = LockscreenMediaKitRenderer.resolveSizePreset(state.lockscreenConfig)
                        when (tapMediaHit?.kind) {
                            MediaHitKind.PILL_BODY -> {
                                if (curPresetTap == MediaSizePreset.PILL) {
                                    isHeroPosterOpen = true
                                }
                            }
                            MediaHitKind.ARTWORK_CARD -> {
                                if (isHeroPosterOpen) {
                                    isHeroPosterOpen = false
                                }
                            }
                            MediaHitKind.PLAY_PAUSE -> previewMediaPlaying = !previewMediaPlaying
                            MediaHitKind.NEXT, MediaHitKind.PREV -> sampleTrackIdx = (sampleTrackIdx + 1) % 2
                            MediaHitKind.FAVORITE -> previewMediaFav = !previewMediaFav
                            else -> {}
                        }
                    } else if (isHeroPosterOpen) {
                        isHeroPosterOpen = false
                    } else when (activeDrag) {
                        "NOTIFS" -> {
                            val wasEditing = latestIsEditingNotifs
                            onNotificationsClick()
                            if (wasEditing) {
                                val curStyle = NotificationStyle.fromId(state.lockscreenConfig.notificationStyle)
                                val hit = sharedNotifHitRef[0].targets.firstOrNull { it.bounds.contains(tapNativeX, tapNativeY) }
                                when {
                                    hit?.kind == NotificationHitKind.ACTION_PILL -> {
                                        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                                    }
                                    latestSolvedLayout.effectivePillMode &&
                                        hit?.kind == NotificationHitKind.ICON_PEEK && hit.groupId != null -> {
                                        if (previewPeekGroupId == hit.groupId) {
                                            previewClosingPeekGroupId = hit.groupId
                                            previewPeekGroupId = null
                                        } else {
                                            previewClosingPeekGroupId = null
                                            previewPeekGroupId = hit.groupId
                                        }
                                    }
                                    (curStyle == NotificationStyle.GROUPED_CARDS ||
                                        curStyle == NotificationStyle.CAPSULE_PILLS ||
                                        curStyle == NotificationStyle.FLUID_STEPPED) &&
                                        (hit?.kind == NotificationHitKind.GROUP_CARD || hit?.kind == NotificationHitKind.MESSAGE_ROW) &&
                                        hit.groupId != null -> {
                                        val grp = latestNotifGroups?.firstOrNull { it.groupId == hit.groupId }
                                        if (grp?.canExpand == true) {
                                            if (previewExpandedGroupId == grp.groupId) {
                                                previewCollapsingGroupId = grp.groupId
                                                previewExpandedGroupId = null
                                            } else {
                                                previewCollapsingGroupId = null
                                                previewExpandedGroupId = grp.groupId
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        "DATE" -> {
                            previewExpandedGroupId?.let { previewCollapsingGroupId = it; previewExpandedGroupId = null }
                            previewPeekGroupId?.let { previewClosingPeekGroupId = it; previewPeekGroupId = null }
                            onDateClick()
                        }
                        else -> {
                            if (latestIsEditingNotifs) {
                                onClockClick()
                            } else if (previewExpandedGroupId != null || previewPeekGroupId != null) {
                                previewExpandedGroupId?.let { previewCollapsingGroupId = it; previewExpandedGroupId = null }
                                previewPeekGroupId?.let { previewClosingPeekGroupId = it; previewPeekGroupId = null }
                            } else if (tappedIntegratedDate) {
                                onDateClick()
                            } else {
                                onClockClick()
                            }
                        }
                    }
                }

                isDraggingClock = false
                isDraggingDate = false
                isDraggingNotifs = false
                isDraggingMedia = false
                isResizingMedia = false

                val endCfg = state.lockscreenConfig
                val snapClockX = if (abs(endCfg.clockX) < magneticSnapThresholdDp) 0f else endCfg.clockX
                val snapNotifClockX = if (abs(endCfg.notifClockX) < magneticSnapThresholdDp) 0f else endCfg.notifClockX
                val snapDateX = if (!endCfg.dateAttached && abs(endCfg.dateX) < magneticSnapThresholdDp) 0f else endCfg.dateX
                val snapNotifX = if (abs(endCfg.notificationX) < magneticSnapThresholdDp) 0f else endCfg.notificationX
                val snapMediaX = if (abs(endCfg.lockscreenMediaX) < magneticSnapThresholdDp) 0f else endCfg.lockscreenMediaX
                if (snapClockX != endCfg.clockX || snapNotifClockX != endCfg.notifClockX ||
                    snapDateX != endCfg.dateX || snapNotifX != endCfg.notificationX || snapMediaX != endCfg.lockscreenMediaX
                ) {
                    state.updateConfig {
                        it.copy(
                            clockX = snapClockX,
                            notifClockX = snapNotifClockX,
                            dateX = snapDateX,
                            notificationX = snapNotifX,
                            lockscreenMediaX = snapMediaX
                        )
                    }
                }
            }
        }
    } else Modifier

    Card(
        modifier = Modifier
            .fillMaxHeight()
            .aspectRatio(displayGeometry.aspectRatio, matchHeightConstraintsFirst = true)
            .then(sharedElementModifier)
            .clip(RoundedCornerShape(cardCornerRadiusDp.dp))
            .then(gestureModifier),
        shape = RoundedCornerShape(cardCornerRadiusDp.dp),
        elevation = CardDefaults.cardElevation(
            defaultElevation = 0.dp,
            pressedElevation = 0.dp,
            focusedElevation = 0.dp,
            hoveredElevation = 0.dp
        ),
        colors = CardDefaults.cardColors(containerColor = Color.Black)
    ) {
        AnimatedContent(
            targetState = isMlLoading,
            transitionSpec = {
                fadeIn(animationSpec = tween(400)) togetherWith fadeOut(animationSpec = tween(300))
            },
            label = "previewLoadingTransition"
        ) { loading ->
            if (loading) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    AsyncWallpaperImage(
                        wallpaper = wallpaper,
                        contentDescription = null,
                        viewModel = viewModel,
                        modifier = Modifier.fillMaxSize(),
                        allowMagic = false
                    )

                    M3ExpressiveMorphLoadingIndicator(
                        color = MaterialTheme.colorScheme.primary,
                        sizeDp = 52.dp
                    )
                }
            } else {
                Box(modifier = Modifier.fillMaxSize()) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val previewScale = size.width / realW
                        val cfg = state.lockscreenConfig
                        val frameMillis = if (needsContinuous) animFrameMillis else System.currentTimeMillis()
                        val depthLayer = state.layerStack.depthVisionLayer
                        val depthBlend = when (depthLayer.blendStyle) {
                            DepthBlendStyle.FULL_HEATMAP -> null
                            DepthBlendStyle.ATMOSPHERIC_SCREEN -> PorterDuff.Mode.SCREEN
                            DepthBlendStyle.VOLUMETRIC_OVERLAY -> PorterDuff.Mode.OVERLAY
                        }
                        val sceneParams = LockscreenSceneParams(
                            screenW = realW,
                            screenH = realH,
                            density = densityVal,
                            wallpaperBitmap = previewOriginal,
                            depthMaskBitmap = previewMask,
                            rawDepthBitmap = depthLayer.rawDepthMap,
                            collisionMap = collisionMapArray,
                            config = cfg,
                            isDepthEnabled = state.layerStack.isDepthEnabled,
                            wallpaperZoom = state.liveWallpaperZoom.floatValue,
                            bgVibrance = state.layerStack.backgroundLayer.structure,
                            bgOpacity = state.layerStack.backgroundLayer.opacity,
                            subjectOpacity = state.layerStack.subjectLayer.opacity,
                            showBackground = state.layerStack.backgroundLayer.isVisible,
                            showClock = state.layerStack.clockLayer.isVisible && timeString.isNotEmpty(),
                            showSubject = state.layerStack.subjectLayer.isVisible,
                            depthHeatMap = if (depthLayer.isVisible) depthLayer.depthHeatMap else null,
                            depthHeatMapOpacity = if (depthLayer.isVisible) depthLayer.opacity else 0f,
                            depthHeatMapBlendMode = depthBlend,
                            showUdfps = true,
                            udfpsX = state.udfpsX.floatValue,
                            udfpsY = state.udfpsY.floatValue,
                            udfpsRadius = state.udfpsRadius.floatValue,
                            notificationShelfTop = state.notificationShelfTop.floatValue,
                            showNotificationShelfGuide = isDraggingClock,
                            timeMillis = frameMillis,
                            is24Hour = android.text.format.DateFormat.is24HourFormat(context),
                            customTypeface = customTypeface,
                            atGlanceSnapshot = glanceSnapshot,
                            notificationProgress = effectivePreviewCollapse,
                            previewNotifications = previewNotifGroups,
                            previewExpandedGroupId = previewExpandedGroupId,
                            previewCollapsingGroupId = previewCollapsingGroupId,
                            previewExpandProgress = animatedExpandProgress,
                            previewPeekGroupId = previewPeekGroupId,
                            previewClosingPeekGroupId = previewClosingPeekGroupId,
                            previewPeekProgress = animatedPeekProgress,
                            previewPeekAlpha = animatedPeekAlpha,
                            isPreviewMode = true,
                            mediaSnapshot = previewMediaSnapshot,
                            mediaExpandProgress = animatedMediaExpand,
                            mediaWavePhase = mediaWavePhase,
                            mediaArtRotationDeg = mediaArtRotationDeg,
                            mediaScrubbingPositionMs = previewMediaScrubMs,
                            showMediaResizeOverlay = previewMediaSnapshot != null && (isMediaSelected || isDraggingMedia || isResizingMedia) && !isHeroPosterOpen,
                            mediaOverrideRect = mediaResizeOverrideRect ?: if (hasAnimatedMediaRect && !solvedMediaRect.isEmpty) {
                                RectF(animMediaL.value, animMediaT.value, animMediaR.value, animMediaB.value)
                            } else null
                        )

                        drawIntoCanvas { canvas ->
                            val nativeCanvas = canvas.nativeCanvas
                            val drawResult = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && hardwareRenderNode != null) {
                                hardwareRenderNode.setPosition(0, 0, realW.toInt(), realH.toInt())
                                hardwareRenderNode.pivotX = 0f
                                hardwareRenderNode.pivotY = 0f
                                hardwareRenderNode.scaleX = previewScale
                                hardwareRenderNode.scaleY = previewScale

                                val recordingCanvas = hardwareRenderNode.beginRecording(realW.toInt(), realH.toInt())
                                val res = try {
                                    LockscreenSceneRenderer.drawScene(
                                        context = context,
                                        canvas = recordingCanvas,
                                        viewW = realW,
                                        params = sceneParams,
                                        outClockBounds = sharedPathBounds
                                    )
                                } finally {
                                    hardwareRenderNode.endRecording()
                                }
                                nativeCanvas.drawRenderNode(hardwareRenderNode)
                                res
                            } else {
                                LockscreenSceneRenderer.drawScene(
                                    context = context,
                                    canvas = nativeCanvas,
                                    viewW = size.width,
                                    params = sceneParams,
                                    outClockBounds = sharedPathBounds
                                )
                            }

                            sharedNotifBounds.set(drawResult.notificationBoundsOnScreen)
                            sharedNotifHitRef[0] = drawResult.notificationHitLayout
                            sharedMediaHitRef[0] = drawResult.mediaHitLayout

                            if (state.layerStack.isDepthEnabled && previewMask != null) {
                                val targetZ = if (drawResult.elevatedAboveSubject) 4 else 2
                                if (state.layerStack.clockLayer.zIndex != targetZ) {
                                    state.layerStack.clockLayer.zIndex = targetZ
                                }
                            }
                        }

                        val scale = size.width / realW

                        val minLineGap = 4f * densityVal * scale
                        val mediaCardRef = sharedMediaHitRef[0].cardBounds
                        val hasMediaBox = previewMediaSnapshot != null && (isMediaSelected || isDraggingMedia || isResizingMedia) && !isHeroPosterOpen && !mediaCardRef.isEmpty
                        val mediaTopLimit = if (hasMediaBox) (mediaCardRef.top - 4f * densityVal) * scale - minLineGap else Float.MAX_VALUE

                        val hasNotifBox = showNotificationPreview && sharedNotifBounds.width() > 0f && sharedNotifBounds.height() > 0f
                        val nPadXPx = 7f * densityVal * scale
                        val nPadYPx = 4f * densityVal * scale
                        var notifBoxTop = sharedNotifBounds.top * scale - nPadYPx
                        var notifBoxBottom = (sharedNotifBounds.bottom * scale + nPadYPx).coerceAtMost(mediaTopLimit)
                        if (notifBoxBottom < notifBoxTop + 12f * scale) notifBoxBottom = notifBoxTop + 12f * scale

                        if (state.layerStack.clockLayer.isVisible && sharedPathBounds.width() > 0f && sharedPathBounds.height() > 0f) {
                            val padXPx = 10f * densityVal * scale
                            val padYPx = 5f * densityVal * scale
                            val clockTop = sharedPathBounds.top * scale - padYPx
                            val nextObstacleTop = if (hasNotifBox && notifBoxTop > clockTop + 12f * scale) {
                                notifBoxTop - minLineGap
                            } else {
                                mediaTopLimit
                            }
                            val clockBottom = (sharedPathBounds.bottom * scale + padYPx).coerceAtMost(nextObstacleTop)
                            val clockOutlineAlpha = when {
                                isDraggingClock -> 0.90f
                                isClockSelected -> 0.68f
                                else -> 0.24f
                            }
                            if (clockBottom > clockTop + 8f * scale) {
                                drawRoundRect(
                                    color = Color.White.copy(alpha = clockOutlineAlpha),
                                    topLeft = Offset(sharedPathBounds.left * scale - padXPx, clockTop),
                                    size = Size(sharedPathBounds.width() * scale + (padXPx * 2f), clockBottom - clockTop),
                                    cornerRadius = CornerRadius(16.dp.toPx()),
                                    style = Stroke(
                                        width = (if (isDraggingClock) 2.dp else 1.5.dp).toPx(),
                                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 12f), 0f)
                                    )
                                )
                            }
                        }

                        if (hasNotifBox) {
                            val notifOutlineAlpha = when {
                                isDraggingNotifs -> 0.92f
                                isEditingNotifications -> 0.72f
                                else -> 0.26f
                            }
                            drawRoundRect(
                                color = Color.White.copy(alpha = notifOutlineAlpha),
                                topLeft = Offset(sharedNotifBounds.left * scale - nPadXPx, notifBoxTop),
                                size = Size(sharedNotifBounds.width() * scale + (nPadXPx * 2f), notifBoxBottom - notifBoxTop),
                                cornerRadius = CornerRadius(18.dp.toPx()),
                                style = Stroke(
                                    width = (if (isDraggingNotifs) 2.dp else 1.5.dp).toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 12f), 0f)
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}
