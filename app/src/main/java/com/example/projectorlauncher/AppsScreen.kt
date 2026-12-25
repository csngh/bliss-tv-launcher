@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package com.example.projectorlauncher

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.ui.focus.focusProperties
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import android.app.usage.UsageStatsManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** When each package was last in front, over the past 30 days. Empty without Usage access. */
private fun lastUsed(context: Context): Map<String, Long> = try {
    val now = System.currentTimeMillis()
    (context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager)
        .queryAndAggregateUsageStats(now - 30L * 24 * 60 * 60 * 1000, now).mapValues { it.value.lastTimeUsed }
} catch (e: Exception) { emptyMap() }

/** The apps in the chosen order: A to Z as they come, or the last used first with the rest after them. */
@Composable
internal fun rememberSortedApps(apps: List<AppEntry>, byRecent: Boolean): List<AppEntry> {
    val context = LocalContext.current.applicationContext
    val resumed = rememberIsResumed()
    val used by produceState<Map<String, Long>>(emptyMap(), byRecent, resumed) {
        if (byRecent && resumed) value = withContext(Dispatchers.IO) { lastUsed(context) }
    }
    return remember(apps, byRecent, used) { if (byRecent) apps.sortedByDescending { used[it.packageName] ?: 0L } else apps }
}

/** Matches at the start of a word come first, then matches anywhere in the name. */
internal fun searchApps(apps: List<AppEntry>, query: String): List<AppEntry> {
    val q = query.trim()
    if (q.isEmpty()) return apps
    val (start, rest) = apps.filter { it.label.contains(q, ignoreCase = true) }
        .partition { a -> a.label.split(' ', '-', '.').any { it.startsWith(q, ignoreCase = true) } || a.label.startsWith(q, ignoreCase = true) }
    return start + rest
}

/** Softens and darkens the wallpaper behind All apps, so the names stay readable. The video itself, if there is one, lies below. */
@Composable
internal fun QuietBackdrop(wallpaper: String, video: Boolean) {
    if (video) Box(Modifier.fillMaxSize().background(Ui.Night.copy(alpha = 0.72f)))
    else {
        val low = LowMem.isLow(LocalContext.current)
        // Below Android 12 blur does nothing, and the darker shade does the work alone.
        WallpaperLayer(wallpaper, if (low) Modifier.fillMaxSize() else Modifier.fillMaxSize().blur(26.dp))
        Box(Modifier.fillMaxSize().background(Ui.Night.copy(alpha = if (low || android.os.Build.VERSION.SDK_INT < 31) 0.76f else 0.64f)))
    }
}

