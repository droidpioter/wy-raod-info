package com.wyoroad.conditions.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [CachedSegmentEntity::class, CachedRouteMetaEntity::class],
    version = 10,
    exportSchema = false
)
abstract class WyoRoadDatabase : RoomDatabase() {
    abstract fun roadDao(): RoadDao

    companion object {
        @Volatile
        private var INSTANCE: WyoRoadDatabase? = null

        fun getInstance(context: Context): WyoRoadDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    WyoRoadDatabase::class.java,
                    "wyoroad_cache.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
