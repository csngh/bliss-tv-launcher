package com.example.projectorlauncher

import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import android.text.format.DateFormat as SystemDateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.tv.material3.darkColorScheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

internal class UiMessage(val text: String, val isError: Boolean)

/** Which home-screen item was focused last, kept for the life of the process so it can be restored on return. */
object HomeFocus {
    @Volatile var key: String = ""
    /** True after Back cleared the highlight; the next key press restores it instead of acting. */
    @Volatile var cleared: Boolean = false
    @Volatile var clearedAt: Long = 0L
}

const val MAX_DOCK = 6

/** The size every screen is drawn for. The interface is scaled so that it fits, whatever density the projector reports. */
private const val DESIGN_WIDTH = 1280f
private const val DESIGN_HEIGHT = 720f

private enum class Screen { WELCOME, HOME, APPS, SETTINGS, DOCK }

/** An app whose menu is open, and where its tile is on screen. */
private class OpenMenu(val app: AppEntry, val anchor: Rect, val fromDock: Boolean)

internal fun messageFor(label: String, result: LaunchResult): UiMessage? = when (result) {
    is LaunchResult.Opened -> if (result.skipped.isEmpty()) null else UiMessage(
        "$label: the standard action was unavailable, opened via ${result.via}\n" + result.skipped.first(),
        isError = false,
    )
    is LaunchResult.Failed -> UiMessage(
        "Unable to open $label (${result.errors.size} attempts)\n" + result.errors.take(3).joinToString("\n"),
        isError = true,
    )
}

