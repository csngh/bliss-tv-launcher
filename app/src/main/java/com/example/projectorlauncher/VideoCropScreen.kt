package com.example.projectorlauncher

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.tv.material3.Icon
import androidx.tv.material3.Text

/** What lies outside the frame. */
private val HIDDEN = Color(0xB80A0D12)
private val ARROW = 36.dp

/**
 * Chooses the part of [video] that fills the screen: first how large it is, then where it is. Everything works with the arrows,
 * OK and Back. With a mouse or a finger, the frame can be dragged or pinched, and the button does the same as OK on the remote.
 */
@Composable
internal fun VideoCropScreen(video: VideoItem, onUse: (VideoPart) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    var part by remember { mutableStateOf(VideoParts.of(context, video.key) ?: VideoCrop.middle(video.width, video.height)) }
    var step by remember { mutableIntStateOf(1) }
    CropLayout(
        "${video.name.substringBeforeLast('.')}, ${video.width}x${video.height}", video.width, video.height,
        rememberVideoFrame(video.key, full = true, whole = true), part, step,
        onPart = { part = it }, onStep = { step = it }, onUse = { onUse(part) }, onClose = onClose,
    )
}

@Composable
internal fun CropLayout(
    title: String, width: Int, height: Int, picture: ImageBitmap?, part: VideoPart, step: Int,
    onPart: (VideoPart) -> Unit, onStep: (Int) -> Unit, onUse: () -> Unit, onClose: () -> Unit,
) {
    val holder = remember { FocusRequester() }
    remember { SelectKey.swallowUntilRelease(); true }
    LaunchedEffect(Unit) { runCatching { holder.requestFocus() } }

    fun back() { if (step == 2) onStep(1) else onClose() }
    fun ok() { if (step == 1) onStep(2) else onUse() }
    val size = VideoCrop.size(part, width, height)
    val up = if (step == 1) size < 0.999f else VideoCrop.roomUp(part)
    val down = if (step == 1) size > VideoCrop.SMALLEST + 0.001f else VideoCrop.roomDown(part)
    val left = step == 2 && VideoCrop.roomLeft(part)
    val right = step == 2 && VideoCrop.roomRight(part)
    fun arrow(dx: Int, dy: Int) {
        if (step == 2) onPart(VideoCrop.move(part, dx, dy, width, height))
        else if (dy != 0) onPart(VideoCrop.step(part, -dy, width, height))
    }
    BackHandler { back() }

    BoxWithConstraints(
        Modifier.fillMaxSize().fadeIn().background(Ui.Night).pointerInput(Unit) { detectTapGestures { } }       // nothing below gets a tap
            .onPreviewKeyEvent { e ->
                if (e.key == Key.Back || e.key == Key.Escape) return@onPreviewKeyEvent false
                val pressed = e.type == KeyEventType.KeyDown
                when (e.key) {
                    Key.DirectionUp -> if (pressed) arrow(0, -1)
                    Key.DirectionDown -> if (pressed) arrow(0, 1)
                    Key.DirectionLeft -> if (pressed) arrow(-1, 0)
                    Key.DirectionRight -> if (pressed) arrow(1, 0)
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> if (!pressed) ok()
                }
                true
            }.focusRequester(holder).focusable().cutoutEnds(start = true, end = true),
    ) {
        Column(Modifier.padding(start = 48.dp, top = 28.dp, end = 48.dp)) {
            Text("Choose what is visible", fontSize = Type.Heading, fontWeight = FontWeight.Bold, color = Ui.TextPrimary, maxLines = 1)
            Text(title, fontSize = Type.Lead, color = Ui.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        }

        // The frame glides from one place to the next.
        val x = animate(part.x, Motion.Press); val y = animate(part.y, Motion.Press)
        val w = animate(part.w, Motion.Press); val h = animate(part.h, Motion.Press)

        // The whole video, in the space left of the middle.
        val room = 520.dp; val tall = maxHeight - 176.dp
        val shape = width.toFloat() / height
        val videoW = min(room, tall * shape); val videoH = videoW / shape
        val videoX = 48.dp + (room - videoW) / 2; val videoY = 124.dp + (tall - videoH) / 2
        val now by rememberUpdatedState(part); val change by rememberUpdatedState(onPart)
        Canvas(Modifier.offset(videoX, videoY).size(videoW, videoH).pointerInput(Unit) {
            detectTransformGestures { _, pan, zoom, _ ->
                val sized = if (zoom == 1f) now else VideoCrop.resize(now, VideoCrop.size(now, width, height) * zoom, width, height)
                change(VideoCrop.shift(sized, pan.x / this.size.width, pan.y / this.size.height))
            }
        }) {
            if (picture != null) drawPart(picture, VideoPart.WHOLE) else drawRect(Ui.Card)
            val from = Offset(x.value * this.size.width, y.value * this.size.height)
            val area = Size(w.value * this.size.width, h.value * this.size.height)
            drawRect(HIDDEN, Offset.Zero, Size(this.size.width, from.y))
            drawRect(HIDDEN, Offset(0f, from.y + area.height), Size(this.size.width, maxOf(0f, this.size.height - from.y - area.height)))
            drawRect(HIDDEN, Offset(0f, from.y), Size(from.x, area.height))
            drawRect(HIDDEN, Offset(from.x + area.width, from.y), Size(maxOf(0f, this.size.width - from.x - area.width), area.height))
            val line = 3.dp.toPx()
            drawRoundRect(Ui.TextPrimary, Offset(from.x - line / 2, from.y - line / 2), Size(area.width + line, area.height + line), CornerRadius(6.dp.toPx()), Stroke(line))
        }

        // The arrows stand around the frame, and only where it can still go.
        val midX = videoX + videoW * (part.x + part.w / 2) - ARROW / 2; val midY = videoY + videoH * (part.y + part.h / 2) - ARROW / 2
        if (up) Arrow(midX, maxOf(videoY + videoH * part.y - 46.dp, 102.dp), 90f, if (step == 1) "Larger" else "Up") { arrow(0, -1) }
        if (down) Arrow(midX, videoY + videoH * (part.y + part.h) + 10.dp, 270f, if (step == 1) "Smaller" else "Down") { arrow(0, 1) }
        if (left) Arrow(videoX + videoW * part.x - 46.dp, midY, 0f, "Left") { arrow(-1, 0) }
        if (right) Arrow(videoX + videoW * (part.x + part.w) + 10.dp, midY, 180f, "Right") { arrow(1, 0) }

        Column(Modifier.padding(start = 616.dp, top = 120.dp, end = 48.dp)) {
            Text("On your screen", fontSize = Type.Lead, fontWeight = FontWeight.SemiBold, color = Ui.TextSecondary, maxLines = 1, modifier = Modifier.height(36.dp))
            // On a low screen the picture gives way to the lines below it.
            val shown = min(this@BoxWithConstraints.maxWidth - 664.dp, (this@BoxWithConstraints.maxHeight - 374.dp) * VideoCrop.ASPECT)
            Canvas(Modifier.size(shown, shown / VideoCrop.ASPECT).clip(Shape.Container).background(Ui.Card)) {
                if (picture != null) drawPart(picture, VideoPart(x.value, y.value, w.value, h.value))
            }
            Row(Modifier.padding(top = 24.dp).width(shown), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StepPill("1  Size", step == 1) { onStep(1) }
                StepPill("2  Position", step == 2) { onStep(2) }
                Spacer(Modifier.weight(1f))
                OkButton { ok() }
            }
            val hint = when {
                step == 1 -> "Up and Down change the size"
                part.h > 0.999f -> "Left and Right move the frame"
                part.w > 0.999f -> "Up and Down move the frame"
                else -> "The arrows move the frame"
            }
            Text(hint, fontSize = Type.Date, fontWeight = FontWeight.SemiBold, color = Ui.TextPrimary, maxLines = 1, modifier = Modifier.padding(top = 14.dp))
            Text(
                if (step == 1) "OK continues to the position. Back leaves without changes." else "OK uses this part as the wallpaper. Back returns to the size.",
                fontSize = Type.Label, color = Ui.TextSecondary, maxLines = 2, modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/** Draws [part] of [picture] over the whole area. */
private fun DrawScope.drawPart(picture: ImageBitmap, part: VideoPart) {
    val w = Math.round(picture.width * part.w).coerceIn(1, picture.width); val h = Math.round(picture.height * part.h).coerceIn(1, picture.height)
    val from = IntOffset(Math.round(picture.width * part.x).coerceIn(0, picture.width - w), Math.round(picture.height * part.y).coerceIn(0, picture.height - h))
    drawImage(picture, from, IntSize(w, h), dstSize = IntSize(Math.round(size.width), Math.round(size.height)), filterQuality = FilterQuality.Medium)
}

@Composable
private fun Arrow(x: Dp, y: Dp, turn: Float, label: String, onClick: () -> Unit) {
    val click by rememberUpdatedState(onClick)
    Box(Modifier.offset(x, y).size(ARROW).background(Ui.Plate, CircleShape).pointerInput(Unit) { detectTapGestures { click() } }, contentAlignment = Alignment.Center) {
        Icon(QuickIcons.Left, contentDescription = label, tint = Ui.OnPlate, modifier = Modifier.size(26.dp).rotate(turn))
    }
}

@Composable
private fun StepPill(label: String, on: Boolean, onClick: () -> Unit) {
    val click by rememberUpdatedState(onClick)
    Box(
        Modifier.height(44.dp).background(if (on) Ui.Plate else Ui.Raised, Shape.Pill).pointerInput(Unit) { detectTapGestures { click() } }.padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, fontSize = Type.Label, fontWeight = FontWeight.SemiBold, color = if (on) Ui.OnPlate else Ui.TextSecondary, maxLines = 1) }
}

/** For a mouse or a finger. The remote never stops on it, because its own OK key does the same. */
@Composable
private fun OkButton(onClick: () -> Unit) {
    val click by rememberUpdatedState(onClick)
    Row(
        Modifier.size(120.dp, 44.dp).background(Ui.Accent, Shape.Pill).pointerInput(Unit) { detectTapGestures { click() } },
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(QuickIcons.Check, contentDescription = null, tint = Ui.OnPlate, modifier = Modifier.size(22.dp))
        Text("OK", fontSize = Type.Label, fontWeight = FontWeight.Bold, color = Ui.OnPlate, maxLines = 1)
    }
}
