package app.burrow.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop

private val ITEM = 44.dp
private const val VISIBLE = 5

/** Swallows what the wheel doesn't use, so flicking past its end never drags the sheet behind it. */
private val keepScroll = object : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = available
    override suspend fun onPostFling(consumed: Velocity, available: Velocity) = available
}

/**
 * iOS-style wheel: flick, it snaps to the middle row and ticks. No keyboard. Only the middle row's
 * index is state, so scrolling recomposes once per step, not per frame.
 */
@Composable
fun Wheel(count: Int, value: Int, onValue: (Int) -> Unit, label: (Int) -> String, width: Dp = 64.dp) {
    val t = LocalTokens.current
    val state = rememberLazyListState(initialFirstVisibleItemIndex = value.coerceIn(0, count - 1))
    val itemPx = with(LocalDensity.current) { ITEM.toPx() }
    val center by remember {
        derivedStateOf {
            (state.firstVisibleItemIndex + if (state.firstVisibleItemScrollOffset > itemPx / 2) 1 else 0).coerceIn(0, count - 1)
        }
    }
    val haptics = LocalHapticFeedback.current
    val latest by rememberUpdatedState(onValue)
    LaunchedEffect(state) {
        snapshotFlow { center }.distinctUntilChanged().drop(1).collect {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            latest(it)
        }
    }
    Box(Modifier.width(width).height(ITEM * VISIBLE), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(ITEM).background(t.selected, RoundedCornerShape(12.dp)))
        LazyColumn(
            Modifier.fillMaxWidth().height(ITEM * VISIBLE).nestedScroll(keepScroll),
            state = state,
            flingBehavior = rememberSnapFlingBehavior(state),
            contentPadding = PaddingValues(vertical = ITEM * (VISIBLE / 2)),
        ) {
            items(count) { i ->
                val d = kotlin.math.abs(i - center)
                Box(Modifier.fillMaxWidth().height(ITEM), contentAlignment = Alignment.Center) {
                    Text(
                        label(i), textAlign = TextAlign.Center,
                        style = if (d == 0) Type.heading else Type.body,
                        color = when (d) { 0 -> t.foreground; 1 -> t.foregroundSecondary; else -> t.foregroundSecondary.copy(alpha = 0.45f) },
                    )
                }
            }
        }
    }
}

/** Hours and minutes (5-minute steps) as two wheels; [minutes] is minutes after midnight. */
@Composable
fun TimeWheels(minutes: Int, onChange: (Int) -> Unit) {
    val t = LocalTokens.current
    val h = minutes / 60
    val m = (minutes % 60) / 5
    val latest by rememberUpdatedState(minutes)
    androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
        Wheel(24, h, { onChange(it * 60 + latest % 60) }, { "%02d".format(it) })
        Text(":", style = Type.heading, color = t.foregroundSecondary, modifier = Modifier.width(12.dp), textAlign = TextAlign.Center)
        Wheel(12, m, { onChange(latest / 60 * 60 + it * 5) }, { "%02d".format(it * 5) })
    }
}
