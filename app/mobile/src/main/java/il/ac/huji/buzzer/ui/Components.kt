package il.ac.huji.buzzer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import il.ac.huji.buzzer.ui.theme.Court
import il.ac.huji.buzzer.ui.theme.steady

val ScreenPadding = 20.dp
private val PanelShape = RoundedCornerShape(20.dp)
private val ControlShape = RoundedCornerShape(14.dp)

/** A screen with a title, content that scrolls, and an optional action that is always in reach. */
@Composable
fun ScreenFrame(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp)
                .padding(start = if (onBack == null) ScreenPadding else 8.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) { Icon(Icons.Back, contentDescription = "Back", tint = Court.colors.chalk) }
                Spacer(Modifier.width(4.dp))
            }
            Text(
                title,
                style = if (onBack == null) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineSmall,
                color = Court.colors.chalk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            actions()
        }
        val scroll = rememberScrollState()
        Column(
            Modifier.weight(1f).fillMaxWidth().fadeAtBottom(scroll).verticalScroll(scroll)
                .padding(start = ScreenPadding, end = ScreenPadding, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
        if (bottom != null) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = ScreenPadding, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = bottom,
            )
        }
    }
}

/** Shows that there is more below, instead of cutting a line of text in half. */
@Composable
fun Modifier.fadeAtBottom(scroll: ScrollState): Modifier {
    val floor = Court.colors.floor
    return drawWithContent {
        drawContent()
        if (scroll.canScrollForward) {
            val h = 36.dp.toPx()
            drawRect(
                Brush.verticalGradient(listOf(floor.copy(alpha = 0f), floor), size.height - h, size.height),
                Offset(0f, size.height - h),
                Size(size.width, h),
            )
        }
    }
}

@Composable
fun Panel(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    padding: PaddingValues = PaddingValues(18.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val click = if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier
    Column(
        modifier.fillMaxWidth().clip(PanelShape).background(Court.colors.panel).then(click).padding(padding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
fun PanelTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        color = Court.colors.chalk,
        modifier = modifier.semantics { heading() },
    )
}

@Composable
fun Body(text: String, modifier: Modifier = Modifier, color: Color = Court.colors.muted) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = color, modifier = modifier)
}

@Composable
fun MainButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    color: Color = Court.colors.ball,
    onColor: Color = Court.colors.onBall,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = ControlShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = color,
            contentColor = onColor,
            disabledContainerColor = Court.colors.raised,
            disabledContentColor = Court.colors.muted,
        ),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        modifier = modifier.fillMaxWidth().heightIn(min = 58.dp),
    ) { ButtonContent(text, icon) }
}

@Composable
fun QuietButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    color: Color = Court.colors.chalk,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = ControlShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Court.colors.raised,
            contentColor = color,
            disabledContainerColor = Court.colors.raised,
            disabledContentColor = Court.colors.muted,
        ),
        // The fill alone is close to the panel behind it. The outline keeps the button visible in the sun.
        border = BorderStroke(1.dp, Court.colors.line),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        modifier = modifier.heightIn(min = 50.dp),
    ) { ButtonContent(text, icon) }
}

@Composable
private fun ButtonContent(text: String, icon: ImageVector?) {
    if (icon != null) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
    }
    Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** One choice out of a few. All options are visible, so nothing is hidden in a menu. */
@Composable
fun <T> Choice(
    label: String,
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    text: (T) -> String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val c = Court.colors
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = c.muted)
        Row(
            Modifier.fillMaxWidth().clip(ControlShape).background(c.raised).border(1.dp, c.line, ControlShape)
                .padding(4.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (o in options) {
                val on = o == selected
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(11.dp))
                        .background(if (on) c.chalk else Color.Transparent)
                        .selectable(selected = on, enabled = enabled, role = Role.RadioButton) { onSelect(o) }
                        .heightIn(min = 48.dp).padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text(o),
                        style = MaterialTheme.typography.titleSmall,
                        color = if (on) c.floor else c.chalk,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    help: String? = null,
    error: Boolean = false,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
) {
    val c = Court.colors
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        supportingText = help?.let { { Text(it) } },
        isError = error,
        enabled = enabled,
        singleLine = singleLine,
        // "Done" closes the keyboard, so the Start button is back in view. Notes keep their Enter key.
        keyboardOptions = if (singleLine) keyboard.copy(imeAction = ImeAction.Done) else keyboard,
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        shape = ControlShape,
        textStyle = MaterialTheme.typography.titleMedium,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = c.chalk,
            unfocusedBorderColor = c.line,
            focusedLabelColor = c.chalk,
            unfocusedLabelColor = c.muted,
            focusedSupportingTextColor = c.muted,
            unfocusedSupportingTextColor = c.muted,
            cursorColor = c.ball,
            errorBorderColor = c.bad,
            errorLabelColor = c.bad,
            errorSupportingTextColor = c.bad,
            errorCursorColor = c.bad,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

/** A number with its unit and what it means. */
@Composable
fun Stat(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    unit: String? = null,
    color: Color = Court.colors.chalk,
    big: Boolean = false,
) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Row {
            Text(
                value,
                style = (if (big) MaterialTheme.typography.displayMedium else MaterialTheme.typography.headlineMedium).steady(),
                color = color,
                maxLines = 1,
                modifier = Modifier.alignByBaseline(),
            )
            if (unit != null) {
                Spacer(Modifier.width(4.dp))
                Text(
                    unit,
                    style = MaterialTheme.typography.labelMedium,
                    color = Court.colors.muted,
                    maxLines = 1,
                    modifier = Modifier.alignByBaseline(),
                )
            }
        }
        Text(label, style = MaterialTheme.typography.bodySmall, color = Court.colors.muted)
    }
}

