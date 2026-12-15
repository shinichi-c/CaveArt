package com.android.CaveArt.xposed

import android.content.Context
import android.view.View
import android.view.ViewGroup
import java.lang.ref.WeakReference

object SystemUIHider {
    var nativeNotificationStackId = 0
    var nativeAodIconsId = 0

    @Volatile
    private var didWeHideNssl = false

    @Volatile
    private var savedNsslVisibility = View.VISIBLE

    @Volatile
    private var didWeHideAodIcons = false

    @Volatile
    private var savedAodVisibility = View.VISIBLE

    @Volatile
    private var didWeHideMedia = false

    @Volatile
    private var savedMediaVisibility = View.VISIBLE

    private var cachedNsslRef: WeakReference<View>? = null
    private var cachedAodIconsRef: WeakReference<View>? = null
    private var cachedMediaRef: WeakReference<View>? = null

    fun initIds(context: Context) {
        val pkg = context.packageName
        nativeNotificationStackId = context.resources.getIdentifier("notification_stack_scroller", "id", pkg)
        nativeAodIconsId = context.resources.getIdentifier("aod_notification_icon_container", "id", pkg)
    }

    private fun hideSmartspaceView(view: View?) {
        view?.let {
            if (it.alpha != 0f) it.alpha = 0f
            if (it.scaleX != 0f) it.scaleX = 0f
            if (it.scaleY != 0f) it.scaleY = 0f
            it.isClickable = false
        }
    }

    private fun findInRootOrWindow(rootLayout: ViewGroup, viewId: Int): View? {
        if (viewId == 0) return null
        return rootLayout.findViewById<View>(viewId)
            ?: (rootLayout.rootView as? ViewGroup)?.findViewById(viewId)
    }

    private fun getCachedNssl(rootLayout: ViewGroup): View? {
        val existing = cachedNsslRef?.get()
        if (existing != null && existing.isAttachedToWindow) return existing
        return findInRootOrWindow(rootLayout, nativeNotificationStackId)?.also {
            cachedNsslRef = WeakReference(it)
        }
    }

    private fun getCachedAodIcons(rootLayout: ViewGroup): View? {
        val existing = cachedAodIconsRef?.get()
        if (existing != null && existing.isAttachedToWindow) return existing
        return findInRootOrWindow(rootLayout, nativeAodIconsId)?.also {
            cachedAodIconsRef = WeakReference(it)
        }
    }

    private fun getCachedMediaCarousel(rootLayout: ViewGroup): View? {
        val existing = cachedMediaRef?.get()
        if (existing != null && existing.isAttachedToWindow) return existing
        return findInRootOrWindow(rootLayout, OverlapPreventionHelper.mediaCarouselId)?.also {
            cachedMediaRef = WeakReference(it)
        }
    }

    fun syncKeyguardMediaVisibility(rootLayout: ViewGroup, hideStockMedia: Boolean) {
        val media = getCachedMediaCarousel(rootLayout) ?: return
        if (hideStockMedia) {
            if (!didWeHideMedia) {
                savedMediaVisibility = media.visibility
            }
            if (media.alpha != 0f) media.alpha = 0f
            if (media.visibility == View.VISIBLE) media.visibility = View.INVISIBLE
            didWeHideMedia = true
        } else if (didWeHideMedia) {
            if (media.visibility == View.INVISIBLE && savedMediaVisibility != View.INVISIBLE) {
                media.visibility = savedMediaVisibility
            }
            if (media.alpha < 1f) media.alpha = 1f
            didWeHideMedia = false
        }
    }

    fun syncKeyguardNotificationVisibility(rootLayout: ViewGroup, hideStockNotifs: Boolean) {
        val nssl = getCachedNssl(rootLayout)
        if (nssl != null) {
            if (hideStockNotifs) {
                if (!didWeHideNssl) {
                    savedNsslVisibility = nssl.visibility
                }
                if (nssl.alpha != 0f) nssl.alpha = 0f
                if (nssl.visibility == View.VISIBLE) nssl.visibility = View.INVISIBLE
                didWeHideNssl = true
            } else if (didWeHideNssl) {
                if (nssl.visibility == View.INVISIBLE && savedNsslVisibility != View.INVISIBLE) {
                    nssl.visibility = savedNsslVisibility
                }
                if (nssl.alpha < 1f) nssl.alpha = 1f
                didWeHideNssl = false
            }
        }

        val aodIcons = getCachedAodIcons(rootLayout)
        if (aodIcons != null) {
            if (hideStockNotifs) {
                if (!didWeHideAodIcons) {
                    savedAodVisibility = aodIcons.visibility
                }
                if (aodIcons.alpha != 0f) aodIcons.alpha = 0f
                if (aodIcons.visibility == View.VISIBLE) aodIcons.visibility = View.INVISIBLE
                didWeHideAodIcons = true
            } else if (didWeHideAodIcons) {
                if (aodIcons.visibility == View.INVISIBLE && savedAodVisibility != View.INVISIBLE) {
                    aodIcons.visibility = savedAodVisibility
                }
                if (aodIcons.alpha < 1f) aodIcons.alpha = 1f
                didWeHideAodIcons = false
            }
        }
    }

    fun forceHideOnPreDraw(
        rootLayout: ViewGroup,
        hideStockNotifs: Boolean = false,
        hideStockMedia: Boolean = false
    ) {
        for (i in 0 until rootLayout.childCount) {
            val child = rootLayout.getChildAt(i)
            val className = child.javaClass.simpleName.lowercase()
            if (className.contains("smartspace") || className.contains("slice")) {
                hideSmartspaceView(child)
            }
        }
        syncKeyguardNotificationVisibility(rootLayout, hideStockNotifs)
        syncKeyguardMediaVisibility(rootLayout, hideStockMedia)
    }

    fun hideInConstraintSet(
        cs: Any,
        constraintSetClass: Class<*>,
        hideStockNotifs: Boolean = false,
        hideStockMedia: Boolean = false
    ) {
        if (!hideStockNotifs && !hideStockMedia) return
        try {
            val setVisibility = constraintSetClass.getMethod("setVisibility", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            val setAlpha = try {
                constraintSetClass.getMethod("setAlpha", Int::class.javaPrimitiveType, Float::class.javaPrimitiveType)
            } catch (_: Exception) { null }

            if (hideStockNotifs) {
                if (nativeNotificationStackId != 0) {
                    setVisibility.invoke(cs, nativeNotificationStackId, View.INVISIBLE)
                    setAlpha?.invoke(cs, nativeNotificationStackId, 0f)
                }
                if (nativeAodIconsId != 0) {
                    setVisibility.invoke(cs, nativeAodIconsId, View.INVISIBLE)
                    setAlpha?.invoke(cs, nativeAodIconsId, 0f)
                }
            }
            if (hideStockMedia && OverlapPreventionHelper.mediaCarouselId != 0) {
                setVisibility.invoke(cs, OverlapPreventionHelper.mediaCarouselId, View.INVISIBLE)
                setAlpha?.invoke(cs, OverlapPreventionHelper.mediaCarouselId, 0f)
            }
        } catch (_: Exception) {}
    }
}