/** Every app in a large grid, with search and two orders. Back returns home. */
@Composable
internal fun AllAppsScreen(
    apps: List<AppEntry>, wallpaper: String, video: Boolean, menuOpen: Boolean,
    byRecent: Boolean, onByRecent: (Boolean) -> Unit,
    onOpenApp: (AppEntry) -> Unit, onAppMenu: (AppEntry, Rect) -> Unit, onClose: () -> Unit,
) {
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val first = remember { FocusRequester() }
    val searchButton = remember { FocusRequester() }
    val field = remember { FocusRequester() }
    val back = remember { FocusRequester() }
    val sorted = rememberSortedApps(apps, byRecent)
    val shown = remember(sorted, searching, query) { if (searching) searchApps(sorted, query) else sorted }
    var hadApps by remember { mutableStateOf(false) }
    LaunchedEffect(apps.isNotEmpty()) {
        if (apps.isNotEmpty() && !searching) {
            androidx.compose.runtime.withFrameNanos { }
            runCatching { first.requestFocus() }
        } else if (hadApps && !searching) runCatching { searchButton.requestFocus() }      // the last app was hidden or removed
        hadApps = apps.isNotEmpty()
    }
    var button by remember { mutableStateOf(Rect.Zero) }      // where the Search button is, for the field that opens from it
    var fieldLeft by remember { mutableFloatStateOf(0f) }
    val closeSearch = { searching = false; query = "" }
    var wasSearching by remember { mutableStateOf(false) }
    LaunchedEffect(searching) {
        androidx.compose.runtime.withFrameNanos { }
        if (searching) runCatching { field.requestFocus() } else if (wasSearching) runCatching { searchButton.requestFocus() }
        wasSearching = searching
    }
    BackHandler(enabled = searching, onBack = closeSearch)

    Box(Modifier.fillMaxSize()) {
        QuietBackdrop(wallpaper, video)
        Column(Modifier.fillMaxSize().padding(start = 40.dp, end = 40.dp, top = 40.dp, bottom = 36.dp)) {
            if (searching) {
                val open = entrance(Motion.Quick)
                val low = LowMem.isLow(LocalContext.current)
                // Taller than its place, and drawn over the edges of it, so the apps below neither move nor change size.
                Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                BackButton(Modifier.padding(end = 16.dp).focusRequester(back), onWallpaper = true, onClick = closeSearch)
                SearchField(query, shown.size, field, onQuery = { query = it }, onDone = { runCatching { first.requestFocus() } }, onLeave = { runCatching { back.requestFocus() } }, Modifier.weight(1f).onGloballyPositioned { fieldLeft = it.boundsInRoot().left }.graphicsLayer {
                    // The field widens from where the Search button was.
                    val t = open.value
                    alpha = (t * 2.5f).coerceAtMost(1f)
                    if (!low && t < 1f && button.width > 0f) {
                        val l = (button.left - fieldLeft) * (1f - t); val r = (button.right - fieldLeft) + (size.width - (button.right - fieldLeft)) * t
                        val over = (68.dp.toPx() - size.height).coerceAtLeast(0f) / 2f      // how far the field reaches past its place
                        val inset = (size.height - button.height).coerceAtLeast(0f) / 2f * (1f - t) - over * t
                        clip = true
                        shape = GenericShape { s, _ -> val h = s.height - inset * 2; addRoundRect(RoundRect(l, inset, r, s.height - inset, CornerRadius(h / 2))) }
                    }
                })
                }
            }
            else Row(Modifier.fillMaxWidth().fadeIn(skip = !wasSearching).height(48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                BackButton(Modifier.padding(end = 16.dp), onWallpaper = true, onClick = onClose)
                Text("All apps", fontSize = Type.Screen, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
                Text("${apps.size}", fontSize = Type.Date, fontWeight = FontWeight.Medium, color = Ui.TextSecondary, modifier = Modifier.padding(start = 16.dp).weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton("Search", Modifier.onGloballyPositioned { button = it.boundsInRoot() }, icon = QuickIcons.Search, onWallpaper = true, requester = searchButton) { searching = true }
                    PillButton("A to Z", selected = !byRecent, onWallpaper = true) { onByRecent(false) }
                    PillButton("Recently used", selected = byRecent, onWallpaper = true) { onByRecent(true) }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(top = 16.dp)) {
                if (shown.isEmpty()) {
                    EmptyState(
                        if (searching) QuickIcons.Search else QuickIcons.Apps,
                        if (searching) "No app matches \"${query.trim()}\"" else "No apps to show",
                        if (searching) "Please try a shorter name." else "Hidden apps can be restored in Settings, Apps.",
                        Modifier.padding(horizontal = 8.dp),
                    )
                } else PagedAppGrid(shown, first, if (searching) field else searchButton, menuOpen, onOpenApp, onAppMenu, Modifier.fillMaxSize())
            }
        }
        Foot()
    }
}

@Composable
private fun SearchField(query: String, count: Int, requester: FocusRequester, onQuery: (String) -> Unit, onDone: () -> Unit, onLeave: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    var value by remember { mutableStateOf(TextFieldValue(query)) }      // holds the cursor as well as the text
    val keyboard = LocalSoftwareKeyboardController.current
    val text = if (focused) Ui.OnPlate else Ui.TextPrimary
    Row(
        modifier.requiredHeight(68.dp).background(if (focused) Ui.Plate else Color.White.copy(alpha = 0.12f), Shape.Pill).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(QuickIcons.Search, contentDescription = null, tint = text, modifier = Modifier.size(28.dp))
        BasicTextField(
            value = value, onValueChange = { value = it; if (it.text != query) onQuery(it.text) }, singleLine = true,
            textStyle = BaseText.copy(color = text, fontSize = Type.Title, fontWeight = FontWeight.SemiBold),
            cursorBrush = SolidColor(text),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); onDone() }),
            modifier = Modifier.weight(1f).padding(horizontal = 16.dp).focusRequester(requester).onFocusChanged { focused = it.isFocused }
                .onPreviewKeyEvent { e ->
                    when (e.key) {
                        Key.DirectionDown -> { if (e.type == KeyEventType.KeyDown) onDone(); true }
                        // Left moves the cursor, and from the start of the text it reaches the back button.
                        Key.DirectionLeft -> (value.selection.max == 0).also { if (it && e.type == KeyEventType.KeyDown) onLeave() }
                        Key.DirectionCenter -> { if (e.type == KeyEventType.KeyUp) keyboard?.show(); true }
                        else -> false
                    }
                },
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text("Type the name of an app", fontSize = Type.Group, color = if (focused) Ui.OnPlateSecondary else Ui.TextSecondary)
                    inner()
                }
            },
        )
        Text(if (count == 1) "1 app" else "$count apps", fontSize = Type.Lead, fontWeight = FontWeight.Medium, color = if (focused) Ui.OnPlateSecondary else Ui.TextSecondary)
    }
}

