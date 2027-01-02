package com.nuvio.tv.livetv.multiview

import android.app.Application
import androidx.media3.common.C
import androidx.media3.common.util.Util
import com.nuvio.tv.livetv.data.DrmSecretBox
import com.nuvio.tv.livetv.model.DrmInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Protected channels: the keys and the kind of stream, however the playlist writes them. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class LiveTvDrmSourceTest {
    private val kid = "e4cce7421f2843fe94915343372ba185"
    private val key = "a55effc1eb5ccf1af1c4f09abbb1cd39"
    private val builder = LiveTvMediaSourceBuilder()

    @Test
    fun keysAreReadInEveryForm() {
        assertEquals("$kid:$key", builder.clearKeyPairs("$kid:$key"))
        assertEquals("$kid:$key", builder.clearKeyPairs("""{"keys":[{"kty":"oct","kid":"5MznQh8oQ_6UkVNDNyuhhQ","k":"pV7_wetczxrxxPCau7HNOQ"}],"type":"temporary"}"""))
        assertNull(builder.clearKeyPairs("nothing"))
    }

    @Test
    fun aProtectedChannelWithNoExtensionIsDash() {
        assertEquals(C.CONTENT_TYPE_DASH, typeOf("https://stream.test/live/channel1?token=a.b", null))
        assertEquals(C.CONTENT_TYPE_HLS, typeOf("https://stream.test/live/channel1.m3u8", null))
        assertEquals(C.CONTENT_TYPE_HLS, typeOf("https://stream.test/live/channel1", "hls"))
    }

    @Test
    fun invalidDrmConfigThrowsDrmConfigurationException() {
        assertThrows(DrmConfigurationException::class.java) {
            LiveTvMediaSourceBuilder(drm = DrmInfo("clearkey", "not-valid-keys"))
                .build("https://stream.test/live/channel1.mpd", emptyMap(), isLive = true)
        }
        assertThrows(DrmConfigurationException::class.java) {
            LiveTvMediaSourceBuilder(drm = DrmInfo("widevine", "ftp://license.test/wv"))
                .build("https://stream.test/live/channel1.mpd", emptyMap(), isLive = true)
        }
    }

    @Test
    fun redactSensitiveMasksKeysHeadersAndQueryParams() {
        val raw = "https://stream.test/live.mpd?token=secret123&kid=$kid&license_key=abc\nAuthorization: Bearer xyz\n$kid:$key"
        val redacted = DrmSecretBox.redactSensitive(raw)
        assertFalse(redacted.contains("secret123"))
        assertFalse(redacted.contains(kid))
        assertFalse(redacted.contains(key))
        assertFalse(redacted.contains("Bearer xyz"))
        assertTrue(redacted.contains("***:***"))
    }

    private fun typeOf(url: String, manifest: String?): Int {
        listOf(DrmInfo("clearkey", "$kid:$key", manifestType = manifest), DrmInfo("widevine", "https://license.test", manifestType = manifest)).map { drm ->
            val item = LiveTvMediaSourceBuilder(drm = drm).build(url, emptyMap(), isLive = true).mediaItem.localConfiguration!!
            Util.inferContentTypeForUriAndMimeType(item.uri, item.mimeType)
        }.also { assertEquals(it[0], it[1]) }.let { return it[0] }
    }
}
