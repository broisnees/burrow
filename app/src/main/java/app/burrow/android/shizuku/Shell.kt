package app.burrow.android.shizuku

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

enum class RootState { Available, Unknown, Checking, Granted, Denied }

enum class ShizukuState { NotInstalled, NotRunning, NeedsPermission, Ready }

data class ShellResult(val code: Int, val out: String) {
    val ok get() = code == 0
}

/**
 * Runs privileged shell commands (pm, appops, cmd) through Shizuku, which gives the app the same
 * rights as `adb shell` without root. Every call runs off the main thread.
 */
class Shell(private val context: Context) {
    private val commands = Mutex()
    private val detected = if (System.getenv("PATH").orEmpty().split(':').any {
        java.io.File(it, "su").canExecute()
    }) RootState.Available else RootState.Unknown
    // Approved before: start as Granted so the first frame matches the final one (no "Unlock" row
    // flashing while su answers). run() drops back to Denied the moment su actually fails.
    private val _root = MutableStateFlow(
        if (context.getSharedPreferences("b00m_shell", Context.MODE_PRIVATE).getBoolean(KEY_ROOT, false)) RootState.Granted else detected
    )
    val root = _root.asStateFlow()

    fun disconnectRoot() {
        _root.value = detected
        rootPrefs.edit().putBoolean(KEY_ROOT, false).apply()
        rootSession.close()
    }

    suspend fun checkRoot() {
        if (_root.value == RootState.Checking) return
        _root.value = RootState.Checking
        val result = commands.withLock { withContext(Dispatchers.IO) { execute("id -u", true) } }
        val granted = result.ok && result.out == "0"
        _root.value = if (granted) RootState.Granted else RootState.Denied
        rootPrefs.edit().putBoolean(KEY_ROOT, granted).apply()
    }

    private val rootPrefs by lazy { context.getSharedPreferences("b00m_shell", Context.MODE_PRIVATE) }

    /** Reconnects root at launch if the user approved it before, so root features just work. */
    suspend fun autoConnectRoot() {
        if (rootPrefs.getBoolean(KEY_ROOT, false) && _root.value != RootState.Granted) checkRoot()
    }

    private val _state = MutableStateFlow(compute())
    val state: StateFlow<ShizukuState> = _state.asStateFlow()

    private val binderReceived = Shizuku.OnBinderReceivedListener { _state.value = compute() }
    private val binderDead = Shizuku.OnBinderDeadListener { _state.value = compute() }
    private val permissionResult = Shizuku.OnRequestPermissionResultListener { _, _ -> _state.value = compute() }

    init {
        Shizuku.addBinderReceivedListenerSticky(binderReceived)
        Shizuku.addBinderDeadListener(binderDead)
        Shizuku.addRequestPermissionResultListener(permissionResult)
    }

    fun recheck() {
        _state.value = compute()
    }

    fun requestPermission() {
        if (Shizuku.pingBinder() && !Shizuku.shouldShowRequestPermissionRationale()) {
            Shizuku.requestPermission(REQUEST_CODE)
        }
    }

