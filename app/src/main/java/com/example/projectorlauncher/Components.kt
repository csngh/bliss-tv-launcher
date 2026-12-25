@file:OptIn(ExperimentalTvMaterial3Api::class)
package com.example.projectorlauncher

import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.composed
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import androidx.tv.material3.Text

const val CREDIT = "Developed by Chetan Singh"

/** Every text inherits this, so the font is set in one place. */
val BaseText = TextStyle(fontFamily = Inter)
/** For text that sits directly on a wallpaper, with no panel behind it. */
val OnWallpaper = BaseText.copy(shadow = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 2f), 14f))

/** True inside a focused [Plate], where text and icons turn dark. */
@Composable
fun onPlate(): Boolean = LocalContentColor.current == Ui.OnPlate

@Composable
fun secondaryText(): Color = if (onPlate()) Ui.OnPlateSecondary else Ui.TextSecondary

/**
 * The one focusable surface. At rest it is [container]; with focus it becomes the pale plate with dark content, which is how
 * every screen shows where the remote is. The plate fades across and grows into place, and a press dips it for a moment.
 */
@Composable
fun Plate(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    requester: FocusRequester? = null,
    onLongClick: (() -> Unit)? = null,
    shape: androidx.compose.ui.graphics.Shape = Shape.Container,
    container: Color = Color.Transparent,
    content: Color = Ui.TextPrimary,
    focusedScale: Float = 1f,
    /** For a plate that changes shape as it moves: read while drawing, so that nothing is measured again. */
    outline: (() -> androidx.compose.ui.graphics.Shape)? = null,
    body: @Composable BoxScope.() -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val presses = remember { MutableInteractionSource() }
    val pressed by presses.collectIsPressedAsState()
    val light = animate(if (focused) 1f else 0f, Motion.Focus)
    val dip = animate(if (pressed) 1f else 0f, Motion.Press)
    // The text turns dark part of the way, where it stays readable on both sides of the change.
    val dark by remember { derivedStateOf { light.value > 0.45f } }
    val scale by rememberUpdatedState(focusedScale)
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.mouseClick(requester, onClick, onLongClick).onFocusChanged { focused = it.isFocused }
            .graphicsLayer {
                // A tile gives way by 8 percent. Something wide only by a few pixels, or its ends would jump.
                val give = minOf(0.08f, 14.dp.toPx() / size.width.coerceAtLeast(1f))
                val s = (1f + (scale - 1f) * light.value) * (1f - give * dip.value)
                scaleX = s; scaleY = s
            }
            .drawWithCache {
                val drawn = (outline?.invoke() ?: shape).createOutline(size, layoutDirection, this)
                val rest = if (container.alpha == 0f) Ui.Plate.copy(alpha = 0f) else container      // from nothing, only the opacity changes
                onDrawBehind { drawOutline(drawn, lerp(rest, Ui.Plate, light.value)) }
            },
        shape = ClickableSurfaceDefaults.shape(if (outline == null) shape else androidx.compose.ui.graphics.RectangleShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        border = ClickableSurfaceDefaults.border(border = Border.None, focusedBorder = Border.None, pressedBorder = Border.None),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, contentColor = content,
            focusedContainerColor = Color.Transparent, focusedContentColor = content,
            pressedContainerColor = Color.Transparent, pressedContentColor = content,
        ),
        interactionSource = presses,
    ) { CompositionLocalProvider(LocalContentColor provides if (dark) Ui.OnPlate else content) { body() } }
}

/** Full-width row used for every setting. [trailing] sits at the right edge. */
@Composable
fun RowCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    requester: FocusRequester? = null,
    onLongClick: (() -> Unit)? = null,
    container: Color = Ui.Card,
    onClick: () -> Unit,
) {
    Plate(onClick, modifier.fillMaxWidth(), requester, onLongClick, container = container) {
        Row(Modifier.align(Alignment.CenterStart).fillMaxWidth().heightIn(min = 78.dp).padding(horizontal = 22.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.padding(end = 16.dp).size(28.dp))
            if (leading != null) Box(Modifier.padding(end = 18.dp)) { leading() }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = Type.Body, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(subtitle, color = secondaryText(), fontSize = Type.Detail, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
            if (trailing != null) Box(Modifier.padding(start = 16.dp)) { trailing() }
        }
    }
}

/** A value and an arrow: the row opens another page. */
@Composable
fun OpensPage(value: String = "", color: Color? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (value.isNotEmpty()) Text(value, fontSize = Type.Lead, fontWeight = FontWeight.Medium, color = if (onPlate()) Ui.OnPlate else color ?: Ui.TextSecondary, maxLines = 1)
        Icon(QuickIcons.Right, contentDescription = null, tint = secondaryText(), modifier = Modifier.padding(start = 8.dp).size(26.dp))
    }
}

