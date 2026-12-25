package com.example.projectorlauncher

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** One wallpaper as shown in the full-screen preview: a video address, or a picture or colour key. */
internal class WallpaperChoice(val name: String, val video: String?, val key: String)

/** Why a video cannot be used: a few words for the gallery, and a full sentence for the message. */
internal class Blocked(val short: String, val sentence: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

/** The videos and pictures on offer and what is chosen, shared by the gallery, the video list and Playback. */
internal class WallpaperState(private val context: Context, private val prefs: Prefs) {
    var videosOn by mutableStateOf(prefs.videoEnabled); private set
    var selected by mutableStateOf(prefs.videoSources); private set
    var folder by mutableStateOf(prefs.videoFolder); private set
    var only60 by mutableStateOf(prefs.videoOnly60); private set
    /** Null while the folder is being read. */
    var videos by mutableStateOf<List<VideoItem>?>(null)
    var pictures by mutableStateOf<List<File>>(emptyList())
    /** 0 usable, 1 selected, 2 all, with the usable ones first. */
    var filter by mutableStateOf(2)
    var tick by mutableIntStateOf(0)
    var changeFolder: () -> Unit = {}
    var addPicture: () -> Unit = {}
    var useStill: (String) -> Unit = {}
    var explain: (Blocked) -> Unit = {}

    /** True when the home screen shows video now. */
    val playing get() = videosOn && selected.isNotEmpty()
    val folderBlocked get() = folder.isNotEmpty() && !VideoLibrary.hasPermission(context)
    val folderLabel get() = VideoLibrary.folderLabel(context, folder)

    /** Why this video cannot be used, or null. [limit] asks the same as if only videos of 60 fps and above were allowed. */
    fun blocked(v: VideoItem, limit: Boolean = only60): Blocked? {
        val seconds = (v.durationMs + 500) / 1000
        val size = "${v.width}x${v.height}"
        return when {
            v.unreadable -> Blocked("Unable to read this file", "Unable to read this video. Please choose another one.", QuickIcons.Blocked)
            v.tooLong -> Blocked("Too long: $seconds seconds", "This video lasts $seconds seconds. Please choose one of ${VideoLibrary.MAX_MS / 1000} seconds or less.", QuickIcons.TooLong)
            v.needsCrop && !VideoCrop.ENABLED ->
                if (v.width <= v.height) Blocked("Not landscape", "This video is $size, which is not landscape. Please choose a 16:9 landscape video.", QuickIcons.Blocked)
                else Blocked("Not 16:9: $size", "This video is $size, which is not 16:9. Please choose a video such as 1920x1080.", QuickIcons.Blocked)
            !v.playable -> Blocked("Too large: $size", "This device cannot play a video of $size. Please choose a smaller one.", QuickIcons.Blocked)
            limit && !v.is60 -> Blocked("Below 60 fps", "This video runs at ${"%.0f".format(v.fps)} fps, and only videos of 60 fps and above are allowed now. This can be changed in Playback.", QuickIcons.Blocked)
            else -> null
        }
    }

    val usable get() = videos.orEmpty().filter { blocked(it) == null }

    /** The video chosen or let go last, until the gallery has moved along with it. */
    var moved: String? = null

    /** The videos to list, the chosen ones first and in the order they play. When nothing is usable, every file is shown with its reason instead of an empty list. */
    fun shown(): List<VideoItem> {
        val all = videos.orEmpty()
        val list = when (filter) {
            0 -> usable.ifEmpty { all }
            1 -> all.filter { it.key in selected }
            else -> all
        }
        val order = selected.withIndex().associate { (i, key) -> key to i }
        return list.sortedBy { order[it.key] ?: if (blocked(it) == null) order.size else order.size + 1 }
    }

    fun setVideos(on: Boolean) { videosOn = on; prefs.videoEnabled = on }
    fun select(keys: List<String>) { selected = keys.distinct(); prefs.videoSources = selected }

    /** OK on a video: use it, or stop using it. While videos are off, OK on a chosen one switches them on again. */
    fun toggle(v: VideoItem) {
        moved = v.key
        if (v.key in selected && videosOn) select(selected - v.key)
        else { select(selected + v.key); setVideos(true) }
    }

    /** OK on this video asks first which part of it is visible. */
    fun asksForPart(v: VideoItem) = v.needsCrop && v.key !in selected
    fun use(v: VideoItem, part: VideoPart) { moved = v.key; VideoParts.set(context, v.key, part); select(selected + v.key); setVideos(true) }

    fun limitTo60(on: Boolean) { only60 = on; prefs.videoOnly60 = on; prune() }

    fun useFolder(value: String) {
        if (value == folder) { tick++; return }
        folder = value; prefs.videoFolder = value
        select(emptyList()); videos = null; tick++
    }

    /** Drops chosen videos that can no longer be used. A folder that cannot be read just now says nothing about them. */
    fun prune() {
        val all = videos ?: return
        if (all.isEmpty() || folderBlocked) return
        val ok = usable.map { it.key }.toSet()
        if (selected.any { it !in ok }) select(selected.filter { it in ok })
    }
}

@Composable
internal fun rememberWallpaperState(prefs: Prefs, wallpaper: String, active: Boolean, refresh: Int, onWallpaper: (String) -> Unit, onNotice: (String, Boolean) -> Unit): WallpaperState {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember { WallpaperState(context.applicationContext, prefs) }
    val still by rememberUpdatedState(onWallpaper)
    val notice by rememberUpdatedState(onNotice)

    LaunchedEffect(active, state.folder, state.tick, refresh) {
        if (!active) return@LaunchedEffect
        state.pictures = withContext(Dispatchers.IO) { Wallpapers.files(context) }
        state.videos = withContext(Dispatchers.IO) { if (state.folderBlocked) emptyList() else VideoLibrary.scan(context, state.folder) }
        state.prune()
    }

    // The folder is chosen in the file manager of the device, so this app holds no folder list of its own.
    fun useFolder(path: String) { state.useFolder("media:$path"); notice("The video folder is set to $path.", false) }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val path = uri?.let { VideoLibrary.treeToPath(it) }
        when {
            uri == null -> notice("No folder was selected.", true)
            path == null -> notice("Unable to use that location. Please select a folder on the device or on a USB drive.", true)
            else -> useFolder(path)
        }
    }
    // Devices without a folder picker: choosing any video selects its folder.
    val videoPicker = rememberLauncherForActivityResult(remember { PickFile("video/*") }) { uri ->
        val path = uri?.let { VideoLibrary.fileToFolder(context, it) }
        when {
            uri == null -> notice("No video was selected.", true)
            path == null -> notice("Unable to find the folder of that video. Please try another file manager.", true)
            else -> useFolder(path)
        }
    }
    fun pickFolder() {
        try {
            if (VideoLibrary.hasFolderPicker(context)) folderPicker.launch(null)
            else {
                notice("This device has no folder picker. Please select any video inside the folder you want.", false)
                videoPicker.launch(Unit)
            }
        } catch (e: Exception) { notice("Unable to open a file manager on this device. Please install one.", true) }
    }
    val videoAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) pickFolder() else notice("Without access to videos, only the folder of Bliss can be used.", true)
    }
    val picturePicker = rememberLauncherForActivityResult(remember { PickFile("image/*") }) { uri ->
        if (uri == null) notice("No picture was selected.", true)
        else scope.launch {
            val key = withContext(Dispatchers.IO) { Wallpapers.add(context, uri) }
            if (key == null) notice("Unable to use that file. Please choose a JPG, PNG or WebP picture.", true)
            else { state.tick++; state.useStill(key) }
        }
    }
    state.changeFolder = { if (VideoLibrary.hasPermission(context)) pickFolder() else videoAccess.launch(VideoLibrary.permission) }
    state.addPicture = {
        try { picturePicker.launch(Unit) } catch (e: Exception) {
            notice("This device has no file manager. Please copy pictures into ${Wallpapers.dir(context)?.path ?: "the folder of Bliss"} instead.", true)
        }
    }
    state.explain = { notice(it.sentence, true) }
    state.useStill = { key -> state.setVideos(false); still(key) }
    return state
}

