package com.example.projectorlauncher

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.relocation.bringIntoViewResponder
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Surface

/** Inter, one variable file for every weight. Licence: assets/Inter-OFL.txt. */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val Inter = androidx.compose.ui.text.font.FontFamily(
    listOf(300, 400, 500, 600, 700).map {
        androidx.compose.ui.text.font.Font(
            R.font.inter, FontWeight(it),
            variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(it)),
        )
    },
)

/** Type roles, sized to be read from across a room. Nothing a person has to read is smaller than [Detail]. */
object Type {
    val Credit = 13.sp    // The credit line only
    val Detail = 16.sp    // Subtitles and values
    val Label = 17.sp     // Buttons, chips and app names
    val Lead = 18.sp      // Page introductions
    val Body = 19.sp      // Row titles
    val Date = 20.sp      // The date under the clock
    val Group = 22.sp     // Group headings and the name of the focused dock app
    val Title = 26.sp     // Dialog and menu titles
    val Heading = 32.sp   // Page headings
    val Screen = 36.sp    // Full-screen titles
    val Display = 72.sp   // The clock
}

/** Corner roles. A nested surface uses a smaller role, so inner and outer curves stay parallel. */
object Shape {
    val Control = RoundedCornerShape(16.dp)    // Options inside a control, thumbnails
    val Container = RoundedCornerShape(20.dp)  // Rows and cards
    val Tile = RoundedCornerShape(26.dp)       // App tiles
    val Sheet = RoundedCornerShape(28.dp)      // Dialogs and menus
    val Dock = RoundedCornerShape(32.dp)
    val Pill = RoundedCornerShape(50)          // Pills, buttons and switches
}


/**
 * The colour themes. All are muted, because the picture is seen in a dark room. [plate] always means "you are here" and
 * [accent] always means "on" or "selected"; nothing else uses either colour.
 */
enum class Palette(
    val label: String,
    val night: Color, val deep: Color, val glass: Color, val card: Color, val raised: Color, val line: Color,
    val text: Color, val textSecondary: Color,
    val plate: Color, val onPlate: Color, val onPlateSecondary: Color,
    val accent: Color, val accentOnPlate: Color, val track: Color, val trackOnPlate: Color,
) {
    MIST(
        "Mist", Color(0xFF12171F), Color(0xFF0E1218), Color(0xFF141A23), Color(0xFF1C232E), Color(0xFF28313E), Color(0xFF3A4554),
        Color(0xFFE9EDF2), Color(0xFFA9B4C2), Color(0xFFCFDAE6), Color(0xFF18202B), Color(0xFF465364),
        Color(0xFF8FBFB8), Color(0xFF2F6F68), Color(0xFF465262), Color(0xFF7C8896),
    ),
    SAGE(
        "Sage", Color(0xFF141814), Color(0xFF101310), Color(0xFF171C18), Color(0xFF1F2620), Color(0xFF2B342D), Color(0xFF3D483F),
        Color(0xFFECEFE8), Color(0xFFB0BAAF), Color(0xFFD9E0D2), Color(0xFF1B221C), Color(0xFF4C584D),
        Color(0xFFC9B98F), Color(0xFF75653A), Color(0xFF4A564C), Color(0xFF7F8A80),
    ),
    DUSK(
        "Dusk", Color(0xFF17151D), Color(0xFF121017), Color(0xFF1A1822), Color(0xFF232030), Color(0xFF302C3F), Color(0xFF454057),
        Color(0xFFEEEBF2), Color(0xFFB6B0C2), Color(0xFFDCD6E6), Color(0xFF1F1B2A), Color(0xFF544E63),
        Color(0xFFC7A2B4), Color(0xFF85526B), Color(0xFF534D66), Color(0xFF8A8398),
    );

    companion object {
        /** The theme in use. Changing it recolours every screen at once. */
        var current by mutableStateOf(MIST)
        fun of(id: String) = entries.firstOrNull { it.name == id } ?: MIST
    }
}

