package com.example.projectorlauncher

import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private val SIZES = listOf(0.8f to "Small", 1f to "Normal", 1.25f to "Large", 1.5f to "Extra large")

// ---- Home screen ----

@Composable
internal fun HomePage(prefs: Prefs, wallpaper: String, walls: WallpaperState, dockApps: List<AppEntry>, focus: PageFocus) {
    var idleSeconds by remember { mutableStateOf(prefs.idleSeconds) }
    var idleClock by remember { mutableStateOf(prefs.idleClock) }
    var showStats by remember { mutableStateOf(prefs.showStats) }
    var dockScale by remember { mutableStateOf(prefs.dockScale) }
    var topScale by remember { mutableStateOf(prefs.topScale) }
    // The option under the highlight, shown in the picture before it is chosen.
    var dockTry by remember { mutableStateOf<Int?>(null) }
    var topTry by remember { mutableStateOf<Int?>(null) }

    Page(Section.HOME.title, Section.HOME.blurb, focus, spacing = 6, tight = true) {
        item("top") {
            Row(Modifier.padding(bottom = 8.dp).height(270.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                HomePreview(wallpaper, if (walls.playing) walls.selected.firstOrNull() else null, dockApps, showStats, dockTry?.let { SIZES[it].first } ?: dockScale, topTry?.let { SIZES[it].first } ?: topScale)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    StepperRow("Hide icons after", if (idleSeconds == 0) "Icons always stay visible" else "Then only the wallpaper", idleLabel(idleSeconds), focus.top.height(84.dp), focus.first) { dir ->
                        val i = IDLE_CHOICES.indexOf(idleSeconds)
                        idleSeconds = IDLE_CHOICES[Math.floorMod(i + dir, IDLE_CHOICES.size)]
                        prefs.idleSeconds = idleSeconds
                    }
                    ToggleRow("Clock in quiet mode", "Stays when icons hide", idleClock, focus.top.height(84.dp)) { idleClock = !idleClock; prefs.idleClock = idleClock }
                    ToggleRow("CPU and RAM readout", "Shown under the date", showStats, focus.top.height(84.dp)) { showStats = !showStats; prefs.showStats = showStats }
                }
            }
        }
        item("dock") { ChoiceRow("Dock size", null, SIZES.map { it.second }, SIZES.indexOfFirst { it.first == dockScale }, { dockTry = it }) { dockScale = SIZES[it].first; prefs.dockScale = dockScale } }
        item("clock") { ChoiceRow("Clock and button size", null, SIZES.map { it.second }, SIZES.indexOfFirst { it.first == topScale }, { topTry = it }) { topScale = SIZES[it].first; prefs.topScale = topScale } }
        item("theme") {
            ChoiceRow("Colour theme", null, Palette.entries.map { it.label }, Palette.entries.indexOf(Palette.current)) { Palette.current = Palette.entries[it]; prefs.palette = Palette.current.name }
        }
        item("animations") {
            ChoiceRow("Animations", "Automatic follows the device", AnimationChoice.entries.map { it.label }, AnimationChoice.entries.indexOf(Motion.choice)) { Motion.choice = AnimationChoice.entries[it]; prefs.animations = Motion.choice.name }
        }
    }
}

@Composable
private fun ChoiceRow(title: String, subtitle: String? = null, options: List<String>, selected: Int, onPreview: (Int?) -> Unit = {}, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().height(68.dp).background(Ui.Card, Shape.Container).padding(start = 22.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(278.dp)) {
            Text(title, fontSize = Type.Body, fontWeight = FontWeight.SemiBold, color = Ui.TextPrimary, maxLines = 1)
            if (subtitle != null) Text(subtitle, fontSize = Type.Detail, color = Ui.TextSecondary, maxLines = 1)
        }
        Segmented(options, selected, Modifier.weight(1f), onPreview = onPreview, onSelect = onSelect)
    }
}

/** Draws [content] for the whole screen, 1280 by 720, in a box [width] wide. */
@Composable
internal fun SmallScreen(width: Dp, content: @Composable BoxScope.() -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density * (width.value / 1280f), 1f)) {
        Box(Modifier.requiredSize(1280.dp, 720.dp), content = content)
    }
}

