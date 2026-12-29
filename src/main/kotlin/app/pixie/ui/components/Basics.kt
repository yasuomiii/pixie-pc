package app.pixie.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pixie.ui.theme.AccentPalette
import app.pixie.ui.theme.Accents
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Radii
import app.pixie.ui.theme.Space
import androidx.compose.material3.Text
import kotlinx.coroutines.delay

/** Drücken: weiches Einfedern statt Standard-Ripple, mit optionalem Halten und Haptik. */
@Composable
fun Modifier.pressable(
    enabled: Boolean = true,
    pressedScale: Float = 0.96f,
    haptic: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier {
    var pressed by remember { mutableStateOf(false) }
    val s = animateFloatAsState(if (pressed) pressedScale else 1f, Pixie.motion.bouncy(), label = "press")
    val click by rememberUpdatedState(onClick)
    val long by rememberUpdatedState(onLongClick)
    val haptics = Pixie.haptics
    return this
        .graphicsLayer { scaleX = s.value; scaleY = s.value }
        .pointerInput(enabled, onLongClick != null) {
            if (enabled) {
                detectTapGestures(
                    onPress = { pressed = true; try { tryAwaitRelease() } finally { pressed = false } },
                    onLongPress = if (onLongClick != null) {
                        { haptics.light(); long?.invoke() }
                    } else null,
                    onTap = { if (haptic) haptics.tick(); click() },
                )
            }
        }
        .semantics(mergeDescendants = true) {
            role = Role.Button
            onClick { click(); true }
        }
}

/** Bunte Akzentfarben sind für Schwarz gemacht. Als Schrift auf hellem Grund werden sie so weit abgedunkelt, bis man sie gut lesen kann. */
internal fun Color.readableOnLight(): Color {
    if (alpha < 0.5f || maxOf(red, green, blue) - minOf(red, green, blue) < 0.2f) return this
    var c = this
    while (1.0f / (c.luminance() + 0.05f) < 4.5f) c = Color(c.red * 0.94f, c.green * 0.94f, c.blue * 0.94f, c.alpha)
    return c
}

@Composable
fun PText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Pixie.colors.text,
    maxLines: Int = Int.MAX_VALUE,
    align: TextAlign? = null,
    overflow: TextOverflow = TextOverflow.Ellipsis,
) {
    val shown = if (Pixie.colors.isDark) color else remember(color) { color.readableOnLight() }
    Text(text, modifier, color = shown, style = style, maxLines = maxLines, textAlign = align, overflow = overflow)
}

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(0.5.dp).background(Pixie.colors.line))
}

fun Modifier.hairBorder(color: Color, shape: Shape, width: Dp = 0.5.dp) = border(BorderStroke(width, color), shape)

enum class ButtonKind { Primary, Secondary, Ghost, Danger }

@Composable
fun PixieButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Primary,
    accent: AccentPalette = Accents.all[0],
    icon: PIcon? = null,
    loading: Boolean = false,
    enabled: Boolean = true,
    compact: Boolean = false,
) {
    val c = Pixie.colors
    val shape = RoundedCornerShape(Radii.pill)
    val alpha by animateFloatAsState(if (enabled) 1f else 0.4f, Pixie.motion.effects(), label = "btnAlpha")
    val fg = when (kind) {
        ButtonKind.Primary -> Color(0xFF0A0A10)
        ButtonKind.Secondary -> c.text
        ButtonKind.Ghost -> accent.a
        ButtonKind.Danger -> c.danger
    }
    val bgMod = when (kind) {
        ButtonKind.Primary -> Modifier.background(accent.brush, shape)
        ButtonKind.Secondary -> Modifier.background(c.surface2, shape).hairBorder(c.line, shape)
        ButtonKind.Ghost -> Modifier
        ButtonKind.Danger -> Modifier.background(c.danger.copy(alpha = 0.12f), shape)
    }
    Row(
        modifier
            .graphicsLayer { this.alpha = alpha }
            .heightIn(min = if (compact) 38.dp else 50.dp)
            .pressable(enabled = enabled && !loading, haptic = true, onClick = onClick)
            .then(bgMod)
            .padding(horizontal = if (compact) 16.dp else 22.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) PixieProgressRing(null, 18.dp, 2.dp, fg)
        else if (icon != null) PIconView(icon, fg, size = 18.dp)
        PText(text, if (compact) Pixie.type.subhead else Pixie.type.headline, color = fg, maxLines = 2, align = TextAlign.Center)
    }
}

@Composable
fun PixieIconButton(
    icon: PIcon,
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    tint: Color = Pixie.colors.text,
    size: Dp = 44.dp,
    iconSize: Dp = 22.dp,
    filled: Boolean = false,
) {
    Box(
        modifier
            .size(size)
            .pressable(haptic = true, onClick = onClick)
            .then(if (filled) Modifier.background(Pixie.colors.surface2, CircleShape).hairBorder(Pixie.colors.line, CircleShape) else Modifier)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) { PIconView(icon, tint, size = iconSize) }
}

