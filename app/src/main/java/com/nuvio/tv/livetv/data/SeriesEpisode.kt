package com.nuvio.tv.livetv.data

/** One episode in a series channel's loop: its addon video id, titles and nominal runtime. */
data class SeriesEpisode(
    val videoId: String,
    val season: Int?,
    val episode: Int?,
    val title: String,
    val durationMs: Long
)
