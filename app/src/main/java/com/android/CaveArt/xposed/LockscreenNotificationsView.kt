package com.android.CaveArt.xposed

import android.app.Notification
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.notification.StatusBarNotification
import android.text.TextUtils
import android.util.TypedValue
import android.view.*
import android.widget.*
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.android.CaveArt.lockscreenkit.*
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class LockscreenNotificationsView(context: Context) : FrameLayout(context) {

    var clockConfig: LockscreenConfig = LockscreenConfig()
    var groups: List<LockNotifAppGroup> = emptyList()
    var isDozingState: Boolean = false
    var dozeAmount: Float = 0f

    private var expandedGroupId: String? = null
    private var collapsingGroupId: String? = null
    private var expandProgress: Float = 0f
    private val expandHolder = FloatValueHolder(0f)
    private var expandSpring: SpringAnimation? = null

    private var peekGroupId: String? = null
    private var peekProgress: Float = 0f
    private var peekAlphaScale: Float = 0f
    private val peekHolder = FloatValueHolder(0f)
    private val peekAlphaHolder = FloatValueHolder(0f)
    private var peekSpring: SpringAnimation? = null
    private var peekAlphaSpring: SpringAnimation? = null
    private var peekSwipeOffsetPx: Float = 0f
    private var swipingPeek: Boolean = false

    private var swipingGroupId: String? = null
    private var swipeOffsetPx: Float = 0f
    private val swipeHolder = FloatValueHolder(0f)
    private var swipeSpring: SpringAnimation? = null
    private var crossedDismissThreshold: Boolean = false

    private var dismissingGroupId: String? = null
    private var dismissCollapseScale: Float = 1f
    private val collapseHolder = FloatValueHolder(1f)
    private var collapseSpring: SpringAnimation? = null

    private var pressedTarget: NotificationHitTarget? = null
    private var pressScale: Float = 1f
    private val pressHolder = FloatValueHolder(1f)
    private var pressSpring: SpringAnimation? = null

    private var knownGroupIds: Set<String> = emptySet()
    private var newGroupIds: Set<String> = emptySet()
    private var entryProgress: Float = 1f
    private val entryHolder = FloatValueHolder(1f)
    private var entrySpring: SpringAnimation? = null

    private var lastHitLayout = NotificationHitLayout()
    private var lastExpansionDeltaPx = 0f
    private val screenPos = IntArray(2)
    private val scrollPos = IntArray(2)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var velocityTracker: VelocityTracker? = null

    private var downScreenX = 0f
    private var downScreenY = 0f
    private var downTarget: NotificationHitTarget? = null
    private var isTrackingHorizontal = false
    private var isTrackingTouch = false

    private var cachedWallpaperThumb: Bitmap? = null
    private var cachedWallpaperColors: WallpaperColors? = null
    private var colorsChangedListener: Any? = null

    private val progressWatcherHandler = Handler(Looper.getMainLooper())
    private var progressWatcherActive = false
    private fun hasLiveOngoingContent(): Boolean {
        return groups.any { g ->
            g.items.any { it.hasProgress || it.usesChronometer || !it.isClearable }
        }
    }

    private val progressWatcherRunnable = object : Runnable {
        override fun run() {
            val hasLive = hasLiveOngoingContent()
            if (!isAttachedToWindow || visibility != View.VISIBLE || isDozingState || dozeAmount >= 0.5f ||
                !CaveArtXposedModule.isKeyguardActive(context) || !hasLive
            ) {
                progressWatcherActive = false
                return
            }
            CaveArtNotifSystemBridge.scheduleRefresh(context, immediate = false)
            if (!useRemoteCardsMode()) invalidate()
            progressWatcherHandler.postDelayed(this, 500L)
        }
    }

    private val density = resources.displayMetrics.density
    private val sidePadPx = (NotificationThemeSpec.CARD_SIDE_PADDING_DP * density).roundToInt()
    private val cardGapPx = (NotificationThemeSpec.CARD_GAP_DP * density).roundToInt()
    private var maxScrollHeightPx = (600f * density).roundToInt()

    private open inner class M3SpringScrollView(
        ctx: Context,
        private val allowEmptyOverscrollCapture: Boolean = true
    ) : ScrollView(ctx) {
        private var downRawX = 0f
        private var downRawY = 0f
        private var lastRawY = 0f
        private var overscrollRaw = 0f
        private var currentStretchY = 0f
        private var isManualOverscrollDrag = false
        private var flingBounced = false
        private val overscrollHolder = FloatValueHolder(0f)
        private var overscrollSpring: SpringAnimation? = null

        init {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }

        private fun disallowParentsIntercept(disallow: Boolean) {
            var p: ViewParent? = parent
            while (p != null) {
                p.requestDisallowInterceptTouchEvent(disallow)
                p = p.parent
            }
        }

        private fun contentScrollRangeY(): Int {
            val child = getChildAt(0) ?: return 0
            return max(0, child.height - (height - paddingTop - paddingBottom))
        }

        private fun applyOverscrollTransform(rawPx: Float) {
            val child = getChildAt(0) ?: return
            val maxExtent = 54f * density
            val damped = M3NotifPhysicsMath.rubberBand(rawPx, maxExtent, dragFactor = 0.52f)
            currentStretchY = damped
            if (abs(damped) < 0.25f) {
                child.translationY = 0f
                child.scaleY = 1f
            } else {
                val h = child.height.toFloat().coerceAtLeast(120f * density)
                child.pivotX = child.width * 0.5f
                child.pivotY = if (damped > 0f) 0f else h
                child.translationY = damped * 0.55f
                child.scaleY = 1f + (abs(damped) / (h + 160f * density)).coerceAtMost(0.055f)
            }
        }

        private fun releaseOverscrollSpring() {
            if (abs(overscrollRaw) < 0.5f && abs(currentStretchY) < 0.5f) {
                overscrollRaw = 0f
                applyOverscrollTransform(0f)
                return
            }
            overscrollSpring?.cancel()
            overscrollHolder.value = overscrollRaw
            overscrollSpring = SpringAnimation(overscrollHolder).apply {
                minimumVisibleChange = 0.5f
                spring = SpringForce(0f).apply {
                    stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
                    dampingRatio = 0.76f
                }
                addUpdateListener { _, value, _ ->
                    overscrollRaw = value
                    applyOverscrollTransform(value)
                }
                addEndListener { _, _, _, _ ->
                    overscrollRaw = 0f
                    applyOverscrollTransform(0f)
                }
                start()
            }
        }

        private fun triggerFlingImpactBounce(impulseVelocity: Float) {
            overscrollSpring?.cancel()
            overscrollHolder.value = 0f
            overscrollSpring = SpringAnimation(overscrollHolder).apply {
                minimumVisibleChange = 0.5f
                setStartVelocity(impulseVelocity)
                spring = SpringForce(0f).apply {
                    stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
                    dampingRatio = 0.72f
                }
                addUpdateListener { _, value, _ ->
                    overscrollRaw = value
                    applyOverscrollTransform(value)
                }
                addEndListener { _, _, _, _ ->
                    overscrollRaw = 0f
                    applyOverscrollTransform(0f)
                }
                start()
            }
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    overscrollSpring?.cancel()
                    flingBounced = false
                    isManualOverscrollDrag = false
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    lastRawY = ev.rawY
                    disallowParentsIntercept(true)
                    return super.onInterceptTouchEvent(ev)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = abs(ev.rawX - downRawX)
                    val dy = abs(ev.rawY - downRawY)
                    if (dx > touchSlop && dx > dy * 1.25f) {
                        return false
                    }
                    if (contentScrollRangeY() > 0 && dy > touchSlop * 0.8f && dy > dx * 1.1f) {
                        lastRawY = ev.rawY
                        disallowParentsIntercept(true)
                        super.onInterceptTouchEvent(ev)
                        return true
                    }
                    if (allowEmptyOverscrollCapture && contentScrollRangeY() == 0 && dy > touchSlop && dy > dx * 1.1f) {
                        isManualOverscrollDrag = true
                        lastRawY = ev.rawY
                        disallowParentsIntercept(true)
                        return true
                    }
                    return super.onInterceptTouchEvent(ev)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    disallowParentsIntercept(false)
                    isManualOverscrollDrag = false
                }
            }
            return super.onInterceptTouchEvent(ev)
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    overscrollSpring?.cancel()
                    flingBounced = false
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    lastRawY = ev.rawY
                    disallowParentsIntercept(true)
                    super.onTouchEvent(ev)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = ev.rawY - lastRawY
                    lastRawY = ev.rawY
                    if (isManualOverscrollDrag || (allowEmptyOverscrollCapture && contentScrollRangeY() == 0)) {
                        overscrollRaw += dy
                        applyOverscrollTransform(overscrollRaw)
                        return true
                    }
                    if (contentScrollRangeY() == 0) return true
                    flingBounced = false
                    super.onTouchEvent(ev)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    disallowParentsIntercept(false)
                    val wasManual = isManualOverscrollDrag
                    isManualOverscrollDrag = false
                    if (!wasManual) super.onTouchEvent(ev)
                    releaseOverscrollSpring()
                    return true
                }
            }
            return super.onTouchEvent(ev)
        }

        override fun overScrollBy(
            deltaX: Int, deltaY: Int, scrollX: Int, scrollY: Int,
            scrollRangeX: Int, scrollRangeY: Int,
            maxOverScrollX: Int, maxOverScrollY: Int, isTouchEvent: Boolean
        ): Boolean {
            var adjustedDeltaY = deltaY
            if (isTouchEvent) {
                if (overscrollRaw > 0f && adjustedDeltaY > 0) {
                    val absorb = minOf(overscrollRaw, adjustedDeltaY.toFloat())
                    overscrollRaw -= absorb
                    adjustedDeltaY = (adjustedDeltaY - absorb).roundToInt()
                    applyOverscrollTransform(overscrollRaw)
                } else if (overscrollRaw < 0f && adjustedDeltaY < 0) {
                    val absorb = minOf(-overscrollRaw, (-adjustedDeltaY).toFloat())
                    overscrollRaw += absorb
                    adjustedDeltaY = (adjustedDeltaY + absorb).roundToInt()
                    applyOverscrollTransform(overscrollRaw)
                }
                val targetY = scrollY + adjustedDeltaY
                if (targetY < 0) {
                    overscrollRaw += -targetY.toFloat()
                    applyOverscrollTransform(overscrollRaw)
                } else if (targetY > scrollRangeY) {
                    overscrollRaw -= (targetY - scrollRangeY).toFloat()
                    applyOverscrollTransform(overscrollRaw)
                }
            } else if (adjustedDeltaY != 0) {
                val targetY = scrollY + adjustedDeltaY
                if (targetY < 0 && !flingBounced) {
                    flingBounced = true
                    triggerFlingImpactBounce((abs(adjustedDeltaY) * 14f * density).coerceIn(220f * density, 1400f * density))
                } else if (targetY > scrollRangeY && !flingBounced) {
                    flingBounced = true
                    triggerFlingImpactBounce(-(abs(adjustedDeltaY) * 14f * density).coerceIn(220f * density, 1400f * density))
                }
            }
            return super.overScrollBy(
                deltaX, adjustedDeltaY, scrollX, scrollY,
                scrollRangeX, scrollRangeY, maxOverScrollX, 0, isTouchEvent
            )
        }

        override fun onDetachedFromWindow() {
            overscrollSpring?.cancel()
            super.onDetachedFromWindow()
        }
    }

    private val swipeBackdropFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val swipeBackdropTrashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val swipeCapsuleRect = RectF()
    private val swipeTrashPath = Path()

    private fun drawSwipeDeleteCapsule(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, dx: Float) {
        val spanW = right - left
        if (spanW <= 0f || abs(dx) < 12f * density) return
        val threshold = spanW * 0.28f
        val crossed = abs(dx) >= threshold
        val hintFrac = (abs(dx) / threshold).coerceIn(0f, 1f)
        val pillH = minOf(40f * density, (bottom - top) * 0.72f)
        val cy = (top + bottom) * 0.5f
        val capsuleSpan = max(pillH, (abs(dx) - 8f * density).coerceAtLeast(pillH))
        if (dx > 0f) {
            swipeCapsuleRect.set(left + 4f * density, cy - pillH / 2f, (left + 4f * density + capsuleSpan).coerceAtMost(right), cy + pillH / 2f)
        } else {
            swipeCapsuleRect.set((right - 4f * density - capsuleSpan).coerceAtLeast(left), cy - pillH / 2f, right - 4f * density, cy + pillH / 2f)
        }
        swipeBackdropFillPaint.color = if (crossed) Color.argb(232, 217, 48, 37) else Color.argb((115 + 85 * hintFrac).roundToInt(), 120, 48, 52)
        canvas.drawRoundRect(swipeCapsuleRect, pillH / 2f, pillH / 2f, swipeBackdropFillPaint)

        val iconSz = (17f + 3f * hintFrac) * density
        val iconCx = if (dx > 0f) swipeCapsuleRect.left + 22f * density else swipeCapsuleRect.right - 22f * density
        val u = iconSz / 24f
        val tilt = if (crossed) 0f else if (dx > 0f) -10f * (1f - hintFrac) else 10f * (1f - hintFrac)
        swipeBackdropTrashPaint.color = Color.argb((hintFrac * 255).roundToInt(), 255, 255, 255)
        canvas.save()
        if (tilt != 0f) canvas.rotate(tilt, iconCx, cy)
        canvas.translate(iconCx - iconSz / 2f, cy - iconSz / 2f)
        canvas.drawLine(4.5f * u, 6.5f * u, 19.5f * u, 6.5f * u, swipeBackdropTrashPaint)
        swipeTrashPath.rewind()
        swipeTrashPath.moveTo(9f * u, 6.5f * u); swipeTrashPath.lineTo(9.5f * u, 4f * u)
        swipeTrashPath.lineTo(14.5f * u, 4f * u); swipeTrashPath.lineTo(15f * u, 6.5f * u)
        canvas.drawPath(swipeTrashPath, swipeBackdropTrashPaint)
        canvas.drawRoundRect(6.5f * u, 6.5f * u, 17.5f * u, 19.5f * u, 2.5f * u, 2.5f * u, swipeBackdropTrashPaint)
        canvas.drawLine(10f * u, 10f * u, 10f * u, 16f * u, swipeBackdropTrashPaint)
        canvas.drawLine(14f * u, 10f * u, 14f * u, 16f * u, swipeBackdropTrashPaint)
        canvas.restore()
    }

    private fun attachM3PressSquish(target: View, targetScale: Float = 0.93f) {
        val holder = FloatValueHolder(100f)
        var anim: SpringAnimation? = null
        target.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val toScale = if (ev.actionMasked == MotionEvent.ACTION_DOWN) targetScale else 1f
                    anim?.cancel()
                    holder.value = v.scaleX * 100f
                    anim = SpringAnimation(holder).apply {
                        minimumVisibleChange = 0.2f
                        spring = SpringForce(toScale * 100f).apply {
                            stiffness = M3MotionTokens.FAST_SPATIAL_STIFFNESS
                            dampingRatio = M3MotionTokens.FAST_SPATIAL_DAMPING
                        }
                        addUpdateListener { _, value, _ ->
                            val s = value / 100f
                            v.scaleX = s
                            v.scaleY = s
                        }
                        start()
                    }
                }
            }
            false
        }
    }

    private var aodMorphProgress: Float = 0f
    private var aodMorphTarget: Float = 0f
    private val aodMorphHolder = FloatValueHolder(0f)
    private var aodMorphSpring: SpringAnimation? = null
    private var cardOriginRects: Map<String, RectF> = emptyMap()

    private var lastStructureSig: String = ""
    private var lastBoundExpandedId: String? = null
    private var pendingLayoutPreDraw: ViewTreeObserver.OnPreDrawListener? = null

    private val cardsScrollView = object : M3SpringScrollView(context, allowEmptyOverscrollCapture = false) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val cappedH = MeasureSpec.makeMeasureSpec(maxScrollHeightPx.coerceAtLeast(1), MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, cappedH)
        }
    }.apply {
        clipToPadding = false
        clipChildren = false
        visibility = View.GONE
    }

    private val cardsColumn = object : LinearLayout(context) {
        init {
            setWillNotDraw(false)
            orientation = VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                if (child is CaveArtRemoteCardView && child.isClearableCard() && abs(child.translationX) > 12f * density) {
                    drawSwipeDeleteCapsule(canvas, child.left.toFloat(), child.top.toFloat(), child.right.toFloat(), child.bottom.toFloat(), child.translationX)
                }
            }
        }
    }

    private val footerRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
    }

    private val overflowIconsPill = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding((12f * density).roundToInt(), 0, (12f * density).roundToInt(), 0)
        visibility = View.GONE
    }

    private val clearAllFooterPill = TextView(context).apply {
        text = "Clear all"
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setPadding((16f * density).roundToInt(), 0, (16f * density).roundToInt(), 0)
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            CaveArtNotifSystemBridge.dismissAllClearable(context)
        }
    }

    private val cardViewPool = LinkedHashMap<String, CaveArtRemoteCardView>()

    private val notifListener: (List<LockNotifAppGroup>) -> Unit = { updated ->
        val incomingIds = updated.map { it.groupId }.toSet()
        val freshlyAdded = if (knownGroupIds.isNotEmpty()) incomingIds - knownGroupIds else emptySet()
        knownGroupIds = incomingIds
        groups = updated

        if (freshlyAdded.isNotEmpty() && visibility == View.VISIBLE) {
            newGroupIds = freshlyAdded
            triggerEntrySpring()
        } else {
            newGroupIds = emptySet()
            entryProgress = 1f
        }

        if (expandedGroupId != null && updated.none { it.groupId == expandedGroupId }) {
            expandedGroupId = null
            collapsingGroupId = null
            expandProgress = 0f
        }
        if (peekGroupId != null && updated.none { it.groupId == peekGroupId }) {
            peekGroupId = null
            peekProgress = 0f
            peekSwipeOffsetPx = 0f
        }
        if (dismissingGroupId != null && updated.none { it.groupId == dismissingGroupId }) {
            dismissingGroupId = null
            dismissCollapseScale = 1f
        }
        updateVisibilityState()
        syncRemoteCardsContainer()
        invalidate()
    }

    init {
        setWillNotDraw(false)
        isClickable = false
        isFocusable = false
        clipChildren = false
        clipToPadding = false

        cardsScrollView.addView(cardsColumn, LayoutParams(-1, -2))
        addView(
            cardsScrollView,
            LayoutParams(-1, -2).apply {
                leftMargin = sidePadPx
                rightMargin = sidePadPx
            }
        )
    }

    private fun effectiveNotifStyle(): NotificationStyle {
        val base = NotificationStyle.fromId(clockConfig.notificationStyle)
        if (base == NotificationStyle.STOCK || base == NotificationStyle.HIDDEN) return base
        val resolvedOverride = CaveArtXposedModule.activeStage?.currentLayout?.effectiveNotifStyleOverride
        return resolvedOverride ?: base
    }

    private fun isAutoPillForBigMedia(): Boolean {
        val mediaView = CaveArtXposedModule.activeStage?.mediaView
        val mediaActive = LockscreenMediaStyle.fromId(clockConfig.lockscreenMediaStyle) != LockscreenMediaStyle.DISABLED &&
            (mediaView?.snapshot?.isActive == true)
        val preset = LockscreenMediaKitRenderer.resolveSizePreset(clockConfig)
        return mediaActive && preset == MediaSizePreset.BIG
    }

    private fun effectiveNotifConfig(): LockscreenConfig {
        val eff = effectiveNotifStyle()
        val effPill = CaveArtXposedModule.activeStage?.currentLayout?.effectivePillMode
            ?: (clockConfig.notificationPillMode || isAutoPillForBigMedia())
        return if (eff.id != clockConfig.notificationStyle || effPill != clockConfig.notificationPillMode) {
            clockConfig.copy(notificationStyle = eff.id, notificationPillMode = effPill)
        } else clockConfig
    }

    private fun useRemoteCardsMode(): Boolean {
        val style = effectiveNotifStyle()
        val heroPosterP = CaveArtXposedModule.activeMediaView?.heroPosterExpandProgress() ?: 0f
        return style == NotificationStyle.GROUPED_CARDS &&
            !effectiveNotifConfig().notificationPillMode &&
            aodMorphProgress < 0.90f &&
            heroPosterP < 0.72f &&
            !CaveArtXposedModule.isEditModeActive &&
            !CaveArtXposedModule.isEditorDismissing &&
            !CaveArtXposedModule.isBouncerShowing &&
            !CaveArtXposedModule.isQsExpanded &&
            CaveArtXposedModule.isKeyguardActive(context) &&
            groups.isNotEmpty()
    }

    fun containsScreenPoint(sx: Float, sy: Float): Boolean {
        if (visibility != View.VISIBLE || alpha < 0.1f || groups.isEmpty()) return false
        if (useRemoteCardsMode() && cardsScrollView.visibility == View.VISIBLE && cardsScrollView.height > 0) {
            cardsScrollView.getLocationOnScreen(scrollPos)
            val pad = 8f * density
            if (sx !in (scrollPos[0] - pad)..(scrollPos[0] + cardsScrollView.width + pad) ||
                sy !in (scrollPos[1] - pad)..(scrollPos[1] + cardsScrollView.height + pad)
            ) return false

            val childLoc = IntArray(2)
            var cardsTop = Float.MAX_VALUE
            var cardsBottom = Float.MIN_VALUE
            for (i in 0 until cardsColumn.childCount) {
                val child = cardsColumn.getChildAt(i)
                if (child.visibility != View.VISIBLE || child.height <= 0) continue
                if (child === footerRow) {
                    for (j in 0 until footerRow.childCount) {
                        val pill = footerRow.getChildAt(j)
                        if (pill.visibility != View.VISIBLE || pill.width <= 0 || pill.height <= 0) continue
                        pill.getLocationOnScreen(childLoc)
                        if (sx in (childLoc[0] - pad)..(childLoc[0] + pill.width + pad) &&
                            sy in (childLoc[1] - pad)..(childLoc[1] + pill.height + pad)
                        ) return true
                    }
                } else {
                    child.getLocationOnScreen(childLoc)
                    cardsTop = minOf(cardsTop, childLoc[1].toFloat())
                    cardsBottom = maxOf(cardsBottom, (childLoc[1] + child.height).toFloat())
                }
            }
            if (cardsBottom > cardsTop && sy in (cardsTop - pad)..(cardsBottom + pad)) return true
            return false
        }
        val pad = 3f * density
        return lastHitLayout.targets.any { t ->
            sx in (t.bounds.left - pad)..(t.bounds.right + pad) &&
                sy in (t.bounds.top - pad)..(t.bounds.bottom + pad)
        }
    }

    fun dismissPeekIfOpen() {
        if (peekGroupId != null) animatePeek(null)
    }

    fun dismissExpandedIfOpen(): Boolean {
        if (expandedGroupId == null) return false
        val style = NotificationStyle.fromId(clockConfig.notificationStyle)
        if (style == NotificationStyle.GROUPED_CARDS) {
            expandedGroupId = null
            syncRemoteCardsContainer()
            CaveArtXposedModule.refreshClockCollapseState(context)
            invalidate()
            return true
        }
        toggleCanvasExpand(expandedGroupId!!)
        return true
    }

    fun currentPeekGroupId(): String? = peekGroupId
    fun currentPeekProgress(): Float = peekProgress
    fun currentExpandedGroupId(): String? = expandedGroupId ?: collapsingGroupId
    fun currentExpandProgress(): Float = expandProgress
    fun currentDismissingGroupId(): String? = dismissingGroupId
    fun currentDismissCollapseScale(): Float = dismissCollapseScale

    fun requiresClockCollapseForOverlap(): Boolean {
        CaveArtXposedModule.activeStage?.let { stage ->
            return stage.solveIdleCollapseState(groups, peekGroupId)
        }
        val (fullClockTop, fullClockBottom, fullDateBottom) = CaveArtXposedModule.computeFullClockHeaderMetricsPx(context)
        val fullDateTop = if (fullDateBottom > 0f) CaveArtXposedModule.effectiveDateTopMarginPx.toFloat() else -1f
        return LockscreenSceneRenderer.shouldCollapseClockForStyleAndBounds(
            groups = groups,
            config = clockConfig,
            screenW = CaveArtXposedModule.screenW,
            screenH = CaveArtXposedModule.screenH,
            density = density,
            clockTopPx = fullClockTop,
            clockBottomPx = fullClockBottom,
            dateTopPx = fullDateTop,
            dateBottomPx = fullDateBottom,
            udfpsY = CaveArtXposedModule.cachedUdfpsY,
            udfpsRadius = CaveArtXposedModule.cachedUdfpsRadius,
            peekGroupId = peekGroupId
        )
    }

    fun updateCardsContainerPositionOnly() {
        if (useRemoteCardsMode() && cardsScrollView.visibility == View.VISIBLE) {
            updateCardsContainerBounds()
        }
    }

    fun updateConfig(cfg: LockscreenConfig) {
        clockConfig = cfg
        val effStyle = effectiveNotifStyle()
        if (effStyle != NotificationStyle.ICONS_ONLY && effStyle != NotificationStyle.FROSTED_PILL) {
            peekGroupId = null
            peekProgress = 0f
        }
        updateVisibilityState()
        syncRemoteCardsContainer()
        cardViewPool.values.forEach { it.invalidateSurface() }
        invalidate()
    }

    fun updateVisibilityState() {
        val style = effectiveNotifStyle()
        val shouldShow = !CaveArtXposedModule.isEditModeActive &&
            !CaveArtXposedModule.isEditorDismissing &&
            !CaveArtXposedModule.isBouncerShowing &&
            !CaveArtXposedModule.isQsExpanded &&
            CaveArtXposedModule.isKeyguardActive(context) &&
            style != NotificationStyle.STOCK &&
            style != NotificationStyle.HIDDEN &&
            groups.isNotEmpty()
        if (shouldShow && alpha < 1f) alpha = 1f
        visibility = if (shouldShow) View.VISIBLE else View.GONE
        if (!shouldShow && lastExpansionDeltaPx != 0f) {
            lastExpansionDeltaPx = 0f
            CaveArtXposedModule.updateMediaCarouselPushForExpansion(0f)
        }
        if (!useRemoteCardsMode() && cardsScrollView.visibility != View.GONE) {
            cardsScrollView.visibility = View.GONE
        } else if (useRemoteCardsMode() && cardsScrollView.visibility != View.VISIBLE && groups.isNotEmpty()) {
            syncRemoteCardsContainer()
        }
        syncProgressWatcher()
    }

    private fun computeAodTopYPx(): Float {
        CaveArtXposedModule.activeStage?.currentLayout?.let { resolved ->
            if (resolved.aodIconTopY > 0f) return resolved.aodIconTopY
        }
        val sh = CaveArtXposedModule.screenH
        val sw = CaveArtXposedModule.screenW
        val clock = CaveArtXposedModule.activeClock
        val clockRect = clock?.lastRenderedBounds?.takeIf { !it.isEmpty }
        val (fullClockTop, fullClockBottom, fullDateBottom) = CaveArtXposedModule.computeFullClockHeaderMetricsPx(context)
        val maxBottom = LockscreenSceneRenderer.computeNotificationsMaxBottomPx(
            screenH = sh, density = density,
            udfpsY = CaveArtXposedModule.cachedUdfpsY, udfpsRadius = CaveArtXposedModule.cachedUdfpsRadius
        )
        val fullDateTop = if (fullDateBottom > 0f) CaveArtXposedModule.effectiveDateTopMarginPx.toFloat() else -1f
        val effClockRect = clockRect ?: RectF(0f, fullClockTop, sw, fullClockBottom)
        val effDateRect = if (fullDateTop >= 0f && fullDateBottom > fullDateTop) RectF(0f, fullDateTop, sw, fullDateBottom) else null
        return LockscreenSceneRenderer.resolveNonOverlappingNotifTopPx(
            notifHeightPx = 30f * density,
            maxBottomPx = maxBottom,
            density = density,
            clockTopPx = effClockRect.top,
            clockBottomPx = effClockRect.bottom,
            dateTopPx = fullDateTop,
            dateBottomPx = fullDateBottom,
            isCollapsingStyle = false,
            clockRect = effClockRect,
            dateRect = effDateRect
        ).topY
    }

    private fun captureCardOriginRects(): Map<String, RectF> {
        val map = HashMap<String, RectF>()
        if (cardsScrollView.visibility == View.VISIBLE) {
            val cLoc = IntArray(2)
            for (i in 0 until cardsColumn.childCount) {
                val child = cardsColumn.getChildAt(i)
                if (child is CaveArtRemoteCardView && child.width > 0 && child.height > 0) {
                    val gid = child.boundGroupId() ?: continue
                    child.getLocationOnScreen(cLoc)
                    map[gid] = RectF(cLoc[0].toFloat(), cLoc[1].toFloat(), (cLoc[0] + child.width).toFloat(), (cLoc[1] + child.height).toFloat())
                }
            }
            return map
        }
        for (t in lastHitLayout.targets) {
            val gid = t.groupId ?: continue
            if ((t.kind == NotificationHitKind.GROUP_CARD || t.kind == NotificationHitKind.ICON_PEEK) && !t.bounds.isEmpty && !map.containsKey(gid)) {
                map[gid] = RectF(t.bounds)
            }
        }
        return map
    }

    fun updateAmbientState(dozing: Boolean, dozeAmt: Float) {
        isDozingState = dozing
        dozeAmount = dozeAmt.coerceIn(0f, 1f)
        val style = NotificationStyle.fromId(clockConfig.notificationStyle)
        if ((style != NotificationStyle.GROUPED_CARDS &&
                style != NotificationStyle.FROSTED_PILL &&
                style != NotificationStyle.CAPSULE_PILLS &&
                style != NotificationStyle.FLUID_STEPPED) || groups.isEmpty()
        ) {
            aodMorphProgress = if (dozing || dozeAmount >= 0.5f) 1f else 0f
            aodMorphTarget = aodMorphProgress
            updateVisibilityState()
            invalidate()
            return
        }

        val target = if (dozing || dozeAmount >= 0.30f) 1f else 0f
        if (target == aodMorphTarget && aodMorphSpring?.isRunning == true) {
            syncProgressWatcher()
            return
        }
        aodMorphTarget = target

        if (target >= 0.5f) {
            cardOriginRects = captureCardOriginRects()
            if (expandedGroupId != null) {
                expandedGroupId = null
                syncRemoteCardsContainer()
            }
        } else if (cardsScrollView.visibility != View.VISIBLE) {
            cardsScrollView.visibility = View.VISIBLE
            syncRemoteCardsContainer()
        }

        aodMorphSpring?.cancel()
        aodMorphHolder.value = aodMorphProgress * 100f
        aodMorphSpring = SpringAnimation(aodMorphHolder).apply {
            minimumVisibleChange = 0.2f
            spring = SpringForce(target * 100f).apply {
                stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
                dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING
            }
            addUpdateListener { _, value, _ ->
                aodMorphProgress = (value / 100f).coerceIn(0f, 1.04f)
                applyAodMorphTransform()
            }
            addEndListener { _, _, _, _ ->
                aodMorphProgress = target
                applyAodMorphTransform()
                syncProgressWatcher()
            }
            start()
        }
        syncProgressWatcher()
    }

    fun resetAmbientStateImmediate() {
        aodMorphSpring?.cancel()
        isDozingState = false
        dozeAmount = 0f
        aodMorphProgress = 0f
        aodMorphTarget = 0f
        applyAodMorphTransform()
        updateVisibilityState()
        invalidate()
    }

    private fun applyAodMorphTransform() {
        val p = aodMorphProgress.coerceIn(0f, 1f)
        val style = NotificationStyle.fromId(clockConfig.notificationStyle)
        if (style != NotificationStyle.GROUPED_CARDS) {
            invalidate()
            return
        }

        if (p <= 0.005f) {
            cardsScrollView.visibility = if (useRemoteCardsMode()) View.VISIBLE else View.GONE
            for (i in 0 until cardsColumn.childCount) {
                val c = cardsColumn.getChildAt(i)
                c.translationX = 0f
                c.translationY = 0f
                c.scaleX = 1f
                c.scaleY = 1f
                c.alpha = 1f
                if (c is CaveArtRemoteCardView) c.invalidateSurface()
            }
            footerRow.alpha = 1f
            footerRow.scaleX = 1f
            footerRow.scaleY = 1f
            invalidate()
            return
        }

        if (p >= 0.90f) {
            if (cardsScrollView.visibility != View.GONE) cardsScrollView.visibility = View.GONE
            invalidate()
            return
        }

        if (cardsScrollView.visibility != View.VISIBLE) cardsScrollView.visibility = View.VISIBLE
        val aodTopY = computeAodTopYPx()
        val slots = NotificationKitRenderer.computeAodIconStripLayout(groups, CaveArtXposedModule.screenW / 2f, aodTopY, density)
        val slotById = slots.associateBy { it.group.groupId }
        val fallbackTargetY = aodTopY + 15f * density
        val fallbackTargetX = CaveArtXposedModule.screenW / 2f
        val svLoc = IntArray(2)
        cardsScrollView.getLocationOnScreen(svLoc)

        val cardAlpha = (1f - M3NotifPhysicsMath.windowedProgress(p, 0.0f, 0.68f)).coerceIn(0f, 1f)
        val cardScale = (1f - 0.65f * p).coerceAtLeast(0.28f)

        for (i in 0 until cardsColumn.childCount) {
            val child = cardsColumn.getChildAt(i)
            if (child is CaveArtRemoteCardView) {
                val gid = child.boundGroupId()
                val target = gid?.let { slotById[it] }
                val txTarget = target?.targetCenterX ?: fallbackTargetX
                val tyTarget = target?.targetCenterY ?: fallbackTargetY
                val cardCenterX = svLoc[0] + (child.left + child.right) * 0.5f
                val cardCenterY = svLoc[1] + (child.top + child.bottom) * 0.5f - cardsScrollView.scrollY

                child.pivotX = child.width * 0.5f
                child.pivotY = child.height * 0.5f
                child.translationX = (txTarget - cardCenterX) * p
                child.translationY = (tyTarget - cardCenterY) * p
                child.scaleX = cardScale
                child.scaleY = cardScale
                child.alpha = cardAlpha
            } else if (child === footerRow) {
                footerRow.alpha = (1f - M3NotifPhysicsMath.windowedProgress(p, 0.0f, 0.40f)).coerceIn(0f, 1f)
                val fs = 1f - 0.30f * p
                footerRow.scaleX = fs
                footerRow.scaleY = fs
            }
        }
        invalidate()
    }

    private fun syncProgressWatcher() {
        val hasLive = hasLiveOngoingContent()
        val shouldWatch = isAttachedToWindow &&
            visibility == View.VISIBLE &&
            !isDozingState &&
            dozeAmount < 0.5f &&
            CaveArtXposedModule.isKeyguardActive(context) &&
            hasLive
        if (shouldWatch && !progressWatcherActive) {
            progressWatcherActive = true
            progressWatcherHandler.postDelayed(progressWatcherRunnable, 500L)
        } else if (!shouldWatch && progressWatcherActive) {
            progressWatcherActive = false
            progressWatcherHandler.removeCallbacks(progressWatcherRunnable)
        }
    }

    private fun syncRemoteCardsContainer() {
        if (!useRemoteCardsMode()) {
            if (cardsScrollView.visibility != View.GONE) {
                cardsScrollView.visibility = View.GONE
            }
            return
        }

        if (cardsScrollView.visibility != View.VISIBLE) {
            cardsScrollView.visibility = View.VISIBLE
        }

        val activeIds = groups.map { it.groupId }.toSet()
        val staleKeys = cardViewPool.keys.filter { it !in activeIds }
        staleKeys.forEach { cardViewPool.remove(it) }

        val maxCards = clockConfig.notificationMaxCards.coerceIn(1, 5)
        val activeExpandedGroup = expandedGroupId?.let { id -> groups.firstOrNull { it.groupId == id } }
        val visibleGroups: List<LockNotifAppGroup>
        val overflowGroups: List<LockNotifAppGroup>
        if (activeExpandedGroup != null) {
            visibleGroups = listOf(activeExpandedGroup)
            overflowGroups = groups.filter { it.groupId != activeExpandedGroup.groupId }
        } else {
            visibleGroups = groups.take(maxCards)
            overflowGroups = groups.drop(maxCards)
        }

        val hasClearable = groups.size > 1 && groups.any { it.isClearable }
        val newStructureSig = "${expandedGroupId ?: ""}|${visibleGroups.joinToString(",") { "${it.groupId}:${it.count}" }}|${overflowGroups.size}|$hasClearable|${clockConfig.notificationColoredIcons}"
        val structureChanged = newStructureSig != lastStructureSig

        val prevCardBounds = HashMap<String, Rect>()
        var prevFooterTop: Int? = null
        val prevExpandedId = lastBoundExpandedId
        val wasScrollVisible = cardsScrollView.visibility == View.VISIBLE && cardsColumn.isLaidOut

        if (structureChanged && wasScrollVisible) {
            for (i in 0 until cardsColumn.childCount) {
                val c = cardsColumn.getChildAt(i)
                if (c is CaveArtRemoteCardView) {
                    val gid = c.boundGroupId()
                    if (gid != null && c.height > 0) {
                        val visualH = if (c.animatedClipHeight > 0f) c.animatedClipHeight.roundToInt() else c.height
                        prevCardBounds[gid] = Rect(c.left, c.top, c.right, c.top + visualH)
                    }
                } else if (c === footerRow && footerRow.height > 0) {
                    prevFooterTop = footerRow.top
                }
            }
        }

        lastStructureSig = newStructureSig
        lastBoundExpandedId = expandedGroupId

        if (!structureChanged) {
            visibleGroups.forEach { group ->
                cardViewPool[group.groupId]?.bind(group, group.groupId == expandedGroupId)
            }
            updateCardsContainerBounds()
            return
        }

        pendingLayoutPreDraw?.let {
            cardsColumn.viewTreeObserver.removeOnPreDrawListener(it)
            pendingLayoutPreDraw = null
        }

        cardsColumn.removeAllViews()
        visibleGroups.forEachIndexed { idx, group ->
            val card = cardViewPool.getOrPut(group.groupId) {
                CaveArtRemoteCardView(context)
            }
            (card.parent as? ViewGroup)?.removeView(card)
            card.cancelLayoutAnimations()
            card.alpha = 1f
            card.translationY = 0f
            card.scaleX = 1f
            card.scaleY = 1f
            val isExpanded = group.groupId == expandedGroupId
            card.bind(group, isExpanded)
            val lp = LinearLayout.LayoutParams(-1, -2).apply {
                if (idx < visibleGroups.lastIndex) bottomMargin = cardGapPx
            }
            cardsColumn.addView(card, lp)
        }

        if (overflowGroups.isNotEmpty() || hasClearable) {
            val isNight = NotificationKitRenderer.isSystemNightMode(context)
            val (primInk, _) = NotificationKitRenderer.resolveSurfaceTextColors(
                config = clockConfig,
                screenW = CaveArtXposedModule.screenW,
                screenH = CaveArtXposedModule.screenH,
                wallpaperBitmap = cachedWallpaperThumb,
                wallpaperZoom = CaveArtXposedModule.activeClock?.telemetryZoom ?: LockscreenLayoutSpec.DEFAULT_WALLPAPER_ZOOM,
                fallbackColors = cachedWallpaperColors,
                isNightMode = isNight
            )
            val pillBg = {
                GradientDrawable().apply {
                    setColor(if (isNight) Color.argb(136, 20, 24, 36) else Color.argb(198, 246, 247, 252))
                    cornerRadius = 21f * density
                    setStroke((1.0f * density).roundToInt().coerceAtLeast(1), if (isNight) Color.argb(72, 255, 255, 255) else Color.argb(155, 255, 255, 255))
                }
            }

            footerRow.removeAllViews()
            footerRow.translationY = 0f
            footerRow.alpha = 1f

            if (overflowGroups.isNotEmpty()) {
                overflowIconsPill.removeAllViews()
                overflowIconsPill.background = pillBg()
                val iconSz = (18f * density).roundToInt()
                val shownOverflow = overflowGroups.take(4)
                shownOverflow.forEachIndexed { i, ov ->
                    val iv = ImageView(context).apply {
                        val useColor = clockConfig.notificationColoredIcons
                        val bmp = if (useColor) (ov.appIcon ?: ov.smallIcon) else (ov.smallIcon ?: ov.appIcon)
                        if (bmp != null && !bmp.isRecycled) {
                            setImageBitmap(bmp)
                            if (!useColor && ov.smallIcon != null) {
                                setColorFilter(primInk, PorterDuff.Mode.SRC_IN)
                            } else if (useColor && ov.appIcon == null && ov.smallIcon != null) {
                                val tint = if (ov.accentColor != 0 && ov.accentColor != Color.WHITE) ov.accentColor else primInk
                                setColorFilter(tint, PorterDuff.Mode.SRC_IN)
                            } else {
                                clearColorFilter()
                            }
                        }
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setOnClickListener {
                            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            if (ov.count > 1 || (ov.items.firstOrNull()?.isExpandableSingle == true)) {
                                expandedGroupId = ov.groupId
                                syncRemoteCardsContainer()
                            } else {
                                CaveArtNotifSystemBridge.launchNotificationByKey(
                                    context,
                                    ov.items.firstOrNull()?.key,
                                    ov.primaryIntent
                                )
                            }
                        }
                    }
                    attachM3PressSquish(iv, targetScale = 0.86f)
                    overflowIconsPill.addView(
                        iv,
                        LinearLayout.LayoutParams(iconSz, iconSz).apply {
                            if (i < shownOverflow.lastIndex || overflowGroups.size > shownOverflow.size) {
                                marginEnd = (10f * density).roundToInt()
                            }
                        }
                    )
                }
                if (overflowGroups.size > shownOverflow.size) {
                    val moreTxt = TextView(context).apply {
                        text = "+${overflowGroups.size - shownOverflow.size}"
                        setTextColor(primInk)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                        setOnClickListener {
                            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            if (expandedGroupId != null) {
                                expandedGroupId = null
                                syncRemoteCardsContainer()
                            } else {
                                CaveArtNotifSystemBridge.expandNotificationsShade()
                            }
                        }
                    }
                    attachM3PressSquish(moreTxt, targetScale = 0.90f)
                    overflowIconsPill.addView(moreTxt, LinearLayout.LayoutParams(-2, -2))
                }
                overflowIconsPill.visibility = View.VISIBLE
                footerRow.addView(
                    overflowIconsPill,
                    LinearLayout.LayoutParams(-2, (42f * density).roundToInt()).apply {
                        if (hasClearable) marginEnd = (8f * density).roundToInt()
                    }
                )
            } else {
                overflowIconsPill.visibility = View.GONE
            }

            if (hasClearable) {
                clearAllFooterPill.setTextColor(primInk)
                clearAllFooterPill.background = pillBg()
                attachM3PressSquish(clearAllFooterPill, targetScale = 0.93f)
                (clearAllFooterPill.parent as? ViewGroup)?.removeView(clearAllFooterPill)
                footerRow.addView(
                    clearAllFooterPill,
                    LinearLayout.LayoutParams(-2, (42f * density).roundToInt())
                )
            }

            (footerRow.parent as? ViewGroup)?.removeView(footerRow)
            cardsColumn.addView(
                footerRow,
                LinearLayout.LayoutParams(-2, -2).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = (10f * density).roundToInt()
                }
            )
        }

        if (prevCardBounds.isNotEmpty()) {
            val toggledId = if (prevExpandedId != expandedGroupId) (expandedGroupId ?: prevExpandedId) else null
            val listener = object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    cardsColumn.viewTreeObserver.removeOnPreDrawListener(this)
                    if (pendingLayoutPreDraw === this) pendingLayoutPreDraw = null

                    var appearIdx = 0
                    for (i in 0 until cardsColumn.childCount) {
                        val child = cardsColumn.getChildAt(i)
                        if (child is CaveArtRemoteCardView) {
                            val gid = child.boundGroupId()
                            val oldRect = gid?.let { prevCardBounds[it] }
                            if (oldRect != null) {
                                val dy = (oldRect.top - child.top).toFloat()
                                if (abs(dy) > 1f) {
                                    child.translationY = dy
                                    SpringAnimation(child, DynamicAnimation.TRANSLATION_Y, 0f).apply {
                                        spring.stiffness = 300f
                                        spring.dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING
                                        start()
                                    }
                                }
                                if (gid == toggledId && abs(oldRect.height() - child.height) > 4) {
                                    child.startHeightMorphSpring(oldRect.height().toFloat(), child.height.toFloat())
                                    if (expandedGroupId != null && gid == expandedGroupId) {
                                        child.playExpandEntranceChoreography()
                                    }
                                }
                            } else {
                                val staggerK = appearIdx.coerceAtMost(4)
                                appearIdx++
                                child.alpha = 0f
                                child.scaleX = 0.93f
                                child.scaleY = 0.93f
                                child.translationY = if (toggledId != null) (20f + staggerK * 8f) * density else -(14f + staggerK * 6f) * density
                                val stf = (310f - staggerK * 26f).coerceAtLeast(220f)
                                SpringAnimation(child, DynamicAnimation.TRANSLATION_Y, 0f).apply {
                                    spring.stiffness = stf; spring.dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING; start()
                                }
                                SpringAnimation(child, DynamicAnimation.SCALE_X, 1f).apply {
                                    spring.stiffness = stf; spring.dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING; start()
                                }
                                SpringAnimation(child, DynamicAnimation.SCALE_Y, 1f).apply {
                                    spring.stiffness = stf; spring.dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING; start()
                                }
                                SpringAnimation(child, DynamicAnimation.ALPHA, 1f).apply {
                                    spring.stiffness = M3MotionTokens.DEFAULT_EFFECTS_STIFFNESS; spring.dampingRatio = M3MotionTokens.DEFAULT_EFFECTS_DAMPING; start()
                                }
                            }
                        } else if (child === footerRow) {
                            if (prevFooterTop != null) {
                                val dy = (prevFooterTop - footerRow.top).toFloat()
                                if (abs(dy) > 1f) {
                                    footerRow.translationY = dy
                                    SpringAnimation(footerRow, DynamicAnimation.TRANSLATION_Y, 0f).apply {
                                        spring.stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
                                        spring.dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING
                                        start()
                                    }
                                }
                            } else {
                                footerRow.alpha = 0f
                                SpringAnimation(footerRow, DynamicAnimation.ALPHA, 1f).apply {
                                    spring.stiffness = M3MotionTokens.DEFAULT_EFFECTS_STIFFNESS
                                    spring.dampingRatio = M3MotionTokens.DEFAULT_EFFECTS_DAMPING
                                    start()
                                }
                            }
                        }
                    }
                    return true
                }
            }
            pendingLayoutPreDraw = listener
            cardsColumn.viewTreeObserver.addOnPreDrawListener(listener)
        }

        updateCardsContainerBounds()
    }

    private fun updateCardsContainerBounds() {
        if (cardsScrollView.visibility != View.VISIBLE) return
        val sw = CaveArtXposedModule.screenW
        val sh = CaveArtXposedModule.screenH
        val stage = CaveArtXposedModule.activeStage
        val layout = stage?.currentLayout
        val collapseP = stage?.collapseProgress ?: CaveArtXposedModule.activeClock?.notificationProgress ?: 0f

        val anchorBottom = if (layout != null) {
            max(layout.clockBoundsEst.bottom, layout.dateBoundsEst?.bottom ?: -1f)
        } else {
            CaveArtXposedModule.computeCurrentHeaderBottomPx(context)
        }
        val baseMaxBottom = layout?.notifMaxBottomPx ?: LockscreenSceneRenderer.computeNotificationsMaxBottomPx(
            screenH = sh,
            density = density,
            udfpsY = CaveArtXposedModule.cachedUdfpsY,
            udfpsRadius = CaveArtXposedModule.cachedUdfpsRadius
        )
        val maxBottom = if (CaveArtXposedModule.cachedUdfpsRadius > 0f && CaveArtXposedModule.cachedUdfpsY > 0f) {
            baseMaxBottom - (16f * density)
        } else {
            minOf(baseMaxBottom - (16f * density), sh - (176f * density))
        }

        val idealTopY = if (layout != null && layout.notifHeightPx > 0f) {
            layout.notifTopY
        } else if (clockConfig.notificationY >= 0f) {
            max(anchorBottom + (10f * density), clockConfig.notificationY * density)
        } else {
            (anchorBottom + (LockscreenLayoutSpec.NOTIF_PUSH_MARGIN_DP * density))
                .coerceAtLeast(LockscreenLayoutSpec.NOTIF_CLOCK_TOP_DP * density)
        }
        val topY = idealTopY.coerceAtMost(maxBottom)
        val availH = (maxBottom - topY).coerceAtLeast(0f)

        if (aodMorphProgress <= 0.01f) {
            val collapseAlpha = if (availH < 74f * density && collapseP < 0.78f) {
                M3NotifPhysicsMath.windowedProgress(collapseP, 0.15f, 0.75f)
            } else {
                1f
            }
            if (abs(cardsScrollView.alpha - collapseAlpha) > 0.01f) {
                cardsScrollView.alpha = collapseAlpha
            }
        }

        val maxH = availH.roundToInt().coerceAtLeast((74f * density).roundToInt())
        if (abs(maxScrollHeightPx - maxH) > 2) {
            maxScrollHeightPx = maxH
            cardsScrollView.requestLayout()
        }

        getLocationOnScreen(screenPos)
        val localTopY = topY - screenPos[1].toFloat()
        if (abs(cardsScrollView.translationY - localTopY) > 0.5f) {
            cardsScrollView.translationY = localTopY
        }
        val localOffsetX = if (layout != null) (layout.notifCenterX - (sw / 2f)) else 0f
        if (abs(cardsScrollView.translationX - localOffsetX) > 0.5f) {
            cardsScrollView.translationX = localOffsetX
        }

        if (expandedGroupId != null && cardsScrollView.height > 0) {
            val collapsedEst = NotificationKitRenderer.measureTotalHeightPx(
                groups = groups,
                config = clockConfig,
                density = density,
                screenW = sw
            )
            val delta = max(0f, cardsScrollView.height.toFloat() - collapsedEst)
            if (abs(delta - lastExpansionDeltaPx) > 2f) {
                lastExpansionDeltaPx = delta
                CaveArtXposedModule.updateMediaCarouselPushForExpansion(delta)
            }
        } else if (lastExpansionDeltaPx != 0f) {
            lastExpansionDeltaPx = 0f
            CaveArtXposedModule.updateMediaCarouselPushForExpansion(0f)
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
            var wmColors: WallpaperColors? = null
            try {
                val wm = WallpaperManager.getInstance(context)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    wmColors = wm.getWallpaperColors(WallpaperManager.FLAG_LOCK)
                        ?: wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                }
                val isCaveArtLive = wm.wallpaperInfo?.packageName == "com.android.CaveArt"
                val isOtherLive = wm.wallpaperInfo != null && !isCaveArtLive
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    val lockFd = try { wm.getWallpaperFile(WallpaperManager.FLAG_LOCK) } catch (_: Throwable) { null }
                    if (lockFd != null) {
                        lockFd.use { thumb = decodeSampledFd(it.fileDescriptor, 384) }
                    } else if (!isOtherLive && !isCaveArtLive) {
                        val sysFd = try { wm.getWallpaperFile(WallpaperManager.FLAG_SYSTEM) } catch (_: Throwable) { null }
                        sysFd?.use { thumb = decodeSampledFd(it.fileDescriptor, 384) }
                    }
                }
                if (thumb == null && !isOtherLive) {
                    try {
                        context.contentResolver.openFileDescriptor(
                            Uri.parse("content://com.android.CaveArt.settings/lock_wallpaper"), "r"
                        )?.use { pfd -> thumb = decodeSampledFd(pfd.fileDescriptor, 384) }
                    } catch (_: Exception) {}
                }
                if (thumb == null && !isOtherLive) {
                    try {
                        val d = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            try { wm.getDrawable(WallpaperManager.FLAG_LOCK) } catch (_: Throwable) { null }
                        } else null) ?: wm.peekDrawable() ?: try { wm.drawable } catch (_: Throwable) { null }
                        if (d is android.graphics.drawable.BitmapDrawable && d.bitmap != null && !d.bitmap.isRecycled) {
                            val src = d.bitmap
                            val sw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && src.config == Bitmap.Config.HARDWARE) {
                                src.copy(Bitmap.Config.ARGB_8888, false)
                            } else src
                            if (sw != null) {
                                val maxSide = maxOf(sw.width, sw.height).coerceAtLeast(1)
                                val scale = 384f / maxSide.toFloat()
                                thumb = if (scale < 1f) {
                                    Bitmap.createScaledBitmap(sw, (sw.width * scale).toInt().coerceAtLeast(1), (sw.height * scale).toInt().coerceAtLeast(1), true)
                                } else sw.copy(Bitmap.Config.ARGB_8888, false)
                                if (sw !== src && sw !== thumb) sw.recycle()
                            }
                        } else if (d != null) {
                            val bmp = Bitmap.createBitmap(192, 384, Bitmap.Config.ARGB_8888)
                            val c = Canvas(bmp)
                            d.setBounds(0, 0, 192, 384)
                            d.draw(c)
                            thumb = bmp
                        }
                    } catch (_: Throwable) {}
                }
                if (thumb == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 && wmColors != null) {
                    try {
                        val c1 = wmColors.primaryColor.toArgb()
                        val c2 = wmColors.secondaryColor?.toArgb() ?: c1
                        val c3 = wmColors.tertiaryColor?.toArgb() ?: c2
                        val bmp = Bitmap.createBitmap(160, 320, Bitmap.Config.ARGB_8888)
                        val c = Canvas(bmp)
                        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            shader = LinearGradient(0f, 0f, 160f, 320f, intArrayOf(c1, c2, c3), null, Shader.TileMode.CLAMP)
                        }
                        c.drawRect(0f, 0f, 160f, 320f, p)
                        thumb = bmp
                    } catch (_: Throwable) {}
                }
            } catch (_: Throwable) {}

            post {
                if (!isAttachedToWindow) {
                    thumb?.takeIf { !it.isRecycled }?.recycle()
                    return@post
                }
                val old = cachedWallpaperThumb
                cachedWallpaperThumb = thumb
                cachedWallpaperColors = wmColors
                if (old != null && old !== thumb && !old.isRecycled) old.recycle()
                cardViewPool.values.forEach { it.invalidateSurface() }
                invalidate()
            }
        }.start()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        CaveArtNotifSystemBridge.addListener(notifListener)
        groups = CaveArtNotifSystemBridge.activeGroups
        CaveArtNotifSystemBridge.scheduleRefresh(context)
        reloadWallpaperAppearanceAsync()
        updateVisibilityState()
        syncRemoteCardsContainer()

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
        pendingLayoutPreDraw?.let {
            cardsColumn.viewTreeObserver.removeOnPreDrawListener(it)
            pendingLayoutPreDraw = null
        }
        progressWatcherActive = false
        progressWatcherHandler.removeCallbacks(progressWatcherRunnable)
        CaveArtNotifSystemBridge.removeListener(notifListener)
        swipeSpring?.cancel()
        expandSpring?.cancel()
        aodMorphSpring?.cancel()
        peekSpring?.cancel()
        peekAlphaSpring?.cancel()
        collapseSpring?.cancel()
        pressSpring?.cancel()
        entrySpring?.cancel()
        velocityTracker?.recycle()
        velocityTracker = null
        cardViewPool.clear()
        cardsColumn.removeAllViews()
        if (lastExpansionDeltaPx != 0f) {
            lastExpansionDeltaPx = 0f
            CaveArtXposedModule.updateMediaCarouselPushForExpansion(0f)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            (colorsChangedListener as? WallpaperManager.OnColorsChangedListener)?.let { listener ->
                try {
                    WallpaperManager.getInstance(context).removeOnColorsChangedListener(listener)
                } catch (_: Throwable) {}
            }
        }
        colorsChangedListener = null
        val oldThumb = cachedWallpaperThumb
        cachedWallpaperThumb = null
        oldThumb?.takeIf { !it.isRecycled }?.recycle()
        super.onDetachedFromWindow()
    }

    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        cardViewPool.clear()
        syncRemoteCardsContainer()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val exactW = MeasureSpec.makeMeasureSpec(CaveArtXposedModule.screenW.toInt().coerceAtLeast(1), MeasureSpec.EXACTLY)
        val exactH = MeasureSpec.makeMeasureSpec(CaveArtXposedModule.screenH.toInt().coerceAtLeast(1), MeasureSpec.EXACTLY)
        super.onMeasure(exactW, exactH)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (useRemoteCardsMode()) {
            updateCardsContainerBounds()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val effConfig = effectiveNotifConfig()
        val style = NotificationStyle.fromId(effConfig.notificationStyle)
        if (groups.isEmpty() || style == NotificationStyle.STOCK || style == NotificationStyle.HIDDEN) {
            lastHitLayout = NotificationHitLayout()
            return
        }
        val heroPosterP = CaveArtXposedModule.activeMediaView?.heroPosterExpandProgress() ?: 0f
        if (heroPosterP >= 0.72f ||
            CaveArtXposedModule.isEditModeActive ||
            CaveArtXposedModule.isEditorDismissing ||
            CaveArtXposedModule.isBouncerShowing ||
            CaveArtXposedModule.isQsExpanded ||
            !CaveArtXposedModule.isKeyguardActive(context)
        ) {
            if (cardsScrollView.visibility != View.GONE) cardsScrollView.visibility = View.GONE
            lastHitLayout = NotificationHitLayout()
            return
        }

        if (style == NotificationStyle.GROUPED_CARDS && !effConfig.notificationPillMode) {
            if (useRemoteCardsMode()) {
                if (cardsScrollView.visibility != View.VISIBLE) {
                    syncRemoteCardsContainer()
                } else {
                    updateCardsContainerBounds()
                }
            } else if (cardsScrollView.visibility != View.GONE) {
                cardsScrollView.visibility = View.GONE
            }

            val effMorph = max(aodMorphProgress, if (isDozingState || dozeAmount >= 0.90f) 1f else 0f)
            if (effMorph > 0.01f) {
                getLocationOnScreen(screenPos)
                canvas.save()
                canvas.translate(-screenPos[0].toFloat(), -screenPos[1].toFloat())
                NotificationKitRenderer.drawAodMorphIcons(
                    canvas = canvas,
                    groups = groups,
                    centerX = CaveArtXposedModule.screenW / 2f,
                    aodTopY = computeAodTopYPx(),
                    density = density,
                    aodMorphProgress = effMorph,
                    cardOriginRects = cardOriginRects
                )
                canvas.restore()
            }
            lastHitLayout = NotificationHitLayout()
            return
        } else if (cardsScrollView.visibility != View.GONE) {
            cardsScrollView.visibility = View.GONE
        }

        val stage = CaveArtXposedModule.activeStage
        val resolved = stage?.currentLayout
        val sw = CaveArtXposedModule.screenW
        val sh = CaveArtXposedModule.screenH
        val zoom = CaveArtXposedModule.activeClock?.telemetryZoom ?: LockscreenLayoutSpec.DEFAULT_WALLPAPER_ZOOM

        val baseMaxBottom = LockscreenSceneRenderer.computeNotificationsMaxBottomPx(
            screenH = sh,
            density = density,
            udfpsY = CaveArtXposedModule.cachedUdfpsY,
            udfpsRadius = CaveArtXposedModule.cachedUdfpsRadius
        )
        val hasClearFooter = groups.size > 1 && groups.any { it.isClearable }
        val maxBottom = resolved?.notifMaxBottomPx ?: if (hasClearFooter && CaveArtXposedModule.cachedUdfpsRadius <= 0f) {
            baseMaxBottom + 18f * density
        } else baseMaxBottom
        val activeExpanded = expandedGroupId ?: collapsingGroupId
        val notifH = NotificationKitRenderer.measureTotalHeightPx(
            groups = groups,
            config = effConfig,
            density = density,
            expandedGroupId = activeExpanded,
            expandProgress = expandProgress,
            dismissingGroupId = dismissingGroupId,
            dismissCollapseScale = dismissCollapseScale,
            screenW = sw
        )

        val clockProgress = stage?.collapseProgress ?: CaveArtXposedModule.activeClock?.notificationProgress ?: 0f
        val isCollapsingNow = style.collapsesClockWhenNotifsPresent ||
            (resolved?.shouldCollapseClock == true) ||
            CaveArtXposedModule.isShiftedForNotifications ||
            clockProgress > 0.02f
        val openPeekH = if ((isCollapsingNow || NotificationKitRenderer.isPillModeActive(effConfig)) && peekGroupId != null && peekProgress > 0.05f) {
            groups.firstOrNull { it.groupId == peekGroupId }?.let { grp ->
                NotificationKitRenderer.measurePeekCardHeightPx(
                    grp, minOf(sw - 32f * density, 344f * density), effConfig, density
                ) + 14f * density
            } ?: 0f
        } else 0f
        val effectiveNotifH = notifH + openPeekH

        val clockRect = CaveArtXposedModule.activeClock?.lastRenderedBounds?.takeIf { !it.isEmpty }
            ?: resolved?.clockBoundsEst
        val activeDateView = CaveArtXposedModule.activeDate
        val dateRect = if (activeDateView != null && activeDateView.visibility == View.VISIBLE) {
            resolved?.dateBoundsEst
        } else null

        val isStackCardStyle = style == NotificationStyle.GROUPED_CARDS ||
            style == NotificationStyle.CAPSULE_PILLS ||
            style == NotificationStyle.FLUID_STEPPED
        val mediaActiveNow = LockscreenMediaStyle.fromId(clockConfig.lockscreenMediaStyle) != LockscreenMediaStyle.DISABLED &&
            (CaveArtXposedModule.activeMediaView?.snapshot?.isActive == true)
        val topY = if ((clockConfig.notificationY >= 0f || mediaActiveNow) && resolved != null && resolved.notifHeightPx > 0f) {
            resolved.notifTopY
        } else {
            LockscreenSceneRenderer.resolveNonOverlappingNotifTopPx(
                notifHeightPx = effectiveNotifH,
                maxBottomPx = maxBottom,
                density = density,
                clockTopPx = clockRect?.top ?: CaveArtXposedModule.effectiveTopMarginPx.toFloat(),
                clockBottomPx = clockRect?.bottom ?: CaveArtXposedModule.computeCurrentHeaderBottomPx(context),
                dateTopPx = dateRect?.top ?: -1f,
                dateBottomPx = dateRect?.bottom ?: -1f,
                isCollapsingStyle = isCollapsingNow,
                clockRect = clockRect,
                dateRect = dateRect,
                centerInFreeSpace = isStackCardStyle
            ).topY
        }
        val notifOffsetX = if (resolved != null && resolved.notifHeightPx > 0f) {
            resolved.notifCenterX - (sw / 2f)
        } else {
            val notifW = NotificationKitRenderer.measureContentWidthPx(groups, clockConfig, density, sw, isPreviewMode = false)
            val sidePx = LockscreenLayoutSpec.SIDE_SAFE_MARGIN_DP * density
            if (style == NotificationStyle.CAPSULE_PILLS) {
                (clockConfig.notificationX * density).coerceIn(0f, ((sw - 2f * sidePx) * 0.45f).coerceAtLeast(0f))
            } else {
                val maxShift = ((sw - 2f * sidePx - notifW) / 2f).coerceAtLeast(0f)
                (clockConfig.notificationX * density).coerceIn(-maxShift, maxShift)
            }
        }

        getLocationOnScreen(screenPos)
        canvas.save()
        canvas.translate(-screenPos[0].toFloat(), -screenPos[1].toFloat())

        val effAodMorph = max(aodMorphProgress, if (isDozingState || dozeAmount >= 0.96f) 1f else 0f).coerceIn(0f, 1f)
        val aodStripY = computeAodTopYPx()

        if (style != NotificationStyle.ICONS_ONLY && effAodMorph >= 0.96f) {
            NotificationKitRenderer.drawAodMorphIcons(
                canvas = canvas,
                groups = groups,
                centerX = sw / 2f,
                aodTopY = aodStripY,
                density = density,
                aodMorphProgress = 1f,
                cardOriginRects = cardOriginRects
            )
            lastHitLayout = NotificationHitLayout()
        } else {
            val awakeAlpha = if (style == NotificationStyle.ICONS_ONLY) {
                1f
            } else {
                (1f - M3NotifPhysicsMath.windowedProgress(effAodMorph, 0.0f, 0.58f)).coerceIn(0f, 1f)
            }
            lastHitLayout = if (awakeAlpha > 0.02f) {
                NotificationKitRenderer.draw(
                    canvas = canvas,
                    groups = groups,
                    config = effConfig,
                    screenW = sw,
                    screenH = sh,
                    topY = if (style == NotificationStyle.ICONS_ONLY && effAodMorph >= 0.5f) aodStripY else topY,
                    maxBottomY = maxBottom,
                    density = density,
                    nowMillis = System.currentTimeMillis(),
                    wallpaperBitmap = cachedWallpaperThumb,
                    wallpaperZoom = zoom,
                    fallbackColors = cachedWallpaperColors,
                    expandedGroupId = expandedGroupId,
                    collapsingGroupId = collapsingGroupId,
                    expandProgress = expandProgress,
                    swipingGroupId = swipingGroupId,
                    swipeOffsetPx = swipeOffsetPx,
                    isDozing = isDozingState && style == NotificationStyle.ICONS_ONLY,
                    alphaScale = awakeAlpha,
                    dismissingGroupId = dismissingGroupId,
                    dismissCollapseScale = dismissCollapseScale,
                    peekGroupId = peekGroupId,
                    peekProgress = peekProgress,
                    peekSwipeOffsetPx = peekSwipeOffsetPx,
                    dozeAmount = if (style == NotificationStyle.ICONS_ONLY) effAodMorph else 0f,
                    pressedTarget = pressedTarget,
                    pressScale = pressScale,
                    newGroupIds = newGroupIds,
                    entryProgress = entryProgress,
                    isNightMode = NotificationKitRenderer.isSystemNightMode(context),
                    clockAvoidRect = clockRect,
                    peekAlphaScale = run {
                        val collapseRatio = if (resolved != null && resolved.targetCollapseProgress > 0.01f) {
                            (clockProgress / resolved.targetCollapseProgress).coerceIn(0f, 1f)
                        } else 1f
                        if (isCollapsingNow && !style.collapsesClockWhenNotifsPresent && collapseRatio < 0.78f) {
                            peekAlphaScale * M3NotifPhysicsMath.windowedProgress(collapseRatio, 0.15f, 0.78f)
                        } else {
                            peekAlphaScale
                        }
                    },
                    dateAvoidRect = dateRect,
                    offsetX = notifOffsetX
                )
            } else NotificationHitLayout()

            if (style != NotificationStyle.ICONS_ONLY && effAodMorph > 0.01f) {
                NotificationKitRenderer.drawAodMorphIcons(
                    canvas = canvas,
                    groups = groups,
                    centerX = sw / 2f,
                    aodTopY = aodStripY,
                    density = density,
                    aodMorphProgress = effAodMorph,
                    cardOriginRects = cardOriginRects
                )
            }
        }

        if (peekGroupId != null && !NotificationKitRenderer.isPillModeActive(effConfig)) {
            peekGroupId = null
            peekProgress = 0f
            peekAlphaScale = 0f
        }
        val peekVisible = !isDozingState && dozeAmount < 0.98f &&
            NotificationKitRenderer.isPillModeActive(effConfig) &&
            peekGroupId != null
        if (peekVisible) {
            val peekGrp = groups.firstOrNull { it.groupId == peekGroupId }
            if (peekGrp?.items?.any { it.hasProgress && it.progressIndeterminate } == true) {
                postInvalidateOnAnimation()
            } else if (peekGrp?.items?.any { it.usesChronometer } == true) {
                postInvalidateDelayed(1000L)
            }
        }

        canvas.restore()
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (useRemoteCardsMode()) {
            return false
        }
        val style = NotificationStyle.fromId(clockConfig.notificationStyle)
        if (visibility != View.VISIBLE || alpha < 0.1f || groups.isEmpty() ||
            style == NotificationStyle.STOCK || style == NotificationStyle.HIDDEN ||
            isDozingState || dozeAmount > 0.5f || CaveArtXposedModule.isBouncerShowing ||
            CaveArtXposedModule.isQsExpanded || !CaveArtXposedModule.isKeyguardActive(context)
        ) {
            return false
        }

        getLocationOnScreen(screenPos)
        val sx = ev.x + screenPos[0].toFloat()
        val sy = ev.y + screenPos[1].toFloat()

        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain()
        velocityTracker?.addMovement(ev)

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = findHitTarget(sx, sy)
                if (hit == null) {
                    if (peekGroupId != null) animatePeek(null)
                    dismissExpandedIfOpen()
                    return false
                }
                swipeSpring?.cancel()
                downScreenX = sx
                downScreenY = sy
                downTarget = hit
                pressedTarget = hit
                isTrackingTouch = true
                isTrackingHorizontal = false
                swipingPeek = false
                crossedDismissThreshold = false
                animatePress(0.972f)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isTrackingTouch) return false
                val dx = sx - downScreenX
                val dy = sy - downScreenY

                if (!isTrackingHorizontal) {
                    if (abs(dy) > touchSlop && abs(dy) > abs(dx) * 1.15f) {
                        clearPress()
                        isTrackingTouch = false
                        downTarget = null
                        parent?.requestDisallowInterceptTouchEvent(false)
                        return false
                    }
                    val tgt = downTarget
                    val group = tgt?.groupId?.let { gid -> groups.firstOrNull { it.groupId == gid } }
                    val canSwipePeek = tgt?.kind == NotificationHitKind.PEEK_CARD && group != null
                    val canSwipeCompactPill = (NotificationKitRenderer.isPillModeActive(effectiveNotifConfig()) &&
                        peekGroupId == null &&
                        tgt?.kind == NotificationHitKind.ICON_PEEK &&
                        group != null) ||
                        ((style == NotificationStyle.CAPSULE_PILLS || style == NotificationStyle.FLUID_STEPPED) &&
                            (tgt?.kind == NotificationHitKind.GROUP_CARD || tgt?.kind == NotificationHitKind.ACTION_PILL || tgt?.kind == NotificationHitKind.ICON_PEEK) &&
                            group != null)
                    if (abs(dx) > touchSlop && abs(dx) > abs(dy) && (canSwipePeek || canSwipeCompactPill)) {
                        isTrackingHorizontal = true
                        clearPress()
                        swipingPeek = canSwipePeek
                        if (!canSwipePeek) {
                            swipingGroupId = group?.groupId
                        }
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }

                if (isTrackingHorizontal) {
                    val activeId = if (swipingPeek) peekGroupId else swipingGroupId
                    val group = groups.firstOrNull { it.groupId == activeId }
                    if (group?.isClearable == true) {
                        if (swipingPeek) peekSwipeOffsetPx = dx else swipeOffsetPx = dx
                        val crossedNow = abs(dx) >= width * 0.28f
                        if (crossedNow != crossedDismissThreshold) {
                            crossedDismissThreshold = crossedNow
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                    } else {
                        val maxRubber = 54f * density
                        val damped = M3NotifPhysicsMath.rubberBand(dx, maxRubber)
                        if (swipingPeek) peekSwipeOffsetPx = damped else swipeOffsetPx = damped
                    }
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!isTrackingTouch) return false
                parent?.requestDisallowInterceptTouchEvent(false)
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.xVelocity ?: 0f
                velocityTracker?.recycle()
                velocityTracker = null

                val target = downTarget
                isTrackingTouch = false
                downTarget = null
                clearPress()

                if (isTrackingHorizontal) {
                    isTrackingHorizontal = false
                    val isPeekSwipe = swipingPeek
                    val activeId = if (isPeekSwipe) peekGroupId else swipingGroupId
                    val curOffset = if (isPeekSwipe) peekSwipeOffsetPx else swipeOffsetPx
                    val threshold = width * 0.28f
                    val group = groups.firstOrNull { it.groupId == activeId }
                    val flingDismiss = abs(vx) > 1400f && ((vx > 0f && curOffset > 0f) || (vx < 0f && curOffset < 0f))
                    if (group != null && group.isClearable && (abs(curOffset) > threshold || flingDismiss)) {
                        performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        val endX = if (curOffset >= 0f) width.toFloat() else -width.toFloat()
                        springSwipe(curOffset, endX, vx, isPeek = isPeekSwipe) {
                            swipingPeek = false
                            swipingGroupId = null
                            swipeOffsetPx = 0f
                            peekSwipeOffsetPx = 0f
                            if (isPeekSwipe) {
                                peekGroupId = null
                                peekProgress = 0f
                                peekAlphaScale = 0f
                            }
                            val isFluidCanvas = !isPeekSwipe && (style == NotificationStyle.CAPSULE_PILLS || style == NotificationStyle.FLUID_STEPPED)
                            if (isFluidCanvas) {
                                animateDismissCollapse(group.groupId) {
                                    CaveArtNotifSystemBridge.dismissGroup(context, group)
                                    CaveArtXposedModule.refreshClockCollapseState(context)
                                }
                            } else {
                                CaveArtNotifSystemBridge.dismissGroup(context, group)
                                CaveArtXposedModule.refreshClockCollapseState(context)
                            }
                        }
                    } else {
                        springSwipe(curOffset, 0f, vx, isPeek = isPeekSwipe) {
                            swipingPeek = false
                            swipingGroupId = null
                            swipeOffsetPx = 0f
                            peekSwipeOffsetPx = 0f
                        }
                    }
                } else if (target != null) {
                    handleTap(target)
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                velocityTracker?.recycle()
                velocityTracker = null
                isTrackingTouch = false
                downTarget = null
                clearPress()
                if (isTrackingHorizontal) {
                    isTrackingHorizontal = false
                    val isPeekSwipe = swipingPeek
                    val curOffset = if (isPeekSwipe) peekSwipeOffsetPx else swipeOffsetPx
                    springSwipe(curOffset, 0f, 0f, isPeek = isPeekSwipe) {
                        swipingPeek = false
                        swipingGroupId = null
                        swipeOffsetPx = 0f
                        peekSwipeOffsetPx = 0f
                    }
                }
                return true
            }
        }
        return super.onTouchEvent(ev)
    }

    private fun findHitTarget(sx: Float, sy: Float): NotificationHitTarget? {
        return lastHitLayout.targets.firstOrNull { it.bounds.contains(sx, sy) }
    }

    private fun clearPress() {
        pressedTarget = null
        animatePress(1f)
    }

    private fun animatePress(target: Float) {
        pressSpring?.cancel()
        pressHolder.value = pressScale * 100f
        pressSpring = SpringAnimation(pressHolder).apply {
            minimumVisibleChange = 0.2f
            spring = SpringForce(target * 100f).apply {
                stiffness = M3MotionTokens.FAST_SPATIAL_STIFFNESS
                dampingRatio = M3MotionTokens.FAST_SPATIAL_DAMPING
            }
            addUpdateListener { _, value, _ ->
                pressScale = value / 100f
                invalidate()
            }
            start()
        }
    }

    private fun triggerEntrySpring() {
        entrySpring?.cancel()
        entryProgress = 0f
        entryHolder.value = 0f
        entrySpring = SpringAnimation(entryHolder).apply {
            minimumVisibleChange = 0.2f
            spring = SpringForce(100f).apply {
                stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
                dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING
            }
            addUpdateListener { _, value, _ ->
                entryProgress = (value / 100f).coerceIn(0f, 1.05f)
                invalidate()
            }
            addEndListener { _, _, _, _ ->
                newGroupIds = emptySet()
                entryProgress = 1f
                invalidate()
            }
            start()
        }
    }

    private fun handleTap(target: NotificationHitTarget) {
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        when (target.kind) {
            NotificationHitKind.ICON_LAUNCH -> {
                val group = groups.firstOrNull { it.groupId == target.groupId } ?: return
                CaveArtNotifSystemBridge.launchNotificationByKey(
                    context,
                    group.items.firstOrNull()?.key,
                    group.primaryIntent
                )
            }
            NotificationHitKind.ICON_PEEK -> {
                val gid = target.groupId ?: return
                val curStyle = NotificationStyle.fromId(clockConfig.notificationStyle)
                if (!effectiveNotifConfig().notificationPillMode && (curStyle == NotificationStyle.CAPSULE_PILLS || curStyle == NotificationStyle.FLUID_STEPPED)) {
                    toggleCanvasExpand(gid)
                } else {
                    animatePeek(if (peekGroupId == gid) null else gid)
                }
            }
            NotificationHitKind.PEEK_CARD -> {
                val group = groups.firstOrNull { it.groupId == target.groupId } ?: return
                animatePeek(null)
                CaveArtNotifSystemBridge.launchNotificationByKey(
                    context,
                    group.items.firstOrNull()?.key,
                    group.primaryIntent
                )
            }
            NotificationHitKind.ACTION_PILL -> {
                val group = groups.firstOrNull { it.groupId == target.groupId } ?: return
                val msg = group.items.getOrNull(target.messageIndex)
                val action = msg?.actions?.getOrNull(target.actionIndex)
                if (action != null) {
                    CaveArtNotifSystemBridge.triggerNotificationAction(
                        context = context,
                        fallbackIntent = msg.contentIntent ?: group.primaryIntent,
                        action = action,
                        choiceIndex = target.choiceIndex,
                        replyTitle = msg.title.ifBlank { group.appName }
                    )
                } else {
                    CaveArtNotifSystemBridge.launchNotificationByKey(
                        context,
                        msg?.key ?: group.items.firstOrNull()?.key,
                        group.primaryIntent
                    )
                }
            }
            NotificationHitKind.CLEAR_ALL -> {
                CaveArtNotifSystemBridge.dismissAllClearable(context)
            }
            NotificationHitKind.ICONS_CONTAINER -> {
                CaveArtNotifSystemBridge.expandNotificationsShade()
            }
            NotificationHitKind.MESSAGE_ROW -> {
                val group = groups.firstOrNull { it.groupId == target.groupId } ?: return
                val msg = group.items.getOrNull(target.messageIndex)
                CaveArtNotifSystemBridge.launchNotificationByKey(
                    context,
                    msg?.key ?: group.items.firstOrNull()?.key,
                    msg?.contentIntent ?: group.primaryIntent
                )
            }
            NotificationHitKind.GROUP_CARD -> {
                val group = groups.firstOrNull { it.groupId == target.groupId } ?: return
                val curStyle = NotificationStyle.fromId(clockConfig.notificationStyle)
                if ((curStyle == NotificationStyle.CAPSULE_PILLS || curStyle == NotificationStyle.FLUID_STEPPED) &&
                    group.canExpand && expandedGroupId != group.groupId
                ) {
                    toggleCanvasExpand(group.groupId)
                } else {
                    CaveArtNotifSystemBridge.launchNotificationByKey(
                        context,
                        group.items.firstOrNull()?.key,
                        group.primaryIntent
                    )
                }
            }
        }
    }

    private fun animateDismissCollapse(groupId: String, onCollapsed: () -> Unit) {
        collapseSpring?.cancel()
        dismissingGroupId = groupId
        dismissCollapseScale = 1f
        collapseHolder.value = 100f
        collapseSpring = SpringAnimation(collapseHolder).apply {
            minimumVisibleChange = 0.2f
            spring = SpringForce(0f).apply {
                stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
                dampingRatio = 0.86f
            }
            addUpdateListener { _, value, _ ->
                dismissCollapseScale = (value / 100f).coerceIn(0f, 1f)
                CaveArtXposedModule.activeStage?.recomputeLayout()
                invalidate()
            }
            addEndListener { _, _, _, _ ->
                dismissingGroupId = null
                dismissCollapseScale = 1f
                onCollapsed()
                CaveArtXposedModule.activeStage?.recomputeLayout()
                invalidate()
            }
            start()
        }
    }

    fun hasExpandedCard(): Boolean = expandedGroupId != null

    private fun toggleCanvasExpand(groupId: String) {
        expandSpring?.cancel()
        if (expandedGroupId == groupId) {
            collapsingGroupId = groupId
            expandedGroupId = null
            CaveArtXposedModule.refreshClockCollapseState(context)
            expandHolder.value = expandProgress * 100f
            expandSpring = SpringAnimation(expandHolder).apply {
                minimumVisibleChange = 0.2f
                spring = SpringForce(0f).apply {
                    stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
                    dampingRatio = 0.84f
                }
                addUpdateListener { _, value, _ ->
                    expandProgress = (value / 100f).coerceIn(0f, 1f)
                    CaveArtXposedModule.activeStage?.recomputeLayout()
                    invalidate()
                }
                addEndListener { _, _, _, _ ->
                    collapsingGroupId = null
                    expandProgress = 0f
                    CaveArtXposedModule.activeStage?.recomputeLayout()
                    invalidate()
                }
                start()
            }
        } else {
            val prevExpanded = expandedGroupId
            collapsingGroupId = prevExpanded
            expandedGroupId = groupId
            CaveArtXposedModule.refreshClockCollapseState(context)
            expandHolder.value = 0f
            expandSpring = SpringAnimation(expandHolder).apply {
                minimumVisibleChange = 0.2f
                spring = SpringForce(100f).apply {
                    stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
                    dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING
                }
                addUpdateListener { _, value, _ ->
                    expandProgress = (value / 100f).coerceIn(0f, 1.05f)
                    CaveArtXposedModule.activeStage?.recomputeLayout()
                    invalidate()
                }
                addEndListener { _, _, _, _ ->
                    collapsingGroupId = null
                    expandProgress = 1f
                    CaveArtXposedModule.activeStage?.recomputeLayout()
                    invalidate()
                }
                start()
            }
        }
    }

    private fun animatePeek(targetGroupId: String?) {
        peekSpring?.cancel()
        peekAlphaSpring?.cancel()
        if (targetGroupId == null) {
            if (peekGroupId == null) return
            CaveArtXposedModule.refreshClockCollapseState(context)
            peekHolder.value = peekProgress * 100f
            peekSpring = SpringAnimation(peekHolder).apply {
                minimumVisibleChange = 0.2f
                spring = SpringForce(0f).apply {
                    stiffness = M3MotionTokens.FAST_SPATIAL_STIFFNESS
                    dampingRatio = 0.86f
                }
                addUpdateListener { _, value, _ ->
                    peekProgress = (value / 100f).coerceIn(0f, 1f)
                    CaveArtXposedModule.activeStage?.recomputeLayout()
                    invalidate()
                }
                addEndListener { _, _, _, _ ->
                    peekGroupId = null
                    peekProgress = 0f
                    peekAlphaScale = 0f
                    peekSwipeOffsetPx = 0f
                    CaveArtXposedModule.refreshClockCollapseState(context)
                    invalidate()
                }
                start()
            }
            peekAlphaHolder.value = peekAlphaScale * 100f
            peekAlphaSpring = SpringAnimation(peekAlphaHolder).apply {
                minimumVisibleChange = 0.2f
                spring = SpringForce(0f).apply {
                    stiffness = M3MotionTokens.DEFAULT_EFFECTS_STIFFNESS
                    dampingRatio = M3MotionTokens.DEFAULT_EFFECTS_DAMPING
                }
                addUpdateListener { _, value, _ ->
                    peekAlphaScale = (value / 100f).coerceIn(0f, 1f)
                    invalidate()
                }
                start()
            }
        } else {
            peekGroupId = targetGroupId
            peekSwipeOffsetPx = 0f
            CaveArtXposedModule.refreshClockCollapseState(context)
            peekHolder.value = peekProgress * 100f
            peekSpring = SpringAnimation(peekHolder).apply {
                minimumVisibleChange = 0.2f
                spring = SpringForce(100f).apply {
                    stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
                    dampingRatio = 0.78f
                }
                addUpdateListener { _, value, _ ->
                    peekProgress = (value / 100f).coerceIn(0f, 1.06f)
                    CaveArtXposedModule.activeStage?.recomputeLayout()
                    invalidate()
                }
                start()
            }
            peekAlphaHolder.value = peekAlphaScale * 100f
            peekAlphaSpring = SpringAnimation(peekAlphaHolder).apply {
                minimumVisibleChange = 0.2f
                spring = SpringForce(100f).apply {
                    stiffness = M3MotionTokens.DEFAULT_EFFECTS_STIFFNESS
                    dampingRatio = M3MotionTokens.DEFAULT_EFFECTS_DAMPING
                }
                addUpdateListener { _, value, _ ->
                    peekAlphaScale = (value / 100f).coerceIn(0f, 1f)
                    invalidate()
                }
                start()
            }
        }
    }

    private fun springSwipe(from: Float, to: Float, velocityPx: Float, isPeek: Boolean, onEnd: () -> Unit) {
        swipeSpring?.cancel()
        swipeHolder.value = from
        swipeSpring = SpringAnimation(swipeHolder).apply {
            setStartVelocity(velocityPx)
            spring = SpringForce(to).apply {
                stiffness = M3MotionTokens.FAST_SPATIAL_STIFFNESS
                dampingRatio = if (to == 0f) M3MotionTokens.FAST_SPATIAL_DAMPING else 0.90f
            }
            addUpdateListener { _, value, _ ->
                if (isPeek) peekSwipeOffsetPx = value else swipeOffsetPx = value
                invalidate()
            }
            addEndListener { _, _, _, _ ->
                onEnd()
                invalidate()
            }
            start()
        }
    }

    private inner class SwipeableMessageSlotLayout(
        ctx: Context,
        private val groupId: String,
        private val msg: LockNotifMessage,
        private val fallbackIntent: android.app.PendingIntent?
    ) : FrameLayout(ctx) {
        private val slotBody = FrameLayout(ctx)
        private var startX = 0f
        private var startY = 0f
        private var swiping = false
        private var crossed = false
        private var tracker: VelocityTracker? = null
        private var springAnim: SpringAnimation? = null
        private val pressHolder = FloatValueHolder(100f)
        private var slotPressSpring: SpringAnimation? = null

        init {
            setWillNotDraw(false)
            clipChildren = false
            val isNight = NotificationKitRenderer.isSystemNightMode(ctx)
            slotBody.background = GradientDrawable().apply {
                setColor(if (isNight) Color.argb(24, 255, 255, 255) else Color.argb(52, 255, 255, 255))
                cornerRadius = 18f * density
                setStroke(
                    (0.75f * density).roundToInt().coerceAtLeast(1),
                    if (isNight) Color.argb(30, 255, 255, 255) else Color.argb(22, 20, 22, 26)
                )
            }
            slotBody.clipToOutline = true
            slotBody.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, 18f * density)
                }
            }
            addView(slotBody, LayoutParams(-1, -2))
        }

        fun setContentView(v: View) {
            slotBody.removeAllViews()
            slotBody.addView(v, LayoutParams(-1, -2))
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val slotMaxH = MeasureSpec.makeMeasureSpec((300f * density).roundToInt(), MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, slotMaxH)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (msg.isClearable && abs(slotBody.translationX) > 12f * density) {
                drawSwipeDeleteCapsule(canvas, 0f, 0f, width.toFloat(), height.toFloat(), slotBody.translationX)
            }
        }

        private fun animateSlotPress(targetScale: Float) {
            slotPressSpring?.cancel()
            pressHolder.value = slotBody.scaleX * 100f
            slotPressSpring = SpringAnimation(pressHolder).apply {
                spring = SpringForce(targetScale * 100f).apply {
                    stiffness = M3MotionTokens.FAST_SPATIAL_STIFFNESS
                    dampingRatio = M3MotionTokens.FAST_SPATIAL_DAMPING
                }
                addUpdateListener { _, value, _ ->
                    val s = value / 100f
                    slotBody.scaleX = s
                    slotBody.scaleY = s
                }
                start()
            }
        }

        private fun setParentsDisallowIntercept(disallow: Boolean) {
            var p: ViewParent? = parent
            while (p != null) {
                p.requestDisallowInterceptTouchEvent(disallow)
                p = p.parent
            }
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (tracker == null) tracker = VelocityTracker.obtain()
            tracker?.addMovement(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    springAnim?.cancel()
                    startX = ev.rawX
                    startY = ev.rawY
                    swiping = false
                    crossed = false
                    animateSlotPress(0.978f)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - startX
                    val dy = ev.rawY - startY
                    if (abs(dy) > touchSlop * 0.7f && abs(dy) > abs(dx)) {
                        animateSlotPress(1f)
                    }
                    if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.35f) {
                        swiping = true
                        animateSlotPress(1f)
                        startX = ev.rawX - slotBody.translationX
                        setParentsDisallowIntercept(true)
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    animateSlotPress(1f)
                    tracker?.recycle()
                    tracker = null
                }
            }
            return false
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (tracker == null) tracker = VelocityTracker.obtain()
            tracker?.addMovement(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    springAnim?.cancel()
                    startX = ev.rawX
                    startY = ev.rawY
                    swiping = false
                    crossed = false
                    animateSlotPress(0.978f)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - startX
                    val dy = ev.rawY - startY
                    if (!swiping && abs(dy) > touchSlop * 0.7f && abs(dy) > abs(dx)) {
                        animateSlotPress(1f)
                    }
                    if (!swiping && abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.35f) {
                        swiping = true
                        animateSlotPress(1f)
                        startX = ev.rawX - slotBody.translationX
                        setParentsDisallowIntercept(true)
                    }
                    if (swiping) {
                        val moveX = ev.rawX - startX
                        if (msg.isClearable) {
                            slotBody.translationX = moveX
                            val frac = (abs(moveX) / (width.coerceAtLeast(1) * 0.72f)).coerceIn(0f, 1f)
                            slotBody.alpha = (1f - frac * 0.85f).coerceIn(0.15f, 1f)
                            slotBody.scaleX = 1f - 0.02f * frac
                            slotBody.scaleY = 1f - 0.02f * frac
                            slotBody.rotation = (moveX / width.coerceAtLeast(1)).coerceIn(-1f, 1f) * 1.1f
                            val nowCrossed = abs(moveX) >= width * 0.28f
                            if (nowCrossed != crossed) {
                                crossed = nowCrossed
                                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                        } else {
                            slotBody.translationX = M3NotifPhysicsMath.rubberBand(moveX, 48f * density)
                        }
                        invalidate()
                        return true
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    setParentsDisallowIntercept(false)
                    animateSlotPress(1f)
                    tracker?.computeCurrentVelocity(1000)
                    val vx = tracker?.xVelocity ?: 0f
                    tracker?.recycle()
                    tracker = null
                    if (swiping) {
                        swiping = false
                        val curX = slotBody.translationX
                        val threshold = width * 0.28f
                        val fling = abs(vx) > 1400f && ((vx > 0f && curX > 0f) || (vx < 0f && curX < 0f))
                        if (msg.isClearable && (abs(curX) > threshold || fling)) {
                            performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                            val endX = if (curX >= 0f) width.toFloat() else -width.toFloat()
                            animateSlotX(curX, endX, vx) {
                                slotBody.translationX = 0f
                                slotBody.alpha = 1f
                                slotBody.scaleX = 1f
                                slotBody.scaleY = 1f
                                slotBody.rotation = 0f
                                CaveArtNotifSystemBridge.dismissMessage(context, groupId, msg.key)
                            }
                        } else {
                            animateSlotX(curX, 0f, vx) {
                                slotBody.translationX = 0f
                                slotBody.alpha = 1f
                                slotBody.scaleX = 1f
                                slotBody.scaleY = 1f
                                slotBody.rotation = 0f
                            }
                        }
                        return true
                    } else {
                        val dx = abs(ev.rawX - startX)
                        val dy = abs(ev.rawY - startY)
                        if (dx < touchSlop && dy < touchSlop) {
                            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            CaveArtNotifSystemBridge.launchNotificationByKey(
                                context,
                                msg.key,
                                msg.contentIntent ?: fallbackIntent
                            )
                        }
                        return true
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    setParentsDisallowIntercept(false)
                    animateSlotPress(1f)
                    tracker?.recycle()
                    tracker = null
                    if (swiping) {
                        swiping = false
                        animateSlotX(slotBody.translationX, 0f, 0f) {
                            slotBody.translationX = 0f
                            slotBody.alpha = 1f
                            slotBody.scaleX = 1f
                            slotBody.scaleY = 1f
                            slotBody.rotation = 0f
                        }
                    }
                    return true
                }
            }
            return super.onTouchEvent(ev)
        }

        private fun animateSlotX(from: Float, to: Float, vx: Float, onEnd: () -> Unit) {
            springAnim?.cancel()
            val holder = FloatValueHolder(from)
            springAnim = SpringAnimation(holder).apply {
                setStartVelocity(vx)
                spring = SpringForce(to).apply {
                    stiffness = M3MotionTokens.FAST_SPATIAL_STIFFNESS
                    dampingRatio = if (to == 0f) M3MotionTokens.FAST_SPATIAL_DAMPING else 0.90f
                }
                addUpdateListener { _, value, _ ->
                    slotBody.translationX = value
                    val frac = (abs(value) / (width.coerceAtLeast(1) * 0.72f)).coerceIn(0f, 1f)
                    slotBody.alpha = if (to == 0f) (1f - frac * 0.85f).coerceIn(0.15f, 1f) else (1f - frac).coerceIn(0f, 1f)
                    slotBody.scaleX = 1f - 0.02f * frac
                    slotBody.scaleY = 1f - 0.02f * frac
                    slotBody.rotation = (value / width.coerceAtLeast(1)).coerceIn(-1f, 1f) * 1.1f
                    invalidate()
                }
                addEndListener { _, _, _, _ ->
                    invalidate()
                    onEnd()
                }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            springAnim?.cancel()
            slotPressSpring?.cancel()
            super.onDetachedFromWindow()
        }
    }

    private inner class CaveArtRemoteCardView(ctx: Context) : FrameLayout(ctx) {

        private val cornerPx = NotificationThemeSpec.CARD_CORNER_RADIUS_DP * density
        private val outerColumn = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        private val groupHeaderBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                (16f * density).roundToInt(),
                (11f * density).roundToInt(),
                (12f * density).roundToInt(),
                (8f * density).roundToInt()
            )
            visibility = View.GONE
        }
        private val groupHeaderDivider = View(ctx).apply {
            visibility = View.GONE
        }
        private val groupHeaderIcon = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
        }
        private val groupHeaderTitle = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        private val groupHeaderCount = TextView(ctx).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding((8f * density).roundToInt(), (2f * density).roundToInt(), (8f * density).roundToInt(), (2f * density).roundToInt())
        }
        private val groupCollapseBtn = object : View(ctx) {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.85f * density
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            var inkColor: Int = Color.WHITE
            var bgColor: Int = Color.argb(36, 255, 255, 255)

            override fun onDraw(canvas: Canvas) {
                val cx = width / 2f
                val cy = height / 2f
                bgPaint.color = bgColor
                canvas.drawRoundRect(
                    3f * density, 4f * density,
                    width - 3f * density, height - 4f * density,
                    12f * density, 12f * density,
                    bgPaint
                )
                p.color = inkColor
                val hw = 4.2f * density
                val hh = 2.4f * density
                val path = Path().apply {
                    moveTo(cx - hw, cy + hh * 0.6f)
                    lineTo(cx, cy - hh)
                    lineTo(cx + hw, cy + hh * 0.6f)
                }
                canvas.drawPath(path, p)
            }
        }.apply {
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                toggleGroupExpand()
            }
        }

        private var groupScrollMaxPx = (290f * density).roundToInt()
        private val groupScrollView = object : M3SpringScrollView(ctx, allowEmptyOverscrollCapture = false) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val cap = MeasureSpec.makeMeasureSpec(groupScrollMaxPx.coerceAtLeast(1), MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, cap)
            }
        }.apply {
            clipToPadding = false
            clipChildren = false
            visibility = View.GONE
        }

        private val groupInnerColumn = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                (10f * density).roundToInt(),
                (8f * density).roundToInt(),
                (10f * density).roundToInt(),
                (10f * density).roundToInt()
            )
        }

        private val contentStack = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        private val cardLoc = IntArray(2)
        private val slotRecords = ArrayList<InflatedSlot>()

        private var boundGroup: LockNotifAppGroup? = null
        private var boundExpanded: Boolean = false
        private var cardSwiping = false
        private var downX = 0f
        private var downY = 0f
        private var cardVelocityTracker: VelocityTracker? = null
        private var crossedThreshold = false
        private var cardSwipeSpring: SpringAnimation? = null
        private val cardPressHolder = FloatValueHolder(100f)
        private var cardPressSpring: SpringAnimation? = null
        var animatedClipHeight: Float = -1f
        private var clipSpring: SpringAnimation? = null
        private val clipHolder = FloatValueHolder(0f)

        private inner class InflatedSlot(
            var key: String,
            var layoutId: Int,
            var pkgName: String,
            var expanded: Boolean,
            var sbn: StatusBarNotification?,
            var actionSig: String,
            var view: View,
            var wrapper: SwipeableMessageSlotLayout? = null,
            val sbnRef: Array<StatusBarNotification?> = arrayOf(sbn),
            var slotHandler: Any? = null
        )

        fun boundGroupId(): String? = boundGroup?.groupId
        fun isClearableCard(): Boolean = boundGroup?.isClearable == true

        private val cardSurfaceDrawable = object : Drawable() {
            override fun draw(canvas: Canvas) {
                val w = width.toFloat()
                val h = if (animatedClipHeight > 0f) animatedClipHeight.coerceAtLeast(4f) else height.toFloat()
                if (w < 4f || h < 4f) return
                getLocationOnScreen(cardLoc)
                NotificationKitRenderer.drawSingleCardSurface(
                    canvas = canvas,
                    width = w,
                    height = h,
                    cornerRadius = cornerPx,
                    config = clockConfig,
                    screenW = CaveArtXposedModule.screenW,
                    screenH = CaveArtXposedModule.screenH,
                    viewLocX = cardLoc[0].toFloat(),
                    viewLocY = cardLoc[1].toFloat(),
                    density = density,
                    wallpaperBitmap = cachedWallpaperThumb,
                    wallpaperZoom = CaveArtXposedModule.activeClock?.telemetryZoom ?: LockscreenLayoutSpec.DEFAULT_WALLPAPER_ZOOM,
                    fallbackColors = cachedWallpaperColors,
                    isNightMode = NotificationKitRenderer.isSystemNightMode(context),
                    alphaScale = 1f,
                    isPressed = isPressed
                )
            }

            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(colorFilter: ColorFilter?) {}
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }

        fun invalidateSurface() {
            val targetH = if (animatedClipHeight > 0f) animatedClipHeight.roundToInt().coerceAtLeast(1) else height.coerceAtLeast(1)
            cardSurfaceDrawable.setBounds(0, 0, width.coerceAtLeast(1), targetH)
            cardSurfaceDrawable.invalidateSelf()
            invalidate()
        }

        fun cancelLayoutAnimations() {
            clipSpring?.cancel()
            clipSpring = null
            animatedClipHeight = -1f
            cardPressSpring?.cancel()
            cardSwipeSpring?.cancel()
            if (footerRow.parent === cardsColumn) footerRow.translationY = 0f
            invalidateOutline()
        }

        fun startHeightMorphSpring(fromHeight: Float, toHeight: Float) {
            val startH = if (animatedClipHeight > 0f) animatedClipHeight else fromHeight
            val isCollapsing = toHeight < startH
            val syncFooterDirect = (footerRow.parent === cardsColumn && cardsColumn.childCount <= 2)
            clipSpring?.cancel()
            animatedClipHeight = startH
            if (isCollapsing) {
                bottom = top + startH.roundToInt().coerceAtLeast(1)
            }
            if (syncFooterDirect) {
                footerRow.translationY = startH - toHeight
            }
            clipHolder.value = startH
            clipSpring = SpringAnimation(clipHolder).apply {
                minimumVisibleChange = 0.5f
                spring = SpringForce(toHeight).apply {
                    stiffness = M3MotionTokens.DEFAULT_SPATIAL_STIFFNESS
                    dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING
                }
                addUpdateListener { _, value, _ ->
                    animatedClipHeight = value.coerceAtLeast(4f * density)
                    if (isCollapsing) {
                        bottom = top + animatedClipHeight.roundToInt().coerceAtLeast(1)
                    }
                    if (syncFooterDirect) {
                        footerRow.translationY = animatedClipHeight - toHeight
                    }
                    invalidateOutline()
                    invalidateSurface()
                    if (expandedGroupId != null) {
                        val collapsedEst = NotificationKitRenderer.measureTotalHeightPx(
                            groups = groups, config = clockConfig, density = density, screenW = CaveArtXposedModule.screenW
                        )
                        val delta = max(0f, animatedClipHeight - collapsedEst)
                        if (abs(delta - lastExpansionDeltaPx) > 1.5f) {
                            lastExpansionDeltaPx = delta
                            CaveArtXposedModule.updateMediaCarouselPushForExpansion(delta)
                        }
                    }
                }
                addEndListener { _, _, _, _ ->
                    animatedClipHeight = -1f
                    if (isCollapsing) {
                        bottom = top + toHeight.roundToInt().coerceAtLeast(1)
                    }
                    if (syncFooterDirect) {
                        footerRow.translationY = 0f
                    }
                    invalidateOutline()
                    invalidateSurface()
                }
                start()
            }
        }

        fun playExpandEntranceChoreography() {
            if (groupHeaderBar.visibility == View.VISIBLE) {
                groupHeaderBar.alpha = 0f
                SpringAnimation(groupHeaderBar, DynamicAnimation.ALPHA, 1f).apply {
                    spring.stiffness = M3MotionTokens.DEFAULT_EFFECTS_STIFFNESS
                    spring.dampingRatio = M3MotionTokens.DEFAULT_EFFECTS_DAMPING
                    start()
                }
                groupCollapseBtn.rotation = 180f
                SpringAnimation(groupCollapseBtn, DynamicAnimation.ROTATION, 0f).apply {
                    spring.stiffness = M3MotionTokens.FAST_SPATIAL_STIFFNESS
                    spring.dampingRatio = M3MotionTokens.FAST_SPATIAL_DAMPING
                    start()
                }
            }
            val limit = minOf(groupInnerColumn.childCount, 5)
            for (i in 0 until limit) {
                val slot = groupInnerColumn.getChildAt(i)
                slot.alpha = 0f
                slot.translationY = (14f + i * 9f) * density
                slot.scaleX = 0.96f
                slot.scaleY = 0.96f
                val stf = (300f - i * 26f).coerceAtLeast(200f)
                SpringAnimation(slot, DynamicAnimation.TRANSLATION_Y, 0f).apply {
                    spring.stiffness = stf; spring.dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING; start()
                }
                SpringAnimation(slot, DynamicAnimation.SCALE_X, 1f).apply {
                    spring.stiffness = stf; spring.dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING; start()
                }
                SpringAnimation(slot, DynamicAnimation.SCALE_Y, 1f).apply {
                    spring.stiffness = stf; spring.dampingRatio = M3MotionTokens.DEFAULT_SPATIAL_DAMPING; start()
                }
                SpringAnimation(slot, DynamicAnimation.ALPHA, 1f).apply {
                    spring.stiffness = M3MotionTokens.DEFAULT_EFFECTS_STIFFNESS; spring.dampingRatio = M3MotionTokens.DEFAULT_EFFECTS_DAMPING; start()
                }
            }
        }

        private fun animateCardPress(targetScale: Float) {
            cardPressSpring?.cancel()
            cardPressHolder.value = scaleX * 100f
            cardPressSpring = SpringAnimation(cardPressHolder).apply {
                minimumVisibleChange = 0.2f
                spring = SpringForce(targetScale * 100f).apply {
                    stiffness = M3MotionTokens.FAST_SPATIAL_STIFFNESS
                    dampingRatio = M3MotionTokens.FAST_SPATIAL_DAMPING
                }
                addUpdateListener { _, value, _ ->
                    val s = value / 100f
                    scaleX = s
                    scaleY = s
                }
                start()
            }
        }

        init {
            setWillNotDraw(true)
            background = cardSurfaceDrawable
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    val h = if (animatedClipHeight > 0f) {
                        animatedClipHeight.roundToInt().coerceIn(1, view.height.coerceAtLeast(1))
                    } else view.height
                    outline.setRoundRect(0, 0, view.width, h, cornerPx)
                }
            }
            groupHeaderBar.setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                toggleGroupExpand()
            }
            attachM3PressSquish(groupCollapseBtn, targetScale = 0.85f)

            groupHeaderBar.addView(
                groupHeaderIcon,
                LinearLayout.LayoutParams((22f * density).roundToInt(), (22f * density).roundToInt()).apply {
                    marginEnd = (10f * density).roundToInt()
                }
            )
            groupHeaderBar.addView(
                groupHeaderTitle,
                LinearLayout.LayoutParams(0, -2, 1f).apply {
                    marginEnd = (8f * density).roundToInt()
                }
            )
            groupHeaderBar.addView(
                groupHeaderCount,
                LinearLayout.LayoutParams(-2, -2).apply {
                    marginEnd = (6f * density).roundToInt()
                }
            )
            groupHeaderBar.addView(
                groupCollapseBtn,
                LinearLayout.LayoutParams((36f * density).roundToInt(), (30f * density).roundToInt())
            )

            groupScrollView.addView(groupInnerColumn, LayoutParams(-1, -2))
            outerColumn.addView(groupHeaderBar, LinearLayout.LayoutParams(-1, -2))
            outerColumn.addView(
                groupHeaderDivider,
                LinearLayout.LayoutParams(-1, (0.75f * density).roundToInt().coerceAtLeast(1)).apply {
                    leftMargin = (14f * density).roundToInt()
                    rightMargin = (14f * density).roundToInt()
                }
            )
            outerColumn.addView(groupScrollView, LinearLayout.LayoutParams(-1, -2))
            outerColumn.addView(contentStack, LinearLayout.LayoutParams(-1, -2))
            addView(outerColumn, LayoutParams(-1, -2))
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            if (clipSpring?.isRunning == true && animatedClipHeight > (bottom - top)) {
                this.bottom = top + animatedClipHeight.roundToInt().coerceAtLeast(1)
            }
            cardSurfaceDrawable.setBounds(0, 0, right - left, (this.bottom - top).coerceAtLeast(1))
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val totalCap = (maxScrollHeightPx - (56f * density).roundToInt()).coerceAtLeast((260f * density).roundToInt())
            groupScrollMaxPx = (totalCap - (50f * density).roundToInt()).coerceAtLeast((200f * density).roundToInt())
            val capPx = if (boundExpanded) totalCap else (160f * density).roundToInt()
            val boundedH = MeasureSpec.makeMeasureSpec(capPx, MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, boundedH)
        }

        fun bind(group: LockNotifAppGroup, isExpanded: Boolean) {
            boundGroup = group
            boundExpanded = isExpanded

            val isMultiExpanded = isExpanded && group.count > 1 && !group.isRedacted
            if (isMultiExpanded) {
                contentStack.visibility = View.GONE
                contentStack.removeAllViews()
                groupHeaderBar.visibility = View.VISIBLE
                groupHeaderDivider.visibility = View.VISIBLE
                groupScrollView.visibility = View.VISIBLE
                bindMultiExpandedContainer(group)
                return
            }

            groupHeaderBar.visibility = View.GONE
            groupHeaderDivider.visibility = View.GONE
            groupScrollView.visibility = View.GONE
            groupInnerColumn.removeAllViews()
            contentStack.visibility = View.VISIBLE

            val msg = group.items.firstOrNull() ?: run {
                contentStack.removeAllViews()
                slotRecords.clear()
                return
            }

            val singleReusable = slotRecords.size == 1 &&
                slotRecords[0].key == msg.key &&
                slotRecords[0].expanded == isExpanded &&
                slotRecords[0].view.parent === contentStack

            if (singleReusable) {
                val slot = slotRecords[0]
                if (slot.sbn === msg.sbn) {
                    invalidateSurface()
                    return
                }
                if (tryReapplySlot(slot, msg, isExpanded, hideExpandBtn = false)) {
                    contentStack.requestLayout()
                    requestLayout()
                    invalidate()
                    return
                }
            }

            contentStack.removeAllViews()
            slotRecords.clear()

            val slot = inflateMessageSlot(msg, isExpanded, hideExpandBtn = false)
            if (slot != null) {
                slotRecords.add(slot)
                contentStack.addView(slot.view, LinearLayout.LayoutParams(-1, -2))
            } else {
                val fallback = buildFallbackView(group, msg, isExpanded)
                slotRecords.add(InflatedSlot(msg.key, -1, group.packageName, isExpanded, msg.sbn, actionSignature(msg), fallback))
                contentStack.addView(fallback, LinearLayout.LayoutParams(-1, -2))
            }
            contentStack.requestLayout()
            requestLayout()
            invalidateSurface()
        }

        private fun bindMultiExpandedContainer(group: LockNotifAppGroup) {
            val isNight = NotificationKitRenderer.isSystemNightMode(context)
            val (primInk, _) = NotificationKitRenderer.resolveSurfaceTextColors(
                config = clockConfig,
                screenW = CaveArtXposedModule.screenW,
                screenH = CaveArtXposedModule.screenH,
                wallpaperBitmap = cachedWallpaperThumb,
                wallpaperZoom = CaveArtXposedModule.activeClock?.telemetryZoom ?: LockscreenLayoutSpec.DEFAULT_WALLPAPER_ZOOM,
                fallbackColors = cachedWallpaperColors,
                isNightMode = isNight
            )
            val headerBmp = group.appIcon ?: group.smallIcon
            if (headerBmp != null && !headerBmp.isRecycled) {
                groupHeaderIcon.setImageBitmap(headerBmp)
                if (group.appIcon == null && group.smallIcon != null) {
                    groupHeaderIcon.setColorFilter(primInk, PorterDuff.Mode.SRC_IN)
                } else {
                    groupHeaderIcon.clearColorFilter()
                }
            }
            groupHeaderTitle.text = group.appName
            groupHeaderTitle.setTextColor(primInk)
            groupHeaderCount.text = "${group.count}"
            groupHeaderCount.setTextColor(primInk)
            groupHeaderCount.background = GradientDrawable().apply {
                setColor(if (isNight) Color.argb(38, 255, 255, 255) else Color.argb(26, 20, 22, 26))
                cornerRadius = 10f * density
            }
            groupHeaderDivider.setBackgroundColor(
                if (isNight) Color.argb(32, 255, 255, 255) else Color.argb(22, 20, 22, 26)
            )
            groupCollapseBtn.inkColor = primInk
            groupCollapseBtn.bgColor = if (isNight) Color.argb(36, 255, 255, 255) else Color.argb(24, 20, 22, 26)
            groupCollapseBtn.invalidate()

            val items = group.items
            val canReuseSlots = slotRecords.size == items.size &&
                slotRecords.indices.all { i ->
                    slotRecords[i].key == items[i].key &&
                        slotRecords[i].expanded &&
                        slotRecords[i].wrapper?.parent === groupInnerColumn
                }

            if (canReuseSlots) {
                var anyChanged = false
                var allOk = true
                for (i in items.indices) {
                    val slot = slotRecords[i]
                    val msg = items[i]
                    if (slot.sbn === msg.sbn) continue
                    anyChanged = true
                    if (!tryReapplySlot(slot, msg, isExpanded = true, hideExpandBtn = true)) {
                        allOk = false
                        break
                    }
                }
                if (allOk) {
                    if (anyChanged) {
                        groupInnerColumn.requestLayout()
                        groupScrollView.requestLayout()
                        requestLayout()
                    }
                    invalidate()
                    return
                }
            }

            groupInnerColumn.removeAllViews()
            slotRecords.clear()

            items.forEachIndexed { idx, msg ->
                val slot = inflateMessageSlot(msg, isExpanded = true, hideExpandBtn = true)
                val innerView = if (slot != null) {
                    slotRecords.add(slot)
                    slot.view
                } else {
                    val fallback = buildFallbackView(group, msg, isExpanded = true)
                    slotRecords.add(
                        InflatedSlot(msg.key, -1, group.packageName, true, msg.sbn, actionSignature(msg), fallback)
                    )
                    fallback
                }

                val wrapper = SwipeableMessageSlotLayout(context, group.groupId, msg, group.primaryIntent)
                slotRecords.lastOrNull()?.wrapper = wrapper
                wrapper.setContentView(innerView)
                groupInnerColumn.addView(
                    wrapper,
                    LinearLayout.LayoutParams(-1, -2).apply {
                        if (idx < items.lastIndex) bottomMargin = (8f * density).roundToInt()
                    }
                )
            }

            groupInnerColumn.requestLayout()
            groupScrollView.requestLayout()
            requestLayout()
            invalidate()
        }

        private fun resolveRemoteViews(msg: LockNotifMessage, isExpanded: Boolean): Pair<RemoteViews?, Context> {
            val sbn = msg.sbn ?: return null to context
            val n = sbn.notification ?: return null to context
            val pkgCtx = try {
                (StatusBarNotification::class.java
                    .getMethod("getPackageContext", Context::class.java)
                    .invoke(sbn, context) as? Context)
                    ?: context.createPackageContext(sbn.packageName, Context.CONTEXT_RESTRICTED)
            } catch (_: Throwable) {
                try {
                    context.createPackageContext(sbn.packageName, Context.CONTEXT_RESTRICTED)
                } catch (_: Throwable) {
                    context
                }
            }

            if (msg.isRedacted) {
                val pub = n.publicVersion
                if (pub != null) {
                    val pubRv = try {
                        val b = Notification.Builder.recoverBuilder(context, pub)
                        b.createContentView() ?: pub.contentView
                    } catch (_: Throwable) {
                        pub.contentView
                    }
                    return pubRv to pkgCtx
                }
                return null to pkgCtx
            }

            val rv = try {
                val b = Notification.Builder.recoverBuilder(context, n)
                if (isExpanded) {
                    b.createBigContentView() ?: n.bigContentView ?: b.createContentView() ?: n.contentView
                } else {
                    b.createContentView() ?: n.contentView
                }
            } catch (_: Throwable) {
                if (isExpanded) (n.bigContentView ?: n.contentView) else n.contentView
            }
            return rv to pkgCtx
        }

        private fun applyRemoteViews(rv: RemoteViews, pkgCtx: Context, handler: Any?): View? {
            if (handler != null) {
                try {
                    val handlerCls = Class.forName("android.widget.RemoteViews\$InteractionHandler")
                    val m3 = RemoteViews::class.java.methods.firstOrNull {
                        it.name == "apply" && it.parameterTypes.size == 3 && it.parameterTypes[2] == handlerCls
                    }
                    if (m3 != null) {
                        return m3.invoke(rv, pkgCtx, contentStack, handler) as? View
                    }
                } catch (_: Throwable) {}
            }
            return try {
                rv.apply(pkgCtx, contentStack)
            } catch (_: Throwable) {
                null
            }
        }

        private fun actionSignature(msg: LockNotifMessage): String {
            return msg.actions.joinToString("|") { it.title }
        }

        private fun tryReapplySlot(
            slot: InflatedSlot,
            msg: LockNotifMessage,
            isExpanded: Boolean,
            hideExpandBtn: Boolean
        ): Boolean {
            if (slot.layoutId == -1 || (!msg.hasProgress && !msg.usesChronometer)) return false
            val sbn = msg.sbn ?: return false
            val newSig = actionSignature(msg)
            if (newSig != slot.actionSig) return false
            val (rv, pkgCtx) = resolveRemoteViews(msg, isExpanded)
            if (rv == null || rv.layoutId != slot.layoutId || sbn.packageName != slot.pkgName) return false

            slot.sbnRef[0] = sbn
            val handler = slot.slotHandler
            val ok = if (handler != null) {
                try {
                    val handlerCls = Class.forName("android.widget.RemoteViews\$InteractionHandler")
                    val m = RemoteViews::class.java.methods
                        .filter { it.name == "reapply" && it.parameterTypes.size >= 3 && it.parameterTypes[2] == handlerCls }
                        .minByOrNull { it.parameterTypes.size }
                    if (m != null) {
                        val args = Array<Any?>(m.parameterTypes.size) { idx ->
                            when (idx) {
                                0 -> pkgCtx
                                1 -> slot.view
                                2 -> handler
                                else -> null
                            }
                        }
                        m.invoke(rv, *args)
                        true
                    } else {
                        false
                    }
                } catch (_: Throwable) {
                    false
                }
            } else {
                try {
                    rv.reapply(pkgCtx, slot.view)
                    true
                } catch (_: Throwable) {
                    false
                }
            }
            if (ok) {
                slot.sbn = sbn
                postProcessInflatedView(slot.view, sbn, isExpanded, hideExpandBtn)
            }
            return ok
        }

        private fun inflateMessageSlot(
            msg: LockNotifMessage,
            isExpanded: Boolean,
            hideExpandBtn: Boolean
        ): InflatedSlot? {
            val sbn = msg.sbn ?: return null
            val (rv, pkgCtx) = resolveRemoteViews(msg, isExpanded)
            if (rv == null) return null
            val sbnRef = arrayOf<StatusBarNotification?>(sbn)
            val handler = CaveArtNotifSystemBridge.createRemoteViewsInteractionHandler(context) { sbnRef[0] }
            val inflated = applyRemoteViews(rv, pkgCtx, handler) ?: return null
            postProcessInflatedView(inflated, sbn, isExpanded, hideExpandBtn)
            return InflatedSlot(msg.key, rv.layoutId, sbn.packageName, isExpanded, sbn, actionSignature(msg), inflated, null, sbnRef, handler)
        }

        private fun sysId(name: String): Int = Resources.getSystem().getIdentifier(name, "id", "android")

        private fun trimLeftIndent(view: View?, targetStartPx: Int, thresholdPx: Int) {
            if (view == null) return
            val lp = view.layoutParams as? MarginLayoutParams
            if (lp != null && lp.marginStart > thresholdPx) {
                lp.marginStart = targetStartPx
                view.layoutParams = lp
            }
            if (view.paddingStart > thresholdPx) {
                view.setPaddingRelative(targetStartPx, view.paddingTop, view.paddingEnd, view.paddingBottom)
            }
        }

        private fun postProcessInflatedView(
            inflated: View,
            sbn: StatusBarNotification,
            isExpanded: Boolean,
            hideExpandBtn: Boolean
        ) {
            val isColorized = sbn.notification.extras?.getBoolean("android.colorized", false) == true
            if (!isColorized && inflated.background is ColorDrawable) {
                inflated.background = null
            }
            (inflated.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                if (lp.weight != 0f) lp.weight = 0f
                if (lp.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                }
            }

            try {
                val expandId = sysId("expand_button")
                if (expandId != 0) {
                    inflated.findViewById<View>(expandId)?.let { btn ->
                        if (hideExpandBtn) {
                            btn.visibility = View.GONE
                            btn.setOnClickListener(null)
                        } else {
                            btn.visibility = View.VISIBLE
                            try {
                                btn.javaClass.getMethod("setExpanded", Boolean::class.javaPrimitiveType)
                                    .invoke(btn, isExpanded)
                            } catch (_: Throwable) {}
                            btn.setOnClickListener {
                                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                toggleGroupExpand()
                            }
                        }
                    }
                }

                if (hideExpandBtn) {
                    val appNameId = sysId("app_name_text")
                    if (appNameId != 0) inflated.findViewById<View>(appNameId)?.visibility = View.GONE

                    val dividerId = sysId("header_text_divider")
                    if (dividerId != 0) inflated.findViewById<View>(dividerId)?.visibility = View.GONE

                    val iconId = sysId("icon")
                    val messagingId = sysId("notification_messaging")
                    val hasMessaging = messagingId != 0 && inflated.findViewById<View>(messagingId) != null
                    if (iconId != 0 && hasMessaging) {
                        inflated.findViewById<View>(iconId)?.let { ic ->
                            ic.visibility = View.GONE
                            val leftContainerId = sysId("left_icon")
                            if (leftContainerId != 0) {
                                inflated.findViewById<View>(leftContainerId)?.visibility = View.GONE
                            }
                        }
                        val targetPad = (14f * density).roundToInt()
                        val thresh = (28f * density).roundToInt()
                        listOf(
                            "notification_main_column",
                            "notification_messaging",
                            "notification_top_line",
                            "notification_header",
                            "actions_container"
                        ).forEach { idName ->
                            val vid = sysId(idName)
                            if (vid != 0) trimLeftIndent(inflated.findViewById(vid), targetPad, thresh)
                        }
                        if (inflated.paddingStart > thresh) {
                            inflated.setPaddingRelative(
                                targetPad,
                                (8f * density).roundToInt(),
                                inflated.paddingEnd,
                                (8f * density).roundToInt()
                            )
                        }
                    }
                }
            } catch (_: Throwable) {}
        }

        private fun toggleGroupExpand() {
            val g = boundGroup ?: return
            expandedGroupId = if (expandedGroupId == g.groupId) null else g.groupId
            CaveArtXposedModule.refreshClockCollapseState(context)
            CaveArtXposedModule.activeStage?.applySynchronizedFrame()
            syncRemoteCardsContainer()
        }

        private fun buildFallbackView(group: LockNotifAppGroup, msg: LockNotifMessage, isExpanded: Boolean): View {
            val isNight = NotificationKitRenderer.isSystemNightMode(context)
            val (primInk, secInk) = NotificationKitRenderer.resolveSurfaceTextColors(
                config = clockConfig,
                screenW = CaveArtXposedModule.screenW,
                screenH = CaveArtXposedModule.screenH,
                wallpaperBitmap = cachedWallpaperThumb,
                wallpaperZoom = CaveArtXposedModule.activeClock?.telemetryZoom ?: LockscreenLayoutSpec.DEFAULT_WALLPAPER_ZOOM,
                fallbackColors = cachedWallpaperColors,
                isNightMode = isNight
            )
            val pad = (16f * density).roundToInt()
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(pad, (12f * density).roundToInt(), pad, (12f * density).roundToInt())
            }
            val iconView = ImageView(context).apply {
                val bmp = group.avatarIcon ?: group.appIcon ?: group.smallIcon
                if (bmp != null && !bmp.isRecycled) setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            row.addView(
                iconView,
                LinearLayout.LayoutParams((38f * density).roundToInt(), (38f * density).roundToInt()).apply {
                    marginEnd = (12f * density).roundToInt()
                }
            )
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(context).apply {
                text = if (msg.isRedacted) group.appName else msg.title.ifBlank { group.appName }
                setTextColor(primInk)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            col.addView(TextView(context).apply {
                text = if (msg.isRedacted) "Sensitive content hidden" else msg.text
                setTextColor(secInk)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                maxLines = if (isExpanded) 4 else 1
                ellipsize = TextUtils.TruncateAt.END
            })
            row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            return row
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (boundExpanded && (boundGroup?.count ?: 0) > 1) {
                return false
            }
            if (cardVelocityTracker == null) cardVelocityTracker = VelocityTracker.obtain()
            cardVelocityTracker?.addMovement(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cardSwipeSpring?.cancel()
                    downX = ev.rawX
                    downY = ev.rawY
                    cardSwiping = false
                    crossedThreshold = false
                    animateCardPress(0.978f)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (abs(dy) > touchSlop * 0.7f && abs(dy) > abs(dx)) {
                        animateCardPress(1f)
                    }
                    if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.35f) {
                        cardSwiping = true
                        animateCardPress(1f)
                        downX = ev.rawX - translationX
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    animateCardPress(1f)
                    cardVelocityTracker?.recycle()
                    cardVelocityTracker = null
                }
            }
            return false
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (boundExpanded && (boundGroup?.count ?: 0) > 1) {
                
                return true
            }
            val g = boundGroup ?: return super.onTouchEvent(ev)
            if (cardVelocityTracker == null) cardVelocityTracker = VelocityTracker.obtain()
            cardVelocityTracker?.addMovement(ev)

            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cardSwipeSpring?.cancel()
                    downX = ev.rawX
                    downY = ev.rawY
                    cardSwiping = false
                    crossedThreshold = false
                    animateCardPress(0.978f)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (!cardSwiping && abs(dy) > touchSlop * 0.7f && abs(dy) > abs(dx)) {
                        animateCardPress(1f)
                    }
                    if (!cardSwiping && abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.35f) {
                        cardSwiping = true
                        animateCardPress(1f)
                        downX = ev.rawX - translationX
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (cardSwiping) {
                        val moveX = ev.rawX - downX
                        if (g.isClearable) {
                            translationX = moveX
                            val frac = (abs(moveX) / (width.coerceAtLeast(1) * 0.75f)).coerceIn(0f, 1f)
                            alpha = (1f - frac * 0.85f).coerceIn(0.15f, 1f)
                            scaleX = 1f - 0.022f * frac
                            scaleY = 1f - 0.022f * frac
                            rotation = (moveX / width.coerceAtLeast(1)).coerceIn(-1f, 1f) * 1.1f
                            val crossed = abs(moveX) >= width * 0.28f
                            if (crossed != crossedThreshold) {
                                crossedThreshold = crossed
                                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                        } else {
                            translationX = M3NotifPhysicsMath.rubberBand(moveX, 48f * density)
                        }
                        cardsColumn.invalidate()
                        invalidate()
                        return true
                    }
                }
                MotionEvent.ACTION_UP -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    animateCardPress(1f)
                    cardVelocityTracker?.computeCurrentVelocity(1000)
                    val vx = cardVelocityTracker?.xVelocity ?: 0f
                    cardVelocityTracker?.recycle()
                    cardVelocityTracker = null

                    if (cardSwiping) {
                        cardSwiping = false
                        val threshold = width * 0.28f
                        val flingDismiss = abs(vx) > 1400f && ((vx > 0f && translationX > 0f) || (vx < 0f && translationX < 0f))
                        if (g.isClearable && (abs(translationX) > threshold || flingDismiss)) {
                            performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                            val endX = if (translationX >= 0f) width.toFloat() else -width.toFloat()
                            springCardX(translationX, endX, vx) {
                                translationX = 0f
                                alpha = 1f
                                scaleX = 1f
                                scaleY = 1f
                                rotation = 0f
                                cardsColumn.invalidate()
                                CaveArtNotifSystemBridge.dismissGroup(context, g)
                            }
                        } else {
                            springCardX(translationX, 0f, vx) {
                                translationX = 0f
                                alpha = 1f
                                scaleX = 1f
                                scaleY = 1f
                                rotation = 0f
                                cardsColumn.invalidate()
                            }
                        }
                        return true
                    } else {
                        val dx = ev.rawX - downX
                        val dy = ev.rawY - downY
                        if (abs(dx) < touchSlop && abs(dy) < touchSlop) {
                            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            val expandBtnId = sysId("expand_button")
                            val hasVisibleExpand = expandBtnId != 0 && findViewById<View>(expandBtnId)?.visibility == View.VISIBLE
                            if (!boundExpanded && (g.count > 1 || (g.canExpand && !hasVisibleExpand))) {
                                toggleGroupExpand()
                            } else {
                                CaveArtNotifSystemBridge.launchNotificationByKey(
                                    context,
                                    g.items.firstOrNull()?.key,
                                    g.primaryIntent
                                )
                            }
                        }
                        return true
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    animateCardPress(1f)
                    cardVelocityTracker?.recycle()
                    cardVelocityTracker = null
                    if (cardSwiping) {
                        cardSwiping = false
                        springCardX(translationX, 0f, 0f) {
                            translationX = 0f
                            alpha = 1f
                            scaleX = 1f
                            scaleY = 1f
                            rotation = 0f
                            cardsColumn.invalidate()
                        }
                    }
                    return true
                }
            }
            return super.onTouchEvent(ev)
        }

        private fun springCardX(from: Float, to: Float, vx: Float, onEnd: () -> Unit) {
            cardSwipeSpring?.cancel()
            val holder = FloatValueHolder(from)
            cardSwipeSpring = SpringAnimation(holder).apply {
                setStartVelocity(vx)
                spring = SpringForce(to).apply {
                    stiffness = M3MotionTokens.FAST_SPATIAL_STIFFNESS
                    dampingRatio = if (to == 0f) M3MotionTokens.FAST_SPATIAL_DAMPING else 0.90f
                }
                addUpdateListener { _, value, _ ->
                    translationX = value
                    val frac = (abs(value) / (width.coerceAtLeast(1) * 0.75f)).coerceIn(0f, 1f)
                    alpha = if (to == 0f) (1f - frac * 0.85f).coerceIn(0.15f, 1f) else (1f - frac).coerceIn(0f, 1f)
                    scaleX = 1f - 0.022f * frac
                    scaleY = 1f - 0.022f * frac
                    rotation = (value / width.coerceAtLeast(1)).coerceIn(-1f, 1f) * 1.1f
                    cardsColumn.invalidate()
                    invalidate()
                }
                addEndListener { _, _, _, _ -> onEnd() }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            cancelLayoutAnimations()
            super.onDetachedFromWindow()
        }
    }
}