/** The home screen in small, drawn from the same parts, with the sizes given here. */
@Composable
private fun HomePreview(wallpaper: String, video: String?, apps: List<AppEntry>, showStats: Boolean, dockScale: Float, topScale: Float) {
    val frame = rememberVideoFrame(video)
    Box(Modifier.size(480.dp, 270.dp).clip(Shape.Container), contentAlignment = Alignment.Center) {
        SmallScreen(480.dp) {
            if (frame != null) Image(frame, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else WallpaperLayer(wallpaper)
            HomeParts(apps, showStats, dockScale, topScale)
        }
    }
}

/** Everything the home screen shows over the wallpaper, as a picture: nothing in it can be used. */
@Composable
internal fun HomeParts(apps: List<AppEntry>, showStats: Boolean, dockScale: Float, topScale: Float) {
    val now = remember { Date() }
    Box(Modifier.fillMaxSize()) {
        HomeShades()
        HomeClock(now, if (showStats) "CPU 3%   RAM 36%" else null, topScale, Modifier.align(Alignment.TopStart).padding(start = 48.dp, top = 24.dp))
        Row(Modifier.align(Alignment.TopEnd).padding(end = 48.dp, top = 34.dp + 4.dp * topScale), horizontalArrangement = Arrangement.spacedBy(14.dp * topScale)) {
            listOf(QuickIcons.Wifi, QuickIcons.Bluetooth, QuickIcons.Cast, QuickIcons.Settings, QuickIcons.Tune).forEach {
                Box(Modifier.size(56.dp * topScale).background(Ui.Glass.copy(alpha = 0.6f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(it, contentDescription = null, tint = Ui.TextPrimary, modifier = Modifier.size(28.dp * topScale))
                }
            }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 50.dp).background(Ui.Glass.copy(alpha = 0.7f), Shape.Dock).padding(16.dp * dockScale),
            horizontalArrangement = Arrangement.spacedBy(12.dp * dockScale), verticalAlignment = Alignment.CenterVertically,
        ) {
            @Composable
            fun tile(chosen: Boolean = false, content: @Composable () -> Unit) =
                Box(Modifier.size(88.dp * dockScale).background(if (chosen) Ui.Plate else Color.Transparent, Shape.Tile), contentAlignment = Alignment.Center) { content() }
            tile { Icon(QuickIcons.Apps, contentDescription = null, tint = Ui.TextPrimary, modifier = Modifier.size(40.dp * dockScale)) }
            Box(Modifier.width(1.dp).height(56.dp * dockScale).background(Color.White.copy(alpha = 0.2f)))
            apps.forEachIndexed { i, app -> tile(i == 0) { AppIcon(app, 64.dp * dockScale) } }
            if (apps.isEmpty()) tile { Icon(QuickIcons.Add, contentDescription = null, tint = Ui.TextPrimary, modifier = Modifier.size(40.dp * dockScale)) }
        }
    }
}

@Composable
private fun AppIcon(app: AppEntry, size: androidx.compose.ui.unit.Dp) =
    Image(rememberAppIcon(app) ?: remember { ImageBitmap(1, 1) }, contentDescription = null, modifier = Modifier.size(size))

// ---- Apps ----

@Composable
internal fun AppsPage(apps: List<AppEntry>, dockApps: List<AppEntry>, hidden: Set<String>, onHidden: (Set<String>) -> Unit, onArrange: () -> Unit, focus: PageFocus) {
    val hiddenApps = apps.filter { it.packageName in hidden }
    Page(Section.APPS.title, Section.APPS.blurb, focus) {
        item("dock") {
            Row(Modifier.fillMaxWidth().height(150.dp).background(Ui.Card, Shape.Container).padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    GroupTitle("Dock")
                    Text("${dockApps.size} of $MAX_DOCK places are in use", fontSize = Type.Label, color = Ui.TextSecondary)
                    Row(Modifier.padding(top = 10.dp).height(52.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) { dockApps.forEach { AppIcon(it, 52.dp) } }
                }
                PillButton("Arrange", focus.top, requester = focus.first, onClick = onArrange)
            }
        }
        item("hidden") {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp).height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                GroupTitle("Hidden apps", Modifier.weight(1f))
                if (hiddenApps.size > 1) PillButton("Show all") { onHidden(emptySet()) }
            }
        }
        if (hiddenApps.isEmpty()) item("none") { EmptyState(QuickIcons.Hide, "No hidden apps", "To hide an app, press and hold it in All apps.") }
        items(hiddenApps, key = { it.packageName }) { app ->
            RowCard(app.label, subtitle = "Hidden from All apps", leading = { AppIcon(app, 48.dp) }, trailing = { ActionTag("Show") }) { onHidden(hidden - app.packageName) }
        }
        if (hiddenApps.isNotEmpty()) item("note") { Note("To hide an app, press and hold it in All apps.") }
    }
}

