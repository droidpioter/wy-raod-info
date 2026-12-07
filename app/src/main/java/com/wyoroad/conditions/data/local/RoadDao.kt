package com.wyoroad.conditions.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface RoadDao {

    @Query("SELECT * FROM cached_segments WHERE routeId = :routeId ORDER BY sortOrder ASC")
    fun observeSegmentsByRoute(routeId: String): Flow<List<CachedSegmentEntity>>

    @Query("SELECT * FROM cached_segments WHERE routeId = :routeId ORDER BY sortOrder ASC")
    suspend fun getSegmentsByRouteOnce(routeId: String): List<CachedSegmentEntity>

    @Query("SELECT * FROM cached_route_meta WHERE routeId = :routeId LIMIT 1")
    fun observeRouteMeta(routeId: String): Flow<CachedRouteMetaEntity?>

    @Query("SELECT * FROM cached_route_meta WHERE routeId = :routeId LIMIT 1")
    suspend fun getRouteMetaOnce(routeId: String): CachedRouteMetaEntity?

    @Query("DELETE FROM cached_segments WHERE routeId = :routeId")
    suspend fun deleteSegmentsForRoute(routeId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSegments(segments: List<CachedSegmentEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRouteMeta(meta: CachedRouteMetaEntity)

    @Transaction
    suspend fun replaceRouteCache(
        routeId: String,
        segments: List<CachedSegmentEntity>,
        meta: CachedRouteMetaEntity
    ) {
        deleteSegmentsForRoute(routeId)
        insertSegments(segments)
        upsertRouteMeta(meta)
    }
}