/**
 * Sizes the tiles so a whole number of columns and rows exactly fills the space, so no row is ever cut in half.
 * Scrolling moves in whole rows only: the wheel steps one row, and a drag or a focus move that ends between
 * rows snaps to the nearest one.
 */
@OptIn(kotlinx.coroutines.FlowPreview::class)
@Composable
internal fun PagedAppGrid(apps: List<AppEntry>, first: FocusRequester, above: FocusRequester, menuOpen: Boolean, onOpenApp: (AppEntry) -> Unit, onAppMenu: (AppEntry, Rect) -> Unit, modifier: Modifier) {
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    // When the app menu closes, focus returns to the tile it was opened from (not to the header).
    val requesters = remember { HashMap<String, FocusRequester>() }
    var menuFrom by remember { mutableStateOf<String?>(null) }
    // The tile under the highlight, and its place. If that app is hidden or uninstalled, the app now in its place takes over.
    val current by rememberUpdatedState(apps)
    var focusedApp by remember { mutableStateOf<String?>(null) }
    var focusedIndex by remember { mutableIntStateOf(0) }
    suspend fun focusPlace(index: Int) {
        val i = index.coerceAtMost(current.lastIndex)
        if (i < 0) return
        androidx.compose.runtime.withFrameNanos { }
        if (gridState.layoutInfo.visibleItemsInfo.none { it.index == i }) gridState.scrollToItem(i)
        runCatching { requesters[current[i].packageName]?.requestFocus() }
    }
    LaunchedEffect(menuOpen) {
        if (!menuOpen) menuFrom?.let { pkg ->
            menuFrom = null
            kotlinx.coroutines.delay(60)
            if (current.any { it.packageName == pkg }) runCatching { requesters[pkg]?.requestFocus() } else focusPlace(focusedIndex)
        }
    }
    LaunchedEffect(apps) {
        val pkg = focusedApp
        if (!menuOpen && pkg != null && apps.none { it.packageName == pkg }) focusPlace(focusedIndex)
    }
    BoxWithConstraints(modifier, contentAlignment = Alignment.TopCenter) {
        val gap = 8.dp
        val edge = 8.dp            // room inside the grid for the enlarged, outlined tile on every side
        val cols = 6
        val tileW = (maxWidth - edge * 2 - gap * (cols - 1)) / cols
        val availH = maxHeight - edge * 2
        val rows = 3
        val tileH = (availH - gap * (rows - 1)) / rows
        val viewportH = tileH * rows + gap * (rows - 1) + edge * 2
        val totalRows = (apps.size + cols - 1) / cols
        val maxTopRow = (totalRows - rows).coerceAtLeast(0)
        val strideDp = tileH + gap
        val stridePx = with(androidx.compose.ui.platform.LocalDensity.current) { strideDp.toPx() }

        fun currentTopRow(): Int {
            val r = gridState.firstVisibleItemIndex / cols
            return (if (gridState.firstVisibleItemScrollOffset > stridePx / 2f) r + 1 else r).coerceIn(0, maxTopRow)
        }
        // Whenever the position rests between rows (after a drag, a flick or a focus move), settle on a whole row.
        LaunchedEffect(gridState, cols, maxTopRow, stridePx) {
            snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
                .debounce(180)
                .collect { (index, offset) ->
                    if (offset != 0 || index % cols != 0) moving { gridState.animateScrollToItem(currentTopRow() * cols) }
                }
        }
        // Up and down move by whole rows: scroll first (when the target row is off screen), then focus the tile.
        // Left to the focus search, a row that is not composed yet is skipped and focus jumps to the header.
        var moveJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
        fun moveRow(from: Int, dir: Int): Boolean {
            val lastRow = totalRows - 1
            val row = from / cols
            val target = row + dir
            if (target < 0 || target > lastRow) return false      // first row: let focus leave for the header
            val targetIndex = minOf(target * cols + from % cols, apps.size - 1)
            val top = currentTopRow()
            val newTop = when {
                target < top -> target
                target > top + rows - 1 -> (target - rows + 1).coerceIn(0, maxTopRow)
                else -> null
            }
            moveJob?.cancel()
            if (newTop == null) {
                // The target row is already on screen: move focus in the same frame, with no coroutine hop.
                runCatching { requesters[apps[targetIndex].packageName]?.requestFocus() }
                return true
            }
            moveJob = scope.launch {
                moving { gridState.animateScrollToItem(newTop * cols) }
                runCatching { requesters[apps[targetIndex].packageName]?.requestFocus() }
            }
            return true
        }
        val spec = remember(stridePx) { minimalBringIntoView(slackPx = stridePx * 0.2f) }
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides spec) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(cols),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(gap),
            contentPadding = PaddingValues(horizontal = edge, vertical = edge),
            modifier = Modifier.fillMaxWidth().height(viewportH)
                .mouseScroll(gridState, onWheel = { dir ->
                    scope.launch { moving { gridState.animateScrollToItem((currentTopRow() + dir).coerceIn(0, maxTopRow) * cols) } }
                }),
        ) {
            gridItemsIndexed(apps, key = { _, app -> app.packageName }) { index, app ->
                GridTile(app, tileH, requesters.getOrPut(app.packageName) { FocusRequester() }, onLongClick = { bounds -> menuFrom = app.packageName; onAppMenu(app, bounds) },
                    keys = (if (index == 0) Modifier.focusRequester(first) else Modifier)
                        // Up from the first tiles goes to Search; the back button above them is for a mouse or a finger.
                        .then(if (index < cols - 2) Modifier.focusProperties { up = above } else Modifier).onFocusChanged {
                        if (it.isFocused) { focusedApp = app.packageName; focusedIndex = index }
                        // Moving away forgets the tile; losing it because the app is gone does not.
                        else if (focusedApp == app.packageName && current.any { a -> a.packageName == app.packageName }) focusedApp = null
                    }.onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) false
                        else when (e.key) {
                            Key.DirectionUp -> moveRow(index, -1)
                            Key.DirectionDown -> moveRow(index, 1)
                            else -> false
                        }
                    }) { onOpenApp(app) }
            }
        }
        }
    }
}

