package app.burrow.android.data

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.PackageInfo
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Collator

@Immutable
data class AppEntry(
    val pkg: String,
    val label: String,
    val uid: Int,
    val isSystem: Boolean,
    val usesInternet: Boolean,
    val enabled: Boolean = true,
    /** Lower-cased label + package, computed once so search never allocates per keystroke per row. */
    val searchKey: String,
)

/**
 * Installed apps, loaded once off the main thread and refreshed only when a package changes.
 * Icons load lazily for visible rows into a byte-capped cache.
 */
class AppRepository(private val context: Context, private val scope: CoroutineScope) {
    private val pm: PackageManager = context.packageManager
    private val snapshot = java.io.File(context.filesDir, "apps.snapshot")
    /** pkg -> (lastUpdateTime, label). Loading a label opens the app's APK (~1 ms each, 350 apps); reuse unchanged ones. */
    private val labels = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, String>>()
    private val locale get() = context.resources.configuration.locales[0].toLanguageTag()
    // The last list, read on the main thread (one ~30 KB file, a few ms) so the first frame shows real
    // rows instead of placeholders. The fresh load replaces it; equal lists cause no recomposition.
    private val _apps = MutableStateFlow(readSnapshot())
    val apps: StateFlow<List<AppEntry>?> = _apps.asStateFlow()

    private var loadJob: Job? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    private val iconDispatcher = Dispatchers.IO.limitedParallelism(4)
    private val iconSizePx = (40 * context.resources.displayMetrics.density).toInt()

    /** Budget: 6 MB of decoded icons (~600 icons at 40dp/xxhdpi). Evicts least recently shown. */
    private val iconCache = object : LruCache<String, ImageBitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    init {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(context, object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action == Intent.ACTION_PACKAGE_REMOVED && i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                val pkg = i.data?.schemeSpecificPart ?: return
                iconCache.remove(pkg)
                if (_apps.value == null) refresh() else updatePackage(pkg)
            }
        }, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        if (_apps.value == null) refresh()
        // With a snapshot on screen, check for changes after startup so the first frames get the CPU.
        else scope.launch { kotlinx.coroutines.delay(1_500); if (loadJob == null) refresh() }
    }

    fun refresh() {
        loadJob?.cancel()
        loadJob = scope.launch {
            val fresh = withContext(Dispatchers.IO) { load() }
            if (fresh != _apps.value) {
                _apps.value = fresh
                withContext(Dispatchers.IO) { writeSnapshot(fresh) }
            }
        }
    }

    private fun readSnapshot(): List<AppEntry>? = runCatching {
        if (!snapshot.exists()) return null
        val lines = snapshot.readLines()
        val sameLocale = lines.firstOrNull() == "#$locale"
        lines.mapNotNull { line ->
            val f = line.split('\t')
            if (f.size < 5) return@mapNotNull null
            if (sameLocale) f[4].toLongOrNull()?.let { labels[f[0]] = it to f[1] }
            val bits = f[3].toInt()
            AppEntry(f[0], f[1], f[2].toInt(), bits and 1 != 0, bits and 2 != 0, bits and 4 != 0,
                searchKey = (f[1] + " " + f[0]).lowercase())
        }.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun writeSnapshot(list: List<AppEntry>) = runCatching {
        val tmp = java.io.File(snapshot.path + ".tmp")
        tmp.bufferedWriter().use { w ->
            w.append('#').append(locale).append('\n')
            list.forEach { a ->
                val bits = (if (a.isSystem) 1 else 0) or (if (a.usesInternet) 2 else 0) or (if (a.enabled) 4 else 0)
                // Labels never hold tabs or newlines in practice; strip them to be safe.
                w.append(a.pkg).append('\t').append(a.label.replace('\t', ' ').replace('\n', ' '))
                    .append('\t').append(a.uid.toString()).append('\t').append(bits.toString())
                    .append('\t').append((labels[a.pkg]?.first ?: 0L).toString()).append('\n')
            }
        }
        tmp.renameTo(snapshot)
    }

    /** Test seam: perf tests load a synthetic worst-case list (1000+ apps). */
    @androidx.annotation.VisibleForTesting
    fun replaceForTest(list: List<AppEntry>) {
        loadJob?.cancel()
        _apps.value = list
    }

    /** Synchronous load for measurement. */
    @androidx.annotation.VisibleForTesting
    fun loadNowForTest(): List<AppEntry> = load()

    @Volatile private var index: Pair<List<AppEntry>, Map<String, AppEntry>>? = null

    /** O(1) lookup; the index is rebuilt only when the list itself changes. */
    fun find(pkg: String): AppEntry? {
        val list = _apps.value ?: return null
        val cached = index
        val map = if (cached != null && cached.first === list) cached.second
        else list.associateBy { it.pkg }.also { index = list to it }
        return map[pkg]
    }

    private fun load(): List<AppEntry> {
        val flags = PackageManager.GET_PERMISSIONS or PackageManager.MATCH_DISABLED_COMPONENTS
        val packages = if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION") pm.getInstalledPackages(flags)
        }
        val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
        return packages.mapNotNull(::entry).sortedWith { a, b -> collator.compare(a.label, b.label) }
    }

    private fun entry(info: PackageInfo): AppEntry? {
        val ai = info.applicationInfo ?: return null
        if (info.packageName == context.packageName) return null
        val cached = labels[info.packageName]
        val label = if (cached != null && cached.first == info.lastUpdateTime) cached.second
        else ai.loadLabel(pm).toString().also { labels[info.packageName] = info.lastUpdateTime to it }
        return AppEntry(
            pkg = info.packageName, label = label, uid = ai.uid,
            isSystem = (ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0,
            usesInternet = info.requestedPermissions?.contains(Manifest.permission.INTERNET) == true,
            enabled = ai.enabled,
            searchKey = (label + " " + info.packageName).lowercase(),
        )
    }

    // Serialize broadcasts so two closely spaced updates never overwrite one another.
    private fun updatePackage(pkg: String) {
        val previous = loadJob
        loadJob = scope.launch {
            previous?.join()
            val list = _apps.value ?: return@launch
            _apps.value = withContext(Dispatchers.IO) {
                val next = try {
                    @Suppress("DEPRECATION")
                    entry(pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS or PackageManager.MATCH_DISABLED_COMPONENTS))
                } catch (_: PackageManager.NameNotFoundException) { null }
                val old = list.firstOrNull { it.pkg == pkg }
                if (next == old) return@withContext list
                val updated = list.filterNot { it.pkg == pkg }.toMutableList()
                if (next != null) {
                    val order = Collator.getInstance().apply { strength = Collator.PRIMARY }
                    val i = updated.binarySearch { order.compare(it.label, next.label) }
                    updated.add(if (i < 0) i.inv() else i, next)
                }
                updated
            }
        }
    }

    fun cachedIcon(pkg: String): ImageBitmap? = iconCache.get(pkg)

    suspend fun loadIcon(pkg: String): ImageBitmap? = withContext(iconDispatcher) {
        iconCache.get(pkg) ?: runCatching {
            pm.getApplicationIcon(pkg).toBitmap(iconSizePx, iconSizePx).asImageBitmap()
        }.getOrNull()?.also { iconCache.put(pkg, it) }
    }
}
