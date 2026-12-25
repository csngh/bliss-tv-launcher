package com.example.projectorlauncher.smoothing

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Stands between the player and the view. At full speed every frame goes straight through. While the video slows down or starts,
 * the last frames are kept and two neighbours are blended at each refresh of the display, so the picture moves on evenly even
 * when the video has only a few new frames a second.
 *
 * All drawing happens on a thread of its own. The callbacks arrive on the main thread.
 */
class FrameBlender(
    /** The moment in the video of the frame with this time stamp, in microseconds. */
    private val timeOf: (slot: Int, stamp: Long) -> Long?,
    private val onFirstPicture: (slot: Int) -> Unit,
    /** The graphics chip cannot do it. The player has to draw into the views itself. */
    private val onBroken: () -> Unit,
) {
    private class Kept(val texture: Int, val target: Int, val width: Int, val height: Int) { var time = 0L; var stamp = 0L }

    private inner class Slot(val index: Int) {
        var input: SurfaceTexture? = null
        var inputSurface: Surface? = null
        var texture = 0
        val matrix = FloatArray(16)
        /** Picks the visible part out of the video. Null when all of it is visible. */
        var part: FloatArray? = null
        var next: FloatArray? = null
        var waiting = false
        var output: EGLSurface? = null
        var hasFrame = false
        var announced = false
        var stamp = 0L
        /** Oldest first. */
        val kept = ArrayList<Kept>()
        val spare = ArrayList<Kept>()
        var move: Move? = null
        /** Standing still on a frame that was reached by slowing down. */
        var resting = false
        var time = 0.0
        var last: Triple<Long, Long, Float>? = null
        // Read by the main thread.
        @Volatile var latest = -1L
        @Volatile var interval = 0L
        @Volatile var shown = -1L
        @Volatile var settling = false
    }

    private val slots = Array(2) { Slot(it) }
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("FrameBlender", android.os.Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val gl = Handler(thread.looper)
    @Volatile private var broken = false
    @Volatile private var released = false

    private var display: EGLDisplay? = null
    private var context: EGLContext? = null
    private var config: EGLConfig? = null
    private var idle: EGLSurface? = null
    private var videoProgram = 0
    private var blendProgram = 0
    private var ticking = false

    init { run { setUp() } }

    /** Runs [work] on the drawing thread. Any failure there ends in [onBroken] instead of a crash. */
    private fun run(work: () -> Unit) {
        gl.post {
            if (broken || released) return@post
            try { work() } catch (e: RuntimeException) { fail(e) }
        }
    }

    private fun fail(e: RuntimeException) {
        if (broken || released) return
        broken = true
        Log.w(TAG, "blending is not possible", e)
        main.post { if (!released) onBroken() }
    }

    // ---- called on the main thread

    /** A new place for a player to draw into. The one before is closed, so its player has to be gone. */
    fun open(slot: Int): Surface {
        val texture = SurfaceTexture(false)
        texture.setOnFrameAvailableListener({ t -> run { onFrame(slots[slot], t) } }, gl)
        val surface = Surface(texture)
        run {
            val s = slots[slot]
            close(s)
            current(s)
            s.texture = newTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
            texture.attachToGLContext(s.texture)
            s.input = texture; s.inputSurface = surface
        }
        return surface
    }

    /** The view to draw into. */
    fun attach(slot: Int, view: SurfaceTexture) = run {
        val s = slots[slot]
        drop(s)
        val made = EGL14.eglCreateWindowSurface(display, config, view, intArrayOf(EGL14.EGL_NONE), 0)
        check(made != null && made != EGL14.EGL_NO_SURFACE) { "no surface: ${EGL14.eglGetError()}" }
        s.output = made
        current(s)
        EGL14.eglSwapInterval(display, 0)      // a view that is not visible takes no frames, and must not hold up the other one
        redraw(s)
    }

    /** The view is about to lose its surface. Returns once nothing draws into it any more. */
    fun detach(slot: Int) = wait { drop(slots[slot]) }

    /** The view has a new size. */
    fun resized(slot: Int) = run { redraw(slots[slot]); redraw(slots[slot]) }       // the first one still has the old size

    fun move(slot: Int, move: Move) = run {
        val s = slots[slot]
        // The frame on screen has to be there from the beginning.
        if (s.kept.isEmpty() && s.hasFrame) keep(s)
        s.move = move; s.resting = false; s.settling = false; s.last = null
        tick()
    }

    /** Back to single frames at once. The nearest whole frame stays until the next one arrives. */
    fun plain(slot: Int) = run {
        val s = slots[slot]
        if (s.move == null && !s.resting) return@run
        s.move = null; s.resting = false; s.settling = false
        if (s.kept.isNotEmpty()) { s.time = nearest(s).toDouble(); s.last = null; show(s) }
        free(s)
    }

    /** The visible part of the clip that comes next, as shares from the top left. It counts from the first frame of that clip on. */
    fun expect(slot: Int, x: Float, y: Float, w: Float, h: Float) = run { slots[slot].let { it.next = region(x, y, w, h); it.waiting = true } }

    /** The same for the clip that is there now, once its size is known. */
    fun part(slot: Int, x: Float, y: Float, w: Float, h: Float) = run {
        val s = slots[slot]
        val part = region(x, y, w, h)
        if (s.waiting) s.next = part
        else if (!(part contentEquals s.part)) { s.part = part; free(s); redraw(s) }
    }

    private fun region(x: Float, y: Float, w: Float, h: Float): FloatArray? =
        if (w >= 1f && h >= 1f) null else floatArrayOf(w, 0f, 0f, 0f, 0f, h, 0f, 0f, 0f, 0f, 1f, 0f, x, 1f - y - h, 0f, 1f)      // the picture starts at the bottom here

    /** The newest frame that has arrived, or -1. */
    fun latest(slot: Int) = slots[slot].latest
    /** The frame on screen, or -1. */
    fun shown(slot: Int) = slots[slot].shown
    /** From one frame to the next, or 0 when not known yet. */
    fun interval(slot: Int) = slots[slot].interval
    fun settling(slot: Int) = slots[slot].settling

    fun release() {
        if (released) return
        wait {
            slots.forEach { runCatching { close(it) }; runCatching { drop(it) } }
            if (display != null) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (idle != null) EGL14.eglDestroySurface(display, idle)
                if (context != null) EGL14.eglDestroyContext(display, context)
                EGL14.eglReleaseThread()       // the display itself is shared with the rest of the app and stays
            }
        }
        released = true
        thread.quitSafely()
    }

    private fun wait(work: () -> Unit) {
        if (released) return
        val done = CountDownLatch(1)
        gl.post { try { work() } catch (e: RuntimeException) { Log.w(TAG, "clean-up", e) } finally { done.countDown() } }
        done.await(1, TimeUnit.SECONDS)
    }

    // ---- on the drawing thread

    private fun onFrame(s: Slot, from: SurfaceTexture) {
        if (from !== s.input) return
        current(s)
        from.updateTexImage()
        from.getTransformMatrix(s.matrix)
        if (s.waiting) { s.waiting = false; if (!(s.next contentEquals s.part)) { s.part = s.next; free(s) } }
        s.stamp = from.timestamp
        s.hasFrame = true
        val time = timeOf(s.index, s.stamp) ?: 0L
        val step = time - s.latest
        if (s.latest >= 0 && (step < 0 || step > 1_000_000)) { s.interval = 0; free(s) }      // another clip, or back to the start
        else if (s.latest >= 0 && step > 0 && (s.interval == 0L || step < s.interval * 3 / 2)) s.interval = step
        s.latest = time
        if (s.move != null || s.resting) keep(s) else redraw(s)
    }

    private fun redraw(s: Slot) {
        if (s.output == null || !s.hasFrame) return
        if (s.kept.isNotEmpty()) { s.last = null; show(s); return }
        current(s)
        val (w, h) = size(s)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        drawVideo(s, w, h)
        swap(s, s.latest, s.stamp)
    }

    /** Copies the newest frame, because the player's own one is replaced by the next. */
    private fun keep(s: Slot) {
        if (s.kept.lastOrNull()?.time == s.latest) return
        current(s)
        val (w, h) = size(s)
        val k = minOf(1f, 1920f / maxOf(w, 1), 1080f / maxOf(h, 1))
        val place = when {
            s.kept.size == KEEP -> s.kept.removeAt(0)
            s.spare.isNotEmpty() -> s.spare.removeAt(s.spare.lastIndex)
            else -> newKept(maxOf(1, Math.round(w * k)), maxOf(1, Math.round(h * k)))
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, place.target)
        drawVideo(s, place.width, place.height)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        place.time = s.latest; place.stamp = s.stamp
        s.kept.add(place)
    }

    private fun tick() {
        if (ticking) return
        ticking = true
        Choreographer.getInstance().postFrameCallback { now ->
            ticking = false
            if (!broken && !released) try {
                var more = false
                slots.forEach { if (step(it, now)) more = true }
                if (more) tick()
            } catch (e: RuntimeException) { fail(e) }
        }
    }

    /** Shows [s] as it should be at [now]. True while it goes on. */
    private fun step(s: Slot, now: Long): Boolean {
        val move = s.move
        if (move != null) {
            val interval = s.interval.takeIf { it > 0 } ?: UNKNOWN_INTERVAL
            s.time = Smooth.picture(move, now, interval)
            show(s)
            if (!move.done(now)) return true
            s.move = null
            if (move.to > 0f) { free(s); return false }
            s.resting = true
            s.settling = true
        }
        if (!s.settling || s.kept.isEmpty()) { s.settling = false; return false }
        // Normally the stop ends on a frame. If the video had other plans, the last blend clears up within a moment.
        val goal = nearest(s)
        s.time += (goal - s.time) * 0.15
        if (Math.abs(goal - s.time) < 1_000) { s.time = goal.toDouble(); s.settling = false }
        show(s)
        return s.settling
    }

    private fun nearest(s: Slot) = s.kept.minByOrNull { Math.abs(it.time - s.time) }!!.time

    private fun show(s: Slot) {
        if (s.kept.isEmpty() || s.output == null) return
        val (i, j, share) = Smooth.pick(s.time, LongArray(s.kept.size) { s.kept[it].time })
        val a = s.kept[i]; val b = s.kept[j]
        val last = s.last
        if (last != null && last.first == a.time && last.second == b.time && Math.abs(last.third - share) < 1f / 256 && share != 0f) return
        s.last = Triple(a.time, b.time, share)
        current(s)
        val (w, h) = size(s)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glUseProgram(blendProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, a.texture)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, b.texture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(blendProgram, "a"), 0)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(blendProgram, "b"), 1)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(blendProgram, "share"), share)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(blendProgram, "place"), 1, false, IDENTITY, 0)
        drawAll(w, h)
        val near = if (share >= 0.5f) b else a
        swap(s, near.time, near.stamp)
    }

    private fun drawVideo(s: Slot, w: Int, h: Int) {
        GLES20.glUseProgram(videoProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, s.texture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(videoProgram, "video"), 0)
        val place = s.part?.let { part -> FloatArray(16).also { android.opengl.Matrix.multiplyMM(it, 0, s.matrix, 0, part, 0) } } ?: s.matrix
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(videoProgram, "place"), 1, false, place, 0)
        drawAll(w, h)
    }

    private fun drawAll(w: Int, h: Int) {
        GLES20.glViewport(0, 0, w, h)
        GLES20.glEnableVertexAttribArray(0)
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, CORNERS)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun swap(s: Slot, time: Long, stamp: Long) {
        // The view passes this stamp on, which is how the launcher knows which frame it shows.
        EGLExt.eglPresentationTimeANDROID(display, s.output, stamp)
        check(EGL14.eglSwapBuffers(display, s.output)) { "swap: ${EGL14.eglGetError()}" }
        s.shown = time
        if (!s.announced) { s.announced = true; main.post { if (!released) onFirstPicture(s.index) } }
    }

    private fun size(s: Slot): Pair<Int, Int> {
        val out = s.output ?: return 1920 to 1080
        val v = IntArray(2)
        EGL14.eglQuerySurface(display, out, EGL14.EGL_WIDTH, v, 0)
        EGL14.eglQuerySurface(display, out, EGL14.EGL_HEIGHT, v, 1)
        return v[0] to v[1]
    }

    private fun current(s: Slot) {
        val to = s.output ?: idle
        check(EGL14.eglMakeCurrent(display, to, to, context)) { "make current: ${EGL14.eglGetError()}" }
    }

    /** The view is let go. What it shows stays there. */
    private fun drop(s: Slot) {
        val out = s.output ?: return
        s.output = null
        EGL14.eglMakeCurrent(display, idle, idle, context)
        EGL14.eglDestroySurface(display, out)
    }

    private fun close(s: Slot) {
        s.input?.release(); s.inputSurface?.release()
        s.input = null; s.inputSurface = null
        if (s.texture != 0) { current(s); GLES20.glDeleteTextures(1, intArrayOf(s.texture), 0); s.texture = 0 }
        free(s)
        s.move = null; s.resting = false; s.settling = false
        s.hasFrame = false; s.announced = false; s.latest = -1; s.interval = 0; s.shown = -1
    }

    /** Gives the memory of the kept frames back. */
    private fun free(s: Slot) {
        if (s.kept.isEmpty() && s.spare.isEmpty()) return
        current(s)
        (s.kept + s.spare).forEach { GLES20.glDeleteFramebuffers(1, intArrayOf(it.target), 0); GLES20.glDeleteTextures(1, intArrayOf(it.texture), 0) }
        s.kept.clear(); s.spare.clear(); s.last = null
    }

    private fun newTexture(kind: Int): Int {
        val id = IntArray(1)
        GLES20.glGenTextures(1, id, 0)
        GLES20.glBindTexture(kind, id[0])
        GLES20.glTexParameteri(kind, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(kind, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(kind, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(kind, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return id[0]
    }

    private fun newKept(w: Int, h: Int): Kept {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        val texture = newTexture(GLES20.GL_TEXTURE_2D)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        val id = IntArray(1)
        GLES20.glGenFramebuffers(1, id, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, id[0])
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, texture, 0)
        check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) { "no room to keep a frame" }
        return Kept(texture, id[0], w, h)
    }

    private fun setUp() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(display != null && EGL14.eglInitialize(display, version, 0, version, 1)) { "no display" }
        val wanted = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE,
        )
        val found = arrayOfNulls<EGLConfig>(1); val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, wanted, 0, found, 0, 1, count, 0) && count[0] > 0) { "no configuration" }
        config = found[0]
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        check(context != null && context != EGL14.EGL_NO_CONTEXT) { "no context: ${EGL14.eglGetError()}" }
        idle = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, idle, idle, context)) { "make current: ${EGL14.eglGetError()}" }
        videoProgram = program("#extension GL_OES_EGL_image_external : require\n$PRECISION\nvarying vec2 at; uniform samplerExternalOES video;\nvoid main() { gl_FragColor = vec4(texture2D(video, at).rgb, 1.0); }")
        blendProgram = program("$PRECISION\nvarying vec2 at; uniform sampler2D a; uniform sampler2D b; uniform float share;\nvoid main() { gl_FragColor = vec4(mix(texture2D(a, at).rgb, texture2D(b, at).rgb, share), 1.0); }")
    }

    private fun program(fragment: String): Int {
        val id = GLES20.glCreateProgram()
        for ((kind, code) in listOf(GLES20.GL_VERTEX_SHADER to VERTEX, GLES20.GL_FRAGMENT_SHADER to fragment)) {
            val shader = GLES20.glCreateShader(kind)
            GLES20.glShaderSource(shader, code)
            GLES20.glCompileShader(shader)
            GLES20.glAttachShader(id, shader)
            GLES20.glDeleteShader(shader)
        }
        GLES20.glBindAttribLocation(id, 0, "corner")
        GLES20.glLinkProgram(id)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "shader: ${GLES20.glGetProgramInfoLog(id)}" }
        return id
    }

    private companion object {
        const val TAG = "FrameBlender"
        /** The two frames being blended, and one that may arrive early. */
        const val KEEP = 3
        const val UNKNOWN_INTERVAL = 41_667L
        const val VERTEX = "attribute vec2 corner; uniform mat4 place; varying vec2 at;\nvoid main() { gl_Position = vec4(corner, 0.0, 1.0); at = (place * vec4(corner * 0.5 + 0.5, 0.0, 1.0)).xy; }"
        const val PRECISION = "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n#else\nprecision mediump float;\n#endif"
        val IDENTITY = FloatArray(16) { if (it % 5 == 0) 1f else 0f }
        val CORNERS = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }!!
    }
}
