package app.burrow.android.data

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.provider.Settings
import androidx.compose.runtime.Immutable
import app.burrow.android.shizuku.Shell
import app.burrow.android.shizuku.ShellResult

@Immutable
data class SensorInfo(val name: String, val vendor: String, val kind: String, val powerMa: Float, val wakeUp: Boolean)

/** A filtering DNS server Android's Private DNS can point at. Hostname null = off. */
@Immutable
data class DnsPreset(val id: String, val label: String, val description: String, val host: String?)

val DNS_PRESETS = listOf(
    DnsPreset("off", "Off", "Your network's normal DNS", null),
    DnsPreset("adguard", "Block ads and trackers", "AdGuard DNS", "dns.adguard-dns.com"),
    DnsPreset("adguard-family", "Ads, trackers and adult sites", "AdGuard Family", "family.adguard-dns.com"),
    DnsPreset("cf-security", "Block malware", "Cloudflare for Families · security", "security.cloudflare-dns.com"),
    DnsPreset("cf-family", "Malware and adult sites", "Cloudflare for Families", "family.cloudflare-dns.com"),
    DnsPreset("quad9", "Block malware (privacy)", "Quad9", "dns.quad9.net"),
)

/**
 * Phone-wide switches that need root or Shizuku: sensors, camera and microphone kill switches,
 * Private DNS website filtering, the Magisk hosts blocklist and batch permission changes.
 */
class SystemControls(private val context: Context, private val shell: Shell) {
    private val user get() = android.os.Process.myUid() / 100000

    val sensors: List<SensorInfo> by lazy {
        context.getSystemService(SensorManager::class.java).getSensorList(Sensor.TYPE_ALL).map {
            SensorInfo(
                it.name, it.vendor,
                it.stringType.substringAfterLast('.').replace('_', ' ').replaceFirstChar(Char::uppercase),
                it.power, it.isWakeUpSensor,
            )
        }.sortedBy { it.kind }
    }

    /** Stops (or restores) sensor data for these apps. Android forgets this on reboot, so we re-apply. */
    suspend fun setSensorsBlocked(pkgs: Collection<String>, blocked: Boolean): ShellResult = shell.run(
        pkgs.joinToString("; ") {
            if (blocked) "cmd sensorservice set-uid-state ${Shell.q(it)} idle --user $user"
            else "cmd sensorservice reset-uid-state ${Shell.q(it)} --user $user"
        }
    )

    val privacyToggles get() = android.os.Build.VERSION.SDK_INT >= 31

    /** Current state of the camera or microphone kill switch; false where Android won't say. */
    fun privacyEnabled(camera: Boolean): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 31) return false
        val spm = context.getSystemService(android.hardware.SensorPrivacyManager::class.java) ?: return false
        val sensor = if (camera) 2 else 1 // SensorPrivacyManager.Sensors.CAMERA / MICROPHONE
        // The query is a system API on some releases; read it reflectively and fall back to "off".
        return runCatching {
            spm.javaClass.getMethod("isSensorPrivacyEnabled", Int::class.javaPrimitiveType).invoke(spm, sensor) as Boolean
        }.getOrDefault(false)
    }

    /** Phone-wide camera or microphone kill switch (Android 12+). */
    suspend fun setPrivacy(sensor: String, blocked: Boolean) =
        shell.run("cmd sensor_privacy ${if (blocked) "enable" else "disable"} $user $sensor")

    fun privateDnsHost(): String? {
        val cr = context.contentResolver
        val mode = Settings.Global.getString(cr, "private_dns_mode")
        return if (mode == "hostname") Settings.Global.getString(cr, "private_dns_specifier") else null
    }

    suspend fun setPrivateDns(host: String?) = shell.run(
        if (host == null) "settings put global private_dns_mode opportunistic"
        else "settings put global private_dns_specifier ${Shell.q(host)}; settings put global private_dns_mode hostname"
    )

    /** Magisk's systemless hosts module: present once the user enables it in Magisk and reboots. */
    suspend fun hostsAvailable() = shell.run("test -f $HOSTS && echo yes", rootOnly = true).out == "yes"

    suspend fun readBlockedDomains(): List<String> =
        shell.run("cat $HOSTS", rootOnly = true).takeIf { it.ok }?.out.orEmpty().lineSequence()
            .map { it.trim() }.filter { it.startsWith("0.0.0.0 ") }.map { it.removePrefix("0.0.0.0 ").trim() }
            .distinct().toList()

    /** Rewrites the hosts file in place so Magisk's bind mount keeps seeing it. */
    suspend fun writeBlockedDomains(domains: List<String>): ShellResult {
        val body = buildString {
            append("127.0.0.1 localhost\n::1 ip6-localhost\n")
            for (d in domains) append("0.0.0.0 ").append(d).append('\n').append(":: ").append(d).append('\n')
        }
        return shell.run("cat > $HOSTS <<'B00M_EOF'\n${body}B00M_EOF", rootOnly = true)
    }

    /** User apps currently granted any permission in [group], with the permissions to revoke. */
    suspend fun holdersOf(group: PermGroup): Map<String, List<String>> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        pm.getInstalledPackages(android.content.pm.PackageManager.GET_PERMISSIONS).asSequence()
            .filter { (it.applicationInfo?.flags ?: 0) and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0 }
            .filter { it.packageName != context.packageName }
            .mapNotNull { info ->
                val req = info.requestedPermissions ?: return@mapNotNull null
                val flags = info.requestedPermissionsFlags ?: return@mapNotNull null
                val granted = req.indices.filter {
                    req[it] in group.perms && flags[it] and android.content.pm.PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
                }.map { req[it] }
                if (granted.isEmpty()) null else info.packageName to granted
            }.toMap()
    }

    /** Revokes one permission group from many apps in a single shell round trip. */
    suspend fun revokeEverywhere(holders: Map<String, List<String>>) = shell.run(buildString {
        for ((pkg, perms) in holders) for (p in perms) {
            append("cmd package revoke --user $user ${Shell.q(pkg)} ${Shell.q(p)} 2>/dev/null; ")
        }
        append("true")
    })

    /** Grants B00M usage access through root or Shizuku, so the user skips the settings screen. */
    /** Package set as Always-on VPN, or null. Android keeps it in a hidden setting, so this needs the shell. */
    suspend fun alwaysOnVpnApp(): String? =
        shell.run("settings get secure always_on_vpn_app").takeIf { it.ok }?.out?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

    /** "Mobile data always active": keeps mobile data up behind Wi-Fi, which per-app routing needs. Readable without access. */
    fun mobileDataAlwaysOn(): Boolean =
        Settings.Global.getInt(context.contentResolver, "mobile_data_always_on", 0) == 1

    suspend fun setMobileDataAlwaysOn(on: Boolean) = shell.run("settings put global mobile_data_always_on ${if (on) 1 else 0}")

    suspend fun grantUsageAccess() = shell.run("cmd appops set ${context.packageName} GET_USAGE_STATS allow")

    companion object {
        const val HOSTS = "/data/adb/modules/hosts/system/etc/hosts"

        fun validDomain(s: String) = Regex("^(?=.{1,253}$)([a-z0-9-]{1,63}\\.)+[a-z]{2,63}$").matches(s)
    }
}