/** Theme, font and scale for everything the launcher draws. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun BlissTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme()) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Ui.Night)) {
            val scale = minOf(constraints.maxWidth / DESIGN_WIDTH, constraints.maxHeight / DESIGN_HEIGHT)
            CompositionLocalProvider(
                LocalDensity provides Density(scale.coerceAtLeast(0.1f), 1f),
                LocalTextStyle provides BaseText,
                content = content,
            )
        }
    }
}

@Composable
fun LauncherApp(homePresses: Int) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context).also { Palette.current = Palette.of(it.palette); Motion.choice = AnimationChoice.of(it.animations); Motion.refresh(context) } }
    val resumed = rememberIsResumed()
    LaunchedEffect(resumed) { if (resumed) Motion.refresh(context) }
    BlissTheme {
        val apps by rememberInstalledApps()
        var wallpaper by remember { mutableStateOf(prefs.wallpaper) }
        var hiddenApps by remember { mutableStateOf(prefs.hiddenApps) }
        var menu by remember { mutableStateOf<OpenMenu?>(null) }
        var dockPackages by remember { mutableStateOf(prefs.dockApps.take(MAX_DOCK)) }
        val dockApps = remember(apps, dockPackages) { dockPackages.mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg } } }
        var screen by rememberSaveable { mutableStateOf(if (!prefs.welcomed) Screen.WELCOME else if (prefs.returnToApps) Screen.APPS else Screen.HOME) }
        var section by rememberSaveable { mutableStateOf(Section.HOME) }
        var liftedApp by remember { mutableStateOf<String?>(null) }     // the app picked up when Arrange dock opens
        var dockFrom by rememberSaveable { mutableStateOf(Screen.HOME) }
        var byRecent by remember { mutableStateOf(prefs.appsByRecent) }
        var guideDone by remember { mutableStateOf(prefs.guideDone) }
        var message by remember { mutableStateOf<UiMessage?>(null) }
        // The screen that was there last, until the next one has fully come in.
        var settled by remember { mutableStateOf(screen) }
        val video = remember(screen) { prefs.videoEnabled && prefs.videoSources.isNotEmpty() }

        // Until the guide is finished, everything it opens leads back to it.
        fun home() { prefs.returnToApps = false; menu = null; screen = if (prefs.welcomed) Screen.HOME else Screen.WELCOME }
        fun saveDock(packages: List<String>) { dockPackages = packages.distinct().take(MAX_DOCK); prefs.dockApps = dockPackages }
        fun arrange(from: Screen, lifted: String? = null) { dockFrom = from; liftedApp = lifted; screen = Screen.DOCK }

        // A launcher is the root of the task: Back never leaves it.
        BackHandler { home() }
        LaunchedEffect(homePresses) { if (homePresses > 0) home() }
        LaunchedEffect(message) {
            if (message != null) {
                delay(10_000)
                message = null
            }
        }
        val onResult: (String, LaunchResult) -> Unit = { label, result -> messageFor(label, result)?.let { message = it } }

        Box(Modifier.fillMaxSize()) {
            Backdrop(screen, settled, prefs, wallpaper)
            Swap(screen, onSettled = { settled = it }) { shown -> when (shown) {
                Screen.WELCOME -> WelcomeScreen(
                    wallpaper = wallpaper, done = guideDone, dockCount = dockApps.size,
                    onStep = { step ->
                        guideDone = guideDone + step; prefs.guideDone = guideDone
                        when (step) {
                            GUIDE_WALLPAPER -> { section = Section.WALLPAPER; screen = Screen.SETTINGS }
                            GUIDE_DOCK -> arrange(Screen.WELCOME)
                            else -> { section = Section.STARTUP; screen = Screen.SETTINGS }
                        }
                    },
                    onFinish = { prefs.welcomed = true; home() },
                )
                Screen.SETTINGS -> LauncherSettingsScreen(
                    section = section, onSection = { section = it },
                    apps = apps, dockApps = dockApps,
                    onArrangeDock = { arrange(Screen.SETTINGS) },
                    onClose = { home() },
                    onResult = onResult,
                    hiddenApps = hiddenApps,
                    onHiddenApps = { hiddenApps = it; prefs.hiddenApps = it },
                    wallpaper = wallpaper,
                    onWallpaper = { wallpaper = it; prefs.wallpaper = it },
                    onNotice = { text, isError -> message = UiMessage(text, isError) },
                )
                Screen.DOCK -> ArrangeDockScreen(
                    apps = apps, dock = dockPackages, lifted = liftedApp, wallpaper = wallpaper, video = video,
                    onDock = { saveDock(it) },
                    onNotice = { text -> message = UiMessage(text, true) },
                    onClose = { if (dockFrom == Screen.SETTINGS) screen = Screen.SETTINGS else home() },
                )
                Screen.APPS -> AllAppsScreen(
                    apps = apps.let { real ->
                        // Debug builds only: repeat the list so paging can be tried with a few apps installed.
                        val demo = if ((context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) prefs.demoApps else 0
                        if (demo <= 0 || real.isEmpty()) real else List(demo) { i -> real[i % real.size].let { AppEntry("${it.packageName}#$i", "${it.label} ${i + 1}", it.launchIntent) } }
                    }.filter { it.packageName !in hiddenApps },
                    wallpaper = wallpaper,
                    video = video,
                    menuOpen = menu != null,
                    byRecent = byRecent,
                    onByRecent = { recent ->
                        if (recent && !KeepHome.hasUsageAccess(context)) {
                            message = UiMessage("Please allow Usage access for Bliss Launcher, then select Recently used again.", false)
                            prefs.returnToApps = true
                            (SettingsLauncher.openUsageAccess(context) as? LaunchResult.Failed)?.let { onResult("Usage access", it) }
                        } else { byRecent = recent; prefs.appsByRecent = recent }
                    },
                    onOpenApp = { app ->
                        prefs.returnToApps = true      // coming back from the app lands here again, even if the launcher is recreated
                        SettingsLauncher.launchApp(context, app)?.let { message = UiMessage(it, true) }
                    },
                    onAppMenu = { app, bounds -> menu = OpenMenu(app, bounds, fromDock = false) },
                    onClose = { home() },
                )
                Screen.HOME -> HomeScreen(
                    apps = dockApps,
                    wallpaper = wallpaper,
                    hasVideo = video,
                    idleSeconds = remember(shown) { prefs.idleSeconds },
                    idleClock = remember(shown) { prefs.idleClock },
                    showStats = remember(shown) { prefs.showStats },
                    dockScale = remember(shown) { prefs.dockScale },
                    topScale = remember(shown) { prefs.topScale },
                    menuOpen = menu != null,
                    current = screen == Screen.HOME,
                    onOpenApp = { app -> SettingsLauncher.launchApp(context, app)?.let { message = UiMessage(it, true) } },
                    onAppMenu = { app, bounds -> menu = OpenMenu(app, bounds, fromDock = true) },
                    onSettings = { section = Section.HOME; screen = Screen.SETTINGS },
                    onApps = { screen = Screen.APPS },
                    onAddApps = { arrange(Screen.HOME) },
                    onQuick = { label ->
                        UTILITY_BUTTONS.firstOrNull { it.label == label }?.let { onResult(it.label, SettingsLauncher.launch(context, it)) }
                    },
                )
            } }
            Appear(menu) { open, progress, closing ->
                val app = open.app
                val pkg = app.packageName
                val pinned = pkg in dockPackages
                val inDock = "${dockApps.size} of $MAX_DOCK places are in use"
                val items = buildList {
                    add(MenuItem(QuickIcons.Open, "Open", "Start the app") {
                        if (!open.fromDock) prefs.returnToApps = true
                        SettingsLauncher.launchApp(context, app)?.let { message = UiMessage(it, true) }
                    })
                    if (open.fromDock) add(MenuItem(QuickIcons.Move, "Move", "Change its place in the dock") { arrange(Screen.HOME, pkg) })
                    if (pinned) add(MenuItem(QuickIcons.Dock, "Remove from dock", inDock) { saveDock(dockPackages - pkg) })
                    else add(MenuItem(QuickIcons.Dock, "Add to dock", inDock) {
                        if (dockApps.size >= MAX_DOCK) message = UiMessage("The dock is full. Please remove an app from it first.", true)
                        else { saveDock(dockApps.map { it.packageName } + pkg); message = UiMessage("${app.label} was added to the dock.", false) }
                    })
                    if (pkg !in hiddenApps) add(MenuItem(QuickIcons.Hide, "Hide from All apps", "Restore it later in Settings, Apps") {
                        hiddenApps = hiddenApps + pkg
                        prefs.hiddenApps = hiddenApps
                        message = UiMessage("${app.label} is hidden. It can be restored in Settings, Apps.", false)
                    })
                    // Disabling is Android's own page: an app cannot silently disable another one.
                    add(MenuItem(QuickIcons.Info, "App info", "Uninstall, force stop, clear data") {
                        if (!open.fromDock) prefs.returnToApps = true
                        onResult("App info for ${app.label}", SettingsLauncher.openAppInfo(context, app))
                    })
                }
                // What was chosen can change an entry, for example Add to dock. The menu closes as it was.
                val kept = remember { arrayOf(items) }
                if (!closing) kept[0] = items
                AppMenu(app, open.anchor, kept[0], progress, closing) { menu = null }
            }
            Appear(message) { it, progress, _ -> MessageBar(it, Modifier.align(Alignment.BottomCenter).graphicsLayer { alpha = progress() }.grow(progress)) }
        }
    }
}

@Composable
private fun rememberNow(): Date {
    var now by remember { mutableStateOf(Date()) }
    val resumed = rememberIsResumed()
    LaunchedEffect(resumed) {
        // No ticking while another app is in front.
        while (resumed) {
            now = Date()
            delay(60_000 - System.currentTimeMillis() % 60_000)
        }
    }
    return now
}

/** The time as the device shows it: "8:31" and "PM", or "20:31" and nothing. */
private fun clockParts(context: android.content.Context, now: Date): Pair<String, String> =
    if (SystemDateFormat.is24HourFormat(context)) SimpleDateFormat("HH:mm", Locale.getDefault()).format(now) to ""
    else SimpleDateFormat("h:mm", Locale.getDefault()).format(now) to SimpleDateFormat("a", Locale.getDefault()).format(now)