/** Numbers side by side in equal columns. */
@Composable
fun StatRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

/** A name on the left and a value on the right. For details, not for the numbers people look at first. */
@Composable
fun DetailRow(name: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(name, style = MaterialTheme.typography.bodyMedium, color = Court.colors.muted)
        Spacer(Modifier.width(16.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium.steady(), color = Court.colors.chalk)
    }
}

@Composable
fun Rule() = HorizontalDivider(color = Court.colors.edge)

enum class Tone { GOOD, WARN, BAD, QUIET }

@Composable
fun toneColor(tone: Tone): Color = when (tone) {
    Tone.GOOD -> Court.colors.good
    Tone.WARN -> Court.colors.warn
    Tone.BAD -> Court.colors.bad
    Tone.QUIET -> Court.colors.muted
}

/** A state in words with a coloured dot. The words carry the meaning, the colour only helps. */
@Composable
fun StatusLabel(text: String, tone: Tone, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        val color = toneColor(tone)
        val dot = Modifier.size(10.dp).clip(CircleShape)
        Box(if (tone == Tone.QUIET) dot.border(2.dp, color, CircleShape) else dot.background(color))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.titleSmall, color = color, maxLines = 2)
    }
}

/** Something the person should know, with what to do about it. */
@Composable
fun Notice(text: String, tone: Tone, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    val color = toneColor(tone)
    Column(
        modifier.fillMaxWidth().clip(ControlShape).border(1.dp, color, ControlShape).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row {
            Icon(
                if (tone == Tone.GOOD) Icons.Check else if (tone == Tone.QUIET) Icons.Info else Icons.Warning,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(12.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = Court.colors.chalk)
        }
        action?.invoke()
    }
}

/** One line of a checklist. */
@Composable
fun CheckLine(ok: Boolean, text: String, detail: String? = null, missing: Tone = Tone.WARN) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (ok) Icons.Check else Icons.Close,
            contentDescription = if (ok) "Ready" else "Not ready",
            tint = toneColor(if (ok) Tone.GOOD else missing),
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.titleSmall, color = Court.colors.chalk, modifier = Modifier.weight(1f))
        if (detail != null) {
            Spacer(Modifier.width(12.dp))
            Text(detail, style = MaterialTheme.typography.bodyMedium.steady(), color = Court.colors.muted)
        }
    }
}

/** A line that opens another screen. */
@Composable
fun OpenRow(
    title: String,
    text: String,
    icon: ImageVector,
    badge: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Panel(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = Court.colors.chalk, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = Court.colors.chalk, modifier = Modifier.weight(1f, fill = false))
                    badge?.invoke()
                }
                Body(text)
            }
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Forward, contentDescription = null, tint = Court.colors.muted, modifier = Modifier.size(20.dp))
        }
    }
}

/** The same words on every screen that shows made-up numbers, so they are not taken for a recording. */
@Composable
fun SampleBadge(modifier: Modifier = Modifier) {
    val c = Court.colors
    Text(
        SampleData.BADGE,
        style = MaterialTheme.typography.labelSmall,
        color = c.warn,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, c.warn, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .semantics { contentDescription = SampleData.BADGE },
    )
}

/** A banner at the top of a sample screen. Real recordings never show this. */
@Composable
fun SampleBanner(text: String, modifier: Modifier = Modifier) {
    val c = Court.colors
    Column(
        modifier.fillMaxWidth().clip(ControlShape).border(1.dp, c.warn, ControlShape).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SampleBadge()
        Text(text, style = MaterialTheme.typography.bodyMedium, color = c.chalk)
    }
}

/** Shown while files are read. */
@Composable
fun Loading(text: String = "Reading the files") {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator(color = Court.colors.ball, modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
        Text(text, style = MaterialTheme.typography.bodyLarge, color = Court.colors.muted)
    }
}

/** A title and a sentence when a list or a result has nothing to show. */
@Composable
fun EmptyState(title: String, text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Panel(modifier) {
        PanelTitle(title)
        Body(text)
        action?.invoke()
    }
}

/** A title and one or two sentences, for a screen or a step that has nothing else to show. */
@Composable
fun Explain(title: String, text: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = Court.colors.chalk)
        Text(text, style = MaterialTheme.typography.bodyLarge, color = Court.colors.muted)
    }
}
