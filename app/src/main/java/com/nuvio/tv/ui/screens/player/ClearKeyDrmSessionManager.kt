package com.nuvio.tv.ui.screens.player

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.DrmInitData
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.DrmSession
import androidx.media3.exoplayer.drm.DrmSessionEventListener
import androidx.media3.exoplayer.drm.DrmSessionManager
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.LocalMediaDrmCallback
import androidx.media3.extractor.mp4.PsshAtomUtil
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.io.encoding.Base64

/**
 * ClearKey DRM for a stream whose add-on or playlist hands out the keys: the license is answered
 * locally, so there is no license server and no proxy.
 *
 * Every audio and video format gets the same ClearKey init data for all the known key ids. The
 * stream's own signalling then no longer matters: a Widevine/PlayReady-only PSSH, an MPD without
 * `cenc:default_KID` or no PSSH at all play the same way, in DASH, HLS and MP4, and one session
 * serves every track. Text and image tracks are left as they are: their renderers take no DRM.
 */
internal class ClearKeyDrmSessionManager private constructor(
    licenseJson: String,
    kids: List<ByteArray>
) : DrmSessionManager {

    constructor(clearKeys: String) : this(
        parsedOrThrow(clearKeys).first,
        parsedOrThrow(clearKeys).second
    )

    private val delegate: DrmSessionManager = DefaultDrmSessionManager.Builder()
        .setUuidAndExoMediaDrmProvider(C.CLEARKEY_UUID, FrameworkMediaDrm.DEFAULT_PROVIDER)
        .setMultiSession(true)
        .build(LocalMediaDrmCallback(licenseJson.toByteArray(Charsets.UTF_8)))

    // Common-system PSSH, as Media3 builds from an MPD default_KID: the one the ClearKey CDM reads.
    private val schemeData = DrmInitData.SchemeData(
        C.COMMON_PSSH_UUID,
        MimeTypes.VIDEO_MP4,
        PsshAtomUtil.buildPsshAtom(
            C.COMMON_PSSH_UUID,
            kids.map { kid -> ByteBuffer.wrap(kid).let { UUID(it.long, it.long) } }.toTypedArray(),
            /* data= */ null
        )
    )

    override fun prepare() = delegate.prepare()

    override fun release() = delegate.release()

    override fun setPlayer(playbackLooper: Looper, playerId: PlayerId) =
        delegate.setPlayer(playbackLooper, playerId)

    override fun preacquireSession(
        eventDispatcher: DrmSessionEventListener.EventDispatcher?,
        format: Format
    ): DrmSessionManager.DrmSessionReference = delegate.preacquireSession(eventDispatcher, format.withClearKey())

    override fun acquireSession(
        eventDispatcher: DrmSessionEventListener.EventDispatcher?,
        format: Format
    ): DrmSession? = delegate.acquireSession(eventDispatcher, format.withClearKey())

    override fun getCryptoType(format: Format): Int = delegate.getCryptoType(format.withClearKey())

    private fun Format.withClearKey(): Format {
        val protectedTrack = drmInitData != null ||
            MimeTypes.isVideo(sampleMimeType) || MimeTypes.isAudio(sampleMimeType)
        if (!protectedTrack) return this
        // The scheme type (cenc/cbcs) stays: the session manager checks the device supports it.
        val initData = DrmInitData(drmInitData?.schemeType ?: C.CENC_TYPE_cenc, schemeData)
        return buildUpon().setDrmInitData(initData).build()
    }

    companion object {
        private val base64Url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        private val hexRegex = Regex("^[0-9a-fA-F]+$")

        fun fromInlineLicense(raw: String): ClearKeyDrmSessionManager? {
            val (json, kids) = parseInlineLicense(raw) ?: return null
            return ClearKeyDrmSessionManager(json, kids)
        }

        /**
         * Parses either comma-separated `kid:key` pairs (hex with optional hyphens, or base64/base64url)
         * or a W3C ClearKey JWK JSON object (`{"keys":[{"kty":"oct","kid":"...","k":"..."}]}`).
         * Returns `(jwkJson, kids)` or `null` if blank or malformed.
         */
        fun parseInlineLicense(raw: String): Pair<String, List<ByteArray>>? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            if (trimmed.startsWith("{")) {
                return parseJwkJson(trimmed)
            }
            val pairs = mutableListOf<Pair<ByteArray, ByteArray>>()
            for (entry in trimmed.split(',')) {
                val part = entry.trim()
                if (part.isEmpty()) return null
                val colon = part.indexOf(':')
                if (colon <= 0 || colon == part.lastIndex) return null
                val kidBytes = decodeKeyComponent(part.substring(0, colon)) ?: return null
                val keyBytes = decodeKeyComponent(part.substring(colon + 1)) ?: return null
                if (kidBytes.size != 16 || keyBytes.size != 16) return null
                pairs += kidBytes to keyBytes
            }
            if (pairs.isEmpty()) return null
            return licenseResponse(pairs) to pairs.map { it.first }
        }

        private fun parseJwkJson(raw: String): Pair<String, List<ByteArray>>? {
            val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
            val keysArray = root.optJSONArray("keys") ?: return null
            if (keysArray.length() == 0) return null
            val normalizedKeys = JSONArray()
            val kids = mutableListOf<ByteArray>()
            for (i in 0 until keysArray.length()) {
                val obj = keysArray.optJSONObject(i) ?: return null
                val kty = obj.optString("kty", "").trim()
                if (kty.isNotEmpty() && !kty.equals("oct", ignoreCase = true)) return null
                val kidRaw = obj.optString("kid", "").trim()
                val kRaw = obj.optString("k", "").trim()
                if (kidRaw.isEmpty() || kRaw.isEmpty()) return null
                val kidBytes = decodeKeyComponent(kidRaw) ?: return null
                val kBytes = decodeKeyComponent(kRaw) ?: return null
                if (kidBytes.size != 16 || kBytes.size != 16) return null
                kids += kidBytes
                normalizedKeys.put(
                    JSONObject()
                        .put("kty", "oct")
                        .put("kid", base64Url.encode(kidBytes))
                        .put("k", base64Url.encode(kBytes))
                )
            }
            val normalized = JSONObject()
                .put("keys", normalizedKeys)
                .put("type", root.optString("type", "temporary").ifBlank { "temporary" })
                .toString()
            return normalized to kids
        }

        private fun decodeKeyComponent(raw: String): ByteArray? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val noHyphens = trimmed.replace("-", "")
            if (noHyphens.length == 32 && hexRegex.matches(noHyphens)) {
                return ByteArray(16) { index ->
                    noHyphens.substring(2 * index, 2 * index + 2).toInt(16).toByte()
                }
            }
            return runCatching {
                val normalized = trimmed.replace('-', '+').replace('_', '/')
                val padded = normalized + "=".repeat((4 - normalized.length % 4) % 4)
                Base64.Default.decode(padded)
            }.getOrNull()
        }

        private fun parsedOrThrow(clearKeys: String): Pair<String, List<ByteArray>> =
            parseInlineLicense(clearKeys) ?: throw IllegalArgumentException("Invalid ClearKey license")

        /** The W3C ClearKey JSON Web Key set the CDM takes as the license. */
        internal fun licenseResponse(pairs: List<Pair<ByteArray, ByteArray>>): String =
            pairs.joinToString(",", prefix = "{\"keys\":[", postfix = "],\"type\":\"temporary\"}") { (kid, key) ->
                "{\"kty\":\"oct\",\"kid\":\"${base64Url.encode(kid)}\",\"k\":\"${base64Url.encode(key)}\"}"
            }
    }
}