/** Clock, date and the optional readout. Also used by the preview in Settings. */
@Composable
internal fun HomeClock(now: Date, statsLine: String?, scale: Float, modifier: Modifier = Modifier) {
    val (time, half) = clockParts(LocalContext.current, now)
    Column(modifier) {
        Row {
            Text(time, fontSize = Type.Display * scale, fontWeight = FontWeight.Light, color = Ui.TextPrimary, style = OnWallpaper, maxLines = 1, modifier = Modifier.alignByBaseline())
            if (half.isNotEmpty()) Text(half, fontSize = Type.Title * scale, color = Ui.TextPrimary, style = OnWallpaper, maxLines = 1, modifier = Modifier.padding(start = 12.dp * scale).alignByBaseline())
        }
        Text(SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(now), fontSize = Type.Date * scale, fontWeight = FontWeight.Medium, color = Ui.TextPrimary, style = OnWallpaper, maxLines = 1)
        // The line always takes its space, so nothing beside it moves when the numbers arrive.
        if (statsLine != null) Text(statsLine, fontSize = Type.Detail * scale, fontWeight = FontWeight.Medium, color = Ui.TextPrimary.copy(alpha = 0.8f), style = OnWallpaper, maxLines = 1, modifier = Modifier.padding(top = 6.dp * scale))
    }
}