object Ui {
    val Night: Color get() = Palette.current.night
    val Deep: Color get() = Palette.current.deep
    val Glass: Color get() = Palette.current.glass
    val Card: Color get() = Palette.current.card
    val Raised: Color get() = Palette.current.raised
    val Line: Color get() = Palette.current.line
    val TextPrimary: Color get() = Palette.current.text
    val TextSecondary: Color get() = Palette.current.textSecondary
    val Plate: Color get() = Palette.current.plate
    val OnPlate: Color get() = Palette.current.onPlate
    val OnPlateSecondary: Color get() = Palette.current.onPlateSecondary
    val Accent: Color get() = Palette.current.accent
    val AccentOnPlate: Color get() = Palette.current.accentOnPlate
    val Track: Color get() = Palette.current.track
    val TrackOnPlate: Color get() = Palette.current.trackOnPlate
    val Good = Color(0xFF93C7A4)
    val Warn = Color(0xFFE0C48A)
    val Bad = Color(0xFFE5A59E)
}

/**
 * Mouse support. The TV Surface ignores pointer taps, so this adds them. Only an actual click does
 * anything: the item takes focus and runs [onClick]. Moving or resting the pointer never changes focus.
 */
fun Modifier.mouseClick(requester: FocusRequester? = null, onClick: (() -> Unit)? = null, onLongClick: (() -> Unit)? = null): Modifier = composed {
    val r = requester ?: remember { FocusRequester() }
    val click by rememberUpdatedState(onClick)
    val longClick by rememberUpdatedState(onLongClick)
    var coords by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    val hoverScope = androidx.compose.runtime.rememberCoroutineScope()
    /** True only when this item is completely inside its list's viewport, so focusing it can never scroll the list. */
    fun fullyVisible(): Boolean {
        val c = coords ?: return false
        if (!c.isAttached) return false
        val me = c.boundsInWindow()
        val centre = me.center
        // Every scrolling list that contains this item's centre must contain the whole item.
        return ScrollAreas.rects.values.none { area ->
            area.contains(centre) && (me.left < area.left - 1f || me.top < area.top - 1f || me.right > area.right + 1f || me.bottom > area.bottom + 1f)
        }
    }
    // Focus asks the surrounding list to scroll the focused item (and its enlarged outline) fully into view. When the
    // mouse caused the focus, answer that the item is already in view (a single point at its centre), so nothing scrolls.
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    val noScrollOnHover = remember {
        object : androidx.compose.foundation.relocation.BringIntoViewResponder {
            @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
            override fun calculateRectForParent(localRect: androidx.compose.ui.geometry.Rect): androidx.compose.ui.geometry.Rect =
                if (HoverFocus.recent()) androidx.compose.ui.geometry.Rect(localRect.center, localRect.center) else localRect
            @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
            override suspend fun bringChildIntoView(localRect: () -> androidx.compose.ui.geometry.Rect?) {}
        }
    }
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    val responder = Modifier.bringIntoViewResponder(noScrollOnHover)
    responder
        .focusRequester(r)
        .onGloballyPositioned { coords = it }
        .pointerInput(Unit) {
            // Hover moves the highlight here, the way the remote moves focus. The system must have just reported
            // real mouse movement, so a list scrolling under a resting pointer never steals focus.
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    val ch = e.changes.firstOrNull() ?: continue
                    if (ch.type != PointerType.Mouse) continue
                    // Hover only moves the highlight onto items that are fully on screen. A partly hidden item at the
                    // edge of a list would make the list scroll, and moving the mouse must never scroll anything.
                    if ((e.type == PointerEventType.Enter || e.type == PointerEventType.Move) && MouseActivity.recently() && fullyVisible()) {
                        ScrollAreas.freeze(hoverScope)
                        runCatching { r.requestFocus() }
                    }
                }
            }
        }
        .pointerInput(Unit) {
            detectTapGestures(
                onTap = { runCatching { r.requestFocus() }; click?.invoke() },
                onLongPress = { offset -> longClick?.let { runCatching { r.requestFocus() }; it() } },
            )
        }
}

/** When the mouse last moved the highlight. A short window after that, focus changes may not scroll any list. */
object HoverFocus {
    @Volatile var at = 0L
    fun mark() { at = android.os.SystemClock.uptimeMillis() }
    fun recent() = android.os.SystemClock.uptimeMillis() - at < 600
}

/** On-screen bounds of every scrolling list, keyed by list. */
object ScrollAreas {
    val rects = java.util.concurrent.ConcurrentHashMap<Any, androidx.compose.ui.geometry.Rect>()
    val states = java.util.concurrent.ConcurrentHashMap<Any, ScrollableState>()

