package com.b00m.guard.data

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.Immutable
import com.b00m.guard.shizuku.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A user-facing permission made of one or more Android runtime permissions. */
data class PermGroup(val id: String, val label: String, val description: String, val perms: List<String>)

/** A special access controlled by an app op, e.g. running in background or reading the clipboard. */
data class OpDef(
    val op: String,
    val label: String,
    val description: String,
    /** Mode written when the user turns it off. */
    val denyMode: String,
    /** What "default" mode means for this op. Permission-style ops are off until granted. */
    val defaultAllowed: Boolean,
    /** Shown only if the app declares this permission; null means show for every app. */
    val requires: String? = null,
)

val PERM_GROUPS = listOf(
    PermGroup("location", "Location", "Precise, approximate and background location", listOf(
        "android.permission.ACCESS_COARSE_LOCATION", "android.permission.ACCESS_FINE_LOCATION",
        "android.permission.ACCESS_BACKGROUND_LOCATION")),
    PermGroup("camera", "Camera", "Take photos and record video", listOf("android.permission.CAMERA")),
    PermGroup("mic", "Microphone", "Record audio", listOf("android.permission.RECORD_AUDIO")),
    PermGroup("storage", "Files & media", "Photos, videos, music and shared storage", listOf(
        "android.permission.READ_EXTERNAL_STORAGE", "android.permission.WRITE_EXTERNAL_STORAGE",
        "android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO",
        "android.permission.READ_MEDIA_AUDIO", "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
        "android.permission.ACCESS_MEDIA_LOCATION")),
    PermGroup("contacts", "Contacts", "Read and change contacts and accounts", listOf(
        "android.permission.READ_CONTACTS", "android.permission.WRITE_CONTACTS", "android.permission.GET_ACCOUNTS")),
    PermGroup("phone", "Phone", "Calls, call log and phone state", listOf(
        "android.permission.READ_PHONE_STATE", "android.permission.READ_PHONE_NUMBERS",
        "android.permission.CALL_PHONE", "android.permission.ANSWER_PHONE_CALLS",
        "android.permission.READ_CALL_LOG", "android.permission.WRITE_CALL_LOG",
        "android.permission.ADD_VOICEMAIL", "android.permission.USE_SIP")),
    PermGroup("sms", "SMS", "Send and read text messages", listOf(
        "android.permission.SEND_SMS", "android.permission.RECEIVE_SMS", "android.permission.READ_SMS",
        "android.permission.RECEIVE_MMS", "android.permission.RECEIVE_WAP_PUSH")),
    PermGroup("calendar", "Calendar", "Read and change events", listOf(
        "android.permission.READ_CALENDAR", "android.permission.WRITE_CALENDAR")),
    PermGroup("nearby", "Nearby devices", "Bluetooth, Wi-Fi scanning and UWB", listOf(
        "android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT",
        "android.permission.BLUETOOTH_ADVERTISE", "android.permission.NEARBY_WIFI_DEVICES",
        "android.permission.UWB_RANGING")),
    PermGroup("notifications", "Notifications", "Post notifications", listOf("android.permission.POST_NOTIFICATIONS")),
    PermGroup("sensors", "Body sensors", "Heart rate and other body sensors", listOf(
        "android.permission.BODY_SENSORS", "android.permission.BODY_SENSORS_BACKGROUND")),
    PermGroup("activity", "Physical activity", "Steps and activity recognition", listOf(
        "android.permission.ACTIVITY_RECOGNITION")),
)