/** Names what OK does on this row. The whole row is the button, so this is never focused itself. */
@Composable
fun ActionTag(text: String) {
    Box(Modifier.height(44.dp).background(if (onPlate()) Ui.OnPlate else Ui.Raised, Shape.Pill).padding(horizontal = 28.dp), contentAlignment = Alignment.Center) {
        Text(text, fontSize = Type.Label, fontWeight = FontWeight.SemiBold, color = if (onPlate()) Ui.Plate else Ui.TextPrimary, maxLines = 1)
    }
}

/** Marks the chosen entry of a list. */
@Composable
fun SelectedMark() {
    Box(Modifier.size(32.dp).background(if (onPlate()) Ui.AccentOnPlate else Ui.Accent, CircleShape), contentAlignment = Alignment.Center) {
        Icon(QuickIcons.Check, contentDescription = "Selected", tint = if (onPlate()) Ui.Plate else Ui.OnPlate, modifier = Modifier.size(22.dp))
    }
}

/** A row whose value steps with Left and Right, and forward with OK. */
@Composable
fun StepperRow(title: String, subtitle: String, value: String, modifier: Modifier = Modifier, requester: FocusRequester? = null, onStep: (Int) -> Unit) {
    RowCard(
        title, subtitle = subtitle, requester = requester,
        modifier = modifier.onPreviewKeyEvent { e ->
            val dir = when (e.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> 0 }
            if (dir == 0) false else { if (e.type == KeyEventType.KeyDown) onStep(dir); true }
        },
        trailing = {
            // By touch, the left half steps back and the right half forward.
            val step by rememberUpdatedState(onStep)
            Row(
                Modifier.height(60.dp).pointerInput(Unit) { detectTapGestures { runCatching { requester?.requestFocus() }; step(if (it.x < size.width / 2) -1 else 1) } },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(QuickIcons.Left, contentDescription = null, tint = secondaryText(), modifier = Modifier.size(26.dp))
                Text(value, fontSize = Type.Lead, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.width(108.dp))
                Icon(QuickIcons.Right, contentDescription = null, tint = secondaryText(), modifier = Modifier.size(26.dp))
            }
        },
    ) { onStep(1) }
}

/** A small on/off switch. The whole row is the button, so this only shows the state. */
@Composable
fun ToggleSwitch(on: Boolean) {
    val plate = onPlate()
    val knob = animate(if (on) 1f else 0f, Motion.Quick)
    val onTrack = if (plate) Ui.AccentOnPlate else Ui.Accent
    val offTrack = if (plate) Ui.TrackOnPlate else Ui.Track
    Box(Modifier.size(width = 56.dp, height = 32.dp).drawBehind { drawRoundRect(lerp(offTrack, onTrack, knob.value), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2)) }.padding(3.dp)) {
        Box(
            Modifier.size(26.dp).graphicsLayer { translationX = knob.value * 24.dp.toPx() }
                .background(if (!on) Ui.TextPrimary else if (plate) Ui.Plate else Ui.OnPlate, CircleShape),
        )
    }
}

@Composable
fun ToggleRow(title: String, subtitle: String, on: Boolean, modifier: Modifier = Modifier, icon: ImageVector? = null, requester: FocusRequester? = null, onClick: () -> Unit) =
    RowCard(title, modifier.semantics { role = Role.Switch; toggleableState = ToggleableState(on) }, subtitle, icon = icon, requester = requester, trailing = { ToggleSwitch(on) }, onClick = onClick)

