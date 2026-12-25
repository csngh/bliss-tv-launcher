package com.example.projectorlauncher

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.example.projectorlauncher.smoothing.Smooth
import kotlinx.coroutines.delay

private val VIDEO_SPEEDS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

private fun speedLabel(s: Float) = (if (s == s.toInt().toFloat()) s.toInt().toString() else s.toString().trimEnd('0')) + "x"

/** The option being shown on the left. */
private enum class Demo { SPEED, PAUSE, EASE, COLOUR, STILL, ONLY_60 }

/** What the video does while the icons come and go, in milliseconds. The slowdown and the start take as long as on the home screen. */
private object Story {
    val ends = LongArray(5) { (it + 1) * Smooth.MS }
    const val ICONS_IN = 700L
    const val LENGTH = 5 * Smooth.MS

    fun phase(t: Long) = ends.indexOfFirst { t < it }.coerceAtLeast(0)

    /** Speed at [t], 0 to 1. */
    fun height(t: Long, pauses: Boolean, eases: Boolean): Float {
        if (!pauses) return 1f
        val p = phase(t)
        if (p == 0 || p == 4) return 1f
        if (p == 2) return 0f
        val from = ends[p - 1]
        val u = (t - from).toFloat() / (ends[p] - from)
        return if (p == 1) { if (eases) 1f - Smooth.curve(u) else 0f } else { if (eases) Smooth.curve(u) else 1f }
    }
}

/** Milliseconds since [key] changed. It stands still while another app is in front. */
@Composable
private fun rememberElapsed(vararg key: Any?): State<Long> {
    val time = remember(*key) { mutableLongStateOf(0L) }
    val resumed = rememberIsResumed()
    LaunchedEffect(time, resumed) {
        var last = 0L
        while (resumed) {
            withFrameMillis { now -> if (last != 0L) time.longValue += now - last; last = now }
            delay(25)      // 30 steps a second are plenty for a marker, and leave the time to the video
        }
    }
    return time
}

/**
 * How the video wallpaper plays. The chosen video runs on the left, and the option under the highlight is acted out there
 * the way it is set. OK changes it and shows the difference at once; a speed already plays while it is highlighted.
 */
