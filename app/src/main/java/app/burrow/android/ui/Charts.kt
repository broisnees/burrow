package app.burrow.android.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Distinct, colour-blind-friendly hues for app segments; the rest is drawn neutral. */
val SegmentColors = listOf(Color(0xFF3B82F6), Color(0xFFA855F7), Color(0xFF14B8A6), Color(0xFFF59E0B))

/**
 * Seven bars, tap to select a day. Heights spring to new values, so switching between screen time and
 * data reads as one chart changing, not a redraw. One Canvas, no per-bar layout.
 */
@Composable
fun WeekChart(
    values: List<Float>,
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    average: Float?,
    description: String,
    modifier: Modifier = Modifier,
) {
    val t = LocalTokens.current
    val max = (values.maxOrNull() ?: 0f).coerceAtLeast(average ?: 0f).coerceAtLeast(1e-6f)
    val anims = remember(values.size) { List(values.size) { Animatable(0f) } }
    values.forEachIndexed { i, v ->
        LaunchedEffect(i, v, max) { anims[i].animateTo(v / max, spring(dampingRatio = 0.8f, stiffness = 380f)) }
    }
    val dash = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 10f)) }
    Column(modifier.fillMaxWidth()) {
        Canvas(
            Modifier.fillMaxWidth().height(148.dp)
                .semantics { contentDescription = description }
                .pointerInput(values.size) {
                    detectTapGestures { p -> onSelect((p.x / (size.width / values.size)).toInt().coerceIn(0, values.size - 1)) }
                },
        ) {
            val slot = size.width / values.size
            val barW = slot * 0.58f
            val radius = CornerRadius(barW / 3.2f)
            val top = 8.dp.toPx()
            val h = size.height - top
            for (i in values.indices) {
                val bh = (anims[i].value * h).coerceAtLeast(if (values[i] > 0) 4.dp.toPx() else 2.dp.toPx())
                drawRoundRect(
                    color = if (i == selected) t.primary else t.primary.copy(alpha = if (t.dark) 0.28f else 0.2f),
                    topLeft = Offset(i * slot + (slot - barW) / 2, size.height - bh),
                    size = Size(barW, bh),
                    cornerRadius = radius,
                )
            }
            if (average != null && average > 0f) {
                val y = size.height - (average / max) * h
                drawLine(t.foregroundSecondary.copy(alpha = 0.7f), Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx(), pathEffect = dash)
            }
        }
        if (labels.all { it.isNotEmpty() }) {
            Row(Modifier.fillMaxWidth()) {
                labels.forEachIndexed { i, l ->
                    Text(
                        l, style = Type.caption, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Clip,
                        color = if (i == selected) t.foreground else t.foregroundSecondary,
                        modifier = Modifier.weight(1f).height(24.dp),
                    )
                }
            }
        } else {
            // Sparse labels (30 days, 13 weeks): each centred under its bar, kept inside the card.
            Box(Modifier.fillMaxWidth().height(24.dp)) {
                labels.forEachIndexed { i, l ->
                    if (l.isEmpty()) return@forEachIndexed
                    Text(
                        l, style = Type.caption, maxLines = 1, softWrap = false,
                        color = if (i == selected) t.foreground else t.foregroundSecondary,
                        modifier = Modifier.layout { m, c ->
                            val placeable = m.measure(c.copy(minWidth = 0))
                            val slot = c.maxWidth.toFloat() / labels.size
                            val x = ((i + 0.5f) * slot - placeable.width / 2f).toInt().coerceIn(0, (c.maxWidth - placeable.width).coerceAtLeast(0))
                            layout(c.maxWidth, placeable.height) { placeable.place(x, 0) }
                        },
                    )
                }
            }
        }
    }
}

/** 24 thin bars for one day, with quarter-day labels. */
@Composable
fun HourChart(hours: List<Long>, description: String, modifier: Modifier = Modifier) {
    val t = LocalTokens.current
    val max = (hours.maxOrNull() ?: 0L).coerceAtLeast(1L).toFloat()
    val grow = remember { Animatable(0f) }
    LaunchedEffect(hours) { grow.snapTo(0f); launch { grow.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = 300f)) } }
    Column(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(96.dp).semantics { contentDescription = description }) {
            val slot = size.width / 24
            val barW = slot * 0.62f
            val radius = CornerRadius(barW / 2)
            for (i in 0 until 24) {
                val v = hours.getOrElse(i) { 0L } / max
                val bh = (v * size.height * grow.value).coerceAtLeast(2.dp.toPx())
                drawRoundRect(
                    color = if (v > 0f) t.primary.copy(alpha = 0.35f + 0.65f * v) else t.separator,
                    topLeft = Offset(i * slot + (slot - barW) / 2, size.height - bh),
                    size = Size(barW, bh), cornerRadius = radius,
                )
            }
        }
        Row(Modifier.fillMaxWidth()) {
            listOf("12 AM", "6 AM", "12 PM", "6 PM").forEach {
                Text(it, style = Type.caption, color = t.foregroundSecondary, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** Share of the day per app as one segmented bar, with a legend. [parts] are (label, value). */
@Composable
fun ShareBar(parts: List<Pair<String, Long>>, total: Long, format: (Long) -> String) {
    val t = LocalTokens.current
    if (total <= 0 || parts.isEmpty()) return
    val top = parts.take(SegmentColors.size)
    val rest = (total - top.sumOf { it.second }).coerceAtLeast(0)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            top.forEachIndexed { i, (_, v) ->
                if (v > 0) Box(Modifier.weight(v.toFloat()).height(10.dp).background(SegmentColors[i]))
            }
            if (rest > 0) Box(Modifier.weight(rest.toFloat()).height(10.dp).background(t.selected))
        }
        top.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { (label, v) ->
                    val i = top.indexOfFirst { it.first == label }
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(10.dp).background(SegmentColors[i], RoundedCornerShape(3.dp)))
                        Text(label, style = Type.sm, color = t.foreground, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(format(v), style = Type.sm, color = t.foregroundSecondary, maxLines = 1)
                    }
                }
                if (row.size == 1) Box(Modifier.weight(1f))
            }
        }
    }
}