/** Soft shades behind the clock, the buttons and the dock, so light text stays readable on a bright wallpaper. */
@Composable
internal fun HomeShades() {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().height(240.dp).align(Alignment.TopCenter).background(Brush.verticalGradient(listOf(Ui.Deep.copy(alpha = 0.55f), Color.Transparent))))
        Box(Modifier.fillMaxWidth().height(280.dp).align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Color.Transparent, Ui.Deep.copy(alpha = 0.60f)))))
    }
}

/**
 * The wallpaper behind every screen. It stays in place while screens change over it, so the picture never goes dark or jumps.
 * [settled] is the screen that was there before, until [screen] has fully come in: a decoder starts and stops only then.
 */
@Composable
private fun Backdrop(screen: Screen, settled: Screen, prefs: Prefs, wallpaper: String) {
    val sources = remember(screen) { if (prefs.videoEnabled) prefs.videoSources else emptyList() }
    if (sources.isEmpty()) { WallpaperLayer(wallpaper); return }
    val still = remember(screen) { prefs.drawerStatic }
    val pauses = remember(screen) { prefs.videoPauseWhenActive }
    val live = settled == Screen.HOME || (settled == Screen.APPS && !still)
    val moving = when (screen) { Screen.HOME -> !pauses || IdleState.idle; Screen.APPS -> !still; else -> false }
    // Opaque black underneath so nothing of the launcher's own background shows through while one video dissolves into the next.
    Box(Modifier.fillMaxSize().background(Color.Black))
    VideoWallpaper(
        sources, remember(screen) { prefs.videoSpeed }, active = moving,
        // Leaving for another screen stops at once: there is nobody left to watch it slow down.
        smooth = remember(screen) { prefs.videoSmoothPause } && (moving || screen == Screen.HOME),
        colorFade = remember(screen) { prefs.videoColorFade } && pauses, fallback = wallpaper, live = live,
    )
}

