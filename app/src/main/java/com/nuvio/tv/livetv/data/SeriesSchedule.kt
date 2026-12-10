package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.EpgProgram
import java.util.Locale

/**
 * A series channel's playout loop: its episodes in order, repeating from [anchorMs]. The
 * channel is always "showing" the episode the loop has reached by the wall clock, so a
 * channel tuned in late joins mid-episode and every device agrees on what is on.
 */
data class SeriesSchedule(
    val anchorMs: Long,
    val episodes: List<SeriesEpisode>,
    /** The series' original language (ISO code, "" when unknown): its episodes' default audio. */
    val language: String = ""
) {
    val totalMs: Long get() = episodes.sumOf { it.durationMs }

    /** The slot covering [timeMs], or null when there is nothing to play. */
    fun at(timeMs: Long): SeriesSlot? {
        val total = totalMs
        if (episodes.isEmpty() || total <= 0L) return null
        var into = Math.floorMod(timeMs - anchorMs, total)
        val cycleStart = timeMs - into
        for ((index, ep) in episodes.withIndex()) {
            if (ep.durationMs <= 0L) continue
            if (into < ep.durationMs) {
                val startsMs = cycleStart + episodes.take(index).sumOf { it.durationMs }
                return SeriesSlot(ep, index, into, startsMs)
            }
            into -= ep.durationMs
        }
        return null
    }

    /** Guide listings for the loop between [fromMs] and [toMs], titled with the channel's show. */
    fun programsInWindow(fromMs: Long, toMs: Long, seriesName: String): List<EpgProgram> {
        if (episodes.isEmpty() || totalMs <= 0L || toMs <= fromMs) return emptyList()
        val first = at(fromMs) ?: return emptyList()
        val out = ArrayList<EpgProgram>()
        var index = first.index
        var start = first.startsMs
        var guard = 0
        while (start < toMs && guard++ < MAX_PROGRAMS) {
            val ep = episodes[index]
            if (ep.durationMs > 0L) {
                out += EpgProgram(
                    startMs = start,
                    stopMs = start + ep.durationMs,
                    title = seriesName.ifBlank { ep.title },
                    description = ep.title.takeIf { it.isNotBlank() && it != seriesName },
                    episode = episodeLabel(ep.season, ep.episode)
                )
            }
            start += ep.durationMs
            index = (index + 1) % episodes.size
            var hops = 0
            while (episodes[index].durationMs <= 0L && hops++ < episodes.size) {
                index = (index + 1) % episodes.size
            }
            if (hops >= episodes.size) break
        }
        return out
    }

    companion object {
        const val MAX_PROGRAMS = 4096

        fun episodeLabel(season: Int?, episode: Int?): String? {
            if (season == null || episode == null) return null
            return String.format(Locale.ROOT, "S%02dE%02d", season, episode)
        }

        /** An episode's nominal runtime: its own, else the series', else the fallback. */
        fun durationMsOrDefault(
            episodeRuntimeMinutes: Int?,
            seriesRuntime: String?,
            fallbackMinutes: Int = 45
        ): Long {
            val minutes = episodeRuntimeMinutes?.takeIf { it > 0 }
                ?: parseRuntimeMinutes(seriesRuntime)
                ?: fallbackMinutes
            return minutes.coerceIn(1, 1440) * 60_000L
        }

        /** "1 h 30 m", "1:30", "45 min" and plain numbers of minutes, or null. */
        fun parseRuntimeMinutes(raw: String?): Int? {
            val s = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (s.isEmpty()) return null
            val hMatch = Regex("(\\d+)\\s*h").find(s)
            if (hMatch != null) {
                val hours = hMatch.groupValues[1].toIntOrNull() ?: 0
                val rest = s.substring(hMatch.range.last + 1)
                val mins = Regex("(\\d+)\\s*(?:m|min)").find(rest)
                    ?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val total = hours * 60 + mins
                return total.takeIf { it > 0 }
            }
            val colon = Regex("""^(\d+):([0-5]?\d)(?::[0-5]?\d)?$""").matchEntire(s)
            if (colon != null) {
                val total = (colon.groupValues[1].toIntOrNull() ?: 0) * 60 +
                    (colon.groupValues[2].toIntOrNull() ?: 0)
                return total.takeIf { it > 0 }
            }
            return Regex("\\d+").find(s)?.value?.toIntOrNull()?.takeIf { it > 0 }
        }
    }
}
