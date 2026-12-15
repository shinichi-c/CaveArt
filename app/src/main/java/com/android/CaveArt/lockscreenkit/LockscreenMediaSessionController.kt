package com.android.CaveArt.lockscreenkit

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaRoute2Info
import android.media.MediaRouter2
import android.media.Rating
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.util.LruCache
import android.view.KeyEvent
import com.android.CaveArt.MonetEngine
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.math.max

enum class MediaOutputType {
    SPEAKER,
    BLUETOOTH,
    WIRED,
    CAST
}

data class MediaPlaybackSnapshot(
    val isActive: Boolean = false,
    val packageName: String = "",
    val appName: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val albumArt: Bitmap? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val lastUpdateElapsedRealtimeMs: Long = 0L,
    val actionsMask: Long = 0L,
    val canSeek: Boolean = false,
    val canSkipNext: Boolean = false,
    val canSkipPrev: Boolean = false,
    val outputDeviceName: String = "Phone Speaker",
    val outputDeviceType: MediaOutputType = MediaOutputType.SPEAKER,
    val isFavorite: Boolean? = null,
    val shuffleActive: Boolean = false,
    val repeatMode: Int = 0,
    val customActions: List<PlaybackState.CustomAction> = emptyList(),
    val accentColor: Int = Color.WHITE,
    val secondaryColor: Int = Color.WHITE,
    val sessionToken: MediaSession.Token? = null,
    val sessionActivity: PendingIntent? = null
) {
    fun computeInterpolatedPositionMs(
        nowElapsedRealtimeMs: Long = SystemClock.elapsedRealtime()
    ): Long {
        if (!isPlaying || playbackSpeed <= 0f || lastUpdateElapsedRealtimeMs <= 0L) {
            return if (durationMs > 0L) positionMs.coerceIn(0L, durationMs) else positionMs.coerceAtLeast(0L)
        }
        val delta = ((nowElapsedRealtimeMs - lastUpdateElapsedRealtimeMs).coerceAtLeast(0L) * playbackSpeed).toLong()
        val raw = positionMs + delta
        return if (durationMs > 0L) raw.coerceIn(0L, durationMs) else raw.coerceAtLeast(0L)
    }
}

object LockscreenMediaSessionController {

    @Volatile
    var currentSnapshot: MediaPlaybackSnapshot = MediaPlaybackSnapshot()
        private set

    private val listeners = CopyOnWriteArrayList<(MediaPlaybackSnapshot) -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    private val artCache = LruCache<String, Bitmap>(12)
    private val paletteCache = LruCache<String, Pair<Int, Int>>(16)
    private val appNameCache = LruCache<String, String>(32)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var started = false

    @Volatile
    private var activeController: MediaController? = null

    @Volatile
    private var transportFallbackSbn: StatusBarNotification? = null

    @Volatile
    private var transportFallbackToken: MediaSession.Token? = null

    private var sessionManager: MediaSessionManager? = null
    private var mediaRouter2: MediaRouter2? = null
    private var routerCallback: MediaRouter2.ControllerCallback? = null