@Composable
internal fun PlaybackScreen(prefs: Prefs, wallpaper: String, walls: WallpaperState, apps: List<AppEntry>, dockApps: List<AppEntry>, onChoose: () -> Unit, onClose: () -> Unit) {
    var speed by remember { mutableStateOf(prefs.videoSpeed) }
    var pauseWhenActive by remember { mutableStateOf(prefs.videoPauseWhenActive) }
    var smooth by remember { mutableStateOf(prefs.videoSmoothPause) }
    var colorFade by remember { mutableStateOf(prefs.videoColorFade) }
    var drawerStatic by remember { mutableStateOf(prefs.drawerStatic) }
    var demo by remember { mutableStateOf(Demo.SPEED) }
    var trying by remember { mutableStateOf<Int?>(null) }
    val video = walls.selected.firstOrNull()
    val first = remember { FocusRequester() }
    var panelFocused by remember { mutableStateOf(false) }
    BackHandler(onBack = onClose)
    LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos { }; runCatching { first.requestFocus() } }
    val entered = entrance(Motion.Enter)

    val item = walls.videos?.firstOrNull { it.key == video }
    Box(Modifier.fillMaxSize().background(Ui.Night).graphicsLayer { alpha = entered.value }) {
        if (video == null) NoVideo(wallpaper, first, onChoose)
        else Preview(
                video, item, prefs, wallpaper, walls, apps, dockApps, demo, trying?.let { VIDEO_SPEEDS[it] } ?: speed, speed, smooth, colorFade,
                on = when (demo) { Demo.PAUSE -> pauseWhenActive; Demo.EASE -> smooth; Demo.COLOUR -> colorFade; Demo.STILL -> drawerStatic; else -> walls.only60 },
            )
        Beside { CreditLine(Modifier.align(Alignment.BottomCenter).padding(bottom = 7.dp)) }

        fun shows(d: Demo) = Modifier.onFocusChanged { if (it.isFocused) { demo = d; trying = null } }
        val scroll = rememberScrollState()
        Column(
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().background(Ui.Night.copy(alpha = 0.95f)).cutoutEnds(end = true).width(PANEL).fadingEdges(scroll).verticalScroll(scroll).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.height(76.dp), verticalAlignment = Alignment.CenterVertically) {
                BackButton(onClick = onClose)
                Column(Modifier.padding(start = 16.dp)) {
                    Text("Playback", fontSize = Type.Heading, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
                    Row {
                        Text(if (video == null) "Nothing is playing yet" else videoName(video, item), fontSize = Type.Lead, color = Ui.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (item != null) Text(", ${((item.durationMs + 500) / 1000).let { if (it == 1L) "1 second" else "$it seconds" }}${if (item.fps > 0f) ", ${"%.0f".format(item.fps)} fps" else ""}", fontSize = Type.Lead, color = Ui.TextSecondary, maxLines = 1)
                    }
                }
            }
            Column(
                // Without a video there is nothing to show, but a setting can still be changed.
                Modifier.onFocusChanged { panelFocused = it.hasFocus }.graphicsLayer { alpha = if (video == null && !panelFocused) 0.45f else 1f },
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.fillMaxWidth().height(116.dp).background(Ui.Card, Shape.Container).padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(Modifier.height(28.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Speed", fontSize = Type.Body, fontWeight = FontWeight.SemiBold, color = Ui.TextPrimary, modifier = Modifier.weight(1f))
                        // Frames are shown on a 60 Hz display, so only some ratios give even pacing.
                        Text("Smoothest at 0.5x, 1x and 2x", fontSize = Type.Detail, color = Ui.TextSecondary)
                    }
                    Segmented(
                        VIDEO_SPEEDS.map(::speedLabel), VIDEO_SPEEDS.indexOf(speed), Modifier.fillMaxWidth().padding(top = 12.dp), fontSize = Type.Detail,
                        requester = if (video != null) first else null, onPreview = { trying = it; if (it != null) demo = Demo.SPEED },
                    ) { speed = VIDEO_SPEEDS[it]; prefs.videoSpeed = speed }
                }
                ToggleRow("Pause while icons show", if (prefs.idleSeconds == 0) "Needs Hide icons after, in Home screen" else "Plays when the icons fade out", pauseWhenActive, shows(Demo.PAUSE)) { pauseWhenActive = !pauseWhenActive; prefs.videoPauseWhenActive = pauseWhenActive }
                ToggleRow("Ease in and out", "Slows to a stop, no sudden jump", smooth, shows(Demo.EASE)) { smooth = !smooth; prefs.videoSmoothPause = smooth }
                ToggleRow("Fade colour while paused", "Back to full colour on play", colorFade, shows(Demo.COLOUR)) { colorFade = !colorFade; prefs.videoColorFade = colorFade }
                ToggleRow("Still picture in All apps", "Uses less memory", drawerStatic, shows(Demo.STILL)) { drawerStatic = !drawerStatic; prefs.drawerStatic = drawerStatic }
                ToggleRow("Only 60 fps and above", "Slower files cannot be selected", walls.only60, shows(Demo.ONLY_60)) { walls.limitTo60(!walls.only60) }
            }
        }
    }
}

private val PANEL = 504.dp
/** The card is as wide as a full dock, so the two line up. */
private val CARD = 745.dp

private fun videoName(key: String, item: VideoItem?) =
    (item?.name ?: android.net.Uri.parse(key).lastPathSegment.orEmpty().substringAfterLast('/')).substringBeforeLast('.')

/** The part of the screen that the options leave free. */
@Composable
private fun Beside(content: @Composable BoxScope.() -> Unit) = Box(Modifier.fillMaxSize().cutoutEnds(end = true).padding(end = PANEL), content = content)

