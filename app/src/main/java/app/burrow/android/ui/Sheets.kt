package app.burrow.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Closes a sheet with its slide-down animation. The action runs first, so the screen behind updates at once. */
@Stable
class SheetCloser internal constructor(private val scope: CoroutineScope, private val hide: suspend () -> Unit, private val done: () -> Unit) {
    operator fun invoke(action: () -> Unit = {}) {
        action()
        scope.launch { hide() }.invokeOnCompletion { done() }
    }
}

/**
 * T3 mobile bottom sheet: drag handle, title and subtitle, then grouped cards and full-width buttons.
 * Replaces Material alert dialogs everywhere so pickers sit where the thumb is.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(
    onDismiss: () -> Unit,
    title: String,
    subtitle: String? = null,
    scrollable: Boolean = true,
    content: @Composable ColumnScope.(close: SheetCloser) -> Unit,
) {
    val t = LocalTokens.current
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val close = remember(state, onDismiss) { SheetCloser(scope, { state.hide() }, onDismiss) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        shape = RoundedCornerShape(topStart = Shape.group, topEnd = Shape.group),
        containerColor = t.screen,
        contentColor = t.foreground,
        tonalElevation = 0.dp,
        scrimColor = Color.Black.copy(alpha = if (t.dark) 0.6f else 0.32f),
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(width = 36.dp, height = 4.dp).background(t.border, CircleShape))
        },
    ) {
        val maxHeight = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.88f).dp
        Column(Modifier.heightIn(max = maxHeight).navigationBarsPadding().imePadding()) {
            Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = Type.heading, color = t.foreground)
                if (subtitle != null) Text(subtitle, style = Type.sm, color = t.foregroundSecondary)
            }
            // No stretch overscroll: a sheet that fits never moves under a tap, and a long one stops dead at its ends.
            @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.LocalOverscrollConfiguration provides null) {
                Column(
                    Modifier
                        .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) { content(close) }
            }
        }
    }
}

/** One rounded card holding rows, as on every T3 page. */
@Composable
fun SheetGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().background(LocalTokens.current.groupedCard, RoundedCornerShape(20.dp)).selectableGroup(),
        content = content,
    )
}

/** Filled circle with a check when selected, an empty ring otherwise. */
@Composable
fun SelectMark(selected: Boolean) {
    val t = LocalTokens.current
    Box(
        Modifier.size(24.dp).then(
            if (selected) Modifier.background(t.primary, CircleShape) else Modifier.border(2.dp, t.iconMuted, CircleShape)
        ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(Icons.Rounded.Check, null, tint = t.onPrimary, modifier = Modifier.size(16.dp))
    }
}

data class Choice<T>(val value: T, val label: String, val description: String? = null, val icon: ImageVector? = null)

/** A row in a sheet. [selected] null means it is an action (chevron), not an option. */
@Composable
fun SheetRow(
    label: String,
    onClick: () -> Unit,
    description: String? = null,
    icon: ImageVector? = null,
    selected: Boolean? = null,
    color: Color = LocalTokens.current.foreground,
) {
    val t = LocalTokens.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Shape.row)
            .then(
                if (selected != null) Modifier.selectable(selected, role = Role.RadioButton, onClick = onClick)
                else Modifier.clickable(role = Role.Button, onClick = onClick)
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) IconTile(icon, if (color == t.foreground) t.foreground else color)
        Column(Modifier.weight(1f)) {
            Text(label, style = Type.bodyMedium, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (description != null) Text(description, style = Type.sm, color = t.foregroundSecondary)
        }
        when (selected) {
            null -> Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = t.iconMuted, modifier = Modifier.size(20.dp))
            else -> SelectMark(selected)
        }
    }
}

enum class ButtonKind { Primary, Neutral, Danger }

/** Full-width pill button, 52 dp tall: the big thumb target at the bottom of a sheet. */
@Composable
fun SheetButton(label: String, onClick: () -> Unit, kind: ButtonKind = ButtonKind.Primary, enabled: Boolean = true, modifier: Modifier = Modifier) {
    val t = LocalTokens.current
    val (bg, fg) = when (kind) {
        ButtonKind.Primary -> t.primary to t.onPrimary
        ButtonKind.Neutral -> t.groupedCard to t.foreground
        ButtonKind.Danger -> t.danger to t.dangerForeground
    }
    Box(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(if (enabled) bg else t.groupedCard, CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = Type.bodyMedium, color = if (enabled) fg else t.foregroundSecondary,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 16.dp))
    }
}

/** Single choice: tap applies at once and the sheet slides away. No confirm step. */
@Composable
fun <T> ChoiceSheet(
    title: String,
    options: List<Choice<T>>,
    selected: T?,
    onPick: (T) -> Unit,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    showMarks: Boolean = true,
) {
    Sheet(onDismiss, title, subtitle) { close ->
        SheetGroup {
            options.forEachIndexed { i, o ->
                if (i > 0) RowSeparator(if (o.icon != null) 66.dp else 16.dp)
                SheetRow(o.label, { close { onPick(o.value) } }, o.description, o.icon,
                    selected = if (showMarks) o.value == selected else null)
            }
        }
    }
}

/** Yes or no, with the consequence spelled out. */
@Composable
fun ConfirmSheet(
    title: String,
    message: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = false,
    icon: ImageVector? = null,
) {
    val t = LocalTokens.current
    Sheet(onDismiss, title) { close ->
        Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (icon != null) IconTile(icon, if (danger) t.dangerForeground else t.primary, if (danger) t.danger else t.update)
            Text(message, style = Type.body, color = t.foregroundSecondary, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(4.dp))
        SheetButton(confirm, { close(onConfirm) }, if (danger) ButtonKind.Danger else ButtonKind.Primary)
        SheetButton("Cancel", { close() }, ButtonKind.Neutral)
    }
}

/** Rounded-square icon tile used by rows and sheets. */
@Composable
fun IconTile(icon: ImageVector, tint: Color = LocalTokens.current.foreground, bg: Color = LocalTokens.current.selected, size: androidx.compose.ui.unit.Dp = 36.dp) {
    Box(Modifier.size(size).background(bg, RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
    }
}
