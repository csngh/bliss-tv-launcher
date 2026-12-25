@file:OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
package com.example.projectorlauncher

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class Section(val title: String, val blurb: String, val icon: ImageVector) {
    HOME("Home screen", "Sizes, quiet mode, colours and what is shown", QuickIcons.Home),
    WALLPAPER("Wallpaper", "", QuickIcons.Wallpaper),
    APPS("Apps", "What is in the dock, and what is hidden", QuickIcons.Apps),
    BUTTONS("Buttons", "Where each quick button leads", QuickIcons.Buttons),
    STARTUP("Start-up", "How Bliss opens and stays in front", QuickIcons.Power),
    ABOUT("About", "Version, permissions and projector pages", QuickIcons.Info),
}

/** Pages that a row of a section opens. */
internal enum class SubPage { PLAYBACK, VIDEOS, TARGET, SCREENCAST, STOCK, PERMISSIONS, DIAGNOSTICS }

/** What every page needs to place the focus. [first] and [top] go on the row the remote starts at. */
internal class PageFocus(val first: FocusRequester, val opener: (String) -> FocusRequester) {
    var onFirst by mutableStateOf(false)
    val top: Modifier = Modifier.onFocusChanged { onFirst = it.hasFocus }
}

/** The permissions Bliss can use, read again each time the launcher comes back to the front. */
internal class Permissions(val overlay: Boolean, val usage: Boolean, val nearby: Boolean, val notifications: Boolean) {
    val allowed get() = listOf(overlay, usage, nearby, notifications).count { it }
}

