package com.libreplayer.data.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `streaming_tracks` (`id` TEXT NOT NULL, `provider` TEXT NOT NULL, `trackId` TEXT NOT NULL, `pageUrl` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `durationMs` INTEGER, PRIMARY KEY(`id`))")
    }
}
