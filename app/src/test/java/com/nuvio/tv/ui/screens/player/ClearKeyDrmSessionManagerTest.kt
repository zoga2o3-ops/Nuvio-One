package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ClearKeyDrmSessionManagerTest {

    @Test
    fun `the license is a W3C JSON Web Key set in unpadded base64url`() {
        val kid = ByteArray(16) { (it * 0x11).toByte() }
        val key = ByteArray(16) { (0xff - it * 0x11).toByte() }
        assertEquals(
            "{\"keys\":[{\"kty\":\"oct\",\"kid\":\"ABEiM0RVZneImaq7zN3u_w\",\"k\":\"_-7dzLuqmYh3ZlVEMyIRAA\"}]," +
                "\"type\":\"temporary\"}",
            ClearKeyDrmSessionManager.licenseResponse(listOf(kid to key))
        )
    }

    @Test
    fun `parseInlineLicense supports hyphenated hex, base64url, and JWK JSON and rejects malformed`() {
        val hexParsed = ClearKeyDrmSessionManager.parseInlineLicense(
            "e4cce742-1f28-43fe-9491-5343372ba185:a55effc1-eb5c-cf1a-f1c4-f09abbb1cd39"
        )
        assertNotNull(hexParsed)
        assertEquals(1, hexParsed!!.second.size)

        val jwkParsed = ClearKeyDrmSessionManager.parseInlineLicense(
            """{"keys":[{"kty":"oct","kid":"5MznQh8oQ_6UkVNDNyuhhQ","k":"pV7_wetczxrxxPCau7HNOQ"}]}"""
        )
        assertNotNull(jwkParsed)
        assertEquals(hexParsed.first, jwkParsed!!.first)

        assertNull(ClearKeyDrmSessionManager.parseInlineLicense(""))
        assertNull(ClearKeyDrmSessionManager.parseInlineLicense("not-a-valid-key"))
        assertNull(ClearKeyDrmSessionManager.parseInlineLicense("""{"keys":[]}"""))
        assertNull(ClearKeyDrmSessionManager.fromInlineLicense("deadbeef:cafe"))
    }
}
