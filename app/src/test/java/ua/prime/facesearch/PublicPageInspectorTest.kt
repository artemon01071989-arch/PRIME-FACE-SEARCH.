package ua.prime.facesearch

import java.net.InetAddress
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicPageInspectorTest {
    @Test
    fun rejectsPrivateAndSpecialUseIpv4Ranges() {
        val blocked = listOf(
            "10.0.0.1",
            "100.64.0.1",
            "127.0.0.1",
            "169.254.1.1",
            "172.16.0.1",
            "192.0.2.1",
            "192.168.1.1",
            "198.51.100.1",
            "203.0.113.1",
            "192.88.99.1",
            "224.0.0.1"
        )
        blocked.forEach { address ->
            assertFalse("$address must not be considered public",
                PublicPageInspector.isGloballyRoutable(InetAddress.getByName(address)))
        }
    }

    @Test
    fun acceptsPublicIpv4AndIpv6Addresses() {
        assertTrue(PublicPageInspector.isGloballyRoutable(InetAddress.getByName("1.1.1.1")))
        assertTrue(PublicPageInspector.isGloballyRoutable(InetAddress.getByName("2606:4700:4700::1111")))
    }

    @Test
    fun rejectsIpv6DocumentationAndUniqueLocalAddresses() {
        assertFalse(PublicPageInspector.isGloballyRoutable(InetAddress.getByName("2001:db8::1")))
        assertFalse(PublicPageInspector.isGloballyRoutable(InetAddress.getByName("fc00::1")))
        assertFalse(PublicPageInspector.isGloballyRoutable(InetAddress.getByName("2001:0:1::1")))
        assertFalse(PublicPageInspector.isGloballyRoutable(InetAddress.getByName("2002:0808:0808::1")))
        assertFalse(PublicPageInspector.isGloballyRoutable(InetAddress.getByName("64:ff9b::808:808")))
    }
}