@Composable
private fun NoVideo(wallpaper: String, requester: FocusRequester, onChoose: () -> Unit) {
    WallpaperLayer(wallpaper)
    Box(Modifier.fillMaxSize().background(Ui.Deep.copy(alpha = 0.6f)))
    Beside {
        Column(Modifier.fillMaxWidth().padding(top = 196.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(QuickIcons.Movie, contentDescription = null, tint = Ui.TextPrimary, modifier = Modifier.size(64.dp))
            Text("No video is selected", fontSize = Type.Title, fontWeight = FontWeight.Bold, color = Ui.TextPrimary, style = OnWallpaper, modifier = Modifier.padding(top = 16.dp))
            Text("Choose a video first, then each option can be shown here.", fontSize = Type.Lead, color = Ui.TextPrimary, style = OnWallpaper, modifier = Modifier.padding(top = 8.dp, bottom = 26.dp))
            Plate(onChoose, Modifier.size(200.dp, 48.dp), requester, shape = Shape.Pill, container = Ui.Raised) {
                Text("Choose videos", fontSize = Type.Lead, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.Center))
            }
        }
    }
}

/** The video on the whole screen, acting out [demo]. One decoder does it all: other pictures are laid over it. */
@Composable
private fun Preview(
    video: String, item: VideoItem?, prefs: Prefs, wallpaper: String, walls: WallpaperState, apps: List<AppEntry>, dockApps: List<AppEntry>,
    demo: Demo, speed: Float, savedSpeed: Float, smooth: Boolean, colorFade: Boolean, on: Boolean,
) {
    // The option is shown as it is set now. A press starts the round again with the new choice.
    val elapsed by rememberElapsed(demo, on, if (demo == Demo.SPEED) speed else null)
    val story = demo == Demo.PAUSE || demo == Demo.EASE
    val phase by remember(demo, on) { derivedStateOf { if (story) Story.phase(elapsed % Story.LENGTH) else 0 } }
    val icons by remember(demo, on) { derivedStateOf { demo == Demo.COLOUR || (story && (elapsed % Story.LENGTH) in Story.ICONS_IN until Story.ends[2]) } }
    val pauses = demo == Demo.EASE || (demo == Demo.PAUSE && on)
    val eases = if (demo == Demo.EASE) on else smooth
    val stopped = when (demo) { Demo.SPEED -> false; Demo.PAUSE, Demo.EASE -> pauses && phase in 1..2; Demo.STILL -> on; else -> true }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // One frame stands in until the video has started, and serves the options that show a still picture.
        // For the half without colour: the very frame the video has stopped at, taken once it stands still.
        var frame by remember(video, demo) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
        val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
        var missing by remember(video, demo) { mutableStateOf(false) }
        LaunchedEffect(video, demo) { if (demo == Demo.COLOUR) { delay(150); frame = VideoStill.take(context); missing = frame == null } }
        rememberVideoFrame(if (missing) video else null, full = true)?.let { if (frame == null) frame = it }
        VideoWallpaper(remember(video) { listOf(video) }, speed, active = !stopped, smooth = eases && demo != Demo.COLOUR && demo != Demo.STILL, colorFade = colorFade && demo != Demo.COLOUR, fallback = wallpaper)
        // The still picture of All apps is the video itself, standing still, so nothing can jump.
        if (demo == Demo.COLOUR) frame?.let { SideBySide(it) }
        Overlay(demo == Demo.STILL || demo == Demo.ONLY_60) { Box(Modifier.fillMaxSize().background(Ui.Night.copy(alpha = 0.72f))) }
        Box(Modifier.fillMaxWidth().height(280.dp).align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Color.Transparent, Ui.Deep.copy(alpha = 0.60f)))))

        Beside {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                // Everything keeps the size and place it has on the home screen, unless it would not fit beside the options.
                val tiles = dockApps.size.coerceAtLeast(1) + 1
                val dockScale = minOf(prefs.dockScale, (maxWidth - 24.dp) / (33.dp + 100.dp * tiles + 13.dp))
                val topScale = minOf(prefs.topScale, (maxWidth - 96.dp) / 640.dp)
                Overlay(icons) { HomeParts(dockApps, prefs.showStats, dockScale, topScale) }
                Overlay(demo == Demo.STILL) { AppsPicture(apps) }
                Overlay(demo == Demo.ONLY_60) { Allowed(walls, on) }
                if (demo == Demo.COLOUR && frame != null) {
                    Tag(if (on) "On, in use" else "On", Modifier.offset(48.dp, 300.dp))
                    Tag(if (on) "Off" else "Off, in use", Modifier.offset(maxWidth / 2 + 20.dp, 300.dp))
                }
                val overDock = story || demo == Demo.COLOUR
                Card(
                    item, walls, demo, speed, savedSpeed, smooth, on, phase, pauses, eases, { elapsed },
                    Modifier.align(Alignment.BottomCenter).padding(bottom = if (overDock) 66.dp + 120.dp * dockScale else 50.dp).width(minOf(CARD, maxWidth - 31.dp)),
                )
            }
        }
    }
}