@Composable
internal fun WallpaperPage(walls: WallpaperState, wallpaper: String, focus: PageFocus, onOpen: (SubPage) -> Unit, onPreview: (WallpaperChoice, String) -> Unit, onCrop: (VideoItem) -> Unit) {
    val blurb = when {
        walls.playing && walls.selected.size == 1 -> "One video plays"
        walls.playing -> "${walls.selected.size} videos play in turn"
        else -> "${stillName(walls, wallpaper)} is in use"
    }
    Page(Section.WALLPAPER.title, blurb, focus, spacing = 10) {
        item("head") {
            Row(Modifier.fillMaxWidth().height(44.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                GroupTitle("Videos", Modifier.weight(1f))
                if (walls.selected.isNotEmpty()) PillButton(if (walls.videosOn) "Videos on" else "Videos off", focus.top, icon = if (walls.videosOn) QuickIcons.Play else QuickIcons.Pause, selected = walls.videosOn) { walls.setVideos(!walls.videosOn) }
                PillButton("Change folder", focus.top, icon = QuickIcons.Folder, requester = focus.first) { walls.changeFolder() }
                PillButton("Playback", focus.top, icon = QuickIcons.Tune, requester = focus.opener(SubPage.PLAYBACK.name)) { onOpen(SubPage.PLAYBACK) }
                PillButton("More", focus.top, requester = focus.opener(SubPage.VIDEOS.name)) { onOpen(SubPage.VIDEOS) }
            }
        }
        item("videos") {
            val all = walls.videos
            val list = walls.shown()
            when {
                all == null -> EmptyState(QuickIcons.Movie, "Reading videos", walls.folderLabel)
                walls.folderBlocked -> EmptyState(QuickIcons.Lock, "Access to videos is not allowed", "Please select Change folder and allow access.")
                all.isEmpty() -> EmptyState(QuickIcons.Movie, "No videos yet", if (VideoCrop.ENABLED) "Choose a folder that holds videos of 2 minutes or less." else "Choose a folder that holds landscape videos of 2 minutes or less.")
                list.isEmpty() -> EmptyState(QuickIcons.Movie, "No video is selected", "To see the other videos, select More and change what is shown.")
                else -> Gallery(list, { it.key }, follow = { walls.moved.also { walls.moved = null } }) { _, v ->
                    val blocked = walls.blocked(v)
                    val on = v.key in walls.selected
                    val name = v.name.substringBeforeLast('.')
                    WallpaperTile(
                        name, blocked?.short ?: "${(v.durationMs + 500) / 1000} seconds${if (v.needsCrop) ", ${v.width}x${v.height}" else ""}", 217, 122, rememberVideoThumb(v), requester = focus.opener(v.key),
                        blocked = blocked, chosen = on, active = walls.videosOn, fps = v.fps, crop = blocked == null && v.needsCrop,
                        onHold = if (v.unreadable) null else { { onPreview(WallpaperChoice(name, v.key, wallpaper), v.key) } },
                    ) { if (blocked != null) walls.explain(blocked) else if (walls.asksForPart(v)) onCrop(v) else walls.toggle(v) }
                }
            }
        }
        item("pictures-title") { GroupTitle("Pictures", Modifier.padding(top = 4.dp)) }
        item("pictures") {
            if (walls.pictures.isEmpty()) RowCard("No pictures yet", subtitle = "Add a landscape picture from this device or from a USB drive.", icon = QuickIcons.AddPicture, requester = focus.opener("add")) { walls.addPicture() }
            else Gallery(listOf<File?>(null) + walls.pictures, { it?.name ?: "add" }) { _, f ->
                if (f == null) AddTile(focus.opener("add")) { walls.addPicture() }
                else {
                    val key = "file:${f.name}"
                    WallpaperTile(f.nameWithoutExtension, null, 169, 95, rememberPictureThumb(f), requester = focus.opener(key), chosen = !walls.playing && wallpaper == key,
                        onHold = { onPreview(WallpaperChoice(f.nameWithoutExtension, null, key), key) }) { walls.useStill(key) }
                }
            }
        }
        item("colours-title") { GroupTitle("Colours", Modifier.padding(top = 4.dp)) }
        item("colours") {
            Gallery(Wallpapers.presets, { it.id }) { _, p ->
                val key = "preset:${p.id}"
                WallpaperTile(p.name, null, 169, 80, null, brush = p.brush, requester = focus.opener(key), chosen = !walls.playing && wallpaper == key,
                    onHold = { onPreview(WallpaperChoice(p.name, null, key), key) }) { walls.useStill(key) }
            }
        }
    }
}

private fun stillName(walls: WallpaperState, key: String): String =
    if (key.startsWith("file:") && walls.pictures.any { "file:${it.name}" == key }) key.removePrefix("file:").substringBeforeLast('.') else Wallpapers.preset(key).name

/** A row of tiles that scrolls sideways. It reaches 8 beyond the page column at both sides, for the frame under the highlight. */
@Composable
private fun <T> Gallery(items: List<T>, key: (T) -> Any, follow: () -> Any? = { null }, tile: @Composable (Int, T) -> Unit) {
    val state = rememberLazyListState()
    // A tile that changes its place stays in view. Up to three are shown before it, so that it is seen among its new neighbours.
    LaunchedEffect(items.map(key)) {
        val moved = follow() ?: return@LaunchedEffect
        val at = items.indexOfFirst { key(it) == moved }
        if (at >= 0) state.scrollToItem(maxOf(0, at - 3))
    }
    val wider = Modifier.layout { measurable, constraints ->
        val side = 8.dp.roundToPx()
        val row = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + 2 * side, maxWidth = constraints.maxWidth + 2 * side))
        layout(constraints.maxWidth, row.height) { row.place(-side, 0) }
    }
    LazyRow(state = state, modifier = wider.rowEnds().fillMaxWidth().mouseScroll(state, horizontal = true), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        itemsIndexed(items, key = { _, it -> key(it) }) { i, it -> tile(i, it) }
    }
}

