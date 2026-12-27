package io.github.burnout293.explorer.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
fun Glyph(@DrawableRes id: Int, label: String?, modifier: Modifier = Modifier, size: Dp = 22.dp, tint: Color = Color.White) =
    Icon(painterResource(id), label, modifier.size(size), tint)

@Composable
fun GlyphButton(@DrawableRes id: Int, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
    modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
) { Glyph(id, label) }

@Composable
fun PillButton(text: String, modifier: Modifier = Modifier, @DrawableRes glyph: Int? = null, main: Boolean = false, onClick: () -> Unit) {
    val look = LocalLook.current
    val ink = if (main) look.onAccent else Color.White
    Row(
        modifier.heightIn(min = 46.dp).clip(RoundedCornerShape(9.dp)).background(if (main) look.accent else look.card)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (glyph != null) Glyph(glyph, null, size = 19.dp, tint = ink)
        Text(text, style = Type.label, color = ink)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Flow(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Composable
fun Chip(text: String, on: Boolean, role: Role = Role.RadioButton, onClick: () -> Unit) {
    val look = LocalLook.current
    val shape = RoundedCornerShape(22.dp)
    Box(
        Modifier.heightIn(min = 44.dp).clip(shape)
            .then(if (on) Modifier.background(look.accent) else Modifier.border(1.dp, look.rule, shape))
            .selectable(on, role = role, onClick = onClick).padding(horizontal = 15.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Type.small, color = if (on) look.onAccent else Color.White) }
}

@Composable
fun <T> Choices(options: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit) = Flow {
    options.forEach { (value, text) -> Chip(text, value == chosen) { onChoose(value) } }
}

@Composable
fun SwitchLine(text: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 50.dp).toggleable(on, role = Role.Switch, onValueChange = onChange).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text, Modifier.weight(1f), style = Type.body)
        SwitchMark(on)
    }
}

@Composable
fun SwitchMark(on: Boolean) {
    val look = LocalLook.current
    Box(Modifier.size(48.dp, 28.dp).clip(CircleShape).background(if (on) look.accent else look.rule).padding(3.dp)) {
        Box(Modifier.size(22.dp).align(if (on) Alignment.CenterEnd else Alignment.CenterStart).background(if (on) look.onAccent else Color.White, CircleShape))
    }
}

