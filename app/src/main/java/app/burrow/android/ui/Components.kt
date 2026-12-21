package app.burrow.android.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.ripple
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.burrow.android.data.AppRepository

/** Grouped list section: muted footnote title, one rounded card, optional footer. */
@Composable
fun Section(
    title: String? = null,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val t = LocalTokens.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) {
            Text(title, style = Type.footnote, color = t.foregroundSecondary, modifier = Modifier.padding(horizontal = 16.dp))
        }
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Shape.group))
                .background(t.groupedCard),
            content = content,
        )
        if (footer != null) {
            Text(footer, style = Type.footnote, color = t.foregroundSecondary, modifier = Modifier.padding(horizontal = 16.dp))
        }
    }
}

@Composable
fun RowSeparator(inset: Dp = 16.dp) {
    Box(
        Modifier
            .padding(start = inset, end = 16.dp)
            .fillMaxWidth()
            .height(1.dp)
            .background(LocalTokens.current.separator)
    )
}

/** Row icon on a rounded-square tile, like iOS and T3 settings. Pass a transparent [bg] for a bare icon. */
@Composable
fun RowIcon(icon: ImageVector, tint: Color = LocalTokens.current.foreground, bg: Color = LocalTokens.current.selected) {
    Box(
        Modifier.size(36.dp).then(if (bg != Color.Transparent) Modifier.background(bg, RoundedCornerShape(11.dp)) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/** The whole row toggles the switch: a bigger target than the switch alone. */
@Composable
fun ToggleRow(
    label: String,
    checked: Boolean?,
    onChange: (Boolean) -> Unit,
    description: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    interactive: Boolean = true,
) {
    val t = LocalTokens.current
    val canToggle = enabled && checked != null
    RowLayout(
        modifier = if (canToggle) {
            Modifier.toggleable(value = checked!!, enabled = interactive, role = Role.Switch, onValueChange = onChange)
        } else Modifier,
        icon = icon?.let { { RowIcon(it, if (enabled) t.foreground else t.iconMuted) } },
        label = label,
        description = description,
        dim = !enabled,
    ) {
        if (checked == null) {
            Text("—", style = Type.body, color = t.foregroundSecondary, modifier = Modifier.width(52.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        } else {
            Switch(
                checked = checked,
                onCheckedChange = null, // the row handles the click
                enabled = enabled,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = t.primary,
                    checkedThumbColor = t.onPrimary,
                    uncheckedTrackColor = t.switchTrackOff,
                    uncheckedThumbColor = t.switchThumbOff,
                    uncheckedBorderColor = Color.Transparent,
                    disabledCheckedTrackColor = t.primary.copy(alpha = 0.4f),
                    disabledUncheckedTrackColor = t.switchTrackOff.copy(alpha = 0.5f),
                    disabledUncheckedBorderColor = Color.Transparent,
                ),
            )
        }
    }
}

@Composable
fun ActionRow(
    label: String,
    onClick: () -> Unit,
    description: String? = null,
    icon: ImageVector? = null,
    color: Color = LocalTokens.current.foreground,
    enabled: Boolean = true,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    RowLayout(
        modifier = Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        icon = icon?.let { { RowIcon(it, if (enabled) color else LocalTokens.current.iconMuted) } },
        label = label,
        labelColor = color,
        description = description,
        dim = !enabled,
        trailing = trailing ?: {},
    )
}

@Composable
fun RowLayout(
    modifier: Modifier,
    label: String,
    description: String? = null,
    icon: (@Composable () -> Unit)? = null,
    labelColor: Color = LocalTokens.current.foreground,
    dim: Boolean = false,
    trailing: @Composable RowScope.() -> Unit,
) {
    val t = LocalTokens.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = Shape.row)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        icon?.invoke()
        Column(Modifier.weight(1f)) {
            Text(label, style = Type.bodyMedium, color = if (dim) t.foregroundSecondary else labelColor)
            if (description != null) Text(description, style = Type.sm, color = t.foregroundSecondary)
        }
        trailing()
    }
}

@Composable
fun Notice(
    title: String,
    body: String,
    icon: ImageVector,
    bg: Color,
    fg: Color,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val t = LocalTokens.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Shape.group))
            .background(bg)
            .then(if (onAction != null) Modifier.clickable(onClick = onAction) else Modifier)
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        RowIcon(icon, fg, Color.Transparent)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Type.bodyMedium, color = t.foreground)
            Text(body, style = Type.sm, color = t.foregroundSecondary)
            if (action != null) {
                Spacer(Modifier.height(6.dp))
                Text(action, style = Type.smMedium, color = fg)
            }
        }
    }
}

@Composable
fun SearchField(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    val t = LocalTokens.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(t.search)
            .padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, tint = t.iconMuted, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(placeholder, style = Type.body, color = t.foregroundSecondary)
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = Type.body.copy(color = t.foreground),
                cursorBrush = SolidColor(t.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (value.isNotEmpty()) {
            IconBtn(Icons.Rounded.Close, "Clear search", onClick = { onChange("") }, size = 48.dp)
        }
    }
}

@Composable
fun Pill(label: String, selected: Boolean, onClick: () -> Unit) {
    val t = LocalTokens.current
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(if (selected) t.foreground else t.groupedCard)
            .selectable(selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = Type.smMedium, color = if (selected) t.screen else t.foreground)
    }
}

@Composable
fun IconBtn(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    size: Dp = 48.dp,
    tint: Color = LocalTokens.current.foreground,
    bg: Color = Color.Transparent,
) {
    // No clip: a circular clip path per row is costly while scrolling. Background + unbounded ripple look the same.
    Box(
        Modifier
            .size(size)
            .then(if (bg != Color.Transparent) Modifier.background(bg, CircleShape) else Modifier)
            .clickable(
                interactionSource = null,
                indication = ripple(bounded = false, radius = size / 2),
                role = Role.Button, onClickLabel = contentDescription, onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, tint = tint, modifier = Modifier.size(22.dp))
    }
}

@Composable
fun ScreenHeader(title: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBtn(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack, size = 48.dp)
        Spacer(Modifier.width(4.dp))
        Text(title, style = Type.heading, color = LocalTokens.current.foreground, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Icon from the bounded cache; decoded off the main thread only when the row is composed (visible). */
@Composable
fun AppIcon(repo: AppRepository, pkg: String, size: Dp = 40.dp) {
    val b = androidx.compose.runtime.remember(repo, pkg) { repo.cachedIcon(pkg) }
        ?: produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, repo, pkg) {
            value = repo.loadIcon(pkg)
        }.value
    if (b != null) {
        Image(b, contentDescription = null, modifier = Modifier.size(size))
    } else {
        Box(Modifier.size(size).clip(RoundedCornerShape(12.dp)).background(LocalTokens.current.groupedCard))
    }
}

@Composable
fun LoadingRows(count: Int) {
    val t = LocalTokens.current
    Column(Modifier.fillMaxWidth().background(t.groupedCard, RoundedCornerShape(Shape.group))) {
        repeat(count) { index ->
            Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(36.dp).background(t.separator, CircleShape))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.fillMaxWidth(if (index % 2 == 0) .48f else .62f).height(12.dp).background(t.separator, CircleShape))
                    Box(Modifier.fillMaxWidth(.78f).height(9.dp).background(t.separator, CircleShape))
                }
            }
        }
    }
}