// ---- Buttons ----

/** The label used in [UTILITY_BUTTONS], the name shown, and what Automatic does. */
private class QuickButton(val label: String, val name: String, val opens: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private val QUICK_BUTTONS get() = listOf(
    QuickButton("Wi-Fi Settings", "Wi-Fi", "Opens the Wi-Fi page", QuickIcons.Wifi),
    QuickButton("Bluetooth", "Bluetooth", "Opens the Bluetooth page", QuickIcons.Bluetooth),
    QuickButton("Screencast", "Screencast", "Opens the receiver app found on this device", QuickIcons.Cast),
    QuickButton("Settings", "Settings", "Opens the settings of this projector", QuickIcons.Settings),
)

@Composable
internal fun ButtonsPage(prefs: Prefs, focus: PageFocus, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val castApp = remember { SettingsLauncher.autoScreencastLabel(context) }
    Page(Section.BUTTONS.title, Section.BUTTONS.blurb, focus) {
        item("title") { GroupTitle("Buttons at the top of the home screen", Modifier.padding(bottom = 4.dp)) }
        QUICK_BUTTONS.forEachIndexed { i, b ->
            item(b.label) {
                val chosen = if (b.label == "Screencast") prefs.screencastPackage else prefs.target(b.label)
                val opens = when {
                    chosen.isNotEmpty() -> "Opens ${if (b.label == "Screencast") appLabel(context, chosen) else chosen.substringAfterLast('/')}"
                    b.label == "Screencast" -> castApp?.let { "Opens $it" } ?: "No receiver app was found on this device"
                    else -> b.opens
                }
                RowCard(
                    b.name, (if (i == 0) focus.top.focusRequester(focus.first) else Modifier).height(84.dp), opens, icon = b.icon,
                    trailing = { OpensPage(if (chosen.isEmpty()) "Automatic" else "Chosen by you") }, requester = focus.opener(b.label),
                ) { onOpen(b.label) }
            }
        }
        item("note") { InfoCard("Automatic works on most projectors. If a button opens the wrong page, choose another one and Bliss tests it at once. If your choice stops working, Automatic is used again.") }
    }
}

private fun appLabel(context: Context, pkg: String): String = try {
    val pm = context.packageManager
    @Suppress("DEPRECATION")
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
} catch (e: Exception) { pkg }

/** Chooses the page a quick button opens: automatic, typed in, or picked from the pages of an installed package. */
@Composable
internal fun TargetPage(prefs: Prefs, label: String, focus: PageFocus, onResult: (String, LaunchResult) -> Unit, onNotice: (String, Boolean) -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val button = UTILITY_BUTTONS.firstOrNull { it.label == label } ?: return
    val name = QUICK_BUTTONS.firstOrNull { it.label == label }?.name ?: label
    val current = remember { prefs.target(label) }
    var pkg by remember { mutableStateOf<String?>(null) }
    var typing by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf(current) }
    val packages by produceState<List<String>?>(null) { value = withContext(Dispatchers.IO) { targetPackages(context) } }
    val pages by produceState<List<String>?>(null, pkg) { value = null; value = pkg?.let { withContext(Dispatchers.IO) { exportedActivities(context, it) } } }

    fun save(component: String) {
        prefs.setTarget(label, component)
        onResult(name, SettingsLauncher.launch(context, button))
        onDone()
    }

    val open = pkg
    if (open != null) {
        BackHandler { pkg = null }
        val back = remember { FocusRequester() }
        LaunchedEffect(open) { withFrameNanos { }; withFrameNanos { }; runCatching { back.requestFocus() } }
        Page("$name button", "Pages of $open", focus) {
            item("back") { RowCard("Back to the packages", icon = QuickIcons.Left, requester = back) { pkg = null } }
            val list = pages
            if (list == null) item("wait") { Note("Reading the pages...") }
            else if (list.isEmpty()) item("none") { EmptyState(QuickIcons.Blocked, "No pages can be opened", "This package does not let other apps open its pages. Please choose another package.") }
            else items(list, key = { it }) { a ->
                RowCard(a.removePrefix("$open."), subtitle = a, trailing = { if (current == "$open/$a") SelectedMark() }) { save("$open/$a") }
            }
        }
        return
    }
    Page("$name button", "Choose the page that this button opens", focus) {
        item("auto") {
            RowCard("Automatic", focus.top, "Bliss finds the right page on this device", requester = focus.first, trailing = { if (current.isEmpty()) SelectedMark() }) {
                prefs.setTarget(label, "")
                onNotice("$name is set to automatic.", false)
                onDone()
            }
        }
        if (!typing) item("type") { RowCard("Enter a page", subtitle = if (current.isEmpty()) "Type a class name, or package/class" else "In use: $current", trailing = { if (current.isNotEmpty()) SelectedMark() }) { typing = true } }
        else {
            item("field") { PackageField(text) { text = it } }
            item("save") {
                RowCard("Save and test", subtitle = "Saves the page and opens it") {
                    val component = SettingsLauncher.resolveComponent(context, text)
                    if (component == null) onNotice("Unable to find an installed package for that. Please use package/class, or a class name whose package is installed.", true)
                    else save(component.flattenToString())
                }
            }
        }
        item("title") { GroupTitle("Installed packages", Modifier.padding(top = 10.dp)) }
        val list = packages
        if (list == null) item("wait") { Note("Reading the installed packages...") }
        else items(list, key = { it }) { p -> RowCard(p, trailing = { OpensPage() }) { pkg = p } }
    }
}

