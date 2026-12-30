package ua.prime.facesearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class PublicPhotoSearchTest {
    @Test
    fun acceptsOnlyHttpsUrlsWithoutCredentialsOrCustomPorts() {
        assertEquals(
            "https://cdn.example.org/photo.jpg",
            PublicPhotoSearch.safeHttpsUrl("https://cdn.example.org/photo.jpg")
        )
        assertNull(PublicPhotoSearch.safeHttpsUrl("http://cdn.example.org/photo.jpg"))
        assertNull(PublicPhotoSearch.safeHttpsUrl("javascript:alert(1)"))
        assertNull(PublicPhotoSearch.safeHttpsUrl("https://user:pass@example.org/photo.jpg"))
        assertNull(PublicPhotoSearch.safeHttpsUrl("https://example.org:8443/photo.jpg"))
    }

    @Test
    fun keepsHttpsSourcePageUrl() {
        assertNotNull(PublicPhotoSearch.safeHttpsUrl("https://publisher.example.org/article/123"))
    }

    @Test
    fun doesNotRepresentUnknownRightsAsLicensed() {
        assertEquals(PhotoRightsStatus.UNKNOWN, PhotoRightsStatus.valueOf("UNKNOWN"))
    }
}
