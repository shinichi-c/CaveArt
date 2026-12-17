package com.android.CaveArt.lockscreenkit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import com.android.CaveArt.GravityMode

enum class ClockDatePolicy {
    EXTERNAL_STANDARD,
    INTEGRATED_BY_STYLE,
    HIDDEN
}

enum class ClockIcon {
    STYLE, SIZE, THICKNESS, ROUNDNESS, SPACING,
    OPACITY, GRAVITY, FONT, COLOR, LAYOUT,
    OPTIONS, DEPTH, DATE, DIAL, EFFECTS, TUNE
}

sealed class ClockControl {
    abstract val id: String
    abstract val label: String
    abstract val icon: ClockIcon

    data class Slider(
        override val id: String,
        override val label: String,
        override val icon: ClockIcon = ClockIcon.TUNE,
        val min: Float,
        val max: Float,
        val defaultValue: Float,
        val formatter: (Float) -> String = { String.format("%.1f", it) }
    ) : ClockControl()

    data class Toggle(
        override val id: String,
        override val label: String,
        override val icon: ClockIcon = ClockIcon.TUNE,
        val defaultValue: Boolean
    ) : ClockControl()

    data class ChoiceOption(
        val key: String,
        val label: String,
        val icon: ClockIcon? = null
    )

    data class Choice(
        override val id: String,
        override val label: String,
        override val icon: ClockIcon = ClockIcon.LAYOUT,
        val options: List<ChoiceOption>,
        val defaultKey: String
    ) : ClockControl()

    data class FontPicker(
        override val id: String = "font",
        override val label: String = "Typography",
        override val icon: ClockIcon = ClockIcon.FONT
    ) : ClockControl()

    data class ColorPicker(
        override val id: String = "color",
        override val label: String = "Color Palette",
        override val icon: ClockIcon = ClockIcon.COLOR
    ) : ClockControl()

    data class QuickChips(
        override val id: String = "options",
        override val label: String = "Options",
        override val icon: ClockIcon = ClockIcon.OPTIONS,
        val items: List<QuickChipItem>
    ) : ClockControl()
}

sealed class QuickChipItem {
    data class ToggleChip(
        val paramId: String,
        val label: String,
        val defaultValue: Boolean,
        val icon: ClockIcon = ClockIcon.TUNE,
        val globalBinding: String? = null
    ) : QuickChipItem()

    data class CycleChip(
        val paramId: String,
        val options: List<ClockControl.ChoiceOption>,
        val defaultKey: String
    ) : QuickChipItem()

    data class ActionChip(
        val actionId: String,
        val label: String,
        val icon: ClockIcon = ClockIcon.TUNE
    ) : QuickChipItem()
}

data class ClockLayoutRuleSpec(
    val respectFingerprintBottomEdge: Boolean = true,
    val reserveNotificationBand: Boolean = true,
    val clampZoomToSafeBounds: Boolean = true,
    val minFreeNotifBandDp: Float = 58f,
    val extraRightReserveDp: Float = 0f,
    val bypassLayoutRules: Boolean = false
)