val SPECIAL_OPS = listOf(
    OpDef("RUN_ANY_IN_BACKGROUND", "Run in background", "Off stops it working while you are not using it", "ignore", true),
    OpDef("READ_CLIPBOARD", "Read clipboard", "See what you copy", "ignore", true),
    OpDef("ACTIVATE_VPN", "Start its own VPN", "Allow VPN activation without another prompt", "ignore", false),
    OpDef("MANAGE_EXTERNAL_STORAGE", "All files access", "Read and change every file in storage", "deny", false,
        "android.permission.MANAGE_EXTERNAL_STORAGE"),
    OpDef("SYSTEM_ALERT_WINDOW", "Display over other apps", "Draw on top of other apps", "deny", false,
        "android.permission.SYSTEM_ALERT_WINDOW"),
    OpDef("REQUEST_INSTALL_PACKAGES", "Install other apps", "Install unknown apps", "deny", false,
        "android.permission.REQUEST_INSTALL_PACKAGES"),
    OpDef("WRITE_SETTINGS", "Modify system settings", "Change system settings", "deny", false,
        "android.permission.WRITE_SETTINGS"),
    OpDef("SCHEDULE_EXACT_ALARM", "Alarms & reminders", "Wake the phone at exact times", "deny", false,
        "android.permission.SCHEDULE_EXACT_ALARM"),
    OpDef("GET_USAGE_STATS", "Usage access", "See which apps you use and when", "deny", false,
        "android.permission.PACKAGE_USAGE_STATS"),
)

@Immutable
data class GroupState(val group: PermGroup, val requested: List<String>, val granted: Boolean)

@Immutable
data class OpState(val def: OpDef, val allowed: Boolean?)

@Immutable
data class AppDetail(
    val versionName: String,
    val suspended: Boolean,
    val enabled: Boolean,
    val chainEnabled: Boolean?,
    val groups: List<GroupState>,
    val ops: List<OpState>,
    /** null = unknown (needs Shizuku). */
    val backgroundDataAllowed: Boolean?,
    /** null = unknown or unsupported on this Android version. */
    val networkingAllowed: Boolean?,
)

/** Reads and changes one app's permissions. Reads work without Shizuku where Android allows it. */
class Controls(private val context: Context, private val shell: Shell) {
    private val pm = context.packageManager

    val packageNetworkingSupported get() = Build.VERSION.SDK_INT >= 34

    /** Last known detail per app, so reopening a page draws its final layout on the first frame. */
    private val cache = android.util.LruCache<String, AppDetail>(48)

    fun cached(pkg: String): AppDetail? = cache.get(pkg)

    suspend fun load(pkg: String, uid: Int, privileged: Boolean = true): AppDetail? =
        loadFresh(pkg, uid, privileged)?.also { if (privileged || cache.get(pkg) == null) cache.put(pkg, it) }

    private suspend fun loadFresh(pkg: String, uid: Int, privileged: Boolean): AppDetail? = withContext(Dispatchers.IO) {
        val info = packageInfo(pkg) ?: return@withContext null
        val requested = info.requestedPermissions.orEmpty()
        val flags = info.requestedPermissionsFlags ?: IntArray(0)
        val grantedSet = HashSet<String>(requested.size)
        requested.forEachIndexed { i, p ->
            if (i < flags.size && flags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0) grantedSet += p
        }
        val requestedSet = requested.toHashSet()

        val groups = PERM_GROUPS.mapNotNull { g ->
            val req = g.perms.filter { it in requestedSet }
            if (req.isEmpty()) null else GroupState(g, req, req.any { it in grantedSet })
        }

        // One privileged round trip for every value that needs it.
        var opModes: Map<String, String>? = null
        var bgAllowed: Boolean? = null
        var netAllowed: Boolean? = null
        var chain: Boolean? = null
        if (privileged && shell.ready) {
            val script = buildString {
                append("cmd appops get ").append(Shell.q(pkg)).append("; echo '@@'; ")
                append("cmd netpolicy list restrict-background-blacklist; echo '@@'; ")
                if (packageNetworkingSupported) append("cmd connectivity get-package-networking-enabled ").append(Shell.q(pkg))
                    .append("; echo '@@'; cmd connectivity get-chain3-enabled")
            }
            val parts = shell.run(script).out.split("@@")
            if (parts.size >= 3) {
                val raw = parts[0].trim()
                if (raw.startsWith("No operations") || opLine.containsMatchIn(raw)) opModes = parseAppOps(raw)
                bgAllowed = parts[1].takeIf { it.contains("UIDs:", true) }?.let {
                    !Regex("""\b$uid\b""").containsMatchIn(it)
                }
                netAllowed = parseNetwork(parts[2])
                chain = parseNetwork(parts.getOrNull(3).orEmpty())
            }
        }

        val ops = SPECIAL_OPS.filter { it.requires == null || it.requires in requestedSet }.map { def ->
            val mode = opModes?.get(def.op) ?: if (opModes != null) "default" else null
            OpState(def, mode?.let { modeAllowed(def, it) })
        }

        AppDetail(info.versionName.orEmpty(),
            (info.applicationInfo?.flags ?: 0) and android.content.pm.ApplicationInfo.FLAG_SUSPENDED != 0,
            info.applicationInfo?.enabled ?: true,
            chain, groups, ops, bgAllowed, netAllowed)
    }