@Composable
private fun HomeScreen(
    apps: List<AppEntry>,
    wallpaper: String,
    hasVideo: Boolean,
    idleSeconds: Int,
    idleClock: Boolean,
    showStats: Boolean,
    dockScale: Float,
    topScale: Float,
    menuOpen: Boolean,
    current: Boolean,
    onOpenApp: (AppEntry) -> Unit,
    onAppMenu: (AppEntry, Rect) -> Unit,
    onSettings: () -> Unit,
    onApps: () -> Unit,
    onAddApps: () -> Unit,
    onQuick: (String) -> Unit,
) {
    val now = rememberNow()
    val requesters = remember { HashMap<String, FocusRequester>() }
    val requesterFor: (String) -> FocusRequester = { requesters.getOrPut(it) { FocusRequester() } }
    var focusedKey by remember { mutableStateOf("") }
    fun Modifier.track(key: String): Modifier = onFocusChanged {
        if (it.hasFocus) {
            focusedKey = key
            HomeFocus.key = key
            // Focus changes during the hand-off to the invisible holder must not undo the clear.
            if (android.os.SystemClock.uptimeMillis() - HomeFocus.clearedAt > 400) HomeFocus.cleared = false
        } else if (focusedKey == key) focusedKey = ""
    }
    // Put focus back on the item that was last used; fall back to the first dock app (or All apps).
    // While this screen fades out, the next one already holds the focus and must keep it.
    val here by rememberUpdatedState(current)
    val restoreFocus: suspend () -> Unit = restore@{
        androidx.compose.runtime.withFrameNanos { }
        if (!here) return@restore
        val saved = HomeFocus.key
        val fallback = if (apps.isNotEmpty()) "dock:${apps.first().packageName}" else "apps"
        val valid = saved in requesters && (!saved.startsWith("dock:") || apps.any { "dock:${it.packageName}" == saved }) && (saved != "add" || apps.isEmpty())
        runCatching { requesterFor(if (valid) saved else fallback).requestFocus() }
    }
    val currentRestore by rememberUpdatedState(restoreFocus)
    LaunchedEffect(apps.isNotEmpty()) { restoreFocus() }
    // The highlighted app was uninstalled while the dock was showing.
    LaunchedEffect(apps) {
        val key = HomeFocus.key
        if (!menuOpen && !HomeFocus.cleared && key.startsWith("dock:") && apps.none { "dock:${it.packageName}" == key }) restoreFocus()
    }
    // The menu held focus while it was open; give it back to the app, or to a neighbour if the app left the dock.
    var menuWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(menuOpen) {
        if (menuWasOpen && !menuOpen) { delay(60); restoreFocus() }
        menuWasOpen = menuOpen
    }
    // Returning from another app leaves the window without focus; put it back when we resume.
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) scope.launch { currentRestore() } }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    // Back on the home screen only drops the highlight (it never leaves the launcher): focus moves to
    // the invisible root, so no button looks selected until the next navigation key.
    val focusHolder = remember { FocusRequester() }

    // Quiet mode: after that long without input the icons fade and leave the picture, with or without a clock.
    val resumedNow = rememberIsResumed()
    LaunchedEffect(idleSeconds, resumedNow, menuOpen) {
        IdleState.idle = false
        if (idleSeconds <= 0 || !resumedNow || menuOpen) return@LaunchedEffect
        IdleState.poke()
        while (true) {
            delay(500)
            IdleState.idle = IdleState.idleFor() >= idleSeconds * 1000L
        }
    }
    DisposableEffect(Unit) { onDispose { IdleState.idle = false } }
    val hidden = IdleState.idle
    val uiAlpha by animate(if (hidden) 0f else 1f, if (hidden) Motion.Slow else Motion.Standard)

    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { e ->
            // First navigation key after Back brings the highlight back where it was, without also moving or clicking.
            val nav = e.key in setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.DirectionCenter, Key.Enter, Key.NumPadEnter)
            if (e.key == Key.Back || e.key == Key.Escape) {
                // Back never leaves the launcher; on home it only drops the highlight.
                if (e.type == KeyEventType.KeyUp) {
                    HomeFocus.cleared = true
                    HomeFocus.clearedAt = android.os.SystemClock.uptimeMillis()
                    runCatching { focusHolder.requestFocus() }
                }
                true
            } else if (HomeFocus.cleared && nav) {
                if (e.type == KeyEventType.KeyDown) { HomeFocus.cleared = false; scope.launch { restoreFocus() } }
                true
            } else false
        }.focusRequester(focusHolder).focusable(),
    ) {
        if (idleClock) Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - uiAlpha }) { QuietClock(now) }

        Box(Modifier.fillMaxSize().graphicsLayer { alpha = uiAlpha }) {
            HomeShades()
            Box(Modifier.fillMaxSize()) {
            val stats = rememberStats(showStats)
            HomeClock(
                now, if (!showStats) null else if (stats == null) " " else "CPU ${stats.cpuPercent?.toString() ?: "--"}%   RAM ${stats.ramPercent}%",
                topScale, Modifier.align(Alignment.TopStart).padding(start = 48.dp, top = 24.dp),
            )

            val links = rememberLinkStates()
            QuickRow(Modifier.align(Alignment.TopEnd).padding(end = 48.dp, top = 34.dp).rowEnds(left = true), topScale) {
                @Composable
                fun quick(label: String, detail: String, icon: ImageVector, state: LinkState? = null, onClick: () -> Unit) =
                    QuickAction(label, detail, icon, requesterFor("quick:$label"), Modifier.track("quick:$label"), topScale, focusedKey == "quick:$label", state, onClick)
                quick("Wi-Fi", linkText(links.wifi), QuickIcons.Wifi, links.wifi) { onQuick("Wi-Fi Settings") }
                quick("Bluetooth", linkText(links.bluetooth), QuickIcons.Bluetooth, links.bluetooth) { onQuick("Bluetooth") }
                quick("Screencast", if (links.cast == LinkState.Off) "Needs Wi-Fi" else if (links.cast == LinkState.On) "Ready" else "Connected", QuickIcons.Cast, links.cast) { onQuick("Screencast") }
                quick("Settings", "This projector", QuickIcons.Settings) { onQuick("Settings") }
                quick("Launcher", "Bliss settings", QuickIcons.Tune, onClick = onSettings)
            }

            Dock(
                apps, focusedKey, requesterFor, { Modifier.track(it) }, onApps, onAddApps, onOpenApp, onAppMenu,
                if (hasVideo) null else wallpaper, dockScale, Modifier.align(Alignment.BottomCenter).padding(bottom = 50.dp),
            )
            }
            Foot()
        }
    }
}

