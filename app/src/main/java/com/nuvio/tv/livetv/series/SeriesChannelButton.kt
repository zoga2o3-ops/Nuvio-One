package com.nuvio.tv.livetv.series

/** A detail page's "turn this series into a Live TV channel" button state. */
data class SeriesChannelButton(
    val on: Boolean,
    val pending: Boolean,
    val toggle: () -> Unit
)
