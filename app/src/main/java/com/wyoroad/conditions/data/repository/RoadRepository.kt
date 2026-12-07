package com.wyoroad.conditions.data.repository

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.wyoroad.conditions.data.local.CachedRouteMetaEntity
import com.wyoroad.conditions.data.local.RoadDao
import com.wyoroad.conditions.data.local.RoomMappers
import com.wyoroad.conditions.data.model.RoadRoute
import com.wyoroad.conditions.data.model.RoadSegment
import com.wyoroad.conditions.data.model.RouteOverallStatus
import com.wyoroad.conditions.data.model.RouteSummary
import com.wyoroad.conditions.data.model.StatusColorTier
import com.wyoroad.conditions.data.model.SurfaceCondition
import com.wyoroad.conditions.data.source.RoadDataSource
import com.wyoroad.conditions.data.source.WydotFetchException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlin.math.ceil

sealed class RefreshOutcome {
    data class Updated(val timestampMillis: Long, val sourceLabel: String) : RefreshOutcome()
    data class Throttled(val remainingMinutes: Int, val lastFetchMillis: Long) : RefreshOutcome()
    data class OfflineWithCache(val lastFetchMillis: Long, val reasonPl: String) : RefreshOutcome()
    data class FailureNoCache(val messagePl: String) : RefreshOutcome()
}

data class RouteCacheSnapshot(
    val route: RoadRoute,
    val segments: List<RoadSegment>,
    val summary: RouteSummary?,
    val lastSuccessMillis: Long?,
    val sourceLabel: String?
)

class RoadRepository(
    private val context: Context,
    private val roadDao: RoadDao,
    private val dataSource: RoadDataSource
) {

    companion object {
        // Maksymalnie jedno zapytanie na 5 minut dla danej trasy (oszczędne odpytywanie WYDOT)
        const val MIN_POLL_INTERVAL_MS: Long = 5L * 60L * 1000L
    }

    fun observeRouteSnapshot(route: RoadRoute, isOfflineNow: Boolean): Flow<RouteCacheSnapshot> {
        return combine(
            roadDao.observeSegmentsByRoute(route.id),
            roadDao.observeRouteMeta(route.id)
        ) { entities, meta ->
            val segments = entities.map(RoomMappers::toDomain)
            val summary = if (segments.isNotEmpty()) {
                computeSummary(
                    route = route,
                    segments = segments,
                    lastUpdatedMillis = meta?.lastSuccessMillis ?: segments.maxOf { it.updatedAtMillis },
                    isOffline = isOfflineNow
                )
            } else {
                null
            }
            RouteCacheSnapshot(
                route = route,
                segments = segments,
                summary = summary,
                lastSuccessMillis = meta?.lastSuccessMillis,
                sourceLabel = meta?.sourceLabel
            )
        }
    }

    suspend fun refreshRoute(route: RoadRoute, isAutoRefresh: Boolean = false): RefreshOutcome {
        val meta = roadDao.getRouteMetaOnce(route.id)
        val cachedRows = roadDao.getSegmentsByRouteOnce(route.id)
        val now = System.currentTimeMillis()

        // Respektujemy limit co 5 minut, jeśli mamy już świeże dane w pamięci podręcznej
        if (meta != null && cachedRows.isNotEmpty()) {
            val elapsed = now - meta.lastSuccessMillis
            if (elapsed in 0 until MIN_POLL_INTERVAL_MS) {
                val remainingMin = ceil((MIN_POLL_INTERVAL_MS - elapsed) / 60_000.0).toInt().coerceAtLeast(1)
                return RefreshOutcome.Throttled(
                    remainingMinutes = remainingMin,
                    lastFetchMillis = meta.lastSuccessMillis
                )
            }
        }

        if (!isNetworkAvailable()) {
            return if (meta != null && cachedRows.isNotEmpty()) {
                RefreshOutcome.OfflineWithCache(
                    lastFetchMillis = meta.lastSuccessMillis,
                    reasonPl = "Brak połączenia z internetem"
                )
            } else {
                RefreshOutcome.FailureNoCache(
                    messagePl = "Brak połączenia z internetem i brak zapisanych danych offline dla ${route.displayName}."
                )
            }
        }

        val result = dataSource.fetchRoute(route)
        return result.fold(
            onSuccess = { payload ->
                val entities = payload.segments.mapIndexed { idx, seg ->
                    RoomMappers.toEntity(seg, idx)
                }
                roadDao.replaceRouteCache(
                    routeId = route.id,
                    segments = entities,
                    meta = CachedRouteMetaEntity(
                        routeId = route.id,
                        lastSuccessMillis = payload.fetchedAtMillis,
                        sourceLabel = payload.sourceLabel
                    )
                )
                RefreshOutcome.Updated(
                    timestampMillis = payload.fetchedAtMillis,
                    sourceLabel = payload.sourceLabel
                )
            },
            onFailure = { error ->
                val userMsg = (error as? WydotFetchException)?.userMessagePl
                    ?: error.message
                    ?: "Nie udało się pobrać danych z wyoroad.info."
                if (meta != null && cachedRows.isNotEmpty()) {
                    RefreshOutcome.OfflineWithCache(
                        lastFetchMillis = meta.lastSuccessMillis,
                        reasonPl = userMsg
                    )
                } else {
                    RefreshOutcome.FailureNoCache(messagePl = userMsg)
                }
            }
        )
    }

    fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun computeSummary(
        route: RoadRoute,
        segments: List<RoadSegment>,
        lastUpdatedMillis: Long,
        isOffline: Boolean
    ): RouteSummary {
        val closedCount = segments.count { it.isClosed || it.surfaceCondition == SurfaceCondition.CLOSED }
        val cautionCount = segments.count {
            !it.isClosed && it.surfaceCondition.tier != StatusColorTier.GREEN
        }
        val dryCount = segments.count {
            !it.isClosed && it.surfaceCondition.tier == StatusColorTier.GREEN
        }

        val overall = when {
            closedCount == segments.size && segments.isNotEmpty() -> RouteOverallStatus.CLOSED
            closedCount > 0 -> RouteOverallStatus.PARTIALLY_CLOSED
            else -> RouteOverallStatus.OPEN
        }

        val lowestLimit = segments
            .filter { !it.isClosed }
            .mapNotNull { it.vslSpeedMph }
            .minOrNull()

        return RouteSummary(
            route = route,
            overallStatus = overall,
            lowestLimitMph = lowestLimit,
            closedSegmentsCount = closedCount,
            cautionSegmentsCount = cautionCount,
            drySegmentsCount = dryCount,
            lastUpdatedMillis = lastUpdatedMillis,
            isOfflineCache = isOffline
        )
    }
}