private fun linkText(state: LinkState) = when (state) { LinkState.Off -> "Off"; LinkState.On -> "On"; LinkState.Connected -> "Connected" }

/** The large clock left on the picture once the icons have faded out. */
@Composable
private fun QuietClock(now: Date) {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().height(300.dp).align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Color.Transparent, Ui.Deep.copy(alpha = 0.60f)))))
        Column(Modifier.align(Alignment.BottomStart).padding(start = 48.dp, bottom = 36.dp)) {
            Text(clockParts(LocalContext.current, now).first, fontSize = Type.Display * 1.34f, fontWeight = FontWeight.Light, color = Ui.TextPrimary, style = OnWallpaper, maxLines = 1)
            Text(SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(now), fontSize = Type.Date, fontWeight = FontWeight.Medium, color = Ui.TextPrimary, style = OnWallpaper)
        }
    }
}

/** How far a top button has opened, for the row that moves its neighbours aside. */
private class QuickOpen(val open: State<Float>) : ParentDataModifier { override fun Density.modifyParentData(parentData: Any?) = this@QuickOpen }

/** The shape of a top button at [open], 0 to 1: a circle that becomes a pill towards the left. */
private class QuickShape(private val open: Float) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val round = size.height * 56f / 64f
        val width = round + (size.width - round) * open
        val inset = (size.height - round) / 2 * (1f - open)
        return Outline.Rounded(RoundRect(size.width - width, inset, size.width, size.height - inset, CornerRadius((size.height - inset * 2) / 2)))
    }
}

/**
 * The top buttons, right aligned. A button is measured once, at its full width, when its name appears. From there everything
 * moves while drawing: the button uncovers itself and the ones to its left slide aside, with no layout in between.
 */
@Composable
private fun QuickRow(modifier: Modifier, scale: Float, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, _ ->
        val opens = measurables.map { (it.parentData as QuickOpen).open }
        val buttons = measurables.map { it.measure(Constraints()) }
        val round = (56.dp * scale).toPx()
        val gap = (14.dp * scale).roundToPx()
        layout(buttons.sumOf { it.width } + gap * (buttons.size - 1), (64.dp * scale).roundToPx()) {
            var x = 0
            buttons.forEachIndexed { i, button ->
                button.placeWithLayer(x, 0) {
                    var free = 0f       // what the buttons on the right do not take up yet
                    for (j in i + 1 until buttons.size) free += (buttons[j].width - round).coerceAtLeast(0f) * (1f - opens[j].value)
                    translationX = free
                }
                x += button.width + gap
            }
        }
    }
}

/**
 * A round button that opens out into its name and state under the highlight. Off is dim, on has a hollow ring and
 * connected a filled green dot, so the three read apart by shape as well as colour.
 */
@Composable
private fun QuickAction(label: String, detail: String, icon: ImageVector, requester: FocusRequester, modifier: Modifier, scale: Float, focused: Boolean, state: LinkState?, onClick: () -> Unit) {
    val open = animate(if (focused) 1f else 0f, Motion.Quick)
    val opening by remember { derivedStateOf { open.value > 0f } }
    val named = focused || opening
    Box(QuickOpen(open)) {
        Plate(onClick, modifier, requester, shape = Shape.Pill, container = Ui.Glass.copy(alpha = 0.42f), outline = { QuickShape(open.value) }) {
            Row(
                Modifier.graphicsLayer { if (named) { clip = true; shape = QuickShape(open.value) } }.layout { measurable, _ ->
                    val all = measurable.measure(Constraints())
                    val round = (56.dp * scale).roundToPx()
                    val rest = (14.dp * scale).toPx()       // beside the icon of a round button
                    val side = (18.dp * scale).toPx()
                    val width = if (named) all.width + (side * 2).roundToInt() else round
                    val height = (64.dp * scale).roundToPx()
                    layout(width, height) {
                        all.placeWithLayer(0, (height - all.height) / 2) {
                            val t = open.value
                            translationX = (width - round) * (1f - t) + rest + (side - rest) * t
                        }
                    }
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    icon, contentDescription = "$label, $detail",
                    tint = if (onPlate()) Ui.OnPlate else if (state == LinkState.Off) Ui.TextPrimary.copy(alpha = 0.55f) else Ui.TextPrimary,
                    modifier = Modifier.size(28.dp * scale),
                )
                // Only composed while it shows, so the button is round for a mouse or a finger as well.
                if (named) Column(Modifier.graphicsLayer { alpha = open.value }.padding(start = 14.dp * scale, end = 10.dp * scale)) {
                    Text(label, fontSize = Type.Body * scale, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    Text(detail, fontSize = Type.Detail * scale, fontWeight = FontWeight.Medium, color = secondaryText(), maxLines = 1, softWrap = false)
                }
            }
        }
        Box(Modifier.align(Alignment.CenterEnd).size(56.dp * scale).graphicsLayer { alpha = (1f - 2f * open.value).coerceAtLeast(0f) }) {
            Box(Modifier.fillMaxSize().border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape))
            if (state == LinkState.On || state == LinkState.Connected) Box(
                Modifier.align(Alignment.TopEnd).offset(x = (-1).dp * scale, y = 1.dp * scale).size(14.dp * scale)
                    .background(if (state == LinkState.Connected) Ui.Good else Ui.Glass, CircleShape)
                    .border(2.5.dp * scale, if (state == LinkState.Connected) Ui.Glass else Ui.TextPrimary, CircleShape),
            )
        }
    }
}