data class LockscreenConfig(
    val styleId: String = "adaptive_vector",
    val clockX: Float = 0f,
    val clockY: Float = 110f,
    val dateX: Float = 0f,
    val dateY: Float = 75f,
    val dateAttached: Boolean = true,
    val dateFormat: Int = 0,
    val atGlanceEnabled: Boolean = true,
    val atGlanceStyle: Int = 0,
    val atGlanceWeather: Boolean = true,
    val atGlanceFahrenheit: Boolean = false,
    val atGlanceAlarm: Boolean = true,
    val atGlanceBattery: Boolean = true,
    val atGlanceMedia: Boolean = true,
    val atGlanceStatus: Boolean = true,
    val color: Int = Color.WHITE,
    val secondaryColor: Int = Color.WHITE,
    val font: String = "default",
    val scale: Float = 1.0f,
    val isDepthEnabled: Boolean = true,
    val depthOcclusionLimit: Float = 0.45f,
    val isGravityEnabled: Boolean = false,
    val gravityIntensity: Float = 1.0f,
    val gravityMode: GravityMode = GravityMode.SURFACE_PLANE,
    val styleFloats: Map<String, Map<String, Float>> = emptyMap(),
    val styleStrings: Map<String, Map<String, String>> = emptyMap(),
    val notificationStyle: Int = NotificationStyle.GROUPED_CARDS.id,
    val notificationMaxCards: Int = 3,
    val notificationSurfaceMode: Int = NotificationSurfaceMode.FROSTED_GLASS.id,
    val notificationIconsBackdrop: Boolean = true,
    val notificationShowAvatars: Boolean = true,
    val notificationShowActions: Boolean = true,
    val notificationIncludeSilent: Boolean = true,
    val notificationColoredIcons: Boolean = false,
    val notificationPillMode: Boolean = false,
    val notificationX: Float = 0f,
    val notificationY: Float = -1f,
    val notifClockX: Float = 0f,
    val notifClockY: Float = -1f,
    val lockscreenMediaStyle: Int = 1,
    val lockscreenMediaShowWaveform: Boolean = true,
    val lockscreenMediaExpandedOnStart: Boolean = false,
    val lockscreenMediaSizePreset: Int = 1,
    val lockscreenMediaX: Float = 0f,
    val lockscreenMediaY: Float = -1f,
    val lockscreenMediaScale: Float = 1.0f
) {
    fun getFloat(styleId: String, key: String, default: Float): Float =
        styleFloats[styleId]?.get(key) ?: default

    fun withFloat(styleId: String, key: String, value: Float): LockscreenConfig {
        val inner = (styleFloats[styleId] ?: emptyMap()).toMutableMap().apply { put(key, value) }
        return copy(styleFloats = styleFloats.toMutableMap().apply { put(styleId, inner) })
    }

    fun getBool(styleId: String, key: String, default: Boolean): Boolean =
        (styleFloats[styleId]?.get(key) ?: if (default) 1f else 0f) > 0.5f

    fun withBool(styleId: String, key: String, value: Boolean): LockscreenConfig =
        withFloat(styleId, key, if (value) 1f else 0f)

    fun getString(styleId: String, key: String, default: String): String =
        styleStrings[styleId]?.get(key) ?: default

    fun withString(styleId: String, key: String, value: String): LockscreenConfig {
        val inner = (styleStrings[styleId] ?: emptyMap()).toMutableMap().apply { put(key, value) }
        return copy(styleStrings = styleStrings.toMutableMap().apply { put(styleId, inner) })
    }
}

data class ClockMeasureContext(
    val context: Context,
    val screenW: Float,
    val screenH: Float,
    val density: Float,
    val typeface: Typeface,
    val timeString: String,
    val dateString: String,
    val notificationProgress: Float = 0f,
    val clockTopY: Float = 0f,
    val safeBottomPx: Float = screenH,
    val collisionMap: FloatArray? = null,
    val atGlanceSnapshot: AtAGlanceSnapshot? = null
)

data class ClockMeasureResult(
    val contentWidthPx: Float,
    val contentHeightPx: Float,
    val topPadPx: Float = 24f,
    val bottomPadPx: Float = 24f,
    val wantsFullScreenBounds: Boolean = false,
    val notificationCollapsedHeightPx: Float = contentHeightPx * 0.72f
)

data class ClockFrameContext(
    val context: Context,
    val screenW: Float,
    val screenH: Float,
    val density: Float,
    val clockCenterX: Float,
    val clockTopY: Float,
    val timeMillis: Long,
    val timeString: String,
    val dateString: String,
    val is24Hour: Boolean,
    val typeface: Typeface,
    val notificationProgress: Float = 0f,
    val collisionMap: FloatArray? = null,
    val depthMask: Bitmap? = null,
    val rawDepthMap: Bitmap? = null,
    val zoomFactor: Float = 1.10f,
    val safeBottomPx: Float = screenH,
    val atGlanceSnapshot: AtAGlanceSnapshot? = null
)

data class ClockRenderResult(
    val boundsOnScreen: RectF,
    val occlusionPath: Path? = null,
    val interactiveGlanceBounds: RectF? = null
)
