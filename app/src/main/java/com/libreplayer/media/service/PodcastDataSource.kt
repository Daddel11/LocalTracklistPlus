package com.libreplayer.media.service

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.libreplayer.media.playback.PODCAST_SCHEME
import com.libreplayer.data.podcast.PodcastStreamPolicy
import java.io.IOException

@UnstableApi
internal fun podcastRoutingFactory(defaultFactory: DataSource.Factory, podcastFactory: DataSource.Factory): DataSource.Factory =
    DataSource.Factory {
        object : DataSource {
            private val listeners = mutableListOf<TransferListener>()
            private var source: DataSource? = null

            override fun addTransferListener(transferListener: TransferListener) {
                listeners.add(transferListener)
                source?.addTransferListener(transferListener)
            }

            override fun open(dataSpec: DataSpec): Long {
                val podcast = dataSpec.uri.scheme == PODCAST_SCHEME
                val uri = if (podcast) dataSpec.uri.buildUpon().scheme("https").build() else dataSpec.uri
                if (podcast && !PodcastStreamPolicy.isAllowed(uri.toString())) throw IOException("Podcast stream URL is not permitted")
                val selected = (if (podcast) podcastFactory else defaultFactory).createDataSource()
                source = selected
                listeners.forEach(selected::addTransferListener)
                return selected.open(dataSpec.buildUpon().setUri(uri).build())
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                source?.read(buffer, offset, length) ?: throw IOException("Data source is not open")

            override fun getUri(): Uri? = source?.uri
            override fun getResponseHeaders(): Map<String, List<String>> = source?.responseHeaders ?: emptyMap()
            override fun close() { source?.close(); source = null }
        }
    }