/** A thumbnail with its name. The plate appears around the picture as a frame, so the picture itself is never tinted. */
@Composable
private fun WallpaperTile(
    name: String, detail: String?, width: Int, height: Int, thumb: ImageBitmap?, requester: FocusRequester,
    brush: androidx.compose.ui.graphics.Brush? = null, blocked: Blocked? = null, chosen: Boolean = false, active: Boolean = true, fps: Float = 0f, crop: Boolean = false,
    onHold: (() -> Unit)? = null, onClick: () -> Unit,
) {
    Plate(onClick, Modifier.width((width + 16).dp), requester, onHold, shape = Shape.Sheet) {
        Column(Modifier.padding(8.dp)) {
            Box(Modifier.size(width.dp, height.dp).clip(Shape.Container).background(Ui.Card).then(if (brush != null) Modifier.background(brush) else Modifier)) {
                if (thumb != null) Image(thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().alpha(if (blocked != null) 0.35f else 1f))
                else if (brush == null) Icon(QuickIcons.Movie, contentDescription = null, tint = Ui.TextSecondary, modifier = Modifier.align(Alignment.Center).size(32.dp).alpha(if (blocked != null) 0f else 1f))
                if (blocked != null) Icon(blocked.icon, contentDescription = null, tint = Ui.Warn, modifier = Modifier.align(Alignment.Center).size(38.dp))
                Box(Modifier.fillMaxSize().border(1.dp, Color.White.copy(alpha = 0.10f), Shape.Container))
                if (chosen) ChosenBadge(active)
                if (fps > 0f) FrameRateBadge(fps)
                if (crop) CropBadge()
            }
            Text(name, fontSize = Type.Label, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
            if (detail != null) Text(detail, fontSize = Type.Detail, color = if (blocked != null && !onPlate()) Ui.Warn else secondaryText(), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp))
        }
    }
}

