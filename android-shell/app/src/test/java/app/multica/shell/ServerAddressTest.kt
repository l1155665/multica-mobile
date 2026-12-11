package app.multica.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerAddressTest {
    @Test fun normalizeAndKeepExplicitPath() {
        val address = ServerAddress.parse(" HTTPS://Example.COM:443/workspace/inbox ")!!
        assertEquals("https://example.com/workspace/inbox", address.url)
        assertEquals(address.origin, ServerAddress.originOf("https://example.com/elsewhere?q=1#fragment"))
        assertEquals("https://[2001:db8::1]:8443/", ServerAddress.parse("https://[2001:db8::1]:8443")!!.url)
    }

    @Test fun portsAndHostsDefineDistinctOrigins() {
        val origin = ServerAddress.originOf("https://example.com/")
        assertNotEquals(origin, ServerAddress.originOf("https://example.com:8443/"))
        assertNotEquals(origin, ServerAddress.originOf("https://other.example.com/"))
        assertNull(ServerAddress.originOf("http://example.com/"))
    }

    @Test fun rejectInvalidOrCredentialBearingAddresses() {
        listOf("http://example.com", "//example.com", "https:///foo", "https://a:b@example.com",
            "https://example.com:0", "https://example.com:", "https://example.com:65536",
            "https://example.com?token=value", "https://example.com#foo", "https://example.com\\wrong"
        ).forEach { assertNull(it, ServerAddress.parse(it)) }
    }
}