    private fun compute(): ShizukuState {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) {
            val installed = runCatching { context.packageManager.getPackageInfo(SHIZUKU_PKG, 0) }.isSuccess
            return if (installed) ShizukuState.NotRunning else ShizukuState.NotInstalled
        }
        val granted = runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        return if (granted) ShizukuState.Ready else ShizukuState.NeedsPermission
    }

    val ready get() = root.value == RootState.Granted || _state.value == ShizukuState.Ready

    /** One process per call; batch related commands into one script to avoid spawn cost. */
    suspend fun run(script: String, rootOnly: Boolean = false): ShellResult = commands.withLock {
        withContext(Dispatchers.IO) {
            val useRoot = root.value == RootState.Granted
            if (!useRoot && (rootOnly || !ready)) return@withContext ShellResult(-1, "Access unavailable")
            val result = execute(script, useRoot)
            if (useRoot && !result.ok && execute("id -u", true).out != "0") {
                _root.compareAndSet(RootState.Granted, RootState.Denied)
            }
            result
        }
    }

    private fun execute(script: String, root: Boolean): ShellResult =
        if (root) rootSession.run(script) else runCatching {
            val process = newProcess.invoke(null, arrayOf("sh", "-c", "exec 2>&1; $script"), null, null) as Process
            val output = java.util.concurrent.FutureTask {
                val out = process.inputStream.bufferedReader().use { it.readText() }
                ShellResult(process.waitFor(), out.trim())
            }
            kotlin.concurrent.thread(isDaemon = true) { output.run() }
            try {
                output.get(25, java.util.concurrent.TimeUnit.SECONDS)
            } finally {
                runCatching { process.destroy() }
            }
        }.getOrElse { ShellResult(-1, it.message ?: it.javaClass.simpleName) }

    private val rootSession = RootSession()

    /**
     * One long-lived `su` process for the whole app session. Root managers like Magisk show a
     * "granted Superuser rights" toast per `su` launch, so reusing one shell shows it once, and every
     * later command skips the process spawn too. Calls are already serialized by [commands].
     */
    private class RootSession {
        private var process: Process? = null
        private var input: java.io.Writer? = null
        private var output: java.io.BufferedReader? = null

        fun run(script: String): ShellResult = runCatching {
            val p = process?.takeIf { it.isAlive } ?: open()
            val marker = "__B00M_${System.nanoTime()}__"
            input!!.apply {
                // Subshell: an `exit` in the script ends only it. No stdin, so it can't eat our commands.
                write("( $script\n) </dev/null 2>&1; echo \"\n$marker \$?\"\n")
                flush()
            }
            val task = java.util.concurrent.FutureTask {
                val out = StringBuilder()
                while (true) {
                    val line = output!!.readLine() ?: return@FutureTask ShellResult(-1, out.toString().trim())
                    if (line.startsWith(marker)) {
                        return@FutureTask ShellResult(line.substringAfter(' ').trim().toIntOrNull() ?: -1, out.toString().trim())
                    }
                    out.append(line).append('\n')
                }
                @Suppress("UNREACHABLE_CODE") ShellResult(-1, "")
            }
            kotlin.concurrent.thread(isDaemon = true) { task.run() }
            try {
                task.get(25, java.util.concurrent.TimeUnit.SECONDS)
            } catch (e: Exception) {
                close() // Hung or broken: start a fresh shell next time.
                throw e
            }.also { if (!p.isAlive) close() }
        }.getOrElse { ShellResult(-1, it.message ?: it.javaClass.simpleName) }

        private fun open(): Process {
            close()
            val p = ProcessBuilder("su").redirectErrorStream(true).start()
            process = p
            input = p.outputStream.bufferedWriter()
            output = p.inputStream.bufferedReader()
            // Magisk toasts "granted Superuser rights" on every su launch, and Android restarts Burrow's
            // process often. Turn the toast and log off for Burrow only; other root managers ignore this.
            runCatching {
                input!!.write("magisk --sqlite \"UPDATE policies SET notification=0, logging=0 WHERE uid=${android.os.Process.myUid()}\" >/dev/null 2>&1\n")
                input!!.flush()
            }
            return p
        }

        fun close() {
            runCatching { input?.close() }
            runCatching { process?.destroy() }
            process = null; input = null; output = null
        }
    }

    fun closeRoot() = rootSession.close()

    companion object {
        private const val KEY_ROOT = "root_approved"
        const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
        private const val REQUEST_CODE = 7701

        /** Public in Shizuku 12, hidden (but kept) in 13; reflection is the documented escape hatch. */
        private val newProcess by lazy {
            Shizuku::class.java.getDeclaredMethod(
                "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java,
            ).apply { isAccessible = true }
        }

        /** Quote a value for sh. Package names are already safe, this guards everything else. */
        fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"
    }
}
