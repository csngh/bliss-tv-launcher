package com.example.projectorlauncher

import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text

const val GUIDE_WALLPAPER = "wallpaper"
const val GUIDE_DOCK = "dock"
const val GUIDE_STARTUP = "startup"

/** Shown once, on a new installation: three choices, in any order, each opening its own page and coming back here. */
@Composable
internal fun WelcomeScreen(wallpaper: String, done: Set<String>, dockCount: Int, onStep: (String) -> Unit, onFinish: () -> Unit) {
    val context = LocalContext.current
    val resumed = rememberIsResumed()
    // Read again on every return, because the permission is given on a page of the projector's own settings.
    val prefs = remember { Prefs(context) }
    val opens = remember(resumed) { prefs.enabled && prefs.autoStartOnBoot }
    val blocked = GUIDE_STARTUP in done && opens && remember(resumed) { !KeepHome.canDrawOverlays(context) }
    val videos = remember { if (prefs.videoEnabled) prefs.videoSources.size else 0 }
    val steps = listOf(
        Triple(GUIDE_WALLPAPER, "Wallpaper", when {
            GUIDE_WALLPAPER !in done -> "A video, a picture or a colour"
            videos > 0 -> if (videos == 1) "1 video" else "$videos videos"
            wallpaper.startsWith("file:") -> wallpaper.removePrefix("file:").substringBeforeLast('.')
            else -> Wallpapers.preset(wallpaper).name
        }),
        Triple(GUIDE_DOCK, "Dock apps", if (dockCount == 0) "Choose up to $MAX_DOCK apps" else "$dockCount of $MAX_DOCK places are in use"),
        Triple(GUIDE_STARTUP, "Open at start-up", if (blocked) "Please allow Display over other apps" else if (GUIDE_STARTUP in done && !opens) "Switched off" else "Bliss opens when the projector starts"),
    )
    val allDone = steps.all { it.first in done }
    val next = remember { FocusRequester() }
    val nextStep = steps.firstOrNull { it.first !in done }?.first ?: if (blocked) GUIDE_STARTUP else null
    LaunchedEffect(Unit) {
        androidx.compose.runtime.withFrameNanos { }
        runCatching { next.requestFocus() }
    }
    Box(Modifier.fillMaxSize()) {
        WallpaperLayer(wallpaper)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Ui.Deep.copy(alpha = 0.2f), 0.55f to Ui.Deep.copy(alpha = 0.88f), 1f to Ui.Deep.copy(alpha = 0.95f))))
        Row(Modifier.padding(start = 48.dp, top = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            BrandMark(56)
            Text("Bliss Launcher", fontSize = Type.Group, fontWeight = FontWeight.SemiBold, color = Ui.TextPrimary, style = OnWallpaper, modifier = Modifier.padding(start = 14.dp))
        }
        Column(Modifier.align(Alignment.CenterEnd).cutoutEnds(end = true).padding(end = 48.dp, bottom = 24.dp).width(544.dp)) {
            Text(if (!allDone) "Make this wall yours" else if (blocked) "One permission is needed" else "Everything is ready", fontSize = if (allDone && blocked) 40.sp else 44.sp, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
            Text(
                if (!allDone) "Three choices, about one minute. You can change all of them later in Settings."
                else if (blocked) "Bliss cannot open at start-up until Display over other apps is allowed." else "You can change all of this later in Settings.",
                fontSize = Type.Body, color = Ui.TextSecondary, modifier = Modifier.padding(top = 8.dp, bottom = 28.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                steps.forEachIndexed { i, (id, title, text) ->
                    Plate({ onStep(id) }, Modifier.fillMaxWidth().height(84.dp), if (id == nextStep) next else null, shape = Shape.Container, container = Ui.Card.copy(alpha = 0.9f)) {
                        Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                            val locked = id == GUIDE_STARTUP && blocked
                            val isDone = id in done && !locked
                            Box(Modifier.size(44.dp).background(if (isDone) Ui.Good else if (onPlate()) Ui.OnPlate else Color.White.copy(alpha = 0.12f), CircleShape), contentAlignment = Alignment.Center) {
                                if (isDone) Icon(QuickIcons.Check, contentDescription = "Done", tint = Ui.OnPlate, modifier = Modifier.size(26.dp))
                                else if (locked) Icon(QuickIcons.Unlock, contentDescription = "Permission needed", tint = Ui.Warn, modifier = Modifier.size(26.dp))
                                else Text("${i + 1}", fontSize = Type.Date, fontWeight = FontWeight.Bold, color = if (onPlate()) Ui.Plate else Ui.TextPrimary)
                            }
                            Column(Modifier.weight(1f).padding(start = 20.dp)) {
                                Text(title, fontSize = Type.Date, fontWeight = FontWeight.SemiBold)
                                Text(text, fontSize = Type.Label, color = secondaryText())
                            }
                            OpensPage()
                        }
                    }
                }
            }
            PillButton(if (allDone) "Go to home" else "Skip for now", Modifier.padding(top = 20.dp), onWallpaper = true, requester = if (nextStep == null) next else null, onClick = onFinish)
        }
        Foot()
    }
}

/** The round logo mark. The launcher icon keeps a margin around it, so it is drawn larger and cut to the circle. */
@Composable
internal fun BrandMark(size: Int) = Box(Modifier.size(size.dp).clip(CircleShape), contentAlignment = Alignment.Center) {
    Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.requiredSize((size * 108 / 64).dp))
}