    /**
     * Holds every scrolling list still for a moment. A higher-priority scroll that does nothing makes Android drop any
     * automatic scroll (such as "bring the focused item into view") for its duration. The wheel, a drag and the
     * remote's own scrolling are not affected by this.
     */
    fun freeze(scope: kotlinx.coroutines.CoroutineScope, ms: Long = 450) {
        HoverFocus.mark()
        states.values.forEach { st ->
            scope.launch { st.scroll(androidx.compose.foundation.MutatePriority.UserInput) { kotlinx.coroutines.delay(ms) } }
        }
    }
}

/**
 * Mouse scrolling for a list: the wheel scrolls it, and dragging with the primary button held pulls the
 * content along (a mouse drag never scrolls a Compose list on its own). It watches events on the
 * Initial pass so it works over clickable rows; once a drag passes the touch slop it consumes the
 * pointer, which cancels the click on the row underneath.
 */
fun Modifier.mouseScroll(state: ScrollableState, horizontal: Boolean = false, onWheel: ((Int) -> Unit)? = null): Modifier = composed {
    // Report this scroll area's on-screen bounds, so hover can tell when an item is cut off by it.
    val key = remember { Any() }
    androidx.compose.runtime.DisposableEffect(key) {
        ScrollAreas.states[key] = state
        onDispose { ScrollAreas.rects.remove(key); ScrollAreas.states.remove(key) }
    }
    onGloballyPositioned { ScrollAreas.rects[key] = it.boundsInWindow() }.pointerInput(state, horizontal) {
        val slop = viewConfiguration.touchSlop
        awaitPointerEventScope {
            var start: androidx.compose.ui.geometry.Offset? = null
            var last = androidx.compose.ui.geometry.Offset.Zero
            var dragging = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull() ?: continue
                when (event.type) {
                    PointerEventType.Scroll -> {
                        val d = change.scrollDelta
                        if (onWheel != null) { onWheel(if (d.x + d.y > 0) 1 else -1); change.consume(); continue }
                        state.dispatchRawDelta((if (horizontal) d.x + d.y else d.y) * 120f)
                        change.consume()
                    }
                    PointerEventType.Press -> if (change.type == PointerType.Mouse) {
                        start = change.position
                        last = change.position
                        dragging = false
                    }
                    PointerEventType.Move -> if (start != null && change.pressed) {
                        val total = change.position - start
                        if (!dragging && kotlin.math.abs(if (horizontal) total.x else total.y) > slop) dragging = true
                        if (dragging) {
                            val delta = change.position - last
                            state.dispatchRawDelta(-(if (horizontal) delta.x else delta.y))
                            change.consume()
                        }
                        last = change.position
                    }
                    PointerEventType.Release -> {
                        if (dragging) change.consume()
                        start = null
                        dragging = false
                    }
                    else -> Unit
                }
            }
        }
    }
}

/** Fades the top and bottom edge of a scroll area, each only while more content lies in that direction. */
fun Modifier.fadingEdges(state: androidx.compose.foundation.gestures.ScrollableState, height: Int = 28): Modifier = composed {
    val top by animate(if (state.canScrollBackward) 1f else 0f, Motion.Quick)
    val bottom by animate(if (state.canScrollForward) 1f else 0f, Motion.Quick)
    this
        .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val h = height.dp.toPx()
            if (top > 0f) drawRect(
                androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Black.copy(alpha = 1f - top), Color.Black), startY = 0f, endY = h),
                size = androidx.compose.ui.geometry.Size(size.width, h), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
            )
            if (bottom > 0f) drawRect(
                androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Black, Color.Black.copy(alpha = 1f - bottom)), startY = size.height - h, endY = size.height),
                topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - h), size = androidx.compose.ui.geometry.Size(size.width, h),
                blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
            )
        }
}


/**
 * How a list reveals the focused item: the way Android's own lists do. An item that is already inside
 * the viewport (give or take [slackPx], for its enlarged outline) causes no scroll at all; otherwise the
 * list moves just far enough to bring it to the nearest edge. Compose's default instead pulls an item
 * towards the middle of the viewport, which made the focus appear to hold still while the list moved.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun minimalBringIntoView(slackPx: Float = 0f, marginPx: Float = 0f) = object : androidx.compose.foundation.gestures.BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val trailing = offset + size
        return when {
            offset >= marginPx - slackPx && trailing <= containerSize - marginPx + slackPx -> 0f
            offset < 0f && trailing > containerSize -> 0f
            offset < marginPx -> offset - marginPx
            else -> trailing - containerSize + marginPx
        }
    }
}