/** Says how the option is set and what that does, with the speed of the video over one round. */
@Composable
private fun Card(
    item: VideoItem?, walls: WallpaperState, demo: Demo, speed: Float, savedSpeed: Float, smooth: Boolean,
    on: Boolean, phase: Int, pauses: Boolean, eases: Boolean, elapsed: () -> Long, modifier: Modifier,
) {
    val story = demo == Demo.PAUSE || demo == Demo.EASE
    val (what, more) = when (demo) {
        Demo.SPEED -> (if (speed == savedSpeed) "This is the speed in use now." else "The video plays at ${speedLabel(speed)} as soon as it is highlighted.") to speedNote(speed)
        Demo.PAUSE -> when {
            !on -> "The video keeps playing while the icons show."
            phase == 0 -> "The icons appear."
            phase == 1 && smooth -> "The video slows to a stop."
            phase <= 2 -> "Icons are showing, so the video is paused."
            else -> "The icons are hidden, so the video plays again."
        } to ""
        Demo.EASE -> (if (on) "The video slows to a stop, then speeds up again." else "Without easing the video stops at once.") to ""
        Demo.COLOUR -> "While paused, the picture loses its colour." to "Side by side, because colour is easiest to compare that way."
        Demo.STILL -> if (on) "A still picture stays behind All apps." to "With this off, the video keeps playing behind the apps."
            else "The video keeps playing behind All apps." to "With this on, a still picture takes its place and uses less memory."
        // What would be lost has to be known before OK, because videos that are ruled out are no longer selected.
        Demo.ONLY_60 -> allowedText(walls, on) to if (on) "This changes which videos can be chosen, not how they play." else "With this on, ${allowedText(walls, true)}"
    }
    Column(modifier.background(Ui.Card.copy(alpha = 0.9f), Shape.Container).border(1.dp, Color.White.copy(alpha = 0.12f), Shape.Container).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp)) {
        Row(Modifier.height(40.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            when (demo) {
                Demo.SPEED -> StateTag(if (speed == savedSpeed) "Playing ${speedLabel(speed)}" else "Trying ${speedLabel(speed)}, ${speedLabel(savedSpeed)} in use", true, icon = QuickIcons.Play)
                Demo.COLOUR -> StateTag("Paused", true, icon = QuickIcons.Pause)
                else -> {
                    StateTag(if (on) "On, in use" else "On", on)
                    StateTag(if (on) "Off" else "Off, in use", !on)
                }
            }
            Text(what, fontSize = Type.Label, fontWeight = FontWeight.Medium, color = Ui.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
        }
        if (story || demo == Demo.SPEED) {
            val loop = if (story) Story.LENGTH else ((item?.durationMs?.takeIf { it > 0 } ?: 10_000L) / speed).toLong().coerceAtLeast(1L)
            SpeedGraph({ (elapsed() % loop).toFloat() / loop }, Modifier.padding(top = 10.dp)) { x -> if (story) Story.height((x * Story.LENGTH).toLong(), pauses, eases) else speed / VIDEO_SPEEDS.last() }
        }
        if (story) {
            val names = if (!pauses) listOf("Icons show", "", "", "Icons hide", "") else if (eases) listOf("Icons show", "Slows", "Paused", "Speeds up", "Plays") else listOf("Icons show", "Stops", "Paused", "Starts", "Plays")
            val now = (phase downTo 0).first { names[it].isNotEmpty() }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                names.forEachIndexed { i, n ->
                    Text(n, fontSize = 15.sp, fontWeight = if (i == now) FontWeight.Bold else FontWeight.Normal, color = if (i == now) Ui.Accent else Ui.TextSecondary, textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.weight(1f))
                }
            }
        } else Text(more, fontSize = if (demo == Demo.SPEED) 15.sp else Type.Detail, color = Ui.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = if (demo == Demo.SPEED) 4.dp else 10.dp))
    }
}

