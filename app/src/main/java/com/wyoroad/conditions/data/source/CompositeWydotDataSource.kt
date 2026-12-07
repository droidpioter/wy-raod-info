package com.wyoroad.conditions.data.source

import com.wyoroad.conditions.data.model.RoadRoute
import com.wyoroad.conditions.data.model.RoadSegment
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Złożone źródło danych łączące:
 * 1) `WydotBrowseHtmlDataSource` — główne, autorytatywne źródło komunikatów tekstowych WYDOT 511
 *    (`WRR.RoutesResults?SelectedRoute=...`), stacji pogodowych RWIS (`wl.weather`) oraz kamer
 *    (`Highway/WebCameras`, `WRR.Cameras`).
 * 2) `WydotArcGisDataSource` — uzupełniające źródło geometrii polilinii oraz warstw VSL z ArcGIS.
 */
class CompositeWydotDataSource(
    private val primaryArcGis: RoadDataSource,
    private val secondaryHtml: RoadDataSource
) : RoadDataSource {

    override val sourceName: String = "WYDOT Połączone (511 + ArcGIS)"

    override suspend fun fetchRoute(route: RoadRoute): Result<RoadFeedPayload> = coroutineScope {
        val arcGisDeferred = async { primaryArcGis.fetchRoute(route) }
        val htmlDeferred = async { secondaryHtml.fetchRoute(route) }

        val firstSuccessFromArcGis = select<Boolean> {
            htmlDeferred.onAwait { res ->
                if (res.isSuccess) false else true
            }
            arcGisDeferred.onAwait { res ->
                res.isSuccess
            }
        }

        // Raport tekstowy + sensory + kamery (htmlDeferred) mogą wymagać do kilku-kilkunastu sekund;
        // szybki ArcGIS nigdy nie może przedwcześnie przerywać pobierania HTML/kamer/sensorów.
        val htmlResult = if (htmlDeferred.isCompleted) {
            htmlDeferred.await()
        } else {
            val waitMs = if (firstSuccessFromArcGis) 14_000L else 16_000L
            withTimeoutOrNull(waitMs) { htmlDeferred.await() }
                ?: run {
                    htmlDeferred.cancel()
                    Result.failure(WydotFetchException("Przekroczono czas oczekiwania na WYDOT 511."))
                }
        }

        val arcGisResult = if (arcGisDeferred.isCompleted) {
            arcGisDeferred.await()
        } else {
            val waitMs = if (htmlResult.isSuccess) 1_200L else 4_500L
            withTimeoutOrNull(waitMs) { arcGisDeferred.await() }
                ?: run {
                    arcGisDeferred.cancel()
                    Result.failure(WydotFetchException("Przekroczono czas oczekiwania na ArcGIS."))
                }
        }

        val htmlData = htmlResult.getOrNull()
        val arcGisData = arcGisResult.getOrNull()

        when {
            htmlData != null && arcGisData != null -> {
                val merged = mergeSegments(
                    htmlPrimary = htmlData.segments,
                    arcGisEnrichment = arcGisData.segments
                )
                Result.success(
                    RoadFeedPayload(
                        route = route,
                        segments = merged,
                        fetchedAtMillis = maxOf(htmlData.fetchedAtMillis, arcGisData.fetchedAtMillis),
                        sourceLabel = sourceName
                    )
                )
            }
            htmlData != null -> Result.success(htmlData)
            arcGisData != null -> Result.success(arcGisData)
            else -> {
                val err1 = arcGisResult.exceptionOrNull()
                val err2 = htmlResult.exceptionOrNull()
                val combinedMsg = buildString {
                    append("Brak odpowiedzi lub błąd odczytu danych z wyoroad.info.")
                    val detail2 = (err2 as? WydotFetchException)?.userMessagePl ?: err2?.message
                    val detail1 = (err1 as? WydotFetchException)?.userMessagePl ?: err1?.message
                    if (!detail2.isNullOrBlank()) append("\n• WYDOT 511: $detail2")
                    if (!detail1.isNullOrBlank()) append("\n• ArcGIS: $detail1")
                }
                Result.failure(
                    WydotFetchException(
                        userMessagePl = combinedMsg,
                        technicalDetail = "${err2?.message} | ${err1?.message}",
                        cause = err2 ?: err1
                    )
                )
            }
        }
    }

    private fun mergeSegments(
        htmlPrimary: List<RoadSegment>,
        arcGisEnrichment: List<RoadSegment>
    ): List<RoadSegment> {
        val arcGisById = arcGisEnrichment.associateBy { it.id }
        val htmlCamSegmentByUrl = mutableMapOf<String, String>()
        val htmlSensorSegmentByKey = mutableMapOf<String, String>()
        for (h in htmlPrimary) {
            for (cam in h.webcams) {
                htmlCamSegmentByUrl.putIfAbsent(WydotConstants.normalizeWyoroadUrl(cam.imageUrl), h.id)
            }
            for (s in h.sensors) {
                htmlSensorSegmentByKey.putIfAbsent(normalizedStationKey(s.stationName), h.id)
            }
        }

        return htmlPrimary.map { h ->
            val a = arcGisById[h.id] ?: return@map h
            val mergedVsl = if (h.isClosed) {
                null
            } else {
                when {
                    a.isVslActive && a.vslSpeedMph != null ->
                        listOfNotNull(h.vslSpeedMph, a.vslSpeedMph).minOrNull()
                    else -> h.vslSpeedMph ?: a.vslSpeedMph
                }
            }
            val mergedCoords = if (a.coordinates.size > h.coordinates.size) a.coordinates else h.coordinates
            val allowedArcSensors = a.sensors.filter { s ->
                val ownerId = htmlSensorSegmentByKey[normalizedStationKey(s.stationName)]
                ownerId == null || ownerId == h.id
            }
            val mergedSensors = WydotSensorAndWebcamParser.mergeDuplicateSensors(h.sensors + allowedArcSensors)
                .sortedBy { WydotSensorAndWebcamParser.effectiveSensorMilepost(it, h.route) ?: Double.MAX_VALUE }

            val allowedArcWebcams = a.webcams.filter { cam ->
                val ownerId = htmlCamSegmentByUrl[WydotConstants.normalizeWyoroadUrl(cam.imageUrl)]
                ownerId == null || ownerId == h.id
            }
            val mergedWebcams = WydotSensorAndWebcamParser.mergeDuplicateWebcams(h.webcams + allowedArcWebcams)
                .sortedBy { WydotSensorAndWebcamParser.effectiveWebcamMilepost(it, h.route) ?: Double.MAX_VALUE }

            h.copy(
                vslSpeedMph = mergedVsl,
                isVslActive = h.isVslActive || (a.isVslActive && !h.isClosed),
                coordinates = mergedCoords,
                sourceLabel = sourceName,
                sensors = mergedSensors,
                webcams = mergedWebcams
            )
        }
    }

    private fun normalizedStationKey(stationName: String): String {
        return stationName.lowercase()
            .replace(Regex("""\b(?:i-?80|i-?25|i-?90|rwis|weather|station|stacja|wydot)\b"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }
}
