package com.nuvio.tv.ui.screens.home

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Persistent store of Continue Watching meta summaries.
 *
 * CW meta used to live only in memory, so every cold start re-asked the add-ons for every
 * CW item (up to 16 attempts of 6s each per item in the worst case) before the row could
 * settle. Summaries are now kept on disk, keyed with the context they were fetched under
 * (profile, locale, external-meta mode): a different profile — or a locale/mode change —
 * simply misses and refetches. Expiry follows the summary itself: a series with an
 * upcoming episode is rechecked by then (at most 6h), a movie lasts 30 days, anything
 * else a week. Saves are debounced; the whole map is one small JSON file.
 */
internal object CwMetaStore {
    private const val FILE_NAME = "cw_meta_store.json"
    private const val SAVE_DEBOUNCE_MS = 5_000L
    private const val MAX_ENTRIES = 2_000

    private val gson = Gson()
    private val entries = ConcurrentHashMap<String, Entry>()
    private val loadLock = Any()
    @Volatile private var loaded = false
    @Volatile private var saveJob: Job? = null

    internal class Entry(val context: String, val expiresAtMs: Long, val summary: CwMetaSummary)

    fun loadOnce(context: Context) {
        if (loaded) return
        synchronized(loadLock) {
            if (loaded) return
            loaded = true
            runCatching {
                val file = File(context.filesDir, FILE_NAME)
                if (!file.exists()) return@runCatching
                val type = object : TypeToken<Map<String, Entry>>() {}.type
                val stored: Map<String, Entry>? = gson.fromJson(file.readText(), type)
                val now = System.currentTimeMillis()
                stored?.forEach { (key, entry) ->
                    if (entry.expiresAtMs > now) entries[key] = entry
                }
            }
        }
    }

    fun get(key: String, contextKey: String): CwMetaSummary? {
        val entry = entries[key] ?: return null
        if (entry.context != contextKey) return null
        if (entry.expiresAtMs <= System.currentTimeMillis()) return null
        return entry.summary
    }

    fun put(
        key: String,
        contextKey: String,
        summary: CwMetaSummary,
        expiresAtMs: Long,
        scope: CoroutineScope,
        context: Context
    ) {
        if (entries.size >= MAX_ENTRIES && !entries.containsKey(key)) return
        entries[key] = Entry(contextKey, expiresAtMs, summary)
        scheduleSave(scope, context)
    }

    fun clear(context: Context, scope: CoroutineScope) {
        entries.clear()
        saveJob?.cancel()
        saveJob = scope.launch(Dispatchers.IO) {
            runCatching { File(context.filesDir, FILE_NAME).delete() }
        }
    }

    private fun scheduleSave(scope: CoroutineScope, context: Context) {
        saveJob?.cancel()
        saveJob = scope.launch(Dispatchers.IO) {
            delay(SAVE_DEBOUNCE_MS)
            runCatching {
                val file = File(context.filesDir, FILE_NAME)
                val tmp = File(context.filesDir, "$FILE_NAME.tmp")
                tmp.writeText(gson.toJson(entries.toMap()))
                if (!tmp.renameTo(file)) {
                    tmp.copyTo(file, overwrite = true)
                    tmp.delete()
                }
            }
        }
    }
}

/** When a stored CW summary stops being trusted (see [CwMetaStore]). */
internal fun cwMetaExpiryMs(contentType: String, summary: CwMetaSummary): Long {
    val now = System.currentTimeMillis()
    val hourMs = 60 * 60 * 1000L
    val revalidation = summary.earliestRevalidationMs()
    if (revalidation != null) {
        return minOf(revalidation, now + 6 * hourMs).coerceAtLeast(now + 10 * 60 * 1000L)
    }
    val type = contentType.lowercase()
    return if (type == "movie" || type == "film") now + 30L * 24 * hourMs else now + 7L * 24 * hourMs
}