private fun speedNote(speed: Float) = when (speed) {
    0.25f -> "A quarter of the height of 1x, because it is a quarter of the speed"
    0.5f -> "Half the height of 1x, because it is half the speed"
    0.75f -> "Three quarters of the height of 1x, because it is slower"
    1f -> "The speed the video was made at"
    2f -> "Twice the height of 1x, because it is twice the speed"
    else -> "Higher than 1x, because it is faster"
}

/** The videos that would play without the limit, and those that would be left with it. */
private fun allowedText(walls: WallpaperState, on: Boolean): String {
    val all = walls.videos ?: return "Looking for videos."
    val candidates = all.filter { walls.blocked(it, limit = false) == null }
    val total = "${candidates.size} ${if (candidates.size == 1) "video" else "videos"}"
    if (!on) return if (candidates.size == 1) "The one video can be selected." else "All $total can be selected."
    val lost = candidates.filter { !it.is60 && it.key in walls.selected }
    val stops = when (lost.size) { 0 -> ""; 1 -> " ${lost[0].name.substringBeforeLast('.').let { if (it.length > 18) it.take(17) + "\u2026" else it }} would stop."; else -> " ${lost.size} in use would stop." }
    return "${candidates.count { it.is60 }} of ${candidates.size} can be selected.$stops"
}

/** Fades [content] in and out over the video. */
@Composable
private fun Overlay(visible: Boolean, content: @Composable BoxScope.() -> Unit) {
    val shown = animate(if (visible) 1f else 0f, Motion.Standard)
    val any by remember { derivedStateOf { shown.value > 0f } }
    if (visible || any) Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }, contentAlignment = Alignment.Center, content = content)
}

/** Lays [frame] without its colour over one half of the video, which stands at the same frame. */
@Composable
private fun SideBySide(frame: androidx.compose.ui.graphics.ImageBitmap) {
    val faded = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(VideoLoop.PAUSED_SATURATION) }) }
    Box(Modifier.fillMaxSize().fadeIn()) {
        // The halves meet in the middle of the free part, not of the screen.
        var half by remember { mutableFloatStateOf(0f) }
        Image(frame, contentDescription = null, contentScale = ContentScale.Crop, colorFilter = faded, modifier = Modifier.fillMaxSize().drawWithContent { clipRect(right = half) { this@drawWithContent.drawContent() } })
        Beside {
            Box(Modifier.fillMaxSize().onSizeChanged { half = it.width / 2f })
            Box(Modifier.align(Alignment.TopCenter).width(2.dp).height(418.dp).background(Ui.Plate))
        }
    }
}

@Composable
private fun Tag(text: String, modifier: Modifier) =
    Box(modifier.height(40.dp).background(Ui.Plate, Shape.Pill).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
        Text(text, fontSize = Type.Detail, fontWeight = FontWeight.SemiBold, color = Ui.OnPlate, maxLines = 1)
    }

/** Says what the picture shows. It looks like a button of the panel at rest, but it is never focused. */
@Composable
private fun StateTag(text: String, current: Boolean, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    val lit = animate(if (current) 1f else 0f, Motion.Quick)
    val ink = if (current) Ui.OnPlate else Ui.TextPrimary
    Row(
        modifier.height(40.dp).clip(Shape.Pill).background(androidx.compose.ui.graphics.lerp(Ui.Raised, Ui.Accent, lit.value)).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.padding(end = 8.dp).size(20.dp))
        Text(text, fontSize = Type.Detail, fontWeight = FontWeight.SemiBold, color = ink, maxLines = 1)
    }
}

/** How fast the video runs over one round. The part already played is lit. */
@Composable
private fun SpeedGraph(progress: () -> Float, modifier: Modifier, height: (Float) -> Float) {
    Canvas(modifier.fillMaxWidth().height(26.dp)) {
        val bars = 58
        val step = size.width / bars
        val at = progress()
        repeat(bars) { i ->
            val x = (i + 0.5f) / bars
            val h = (height(x) * size.height).coerceAtLeast(3.dp.toPx())
            drawRoundRect(if (x <= at) Ui.Accent else Ui.Track, Offset(i * step, size.height - h), Size(step * 0.74f, h), CornerRadius(2.dp.toPx()))
        }
    }
}

