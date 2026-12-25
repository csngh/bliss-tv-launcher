package com.example.projectorlauncher

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.mutableIntStateOf
import android.content.Context
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import com.example.projectorlauncher.smoothing.FrameBlender
import com.example.projectorlauncher.smoothing.Move
import com.example.projectorlauncher.smoothing.Smooth

/**
 * Looping video wallpaper built from two stacked TextureViews and two muted players. While one plays,
 * the other sits prepared on the next clip's first frame. Shortly before the playing clip ends the
 * standby starts and its view cross-fades in, so a loop (the "next clip" of a single video is itself)
 * and a change of clip are both a dissolve rather than a cut. Audio is disabled outright, buffers are
 * small, and everything is released when the screen stops, so a fullscreen app keeps the hardware decoder.
 */
@OptIn(UnstableApi::class)
class VideoLoop(
    private val context: Context,
    private val views: Array<TextureView>,
    private val sources: List<Uri>,
    private var speed: Float = 1f,
    startActive: Boolean = true,
    private var smooth: Boolean = true,
    private var colorFade: Boolean = true,
    /** True once a picture is on screen, false when every video has failed. */
    private val onShown: (Boolean) -> Unit = {},
    /** Where to go on, when the same video was on screen a moment ago. Its picture is still shown below the views. */
    private val resume: VideoStill.Frame? = null,
    /** The view that still shows that picture, or -1. It stays until this loop has drawn the same frame in the other one. */
    private val retained: Int = -1,
    /** The visible part of the videos that are not 16:9. One that is missing shows its middle. */
    private val parts: Map<String, VideoPart> = emptyMap(),
) {
    private var active = startActive      // whether the video should be moving
    private var rate = if (startActive) speed else 0f
    private val handler = Handler(Looper.getMainLooper())
    private val players = arrayOfNulls<ExoPlayer>(2)
    private val held = intArrayOf(0, 0)
    private var front = if (retained < 0) 0 else 1 - retained
    private var transitioning = false
    private var shown = false
    private var shownFully = false
    private var released = false
    private var errors = 0
    /** Set when a second decoder could not start: the wallpaper then cuts between clips instead of dissolving. */
    private var singleMode = false

    /**
     * Colour fullness of the picture: 1 in full colour while the video moves, [PAUSED_SATURATION] (a faint trace of
     * colour) while it is paused behind the icons. It fades along with the slowdown and comes back slowly when the
     * video starts again.
     */
    private var saturation = if (startActive || !colorFade) 1f else PAUSED_SATURATION
    private val colorAnim = Fade()
    /** Only one of the two pictures ever fades at a time. */
    private val pictureAnim = Fade()
    private val easing = android.view.animation.AccelerateDecelerateInterpolator()
    private val saturationMatrix = ColorMatrix()
    private val saturationPaint = Paint()

    /** Width and height of the clip in each view, as it should look. */
    private val sizes = Array(2) { 0f to 0f }
    /** The part of it that is visible. */
    private fun part(slot: Int): VideoPart = parts[sources[held[slot]].toString()] ?: VideoCrop.middle(Math.round(sizes[slot].first), Math.round(sizes[slot].second))
    private val onLayout = android.view.View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> crop(views.indexOf(v)) }
    init { views.forEach { it.addOnLayoutChangeListener(onLayout) } }

    /** Draws the frames of the players into the views. Null when this device cannot do it: the players then use the views directly. */
    private var blender: FrameBlender? = FrameBlender({ slot, stamp -> drawn[slot].at(stamp) }, ::onFirstPicture, ::withoutBlender)

    private fun connect(blender: FrameBlender) = views.forEachIndexed { slot, view ->
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(texture: android.graphics.SurfaceTexture, width: Int, height: Int) = blender.attach(slot, texture)
            override fun onSurfaceTextureSizeChanged(texture: android.graphics.SurfaceTexture, width: Int, height: Int) = blender.resized(slot)
            override fun onSurfaceTextureDestroyed(texture: android.graphics.SurfaceTexture): Boolean { blender.detach(slot); return true }
            override fun onSurfaceTextureUpdated(texture: android.graphics.SurfaceTexture) {}
        }
        view.surfaceTexture?.let { blender.attach(slot, it) }
    }

    private fun withoutBlender() {
        val old = blender ?: return
        blender = null
        players.forEach { it?.clearVideoSurface() }
        old.release()
        views.forEach { it.surfaceTextureListener = null }
        players.forEachIndexed { slot, p -> p?.setVideoTextureView(views[slot]); crop(slot) }
    }

    private fun onFirstPicture(slot: Int) {
        if (released || slot != front || shown) return
        shown = true
        onShown(true)
        if (retained < 0) pictureAnim.start(if (resume?.image != null) RESUME_FADE_MS else FADE_IN_MS, { views[slot].alpha = it }) { shownFully = true }
        else pictureAnim.start(RESUME_FADE_MS, { views[TOP].alpha = if (slot == TOP) it else 1f - it }) { views[retained].alpha = 0f; shownFully = true }
    }

    /** A TextureView stretches its picture to its own shape. This fills the view and cuts the edges instead, as still pictures do. */
    private fun crop(slot: Int) {
        val view = views[slot]
        val part = part(slot)
        val (w, h) = sizes[slot]
        // The blender draws only the visible part into the view. A player on its own draws the whole video.
        val c = (if (blender != null) VideoCrop.cover(view.width.toFloat(), view.height.toFloat(), w * part.w, h * part.h, VideoPart.WHOLE)
            else VideoCrop.cover(view.width.toFloat(), view.height.toFloat(), w, h, part)) ?: return
        view.setTransform(android.graphics.Matrix().apply { setScale(c.sx, c.sy); postTranslate(c.tx, c.ty) })
        view.invalidate()       // a video that stands still draws no further frame that would bring the new shape in
    }

    /** Which moment of the clip the latest frames belong to, by the time stamp each one carries to the view. Written by the player's thread. */
    private class Drawn {
        private val stamps = LongArray(32); private val times = LongArray(32); private var n = 0
        @Synchronized fun add(stamp: Long, time: Long) { stamps[n % 32] = stamp; times[n % 32] = time; n++ }
        @Synchronized fun clear() { n = 0 }
        /** In microseconds, or null when not known. */
        @Synchronized fun at(stamp: Long): Long? {
            if (n == 0) return null
            for (i in 0 until minOf(n, 32)) if (stamps[i] == stamp) return times[i]
            return times[(n - 1) % 32]
        }
    }
    private val drawn = Array(2) { Drawn() }

    /** While one clip dissolves into the next, or the video still slows down, there is no single frame to keep. */
    val busy: Boolean get() = !released && (transitioning || (!active && rate > 0f) || blender?.settling(front) == true)

    /** The view that shows the picture now, or -1. */
    val visible: Int get() = if (released) -1 else if (!shown) retained else if (views[TOP].alpha >= 0.5f) TOP else 1 - TOP

    /** True when the decoder adds rows or columns to the picture. A copy of the view has them too, on some versions of Android, and is then not quite in place. */
    private fun padded(slot: Int): Boolean {
        val m = FloatArray(16)
        return try { views[slot].surfaceTexture?.getTransformMatrix(m); Math.abs(m[0]) < 0.9995f || Math.abs(m[5]) < 0.9995f } catch (e: Exception) { false }
    }

    /** The frame on screen now, whole and in full colour, and where in the video it is. Null before the first one. */
    fun frame(picture: Boolean = true): VideoStill.Frame? {
        if (!shown || released) return null
        val slot = if (views[TOP].alpha >= 0.5f) TOP else 1 - TOP      // during a dissolve, the one that shows more
        val part = part(slot)
        val held = if (blender != null) part else VideoPart.WHOLE       // what the view holds
        val w = sizes[slot].first * held.w; val h = sizes[slot].second * held.h
        if (w <= 0f || h <= 0f) return null
        val k = minOf(1f, STILL_WIDTH / w)
        val image = if (!picture) null else (try {
            views[slot].getBitmap(maxOf(1, Math.round(w * k)), maxOf(1, Math.round(h * k)))?.let { if (blender == null) VideoThumbs.cut(it, part) else it }
        } catch (e: Throwable) { null } ?: return null)
        val key = sources[this.held[slot]].toString()
        return VideoStill.Frame(key, position(slot), image?.asImageBitmap(), saturation, padded(slot), parts[key])
    }

    /**
     * The moment the frame on screen belongs to. The clock of the player is a little off it, and going on from there would show the
     * next frame or the one before. Rounded down, so that this very frame is the first one shown again.
     */
    private fun position(slot: Int): Long {
        val stamp = try { views[slot].surfaceTexture?.timestamp } catch (e: Exception) { null }
        return drawn[slot].at(stamp ?: 0L)?.let { it / 1000 } ?: players[slot]?.currentPosition ?: 0L
    }

    private fun applySaturation() {
        if (saturation >= 0.999f) {
            // Full colour: no filter at all, so playback costs nothing extra.
            views.forEach { it.setLayerPaint(null) }
            return
        }
        saturationMatrix.setSaturation(saturation.coerceAtLeast(0f))
        saturationPaint.colorFilter = ColorMatrixColorFilter(saturationMatrix)
        // The paint is the same object every time, so a view that waits for its next frame has to be told to draw again.
        views.forEach { it.setLayerPaint(saturationPaint); it.invalidate() }
    }

    private fun fadeSaturation(target: Float, fullMs: Long) {
        colorAnim.cancel()
        val from = saturation
        if (Math.abs(target - from) < 0.001f) return
        // The full-range time covers 100% to 25%; a reversal part-way takes only as long as the distance left.
        val ms = (fullMs * Math.abs(target - from) / (1f - PAUSED_SATURATION)).toLong().coerceAtLeast(MIN_FADE_MS)
        val eased = smooth      // with easing, the colour moves exactly as the video does
        colorAnim.start(ms, { saturation = from + (target - from) * (if (eased) Smooth.curve(it) else easing.getInterpolation(it)); applySaturation() })
    }

    /** Changes how the video plays without starting it again. */
    fun configure(speed: Float, smooth: Boolean, colorFade: Boolean) {
        if (released) return
        this.smooth = smooth
        if (this.colorFade != colorFade) {
            this.colorFade = colorFade
            fadeSaturation(if (active || !colorFade) 1f else PAUSED_SATURATION, 600)
        }
        if (this.speed == speed) return
        this.speed = speed
        if (active && !suspended) {
            endMove()
            rate = speed
        }
        // A video that is slowing down to a pause takes the new speed when it starts again.
        if (active || rate <= 0f) players.forEach { it?.setPlaybackSpeed(speed) }
    }

    fun start() {
        if (sources.isEmpty()) return
        pictureAnim.cancel()
        // The view below may be opaque from the start, because the retained one covers it.
        views.forEachIndexed { i, v -> v.alpha = if (i == retained || (retained == TOP && i == front)) 1f else 0f }
        applySaturation()
        blender?.let(::connect)
        // One decoder only. The second one is created shortly before a dissolve and released right after it,
        // which keeps memory and CPU low on small devices.
        players[front] = buildPlayer(front)
        load(front, sources.indexOfFirst { it.toString() == resume?.key }.coerceAtLeast(0), resume?.position ?: 0L)
        players[front]?.playWhenReady = active
        handler.post(monitor)
    }

    private fun createStandby() {
        val slot = 1 - front
        if (players[slot] != null || singleMode || released) return
        players[slot] = buildPlayer(slot)
        load(slot, nextOf(held[front]))
    }

    private fun releaseStandby() {
        val slot = 1 - front
        players[slot]?.release()
        players[slot] = null
    }

    /** No dissolve possible: jump straight to the next clip (or back to the start of a single clip). */
    private fun hardCut() {
        val p = players[front] ?: return
        errors = 0
        releaseStandby()
        if (sources.size == 1) {
            p.seekTo(0)
        } else {
            load(front, nextOf(held[front]))
        }
        endMove()
        rate = if (active) speed else 0f
        p.setPlaybackSpeed(speed)
        p.playWhenReady = active
    }

    /**
     * Pauses or resumes the wallpaper. With easing the video slows down to a complete stop and starts again on the same
     * curve, see the smoothing folder. The player only holds each frame for longer; the pictures in between come from [blender].
     */
    fun setActive(value: Boolean) {
        if (active == value || released) return
        active = value
        requestedAt = SystemClock.elapsedRealtime()
        // While one clip dissolves into the next, the slowdown waits for the end of that, and the colour with it.
        if (value || !transitioning || !smooth) fadeColour()
        applyActive()
    }

    private fun fadeColour() {
        if (colorFade) fadeSaturation(if (active) 1f else PAUSED_SATURATION, if (smooth) Smooth.MS else if (active) RESATURATE_MS else DESATURATE_MS)
    }

    private var suspended = false
    private var requestedAt = 0L
    private var resumeAt = 0L
    /** The change of speed that is going on. */
    private var move: Move? = null
    /** The picture follows the change of speed, frame by frame. Not while one clip dissolves into the next. */
    private var following = false

    private fun endMove() {
        handler.removeCallbacks(drive)
        move = null
        blender?.plain(front)
    }

    /**
     * Hard pause while the launcher is not in front (another app on top, screen off, a floating window).
     * Immediate, no ramp: nothing should decode behind someone else's app. On release the video simply
     * continues if it should be playing; if it should be paused (icons showing) it stays paused.
     */
    fun setHeld(value: Boolean) {
        if (suspended == value || released) return
        suspended = value
        // A video that already stands still keeps its frame.
        if (active || rate > 0f) endMove()
        if (value) {
            players.forEach { it?.playWhenReady = false; it?.setPlaybackSpeed(speed) }
            rate = if (active) speed else 0f
        } else if (active) {
            rate = speed
            players[front]?.setPlaybackSpeed(speed)
            players[front]?.playWhenReady = true
            if (transitioning) players[1 - front]?.playWhenReady = true
        }
    }

    private fun applyActive() {
        if (suspended || transitioning) return  // suspended: applied on release; transitioning: after the dissolve
        val p = players[front]
        if (!smooth || !shown || p == null) {
            // No easing, or nothing to see yet: stop and start at once, at the chosen speed.
            endMove()
            rate = if (active) speed else 0f
            p?.setPlaybackSpeed(speed)
            p?.playWhenReady = active
            if (active) resumeAt = SystemClock.elapsedRealtime()
            return
        }
        if (rate == (if (active) speed else 0f) && move == null) return
        val now = System.nanoTime()
        val b = blender
        val interval = b?.interval(front)?.takeIf { it > 0 } ?: p.videoFormat?.frameRate?.takeIf { it > 0f }?.let { (1_000_000 / it).toLong() } ?: 41_667L
        val shownNow = b?.shown(front) ?: -1L
        // From a standstill, the frame on screen is where the picture has to go on. It is one frame behind the clock.
        val clock = move?.clock(now) ?: if (rate <= 0f && shownNow >= 0) (shownNow + interval).toDouble() else p.currentPosition * 1000.0
        val next = if (active) Smooth.start(now, rate, speed, clock) else {
            val end = if (p.duration == C.TIME_UNSET) Long.MAX_VALUE else p.duration * 1000 - interval
            Smooth.stop(now, rate, speed, clock, b?.latest(front)?.takeIf { it >= 0 } ?: clock.toLong(), interval, end)
        }
        if (rate <= 0f) resumeAt = SystemClock.elapsedRealtime()
        move = next
        following = b != null
        b?.move(front, next)
        logTiming("${if (active) "start" else "stop"} from ${"%.2f".format(rate)}x over ${next.lengthMs.toLong()} ms")
        handler.removeCallbacks(drive)
        drive.run()
        p.playWhenReady = true
    }

    /** Pause in place: keep the displayed frame, then restore the normal speed parameter while paused. */
    private fun pauseNow() {
        val p = players[front]
        p?.playWhenReady = false
        p?.setPlaybackSpeed(speed)
        rate = 0f
        logTiming("paused")
    }

    private fun logTiming(what: String) {
        if (debuggable) Log.i("VideoRamp", "$what (+${SystemClock.elapsedRealtime() - requestedAt} ms after the request)")
    }

    /** Keeps the player at the speed of [move], and close to the moment that the picture has reached. */
    private val drive = object : Runnable {
        override fun run() {
            val m = move ?: return
            if (released) return
            val now = System.nanoTime()
            rate = m.rate(now)
            if (m.done(now)) {
                move = null
                if (m.to <= 0f) pauseNow() else { rate = m.to; players.forEach { it?.setPlaybackSpeed(rate) }; logTiming("at speed") }
                return
            }
            if (following) players[front]?.let {
                val behind = ((m.clock(now) - it.currentPosition * 1000.0) / 1_000_000).toFloat()
                it.setPlaybackSpeed((rate + behind * CATCH_UP).coerceIn(MIN_SPEED, rate + 0.3f))
            } else players.forEach { it?.setPlaybackSpeed(maxOf(rate, MIN_SPEED)) }
            handler.postDelayed(this, DRIVE_TICK_MS)
        }
    }

    fun release() {
        if (released) return
        released = true
        handler.removeCallbacksAndMessages(null)
        pictureAnim.cancel()
        colorAnim.cancel()
        views.forEach { it.setLayerPaint(null); it.removeOnLayoutChangeListener(onLayout) }
        players.forEach { it?.release() }
        players.fill(null)
        if (blender != null) views.forEach { it.surfaceTextureListener = null }
        blender?.release()      // after the players, and before anything else may draw into the views
    }

    private fun nextOf(i: Int) = (i + 1) % sources.size

    private fun buildPlayer(slot: Int): ExoPlayer =
        ExoPlayer.Builder(context)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(1_500, 4_000, 250, 500).build())
            .build()
            .apply {
                volume = 0f
                trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
                videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                repeatMode = Player.REPEAT_MODE_OFF
                setPlaybackSpeed(speed)
                blender?.let { setVideoSurface(it.open(slot)) } ?: setVideoTextureView(views[slot])
                val probe = if (debuggable) pacingProbe(slot) else null
                setVideoFrameMetadataListener { time, release, format, mediaFormat ->
                    drawn[slot].add(release, time)
                    probe?.onVideoFrameAboutToBeRendered(time, release, format, mediaFormat)
                }
                addListener(object : Player.Listener {
                    override fun onVideoSizeChanged(size: androidx.media3.common.VideoSize) {
                        if (size.width <= 0 || size.height <= 0) return
                        sizes[slot] = size.width * size.pixelWidthHeightRatio to size.height.toFloat()
                        part(slot).let { blender?.part(slot, it.x, it.y, it.w, it.h) }
                        crop(slot)
                    }

                    // Otherwise the blender tells when the picture has reached the view.
                    override fun onRenderedFirstFrame() { if (blender == null) onFirstPicture(slot) }

                    override fun onPlaybackStateChanged(state: Int) {
                        // Safety net if the cross-fade window was missed: switch to the standby, or cut.
                        if (state == Player.STATE_ENDED && slot == front && !transitioning) {
                            val standby = players[1 - front]
                            if (standby != null && standby.playbackState == Player.STATE_READY) beginTransition() else hardCut()
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) = onError(slot, error)
                })
            }

    private val debuggable = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /**
     * Debug builds only: logs how many 60 Hz refreshes each source frame is held for. An even count
     * (all 4s, all 8s) means smooth pacing; a mix such as 2/3/3 is judder from a speed that does not
     * divide the display rate.
     */
    private fun pacingProbe(slot: Int) = object : androidx.media3.exoplayer.video.VideoFrameMetadataListener {
        private var lastNs = 0L
        private val holds = HashMap<Long, Int>()
        private var frames = 0
        override fun onVideoFrameAboutToBeRendered(presentationTimeUs: Long, releaseTimeNs: Long, format: androidx.media3.common.Format, mediaFormat: android.media.MediaFormat?) {
            if (slot != front || transitioning) { lastNs = 0; return }
            if (resumeAt != 0L) { Log.i("VideoRamp", "first frame ${SystemClock.elapsedRealtime() - resumeAt} ms after resume"); resumeAt = 0L }
            if (lastNs != 0L) {
                val refreshes = Math.round((releaseTimeNs - lastNs) / 16_666_667.0)
                holds[refreshes] = (holds[refreshes] ?: 0) + 1
                if (++frames % 90 == 0) {
                    Log.i("VideoPacing", "speed=${speed}x  frame hold in 60Hz refreshes (count): ${holds.toSortedMap()}")
                    holds.clear()
                }
            }
            lastNs = releaseTimeNs
        }
    }

    private fun load(slot: Int, index: Int, from: Long = 0L) {
        val p = players[slot] ?: return
        held[slot] = index
        drawn[slot].clear()
        part(slot).let { blender?.expect(slot, it.x, it.y, it.w, it.h) }
        if (blender == null) crop(slot)
        p.setMediaItem(MediaItem.fromUri(sources[index]), from)
        p.playWhenReady = false
        p.prepare()
    }

    private val monitor = object : Runnable {
        override fun run() {
            if (released) return
            val p = players[front]
            if (active && !suspended && !transitioning && p != null && p.playbackState == Player.STATE_READY && p.duration != C.TIME_UNSET) {
                // Speed stretches or squeezes the clip on screen, so measure the remaining time and the
                // dissolve in wall-clock terms, not media time.
                val wallRemaining = ((p.duration - p.currentPosition) / speed).toLong()
                val fade = fadeFor((p.duration / speed).toLong())
                val standby = players[1 - front]
                if (standby == null && shownFully && !singleMode && wallRemaining <= fade + LEAD_MS) createStandby()
                if (standby != null && wallRemaining <= fade && standby.playbackState == Player.STATE_READY) beginTransition()
                else if (wallRemaining <= HARD_CUT_MS && (standby == null || standby.playbackState != Player.STATE_READY)) hardCut()
            }
            handler.postDelayed(this, 80)
        }
    }

    private fun fadeFor(duration: Long) = minOf(CROSSFADE_MS, duration / 3)

    /**
     * The two views are stacked in a fixed order (index [TOP] is drawn over the other), so the dissolve
     * always fades the top view: in when it is the incoming clip, out when it is the outgoing one. The
     * lower view simply sits at full opacity underneath.
     */
    private fun beginTransition() {
        val incoming = 1 - front
        val outgoing = front
        val inPlayer = players[incoming] ?: return
        transitioning = true
        if (move != null) {
            // Still starting up: both clips go on gaining speed together. Slowing down is taken up again after the dissolve.
            blender?.plain(outgoing)
            following = false
            if (!active) { handler.removeCallbacks(drive); move = null }
        }
        if (rate <= 0f) rate = speed
        inPlayer.setPlaybackSpeed(maxOf(rate, MIN_SPEED))
        inPlayer.playWhenReady = true
        val duration = fadeFor(((players[outgoing]?.duration?.takeIf { it != C.TIME_UNSET } ?: (CROSSFADE_MS * 3)) / speed).toLong())
        val top = views[TOP]
        if (incoming == TOP) top.alpha = 0f else views[incoming].alpha = 1f
        pictureAnim.start(duration, { top.alpha = if (incoming == TOP) it else 1f - it }) { finishTransition(outgoing, incoming) }
    }

    private fun finishTransition(outgoing: Int, incoming: Int) {
        if (released) return
        front = incoming
        views[incoming].alpha = 1f
        views[outgoing].alpha = 0f
        // The finished clip's decoder is released; a new one is created again before the next dissolve.
        players[outgoing]?.release()
        players[outgoing] = null
        transitioning = false
        errors = 0          // a clip played to its end, so earlier failures no longer count
        if (!active) { fadeColour(); applyActive() }
    }

    private fun onError(slot: Int, error: PlaybackException) {
        Log.w(TAG, "player $slot failed on ${sources[held[slot]]}", error)
        if (released) return
        if (slot != front) {
            // The second decoder could not start (common on small devices). Keep playing with one, cut between clips.
            singleMode = true
            if (transitioning) {
                pictureAnim.cancel()
                views[front].alpha = 1f
                views[slot].alpha = 0f
                transitioning = false
            }
            players[slot]?.release()
            players[slot] = null
            return
        }
        if (++errors > sources.size * 2 + 2) {
            // Give up: free the decoder and let the still wallpaper show instead of a black or frozen picture.
            releaseStandby()
            players[slot]?.release()
            players[slot] = null
            transitioning = false
            pictureAnim.cancel()
            views.forEach { it.alpha = 0f }
            onShown(false)
            return
        }
        load(slot, nextOf(held[slot]))
        if (slot == front) {
            players[slot]?.playWhenReady = true
            if (!shown) return
        }
    }

    companion object {
        private const val TAG = "VideoLoop"
        private const val TOP = 1
        private const val STILL_WIDTH = 1920f
        private const val DESATURATE_MS = 2_200L     // without easing
        const val PAUSED_SATURATION = 0.25f   // colour left while paused: 25% of full
        private const val RESATURATE_MS = 2_000L
        private const val MIN_FADE_MS = 150L
        private const val DRIVE_TICK_MS = 40L
        /** A player that is a tenth of a second behind plays 0.3x faster. */
        private const val CATCH_UP = 3f
        private const val MIN_SPEED = 0.02f          // the player takes no speed of zero
        /** How long before a dissolve the second decoder is created, so it is ready with its first frame. */
        private const val LEAD_MS = 3_000L
        private const val HARD_CUT_MS = 150L
        const val CROSSFADE_MS = 1_200L
        const val FADE_IN_MS = 350L
        private const val RESUME_FADE_MS = 100L      // over the same picture
    }
}

