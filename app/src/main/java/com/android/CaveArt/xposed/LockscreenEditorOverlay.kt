package com.android.CaveArt.xposed

import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.TypedValue
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.widget.*
import com.android.CaveArt.AdaptiveClockHelper
import com.android.CaveArt.MonetEngine
import com.android.CaveArt.lockscreenkit.*
import kotlin.math.max
import kotlin.math.roundToInt

class LockscreenEditorOverlay(context: Context) : FrameLayout(context) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * density).roundToInt()
    private fun dpf(v: Float): Float = v * density

    private var editConfig = LockscreenConfig()
    private var initialConfig = LockscreenConfig()
    private var editCollisionMap: FloatArray? = null

    private var activeLayerScope = EditorLayerScope.CLOCK
    private var isStyleBrowseMode = false
    private var activeActionIndex = 0
    private var isLayersSheetVisible = false
    private var fastScrollStyle = 0
    private var backdropStyle = BackdropStyle.BLUR_BACKGROUND

    private var showNotifPreview = false
    private var showMediaPreview = true
    private var isMediaSelected = false
    private var notifPreviewProgress = 0f
    private val notifPreviewHolder = FloatValueHolder(0f)
    private var notifPreviewSpring: SpringAnimation? = null

    private var isDepthEnabled = true
    private var depthOcclusionLimit = 0.45f
    private var bgVibrance = 0f
    private var bgOpacity = 1f
    private var subjectOpacity = 1f
    private var wallpaperZoom = LockscreenLayoutSpec.DEFAULT_WALLPAPER_ZOOM

    private var wallpaperBitmap: Bitmap? = null
    private var blurredBackdrop: Bitmap? = null
    private var depthMaskBitmap: Bitmap? = null
    private var rawDepthBitmap: Bitmap? = null
    private var paletteColors: List<Int> = emptyList()
    private var theme = LockscreenOverlayPanels.resolveTheme(context, emptyList()).first
    private var currentActions: List<OverlayAction> = emptyList()

    private var statusBarPadPx: Int = run {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        if (id > 0) resources.getDimensionPixelSize(id) else dp(32f)
    }
    private var navBarPadPx: Int = run {
        val id = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        if (id > 0) resources.getDimensionPixelSize(id) else dp(24f)
    }

    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private var editorWakeLock: PowerManager.WakeLock? = null
    private val keepAwakeHandler = Handler(Looper.getMainLooper())
    private val keepAwakeRunnable = object : Runnable {
        override fun run() {
            if (!CaveArtXposedModule.isEditModeActive) return
            pokeUserActivity()
            keepScreenOn = true
            CaveArtXposedModule.activeRootLayout?.let { CaveArtXposedModule.hideStockSettingsPopupIfPresent(it) }
            keepAwakeHandler.postDelayed(this, 3000L)
        }
    }

    private var frameLoopRunning = false
    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!frameLoopRunning) return
            previewCanvasView.invalidate()
            styleCarouselView.invalidateActiveCard()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    companion object {
        private var cachedWpBitmap: Bitmap? = null
        private var cachedBlurBitmap: Bitmap? = null
        private var cachedBlurStyle: BackdropStyle? = null

        fun invalidateBackdropCache() {
            cachedBlurBitmap?.takeIf { !it.isRecycled }?.recycle()
            cachedBlurBitmap = null
            cachedWpBitmap?.takeIf { !it.isRecycled }?.recycle()
            cachedWpBitmap = null
            cachedBlurStyle = null
        }
    }

    private val backdropOpaqueBase = View(context)
    private val backdropImageView = ImageView(context)
    private val backdropTintView = View(context)
    private val rootColumn = LinearLayout(context)
    private val previewAreaContainer = FrameLayout(context)
    private val previewCardFrame = FrameLayout(context)
    private val previewCanvasView = LockscreenPreviewCanvasView(context)
    private val styleCarouselView = StyleCarouselPagerView(context)
    private val styleNamePill = TextView(context)
    private val notifToggleBtn = TextView(context)
    private val mediaToggleBtn = TextView(context)
    private val notifModeHintPill = TextView(context)
    private val notifControlsRow = LinearLayout(context)
    private val notifStylePill = TextView(context)
    private val notifSurfacePill = TextView(context)
    private val notifMaxPill = TextView(context)
    private val contextualSlot = FrameLayout(context)
    private val fastScrollView = FastScrollIndicatorView(context)
    private val toolbarContainer = FrameLayout(context)
    private val unlockPromptPill = TextView(context)
    private val layersScrim = FrameLayout(context)
    private val layersSheetCard = LinearLayout(context)

    init {
        isClickable = false
        isFocusable = false
        isFocusableInTouchMode = false
        setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars())
                statusBarPadPx = max(bars.top, statusBarPadPx)
                navBarPadPx = max(bars.bottom, navBarPadPx)
                applyRootPadding()
            }
            insets
        }
        buildUi()
    }

    private fun applyRootPadding() {
        previewAreaContainer.setPadding(0, statusBarPadPx + dp(10f), 0, dp(6f))
        rootColumn.setPadding(0, 0, 0, navBarPadPx + dp(10f))
        layersSheetCard.setPadding(dp(20f), dp(14f), dp(20f), navBarPadPx + dp(20f))
    }

    private fun buildUi() {
        addView(backdropOpaqueBase, LayoutParams(-1, -1))
        backdropImageView.scaleType = ImageView.ScaleType.CENTER_CROP
        addView(backdropImageView, LayoutParams(-1, -1))
        addView(backdropTintView, LayoutParams(-1, -1))

        rootColumn.orientation = LinearLayout.VERTICAL
        rootColumn.gravity = Gravity.CENTER_HORIZONTAL
        rootColumn.clipChildren = false
        rootColumn.clipToPadding = false
        previewAreaContainer.clipChildren = false
        previewAreaContainer.clipToPadding = false

        previewCardFrame.apply {
            elevation = 0f
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dpf(28f))
                }
            }
            clipToOutline = true
        }
        previewCanvasView.apply {
            sceneProvider = {
                sceneParamsFor(
                    editConfig,
                    showUdfps = true,
                    showMediaResizer = isMediaSelected,
                    heroPosterP = currentHeroPosterProgress(),
                    mediaOverride = currentMediaResizeOverrideRect()
                )
            }
            getConfig = { editConfig }
            getStatusBarPadPx = { statusBarPadPx }
            getNavBarPadPx = { navBarPadPx }
            isClockFocused = { activeLayerScope == EditorLayerScope.CLOCK && !isMediaSelected }
            onConfigChanged = { next -> editConfig = next; onConfigMutated() }
            onTapClockFocus = { isMediaSelected = false; focusScope(EditorLayerScope.CLOCK) }
            onTapMediaFocus = { isMediaSelected = true }
            onPeekChanged = { syncNotifPreviewUI() }
        }
        previewCardFrame.addView(previewCanvasView, LayoutParams(-1, -1))

        val pillBg = {
            GradientDrawable().apply {
                setColor(Color.argb(115, 0, 0, 0))
                cornerRadius = dpf(18f)
                setStroke(dp(1f), Color.argb(60, 255, 255, 255))
            }
        }
        val topStartRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val layersBtn = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), 0, dp(14f), 0)
            background = pillBg()
            addView(UnifiedLineIconView(context, ToolbarIconKind.DEPTH, Color.WHITE, dp(15f)), LinearLayout.LayoutParams(dp(15f), dp(15f)))
            addView(TextView(context).apply {
                text = "Layers"; setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); setPadding(dp(5f), 0, 0, 0)
            })
            setOnClickListener { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); showLayersSheet() }
        }
        topStartRow.addView(layersBtn, LinearLayout.LayoutParams(-2, dp(34f)).apply { marginEnd = dp(6f) })

        notifToggleBtn.apply {
            text = "Notifs"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(12f), 0, dp(12f), 0)
            background = pillBg()
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                toggleNotifPreview(!showNotifPreview)
            }
        }
        topStartRow.addView(notifToggleBtn, LinearLayout.LayoutParams(-2, dp(34f)).apply { marginEnd = dp(6f) })

        mediaToggleBtn.apply {
            text = "♪"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(12f), 0, dp(12f), 0)
            background = pillBg()
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                showMediaPreview = !showMediaPreview
                if (showMediaPreview && editConfig.lockscreenMediaStyle == LockscreenMediaStyle.DISABLED.id) {
                    editConfig = editConfig.copy(lockscreenMediaStyle = LockscreenMediaStyle.DYNAMIC_ISLAND.id)
                }
                isMediaSelected = showMediaPreview
                syncMediaToggleUI()
                onConfigMutated()
            }
        }
        topStartRow.addView(mediaToggleBtn, LinearLayout.LayoutParams(-2, dp(34f)))
        previewCardFrame.addView(topStartRow, LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(dp(14f), dp(14f), dp(14f), dp(14f)) })

        val doneBtn = TextView(context).apply {
            text = "Done"; gravity = Gravity.CENTER; setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); setPadding(dp(14f), 0, dp(14f), 0)
            background = pillBg()
            setOnClickListener { performHapticFeedback(HapticFeedbackConstants.CONFIRM); dismiss(save = true) }
        }
        previewCardFrame.addView(doneBtn, LayoutParams(-2, dp(34f), Gravity.TOP or Gravity.END).apply { setMargins(dp(14f), dp(14f), dp(14f), dp(14f)) })

        fun setupNotifPill(pill: TextView, onClick: () -> Unit) {
            pill.gravity = Gravity.CENTER
            pill.setTextColor(Color.WHITE)
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            pill.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            pill.setPadding(dp(12f), 0, dp(12f), 0)
            pill.background = pillBg()
            pill.setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
        }
        setupNotifPill(notifStylePill) {
            val styles = NotificationStyle.values()
            val nextIdx = (styles.indexOfFirst { it.id == editConfig.notificationStyle } + 1) % styles.size
            editConfig = editConfig.copy(notificationStyle = styles[nextIdx].id)
            syncNotifPreviewUI()
        }
        setupNotifPill(notifSurfacePill) {
            val modes = NotificationSurfaceMode.values()
            val nextIdx = (modes.indexOfFirst { it.id == editConfig.notificationSurfaceMode } + 1) % modes.size
            editConfig = editConfig.copy(notificationSurfaceMode = modes[nextIdx].id)
            syncNotifPreviewUI()
        }
        setupNotifPill(notifMaxPill) {
            val nextMax = if (editConfig.notificationMaxCards >= 5) 1 else (editConfig.notificationMaxCards + 1)
            editConfig = editConfig.copy(notificationMaxCards = nextMax)
            syncNotifPreviewUI()
        }

        notifControlsRow.orientation = LinearLayout.HORIZONTAL
        notifControlsRow.gravity = Gravity.CENTER
        notifControlsRow.visibility = View.GONE
        notifControlsRow.addView(notifStylePill, LinearLayout.LayoutParams(-2, dp(32f)).apply { marginEnd = dp(6f) })
        notifControlsRow.addView(notifSurfacePill, LinearLayout.LayoutParams(-2, dp(32f)).apply { marginEnd = dp(6f) })
        notifControlsRow.addView(notifMaxPill, LinearLayout.LayoutParams(-2, dp(32f)))
        notifModeHintPill.apply {
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(14f), dp(7f), dp(14f), dp(7f))
            background = pillBg()
            visibility = View.GONE
        }
        previewCardFrame.addView(notifModeHintPill, LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM).apply { bottomMargin = dp(64f) })
        previewCardFrame.addView(notifControlsRow, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(12f) })

        previewAreaContainer.addView(previewCardFrame, LayoutParams(-1, -1, Gravity.CENTER))

        styleCarouselView.apply {
            visibility = View.GONE
            sceneProviderForStyle = { id -> sceneParamsFor(syncDate(editConfig.copy(styleId = id)), showUdfps = false) }
            onScrollProgress = { page, frac -> fastScrollView.setPage(page, frac) }
            onStyleSettled = { st ->
                if (st.id != editConfig.styleId) {
                    editConfig = syncDate(editConfig.copy(styleId = st.id))
                    styleNamePill.text = st.name
                    rebuildActionsList()
                }
            }
            onStyleConfirmed = { st ->
                editConfig = syncDate(editConfig.copy(styleId = st.id))
                isStyleBrowseMode = false
                rebuildActionsList()
                syncModeViews(animate = true)
            }
        }
        previewAreaContainer.addView(styleCarouselView, LayoutParams(-1, -1, Gravity.CENTER))

        styleNamePill.apply {
            gravity = Gravity.CENTER; setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); setPadding(dp(14f), dp(6f), dp(14f), dp(6f))
            background = pillBg(); visibility = View.GONE
        }
        previewAreaContainer.addView(styleNamePill, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(24f) })

        rootColumn.addView(previewAreaContainer, LinearLayout.LayoutParams(-1, 0, 1f))
        contextualSlot.setPadding(dp(18f), 0, dp(18f), 0)
        contextualSlot.clipChildren = false
        contextualSlot.clipToPadding = false
        rootColumn.addView(contextualSlot, LinearLayout.LayoutParams(-1, dp(52f)))
        toolbarContainer.setPadding(0, dp(6f), 0, 0)
        rootColumn.addView(toolbarContainer, LinearLayout.LayoutParams(-1, dp(64f)))
        addView(rootColumn, LayoutParams(-1, -1))

        layersScrim.apply { setBackgroundColor(Color.argb(130, 0, 0, 0)); visibility = View.GONE; isClickable = true; setOnClickListener { hideLayersSheet() } }
        layersSheetCard.apply { orientation = LinearLayout.VERTICAL; isClickable = true }
        layersScrim.addView(layersSheetCard, LayoutParams(-1, -2, Gravity.BOTTOM))
        addView(layersScrim, LayoutParams(-1, -1))

        unlockPromptPill.apply {
            text = "Unlock device to customize clock"; setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); setPadding(dp(18f), dp(10f), dp(18f), dp(10f))
            background = GradientDrawable().apply { setColor(Color.argb(215, 24, 26, 32)); cornerRadius = dpf(24f); setStroke(dp(1f), Color.argb(65, 255, 255, 255)) }
            visibility = View.GONE
        }
        addView(unlockPromptPill, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = navBarPadPx + dp(72f) })
        applyRootPadding()
    }

    private fun syncMediaToggleUI() {
        mediaToggleBtn.background = GradientDrawable().apply {
            setColor(if (showMediaPreview) theme.accentColor else Color.argb(115, 0, 0, 0))
            cornerRadius = dpf(18f)
            setStroke(dp(1f), Color.argb(if (showMediaPreview) 140 else 60, 255, 255, 255))
        }
    }

    private fun toggleNotifPreview(enable: Boolean) {
        showNotifPreview = enable
        syncNotifPreviewUI()
    }

    private fun syncNotifPreviewUI() {
        val st = NotificationStyle.fromId(editConfig.notificationStyle)
        val surf = NotificationSurfaceMode.fromId(editConfig.notificationSurfaceMode)
        notifStylePill.text = "${st.label} ▾"
        notifSurfacePill.text = "${surf.label} ▾"
        notifMaxPill.text = "Max ${editConfig.notificationMaxCards}"

        val showSurface = st == NotificationStyle.GROUPED_CARDS ||
            st == NotificationStyle.FROSTED_PILL ||
            (st == NotificationStyle.ICONS_ONLY && editConfig.notificationIconsBackdrop)
        notifSurfacePill.visibility = if (showSurface) View.VISIBLE else View.GONE
        notifMaxPill.visibility = if (st == NotificationStyle.GROUPED_CARDS) View.VISIBLE else View.GONE
        notifControlsRow.visibility = if (showNotifPreview) View.VISIBLE else View.GONE

        if (showNotifPreview && (st == NotificationStyle.STOCK || st == NotificationStyle.HIDDEN)) {
            notifModeHintPill.text = if (st == NotificationStyle.STOCK) {
                "Using Stock Android Notifications"
            } else {
                "Lockscreen Notifications Hidden"
            }
            notifModeHintPill.visibility = View.VISIBLE
        } else {
            notifModeHintPill.visibility = View.GONE
        }

        notifToggleBtn.background = GradientDrawable().apply {
            setColor(if (showNotifPreview) theme.accentColor else Color.argb(115, 0, 0, 0))
            cornerRadius = dpf(18f)
            setStroke(dp(1f), Color.argb(if (showNotifPreview) 140 else 60, 255, 255, 255))
        }
        syncMediaToggleUI()

        val targetCollapseP = if (!showNotifPreview) {
            0f
        } else {
            val previewGroups = CaveArtNotifSystemBridge.activeGroups.ifEmpty { NotificationKitSampleProvider.getSamples() }
            LockscreenLayoutSolver.solve(
                context = context,
                config = editConfig,
                screenW = CaveArtXposedModule.screenW,
                screenH = CaveArtXposedModule.screenH,
                density = density,
                statusBarPadPx = statusBarPadPx,
                navBarPadPx = navBarPadPx,
                groups = previewGroups,
                peekGroupId = previewCanvasView.currentPeekGroupId(),
                expandedGroupId = previewCanvasView.currentExpandedGroupId(),
                expandProgress = 1f,
                udfpsY = CaveArtXposedModule.cachedUdfpsY,
                udfpsRadius = CaveArtXposedModule.cachedUdfpsRadius,
                collisionMap = editCollisionMap,
                isPreviewMode = true
            ).targetCollapseProgress
        }
        val target = (targetCollapseP.coerceIn(0f, 1f)) * 100f
        notifPreviewSpring?.cancel()
        notifPreviewHolder.value = notifPreviewProgress * 100f
        notifPreviewSpring = SpringAnimation(notifPreviewHolder).apply {
            spring = SpringForce(target).apply {
                stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
                dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING
            }
            addUpdateListener { _, value, _ ->
                notifPreviewProgress = (value / 100f).coerceIn(0f, 1f)
                previewCanvasView.invalidate()
            }
            start()
        }
        previewCanvasView.invalidate()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val areaW = previewAreaContainer.width - previewAreaContainer.paddingLeft - previewAreaContainer.paddingRight
        val areaH = previewAreaContainer.height - previewAreaContainer.paddingTop - previewAreaContainer.paddingBottom
        if (areaW > 0 && areaH > 0) {
            val aspect = (CaveArtXposedModule.screenW / CaveArtXposedModule.screenH.coerceAtLeast(1f)).coerceIn(0.35f, 0.75f)
            val maxW = areaW - dp(32f)
            var h = areaH
            var w = (h * aspect).roundToInt()
            if (w > maxW) { w = maxW; h = (w / aspect).roundToInt() }
            val lp = previewCardFrame.layoutParams
            if (lp.width != w || lp.height != h) { lp.width = w; lp.height = h; previewCardFrame.layoutParams = lp }
        }
    }

    fun showUnlockPromptPill() {
        visibility = View.VISIBLE
        rootColumn.visibility = View.GONE; layersScrim.visibility = View.GONE
        backdropImageView.visibility = View.GONE; backdropTintView.visibility = View.GONE
        unlockPromptPill.visibility = View.VISIBLE; unlockPromptPill.alpha = 0f
        unlockPromptPill.animate().alpha(1f).setDuration(180L).withEndAction {
            postDelayed({
                if (!CaveArtXposedModule.isEditModeActive) {
                    unlockPromptPill.animate().alpha(0f).setDuration(200L).withEndAction {
                        unlockPromptPill.visibility = View.GONE
                        visibility = View.GONE
                        (parent as? ViewGroup)?.removeView(this@LockscreenEditorOverlay)
                    }.start()
                }
            }, 2200L)
        }.start()
    }

    fun openEditor() {
        val clock = CaveArtXposedModule.activeClock ?: return
        animate().cancel()
        animate().setListener(null)
        previewCardFrame.animate().cancel()
        rootColumn.animate().cancel()
        backdropImageView.animate().cancel()

        isClickable = true
        isFocusable = true
        isFocusableInTouchMode = true
        initialConfig = clock.clockConfig
        editConfig = syncDate(initialConfig)
        editCollisionMap = clock.collisionMap
        isDepthEnabled = editConfig.isDepthEnabled; depthOcclusionLimit = editConfig.depthOcclusionLimit
        bgVibrance = getSettingFloat(context, "layer_structure", 0f)
        bgOpacity = getSettingFloat(context, "layer_bg_opacity", 1f)
        subjectOpacity = getSettingFloat(context, "layer_subject_opacity", 1f)
        wallpaperZoom = clock.telemetryZoom
        fastScrollStyle = getSettingInt(context, "scroll_style", 0)
        backdropStyle = BackdropStyle.fromId(
            getSettingInt(context, "backdrop_style", BackdropStyle.BLUR_BACKGROUND.id)
        )
        showNotifPreview = false
        showMediaPreview = (editConfig.lockscreenMediaStyle != LockscreenMediaStyle.DISABLED.id)
        notifPreviewProgress = 0f
        isMediaSelected = false

        activeLayerScope = EditorLayerScope.CLOCK; isStyleBrowseMode = false; activeActionIndex = 0
        isLayersSheetVisible = false; layersScrim.visibility = View.GONE; unlockPromptPill.visibility = View.GONE

        val (resolvedTheme, resolvedPalette) = LockscreenOverlayPanels.resolveTheme(context, paletteColors, backdropStyle)
        theme = resolvedTheme; paletteColors = resolvedPalette
        backdropOpaqueBase.setBackgroundColor(if (theme.isNight) Color.BLACK else Color.parseColor("#E8EEF2"))
        backdropTintView.background = LockscreenOverlayPanels.buildBackdropOverlayDrawable(theme, backdropStyle)
        backdropTintView.visibility = View.VISIBLE

        val hasCachedWp = cachedWpBitmap?.let { !it.isRecycled } == true
        val hasCachedBlur = cachedBlurBitmap?.let { !it.isRecycled } == true && cachedBlurStyle == backdropStyle
        if (hasCachedWp) wallpaperBitmap = cachedWpBitmap
        if (backdropStyle == BackdropStyle.OFF) {
            backdropImageView.visibility = View.GONE
        } else {
            backdropImageView.visibility = View.VISIBLE
            if (hasCachedBlur) {
                blurredBackdrop = cachedBlurBitmap
                backdropImageView.setImageBitmap(cachedBlurBitmap)
                backdropImageView.alpha = 1f
            } else {
                backdropImageView.setImageDrawable(null)
                backdropImageView.alpha = 0f
            }
        }

        CaveArtXposedModule.setEditMode(true)
        rootColumn.visibility = View.VISIBLE
        visibility = View.VISIBLE
        alpha = 1f

        syncNotifPreviewUI()
        loadAssetsAsync()
        rebuildActionsList()
        syncModeViews(animate = false)
        startKeepAwake(); syncContinuousFrameLoop()

        previewCardFrame.alpha = 0f
        previewCardFrame.scaleX = 1.05f
        previewCardFrame.scaleY = 1.05f
        rootColumn.alpha = 0f
        rootColumn.translationY = dpf(28f)
        SpringAnimation(previewCardFrame, DynamicAnimation.SCALE_X, 1f).apply {
            spring.stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
            spring.dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING
            start()
        }
        SpringAnimation(previewCardFrame, DynamicAnimation.SCALE_Y, 1f).apply {
            spring.stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
            spring.dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING
            start()
        }
        SpringAnimation(previewCardFrame, DynamicAnimation.ALPHA, 1f).apply {
            spring.stiffness = M3MotionTokens.DEFAULT_EFFECTS_STIFFNESS
            spring.dampingRatio = M3MotionTokens.DEFAULT_EFFECTS_DAMPING
            start()
        }
        SpringAnimation(rootColumn, DynamicAnimation.TRANSLATION_Y, 0f).apply {
            spring.stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
            spring.dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING
            start()
        }
        SpringAnimation(rootColumn, DynamicAnimation.ALPHA, 1f).apply {
            spring.stiffness = M3MotionTokens.DEFAULT_EFFECTS_STIFFNESS
            spring.dampingRatio = M3MotionTokens.DEFAULT_EFFECTS_DAMPING
            start()
        }
        requestApplyInsets(); requestFocus()
    }

    fun handleBackPressed(): Boolean {
        if (isLayersSheetVisible) { hideLayersSheet(); return true }
        dismiss(save = false)
        return true
    }

    fun dismissImmediate(save: Boolean = false) {
        stopKeepAwake(); stopContinuousFrameLoop()
        notifPreviewSpring?.cancel()
        animate().cancel()
        animate().setListener(null)
        previewCardFrame.animate().cancel()
        rootColumn.animate().cancel()
        backdropImageView.animate().cancel()
        isLayersSheetVisible = false; layersScrim.visibility = View.GONE

        if (save) {
            val finalCfg = syncDate(editConfig.copy(isDepthEnabled = isDepthEnabled, depthOcclusionLimit = depthOcclusionLimit))
            CaveArtXposedModule.applyLiveEditPreview(finalCfg, editCollisionMap)
            LockscreenOverlayPanels.persistAllToCaveArt(
                context, finalCfg, editCollisionMap, isDepthEnabled, depthOcclusionLimit, bgVibrance, subjectOpacity, bgOpacity
            )
        } else if (CaveArtXposedModule.isEditModeActive) {
            CaveArtXposedModule.applyLiveEditPreview(initialConfig, CaveArtXposedModule.activeClock?.collisionMap)
        }

        CaveArtXposedModule.isEditorDismissing = false
        CaveArtXposedModule.setEditMode(false)
        isClickable = false
        isFocusable = false
        isFocusableInTouchMode = false
        visibility = View.GONE
        backdropImageView.setImageDrawable(null)
        if (blurredBackdrop !== cachedBlurBitmap) {
            blurredBackdrop?.takeIf { !it.isRecycled }?.recycle()
        }
        blurredBackdrop = null
        if (wallpaperBitmap !== cachedWpBitmap) {
            wallpaperBitmap?.takeIf { !it.isRecycled }?.recycle()
        }
        wallpaperBitmap = null
        (parent as? ViewGroup)?.removeView(this)
    }

    fun dismiss(save: Boolean) {
        if (!CaveArtXposedModule.isEditModeActive) return
        stopKeepAwake(); stopContinuousFrameLoop()
        notifPreviewSpring?.cancel()
        isLayersSheetVisible = false; layersScrim.visibility = View.GONE

        if (save) {
            val finalCfg = syncDate(editConfig.copy(isDepthEnabled = isDepthEnabled, depthOcclusionLimit = depthOcclusionLimit))
            CaveArtXposedModule.applyLiveEditPreview(finalCfg, editCollisionMap)
            LockscreenOverlayPanels.persistAllToCaveArt(
                context, finalCfg, editCollisionMap, isDepthEnabled, depthOcclusionLimit, bgVibrance, subjectOpacity, bgOpacity
            )
        } else {
            CaveArtXposedModule.applyLiveEditPreview(initialConfig, CaveArtXposedModule.activeClock?.collisionMap)
        }

        CaveArtXposedModule.isEditorDismissing = true
        CaveArtXposedModule.setEditMode(false)
        isClickable = false
        isFocusable = false
        isFocusableInTouchMode = false
        animate().cancel()
        animate().alpha(0f).setDuration(170L).withEndAction {
            visibility = View.GONE
            backdropImageView.setImageDrawable(null)
            if (blurredBackdrop !== cachedBlurBitmap) {
                blurredBackdrop?.takeIf { !it.isRecycled }?.recycle()
            }
            blurredBackdrop = null
            if (wallpaperBitmap !== cachedWpBitmap) {
                wallpaperBitmap?.takeIf { !it.isRecycled }?.recycle()
            }
            wallpaperBitmap = null
            (parent as? ViewGroup)?.removeView(this@LockscreenEditorOverlay)
            CaveArtXposedModule.revealNotificationsAfterDismiss()
        }.start()
    }

    private fun loadAssetsAsync() {
        val clock = CaveArtXposedModule.activeClock
        val styleNow = backdropStyle
        depthMaskBitmap = clock?.depthMaskBitmap; rawDepthBitmap = clock?.rawDepthBitmap
        val reuseWp = cachedWpBitmap?.takeIf { !it.isRecycled }
        val reuseBlur = if (cachedBlurStyle == styleNow) cachedBlurBitmap?.takeIf { !it.isRecycled } else null
        Thread {
            val latestScroll = getSettingInt(context, "scroll_style", fastScrollStyle)
            val wp = reuseWp ?: LockscreenOverlayPanels.loadLockWallpaperBitmap(context)
            val blurred = if (styleNow != BackdropStyle.OFF) {
                reuseBlur ?: wp?.let { LockscreenSceneRenderer.createBlurredBackdrop(it, styleNow) }
            } else null
            val mask = depthMaskBitmap ?: LockscreenOverlayPanels.decodeStreamBitmap(context, "content://com.android.CaveArt.settings/depth_mask")
            val raw = rawDepthBitmap ?: LockscreenOverlayPanels.decodeStreamBitmap(context, "content://com.android.CaveArt.settings/raw_depth")
            val extracted = if (paletteColors.isEmpty() && wp != null) MonetEngine.extractPaletteFromBitmap(wp, theme.isNight).allColors else null

            post {
                if (!CaveArtXposedModule.isEditModeActive) {
                    if (wp !== cachedWpBitmap) wp?.takeIf { !it.isRecycled }?.recycle()
                    if (blurred !== cachedBlurBitmap) blurred?.takeIf { !it.isRecycled }?.recycle()
                    return@post
                }
                fastScrollStyle = latestScroll
                fastScrollView.setScrollStyle(latestScroll)
                if (wp != null) {
                    if (cachedWpBitmap !== wp) cachedWpBitmap?.takeIf { !it.isRecycled }?.recycle()
                    cachedWpBitmap = wp
                    wallpaperBitmap = wp
                }
                if (blurred != null && styleNow != BackdropStyle.OFF) {
                    val wasAlreadyShowing = blurredBackdrop === blurred && backdropImageView.alpha >= 0.99f
                    if (cachedBlurBitmap !== blurred) cachedBlurBitmap?.takeIf { !it.isRecycled }?.recycle()
                    cachedBlurBitmap = blurred
                    cachedBlurStyle = styleNow
                    blurredBackdrop = blurred
                    backdropImageView.setImageBitmap(blurred)
                    if (!wasAlreadyShowing) {
                        backdropImageView.alpha = 0f
                        backdropImageView.animate().alpha(1f).setDuration(180L).start()
                    }
                }
                if (mask != null) depthMaskBitmap = mask
                if (raw != null) rawDepthBitmap = raw
                if (!extracted.isNullOrEmpty()) {
                    paletteColors = extracted
                    theme = theme.copy(accentColor = extracted.first())
                    refreshContextualSlot()
                }
                previewCanvasView.invalidate(); styleCarouselView.notifyAssetsLoaded()
            }
        }.start()
    }

    private fun focusScope(scope: EditorLayerScope) {
        activeLayerScope = scope; isStyleBrowseMode = false; activeActionIndex = 0
        rebuildActionsList(); syncModeViews(animate = false)
    }

    private fun rebuildActionsList() {
        currentActions = LockscreenOverlayPanels.buildActions(
            context, activeLayerScope, editConfig, statusBarPadPx,
            { depthOcclusionLimit }, { v -> depthOcclusionLimit = v; editConfig = editConfig.copy(depthOcclusionLimit = v); previewCanvasView.invalidate() },
            { wallpaperZoom }, { v -> wallpaperZoom = v; previewCanvasView.invalidate() },
            { bgVibrance }, { v -> bgVibrance = v; previewCanvasView.invalidate() },
            { bgOpacity }, { v -> bgOpacity = v; previewCanvasView.invalidate() },
            { subjectOpacity }, { v -> subjectOpacity = v; previewCanvasView.invalidate() }
        ) { next -> editConfig = next; onConfigMutated() }
        if (activeActionIndex >= currentActions.size) activeActionIndex = 0
    }

    private fun syncModeViews(animate: Boolean) {
        if (isStyleBrowseMode) {
            previewCardFrame.visibility = View.GONE; styleCarouselView.visibility = View.VISIBLE
            styleCarouselView.setCurrentStyle(editConfig.styleId)
            styleNamePill.visibility = View.VISIBLE; styleNamePill.text = ClockEngine.getStyle(editConfig.styleId).name
        } else {
            styleCarouselView.visibility = View.GONE; styleNamePill.visibility = View.GONE
            previewCardFrame.visibility = View.VISIBLE
            if (animate) {
                previewCardFrame.alpha = 0f; previewCardFrame.scaleX = 0.94f; previewCardFrame.scaleY = 0.94f
                previewCardFrame.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200L).start()
            }
            previewCanvasView.invalidate()
        }
        refreshContextualSlot(); refreshBottomToolbarStrip()
    }

    private fun refreshContextualSlot() {
        if (isStyleBrowseMode) {
            contextualSlot.removeAllViews()
            fastScrollView.apply {
                setScrollStyle(fastScrollStyle)
                setPageCount(ClockEngine.styles.size)
                setPage(ClockEngine.styles.indexOfFirst { it.id == editConfig.styleId }.coerceAtLeast(0), 0f)
                setColors(theme.accentColor, theme.onSurfaceColor)
                onPageSelected = { page ->
                    ClockEngine.styles.getOrNull(page)?.let { settled ->
                        if (settled.id != editConfig.styleId) {
                            editConfig = syncDate(editConfig.copy(styleId = settled.id))
                            styleNamePill.text = settled.name
                            styleCarouselView.smoothScrollToPage(page)
                            onConfigMutated()
                        }
                    }
                }
            }
            contextualSlot.addView(fastScrollView, LayoutParams(dp(190f), dp(32f), Gravity.CENTER))
            return
        }
        val action = currentActions.getOrNull(activeActionIndex) ?: return
        LockscreenOverlayPanels.populateContextualSlot(
            context, contextualSlot, action, editConfig, theme, paletteColors, isDepthEnabled, depthMaskBitmap, statusBarPadPx,
            onConfigUpdated = { next, rebuild ->
                editConfig = syncDate(next)
                if (rebuild) { rebuildActionsList(); refreshBottomToolbarStrip() }
                refreshContextualSlot(); onConfigMutated()
            },
            onDepthToggled = { next -> isDepthEnabled = next }
        )
    }

    private fun refreshBottomToolbarStrip() {
        LockscreenOverlayPanels.populateBottomToolbarStrip(
            context, toolbarContainer, currentActions, activeLayerScope == EditorLayerScope.CLOCK,
            isStyleBrowseMode, activeActionIndex, theme,
            onSelectStyle = { activeLayerScope = EditorLayerScope.CLOCK; isStyleBrowseMode = true; rebuildActionsList(); syncModeViews(animate = true) },
            onSelectAction = { idx -> isStyleBrowseMode = false; activeActionIndex = idx; syncModeViews(animate = false) }
        )
    }

    private fun showLayersSheet() {
        isLayersSheetVisible = true
        LockscreenOverlayPanels.populateLayersSheet(
            context, layersSheetCard, theme, isDepthEnabled, activeLayerScope,
            notifConfig = editConfig,
            onDiscard = { dismiss(save = false) },
            onToggleDepth = {
                isDepthEnabled = !isDepthEnabled; editConfig = editConfig.copy(isDepthEnabled = isDepthEnabled)
                previewCanvasView.invalidate(); showLayersSheet()
            },
            onSelectScope = { scope -> focusScope(scope); hideLayersSheet() },
            onUpdateNotifConfig = { nextCfg ->
                editConfig = nextCfg
                syncNotifPreviewUI()
                showLayersSheet()
            }
        )
        layersScrim.visibility = View.VISIBLE
        layersScrim.alpha = 0f
        layersSheetCard.translationY = dpf(140f)
        SpringAnimation(layersScrim, DynamicAnimation.ALPHA, 1f).apply {
            spring.stiffness = M3MotionTokens.DEFAULT_EFFECTS_STIFFNESS
            spring.dampingRatio = M3MotionTokens.DEFAULT_EFFECTS_DAMPING
            start()
        }
        SpringAnimation(layersSheetCard, DynamicAnimation.TRANSLATION_Y, 0f).apply {
            spring.stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
            spring.dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING
            start()
        }
    }

    private fun hideLayersSheet() {
        if (!isLayersSheetVisible) return
        isLayersSheetVisible = false
        SpringAnimation(layersSheetCard, DynamicAnimation.TRANSLATION_Y, dpf(140f)).apply {
            spring.stiffness = M3MotionTokens.FAST_SPATIAL_STIFFNESS
            spring.dampingRatio = 0.90f
            start()
        }
        SpringAnimation(layersScrim, DynamicAnimation.ALPHA, 0f).apply {
            spring.stiffness = M3MotionTokens.FAST_EFFECTS_STIFFNESS
            spring.dampingRatio = M3MotionTokens.FAST_EFFECTS_DAMPING
            addEndListener { _, _, _, _ -> if (!isLayersSheetVisible) layersScrim.visibility = View.GONE }
            start()
        }
    }

    private fun onConfigMutated() {
        editConfig = syncDate(editConfig)
        syncContinuousFrameLoop()
        val style = ClockEngine.getStyle(editConfig.styleId)
        if (style.needsCollisionMap(editConfig) && editCollisionMap == null && depthMaskBitmap != null) {
            val mask = depthMaskBitmap!!; val zoom = wallpaperZoom
            Thread {
                val arr = AdaptiveClockHelper.generateCollisionMap(mask, CaveArtXposedModule.screenW, CaveArtXposedModule.screenH, zoom)
                    .split(",").mapNotNull { it.toFloatOrNull() }.toFloatArray()
                post { editCollisionMap = arr; previewCanvasView.invalidate(); styleCarouselView.invalidateActiveCard() }
            }.start()
        }
        if (showNotifPreview) syncNotifPreviewUI()
        previewCanvasView.invalidate(); styleCarouselView.invalidateActiveCard()
    }

    private fun syncDate(cfg: LockscreenConfig) = LockscreenSceneRenderer.clampConfigToScreen(
        context, cfg, CaveArtXposedModule.screenW, CaveArtXposedModule.screenH, density, statusBarPadPx, navBarPadPx
    )

    private fun sceneParamsFor(
        cfg: LockscreenConfig,
        showUdfps: Boolean,
        showMediaResizer: Boolean = false,
        heroPosterP: Float = 0f,
        mediaOverride: RectF? = null
    ): LockscreenSceneParams {
        val mediaActive = showMediaPreview && LockscreenMediaStyle.fromId(cfg.lockscreenMediaStyle) != LockscreenMediaStyle.DISABLED
        val sampleMedia = if (mediaActive) NotificationKitSampleProvider.getMediaSamples(0) else null
        val previewGroups = if (showNotifPreview) {
            CaveArtNotifSystemBridge.activeGroups.ifEmpty { NotificationKitSampleProvider.getSamples() }
        } else null
        val solvedCollapse = if (mediaActive) {
            LockscreenLayoutSolver.solve(
                context = context,
                config = cfg,
                screenW = CaveArtXposedModule.screenW,
                screenH = CaveArtXposedModule.screenH,
                density = density,
                statusBarPadPx = statusBarPadPx,
                navBarPadPx = navBarPadPx,
                groups = previewGroups.orEmpty(),
                peekGroupId = previewCanvasView.currentPeekGroupId(),
                expandedGroupId = previewCanvasView.currentExpandedGroupId(),
                expandProgress = 1f,
                udfpsY = CaveArtXposedModule.cachedUdfpsY,
                udfpsRadius = CaveArtXposedModule.cachedUdfpsRadius,
                collisionMap = editCollisionMap,
                isPreviewMode = true,
                mediaSnapshot = sampleMedia,
                mediaExpandProgress = heroPosterP,
                mediaOverrideRect = mediaOverride
            ).targetCollapseProgress
        } else 0f
        return LockscreenSceneParams(
            screenW = CaveArtXposedModule.screenW,
            screenH = CaveArtXposedModule.screenH,
            density = density,
            wallpaperBitmap = wallpaperBitmap,
            depthMaskBitmap = depthMaskBitmap,
            rawDepthBitmap = rawDepthBitmap,
            collisionMap = editCollisionMap,
            config = cfg,
            isDepthEnabled = isDepthEnabled,
            wallpaperZoom = wallpaperZoom,
            bgVibrance = bgVibrance,
            bgOpacity = bgOpacity,
            subjectOpacity = subjectOpacity,
            showUdfps = showUdfps,
            udfpsX = CaveArtXposedModule.cachedUdfpsX,
            udfpsY = CaveArtXposedModule.cachedUdfpsY,
            udfpsRadius = CaveArtXposedModule.cachedUdfpsRadius,
            notificationProgress = maxOf(notifPreviewProgress, heroPosterP, solvedCollapse),
            previewNotifications = previewGroups,
            isPreviewMode = true,
            mediaSnapshot = sampleMedia,
            mediaExpandProgress = heroPosterP,
            showMediaResizeOverlay = mediaActive && showMediaResizer,
            mediaOverrideRect = mediaOverride
        )
    }

    private fun syncContinuousFrameLoop() {
        val run = CaveArtXposedModule.isEditModeActive && ClockEngine.getStyle(editConfig.styleId).needsContinuousFrames(editConfig, notifPreviewProgress)
        if (run && !frameLoopRunning) { frameLoopRunning = true; Choreographer.getInstance().postFrameCallback(frameCallback) }
        else if (!run && frameLoopRunning) stopContinuousFrameLoop()
    }

    private fun stopContinuousFrameLoop() { frameLoopRunning = false; Choreographer.getInstance().removeFrameCallback(frameCallback) }

    @Suppress("DEPRECATION")
    private fun startKeepAwake() {
        keepScreenOn = true; CaveArtXposedModule.activeRootLayout?.keepScreenOn = true; pokeUserActivity()
        try {
            if (editorWakeLock == null && powerManager != null) {
                editorWakeLock = powerManager.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ON_AFTER_RELEASE, "CaveArt:LockscreenEditor")
                    .apply { setReferenceCounted(false) }
            }
            editorWakeLock?.acquire(10 * 60 * 1000L)
        } catch (_: Throwable) {}
        keepAwakeHandler.removeCallbacks(keepAwakeRunnable); keepAwakeHandler.postDelayed(keepAwakeRunnable, 3000L)
    }

    private fun stopKeepAwake() {
        keepAwakeHandler.removeCallbacks(keepAwakeRunnable); keepScreenOn = false
        CaveArtXposedModule.activeRootLayout?.keepScreenOn = false
        try { if (editorWakeLock?.isHeld == true) editorWakeLock?.release() } catch (_: Throwable) {}
    }

    private fun pokeUserActivity() {
        try {
            powerManager?.javaClass?.getMethod("userActivity", Long::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                ?.invoke(powerManager, SystemClock.uptimeMillis(), 2, 0)
        } catch (_: Throwable) {}
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (CaveArtXposedModule.isEditModeActive) pokeUserActivity()
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) return handleBackPressed()
        return super.dispatchKeyEvent(event)
    }

    override fun onDetachedFromWindow() { stopKeepAwake(); stopContinuousFrameLoop(); notifPreviewSpring?.cancel(); super.onDetachedFromWindow() }
}
