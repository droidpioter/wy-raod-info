package com.wyoroad.conditions.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.wyoroad.conditions.data.model.LatLngPoint
import com.wyoroad.conditions.data.model.RoadRoute
import com.wyoroad.conditions.data.model.RoadSegment
import com.wyoroad.conditions.data.model.RoadWarningType
import com.wyoroad.conditions.data.model.RoadWeatherSensor
import com.wyoroad.conditions.data.model.RoadWebcam
import com.wyoroad.conditions.data.model.SurfaceCondition
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Entity(tableName = "cached_segments")
data class CachedSegmentEntity(
    @PrimaryKey val id: String,
    val routeId: String,
    val routeLabel: String,
    val name: String,
    val fromLocation: String,
    val toLocation: String,
    val mileMarkerStart: Double,
    val mileMarkerEnd: Double,
    val surfaceConditionName: String,
    val conditionDetailPl: String,
    val warningsJson: String,
    val weightClosureThresholdLbs: Int? = null,
    val vslSpeedMph: Int?,
    val isVslActive: Boolean,
    val isClosed: Boolean,
    val updatedAtMillis: Long,
    val updatedTimeText: String,
    val coordinatesJson: String,
    val centerLat: Double,
    val centerLng: Double,
    val sourceLabel: String,
    val sensorsJson: String = "[]",
    val webcamsJson: String = "[]",
    val sortOrder: Int
)

@Entity(tableName = "cached_route_meta")
data class CachedRouteMetaEntity(
    @PrimaryKey val routeId: String,
    val lastSuccessMillis: Long,
    val sourceLabel: String
)

object RoomMappers {
    private val json = Json { ignoreUnknownKeys = true }

    fun toEntity(segment: RoadSegment, sortOrder: Int): CachedSegmentEntity {
        return CachedSegmentEntity(
            id = segment.id,
            routeId = segment.route.id,
            routeLabel = segment.routeLabel,
            name = segment.name,
            fromLocation = segment.fromLocation,
            toLocation = segment.toLocation,
            mileMarkerStart = segment.mileMarkerStart,
            mileMarkerEnd = segment.mileMarkerEnd,
            surfaceConditionName = segment.surfaceCondition.name,
            conditionDetailPl = segment.conditionDetailPl,
            warningsJson = json.encodeToString(segment.warnings.map { it.name }),
            weightClosureThresholdLbs = segment.weightClosureThresholdLbs,
            vslSpeedMph = segment.vslSpeedMph,
            isVslActive = segment.isVslActive,
            isClosed = segment.isClosed,
            updatedAtMillis = segment.updatedAtMillis,
            updatedTimeText = segment.updatedTimeText,
            coordinatesJson = json.encodeToString(segment.coordinates),
            centerLat = segment.centerLat,
            centerLng = segment.centerLng,
            sourceLabel = segment.sourceLabel,
            sensorsJson = json.encodeToString(segment.sensors),
            webcamsJson = json.encodeToString(segment.webcams),
            sortOrder = sortOrder
        )
    }

    fun toDomain(entity: CachedSegmentEntity): RoadSegment {
        val warningNames: List<String> = runCatching {
            json.decodeFromString<List<String>>(entity.warningsJson)
        }.getOrDefault(emptyList())
        val warnings = warningNames.mapNotNull { name ->
            RoadWarningType.entries.firstOrNull { it.name == name }
        }
        val coords: List<LatLngPoint> = runCatching {
            json.decodeFromString<List<LatLngPoint>>(entity.coordinatesJson)
        }.getOrDefault(emptyList())
        val sensors: List<RoadWeatherSensor> = runCatching {
            json.decodeFromString<List<RoadWeatherSensor>>(entity.sensorsJson)
        }.getOrDefault(emptyList())
        val webcams: List<RoadWebcam> = runCatching {
            json.decodeFromString<List<RoadWebcam>>(entity.webcamsJson)
        }.getOrDefault(emptyList())
        val surface = SurfaceCondition.entries.firstOrNull {
            it.name == entity.surfaceConditionName
        } ?: SurfaceCondition.UNKNOWN

        return RoadSegment(
            id = entity.id,
            route = RoadRoute.fromId(entity.routeId),
            routeLabel = entity.routeLabel,
            name = entity.name,
            fromLocation = entity.fromLocation,
            toLocation = entity.toLocation,
            mileMarkerStart = entity.mileMarkerStart,
            mileMarkerEnd = entity.mileMarkerEnd,
            surfaceCondition = surface,
            conditionDetailPl = entity.conditionDetailPl,
            warnings = warnings,
            warningDetailsPl = warnings.map { it.labelPl },
            weightClosureThresholdLbs = entity.weightClosureThresholdLbs,
            vslSpeedMph = entity.vslSpeedMph,
            isVslActive = entity.isVslActive,
            isClosed = entity.isClosed,
            updatedAtMillis = entity.updatedAtMillis,
            updatedTimeText = entity.updatedTimeText,
            coordinates = coords,
            centerLat = entity.centerLat,
            centerLng = entity.centerLng,
            sourceLabel = entity.sourceLabel,
            sensors = sensors,
            webcams = webcams
        )
    }
}
