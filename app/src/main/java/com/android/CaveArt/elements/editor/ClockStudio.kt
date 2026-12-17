package com.android.CaveArt

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.CaveArt.lockscreenkit.*
import com.android.CaveArt.layer.LayerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClockStudio(
    wallpaper: Wallpaper,
    viewModel: WallpaperViewModel,
    sharedElementModifier: Modifier = Modifier,
    onBack: () -> Unit,
    onApplyRequested: (Int) -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val config = LocalConfiguration.current
    val isLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isDarkTheme = isSystemInDarkTheme()
    val scope = rememberCoroutineScope()

    val displayGeometry = remember { NativeDisplayMetrics.getGeometry(context) }
    val realW = displayGeometry.widthPx
    val realH = displayGeometry.heightPx
    val densityVal = displayGeometry.density

    val state = rememberClockStudioState(viewModel)
    var previewOriginal by remember { mutableStateOf<Bitmap?>(null) }
    var previewMask by remember { mutableStateOf<Bitmap?>(null) }
    var isMlLoading by remember(wallpaper.id) { mutableStateOf(true) }

    var showDateCustomizeSheet by remember { mutableStateOf(false) }
    var isEditingNotifications by remember { mutableStateOf(false) }
    var showNotificationPreview by remember { mutableStateOf(false) }
    var showMediaPreview by remember { mutableStateOf(state.lockscreenConfig.lockscreenMediaStyle != LockscreenMediaStyle.DISABLED.id) }
    var isMediaSelected by remember { mutableStateOf(false) }
    var isStyleBrowseMode by remember { mutableStateOf(true) }
    var showLayersSheet by remember { mutableStateOf(false) }
    var showApplyOptions by remember { mutableStateOf(false) }
    var atGlanceRefreshTick by remember { mutableIntStateOf(0) }

    var activeLayerTab by remember { mutableStateOf(ActiveLayerTab.CLOCK) }
    var activeActionIndex by remember { mutableIntStateOf(0) }

    LaunchedEffect(viewModel.lockscreenConfig) {
        if (state.lockscreenConfig != viewModel.lockscreenConfig) {
            state.updateConfig { viewModel.lockscreenConfig }
        }
    }
    LaunchedEffect(viewModel.clockCollisionMap) {
        if (state.collisionMap.value != viewModel.clockCollisionMap) {
            state.collisionMap.value = viewModel.clockCollisionMap
        }
    }

    val styles = ClockEngine.styles
    val activeStyle = remember(state.lockscreenConfig.styleId) {
        ClockEngine.getStyle(state.lockscreenConfig.styleId)
    }

    val stylePagerState = rememberPagerState(
        initialPage = styles.indexOfFirst { it.id == activeStyle.id }.coerceAtLeast(0),
        pageCount = { styles.size }
    )

    LaunchedEffect(isStyleBrowseMode) {
        if (isStyleBrowseMode) {
            val targetIdx = styles.indexOfFirst { it.id == state.lockscreenConfig.styleId }.coerceAtLeast(0)
            if (stylePagerState.currentPage != targetIdx) {
                stylePagerState.scrollToPage(targetIdx)
            }
        }
    }

    LaunchedEffect(activeLayerTab, isEditingNotifications) {
        activeActionIndex = 0
    }

    LaunchedEffect(state.layerStack.isDepthEnabled, state.layerStack.depthOcclusionLimit) {
        if (state.lockscreenConfig.isDepthEnabled != state.layerStack.isDepthEnabled ||
            state.lockscreenConfig.depthOcclusionLimit != state.layerStack.depthOcclusionLimit
        ) {
            state.updateConfig {
                it.copy(
                    isDepthEnabled = state.layerStack.isDepthEnabled,
                    depthOcclusionLimit = state.layerStack.depthOcclusionLimit
                )
            }
        }
    }

    val currentLayerActions = remember(
        isEditingNotifications,
        activeLayerTab,
        activeStyle.id,
        state.lockscreenConfig,
        state
    ) {
        if (isEditingNotifications) {
            val cfg = state.lockscreenConfig
            val notifStyle = NotificationStyle.fromId(cfg.notificationStyle)
            buildList {
                add(
                    LayerAction(
                        id = "notif_style",
                        label = "Style",
                        icon = Icons.Outlined.Style,
                        toolType = ContextualToolType.CHOICE,
                        clockControl = ClockControl.Choice(
                            id = "notif_style",
                            label = "Style",
                            icon = ClockIcon.STYLE,
                            options = NotificationStyle.values().map {
                                ClockControl.ChoiceOption(it.id.toString(), it.label)
                            },
                            defaultKey = NotificationStyle.GROUPED_CARDS.id.toString()
                        )
                    )
                )
                val showSurface = notifStyle == NotificationStyle.GROUPED_CARDS ||
                    notifStyle == NotificationStyle.CAPSULE_PILLS ||
                    notifStyle == NotificationStyle.FLUID_STEPPED ||
                    notifStyle == NotificationStyle.FROSTED_PILL ||
                    (notifStyle == NotificationStyle.ICONS_ONLY && cfg.notificationIconsBackdrop)
                if (showSurface) {
                    add(
                        LayerAction(
                            id = "notif_surface",
                            label = "Surface",
                            icon = Icons.Outlined.BlurOn,
                            toolType = ContextualToolType.CHOICE,
                            clockControl = ClockControl.Choice(
                                id = "notif_surface",
                                label = "Surface",
                                icon = ClockIcon.EFFECTS,
                                options = NotificationSurfaceMode.values().map {
                                    ClockControl.ChoiceOption(it.id.toString(), it.label)
                                },
                                defaultKey = NotificationSurfaceMode.FROSTED_GLASS.id.toString()
                            )
                        )
                    )
                }
                if (notifStyle == NotificationStyle.GROUPED_CARDS ||
                    notifStyle == NotificationStyle.CAPSULE_PILLS ||
                    notifStyle == NotificationStyle.FLUID_STEPPED
                ) {
                    add(
                        LayerAction(
                            id = "notif_max_cards",
                            label = "Cards",
                            icon = Icons.Outlined.DashboardCustomize,
                            toolType = ContextualToolType.CHOICE,
                            clockControl = ClockControl.Choice(
                                id = "notif_max_cards",
                                label = "Cards",
                                icon = ClockIcon.LAYOUT,
                                options = (1..5).map {
                                    ClockControl.ChoiceOption(it.toString(), "$it")
                                },
                                defaultKey = "3"
                            )
                        )
                    )
                }
                val hasOptions = (notifStyle != NotificationStyle.STOCK && notifStyle != NotificationStyle.HIDDEN) ||
                    cfg.notificationX != 0f || cfg.notificationY >= 0f ||
                    cfg.notifClockX != 0f || cfg.notifClockY >= 0f
                if (hasOptions) {
                    add(
                        LayerAction(
                            id = "notif_options",
                            label = "Options",
                            icon = Icons.Outlined.Tune,
                            toolType = ContextualToolType.QUICK_CHIPS
                        )
                    )
                }
            }
        } else when (activeLayerTab) {
            ActiveLayerTab.ALL -> listOf(
                LayerAction(
                    id = "all_occlusion",
                    label = "Depth Occlusion",
                    icon = Icons.Outlined.Layers,
                    toolType = ContextualToolType.SLIDER,
                    getVal = { state.layerStack.depthOcclusionLimit },
                    setVal = {
                        state.layerStack.depthOcclusionLimit = it
                        state.updateConfig { cfg -> cfg.copy(depthOcclusionLimit = it) }
                    },
                    range = LockscreenControlSpec.OCCLUSION_RANGE,
                    formatDisplay = LockscreenControlSpec::formatPercent
                ),
                LayerAction(
                    id = "all_zoom",
                    label = "Wallpaper Zoom",
                    icon = Icons.Outlined.ZoomIn,
                    toolType = ContextualToolType.SLIDER,
                    getVal = { state.liveWallpaperZoom.floatValue },
                    setVal = { state.liveWallpaperZoom.floatValue = it },
                    range = LockscreenControlSpec.ZOOM_RANGE,
                    formatDisplay = LockscreenControlSpec::formatZoom
                )
            )
            ActiveLayerTab.BACKGROUND -> listOf(
                LayerAction(
                    id = "bg_vibrance",
                    label = "Background Vibrance",
                    icon = Icons.Outlined.Tonality,
                    toolType = ContextualToolType.SLIDER,
                    getVal = { state.layerStack.backgroundLayer.structure },
                    setVal = { state.layerStack.backgroundLayer.structure = it },
                    range = LockscreenControlSpec.VIBRANCE_RANGE,
                    formatDisplay = LockscreenControlSpec::formatVibrance
                ),
                LayerAction(
                    id = "bg_opacity",
                    label = "Background Opacity",
                    icon = Icons.Outlined.Opacity,
                    toolType = ContextualToolType.SLIDER,
                    getVal = { state.layerStack.backgroundLayer.opacity },
                    setVal = { state.layerStack.backgroundLayer.opacity = it },
                    range = LockscreenControlSpec.OPACITY_RANGE,
                    formatDisplay = LockscreenControlSpec::formatPercent
                )
            )
            ActiveLayerTab.CLOCK -> buildList {
                activeStyle.describeControls(state.lockscreenConfig).forEach { ctrl ->
                    val toolType = when (ctrl) {
                        is ClockControl.Slider -> ContextualToolType.SLIDER
                        is ClockControl.Toggle -> ContextualToolType.TOGGLE
                        is ClockControl.Choice -> ContextualToolType.CHOICE
                        is ClockControl.FontPicker -> ContextualToolType.FONT
                        is ClockControl.ColorPicker -> ContextualToolType.COLOR
                        is ClockControl.QuickChips -> ContextualToolType.QUICK_CHIPS
                    }
                    if (ctrl is ClockControl.Slider) {
                        add(
                            LayerAction(
                                id = "ck_${activeStyle.id}_${ctrl.id}",
                                label = ctrl.label,
                                icon = clockIconToImageVector(ctrl.icon),
                                toolType = toolType,
                                getVal = { state.lockscreenConfig.getFloat(activeStyle.id, ctrl.id, ctrl.defaultValue) },
                                setVal = { v -> state.updateConfig { it.withFloat(activeStyle.id, ctrl.id, v) } },
                                range = ctrl.min..ctrl.max,
                                formatDisplay = ctrl.formatter,
                                clockControl = ctrl
                            )
                        )
                    } else {
                        add(
                            LayerAction(
                                id = "ck_${activeStyle.id}_${ctrl.id}",
                                label = ctrl.label,
                                icon = clockIconToImageVector(ctrl.icon),
                                toolType = toolType,
                                clockControl = ctrl
                            )
                        )
                    }
                }
                if (state.lockscreenConfig.isGravityEnabled) {
                    add(
                        LayerAction(
                            id = "clock_gravity_intensity",
                            label = "Gravity Slant",
                            icon = Icons.Outlined.Explore,
                            toolType = ContextualToolType.SLIDER,
                            getVal = { state.lockscreenConfig.gravityIntensity },
                            setVal = { v -> state.updateConfig { it.copy(gravityIntensity = v) } },
                            range = LockscreenControlSpec.GRAVITY_INTENSITY_RANGE,
                            formatDisplay = LockscreenControlSpec::formatGravity
                        )
                    )
                }

            }
            ActiveLayerTab.SUBJECT -> listOf(
                LayerAction(
                    id = "subject_opacity",
                    label = "Subject Opacity",
                    icon = Icons.Outlined.Contrast,
                    toolType = ContextualToolType.SLIDER,
                    getVal = { state.layerStack.subjectLayer.opacity },
                    setVal = { state.layerStack.subjectLayer.opacity = it },
                    range = LockscreenControlSpec.OPACITY_RANGE,
                    formatDisplay = LockscreenControlSpec::formatPercent
                )
            )
            ActiveLayerTab.DEPTH -> listOf(
                LayerAction(
                    id = "depth_opacity",
                    label = "Heatmap Opacity",
                    icon = Icons.Outlined.Gradient,
                    toolType = ContextualToolType.SLIDER,
                    getVal = { state.layerStack.depthVisionLayer.opacity },
                    setVal = {
                        state.layerStack.depthVisionLayer.opacity = it
                        state.layerStack.depthVisionLayer.isVisible = it > 0.05f
                    },
                    range = 0.0f..1.0f,
                    formatDisplay = LockscreenControlSpec::formatPercent
                ),
                LayerAction(
                    id = "depth_occlusion",
                    label = "Occlusion Threshold",
                    icon = Icons.Outlined.Layers,
                    toolType = ContextualToolType.SLIDER,
                    getVal = { state.layerStack.depthOcclusionLimit },
                    setVal = {
                        state.layerStack.depthOcclusionLimit = it
                        state.updateConfig { cfg -> cfg.copy(depthOcclusionLimit = it) }
                    },
                    range = LockscreenControlSpec.OCCLUSION_RANGE,
                    formatDisplay = LockscreenControlSpec::formatPercent
                )
            )
        }
    }

    LaunchedEffect(currentLayerActions.size) {
        if (activeActionIndex >= currentLayerActions.size) {
            activeActionIndex = 0
        }
    }

    val safeActionIndex = activeActionIndex.coerceIn(0, (currentLayerActions.size - 1).coerceAtLeast(0))
    val activeAction = currentLayerActions.getOrNull(safeActionIndex) ?: currentLayerActions.first()

    var extractedColors by remember { mutableStateOf<List<Int>>(emptyList()) }
    var timeString by remember { mutableStateOf("") }
    var dateText by remember { mutableStateOf("") }
    val availableFonts = remember { viewModel.getAvailableFonts(context) }

    val activeHourSize = state.lockscreenConfig.getFloat("adaptive_vector", "hour_size", 100f)
    LaunchedEffect(activeHourSize, state.lockscreenConfig.styleId, state.lockscreenConfig.scale) {
        state.dateSize.floatValue = LockscreenSceneRenderer.computeDateSizeSp(state.lockscreenConfig)
    }

    LaunchedEffect(Unit) {
        state.liveWallpaperZoom.floatValue = displayGeometry.wallpaperMaxScale
        withContext(Dispatchers.IO) {
            val coords = RootUtils.detectUdfpsLocation(context)
            if (coords != null) {
                withContext(Dispatchers.Main) {
                    state.udfpsX.floatValue = coords.first
                    state.udfpsY.floatValue = coords.second
                    state.udfpsRadius.floatValue = coords.third
                }
            }
            val safeCtx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                context.createDeviceProtectedStorageContext()
            } else context
            val prefs = safeCtx.getSharedPreferences(LockscreenConfigStore.PREFS_NAME, Context.MODE_PRIVATE)
            val zoom = prefs.getFloat("telemetry_zoom", displayGeometry.wallpaperMaxScale)
            val nssl = prefs.getFloat("telemetry_nssl_top", -1f)
            val ux = prefs.getFloat("udfps_x", -1f)
            val uy = prefs.getFloat("udfps_y", -1f)
            val ur = prefs.getFloat("udfps_radius", 0f)

            withContext(Dispatchers.Main) {
                state.liveWallpaperZoom.floatValue = zoom
                state.notificationShelfTop.floatValue = nssl
                if (ur > 0f) {
                    state.udfpsX.floatValue = ux
                    state.udfpsY.floatValue = uy
                    state.udfpsRadius.floatValue = ur
                }
            }
        }
    }

    DisposableEffect(Unit) {
        val filter = IntentFilter().apply {
            addAction("com.android.CaveArt.UPDATE_TELEMETRY")
            addAction("com.android.CaveArt.UPDATE_UDFPS_LOCATION")
            addAction("com.android.CaveArt.UPDATE_AT_A_GLANCE")
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent == null) return
                if (intent.action == "com.android.CaveArt.UPDATE_AT_A_GLANCE") {
                    atGlanceRefreshTick++
                    return
                }
                if (intent.hasExtra("telemetry_zoom")) {
                    state.liveWallpaperZoom.floatValue = intent.getFloatExtra("telemetry_zoom", displayGeometry.wallpaperMaxScale)
                }
                if (intent.hasExtra("telemetry_nssl_top")) {
                    state.notificationShelfTop.floatValue = intent.getFloatExtra("telemetry_nssl_top", -1f)
                }
                if (intent.hasExtra("udfps_radius")) {
                    state.udfpsX.floatValue = intent.getFloatExtra("udfps_x", -1f)
                    state.udfpsY.floatValue = intent.getFloatExtra("udfps_y", -1f)
                    state.udfpsRadius.floatValue = intent.getFloatExtra("udfps_radius", 0f)
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
        onDispose { try { context.unregisterReceiver(receiver) } catch (_: Exception) {} }
    }

    LaunchedEffect(wallpaper.id) {
        isMlLoading = true
        val components = viewModel.getHighQualityComponents(context, wallpaper)
        previewOriginal = components.first
        previewMask = components.second ?: viewModel.getMaskForClock(context, wallpaper)

        components.first?.let { orig ->
            scope.launch(Dispatchers.IO) {
                saveLockWallpaperForOverlay(context, orig)
            }
        }

        scope.launch(Dispatchers.IO) {
            val depthResult = viewModel.getOrGenerateDepth(context, wallpaper)
            withContext(Dispatchers.Main) {
                state.layerStack.depthVisionLayer.depthHeatMap = depthResult?.heatMapBitmap
                state.layerStack.depthVisionLayer.rawDepthMap = depthResult?.rawDepthMap
            }
        }

        isMlLoading = false
    }

    val currentMask = previewMask
    val currentZoom = state.liveWallpaperZoom.floatValue
    val needsCollisionMap = activeStyle.needsCollisionMap(state.lockscreenConfig)
    LaunchedEffect(currentMask, needsCollisionMap, currentZoom) {
        if (needsCollisionMap && currentMask != null) {
            withContext(Dispatchers.Default) {
                val mapStr = AdaptiveClockHelper.generateCollisionMap(currentMask, realW, realH, currentZoom)
                withContext(Dispatchers.Main) { state.collisionMap.value = mapStr }
            }
        } else if (!needsCollisionMap) {
            state.collisionMap.value = ""
        }
    }

    LaunchedEffect(state.lockscreenConfig.dateFormat) {
        while (true) {
            val now = System.currentTimeMillis()
            val is24 = android.text.format.DateFormat.is24HourFormat(context)
            timeString = java.text.SimpleDateFormat(
                if (is24) "HH:mm" else "hh:mm",
                java.util.Locale.getDefault()
            ).format(java.util.Date(now))
            dateText = ClockTypefaceResolver.formatDate(now, state.lockscreenConfig.dateFormat)
            delay(1000L)
        }
    }

    LaunchedEffect(wallpaper, isDarkTheme) {
        withContext(Dispatchers.IO) {
            val dynamicTheme = MonetEngine.getThemePalette(context, wallpaper, isDarkTheme)
            withContext(Dispatchers.Main) {
                extractedColors = dynamicTheme.allColors
                viewModel.savePaletteColorsForLockEditor(dynamicTheme.allColors)
                if (state.lockscreenConfig.color == 0 || isDefaultColor(state.lockscreenConfig.color)) {
                    val picked = dynamicTheme.tonalSpot.firstOrNull() ?: dynamicTheme.seedColor
                    state.updateConfig { it.copy(color = picked) }
                }
            }
        }
    }

    val customTypeface = remember(state.lockscreenConfig.font) {
        ClockTypefaceResolver.resolve(context, state.lockscreenConfig.font)
    }

    val collisionMapArray = remember(state.collisionMap.value) {
        if (state.collisionMap.value.isNotEmpty()) {
            state.collisionMap.value.split(",").mapNotNull { it.toFloatOrNull() }.toFloatArray()
        } else null
    }

    val hoursString = if (timeString.contains(":")) timeString.substringBefore(":") else "07"
    val minsString = if (timeString.contains(":")) timeString.substringAfter(":") else "44"

    val focusedLayerType = remember(activeLayerTab) {
        when (activeLayerTab) {
            ActiveLayerTab.BACKGROUND -> LayerType.BACKGROUND
            ActiveLayerTab.SUBJECT -> LayerType.SUBJECT
            else -> null
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        ExpressiveWallpaperBackdrop(wallpaper = wallpaper, viewModel = viewModel)

        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (!isLandscape) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(top = 6.dp, bottom = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .padding(horizontal = 18.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            val slotKey: Any = when {
                                !isEditingNotifications && isStyleBrowseMode -> "STYLE_FAST_SCROLL"
                                activeAction.id == "notif_options" -> "NOTIF_OPTIONS"
                                activeAction.toolType == ContextualToolType.CHOICE -> "CHOICE_${activeAction.id}"
                                else -> activeAction.toolType
                            }
                            AnimatedContent(
                                targetState = slotKey,
                                transitionSpec = {
                                    (fadeIn(tween(180)) + slideInVertically { it / 3 }) togetherWith
                                    (fadeOut(tween(140)) + slideOutVertically { -it / 3 })
                                },
                                label = "dynamicToolSlot"
                            ) { key ->
                                if (key == "STYLE_FAST_SCROLL") {
                                    FastScrollIndicator(
                                        pagerState = stylePagerState,
                                        onDragStartHaptics = {
                                            if (viewModel.isHapticsEnabled) {
                                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            }
                                        },
                                        onPageChangeHaptics = {
                                            if (viewModel.isHapticsEnabled) {
                                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                            }
                                        },
                                        viewModel = viewModel
                                    )
                                } else if (key == "NOTIF_OPTIONS") {
                                    CompactNotifOptionsStrip(
                                        config = state.lockscreenConfig,
                                        onConfigChange = { next -> state.updateConfig { next } }
                                    )

                                } else {
                                    val resolvedTool = if (key is String && key.startsWith("CHOICE_")) {
                                        ContextualToolType.CHOICE
                                    } else {
                                        key as ContextualToolType
                                    }
                                    when (resolvedTool) {
                                        ContextualToolType.SLIDER -> {
                                            SlimRulerSlider(
                                                value = activeAction.getVal(),
                                                onValueChange = activeAction.setVal,
                                                valueRange = activeAction.range,
                                                icon = activeAction.icon,
                                                label = activeAction.label,
                                                valueDisplay = activeAction.formatDisplay(activeAction.getVal()),
                                                accentColor = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        ContextualToolType.CHOICE -> {
                                            val ctrl = activeAction.clockControl as? ClockControl.Choice
                                            if (ctrl != null) {
                                                val currentKey = when (activeAction.id) {
                                                    "notif_style" -> state.lockscreenConfig.notificationStyle.toString()
                                                    "notif_surface" -> state.lockscreenConfig.notificationSurfaceMode.toString()
                                                    "notif_max_cards" -> state.lockscreenConfig.notificationMaxCards.toString()
                                                    else -> state.lockscreenConfig.getString(activeStyle.id, ctrl.id, ctrl.defaultKey)
                                                }
                                                CompactChoiceStrip(
                                                    options = ctrl.options,
                                                    selectedKey = currentKey,
                                                    onSelected = { selectedKey ->
                                                        state.updateConfig { cur ->
                                                            when (activeAction.id) {
                                                                "notif_style" -> cur.copy(
                                                                    notificationStyle = selectedKey.toIntOrNull() ?: cur.notificationStyle
                                                                )
                                                                "notif_surface" -> cur.copy(
                                                                    notificationSurfaceMode = selectedKey.toIntOrNull() ?: cur.notificationSurfaceMode
                                                                )
                                                                "notif_max_cards" -> cur.copy(
                                                                    notificationMaxCards = (selectedKey.toIntOrNull() ?: cur.notificationMaxCards).coerceIn(1, 5)
                                                                )
                                                                else -> cur.withString(activeStyle.id, ctrl.id, selectedKey)
                                                            }
                                                        }
                                                    }
                                                )
                                            }
                                        }
                                        ContextualToolType.QUICK_CHIPS -> {
                                            val ctrl = activeAction.clockControl as? ClockControl.QuickChips
                                            if (ctrl != null) {
                                                CompactQuickChipsStrip(
                                                    items = ctrl.items,
                                                    styleId = activeStyle.id,
                                                    config = state.lockscreenConfig,
                                                    onConfigChange = { next -> state.updateConfig { next } },
                                                    onCustomAction = { actionId ->
                                                        if (actionId == "at_a_glance") {
                                                            showDateCustomizeSheet = true
                                                            return@CompactQuickChipsStrip
                                                        }
                                                        scope.launch(Dispatchers.Default) {
                                                            val updated = activeStyle.onAction(
                                                                actionId = actionId,
                                                                config = state.lockscreenConfig,
                                                                mask = previewMask,
                                                                screenW = realW,
                                                                screenH = realH,
                                                                density = densityVal
                                                            )
                                                            val clamped = LockscreenSceneRenderer.clampConfigToScreen(
                                                                context = context,
                                                                cfg = updated,
                                                                screenW = realW,
                                                                screenH = realH,
                                                                density = densityVal,
                                                                statusBarPadPx = displayGeometry.statusBarHeightPx.toInt(),
                                                                navBarPadPx = displayGeometry.navBarHeightPx.toInt(),
                                                                udfpsY = state.udfpsY.floatValue,
                                                                udfpsRadius = state.udfpsRadius.floatValue
                                                            )
                                                            withContext(Dispatchers.Main) {
                                                                state.updateConfig { clamped }
                                                            }
                                                        }
                                                    }
                                                )
                                            }
                                        }
                                        ContextualToolType.TOGGLE -> {
                                            val ctrl = activeAction.clockControl as? ClockControl.Toggle
                                            if (ctrl != null) {
                                                CompactSingleToggleBar(
                                                    label = ctrl.label,
                                                    icon = activeAction.icon,
                                                    checked = state.lockscreenConfig.getBool(activeStyle.id, ctrl.id, ctrl.defaultValue),
                                                    onCheckedChange = { checked ->
                                                        state.updateConfig { it.withBool(activeStyle.id, ctrl.id, checked) }
                                                    }
                                                )
                                            }
                                        }
                                        ContextualToolType.FONT -> {
                                            CompactFontSelectorStrip(
                                                availableFonts = availableFonts,
                                                selectedFont = state.lockscreenConfig.font,
                                                onFontSelected = { fontName ->
                                                    state.updateConfig { it.copy(font = fontName) }
                                                },
                                                hours = hoursString,
                                                mins = minsString
                                            )
                                        }
                                        ContextualToolType.COLOR -> {
                                            CompactColorSelectorStrip(
                                                extractedColors = extractedColors,
                                                selectedColor = state.lockscreenConfig.color,
                                                onColorSelected = { col ->
                                                    state.updateConfig { it.copy(color = col) }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(6.dp))

                        HorizontalBottomToolbarStrip(
                            actions = currentLayerActions,
                            selectedIndex = safeActionIndex,
                            isStyleSelected = !isEditingNotifications && isStyleBrowseMode,
                            showStyleItem = !isEditingNotifications && activeLayerTab == ActiveLayerTab.CLOCK,
                            onStyleSelected = {
                                isEditingNotifications = false
                                isMediaSelected = false
                                activeLayerTab = ActiveLayerTab.CLOCK
                                isStyleBrowseMode = true
                            },
                            onActionSelected = { idx ->
                                isStyleBrowseMode = false
                                isMediaSelected = false
                                activeActionIndex = idx
                            }
                        )
                    }
                }
            }
        ) { padding ->
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .statusBarsPadding()
                    .padding(top = 10.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                val previewContainerPadH = if (isStyleBrowseMode) 0.dp else 16.dp
                val activeCardHeight = if (isStyleBrowseMode) maxHeight * 0.94f else maxHeight

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = previewContainerPadH),
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedContent(
                        targetState = isStyleBrowseMode && !isMlLoading,
                        transitionSpec = {
                            (fadeIn(tween(220)) + scaleIn(initialScale = 0.94f, animationSpec = tween(240))) togetherWith
                            (fadeOut(tween(160)) + scaleOut(targetScale = 0.94f, animationSpec = tween(180)))
                        },
                        label = "previewCarouselSwitch"
                    ) { browsingStyles ->
                        if (browsingStyles) {
                            ClockStyleCarousel(
                                pagerState = stylePagerState,
                                currentConfig = state.lockscreenConfig,
                                displayGeometry = displayGeometry,
                                previewOriginal = previewOriginal,
                                previewMask = previewMask,
                                rawDepthMap = state.layerStack.depthVisionLayer.rawDepthMap,
                                liveWallpaperZoom = state.liveWallpaperZoom.floatValue,
                                dateSizeDp = state.dateSize.floatValue,
                                timeString = timeString,
                                dateText = dateText,
                                customTypeface = customTypeface,
                                collisionMapArray = collisionMapArray,
                                onStyleChanged = { settled ->
                                    state.updateConfig { it.copy(styleId = settled.id) }
                                },
                                onConfirmAndExit = { chosen ->
                                    state.updateConfig { it.copy(styleId = chosen.id) }
                                    activeLayerTab = ActiveLayerTab.CLOCK
                                    isStyleBrowseMode = false
                                }
                            )
                        } else {
                            ClockStudioPreviewCard(
                                state = state,
                                wallpaper = wallpaper,
                                viewModel = viewModel,
                                isMlLoading = isMlLoading,
                                displayGeometry = displayGeometry,
                                previewOriginal = previewOriginal,
                                previewMask = previewMask,
                                timeString = timeString,
                                dateText = dateText,
                                customTypeface = customTypeface,
                                collisionMapArray = collisionMapArray,
                                focusedLayerType = focusedLayerType,
                                sharedElementModifier = sharedElementModifier,
                                atGlanceRefreshTick = atGlanceRefreshTick,
                                showNotificationPreview = showNotificationPreview,
                                showMediaPreview = showMediaPreview,
                                isEditingNotifications = isEditingNotifications,
                                isClockSelected = !isEditingNotifications && !isMediaSelected && activeLayerTab == ActiveLayerTab.CLOCK,
                                isMediaSelected = !isEditingNotifications && !isStyleBrowseMode && isMediaSelected,
                                onDateClick = {
                                    isEditingNotifications = false
                                    isMediaSelected = false
                                    showDateCustomizeSheet = true
                                },
                                onClockClick = {
                                    isEditingNotifications = false
                                    isMediaSelected = false
                                    activeLayerTab = ActiveLayerTab.CLOCK
                                },
                                onNotificationsClick = {
                                    isEditingNotifications = true
                                    isMediaSelected = false
                                    isStyleBrowseMode = false
                                },
                                onMediaClick = {
                                    isEditingNotifications = false
                                    isStyleBrowseMode = false
                                    isMediaSelected = true
                                }
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .height(activeCardHeight)
                        .aspectRatio(displayGeometry.aspectRatio, matchHeightConstraintsFirst = true)
                        .padding(horizontal = 14.dp, vertical = 14.dp)
                ) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = !isStyleBrowseMode && !isMlLoading,
                        enter = fadeIn(tween(200)),
                        exit = fadeOut(tween(150)),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier.align(Alignment.TopStart),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                PreviewCornerPill(
                                    label = "Layers",
                                    icon = Icons.Outlined.Layers,
                                    onClick = {
                                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        showLayersSheet = true
                                    }
                                )
                                PreviewCornerIconPill(
                                    icon = if (showNotificationPreview) Icons.Rounded.NotificationsActive else Icons.Outlined.Notifications,
                                    isActive = showNotificationPreview,
                                    contentDescription = "Preview Notifications",
                                    onClick = {
                                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        showNotificationPreview = !showNotificationPreview
                                        if (!showNotificationPreview) isEditingNotifications = false
                                        if (showNotificationPreview) isMediaSelected = false
                                    }
                                )
                                PreviewCornerIconPill(
                                    icon = if (showMediaPreview) Icons.Rounded.MusicNote else Icons.Outlined.MusicNote,
                                    isActive = showMediaPreview,
                                    contentDescription = "Preview Media Player",
                                    onClick = {
                                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                        showMediaPreview = !showMediaPreview
                                        if (showMediaPreview) {
                                            if (state.lockscreenConfig.lockscreenMediaStyle == LockscreenMediaStyle.DISABLED.id) {
                                                state.updateConfig { it.copy(lockscreenMediaStyle = LockscreenMediaStyle.DYNAMIC_ISLAND.id) }
                                            }
                                            isMediaSelected = true
                                            isEditingNotifications = false
                                            isStyleBrowseMode = false
                                        } else {
                                            isMediaSelected = false
                                        }
                                    }
                                )
                            }

                            PreviewCornerPill(
                                label = "Done",
                                icon = null,
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                                    showApplyOptions = true
                                },
                                modifier = Modifier.align(Alignment.TopEnd)
                            )

                            
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = isStyleBrowseMode && !isMlLoading,
                        enter = fadeIn(tween(180)),
                        exit = fadeOut(tween(140)),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 14.dp)
                    ) {
                        val currentStyleName = styles.getOrNull(stylePagerState.currentPage)?.name ?: activeStyle.name
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.44f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f))
                        ) {
                            Text(
                                text = currentStyleName,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                ),
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            if (showLayersSheet) {
                EditorLayersPanel(
                    layerStack = state.layerStack,
                    previewOriginal = previewOriginal,
                    previewMask = previewMask,
                    activeLayerTab = activeLayerTab,
                    onSelectLayerTab = { selectedTab ->
                        isEditingNotifications = false
                        activeLayerTab = selectedTab
                        isStyleBrowseMode = false
                    },
                    isMediaEnabled = state.lockscreenConfig.lockscreenMediaStyle != LockscreenMediaStyle.DISABLED.id,
                    onMediaToggle = { enabled ->
                        state.updateConfig {
                            it.copy(lockscreenMediaStyle = if (enabled) LockscreenMediaStyle.DYNAMIC_ISLAND.id else LockscreenMediaStyle.DISABLED.id)
                        }
                        showMediaPreview = enabled
                        isMediaSelected = enabled
                    },
                    onDismiss = { showLayersSheet = false }
                )
            }

            if (showDateCustomizeSheet) {
                EditorDatePanel(
                    viewModel = viewModel,
                    wallpaper = wallpaper,
                    state = state,
                    onDismiss = { showDateCustomizeSheet = false }
                )
            }

            

            if (showApplyOptions) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                AmbientBottomSheet(
                    onDismissRequest = { showApplyOptions = false },
                    sheetState = sheetState,
                    viewModel = viewModel,
                    currentWallpaper = wallpaper
                ) {
                    Column(
                        modifier = Modifier
                            .padding(horizontal = 24.dp, vertical = 8.dp)
                            .navigationBarsPadding()
                    ) {
                        StaggeredRow(0) {
                            Text(
                                "Apply Lock Screen",
                                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Black),
                                modifier = Modifier.padding(bottom = 20.dp)
                            )
                        }
                        StaggeredRow(1) {
                            DestinationButton(
                                Icons.Default.Lock,
                                "Clock Face Only",
                                "Update lock screen clock layout, depth & style",
                                false
                            ) {
                                saveAndBroadcastClockSettings(context, state, viewModel, previewMask, realW, realH)
                                onApplyRequested(WallpaperDestinations.FLAG_LOCK_SCREEN)
                                showApplyOptions = false
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        StaggeredRow(2) {
                            DestinationButton(
                                Icons.Default.PhotoLibrary,
                                "Clock + Wallpaper",
                                "Apply depth clock style and set static background",
                                false
                            ) {
                                saveAndBroadcastClockSettings(context, state, viewModel, previewMask, realW, realH)
                                onApplyRequested(WallpaperDestinations.FLAG_BOTH)
                                showApplyOptions = false
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewCornerPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .height(34.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.44f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(15.dp)
                )
            }
            Text(
                text = label,
                maxLines = 1,
                softWrap = false,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp
                ),
                color = Color.White
            )
        }
    }
}

@Composable
private fun PreviewCornerIconPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    isActive: Boolean,
    contentDescription: String = "Preview Notifications",
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .size(34.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        shape = CircleShape,
        color = if (isActive) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.44f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = if (isActive) 0.45f else 0.22f))
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (isActive) MaterialTheme.colorScheme.onPrimary else Color.White,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}
