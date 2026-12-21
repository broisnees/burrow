package app.burrow.android.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsGuardTest {
    @Test fun skipsTheProviderInUse() {
        val s = DnsGuard.script("family.adguard-dns.com")
        assertFalse("94.140.14.14" in s)
        assertTrue("8.8.8.8" in s && "1.1.1.1" in s && "2606:4700:4700::1111" in s)
    }

    @Test fun cloudflareAliasIsRecognised() {
        assertFalse("1.1.1.1," in DnsGuard.script("one.one.one.one"))
    }

    @Test fun blocksEveryResolverWithoutPrivateDns() {
        val s = DnsGuard.script(null)
        assertTrue("94.140.14.14" in s && "9.9.9.9" in s)
        assertTrue(s.trimEnd().endsWith("ip6tables -w -C OUTPUT -j b00m_dns"))
    }
}
