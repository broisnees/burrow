package com.b00m.guard.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private val SheetShape = RoundedCornerShape(topStart = Shape.group, topEnd = Shape.group)

/**
 * T3 mobile page: a header on the chrome colour, then the content on a sheet with rounded top
 * corners. One clip per page, never per row.
 */
@Composable
fun Page(header: @Composable () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val t = LocalTokens.current
    Column(Modifier.fillMaxSize().background(t.chrome)) {
        Box(Modifier.statusBarsPadding()) { header() }
        Box(Modifier.fillMaxSize().clip(SheetShape).background(t.screen), content = content)
    }
}

/** Header row: optional leading control, a single-line title, trailing icon buttons. */
@Composable
fun HeaderBar(
    title: String,
    leading: (@Composable () -> Unit)? = null,
    titleColor: Color = LocalTokens.current.foreground,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().height(64.dp).padding(start = if (leading == null) 20.dp else 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) { leading(); Spacer(Modifier.width(4.dp)) }
        Text(
            title, style = Type.heading, color = titleColor, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        actions()
    }
}

/** List section title with a count, optionally collapsible like T3's "Working 3 ⌄". */
@Composable
fun SectionHeader(title: String, count: Int? = null, expanded: Boolean? = null, onToggle: (() -> Unit)? = null) {
    val t = LocalTokens.current
    val rotation by animateFloatAsState(if (expanded == false) -90f else 0f, spring(stiffness = 900f), label = "chevron")
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(if (onToggle != null) Modifier.clickable(role = Role.Button, onClick = onToggle) else Modifier)
            .padding(horizontal = 20.dp)
            .semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = Type.bodyMedium, color = t.foregroundSecondary, modifier = Modifier.weight(1f), maxLines = 1)
        if (count != null) Text("$count", style = Type.bodyMedium, color = t.foregroundSecondary)
        if (expanded != null) {
            Icon(
                Icons.Rounded.KeyboardArrowDown, if (expanded) "Collapse" else "Expand", tint = t.iconMuted,
                modifier = Modifier.padding(start = 6.dp).size(20.dp).graphicsLayer { rotationZ = rotation },
            )
        }
    }
}

/**
 * Segmented control: a raised thumb slides between equal-width options with a spring, so the eye follows
 * the change. Labels ellipsize instead of wrapping at large font sizes. [icons] is optional, one per option.
 */
@Composable
fun <T> Segmented(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    icons: List<ImageVector>? = null,
) {
    val t = LocalTokens.current
    val index = options.indexOfFirst { it.first == selected }
    val slide by animateFloatAsState(index.coerceAtLeast(0).toFloat(), spring(dampingRatio = 0.86f, stiffness = 700f), label = "thumb")
    BoxWithConstraints(
        modifier.fillMaxWidth().heightIn(min = 48.dp).background(t.groupedCard, RoundedCornerShape(16.dp)).padding(4.dp),
    ) {
        val cell = maxWidth / options.size
        if (index >= 0) {
            Box(
                Modifier
                    .graphicsLayer { translationX = cell.toPx() * slide }
                    .matchParentSize().padding(end = cell * (options.size - 1))
                    .shadow(if (t.dark) 0.dp else 1.dp, RoundedCornerShape(12.dp), clip = false)
                    .background(t.thumb, RoundedCornerShape(12.dp)),
            )
        }
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            options.forEachIndexed { i, (value, label) ->
                val on = i == index
                Row(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .selectable(on, role = Role.Tab, interactionSource = null, indication = null) { onSelect(value) },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    icons?.getOrNull(i)?.let {
                        Icon(it, null, tint = if (on) t.foreground else t.iconMuted, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        label, style = if (on) Type.smMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) else Type.smMedium,
                        color = if (on) t.foreground else t.foregroundSecondary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

data class TabItem<T>(val value: T, val label: String, val icon: ImageVector, val badge: Int = 0)

/** T3 bottom tab bar: pill behind the selected icon, label below. */
@Composable
fun <T> BottomBar(items: List<TabItem<T>>, selected: T, onSelect: (T) -> Unit) {
    val t = LocalTokens.current
    Row(
        Modifier.fillMaxWidth().background(t.chrome).navigationBarsPadding().padding(vertical = 6.dp).selectableGroup(),
    ) {
        items.forEach { item ->
            val on = item.value == selected
            Column(
                Modifier
                    .weight(1f)
                    .selectable(on, role = Role.Tab, interactionSource = null, indication = null) { onSelect(item.value) }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    Modifier.width(60.dp).height(32.dp).background(if (on) t.selected else Color.Transparent, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(item.icon, null, tint = if (on) t.foreground else t.iconMuted, modifier = Modifier.size(22.dp))
                    if (item.badge > 0) {
                        Box(
                            Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 10.dp).size(8.dp)
                                .background(t.dangerForeground, CircleShape)
                        )
                    }
                }
                Text(
                    item.label, style = Type.footnote, color = if (on) t.foreground else t.foregroundSecondary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