/** A setting whose value opens a list. */
@Composable
fun ValueLine(text: String, value: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 3.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Text(text, Modifier.weight(1f), style = Type.body)
    Box(
        Modifier.weight(1.25f).heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp)).background(LocalLook.current.card)
            .clickable(role = Role.DropdownList, onClick = onClick).padding(horizontal = 12.dp, vertical = 11.dp),
    ) { Text(value, style = Type.body, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

@Composable
fun ListLine(title: String, detail: String? = null, onClick: (() -> Unit)? = null, onLong: (() -> Unit)? = null, leading: @Composable () -> Unit, trailing: @Composable RowScope.() -> Unit = {}) = Row(
    Modifier.fillMaxWidth().heightIn(min = 58.dp).then(if (onClick != null) Modifier.combinedClickable(role = Role.Button, onLongClick = onLong, onClick = onClick) else Modifier).padding(vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp),
) {
    // Icons and tiles have different sizes: the texts must still line up.
    Box(Modifier.width(52.dp), Alignment.Center) { leading() }
    Column(Modifier.weight(1f)) {
        Text(title, style = Type.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (detail != null) Text(detail, style = Type.small, color = LocalLook.current.dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    trailing()
}

@Composable
fun Tile(size: Dp = 42.dp, content: @Composable () -> Unit) =
    Box(Modifier.size(size).clip(RoundedCornerShape(size * .31f)).background(LocalLook.current.card), contentAlignment = Alignment.Center) { content() }

@Composable
fun Field(
    value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, @DrawableRes glyph: Int? = null,
    options: KeyboardOptions = KeyboardOptions.Default, actions: KeyboardActions = KeyboardActions.Default, hidden: Boolean = false, trailing: @Composable () -> Unit = {},
) {
    val look = LocalLook.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 50.dp).background(look.card, CircleShape).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (glyph != null) Glyph(glyph, null, size = 20.dp)
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(hint, style = Type.body, color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value, onChange, modifier.fillMaxWidth().semantics { contentDescription = hint }, textStyle = Type.body, singleLine = true, cursorBrush = SolidColor(look.accent),
                keyboardOptions = options, keyboardActions = actions, visualTransformation = if (hidden) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            )
        }
        trailing()
    }
}

@Composable
fun FieldValue(
    value: androidx.compose.ui.text.input.TextFieldValue, onChange: (androidx.compose.ui.text.input.TextFieldValue) -> Unit, hint: String, outer: Modifier = Modifier, modifier: Modifier = Modifier,
    options: KeyboardOptions = KeyboardOptions.Default, actions: KeyboardActions = KeyboardActions.Default,
) {
    val look = LocalLook.current
    Row(
        outer.fillMaxWidth().heightIn(min = 50.dp).background(look.card, CircleShape).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.weight(1f)) {
            if (value.text.isEmpty()) Text(hint, style = Type.body, color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value, onChange, modifier.fillMaxWidth().semantics { contentDescription = hint }, textStyle = Type.body, singleLine = true, cursorBrush = SolidColor(look.accent),
                keyboardOptions = options, keyboardActions = actions,
            )
        }
    }
}

/** Title of a page, with what can be done from it. */
@Composable
fun TopBar(title: String, onBack: (() -> Unit)?, modifier: Modifier = Modifier, @DrawableRes back: Int = io.github.burnout293.explorer.R.drawable.g_arrow_left, tabs: Boolean = true, split: Boolean = true, actions: @Composable RowScope.() -> Unit = {}) {
    val spot = LocalSpot.current
    val frame = LocalActions.current.shell.frame
    val panel = tabs && spot?.index == 0
    val halved = spot?.split == true
    Row(modifier.fillMaxWidth().heightIn(min = if (halved) 48.dp else 56.dp).padding(start = if (onBack == null && !panel) 18.dp else 6.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) GlyphButton(back, "Retour", onClick = onBack)
        if (panel) GlyphButton(io.github.burnout293.explorer.R.drawable.g_panel_left, "Onglets ouverts") { frame.drawer = true }
        Text(
            title, Modifier.weight(1f).padding(start = if (onBack == null && !panel) 0.dp else 4.dp), style = if (halved) Type.strong else if (onBack == null) Type.title else Type.heading,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        actions()
        if (halved) GlyphButton(io.github.burnout293.explorer.R.drawable.g_x, "Fermer cette partie") { frame.unsplit(spot.tab) }
        else if (tabs && split && spot != null) GlyphButton(io.github.burnout293.explorer.R.drawable.g_square_split_vertical, "Vue scindée") { frame.splitWith() }
    }
}

/** Shares of a whole, side by side. */
@Composable
fun Meter(parts: List<Float>, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    Row(modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(look.rule), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        parts.forEachIndexed { i, part -> if (part > .002f) Box(Modifier.weight(part.coerceAtMost(1f)).heightIn(min = 6.dp).background(look.accent.copy(alpha = (1f - i * .35f).coerceAtLeast(.25f)))) }
        val rest = 1f - parts.sum()
        if (rest > .002f) Box(Modifier.weight(rest))
    }
}

@Composable
fun Line(@DrawableRes glyph: Int, title: String, detail: String? = null, trailing: @Composable RowScope.() -> Unit = {}, onClick: (() -> Unit)?) =
    ListLine(title, detail, onClick, leading = { Tile { Glyph(glyph, null) } }, trailing = trailing)

@Composable
fun Rule() = Box(Modifier.fillMaxWidth().heightIn(min = 1.dp, max = 1.dp).background(LocalLook.current.rule))

@Composable
fun Heading(text: String) {
    val aim = LocalAim.current
    val asked = aim != null && aim.tab.aim == text
    var lit by remember { mutableStateOf(false) }
    val own = remember { arrayOfNulls<LayoutCoordinates>(1) }
    LaunchedEffect(asked) {
        if (!asked) return@LaunchedEffect
        // What is above may still be growing.
        delay(180)
        val body = aim.body
        val here = own[0]
        if (body != null && here != null && body.isAttached && here.isAttached) aim.scroll.scrollTo(body.localPositionOf(here, Offset.Zero).y.toInt())
        lit = true
        aim.tab.aim = null
    }
    LaunchedEffect(lit) { if (lit) { delay(1600); lit = false } }
    val light by animateColorAsState(if (lit) LocalLook.current.accent.copy(alpha = .28f) else Color.Transparent, label = "Titre trouvé")
    Text(text, Modifier.onPlaced { own[0] = it }.padding(top = 14.dp).background(light, RoundedCornerShape(6.dp)).padding(top = 6.dp, bottom = 6.dp).semantics { heading() }, style = Type.strong)
}

@Composable
fun Empty(@DrawableRes glyph: Int, text: String) = Column(
    Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 52.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    Glyph(glyph, null, size = 34.dp, tint = LocalLook.current.dim)
    Text(text, style = Type.body, color = LocalLook.current.dim, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
}