/** Choices side by side. The remote enters at the selected one. [onPreview] reports the option under the highlight, or null when it leaves. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun Segmented(options: List<String>, selected: Int, modifier: Modifier = Modifier, fontSize: androidx.compose.ui.unit.TextUnit = Type.Label, requester: FocusRequester? = null, onPreview: (Int?) -> Unit = {}, onSelect: (Int) -> Unit) {
    var focused by remember { mutableStateOf<Int?>(null) }
    val chosen = requester ?: remember { FocusRequester() }
    Row(
        modifier.focusProperties { enter = { if (selected in options.indices && !HoverFocus.recent()) chosen else FocusRequester.Default } }.focusGroup()
            .height(52.dp).background(Ui.Night, Shape.Container).padding(4.dp),
    ) {
        options.forEachIndexed { i, label ->
            Plate(
                { onSelect(i) },
                Modifier.weight(1f).fillMaxHeight().semantics { this.selected = i == selected }.onFocusChanged {
                    if (it.isFocused) { focused = i; onPreview(i) } else if (focused == i) { focused = null; onPreview(null) }
                },
                requester = if (i == selected) chosen else null,
                shape = Shape.Control,
                container = if (i == selected) Ui.Accent else Color.Transparent,
                content = if (i == selected) Ui.OnPlate else Ui.TextPrimary,
            ) {
                Text(label, fontSize = fontSize, fontWeight = if (i == selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1, softWrap = false, modifier = Modifier.align(Alignment.Center))
            }
        }
    }
}

/** The round button beside a screen title, for a mouse or a finger where the projector has no Back button. */
@Composable
fun BackButton(modifier: Modifier = Modifier, onWallpaper: Boolean = false, onClick: () -> Unit) =
    Plate(onClick, modifier.size(48.dp), shape = CircleShape, container = if (onWallpaper) Color.White.copy(alpha = 0.10f) else Ui.Raised) {
        Icon(QuickIcons.Back, contentDescription = "Back", modifier = Modifier.align(Alignment.Center).size(28.dp))
    }