/**
 * The last frame of the video wallpaper. It stands in for the video wherever no decoder runs, and until one has started again,
 * so the picture never jumps or goes dark on the way from one screen to another.
 */
object VideoStill {
    /** [rough] means that the image may be a few rows out of place, see [exact]. */
    class Frame(val key: String, val position: Long, val image: ImageBitmap?, val saturation: Float, val rough: Boolean = false, val part: VideoPart? = null)

    internal var live: VideoLoop? = null
    var frame by mutableStateOf<Frame?>(null); private set

    /** A picture that shows another part of the video than [parts] say now is of no use. Its place in the video still is. */
    fun of(sources: List<String>, parts: Map<String, VideoPart>): Frame? =
        frame?.takeIf { it.key in sources }?.let { if (it.image == null || it.part == parts[it.key]) it else Frame(it.key, it.position, null, it.saturation) }
    /** The frame on screen now. */
    suspend fun take(context: Context): ImageBitmap? = live?.frame()?.let { if (it.rough) exact(context, it) ?: it.image else it.image }

    /** The same frame read from the file, where every row is in its place. It takes a moment. */
    private suspend fun exact(context: Context, f: Frame): ImageBitmap? = withContext(Dispatchers.IO) { VideoThumbs.frame(context, f.key, full = true, at = f.position) }

