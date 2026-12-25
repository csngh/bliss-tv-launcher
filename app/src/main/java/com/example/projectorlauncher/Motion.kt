package com.example.projectorlauncher

import kotlinx.coroutines.launch
import androidx.compose.runtime.withFrameNanos
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.view.Choreographer
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.withContext

/** What Settings offers for animations. Many projectors ship with Android's own animations off, so On does not depend on them. */
enum class AnimationChoice(val label: String) {
    AUTO("Automatic"), ON("On"), OFF("Off");

    companion object { fun of(id: String) = entries.firstOrNull { it.name == id } ?: AUTO }
}

/** Animation lengths in milliseconds, and whether anything moves at all. */
object Motion {
    const val Press = 90
    const val Focus = 150
    const val Quick = 180
    const val Leave = 90        // the old screen, under the new one
    const val Enter = 160
    const val Close = 120
    const val Standard = 350
    const val Slow = 1_000

    var choice by mutableStateOf(AnimationChoice.AUTO)
    private var system by mutableFloatStateOf(1f)

    /** 0 when nothing should move, otherwise how much longer or shorter than designed everything takes. */
    val scale: Float get() = when (choice) {
        AnimationChoice.AUTO -> system
        AnimationChoice.ON -> if (system == 0f) 1f else system
        AnimationChoice.OFF -> 0f
    }
    val on: Boolean get() = scale > 0f

    /** Reads the setting of the device again. It can change while Bliss is in the background. */
    fun refresh(context: Context) { system = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }
}

private class Scale(override val scaleFactor: Float) : MotionDurationScale

/** Runs an animation at the speed chosen in Bliss. On its own, Compose would follow the setting of the device. */
suspend fun <T> moving(block: suspend () -> T): T = withContext(Scale(Motion.scale)) { block() }

/** Follows [target]. Read the value while drawing or measuring where possible, so nothing is composed again on every frame. */
@Composable
fun animate(target: Float, ms: Int = Motion.Focus, easing: Easing = FastOutSlowInEasing): State<Float> {
    val value = remember { Animatable(target) }
    LaunchedEffect(target) {
        if (value.value == target) return@LaunchedEffect
        if (Motion.on) moving { value.animateTo(target, tween(ms, easing = easing)) } else value.snapTo(target)
    }
    return value.asState()
}

/** 0 to 1, once, when this enters the composition. With [skip] it starts at 1. */
@Composable
fun entrance(ms: Int = Motion.Quick, skip: Boolean = false): State<Float> {
    val value = remember { Animatable(if (skip || !Motion.on) 1f else 0f) }
    LaunchedEffect(Unit) { if (value.value < 1f) moving { value.animateTo(1f, tween(ms)) } }
    return value.asState()
}

/** Fades in once, when it enters the composition. */
fun Modifier.fadeIn(skip: Boolean = false, ms: Int = Motion.Quick): Modifier = composed {
    val shown = entrance(ms, skip)
    graphicsLayer { alpha = shown.value }
}

/** A menu, dialog or message grows slightly while it fades in. Small devices only get the fade. */
fun Modifier.grow(progress: () -> Float, from: Float = 0.94f, origin: TransformOrigin = TransformOrigin.Center): Modifier = composed {
    if (LowMem.isLow(LocalContext.current)) this
    else graphicsLayer { val s = from + (1f - from) * progress(); scaleX = s; scaleY = s; transformOrigin = origin }
}

private class Layer<T>(val value: T, shown: Float) { val alpha = Animatable(shown) }

/**
 * Shows [target]. The new content is built and laid out unseen while the old one is still there, however long that takes, and
 * then one fades over into the other. What lies behind both never changes. [onSettled] tells when the old one is gone.
 */
@Composable
fun <T> Swap(target: T, onSettled: (T) -> Unit = {}, content: @Composable (T) -> Unit) {
    var layers by remember { mutableStateOf(listOf(Layer(target, 1f))) }
    LaunchedEffect(target) {
        // Interrupted on the way somewhere else: go on from there.
        if (layers.size > 1) layers = layers.takeLast(1)
        val old = layers.last()
        if (target != old.value) {
            val new = Layer(target, 0f)
            layers = listOf(old, new)
            repeat(2) { withFrameNanos { } }
            if (Motion.on) moving {
                kotlinx.coroutines.coroutineScope {
                    launch { old.alpha.animateTo(0f, tween(Motion.Leave)) }
                    launch { new.alpha.animateTo(1f, tween(Motion.Enter)) }
                }
            } else new.alpha.snapTo(1f)
            layers = listOf(new)
        } else if (old.alpha.value < 1f) { if (Motion.on) moving { old.alpha.animateTo(1f, tween(Motion.Quick)) } else old.alpha.snapTo(1f) }
        onSettled(target)
    }
    Box(Modifier.fillMaxSize()) {
        layers.forEach { layer ->
            key(layer) {
                val leaving by rememberUpdatedState(layer !== layers.last())
                Box(Modifier.fillMaxSize().onPreviewKeyEvent { leaving && it.type == KeyEventType.KeyDown }.graphicsLayer { alpha = layer.alpha.value }) {
                    content(layer.value)
                }
            }
        }
    }
}

/**
 * Shows [content] while [value] is not null and keeps the last one on screen while it fades out. The content gets its
 * progress, 0 to 1, and whether it is closing: by then it must no longer hold the focus or react to anything.
 */
@Composable
fun <T : Any> Appear(value: T?, content: @Composable (T, () -> Float, Boolean) -> Unit) {
    var last by remember { mutableStateOf(value) }
    if (value != null && value !== last) last = value
    val shown = last ?: return
    val open by rememberUpdatedState(value != null)
    key(shown) {
        val progress = remember { Animatable(if (Motion.on) 0f else 1f) }
        LaunchedEffect(value != null) {
            if (value != null) { if (Motion.on) moving { progress.animateTo(1f, tween(Motion.Quick)) } else progress.snapTo(1f) }
            else {
                if (Motion.on) moving { progress.animateTo(0f, tween(Motion.Close)) }
                if (!open) last = null
            }
        }
        content(shown, { progress.value }, value == null)
    }
}

/** A fade for plain views. It keeps its own time, because the animators of Android stand still where the device has them off. */
class Fade {
    private var run = 0

    fun cancel() { run++ }

    fun start(ms: Long, onValue: (Float) -> Unit, onEnd: () -> Unit = {}) {
        val mine = ++run
        val length = (ms * Motion.scale).toLong()
        if (length <= 0) { onValue(1f); onEnd(); return }
        val from = SystemClock.uptimeMillis()
        Choreographer.getInstance().postFrameCallback(object : Choreographer.FrameCallback {
            override fun doFrame(now: Long) {
                if (mine != run) return
                val t = ((SystemClock.uptimeMillis() - from).toFloat() / length).coerceIn(0f, 1f)
                onValue(t)
                if (t < 1f) Choreographer.getInstance().postFrameCallback(this) else onEnd()
            }
        })
    }
}
