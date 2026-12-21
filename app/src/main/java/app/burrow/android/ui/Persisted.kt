package app.burrow.android.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext

/**
 * UI choices that should survive closing the app (tab, filter, chart metric, folded sections). The
 * value is read once, synchronously, so the first frame already shows the saved state: no flash of
 * the default. Writes use apply() and happen after the frame, off the critical path.
 */
@PublishedApi
internal fun uiPrefs(context: Context): SharedPreferences =
    context.applicationContext.getSharedPreferences("b00m_ui", Context.MODE_PRIVATE)

@Composable
inline fun <reified T : Enum<T>> persistedEnum(key: String, default: T): MutableState<T> {
    val sp = uiPrefs(LocalContext.current)
    val state = remember(key) {
        mutableStateOf(sp.getString(key, null)?.let { n -> enumValues<T>().firstOrNull { it.name == n } } ?: default)
    }
    LaunchedEffect(key) { snapshotFlow { state.value }.collect { sp.edit().putString(key, it.name).apply() } }
    return state
}

@Composable
fun persistedBoolean(key: String, default: Boolean): MutableState<Boolean> {
    val sp = uiPrefs(LocalContext.current)
    val state = remember(key) { mutableStateOf(sp.getBoolean(key, default)) }
    LaunchedEffect(key) { snapshotFlow { state.value }.collect { sp.edit().putBoolean(key, it).apply() } }
    return state
}
