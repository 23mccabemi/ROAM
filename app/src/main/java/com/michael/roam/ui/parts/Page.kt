package com.michael.roam.ui.parts

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.michael.roam.ui.initials
import com.michael.roam.ui.theme.LocalRoamColors
import com.michael.roam.ui.theme.memberColor
import com.michael.roam.ui.theme.redNight

/** Everything lines up on this left edge. */
val Gutter = 20.dp

/** A full screen: a bar with back and the title, then content that scrolls. [bottom] stays put above the keyboard. */
@Composable
fun Page(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Surface also stops touches reaching the map underneath.
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)).statusBarsPadding().navigationBarsPadding().imePadding()) {
            if (onBack != null) Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                BackButton(onBack)
                Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() })
                actions()
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                if (onBack == null) BigTitle(title) else Spacer(Modifier.height(8.dp))
                content()
                Spacer(Modifier.height(32.dp))
            }
            if (bottom != null) Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 12.dp), content = bottom)
        }
    }
}

/** The title of a tab or a first-run step. */
@Composable
fun BigTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.headlineLarge, modifier = modifier.padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 12.dp).semantics { heading() })
}

/** Rows that belong together, on a rounded card. */
@Composable
fun CardGroup(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    if (title != null) Section(title) else Spacer(Modifier.height(12.dp))
    Surface(
        shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
    ) { Column(Modifier.padding(vertical = 4.dp), content = content) }
}

/** The icon at the start of a row. */
@Composable
fun RowIcon(icon: ImageVector, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
}

@Composable
fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack, modifier = Modifier.size(52.dp)) {
        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
    }
}

/** A heading inside a page. Space above it does the separating. */
@Composable
fun Section(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = Gutter, end = Gutter, top = 20.dp, bottom = 8.dp).semantics { heading() },
    )
}

@Composable
fun Hairline(start: Dp = Gutter) {
    HorizontalDivider(Modifier.padding(start = start), thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
fun Body(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyLarge, modifier = modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 4.dp))
}

@Composable
fun Small(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 4.dp),
    )
}

/** One row of a list. [value] sits on the right and wraps under the title when there's no room. */
@Composable
fun Line(
    title: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    value: String? = null,
    titleColor: Color = Color.Unspecified,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val large = largeText()
    Row(
        modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.semantics(mergeDescendants = true) {})
            .heightIn(min = 56.dp)
            .padding(horizontal = Gutter, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = titleColor)
            if (value != null && large) Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (value != null && !large) {
            Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
        }
        trailing?.invoke()
    }
}

/** True when text is large enough that side-by-side layouts should stack. */
@Composable
fun largeText(): Boolean = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.4f

@Composable
fun SwitchLine(title: String, detail: String?, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = on, role = Role.Switch, onValueChange = onChange).heightIn(min = 56.dp).padding(horizontal = Gutter, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = on, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = LocalRoamColors.current.action, checkedThumbColor = Color.White))
    }
}

/** The one thing this screen is for. */
@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = LocalRoamColors.current.action, contentColor = LocalRoamColors.current.onAction),
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) { Text(text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) }
}

@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) { Text(text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) }
}

@Composable
fun TextAction(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary, onClick: () -> Unit) {
    TextButton(onClick = onClick, shape = MaterialTheme.shapes.small, modifier = modifier.heightIn(min = 48.dp)) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = color)
    }
}

@Composable
fun IconAction(icon: ImageVector, label: String, tint: Color = MaterialTheme.colorScheme.onSurface, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(52.dp)) { Icon(icon, contentDescription = label, tint = tint) }
}

/** The same colour and letters as the person's pin on the map. */
@Composable
fun Avatar(name: String, color: Int, size: Dp = 40.dp) {
    val fill = memberColor(color)
    // Measured in dp, so the letters stay inside the circle at any text size.
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.foundation.layout.Box(Modifier.size(size).clip(CircleShape).background(fill).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Text(initials(name), color = Color.White, maxLines = 1, style = MaterialTheme.typography.titleSmall.copy(fontSize = with(density) { (size * 0.36f).toSp() }))
    }
}

@Composable
fun OneLine(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    Text(text, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

/** A short phrase to pick with one tap. */
@Composable
fun Choice(text: String, selected: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(
        selected = selected, onClick = onClick, shape = CircleShape,
        color = if (selected) c.primaryContainer else c.secondaryContainer,
        contentColor = if (selected) c.onPrimaryContainer else c.onSecondaryContainer,
        modifier = Modifier.heightIn(min = 44.dp),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) { Text(text, style = MaterialTheme.typography.bodyMedium) }
    }
}

/** One choice from a few, as a plain list. */
@Composable
fun <T> Options(options: List<T>, selected: T?, title: (T) -> String, detail: (T) -> String? = { null }, onPick: (T) -> Unit) {
    Column(Modifier.selectableGroup()) {
        options.forEach { o ->
            Row(
                Modifier.fillMaxWidth().selectable(selected = o == selected, role = Role.RadioButton, onClick = { onPick(o) }).heightIn(min = 56.dp).padding(horizontal = Gutter, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = o == selected, onClick = null)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(title(o), style = MaterialTheme.typography.bodyLarge)
                    detail(o)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
}

/**
 * The red filter, in a form that works on every supported phone. Android 9 and older can't blend
 * by saturation, so they get a plain red multiply over the dark theme.
 */
fun Modifier.nightRed(on: Boolean): Modifier = when {
    !on -> this
    Build.VERSION.SDK_INT >= 29 -> redNight(true)
    else -> drawWithContent {
        drawContent()
        drawRect(Color(0xFFFF2A1A), blendMode = BlendMode.Multiply)
    }
}

@Composable
fun RoamDialog(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).nightRed(LocalRedNight.current),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 20.dp, bottom = 8.dp), content = content)
        }
    }
}

@Composable
fun DialogTitle(text: String) {
    Text(text, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = Gutter).padding(bottom = 8.dp).semantics { heading() })
}

/** Asks before something that can't be undone or that interrupts the radio. */
@Composable
fun Confirm(title: String, text: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    RoamDialog(onDismiss) {
        DialogTitle(title)
        Body(text)
        DialogButtons(action, onDismiss) { onDismiss(); onConfirm() }
    }
}

@Composable
fun DialogButtons(action: String?, onDismiss: () -> Unit, onConfirm: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
        TextAction("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant, onClick = onDismiss)
        if (action != null) TextAction(action, onClick = onConfirm)
    }
}
