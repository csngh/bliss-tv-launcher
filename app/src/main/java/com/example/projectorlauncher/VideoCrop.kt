package com.example.projectorlauncher

/** The part of a video that is visible on screen, as shares of its width and height, from the top left corner. */
data class VideoPart(val x: Float, val y: Float, val w: Float, val h: Float) {
    val whole: Boolean get() = this == WHOLE
    companion object { val WHOLE = VideoPart(0f, 0f, 1f, 1f) }
}

/** The arithmetic of choosing a 16:9 part of a video of any shape. */
object VideoCrop {
    /**
     * Whether videos of another shape can be used, with a part of them chosen on [VideoCropScreen]. Switched off on purpose:
     * all of it is kept and works, but only 16:9 videos are offered. The texts on what a video must be follow this too.
     */
    const val ENABLED = false

    /** Wallpaper is 16:9, whatever size the screen reports: a bar or a notch must not change how a video is used. */
    const val ASPECT = 16f / 9f
    private const val TOLERANCE = 0.02f
    /** The smallest part, as a share of the largest one. A smaller one would look coarse on a big screen. */
    const val SMALLEST = 0.4f
    const val SIZE_STEP = 0.05f
    /** One press moves the frame by this share of its own width. */
    const val MOVE_STEP = 0.05f
    private const val EDGE = 0.0005f

    /** False for a video that already has the shape of the screen, and for one whose size is not known. */
    fun needed(width: Int, height: Int): Boolean =
        width > 0 && height > 0 && Math.abs(width.toFloat() / height - ASPECT) / ASPECT > TOLERANCE

    /** The largest 16:9 part, in the middle. The whole video when it has that shape already. */
    fun middle(width: Int, height: Int): VideoPart {
        if (!needed(width, height)) return VideoPart.WHOLE
        val shape = width.toFloat() / height
        val w = minOf(1f, ASPECT / shape)
        val h = minOf(1f, shape / ASPECT)
        return VideoPart((1f - w) / 2, (1f - h) / 2, w, h)
    }

    /** How large [part] is, from [SMALLEST] to 1. */
    fun size(part: VideoPart, width: Int, height: Int): Float = part.w / middle(width, height).w

    /** Makes [part] as large as [size] says, around its own middle and never beyond the edges. */
    fun resize(part: VideoPart, size: Float, width: Int, height: Int): VideoPart {
        val most = middle(width, height)
        val k = size.coerceIn(SMALLEST, 1f)
        val w = most.w * k; val h = most.h * k
        return place(part.x + (part.w - w) / 2, part.y + (part.h - h) / 2, w, h)
    }

    /** One press on Up (+1) or Down (-1). */
    fun step(part: VideoPart, by: Int, width: Int, height: Int): VideoPart =
        resize(part, (Math.round(size(part, width, height) / SIZE_STEP) + by) * SIZE_STEP, width, height)

    /** One press on an arrow. The same distance on screen in every direction. */
    fun move(part: VideoPart, dx: Int, dy: Int, width: Int, height: Int): VideoPart {
        val step = part.w * MOVE_STEP
        return shift(part, dx * step, dy * step * width / height)
    }

    /** Moves [part] by shares of the video. */
    fun shift(part: VideoPart, dx: Float, dy: Float): VideoPart = place(part.x + dx, part.y + dy, part.w, part.h)

    private fun place(x: Float, y: Float, w: Float, h: Float) =
        VideoPart(x.coerceIn(0f, maxOf(0f, 1f - w)), y.coerceIn(0f, maxOf(0f, 1f - h)), w, h)

    fun roomLeft(p: VideoPart) = p.x > EDGE
    fun roomRight(p: VideoPart) = p.x + p.w < 1f - EDGE
    fun roomUp(p: VideoPart) = p.y > EDGE
    fun roomDown(p: VideoPart) = p.y + p.h < 1f - EDGE

    /** Scale and offset that make [part] of a picture cover a view. The picture is stretched over the whole view and is [w] by [h] in truth. */
    class Cover(val sx: Float, val sy: Float, val tx: Float, val ty: Float)
    fun cover(viewW: Float, viewH: Float, w: Float, h: Float, part: VideoPart): Cover? {
        if (viewW <= 0f || viewH <= 0f || w <= 0f || h <= 0f) return null
        val k = maxOf(viewW / (w * part.w), viewH / (h * part.h))
        val sx = w * k / viewW; val sy = h * k / viewH
        return Cover(sx, sy, viewW * (0.5f - sx * (part.x + part.w / 2)), viewH * (0.5f - sy * (part.y + part.h / 2)))
    }

    /** One line per video: the part, then the address, which may hold spaces. */
    fun write(parts: Map<String, VideoPart>): String = parts.entries.joinToString("\n") { (key, p) -> "${p.x} ${p.y} ${p.w} ${p.h} $key" }

    fun read(text: String): Map<String, VideoPart> = text.split('\n').mapNotNull { line ->
        val f = line.split(' ', limit = 5)
        if (f.size < 5) return@mapNotNull null
        val n = f.take(4).map { it.toFloatOrNull() ?: return@mapNotNull null }
        val good = n.all { it in 0f..1f } && n[2] > 0f && n[3] > 0f && n[0] + n[2] <= 1.001f && n[1] + n[3] <= 1.001f
        if (good) f[4] to VideoPart(n[0], n[1], n[2], n[3]) else null
    }.toMap()
}
