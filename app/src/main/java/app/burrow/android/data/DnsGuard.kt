package app.burrow.android.data

import android.content.Context
import android.util.Log
import app.burrow.android.B00mApp
import app.burrow.android.shizuku.RootState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Stops apps going around the website filter with their own encrypted DNS (Chrome's Secure DNS, apps
 * with DoH built in). Apps' HTTPS to the well-known public resolvers is rejected, so they fall back to
 * Android's Private DNS. Root only: it is an iptables chain, and the kernel forgets it at reboot, so
 * it is written again whenever root reconnects.
 *
 * The resolver of the Private DNS host in use is left out: Android 13+ may reach it over DoH itself,
 * tagged with the asking app's uid.
 */
class DnsGuard(private val app: B00mApp) {
    private val sp = app.getSharedPreferences("b00m_dns", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val _on = MutableStateFlow(sp.getBoolean(KEY_ON, false))
    val on: StateFlow<Boolean> = _on.asStateFlow()

    fun set(on: Boolean) {
        _on.value = on
        sp.edit().putBoolean(KEY_ON, on).apply()
        reapply()
    }

    fun reapply() {
        app.scope.launch { lock.withLock {
            if (app.shell.root.value != RootState.Granted) return@withLock
            val r = app.shell.run(if (_on.value) script(app.system.privateDnsHost()) else remove(), rootOnly = true)
            if (!r.ok) Log.w(TAG, "DNS bypass rules failed: ${r.out.take(200)}")
        } }
    }

    companion object {
        private const val TAG = "B00mDns"
        private const val KEY_ON = "block_bypass"
        private const val CHAIN = "b00m_dns"
        private const val APPS = "10000-2147483647" // Apps in every user and profile.

        /** Public resolvers by provider: v4 then v6. A provider is skipped when the Private DNS host is theirs. */
        private val RESOLVERS = mapOf(
            "google" to (listOf("8.8.8.8", "8.8.4.4") to listOf("2001:4860:4860::8888", "2001:4860:4860::8844")),
            "cloudflare" to (listOf("1.1.1.1", "1.0.0.1", "1.1.1.2", "1.0.0.2", "1.1.1.3", "1.0.0.3",
                "104.16.248.249", "104.16.249.249", "162.159.61.4", "172.64.41.4") to listOf(
                "2606:4700:4700::1111", "2606:4700:4700::1001", "2606:4700:4700::1112",
                "2606:4700:4700::1002", "2606:4700:4700::1113", "2606:4700:4700::1003")),
            "quad9" to (listOf("9.9.9.9", "149.112.112.112", "9.9.9.11", "149.112.112.11") to
                listOf("2620:fe::fe", "2620:fe::9", "2620:fe::11", "2620:fe::fe:11")),
            "adguard" to (listOf("94.140.14.14", "94.140.15.15", "94.140.14.15", "94.140.15.16") to
                listOf("2a10:50c0::ad1:ff", "2a10:50c0::ad2:ff")),
            "opendns" to (listOf("208.67.222.222", "208.67.220.220", "146.112.41.2") to
                listOf("2620:119:35::35", "2620:119:53::53")),
            "cleanbrowsing" to (listOf("185.228.168.9", "185.228.169.9") to emptyList()),
        )

        private fun providerOf(host: String?): String? {
            val h = host?.lowercase() ?: return null
            if (h == "one.one.one.one" || h.endsWith(".one.one.one.one")) return "cloudflare"
            return RESOLVERS.keys.firstOrNull { it in h }
        }

        /** Pure, so it is unit testable. */
        fun script(privateDns: String?): String = buildString {
            val skip = providerOf(privateDns)
            val use = RESOLVERS.filterKeys { it != skip }.values
            for ((bin, ips) in listOf("iptables" to use.flatMap { it.first }, "ip6tables" to use.flatMap { it.second })) {
                appendLine("$bin -w -N $CHAIN 2>/dev/null; $bin -w -F $CHAIN")
                if (ips.isNotEmpty()) {
                    val dst = ips.joinToString(",")
                    // DoH over TCP, and over QUIC (HTTP/3) on UDP.
                    appendLine("$bin -w -A $CHAIN -d $dst -p tcp --dport 443 -m owner --uid-owner $APPS -j REJECT --reject-with tcp-reset")
                    appendLine("$bin -w -A $CHAIN -d $dst -p udp --dport 443 -m owner --uid-owner $APPS -j REJECT")
                }
                appendLine("$bin -w -C OUTPUT -j $CHAIN 2>/dev/null || $bin -w -I OUTPUT 1 -j $CHAIN")
            }
            append("iptables -w -C OUTPUT -j $CHAIN && ip6tables -w -C OUTPUT -j $CHAIN")
        }

        fun remove(): String = listOf("iptables", "ip6tables").joinToString("\n") { bin ->
            "$bin -w -D OUTPUT -j $CHAIN 2>/dev/null; $bin -w -F $CHAIN 2>/dev/null; $bin -w -X $CHAIN 2>/dev/null"
        } + "\ntrue"
    }
}
