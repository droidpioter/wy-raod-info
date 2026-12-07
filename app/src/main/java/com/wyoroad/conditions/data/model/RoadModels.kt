package com.wyoroad.conditions.data.model

import kotlinx.serialization.Serializable

enum class RoadRoute(
    val id: String,
    val displayName: String,
    val fullTitlePl: String,
    val wydotRouteCodes: List<String>,
    val defaultPostedLimitMph: Int
) {
    I80(
        id = "I80",
        displayName = "I-80",
        fullTitlePl = "Interstate 80 (Evanston – Cheyenne)",
        wydotRouteCodes = listOf("I80"),
        defaultPostedLimitMph = 80
    ),
    I25(
        id = "I25",
        displayName = "I-25",
        fullTitlePl = "Interstate 25 (Cheyenne – Buffalo)",
        wydotRouteCodes = listOf("I25"),
        defaultPostedLimitMph = 80
    ),
    I90(
        id = "I90",
        displayName = "I-90",
        fullTitlePl = "Interstate 90 (Montana – South Dakota)",
        wydotRouteCodes = listOf("I90"),
        defaultPostedLimitMph = 80
    ),
    OTHER(
        id = "OTHER",
        displayName = "Inne",
        fullTitlePl = "Główne trasy US / WY (US-30, US-287, WY-28)",
        wydotRouteCodes = listOf("US30", "US287", "WY28", "US85", "US191"),
        defaultPostedLimitMph = 70
    );

    companion object {
        fun fromId(id: String): RoadRoute =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: I80
    }
}

enum class StatusColorTier {
    GREEN,  // Sucho
    YELLOW, // Mokro / Śnieg / Ostrożność
    RED     // Lód / Zamknięte
}

enum class SurfaceCondition(
    val labelPl: String,
    val tier: StatusColorTier,
    val severityRank: Int
) {
    DRY("Sucho", StatusColorTier.GREEN, 0),
    WET("Mokro", StatusColorTier.YELLOW, 1),
    SNOW("Śnieg", StatusColorTier.YELLOW, 2),
    ICE("Lód", StatusColorTier.RED, 3),
    CLOSED("Zamknięte", StatusColorTier.RED, 4),
    UNKNOWN("Brak danych", StatusColorTier.YELLOW, 1)
}

enum class RoadWarningType(
    val labelPl: String,
    val shortLabelPl: String
) {
    HIGH_WIND("Silny wiatr", "Wiatr"),
    LIGHT_HIGH_PROFILE_BAN(
        "Zakaz dla lekkich przyczep (light, high profile)",
        "Zakaz lekkich przyczep"
    ),
    CHAINS_REQUIRED("Wymagane łańcuchy", "Łańcuchy"),
    BLOWING_SNOW("Zawieje i zamiecie śnieżne", "Zawieje"),
    BLACK_ICE("Czarny lód / gołoledź", "Czarny lód"),
    LIMITED_VISIBILITY("Ograniczona widoczność", "Mgła / zamieć"),
    CONSTRUCTION("Roboty drogowe", "Roboty")
}

@Serializable
data class LatLngPoint(
    val lat: Double,
    val lng: Double
)

@Serializable
data class RoadWeatherSensor(
    val stationName: String,
    val milepost: Double? = null,
    val airTempF: Int? = null,
    val surfaceTempF: Int? = null,
    val surfaceStatus: String? = null,
    val windSpeedMph: Int? = null,
    val windGustMph: Int? = null,
    val windDirection: String? = null,
    val visibilityText: String? = null,
    val updatedText: String? = null,
    val detailsUrl: String? = null
)

@Serializable
data class RoadWebcam(
    val id: String,
    val title: String,
    val directionLabel: String? = null,
    val milepost: Double? = null,
    val imageUrl: String,
    val pageUrl: String? = null
)

data class RoadSegment(
    val id: String,
    val route: RoadRoute,
    val routeLabel: String,
    val name: String,
    val fromLocation: String,
    val toLocation: String,
    val mileMarkerStart: Double,
    val mileMarkerEnd: Double,
    val surfaceCondition: SurfaceCondition,
    val conditionDetailPl: String,
    val warnings: List<RoadWarningType>,
    val warningDetailsPl: List<String>,
    val weightClosureThresholdLbs: Int? = null,
    val vslSpeedMph: Int?,
    val isVslActive: Boolean,
    val isClosed: Boolean,
    val updatedAtMillis: Long,
    val updatedTimeText: String,
    val coordinates: List<LatLngPoint>,
    val centerLat: Double,
    val centerLng: Double,
    val sourceLabel: String,
    val sensors: List<RoadWeatherSensor> = emptyList(),
    val webcams: List<RoadWebcam> = emptyList()
) {
    val lengthMiles: Double
        get() = kotlin.math.abs(mileMarkerEnd - mileMarkerStart)
}

enum class RouteOverallStatus(val labelPl: String, val tier: StatusColorTier) {
    OPEN("Otwarte", StatusColorTier.GREEN),
    PARTIALLY_CLOSED("Częściowo zamknięte", StatusColorTier.YELLOW),
    CLOSED("Zamknięte", StatusColorTier.RED)
}

data class RouteSummary(
    val route: RoadRoute,
    val overallStatus: RouteOverallStatus,
    val lowestLimitMph: Int?,
    val closedSegmentsCount: Int,
    val cautionSegmentsCount: Int,
    val drySegmentsCount: Int,
    val lastUpdatedMillis: Long,
    val isOfflineCache: Boolean
)