/** A rounded button. [selected] tints it, for a filter or a switch that is on. */
@Composable
fun PillButton(label: String, modifier: Modifier = Modifier, icon: ImageVector? = null, selected: Boolean = false, onWallpaper: Boolean = false, requester: FocusRequester? = null, onClick: () -> Unit) {
    Plate(
        onClick, (if (selected) modifier.semantics { this.selected = true } else modifier).height(44.dp), requester, shape = Shape.Pill,
        container = if (selected) Ui.Accent.copy(alpha = 0.18f) else if (onWallpaper) Color.White.copy(alpha = 0.10f) else Ui.Raised,
        content = if (selected) Ui.Accent else Ui.TextPrimary,
    ) {
        Row(Modifier.fillMaxHeight().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
            Text(label, fontSize = Type.Label, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
fun GroupTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, color = Ui.TextPrimary, fontSize = Type.Group, fontWeight = FontWeight.SemiBold, modifier = modifier)

/** The credit line at the foot of a full-screen page. */
@Composable
fun BoxScope.Foot() = CreditLine(Modifier.align(Alignment.BottomCenter).padding(bottom = 7.dp))

/** Small, quiet credit line. Pinned to the very bottom of a screen by the caller. */
@Composable
fun CreditLine(modifier: Modifier = Modifier, style: TextStyle = OnWallpaper) =
    Text(CREDIT, fontSize = Type.Credit, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.7f), style = style, modifier = modifier)

@Composable
internal fun MessageBar(message: UiMessage, modifier: Modifier) {
    Row(
        modifier.padding(horizontal = 48.dp, vertical = 44.dp).background(Ui.Card, Shape.Container).border(1.dp, Ui.Line, Shape.Container).padding(horizontal = 22.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (message.isError) QuickIcons.Error else QuickIcons.Success, contentDescription = if (message.isError) "Problem" else "Done", tint = if (message.isError) Ui.Bad else Ui.Good, modifier = Modifier.size(28.dp))
        Text(message.text, fontSize = Type.Label, fontWeight = FontWeight.Medium, color = Ui.TextPrimary, maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 16.dp))
    }
}

/** An icon, a short headline and one helpful sentence, for lists with nothing in them yet. */
@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().background(Ui.Card, Shape.Container).padding(horizontal = 22.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = Ui.TextSecondary, modifier = Modifier.size(32.dp))
        Column(Modifier.padding(start = 16.dp)) {
            Text(title, fontSize = Type.Body, fontWeight = FontWeight.SemiBold, color = Ui.TextPrimary)
            Text(body, fontSize = Type.Detail, color = Ui.TextSecondary, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

/** Explanatory text. Focusable, so the remote can scroll through it. */
@Composable
fun InfoCard(text: String) {
    var focused by remember { mutableStateOf(false) }
    val light by animate(if (focused) 1f else 0f)
    Row(
        Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.focusable()
            .background(lerp(Ui.Card.copy(alpha = 0.6f), Ui.Raised, light), Shape.Container).padding(horizontal = 22.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(QuickIcons.Info, contentDescription = null, tint = Ui.TextSecondary, modifier = Modifier.size(28.dp))
        Text(text, fontSize = Type.Detail, color = Ui.TextSecondary, modifier = Modifier.padding(start = 16.dp))
    }
}

class ConfirmSpec(val title: String, val message: String, val action: String, val onConfirm: () -> Unit)

/**
 * Confirmation for hard-to-undo actions. States what will happen, asks "Do you want to continue?", and has a
 * confirm button named after the action. Back and a click outside both cancel.
 * Cancel holds focus first so a stray OK press cannot confirm.
 */
@Composable
fun ConfirmDialog(spec: ConfirmSpec, progress: () -> Float = { 1f }, closing: Boolean = false, onDismiss: () -> Unit) {
    androidx.activity.compose.BackHandler(enabled = !closing, onBack = onDismiss)
    val live by rememberUpdatedState(!closing)
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { cancelFocus.requestFocus() } }
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = progress() }.background(Color.Black.copy(alpha = 0.6f)).pointerInput(Unit) { detectTapGestures { if (live) onDismiss() } },
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.grow(progress).width(560.dp).then(if (closing) Modifier else Modifier.trapFocus()).background(Ui.Card, Shape.Sheet).border(1.dp, Ui.Line, Shape.Sheet).pointerInput(Unit) { detectTapGestures { } }.padding(28.dp)) {
            Text(spec.title, fontSize = Type.Title, fontWeight = FontWeight.Bold, color = Ui.TextPrimary)
            Text(spec.message, fontSize = Type.Lead, color = Ui.TextSecondary, modifier = Modifier.padding(top = 8.dp))
            Text("Do you want to continue?", fontSize = Type.Lead, fontWeight = FontWeight.Medium, color = Ui.TextPrimary, modifier = Modifier.padding(top = 10.dp))
            Row(Modifier.fillMaxWidth().padding(top = 28.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                DialogButton("Cancel", Ui.TextPrimary, Modifier.weight(1f), cancelFocus) { if (live) onDismiss() }
                DialogButton(spec.action, Ui.Bad, Modifier.weight(1f)) { if (live) { spec.onConfirm(); onDismiss() } }
            }
        }
    }
}

@Composable
private fun DialogButton(label: String, color: Color, modifier: Modifier, requester: FocusRequester? = null, onClick: () -> Unit) =
    Plate(onClick, modifier.height(56.dp), requester, shape = Shape.Pill, container = if (color == Ui.Bad) Ui.Bad.copy(alpha = 0.16f) else Ui.Raised, content = color) {
        Text(label, fontSize = Type.Body, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Center))
    }

/** Right at the end of a row stays there instead of jumping to something above or below. With [left], so does Left at its start. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun Modifier.rowEnds(left: Boolean = false): Modifier = focusProperties {
    exit = { if (it == FocusDirection.Right || (left && it == FocusDirection.Left)) FocusRequester.Cancel else FocusRequester.Default }
}.focusGroup()

/** Keeps rows that reach the side of the screen clear of a camera there. Nothing changes on a projector. */
fun Modifier.cutoutEnds(start: Boolean = false, end: Boolean = false): Modifier = composed {
    val sides = (if (start) WindowInsetsSides.Left else null).let { l -> if (l != null && end) l + WindowInsetsSides.Right else l ?: WindowInsetsSides.Right }
    windowInsetsPadding(WindowInsets.displayCutout.only(sides))
}

/** Keeps the remote inside a dialog or menu while it is open. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun Modifier.trapFocus(): Modifier = focusProperties { exit = { FocusRequester.Cancel } }.focusGroup()
