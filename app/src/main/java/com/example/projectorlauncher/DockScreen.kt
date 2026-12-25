package com.example.projectorlauncher

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

/** [list] with the item at [from] moved one place in direction [dir]; unchanged at either end. */
internal fun <T> moved(list: List<T>, from: Int, dir: Int): List<T> {
    val to = from + dir
    if (from !in list.indices || to !in list.indices) return list
    return list.toMutableList().apply { add(to, removeAt(from)) }
}

/**
 * The dock, laid out large, over the apps that can still be added. OK picks an app up, Left and Right move it, Down takes it
 * out and OK puts it down. Every change is saved at once through [onDock].
 */
@Composable
internal fun ArrangeDockScreen(apps: List<AppEntry>, dock: List<String>, lifted: String?, wallpaper: String, video: Boolean, onDock: (List<String>) -> Unit, onNotice: (String) -> Unit, onClose: () -> Unit) {
    val byPackage = remember(apps) { apps.associateBy { it.packageName } }
    val pinned = dock.mapNotNull { byPackage[it] }
    val free = apps.filter { it.packageName !in dock }
    var held by remember { mutableStateOf(lifted?.takeIf { it in dock }) }
    val requesters = remember { HashMap<String, FocusRequester>() }
    fun requester(key: String) = requesters.getOrPut(key) { FocusRequester() }
    var focusNext by remember { mutableStateOf(held ?: pinned.firstOrNull()?.packageName) }
    fun save(list: List<AppEntry>) = onDock(list.map { it.packageName })

    // After an app moves, joins or leaves, the highlight goes to the app named in focusNext.
    LaunchedEffect(focusNext, dock, apps.isNotEmpty()) {
        val target = focusNext ?: if (pinned.isEmpty()) free.firstOrNull()?.packageName else null
        if (target != null) { delay(32); runCatching { requester(target).requestFocus() }; focusNext = null }
    }
    BackHandler { if (held != null) held = null else onClose() }

    Box(Modifier.fillMaxSize()) {
        QuietBackdrop(wallpaper, video)
        Column(Modifier.fillMaxSize().padding(top = 36.dp, bottom = 34.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Arrange dock", fontSize = Type.Screen, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
                    Text("Choose up to $MAX_DOCK apps. Every change is saved as you go.", fontSize = Type.Lead, color = Ui.TextSecondary, modifier = Modifier.padding(top = 4.dp))
                }
                PillButton("Done", onWallpaper = true, onClick = onClose)
            }
            Row(
                Modifier.align(Alignment.CenterHorizontally).padding(top = 28.dp).background(Ui.Glass.copy(alpha = 0.7f), Shape.Dock)
                    .border(1.dp, Color.White.copy(alpha = 0.14f), Shape.Dock).padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                pinned.forEachIndexed { i, app ->
                    key(app.packageName) {
                        val isHeld = held == app.packageName
                        fun move(dir: Int) { focusNext = app.packageName; save(moved(pinned, i, dir)) }
                        fun takeOut() {
                            held = null
                            focusNext = (pinned.getOrNull(i + 1) ?: pinned.getOrNull(i - 1) ?: app).packageName
                            save(pinned - app)
                        }
                        DockPlace(app, isHeld, requester(app.packageName), ::move, ::takeOut,
                            Modifier.onPreviewKeyEvent { e ->
                                val act: () -> Unit = when (e.key) {
                                    Key.DirectionLeft -> ({ move(-1) }); Key.DirectionRight -> ({ move(1) })
                                    Key.DirectionDown -> ::takeOut; Key.DirectionUp -> ({ })
                                    else -> return@onPreviewKeyEvent false
                                }
                                if (!isHeld) return@onPreviewKeyEvent false
                                if (e.type == KeyEventType.KeyDown) act()
                                true
                            },
                        ) { held = if (isHeld) null else app.packageName }
                    }
                }
                repeat(MAX_DOCK - pinned.size) {
                    Plate({ free.firstOrNull()?.let { focusNext = it.packageName } }, Modifier.width(150.dp).height(136.dp), shape = Shape.Tile) {
                        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(76.dp).border(2.dp, secondaryText().copy(alpha = 0.5f), CircleShape), contentAlignment = Alignment.Center) { Icon(QuickIcons.Add, contentDescription = null, tint = secondaryText(), modifier = Modifier.size(32.dp)) }
                            Text("Empty", fontSize = Type.Label, fontWeight = FontWeight.Medium, color = secondaryText(), modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                }
            }
            GroupTitle("Add an app", Modifier.padding(start = 48.dp, top = 38.dp, bottom = 4.dp))
            val state = rememberLazyGridState()
            if (free.isEmpty()) EmptyState(QuickIcons.Apps, "Every app is in the dock", "Remove one to make room for another.", Modifier.padding(horizontal = 48.dp, vertical = 8.dp))
            else LazyVerticalGrid(
                GridCells.Fixed(6), Modifier.weight(1f).fillMaxWidth().fadingEdges(state).mouseScroll(state), state,
                contentPadding = PaddingValues(horizontal = 40.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(free, key = { _, a -> a.packageName }) { i, app ->
                    Plate({
                        if (pinned.size >= MAX_DOCK) onNotice("The dock is full. Please remove an app from it first.")
                        else { focusNext = (free.getOrNull(i + 1) ?: free.getOrNull(i - 1) ?: app).packageName; save(pinned + app) }
                    }, Modifier.fillMaxWidth().height(130.dp), requester(app.packageName), shape = Shape.Tile) {
                        Column(Modifier.align(Alignment.Center).padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Image(rememberAppIcon(app) ?: ImageBitmap(1, 1), contentDescription = null, modifier = Modifier.size(64.dp))
                            Text(app.label, fontSize = Type.Label, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                }
            }
        }
        Foot()
    }
}

@Composable
private fun DockPlace(app: AppEntry, held: Boolean, requester: FocusRequester, onMove: (Int) -> Unit, onTakeOut: () -> Unit, modifier: Modifier, onClick: () -> Unit) {
    Box(Modifier.width(150.dp).height(136.dp).zIndex(if (held) 1f else 0f), contentAlignment = Alignment.Center) {
        Plate(onClick, modifier.fillMaxSize(), requester, shape = Shape.Tile, focusedScale = if (held) 1.16f else 1f) {
            Column(Modifier.align(Alignment.Center).padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Image(rememberAppIcon(app) ?: ImageBitmap(1, 1), contentDescription = null, modifier = Modifier.size(76.dp))
                Text(app.label, fontSize = Type.Label, fontWeight = if (onPlate()) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
            }
        }
        if (held) {
            // What the arrow keys do to this app. A mouse or a finger can press them too.
            @Composable
            fun cue(icon: ImageVector, name: String, side: Alignment, x: Int, y: Int, onPress: () -> Unit) {
                val press by rememberUpdatedState(onPress)
                Box(
                    Modifier.zIndex(2f).align(side).offset(x.dp, y.dp).size(44.dp).background(Ui.OnPlate, CircleShape).pointerInput(Unit) { detectTapGestures { press() } },
                    contentAlignment = Alignment.Center,
                ) { Icon(icon, contentDescription = name, tint = Ui.Plate, modifier = Modifier.size(28.dp)) }
            }
            cue(QuickIcons.Left, "Move left", Alignment.CenterStart, -34, 0) { onMove(-1) }
            cue(QuickIcons.Right, "Move right", Alignment.CenterEnd, 34, 0) { onMove(1) }
            cue(QuickIcons.Close, "Remove from dock", Alignment.BottomCenter, 0, 33, onTakeOut)
        }
    }
}