private fun targetPackages(context: Context): List<String> {
    val pm = context.packageManager
    val launchable = listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
        .flatMap { AppRepository.queryActivities(pm, Intent(Intent.ACTION_MAIN).addCategory(it)) }.map { it.activityInfo.packageName }
    val likely = Regex("(?i)setting|lumina|htc|wifi|bluetooth")
    val named = pm.getInstalledPackages(0).map { it.packageName }.filter { likely.containsMatchIn(it) }
    return (launchable + named).distinct().filter { it != context.packageName }.sorted()
}

private fun exportedActivities(context: Context, pkg: String): List<String> = try {
    val pm = context.packageManager
    @Suppress("DEPRECATION")
    val info = if (android.os.Build.VERSION.SDK_INT >= 33) pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(PackageManager.GET_ACTIVITIES.toLong()))
    else pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES)
    info.activities.orEmpty().filter { it.exported && it.enabled }.map { it.name }.distinct().sorted()
} catch (e: Exception) { emptyList() }

@Composable
internal fun ScreencastPage(prefs: Prefs, apps: List<AppEntry>, focus: PageFocus, onNotice: (String, Boolean) -> Unit) {
    val context = LocalContext.current
    val found = remember { SettingsLauncher.autoScreencastLabel(context) }
    var chosen by remember { mutableStateOf(prefs.screencastPackage) }
    Page("Screencast button", "Choose the app that this button opens", focus) {
        item("auto") {
            RowCard("Automatic", focus.top, if (found == null) "No receiver app was found on this device" else "Opens $found", requester = focus.first, trailing = { if (chosen.isEmpty()) SelectedMark() }) {
                chosen = ""; prefs.screencastPackage = ""
            }
        }
        item("title") { GroupTitle("Installed apps", Modifier.padding(top = 10.dp)) }
        items(apps, key = { it.packageName }) { app ->
            RowCard(app.label, subtitle = app.packageName, leading = { AppIcon(app, 48.dp) }, trailing = { if (chosen == app.packageName) SelectedMark() }) {
                chosen = app.packageName; prefs.screencastPackage = app.packageName
                onNotice("Screencast now opens ${app.label}.", false)
            }
        }
    }
}