    private val scope = CoroutineScope(Dispatchers.Main)
    internal fun keep(context: Context, loop: VideoLoop?, picture: Boolean) {
        val f = loop?.frame(picture) ?: return
        frame = f
        if (f.rough && f.image != null) scope.launch {
            val image = exact(context, f)
            if (image != null && frame === f) frame = Frame(f.key, f.position, image, f.saturation, part = f.part)
        }
    }
    /** Gives the memory of the picture back, and still knows where the video was. */
    fun drop() { frame = frame?.let { if (it.image == null) it else VideoStill.Frame(it.key, it.position, null, it.saturation, part = it.part) } }
}

/** The kept frame of [sources], or their first one while there is none. */
@Composable
fun VideoStillLayer(sources: List<String>, modifier: Modifier = Modifier.fillMaxSize()) {
    val context = LocalContext.current
    val kept = VideoStill.of(sources, VideoParts.of(context, sources))
    val first = rememberVideoFrame(if (kept?.image == null) kept?.key ?: sources.firstOrNull() else null, full = true, at = kept?.position ?: 0L)
    val image = kept?.image ?: first ?: return
    val faded = kept != null && kept.saturation < 0.999f
    val filter = remember(kept) { if (faded) androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(kept!!.saturation) }) else null }
    Image(image, contentDescription = null, contentScale = ContentScale.Crop, colorFilter = filter, modifier = modifier)
}