    private val user get() = android.os.Process.myUid() / 100000

    suspend fun setGroup(pkg: String, state: GroupState, grant: Boolean) = shell.run(buildString {
        append("failed=0; ")
        val permissions = if (grant) state.requested else state.requested.reversed()
        for (permission in permissions) {
            append("cmd package ${if (grant) "grant" else "revoke"} --user $user ${Shell.q(pkg)} ${Shell.q(permission)} || failed=1; ")
        }
        append("exit \$failed")
    })

    suspend fun setOp(pkg: String, def: OpDef, allow: Boolean) =
        shell.run("cmd appops set --user $user ${Shell.q(pkg)} ${def.op} ${if (allow) "allow" else def.denyMode}")

    suspend fun setBackgroundData(uid: Int, allow: Boolean) =
        shell.run("cmd netpolicy ${if (allow) "remove" else "add"} restrict-background-blacklist $uid")

    suspend fun enableChain() = shell.run("cmd connectivity set-chain3-enabled true")

    suspend fun setNetworking(pkg: String, allow: Boolean) =
        shell.run("cmd connectivity set-package-networking-enabled $allow ${Shell.q(pkg)}")

    suspend fun resetOps(pkg: String) = shell.run("cmd appops reset --user $user ${Shell.q(pkg)}")

    suspend fun pause(pkg: String, paused: Boolean) =
        shell.run("cmd package ${if (paused) "suspend" else "unsuspend"} --user $user ${Shell.q(pkg)}", rootOnly = true)

    /** Disables the app for this user: it disappears from the launcher and can't run until enabled. */
    suspend fun setEnabled(pkg: String, enabled: Boolean) =
        shell.run(if (enabled) "pm enable --user $user ${Shell.q(pkg)}" else "pm disable-user --user $user ${Shell.q(pkg)}")

    suspend fun stop(pkg: String) =
        shell.run("am force-stop --user $user ${Shell.q(pkg)}", rootOnly = true)

    private fun packageInfo(pkg: String): PackageInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of((PackageManager.GET_PERMISSIONS or PackageManager.MATCH_DISABLED_COMPONENTS).toLong()))
        } else {
            @Suppress("DEPRECATION") pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS or PackageManager.MATCH_DISABLED_COMPONENTS)
        }
    }.getOrNull()

    private fun modeAllowed(def: OpDef, mode: String) = when (mode) {
        "allow", "foreground" -> true
        "ignore", "deny", "errored" -> false
        else -> def.defaultAllowed
    }

    companion object {
        fun parseNetwork(raw: String): Boolean? = when (raw.substringAfterLast(':').trim()) {
            "allow", "true", "enabled" -> true
            "deny", "false", "disabled" -> false
            else -> null
        }

        private val opLine = Regex("^\\s*(?:Uid mode: )?([A-Z_0-9]+): ([a-z]+)", RegexOption.MULTILINE)

        /**
         * `appops get` prints "Uid mode: OP: mode" and "OP: mode; time=…" lines. A restriction at either
         * level wins, matching how Android enforces it.
         */
        fun parseAppOps(out: String): Map<String, String> {
            val result = HashMap<String, String>()
            for (raw in out.lineSequence()) {
                val m = opLine.find(raw) ?: continue
                val (op, mode) = m.destructured
                val prev = result[op]
                if (prev == null || mode == "ignore" || mode == "deny" || mode == "errored") result[op] = mode
            }
            return result
        }
    }
}