/** The app shelf, centred and only as wide as its apps. */
@Composable
private fun Dock(
    apps: List<AppEntry>, focusedKey: String, requesterFor: (String) -> FocusRequester, track: (String) -> Modifier,
    onApps: () -> Unit, onAdd: () -> Unit, onOpenApp: (AppEntry) -> Unit, onAppMenu: (AppEntry, Rect) -> Unit,
    backdrop: String?, scale: Float, modifier: Modifier,
) {
    Box(modifier) {
        GlassPanel(Modifier.matchParentSize(), Shape.Dock, backdrop) {}
        Row(Modifier.rowEnds(left = true).padding(16.dp * scale), horizontalArrangement = Arrangement.spacedBy(12.dp * scale), verticalAlignment = Alignment.CenterVertically) {
            DockTile("All apps", focusedKey == "apps", requesterFor("apps"), track("apps"), scale, onClick = onApps) {
                Icon(QuickIcons.Apps, contentDescription = "All apps", modifier = Modifier.size(40.dp * scale))
            }
            Box(Modifier.width(1.dp).height(56.dp * scale).background(Color.White.copy(alpha = 0.2f)))
            apps.forEach { app ->
                androidx.compose.runtime.key(app.packageName) {
                    val key = "dock:${app.packageName}"
                    DockTile(app.label, focusedKey == key, requesterFor(key), track(key), scale, onLongClick = { onAppMenu(app, it) }, onClick = { onOpenApp(app) }) {
                        Image(rememberAppIcon(app) ?: ImageBitmap(1, 1), contentDescription = app.label, modifier = Modifier.size(64.dp * scale))
                    }
                }
            }
            if (apps.isEmpty()) DockTile("Add apps", focusedKey == "add", requesterFor("add"), track("add"), scale, onClick = onAdd) {
                Icon(QuickIcons.Add, contentDescription = "Add apps", modifier = Modifier.size(40.dp * scale))
            }
        }
    }
}

@Composable
private fun DockTile(label: String, focused: Boolean, requester: FocusRequester, track: Modifier, scale: Float, onLongClick: ((Rect) -> Unit)? = null, onClick: () -> Unit, icon: @Composable () -> Unit) {
    var bounds by remember { mutableStateOf(Rect.Zero) }
    val name = animate(if (focused) 1f else 0f)
    val naming by remember { derivedStateOf { name.value > 0f } }
    Box(Modifier.size(88.dp * scale).zIndex(if (focused) 1f else 0f).onGloballyPositioned { bounds = it.boundsInRoot() }) {
        Plate(onClick, track.fillMaxSize(), requester, onLongClick?.let { { it(bounds) } }, shape = Shape.Tile, focusedScale = 1.18f) {
            Box(Modifier.align(Alignment.Center)) { icon() }
        }
        if (focused || naming) Text(
            label, fontSize = Type.Group, fontWeight = FontWeight.SemiBold, color = Ui.TextPrimary, style = OnWallpaper, maxLines = 1,
            modifier = Modifier.align(Alignment.TopCenter).offset(y = (-54).dp - 8.dp * (scale - 1f)).wrapContentSize(unbounded = true)
                .graphicsLayer { alpha = name.value; translationY = (1f - name.value) * 8.dp.toPx() },
        )
    }
}
