package com.example.projectorlauncher.smoothing

/** The version of this easing alone. See CHANGELOG.md in this folder. */
const val SMOOTHING_VERSION = "1.0.4"

/** How the video slows to a stop and starts again. Everything here is plain arithmetic, in microseconds of the video. */
object Smooth {
    /** From full speed to a stop, and the other way round. */
    const val MS = 2_800L
    private const val EARLY_MS = 50.0
    private const val MIN_MS = 200L
    /** Below this many new pictures a second, single frames begin to show. */
    private const val STEADY_FPS = 16.8f

    /** Leaves and arrives gently: 0 to 1, the same shape both ways. */
    fun curve(t: Float): Float { val x = t.coerceIn(0f, 1f); return x * x * (3f - 2f * x) }

    /** How far the frames are blended at [rate], from 0 (single frames) to 1. Always 0 at the full [speed]. */
    fun blend(rate: Float, speed: Float, intervalUs: Long): Float {
        val top = (STEADY_FPS * intervalUs / 1_000_000f / speed).coerceIn(0.2f, 0.9f)
        return 1f - curve((rate / speed - top / 2) / (top / 2))
    }

    /**
     * The moment of the video to show. At full speed it is the newest frame: the player hands each one over up to [EARLY_MS] before
     * its time. The slower it gets, the more it moves to one frame behind the clock, where both neighbours are always there.
     */
    fun picture(move: Move, nowNs: Long, intervalUs: Long): Double {
        val rate = move.rate(nowNs)
        val blend = blend(rate, move.speed, intervalUs)
        return move.clock(nowNs) + EARLY_MS * 1000 * rate * (1 - blend) - blend * intervalUs
    }

    fun start(nowNs: Long, from: Float, speed: Float, clock: Double) =
        Move(nowNs, lengthMs(Math.abs(speed - from), speed), from, speed, speed, clock)

    private fun lengthMs(distance: Float, speed: Float) = maxOf(MIN_MS.toDouble(), MS * (distance / speed).toDouble())

    /**
     * A stop that ends exactly on a frame, so that the picture that stays is sharp. The time changes by a few hundredths of a
     * second for that. What is shown at the end is one frame behind the clock. [end] is where the last frame of the clip starts.
     */
    fun stop(nowNs: Long, from: Float, speed: Float, clock: Double, latest: Long, interval: Long, end: Long): Move {
        val wanted = clock + lengthMs(from, speed) * 1000 * from / 2 - interval
        var last = latest + Math.round((wanted - latest) / interval) * interval
        while (last + interval > end) last -= interval
        while (last + interval - clock < interval * 0.25) last += interval
        return Move(nowNs, 2 * (last + interval - clock) / from / 1000, from, 0f, speed, clock)
    }

    /** The two frames to show at [time], as indices into the rising [times], and the share of the second one. */
    fun pick(time: Double, times: LongArray): Triple<Int, Int, Float> {
        val b = times.indexOfFirst { it > time }
        if (b < 0) return Triple(times.lastIndex, times.lastIndex, 1f)
        if (b == 0) return Triple(0, 0, 1f)
        return Triple(b - 1, b, ((time - times[b - 1]) / (times[b] - times[b - 1])).toFloat())
    }
}

/** One change of speed. The picture and the player both follow it, each by the time that has passed. */
class Move(private val startNs: Long, val lengthMs: Double, private val from: Float, val to: Float, val speed: Float, private val clock: Double) {
    private fun progress(nowNs: Long) = ((nowNs - startNs) / 1_000_000.0 / lengthMs).coerceIn(0.0, 1.0)
    fun done(nowNs: Long) = progress(nowNs) >= 1.0
    fun rate(nowNs: Long) = from + (to - from) * Smooth.curve(progress(nowNs).toFloat())

    /** Where the video should be: the speed added up over the time. */
    fun clock(nowNs: Long): Double {
        val u = progress(nowNs)
        val after = ((nowNs - startNs) / 1_000.0 - lengthMs * 1000).coerceAtLeast(0.0)
        return clock + lengthMs * 1000 * (from * u + (to - from) * (u * u * u - u * u * u * u / 2)) + after * to
    }
}
