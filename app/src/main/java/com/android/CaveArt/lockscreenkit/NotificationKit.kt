package com.android.CaveArt.lockscreenkit

import android.app.PendingIntent
import android.app.WallpaperColors
import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import android.os.Build
import android.service.notification.StatusBarNotification
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class NotificationStyle(
    val id: Int,
    val label: String,
    val hidesStockNsslOnKeyguard: Boolean,
    val collapsesClockWhenNotifsPresent: Boolean
) {
    STOCK(0, "Stock", hidesStockNsslOnKeyguard = false, collapsesClockWhenNotifsPresent = true),
    ICONS_ONLY(1, "Icons Only", hidesStockNsslOnKeyguard = true, collapsesClockWhenNotifsPresent = false),
    FROSTED_PILL(2, "Compact Pill", hidesStockNsslOnKeyguard = true, collapsesClockWhenNotifsPresent = false),
    GROUPED_CARDS(3, "Grouped Cards", hidesStockNsslOnKeyguard = true, collapsesClockWhenNotifsPresent = true),
    HIDDEN(4, "Hidden", hidesStockNsslOnKeyguard = true, collapsesClockWhenNotifsPresent = false),
    CAPSULE_PILLS(5, "Fluid Pills", hidesStockNsslOnKeyguard = true, collapsesClockWhenNotifsPresent = true),
    FLUID_STEPPED(6, "Stepped Glass", hidesStockNsslOnKeyguard = true, collapsesClockWhenNotifsPresent = true);

    companion object {
        fun fromId(id: Int): NotificationStyle =
            values().firstOrNull { it.id == id } ?: GROUPED_CARDS
    }
}

enum class NotificationSurfaceMode(val id: Int, val label: String) {
    AUTO_CONTRAST(0, "Solid"),
    FROSTED_GLASS(1, "Blur Glass"),
    MONET_TINTED(2, "Monet"),
    AMBIENT_GLOW(3, "Ambient Glow");

    companion object {
        fun fromId(id: Int): NotificationSurfaceMode =
            values().firstOrNull { it.id == id } ?: FROSTED_GLASS
    }
}

object NotificationThemeSpec {
    const val LIGHT_WALLPAPER_THRESHOLD = 0.66f

    const val WHITE_SURFACE_ALPHA = 0.90f
    const val WHITE_SURFACE_PRIMARY_INK = 0xFF14161A.toInt()
    const val WHITE_SURFACE_SECONDARY_INK = 0xFF4A515B.toInt()
    const val WHITE_SURFACE_MUTED_INK = 0xFF727A86.toInt()

    const val DARK_SURFACE_RGB_R = 26
    const val DARK_SURFACE_RGB_G = 28
    const val DARK_SURFACE_RGB_B = 34
    const val DARK_SURFACE_ALPHA = 0.84f
    const val DARK_SURFACE_PRIMARY_INK = Color.WHITE
    const val DARK_SURFACE_SECONDARY_INK = 0xFFD6DCE6.toInt()
    const val DARK_SURFACE_MUTED_INK = 0xFF9AA3B2.toInt()

    const val FROST_DARK_FILL_ALPHA = 0.46f
    const val FROST_LIGHT_FILL_ALPHA = 0.66f

    const val CARD_CORNER_RADIUS_DP = 24f
    const val CARD_SIDE_PADDING_DP = 16f
    const val CARD_GAP_DP = 10f
}

object M3MotionTokens {
    const val FAST_SPATIAL_STIFFNESS = 800f
    const val FAST_SPATIAL_DAMPING = 0.60f

    const val DEFAULT_SPATIAL_STIFFNESS = 380f
    const val DEFAULT_SPATIAL_DAMPING = 0.80f

    const val SLOW_SPATIAL_STIFFNESS = 200f
    const val SLOW_SPATIAL_DAMPING = 0.80f
    
    const val FAST_EFFECTS_STIFFNESS = 3800f
    const val FAST_EFFECTS_DAMPING = 1.0f

    const val DEFAULT_EFFECTS_STIFFNESS = 1600f
    const val DEFAULT_EFFECTS_DAMPING = 1.0f

    const val SLOW_EFFECTS_STIFFNESS = 800f
    const val SLOW_EFFECTS_DAMPING = 1.0f
}

object M3NotifPhysicsMath {
    fun rubberBand(offsetPx: Float, maxExtentPx: Float, dragFactor: Float = 0.58f): Float {
        if (maxExtentPx <= 0f || offsetPx == 0f) return 0f
        val absScaled = abs(offsetPx) * dragFactor
        val res = (absScaled * maxExtentPx) / (absScaled + maxExtentPx)
        return if (offsetPx >= 0f) res else -res
    }

    fun windowedProgress(progress: Float, start: Float, end: Float): Float {
        if (end <= start) return if (progress >= end) 1f else 0f
        return ((progress - start) / (end - start)).coerceIn(0f, 1f)
    }

    fun staggerProgress(globalProgress: Float, index: Int, totalCount: Int, spread: Float = 0.28f): Float {
        if (totalCount <= 1) return globalProgress.coerceIn(0f, 1f)
        val step = spread / (totalCount - 1).coerceAtLeast(1)
        val start = (index * step).coerceIn(0f, 0.7f)
        val span = (1f - spread).coerceAtLeast(0.25f)
        return ((globalProgress - start) / span).coerceIn(0f, 1f)
    }
}

data class LockNotifAction(
    val title: String,
    val intent: PendingIntent? = null,
    val remoteInputs: List<android.app.RemoteInput> = emptyList(),
    val smartChoices: List<String> = emptyList(),
    val isAuthenticationRequired: Boolean = false,
    val semanticAction: Int = 0
) {
    val hasRemoteInput: Boolean get() = remoteInputs.isNotEmpty()
}

data class LockNotifMessage(
    val key: String,
    val title: String,
    val text: String,
    val postTimeMs: Long,
    val contentIntent: PendingIntent? = null,
    val isClearable: Boolean = true,
    val isRedacted: Boolean = false,
    val avatarIcon: Bitmap? = null,
    val pictureBitmap: Bitmap? = null,
    val progress: Int = -1,
    val progressMax: Int = 0,
    val progressIndeterminate: Boolean = false,
    val actions: List<LockNotifAction> = emptyList(),
    val sbn: StatusBarNotification? = null,
    val usesChronometer: Boolean = false,
    val chronometerBaseMs: Long = 0L,
    val chronometerCountDown: Boolean = false
) {
    val hasProgress: Boolean get() = !isRedacted && (progressIndeterminate || (progressMax > 0 && progress >= 0))
    val isExpandableSingle: Boolean get() = !isRedacted && (text.length > 52 || actions.isNotEmpty() || (pictureBitmap != null && !pictureBitmap.isRecycled))
}

data class LockNotifAppGroup(
    val groupId: String,
    val packageName: String,
    val appName: String,
    val smallIcon: Bitmap? = null,
    val appIcon: Bitmap? = null,
    val avatarIcon: Bitmap? = null,
    val pictureBitmap: Bitmap? = null,
    val accentColor: Int = Color.WHITE,
    val items: List<LockNotifMessage>,
    val latestPostTimeMs: Long,
    val primaryTitle: String,
    val primaryText: String,
    val primaryIntent: PendingIntent? = null,
    val isRedacted: Boolean = false,
    val isClearable: Boolean = true,
    val leadSbn: StatusBarNotification? = null
) {
    val count: Int get() = items.size
    val canExpand: Boolean get() = count > 1 || (items.firstOrNull()?.isExpandableSingle == true)
}

enum class NotificationHitKind {
    ICON_LAUNCH,
    ICON_PEEK,
    PEEK_CARD,
    GROUP_CARD,
    MESSAGE_ROW,
    ACTION_PILL,
    ICONS_CONTAINER,
    CLEAR_ALL
}

data class NotificationHitTarget(
    val kind: NotificationHitKind,
    val bounds: RectF,
    val groupId: String? = null,
    val messageIndex: Int = -1,
    val actionIndex: Int = -1,
    val choiceIndex: Int = -1
)

data class NotificationHitLayout(
    val totalBounds: RectF = RectF(),
    val targets: List<NotificationHitTarget> = emptyList()
)

object NotificationKitSampleProvider {

    private class SampleAssets {
        val waApp = makeAppTile(0xFF25D366.toInt()) { c, s -> drawChatGlyph(c, s, Color.WHITE, fill = true) }
        val waSmall = makeSmallGlyph { c, s -> drawChatGlyph(c, s, Color.WHITE, fill = false) }
        val alexAvatar = makeSampleAvatar()

        val gmApp = makeAppTile(Color.WHITE) { c, s -> drawMailGlyph(c, s, 0xFFEA4335.toInt()) }
        val gmSmall = makeSmallGlyph { c, s -> drawMailGlyph(c, s, Color.WHITE) }

        val playApp = makeAppTile(0xFF0B57D0.toInt()) { c, s -> drawPlayGlyph(c, s, Color.WHITE) }
        val playSmall = makeSmallGlyph { c, s -> drawPlayGlyph(c, s, Color.WHITE) }

        val igApp = makeGradientTile(0xFF833AB4.toInt(), 0xFFE1306C.toInt(), 0xFFF77737.toInt()) { c, s ->
            drawCamGlyph(c, s, Color.WHITE)
        }
        val igSmall = makeSmallGlyph { c, s -> drawCamGlyph(c, s, Color.WHITE) }

        private fun makeAppTile(bg: Int, drawGlyph: (Canvas, Float) -> Unit): Bitmap {
            val sz = 84
            val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.drawColor(bg)
            drawGlyph(c, sz.toFloat())
            return bmp
        }

        private fun makeGradientTile(c1: Int, c2: Int, c3: Int, drawGlyph: (Canvas, Float) -> Unit): Bitmap {
            val sz = 84
            val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, sz.toFloat(), sz.toFloat(), 0f, intArrayOf(c1, c2, c3), null, Shader.TileMode.CLAMP)
            }
            c.drawRect(0f, 0f, sz.toFloat(), sz.toFloat(), p)
            drawGlyph(c, sz.toFloat())
            return bmp
        }

        private fun makeSmallGlyph(drawGlyph: (Canvas, Float) -> Unit): Bitmap {
            val sz = 48
            val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
            drawGlyph(Canvas(bmp), sz.toFloat())
            return bmp
        }

        private fun makeSampleAvatar(): Bitmap {
            val sz = 84
            val s = sz.toFloat()
            val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, s, s, intArrayOf(0xFF4F8FF7.toInt(), 0xFF1E3C72.toInt()), null, Shader.TileMode.CLAMP)
            }
            c.drawRect(0f, 0f, s, s, bg)
            val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 240, 246, 255) }
            c.drawCircle(s * 0.5f, s * 0.38f, s * 0.17f, fg)
            c.drawOval(RectF(s * 0.21f, s * 0.60f, s * 0.79f, s * 1.05f), fg)
            return bmp
        }

        private fun drawChatGlyph(c: Canvas, s: Float, color: Int, fill: Boolean) {
            val u = s / 24f
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = if (fill) Paint.Style.FILL else Paint.Style.STROKE
                strokeWidth = 2.1f * u
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
            }
            val path = Path().apply {
                moveTo(5.5f * u, 18.5f * u)
                lineTo(6.2f * u, 15.2f * u)
                cubicTo(4.6f * u, 12.6f * u, 5.4f * u, 6.2f * u, 12f * u, 5.8f * u)
                cubicTo(18.6f * u, 5.4f * u, 19.6f * u, 12.4f * u, 16.4f * u, 16.0f * u)
                cubicTo(14.2f * u, 18.2f * u, 10.6f * u, 18.5f * u, 8.6f * u, 17.6f * u)
                close()
            }
            c.drawPath(path, p)
        }

        private fun drawMailGlyph(c: Canvas, s: Float, color: Int) {
            val u = s / 24f
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.STROKE
                strokeWidth = 2.1f * u
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
            }
            c.drawRoundRect(RectF(4.2f * u, 6.2f * u, 19.8f * u, 17.8f * u), 2.2f * u, 2.2f * u, p)
            c.drawPath(Path().apply {
                moveTo(4.8f * u, 7.2f * u); lineTo(12f * u, 13.0f * u); lineTo(19.2f * u, 7.2f * u)
            }, p)
        }

        private fun drawPlayGlyph(c: Canvas, s: Float, color: Int) {
            val u = s / 24f
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.FILL
            }
            c.drawPath(Path().apply {
                moveTo(7.5f * u, 5.5f * u)
                lineTo(18.5f * u, 12f * u)
                lineTo(7.5f * u, 18.5f * u)
                close()
            }, p)
        }

        private fun drawCamGlyph(c: Canvas, s: Float, color: Int) {
            val u = s / 24f
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.STROKE
                strokeWidth = 2.0f * u
            }
            c.drawRoundRect(RectF(4.8f * u, 4.8f * u, 19.2f * u, 19.2f * u), 4.2f * u, 4.2f * u, p)
            c.drawCircle(12f * u, 12f * u, 3.6f * u, p)
        }
    }

    private val assets by lazy { SampleAssets() }
    private val beyonceArt: Bitmap by lazy { makeBeyoncePosterSampleArt() }
    private val weekndArt: Bitmap by lazy { makeWeekndPosterSampleArt() }

    private fun makeBeyoncePosterSampleArt(): Bitmap {
        val sz = 360
        val s = sz.toFloat()
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, s, s, intArrayOf(0xFFF3EFEA.toInt(), 0xFFD9C7F5.toInt(), 0xFF6B53C8.toInt()), null, Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, s, s, bg)
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(s * 0.5f, s * 0.45f, s * 0.48f, 0xCC7B5CF0.toInt(), 0x007B5CF0, Shader.TileMode.CLAMP)
        }
        c.drawCircle(s * 0.5f, s * 0.45f, s * 0.48f, glow)
        val titleP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1F1B2E.toInt()
            textSize = 44f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("serif", Typeface.BOLD)
            letterSpacing = 0.08f
        }
        c.drawText("BEYONCÉ", s * 0.5f, s * 0.20f, titleP)
        val numP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1F1B2E.toInt()
            textSize = 46f
            textAlign = Paint.Align.RIGHT
            typeface = Typeface.create("serif", Typeface.ITALIC)
        }
        c.drawText("4", s * 0.88f, s * 0.88f, numP)
        val silP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3E2D8C.toInt() }
        c.drawCircle(s * 0.5f, s * 0.44f, s * 0.14f, silP)
        c.drawOval(RectF(s * 0.28f, s * 0.58f, s * 0.72f, s * 1.05f), silP)
        return bmp
    }

    private fun makeWeekndPosterSampleArt(): Bitmap {
        val sz = 360
        val s = sz.toFloat()
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, s, s, intArrayOf(0xFF1C0B10.toInt(), 0xFF7B1525.toInt(), 0xFFDF3B36.toInt()), null, Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, s, s, bg)
        val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(s * 0.52f, s * 0.42f, s * 0.46f, 0xCCFF8A4C.toInt(), 0x00FF8A4C, Shader.TileMode.CLAMP)
        }
        c.drawCircle(s * 0.52f, s * 0.42f, s * 0.46f, halo)
        val titleP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 30f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
            letterSpacing = 0.10f
        }
        c.drawText("AFTER HOURS", s * 0.5f, s * 0.84f, titleP)
        return bmp
    }

    fun getMediaSamples(index: Int = 0): MediaPlaybackSnapshot {
        return if (index % 2 == 0) {
            MediaPlaybackSnapshot(
                isActive = true,
                packageName = "com.spotify.music",
                appName = "Spotify",
                title = "Run the World (Girls)",
                artist = "Beyoncé",
                album = "4",
                albumArt = beyonceArt,
                isPlaying = true,
                positionMs = 57_000L,
                durationMs = 238_000L,
                playbackSpeed = 1.0f,
                lastUpdateElapsedRealtimeMs = android.os.SystemClock.elapsedRealtime(),
                canSeek = true,
                canSkipNext = true,
                canSkipPrev = true,
                outputDeviceName = "Rajesh's OnePlus Buds 3",
                outputDeviceType = MediaOutputType.BLUETOOTH,
                isFavorite = true,
                shuffleActive = false,
                accentColor = 0xFFB8A4FF.toInt(),
                secondaryColor = 0xFF6B53C8.toInt()
            )
        } else {
            MediaPlaybackSnapshot(
                isActive = true,
                packageName = "com.apple.android.music",
                appName = "Apple Music",
                title = "Blinding Lights",
                artist = "The Weeknd",
                album = "After Hours",
                albumArt = weekndArt,
                isPlaying = true,
                positionMs = 118_000L,
                durationMs = 200_000L,
                playbackSpeed = 1.0f,
                lastUpdateElapsedRealtimeMs = android.os.SystemClock.elapsedRealtime(),
                canSeek = true,
                canSkipNext = true,
                canSkipPrev = true,
                outputDeviceName = "Phone Speaker",
                outputDeviceType = MediaOutputType.SPEAKER,
                isFavorite = false,
                shuffleActive = true,
                accentColor = 0xFFFF7D6B.toInt(),
                secondaryColor = 0xFFDF3B36.toInt()
            )
        }
    }

    fun getSamples(nowMs: Long = System.currentTimeMillis()): List<LockNotifAppGroup> = listOf(
        LockNotifAppGroup(
            groupId = "com.whatsapp:0",
            packageName = "com.whatsapp",
            appName = "WhatsApp",
            smallIcon = assets.waSmall,
            appIcon = assets.waApp,
            avatarIcon = assets.alexAvatar,
            accentColor = 0xFF25D366.toInt(),
            items = listOf(
                LockNotifMessage(
                    key = "sample_wa_1",
                    title = "Alex",
                    text = "See you at 7:30 near the metro station!",
                    postTimeMs = nowMs - 2 * 60_000L,
                    avatarIcon = assets.alexAvatar,
                    actions = listOf(
                        LockNotifAction("Reply", smartChoices = listOf("On my way!", "See you there")),
                        LockNotifAction("Mark read")
                    )
                ),
                LockNotifMessage(
                    key = "sample_wa_2",
                    title = "Alex",
                    text = "Sent a photo",
                    postTimeMs = nowMs - 4 * 60_000L,
                    avatarIcon = assets.alexAvatar
                )
            ),
            latestPostTimeMs = nowMs - 2 * 60_000L,
            primaryTitle = "Alex",
            primaryText = "See you at 7:30 near the metro station!"
        ),
        LockNotifAppGroup(
            groupId = "com.google.android.gm:0",
            packageName = "com.google.android.gm",
            appName = "Gmail",
            smallIcon = assets.gmSmall,
            appIcon = assets.gmApp,
            accentColor = 0xFFEA4335.toInt(),
            items = listOf(
                LockNotifMessage(
                    key = "sample_gm_1",
                    title = "Design Review",
                    text = "Updated lockscreen specs and high-res assets attached for final design review before tonight's build.",
                    postTimeMs = nowMs - 14 * 60_000L,
                    actions = listOf(LockNotifAction("Reply"), LockNotifAction("Archive"), LockNotifAction("Mark read"))
                )
            ),
            latestPostTimeMs = nowMs - 14 * 60_000L,
            primaryTitle = "Design Review",
            primaryText = "Updated lockscreen specs and high-res assets attached for final design review before tonight's build."
        ),
        LockNotifAppGroup(
            groupId = "com.android.vending:0",
            packageName = "com.android.vending",
            appName = "Play Store",
            smallIcon = assets.playSmall,
            appIcon = assets.playApp,
            accentColor = 0xFF0B57D0.toInt(),
            items = listOf(
                LockNotifMessage(
                    key = "sample_dl_1",
                    title = "Downloading Resources",
                    text = "68% • 42 MB of 62 MB",
                    postTimeMs = nowMs - 1 * 60_000L,
                    isClearable = false,
                    progress = 68,
                    progressMax = 100,
                    actions = listOf(LockNotifAction("Pause"), LockNotifAction("Stop"))
                )
            ),
            latestPostTimeMs = nowMs - 1 * 60_000L,
            primaryTitle = "Downloading Resources",
            primaryText = "68% • 42 MB of 62 MB",
            isClearable = false
        ),
        LockNotifAppGroup(
            groupId = "com.instagram.android:0",
            packageName = "com.instagram.android",
            appName = "Instagram",
            smallIcon = assets.igSmall,
            appIcon = assets.igApp,
            accentColor = 0xFFE1306C.toInt(),
            items = listOf(
                LockNotifMessage(
                    key = "sample_ig_1",
                    title = "maya_k",
                    text = "liked your story",
                    postTimeMs = nowMs - 38 * 60_000L
                )
            ),
            latestPostTimeMs = nowMs - 38 * 60_000L,
            primaryTitle = "maya_k",
            primaryText = "liked your story"
        )
    )
}