@Composable
fun PixieSwitch(checked: Boolean, onChange: (Boolean) -> Unit, accent: AccentPalette = Accents.all[0]) {
    val m = Pixie.motion
    val haptics = Pixie.haptics
    val pos by animateFloatAsState(if (checked) 1f else 0f, m.bouncy(), label = "switch")
    val off = Pixie.colors.surface3
    Box(
        Modifier
            .width(52.dp).height(32.dp)
            .clip(CircleShape)
            .drawBehind {
                drawRect(off)
                drawRect(accent.brush, alpha = pos.coerceIn(0f, 1f))
            }
            .pointerInput(checked) {
                detectTapGestures { haptics.toggle(!checked); onChange(!checked) }
            }
            .semantics { role = Role.Switch; toggleableState = androidx.compose.ui.state.ToggleableState(checked); onClick { onChange(!checked); true } },
    ) {
        Box(
            Modifier
                .offset { androidx.compose.ui.unit.IntOffset(((4.dp + 20.dp * pos).roundToPx()), 4.dp.roundToPx()) }
                .size(24.dp)
                .background(Color.White, CircleShape),
        )
    }
}

@Composable
fun SegmentedControl(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabledIndexes: Set<Int> = options.indices.toSet(),
) {
    val c = Pixie.colors
    val haptics = Pixie.haptics
    val pos by animateFloatAsState(selected.toFloat(), Pixie.motion.spatial(), label = "seg")
    val count = options.size
    val shape = RoundedCornerShape(Radii.sm)
    Box(
        modifier.fillMaxWidth().height(40.dp).background(c.surface2, shape).padding(3.dp),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val w = size.width / count
                    drawRoundRect(
                        c.surface3.copy(alpha = if (c.isDark) 1f else 1f),
                        topLeft = Offset(w * pos, 0f),
                        size = Size(w, size.height),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(9.dp.toPx()),
                    )
                },
        )
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { i, label ->
                val on = i in enabledIndexes
                val color by animateColorAsState(
                    if (i == selected) c.text else if (on) c.textSecondary else c.textTertiary,
                    Pixie.motion.effects(), label = "segText",
                )
                Box(
                    Modifier.weight(1f).fillMaxSize()
                        .pointerInput(i, on) { detectTapGestures { if (on) { if (i != selected) haptics.tick(); onSelect(i) } } }
                        .semantics(mergeDescendants = true) { role = Role.Tab; this.selected = i == selected; if (on) onClick { onSelect(i); true } },
                    contentAlignment = Alignment.Center,
                ) {
                    // Bei großer Schrift oder schmalem PC schrumpft die Beschriftung etwas, statt mit Punkten zu enden.
                    val st = Pixie.type.subhead
                    androidx.compose.foundation.text.BasicText(label, Modifier.padding(horizontal = 3.dp), style = st.copy(color = color), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = st.fontSize * 0.6f, maxFontSize = st.fontSize))
                }
            }
        }
    }
}

/** Gruppierte Fläche wie bei iOS: weiche Karte mit feiner Linie. */
@Composable
fun GroupCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = Pixie.colors
    val shape = RoundedCornerShape(Radii.lg)
    Column(
        modifier.fillMaxWidth().clip(shape).background(c.surface1, shape).hairBorder(c.line, shape),
        content = content,
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    PText(
        text.uppercase(), Pixie.type.caption2, modifier.padding(start = Space.lg, top = Space.xl, bottom = Space.sm),
        color = Pixie.colors.textTertiary,
    )
}

@Composable
fun SettingRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: PIcon? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.pressable(pressedScale = 0.985f, onClick = onClick) else Modifier)
            .padding(horizontal = Space.lg, vertical = 14.dp)
            .heightIn(min = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        if (icon != null) PIconView(icon, Pixie.colors.textSecondary, size = 22.dp)
        Column(Modifier.weight(1f)) {
            PText(title, Pixie.type.body, maxLines = 2)
            if (subtitle != null) PText(subtitle, Pixie.type.footnote, color = Pixie.colors.textSecondary)
        }
        trailing?.invoke()
    }
}