    private val activeSessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        pickActiveController(controllers.orEmpty())
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            rebuildSnapshotAsync()
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            rebuildSnapshotAsync()
        }

        override fun onSessionDestroyed() {
            activeController = null
            refreshFromSystem()
        }

        override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) {
            rebuildSnapshotAsync()
        }
    }

    fun addListener(listener: (MediaPlaybackSnapshot) -> Unit) {
        if (!listeners.contains(listener)) {
            listeners.add(listener)
        }
    }

    fun removeListener(listener: (MediaPlaybackSnapshot) -> Unit) {
        listeners.remove(listener)
    }

    @Synchronized
    fun start(context: Context) {
        val ctx = context.applicationContext ?: context
        appContext = ctx
        if (started) return
        started = true

        try {
            val msm = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            sessionManager = msm
            msm?.addOnActiveSessionsChangedListener(activeSessionsListener, null, mainHandler)
        } catch (_: Throwable) {}

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val mr2 = MediaRouter2.getInstance(ctx)
                mediaRouter2 = mr2
                val cb = object : MediaRouter2.ControllerCallback() {
                    override fun onControllerUpdated(controller: MediaRouter2.RoutingController) {
                        rebuildSnapshotAsync()
                    }
                }
                routerCallback = cb
                mr2.registerControllerCallback(worker, cb)
            } catch (_: Throwable) {}
        }

        refreshFromSystem()
    }

    @Synchronized
    fun stop() {
        if (!started) return
        started = false
        try { activeController?.unregisterCallback(controllerCallback) } catch (_: Throwable) {}
        activeController = null
        try { sessionManager?.removeOnActiveSessionsChangedListener(activeSessionsListener) } catch (_: Throwable) {}
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            routerCallback?.let { cb ->
                try { mediaRouter2?.unregisterControllerCallback(cb) } catch (_: Throwable) {}
            }
        }
        routerCallback = null
    }

    fun onTransportNotification(context: Context, sbn: StatusBarNotification?, token: MediaSession.Token?) {
        val ctx = context.applicationContext ?: context
        if (appContext == null) start(ctx)
        transportFallbackSbn = sbn
        if (token != null) {
            transportFallbackToken = token
            mainHandler.post {
                val cur = activeController
                if (cur == null || cur.sessionToken != token) {
                    try {
                        attachController(MediaController(ctx, token))
                    } catch (_: Throwable) {}
                }
                rebuildSnapshotAsync()
            }
        } else {
            refreshFromSystem()
        }
    }

    fun clearTransportNotification(packageName: String? = null) {
        val sbn = transportFallbackSbn
        if (sbn != null && (packageName == null || sbn.packageName == packageName)) {
            transportFallbackSbn = null
            transportFallbackToken = null
        }
        refreshFromSystem()
    }

    fun refreshFromSystem() {
        val ctx = appContext ?: return
        mainHandler.post {
            val controllers = try {
                sessionManager?.getActiveSessions(null).orEmpty()
            } catch (_: Throwable) {
                emptyList()
            }
            if (controllers.isNotEmpty()) {
                pickActiveController(controllers)
            } else {
                val tok = transportFallbackToken
                if (tok != null) {
                    try {
                        attachController(MediaController(ctx, tok))
                        rebuildSnapshotAsync()
                        return@post
                    } catch (_: Throwable) {}
                }
                attachController(null)
                rebuildSnapshotAsync()
            }
        }
    }

    private fun pickActiveController(controllers: List<MediaController>) {
        val selected = controllers.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: controllers.firstOrNull {
            val st = it.playbackState?.state
            st == PlaybackState.STATE_BUFFERING || st == PlaybackState.STATE_PAUSED
        } ?: controllers.firstOrNull {
            it.metadata != null
        }
        attachController(selected)
        rebuildSnapshotAsync()
    }

    private fun attachController(next: MediaController?) {
        val prev = activeController
        if (prev?.sessionToken == next?.sessionToken && prev != null) return
        try { prev?.unregisterCallback(controllerCallback) } catch (_: Throwable) {}
        activeController = next
        if (next != null) {
            try { next.registerCallback(controllerCallback, mainHandler) } catch (_: Throwable) {}
        }
    }

    private fun rebuildSnapshotAsync() {
        val ctx = appContext ?: return
        val ctrl = activeController
        val sbn = transportFallbackSbn

        worker.execute {
            val nextSnap = buildSnapshot(ctx, ctrl, sbn)
            mainHandler.post {
                currentSnapshot = nextSnap
                listeners.forEach { it(nextSnap) }
            }
        }
    }

    private fun buildSnapshot(
        ctx: Context,
        ctrl: MediaController?,
        sbn: StatusBarNotification?
    ): MediaPlaybackSnapshot {
        val pb = ctrl?.playbackState
        val meta = ctrl?.metadata
        val sbnExtras = sbn?.notification?.extras

        if (ctrl == null && sbn == null) {
            return MediaPlaybackSnapshot(isActive = false)
        }

        val stateCode = pb?.state ?: PlaybackState.STATE_NONE
        val isPlaying = stateCode == PlaybackState.STATE_PLAYING
        val isBuffering = stateCode == PlaybackState.STATE_BUFFERING

        val pkg = ctrl?.packageName ?: sbn?.packageName.orEmpty()
        val appName = resolveAppName(ctx, pkg)

        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: sbnExtras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: ""

        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: sbnExtras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: ""

        val album = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()

        if (title.isBlank() && artist.isBlank() && meta == null && !isPlaying && !isBuffering) {
            return MediaPlaybackSnapshot(isActive = false)
        }

        val durationMs = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
        val posMs = pb?.position?.coerceAtLeast(0L) ?: 0L
        val speed = pb?.playbackSpeed ?: if (isPlaying) 1.0f else 0f
        val updateTime = pb?.lastPositionUpdateTime ?: SystemClock.elapsedRealtime()
        val actionsMask = pb?.actions ?: 0L
        val customActions = pb?.customActions.orEmpty()

        val artKey = "$pkg|$title|$artist|$album"
        val artBmp = resolveAlbumArt(ctx, meta, sbn, artKey)

        val (accent, secondary) = resolvePaletteColors(artBmp, artKey)
        val (outName, outType) = resolveAudioOutputRoute(ctx, ctrl)

        var favState: Boolean? = null
        var shuffleActive = false
        var repeatMode = 0
        for (ca in customActions) {
            val aLow = "${ca.action} ${ca.name}".lowercase()
            if (aLow.contains("fav") || aLow.contains("heart") || aLow.contains("like") || aLow.contains("star")) {
                favState = !aLow.contains("un") && !aLow.contains("add") && !aLow.contains("outline")
            }
            if (aLow.contains("shuffle")) {
                shuffleActive = aLow.contains("on") || aLow.contains("active") || aLow.contains("disable")
            }
            if (aLow.contains("repeat")) {
                repeatMode = when {
                    aLow.contains("one") || aLow.contains("single") -> 1
                    aLow.contains("all") || aLow.contains("on") -> 2
                    else -> 0
                }
            }
        }
        if (favState == null && meta != null) {
            val rating = try { meta.getRating(MediaMetadata.METADATA_KEY_USER_RATING) } catch (_: Throwable) { null }
            if (rating != null && rating.isRated) {
                favState = rating.isThumbUp || rating.hasHeart()
            }
        }

        val sessionIntent = ctrl?.sessionActivity ?: sbn?.notification?.contentIntent

        return MediaPlaybackSnapshot(
            isActive = true,
            packageName = pkg,
            appName = appName,
            title = title.ifBlank { appName },
            artist = artist,
            album = album,
            albumArt = artBmp,
            isPlaying = isPlaying,
            isBuffering = isBuffering,
            positionMs = posMs,
            durationMs = durationMs,
            playbackSpeed = speed,
            lastUpdateElapsedRealtimeMs = updateTime,
            actionsMask = actionsMask,
            canSeek = (actionsMask and PlaybackState.ACTION_SEEK_TO) != 0L && durationMs > 0L,
            canSkipNext = (actionsMask and PlaybackState.ACTION_SKIP_TO_NEXT) != 0L || actionsMask == 0L,
            canSkipPrev = (actionsMask and PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L || actionsMask == 0L,
            outputDeviceName = outName,
            outputDeviceType = outType,
            isFavorite = favState,
            shuffleActive = shuffleActive,
            repeatMode = repeatMode,
            customActions = customActions,
            accentColor = accent,
            secondaryColor = secondary,
            sessionToken = ctrl?.sessionToken,
            sessionActivity = sessionIntent
        )
    }

    private fun resolveAlbumArt(
        ctx: Context,
        meta: MediaMetadata?,
        sbn: StatusBarNotification?,
        cacheKey: String
    ): Bitmap? {
        artCache.get(cacheKey)?.let { if (!it.isRecycled) return it }

        var raw: Bitmap? = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

        if (raw == null && meta != null) {
            val uriStr = meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
                ?: meta.getString(MediaMetadata.METADATA_KEY_ART_URI)
                ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
            if (!uriStr.isNullOrBlank()) {
                raw = decodeUriBitmap(ctx, Uri.parse(uriStr), 512)
            }
        }

        if (raw == null && sbn != null) {
            try {
                val large = sbn.notification.getLargeIcon()
                val d = large?.loadDrawable(ctx)
                if (d != null) raw = drawableToBitmap(d, 512)
            } catch (_: Throwable) {}
        }

        if (raw == null || raw.isRecycled) return null
        val sw = ensureSoftwareScaled(raw, 512) ?: return null
        artCache.put(cacheKey, sw)
        return sw
    }

    private fun ensureSoftwareScaled(src: Bitmap, maxSide: Int): Bitmap? {
        if (src.isRecycled || src.width <= 0 || src.height <= 0) return null
        val swSrc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && src.config == Bitmap.Config.HARDWARE) {
            src.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        } else src
        val trimmed = cropLetterboxBars(swSrc)
        val largest = max(trimmed.width, trimmed.height)
        return if (largest > maxSide) {
            val ratio = maxSide.toFloat() / largest.toFloat()
            Bitmap.createScaledBitmap(
                trimmed,
                (trimmed.width * ratio).toInt().coerceAtLeast(1),
                (trimmed.height * ratio).toInt().coerceAtLeast(1),
                true
            )
        } else if (trimmed === src) {
            trimmed.copy(Bitmap.Config.ARGB_8888, false)
        } else trimmed
    }

    private fun cropLetterboxBars(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        if (w < 32 || h < 32) return src

        fun isDarkRow(y: Int): Boolean {
            val step = (w / 16).coerceAtLeast(1)
            for (x in 0 until w step step) {
                val c = src.getPixel(x, y)
                val lum = ((c ushr 16) and 0xFF) + ((c ushr 8) and 0xFF) + (c and 0xFF)
                if (lum > 38) return false
            }
            return true
        }

        fun isDarkCol(x: Int): Boolean {
            val step = (h / 16).coerceAtLeast(1)
            for (y in 0 until h step step) {
                val c = src.getPixel(x, y)
                val lum = ((c ushr 16) and 0xFF) + ((c ushr 8) and 0xFF) + (c and 0xFF)
                if (lum > 38) return false
            }
            return true
        }

        var top = 0
        while (top < h / 3 && isDarkRow(top)) top++
        var bottom = h - 1
        while (bottom > (h * 2) / 3 && isDarkRow(bottom)) bottom--
        var left = 0
        while (left < w / 3 && isDarkCol(left)) left++
        var right = w - 1
        while (right > (w * 2) / 3 && isDarkCol(right)) right--

        val newW = right - left + 1
        val newH = bottom - top + 1
        if (newW < w / 2 || newH < h / 2 || (top == 0 && bottom == h - 1 && left == 0 && right == w - 1)) {
            return src
        }
        return Bitmap.createBitmap(src, left, top, newW, newH)
    }

    private fun decodeUriBitmap(ctx: Context, uri: Uri, maxDim: Int): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
            var sample = 1
            while ((opts.outWidth / sample) > maxDim && (opts.outHeight / sample) > maxDim) sample *= 2
            opts.inSampleSize = sample
            opts.inJustDecodeBounds = false
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        } catch (_: Throwable) {
            null
        }
    }

    private fun drawableToBitmap(d: Drawable, maxDim: Int): Bitmap? {
        if (d is BitmapDrawable && d.bitmap != null) {
            return ensureSoftwareScaled(d.bitmap, maxDim)
        }
        val w = d.intrinsicWidth.coerceIn(96, maxDim)
        val h = d.intrinsicHeight.coerceIn(96, maxDim)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        d.setBounds(0, 0, w, h)
        d.draw(c)
        return bmp
    }

    private fun resolvePaletteColors(art: Bitmap?, cacheKey: String): Pair<Int, Int> {
        paletteCache.get(cacheKey)?.let { return it }
        if (art == null || art.isRecycled) {
            return Color.parseColor("#B6C8FF") to Color.parseColor("#7AA2F7")
        }
        return try {
            val thumb = Bitmap.createScaledBitmap(art, 72, 72, true)
            val theme = MonetEngine.extractPaletteFromBitmap(thumb, isDarkTheme = true)
            if (thumb !== art) thumb.recycle()
            val primary = theme.vibrant.firstOrNull() ?: theme.tonalSpot.firstOrNull() ?: theme.seedColor
            val secondary = theme.tonalSpot.getOrElse(1) { theme.seedColor }
            (primary to secondary).also { paletteCache.put(cacheKey, it) }
        } catch (_: Throwable) {
            Color.parseColor("#B6C8FF") to Color.parseColor("#7AA2F7")
        }
    }

    private fun resolveAudioOutputRoute(ctx: Context, ctrl: MediaController?): Pair<String, MediaOutputType> {
        val pbInfo = ctrl?.playbackInfo
        if (pbInfo != null && pbInfo.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE) {
            val castName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    mediaRouter2?.systemController?.selectedRoutes?.firstOrNull()?.name?.toString()
                } catch (_: Throwable) { null }
            } else null
            return (castName ?: "Cast Device") to MediaOutputType.CAST
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val route = mediaRouter2?.systemController?.selectedRoutes?.firstOrNull()
                if (route != null) {
                    val name = route.name.toString().trim()
                    val mapped = when (route.type) {
                        MediaRoute2Info.TYPE_BLUETOOTH_A2DP,
                        MediaRoute2Info.TYPE_BLE_HEADSET,
                        MediaRoute2Info.TYPE_HEARING_AID -> MediaOutputType.BLUETOOTH
                        MediaRoute2Info.TYPE_WIRED_HEADSET,
                        MediaRoute2Info.TYPE_WIRED_HEADPHONES,
                        MediaRoute2Info.TYPE_USB_HEADSET,
                        MediaRoute2Info.TYPE_USB_DEVICE -> MediaOutputType.WIRED
                        MediaRoute2Info.TYPE_REMOTE_TV,
                        MediaRoute2Info.TYPE_REMOTE_SPEAKER,
                        MediaRoute2Info.TYPE_GROUP -> MediaOutputType.CAST
                        else -> MediaOutputType.SPEAKER
                    }
                    if (name.isNotEmpty()) return name to mapped
                }
            } catch (_: Throwable) {}
        }

        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val devices = am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
            val bt = devices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        (it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
            }
            if (bt != null) {
                val label = bt.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: "Bluetooth Audio"
                return label to MediaOutputType.BLUETOOTH
            }
            val wired = devices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            if (wired != null) {
                val label = wired.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: "Headphones"
                return label to MediaOutputType.WIRED
            }
        } catch (_: Throwable) {}

        return "Phone Speaker" to MediaOutputType.SPEAKER
    }

    private fun resolveAppName(ctx: Context, pkg: String): String {
        if (pkg.isBlank()) return "Music"
        appNameCache.get(pkg)?.let { return it }
        val resolved = try {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Throwable) {
            pkg.substringAfterLast('.')
        }
        appNameCache.put(pkg, resolved)
        return resolved
    }

    fun togglePlayPause(context: Context) {
        val ctrl = activeController
        if (ctrl != null) {
            val tc = ctrl.transportControls
            if (ctrl.playbackState?.state == PlaybackState.STATE_PLAYING) tc.pause() else tc.play()
            return
        }
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
    }

    fun skipToNext() {
        activeController?.transportControls?.skipToNext()
    }

    fun skipToPrevious() {
        activeController?.transportControls?.skipToPrevious()
    }

    fun seekTo(positionMs: Long) {
        activeController?.transportControls?.seekTo(positionMs.coerceAtLeast(0L))
    }

    fun triggerFavorite() {
        val ctrl = activeController ?: return
        val custom = currentSnapshot.customActions.firstOrNull {
            val low = "${it.action} ${it.name}".lowercase()
            low.contains("fav") || low.contains("heart") || low.contains("like") || low.contains("star")
        }
        if (custom != null) {
            ctrl.transportControls.sendCustomAction(custom, null)
            return
        }
        val nextLiked = !(currentSnapshot.isFavorite ?: false)
        try {
            ctrl.transportControls.setRating(Rating.newHeartRating(nextLiked))
        } catch (_: Throwable) {}
    }

    fun triggerShuffleOrRepeat() {
        val ctrl = activeController ?: return
        val custom = currentSnapshot.customActions.firstOrNull {
            val low = "${it.action} ${it.name}".lowercase()
            low.contains("shuffle") || low.contains("repeat")
        }
        if (custom != null) {
            ctrl.transportControls.sendCustomAction(custom, null)
        }
    }

    fun openOutputSwitcher(
        context: Context,
        launchIntent: (PendingIntent?) -> Unit
    ) {
        try {
            val intent = Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG")
                .setPackage("com.android.systemui")
                .putExtra("package_name", currentSnapshot.packageName)
            context.sendBroadcast(intent)
            return
        } catch (_: Throwable) {}

        currentSnapshot.sessionActivity?.let { launchIntent(it) }
    }
}
