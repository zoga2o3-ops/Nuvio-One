package com.nuvio.tv.livetv.series

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.isSeriesLikeType
import com.nuvio.tv.livetv.data.SeriesChannels
import com.nuvio.tv.livetv.record.LiveTvNotice
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch

/**
 * The detail page's series-channel button: whether this series already runs as a 24/7 Live
 * TV channel, and toggling it in or out. Null for anything that is not a series with episodes.
 */
@Composable
fun rememberSeriesChannelButton(meta: Meta): SeriesChannelButton? {
    if (!isSeriesLikeType(meta.apiType) || meta.watchableEpisodes().isEmpty()) return null
    val context = LocalContext.current
    val entryPoint = remember {
        runCatching {
            EntryPointAccessors.fromApplication(
                context.applicationContext, SeriesChannelEntryPoint::class.java
            )
        }.getOrNull()
    } ?: return null
    val repo = remember { entryPoint.liveTvRepository() }
    val prefs = remember { entryPoint.liveTvPreferences() }
    val lists by prefs.playlists.collectAsState(initial = emptyList())
    val candidates = remember(meta.id, meta.imdbId) {
        buildSet {
            add(SeriesChannels.canonicalId(meta.id, meta.imdbId))
            add(meta.id)
            meta.imdbId?.takeIf { it.isNotBlank() }?.let { add(it) }
        }
    }
    val on = lists.any { pl ->
        pl.isSeries && (pl.seriesId in candidates || SeriesChannels.entryIds(pl).any { it in candidates })
    }
    var pending by remember(meta.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val toggle: () -> Unit = remember(scope, pending, on, repo, candidates, context, meta) {
        {
            if (!pending) {
                pending = true
                scope.launch {
                    try {
                        if (on) {
                            if (repo.removeSeriesChannel(candidates)) {
                                LiveTvNotice.show(
                                    context.getString(R.string.series_channel_removed_notice, meta.name)
                                )
                            }
                        } else if (repo.addSeriesChannelFromMeta(meta)) {
                            LiveTvNotice.show(
                                context.getString(R.string.series_channel_added_notice, meta.name)
                            )
                        }
                    } catch (failure: Exception) {
                        LiveTvNotice.show(
                            context.getString(R.string.series_channel_failed_notice, meta.name)
                        )
                    } finally {
                        pending = false
                    }
                }
            }
        }
    }
    return SeriesChannelButton(on = on, pending = pending, toggle = toggle)
}