object NotificationKitRenderer {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val glyphStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val fluidTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        letterSpacing = -0.015f
    }
    private val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val badgeTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val clipPath = Path()
    private val scratchMatrix = Matrix()
    private val scratchRect = RectF()
    private val scratchRect2 = RectF()

    @Volatile
    private var frostSourceRef: WeakReference<Bitmap>? = null

    @Volatile
    private var cachedFrostBitmap: Bitmap? = null

    @Volatile
    private var ambientSourceRef: WeakReference<Bitmap>? = null

    @Volatile
    private var cachedAmbientBitmap: Bitmap? = null

    private var cachedInkSrcRef: WeakReference<Bitmap>? = null
    private var cachedInkBucketY: Int = Int.MIN_VALUE
    private var cachedInkZoom: Float = -1f
    private var cachedInkResult: Int = AtAGlanceColorResolver.DEFAULT_INK_COLOR

    private var cachedBorderTop: Float = Float.NaN
    private var cachedBorderBottom: Float = Float.NaN
    private var cachedBorderAlpha: Int = -1
    private var cachedBorderShader: LinearGradient? = null

    fun isSystemNightMode(context: Context): Boolean {
        return (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    internal fun resolveFrostForMedia(
        wallpaperBitmap: Bitmap?,
        surfaceMode: NotificationSurfaceMode
    ): Bitmap? {
        return when (surfaceMode) {
            NotificationSurfaceMode.FROSTED_GLASS -> getOrCreateFrostBitmap(wallpaperBitmap)
            NotificationSurfaceMode.AMBIENT_GLOW -> getOrCreateAmbientBitmap(wallpaperBitmap)
            else -> null
        }
    }

    internal fun buildFrostMatrixForMedia(
        frostBmp: Bitmap?,
        wallpaperBitmap: Bitmap?,
        screenW: Float,
        screenH: Float,
        zoom: Float
    ): Matrix? = computeFrostMatrix(frostBmp, wallpaperBitmap, screenW, screenH, zoom)

    @Synchronized
    private fun getOrCreateFrostBitmap(src: Bitmap?): Bitmap? {
        if (src == null || src.isRecycled) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && src.config == Bitmap.Config.HARDWARE) {
            return null
        }
        val existing = cachedFrostBitmap
        if (frostSourceRef?.get() === src && existing != null && !existing.isRecycled) {
            return existing
        }
        val generated = LockscreenSceneRenderer.createNotificationFrostBitmap(src)
        frostSourceRef = WeakReference(src)
        if (existing != null && existing !== generated && !existing.isRecycled) {
            existing.recycle()
        }
        cachedFrostBitmap = generated
        return generated
    }

    @Synchronized
    private fun getOrCreateAmbientBitmap(src: Bitmap?): Bitmap? {
        if (src == null || src.isRecycled) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && src.config == Bitmap.Config.HARDWARE) {
            return null
        }
        val existing = cachedAmbientBitmap
        if (ambientSourceRef?.get() === src && existing != null && !existing.isRecycled) {
            return existing
        }
        val generated = LockscreenSceneRenderer.createNotificationAmbientBitmap(src)
        ambientSourceRef = WeakReference(src)
        if (existing != null && existing !== generated && !existing.isRecycled) {
            existing.recycle()
        }
        cachedAmbientBitmap = generated
        return generated
    }

    private data class ResolvedPalette(
        val isLightWallpaper: Boolean,
        val isLightBackdrop: Boolean,
        val frostActive: Boolean,
        val surfaceColor: Int,
        val lipColor: Int,
        val borderColor: Int,
        val primaryInk: Int,
        val secondaryInk: Int,
        val mutedInk: Int,
        val badgeBg: Int,
        val dividerColor: Int,
        val shadowColor: Int,
        val accentColor: Int,
        val glyphInk: Int,
        val glowColor: Int = 0
    )

    private fun resolveMonetSeedColor(
        config: LockscreenConfig,
        fallbackColors: WallpaperColors?,
        wallpaperBitmap: Bitmap?
    ): Int {
        val c = config.color
        val r = Color.red(c)
        val g = Color.green(c)
        val b = Color.blue(c)
        if (c != 0 && (max(r, max(g, b)) - min(r, min(g, b))) >= 28) return c
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 && fallbackColors != null) {
            try {
                return fallbackColors.primaryColor.toArgb()
            } catch (_: Throwable) {}
        }
        if (wallpaperBitmap != null && !wallpaperBitmap.isRecycled &&
            !(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && wallpaperBitmap.config == Bitmap.Config.HARDWARE)
        ) {
            val cx = (wallpaperBitmap.width / 2).coerceIn(0, wallpaperBitmap.width - 1)
            val cy = (wallpaperBitmap.height / 2).coerceIn(0, wallpaperBitmap.height - 1)
            return wallpaperBitmap.getPixel(cx, cy)
        }
        return 0xFF4A80D4.toInt()
    }

    private fun resolvePalette(
        surfaceMode: NotificationSurfaceMode,
        isNightMode: Boolean,
        isLightWallpaper: Boolean,
        alphaInt: Int,
        hasBackdropBitmap: Boolean,
        config: LockscreenConfig,
        fallbackColors: WallpaperColors?,
        wallpaperBitmap: Bitmap?
    ): ResolvedPalette {
        val alphaFrac = alphaInt / 255f
        val bareGlyphInk = if (!isLightWallpaper) {
            Color.argb(alphaInt, 255, 255, 255)
        } else {
            scaleAlpha(AtAGlanceColorResolver.DARK_INK_COLOR, alphaFrac)
        }
        val seed = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 && fallbackColors != null ->
                try { fallbackColors.primaryColor.toArgb() } catch (_: Throwable) { resolveMonetSeedColor(config, fallbackColors, wallpaperBitmap) }
            else -> resolveMonetSeedColor(config, fallbackColors, wallpaperBitmap)
        }
        val hsv = FloatArray(3)
        Color.colorToHSV(seed, hsv)
        val hue = hsv[0]
        val sat = hsv[1].coerceIn(0.16f, 0.56f)

        return when (surfaceMode) {
            NotificationSurfaceMode.FROSTED_GLASS -> {
                if (isNightMode) {
                    val baseA = if (hasBackdropBitmap) 0.36f else 0.62f
                    val tintR = (Color.red(seed) * 0.16f + 16f).roundToInt().coerceIn(12, 46)
                    val tintG = (Color.green(seed) * 0.16f + 16f).roundToInt().coerceIn(12, 46)
                    val tintB = (Color.blue(seed) * 0.20f + 26f).roundToInt().coerceIn(18, 58)
                    ResolvedPalette(
                        isLightWallpaper = false,
                        isLightBackdrop = isLightWallpaper,
                        frostActive = hasBackdropBitmap,
                        surfaceColor = Color.argb((alphaInt * baseA).roundToInt(), tintR, tintG, tintB),
                        lipColor = Color.TRANSPARENT,
                        borderColor = Color.argb((alphaInt * 0.34f).roundToInt(), 255, 255, 255),
                        primaryInk = Color.argb(alphaInt, 255, 255, 255),
                        secondaryInk = Color.argb((alphaInt * 0.84f).roundToInt(), 234, 238, 248),
                        mutedInk = Color.argb((alphaInt * 0.68f).roundToInt(), 208, 216, 232),
                        badgeBg = Color.argb((alphaInt * 0.18f).roundToInt(), 255, 255, 255),
                        dividerColor = Color.argb((alphaInt * 0.13f).roundToInt(), 255, 255, 255),
                        shadowColor = Color.argb((alphaInt * 0.14f).roundToInt(), 0, 0, 0),
                        accentColor = Color.argb(alphaInt, 186, 218, 255),
                        glyphInk = bareGlyphInk,
                        glowColor = seed
                    )
                } else {
                    val baseA = if (hasBackdropBitmap) 0.56f else 0.78f
                    val surfR = (245 + (Color.red(seed) - 245) * 0.12f).roundToInt().coerceIn(222, 255)
                    val surfG = (244 + (Color.green(seed) - 244) * 0.12f).roundToInt().coerceIn(222, 255)
                    val surfB = (252 + (Color.blue(seed) - 252) * 0.12f).roundToInt().coerceIn(228, 255)
                    val ink = Color.HSVToColor(alphaInt, floatArrayOf(hue, (sat * 0.62f).coerceIn(0.18f, 0.42f), 0.17f))
                    val secInk = Color.HSVToColor((alphaInt * 0.74f).roundToInt(), floatArrayOf(hue, (sat * 0.44f).coerceIn(0.10f, 0.32f), 0.27f))
                    val mutInk = Color.HSVToColor((alphaInt * 0.56f).roundToInt(), floatArrayOf(hue, (sat * 0.34f).coerceIn(0.08f, 0.26f), 0.35f))
                    val accent = Color.HSVToColor(alphaInt, floatArrayOf(hue, sat.coerceIn(0.36f, 0.68f), 0.54f))
                    ResolvedPalette(
                        isLightWallpaper = true,
                        isLightBackdrop = isLightWallpaper,
                        frostActive = hasBackdropBitmap,
                        surfaceColor = Color.argb((alphaInt * baseA).roundToInt(), surfR, surfG, surfB),
                        lipColor = Color.TRANSPARENT,
                        borderColor = Color.argb((alphaInt * 0.56f).roundToInt(), 255, 255, 255),
                        primaryInk = ink,
                        secondaryInk = secInk,
                        mutedInk = mutInk,
                        badgeBg = Color.argb((alphaInt * 0.14f).roundToInt(), Color.red(seed), Color.green(seed), Color.blue(seed)),
                        dividerColor = Color.argb((alphaInt * 0.09f).roundToInt(), Color.red(ink), Color.green(ink), Color.blue(ink)),
                        shadowColor = Color.argb((alphaInt * 0.10f).roundToInt(), 18, 14, 38),
                        accentColor = accent,
                        glyphInk = bareGlyphInk,
                        glowColor = seed
                    )
                }
            }
            NotificationSurfaceMode.AMBIENT_GLOW -> {
                if (isNightMode) {
                    val baseA = if (hasBackdropBitmap) 0.38f else 0.64f
                    ResolvedPalette(
                        isLightWallpaper = false,
                        isLightBackdrop = isLightWallpaper,
                        frostActive = hasBackdropBitmap,
                        surfaceColor = Color.argb((alphaInt * baseA).roundToInt(), 20, 22, 34),
                        lipColor = Color.TRANSPARENT,
                        borderColor = Color.argb((alphaInt * 0.30f).roundToInt(), 255, 255, 255),
                        primaryInk = Color.argb(alphaInt, 255, 255, 255),
                        secondaryInk = Color.argb((alphaInt * 0.86f).roundToInt(), 234, 238, 246),
                        mutedInk = Color.argb((alphaInt * 0.68f).roundToInt(), 206, 214, 228),
                        badgeBg = Color.argb((alphaInt * 0.16f).roundToInt(), 255, 255, 255),
                        dividerColor = Color.argb((alphaInt * 0.12f).roundToInt(), 255, 255, 255),
                        shadowColor = Color.argb((alphaInt * 0.14f).roundToInt(), 0, 0, 0),
                        accentColor = Color.argb(alphaInt, 180, 210, 255),
                        glyphInk = bareGlyphInk,
                        glowColor = seed
                    )
                } else {
                    val baseA = if (hasBackdropBitmap) 0.50f else 0.74f
                    ResolvedPalette(
                        isLightWallpaper = true,
                        isLightBackdrop = isLightWallpaper,
                        frostActive = hasBackdropBitmap,
                        surfaceColor = Color.argb((alphaInt * baseA).roundToInt(), 250, 250, 255),
                        lipColor = Color.TRANSPARENT,
                        borderColor = Color.argb((alphaInt * 0.48f).roundToInt(), 255, 255, 255),
                        primaryInk = scaleAlpha(NotificationThemeSpec.WHITE_SURFACE_PRIMARY_INK, alphaFrac),
                        secondaryInk = scaleAlpha(NotificationThemeSpec.WHITE_SURFACE_SECONDARY_INK, alphaFrac),
                        mutedInk = scaleAlpha(NotificationThemeSpec.WHITE_SURFACE_MUTED_INK, alphaFrac),
                        badgeBg = Color.argb((alphaInt * 0.10f).roundToInt(), 20, 22, 26),
                        dividerColor = Color.argb((alphaInt * 0.08f).roundToInt(), 20, 22, 26),
                        shadowColor = Color.argb((alphaInt * 0.09f).roundToInt(), 0, 0, 0),
                        accentColor = Color.argb(alphaInt, 26, 115, 232),
                        glyphInk = bareGlyphInk,
                        glowColor = seed
                    )
                }
            }
            NotificationSurfaceMode.MONET_TINTED -> {
                if (isNightMode) {
                    val surfCol = Color.HSVToColor((alphaInt * 0.90f).roundToInt(), floatArrayOf(hue, hsv[1].coerceIn(0.20f, 0.38f), 0.18f))
                    val primInk = Color.HSVToColor(alphaInt, floatArrayOf(hue, 0.08f, 0.98f))
                    val secInk = Color.HSVToColor((alphaInt * 0.86f).roundToInt(), floatArrayOf(hue, 0.14f, 0.86f))
                    val mutInk = Color.HSVToColor((alphaInt * 0.68f).roundToInt(), floatArrayOf(hue, 0.16f, 0.72f))
                    val accent = Color.HSVToColor(alphaInt, floatArrayOf(hue, hsv[1].coerceIn(0.40f, 0.72f), 0.88f))
                    ResolvedPalette(
                        isLightWallpaper = false,
                        isLightBackdrop = isLightWallpaper,
                        frostActive = false,
                        surfaceColor = surfCol,
                        lipColor = Color.TRANSPARENT,
                        borderColor = Color.argb((alphaInt * 0.22f).roundToInt(), Color.red(accent), Color.green(accent), Color.blue(accent)),
                        primaryInk = primInk,
                        secondaryInk = secInk,
                        mutedInk = mutInk,
                        badgeBg = Color.argb((alphaInt * 0.18f).roundToInt(), Color.red(accent), Color.green(accent), Color.blue(accent)),
                        dividerColor = Color.argb((alphaInt * 0.11f).roundToInt(), 255, 255, 255),
                        shadowColor = Color.argb((alphaInt * 0.18f).roundToInt(), 0, 0, 0),
                        accentColor = accent,
                        glyphInk = bareGlyphInk
                    )
                } else {
                    val surfCol = Color.HSVToColor((alphaInt * 0.94f).roundToInt(), floatArrayOf(hue, hsv[1].coerceIn(0.10f, 0.22f), 0.95f))
                    val primInk = Color.HSVToColor(alphaInt, floatArrayOf(hue, 0.28f, 0.14f))
                    val secInk = Color.HSVToColor((alphaInt * 0.84f).roundToInt(), floatArrayOf(hue, 0.24f, 0.30f))
                    val mutInk = Color.HSVToColor((alphaInt * 0.68f).roundToInt(), floatArrayOf(hue, 0.18f, 0.44f))
                    val accent = Color.HSVToColor(alphaInt, floatArrayOf(hue, hsv[1].coerceIn(0.50f, 0.82f), 0.48f))
                    ResolvedPalette(
                        isLightWallpaper = true,
                        isLightBackdrop = isLightWallpaper,
                        frostActive = false,
                        surfaceColor = surfCol,
                        lipColor = Color.TRANSPARENT,
                        borderColor = Color.argb((alphaInt * 0.20f).roundToInt(), Color.red(accent), Color.green(accent), Color.blue(accent)),
                        primaryInk = primInk,
                        secondaryInk = secInk,
                        mutedInk = mutInk,
                        badgeBg = Color.argb((alphaInt * 0.14f).roundToInt(), Color.red(accent), Color.green(accent), Color.blue(accent)),
                        dividerColor = Color.argb((alphaInt * 0.09f).roundToInt(), Color.red(primInk), Color.green(primInk), Color.blue(primInk)),
                        shadowColor = Color.argb((alphaInt * 0.12f).roundToInt(), 0, 0, 0),
                        accentColor = accent,
                        glyphInk = bareGlyphInk
                    )
                }
            }
            NotificationSurfaceMode.AUTO_CONTRAST -> {
                if (isNightMode) {
                    ResolvedPalette(
                        isLightWallpaper = false,
                        isLightBackdrop = isLightWallpaper,
                        frostActive = false,
                        surfaceColor = Color.argb(
                            (alphaInt * 0.92f).roundToInt(),
                            NotificationThemeSpec.DARK_SURFACE_RGB_R,
                            NotificationThemeSpec.DARK_SURFACE_RGB_G,
                            NotificationThemeSpec.DARK_SURFACE_RGB_B
                        ),
                        lipColor = Color.TRANSPARENT,
                        borderColor = Color.argb((alphaInt * 0.16f).roundToInt(), 255, 255, 255),
                        primaryInk = Color.argb(alphaInt, 255, 255, 255),
                        secondaryInk = scaleAlpha(NotificationThemeSpec.DARK_SURFACE_SECONDARY_INK, alphaFrac),
                        mutedInk = scaleAlpha(NotificationThemeSpec.DARK_SURFACE_MUTED_INK, alphaFrac),
                        badgeBg = Color.argb((alphaInt * 0.15f).roundToInt(), 255, 255, 255),
                        dividerColor = Color.argb((alphaInt * 0.11f).roundToInt(), 255, 255, 255),
                        shadowColor = Color.argb((alphaInt * 0.18f).roundToInt(), 0, 0, 0),
                        accentColor = Color.argb(alphaInt, 168, 199, 250),
                        glyphInk = bareGlyphInk
                    )
                } else {
                    ResolvedPalette(
                        isLightWallpaper = true,
                        isLightBackdrop = isLightWallpaper,
                        frostActive = false,
                        surfaceColor = Color.argb((alphaInt * 0.96f).roundToInt(), 248, 249, 252),
                        lipColor = Color.TRANSPARENT,
                        borderColor = Color.argb((alphaInt * 0.11f).roundToInt(), 20, 22, 26),
                        primaryInk = scaleAlpha(NotificationThemeSpec.WHITE_SURFACE_PRIMARY_INK, alphaFrac),
                        secondaryInk = scaleAlpha(NotificationThemeSpec.WHITE_SURFACE_SECONDARY_INK, alphaFrac),
                        mutedInk = scaleAlpha(NotificationThemeSpec.WHITE_SURFACE_MUTED_INK, alphaFrac),
                        badgeBg = Color.argb((alphaInt * 0.08f).roundToInt(), 20, 22, 26),
                        dividerColor = Color.argb((alphaInt * 0.08f).roundToInt(), 20, 22, 26),
                        shadowColor = Color.argb((alphaInt * 0.11f).roundToInt(), 0, 0, 0),
                        accentColor = Color.argb(alphaInt, 26, 115, 232),
                        glyphInk = bareGlyphInk
                    )
                }
            }
        }
    }

    private fun buildBodyLayout(text: String, maxWidthPx: Int, maxLines: Int): StaticLayout {
        val safeW = maxWidthPx.coerceAtLeast(1)
        return StaticLayout.Builder.obtain(text, 0, text.length, bodyPaint, safeW)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.08f)
            .setIncludePad(false)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
    }

    fun formatChronometerText(msg: LockNotifMessage, nowMillis: Long): String? {
        if (!msg.usesChronometer || msg.chronometerBaseMs <= 0L) return null
        val diffSec = if (msg.chronometerCountDown) {
            ((msg.chronometerBaseMs - nowMillis) / 1000L).coerceAtLeast(0L)
        } else {
            ((nowMillis - msg.chronometerBaseMs) / 1000L).coerceAtLeast(0L)
        }
        val hrs = diffSec / 3600L
        val mins = (diffSec % 3600L) / 60L
        val secs = diffSec % 60L
        return if (hrs > 0L) {
            String.format(java.util.Locale.getDefault(), "%d:%02d:%02d", hrs, mins, secs)
        } else {
            String.format(java.util.Locale.getDefault(), "%02d:%02d", mins, secs)
        }
    }

    fun isPillModeActive(config: LockscreenConfig, hasActiveBigMedia: Boolean = false): Boolean {
        val style = NotificationStyle.fromId(config.notificationStyle)
        return style == NotificationStyle.ICONS_ONLY ||
            style == NotificationStyle.FROSTED_PILL ||
            ((config.notificationPillMode || hasActiveBigMedia) && (
                style == NotificationStyle.GROUPED_CARDS ||
                    style == NotificationStyle.CAPSULE_PILLS ||
                    style == NotificationStyle.FLUID_STEPPED
                ))
    }

    fun measurePeekCardHeightPx(
        group: LockNotifAppGroup,
        cardW: Float,
        config: LockscreenConfig,
        density: Float
    ): Float {
        val lead = group.items.firstOrNull()
        val hasProg = lead?.hasProgress == true
        val padH = 16f * density
        val iconSz = 38f * density
        val textLeftOffset = padH + iconSz + 13f * density
        val pic = if (!group.isRedacted && !hasProg) {
            (group.pictureBitmap ?: lead?.pictureBitmap)?.takeIf { !it.isRecycled }
        } else null
        val thumbReserve = if (pic != null) (44f * density + 10f * density) else 0f
        val bodyMaxW = (cardW - padH - thumbReserve - textLeftOffset).toInt().coerceAtLeast((80f * density).toInt())

        val bodyText = if (group.isRedacted) {
            if (group.count > 1) "${group.count} new notifications" else "New notification"
        } else {
            lead?.text?.ifBlank { lead.title } ?: group.primaryText.ifBlank { group.appName }
        }
        bodyPaint.textSize = 13.2f * density
        val layout = buildBodyLayout(bodyText, bodyMaxW, maxLines = 2)

        var h = 38f * density + layout.height.toFloat() + 12f * density
        if (hasProg) h += 14f * density

        val showActions = config.notificationShowActions && lead != null && !lead.isRedacted && lead.actions.isNotEmpty()
        if (showActions && lead != null) {
            h += 34f * density
            val hasChoices = lead.actions.any { it.hasRemoteInput && it.smartChoices.isNotEmpty() }
            if (hasChoices) h += 30f * density
        }
        val steppedExtra = if (NotificationStyle.fromId(config.notificationStyle) == NotificationStyle.FLUID_STEPPED) 24f * density else 0f
        return max(if (hasProg) 86f * density else 74f * density, h) + steppedExtra
    }

    private fun measureCardHeightPx(
        group: LockNotifAppGroup,
        cardW: Float,
        config: LockscreenConfig,
        density: Float,
        cardExpandP: Float
    ): Float {
        val lead = group.items.firstOrNull()
        val hasLeadProgress = lead?.hasProgress == true
        val collapsedH = (if (hasLeadProgress) 86f else 74f) * density
        if (cardExpandP <= 0.01f) return collapsedH

        val padH = 16f * density
        val iconSz = 40f * density
        val textLeftOffset = padH + iconSz + 13f * density
        val bodyMaxW = (cardW - padH - textLeftOffset).toInt().coerceAtLeast((80f * density).toInt())
        val hasActions = config.notificationShowActions && lead != null && !lead.isRedacted && lead.actions.isNotEmpty()
        val hasChoices = hasActions && lead!!.actions.any { it.hasRemoteInput && it.smartChoices.isNotEmpty() }
        val actionBlockH = if (hasActions) (if (hasChoices) 68f else 40f) * density else 0f

        val expandedH = if (group.count > 1) {
            val visibleMsgs = group.items.take(3)
            var h = 46f * density
            visibleMsgs.forEach { msg -> h += (if (msg.hasProgress) 52f else 42f) * density }
            h += actionBlockH
            h + 10f * density
        } else if (lead != null) {
            bodyPaint.textSize = 13.5f * density
            val bodyText = if (lead.isRedacted) "Sensitive content hidden" else lead.text.ifBlank { lead.title }
            val layout = buildBodyLayout(bodyText, bodyMaxW, maxLines = 4)
            var h = 44f * density + layout.height.toFloat()
            if (hasLeadProgress) h += 16f * density
            val hasPic = !group.isRedacted && ((group.pictureBitmap ?: lead.pictureBitmap)?.let { !it.isRecycled } == true)
            if (hasPic) h += 106f * density
            h += actionBlockH
            max(collapsedH, h + 14f * density)
        } else {
            collapsedH
        }

        return collapsedH + (expandedH - collapsedH) * cardExpandP.coerceIn(0f, 1f)
    }

    fun measureTotalHeightPx(
        groups: List<LockNotifAppGroup>,
        config: LockscreenConfig,
        density: Float,
        expandedGroupId: String? = null,
        expandProgress: Float = 1f,
        dismissingGroupId: String? = null,
        dismissCollapseScale: Float = 1f,
        screenW: Float = 1080f,
        isPreviewMode: Boolean = false
    ): Float {
        if (groups.isEmpty()) return 0f
        return when (NotificationStyle.fromId(config.notificationStyle)) {
            NotificationStyle.STOCK -> {
                if (!isPreviewMode) 0f
                else {
                    val c = min(groups.size, 2)
                    c * 68f * density + (c - 1).coerceAtLeast(0) * 8f * density
                }
            }
            NotificationStyle.HIDDEN -> if (isPreviewMode) 38f * density else 0f
            NotificationStyle.ICONS_ONLY -> if (config.notificationIconsBackdrop) 40f * density else 30f * density
            NotificationStyle.FROSTED_PILL -> 42f * density
            NotificationStyle.CAPSULE_PILLS -> if (config.notificationPillMode) {
                48f * density
            } else {
                val sidePad = NotificationThemeSpec.CARD_SIDE_PADDING_DP * density
                val cardW = (screenW - sidePad * 2f).coerceAtLeast(180f * density)
                val maxCards = config.notificationMaxCards.coerceIn(1, 5)
                val visible = groups.take(maxCards)
                val pillGap = 10f * density
                var totalH = 0f
                visible.forEachIndexed { idx, group ->
                    val isExp = group.groupId == expandedGroupId
                    val expP = if (isExp) expandProgress.coerceIn(0f, 1f) else 0f
                    val baseH = measureFluidPillHeightPx(group, config, density, expP, cardW)
                    if (group.groupId == dismissingGroupId) {
                        totalH += (baseH + if (idx < visible.lastIndex) pillGap else 0f) * dismissCollapseScale.coerceIn(0f, 1f)
                    } else {
                        totalH += baseH
                        if (idx < visible.lastIndex) totalH += pillGap
                    }
                }
                if (groups.size > maxCards || (groups.size > 1 && groups.any { it.isClearable })) {
                    totalH += 12f * density + 42f * density
                }
                totalH
            }
            NotificationStyle.FLUID_STEPPED -> if (config.notificationPillMode) {
                48f * density
            } else {
                val sidePad = NotificationThemeSpec.CARD_SIDE_PADDING_DP * density
                val cardW = (screenW - sidePad * 2f).coerceAtLeast(180f * density)
                val maxCards = config.notificationMaxCards.coerceIn(1, 5)
                val visible = groups.take(maxCards)
                val cardGap = 10f * density
                var totalH = 0f
                visible.forEachIndexed { idx, group ->
                    val isExp = group.groupId == expandedGroupId
                    val expP = if (isExp) expandProgress.coerceIn(0f, 1f) else 0f
                    val baseH = if (idx == 0) {
                        measureSteppedCardHeightPx(group, cardW, config, density, expP)
                    } else {
                        measureFluidPillHeightPx(group, config, density, expP, cardW)
                    }
                    if (group.groupId == dismissingGroupId) {
                        totalH += (baseH + if (idx < visible.lastIndex) cardGap else 0f) * dismissCollapseScale.coerceIn(0f, 1f)
                    } else {
                        totalH += baseH
                        if (idx < visible.lastIndex) totalH += cardGap
                    }
                }
                if (groups.size > maxCards || (groups.size > 1 && groups.any { it.isClearable })) {
                    totalH += 12f * density + 42f * density
                }
                totalH
            }
            NotificationStyle.GROUPED_CARDS -> if (config.notificationPillMode) {
                46f * density
            } else {
                val sidePad = NotificationThemeSpec.CARD_SIDE_PADDING_DP * density
                val cardW = (screenW - sidePad * 2f).coerceAtLeast(120f * density)
                val maxCards = config.notificationMaxCards.coerceIn(1, 5)
                val visible = groups.take(maxCards)
                val cardGap = NotificationThemeSpec.CARD_GAP_DP * density
                var totalH = 0f
                visible.forEachIndexed { idx, group ->
                    val cardExpandP = if (group.groupId == expandedGroupId) expandProgress.coerceIn(0f, 1f) else 0f
                    val baseH = measureCardHeightPx(group, cardW, config, density, cardExpandP)
                    if (group.groupId == dismissingGroupId) {
                        totalH += (baseH + if (idx < visible.lastIndex) cardGap else 0f) * dismissCollapseScale.coerceIn(0f, 1f)
                    } else {
                        totalH += baseH
                        if (idx < visible.lastIndex) totalH += cardGap
                    }
                }
                if (groups.size > maxCards || (groups.size > 1 && groups.any { it.isClearable })) {
                    totalH += 12f * density + 42f * density
                }
                totalH
            }
        }
    }

    fun measureContentWidthPx(
        groups: List<LockNotifAppGroup>,
        config: LockscreenConfig,
        density: Float,
        screenW: Float = 1080f,
        isPreviewMode: Boolean = false
    ): Float {
        if (groups.isEmpty()) return 0f
        val sidePad = NotificationThemeSpec.CARD_SIDE_PADDING_DP * density
        val maxCardW = (screenW - sidePad * 2f).coerceAtLeast(140f * density)
        return when (NotificationStyle.fromId(config.notificationStyle)) {
            NotificationStyle.STOCK -> if (isPreviewMode) maxCardW else 0f
            NotificationStyle.HIDDEN -> if (isPreviewMode) min(maxCardW, 196f * density) else 0f
            NotificationStyle.ICONS_ONLY -> {
                val visible = groups.take(5)
                val overflowCount = (groups.size - visible.size).coerceAtLeast(0)
                val useBackdrop = config.notificationIconsBackdrop
                val useColored = config.notificationColoredIcons
                val iconSz = if (useColored) 21f * density else 19f * density
                val itemGap = if (useColored) 13f * density else 15f * density
                val padH = if (useBackdrop) 16f * density else 10f * density
                metaPaint.textSize = 12f * density
                val overflowW = if (overflowCount > 0) metaPaint.measureText("+$overflowCount") + 8f * density else 0f
                val iconsW = visible.size * iconSz + (visible.size - 1).coerceAtLeast(0) * itemGap
                (iconsW + overflowW + padH * 2f).coerceAtMost(maxCardW)
            }
            NotificationStyle.FROSTED_PILL -> {
                val lead = groups.first()
                val primaryText = if (lead.isRedacted) lead.appName else lead.primaryTitle.ifBlank { lead.appName }
                val maxPillW = min(screenW - 40f * density, 352f * density).coerceAtLeast(190f * density)
                titlePaint.textSize = 13.5f * density
                val est = 10f * density + 26f * density + 9f * density + titlePaint.measureText(primaryText) + 72f * density
                est.coerceIn(190f * density, maxPillW)
            }
            NotificationStyle.GROUPED_CARDS -> if (config.notificationPillMode) min(maxCardW, 336f * density) else maxCardW
            NotificationStyle.FLUID_STEPPED -> if (config.notificationPillMode) min(maxCardW, 326f * density) else maxCardW
            NotificationStyle.CAPSULE_PILLS -> {
                val maxCards = config.notificationMaxCards.coerceIn(1, 5)
                val visible = groups.take(maxCards)
                var maxW = 160f * density
                visible.forEach { g ->
                    val cleanT = cleanDisplayText(g.primaryTitle)
                    val cleanSub = cleanDisplayText(g.primaryText)
                    val head = if (g.isRedacted) g.appName else cleanT.ifBlank { cleanSub }.ifBlank { g.appName }
                    fluidTitlePaint.textSize = 14.2f * density
                    metaPaint.textSize = 11.2f * density
                    val tw = fluidTitlePaint.measureText(head)
                    val mw = metaPaint.measureText("12:34")
                    val lead = g.items.firstOrNull()
                    val hasBubble = config.notificationShowActions && lead != null && !lead.isRedacted &&
                        lead.actions.any { hasMeaningfulSideAction(it) }
                    val bubbleReserve = if (hasBubble) 56f * density else 0f
                    val pillW = 6f * density + 36f * density + 10f * density + max(tw, mw) + 22f * density + bubbleReserve
                    if (pillW > maxW) maxW = pillW
                }
                maxW.coerceIn(160f * density, maxCardW)
            }
        }
    }

    fun draw(
        canvas: Canvas,
        groups: List<LockNotifAppGroup>,
        config: LockscreenConfig,
        screenW: Float,
        screenH: Float,
        topY: Float,
        maxBottomY: Float,
        density: Float,
        nowMillis: Long = System.currentTimeMillis(),
        wallpaperBitmap: Bitmap? = null,
        wallpaperZoom: Float = LockscreenLayoutSpec.DEFAULT_WALLPAPER_ZOOM,
        bgOpacity: Float = 1f,
        fallbackColors: WallpaperColors? = null,
        expandedGroupId: String? = null,
        swipingGroupId: String? = null,
        swipeOffsetPx: Float = 0f,
        isDozing: Boolean = false,
        alphaScale: Float = 1f,
        expandProgress: Float = 1f,
        collapsingGroupId: String? = null,
        dismissingGroupId: String? = null,
        dismissCollapseScale: Float = 1f,
        peekGroupId: String? = null,
        peekProgress: Float = 0f,
        peekSwipeOffsetPx: Float = 0f,
        dozeAmount: Float = 0f,
        pressedTarget: NotificationHitTarget? = null,
        pressScale: Float = 1f,
        newGroupIds: Set<String> = emptySet(),
        entryProgress: Float = 1f,
        isNightMode: Boolean = true,
        clockAvoidRect: RectF? = null,
        peekAlphaScale: Float = 1f,
        dateAvoidRect: RectF? = null,
        isPreviewMode: Boolean = false,
        offsetX: Float = 0f
    ): NotificationHitLayout {
        val style = NotificationStyle.fromId(config.notificationStyle)
        if (groups.isEmpty() || (!isPreviewMode && (style == NotificationStyle.STOCK || style == NotificationStyle.HIDDEN))) {
            return NotificationHitLayout()
        }
        val availH = (maxBottomY - topY).coerceAtLeast(0f)
        if (availH < 24f * density) return NotificationHitLayout()

        val effDoze = if (isDozing) 1f else dozeAmount.coerceIn(0f, 1f)
        val effectiveAlphaScale = if (effDoze > 0.96f) (alphaScale * 0.78f) else alphaScale
        val alphaInt = (effectiveAlphaScale.coerceIn(0f, 1f) * 255).roundToInt().coerceIn(0, 255)
        if (alphaInt <= 2) return NotificationHitLayout()

        val activeExpanded = expandedGroupId ?: collapsingGroupId
        val centerX = (screenW / 2f) + offsetX
        val estHeight = measureTotalHeightPx(
            groups, config, density, activeExpanded, expandProgress, dismissingGroupId, dismissCollapseScale, screenW, isPreviewMode
        ).coerceAtMost(availH)

        val surfaceMode = NotificationSurfaceMode.fromId(config.notificationSurfaceMode)
        val backdropBmp = if (effDoze < 0.98f) {
            when (surfaceMode) {
                NotificationSurfaceMode.FROSTED_GLASS -> getOrCreateFrostBitmap(wallpaperBitmap)
                NotificationSurfaceMode.AMBIENT_GLOW -> getOrCreateAmbientBitmap(wallpaperBitmap)
                else -> null
            }
        } else null

        val backdropMatrix: Matrix? = if (backdropBmp != null) {
            computeFrostMatrix(backdropBmp, wallpaperBitmap, screenW, screenH, wallpaperZoom)
        } else null

        val isLightWallpaper = if (effDoze >= 0.98f) {
            false
        } else {
            val resolvedInk = AtAGlanceColorResolver.resolveForWallpaper(
                wallpaperBitmap = wallpaperBitmap,
                screenW = screenW,
                screenH = screenH,
                zoom = wallpaperZoom,
                centerX = centerX,
                topY = topY,
                widthPx = (screenW - 44f * density).coerceAtLeast(160f * density),
                heightPx = estHeight,
                bgOpacity = bgOpacity,
                fallbackColors = fallbackColors,
                lightThreshold = NotificationThemeSpec.LIGHT_WALLPAPER_THRESHOLD
            )
            resolvedInk == AtAGlanceColorResolver.DARK_INK_COLOR
        }

        val palette = resolvePalette(
            surfaceMode = surfaceMode,
            isNightMode = isNightMode,
            isLightWallpaper = isLightWallpaper,
            alphaInt = alphaInt,
            hasBackdropBitmap = backdropBmp != null && backdropMatrix != null,
            config = config,
            fallbackColors = fallbackColors,
            wallpaperBitmap = wallpaperBitmap
        )

        if (effDoze >= 0.98f || style == NotificationStyle.ICONS_ONLY) {
            return drawIconsOnly(
                canvas, groups, config, screenW, centerX, topY, maxBottomY, density,
                nowMillis, palette, backdropBmp, backdropMatrix, effDoze >= 0.5f,
                peekGroupId, peekProgress, peekAlphaScale, peekSwipeOffsetPx, pressedTarget, clockAvoidRect, dateAvoidRect
            )
        }

        if (effDoze > 0.02f) {
            val awakeAlpha = (1f - effDoze).coerceIn(0f, 1f)
            val aodAlpha = (effDoze * 0.78f).coerceIn(0f, 1f)
            val awakePalette = resolvePalette(
                surfaceMode, isNightMode, isLightWallpaper,
                (alphaInt * awakeAlpha).roundToInt(),
                backdropBmp != null && backdropMatrix != null, config, fallbackColors, wallpaperBitmap
            )
            val aodPalette = resolvePalette(
                surfaceMode, true, false,
                (alphaInt * aodAlpha).roundToInt(),
                false, config, fallbackColors, wallpaperBitmap
            )
            val out = when (style) {
                NotificationStyle.FROSTED_PILL -> drawCompactPill(
                    canvas, groups, config, screenW, centerX, topY, maxBottomY, density,
                    nowMillis, awakePalette, backdropBmp, backdropMatrix,
                    peekGroupId, peekProgress, peekAlphaScale * awakeAlpha, peekSwipeOffsetPx,
                    swipingGroupId, swipeOffsetPx, pressedTarget, pressScale, clockAvoidRect, dateAvoidRect
                )
                NotificationStyle.CAPSULE_PILLS -> if (config.notificationPillMode) {
                    drawFluidPillsPillMode(
                        canvas, groups, config, screenW, centerX, topY, maxBottomY, density,
                        nowMillis, awakePalette, backdropBmp, backdropMatrix,
                        peekGroupId, peekProgress, peekAlphaScale * awakeAlpha, peekSwipeOffsetPx,
                        swipingGroupId, swipeOffsetPx, pressedTarget, pressScale, clockAvoidRect, dateAvoidRect
                    )
                } else drawCapsulePills(
                    canvas, groups, config, screenW, topY, maxBottomY, density, nowMillis,
                    awakePalette, backdropBmp, backdropMatrix,
                    expandedGroupId, collapsingGroupId, expandProgress,
                    swipingGroupId, swipeOffsetPx,
                    dismissingGroupId, dismissCollapseScale,
                    pressedTarget, pressScale, newGroupIds, entryProgress
                )
                NotificationStyle.FLUID_STEPPED -> if (config.notificationPillMode) {
                    drawSteppedGlassPillMode(
                        canvas, groups, config, screenW, centerX, topY, maxBottomY, density,
                        nowMillis, awakePalette, backdropBmp, backdropMatrix,
                        peekGroupId, peekProgress, peekAlphaScale * awakeAlpha, peekSwipeOffsetPx,
                        swipingGroupId, swipeOffsetPx, pressedTarget, pressScale, clockAvoidRect, dateAvoidRect
                    )
                } else drawFluidStepped(
                    canvas, groups, config, screenW, topY, maxBottomY, density, nowMillis,
                    awakePalette, backdropBmp, backdropMatrix,
                    expandedGroupId, collapsingGroupId, expandProgress,
                    swipingGroupId, swipeOffsetPx,
                    dismissingGroupId, dismissCollapseScale,
                    pressedTarget, pressScale, newGroupIds, entryProgress,
                offsetX = offsetX
                )
                NotificationStyle.GROUPED_CARDS -> if (config.notificationPillMode) {
                    drawGroupedCardsPillMode(
                        canvas, groups, config, screenW, centerX, topY, maxBottomY, density,
                        nowMillis, awakePalette, backdropBmp, backdropMatrix,
                        peekGroupId, peekProgress, peekAlphaScale * awakeAlpha, peekSwipeOffsetPx,
                        swipingGroupId, swipeOffsetPx, pressedTarget, pressScale, clockAvoidRect, dateAvoidRect
                    )
                } else drawGroupedCards(
                    canvas, groups, config, screenW, topY, maxBottomY, density, nowMillis,
                    awakePalette, backdropBmp, backdropMatrix,
                    expandedGroupId, collapsingGroupId, expandProgress,
                    swipingGroupId, swipeOffsetPx,
                    dismissingGroupId, dismissCollapseScale,
                    pressedTarget, pressScale, newGroupIds, entryProgress
                )
                else -> NotificationHitLayout()
            }
            drawIconsOnly(
                canvas, groups, config, screenW, centerX, topY, maxBottomY, density,
                nowMillis, aodPalette, null, null, true,
                null, 0f, 0f, 0f, null, null, null
            )
            return out
        }

        return when (style) {
            NotificationStyle.STOCK -> if (isPreviewMode) {
                drawStockPreviewCards(canvas, groups, config, screenW, topY, maxBottomY, density, nowMillis, palette)
            } else NotificationHitLayout()
            NotificationStyle.HIDDEN -> if (isPreviewMode) {
                drawHiddenPreviewPill(canvas, screenW, centerX, topY, density)
            } else NotificationHitLayout()
            NotificationStyle.FROSTED_PILL -> drawCompactPill(
                canvas, groups, config, screenW, centerX, topY, maxBottomY, density,
                nowMillis, palette, backdropBmp, backdropMatrix,
                peekGroupId, peekProgress, peekAlphaScale, peekSwipeOffsetPx,
                swipingGroupId, swipeOffsetPx, pressedTarget, pressScale, clockAvoidRect, dateAvoidRect
            )
            NotificationStyle.CAPSULE_PILLS -> if (config.notificationPillMode) {
                drawFluidPillsPillMode(
                    canvas, groups, config, screenW, centerX, topY, maxBottomY, density,
                    nowMillis, palette, backdropBmp, backdropMatrix,
                    peekGroupId, peekProgress, peekAlphaScale, peekSwipeOffsetPx,
                    swipingGroupId, swipeOffsetPx, pressedTarget, pressScale, clockAvoidRect, dateAvoidRect
                )
            } else {
                drawCapsulePills(
                    canvas, groups, config, screenW, topY, maxBottomY, density, nowMillis,
                    palette, backdropBmp, backdropMatrix,
                    expandedGroupId, collapsingGroupId, expandProgress,
                    swipingGroupId, swipeOffsetPx,
                    dismissingGroupId, dismissCollapseScale,
                    pressedTarget, pressScale, newGroupIds, entryProgress,
                    offsetX = offsetX
                )
            }
            NotificationStyle.FLUID_STEPPED -> if (config.notificationPillMode) {
                drawSteppedGlassPillMode(
                    canvas, groups, config, screenW, centerX, topY, maxBottomY, density,
                    nowMillis, palette, backdropBmp, backdropMatrix,
                    peekGroupId, peekProgress, peekAlphaScale, peekSwipeOffsetPx,
                    swipingGroupId, swipeOffsetPx, pressedTarget, pressScale, clockAvoidRect, dateAvoidRect
                )
            } else {
                drawFluidStepped(
                    canvas, groups, config, screenW, topY, maxBottomY, density, nowMillis,
                    palette, backdropBmp, backdropMatrix,
                    expandedGroupId, collapsingGroupId, expandProgress,
                    swipingGroupId, swipeOffsetPx,
                    dismissingGroupId, dismissCollapseScale,
                    pressedTarget, pressScale, newGroupIds, entryProgress,
                    offsetX = offsetX
                )
            }
            NotificationStyle.GROUPED_CARDS -> if (config.notificationPillMode) {
                drawGroupedCardsPillMode(
                    canvas, groups, config, screenW, centerX, topY, maxBottomY, density,
                    nowMillis, palette, backdropBmp, backdropMatrix,
                    peekGroupId, peekProgress, peekAlphaScale, peekSwipeOffsetPx,
                    swipingGroupId, swipeOffsetPx, pressedTarget, pressScale, clockAvoidRect, dateAvoidRect
                )
            } else {
                drawGroupedCards(
                    canvas, groups, config, screenW, topY, maxBottomY, density, nowMillis,
                    palette, backdropBmp, backdropMatrix,
                    expandedGroupId, collapsingGroupId, expandProgress,
                    swipingGroupId, swipeOffsetPx,
                    dismissingGroupId, dismissCollapseScale,
                    pressedTarget, pressScale, newGroupIds, entryProgress
                )
            }
            else -> NotificationHitLayout()
        }
    }

    fun drawSingleCardSurface(
        canvas: Canvas,
        width: Float,
        height: Float,
        cornerRadius: Float,
        config: LockscreenConfig,
        screenW: Float,
        screenH: Float,
        viewLocX: Float,
        viewLocY: Float,
        density: Float,
        wallpaperBitmap: Bitmap?,
        wallpaperZoom: Float,
        fallbackColors: WallpaperColors?,
        isNightMode: Boolean,
        alphaScale: Float = 1f,
        isPressed: Boolean = false
    ) {
        val alphaInt = (alphaScale.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        if (alphaInt <= 2 || width < 4f || height < 4f) return

        val surfaceMode = NotificationSurfaceMode.fromId(config.notificationSurfaceMode)
        val backdropBmp = when (surfaceMode) {
            NotificationSurfaceMode.FROSTED_GLASS -> getOrCreateFrostBitmap(wallpaperBitmap)
            NotificationSurfaceMode.AMBIENT_GLOW -> getOrCreateAmbientBitmap(wallpaperBitmap)
            else -> null
        }

        val hasMatrix = backdropBmp != null && wallpaperBitmap != null && !wallpaperBitmap.isRecycled && screenW > 0f && screenH > 0f
        if (hasMatrix && backdropBmp != null && wallpaperBitmap != null) {
            val bw = wallpaperBitmap.width.toFloat().coerceAtLeast(1f)
            val bh = wallpaperBitmap.height.toFloat().coerceAtLeast(1f)
            val baseScale = max(screenW / bw, screenH / bh) * wallpaperZoom.coerceAtLeast(0.5f)
            val destW = bw * baseScale
            val destH = bh * baseScale
            val tx = (screenW - destW) / 2f
            val ty = (screenH - destH) / 2f
            scratchMatrix.reset()
            scratchMatrix.postScale(destW / backdropBmp.width.toFloat(), destH / backdropBmp.height.toFloat())
            scratchMatrix.postTranslate(tx - viewLocX, ty - viewLocY)
        }

        val bucketY = (viewLocY / (10f * density)).roundToInt()
        val resolvedInk = if (cachedInkSrcRef?.get() === wallpaperBitmap &&
            cachedInkBucketY == bucketY &&
            abs(cachedInkZoom - wallpaperZoom) < 0.005f
        ) {
            cachedInkResult
        } else {
            AtAGlanceColorResolver.resolveForWallpaper(
                wallpaperBitmap = wallpaperBitmap,
                screenW = screenW,
                screenH = screenH,
                zoom = wallpaperZoom,
                centerX = viewLocX + width * 0.5f,
                topY = viewLocY,
                widthPx = width.coerceAtLeast(120f * density),
                heightPx = height.coerceAtLeast(36f * density),
                bgOpacity = 1f,
                fallbackColors = fallbackColors,
                lightThreshold = NotificationThemeSpec.LIGHT_WALLPAPER_THRESHOLD
            ).also {
                cachedInkSrcRef = WeakReference(wallpaperBitmap)
                cachedInkBucketY = bucketY
                cachedInkZoom = wallpaperZoom
                cachedInkResult = it
            }
        }
        val isLightWp = resolvedInk == AtAGlanceColorResolver.DARK_INK_COLOR

        val palette = resolvePalette(
            surfaceMode = surfaceMode,
            isNightMode = isNightMode,
            isLightWallpaper = isLightWp,
            alphaInt = alphaInt,
            hasBackdropBitmap = hasMatrix,
            config = config,
            fallbackColors = fallbackColors,
            wallpaperBitmap = wallpaperBitmap
        )

        scratchRect.set(0f, 0f, width, height)
        clipPath.rewind()
        clipPath.addRoundRect(scratchRect, cornerRadius, cornerRadius, Path.Direction.CW)

        fillPaint.xfermode = null
        if (palette.frostActive && backdropBmp != null && !backdropBmp.isRecycled && hasMatrix) {
            canvas.save()
            canvas.clipPath(clipPath)
            iconPaint.colorFilter = null
            iconPaint.alpha = alphaInt
            canvas.drawBitmap(backdropBmp, scratchMatrix, iconPaint)
            fillPaint.clearShadowLayer()
            fillPaint.shader = null
            fillPaint.color = palette.surfaceColor
            canvas.drawRect(scratchRect, fillPaint)
            canvas.restore()
        } else {
            fillPaint.clearShadowLayer()
            fillPaint.shader = null
            fillPaint.color = palette.surfaceColor
            canvas.drawRoundRect(scratchRect, cornerRadius, cornerRadius, fillPaint)

            if (palette.glowColor != 0) {
                val gAlpha = (alphaInt * (if (palette.isLightWallpaper) 0.18f else 0.24f)).roundToInt()
                val glowCol = Color.argb(
                    gAlpha,
                    Color.red(palette.glowColor),
                    Color.green(palette.glowColor),
                    Color.blue(palette.glowColor)
                )
                fillPaint.shader = RadialGradient(
                    scratchRect.left + scratchRect.width() * 0.22f,
                    scratchRect.top + scratchRect.height() * 0.25f,
                    max(scratchRect.width(), scratchRect.height()).coerceAtLeast(1f) * 0.85f,
                    glowCol,
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(scratchRect, cornerRadius, cornerRadius, fillPaint)
                fillPaint.shader = null
            }
        }

        if (isPressed) {
            fillPaint.shader = null
            fillPaint.color = if (palette.isLightWallpaper) {
                Color.argb((alphaInt * 0.08f).roundToInt(), 0, 0, 0)
            } else {
                Color.argb((alphaInt * 0.12f).roundToInt(), 255, 255, 255)
            }
            canvas.drawRoundRect(scratchRect, cornerRadius, cornerRadius, fillPaint)
        }

        if (palette.frostActive) {
            borderStrokePaint.strokeWidth = 0.9f * density
            val topHighlight = if (palette.isLightWallpaper) 0.34f else 0.36f
            if (cachedBorderShader == null || cachedBorderAlpha != alphaInt ||
                abs(cachedBorderTop - scratchRect.top) > 0.5f || abs(cachedBorderBottom - scratchRect.bottom) > 0.5f
            ) {
                cachedBorderTop = scratchRect.top
                cachedBorderBottom = scratchRect.bottom
                cachedBorderAlpha = alphaInt
                cachedBorderShader = LinearGradient(
                    scratchRect.left, scratchRect.top, scratchRect.left, scratchRect.bottom,
                    intArrayOf(
                        Color.argb((alphaInt * topHighlight).roundToInt(), 255, 255, 255),
                        Color.argb((alphaInt * 0.11f).roundToInt(), 255, 255, 255),
                        Color.argb((alphaInt * 0.04f).roundToInt(), 255, 255, 255)
                    ),
                    floatArrayOf(0f, 0.35f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            borderStrokePaint.shader = cachedBorderShader
            canvas.drawRoundRect(scratchRect, cornerRadius, cornerRadius, borderStrokePaint)
            borderStrokePaint.shader = null
        } else if (Color.alpha(palette.borderColor) > 0) {
            borderStrokePaint.shader = null
            borderStrokePaint.strokeWidth = 0.75f * density
            borderStrokePaint.color = palette.borderColor
            canvas.drawRoundRect(scratchRect, cornerRadius, cornerRadius, borderStrokePaint)
        }
    }

    fun resolveSurfaceTextColors(
        config: LockscreenConfig,
        screenW: Float,
        screenH: Float,
        wallpaperBitmap: Bitmap?,
        wallpaperZoom: Float,
        fallbackColors: WallpaperColors?,
        isNightMode: Boolean
    ): Pair<Int, Int> {
        val surfaceMode = NotificationSurfaceMode.fromId(config.notificationSurfaceMode)
        val palette = resolvePalette(
            surfaceMode = surfaceMode,
            isNightMode = isNightMode,
            isLightWallpaper = !isNightMode,
            alphaInt = 255,
            hasBackdropBitmap = wallpaperBitmap != null,
            config = config,
            fallbackColors = fallbackColors,
            wallpaperBitmap = wallpaperBitmap
        )
        return palette.primaryInk to palette.secondaryInk
    }

    private fun drawSurfaceRect(
        canvas: Canvas,
        rect: RectF,
        cornerRadius: Float,
        palette: ResolvedPalette,
        frostBitmap: Bitmap?,
        frostMatrix: Matrix?,
        alphaScale: Float,
        density: Float,
        dxShift: Float = 0f,
        isPressed: Boolean = false
    ) {
        val alphaInt = (alphaScale.coerceIn(0f, 1f) * 255).roundToInt().coerceIn(0, 255)
        if (alphaInt <= 2) return

        if (alphaScale > 0.3f && Color.alpha(palette.shadowColor) > 0) {
            fillPaint.color = Color.argb((alphaInt * 0.10f).roundToInt(), 0, 0, 0)
            fillPaint.setShadowLayer(10f * density, 0f, 3f * density, scaleAlpha(palette.shadowColor, alphaScale))
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, fillPaint)
            fillPaint.clearShadowLayer()
        }

        if (palette.frostActive && frostBitmap != null && !frostBitmap.isRecycled && frostMatrix != null) {
            clipPath.rewind()
            clipPath.addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)
            if (dxShift != 0f) canvas.translate(-dxShift, 0f)
            iconPaint.colorFilter = null
            iconPaint.alpha = alphaInt
            canvas.drawBitmap(frostBitmap, frostMatrix, iconPaint)
            if (dxShift != 0f) canvas.translate(dxShift, 0f)
            fillPaint.color = scaleAlpha(palette.surfaceColor, alphaScale)
            canvas.drawRect(rect, fillPaint)
            canvas.restore()
        } else {
            fillPaint.color = scaleAlpha(palette.surfaceColor, alphaScale)
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, fillPaint)

            if (palette.glowColor != 0) {
                val gAlpha = (alphaInt * (if (palette.isLightWallpaper) 0.18f else 0.24f)).roundToInt()
                val glowCol = Color.argb(gAlpha, Color.red(palette.glowColor), Color.green(palette.glowColor), Color.blue(palette.glowColor))
                fillPaint.shader = RadialGradient(
                    rect.left + rect.width() * 0.22f,
                    rect.top + rect.height() * 0.25f,
                    max(rect.width(), rect.height()).coerceAtLeast(1f) * 0.85f,
                    glowCol,
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(rect, cornerRadius, cornerRadius, fillPaint)
                fillPaint.shader = null
            }
        }

        if (isPressed) {
            fillPaint.color = if (palette.isLightWallpaper) {
                Color.argb((alphaInt * 0.07f).roundToInt(), 0, 0, 0)
            } else {
                Color.argb((alphaInt * 0.10f).roundToInt(), 255, 255, 255)
            }
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, fillPaint)
        }

        if (palette.frostActive) {
            borderStrokePaint.strokeWidth = 0.9f * density
            val topHighlight = if (palette.isLightWallpaper) 0.34f else 0.36f
            val baseCol = if (palette.isLightWallpaper) Color.WHITE else Color.WHITE
            borderStrokePaint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.bottom,
                intArrayOf(
                    Color.argb((alphaInt * topHighlight).roundToInt(), Color.red(baseCol), Color.green(baseCol), Color.blue(baseCol)),
                    Color.argb((alphaInt * 0.11f).roundToInt(), Color.red(baseCol), Color.green(baseCol), Color.blue(baseCol)),
                    Color.argb((alphaInt * 0.04f).roundToInt(), Color.red(baseCol), Color.green(baseCol), Color.blue(baseCol))
                ),
                floatArrayOf(0f, 0.35f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, borderStrokePaint)
            borderStrokePaint.shader = null
        } else if (Color.alpha(palette.borderColor) > 0) {
            borderStrokePaint.shader = null
            borderStrokePaint.strokeWidth = 0.75f * density
            borderStrokePaint.color = scaleAlpha(palette.borderColor, alphaScale)
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, borderStrokePaint)
        }
    }

    private fun drawCenterCroppedPicture(canvas: Canvas, bmp: Bitmap, dst: RectF, radius: Float, alphaInt: Int) {
        if (bmp.isRecycled || alphaInt <= 2) return
        clipPath.rewind()
        clipPath.addRoundRect(dst, radius, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        val bw = bmp.width.toFloat().coerceAtLeast(1f)
        val bh = bmp.height.toFloat().coerceAtLeast(1f)
        val scale = max(dst.width() / bw, dst.height() / bh)
        val dx = dst.left + (dst.width() - bw * scale) * 0.5f
        val dy = dst.top + (dst.height() - bh * scale) * 0.5f
        scratchMatrix.reset()
        scratchMatrix.postScale(scale, scale)
        scratchMatrix.postTranslate(dx, dy)
        iconPaint.colorFilter = null
        iconPaint.alpha = alphaInt
        canvas.drawBitmap(bmp, scratchMatrix, iconPaint)
        canvas.restore()
    }

    private fun drawNotificationStripIcon(
        canvas: Canvas,
        group: LockNotifAppGroup,
        left: Float,
        top: Float,
        size: Float,
        useColored: Boolean,
        monoTint: Int,
        fallbackAccent: Int,
        density: Float,
        shadowColor: Int,
        alphaInt: Int
    ) {
        if (useColored) {
            val appBmp = group.appIcon
            val dst = RectF(left, top, left + size, top + size)
            val cornerR = size * 0.28f
            if (appBmp != null && !appBmp.isRecycled) {
                if (shadowColor != Color.TRANSPARENT) {
                    fillPaint.clearShadowLayer()
                    fillPaint.color = Color.argb((alphaInt * 0.28f).roundToInt(), 0, 0, 0)
                    canvas.drawRoundRect(
                        dst.left, dst.top + 1f * density,
                        dst.right, dst.bottom + 1f * density,
                        cornerR, cornerR, fillPaint
                    )
                }
                clipPath.rewind()
                clipPath.addRoundRect(dst, cornerR, cornerR, Path.Direction.CW)
                canvas.save()
                canvas.clipPath(clipPath)
                iconPaint.colorFilter = null
                iconPaint.alpha = alphaInt
                canvas.drawBitmap(appBmp, null, dst, iconPaint)
                canvas.restore()
                return
            }
            val tileColor = if (group.accentColor != 0 && group.accentColor != Color.WHITE && group.accentColor != Color.BLACK) {
                Color.argb(alphaInt, Color.red(group.accentColor), Color.green(group.accentColor), Color.blue(group.accentColor))
            } else {
                Color.argb(alphaInt, Color.red(fallbackAccent), Color.green(fallbackAccent), Color.blue(fallbackAccent))
            }
            fillPaint.clearShadowLayer()
            fillPaint.color = tileColor
            canvas.drawRoundRect(dst, cornerR, cornerR, fillPaint)
            val glyphSz = size * 0.62f
            val whiteTint = Color.argb(alphaInt, 255, 255, 255)
            drawMonochromeAppGlyph(
                canvas, group,
                dst.centerX() - glyphSz / 2f, dst.centerY() - glyphSz / 2f,
                glyphSz, whiteTint, density, Color.TRANSPARENT
            )
            return
        }
        drawMonochromeAppGlyph(canvas, group, left, top, size, monoTint, density, shadowColor)
    }

        private fun drawStockPreviewCards(
        canvas: Canvas,
        groups: List<LockNotifAppGroup>,
        config: LockscreenConfig,
        screenW: Float,
        topY: Float,
        maxBottomY: Float,
        density: Float,
        nowMillis: Long,
        palette: ResolvedPalette
    ): NotificationHitLayout {
        val sidePad = NotificationThemeSpec.CARD_SIDE_PADDING_DP * density
        val cardLeft = sidePad
        val cardRight = (screenW - sidePad).coerceAtLeast(cardLeft + 140f * density)
        val cardH = 68f * density
        val gap = 8f * density
        val radius = 20f * density
        val targets = mutableListOf<NotificationHitTarget>()
        val totalBounds = RectF()
        var cy = topY

        groups.take(2).forEach { group ->
            if (cy + cardH > maxBottomY) return@forEach
            val rect = RectF(cardLeft, cy, cardRight, cy + cardH)
            if (totalBounds.isEmpty) totalBounds.set(rect) else totalBounds.union(rect)

            fillPaint.clearShadowLayer()
            fillPaint.shader = null
            fillPaint.color = if (palette.isLightWallpaper) Color.argb(232, 246, 247, 250) else Color.argb(226, 28, 30, 36)
            canvas.drawRoundRect(rect, radius, radius, fillPaint)
            borderStrokePaint.shader = null
            borderStrokePaint.strokeWidth = 0.8f * density
            borderStrokePaint.color = if (palette.isLightWallpaper) Color.argb(30, 0, 0, 0) else Color.argb(36, 255, 255, 255)
            canvas.drawRoundRect(rect, radius, radius, borderStrokePaint)

            val iconSz = 36f * density
            val iconLeft = rect.left + 15f * density
            val iconTop = rect.centerY() - iconSz / 2f
            drawGroupCardIcon(canvas, group, iconLeft, iconTop, iconSz, config, palette, 1f, density, showCornerBadge = false)

            val textLeft = iconLeft + iconSz + 12f * density
            val timeStr = formatRelativeTime(nowMillis, group.latestPostTimeMs)
            metaPaint.textSize = 11f * density
            metaPaint.color = palette.mutedInk
            val tw = metaPaint.measureText(timeStr)
            canvas.drawText(timeStr, rect.right - 15f * density - tw, rect.top + 26f * density, metaPaint)

            titlePaint.textSize = 14.5f * density
            titlePaint.color = palette.primaryInk
            val tMaxW = (rect.right - 15f * density - tw - 8f * density - textLeft).coerceAtLeast(60f * density)
            val tEllip = TextUtils.ellipsize(group.primaryTitle.ifBlank { group.appName }, titlePaint, tMaxW, TextUtils.TruncateAt.END).toString()
            canvas.drawText(tEllip, textLeft, rect.top + 26f * density, titlePaint)

            bodyPaint.textSize = 13f * density
            bodyPaint.color = palette.secondaryInk
            val bMaxW = (rect.right - 15f * density - textLeft).coerceAtLeast(60f * density)
            val bEllip = TextUtils.ellipsize(group.primaryText.ifBlank { group.appName }, bodyPaint, bMaxW, TextUtils.TruncateAt.END).toString()
            canvas.drawText(bEllip, textLeft, rect.top + 47f * density, bodyPaint)

            targets.add(NotificationHitTarget(NotificationHitKind.GROUP_CARD, rect, groupId = group.groupId))
            cy += cardH + gap
        }
        return NotificationHitLayout(totalBounds = totalBounds, targets = targets)
    }

    private fun drawHiddenPreviewPill(
        canvas: Canvas,
        screenW: Float,
        centerX: Float,
        topY: Float,
        density: Float
    ): NotificationHitLayout {
        val pillW = min(screenW - 40f * density, 196f * density)
        val pillH = 38f * density
        val safeCx = centerX.coerceIn(pillW / 2f + 16f * density, (screenW - pillW / 2f - 16f * density).coerceAtLeast(pillW / 2f + 16f * density))
        val rect = RectF(safeCx - pillW / 2f, topY, safeCx + pillW / 2f, topY + pillH)
        fillPaint.clearShadowLayer()
        fillPaint.shader = null
        fillPaint.color = Color.argb(95, 20, 22, 28)
        canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, fillPaint)
        metaPaint.textSize = 12f * density
        metaPaint.color = Color.argb(220, 255, 255, 255)
        val label = "Notifications Hidden"
        val tw = metaPaint.measureText(label)
        val ty = rect.centerY() - (metaPaint.descent() + metaPaint.ascent()) / 2f
        canvas.drawText(label, rect.centerX() - tw / 2f, ty, metaPaint)
        return NotificationHitLayout(
            totalBounds = rect,
            targets = listOf(NotificationHitTarget(NotificationHitKind.ICONS_CONTAINER, rect))
        )
    }

private fun drawIconsOnly(
        canvas: Canvas,
        groups: List<LockNotifAppGroup>,
        config: LockscreenConfig,
        screenW: Float,
        centerX: Float,
        topY: Float,
        maxBottomY: Float,
        density: Float,
        nowMillis: Long,
        palette: ResolvedPalette,
        frostBitmap: Bitmap?,
        frostMatrix: Matrix?,
        isDozing: Boolean,
        peekGroupId: String?,
        peekProgress: Float,
        peekAlphaScale: Float = 1f,
        peekSwipeOffsetPx: Float = 0f,
        pressedTarget: NotificationHitTarget? = null,
        clockAvoidRect: RectF? = null,
        dateAvoidRect: RectF? = null
    ): NotificationHitLayout {
        val visible = groups.take(5)
        val overflowCount = (groups.size - visible.size).coerceAtLeast(0)
        val useBackdrop = config.notificationIconsBackdrop && !isDozing
        val useColored = config.notificationColoredIcons && !isDozing
        val iconSz = if (useColored) 21f * density else 19f * density
        val itemGap = if (useColored) 13f * density else 15f * density
        val rowH = if (useBackdrop) 40f * density else 30f * density
        val padH = if (useBackdrop) 16f * density else 10f * density

        metaPaint.textSize = 12f * density
        metaPaint.clearShadowLayer()
        val overflowStr = if (overflowCount > 0) "+$overflowCount" else null
        val overflowW = if (overflowStr != null) metaPaint.measureText(overflowStr) + 8f * density else 0f

        val iconsW = visible.size * iconSz + (visible.size - 1).coerceAtLeast(0) * itemGap
        val totalW = iconsW + overflowW
        val halfPill = (totalW / 2f) + padH
        val minCx = halfPill + 16f * density
        val maxCx = (screenW - halfPill - 16f * density).coerceAtLeast(minCx)
        val safeCx = centerX.coerceIn(minCx, maxCx)
        val rect = RectF(safeCx - halfPill, topY, safeCx + halfPill, topY + rowH)

        if (useBackdrop) {
            drawSurfaceRect(canvas, rect, rowH / 2f, palette, frostBitmap, frostMatrix, 1f, density)
        }

        var cursorX = safeCx - totalW / 2f
        val iconTop = rect.centerY() - iconSz / 2f
        val iconTint = if (useBackdrop) palette.primaryInk else palette.glyphInk
        val shadowCol = if (isDozing || useBackdrop) Color.TRANSPARENT else if (palette.isLightBackdrop) {
            Color.argb(85, 255, 255, 255)
        } else {
            Color.argb(140, 0, 0, 0)
        }

        val targets = mutableListOf<NotificationHitTarget>()
        val totalBounds = RectF(rect)

        visible.forEach { group ->
            val isPeeked = !isDozing && group.groupId == peekGroupId && peekProgress > 0.02f
            val isIconPressed = pressedTarget?.kind == NotificationHitKind.ICON_PEEK && pressedTarget.groupId == group.groupId
            val cx = cursorX + iconSz / 2f
            val cy = rect.centerY()

            if (isPeeked || isIconPressed) {
                val p = if (isPeeked) peekProgress.coerceIn(0f, 1f) else 0.7f
                fillPaint.clearShadowLayer()
                fillPaint.color = scaleAlpha(palette.badgeBg, p * 1.4f)
                canvas.drawCircle(cx, cy, (iconSz * 0.72f) * (0.85f + 0.15f * p), fillPaint)
            }

            val iconScale = if (isPeeked) 1f + 0.14f * peekProgress.coerceIn(0f, 1f) else if (isIconPressed) 0.90f else 1f
            canvas.save()
            if (iconScale != 1f) canvas.scale(iconScale, iconScale, cx, cy)
            drawNotificationStripIcon(
                canvas = canvas,
                group = group,
                left = cursorX,
                top = iconTop,
                size = iconSz,
                useColored = useColored,
                monoTint = iconTint,
                fallbackAccent = palette.accentColor,
                density = density,
                shadowColor = shadowCol,
                alphaInt = Color.alpha(iconTint)
            )
            canvas.restore()

            if (group.count > 1) {
                val badgeTxt = if (group.count > 9) "9+" else "${group.count}"
                badgeTextPaint.textSize = 8.5f * density
                badgeTextPaint.textAlign = Paint.Align.CENTER
                val badgeR = if (badgeTxt.length > 1) 7.5f * density else 6.4f * density
                val bx = cursorX + iconSz + 1.5f * density
                val by = iconTop + 2f * density

                fillPaint.clearShadowLayer()
                fillPaint.color = if (useBackdrop) palette.surfaceColor else Color.argb(160, 0, 0, 0)
                canvas.drawCircle(bx, by, badgeR + 1.2f * density, fillPaint)

                fillPaint.color = if (!isDozing && group.accentColor != 0 && group.accentColor != Color.WHITE) {
                    group.accentColor
                } else {
                    palette.accentColor
                }
                canvas.drawCircle(bx, by, badgeR, fillPaint)

                badgeTextPaint.color = Color.WHITE
                val bTy = by - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f
                canvas.drawText(badgeTxt, bx, bTy, badgeTextPaint)
            }

            if (!isDozing) {
                targets.add(
                    NotificationHitTarget(
                        kind = NotificationHitKind.ICON_PEEK,
                        bounds = RectF(cursorX - 6f * density, rect.top, cursorX + iconSz + 6f * density, rect.bottom),
                        groupId = group.groupId
                    )
                )
            }
            cursorX += iconSz + itemGap
        }

        if (overflowStr != null) {
            metaPaint.color = iconTint
            if (shadowCol != Color.TRANSPARENT) metaPaint.setShadowLayer(4f * density, 0f, 1.5f * density, shadowCol)
            val ty = rect.centerY() - (metaPaint.descent() + metaPaint.ascent()) / 2f
            canvas.drawText(overflowStr, cursorX - 4f * density, ty, metaPaint)
            metaPaint.clearShadowLayer()
        }

        val peekGroup = if (!isDozing && peekGroupId != null && peekProgress > 0.02f) {
            groups.firstOrNull { it.groupId == peekGroupId }
        } else null
        if (peekGroup != null) {
            val peekTargets = drawPeekCard(
                canvas, peekGroup, config, screenW, safeCx, rect, maxBottomY,
                density, nowMillis, palette, frostBitmap, frostMatrix, peekProgress,
                peekAlphaScale, peekSwipeOffsetPx, pressedTarget, clockAvoidRect, dateAvoidRect
            )
            targets.addAll(peekTargets)
            peekTargets.lastOrNull()?.let { totalBounds.union(it.bounds) }
        }

        targets.add(NotificationHitTarget(NotificationHitKind.ICONS_CONTAINER, RectF(rect)))
        return NotificationHitLayout(totalBounds = totalBounds, targets = targets)
    }

    data class AodMorphIconSlot(
        val group: LockNotifAppGroup,
        val targetCenterX: Float,
        val targetCenterY: Float
    )

    fun computeAodIconStripLayout(
        groups: List<LockNotifAppGroup>,
        centerX: Float,
        aodTopY: Float,
        density: Float
    ): List<AodMorphIconSlot> {
        if (groups.isEmpty()) return emptyList()
        val visible = groups.take(5)
        val overflowCount = (groups.size - visible.size).coerceAtLeast(0)
        val iconSz = 20f * density
        val itemGap = 16f * density
        val rowH = 30f * density
        metaPaint.textSize = 12f * density
        val overflowStr = if (overflowCount > 0) "+$overflowCount" else null
        val overflowW = if (overflowStr != null) metaPaint.measureText(overflowStr) + 8f * density else 0f
        val iconsW = visible.size * iconSz + (visible.size - 1).coerceAtLeast(0) * itemGap
        val totalW = iconsW + overflowW

        var cursorX = centerX - totalW / 2f
        val targetCenterY = aodTopY + rowH / 2f
        val out = ArrayList<AodMorphIconSlot>(visible.size)
        visible.forEach { g ->
            out.add(AodMorphIconSlot(g, cursorX + iconSz / 2f, targetCenterY))
            cursorX += iconSz + itemGap
        }
        return out
    }

    fun drawAodMorphIcons(
        canvas: Canvas,
        groups: List<LockNotifAppGroup>,
        centerX: Float,
        aodTopY: Float,
        density: Float,
        aodMorphProgress: Float,
        cardOriginRects: Map<String, RectF>
    ) {
        val p = aodMorphProgress.coerceIn(0f, 1f)
        if (groups.isEmpty() || p <= 0.01f) return
        val visible = groups.take(5)
        val overflowCount = (groups.size - visible.size).coerceAtLeast(0)
        val iconSz = 20f * density
        val itemGap = 16f * density
        val rowH = 30f * density
        metaPaint.textSize = 12f * density
        metaPaint.clearShadowLayer()
        val overflowStr = if (overflowCount > 0) "+$overflowCount" else null
        val overflowW = if (overflowStr != null) metaPaint.measureText(overflowStr) + 8f * density else 0f
        val iconsW = visible.size * iconSz + (visible.size - 1).coerceAtLeast(0) * itemGap
        val totalW = iconsW + overflowW

        var cursorX = centerX - totalW / 2f
        val targetCenterY = aodTopY + rowH / 2f
        val iconFade = M3NotifPhysicsMath.windowedProgress(p, 0.08f, 0.72f)
        val steadyAodAlpha = 1f - (0.22f * M3NotifPhysicsMath.windowedProgress(p, 0.72f, 1.0f))
        val alphaInt = (iconFade * steadyAodAlpha * 255f).roundToInt().coerceIn(0, 255)
        if (alphaInt <= 2) return
        val tint = Color.argb(alphaInt, 255, 255, 255)

        visible.forEach { group ->
            val targetCx = cursorX + iconSz / 2f
            val origin = cardOriginRects[group.groupId]
            val originCx = if (origin != null && !origin.isEmpty) origin.left + 36f * density else targetCx
            val originCy = if (origin != null && !origin.isEmpty) origin.centerY() else targetCenterY
            val curCx = originCx + (targetCx - originCx) * p
            val curCy = originCy + (targetCenterY - originCy) * p
            val curScale = 1.45f - 0.45f * p

            canvas.save()
            canvas.scale(curScale, curScale, curCx, curCy)
            drawMonochromeAppGlyph(canvas, group, curCx - iconSz / 2f, curCy - iconSz / 2f, iconSz, tint, density, Color.TRANSPARENT)
            canvas.restore()

            if (group.count > 1 && p > 0.35f) {
                val badgeAlpha = M3NotifPhysicsMath.windowedProgress(p, 0.35f, 0.85f)
                val badgeTxt = if (group.count > 9) "9+" else "${group.count}"
                badgeTextPaint.textSize = 8.5f * density
                badgeTextPaint.textAlign = Paint.Align.CENTER
                val badgeR = if (badgeTxt.length > 1) 7.5f * density else 6.4f * density
                val bx = curCx + iconSz * 0.5f + 1.5f * density
                val by = curCy - iconSz * 0.5f + 2f * density
                fillPaint.clearShadowLayer()
                fillPaint.xfermode = null
                fillPaint.color = Color.argb((160 * badgeAlpha).roundToInt(), 0, 0, 0)
                canvas.drawCircle(bx, by, badgeR + 1.2f * density, fillPaint)
                fillPaint.color = Color.argb((220 * badgeAlpha).roundToInt(), 168, 208, 255)
                canvas.drawCircle(bx, by, badgeR, fillPaint)
                badgeTextPaint.color = Color.argb((255 * badgeAlpha).roundToInt(), 16, 18, 24)
                val bTy = by - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f
                canvas.drawText(badgeTxt, bx, bTy, badgeTextPaint)
            }
            cursorX += iconSz + itemGap
        }

        if (overflowStr != null && p > 0.35f) {
            val ovAlpha = (M3NotifPhysicsMath.windowedProgress(p, 0.35f, 0.85f) * 205).roundToInt().coerceIn(0, 255)
            metaPaint.color = Color.argb(ovAlpha, 255, 255, 255)
            val ty = targetCenterY - (metaPaint.descent() + metaPaint.ascent()) / 2f
            canvas.drawText(overflowStr, cursorX - 4f * density, ty, metaPaint)
        }
    }

    private fun drawPeekCard(
        canvas: Canvas,
        group: LockNotifAppGroup,
        config: LockscreenConfig,
        screenW: Float,
        centerX: Float,
        anchorRowRect: RectF,
        maxBottomY: Float,
        density: Float,
        nowMillis: Long,
        palette: ResolvedPalette,
        frostBitmap: Bitmap?,
        frostMatrix: Matrix?,
        peekProgress: Float,
        peekAlphaScale: Float,
        peekSwipeOffsetPx: Float,
        pressedTarget: NotificationHitTarget?,
        clockAvoidRect: RectF? = null,
        dateAvoidRect: RectF? = null
    ): List<NotificationHitTarget> {
        val spatialP = peekProgress.coerceIn(0f, 1.06f)
        val effectsP = peekAlphaScale.coerceIn(0f, 1f)
        val cardW = min(screenW - 32f * density, 344f * density)
        val minPeekCx = (cardW / 2f) + 16f * density
        val maxPeekCx = (screenW - (cardW / 2f) - 16f * density).coerceAtLeast(minPeekCx)
        val safePeekCx = centerX.coerceIn(minPeekCx, maxPeekCx)
        val lead = group.items.firstOrNull()
        val hasProg = lead?.hasProgress == true
        val cardH = measurePeekCardHeightPx(group, cardW, config, density)
        val gap = 10f * density
        val minTop = LockscreenLayoutSpec.COMPACT_DATE_TOP_DP * density
        val obsPad = 6f * density

        val belowTop = anchorRowRect.bottom + gap
        val aboveTop = anchorRowRect.top - gap - cardH
        val belowRect = RectF(safePeekCx - cardW / 2f, belowTop, safePeekCx + cardW / 2f, belowTop + cardH)
        val aboveRect = RectF(safePeekCx - cardW / 2f, aboveTop, safePeekCx + cardW / 2f, aboveTop + cardH)

        fun hitsObstacle(r: RectF): Boolean {
            if (clockAvoidRect != null && !clockAvoidRect.isEmpty) {
                if (r.bottom + obsPad > clockAvoidRect.top && r.top - obsPad < clockAvoidRect.bottom) return true
            }
            if (dateAvoidRect != null && !dateAvoidRect.isEmpty) {
                if (r.bottom + obsPad > dateAvoidRect.top && r.top - obsPad < dateAvoidRect.bottom) return true
            }
            return false
        }

        val belowFits = (belowTop + cardH) <= maxBottomY + 0.5f
        val aboveFits = aboveTop >= minTop - 0.5f
        val belowClear = belowFits && !hitsObstacle(belowRect)
        val aboveClear = aboveFits && !hitsObstacle(aboveRect)

        val clockBottomEdge = clockAvoidRect?.takeIf { !it.isEmpty }?.bottom ?: minTop
        val dateBottomEdge = dateAvoidRect?.takeIf { !it.isEmpty }?.bottom ?: minTop
        val headerObstacleBottom = max(clockBottomEdge, dateBottomEdge)
        val clockAboveAnchor = anchorRowRect.top >= headerObstacleBottom - obsPad
        val availBelow = (maxBottomY - belowTop).coerceAtLeast(0f)
        val availAbove = (anchorRowRect.top - gap - headerObstacleBottom - obsPad).coerceAtLeast(0f)
        val placeBelow = when {
            belowClear -> true
            aboveClear -> false
            belowFits -> true
            clockAboveAnchor && availBelow >= availAbove -> true
            aboveFits && availAbove >= cardH -> false
            else -> availBelow >= availAbove
        }
        val cardTop = if (placeBelow) {
            belowTop.coerceAtMost((maxBottomY - cardH).coerceAtLeast(belowTop))
        } else {
            aboveTop.coerceAtLeast(minTop)
        }
        val slideOffset = (1f - spatialP) * (if (placeBelow) -10f * density else 10f * density)
        val peekRect = RectF(safePeekCx - cardW / 2f, cardTop + slideOffset, safePeekCx + cardW / 2f, cardTop + slideOffset + cardH)
        val cardRadius = NotificationThemeSpec.CARD_CORNER_RADIUS_DP * density
        val effSwipeDx = if (group.isClearable) peekSwipeOffsetPx else M3NotifPhysicsMath.rubberBand(peekSwipeOffsetPx, 52f * density)
        val swipeFrac = if (group.isClearable && effSwipeDx != 0f) (abs(effSwipeDx) / (cardW * 0.72f)).coerceIn(0f, 1f) else 0f
        val swipeAlpha = ((1f - swipeFrac * 0.88f) * effectsP).coerceIn(0f, 1f)
        val contentAlpha = (swipeAlpha * M3NotifPhysicsMath.windowedProgress(effectsP, 0.10f, 0.88f)).coerceIn(0f, 1f)

        val isPressed = pressedTarget?.kind == NotificationHitKind.PEEK_CARD && pressedTarget.groupId == group.groupId
        val peekScale = (0.92f + 0.08f * spatialP) * (1f - 0.02f * swipeFrac) * (if (isPressed) 0.975f else 1f)
        val scalePivotY = if (placeBelow) peekRect.top else peekRect.bottom
        val targets = mutableListOf<NotificationHitTarget>()

        canvas.save()
        if (effSwipeDx != 0f) canvas.translate(effSwipeDx, 0f)
        if (peekScale != 1f) canvas.scale(peekScale, peekScale, peekRect.centerX(), scalePivotY)

        val parentStyle = NotificationStyle.fromId(config.notificationStyle)
        val isSteppedPeek = parentStyle == NotificationStyle.FLUID_STEPPED
        val chronoStr = if (lead != null) formatChronometerText(lead, nowMillis) else null
        val timeStr = chronoStr ?: formatRelativeTime(nowMillis, group.latestPostTimeMs)
        metaPaint.textSize = 11.5f * density
        val timeW = metaPaint.measureText(timeStr)

        var bodyTopOffset = 36f * density
        val padH = 16f * density
        val iconSz = 38f * density
        val iconLeft = peekRect.left + padH
        val textLeft = iconLeft + iconSz + 13f * density

        val pic = if (!group.isRedacted && !hasProg) {
            (group.pictureBitmap ?: lead?.pictureBitmap)?.takeIf { !it.isRecycled }
        } else null
        val thumbSz = 42f * density
        val thumbReserve = if (pic != null) (thumbSz + 10f * density) else 0f

        val headline = if (group.isRedacted) group.appName else group.primaryTitle.ifBlank { group.appName }
        val subline = if (group.isRedacted) "New notification" else (lead?.text?.ifBlank { lead.title } ?: group.primaryText.ifBlank { group.appName })

        if (isSteppedPeek) {
            val tabH = 30f * density
            val tabAppLabel = cleanDisplayText(group.appName).ifBlank { group.appName }
            metaPaint.textSize = 11.2f * density
            val tabTextW = metaPaint.measureText(tabAppLabel)
            val tabW = (10f * density + 18f * density + 6f * density + tabTextW + 8f * density + timeW + 14f * density)
                .coerceIn(132f * density, cardW * 0.68f)
            val peekSteppedPath = Path()
            buildConnectedLiquidSteppedPath(
                outPath = peekSteppedPath,
                cardLeft = peekRect.left,
                cardTop = peekRect.top,
                cardRight = peekRect.right,
                cardBottom = peekRect.bottom,
                tabW = tabW,
                tabH = tabH,
                neckGap = -2f * density,
                leftPinch = 3.2f * density,
                rightPinch = 3.2f * density,
                bodyCornerR = 24f * density,
                filletR = 3.0f * density
            )
            drawFluidPathSurface(canvas, peekSteppedPath, peekRect, palette, frostBitmap, frostMatrix, swipeAlpha, density, dxShift = effSwipeDx, isPressed = isPressed)

            val tabIconSz = 18f * density
            drawGroupCardIcon(canvas, group, peekRect.left + 8f * density, peekRect.top + (tabH - tabIconSz) / 2f, tabIconSz, config, palette, contentAlpha, density, showCornerBadge = false)
            val tabTextLeft = peekRect.left + 8f * density + tabIconSz + 6f * density
            val tabTy = peekRect.top + tabH / 2f - (metaPaint.descent() + metaPaint.ascent()) / 2f
            metaPaint.color = scaleAlpha(if (chronoStr != null) palette.accentColor else palette.mutedInk, contentAlpha)
            canvas.drawText(timeStr, peekRect.left + tabW - 12f * density - timeW, tabTy, metaPaint)
            metaPaint.color = scaleAlpha(palette.primaryInk, contentAlpha)
            canvas.drawText(
                TextUtils.ellipsize(tabAppLabel, metaPaint, (peekRect.left + tabW - 12f * density - timeW - 6f * density - tabTextLeft).coerceAtLeast(36f * density), TextUtils.TruncateAt.END).toString(),
                tabTextLeft, tabTy, metaPaint
            )

            val bodyStart = peekRect.top + tabH + 8f * density
            drawGroupCardIcon(canvas, group, iconLeft, bodyStart, iconSz, config, palette, contentAlpha, density)
            if (pic != null) {
                val thumbRect = RectF(peekRect.right - padH - thumbSz, bodyStart, peekRect.right - padH, bodyStart + thumbSz)
                drawCenterCroppedPicture(canvas, pic, thumbRect, 11f * density, (contentAlpha * 255).roundToInt().coerceIn(0, 255))
            }
            titlePaint.textSize = 14.8f * density
            titlePaint.color = scaleAlpha(palette.primaryInk, contentAlpha)
            val titleY = bodyStart + 14f * density
            canvas.drawText(
                TextUtils.ellipsize(headline, titlePaint, (peekRect.right - padH - thumbReserve - textLeft).coerceAtLeast(60f * density), TextUtils.TruncateAt.END).toString(),
                textLeft, titleY, titlePaint
            )
            bodyTopOffset = (tabH + 28f * density)
        } else {
            if (parentStyle == NotificationStyle.CAPSULE_PILLS) {
                val fluidPath = Path().apply { addRoundRect(peekRect, 26f * density, 26f * density, Path.Direction.CW) }
                drawFluidPathSurface(canvas, fluidPath, peekRect, palette, frostBitmap, frostMatrix, swipeAlpha, density, dxShift = effSwipeDx, isPressed = isPressed)
            } else {
                drawSurfaceRect(canvas, peekRect, cardRadius, palette, frostBitmap, frostMatrix, swipeAlpha, density, dxShift = effSwipeDx, isPressed = isPressed)
            }

            val iconTop = peekRect.top + 14f * density
            drawGroupCardIcon(canvas, group, iconLeft, iconTop, iconSz, config, palette, contentAlpha, density)

            metaPaint.color = scaleAlpha(if (chronoStr != null) palette.accentColor else palette.mutedInk, contentAlpha)
            val topY = peekRect.top + 28f * density
            canvas.drawText(timeStr, peekRect.right - padH - timeW, topY, metaPaint)

            if (pic != null) {
                val thumbRect = RectF(peekRect.right - padH - thumbSz, topY + 6f * density, peekRect.right - padH, topY + 6f * density + thumbSz)
                drawCenterCroppedPicture(canvas, pic, thumbRect, 11f * density, (contentAlpha * 255).roundToInt().coerceIn(0, 255))
            }

            titlePaint.textSize = 14.8f * density
            titlePaint.color = scaleAlpha(palette.primaryInk, contentAlpha)
            val titleEllip = TextUtils.ellipsize(
                headline, titlePaint, (peekRect.right - padH - timeW - 8f * density - textLeft).coerceAtLeast(60f * density), TextUtils.TruncateAt.END
            ).toString()
            canvas.drawText(titleEllip, textLeft, topY, titlePaint)
        }

        bodyPaint.textSize = 13.2f * density
        bodyPaint.color = scaleAlpha(palette.secondaryInk, contentAlpha)
        val bodyMaxW = (peekRect.right - padH - thumbReserve - textLeft).toInt().coerceAtLeast((80f * density).toInt())
        val bodyLayout = buildBodyLayout(subline, bodyMaxW, maxLines = 2)
        val bodyTop = peekRect.top + bodyTopOffset
        canvas.save()
        canvas.translate(textLeft, bodyTop)
        bodyLayout.draw(canvas)
        canvas.restore()

        var nextY = bodyTop + bodyLayout.height + 8f * density
        if (hasProg && lead != null) {
            drawProgressBar(canvas, lead, group, textLeft, nextY, peekRect.right - padH, density, nowMillis, palette, contentAlpha)
            nextY += 14f * density
        }

        if (config.notificationShowActions && lead != null && !lead.isRedacted && lead.actions.isNotEmpty() && effectsP > 0.25f) {
            val actTargets = drawActionPills(
                canvas = canvas,
                actions = lead.actions,
                groupId = group.groupId,
                messageIdx = 0,
                startX = textLeft,
                maxRightX = peekRect.right - padH,
                topY = nextY,
                density = density,
                palette = palette,
                alphaScale = contentAlpha,
                pressedTarget = pressedTarget,
                drawSmartChoices = true
            )
            if (effSwipeDx == 0f) targets.addAll(actTargets)
        }

        canvas.restore()
        targets.add(NotificationHitTarget(NotificationHitKind.PEEK_CARD, peekRect, groupId = group.groupId))
        return targets
    }

    private fun drawCompactPill(
        canvas: Canvas,
        groups: List<LockNotifAppGroup>,
        config: LockscreenConfig,
        screenW: Float,
        centerX: Float,
        topY: Float,
        maxBottomY: Float,
        density: Float,
        nowMillis: Long,
        palette: ResolvedPalette,
        frostBitmap: Bitmap?,
        frostMatrix: Matrix?,
        peekGroupId: String?,
        peekProgress: Float,
        peekAlphaScale: Float,
        peekSwipeOffsetPx: Float,
        swipingGroupId: String?,
        swipeOffsetPx: Float,
        pressedTarget: NotificationHitTarget?,
        pressScale: Float,
        clockAvoidRect: RectF? = null,
        dateAvoidRect: RectF? = null
    ): NotificationHitLayout {
        val lead = groups.first()
        val activeDisplay = peekGroupId?.let { id -> groups.firstOrNull { it.groupId == id } } ?: lead
        val otherGroups = groups.filter { it.groupId != activeDisplay.groupId }
        val shownExtras = otherGroups.take(2)
        val overflowExtras = (otherGroups.size - shownExtras.size).coerceAtLeast(0)

        val leadMsg = activeDisplay.items.firstOrNull()
        val chronoStr = if (leadMsg != null) formatChronometerText(leadMsg, nowMillis) else null
        val pctStr = if (leadMsg?.hasProgress == true && !leadMsg.progressIndeterminate && leadMsg.progressMax > 0) {
            "${((leadMsg.progress * 100f) / leadMsg.progressMax).roundToInt().coerceIn(0, 100)}%"
        } else null

        val primaryText = if (activeDisplay.isRedacted) {
            activeDisplay.appName
        } else {
            activeDisplay.primaryTitle.ifBlank { activeDisplay.appName }
        }
        val snippetRaw = when {
            activeDisplay.isRedacted -> if (activeDisplay.count > 1) "${activeDisplay.count} new" else "Hidden"
            !activeDisplay.primaryText.isNullOrBlank() &&
                !activeDisplay.primaryText.equals(primaryText, ignoreCase = true) &&
                !activeDisplay.primaryText.equals(activeDisplay.appName, ignoreCase = true) -> activeDisplay.primaryText
            else -> null
        }

        val maxPillW = min(screenW - 40f * density, 352f * density).coerceAtLeast(190f * density)
        val pillH = 42f * density
        val padStart = 10f * density
        val padEnd = 13f * density
        val useColored = config.notificationColoredIcons
        val iconWellSz = 26f * density
        val iconSz = if (useColored) 23f * density else 15.5f * density
        val iconGap = 9f * density

        val liveStatusText = chronoStr ?: pctStr
        val countBadgeStr = if (liveStatusText == null && activeDisplay.count > 1) "${activeDisplay.count}" else null

        badgeTextPaint.textSize = 11f * density
        badgeTextPaint.textAlign = Paint.Align.CENTER
        val statusBadgeW = when {
            liveStatusText != null -> (badgeTextPaint.measureText(liveStatusText) + 14f * density).coerceAtLeast(36f * density)
            countBadgeStr != null -> (badgeTextPaint.measureText(countBadgeStr) + 12f * density).coerceAtLeast(22f * density)
            else -> 0f
        }
        val statusBadgeGap = if (statusBadgeW > 0f) 7f * density else 0f

        val miniSz = 17f * density
        val miniGap = 5f * density
        metaPaint.textSize = 11f * density
        val overflowTxt = if (overflowExtras > 0) "+$overflowExtras" else null
        val overflowW = if (overflowTxt != null) metaPaint.measureText(overflowTxt) + 5f * density else 0f
        val extrasW = if (shownExtras.isNotEmpty()) {
            (shownExtras.size * miniSz) + ((shownExtras.size - 1) * miniGap) + overflowW + 8f * density
        } else 0f

        val isPeekOpen = peekGroupId != null && peekProgress > 0.05f
        val showChevron = activeDisplay.canExpand ||
            (config.notificationShowActions && leadMsg != null && !leadMsg.isRedacted && leadMsg.actions.isNotEmpty()) ||
            groups.size > 1
        val chevReserve = if (showChevron) 14f * density else 0f
        val rightClusterW = extrasW + chevReserve
        val dividerGap = if (rightClusterW > 0f && extrasW > 0f) 9f * density else 0f

        titlePaint.textSize = 13.5f * density
        bodyPaint.textSize = 12.6f * density
        val availTextW = (maxPillW - padStart - iconWellSz - iconGap - statusBadgeGap - statusBadgeW - dividerGap - rightClusterW - padEnd)
            .coerceAtLeast(64f * density)

        val rawTitleW = titlePaint.measureText(primaryText)
        var titleEllip = TextUtils.ellipsize(primaryText, titlePaint, availTextW, TextUtils.TruncateAt.END).toString()
        var snippetEllip: String? = null
        var snippetW = 0f

        if (snippetRaw != null && shownExtras.isEmpty() && liveStatusText == null && rawTitleW < availTextW * 0.62f) {
            val sep = " · "
            val remForSnippet = availTextW - rawTitleW
            if (remForSnippet > 42f * density) {
                snippetEllip = TextUtils.ellipsize("$sep$snippetRaw", bodyPaint, remForSnippet, TextUtils.TruncateAt.END).toString()
                snippetW = bodyPaint.measureText(snippetEllip)
            }
        }
        if (snippetEllip == null) {
            titleEllip = TextUtils.ellipsize(primaryText, titlePaint, availTextW, TextUtils.TruncateAt.END).toString()
        }
        val titleW = titlePaint.measureText(titleEllip)

        val pillW = (padStart + iconWellSz + iconGap + titleW + snippetW + statusBadgeGap + statusBadgeW + dividerGap + rightClusterW + padEnd)
            .coerceAtMost(maxPillW)
        val minPillCx = (pillW / 2f) + 16f * density
        val maxPillCx = (screenW - (pillW / 2f) - 16f * density).coerceAtLeast(minPillCx)
        val safePillCx = centerX.coerceIn(minPillCx, maxPillCx)
        val rect = RectF(safePillCx - pillW / 2f, topY, safePillCx + pillW / 2f, topY + pillH)

        val isSwipingPill = swipingGroupId == lead.groupId && peekGroupId == null
        val effDx = if (isSwipingPill) {
            if (lead.isClearable) swipeOffsetPx else M3NotifPhysicsMath.rubberBand(swipeOffsetPx, 48f * density)
        } else 0f
        val swipeFrac = if (isSwipingPill && lead.isClearable) (abs(effDx) / (pillW * 0.85f)).coerceIn(0f, 1f) else 0f
        val pillAlpha = (1f - swipeFrac * 0.88f).coerceIn(0f, 1f)

        val isPressed = pressedTarget?.kind == NotificationHitKind.ICON_PEEK && pressedTarget.groupId == activeDisplay.groupId
        canvas.save()
        if (effDx != 0f) canvas.translate(effDx, 0f)
        if (isPressed && pressScale != 1f) canvas.scale(pressScale, pressScale, rect.centerX(), rect.centerY())

        drawSurfaceRect(canvas, rect, pillH / 2f, palette, frostBitmap, frostMatrix, pillAlpha, density, dxShift = effDx, isPressed = isPressed)

        val wellCx = rect.left + padStart + iconWellSz / 2f
        val wellCy = rect.centerY()
        if (useColored) {
            drawGroupCardIcon(
                canvas, activeDisplay,
                wellCx - iconSz / 2f, wellCy - iconSz / 2f,
                iconSz, config, palette, pillAlpha, density, showCornerBadge = false
            )
        } else {
            fillPaint.clearShadowLayer()
            fillPaint.color = scaleAlpha(palette.badgeBg, pillAlpha)
            canvas.drawCircle(wellCx, wellCy, iconWellSz / 2f, fillPaint)
            drawMonochromeAppGlyph(
                canvas, activeDisplay,
                wellCx - iconSz / 2f, wellCy - iconSz / 2f,
                iconSz, scaleAlpha(palette.primaryInk, pillAlpha), density, Color.TRANSPARENT
            )
        }

        var cursorX = rect.left + padStart + iconWellSz + iconGap
        titlePaint.color = scaleAlpha(palette.primaryInk, pillAlpha)
        val titleY = wellCy - (titlePaint.descent() + titlePaint.ascent()) / 2f
        canvas.drawText(titleEllip, cursorX, titleY, titlePaint)
        cursorX += titleW

        if (snippetEllip != null) {
            bodyPaint.color = scaleAlpha(palette.secondaryInk, pillAlpha)
            val subY = wellCy - (bodyPaint.descent() + bodyPaint.ascent()) / 2f
            canvas.drawText(snippetEllip, cursorX, subY, bodyPaint)
            cursorX += snippetW
        }

        val badgeLabel = liveStatusText ?: countBadgeStr
        if (badgeLabel != null && statusBadgeW > 0f) {
            cursorX += statusBadgeGap
            val bH = 20f * density
            val bRect = RectF(cursorX, wellCy - bH / 2f, cursorX + statusBadgeW, wellCy + bH / 2f)
            fillPaint.clearShadowLayer()
            fillPaint.color = if (liveStatusText != null) {
                scaleAlpha(Color.argb(42, Color.red(palette.accentColor), Color.green(palette.accentColor), Color.blue(palette.accentColor)), pillAlpha)
            } else {
                scaleAlpha(palette.badgeBg, pillAlpha)
            }
            canvas.drawRoundRect(bRect, bH / 2f, bH / 2f, fillPaint)
            badgeTextPaint.color = if (liveStatusText != null) scaleAlpha(palette.accentColor, pillAlpha) else scaleAlpha(palette.primaryInk, pillAlpha)
            val bTy = bRect.centerY() - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f
            canvas.drawText(badgeLabel, bRect.centerX(), bTy, badgeTextPaint)
        }

        val targets = mutableListOf<NotificationHitTarget>()
        val totalBounds = RectF(rect)

        var rightCursor = rect.right - padEnd
        if (showChevron) {
            val chevCx = rightCursor - 4f * density
            val hw = 3.2f * density
            val hh = 1.7f * density
            glyphStrokePaint.clearShadowLayer()
            glyphStrokePaint.color = scaleAlpha(palette.mutedInk, pillAlpha)
            glyphStrokePaint.strokeWidth = 1.55f * density
            clipPath.rewind()
            if (isPeekOpen) {
                clipPath.moveTo(chevCx - hw, wellCy + hh)
                clipPath.lineTo(chevCx, wellCy - hh)
                clipPath.lineTo(chevCx + hw, wellCy + hh)
            } else {
                clipPath.moveTo(chevCx - hw, wellCy - hh)
                clipPath.lineTo(chevCx, wellCy + hh)
                clipPath.lineTo(chevCx + hw, wellCy - hh)
            }
            canvas.drawPath(clipPath, glyphStrokePaint)
            rightCursor -= chevReserve
        }

        if (shownExtras.isNotEmpty()) {
            if (overflowTxt != null) {
                rightCursor -= overflowW
                metaPaint.color = scaleAlpha(palette.mutedInk, pillAlpha)
                val ovY = wellCy - (metaPaint.descent() + metaPaint.ascent()) / 2f
                canvas.drawText(overflowTxt, rightCursor + 5f * density, ovY, metaPaint)
            }

            for (i in shownExtras.indices.reversed()) {
                val g = shownExtras[i]
                rightCursor -= miniSz
                val mx = rightCursor
                val my = wellCy - miniSz / 2f
                drawNotificationStripIcon(
                    canvas = canvas,
                    group = g,
                    left = mx,
                    top = my,
                    size = miniSz,
                    useColored = useColored,
                    monoTint = scaleAlpha(palette.secondaryInk, pillAlpha),
                    fallbackAccent = palette.accentColor,
                    density = density,
                    shadowColor = Color.TRANSPARENT,
                    alphaInt = (255 * pillAlpha).roundToInt().coerceIn(0, 255)
                )
                targets.add(
                    NotificationHitTarget(
                        kind = NotificationHitKind.ICON_PEEK,
                        bounds = RectF(mx - 3f * density, rect.top, mx + miniSz + 3f * density, rect.bottom),
                        groupId = g.groupId
                    )
                )
                if (i > 0) rightCursor -= miniGap
            }

            val sepX = rightCursor - 6f * density
            dividerPaint.color = scaleAlpha(palette.dividerColor, pillAlpha)
            canvas.drawRect(sepX, wellCy - 8f * density, sepX + 1f * density, wellCy + 8f * density, dividerPaint)
        }
        canvas.restore()

        val peekGroup = if (peekGroupId != null && peekProgress > 0.02f) {
            groups.firstOrNull { it.groupId == peekGroupId } ?: activeDisplay
        } else null
        if (peekGroup != null) {
            val peekTargets = drawPeekCard(
                canvas, peekGroup, config, screenW, centerX, rect, maxBottomY,
                density, nowMillis, palette, frostBitmap, frostMatrix, peekProgress,
                peekAlphaScale, peekSwipeOffsetPx, pressedTarget, clockAvoidRect, dateAvoidRect
            )
            targets.addAll(peekTargets)
            peekTargets.lastOrNull()?.let { totalBounds.union(it.bounds) }
        }

        targets.add(NotificationHitTarget(NotificationHitKind.ICON_PEEK, RectF(rect), groupId = activeDisplay.groupId))
        return NotificationHitLayout(totalBounds = totalBounds, targets = targets)
    }

    /**
     * GROUPED_CARDS Pill Mode:
     * Inherits Grouped Cards surface, avatar + corner app badge, app/title + body preview,
     * stacked extra app icons, and expand pill with count badge.
     */
    private fun drawGroupedCardsPillMode(
        canvas: Canvas,
        groups: List<LockNotifAppGroup>,
        config: LockscreenConfig,
        screenW: Float,
        centerX: Float,
        topY: Float,
        maxBottomY: Float,
        density: Float,
        nowMillis: Long,
        palette: ResolvedPalette,
        frostBitmap: Bitmap?,
        frostMatrix: Matrix?,
        peekGroupId: String?,
        peekProgress: Float,
        peekAlphaScale: Float,
        peekSwipeOffsetPx: Float,
        swipingGroupId: String?,
        swipeOffsetPx: Float,
        pressedTarget: NotificationHitTarget?,
        pressScale: Float,
        clockAvoidRect: RectF?,
        dateAvoidRect: RectF?
    ): NotificationHitLayout {
        val activeDisplay = peekGroupId?.let { id -> groups.firstOrNull { it.groupId == id } } ?: groups.first()
        val otherGroups = groups.filter { it.groupId != activeDisplay.groupId }
        val leadMsg = activeDisplay.items.firstOrNull()
        val pillH = 46f * density
        val maxPillW = min(screenW - 32f * density, 344f * density).coerceAtLeast(210f * density)
        val safeCx = centerX.coerceIn(maxPillW / 2f + 16f * density, (screenW - maxPillW / 2f - 16f * density).coerceAtLeast(maxPillW / 2f + 16f * density))
        val rect = RectF(safeCx - maxPillW / 2f, topY, safeCx + maxPillW / 2f, topY + pillH)

        val isSwiping = swipingGroupId == activeDisplay.groupId && peekGroupId == null
        val effDx = if (isSwiping) {
            if (activeDisplay.isClearable) swipeOffsetPx else M3NotifPhysicsMath.rubberBand(swipeOffsetPx, 48f * density)
        } else 0f
        val swipeFrac = if (isSwiping && activeDisplay.isClearable) (abs(effDx) / (maxPillW * 0.85f)).coerceIn(0f, 1f) else 0f
        val pillAlpha = (1f - swipeFrac * 0.88f).coerceIn(0f, 1f)
        val isPressed = pressedTarget?.kind == NotificationHitKind.ICON_PEEK && pressedTarget.groupId == activeDisplay.groupId

        canvas.save()
        if (effDx != 0f) canvas.translate(effDx, 0f)
        if (isPressed && pressScale != 1f) canvas.scale(pressScale, pressScale, rect.centerX(), rect.centerY())

        drawSurfaceRect(canvas, rect, 20f * density, palette, frostBitmap, frostMatrix, pillAlpha, density, dxShift = effDx, isPressed = isPressed)

        val padH = 11f * density
        val iconSz = 28f * density
        drawGroupCardIcon(
            canvas, activeDisplay,
            rect.left + padH, rect.centerY() - iconSz / 2f,
            iconSz, config, palette, pillAlpha, density, showCornerBadge = true
        )

        val textLeft = rect.left + padH + iconSz + 10f * density
        val isPeekOpen = peekGroupId != null && peekProgress > 0.02f
        val totalNotifs = groups.sumOf { it.count }
        val badgeCount = if (otherGroups.isNotEmpty()) totalNotifs else activeDisplay.count
        val badgeReserve = if (badgeCount > 1) 42f * density else 26f * density
        val rightEdge = rect.right - 10f * density
        val shownExtras = otherGroups.take(2)
        val miniSz = 18f * density
        val miniGap = 5f * density
        val extrasW = if (shownExtras.isNotEmpty()) {
            (shownExtras.size * miniSz) + ((shownExtras.size - 1) * miniGap) + 8f * density
        } else 0f

        drawExpandPill(
            canvas = canvas,
            count = badgeCount,
            isExpanded = isPeekOpen,
            rightX = rightEdge,
            centerY = rect.centerY(),
            density = density,
            palette = palette,
            alphaScale = pillAlpha
        )

        val targets = mutableListOf<NotificationHitTarget>()
        var extraCursor = rightEdge - badgeReserve - 6f * density
        for (i in shownExtras.indices.reversed()) {
            val g = shownExtras[i]
            extraCursor -= miniSz
            drawGroupCardIcon(
                canvas, g, extraCursor, rect.centerY() - miniSz / 2f,
                miniSz, config, palette, pillAlpha, density, showCornerBadge = false
            )
            targets.add(
                NotificationHitTarget(
                    kind = NotificationHitKind.ICON_PEEK,
                    bounds = RectF(extraCursor - 3f * density, rect.top, extraCursor + miniSz + 3f * density, rect.bottom),
                    groupId = g.groupId
                )
            )
            if (i > 0) extraCursor -= miniGap
        }

        val headline = if (activeDisplay.isRedacted) activeDisplay.appName else activeDisplay.primaryTitle.ifBlank { activeDisplay.appName }
        val snippet = if (activeDisplay.isRedacted) "Hidden" else activeDisplay.primaryText
        titlePaint.textSize = 13.5f * density
        titlePaint.color = scaleAlpha(palette.primaryInk, pillAlpha)
        bodyPaint.textSize = 12.2f * density
        bodyPaint.color = scaleAlpha(palette.secondaryInk, pillAlpha)

        val availTextW = (rightEdge - badgeReserve - extrasW - 8f * density - textLeft).coerceAtLeast(60f * density)
        val combined = if (snippet.isNotBlank() && !snippet.equals(headline, ignoreCase = true)) "$headline: $snippet" else headline
        val ellipTitle = TextUtils.ellipsize(headline, titlePaint, availTextW * 0.52f, TextUtils.TruncateAt.END).toString()
        val tW = titlePaint.measureText(ellipTitle)
        val textY = rect.centerY() - (titlePaint.descent() + titlePaint.ascent()) / 2f
        canvas.drawText(ellipTitle, textLeft, textY, titlePaint)
        if (combined.length > headline.length && availTextW - tW > 36f * density) {
            val ellipBody = TextUtils.ellipsize(" · $snippet", bodyPaint, availTextW - tW, TextUtils.TruncateAt.END).toString()
            canvas.drawText(ellipBody, textLeft + tW, textY, bodyPaint)
        }
        canvas.restore()

        val totalBounds = RectF(rect)
        val peekGroup = if (peekGroupId != null && peekProgress > 0.02f) {
            groups.firstOrNull { it.groupId == peekGroupId } ?: activeDisplay
        } else null
        if (peekGroup != null) {
            val peekTargets = drawPeekCard(
                canvas, peekGroup, config, screenW, centerX, rect, maxBottomY,
                density, nowMillis, palette, frostBitmap, frostMatrix, peekProgress,
                peekAlphaScale, peekSwipeOffsetPx, pressedTarget, clockAvoidRect, dateAvoidRect
            )
            targets.addAll(peekTargets)
            peekTargets.lastOrNull()?.let { totalBounds.union(it.bounds) }
        }
        targets.add(NotificationHitTarget(NotificationHitKind.ICON_PEEK, RectF(rect), groupId = activeDisplay.groupId))
        return NotificationHitLayout(totalBounds = totalBounds, targets = targets)
    }

    /**
     * CAPSULE_PILLS (Fluid Pills) Pill Mode:
     * Inherits Fluid Pills luminous surface, avatar cluster / monogram, timestamp,
     * detached airy glass quick-action bubble, and stacked app counter.
     */
    private fun drawFluidPillsPillMode(
        canvas: Canvas,
        groups: List<LockNotifAppGroup>,
        config: LockscreenConfig,
        screenW: Float,
        centerX: Float,
        topY: Float,
        maxBottomY: Float,
        density: Float,
        nowMillis: Long,
        palette: ResolvedPalette,
        frostBitmap: Bitmap?,
        frostMatrix: Matrix?,
        peekGroupId: String?,
        peekProgress: Float,
        peekAlphaScale: Float,
        peekSwipeOffsetPx: Float,
        swipingGroupId: String?,
        swipeOffsetPx: Float,
        pressedTarget: NotificationHitTarget?,
        pressScale: Float,
        clockAvoidRect: RectF?,
        dateAvoidRect: RectF?
    ): NotificationHitLayout {
        val activeDisplay = peekGroupId?.let { id -> groups.firstOrNull { it.groupId == id } } ?: groups.first()
        val otherCount = (groups.size - 1).coerceAtLeast(0)
        val targets = mutableListOf<NotificationHitTarget>()
        val totalBounds = RectF()
        val pillH = 48f * density
        val maxRowW = min(screenW - 32f * density, 356f * density).coerceAtLeast(190f * density)

        val lead = activeDisplay.items.firstOrNull()
        val quickAction = if (config.notificationShowActions && lead != null && !lead.isRedacted && peekProgress < 0.35f) {
            lead.actions.firstOrNull { hasMeaningfulSideAction(it) }
        } else null
        val bubbleDia = 48f * density
        val bubbleGap = 8f * density
        val maxPillW = if (quickAction != null) (maxRowW - bubbleDia - bubbleGap) else maxRowW

        val cleanTitle = cleanDisplayText(activeDisplay.primaryTitle)
        val cleanText = cleanDisplayText(activeDisplay.primaryText)
        val headline = if (activeDisplay.isRedacted) activeDisplay.appName else cleanTitle.ifBlank { cleanText }.ifBlank { activeDisplay.appName }
        val metaText = (lead?.let { formatChronometerText(it, nowMillis) } ?: formatClockTime(activeDisplay.latestPostTimeMs)) +
            if (otherCount > 0) " · +$otherCount" else ""

        fluidTitlePaint.textSize = 14.2f * density
        metaPaint.textSize = 11.2f * density
        val padStart = 6f * density
        val padEnd = 20f * density
        val iconDia = 36f * density
        val desiredW = padStart + iconDia + 10f * density + max(fluidTitlePaint.measureText(headline), metaPaint.measureText(metaText)) + padEnd
        val pillW = desiredW.coerceIn(156f * density, maxPillW)
        val occupiedW = pillW + (if (quickAction != null) bubbleDia + bubbleGap else 0f)
        val minStart = 16f * density
        val maxStart = (screenW - 16f * density - occupiedW).coerceAtLeast(minStart)
        val startX = (centerX - occupiedW / 2f).coerceIn(minStart, maxStart)
        val pillRect = RectF(startX, topY, startX + pillW, topY + pillH)

        val isSwiping = swipingGroupId == activeDisplay.groupId && peekGroupId == null
        val effDx = if (isSwiping) {
            if (activeDisplay.isClearable) swipeOffsetPx else M3NotifPhysicsMath.rubberBand(swipeOffsetPx, 48f * density)
        } else 0f
        val swipeFrac = if (isSwiping && activeDisplay.isClearable) (abs(effDx) / (pillW * 0.85f)).coerceIn(0f, 1f) else 0f
        val pillAlpha = (1f - swipeFrac * 0.88f).coerceIn(0f, 1f)
        val isPressed = pressedTarget?.kind == NotificationHitKind.ICON_PEEK && pressedTarget.groupId == activeDisplay.groupId

        val pillPath = Path().apply { addRoundRect(pillRect, pillH / 2f, pillH / 2f, Path.Direction.CW) }
        canvas.save()
        if (effDx != 0f) canvas.translate(effDx, 0f)
        if (isPressed && pressScale != 1f) canvas.scale(pressScale, pressScale, pillRect.centerX(), pillRect.centerY())

        drawFluidPathSurface(canvas, pillPath, pillRect, palette, frostBitmap, frostMatrix, pillAlpha, density, dxShift = effDx, isPressed = isPressed)

        val drawnW = drawFluidAvatarCluster(
            canvas, activeDisplay, pillRect.left + padStart, pillRect.centerY(),
            iconDia, config, palette, pillAlpha, density
        )
        val textLeft = pillRect.left + padStart + drawnW + 10f * density
        val textMaxW = (pillRect.right - padEnd - textLeft).coerceAtLeast(48f * density)
        metaPaint.color = scaleAlpha(if (lead?.usesChronometer == true) palette.accentColor else palette.mutedInk, pillAlpha)
        canvas.drawText(TextUtils.ellipsize(metaText, metaPaint, textMaxW, TextUtils.TruncateAt.END).toString(), textLeft, pillRect.top + 19f * density, metaPaint)
        fluidTitlePaint.color = scaleAlpha(palette.primaryInk, pillAlpha)
        canvas.drawText(TextUtils.ellipsize(headline, fluidTitlePaint, textMaxW, TextUtils.TruncateAt.END).toString(), textLeft, pillRect.top + 36.5f * density, fluidTitlePaint)

        if (quickAction != null) {
            val bLeft = pillRect.right + bubbleGap
            val bRect = RectF(bLeft, pillRect.top, bLeft + bubbleDia, pillRect.bottom)
            val bPath = Path().apply { addOval(bRect, Path.Direction.CW) }
            val isBPress = pressedTarget?.kind == NotificationHitKind.ACTION_PILL && pressedTarget.groupId == activeDisplay.groupId
            drawAiryDetachedGlassSurface(canvas, bPath, bRect, palette, frostBitmap, frostMatrix, pillAlpha, density, dxShift = effDx, isPressed = isBPress)
            drawDetachedActionCircleGlyph(canvas, bRect.centerX(), bRect.centerY(), 18.5f * density, quickAction, scaleAlpha(Color.WHITE, pillAlpha), density)
            if (effDx == 0f) {
                val actIdx = lead!!.actions.indexOf(quickAction).coerceAtLeast(0)
                targets.add(NotificationHitTarget(NotificationHitKind.ACTION_PILL, bRect, activeDisplay.groupId, 0, actIdx, choiceIndex = -1))
            }
            totalBounds.set(pillRect.left, pillRect.top, bRect.right, pillRect.bottom)
        } else {
            totalBounds.set(pillRect)
        }
        canvas.restore()

        val peekGroup = if (peekGroupId != null && peekProgress > 0.02f) {
            groups.firstOrNull { it.groupId == peekGroupId } ?: activeDisplay
        } else null
        if (peekGroup != null) {
            val peekTargets = drawPeekCard(
                canvas, peekGroup, config, screenW, centerX, pillRect, maxBottomY,
                density, nowMillis, palette, frostBitmap, frostMatrix, peekProgress,
                peekAlphaScale, peekSwipeOffsetPx, pressedTarget, clockAvoidRect, dateAvoidRect
            )
            targets.addAll(peekTargets)
            peekTargets.lastOrNull()?.let { totalBounds.union(it.bounds) }
        }
        targets.add(NotificationHitTarget(NotificationHitKind.ICON_PEEK, RectF(pillRect), groupId = activeDisplay.groupId))
        return NotificationHitLayout(totalBounds = totalBounds, targets = targets)
    }

    /**
     * FLUID_STEPPED (Stepped Glass) Pill Mode:
     * Compact liquid-stepped pill preserving Stepped Glass's signature connected top-left app tab
     * curving smoothly into a single-line body pill underneath.
     */
    private fun drawSteppedGlassPillMode(
        canvas: Canvas,
        groups: List<LockNotifAppGroup>,
        config: LockscreenConfig,
        screenW: Float,
        centerX: Float,
        topY: Float,
        maxBottomY: Float,
        density: Float,
        nowMillis: Long,
        palette: ResolvedPalette,
        frostBitmap: Bitmap?,
        frostMatrix: Matrix?,
        peekGroupId: String?,
        peekProgress: Float,
        peekAlphaScale: Float,
        peekSwipeOffsetPx: Float,
        swipingGroupId: String?,
        swipeOffsetPx: Float,
        pressedTarget: NotificationHitTarget?,
        pressScale: Float,
        clockAvoidRect: RectF?,
        dateAvoidRect: RectF?
    ): NotificationHitLayout {
        val activeDisplay = peekGroupId?.let { id -> groups.firstOrNull { it.groupId == id } } ?: groups.first()
        val otherCount = (groups.size - 1).coerceAtLeast(0)
        val lead = activeDisplay.items.firstOrNull()
        val pillH = 48f * density
        val maxCardW = min(screenW - 32f * density, 344f * density).coerceAtLeast(210f * density)
        val safeCx = centerX.coerceIn(maxCardW / 2f + 16f * density, (screenW - maxCardW / 2f - 16f * density).coerceAtLeast(maxCardW / 2f + 16f * density))
        val rect = RectF(safeCx - maxCardW / 2f, topY, safeCx + maxCardW / 2f, topY + pillH)

        val isSwiping = swipingGroupId == activeDisplay.groupId && peekGroupId == null
        val effDx = if (isSwiping) {
            if (activeDisplay.isClearable) swipeOffsetPx else M3NotifPhysicsMath.rubberBand(swipeOffsetPx, 48f * density)
        } else 0f
        val swipeFrac = if (isSwiping && activeDisplay.isClearable) (abs(effDx) / (maxCardW * 0.85f)).coerceIn(0f, 1f) else 0f
        val pillAlpha = (1f - swipeFrac * 0.88f).coerceIn(0f, 1f)
        val isPressed = pressedTarget?.kind == NotificationHitKind.ICON_PEEK && pressedTarget.groupId == activeDisplay.groupId

        val pillPath = Path().apply { addRoundRect(rect, pillH / 2f, pillH / 2f, Path.Direction.CW) }
        canvas.save()
        if (effDx != 0f) canvas.translate(effDx, 0f)
        if (isPressed && pressScale != 1f) canvas.scale(pressScale, pressScale, rect.centerX(), rect.centerY())

        drawFluidPathSurface(canvas, pillPath, rect, palette, frostBitmap, frostMatrix, pillAlpha, density, dxShift = effDx, isPressed = isPressed)

        val appLabel = cleanDisplayText(activeDisplay.appName).ifBlank { activeDisplay.appName }
        metaPaint.textSize = 11.5f * density
        val chipPad = 6f * density
        val chipH = pillH - 12f * density
        val iconSz = 24f * density
        val maxChipW = maxCardW * 0.44f
        val labelMaxW = (maxChipW - 10f * density - iconSz - 6f * density - 10f * density).coerceAtLeast(32f * density)
        val ellipApp = TextUtils.ellipsize(appLabel, metaPaint, labelMaxW, TextUtils.TruncateAt.END).toString()
        val chipW = (8f * density + iconSz + 6f * density + metaPaint.measureText(ellipApp) + 10f * density).coerceAtMost(maxChipW)
        val chipRect = RectF(rect.left + chipPad, rect.top + chipPad, rect.left + chipPad + chipW, rect.bottom - chipPad)

        fillPaint.clearShadowLayer()
        fillPaint.shader = null
        fillPaint.color = scaleAlpha(
            if (palette.isLightWallpaper) Color.argb(128, 255, 255, 255) else Color.argb(42, 255, 255, 255),
            pillAlpha
        )
        canvas.drawRoundRect(chipRect, chipH / 2f, chipH / 2f, fillPaint)

        val appIconBmp = activeDisplay.appIcon?.takeIf { !it.isRecycled }
        val chipIconDst = RectF(chipRect.left + 6f * density, chipRect.centerY() - iconSz / 2f, chipRect.left + 6f * density + iconSz, chipRect.centerY() + iconSz / 2f)
        if (appIconBmp != null) {
            clipPath.rewind(); clipPath.addOval(chipIconDst, Path.Direction.CW)
            canvas.save(); canvas.clipPath(clipPath)
            iconPaint.colorFilter = null; iconPaint.alpha = (255 * pillAlpha).roundToInt().coerceIn(0, 255)
            canvas.drawBitmap(appIconBmp, null, chipIconDst, iconPaint)
            canvas.restore()
        } else {
            fillPaint.color = scaleAlpha(palette.accentColor, pillAlpha)
            canvas.drawCircle(chipIconDst.centerX(), chipIconDst.centerY(), iconSz / 2f, fillPaint)
            drawMonochromeAppGlyph(canvas, activeDisplay, chipIconDst.left + 4f * density, chipIconDst.top + 4f * density, iconSz - 8f * density, Color.WHITE, density, Color.TRANSPARENT)
        }

        metaPaint.color = scaleAlpha(palette.primaryInk, pillAlpha)
        val chipTy = chipRect.centerY() - (metaPaint.descent() + metaPaint.ascent()) / 2f
        canvas.drawText(ellipApp, chipIconDst.right + 6f * density, chipTy, metaPaint)

        val countBadge = if (otherCount > 0) "+$otherCount" else if (activeDisplay.count > 1) "${activeDisplay.count}" else null
        val metaStr = (lead?.let { formatChronometerText(it, nowMillis) } ?: formatClockTime(activeDisplay.latestPostTimeMs)) +
            if (countBadge != null) " · $countBadge" else ""
        metaPaint.textSize = 11f * density
        metaPaint.color = scaleAlpha(palette.mutedInk, pillAlpha)
        val metaW = metaPaint.measureText(metaStr)
        val rightEdge = rect.right - 14f * density
        canvas.drawText(metaStr, rightEdge - metaW, rect.centerY() - (metaPaint.descent() + metaPaint.ascent()) / 2f, metaPaint)

        val headlineLeft = chipRect.right + 10f * density
        val headlineMaxW = (rightEdge - metaW - 8f * density - headlineLeft).coerceAtLeast(48f * density)
        val headline = cleanDisplayText(if (activeDisplay.isRedacted) "Hidden" else activeDisplay.primaryTitle.ifBlank { activeDisplay.primaryText })
            .ifBlank { activeDisplay.appName }
        fluidTitlePaint.textSize = 13.6f * density
        fluidTitlePaint.color = scaleAlpha(palette.primaryInk, pillAlpha)
        canvas.drawText(
            TextUtils.ellipsize(headline, fluidTitlePaint, headlineMaxW, TextUtils.TruncateAt.END).toString(),
            headlineLeft,
            rect.centerY() - (fluidTitlePaint.descent() + fluidTitlePaint.ascent()) / 2f,
            fluidTitlePaint
        )
        canvas.restore()

        val targets = mutableListOf<NotificationHitTarget>()
        val totalBounds = RectF(rect)
        val peekGroup = if (peekGroupId != null && peekProgress > 0.02f) {
            groups.firstOrNull { it.groupId == peekGroupId } ?: activeDisplay
        } else null
        if (peekGroup != null) {
            val peekTargets = drawPeekCard(
                canvas, peekGroup, config, screenW, centerX, rect, maxBottomY,
                density, nowMillis, palette, frostBitmap, frostMatrix, peekProgress,
                peekAlphaScale, peekSwipeOffsetPx, pressedTarget, clockAvoidRect, dateAvoidRect
            )
            targets.addAll(peekTargets)
            peekTargets.lastOrNull()?.let { totalBounds.union(it.bounds) }
        }
        targets.add(NotificationHitTarget(NotificationHitKind.ICON_PEEK, RectF(rect), groupId = activeDisplay.groupId))
        return NotificationHitLayout(totalBounds = totalBounds, targets = targets)
    }
    private fun drawGroupedCards(
        canvas: Canvas,
        groups: List<LockNotifAppGroup>,
        config: LockscreenConfig,
        screenW: Float,
        topY: Float,
        maxBottomY: Float,
        density: Float,
        nowMillis: Long,
        palette: ResolvedPalette,
        frostBitmap: Bitmap?,
        frostMatrix: Matrix?,
        expandedGroupId: String?,
        collapsingGroupId: String?,
        expandProgress: Float,
        swipingGroupId: String?,
        swipeOffsetPx: Float,
        dismissingGroupId: String?,
        dismissCollapseScale: Float,
        pressedTarget: NotificationHitTarget?,
        pressScale: Float,
        newGroupIds: Set<String>,
        entryProgress: Float
    ): NotificationHitLayout {
        val sidePad = NotificationThemeSpec.CARD_SIDE_PADDING_DP * density
        val cardLeft = sidePad
        val cardRight = (screenW - sidePad).coerceAtLeast(cardLeft + 120f * density)
        val cardW = cardRight - cardLeft
        val cardRadius = NotificationThemeSpec.CARD_CORNER_RADIUS_DP * density
        val cardGap = NotificationThemeSpec.CARD_GAP_DP * density
        val maxCards = config.notificationMaxCards.coerceIn(1, 5)
        val footerReserve = if (groups.size > maxCards || (groups.size > 1 && groups.any { it.isClearable })) 54f * density else 0f

        val targets = mutableListOf<NotificationHitTarget>()
        val totalBounds = RectF()
        var cursorY = topY
        var renderedCount = 0

        for (group in groups) {
            if (renderedCount >= maxCards) break
            val cardExpandP = when (group.groupId) {
                expandedGroupId, collapsingGroupId -> expandProgress.coerceIn(0f, 1f)
                else -> 0f
            }
            var cardH = measureCardHeightPx(group, cardW, config, density, cardExpandP)

            if (group.groupId == dismissingGroupId) {
                cursorY += (cardH + cardGap) * dismissCollapseScale.coerceIn(0f, 1f)
                renderedCount++
                continue
            }

            val availForCards = maxBottomY - footerReserve - cursorY
            if (cursorY + cardH > maxBottomY - footerReserve) {
                if (renderedCount == 0 && availForCards >= 74f * density) {
                    cardH = availForCards
                } else {
                    break
                }
            }

            val isSwiping = group.groupId == swipingGroupId
            val dx = if (isSwiping) {
                if (group.isClearable) swipeOffsetPx else M3NotifPhysicsMath.rubberBand(swipeOffsetPx, 52f * density)
            } else 0f
            val entrySpatial = if (newGroupIds.contains(group.groupId)) {
                M3NotifPhysicsMath.staggerProgress(entryProgress.coerceIn(0f, 1.05f), renderedCount, min(groups.size, maxCards), spread = 0.24f)
            } else 1f
            val entryP = entrySpatial.coerceIn(0f, 1f)
            val swipeFrac = if (isSwiping && group.isClearable) (abs(dx) / (cardW * 0.72f)).coerceIn(0f, 1f) else 0f
            val swipeAlpha = ((1f - swipeFrac * 0.88f) * entryP).coerceIn(0f, 1f)

            val cardRect = RectF(cardLeft, cursorY, cardRight, cursorY + cardH)
            if (totalBounds.isEmpty) totalBounds.set(cardRect) else totalBounds.union(cardRect)

            if (isSwiping && group.isClearable && abs(dx) > 12f * density) {
                val threshold = cardW * 0.28f
                val crossed = abs(dx) >= threshold
                val hintFrac = (abs(dx) / threshold).coerceIn(0f, 1f)
                val pillH = 40f * density
                val cy = cardRect.centerY()
                val capsuleSpan = max(pillH, (abs(dx) - 8f * density).coerceAtLeast(pillH))
                val capRect = if (dx > 0f) {
                    RectF(cardRect.left + 4f * density, cy - pillH / 2f, (cardRect.left + 4f * density + capsuleSpan).coerceAtMost(cardRect.right), cy + pillH / 2f)
                } else {
                    RectF((cardRect.right - 4f * density - capsuleSpan).coerceAtLeast(cardRect.left), cy - pillH / 2f, cardRect.right - 4f * density, cy + pillH / 2f)
                }
                fillPaint.clearShadowLayer()
                fillPaint.color = if (crossed) {
                    Color.argb(232, 217, 48, 37)
                } else {
                    Color.argb((120 + 80 * hintFrac).roundToInt(), 120, 48, 52)
                }
                canvas.drawRoundRect(capRect, pillH / 2f, pillH / 2f, fillPaint)

                val iconSz = (17f + 3f * hintFrac) * density
                val iconCx = if (dx > 0f) capRect.left + 22f * density else capRect.right - 22f * density
                canvas.save()
                val tilt = if (crossed) 0f else if (dx > 0f) -10f * (1f - hintFrac) else 10f * (1f - hintFrac)
                if (tilt != 0f) canvas.rotate(tilt, iconCx, cy)
                drawTrashHintGlyph(canvas, iconCx - iconSz / 2f, cy - iconSz / 2f, iconSz, Color.argb((hintFrac * 255).roundToInt(), 255, 255, 255), density)
                canvas.restore()
            }

            val isCardPressed = pressedTarget?.kind == NotificationHitKind.GROUP_CARD && pressedTarget.groupId == group.groupId
            val entryShiftY = (1f - entrySpatial) * (-12f * density)
            val entryScale = 0.94f + 0.06f * entrySpatial
            val swipeScale = 1f - 0.025f * swipeFrac
            val totalCardScale = entryScale * swipeScale * (if (isCardPressed) pressScale else 1f)

            canvas.save()
            if (dx != 0f || entryShiftY != 0f) canvas.translate(dx, entryShiftY)
            if (totalCardScale != 1f) canvas.scale(totalCardScale, totalCardScale, cardRect.centerX(), cardRect.centerY())

            drawSurfaceRect(canvas, cardRect, cardRadius, palette, frostBitmap, frostMatrix, swipeAlpha, density, dxShift = dx, isPressed = isCardPressed)

            val padH = 16f * density
            val iconSz = 40f * density
            val iconLeft = cardRect.left + padH
            val expandedIconTop = cardRect.top + 13f * density
            val collapsedIconTop = cardRect.centerY() - iconSz / 2f
            val iconTop = collapsedIconTop + (expandedIconTop - collapsedIconTop) * cardExpandP

            drawGroupCardIcon(canvas, group, iconLeft, iconTop, iconSz, config, palette, swipeAlpha, density)

            if (!isSwiping) {
                targets.add(
                    NotificationHitTarget(
                        kind = NotificationHitKind.ICON_LAUNCH,
                        bounds = RectF(iconLeft - 6f * density, iconTop - 6f * density, iconLeft + iconSz + 6f * density, iconTop + iconSz + 6f * density),
                        groupId = group.groupId
                    )
                )
            }

            val textLeft = iconLeft + iconSz + 13f * density
            val hasExpandBadge = group.canExpand
            val badgeReserve = if (group.count > 1) 46f * density else if (hasExpandBadge) 30f * density else 0f
            val lead = group.items.firstOrNull()
            val chronoStr = if (lead != null) formatChronometerText(lead, nowMillis) else null
            val timeStr = chronoStr ?: formatRelativeTime(nowMillis, group.latestPostTimeMs)
            metaPaint.textSize = 11.5f * density
            val timeW = metaPaint.measureText(timeStr)
            val pic = if (!group.isRedacted) (group.pictureBitmap ?: lead?.pictureBitmap)?.takeIf { !it.isRecycled } else null

            if (cardExpandP > 0.35f) {
                val contentAlpha = ((cardExpandP - 0.35f) / 0.65f).coerceIn(0f, 1f) * swipeAlpha
                clipPath.rewind()
                clipPath.addRoundRect(cardRect, cardRadius, cardRadius, Path.Direction.CW)
                canvas.save()
                canvas.clipPath(clipPath)

                if (group.count > 1) {
                    val visibleMsgs = group.items.take(3)
                    titlePaint.textSize = 14.8f * density
                    titlePaint.color = scaleAlpha(palette.primaryInk, contentAlpha)
                    val headerMaxW = (cardRect.right - padH - badgeReserve - timeW - 10f * density - textLeft).coerceAtLeast(60f * density)
                    val appHeader = TextUtils.ellipsize(group.appName, titlePaint, headerMaxW, TextUtils.TruncateAt.END).toString()
                    val headerY = cardRect.top + 30f * density
                    canvas.drawText(appHeader, textLeft, headerY, titlePaint)

                    val timeRightX = cardRect.right - padH - badgeReserve
                    metaPaint.color = scaleAlpha(palette.mutedInk, contentAlpha)
                    canvas.drawText(timeStr, timeRightX - timeW, headerY, metaPaint)

                    drawExpandPill(
                        canvas = canvas,
                        count = group.count,
                        isExpanded = true,
                        rightX = cardRect.right - padH,
                        centerY = headerY - 4f * density,
                        density = density,
                        palette = palette,
                        alphaScale = contentAlpha
                    )

                    var msgTop = cardRect.top + 46f * density
                    visibleMsgs.forEachIndexed { msgIdx, msg ->
                        val rowH = (if (msg.hasProgress) 52f else 42f) * density
                        if (msgIdx > 0) {
                            dividerPaint.color = scaleAlpha(palette.dividerColor, contentAlpha)
                            canvas.drawRect(textLeft, msgTop, cardRect.right - padH, msgTop + 1f * density, dividerPaint)
                        }

                        val rowRect = RectF(cardRect.left + 8f * density, msgTop, cardRect.right - 8f * density, msgTop + rowH)
                        if (!isSwiping && cardExpandP > 0.8f) {
                            targets.add(NotificationHitTarget(NotificationHitKind.MESSAGE_ROW, rowRect, group.groupId, msgIdx))
                        }

                        val msgTime = formatChronometerText(msg, nowMillis) ?: formatRelativeTime(nowMillis, msg.postTimeMs)
                        metaPaint.textSize = 10.5f * density
                        metaPaint.color = scaleAlpha(palette.mutedInk, contentAlpha)
                        val msgTimeW = metaPaint.measureText(msgTime)
                        val msgTextTop = if (msg.hasProgress) msgTop + 18f * density else msgTop + (rowH / 2f) - (bodyPaint.descent() + bodyPaint.ascent()) / 2f
                        canvas.drawText(msgTime, cardRect.right - padH - msgTimeW, msgTextTop, metaPaint)

                        val msgText = if (msg.isRedacted) {
                            "${msg.title}: Sensitive content hidden"
                        } else if (msg.title.isNotBlank() && !msg.title.equals(group.appName, ignoreCase = true)) {
                            "${msg.title}: ${msg.text}"
                        } else {
                            msg.text.ifBlank { msg.title }
                        }
                        bodyPaint.textSize = 13.2f * density
                        bodyPaint.color = scaleAlpha(palette.secondaryInk, contentAlpha)
                        val ellip = TextUtils.ellipsize(
                            msgText, bodyPaint,
                            (cardRect.right - padH - msgTimeW - 8f * density - textLeft).coerceAtLeast(80f * density),
                            TextUtils.TruncateAt.END
                        ).toString()
                        canvas.drawText(ellip, textLeft, msgTextTop, bodyPaint)

                        if (msg.hasProgress) {
                            drawProgressBar(canvas, msg, group, textLeft, msgTop + rowH - 12f * density, cardRect.right - padH, density, nowMillis, palette, contentAlpha)
                        }
                        msgTop += rowH
                    }

                    if (config.notificationShowActions && lead != null && !lead.isRedacted && lead.actions.isNotEmpty() && cardExpandP > 0.85f) {
                        val actAlpha = ((cardExpandP - 0.85f) / 0.15f).coerceIn(0f, 1f) * contentAlpha
                        val hasChoices = lead.actions.any { it.hasRemoteInput && it.smartChoices.isNotEmpty() }
                        val actTop = max(msgTop + 4f * density, cardRect.bottom - (if (hasChoices) 66f else 38f) * density)
                        val actionTargets = drawActionPills(
                            canvas, lead.actions, group.groupId, 0,
                            textLeft, cardRect.right - padH, actTop,
                            density, palette, actAlpha, pressedTarget, drawSmartChoices = true
                        )
                        if (!isSwiping) targets.addAll(actionTargets)
                    }
                } else if (lead != null) {
                    val topLineY = cardRect.top + 29f * density
                    val singleBadgeReserve = if (group.canExpand) 30f * density else 0f
                    val singleTimeRightX = cardRect.right - padH - singleBadgeReserve
                    metaPaint.color = scaleAlpha(palette.mutedInk, contentAlpha)
                    canvas.drawText(timeStr, singleTimeRightX - timeW, topLineY, metaPaint)

                    if (group.canExpand) {
                        drawExpandPill(
                            canvas = canvas,
                            count = 1,
                            isExpanded = true,
                            rightX = cardRect.right - padH,
                            centerY = topLineY - 4f * density,
                            density = density,
                            palette = palette,
                            alphaScale = contentAlpha
                        )
                    }

                    val headline = if (group.isRedacted) group.appName else group.primaryTitle.ifBlank { group.appName }
                    titlePaint.textSize = 14.8f * density
                    titlePaint.color = scaleAlpha(palette.primaryInk, contentAlpha)
                    val titleMaxW = (singleTimeRightX - timeW - 10f * density - textLeft).coerceAtLeast(60f * density)
                    val ellipTitle = TextUtils.ellipsize(headline, titlePaint, titleMaxW, TextUtils.TruncateAt.END).toString()
                    canvas.drawText(ellipTitle, textLeft, topLineY, titlePaint)

                    val bodyText = if (lead.isRedacted) "Sensitive content hidden" else lead.text.ifBlank { lead.title }
                    bodyPaint.textSize = 13.5f * density
                    bodyPaint.color = scaleAlpha(palette.secondaryInk, contentAlpha)
                    val bodyMaxW = (cardRect.right - padH - textLeft).toInt().coerceAtLeast((80f * density).toInt())
                    val layout = buildBodyLayout(bodyText, bodyMaxW, maxLines = 4)
                    val bodyTop = cardRect.top + 39f * density
                    canvas.save()
                    canvas.translate(textLeft, bodyTop)
                    layout.draw(canvas)
                    canvas.restore()

                    var nextY = bodyTop + layout.height + 8f * density
                    if (lead.hasProgress) {
                        drawProgressBar(canvas, lead, group, textLeft, nextY + 2f * density, cardRect.right - padH, density, nowMillis, palette, contentAlpha)
                        nextY += 16f * density
                    }

                    if (pic != null && cardExpandP > 0.65f) {
                        val picAlpha = (((cardExpandP - 0.65f) / 0.35f) * contentAlpha * 255).roundToInt().coerceIn(0, 255)
                        val bannerRect = RectF(textLeft, nextY, cardRect.right - padH, nextY + 96f * density)
                        drawCenterCroppedPicture(canvas, pic, bannerRect, 14f * density, picAlpha)
                    }

                    if (config.notificationShowActions && !lead.isRedacted && lead.actions.isNotEmpty() && cardExpandP > 0.85f) {
                        val actAlpha = ((cardExpandP - 0.85f) / 0.15f).coerceIn(0f, 1f) * contentAlpha
                        val contentEnd = nextY + if (pic != null) 102f * density else 0f
                        val hasChoices = lead.actions.any { it.hasRemoteInput && it.smartChoices.isNotEmpty() }
                        val actTop = max(contentEnd, cardRect.bottom - (if (hasChoices) 66f else 38f) * density)
                        val actionTargets = drawActionPills(
                            canvas, lead.actions, group.groupId, 0,
                            textLeft, cardRect.right - padH, actTop,
                            density, palette, actAlpha, pressedTarget, drawSmartChoices = true
                        )
                        if (!isSwiping) targets.addAll(actionTargets)
                    }
                }

                canvas.restore()
                if (!isSwiping) {
                    targets.add(NotificationHitTarget(NotificationHitKind.GROUP_CARD, RectF(cardRect), groupId = group.groupId))
                }
            } else {
                val collapsedAlpha = (1f - (cardExpandP / 0.35f)).coerceIn(0f, 1f) * swipeAlpha
                val topLineY = cardRect.top + 29f * density
                val subLineY = cardRect.top + 51f * density

                val thumbSz = 44f * density
                val showThumb = pic != null && lead?.hasProgress != true
                val thumbReserve = if (showThumb) (thumbSz + 10f * density) else 0f
                if (showThumb && pic != null) {
                    val thumbLeft = cardRect.right - padH - thumbSz
                    val thumbTop = cardRect.centerY() - thumbSz / 2f
                    val thumbRect = RectF(thumbLeft, thumbTop, thumbLeft + thumbSz, thumbTop + thumbSz)
                    drawCenterCroppedPicture(canvas, pic, thumbRect, 12f * density, (collapsedAlpha * 255).roundToInt().coerceIn(0, 255))
                }

                val showPctBadge = lead?.hasProgress == true && !lead.progressIndeterminate && lead.progressMax > 0
                val pctReserve = if (showPctBadge && lead != null) {
                    val pct = ((lead.progress * 100f) / lead.progressMax).roundToInt().coerceIn(0, 100)
                    val pctLabel = "$pct%"
                    badgeTextPaint.textSize = 10.5f * density
                    badgeTextPaint.textAlign = Paint.Align.CENTER
                    val pw = (badgeTextPaint.measureText(pctLabel) + 12f * density).coerceAtLeast(36f * density)
                    val ph = 20f * density
                    val px = cardRect.right - padH - badgeReserve
                    val pr = RectF(px - pw, topLineY - 4f * density - ph / 2f, px, topLineY - 4f * density + ph / 2f)
                    fillPaint.clearShadowLayer()
                    fillPaint.color = scaleAlpha(palette.badgeBg, collapsedAlpha)
                    canvas.drawRoundRect(pr, ph / 2f, ph / 2f, fillPaint)
                    badgeTextPaint.color = scaleAlpha(palette.accentColor, collapsedAlpha)
                    val pty = pr.centerY() - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f
                    canvas.drawText(pctLabel, pr.centerX(), pty, badgeTextPaint)
                    pw + 6f * density
                } else 0f

                metaPaint.color = scaleAlpha(palette.mutedInk, collapsedAlpha)
                val timeRightX = cardRect.right - padH - badgeReserve - thumbReserve - pctReserve
                if (!showPctBadge) {
                    canvas.drawText(timeStr, timeRightX - timeW, topLineY, metaPaint)
                }

                if (hasExpandBadge) {
                    drawExpandPill(
                        canvas = canvas,
                        count = group.count,
                        isExpanded = false,
                        rightX = cardRect.right - padH - thumbReserve,
                        centerY = topLineY - 4f * density,
                        density = density,
                        palette = palette,
                        alphaScale = collapsedAlpha
                    )
                }

                val headline = if (group.isRedacted) group.appName else group.primaryTitle.ifBlank { group.appName }
                val subline = if (group.isRedacted) {
                    if (group.count > 1) "${group.count} new notifications" else "New notification"
                } else {
                    group.primaryText.ifBlank { group.appName }
                }

                titlePaint.textSize = 15.0f * density
                titlePaint.color = scaleAlpha(palette.primaryInk, collapsedAlpha)
                val titleUsedRight = if (showPctBadge) timeRightX else (timeRightX - timeW - 8f * density)
                val titleMaxW = (titleUsedRight - textLeft).coerceAtLeast(60f * density)
                val ellipTitle = TextUtils.ellipsize(headline, titlePaint, titleMaxW, TextUtils.TruncateAt.END).toString()
                canvas.drawText(ellipTitle, textLeft, topLineY, titlePaint)

                bodyPaint.textSize = 13.5f * density
                bodyPaint.color = scaleAlpha(palette.secondaryInk, collapsedAlpha)
                val bodyMaxW = (cardRect.right - padH - thumbReserve - textLeft).coerceAtLeast(80f * density)
                val ellipBody = TextUtils.ellipsize(subline, bodyPaint, bodyMaxW, TextUtils.TruncateAt.END).toString()
                canvas.drawText(ellipBody, textLeft, subLineY, bodyPaint)

                if (lead?.hasProgress == true) {
                    drawProgressBar(canvas, lead, group, textLeft, cardRect.bottom - 14f * density, cardRect.right - padH, density, nowMillis, palette, collapsedAlpha)
                }

                if (!isSwiping) {
                    targets.add(NotificationHitTarget(NotificationHitKind.GROUP_CARD, RectF(cardRect), groupId = group.groupId))
                }
            }

            canvas.restore()
            cursorY += cardH + cardGap
            renderedCount++
        }

        appendFooterRow(canvas, groups, renderedCount, cursorY, maxBottomY, screenW, density, palette, frostBitmap, frostMatrix, pressedTarget, totalBounds, targets)

        return NotificationHitLayout(totalBounds = totalBounds, targets = targets)
    }

    private fun computeFrostMatrix(
        frostBmp: Bitmap?,
        wallpaperBmp: Bitmap?,
        screenW: Float,
        screenH: Float,
        zoom: Float
    ): Matrix? {
        if (frostBmp == null || frostBmp.isRecycled) return null
        if (wallpaperBmp != null && !wallpaperBmp.isRecycled) {
            val bw = wallpaperBmp.width.toFloat().coerceAtLeast(1f)
            val bh = wallpaperBmp.height.toFloat().coerceAtLeast(1f)
            val baseScale = max(screenW / bw, screenH / bh) * zoom.coerceAtLeast(0.5f)
            val destW = bw * baseScale
            val destH = bh * baseScale
            scratchMatrix.reset()
            scratchMatrix.postScale(destW / frostBmp.width.toFloat(), destH / frostBmp.height.toFloat())
            scratchMatrix.postTranslate((screenW - destW) / 2f, (screenH - destH) / 2f)
            return scratchMatrix
        }
        scratchMatrix.reset()
        scratchMatrix.postScale(screenW / frostBmp.width.toFloat().coerceAtLeast(1f), screenH / frostBmp.height.toFloat().coerceAtLeast(1f))
        return scratchMatrix
    }

    private fun resolveFluidGlassPalette(
        alphaInt: Int,
        hasBackdropBitmap: Boolean,
        config: LockscreenConfig,
        fallbackColors: WallpaperColors?,
        wallpaperBitmap: Bitmap?,
        bareGlyphInk: Int
    ): ResolvedPalette {
        val wpSeed = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 && fallbackColors != null ->
                try { fallbackColors.primaryColor.toArgb() } catch (_: Throwable) { resolveMonetSeedColor(config, fallbackColors, wallpaperBitmap) }
            else -> resolveMonetSeedColor(config, fallbackColors, wallpaperBitmap)
        }
        val hsv = FloatArray(3)
        Color.colorToHSV(wpSeed, hsv)
        val hue = hsv[0]
        val sat = hsv[1].coerceIn(0.18f, 0.56f)
        
        val surfR = (242 + (Color.red(wpSeed) - 242) * 0.14f).roundToInt().coerceIn(216, 255)
        val surfG = (241 + (Color.green(wpSeed) - 241) * 0.14f).roundToInt().coerceIn(216, 255)
        val surfB = (250 + (Color.blue(wpSeed) - 250) * 0.14f).roundToInt().coerceIn(224, 255)
        val surfaceAlpha = if (hasBackdropBitmap) 0.50f else 0.70f

        val inkColor = Color.HSVToColor(alphaInt, floatArrayOf(hue, (sat * 0.65f).coerceIn(0.20f, 0.44f), 0.18f))
        val secInk = Color.HSVToColor((alphaInt * 0.74f).roundToInt(), floatArrayOf(hue, (sat * 0.45f).coerceIn(0.12f, 0.34f), 0.27f))
        val mutInk = Color.HSVToColor((alphaInt * 0.56f).roundToInt(), floatArrayOf(hue, (sat * 0.36f).coerceIn(0.08f, 0.28f), 0.35f))
        val accent = Color.HSVToColor(alphaInt, floatArrayOf(hue, sat.coerceIn(0.35f, 0.68f), 0.56f))

        return ResolvedPalette(
            isLightWallpaper = true,
            isLightBackdrop = false,
            frostActive = hasBackdropBitmap,
            surfaceColor = Color.argb((alphaInt * surfaceAlpha).roundToInt(), surfR, surfG, surfB),
            lipColor = Color.TRANSPARENT,
            borderColor = Color.argb((alphaInt * 0.54f).roundToInt(), 255, 255, 255),
            primaryInk = inkColor,
            secondaryInk = secInk,
            mutedInk = mutInk,
            badgeBg = Color.argb((alphaInt * 0.16f).roundToInt(), Color.red(wpSeed), Color.green(wpSeed), Color.blue(wpSeed)),
            dividerColor = Color.argb((alphaInt * 0.10f).roundToInt(), Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor)),
            shadowColor = Color.argb((alphaInt * 0.10f).roundToInt(), 18, 12, 36),
            accentColor = accent,
            glyphInk = bareGlyphInk,
            glowColor = wpSeed
        )
    }

    private fun formatClockTime(timeMs: Long): String {
        return java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date(timeMs))
    }

    private fun cleanDisplayText(raw: String): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val cp = raw.codePointAt(i)
            val type = Character.getType(cp)
            val isSymbolOrEmoji = type == Character.OTHER_SYMBOL.toInt() ||
                type == Character.SURROGATE.toInt() ||
                type == Character.FORMAT.toInt()
            if (!isSymbolOrEmoji) {
                sb.appendCodePoint(cp)
            }
            i += Character.charCount(cp)
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    private fun extractMonogram(primary: String, fallbackAppName: String): String {
        val clean = cleanDisplayText(primary).ifBlank { cleanDisplayText(fallbackAppName) }
        val tokens = clean.split(Regex("[\\s._\\-:]+")).map { token ->
            val letters = StringBuilder()
            var i = 0
            while (i < token.length) {
                val cp = token.codePointAt(i)
                if (Character.isLetterOrDigit(cp)) letters.appendCodePoint(cp)
                i += Character.charCount(cp)
            }
            letters.toString()
        }.filter { it.isNotEmpty() }

        return when {
            tokens.size >= 2 -> {
                val c1 = String(Character.toChars(tokens[0].codePointAt(0)))
                val c2 = String(Character.toChars(tokens[1].codePointAt(0)))
                (c1 + c2).uppercase(java.util.Locale.getDefault())
            }
            tokens.size == 1 -> {
                val t = tokens[0]
                val first = t.codePointAt(0)
                val secondIdx = Character.charCount(first)
                if (secondIdx < t.length) {
                    val second = t.codePointAt(secondIdx)
                    (String(Character.toChars(first)) + String(Character.toChars(second))).uppercase(java.util.Locale.getDefault())
                } else {
                    String(Character.toChars(first)).uppercase(java.util.Locale.getDefault())
                }
            }
            else -> "N"
        }
    }

    private fun measureFluidPillHeightPx(
        group: LockNotifAppGroup,
        config: LockscreenConfig,
        density: Float,
        expandP: Float,
        cardW: Float = 340f * density
    ): Float {
        val lead = group.items.firstOrNull()
        val hasProg = lead?.hasProgress == true
        val collapsedH = (if (hasProg) 54f else 48f) * density
        if (expandP <= 0.01f) return collapsedH
        val expandedH = measureSteppedCardHeightPx(group, cardW, config, density, expandP = 1f)
        return collapsedH + (expandedH - collapsedH) * expandP.coerceIn(0f, 1f)
    }

    private fun measureSteppedCardHeightPx(
        group: LockNotifAppGroup,
        cardW: Float,
        config: LockscreenConfig,
        density: Float,
        expandP: Float = 1f
    ): Float {
        val lead = group.items.firstOrNull()
        val hasPic = !group.isRedacted && ((group.pictureBitmap ?: lead?.pictureBitmap)?.let { !it.isRecycled } == true)
        val hasProg = lead?.hasProgress == true
        val hasActions = config.notificationShowActions && lead != null && !lead.isRedacted && lead.actions.isNotEmpty()
        val tabH = 42f * density
        val neckGap = -2.0f * density
        val bodyPadH = 18f * density
        val previewW = if (hasPic) (cardW * 0.35f).coerceIn(84f * density, 122f * density) + 12f * density else 0f
        val bodyMaxW = (cardW - bodyPadH * 2f - previewW).toInt().coerceAtLeast((100f * density).toInt())

        val headline = cleanDisplayText(if (group.isRedacted) "Sensitive content hidden" else group.primaryTitle.ifBlank { group.appName })
            .ifBlank { group.appName }
        val subline = cleanDisplayText(if (group.isRedacted) {
            if (group.count > 1) "${group.count} new notifications" else "Unlock to view"
        } else {
            group.primaryText
        })

        fluidTitlePaint.textSize = 16f * density
        val titleLayout = StaticLayout.Builder.obtain(headline, 0, headline.length, fluidTitlePaint, bodyMaxW)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.05f)
            .setIncludePad(false)
            .setMaxLines(2)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()

        bodyPaint.textSize = 12.8f * density
        val subH = if (subline.isNotBlank() && !subline.equals(headline, ignoreCase = true)) {
            buildBodyLayout(subline, bodyMaxW, maxLines = 2).height.toFloat() + 4f * density
        } else 0f

        var bodyH = 12f * density + titleLayout.height.toFloat() + subH + 14f * density
        if (hasProg) bodyH += 14f * density
        if (group.count > 1) bodyH += min(group.items.drop(1).size, 2) * 20f * density + 4f * density
        if (hasActions) bodyH += 35f * density
        if (hasPic) bodyH = max(bodyH, 104f * density)

        return tabH + neckGap + max(72f * density, bodyH)
    }

    private fun buildConnectedLiquidSteppedPath(
        outPath: Path,
        cardLeft: Float,
        cardTop: Float,
        cardRight: Float,
        cardBottom: Float,
        tabW: Float,
        tabH: Float,
        neckGap: Float,
        leftPinch: Float,
        rightPinch: Float,
        bodyCornerR: Float,
        filletR: Float
    ) {
        outPath.rewind()
        val pillR = (tabH * 0.5f).coerceAtLeast(8f)
        val bodyTop = cardTop + tabH + neckGap
        val bodyH = (cardBottom - bodyTop).coerceAtLeast(4f)
        val totalW = (cardRight - cardLeft).coerceAtLeast(pillR * 2.2f)

        val rb = bodyCornerR.coerceAtMost(min(totalW * 0.45f, bodyH * 0.48f)).coerceAtLeast(4f)
        val leftCardR = rb.coerceAtMost(max(pillR * 0.25f, bodyCornerR * 0.54f)).coerceAtLeast(4f)

        val minRf = max(pillR * 0.05f, neckGap * 0.65f)
        val maxRf = ((pillR + neckGap) * 0.58f).coerceAtLeast(minRf)
        val rf = filletR.coerceIn(minRf, maxRf)

        val maxTabW = (totalW - rb - rf - pillR * 0.08f).coerceAtLeast(pillR * 2.2f)
        val safeTabW = tabW.coerceIn(pillR * 2.2f, maxTabW)
        val tabRight = cardLeft + safeTabW

        val pillLeftCx = cardLeft + pillR
        val pillRightCx = tabRight - pillR
        val pillCy = cardTop + pillR
        
        val rSum = pillR + rf
        val dyRight = (pillR + neckGap - rf).coerceIn(0.5f, rSum - 0.1f)
        val dxRight = kotlin.math.sqrt((rSum * rSum - dyRight * dyRight).coerceAtLeast(0f))
        val cxFillet = (pillRightCx + dxRight).coerceAtMost(cardRight - rb)
        val cyFillet = bodyTop - rf
        val thetaDeg = Math.toDegrees(
            kotlin.math.atan2(dyRight.toDouble(), (cxFillet - pillRightCx).toDouble())
        ).toFloat().coerceIn(4f, 75f)

        val arcRect = RectF()
        
        outPath.moveTo(pillLeftCx, cardTop)
        outPath.lineTo(pillRightCx, cardTop)
        
        arcRect.set(pillRightCx - pillR, pillCy - pillR, pillRightCx + pillR, pillCy + pillR)
        outPath.arcTo(arcRect, -90f, 90f + thetaDeg, false)
        
        arcRect.set(cxFillet - rf, cyFillet - rf, cxFillet + rf, cyFillet + rf)
        outPath.arcTo(arcRect, 180f + thetaDeg, -(90f + thetaDeg), false)
        
        outPath.lineTo(cardRight - rb, bodyTop)
        arcRect.set(cardRight - 2f * rb, bodyTop, cardRight, bodyTop + 2f * rb)
        outPath.arcTo(arcRect, -90f, 90f, false)
        
        outPath.lineTo(cardRight, cardBottom - rb)
        arcRect.set(cardRight - 2f * rb, cardBottom - 2f * rb, cardRight, cardBottom)
        outPath.arcTo(arcRect, 0f, 90f, false)
        
        outPath.lineTo(cardLeft + rb, cardBottom)
        arcRect.set(cardLeft, cardBottom - 2f * rb, cardLeft + 2f * rb, cardBottom)
        outPath.arcTo(arcRect, 90f, 90f, false)
        
        outPath.lineTo(cardLeft, bodyTop + leftCardR)
        
        val cardLeftCx = cardLeft + leftCardR
        val cardLeftCy = bodyTop + leftCardR
        val dyCenters = cardLeftCy - pillCy
        var effPinch = leftPinch.coerceIn(0f, min(pillR, leftCardR) * 0.45f)

        var rw = 0f
        var wx = cardLeft
        var wy = pillCy + dyCenters * 0.5f
        var validWaist = false

        if (effPinch >= pillR * 0.02f) {
            for (attempt in 0..4) {
                val aVal = 2f * pillR - effPinch
                val bVal = 2f * leftCardR - effPinch
                val sVal = dyCenters / kotlin.math.sqrt(effPinch)
                val minS = (kotlin.math.sqrt(aVal) + kotlin.math.sqrt(bVal)) * 1.02f
                if (sVal > minS) {
                    val delta = aVal - bVal
                    val sqrtU = (sVal * sVal - delta) / (2f * sVal)
                    val uVal = sqrtU * sqrtU
                    rw = ((uVal - bVal) * 0.5f).coerceIn(pillR * 0.08f, pillR * 80f)
                    wx = cardLeft + effPinch - rw
                    wy = pillCy + kotlin.math.sqrt((effPinch * (aVal + 2f * rw)).coerceAtLeast(0f))
                    validWaist = true
                    break
                }
                effPinch *= 0.72f
            }
        }

        if (validWaist) {
            val alphaRaw = Math.toDegrees(
                kotlin.math.atan2((wy - cardLeftCy).toDouble(), (wx - cardLeftCx).toDouble())
            ).toFloat()
            val alphaPos = if (alphaRaw < 0f) alphaRaw + 360f else alphaRaw
            val sweepCardTL = (alphaPos - 180f).coerceIn(0.5f, 89f)
            arcRect.set(cardLeftCx - leftCardR, cardLeftCy - leftCardR, cardLeftCx + leftCardR, cardLeftCy + leftCardR)
            outPath.arcTo(arcRect, 180f, sweepCardTL, false)

            val startWaist = alphaPos - 180f
            val gammaDeg = Math.toDegrees(
                kotlin.math.atan2((pillCy - wy).toDouble(), (pillLeftCx - wx).toDouble())
            ).toFloat()
            val sweepWaist = (gammaDeg - startWaist).coerceIn(-170f, -0.5f)
            arcRect.set(wx - rw, wy - rw, wx + rw, wy + rw)
            outPath.arcTo(arcRect, startWaist, sweepWaist, false)

            val startPillTL = 180f + gammaDeg
            val sweepPillTL = (270f - startPillTL).coerceIn(1f, 179f)
            arcRect.set(pillLeftCx - pillR, pillCy - pillR, pillLeftCx + pillR, pillCy + pillR)
            outPath.arcTo(arcRect, startPillTL, sweepPillTL, false)
        } else {
            outPath.lineTo(cardLeft, pillCy)
            arcRect.set(pillLeftCx - pillR, pillCy - pillR, pillLeftCx + pillR, pillCy + pillR)
            outPath.arcTo(arcRect, 180f, 90f, false)
        }

        outPath.close()
    }

    private fun drawFluidPathSurface(
        canvas: Canvas,
        path: Path,
        bounds: RectF,
        palette: ResolvedPalette,
        frostBitmap: Bitmap?,
        frostMatrix: Matrix?,
        alphaScale: Float,
        density: Float,
        dxShift: Float = 0f,
        isPressed: Boolean = false
    ) {
        val alphaInt = (alphaScale.coerceIn(0f, 1f) * 255).roundToInt().coerceIn(0, 255)
        if (alphaInt <= 2) return

        if (alphaScale > 0.25f && Color.alpha(palette.shadowColor) > 0) {
            fillPaint.color = Color.argb((alphaInt * 0.06f).roundToInt(), 0, 0, 0)
            fillPaint.setShadowLayer(14f * density, 0f, 4f * density, scaleAlpha(palette.shadowColor, alphaScale))
            canvas.drawPath(path, fillPaint)
            fillPaint.clearShadowLayer()
        }

        if (palette.frostActive && frostBitmap != null && !frostBitmap.isRecycled && frostMatrix != null) {
            canvas.save()
            canvas.clipPath(path)
            if (dxShift != 0f) canvas.translate(-dxShift, 0f)
            iconPaint.colorFilter = null
            iconPaint.alpha = alphaInt
            canvas.drawBitmap(frostBitmap, frostMatrix, iconPaint)
            if (dxShift != 0f) canvas.translate(dxShift, 0f)
            fillPaint.shader = null
            fillPaint.color = scaleAlpha(palette.surfaceColor, alphaScale)
            canvas.drawRect(bounds, fillPaint)

            val sheenTop = if (palette.isLightWallpaper) 0.22f else 0.12f
            fillPaint.shader = LinearGradient(
                bounds.left, bounds.top, bounds.left, bounds.bottom,
                intArrayOf(
                    Color.argb((alphaInt * sheenTop).roundToInt(), 255, 255, 255),
                    Color.argb((alphaInt * (sheenTop * 0.25f)).roundToInt(), 255, 255, 255),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(bounds, fillPaint)
            fillPaint.shader = null
            canvas.restore()
        } else {
            fillPaint.shader = null
            fillPaint.color = scaleAlpha(palette.surfaceColor, alphaScale)
            canvas.drawPath(path, fillPaint)

            if (palette.glowColor != 0) {
                val gAlpha = (alphaInt * (if (palette.isLightWallpaper) 0.16f else 0.22f)).roundToInt()
                val glowCol = Color.argb(gAlpha, Color.red(palette.glowColor), Color.green(palette.glowColor), Color.blue(palette.glowColor))
                fillPaint.shader = RadialGradient(
                    bounds.left + bounds.width() * 0.25f,
                    bounds.top + bounds.height() * 0.25f,
                    max(bounds.width(), bounds.height()).coerceAtLeast(1f) * 0.85f,
                    glowCol,
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
                canvas.drawPath(path, fillPaint)
                fillPaint.shader = null
            }
        }

        if (isPressed) {
            fillPaint.shader = null
            fillPaint.color = if (palette.isLightWallpaper) {
                Color.argb((alphaInt * 0.07f).roundToInt(), 0, 0, 0)
            } else {
                Color.argb((alphaInt * 0.12f).roundToInt(), 255, 255, 255)
            }
            canvas.drawPath(path, fillPaint)
        }

        borderStrokePaint.strokeWidth = 0.95f * density
        val topRim = if (palette.frostActive) {
            if (palette.isLightWallpaper) 0.54f else 0.36f
        } else {
            if (palette.isLightWallpaper) 0.24f else 0.22f
        }
        val midRim = topRim * 0.38f
        borderStrokePaint.shader = LinearGradient(
            bounds.left, bounds.top, bounds.left, bounds.bottom,
            intArrayOf(
                Color.argb((alphaInt * topRim).roundToInt(), 255, 255, 255),
                Color.argb((alphaInt * midRim).roundToInt(), 255, 255, 255),
                Color.argb((alphaInt * 0.04f).roundToInt(), 255, 255, 255)
            ),
            floatArrayOf(0f, 0.42f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(path, borderStrokePaint)
        borderStrokePaint.shader = null
    }

    private fun drawFluidAvatarCluster(
        canvas: Canvas,
        group: LockNotifAppGroup,
        left: Float,
        centerY: Float,
        circleSize: Float,
        config: LockscreenConfig,
        palette: ResolvedPalette,
        alphaScale: Float,
        density: Float
    ): Float {
        val showAvatars = config.notificationShowAvatars && !group.isRedacted
        val avatars = if (showAvatars) {
            group.items.mapNotNull { it.avatarIcon?.takeIf { b -> !b.isRecycled } }.distinct().take(3)
        } else emptyList()

        if (avatars.size >= 2) {
            val subSz = circleSize * 0.72f
            val overlapStep = subSz * 0.56f
            val alphaInt = (255 * alphaScale).roundToInt().coerceIn(0, 255)
            val totalClusterW = subSz + (avatars.size - 1) * overlapStep

            avatars.forEachIndexed { idx, bmp ->
                val cx = left + subSz / 2f + idx * overlapStep
                val cy = centerY + (if (idx == 1) -2.5f * density else if (idx == 2) 2.5f * density else 0f)
                val dst = RectF(cx - subSz / 2f, cy - subSz / 2f, cx + subSz / 2f, cy + subSz / 2f)

                fillPaint.clearShadowLayer()
                fillPaint.color = scaleAlpha(palette.surfaceColor, alphaScale)
                canvas.drawCircle(cx, cy, subSz / 2f + 1.6f * density, fillPaint)

                clipPath.rewind()
                clipPath.addOval(dst, Path.Direction.CW)
                canvas.save()
                canvas.clipPath(clipPath)
                iconPaint.colorFilter = null
                iconPaint.alpha = alphaInt
                canvas.drawBitmap(bmp, null, dst, iconPaint)
                canvas.restore()
            }
            return totalClusterW
        }

        val av = avatars.firstOrNull()
        val appBmp = group.appIcon?.takeIf { !it.isRecycled }
        val alphaInt = (255 * alphaScale).roundToInt().coerceIn(0, 255)

        if (av != null) {
            val dst = RectF(left, centerY - circleSize / 2f, left + circleSize, centerY + circleSize / 2f)
            clipPath.rewind()
            clipPath.addOval(dst, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)
            iconPaint.colorFilter = null
            iconPaint.alpha = alphaInt
            canvas.drawBitmap(av, null, dst, iconPaint)
            canvas.restore()

            if (appBmp != null) {
                val bSz = circleSize * 0.44f
                val bx = dst.right - bSz * 0.35f
                val by = dst.centerY()
                val bDst = RectF(bx - bSz / 2f, by - bSz / 2f, bx + bSz / 2f, by + bSz / 2f)
                fillPaint.clearShadowLayer()
                fillPaint.color = scaleAlpha(palette.surfaceColor, alphaScale)
                canvas.drawCircle(bx, by, bSz / 2f + 1.4f * density, fillPaint)
                clipPath.rewind()
                clipPath.addOval(bDst, Path.Direction.CW)
                canvas.save()
                canvas.clipPath(clipPath)
                canvas.drawBitmap(appBmp, null, bDst, iconPaint)
                canvas.restore()
                return circleSize + bSz * 0.25f
            }
            return circleSize
        }

        val dst = RectF(left, centerY - circleSize / 2f, left + circleSize, centerY + circleSize / 2f)
        if (appBmp != null && config.notificationColoredIcons) {
            clipPath.rewind()
            clipPath.addOval(dst, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)
            iconPaint.colorFilter = null
            iconPaint.alpha = alphaInt
            canvas.drawBitmap(appBmp, null, dst, iconPaint)
            canvas.restore()
            return circleSize
        }

        val gCol = if (palette.glowColor != 0) palette.glowColor else palette.accentColor
        val c1 = Color.argb((210 * alphaScale).roundToInt(), ((Color.red(gCol) + 255) / 2), ((Color.green(gCol) + 255) / 2), ((Color.blue(gCol) + 255) / 2))
        val c2 = Color.argb((210 * alphaScale).roundToInt(), Color.red(gCol), Color.green(gCol), Color.blue(gCol))
        fillPaint.clearShadowLayer()
        fillPaint.shader = LinearGradient(dst.left, dst.top, dst.right, dst.bottom, c1, c2, Shader.TileMode.CLAMP)
        canvas.drawCircle(dst.centerX(), dst.centerY(), circleSize / 2f, fillPaint)
        fillPaint.shader = null
        badgeTextPaint.textSize = (circleSize * 0.34f)
        badgeTextPaint.textAlign = Paint.Align.CENTER
        badgeTextPaint.color = scaleAlpha(Color.WHITE, alphaScale)
        val mono = extractMonogram(group.primaryTitle, group.appName)
        val my = dst.centerY() - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f
        canvas.drawText(mono, dst.centerX(), my, badgeTextPaint)
        return circleSize
    }

    private fun hasMeaningfulSideAction(action: LockNotifAction?): Boolean {
        if (action == null) return false
        if (action.hasRemoteInput) return true
        val t = action.title.lowercase()
        return t.contains("reply") || t.contains("pause") || t.contains("stop") ||
            t.contains("play") || t.contains("read") || t.contains("done") ||
            t.contains("archive") || t.contains("call")
    }

    private fun drawDetachedActionCircleGlyph(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        size: Float,
        action: LockNotifAction?,
        tint: Int,
        density: Float
    ) {
        val u = size / 24f
        glyphStrokePaint.clearShadowLayer()
        glyphStrokePaint.color = tint
        glyphStrokePaint.strokeWidth = 1.75f * density
        val title = action?.title?.lowercase().orEmpty()
        canvas.save()
        canvas.translate(cx - size / 2f, cy - size / 2f)
        when {
            action != null && (action.hasRemoteInput || title.contains("reply")) -> {
                val p = Path().apply {
                    moveTo(9f * u, 9f * u); lineTo(5f * u, 13f * u); lineTo(9f * u, 17f * u)
                    moveTo(5f * u, 13f * u); lineTo(15.5f * u, 13f * u)
                    cubicTo(18.5f * u, 13f * u, 19.5f * u, 15.2f * u, 19.5f * u, 18f * u)
                }
                canvas.drawPath(p, glyphStrokePaint)
            }
            action != null && (title.contains("pause") || title.contains("stop")) -> {
                canvas.drawLine(9.5f * u, 7f * u, 9.5f * u, 17f * u, glyphStrokePaint)
                canvas.drawLine(14.5f * u, 7f * u, 14.5f * u, 17f * u, glyphStrokePaint)
            }
            action != null && title.contains("play") -> {
                val p = Path().apply {
                    moveTo(8.5f * u, 6.5f * u); lineTo(17.5f * u, 12f * u); lineTo(8.5f * u, 17.5f * u); close()
                }
                canvas.drawPath(p, glyphStrokePaint)
            }
            action != null && (title.contains("read") || title.contains("done")) -> {
                val p = Path().apply {
                    moveTo(5.5f * u, 12.5f * u); lineTo(10f * u, 17f * u); lineTo(18.5f * u, 7.5f * u)
                }
                canvas.drawPath(p, glyphStrokePaint)
            }
            action != null && title.contains("archive") -> {
                canvas.drawRoundRect(5f * u, 6f * u, 19f * u, 10f * u, 1.5f * u, 1.5f * u, glyphStrokePaint)
                canvas.drawRoundRect(6.2f * u, 10f * u, 17.8f * u, 18f * u, 1.5f * u, 1.5f * u, glyphStrokePaint)
            }
            else -> {
                val p = Path().apply {
                    moveTo(7.5f * u, 9.5f * u); lineTo(12f * u, 14.5f * u); lineTo(16.5f * u, 9.5f * u)
                }
                canvas.drawPath(p, glyphStrokePaint)
            }
        }
        canvas.restore()
    }

    private fun drawAiryDetachedGlassSurface(
        canvas: Canvas,
        path: Path,
        bounds: RectF,
        palette: ResolvedPalette,
        frostBitmap: Bitmap?,
        frostMatrix: Matrix?,
        alphaScale: Float,
        density: Float,
        dxShift: Float = 0f,
        isPressed: Boolean = false
    ) {
        val alphaInt = (alphaScale.coerceIn(0f, 1f) * 255).roundToInt().coerceIn(0, 255)
        if (alphaInt <= 2) return
        if (palette.frostActive && frostBitmap != null && !frostBitmap.isRecycled && frostMatrix != null) {
            canvas.save()
            canvas.clipPath(path)
            if (dxShift != 0f) canvas.translate(-dxShift, 0f)
            iconPaint.colorFilter = null
            iconPaint.alpha = alphaInt
            canvas.drawBitmap(frostBitmap, frostMatrix, iconPaint)
            if (dxShift != 0f) canvas.translate(dxShift, 0f)
            fillPaint.shader = null
            val washAlpha = if (palette.isLightWallpaper) (if (isPressed) 115 else 78) else (if (isPressed) 90 else 58)
            fillPaint.color = scaleAlpha(Color.argb(washAlpha, 255, 255, 255), alphaScale)
            canvas.drawRect(bounds, fillPaint)
            canvas.restore()
        } else {
            fillPaint.shader = null
            val washAlpha = if (palette.isLightWallpaper) (if (isPressed) 160 else 125) else (if (isPressed) 110 else 78)
            fillPaint.color = scaleAlpha(Color.argb(washAlpha, 255, 255, 255), alphaScale)
            canvas.drawPath(path, fillPaint)
        }
        borderStrokePaint.strokeWidth = 0.95f * density
        borderStrokePaint.shader = LinearGradient(
            bounds.left, bounds.top, bounds.left, bounds.bottom,
            intArrayOf(
                Color.argb((alphaInt * 0.56f).roundToInt(), 255, 255, 255),
                Color.argb((alphaInt * 0.16f).roundToInt(), 255, 255, 255)
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(path, borderStrokePaint)
        borderStrokePaint.shader = null
    }

    private fun drawSingleFluidPillRow(
        canvas: Canvas,
        group: LockNotifAppGroup,
        config: LockscreenConfig,
        screenW: Float,
        centerX: Float,
        topY: Float,
        pillH: Float,
        density: Float,
        nowMillis: Long,
        palette: ResolvedPalette,
        frostBitmap: Bitmap?,
        frostMatrix: Matrix?,
        expandP: Float,
        dx: Float,
        alphaScale: Float,
        entryShiftY: Float,
        entryScale: Float,
        pressedTarget: NotificationHitTarget?,
        pressScale: Float,
        targets: MutableList<NotificationHitTarget>,
        totalBounds: RectF,
        stackCenterX: Float = screenW / 2f,
        stackW: Float = (screenW - 2f * NotificationThemeSpec.CARD_SIDE_PADDING_DP * density),
        alignRatio: Float = 0.5f
    ) {
        val sidePad = NotificationThemeSpec.CARD_SIDE_PADDING_DP * density
        val columnLeft = sidePad
        val columnRight = (screenW - sidePad).coerceAtLeast(columnLeft + 180f * density)
        val maxRowW = columnRight - columnLeft
        val pMorph = expandP.coerceIn(0f, 1f)

        val lead = group.items.firstOrNull()
        val quickAction = if (config.notificationShowActions && lead != null && !lead.isRedacted) {
            lead.actions.firstOrNull { hasMeaningfulSideAction(it) }
        } else null
        val showSideBubble = quickAction != null && pMorph < 0.35f
        val bubbleDia = 48f * density
        val bubbleGap = 8f * density
        val maxPillW = if (quickAction != null) (maxRowW - bubbleDia - bubbleGap) else maxRowW

        val cleanTitle = cleanDisplayText(group.primaryTitle)
        val cleanText = cleanDisplayText(group.primaryText)
        val headline = if (group.isRedacted) {
            group.appName
        } else if (cleanTitle.isNotBlank() && cleanText.isNotBlank() &&
            !cleanTitle.equals(cleanText, ignoreCase = true) && cleanText.length <= 24
        ) {
            "$cleanTitle · $cleanText"
        } else {
            cleanTitle.ifBlank { cleanText }.ifBlank { group.appName }
        }

        val chrono = lead?.let { formatChronometerText(it, nowMillis) }
        val metaText = chrono ?: formatClockTime(group.latestPostTimeMs)

        fluidTitlePaint.textSize = 14.2f * density
        metaPaint.textSize = 11.2f * density
        val titleTextW = fluidTitlePaint.measureText(headline)
        val metaTextW = metaPaint.measureText(metaText)
        
        val padStart = 6f * density
        val padEnd = 22f * density
        val iconDia = 36f * density
        val hasVisualIcon = !group.isRedacted && (
            (config.notificationShowAvatars && group.items.any { it.avatarIcon != null }) ||
                group.appIcon != null || group.smallIcon != null
            )
        val iconClusterW = if (hasVisualIcon) {
            val avCount = if (config.notificationShowAvatars) {
                group.items.mapNotNull { it.avatarIcon?.takeIf { b -> !b.isRecycled } }.distinct().take(3).size
            } else 0
            if (avCount >= 2) (iconDia * 0.72f) + (avCount - 1) * (iconDia * 0.72f * 0.56f) + 10f * density
            else iconDia + 10f * density
        } else 8f * density
        
        val desiredPillW = padStart + iconClusterW + max(titleTextW, metaTextW) + padEnd
        val minPillW = (138f * density).coerceAtMost(maxPillW)
        val basePillW = desiredPillW.coerceIn(minPillW, maxPillW)

        val headerTitle = cleanDisplayText(group.appName).ifBlank { group.appName }
        fluidTitlePaint.textSize = 14.2f * density
        metaPaint.textSize = 11.2f * density
        val tabTextW = max(fluidTitlePaint.measureText(headerTitle), metaPaint.measureText(metaText))
        val headerPillW = 5f * density + 32f * density + 9.5f * density + tabTextW + 20f * density
        val targetTabW = headerPillW.coerceIn(104f * density, maxRowW * 0.62f)

        val curW = basePillW + (maxRowW - basePillW) * pMorph
        val curTabW = basePillW + (targetTabW - basePillW) * pMorph
        val shapeT = M3NotifPhysicsMath.windowedProgress(pMorph, 0.04f, 0.90f)
        val tabH = 48f * density - (6f * density * shapeT)
        val neckGap = -2.0f * density * shapeT
        val extraBodyH = (pillH - 48f * density).coerceAtLeast(0f)

        val totalRowOccupiedW = curW + (if (showSideBubble) bubbleDia + bubbleGap else 0f)
        val pillLeft = if (pMorph > 0.05f) {
            columnLeft
        } else {
            val minLeft = columnLeft
            val maxLeft = columnRight - totalRowOccupiedW
            val anchorLeft = stackCenterX - (stackW / 2f)
            val centeredLeft = stackCenterX - (totalRowOccupiedW / 2f)
            val leftAligned = anchorLeft
            val rightAligned = anchorLeft + stackW - totalRowOccupiedW

            val resolved = when {
                alignRatio < 0.35f -> leftAligned + (centeredLeft - leftAligned) * (alignRatio / 0.35f)
                alignRatio > 0.65f -> centeredLeft + (rightAligned - centeredLeft) * ((alignRatio - 0.65f) / 0.35f)
                else -> centeredLeft
            }
            resolved.coerceIn(minLeft, maxLeft.coerceAtLeast(minLeft))
        }
        val cardRect = RectF(pillLeft, topY, pillLeft + curW, topY + pillH)
        val rowFullBounds = if (showSideBubble) {
            RectF(pillLeft, topY, max(pillLeft + curW, pillLeft + basePillW + bubbleGap + bubbleDia), topY + pillH)
        } else cardRect

        if (totalBounds.isEmpty) totalBounds.set(rowFullBounds) else totalBounds.union(rowFullBounds)

        val swipeFrac = if (group.isClearable && dx != 0f) (abs(dx) / (maxRowW * 0.72f)).coerceIn(0f, 1f) else 0f
        val effectiveAlpha = (alphaScale * (1f - swipeFrac * 0.88f)).coerceIn(0f, 1f)
        val isPressed = pressedTarget?.kind == NotificationHitKind.GROUP_CARD && pressedTarget.groupId == group.groupId
        val totalScale = entryScale * (1f - 0.025f * swipeFrac) * (if (isPressed) pressScale else 1f)

        val shapePath = Path()
        if (shapeT < 0.05f || extraBodyH < 10f * density) {
            val r = min(pillH, curW) / 2f
            shapePath.addRoundRect(cardRect, r, r, Path.Direction.CW)
        } else {
            buildConnectedLiquidSteppedPath(
                outPath = shapePath,
                cardLeft = cardRect.left,
                cardTop = cardRect.top,
                cardRight = cardRect.right,
                cardBottom = cardRect.bottom,
                tabW = curTabW,
                tabH = tabH,
                neckGap = neckGap,
                leftPinch = 4.0f * density * shapeT,
                rightPinch = 4.0f * density * shapeT,
                bodyCornerR = 26f * density,
                filletR = 3.6f * density * shapeT
            )
        }

        canvas.save()
        if (dx != 0f || entryShiftY != 0f) canvas.translate(dx, entryShiftY)
        if (totalScale != 1f) canvas.scale(totalScale, totalScale, cardRect.centerX(), cardRect.centerY())

        if (palette.isLightWallpaper && palette.frostActive && effectiveAlpha > 0.35f) {
            fillPaint.clearShadowLayer()
            fillPaint.shader = null
            fillPaint.color = Color.argb((effectiveAlpha * 28f).roundToInt(), 255, 255, 255)
            fillPaint.setShadowLayer(14f * density, 0f, 0f, Color.argb((effectiveAlpha * 56f).roundToInt(), 255, 255, 255))
            canvas.drawPath(shapePath, fillPaint)
            fillPaint.clearShadowLayer()
        }

        drawFluidPathSurface(canvas, shapePath, cardRect, palette, frostBitmap, frostMatrix, effectiveAlpha, density, dxShift = dx, isPressed = isPressed)

        val collapsedIconCy = cardRect.top + (48f * density) / 2f
        val pillFade = (1f - M3NotifPhysicsMath.windowedProgress(pMorph, 0.0f, 0.35f)) * effectiveAlpha
        if (pillFade > 0.02f) {
            var textLeft = cardRect.left + 18f * density
            if (hasVisualIcon) {
                val drawnClusterW = drawFluidAvatarCluster(
                    canvas = canvas,
                    group = group,
                    left = cardRect.left + padStart,
                    centerY = collapsedIconCy,
                    circleSize = iconDia,
                    config = config,
                    palette = palette,
                    alphaScale = pillFade,
                    density = density
                )
                textLeft = cardRect.left + padStart + drawnClusterW + 10f * density
            }
            val textMaxW = (cardRect.right - padEnd - textLeft).coerceAtLeast(48f * density)
            metaPaint.textSize = 11.2f * density
            metaPaint.color = scaleAlpha(if (chrono != null) palette.accentColor else palette.mutedInk, pillFade)
            canvas.drawText(metaText, textLeft, cardRect.top + 19f * density, metaPaint)

            fluidTitlePaint.textSize = 14.2f * density
            fluidTitlePaint.color = scaleAlpha(palette.primaryInk, pillFade)
            val ellipHeadline = TextUtils.ellipsize(headline, fluidTitlePaint, textMaxW, TextUtils.TruncateAt.END).toString()
            canvas.drawText(ellipHeadline, textLeft, cardRect.top + 36.5f * density, fluidTitlePaint)

            if (lead?.hasProgress == true) {
                drawProgressBar(canvas, lead, group, textLeft, cardRect.top + pillH - 8f * density, cardRect.right - padEnd, density, nowMillis, palette, pillFade)
            }
        }

        val steppedFade = M3NotifPhysicsMath.windowedProgress(pMorph, 0.20f, 0.85f) * effectiveAlpha
        if (steppedFade > 0.02f) {
            canvas.save()
            canvas.clipPath(shapePath)
            drawSteppedGlassContents(
                canvas = canvas,
                group = group,
                config = config,
                cardRect = cardRect,
                tabW = curTabW,
                tabH = tabH,
                neckGap = neckGap,
                density = density,
                nowMillis = nowMillis,
                palette = palette,
                effAlpha = steppedFade,
                dx = dx,
                pressedTarget = pressedTarget,
                targets = targets
            )
            canvas.restore()
        }

        if (showSideBubble && quickAction != null) {
            val bLeft = cardRect.left + basePillW + bubbleGap
            val bCy = cardRect.top + (48f * density) / 2f
            val bRect = RectF(bLeft, bCy - bubbleDia / 2f, bLeft + bubbleDia, bCy + bubbleDia / 2f)
            val isBubblePressed = pressedTarget?.groupId == group.groupId && pressedTarget.kind == NotificationHitKind.ACTION_PILL
            val bubbleAlpha = effectiveAlpha * (1f - M3NotifPhysicsMath.windowedProgress(pMorph, 0.0f, 0.30f))
            if (bubbleAlpha > 0.02f) {
                val bPath = Path().apply { addOval(bRect, Path.Direction.CW) }
                drawAiryDetachedGlassSurface(canvas, bPath, bRect, palette, frostBitmap, frostMatrix, bubbleAlpha, density, dxShift = dx, isPressed = isBubblePressed)
                drawDetachedActionCircleGlyph(
                    canvas = canvas,
                    cx = bRect.centerX(),
                    cy = bRect.centerY(),
                    size = 18.5f * density,
                    action = quickAction,
                    tint = scaleAlpha(Color.WHITE, bubbleAlpha),
                    density = density
                )
                if (dx == 0f) {
                    val actIdx = lead!!.actions.indexOf(quickAction).coerceAtLeast(0)
                    targets.add(NotificationHitTarget(NotificationHitKind.ACTION_PILL, bRect, group.groupId, 0, actIdx, choiceIndex = -1))
                }
            }
        }

        canvas.restore()
        if (dx == 0f) {
            if (shapeT >= 0.05f && extraBodyH >= 10f * density) {
                val nGap = neckGap
                val tabHit = RectF(cardRect.left, cardRect.top, cardRect.left + curTabW, cardRect.top + tabH + nGap)
                val bodyHit = RectF(cardRect.left, cardRect.top + tabH + nGap, cardRect.right, cardRect.bottom)
                targets.add(NotificationHitTarget(NotificationHitKind.GROUP_CARD, tabHit, groupId = group.groupId))
                targets.add(NotificationHitTarget(NotificationHitKind.GROUP_CARD, bodyHit, groupId = group.groupId))
            } else {
                targets.add(NotificationHitTarget(NotificationHitKind.GROUP_CARD, RectF(cardRect), groupId = group.groupId))
            }
        }
    }

    private fun drawSteppedGlassContents(
        canvas: Canvas,
        group: LockNotifAppGroup,
        config: LockscreenConfig,
        cardRect: RectF,
        tabW: Float,
        tabH: Float,
        neckGap: Float,
        density: Float,
        nowMillis: Long,
        palette: ResolvedPalette,
        effAlpha: Float,
        dx: Float,
        pressedTarget: NotificationHitTarget?,
        targets: MutableList<NotificationHitTarget>
    ) {
        val cardW = cardRect.width()
        val lead = group.items.firstOrNull()
        val headerTitle = cleanDisplayText(group.appName).ifBlank { group.appName }
        val timeStr = lead?.let { formatChronometerText(it, nowMillis) } ?: formatClockTime(group.latestPostTimeMs)
        
        val badgeSz = (tabH - 10f * density).coerceIn(30f * density, 36f * density)
        val tabPad = (tabH - badgeSz) * 0.5f
        val badgeCx = cardRect.left + tabPad + badgeSz / 2f
        val badgeCy = cardRect.top + tabH / 2f
        val av = if (config.notificationShowAvatars && !group.isRedacted) (group.avatarIcon ?: lead?.avatarIcon)?.takeIf { !it.isRecycled } else null
        val appBmp = group.appIcon?.takeIf { !it.isRecycled }
        val tabIcon = av ?: if (config.notificationColoredIcons) appBmp else null
        if (tabIcon != null) {
            val dst = RectF(badgeCx - badgeSz / 2f, badgeCy - badgeSz / 2f, badgeCx + badgeSz / 2f, badgeCy + badgeSz / 2f)
            clipPath.rewind(); clipPath.addOval(dst, Path.Direction.CW)
            canvas.save(); canvas.clipPath(clipPath)
            iconPaint.colorFilter = null; iconPaint.alpha = (255 * effAlpha).roundToInt().coerceIn(0, 255)
            canvas.drawBitmap(tabIcon, null, dst, iconPaint)
            canvas.restore()
        } else {
            val gCol = if (palette.glowColor != 0) palette.glowColor else palette.accentColor
            val c1 = Color.argb((210 * effAlpha).roundToInt(), ((Color.red(gCol) + 255) / 2), ((Color.green(gCol) + 255) / 2), ((Color.blue(gCol) + 255) / 2))
            val c2 = Color.argb((210 * effAlpha).roundToInt(), Color.red(gCol), Color.green(gCol), Color.blue(gCol))
            fillPaint.clearShadowLayer()
            fillPaint.shader = LinearGradient(badgeCx - badgeSz / 2f, badgeCy - badgeSz / 2f, badgeCx + badgeSz / 2f, badgeCy + badgeSz / 2f, c1, c2, Shader.TileMode.CLAMP)
            canvas.drawCircle(badgeCx, badgeCy, badgeSz / 2f, fillPaint)
            fillPaint.shader = null
            badgeTextPaint.textSize = 12f * density
            badgeTextPaint.textAlign = Paint.Align.CENTER
            badgeTextPaint.color = scaleAlpha(Color.WHITE, effAlpha)
            val mono = extractMonogram(group.primaryTitle, group.appName)
            val my = badgeCy - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f
            canvas.drawText(mono, badgeCx, my, badgeTextPaint)
        }

        val tabTextLeft = cardRect.left + tabPad + badgeSz + 9.5f * density
        val tabTextMaxW = (cardRect.left + tabW - 16f * density - tabTextLeft).coerceAtLeast(36f * density)
        metaPaint.textSize = 11.2f * density
        metaPaint.color = scaleAlpha(if (lead?.usesChronometer == true) palette.accentColor else palette.mutedInk, effAlpha)
        canvas.drawText(timeStr, tabTextLeft, badgeCy - 4.0f * density, metaPaint)
        fluidTitlePaint.textSize = 14.2f * density
        fluidTitlePaint.color = scaleAlpha(palette.primaryInk, effAlpha)
        canvas.drawText(TextUtils.ellipsize(headerTitle, fluidTitlePaint, tabTextMaxW, TextUtils.TruncateAt.END).toString(), tabTextLeft, badgeCy + 12.0f * density, fluidTitlePaint)

        val bodyTop = cardRect.top + tabH + neckGap
        val bodyPadH = 18f * density
        val pic = if (!group.isRedacted) (group.pictureBitmap ?: lead?.pictureBitmap)?.takeIf { !it.isRecycled } else null
        val previewW = if (pic != null) (cardW * 0.35f).coerceIn(84f * density, 122f * density) else 0f
        val bodyRight = if (pic != null) (cardRect.right - bodyPadH - previewW - 12f * density) else (cardRect.right - bodyPadH)
        val bodyTextLeft = cardRect.left + bodyPadH

        if (pic != null) {
            val pRect = RectF(cardRect.right - bodyPadH - previewW, bodyTop + 10f * density, cardRect.right - bodyPadH, cardRect.bottom - 14f * density)
            drawCenterCroppedPicture(canvas, pic, pRect, 18f * density, (255 * effAlpha).roundToInt().coerceIn(0, 255))
        }

        val headline = cleanDisplayText(if (group.isRedacted) "Sensitive content hidden" else group.primaryTitle.ifBlank { group.appName })
            .ifBlank { group.appName }
        val subline = cleanDisplayText(if (group.isRedacted) {
            if (group.count > 1) "${group.count} new notifications" else "Unlock to view"
        } else {
            group.primaryText
        })

        var contentY = bodyTop + 12f * density
        val bodyMaxW = (bodyRight - bodyTextLeft).toInt().coerceAtLeast((80f * density).toInt())

        fluidTitlePaint.textSize = 16f * density
        fluidTitlePaint.color = scaleAlpha(palette.primaryInk, effAlpha)
        val titleLayout = StaticLayout.Builder.obtain(headline, 0, headline.length, fluidTitlePaint, bodyMaxW)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.05f)
            .setIncludePad(false)
            .setMaxLines(2)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
        canvas.save()
        canvas.translate(bodyTextLeft, contentY)
        titleLayout.draw(canvas)
        canvas.restore()
        contentY += titleLayout.height

        if (subline.isNotBlank() && !subline.equals(headline, ignoreCase = true)) {
            contentY += 4f * density
            bodyPaint.textSize = 12.8f * density
            bodyPaint.color = scaleAlpha(palette.secondaryInk, effAlpha)
            val subLayout = buildBodyLayout(subline, bodyMaxW, maxLines = 2)
            canvas.save()
            canvas.translate(bodyTextLeft, contentY)
            subLayout.draw(canvas)
            canvas.restore()
            contentY += subLayout.height
        }

        if (lead?.hasProgress == true) {
            contentY += 8f * density
            drawProgressBar(canvas, lead, group, bodyTextLeft, contentY, bodyRight, density, nowMillis, palette, effAlpha)
            contentY += 8f * density
        }

        if (group.count > 1) {
            contentY += 6f * density
            group.items.drop(1).take(2).forEach { msg ->
                bodyPaint.textSize = 12.4f * density
                bodyPaint.color = scaleAlpha(palette.mutedInk, effAlpha)
                val line = if (msg.isRedacted) "Hidden message" else cleanDisplayText("${msg.title}: ${msg.text}").trim(':', ' ')
                canvas.drawText(TextUtils.ellipsize(line, bodyPaint, bodyMaxW.toFloat(), TextUtils.TruncateAt.END).toString(), bodyTextLeft, contentY + 11f * density, bodyPaint)
                contentY += 20f * density
            }
        }

        if (config.notificationShowActions && lead != null && !lead.isRedacted && lead.actions.isNotEmpty()) {
            val actTop = max(contentY + 8f * density, cardRect.bottom - 36f * density)
            val actTargets = drawFluidGlassActionPills(
                canvas, lead.actions, group.groupId, 0,
                bodyTextLeft, bodyRight, actTop, density, palette, effAlpha, pressedTarget
            )
            if (dx == 0f) targets.addAll(actTargets)
        }
    }

    private fun drawFluidGlassActionPills(
        canvas: Canvas,
        actions: List<LockNotifAction>,
        groupId: String,
        messageIdx: Int,
        startX: Float,
        maxRightX: Float,
        topY: Float,
        density: Float,
        palette: ResolvedPalette,
        alphaScale: Float,
        pressedTarget: NotificationHitTarget?
    ): List<NotificationHitTarget> {
        val out = mutableListOf<NotificationHitTarget>()
        val pillH = 27f * density
        val padH = 13f * density
        val gap = 8f * density
        var cx = startX

        fluidTitlePaint.textSize = 11.8f * density
        actions.take(3).forEachIndexed { idx, action ->
            val label = TextUtils.ellipsize(action.title, fluidTitlePaint, 110f * density, TextUtils.TruncateAt.END).toString()
            val labelW = fluidTitlePaint.measureText(label)
            val pillW = labelW + padH * 2f
            if (cx + pillW > maxRightX) return@forEachIndexed

            val pillRect = RectF(cx, topY, cx + pillW, topY + pillH)
            val isPressed = pressedTarget?.kind == NotificationHitKind.ACTION_PILL &&
                pressedTarget.groupId == groupId && pressedTarget.actionIndex == idx && pressedTarget.choiceIndex == -1

            val fillAlpha = if (palette.isLightWallpaper) (if (isPressed) 165 else 120) else (if (isPressed) 74 else 42)
            val rimAlpha = if (palette.isLightWallpaper) (if (isPressed) 220 else 175) else (if (isPressed) 140 else 86)

            fillPaint.clearShadowLayer()
            fillPaint.shader = null
            fillPaint.color = scaleAlpha(Color.argb(fillAlpha, 255, 255, 255), alphaScale)
            canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, fillPaint)

            borderStrokePaint.shader = null
            borderStrokePaint.strokeWidth = 0.85f * density
            borderStrokePaint.color = scaleAlpha(Color.argb(rimAlpha, 255, 255, 255), alphaScale)
            canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, borderStrokePaint)

            fluidTitlePaint.color = scaleAlpha(palette.primaryInk, alphaScale)
            val ty = pillRect.centerY() - (fluidTitlePaint.descent() + fluidTitlePaint.ascent()) / 2f
            canvas.drawText(label, pillRect.left + padH, ty, fluidTitlePaint)

            out.add(NotificationHitTarget(NotificationHitKind.ACTION_PILL, pillRect, groupId, messageIdx, idx, choiceIndex = -1))
            cx += pillW + gap
        }
        return out
    }

    private fun drawCapsulePills(
        canvas: Canvas,
        groups: List<LockNotifAppGroup>,
        config: LockscreenConfig,
        screenW: Float,
        topY: Float,
        maxBottomY: Float,
        density: Float,
        nowMillis: Long,
        palette: ResolvedPalette,
        frostBitmap: Bitmap?,
        frostMatrix: Matrix?,
        expandedGroupId: String?,
        collapsingGroupId: String?,
        expandProgress: Float,
        swipingGroupId: String?,
        swipeOffsetPx: Float,
        dismissingGroupId: String?,
        dismissCollapseScale: Float,
        pressedTarget: NotificationHitTarget?,
        pressScale: Float,
        newGroupIds: Set<String>,
        entryProgress: Float,
        offsetX: Float = 0f
    ): NotificationHitLayout {
        val centerX = screenW / 2f
        val sidePad = NotificationThemeSpec.CARD_SIDE_PADDING_DP * density
        val cardW = (screenW - sidePad * 2f).coerceAtLeast(180f * density)
        val maxCards = config.notificationMaxCards.coerceIn(1, 5)
        val pillGap = 10f * density
        val footerReserve = if (groups.size > maxCards || (groups.size > 1 && groups.any { it.isClearable })) 54f * density else 0f

        val stackW = measureContentWidthPx(groups, config, density, screenW, isPreviewMode = false)
        val maxOffsetSpan = ((screenW - 2f * sidePad - stackW) / 2f).coerceAtLeast(16f * density)
        val stackCenterX = (screenW / 2f) + offsetX.coerceIn(-maxOffsetSpan, maxOffsetSpan)
        val alignRatio = ((stackCenterX - (sidePad + stackW / 2f)) / (screenW - 2f * sidePad - stackW).coerceAtLeast(1f)).coerceIn(0f, 1f)

        val targets = mutableListOf<NotificationHitTarget>()
        val totalBounds = RectF()
        var cursorY = topY
        var renderedCount = 0

        for (group in groups) {
            if (renderedCount >= maxCards) break
            val expP = when (group.groupId) {
                expandedGroupId -> expandProgress.coerceIn(0f, 1f)
                collapsingGroupId -> if (expandedGroupId != null) (1f - expandProgress).coerceIn(0f, 1f) else expandProgress.coerceIn(0f, 1f)
                else -> 0f
            }
            var pillH = measureFluidPillHeightPx(group, config, density, expP, cardW)
            if (group.groupId == dismissingGroupId) {
                cursorY += (pillH + pillGap) * dismissCollapseScale.coerceIn(0f, 1f)
                renderedCount++
                continue
            }
            val avail = maxBottomY - footerReserve - cursorY
            if (cursorY + pillH > maxBottomY - footerReserve) {
                if (renderedCount == 0 && avail >= 48f * density) pillH = avail else break
            }

            val isSwiping = group.groupId == swipingGroupId
            val dx = if (isSwiping) {
                if (group.isClearable) swipeOffsetPx else M3NotifPhysicsMath.rubberBand(swipeOffsetPx, 52f * density)
            } else 0f
            val entrySpatial = if (newGroupIds.contains(group.groupId)) {
                M3NotifPhysicsMath.staggerProgress(entryProgress.coerceIn(0f, 1.05f), renderedCount, min(groups.size, maxCards), spread = 0.24f)
            } else 1f

            drawSingleFluidPillRow(
                canvas = canvas,
                group = group,
                config = config,
                screenW = screenW,
                centerX = centerX,
                topY = cursorY,
                pillH = pillH,
                density = density,
                nowMillis = nowMillis,
                palette = palette,
                frostBitmap = frostBitmap,
                frostMatrix = frostMatrix,
                expandP = expP,
                dx = dx,
                alphaScale = entrySpatial.coerceIn(0f, 1f),
                entryShiftY = (1f - entrySpatial) * (-12f * density),
                entryScale = 0.94f + 0.06f * entrySpatial,
                pressedTarget = pressedTarget,
                pressScale = pressScale,
                targets = targets,
                totalBounds = totalBounds,
                stackCenterX = stackCenterX,
                stackW = stackW,
                alignRatio = alignRatio
            )

            cursorY += pillH + pillGap
            renderedCount++
        }

        appendFooterRow(canvas, groups, renderedCount, cursorY, maxBottomY, screenW, density, palette, frostBitmap, frostMatrix, pressedTarget, totalBounds, targets, customCenterX = stackCenterX)
        return NotificationHitLayout(totalBounds = totalBounds, targets = targets)
    }

    private fun drawFluidStepped(
        canvas: Canvas,
        groups: List<LockNotifAppGroup>,
        config: LockscreenConfig,
        screenW: Float,
        topY: Float,
        maxBottomY: Float,
        density: Float,
        nowMillis: Long,
        palette: ResolvedPalette,
        frostBitmap: Bitmap?,
        frostMatrix: Matrix?,
        expandedGroupId: String?,
        collapsingGroupId: String?,
        expandProgress: Float,
        swipingGroupId: String?,
        swipeOffsetPx: Float,
        dismissingGroupId: String?,
        dismissCollapseScale: Float,
        pressedTarget: NotificationHitTarget?,
        pressScale: Float,
        newGroupIds: Set<String>,
        entryProgress: Float,
        offsetX: Float = 0f
    ): NotificationHitLayout {
        val sidePad = NotificationThemeSpec.CARD_SIDE_PADDING_DP * density
        val cardLeft = sidePad
        val cardRight = (screenW - sidePad).coerceAtLeast(cardLeft + 180f * density)
        val cardW = cardRight - cardLeft
        val centerX = screenW / 2f
        val maxCards = config.notificationMaxCards.coerceIn(1, 5)
        val gap = 10f * density
        val footerReserve = if (groups.size > maxCards || (groups.size > 1 && groups.any { it.isClearable })) 54f * density else 0f

        val targets = mutableListOf<NotificationHitTarget>()
        val totalBounds = RectF()
        var cursorY = topY
        var renderedCount = 0

        for ((idx, group) in groups.withIndex()) {
            if (renderedCount >= maxCards) break
            val expP = when (group.groupId) {
                expandedGroupId -> expandProgress.coerceIn(0f, 1f)
                collapsingGroupId -> if (expandedGroupId != null) (1f - expandProgress).coerceIn(0f, 1f) else expandProgress.coerceIn(0f, 1f)
                else -> 0f
            }

            if (idx > 0) {
                var pillH = measureFluidPillHeightPx(group, config, density, expP, cardW)
                if (group.groupId == dismissingGroupId) {
                    cursorY += (pillH + gap) * dismissCollapseScale.coerceIn(0f, 1f)
                    renderedCount++
                    continue
                }
                val avail = maxBottomY - footerReserve - cursorY
                if (cursorY + pillH > maxBottomY - footerReserve) {
                    if (avail >= 54f * density) pillH = avail else break
                }

                val isSwiping = group.groupId == swipingGroupId
                val dx = if (isSwiping) {
                    if (group.isClearable) swipeOffsetPx else M3NotifPhysicsMath.rubberBand(swipeOffsetPx, 52f * density)
                } else 0f
                val entrySpatial = if (newGroupIds.contains(group.groupId)) {
                    M3NotifPhysicsMath.staggerProgress(entryProgress.coerceIn(0f, 1.05f), renderedCount, min(groups.size, maxCards), spread = 0.24f)
                } else 1f

                val pillStackW = (screenW - 2f * sidePad).coerceAtLeast(180f * density)
                val pillStackCx = (screenW / 2f) + offsetX
                drawSingleFluidPillRow(
                    canvas, group, config, screenW, centerX, cursorY, pillH, density, nowMillis,
                    palette, frostBitmap, frostMatrix, expP, dx, entrySpatial.coerceIn(0f, 1f),
                    (1f - entrySpatial) * (-12f * density), 0.94f + 0.06f * entrySpatial,
                    pressedTarget, pressScale, targets, totalBounds,
                    stackCenterX = pillStackCx, stackW = pillStackW, alignRatio = 0.5f
                )
                cursorY += pillH + gap
                renderedCount++
                continue
            }

            var cardH = measureSteppedCardHeightPx(group, cardW, config, density, expP)
            if (group.groupId == dismissingGroupId) {
                cursorY += (cardH + gap) * dismissCollapseScale.coerceIn(0f, 1f)
                renderedCount++
                continue
            }
            val availForCards = maxBottomY - footerReserve - cursorY
            if (cursorY + cardH > maxBottomY - footerReserve) {
                if (availForCards >= 106f * density) cardH = availForCards else break
            }

            val isSwiping = group.groupId == swipingGroupId
            val dx = if (isSwiping) {
                if (group.isClearable) swipeOffsetPx else M3NotifPhysicsMath.rubberBand(swipeOffsetPx, 52f * density)
            } else 0f
            val entrySpatial = if (newGroupIds.contains(group.groupId)) {
                M3NotifPhysicsMath.staggerProgress(entryProgress.coerceIn(0f, 1.05f), 0, min(groups.size, maxCards), spread = 0.24f)
            } else 1f

            drawSteppedGlassCard(
                canvas = canvas,
                group = group,
                config = config,
                cardLeft = cardLeft,
                cardRight = cardRight,
                topY = cursorY,
                cardH = cardH,
                density = density,
                nowMillis = nowMillis,
                palette = palette,
                frostBitmap = frostBitmap,
                frostMatrix = frostMatrix,
                expP = expP,
                dx = dx,
                alphaScale = entrySpatial.coerceIn(0f, 1f),
                entryShiftY = (1f - entrySpatial) * (-12f * density),
                entryScale = 0.94f + 0.06f * entrySpatial,
                pressedTarget = pressedTarget,
                pressScale = pressScale,
                targets = targets,
                totalBounds = totalBounds
            )

            cursorY += cardH + gap
            renderedCount++
        }

        appendFooterRow(canvas, groups, renderedCount, cursorY, maxBottomY, screenW, density, palette, frostBitmap, frostMatrix, pressedTarget, totalBounds, targets)
        return NotificationHitLayout(totalBounds = totalBounds, targets = targets)
    }

    private fun drawSteppedGlassCard(
        canvas: Canvas,
        group: LockNotifAppGroup,
        config: LockscreenConfig,
        cardLeft: Float,
        cardRight: Float,
        topY: Float,
        cardH: Float,
        density: Float,
        nowMillis: Long,
        palette: ResolvedPalette,
        frostBitmap: Bitmap?,
        frostMatrix: Matrix?,
        expP: Float,
        dx: Float,
        alphaScale: Float,
        entryShiftY: Float,
        entryScale: Float,
        pressedTarget: NotificationHitTarget?,
        pressScale: Float,
        targets: MutableList<NotificationHitTarget>,
        totalBounds: RectF
    ) {
        val cardW = cardRight - cardLeft
        val swipeFrac = if (group.isClearable && dx != 0f) (abs(dx) / (cardW * 0.72f)).coerceIn(0f, 1f) else 0f
        val effAlpha = (alphaScale * (1f - swipeFrac * 0.88f)).coerceIn(0f, 1f)
        val cardRect = RectF(cardLeft, topY, cardRight, topY + cardH)
        if (totalBounds.isEmpty) totalBounds.set(cardRect) else totalBounds.union(cardRect)

        val lead = group.items.firstOrNull()
        val tabH = 42f * density
        val neckGap = -2.0f * density
        val headerTitle = cleanDisplayText(group.appName).ifBlank { group.appName }
        val timeStr = lead?.let { formatChronometerText(it, nowMillis) } ?: formatClockTime(group.latestPostTimeMs)

        fluidTitlePaint.textSize = 14.2f * density
        metaPaint.textSize = 11.2f * density
        val tabTextW = max(fluidTitlePaint.measureText(headerTitle), metaPaint.measureText(timeStr))
        val tabW = (5f * density + 32f * density + 9.5f * density + tabTextW + 20f * density)
            .coerceIn(104f * density, cardW * 0.62f)

        val isPressed = pressedTarget?.kind == NotificationHitKind.GROUP_CARD && pressedTarget.groupId == group.groupId
        val totalScale = entryScale * (1f - 0.025f * swipeFrac) * (if (isPressed) pressScale else 1f)

        val steppedPath = Path()
        buildConnectedLiquidSteppedPath(
            outPath = steppedPath,
            cardLeft = cardRect.left,
            cardTop = cardRect.top,
            cardRight = cardRect.right,
            cardBottom = cardRect.bottom,
            tabW = tabW,
            tabH = tabH,
            neckGap = neckGap,
            leftPinch = 4.0f * density,
            rightPinch = 4.0f * density,
            bodyCornerR = 26f * density,
            filletR = 3.6f * density
        )

        canvas.save()
        if (dx != 0f || entryShiftY != 0f) canvas.translate(dx, entryShiftY)
        if (totalScale != 1f) canvas.scale(totalScale, totalScale, cardRect.centerX(), cardRect.centerY())

        drawFluidPathSurface(canvas, steppedPath, cardRect, palette, frostBitmap, frostMatrix, effAlpha, density, dxShift = dx, isPressed = isPressed)
        drawSteppedGlassContents(
            canvas = canvas,
            group = group,
            config = config,
            cardRect = cardRect,
            tabW = tabW,
            tabH = tabH,
            neckGap = neckGap,
            density = density,
            nowMillis = nowMillis,
            palette = palette,
            effAlpha = effAlpha,
            dx = dx,
            pressedTarget = pressedTarget,
            targets = targets
        )

        canvas.restore()
        if (dx == 0f) {
            val tabHit = RectF(cardRect.left, cardRect.top, cardRect.left + tabW, cardRect.top + tabH + neckGap)
            val bodyHit = RectF(cardRect.left, cardRect.top + tabH + neckGap, cardRect.right, cardRect.bottom)
            targets.add(NotificationHitTarget(NotificationHitKind.GROUP_CARD, tabHit, groupId = group.groupId))
            targets.add(NotificationHitTarget(NotificationHitKind.GROUP_CARD, bodyHit, groupId = group.groupId))
        }
    }

    private fun drawFooterFluidSurface(
        canvas: Canvas,
        rect: RectF,
        cornerR: Float,
        palette: ResolvedPalette,
        frostBitmap: Bitmap?,
        frostMatrix: Matrix?,
        density: Float,
        isPressed: Boolean
    ) {
        val fPath = Path().apply { addRoundRect(rect, cornerR, cornerR, Path.Direction.CW) }
        if (palette.isLightWallpaper && palette.frostActive) {
            fillPaint.clearShadowLayer()
            fillPaint.shader = null
            fillPaint.color = Color.argb(24, 255, 255, 255)
            fillPaint.setShadowLayer(12f * density, 0f, 2f * density, Color.argb(48, 255, 255, 255))
            canvas.drawPath(fPath, fillPaint)
            fillPaint.clearShadowLayer()
        } else if (Color.alpha(palette.shadowColor) > 0) {
            fillPaint.color = Color.argb(14, 0, 0, 0)
            fillPaint.setShadowLayer(12f * density, 0f, 3f * density, palette.shadowColor)
            canvas.drawPath(fPath, fillPaint)
            fillPaint.clearShadowLayer()
        }

        if (palette.frostActive && frostBitmap != null && !frostBitmap.isRecycled && frostMatrix != null) {
            canvas.save()
            canvas.clipPath(fPath)
            iconPaint.colorFilter = null
            iconPaint.alpha = 248
            canvas.drawBitmap(frostBitmap, frostMatrix, iconPaint)
            fillPaint.shader = null
            val washA = if (palette.isLightWallpaper) (if (isPressed) 198 else 160) else (if (isPressed) 136 else 102)
            fillPaint.color = Color.argb(washA, Color.red(palette.surfaceColor), Color.green(palette.surfaceColor), Color.blue(palette.surfaceColor))
            canvas.drawRect(rect, fillPaint)
            val sheenA = if (palette.isLightWallpaper) 70 else 36
            fillPaint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.bottom,
                intArrayOf(Color.argb(sheenA, 255, 255, 255), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawRect(rect, fillPaint)
            fillPaint.shader = null
            canvas.restore()
        } else {
            fillPaint.shader = null
            val solidA = if (palette.isLightWallpaper) (if (isPressed) 235 else 214) else (if (isPressed) 225 else 205)
            fillPaint.color = Color.argb(solidA, Color.red(palette.surfaceColor), Color.green(palette.surfaceColor), Color.blue(palette.surfaceColor))
            canvas.drawPath(fPath, fillPaint)
        }
        borderStrokePaint.strokeWidth = 1.0f * density
        val rimTop = if (palette.isLightWallpaper) 185 else 105
        val rimBot = if (palette.isLightWallpaper) 60 else 32
        borderStrokePaint.shader = LinearGradient(
            rect.left, rect.top, rect.left, rect.bottom,
            intArrayOf(Color.argb(rimTop, 255, 255, 255), Color.argb(rimBot, 255, 255, 255)),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawPath(fPath, borderStrokePaint)
        borderStrokePaint.shader = null
    }

    private fun appendFooterRow(
        canvas: Canvas,
        groups: List<LockNotifAppGroup>,
        renderedCount: Int,
        cursorY: Float,
        maxBottomY: Float,
        screenW: Float,
        density: Float,
        palette: ResolvedPalette,
        frostBitmap: Bitmap?,
        frostMatrix: Matrix?,
        pressedTarget: NotificationHitTarget?,
        totalBounds: RectF,
        targets: MutableList<NotificationHitTarget>,
        customCenterX: Float? = null
    ) {
        val remainingGroups = if (renderedCount < groups.size) groups.drop(renderedCount) else emptyList()
        val remainingApps = remainingGroups.size
        val showClearAll = groups.size > 1 && groups.any { it.isClearable }
        val pillH = 42f * density
        val rowY = cursorY + 2f * density
        if ((remainingApps > 0 || showClearAll) && rowY + pillH <= maxBottomY) {
            val pillGap = 10f * density
            fluidTitlePaint.textSize = 13.2f * density

            val moreIcons = remainingGroups.take(3)
            val miniIconSz = 22f * density
            val miniStep = 12f * density
            val moreClusterW = if (moreIcons.isNotEmpty()) miniIconSz + (moreIcons.size - 1) * miniStep else 0f
            val moreLabel = if (remainingApps > 0) "+$remainingApps more" else null
            val morePadStart = 10f * density
            val morePadEnd = 16f * density
            val moreW = if (moreLabel != null) {
                morePadStart + moreClusterW + (if (moreClusterW > 0f) 8f * density else 0f) + fluidTitlePaint.measureText(moreLabel) + morePadEnd
            } else 0f

            val clearLabel = if (showClearAll) "Clear all" else null
            val wellSz = 28f * density
            val clearPadStart = (pillH - wellSz) * 0.5f
            val clearPadEnd = 16f * density
            val clearW = if (clearLabel != null) {
                clearPadStart + wellSz + 8f * density + fluidTitlePaint.measureText(clearLabel) + clearPadEnd
            } else 0f

            val totalRowW = moreW + clearW + if (moreLabel != null && clearLabel != null) pillGap else 0f
            val targetRowCx = customCenterX ?: (screenW / 2f)
            var px = targetRowCx - (totalRowW / 2f)

            if (moreLabel != null) {
                val moreRect = RectF(px, rowY, px + moreW, rowY + pillH)
                val isMorePressed = pressedTarget?.kind == NotificationHitKind.ICONS_CONTAINER
                canvas.save()
                if (isMorePressed) canvas.scale(0.95f, 0.95f, moreRect.centerX(), moreRect.centerY())
                drawFooterFluidSurface(canvas, moreRect, pillH / 2f, palette, frostBitmap, frostMatrix, density, isMorePressed)

                val clusterLeft = moreRect.left + morePadStart
                val cy = moreRect.centerY()
                moreIcons.forEachIndexed { idx, ov ->
                    val cx = clusterLeft + miniIconSz / 2f + idx * miniStep
                    val dst = RectF(cx - miniIconSz / 2f, cy - miniIconSz / 2f, cx + miniIconSz / 2f, cy + miniIconSz / 2f)
                    fillPaint.clearShadowLayer()
                    fillPaint.shader = null
                    fillPaint.color = Color.argb(if (palette.isLightWallpaper) 220 else 160, Color.red(palette.surfaceColor), Color.green(palette.surfaceColor), Color.blue(palette.surfaceColor))
                    canvas.drawCircle(cx, cy, miniIconSz / 2f + 1.4f * density, fillPaint)

                    val bmp = ov.appIcon?.takeIf { !it.isRecycled }
                    if (bmp != null) {
                        clipPath.rewind(); clipPath.addOval(dst, Path.Direction.CW)
                        canvas.save(); canvas.clipPath(clipPath)
                        iconPaint.colorFilter = null; iconPaint.alpha = 255
                        canvas.drawBitmap(bmp, null, dst, iconPaint)
                        canvas.restore()
                    } else {
                        fillPaint.color = if (ov.accentColor != 0 && ov.accentColor != Color.WHITE) ov.accentColor else palette.accentColor
                        canvas.drawCircle(cx, cy, miniIconSz / 2f, fillPaint)
                        drawMonochromeAppGlyph(canvas, ov, dst.left + 4f * density, dst.top + 4f * density, miniIconSz - 8f * density, Color.WHITE, density, Color.TRANSPARENT)
                    }
                }

                fluidTitlePaint.color = palette.primaryInk
                val textX = clusterLeft + moreClusterW + (if (moreClusterW > 0f) 8f * density else 0f)
                val ty = moreRect.centerY() - (fluidTitlePaint.descent() + fluidTitlePaint.ascent()) / 2f
                canvas.drawText(moreLabel, textX, ty, fluidTitlePaint)
                canvas.restore()
                totalBounds.union(moreRect)
                targets.add(NotificationHitTarget(NotificationHitKind.ICONS_CONTAINER, moreRect))
                px += moreW + pillGap
            }

            if (clearLabel != null) {
                val clearRect = RectF(px, rowY, px + clearW, rowY + pillH)
                val isClearPressed = pressedTarget?.kind == NotificationHitKind.CLEAR_ALL
                canvas.save()
                if (isClearPressed) canvas.scale(0.95f, 0.95f, clearRect.centerX(), clearRect.centerY())
                drawFooterFluidSurface(canvas, clearRect, pillH / 2f, palette, frostBitmap, frostMatrix, density, isClearPressed)
                
                val wellCx = clearRect.left + clearPadStart + wellSz / 2f
                val wellCy = clearRect.centerY()
                fillPaint.clearShadowLayer()
                fillPaint.shader = null
                fillPaint.color = if (palette.isLightWallpaper) {
                    Color.argb(120, 255, 255, 255)
                } else {
                    Color.argb(38, 255, 255, 255)
                }
                canvas.drawCircle(wellCx, wellCy, wellSz / 2f, fillPaint)
                
                val glyphSz = 14f * density
                val u = glyphSz / 24f
                glyphStrokePaint.clearShadowLayer()
                glyphStrokePaint.color = palette.primaryInk
                glyphStrokePaint.strokeWidth = 1.85f * density
                canvas.save()
                canvas.translate(wellCx - glyphSz / 2f, wellCy - glyphSz / 2f)
                canvas.drawLine(5f * u, 7f * u, 19f * u, 7f * u, glyphStrokePaint)
                canvas.drawLine(7f * u, 12f * u, 17f * u, 12f * u, glyphStrokePaint)
                canvas.drawLine(9.5f * u, 17f * u, 14.5f * u, 17f * u, glyphStrokePaint)
                canvas.restore()

                fluidTitlePaint.color = palette.primaryInk
                val textX = clearRect.left + clearPadStart + wellSz + 8f * density
                val ty = clearRect.centerY() - (fluidTitlePaint.descent() + fluidTitlePaint.ascent()) / 2f
                canvas.drawText(clearLabel, textX, ty, fluidTitlePaint)
                canvas.restore()
                totalBounds.union(clearRect)
                targets.add(NotificationHitTarget(NotificationHitKind.CLEAR_ALL, clearRect))
            }
        }
    }

    private fun drawProgressBar(
        canvas: Canvas,
        msg: LockNotifMessage,
        group: LockNotifAppGroup,
        left: Float,
        topY: Float,
        right: Float,
        density: Float,
        nowMillis: Long,
        palette: ResolvedPalette,
        alphaScale: Float
    ) {
        val barH = 4.8f * density
        val trackW = (right - left).coerceAtLeast(40f * density)
        scratchRect.set(left, topY, left + trackW, topY + barH)
        fillPaint.clearShadowLayer()
        fillPaint.color = scaleAlpha(palette.badgeBg, alphaScale)
        canvas.drawRoundRect(scratchRect, barH / 2f, barH / 2f, fillPaint)

        val barColor = if (group.accentColor != 0 && group.accentColor != Color.WHITE && group.accentColor != Color.BLACK) {
            scaleAlpha(group.accentColor, alphaScale)
        } else {
            scaleAlpha(palette.accentColor, alphaScale)
        }
        fillPaint.color = barColor
        fillPaint.setShadowLayer(6f * density, 0f, 0f, scaleAlpha(barColor, 0.45f))

        if (msg.progressIndeterminate) {
            val phase = ((nowMillis % 1600L) / 1600f)
            val wave = (1f - kotlin.math.cos(phase * Math.PI * 2.0).toFloat()) * 0.5f
            val segW = trackW * 0.34f
            val startX = left + (trackW - segW) * wave
            scratchRect2.set(startX, topY, (startX + segW).coerceAtMost(right), topY + barH)
            canvas.drawRoundRect(scratchRect2, barH / 2f, barH / 2f, fillPaint)
        } else {
            val frac = (msg.progress.toFloat() / msg.progressMax.coerceAtLeast(1)).coerceIn(0f, 1f)
            val fillW = max(barH, trackW * frac)
            scratchRect2.set(left, topY, (left + fillW).coerceAtMost(right), topY + barH)
            canvas.drawRoundRect(scratchRect2, barH / 2f, barH / 2f, fillPaint)
        }
        fillPaint.clearShadowLayer()
    }

    private fun drawActionPills(
        canvas: Canvas,
        actions: List<LockNotifAction>,
        groupId: String,
        messageIdx: Int,
        startX: Float,
        maxRightX: Float,
        topY: Float,
        density: Float,
        palette: ResolvedPalette,
        alphaScale: Float,
        pressedTarget: NotificationHitTarget? = null,
        drawSmartChoices: Boolean = false
    ): List<NotificationHitTarget> {
        val out = mutableListOf<NotificationHitTarget>()
        val pillH = 26f * density
        val padH = 12f * density
        val gap = 8f * density
        var cx = startX

        badgeTextPaint.textSize = 11.5f * density
        badgeTextPaint.textAlign = Paint.Align.LEFT

        actions.take(3).forEachIndexed { idx, action ->
            val label = TextUtils.ellipsize(action.title, badgeTextPaint, 110f * density, TextUtils.TruncateAt.END).toString()
            val labelW = badgeTextPaint.measureText(label)
            val pillW = labelW + padH * 2f
            if (cx + pillW > maxRightX) return@forEachIndexed

            val pillRect = RectF(cx, topY, cx + pillW, topY + pillH)
            val isPressed = pressedTarget?.kind == NotificationHitKind.ACTION_PILL &&
                pressedTarget.groupId == groupId && pressedTarget.actionIndex == idx && pressedTarget.choiceIndex == -1

            fillPaint.clearShadowLayer()
            val tintBase = Color.argb((if (isPressed) 62 else 36), Color.red(palette.accentColor), Color.green(palette.accentColor), Color.blue(palette.accentColor))
            fillPaint.color = scaleAlpha(tintBase, alphaScale)
            canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, fillPaint)

            borderStrokePaint.shader = null
            borderStrokePaint.strokeWidth = 0.75f * density
            borderStrokePaint.color = scaleAlpha(Color.argb(if (isPressed) 140 else 75, Color.red(palette.accentColor), Color.green(palette.accentColor), Color.blue(palette.accentColor)), alphaScale)
            canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, borderStrokePaint)

            badgeTextPaint.color = scaleAlpha(palette.primaryInk, alphaScale)
            val ty = pillRect.centerY() - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f
            canvas.drawText(label, pillRect.left + padH, ty, badgeTextPaint)

            out.add(NotificationHitTarget(NotificationHitKind.ACTION_PILL, pillRect, groupId, messageIdx, idx, choiceIndex = -1))
            cx += pillW + gap
        }

        if (drawSmartChoices) {
            val replyIdx = actions.indexOfFirst { it.hasRemoteInput && it.smartChoices.isNotEmpty() }
            if (replyIdx >= 0) {
                val choices = actions[replyIdx].smartChoices.take(3)
                val row2Y = topY + pillH + 6f * density
                val chipH = 23f * density
                var rx = startX
                badgeTextPaint.textSize = 11f * density
                choices.forEachIndexed { cIdx, choice ->
                    val label = TextUtils.ellipsize(choice, badgeTextPaint, 108f * density, TextUtils.TruncateAt.END).toString()
                    val cw = badgeTextPaint.measureText(label) + 20f * density
                    if (rx + cw > maxRightX) return@forEachIndexed
                    val cRect = RectF(rx, row2Y, rx + cw, row2Y + chipH)
                    val isPressed = pressedTarget?.kind == NotificationHitKind.ACTION_PILL &&
                        pressedTarget.groupId == groupId && pressedTarget.actionIndex == replyIdx && pressedTarget.choiceIndex == cIdx

                    fillPaint.clearShadowLayer()
                    fillPaint.color = scaleAlpha(if (isPressed) palette.accentColor else palette.badgeBg, alphaScale)
                    canvas.drawRoundRect(cRect, chipH / 2f, chipH / 2f, fillPaint)

                    badgeTextPaint.color = scaleAlpha(palette.primaryInk, alphaScale)
                    val ty = cRect.centerY() - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f
                    canvas.drawText(label, cRect.left + 10f * density, ty, badgeTextPaint)

                    out.add(NotificationHitTarget(NotificationHitKind.ACTION_PILL, cRect, groupId, messageIdx, replyIdx, choiceIndex = cIdx))
                    rx += cw + 6f * density
                }
            }
        }

        badgeTextPaint.textAlign = Paint.Align.CENTER
        return out
    }

    private fun drawExpandPill(
        canvas: Canvas,
        count: Int,
        isExpanded: Boolean,
        rightX: Float,
        centerY: Float,
        density: Float,
        palette: ResolvedPalette,
        alphaScale: Float
    ) {
        val countStr = if (count > 1) "$count" else null
        badgeTextPaint.textAlign = Paint.Align.LEFT
        badgeTextPaint.textSize = 11f * density
        val txtW = if (countStr != null) badgeTextPaint.measureText(countStr) else 0f
        val chevW = 7f * density
        val gap = if (countStr != null) 4.5f * density else 0f
        val padH = if (countStr != null) 8.5f * density else 0f
        val pillH = 22f * density
        val pillW = if (countStr != null) (padH * 2f + txtW + gap + chevW).coerceAtLeast(36f * density) else pillH
        val rect = RectF(rightX - pillW, centerY - pillH / 2f, rightX, centerY + pillH / 2f)

        fillPaint.clearShadowLayer()
        fillPaint.color = scaleAlpha(palette.badgeBg, alphaScale)
        canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, fillPaint)

        val ink = scaleAlpha(palette.primaryInk, alphaScale)
        if (countStr != null) {
            badgeTextPaint.color = ink
            val ty = rect.centerY() - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f
            canvas.drawText(countStr, rect.left + padH, ty, badgeTextPaint)
        }

        val chevCx = if (countStr != null) (rect.left + padH + txtW + gap + chevW / 2f) else rect.centerX()
        val chevCy = rect.centerY()
        val halfW = 3.1f * density
        val halfH = 1.6f * density
        glyphStrokePaint.clearShadowLayer()
        glyphStrokePaint.color = ink
        glyphStrokePaint.strokeWidth = 1.55f * density
        clipPath.rewind()
        if (isExpanded) {
            clipPath.moveTo(chevCx - halfW, chevCy + halfH)
            clipPath.lineTo(chevCx, chevCy - halfH)
            clipPath.lineTo(chevCx + halfW, chevCy + halfH)
        } else {
            clipPath.moveTo(chevCx - halfW, chevCy - halfH)
            clipPath.lineTo(chevCx, chevCy + halfH)
            clipPath.lineTo(chevCx + halfW, chevCy - halfH)
        }
        canvas.drawPath(clipPath, glyphStrokePaint)
        badgeTextPaint.textAlign = Paint.Align.CENTER
    }

    private fun drawGroupCardIcon(
        canvas: Canvas,
        group: LockNotifAppGroup,
        left: Float,
        top: Float,
        size: Float,
        config: LockscreenConfig,
        palette: ResolvedPalette,
        alphaScale: Float,
        density: Float,
        showCornerBadge: Boolean = true
    ) {
        val dst = RectF(left, top, left + size, top + size)
        val avatar = if (config.notificationShowAvatars && !group.isRedacted) {
            group.avatarIcon ?: group.items.firstOrNull()?.avatarIcon
        } else null
        val appBmp = group.appIcon

        if (avatar != null && !avatar.isRecycled) {
            val layerId = canvas.saveLayer(dst.left - 4f * density, dst.top - 4f * density, dst.right + 6f * density, dst.bottom + 6f * density, null)
            clipPath.rewind()
            clipPath.addOval(dst, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)
            iconPaint.colorFilter = null
            iconPaint.alpha = (255 * alphaScale).roundToInt().coerceIn(0, 255)
            canvas.drawBitmap(avatar, null, dst, iconPaint)
            canvas.restore()

            if (showCornerBadge && appBmp != null && !appBmp.isRecycled) {
                val badgeSz = (size * 0.40f).coerceAtLeast(14f * density)
                val bLeft = dst.right - badgeSz + 2f * density
                val bTop = dst.bottom - badgeSz + 2f * density
                val bRect = RectF(bLeft, bTop, bLeft + badgeSz, bTop + badgeSz)

                fillPaint.clearShadowLayer()
                fillPaint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
                fillPaint.color = Color.BLACK
                canvas.drawCircle(bRect.centerX(), bRect.centerY(), (badgeSz / 2f) + 1.8f * density, fillPaint)
                fillPaint.xfermode = null

                clipPath.rewind()
                clipPath.addOval(bRect, Path.Direction.CW)
                canvas.save()
                canvas.clipPath(clipPath)
                iconPaint.colorFilter = null
                iconPaint.alpha = (255 * alphaScale).roundToInt().coerceIn(0, 255)
                canvas.drawBitmap(appBmp, null, bRect, iconPaint)
                canvas.restore()
            }
            canvas.restoreToCount(layerId)
            return
        }

        val cornerR = size * 0.30f
        if (appBmp != null && !appBmp.isRecycled) {
            clipPath.rewind()
            clipPath.addRoundRect(dst, cornerR, cornerR, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)
            iconPaint.colorFilter = null
            iconPaint.alpha = (255 * alphaScale).roundToInt().coerceIn(0, 255)
            canvas.drawBitmap(appBmp, null, dst, iconPaint)
            canvas.restore()
            return
        }

        val bgCol = if (group.accentColor != 0 && group.accentColor != Color.WHITE) {
            scaleAlpha(group.accentColor, alphaScale)
        } else {
            scaleAlpha(palette.badgeBg, alphaScale)
        }
        fillPaint.clearShadowLayer()
        fillPaint.color = bgCol
        canvas.drawRoundRect(dst, cornerR, cornerR, fillPaint)

        val glyphSz = size * 0.56f
        val glyphInk = if (group.accentColor != 0 && group.accentColor != Color.WHITE) {
            scaleAlpha(Color.WHITE, alphaScale)
        } else {
            scaleAlpha(palette.primaryInk, alphaScale)
        }
        drawMonochromeAppGlyph(
            canvas, group,
            dst.centerX() - glyphSz / 2f, dst.centerY() - glyphSz / 2f,
            glyphSz, glyphInk, density, Color.TRANSPARENT
        )
    }

    private fun drawMonochromeAppGlyph(
        canvas: Canvas,
        group: LockNotifAppGroup,
        left: Float,
        top: Float,
        size: Float,
        tint: Int,
        density: Float,
        shadowColor: Int
    ) {
        val bmp = group.smallIcon
        if (bmp != null && !bmp.isRecycled) {
            if (shadowColor != Color.TRANSPARENT) {
                scratchRect2.set(left, top + 1.2f * density, left + size, top + size + 1.2f * density)
                iconPaint.colorFilter = PorterDuffColorFilter(scaleAlpha(shadowColor, 0.65f), PorterDuff.Mode.SRC_IN)
                iconPaint.alpha = Color.alpha(shadowColor)
                canvas.drawBitmap(bmp, null, scratchRect2, iconPaint)
            }
            scratchRect.set(left, top, left + size, top + size)
            iconPaint.colorFilter = PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN)
            iconPaint.alpha = Color.alpha(tint)
            canvas.drawBitmap(bmp, null, scratchRect, iconPaint)
            iconPaint.colorFilter = null
            return
        }

        val u = size / 24f
        glyphStrokePaint.color = tint
        glyphStrokePaint.strokeWidth = (1.8f * density).coerceAtMost(size * 0.14f)
        if (shadowColor != Color.TRANSPARENT) {
            glyphStrokePaint.setShadowLayer(4f * density, 0f, 1.5f * density, shadowColor)
        } else {
            glyphStrokePaint.clearShadowLayer()
        }

        canvas.save()
        canvas.translate(left, top)
        val pkg = group.packageName.lowercase()
        when {
            pkg.contains("whatsapp") || pkg.contains("messaging") || pkg.contains("telegram") -> {
                val chat = Path().apply {
                    moveTo(5f * u, 18.5f * u)
                    lineTo(5f * u, 7f * u)
                    cubicTo(5f * u, 5.2f * u, 6.2f * u, 4f * u, 8f * u, 4f * u)
                    lineTo(17f * u, 4f * u)
                    cubicTo(18.8f * u, 4f * u, 20f * u, 5.2f * u, 20f * u, 7f * u)
                    lineTo(20f * u, 14.5f * u)
                    cubicTo(20f * u, 16.3f * u, 18.8f * u, 17.5f * u, 17f * u, 17.5f * u)
                    lineTo(9.5f * u, 17.5f * u)
                    close()
                }
                canvas.drawPath(chat, glyphStrokePaint)
            }
            pkg.contains("gm") || pkg.contains("mail") -> {
                canvas.drawRoundRect(3.5f * u, 5.5f * u, 20.5f * u, 18.5f * u, 2.5f * u, 2.5f * u, glyphStrokePaint)
                canvas.drawPath(Path().apply {
                    moveTo(4f * u, 6.5f * u); lineTo(12f * u, 13f * u); lineTo(20f * u, 6.5f * u)
                }, glyphStrokePaint)
            }
            pkg.contains("instagram") || pkg.contains("camera") -> {
                canvas.drawRoundRect(4f * u, 4f * u, 20f * u, 20f * u, 5f * u, 5f * u, glyphStrokePaint)
                canvas.drawCircle(12f * u, 12f * u, 3.8f * u, glyphStrokePaint)
            }
            else -> {
                val bell = Path().apply {
                    moveTo(6.5f * u, 16.5f * u); lineTo(17.5f * u, 16.5f * u)
                    lineTo(16.2f * u, 11f * u)
                    cubicTo(16f * u, 7.2f * u, 8f * u, 7.2f * u, 7.8f * u, 11f * u)
                    close()
                }
                canvas.drawPath(bell, glyphStrokePaint)
                canvas.drawLine(10.5f * u, 19.5f * u, 13.5f * u, 19.5f * u, glyphStrokePaint)
            }
        }
        canvas.restore()
        glyphStrokePaint.clearShadowLayer()
    }

    private fun drawTrashHintGlyph(
        canvas: Canvas,
        left: Float,
        top: Float,
        size: Float,
        tint: Int,
        density: Float
    ) {
        val u = size / 24f
        glyphStrokePaint.color = tint
        glyphStrokePaint.strokeWidth = 1.8f * density
        glyphStrokePaint.clearShadowLayer()
        canvas.save()
        canvas.translate(left, top)
        canvas.drawLine(4.5f * u, 6.5f * u, 19.5f * u, 6.5f * u, glyphStrokePaint)
        canvas.drawPath(Path().apply {
            moveTo(9f * u, 6.5f * u); lineTo(9.5f * u, 4f * u); lineTo(14.5f * u, 4f * u); lineTo(15f * u, 6.5f * u)
        }, glyphStrokePaint)
        canvas.drawRoundRect(6.5f * u, 6.5f * u, 17.5f * u, 19.5f * u, 2.5f * u, 2.5f * u, glyphStrokePaint)
        canvas.drawLine(10f * u, 10f * u, 10f * u, 16f * u, glyphStrokePaint)
        canvas.drawLine(14f * u, 10f * u, 14f * u, 16f * u, glyphStrokePaint)
        canvas.restore()
    }

    private fun scaleAlpha(color: Int, factor: Float): Int {
        val a = (Color.alpha(color) * factor.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun formatRelativeTime(nowMs: Long, postTimeMs: Long): String {
        val diffMin = ((nowMs - postTimeMs) / 60_000L).coerceAtLeast(0L)
        return when {
            diffMin < 1L -> "now"
            diffMin < 60L -> "${diffMin}m"
            diffMin < 1440L -> "${diffMin / 60L}h"
            else -> "${diffMin / 1440L}d"
        }
    }
}