// ---- Start-up ----

@Composable
internal fun StartupPage(prefs: Prefs, permissions: Permissions, focus: PageFocus, onPermission: (String) -> Unit, onNotice: (String, Boolean) -> Unit, onOriginal: () -> Unit) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(prefs.enabled) }
    var autoStart by remember { mutableStateOf(prefs.autoStartOnBoot) }
    var stay by remember { mutableStateOf(prefs.keepOnTop) }
    var pausedUntil by remember { mutableStateOf(prefs.pausedUntil) }
    val original = remember { prefs.stockPackage }
    val needOverlay = !permissions.overlay && (autoStart || stay)
    val needUsage = !permissions.usage && stay
    Page(Section.STARTUP.title, Section.STARTUP.blurb, focus) {
        item("all") {
            RowCard(
                if (enabled) "All automation is on" else "All automation is off", focus.top.padding(bottom = 8.dp).semantics { role = Role.Switch; toggleableState = ToggleableState(enabled) },
                when {
                    !enabled -> "Open at start-up and Return to Bliss are not active."
                    needOverlay && needUsage -> "Two permissions are still needed. Please allow them below."
                    needOverlay || needUsage -> "One permission is still needed. Please allow it below."
                    else -> "Everything it needs is allowed."
                },
                leading = {
                    val ok = enabled && !needOverlay && !needUsage
                    Box(Modifier.size(44.dp).background(if (onPlate()) Ui.OnPlate else Color.White.copy(alpha = 0.10f), CircleShape), contentAlignment = Alignment.Center) {
                        Icon(if (!enabled) QuickIcons.PauseCircle else if (ok) QuickIcons.Check else QuickIcons.Unlock, contentDescription = null, tint = if (ok) Ui.Good else Ui.Warn, modifier = Modifier.size(24.dp))
                    }
                },
                trailing = { ToggleSwitch(enabled) }, requester = focus.first, container = Ui.Raised,
            ) { enabled = !enabled; prefs.enabled = enabled; KeepHome.sync(context) }
        }
        item("boot") { ToggleRow("Open at start-up", "Opens a few seconds after the projector starts", autoStart, icon = QuickIcons.Power) { autoStart = !autoStart; prefs.autoStartOnBoot = autoStart } }
        item("stay") {
            ToggleRow("Return to Bliss", "Comes back when the original launcher appears", stay, icon = QuickIcons.Return) {
                if (!stay && original.isBlank()) onNotice("Please select the original launcher first, then switch this on.", true)
                else { stay = !stay; prefs.keepOnTop = stay; KeepHome.sync(context) }
            }
        }
        if (needOverlay) item("overlay") { AllowRow(OVERLAY, "Bliss needs this to open on its own.", onPermission) }
        if (needUsage) item("usage") { AllowRow(USAGE, "Bliss needs this to notice the original launcher.", onPermission) }
        item("original") {
            RowCard("Original launcher", subtitle = "The home app that came with this projector", icon = QuickIcons.Home, requester = focus.opener(SubPage.STOCK.name),
                trailing = { OpensPage(if (original.isEmpty()) "Not selected" else "Selected") }, onClick = onOriginal)
        }
        item("pause") {
            val paused = pausedUntil > System.currentTimeMillis()
            RowCard(
                if (paused) "End the pause" else "Pause for 10 minutes", subtitle = "Use the original launcher without being sent back", icon = QuickIcons.PauseCircle,
                trailing = { Text(if (paused) "Until ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(pausedUntil))}" else "Not paused", fontSize = Type.Lead, fontWeight = FontWeight.Medium, color = if (paused && !onPlate()) Ui.Warn else secondaryText()) },
            ) { pausedUntil = if (paused) 0L else System.currentTimeMillis() + Prefs.PAUSE_MS; prefs.pausedUntil = pausedUntil }
        }
        item("note") { Note("No other app is ever stopped. This turns itself off after 5 returns within 30 seconds.") }
    }
}