@Composable
fun PixieTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 8,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    accent: AccentPalette = Accents.all[0],
    trailing: @Composable (() -> Unit)? = null,
) {
    val c = Pixie.colors
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val border by animateColorAsState(if (focused) accent.a.copy(alpha = 0.8f) else c.line, Pixie.motion.effects(), label = "fieldBorder")
    val shape = RoundedCornerShape(Radii.md)
    Row(
        modifier.fillMaxWidth().background(c.surface2, shape).hairBorder(border, shape, if (focused) 1.dp else 0.5.dp)
            .padding(horizontal = Space.lg, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) PText(placeholder, Pixie.type.body, color = c.textTertiary, maxLines = 1)
            BasicTextField(
                value = value, onValueChange = onValueChange,
                textStyle = Pixie.type.body.copy(color = c.text),
                cursorBrush = SolidColor(accent.a),
                singleLine = singleLine, minLines = minLines, maxLines = maxLines,
                visualTransformation = visualTransformation,
                keyboardOptions = keyboardOptions, keyboardActions = keyboardActions,
                interactionSource = source,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        trailing?.invoke()
    }
}

@Composable
fun PixieProgressRing(progress: Float?, size: Dp = 28.dp, stroke: Dp = 3.dp, color: Color = Accents.all[0].a) {
    val track = Pixie.colors.line
    if (progress == null) {
        val t = rememberInfiniteTransition(label = "ring")
        val rot = t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "rot")
        Canvas(Modifier.size(size)) {
            val w = stroke.toPx()
            drawArc(track, 0f, 360f, false, Offset(w / 2, w / 2), Size(this.size.width - w, this.size.height - w), style = Stroke(w))
            drawArc(color, rot.value, 96f, false, Offset(w / 2, w / 2), Size(this.size.width - w, this.size.height - w), style = Stroke(w, cap = StrokeCap.Round))
        }
    } else {
        val p = animateFloatAsState(progress.coerceIn(0f, 1f), Pixie.motion.slow(), label = "ringP")
        Canvas(Modifier.size(size)) {
            val w = stroke.toPx()
            drawArc(track, 0f, 360f, false, Offset(w / 2, w / 2), Size(this.size.width - w, this.size.height - w), style = Stroke(w))
            drawArc(color, -90f, 360f * p.value, false, Offset(w / 2, w / 2), Size(this.size.width - w, this.size.height - w), style = Stroke(w, cap = StrokeCap.Round))
        }
    }
}

@Composable
fun PixieProgressBar(progress: Float, modifier: Modifier = Modifier, accent: AccentPalette = Accents.all[0]) {
    val p = animateFloatAsState(progress.coerceIn(0f, 1f), Pixie.motion.slow(), label = "barP")
    val track = Pixie.colors.surface3
    Canvas(modifier.fillMaxWidth().height(6.dp)) {
        val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = r)
        if (p.value > 0f) drawRoundRect(accent.brush, size = Size(size.width * p.value, size.height), cornerRadius = r)
    }
}

/** Zahl, die weich zum neuen Wert zählt, mit tabellarischen Ziffern. */
@Composable
fun AnimatedCount(value: Int, style: TextStyle = Pixie.type.numberLarge, color: Color = Pixie.colors.text) {
    val v by animateIntAsState(value, Pixie.motion.slow(700), label = "count")
    PText(v.toString(), style, color = color, maxLines = 1)
}

/** Platzhalter beim Laden: ruhiger Schimmer. */
@Composable
fun Modifier.shimmer(shape: Shape = RoundedCornerShape(Radii.sm)): Modifier {
    val c = Pixie.colors
    val t = rememberInfiniteTransition(label = "shimmer")
    val x = t.animateFloat(-1f, 2f, infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart), label = "x")
    return this.clip(shape).drawBehind {
        drawRect(c.surface2)
        val w = size.width
        val start = x.value * w
        drawRect(
            Brush.linearGradient(
                listOf(Color.Transparent, c.surface3, Color.Transparent),
                start = Offset(start - w * 0.4f, 0f), end = Offset(start + w * 0.4f, size.height * 0.3f),
            ),
        )
    }
}

/** Gestaffeltes Einblenden: kurze Verzögerung pro Eintrag, höchstens acht. */
@Composable
fun Modifier.staggerIn(index: Int, enabled: Boolean): Modifier {
    val motion = Pixie.motion
    val progress = remember { Animatable(if (enabled) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (enabled) {
            delay(motion.stagger(index).toLong())
            progress.animateTo(1f, motion.enter(380))
        }
    }
    return this.graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * 20.dp.toPx()
    }
}

@Composable
fun EmptyState(
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    accent: AccentPalette = Accents.all[0],
    action: (@Composable () -> Unit)? = null,
) {
    val t = rememberInfiniteTransition(label = "emptyBob")
    val bob = t.animateFloat(-5f, 5f, infiniteRepeatable(tween(2600, easing = androidx.compose.animation.core.FastOutSlowInEasing), RepeatMode.Reverse), label = "bob")
    val reveal = remember { Animatable(0f) }
    val motion = Pixie.motion
    LaunchedEffect(Unit) { reveal.animateTo(1f, motion.slow()) }
    Column(
        modifier.fillMaxWidth().padding(horizontal = 40.dp)
            .graphicsLayer { alpha = reveal.value; translationY = (1f - reveal.value) * 16.dp.toPx() },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.graphicsLayer { translationY = bob.value.dp.toPx() }) { PixieAvatar(size = 72.dp, accent = accent) }
        Spacer(Modifier.height(6.dp))
        PText(title, Pixie.type.title2, align = TextAlign.Center)
        PText(text, Pixie.type.callout, color = Pixie.colors.textSecondary, align = TextAlign.Center)
        if (action != null) { Spacer(Modifier.height(6.dp)); action() }
    }
}

@Composable
fun BoxScope.TopFade(height: Dp = 24.dp) {
    val bg = Pixie.colors.bg
    Box(
        Modifier.fillMaxWidth().height(height).align(Alignment.TopCenter)
            .background(Brush.verticalGradient(listOf(bg, bg.copy(alpha = 0f)))),
    )
}
