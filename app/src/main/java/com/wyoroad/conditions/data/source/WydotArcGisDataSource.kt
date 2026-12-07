package com.wyoroad.conditions.data.source

import android.util.Log
import com.wyoroad.conditions.data.model.LatLngPoint
import com.wyoroad.conditions.data.model.RoadRoute
import com.wyoroad.conditions.data.model.RoadSegment
import com.wyoroad.conditions.data.model.RoadWarningType
import com.wyoroad.conditions.data.model.RoadWeatherSensor
import com.wyoroad.conditions.data.model.RoadWebcam
import com.wyoroad.conditions.data.model.SurfaceCondition
import com.wyoroad.conditions.data.reference.WyomingCorridorCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Źródło danych ArcGIS REST dla WYDOT:
 * 1) Sprawdza publiczny katalog WYDOT ArcGIS Online (`services3.arcgis.com/HVjI8GKrRtjcQ4Ry`),
 *    który nie wymaga tokena i udostępnia otwarte warstwy FeatureServer/MapServer.
 * 2) Sprawdza `map.wyoroad.info` / `gisservices.wyoroad.info` (WTIMAP Operational_v3).
 */
class WydotArcGisDataSource(
    private val okHttpClient: OkHttpClient
) : RoadDataSource {

    override val sourceName: String = "WYDOT ArcGIS"

    private val json = Json { ignoreUnknownKeys = true }

    private data class LayerInfo(val id: Int, val name: String, val isGroupLayer: Boolean)

    private data class ParsedArcFeature(
        val allText: String,
        val description: String,
        val condition: SurfaceCondition,
        val warnings: List<RoadWarningType>,
        val weightClosureLbs: Int?,
        val vslSpeedMph: Int?,
        val mileStart: Double?,
        val mileEnd: Double?,
        val geometry: List<LatLngPoint>,
        val updatedMillis: Long?
    )

    internal data class ParsedArcWebcam(
        val webcam: RoadWebcam,
        val allText: String,
        val point: LatLngPoint?
    )

    internal data class ParsedArcSensor(
        val sensor: RoadWeatherSensor,
        val allText: String,
        val point: LatLngPoint?
    )

    private data class AuxTelemetryBundle(
        val webcams: List<ParsedArcWebcam>,
        val sensors: List<ParsedArcSensor>
    )

    override suspend fun fetchRoute(route: RoadRoute): Result<RoadFeedPayload> =
        withContext(Dispatchers.IO) {
            val timedResult = withTimeoutOrNull(8_500L) {
                var lastError: Throwable? = null

                // 1. Próbujemy publiczne usługi WYDOT w ArcGIS Online (bez tokena, z podfolderami)
                try {
                    val agolResult = fetchFromRestDirectory(
                        rootUrl = WydotConstants.ARCGIS_ONLINE_ORG_SERVICES_URL,
                        route = route,
                        errorPrefix = "ArcGIS Online WYDOT"
                    )
                    if (agolResult.isSuccess) return@withTimeoutOrNull agolResult
                    lastError = agolResult.exceptionOrNull()
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Log.w("WydotArcGis", "ArcGIS Online org error: ${e.message}")
                    lastError = e
                }

                // 2. Próbujemy katalogi usług na map.wyoroad.info / gisservices.wyoroad.info (z folderami WTIMAP itd.)
                for (restRoot in WydotConstants.ARCGIS_REST_ROOT_URLS) {
                    try {
                        val rootResult = fetchFromRestDirectory(
                            rootUrl = restRoot,
                            route = route,
                            errorPrefix = restRoot.substringAfter("https://").substringBefore("/")
                        )
                        if (rootResult.isSuccess) return@withTimeoutOrNull rootResult
                        lastError = pickMoreInformativeError(lastError, rootResult.exceptionOrNull())
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        Log.w("WydotArcGis", "REST root $restRoot error: ${e.message}")
                        lastError = pickMoreInformativeError(lastError, e)
                    }
                }

                // 3. Fallback bezpośredni na WTIMAP Operational_v3
                for (baseUrl in WydotConstants.ARCGIS_MAPSERVER_URLS) {
                    try {
                        val result = fetchFromMapServer(baseUrl, route)
                        if (result.isSuccess) return@withTimeoutOrNull result
                        lastError = pickMoreInformativeError(lastError, result.exceptionOrNull())
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        Log.w("WydotArcGis", "MapServer $baseUrl error: ${e.message}")
                        lastError = pickMoreInformativeError(lastError, e)
                    }
                }

                val rawMsg = (lastError as? WydotFetchException)?.userMessagePl
                    ?: lastError?.message
                    ?: "Brak dostępu do warstw WYDOT ArcGIS."
                val msg = if (rawMsg.contains("Token Required", ignoreCase = true)) {
                    "Serwer WTIMAP ArcGIS wymaga sesji przeglądarki (Token Required)."
                } else {
                    rawMsg
                }
                Result.failure(
                    WydotFetchException(
                        userMessagePl = msg,
                        technicalDetail = lastError?.toString(),
                        cause = lastError
                    )
                )
            }
            timedResult ?: Result.failure(
                WydotFetchException("Przekroczono czas oczekiwania na WYDOT ArcGIS.")
            )
        }

    private fun pickMoreInformativeError(current: Throwable?, candidate: Throwable?): Throwable? {
        if (candidate == null) return current
        if (current == null) return candidate
        val currentMsg = current.message.orEmpty()
        val candidateMsg = candidate.message.orEmpty()
        if (currentMsg.contains("Token Required", ignoreCase = true) &&
            !candidateMsg.contains("Token Required", ignoreCase = true)
        ) {
            return current
        }
        if (candidateMsg.contains("Token Required", ignoreCase = true)) {
            return candidate
        }
        if (candidateMsg.contains("404") && !currentMsg.contains("404")) {
            return current
        }
        return candidate
    }

    private suspend fun fetchFromRestDirectory(
        rootUrl: String,
        route: RoadRoute,
        errorPrefix: String
    ): Result<RoadFeedPayload> {
        val dirBody = executeGet("$rootUrl?f=json")
        val dirRoot = json.parseToJsonElement(dirBody).jsonObject
        if (dirRoot.containsKey("error")) {
            val errMsg = dirRoot["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                ?: "Błąd katalogu $errorPrefix"
            return Result.failure(WydotFetchException(errMsg))
        }

        val collectedServices = mutableListOf<Triple<String, String, String>>()
        collectedServices += extractServicesFromDirectory(dirRoot, rootUrl)

        val folders = dirRoot["folders"]?.jsonArray.orEmpty()
            .mapNotNull { it.jsonPrimitiveOrNull()?.contentOrNull }
            .filter { f ->
                val fl = f.lowercase(Locale.US)
                fl.contains("wtimap") || fl.contains("streamlined") ||
                    fl.contains("condition") || fl.contains("travel") ||
                    fl.contains("hosted") || fl.contains("road") ||
                    fl.contains("cam") || fl.contains("weather") || fl.contains("rwis")
            }
            .take(6)

        if (folders.isNotEmpty()) {
            val folderSemaphore = Semaphore(3)
            val folderServices = coroutineScope {
                folders.map { folder ->
                    async(Dispatchers.IO) {
                        folderSemaphore.withPermit {
                            try {
                                val folderUrl = "$rootUrl/$folder"
                                val folderBody = executeGet("$folderUrl?f=json")
                                val folderJson = json.parseToJsonElement(folderBody).jsonObject
                                if (!folderJson.containsKey("error")) {
                                    extractServicesFromDirectory(folderJson, rootUrl)
                                } else {
                                    emptyList()
                                }
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                Log.w("WydotArcGis", "Folder $folder error: ${e.message}")
                                emptyList()
                            }
                        }
                    }
                }.awaitAll().flatten()
            }
            collectedServices += folderServices
        }

        val liveServices = collectedServices.filter { (name, type, _) ->
            val n = name.lowercase(Locale.US)
            val isStaticInventory = n.contains("opendata") || n.contains("lrs") ||
                n.contains("milepost") || n.contains("snowfence") || n.contains("camera") ||
                n.contains("boundary") || n.contains("pirs") || n.contains("rest_area") ||
                n.contains("parking")
            !isStaticInventory &&
                (type.equals("FeatureServer", true) || type.equals("MapServer", true)) &&
                (n.contains("condition") || n.contains("closure") || n.contains("vsl") ||
                    n.contains("impact") || n.contains("incident") || n.contains("wind") ||
                    n.contains("restrict") || n.contains("511") || n.contains("travel") ||
                    n.contains("operational") || n.contains("wtimap"))
        }.distinctBy { it.third }

        val auxTelemetryServices = collectedServices.filter { (name, type, _) ->
            val n = name.lowercase(Locale.US)
            (type.equals("FeatureServer", true) || type.equals("MapServer", true)) &&
                (n.contains("camera") || n.contains("webcam") || n.contains("cctv") ||
                    n.contains("rwis") || n.contains("weather") || n.contains("sensor"))
        }.distinctBy { it.third }.take(4)

        if (liveServices.isEmpty()) {
            return Result.failure(
                WydotFetchException("Brak publicznych warstw stanu dróg w katalogu $errorPrefix.")
            )
        }

        var lastServiceError: Throwable? = null
        for ((_, _, serviceUrl) in liveServices.take(4)) {
            val res = fetchFromMapServer(serviceUrl, route, auxTelemetryServices.map { it.third })
            if (res.isSuccess) return res
            lastServiceError = res.exceptionOrNull()
        }

        return Result.failure(
            lastServiceError ?: WydotFetchException("Usługi $errorPrefix nie zwróciły danych dla ${route.displayName}.")
        )
    }

    private fun extractServicesFromDirectory(
        dirObj: JsonObject,
        rootUrl: String
    ): List<Triple<String, String, String>> {
        return dirObj["services"]?.jsonArray.orEmpty().mapNotNull { el ->
            val obj = el.jsonObject
            val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val type = obj["type"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val url = obj["url"]?.jsonPrimitive?.contentOrNull ?: "$rootUrl/$name/$type"
            Triple(name, type, url)
        }
    }

    private suspend fun fetchFromMapServer(
        baseUrl: String,
        route: RoadRoute,
        extraTelemetryServiceUrls: List<String> = emptyList()
    ): Result<RoadFeedPayload> {
        val metaBody = executeGet("$baseUrl?f=json")
        val metaRoot = json.parseToJsonElement(metaBody).jsonObject

        if (metaRoot.containsKey("error")) {
            val errMsg = metaRoot["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                ?: "Błąd odpowiedzi serwera ArcGIS WYDOT"
            return Result.failure(WydotFetchException(errMsg))
        }

        val layers = metaRoot["layers"]?.jsonArray?.mapNotNull { el ->
            val obj = el.jsonObject
            val id = obj["id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val subLayers = (obj["subLayerIds"] as? JsonArray)?.size ?: 0
            LayerInfo(id = id, name = name, isGroupLayer = subLayers > 0)
        }.orEmpty().filter { !it.isGroupLayer }

        if (layers.isEmpty()) {
            return Result.failure(
                WydotFetchException("Serwer WYDOT MapServer nie zwrócił warstw z danymi.")
            )
        }

        val excludedLayerKeywords = listOf(
            "milepost", "rest area", "rest_area", "parking",
            "port of entry", "county", "city", "boundary", "snow fence", "snowfence",
            "lrs", "reference", "district", "legend", "basemap"
        )
        val nonExcludedLayers = layers.filter { layer ->
            val n = layer.name.lowercase(Locale.US)
            excludedLayerKeywords.none { n.contains(it) }
        }

        val conditionLayers = nonExcludedLayers.filter { layer ->
            val n = layer.name.lowercase(Locale.US)
            n.contains("road condition") || n.contains("road_condition") ||
                n.contains("condition") || n.contains("surface") ||
                n.contains("closure") || n.contains("restrict") || n.contains("impact")
        }.take(8)

        val vslLayers = nonExcludedLayers.filter { layer ->
            val n = layer.name.lowercase(Locale.US)
            n.contains("vsl") || n.contains("speed limit") || n.contains("variable speed")
        }.take(4)

        val alertLayers = nonExcludedLayers.filter { layer ->
            val n = layer.name.lowercase(Locale.US)
            n.contains("wind") || n.contains("alert") || n.contains("warn") ||
                n.contains("incident") || n.contains("event") ||
                n.contains("blow") || n.contains("chain")
        }.take(6)

        val cameraLayers = nonExcludedLayers.filter { layer ->
            val n = layer.name.lowercase(Locale.US)
            n.contains("camera") || n.contains("webcam") || n.contains("cctv")
        }.take(4)

        val rwisLayers = nonExcludedLayers.filter { layer ->
            val n = layer.name.lowercase(Locale.US)
            n.contains("rwis") || n.contains("weather") || n.contains("sensor") || n.contains("atmos")
        }.take(4)

        val layerSemaphore = Semaphore(4)
        val (conditionFeatures, vslFeatures, alertFeatures) = coroutineScope {
            val condDef = async {
                conditionLayers.map { layer ->
                    async(Dispatchers.IO) { layerSemaphore.withPermit { queryLayerFeatures(baseUrl, layer.id) } }
                }.awaitAll().flatten()
            }
            val vslDef = async {
                vslLayers.map { layer ->
                    async(Dispatchers.IO) { layerSemaphore.withPermit { queryLayerFeatures(baseUrl, layer.id) } }
                }.awaitAll().flatten()
            }
            val alertDef = async {
                alertLayers.map { layer ->
                    async(Dispatchers.IO) { layerSemaphore.withPermit { queryLayerFeatures(baseUrl, layer.id) } }
                }.awaitAll().flatten()
            }
            Triple(condDef.await(), vslDef.await(), alertDef.await())
        }

        if (conditionFeatures.isEmpty() && vslFeatures.isEmpty() && alertFeatures.isEmpty()) {
            return Result.failure(
                WydotFetchException("Brak aktywnych obiektów na warstwach WYDOT ArcGIS.")
            )
        }

        val nowMillis = System.currentTimeMillis()
        val catalog = WyomingCorridorCatalog.segmentsForRoute(route)

        val matchingConditions = conditionFeatures.filter { f ->
            matchesRouteFeature(f, route, catalog)
        }
        val matchingVsl = vslFeatures.filter { f ->
            matchesRouteFeature(f, route, catalog)
        }
        val matchingAlerts = alertFeatures.filter { f ->
            matchesRouteFeature(f, route, catalog)
        }

        val hasAnyMeaningfulStatus = matchingConditions.any { it.condition != SurfaceCondition.UNKNOWN } ||
            matchingVsl.any { it.vslSpeedMph != null } ||
            matchingAlerts.any { it.warnings.isNotEmpty() || it.condition != SurfaceCondition.UNKNOWN }

        if ((matchingConditions.isEmpty() && matchingVsl.isEmpty() && matchingAlerts.isEmpty()) || !hasAnyMeaningfulStatus) {
            return Result.failure(
                WydotFetchException("Brak dopasowanych danych dla trasy ${route.displayName} w warstwie ArcGIS.")
            )
        }

        // Opcjonalnie pobieramy kamery i sensory RWIS z warstw w tym MapServerze oraz sąsiednich usług katalogu
        val allArcWebcams = mutableListOf<ParsedArcWebcam>()
        val allArcSensors = mutableListOf<ParsedArcSensor>()

        val externalTelemetryUrls = extraTelemetryServiceUrls
            .filter { it != baseUrl }
            .distinct()
            .take(3)
        withTimeoutOrNull(2_800L) {
            coroutineScope {
                val camJobs = cameraLayers.map { layer ->
                    async(Dispatchers.IO) { layerSemaphore.withPermit { queryCameraLayerFeatures(baseUrl, layer.id) } }
                }
                val rwisJobs = rwisLayers.map { layer ->
                    async(Dispatchers.IO) { layerSemaphore.withPermit { querySensorLayerFeatures(baseUrl, layer.id) } }
                }
                val extJobs = externalTelemetryUrls.map { svcUrl ->
                    async(Dispatchers.IO) { layerSemaphore.withPermit { fetchAuxTelemetryService(svcUrl) } }
                }
                camJobs.awaitAll().forEach { allArcWebcams += it }
                rwisJobs.awaitAll().forEach { allArcSensors += it }
                extJobs.awaitAll().forEach { bundle ->
                    allArcWebcams += bundle.webcams
                    allArcSensors += bundle.sensors
                }
            }
        }

        val matchingWebcams = allArcWebcams.filter { w ->
            matchesTelemetryRoute("${w.webcam.title} ${w.allText}", w.point, route, catalog)
        }
        val matchingSensors = allArcSensors.filter { s ->
            matchesTelemetryRoute("${s.sensor.stationName} ${s.allText}", s.point, route, catalog)
        }

        val webcamAssignments = assignArcWebcamsToCatalog(matchingWebcams, catalog)
        val sensorAssignments = assignArcSensorsToCatalog(matchingSensors, catalog)

        val segments = catalog.map { ref ->
            mapCatalogToLiveSegment(
                ref = ref,
                conditions = matchingConditions,
                vslPoints = matchingVsl,
                alerts = matchingAlerts,
                assignedWebcams = webcamAssignments[ref.id].orEmpty(),
                assignedSensors = sensorAssignments[ref.id].orEmpty(),
                nowMillis = nowMillis
            )
        }.let { list ->
            if (route == RoadRoute.I80 || route == RoadRoute.I90) {
                list.sortedBy { it.mileMarkerStart }
            } else {
                list
            }
        }

        return Result.success(
            RoadFeedPayload(
                route = route,
                segments = segments,
                fetchedAtMillis = nowMillis,
                sourceLabel = sourceName
            )
        )
    }

    private suspend fun fetchAuxTelemetryService(serviceUrl: String): AuxTelemetryBundle {
        return try {
            val metaBody = executeGet("$serviceUrl?f=json")
            val metaRoot = json.parseToJsonElement(metaBody).jsonObject
            if (metaRoot.containsKey("error")) return AuxTelemetryBundle(emptyList(), emptyList())

            val layers = metaRoot["layers"]?.jsonArray?.mapNotNull { el ->
                val obj = el.jsonObject
                val id = obj["id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
                val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val subLayers = (obj["subLayerIds"] as? JsonArray)?.size ?: 0
                LayerInfo(id = id, name = name, isGroupLayer = subLayers > 0)
            }.orEmpty().filter { !it.isGroupLayer }

            val webcams = mutableListOf<ParsedArcWebcam>()
            val sensors = mutableListOf<ParsedArcSensor>()
            for (layer in layers.take(6)) {
                val n = layer.name.lowercase(Locale.US)
                when {
                    n.contains("camera") || n.contains("webcam") || n.contains("cctv") -> {
                        webcams += queryCameraLayerFeatures(serviceUrl, layer.id)
                    }
                    n.contains("rwis") || n.contains("weather") || n.contains("sensor") || n.contains("atmos") -> {
                        sensors += querySensorLayerFeatures(serviceUrl, layer.id)
                    }
                }
            }
            AuxTelemetryBundle(webcams = webcams, sensors = sensors)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            AuxTelemetryBundle(emptyList(), emptyList())
        }
    }

    private suspend fun queryCameraLayerFeatures(baseUrl: String, layerId: Int): List<ParsedArcWebcam> {
        return try {
            val where = URLEncoder.encode("1=1", "UTF-8")
            val url = "$baseUrl/$layerId/query?where=$where&outFields=*&outSR=4326&f=json"
            val body = executeGet(url)
            val root = json.parseToJsonElement(body).jsonObject
            if (root.containsKey("error")) return emptyList()
            val features = root["features"]?.jsonArray ?: return emptyList()
            features.mapNotNull { parseArcGisWebcamFeature(it.jsonObject) }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            emptyList()
        }
    }

    private suspend fun querySensorLayerFeatures(baseUrl: String, layerId: Int): List<ParsedArcSensor> {
        return try {
            val where = URLEncoder.encode("1=1", "UTF-8")
            val url = "$baseUrl/$layerId/query?where=$where&outFields=*&outSR=4326&f=json"
            val body = executeGet(url)
            val root = json.parseToJsonElement(body).jsonObject
            if (root.containsKey("error")) return emptyList()
            val features = root["features"]?.jsonArray ?: return emptyList()
            features.mapNotNull { parseArcGisSensorFeature(it.jsonObject) }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            emptyList()
        }
    }

    private suspend fun queryLayerFeatures(baseUrl: String, layerId: Int): List<ParsedArcFeature> {
        return try {
            val where = URLEncoder.encode("1=1", "UTF-8")
            val url = "$baseUrl/$layerId/query?where=$where&outFields=*&outSR=4326&f=json"
            val body = executeGet(url)
            val root = json.parseToJsonElement(body).jsonObject
            if (root.containsKey("error")) return emptyList()

            val features = root["features"]?.jsonArray ?: return emptyList()
            features.mapNotNull { parseFeature(it.jsonObject) }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w("WydotArcGis", "Query layer $layerId failed: ${e.message}")
            emptyList()
        }
    }

    private fun parseFeature(featureObj: JsonObject): ParsedArcFeature? {
        val attrs = featureObj["attributes"]?.jsonObject ?: return null

        val attrTextMap = attrs.entries.associate { (k, v) ->
            k.lowercase(Locale.US) to (v.jsonPrimitiveOrNull()?.contentOrNull ?: "")
        }

        val allValues = attrTextMap.values.filter { it.isNotBlank() && it != "null" }
        val allText = allValues.joinToString(" | ")

        val statusRaw = attrTextMap.entries
            .filter { (k, v) ->
                v.isNotBlank() && v != "null" &&
                    !k.contains("surface_type") && !k.contains("pavement") &&
                    !k.contains("objectid") && !k.contains("globalid") &&
                    (
                        k.contains("cond") || k.contains("stat") || k.contains("surf") ||
                            k.contains("impact") || k.contains("desc") || k.contains("head") ||
                            k.contains("msg") || k.contains("mess") || k.contains("restr") ||
                            k.contains("advis") || k.contains("comm") || k.contains("detail") ||
                            k.contains("wind") || k.contains("clos")
                        )
            }
            .joinToString(" | ") { it.value }
            .ifBlank { allText }

        val speedAttr = listOf("vsl", "speed_limit", "speedlimit", "posted_speed", "variable_speed", "cur_speed").firstNotNullOfOrNull { key ->
            attrTextMap.entries.firstOrNull { (k, _) ->
                k.contains(key) &&
                    !k.contains("wind") && !k.contains("gust") &&
                    !k.contains("id") && !k.contains("code") &&
                    !k.contains("station") && !k.contains("length") &&
                    !k.contains("mile") && !k.contains("mp")
            }?.value
                ?.trim()
                ?.takeWhile { it.isDigit() }
                ?.toIntOrNull()
                ?.takeIf { it in 25..80 && it % 5 == 0 }
        }

        val vslSpeed = speedAttr ?: WydotConditionParser.extractVslSpeedMph(allText)
        val condition = WydotConditionParser.parseSurfaceCondition(statusRaw)
        val warnings = WydotConditionParser.parseWarnings(allText)
        val weightClosureLbs = WydotConditionParser.extractWeightClosureLbs(allText)

        val mpStart = attrTextMap.entries.firstOrNull {
            (it.key.contains("start") || it.key.contains("beg") || it.key.contains("from")) &&
                (it.key.contains("mp") || it.key.contains("mile") || it.key.contains("rm"))
        }?.value?.toDoubleOrNull()
        val mpEnd = attrTextMap.entries.firstOrNull {
            (it.key.contains("end") || it.key.contains("to")) &&
                (it.key.contains("mp") || it.key.contains("mile") || it.key.contains("rm"))
        }?.value?.toDoubleOrNull()

        val extractedRange = if (mpStart != null && mpEnd != null) {
            minOf(mpStart, mpEnd) to maxOf(mpStart, mpEnd)
        } else {
            WydotConditionParser.extractMileMarkerRange(allText)
        }

        val updatedMillis = listOf("updated", "last_update", "timestamp", "editdate", "modified")
            .firstNotNullOfOrNull { key ->
                attrs.entries.firstOrNull { it.key.lowercase(Locale.US).contains(key) }
                    ?.value?.jsonPrimitiveOrNull()?.contentOrNull?.toLongOrNull()
            }

        val geometryPoints = parseGeometry(featureObj["geometry"])

        if (allText.isBlank() && vslSpeed == null && geometryPoints.isEmpty()) {
            return null
        }

        return ParsedArcFeature(
            allText = allText,
            description = statusRaw,
            condition = condition,
            warnings = warnings,
            weightClosureLbs = weightClosureLbs,
            vslSpeedMph = vslSpeed,
            mileStart = extractedRange?.first,
            mileEnd = extractedRange?.second,
            geometry = geometryPoints,
            updatedMillis = updatedMillis
        )
    }

    private fun parseGeometry(geometryElement: JsonElement?): List<LatLngPoint> {
        val obj = geometryElement as? JsonObject ?: return emptyList()
        val paths = obj["paths"] as? JsonArray
        if (paths != null && paths.isNotEmpty()) {
            val firstPath = paths.firstOrNull() as? JsonArray ?: return emptyList()
            return firstPath.mapNotNull { pt ->
                val arr = pt as? JsonArray ?: return@mapNotNull null
                val lng = arr.getOrNull(0)?.jsonPrimitiveOrNull()?.doubleOrNull ?: return@mapNotNull null
                val lat = arr.getOrNull(1)?.jsonPrimitiveOrNull()?.doubleOrNull ?: return@mapNotNull null
                normalizeCoordPoint(lat, lng)
            }
        }
        val x = obj["x"]?.jsonPrimitiveOrNull()?.doubleOrNull
        val y = obj["y"]?.jsonPrimitiveOrNull()?.doubleOrNull
        if (x != null && y != null) {
            return listOfNotNull(normalizeCoordPoint(y, x))
        }
        return emptyList()
    }

    private fun pointToPolylineDistanceSq(
        point: LatLngPoint,
        polyline: List<LatLngPoint>
    ): Double {
        if (polyline.isEmpty()) return Double.MAX_VALUE
        if (polyline.size == 1) {
            val dLat = point.lat - polyline[0].lat
            val dLng = point.lng - polyline[0].lng
            return dLat * dLat + dLng * dLng
        }
        var minDist = Double.MAX_VALUE
        for (i in 0 until polyline.size - 1) {
            val d = pointToSegmentDistanceSq(point, polyline[i], polyline[i + 1])
            if (d < minDist) minDist = d
        }
        return minDist
    }

    private fun pointToSegmentDistanceSq(
        p: LatLngPoint,
        a: LatLngPoint,
        b: LatLngPoint
    ): Double {
        val dx = b.lng - a.lng
        val dy = b.lat - a.lat
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-12) {
            val dLat = p.lat - a.lat
            val dLng = p.lng - a.lng
            return dLat * dLat + dLng * dLng
        }
        val t = (((p.lng - a.lng) * dx + (p.lat - a.lat) * dy) / lenSq).coerceIn(0.0, 1.0)
        val projLng = a.lng + t * dx
        val projLat = a.lat + t * dy
        val dLat = p.lat - projLat
        val dLng = p.lng - projLng
        return dLat * dLat + dLng * dLng
    }

    private fun matchesRouteFeature(
        feature: ParsedArcFeature,
        route: RoadRoute,
        catalog: List<WyomingCorridorCatalog.CorridorReference>
    ): Boolean {
        if (WydotConditionParser.mentionsConflictingRoute(feature.allText, route)) {
            return false
        }
        if (WydotConditionParser.mentionsRoute(feature.allText, route)) {
            return true
        }
        return matchesAnyCatalogGeometry(feature, catalog)
    }

    private fun matchesAnyCatalogGeometry(
        feature: ParsedArcFeature,
        catalog: List<WyomingCorridorCatalog.CorridorReference>
    ): Boolean {
        val pt = feature.geometry.firstOrNull() ?: return false
        return catalog.any { ref ->
            pointToPolylineDistanceSq(pt, ref.geometry) < 0.004
        }
    }

    private fun matchesTelemetryRoute(
        allText: String,
        point: LatLngPoint?,
        route: RoadRoute,
        catalog: List<WyomingCorridorCatalog.CorridorReference>
    ): Boolean {
        if (WydotConditionParser.mentionsConflictingPrimaryRoute(allText, route)) return false
        if (WydotConditionParser.mentionsRoute(allText, route)) return true
        if (point != null) {
            val near = catalog.any { ref ->
                pointToPolylineDistanceSq(point, ref.geometry) < 0.012
            }
            if (near) return true
        }
        val lower = allText.lowercase(Locale.US)
        return catalog.any { ref ->
            ref.keywords.any { kw ->
                !kw.startsWith("exit ") && Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(lower)
            }
        }
    }

    private fun mapCatalogToLiveSegment(
        ref: WyomingCorridorCatalog.CorridorReference,
        conditions: List<ParsedArcFeature>,
        vslPoints: List<ParsedArcFeature>,
        alerts: List<ParsedArcFeature>,
        assignedWebcams: List<RoadWebcam>,
        assignedSensors: List<RoadWeatherSensor>,
        nowMillis: Long
    ): RoadSegment {
        val matchedCond = conditions.filter { featureMatchesCorridor(it, ref) }
        val matchedVsl = vslPoints.filter { featureMatchesCorridor(it, ref) }
        val matchedAlerts = alerts.filter { featureMatchesCorridor(it, ref) }

        val combinedFeatures = matchedCond + matchedAlerts
        val worstCondition = combinedFeatures
            .map { it.condition }
            .filter { it != SurfaceCondition.UNKNOWN }
            .maxByOrNull { it.severityRank }
            ?: SurfaceCondition.DRY

        val isClosed = worstCondition == SurfaceCondition.CLOSED
        val allWarnings = (combinedFeatures.flatMap { it.warnings } + matchedVsl.flatMap { it.warnings }).distinct()
        val weightClosureLbs = combinedFeatures.mapNotNull { it.weightClosureLbs }.maxOrNull()

        val rawDescriptions = combinedFeatures.map { it.description }.filter { it.isNotBlank() }
        val conditionDetail = if (rawDescriptions.isNotEmpty()) {
            WydotConditionParser.translateConditionToPolish(rawDescriptions.joinToString(" "), worstCondition)
        } else {
            worstCondition.labelPl
        }

        val vslLimit = if (isClosed) {
            null
        } else {
            matchedVsl.mapNotNull { it.vslSpeedMph }.minOrNull()
                ?: matchedCond.mapNotNull { it.vslSpeedMph }.minOrNull()
                ?: ref.defaultMaxMph
        }

        val poly = matchedCond.firstOrNull { it.geometry.size >= 2 }?.geometry ?: ref.geometry
        val updated = combinedFeatures.mapNotNull { it.updatedMillis }.maxOrNull() ?: nowMillis

        return RoadSegment(
            id = ref.id,
            route = ref.route,
            routeLabel = ref.routeLabel,
            name = ref.displayName,
            fromLocation = ref.fromLocation,
            toLocation = ref.toLocation,
            mileMarkerStart = ref.mileStart,
            mileMarkerEnd = ref.mileEnd,
            surfaceCondition = worstCondition,
            conditionDetailPl = conditionDetail,
            warnings = allWarnings,
            warningDetailsPl = allWarnings.map { it.labelPl },
            weightClosureThresholdLbs = weightClosureLbs,
            vslSpeedMph = vslLimit,
            isVslActive = vslLimit != null && vslLimit < ref.defaultMaxMph,
            isClosed = isClosed,
            updatedAtMillis = updated,
            updatedTimeText = WydotConditionParser.formatLocalTime(updated),
            coordinates = poly,
            centerLat = ref.centerLat,
            centerLng = ref.centerLng,
            sourceLabel = sourceName,
            sensors = assignedSensors,
            webcams = assignedWebcams
        )
    }

    private fun assignArcWebcamsToCatalog(
        webcams: List<ParsedArcWebcam>,
        catalog: List<WyomingCorridorCatalog.CorridorReference>
    ): Map<String, List<RoadWebcam>> {
        if (webcams.isEmpty() || catalog.isEmpty()) return emptyMap()
        val route = catalog.first().route
        val lastSeg = catalog.last()
        val result = catalog.associate { it.id to mutableListOf<RoadWebcam>() }

        for (w in webcams) {
            if (WydotConditionParser.mentionsConflictingPrimaryRoute("${w.webcam.title} ${w.allText}", route)) {
                continue
            }
            val effectiveMp = WydotSensorAndWebcamParser.effectiveWebcamMilepost(w.webcam, route)
                ?: WydotSensorAndWebcamParser.resolveKnownTelemetryMilepost(w.allText, route)
            val normalizedCam = if (w.webcam.milepost == null && effectiveMp != null) {
                w.webcam.copy(milepost = effectiveMp)
            } else {
                w.webcam
            }

            var chosenRef: WyomingCorridorCatalog.CorridorReference? = null
            if (effectiveMp != null) {
                val direct = catalog.filter { ref ->
                    WydotSensorAndWebcamParser.matchWebcamToReference(normalizedCam, ref)
                }
                chosenRef = if (direct.isNotEmpty()) {
                    direct.minByOrNull {
                        WydotSensorAndWebcamParser.matchDistanceFallback(effectiveMp, it, isLastSegment = (it === lastSeg))
                    }
                } else {
                    val nearest = catalog.minByOrNull {
                        WydotSensorAndWebcamParser.matchDistanceFallback(effectiveMp, it, isLastSegment = (it === lastSeg))
                    }
                    nearest?.takeIf { ref ->
                        val edgeDist = if (effectiveMp in ref.mileStart..ref.mileEnd) {
                            0.0
                        } else {
                            minOf(abs(effectiveMp - ref.mileStart), abs(effectiveMp - ref.mileEnd))
                        }
                        edgeDist <= 5.0
                    }
                }
            }

            if (chosenRef == null && effectiveMp == null && w.point != null) {
                val bestGeom = catalog.minByOrNull { ref ->
                    pointToPolylineDistanceSq(w.point, ref.geometry)
                }
                if (bestGeom != null && pointToPolylineDistanceSq(w.point, bestGeom.geometry) < 0.004) {
                    chosenRef = bestGeom
                }
            }

            if (chosenRef == null && effectiveMp == null) {
                val metaLower = "${normalizedCam.title} ${WydotSensorAndWebcamParser.extractCameraUrlHints(normalizedCam.imageUrl)} ${w.allText}".lowercase(Locale.US)
                chosenRef = catalog.firstOrNull { ref ->
                    ref.keywords.any { kw ->
                        !kw.startsWith("exit ") && Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(metaLower)
                    }
                }
            }

            if (chosenRef != null) {
                result[chosenRef.id]?.add(normalizedCam)
            }
        }

        return result.mapValues { (_, list) ->
            WydotSensorAndWebcamParser.mergeDuplicateWebcams(list)
                .sortedBy { WydotSensorAndWebcamParser.effectiveWebcamMilepost(it, route) ?: Double.MAX_VALUE }
        }
    }

    private fun assignArcSensorsToCatalog(
        sensors: List<ParsedArcSensor>,
        catalog: List<WyomingCorridorCatalog.CorridorReference>
    ): Map<String, List<RoadWeatherSensor>> {
        if (sensors.isEmpty() || catalog.isEmpty()) return emptyMap()
        val route = catalog.first().route
        val lastSeg = catalog.last()
        val result = catalog.associate { it.id to mutableListOf<RoadWeatherSensor>() }

        for (s in sensors) {
            if (WydotConditionParser.mentionsConflictingPrimaryRoute("${s.sensor.stationName} ${s.allText}", route)) {
                continue
            }
            val effectiveMp = WydotSensorAndWebcamParser.effectiveSensorMilepost(s.sensor, route)
                ?: WydotSensorAndWebcamParser.resolveKnownTelemetryMilepost(s.allText, route)
            val normalizedSensor = if (s.sensor.milepost == null && effectiveMp != null) {
                s.sensor.copy(milepost = effectiveMp)
            } else {
                s.sensor
            }

            var chosenRef: WyomingCorridorCatalog.CorridorReference? = null
            if (effectiveMp != null) {
                val direct = catalog.filter { ref ->
                    WydotSensorAndWebcamParser.matchSensorToReference(normalizedSensor, ref)
                }
                chosenRef = if (direct.isNotEmpty()) {
                    direct.minByOrNull {
                        WydotSensorAndWebcamParser.matchDistanceFallback(effectiveMp, it, isLastSegment = (it === lastSeg))
                    }
                } else {
                    val nearest = catalog.minByOrNull {
                        WydotSensorAndWebcamParser.matchDistanceFallback(effectiveMp, it, isLastSegment = (it === lastSeg))
                    }
                    nearest?.takeIf { ref ->
                        val edgeDist = if (effectiveMp in ref.mileStart..ref.mileEnd) {
                            0.0
                        } else {
                            minOf(abs(effectiveMp - ref.mileStart), abs(effectiveMp - ref.mileEnd))
                        }
                        edgeDist <= 5.0
                    }
                }
            }

            if (chosenRef == null && effectiveMp == null && s.point != null) {
                val bestGeom = catalog.minByOrNull { ref ->
                    pointToPolylineDistanceSq(s.point, ref.geometry)
                }
                if (bestGeom != null && pointToPolylineDistanceSq(s.point, bestGeom.geometry) < 0.004) {
                    chosenRef = bestGeom
                }
            }

            if (chosenRef == null && effectiveMp == null) {
                val metaLower = "${normalizedSensor.stationName} ${s.allText}".lowercase(Locale.US)
                chosenRef = catalog.firstOrNull { ref ->
                    ref.keywords.any { kw ->
                        !kw.startsWith("exit ") && Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(metaLower)
                    }
                }
            }

            if (chosenRef != null) {
                result[chosenRef.id]?.add(normalizedSensor)
            }
        }

        return result.mapValues { (_, list) ->
            WydotSensorAndWebcamParser.mergeDuplicateSensors(list)
                .sortedBy { WydotSensorAndWebcamParser.effectiveSensorMilepost(it, route) ?: Double.MAX_VALUE }
        }
    }

    private fun featureMatchesCorridor(
        feature: ParsedArcFeature,
        ref: WyomingCorridorCatalog.CorridorReference
    ): Boolean {
        if (WydotConditionParser.mentionsConflictingPrimaryRoute(feature.allText, ref.route)) {
            return false
        }

        val mStart = feature.mileStart
        val mEnd = feature.mileEnd
        if (mStart != null && mEnd != null) {
            return WydotConditionParser.mileRangesOverlap(mStart, mEnd, ref.mileStart, ref.mileEnd)
        }

        val pt = feature.geometry.firstOrNull()
        if (pt != null && pointToPolylineDistanceSq(pt, ref.geometry) < 0.008) {
            return true
        }

        val text = feature.allText.lowercase(Locale.US)
        return ref.keywords.any { kw ->
            Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(text)
        }
    }

    private suspend fun executeGet(url: String): String {
        val extraHeaders = if (url.contains("wyoroad.info")) {
            mapOf(
                "Referer" to WydotConstants.WYOROAD_MAP_URL,
                "Origin" to "https://map.wyoroad.info"
            )
        } else {
            emptyMap()
        }
        return okHttpClient.executeGetCancellable(
            url = url,
            acceptHeader = "application/json",
            extraHeaders = extraHeaders,
            errorMessageBuilder = { code -> "Serwer WYDOT ArcGIS odpowiedział kodem HTTP $code." }
        )
    }

    private fun JsonElement.jsonPrimitiveOrNull() = (this as? JsonPrimitive)

    companion object {
        private fun normalizeCoordPoint(latOrY: Double, lngOrX: Double): LatLngPoint? {
            if (latOrY in 40.0..46.0 && lngOrX in -112.0..-103.5) {
                return LatLngPoint(lat = latOrY, lng = lngOrX)
            }
            if (abs(lngOrX) > 1_000_000.0 && abs(latOrY) > 1_000_000.0) {
                val lng = (lngOrX / 20037508.34) * 180.0
                var lat = (latOrY / 20037508.34) * 180.0
                lat = 180.0 / PI * (2.0 * atan(exp(lat * PI / 180.0)) - PI / 2.0)
                if (lat in 40.0..46.0 && lng in -112.0..-103.5) {
                    return LatLngPoint(lat = lat, lng = lng)
                }
            }
            return null
        }

        internal fun parseArcGisWebcamFeature(featureObj: JsonObject): ParsedArcWebcam? {
            val attrs = featureObj["attributes"]?.jsonObject ?: return null
            val attrMap = attrs.entries.associate { (k, v) ->
                k.lowercase(Locale.US) to ((v as? JsonPrimitive)?.contentOrNull ?: "")
            }

            val rawImageUrl = attrMap.entries.firstOrNull { (k, v) ->
                val vl = v.lowercase(Locale.US)
                v.isNotBlank() && v != "null" && (
                    k.contains("img") || k.contains("image") || k.contains("snapshot") ||
                        k.contains("cache") || k.contains("photo") || k.contains("cam_url") ||
                        k.contains("webcam") ||
                        vl.contains("web-cam/cache") || vl.endsWith(".jpg") ||
                        vl.endsWith(".jpeg") || vl.endsWith(".png") || vl.endsWith(".webp")
                    )
            }?.value ?: return null

            val resolvedImageUrl = WydotConstants.resolveUrl(
                raw = rawImageUrl,
                baseUrl = WydotConstants.WYOROAD_HOME_URL,
                fallbackHost = WydotConstants.WYOROAD_HOSTS.first()
            ) ?: return null

            val pageUrl = attrMap.entries.firstOrNull { (k, v) ->
                v.isNotBlank() && v != "null" &&
                    (k.contains("page") || k.contains("link") || k == "url" || k.contains("web")) &&
                    v != rawImageUrl
            }?.value?.let {
                WydotConstants.resolveUrl(it, WydotConstants.WYOROAD_HOME_URL, WydotConstants.WYOROAD_HOSTS.first())
            }

            val title = listOf("location", "cam_name", "camera_name", "title", "name", "site", "description")
                .firstNotNullOfOrNull { key ->
                    attrMap.entries.firstOrNull {
                        it.key.contains(key) && !it.key.contains("objectid") &&
                            it.value.isNotBlank() && it.value != "null"
                    }?.value
                }
                ?.trim()
                ?.take(72)
                ?: "Kamera WYDOT"

            val descriptiveText = attrMap.entries
                .filter { (k, v) ->
                    v.isNotBlank() && v != "null" &&
                        !k.contains("objectid") && !k.contains("globalid") &&
                        k != "fid" && k != "id" && !k.endsWith("_id") && !k.contains("shape")
                }
                .joinToString(" | ") { it.value }
            val urlHints = WydotSensorAndWebcamParser.extractCameraUrlHints(resolvedImageUrl)

            val explicitMp = attrMap.entries.firstOrNull { (k, v) ->
                v.isNotBlank() && v != "null" && !k.contains("id") &&
                    (k == "mp" || k == "mm" || k == "milepost" || k == "mile_marker" || k == "ref_post" || k.contains("milepost"))
            }?.value?.toDoubleOrNull()
            val mp = explicitMp
                ?: WydotConditionParser.extractSingleMilepost("$title $urlHints")
                ?: WydotConditionParser.extractSingleMilepost(descriptiveText)

            val geomObj = featureObj["geometry"] as? JsonObject
            val x = geomObj?.get("x")?.let { it as? JsonPrimitive }?.doubleOrNull
            val y = geomObj?.get("y")?.let { it as? JsonPrimitive }?.doubleOrNull
            val point = if (x != null && y != null) normalizeCoordPoint(y, x) else null

            val lowerTitleDir = "$title $resolvedImageUrl".lowercase(Locale.US)
            val direction = when {
                lowerTitleDir.contains("east") || Regex("""_eb\b|\beb_""").containsMatchIn(lowerTitleDir) -> "Widok na wschód (EB)"
                lowerTitleDir.contains("west") || Regex("""_wb\b|\bwb_""").containsMatchIn(lowerTitleDir) -> "Widok na zachód (WB)"
                lowerTitleDir.contains("north") || Regex("""_nb\b|\bnb_""").containsMatchIn(lowerTitleDir) -> "Widok na północ (NB)"
                lowerTitleDir.contains("south") || Regex("""_sb\b|\bsb_""").containsMatchIn(lowerTitleDir) -> "Widok na południe (SB)"
                else -> null
            }

            return ParsedArcWebcam(
                webcam = RoadWebcam(
                    id = "cam_${resolvedImageUrl.hashCode().toUInt()}",
                    title = title,
                    directionLabel = direction,
                    milepost = mp,
                    imageUrl = resolvedImageUrl,
                    pageUrl = pageUrl
                ),
                allText = descriptiveText.ifBlank { title },
                point = point
            )
        }

        internal fun parseArcGisSensorFeature(featureObj: JsonObject): ParsedArcSensor? {
            val attrs = featureObj["attributes"]?.jsonObject ?: return null
            val attrMap = attrs.entries.associate { (k, v) ->
                k.lowercase(Locale.US) to ((v as? JsonPrimitive)?.contentOrNull ?: "")
            }
            val airTemp = attrMap.entries.firstOrNull { (k, _) ->
                k.contains("air") && k.contains("temp")
            }?.value?.toDoubleOrNull()?.roundToInt()?.takeIf { it in -60..145 }
            val surfTemp = attrMap.entries.firstOrNull { (k, _) ->
                (k.contains("surf") || k.contains("pave") || k.contains("road")) && k.contains("temp")
            }?.value?.toDoubleOrNull()?.roundToInt()?.takeIf { it in -60..145 }
            val windSpeed = attrMap.entries.firstOrNull { (k, _) ->
                k.contains("wind") && !k.contains("gust") && !k.contains("dir")
            }?.value?.toDoubleOrNull()?.roundToInt()?.takeIf { it in 0..150 }
            val windGust = attrMap.entries.firstOrNull { (k, _) ->
                k.contains("gust")
            }?.value?.toDoubleOrNull()?.roundToInt()?.takeIf { it in 0..160 }

            if (airTemp == null && surfTemp == null && windSpeed == null && windGust == null) {
                return null
            }

            val stationName = listOf("station", "site", "location", "name")
                .firstNotNullOfOrNull { key ->
                    attrMap.entries.firstOrNull {
                        it.key.contains(key) && !it.key.contains("objectid") &&
                            it.value.isNotBlank() && it.value != "null"
                    }?.value
                }
                ?.trim()
                ?.take(64)
                ?: "Stacja RWIS"
            val descriptiveText = attrMap.entries
                .filter { (k, v) ->
                    v.isNotBlank() && v != "null" &&
                        !k.contains("objectid") && !k.contains("globalid") &&
                        k != "fid" && k != "id" && !k.endsWith("_id") && !k.contains("shape")
                }
                .joinToString(" | ") { it.value }
            val explicitMp = attrMap.entries.firstOrNull { (k, v) ->
                v.isNotBlank() && v != "null" && !k.contains("id") &&
                    (k == "mp" || k == "mm" || k == "milepost" || k == "mile_marker" || k == "ref_post" || k.contains("milepost"))
            }?.value?.toDoubleOrNull()
            val mp = explicitMp
                ?: WydotConditionParser.extractSingleMilepost(stationName)
                ?: WydotConditionParser.extractSingleMilepost(descriptiveText)
            val windDir = attrMap.entries.firstOrNull { (k, v) ->
                v.isNotBlank() && v != "null" && k.contains("wind") && k.contains("dir")
            }?.value?.trim()?.take(8)
            val geomObj = featureObj["geometry"] as? JsonObject
            val x = geomObj?.get("x")?.let { it as? JsonPrimitive }?.doubleOrNull
            val y = geomObj?.get("y")?.let { it as? JsonPrimitive }?.doubleOrNull
            val point = if (x != null && y != null) normalizeCoordPoint(y, x) else null

            return ParsedArcSensor(
                sensor = RoadWeatherSensor(
                    stationName = stationName,
                    milepost = mp,
                    airTempF = airTemp,
                    surfaceTempF = surfTemp,
                    windSpeedMph = windSpeed,
                    windGustMph = windGust,
                    windDirection = windDir
                ),
                allText = descriptiveText.ifBlank { stationName },
                point = point
            )
        }
    }
}