@Composable
private fun AllowRow(permission: String, why: String, onPermission: (String) -> Unit) =
    RowCard("Allow $permission", Modifier.padding(start = 24.dp), why, icon = QuickIcons.Unlock, trailing = { ActionTag("Allow") }) { onPermission(permission) }

@Composable
internal fun OriginalLauncherPage(prefs: Prefs, focus: PageFocus, onNotice: (String, Boolean) -> Unit) {
    val context = LocalContext.current
    var saved by remember { mutableStateOf(prefs.stockPackage) }
    var text by remember { mutableStateOf(saved) }
    var typing by remember { mutableStateOf(false) }
    val found = remember {
        AppRepository.queryActivities(context.packageManager, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
            .map { it.activityInfo.packageName }.distinct().filter { !KeepHome.isProtected(context, it) }
    }
    val list = (found + saved).filter { it.isNotEmpty() }.distinct()
    fun save(value: String): Boolean {
        val pkg = value.trim()
        if (pkg.isNotEmpty() && KeepHome.isProtected(context, pkg)) {
            onNotice("$pkg belongs to the system or to this launcher, so it cannot be selected.", true)
            return false
        }
        prefs.stockPackage = pkg; saved = pkg; text = pkg
        onNotice(if (pkg.isEmpty()) "No original launcher is selected now." else "The original launcher is set to ${appLabel(context, pkg)}.", false)
        return true
    }
    Page("Original launcher", "The home app that Bliss takes over from", focus) {
        if (list.isEmpty()) item("none") { EmptyState(QuickIcons.Home, "No other home app was found", "Please enter the package of the original launcher below.") }
        list.forEachIndexed { i, pkg ->
            item(pkg) {
                RowCard(appLabel(context, pkg), if (i == 0) focus.top else Modifier, pkg, requester = if (i == 0) focus.first else null, trailing = { if (pkg == saved) SelectedMark() }) { save(pkg) }
            }
        }
        if (!typing) item("type") { RowCard("Enter a package", subtitle = "For a launcher that was not found", requester = if (list.isEmpty()) focus.first else null) { typing = true } }
        else {
            item("field") { PackageField(text) { text = it } }
            item("save") { RowCard("Save", subtitle = if (text.isBlank()) "Clears the selection" else "Saves ${text.trim()}") { if (save(text)) typing = false } }
        }
    }
}

// ---- About ----

@Composable
internal fun AboutPage(permissions: Permissions, focus: PageFocus, onResult: (String, LaunchResult) -> Unit, onOpen: (SubPage) -> Unit) {
    val context = LocalContext.current
    val version = remember { runCatching { @Suppress("DEPRECATION") context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty() }
    fun system(label: String) { UTILITY_BUTTONS.firstOrNull { it.label == label }?.let { onResult(label, SettingsLauncher.launch(context, it)) } }
    Page(Section.ABOUT.title, Section.ABOUT.blurb, focus, spacing = 6) {
        item("brand") {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp).height(88.dp).background(Ui.Raised, Shape.Container).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                BrandMark(56)
                Column(Modifier.padding(start = 18.dp)) {
                    GroupTitle("Bliss Launcher")
                    Text("Version $version", fontSize = Type.Label, color = Ui.TextSecondary)
                }
            }
        }
        item("permissions") {
            val missing = listOfNotNull(OVERLAY.takeIf { !permissions.overlay }, USAGE.takeIf { !permissions.usage }, NEARBY.takeIf { !permissions.nearby }, NOTIFICATIONS.takeIf { !permissions.notifications })
            RowCard("Permissions", focus.top.focusRequester(focus.first), when (missing.size) { 0 -> "Everything is allowed"; 1 -> "${missing[0]}: not allowed yet"; else -> "${missing.size} are not allowed yet" },
                icon = QuickIcons.Lock, requester = focus.opener(SubPage.PERMISSIONS.name), trailing = { OpensPage("${permissions.allowed} of 4 allowed") }) { onOpen(SubPage.PERMISSIONS) }
        }
        item("diagnostics") { RowCard("Diagnostics", subtitle = "Technical details for solving problems", icon = QuickIcons.Chart, requester = focus.opener(SubPage.DIAGNOSTICS.name), trailing = { OpensPage() }) { onOpen(SubPage.DIAGNOSTICS) } }
        item("pages") { GroupTitle("Projector pages", Modifier.padding(top = 6.dp)) }
        item("device") { RowCard("About this projector", subtitle = "Model, version and status", icon = QuickIcons.Device, trailing = { OpensPage() }) { system("About Device") } }
        item("unknown") { RowCard("Install unknown apps", subtitle = "Choose which apps may install others", icon = QuickIcons.Download, trailing = { OpensPage() }) { system("Install Unknown Apps") } }
        item("developer") { RowCard("Developer options", subtitle = "USB debugging and build options", icon = QuickIcons.Code, trailing = { OpensPage() }) { system("Developer Options") } }
    }
}