/** Shown on every video, also on those that cannot be selected. A rate that is not known has no badge. */
@Composable
private fun BoxScope.FrameRateBadge(fps: Float) {
    Box(Modifier.align(Alignment.BottomStart).padding(10.dp).height(28.dp).background(Ui.Deep.copy(alpha = 0.85f), Shape.Pill).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text("${"%.0f".format(fps)} fps", fontSize = Type.Detail, fontWeight = FontWeight.SemiBold, color = Ui.TextPrimary, maxLines = 1)
    }
}

/** On a video of another shape than the screen, of which only a part is visible. */
@Composable
private fun BoxScope.CropBadge() {
    Box(Modifier.align(Alignment.BottomEnd).padding(10.dp).size(28.dp).background(Ui.Deep.copy(alpha = 0.85f), CircleShape), contentAlignment = Alignment.Center) {
        Icon(QuickIcons.Crop, contentDescription = "Only a part is visible", tint = Ui.TextPrimary, modifier = Modifier.size(18.dp))
    }
}

/** The tick on a wallpaper in use. It is grey on a chosen video while videos are switched off. */
@Composable
private fun BoxScope.ChosenBadge(active: Boolean) {
    Box(Modifier.align(Alignment.TopEnd).offset((-10).dp, 10.dp).size(32.dp).background(if (active) Ui.Accent else Ui.Track, CircleShape), contentAlignment = Alignment.Center) {
        Icon(QuickIcons.Check, contentDescription = if (active) "In use" else "Chosen", tint = if (active) Ui.OnPlate else Ui.TextPrimary, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun AddTile(requester: FocusRequester, onClick: () -> Unit) {
    Plate(onClick, Modifier.width(185.dp), requester, shape = Shape.Sheet) {
        Column(Modifier.padding(8.dp)) {
            Box(Modifier.size(169.dp, 95.dp).background(if (onPlate()) Color.Transparent else Ui.Card, Shape.Container), contentAlignment = Alignment.Center) {
                Icon(QuickIcons.AddPicture, contentDescription = null, modifier = Modifier.size(36.dp))
            }
            Text("Add a picture", fontSize = Type.Label, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
        }
    }
}

/** What is listed, choosing all or none, and the folder. */
@Composable
internal fun VideoListPage(walls: WallpaperState, focus: PageFocus, onConfirm: (ConfirmSpec) -> Unit) {
    val all = walls.videos.orEmpty()
    val usable = walls.usable
    Page("Videos", "${usable.size} usable, ${walls.selected.size} selected, ${all.size} in the folder", focus) {
        item("show") {
            Row(Modifier.fillMaxWidth().height(82.dp).background(Ui.Card, Shape.Container).padding(start = 22.dp, end = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Show", fontSize = Type.Body, fontWeight = FontWeight.SemiBold, color = Ui.TextPrimary, modifier = Modifier.width(262.dp))
                Segmented(listOf("Usable", "Selected", "All"), walls.filter, Modifier.weight(1f), requester = focus.first) { walls.filter = it }
            }
        }
        item("all") { RowCard("Select all usable videos", subtitle = "They play in turn", trailing = { ActionTag("Select ${usable.size}") }) { if (usable.isNotEmpty()) { walls.select(walls.selected + usable.map { it.key }); walls.setVideos(true) } } }
        if (walls.selected.isNotEmpty()) item("none") {
            RowCard("Clear the selection", subtitle = "No video plays until you select one again", trailing = { ActionTag("Clear") }) {
                val n = walls.selected.size
                onConfirm(ConfirmSpec("Clear the selection", if (n == 1) "The selected video will no longer play. The file is not deleted." else "${if (n == 2) "Both" else "All $n"} selected videos will no longer play. The files are not deleted.", "Clear") { walls.select(emptyList()) })
            }
        }
        item("refresh") { RowCard("Read the folders again", subtitle = "After copying new videos or pictures", trailing = { ActionTag("Refresh") }) { walls.videos = null; walls.tick++ } }
        item("folder") { RowCard("Video folder", subtitle = walls.folderLabel, icon = QuickIcons.Folder, trailing = { ActionTag("Change") }) { walls.changeFolder() } }
        if (walls.folder.isNotEmpty()) item("own") { RowCard("Use the folder of Bliss", subtitle = "Needs no permission", trailing = { ActionTag("Use") }) { walls.useFolder(VideoLibrary.APP_FOLDER) } }
        item("rule") { InfoCard(if (!VideoCrop.ENABLED) "A video must be landscape 16:9, such as 1920x1080, and last 2 minutes or less." else "A video can have any size and shape, and must last 2 minutes or less. If it is not 16:9, you choose which part is visible. Select all uses the middle.") }
    }
}
