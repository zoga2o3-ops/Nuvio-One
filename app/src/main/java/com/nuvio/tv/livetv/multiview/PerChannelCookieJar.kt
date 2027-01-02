package com.nuvio.tv.livetv.multiview

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * In-memory, thread-safe [CookieJar] scoped to a single [androidx.media3.exoplayer.source.MediaSource].
 * Captures cookies set on manifest responses/redirects and attaches them to matching segment and
 * license requests without persisting to disk or leaking across channels.
 */
internal class PerChannelCookieJar : CookieJar {
    private val lock = Any()
    private val cookies = ArrayList<Cookie>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val now = System.currentTimeMillis()
        synchronized(lock) {
            evictExpiredLocked(now)
            for (incoming in cookies) {
                this.cookies.removeAll { existing ->
                    existing.name == incoming.name &&
                        existing.domain == incoming.domain &&
                        existing.path == incoming.path
                }
                if (incoming.expiresAt > now) {
                    this.cookies += incoming
                }
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            evictExpiredLocked(now)
            return cookies.filter { it.matches(url) }
        }
    }

    private fun evictExpiredLocked(nowMs: Long) {
        cookies.removeAll { it.expiresAt <= nowMs }
    }
}