@Composable
internal fun PermissionsPage(p: Permissions, focus: PageFocus, onOpen: (String) -> Unit) {
    val rows = listOf(
        Triple(OVERLAY, "Lets Bliss open on its own", p.overlay),
        Triple(USAGE, "Lets Bliss notice the original launcher and sort by recent use", p.usage),
        Triple(NEARBY, "Shows on the home screen when a Bluetooth device is connected", p.nearby),
        Triple(NOTIFICATIONS, "Shows the notification that Android requires for Return to Bliss", p.notifications),
    )
    Page("Permissions", "${p.allowed} of 4 are allowed", focus) {
        rows.forEachIndexed { i, (name, why, ok) ->
            item(name) {
                RowCard(name, if (i == 0) focus.top else Modifier, why, requester = if (i == 0) focus.first else null, trailing = {
                    if (!ok) ActionTag("Allow") else Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Allowed", fontSize = Type.Lead, fontWeight = FontWeight.Medium, color = if (onPlate()) Ui.OnPlate else Ui.Good)
                        Icon(QuickIcons.Check, contentDescription = null, tint = if (onPlate()) Ui.OnPlate else Ui.Good, modifier = Modifier.padding(start = 10.dp).size(24.dp))
                    }
                }) { onOpen(name) }
            }
        }
        item("note") { Note("The page of Android opens. What you change there is shown here when you come back.") }
    }
}

@Composable
internal fun DiagnosticsPage(focus: PageFocus) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val lines by produceState<List<String>?>(null, tick) { value = null; value = withContext(Dispatchers.IO) { collectDebugLines(context) } }
    Page("Diagnostics", "Technical details for solving problems", focus, spacing = 2) {
        item("refresh") { RowCard("Refresh", focus.top.padding(bottom = 8.dp), if (lines == null) "Reading..." else "Read the details again", requester = focus.first) { tick++ } }
        items(lines.orEmpty()) { line -> if (line.startsWith("# ")) GroupTitle(line.removePrefix("# "), Modifier.padding(top = 12.dp, bottom = 4.dp)) else MonoLine(line) }
    }
}

/** Focusable, so the remote can scroll through the list. */
@Composable
private fun MonoLine(text: String) {
    var focused by remember { mutableStateOf(false) }
    Text(
        text, fontFamily = FontFamily.Monospace, fontSize = Type.Detail, color = Ui.TextPrimary,
        modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.focusable()
            .background(if (focused) Ui.Raised else Color.Transparent, Shape.Control).padding(horizontal = 14.dp, vertical = 4.dp),
    )
}

@Composable
private fun PackageField(value: String, onChange: (String) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { requester.requestFocus() } }
    BasicTextField(
        value = value, onValueChange = onChange, singleLine = true,
        textStyle = TextStyle(color = Ui.TextPrimary, fontSize = Type.Lead, fontFamily = FontFamily.Monospace),
        cursorBrush = SolidColor(Ui.Accent),
        modifier = Modifier.fillMaxWidth().focusRequester(requester).onFocusChanged { focused = it.isFocused }
            .background(Ui.Card, Shape.Container).border(if (focused) 3.dp else 1.dp, if (focused) Ui.Plate else Ui.Line, Shape.Container).padding(horizontal = 22.dp, vertical = 20.dp),
    )
}
