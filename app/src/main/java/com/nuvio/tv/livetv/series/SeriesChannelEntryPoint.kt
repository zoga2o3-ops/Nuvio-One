package com.nuvio.tv.livetv.series

import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** The detail pages reach Live TV's series channels through this (no extra constructor deps). */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface SeriesChannelEntryPoint {
    fun liveTvRepository(): LiveTvRepository
    fun liveTvPreferences(): LiveTvPreferences
}
