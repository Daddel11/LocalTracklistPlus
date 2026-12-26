package com.libreplayer.data.database.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "streaming_tracks")
data class StreamingTrackEntity(
    @PrimaryKey val id: String,
    val provider: String,
    val trackId: String,
    val pageUrl: String,
    val title: String,
    val artist: String,
    val durationMs: Long?,
)