@Composable
internal fun LauncherSettingsScreen(
    section: Section,
    onSection: (Section) -> Unit,
    apps: List<AppEntry>,
    dockApps: List<AppEntry>,
    onArrangeDock: () -> Unit,
    onClose: () -> Unit,
    onResult: (String, LaunchResult) -> Unit,
    hiddenApps: Set<String>,
    onHiddenApps: (Set<String>) -> Unit,
    wallpaper: String,
    onWallpaper: (String) -> Unit,
    onNotice: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    var sub by rememberSaveable { mutableStateOf<SubPage?>(null) }
    var target by rememberSaveable { mutableStateOf("") }           // the button being edited
    var confirm by remember { mutableStateOf<ConfirmSpec?>(null) }
    var preview by remember { mutableStateOf<WallpaperChoice?>(null) }
    var cropping by remember { mutableStateOf<VideoItem?>(null) }

    // Raised whenever the launcher comes back from a system page, to read the permissions again.
    var refresh by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh++ }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val permissions = remember(refresh) {
        Permissions(
            KeepHome.canDrawOverlays(context), KeepHome.hasUsageAccess(context), hasBluetoothAccess(context),
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).areNotificationsEnabled(),
        )
    }
    val nearby = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    fun openPermission(which: String) {
        val uri = Uri.parse("package:${context.packageName}")
        val general = "generic settings" to Intent(Settings.ACTION_SETTINGS)
        when (which) {
            OVERLAY -> onResult(which, SettingsLauncher.launchAttempts(context, listOf(
                "overlay page for this app" to Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, uri),
                "overlay page" to Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION), general,
            )))
            USAGE -> onResult(which, SettingsLauncher.openUsageAccess(context))
            NEARBY -> if (android.os.Build.VERSION.SDK_INT >= 31) nearby.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
            else -> onResult(which, SettingsLauncher.launchAttempts(context, listOf(
                "app notification page" to Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                "app details" to Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri), general,
            )))
        }
    }

    val walls = rememberWallpaperState(prefs, wallpaper, active = section == Section.WALLPAPER, refresh = refresh, onWallpaper = onWallpaper, onNotice = onNotice)

    // Focus: the rail and the page are two groups. Back goes page, rail, home.
    val opening = remember { java.util.concurrent.atomic.AtomicBoolean(true) }      // the first page comes in with the screen itself
    val rail = remember { Section.entries.associateWith { FocusRequester() } }
    val first = remember(section, sub) { FocusRequester() }
    val openers = remember { HashMap<String, FocusRequester>() }
    val focus = remember(first) { PageFocus(first) { key -> openers.getOrPut(key) { FocusRequester() } } }
    var railFocused by remember { mutableStateOf(false) }
    var pageFocused by remember { mutableStateOf(false) }
    var openedFrom by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun open(page: SubPage, from: String = page.name) { openedFrom = from; sub = page }
    fun closeSub() {
        sub = null
        scope.launch {
            withFrameNanos { }; withFrameNanos { }
            if (runCatching { focus.opener(openedFrom).requestFocus() }.isFailure) runCatching { rail.getValue(section).requestFocus() }
        }
    }
    LaunchedEffect(Unit) { withFrameNanos { }; if (sub == null) runCatching { rail.getValue(section).requestFocus() } }
    LaunchedEffect(sub) { if (sub != null) { withFrameNanos { }; withFrameNanos { }; runCatching { first.requestFocus() } } }
    // The focused row can disappear, for example when a hidden app is shown again. The page then starts over at its first row.
    val covered = preview != null || cropping != null || confirm != null || sub == SubPage.PLAYBACK
    LaunchedEffect(railFocused, pageFocused, covered) {
        if (railFocused || pageFocused || covered) return@LaunchedEffect
        delay(200)
        if (runCatching { first.requestFocus() }.isFailure) runCatching { rail.getValue(section).requestFocus() }
    }

    BackHandler(enabled = sub != null || pageFocused) { if (sub != null) closeSub() else runCatching { rail.getValue(section).requestFocus() } }

    var left by remember { mutableStateOf(false) }      // true after Playback covered this page, which then fades back in
    if (sub == SubPage.PLAYBACK) {
        // Choosing a video starts at the first row of the Wallpaper page: nothing holds the focus then, see above.
        PlaybackScreen(prefs, wallpaper, walls, apps.filter { it.packageName !in hiddenApps }, dockApps, onChoose = { sub = null }) { closeSub() }
        left = true
        return
    }

    Box(Modifier.fillMaxSize().background(Ui.Night).fadeIn(skip = !left, ms = Motion.Enter)) {
        Row(Modifier.fillMaxSize()) {
            val keys = LocalFocusManager.current
            Column(
                Modifier.fillMaxHeight().background(Ui.Deep).cutoutEnds(start = true).width(264.dp)
                    .onFocusChanged { railFocused = it.hasFocus }
                    // The remote comes back to the open section, not to whichever entry is level with the row it left.
                    .focusProperties { enter = { if (HoverFocus.recent()) FocusRequester.Default else rail.getValue(section) } }
                    .focusGroup().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.padding(start = 4.dp, top = 24.dp, bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    BackButton { if (sub != null) closeSub() else onClose() }
                    Text("Settings", fontSize = Type.Title, fontWeight = FontWeight.Bold, color = Ui.TextPrimary, modifier = Modifier.padding(start = 14.dp))
                }
                Section.entries.forEach { s ->
                    RailItem(s, s == section, rail.getValue(s), onFocus = { if (s != section) { sub = null; onSection(s) } }) {
                        if (s == section) keys.moveFocus(FocusDirection.Right)
                        else {
                            // A tap: focus asked for in the rail goes to the open section, so the section has to change first.
                            sub = null; onSection(s)
                            scope.launch { withFrameNanos { }; runCatching { rail.getValue(s).requestFocus() } }
                        }
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight().cutoutEnds(end = true).onFocusChanged { pageFocused = it.hasFocus }.focusGroup()) {
                key(section, sub, target) {
                    val shown = entrance(Motion.Enter, skip = opening.getAndSet(false))
                    val low = LowMem.isLow(context)
                    Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value; if (!low) translationX = (1f - shown.value) * 16.dp.toPx() }) {
                    when (sub) {
                        SubPage.VIDEOS -> VideoListPage(walls, focus, onConfirm = { confirm = it })
                        SubPage.TARGET -> TargetPage(prefs, target, focus, onResult, onNotice) { closeSub() }
                        SubPage.SCREENCAST -> ScreencastPage(prefs, apps, focus, onNotice)
                        SubPage.STOCK -> OriginalLauncherPage(prefs, focus, onNotice)
                        SubPage.PERMISSIONS -> PermissionsPage(permissions, focus, ::openPermission)
                        SubPage.DIAGNOSTICS -> DiagnosticsPage(focus)
                        else -> when (section) {
                            Section.HOME -> HomePage(prefs, wallpaper, walls, dockApps, focus)
                            Section.WALLPAPER -> WallpaperPage(walls, wallpaper, focus, onOpen = { open(it) }, onPreview = { choice, from -> openedFrom = from; preview = choice }, onCrop = { openedFrom = it.key; cropping = it })
                            Section.APPS -> AppsPage(apps, dockApps, hiddenApps, onHiddenApps, onArrangeDock, focus)
                            Section.BUTTONS -> ButtonsPage(prefs, focus) { label -> if (label == "Screencast") open(SubPage.SCREENCAST, label) else { target = label; open(SubPage.TARGET, label) } }
                            Section.STARTUP -> StartupPage(prefs, permissions, focus, ::openPermission, onNotice) { open(SubPage.STOCK) }
                            Section.ABOUT -> AboutPage(permissions, focus, onResult) { open(it) }
                        }
                    }
                    }
                }
                CreditLine(Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = 7.dp), BaseText)
            }
        }
        preview?.let { choice ->
            WallpaperPreview(choice.name, choice.video, choice.key) {
                preview = null
                scope.launch { withFrameNanos { }; runCatching { focus.opener(openedFrom).requestFocus() } }
            }
        }
        cropping?.let { video ->
            fun close() {
                cropping = null
                // The tile may have moved to the front, and is there again only after the gallery has followed it.
                scope.launch { repeat(8) { withFrameNanos { }; if (it > 0 && runCatching { focus.opener(openedFrom).requestFocus() }.isSuccess) return@launch } }
            }
            VideoCropScreen(video, onUse = { walls.use(video, it); close() }, onClose = { close() })
        }
        Appear(confirm) { it, progress, closing -> ConfirmDialog(it, progress, closing) { confirm = null } }
    }
}