@Composable
private fun GridTile(app: AppEntry, height: Dp, requester: FocusRequester?, onLongClick: (Rect) -> Unit, keys: Modifier = Modifier, onClick: () -> Unit) {
    var bounds by remember { mutableStateOf(Rect.Zero) }
    Plate(
        onClick, Modifier.fillMaxWidth().height(height).onGloballyPositioned { bounds = it.boundsInRoot() }.then(keys), requester,
        onLongClick = { onLongClick(bounds) }, shape = Shape.Tile, focusedScale = 1.04f,
    ) { AppTileContent(app, height) }
}

@Composable
internal fun AppTileContent(app: AppEntry, height: Dp) {
    Column(Modifier.fillMaxSize().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Image(rememberAppIcon(app) ?: ImageBitmap(1, 1), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.weight(1f, fill = false).heightIn(max = height * 0.54f).aspectRatio(1f))
        Text(
            app.label, modifier = Modifier.padding(top = 10.dp), fontSize = Type.Lead, fontWeight = if (onPlate()) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}

/** One entry of the app menu. */
internal class MenuItem(val icon: ImageVector, val title: String, val subtitle: String, val onClick: () -> Unit)

/** Options for one app, opened beside the tile at [anchor] (in pixels) while the rest of the screen dims. */
@Composable
internal fun AppMenu(app: AppEntry, anchor: Rect, items: List<MenuItem>, progress: () -> Float = { 1f }, closing: Boolean = false, onDismiss: () -> Unit) {
    BackHandler(enabled = !closing, onBack = onDismiss)
    val live by rememberUpdatedState(!closing)
    val firstRow = remember { FocusRequester() }
    // Opened by holding select: ignore the rest of that press so it cannot activate a row.
    remember { SelectKey.swallowUntilRelease(); true }
    LaunchedEffect(Unit) { runCatching { firstRow.requestFocus() } }
    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = progress() }.background(Ui.Deep.copy(alpha = 0.62f)).pointerInput(Unit) { detectTapGestures { if (live) onDismiss() } }) {
        val density = LocalDensity.current
        val width = 424.dp
        val height = 92.dp + 74.dp * items.size + 6.dp
        val left = with(density) { anchor.left.toDp() }; val right = with(density) { anchor.right.toDp() }
        val top = with(density) { anchor.top.toDp() }; val bottom = with(density) { anchor.bottom.toDp() }
        val low = top > maxHeight * 0.6f && height + 24.dp < top      // a dock app: the menu goes above it
        val x = when {
            low -> (left + right) / 2 - width / 2
            right + 12.dp + width + 16.dp <= maxWidth -> right + 12.dp
            else -> left - 12.dp - width
        }.coerceIn(16.dp, maxWidth - width - 16.dp)
        val y = (if (low) top - 16.dp - height else top + 8.dp).coerceIn(16.dp, (maxHeight - height - 40.dp).coerceAtLeast(16.dp))
        // The menu grows out of its app: the point nearest to it stays where it is.
        val origin = TransformOrigin((((left + right) / 2 - x) / width).coerceIn(0f, 1f), (((top + bottom) / 2 - y) / height).coerceIn(0f, 1f))
        // The app itself stays bright, so it is clear which one the menu belongs to.
        Box(Modifier.offset(left, top).size(right - left, bottom - top).background(Ui.Plate, Shape.Tile), contentAlignment = Alignment.Center) {
            if (low) Image(rememberAppIcon(app) ?: ImageBitmap(1, 1), contentDescription = null, modifier = Modifier.fillMaxSize(0.76f))
            else androidx.compose.runtime.CompositionLocalProvider(androidx.tv.material3.LocalContentColor provides Ui.OnPlate) { AppTileContent(app, bottom - top) }
        }
        Column(
            Modifier.offset(x, y).grow(progress, 0.7f, origin).width(width).then(if (closing) Modifier else Modifier.trapFocus()).background(Ui.Card, Shape.Sheet).border(1.dp, Ui.Line, Shape.Sheet).pointerInput(Unit) { detectTapGestures { } }
                .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(Modifier.height(86.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(rememberAppIcon(app) ?: ImageBitmap(1, 1), contentDescription = null, modifier = Modifier.size(52.dp))
                Text(app.label, fontSize = Type.Title, fontWeight = FontWeight.Bold, color = Ui.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 16.dp))
            }
            items.forEachIndexed { i, item ->
                Plate({ if (live) { onDismiss(); item.onClick() } }, Modifier.fillMaxWidth().height(68.dp), if (i == 0) firstRow else null) {
                    Row(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(item.icon, contentDescription = null, modifier = Modifier.size(28.dp))
                        Column(Modifier.padding(start = 16.dp)) {
                            Text(item.title, fontSize = Type.Body, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text(item.subtitle, fontSize = Type.Detail, color = secondaryText(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        Foot()
    }
}