/** How long after a failure the videos are tried again. */
private const val RETRY_MS = 15_000L

/** Plays [sources] in a loop, going on where they stopped. Without [live] no decoder runs and the last frame stays. */
@Composable
fun VideoWallpaper(sources: List<String>, speed: Float = 1f, active: Boolean = true, smooth: Boolean = true, colorFade: Boolean = true, fallback: String = Wallpapers.DEFAULT, live: Boolean = true, modifier: Modifier = Modifier.fillMaxSize()) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val views = remember { Array(2) { TextureView(context).apply { alpha = 0f } } }
    var running by remember { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }

    val currentActive by rememberUpdatedState(active)
    var loopRef by remember { mutableStateOf<VideoLoop?>(null) }
    // No file could be played, for example because the USB drive is out or not ready yet: show the still wallpaper and keep trying.
    var failed by remember(sources) { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(running, failed, attempt) { if (running && failed) { delay(RETRY_MS); attempt++ } }
    val low = remember { LowMem.isLow(context) }
    // Once the video covers it, the still picture below is not needed. Small devices give its memory back.
    var playing by remember { mutableStateOf(false) }
    var covered by remember { mutableStateOf(false) }
    LaunchedEffect(playing) { covered = false; if (playing) { delay(700); covered = true; if (low) VideoStill.drop() } }
    // The view that keeps showing the last frame after its decoder is gone.
    val retained = remember { intArrayOf(-1) }
    val parts = VideoParts.of(context, sources)
    val before = remember { arrayOf(parts) }
    var decoding by remember { mutableStateOf(live) }
    LaunchedEffect(live) {
        if (!live) kotlinx.coroutines.withTimeoutOrNull(5_000) { while (loopRef?.busy == true) delay(50) }
        decoding = live
    }
    DisposableEffect(running, decoding, sources, parts, attempt) {
        val still = VideoStill.of(sources, parts)
        // Another part of the video was chosen: the view that kept its picture shows the old one, so it goes at once.
        if (still != null && before[0][still.key] != parts[still.key]) { retained[0] = -1; views.forEach { it.alpha = 0f } }
        before[0] = parts
        val loop = if (running && decoding) VideoLoop(context, views, sources.map(Uri::parse), speed, currentActive, smooth, colorFade, { ok -> failed = !ok; playing = ok }, still, if (still != null) retained[0] else -1, parts).also { it.start() } else null
        loopRef = loop
        // Only a video that plays here keeps the screen on, not its still picture behind the other screens.
        views.forEach { it.keepScreenOn = loop != null }
        if (loop != null) VideoStill.live = loop
        onDispose { VideoStill.keep(context.applicationContext, loop, picture = !low); if (loop != null) retained[0] = loop.visible; loop?.release(); loopRef = null; playing = false; if (VideoStill.live === loop) VideoStill.live = null }
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START && !running) { running = true; attempt++ }
            // The picture has to be kept now: by the time the screen has stopped, Android has cleared the views.
            // Pressing Home while the launcher is in front pauses and resumes it at once, before anything is composed again.
            if (event == Lifecycle.Event.ON_RESUME) loopRef?.setHeld(false)
            if (event == Lifecycle.Event.ON_PAUSE) { loopRef?.setHeld(true); VideoStill.keep(context.applicationContext, loopRef, picture = !low) }
            if (event == Lifecycle.Event.ON_STOP) {
                // Nothing is composed any more once the screen has stopped, so the decoder is let go right here.
                running = false
                playing = false
                loopRef?.release()
                views.forEach { it.alpha = 0f }
                loopRef = null
                retained[0] = -1
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(speed, smooth, colorFade, loopRef) { loopRef?.configure(speed, smooth, colorFade) }
    LaunchedEffect(active, loopRef) { loopRef?.setActive(active) }

    // Pause the instant the launcher stops being the foreground (PAUSE), long before STOP releases it.
    var resumed by remember { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumed = true
            if (event == Lifecycle.Event.ON_PAUSE) resumed = false
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(resumed, loopRef) { loopRef?.setHeld(!resumed) }

    Box(modifier) {
        if (failed) WallpaperLayer(fallback) else if (!playing || !covered) VideoStillLayer(sources)
        AndroidView(factory = { views[0] }, modifier = Modifier.fillMaxSize())
        AndroidView(factory = { views[1] }, modifier = Modifier.fillMaxSize())
    }
}