internal const val OVERLAY = "Display over other apps"
internal const val USAGE = "Usage access"
internal const val NEARBY = "Nearby devices"
internal const val NOTIFICATIONS = "Notifications"

@Composable
private fun RailItem(section: Section, selected: Boolean, requester: FocusRequester, onFocus: () -> Unit, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(56.dp)) {
        Plate(
            onClick, Modifier.fillMaxSize().onFocusChanged { if (it.isFocused) onFocus() }, requester,
            container = if (selected) Ui.Accent.copy(alpha = 0.12f) else Color.Transparent,
            content = if (selected) Ui.TextPrimary else Ui.TextSecondary,
        ) {
            Row(Modifier.fillMaxSize().padding(start = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(section.icon, contentDescription = null, tint = if (onPlate()) Ui.OnPlate else if (selected) Ui.Accent else Ui.TextSecondary, modifier = Modifier.size(28.dp))
                Text(section.title, fontSize = Type.Body, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, modifier = Modifier.padding(start = 14.dp))
            }
        }
        if (selected) Box(Modifier.align(Alignment.CenterStart).width(4.dp).height(28.dp).background(Ui.Accent, Shape.Pill))
    }
}

/**
 * Heading, introduction and a scrolling column of rows. A heading above the first row comes back into view when that row
 * is reached again.
 */
@Composable
internal fun Page(title: String, blurb: String, focus: PageFocus, spacing: Int = 8, tight: Boolean = false, content: LazyListScope.() -> Unit) {
    val state = rememberLazyListState()
    val margin = with(LocalDensity.current) { 10.dp.toPx() }
    LaunchedEffect(focus.onFirst) { if (focus.onFirst) { delay(120); moving { state.animateScrollToItem(0) } } }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(start = 40.dp, top = 30.dp, end = 48.dp).height(70.dp)) {
            Text(title, fontSize = Type.Heading, fontWeight = FontWeight.Bold, color = Ui.TextPrimary, maxLines = 1)
            Text(blurb, fontSize = Type.Lead, color = Ui.TextSecondary, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
        }
        CompositionLocalProvider(LocalBringIntoViewSpec provides remember(margin) { minimalBringIntoView(marginPx = margin) }) {
            LazyColumn(
                state = state,
                modifier = Modifier.padding(top = 4.dp, bottom = if (tight) 28.dp else 34.dp).padding(start = 32.dp, end = 40.dp).fillMaxSize()
                    .fadingEdges(state).mouseScroll(state),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = if (tight) 5.dp else 10.dp),
                verticalArrangement = Arrangement.spacedBy(spacing.dp),
            ) {
                content()
            }
        }
    }
}

/** A line of plain advice under the rows. */
@Composable
internal fun Note(text: String) = Text(text, fontSize = Type.Detail, color = Ui.TextSecondary, modifier = Modifier.padding(top = 4.dp))