/** The top of All apps as a picture. The card covers where the third row would be. */
@Composable
private fun AppsPicture(apps: List<AppEntry>) {
    Column(Modifier.fillMaxSize().padding(start = 40.dp, end = 40.dp, top = 40.dp)) {
        Row(Modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).background(Color.White.copy(alpha = 0.10f), Shape.Pill), contentAlignment = Alignment.Center) { Icon(QuickIcons.Back, contentDescription = null, tint = Ui.TextPrimary, modifier = Modifier.size(28.dp)) }
            Text("All apps", fontSize = Type.Screen, fontWeight = FontWeight.Bold, color = Ui.TextPrimary, modifier = Modifier.padding(start = 16.dp))
        }
        Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            apps.take(12).chunked(6).forEachIndexed { r, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEachIndexed { c, app ->
                        val chosen = r == 0 && c == 0
                        Box(Modifier.weight(1f).height(183.dp).background(if (chosen) Ui.Plate else Color.Transparent, Shape.Tile)) {
                            CompositionLocalProvider(LocalContentColor provides if (chosen) Ui.OnPlate else Ui.TextPrimary) { AppTileContent(app, 183.dp) }
                        }
                    }
                    repeat(6 - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** Up to three of the videos, those in use first, with the ones the limit rules out dimmed. */
@Composable
private fun Allowed(walls: WallpaperState, on: Boolean) {
    val videos = walls.videos.orEmpty().filter { walls.blocked(it, limit = false) == null }.sortedBy { it.key !in walls.selected }.take(3)
    Row(Modifier.fillMaxWidth().padding(top = 236.dp), horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally)) {
        videos.forEach { v ->
            val out = on && !v.is60
            Column(Modifier.width(200.dp)) {
                val thumb = rememberVideoThumb(v)
                Box(Modifier.size(200.dp, 112.dp).clip(Shape.Control).background(Ui.Raised)) {
                    if (thumb != null) Image(thumb, contentDescription = null, contentScale = ContentScale.Crop, alpha = if (out) 0.35f else 1f, modifier = Modifier.fillMaxSize())
                }
                Text(v.name.substringBeforeLast('.'), fontSize = Type.Label, fontWeight = FontWeight.SemiBold, color = if (out) Ui.TextSecondary else Ui.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp, top = 10.dp))
                Text(if (v.fps <= 0f) "Unknown fps" else "${"%.0f".format(v.fps)} fps${if (out) ", not allowed" else ""}", fontSize = Type.Detail, color = if (out) Ui.Warn else Ui.TextSecondary, maxLines = 1, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
            }
        }
    }
}

/** A wallpaper on the whole screen, with nothing over it but one line. Any of OK, Back or a click closes it. */
@Composable
internal fun WallpaperPreview(name: String, video: String?, wallpaper: String, onClose: () -> Unit) {
    val holder = remember { FocusRequester() }
    remember { SelectKey.swallowUntilRelease(); true }
    BackHandler(onBack = onClose)
    LaunchedEffect(Unit) { runCatching { holder.requestFocus() } }
    Box(
        Modifier.fillMaxSize().fadeIn().background(Color.Black).pointerInput(Unit) { detectTapGestures { onClose() } }
            .onPreviewKeyEvent { e ->
                if (e.key == Key.Back || e.key == Key.Escape) return@onPreviewKeyEvent false
                if (e.type == KeyEventType.KeyUp && (e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter)) onClose()
                true
            }.focusRequester(holder).focusable(),
    ) {
        if (video != null) VideoWallpaper(remember(video) { listOf(video) }, fallback = wallpaper) else WallpaperLayer(wallpaper)
        Box(Modifier.fillMaxWidth().height(180.dp).align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Color.Transparent, Ui.Deep.copy(alpha = 0.6f)))))
        Text(name, fontSize = Type.Group, fontWeight = FontWeight.SemiBold, color = Ui.TextPrimary, style = OnWallpaper, modifier = Modifier.align(Alignment.BottomStart).padding(start = 48.dp, bottom = 40.dp))
    }
}
