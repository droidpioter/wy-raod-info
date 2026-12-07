package com.wyoroad.conditions.data.source

import com.wyoroad.conditions.data.model.RoadRoute
import com.wyoroad.conditions.data.model.RoadSegment
import com.wyoroad.conditions.data.model.RoadWarningType
import com.wyoroad.conditions.data.model.SurfaceCondition
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Warstwa abstrakcji źródła danych drogowych WYDOT.
 *
 * ŹRÓDŁO DANYCH (WYŁĄCZNIE OFICJALNA STRONA WYOMING — `wyoroad.info`):
 * 1. Oficjalne raporty tekstowe Wyoming 511 (`https://www.wyoroad.info/pls/Browse/WRR.RoutesResults?SelectedRoute=I80`),
 *    stacje RWIS (`wl.weather`), kamery (`Highway/WebCameras/I80.html`, `WRR.Cameras`) oraz
 *    ewentualne odczyty z `map.wyoroad.info`.
 * 2. Wszystkie zapytania są kierowane wyłącznie na domeny `*.wyoroad.info` z nagłówkiem
 *    `User-Agent: WyoRoad80/1.0 (Android; WYDOT 511 Reader)` i limitem odpytywania co 5 minut.
 */
interface RoadDataSource {
    val sourceName: String
    suspend fun fetchRoute(route: RoadRoute): Result<RoadFeedPayload>
}

data class RoadFeedPayload(
    val route: RoadRoute,
    val segments: List<RoadSegment>,
    val fetchedAtMillis: Long,
    val sourceLabel: String
)

class WydotFetchException(
    val userMessagePl: String,
    val technicalDetail: String? = null,
    cause: Throwable? = null
) : Exception(userMessagePl, cause)

object WydotConstants {
    const val USER_AGENT = "WyoRoad80/1.0 (Android; WYDOT 511 Reader; non-commercial)"
    const val WYOROAD_HOME_URL = "https://www.wyoroad.info/"
    const val WYOROAD_MAP_URL = "https://map.wyoroad.info/"
    const val WYOROAD_WTIMAP_URL = "https://map.wyoroad.info/wtimap/index.html"
    const val WYOROAD_ROUTES_RESULTS_BASE = "https://www.wyoroad.info/pls/Browse/WRR.RoutesResults"
    const val WYOROAD_CAMERAS_URL = "https://www.wyoroad.info/pls/Browse/WRR.Cameras"
    const val WYOROAD_WEBCAMS_INDEX_URL = "https://www.wyoroad.info/Highway/WebCameras/"
    const val WYOROAD_WEATHER_URL = "https://www.wyoroad.info/pls/Browse/wl.weather"

    fun routesResultsUrl(host: String, selectedRoute: String): String =
        "$host/pls/Browse/WRR.RoutesResults?SelectedRoute=$selectedRoute"

    fun weatherRouteUrl(host: String, selectedRoute: String): String =
        "$host/pls/Browse/wl.weather?SelectedRoute=$selectedRoute"

    fun webcamRoutePageUrl(host: String, routeCode: String): String = when (val code = routeCode.uppercase(Locale.US)) {
        "I80", "I25", "I90" -> "$host/Highway/WebCameras/$code.html"
        else -> "$host/Highway/WebCameras/NonInterstateWebCams.html"
    }

    fun webcamAltRoutePageUrls(host: String, routeCode: String): List<String> {
        val code = routeCode.uppercase(Locale.US)
        return when (code) {
            "I80", "I25", "I90" -> listOf(
                "$host/Highway/WebCameras/${code}WebCams.html",
                "$host/Highway/webcams/$code.html",
                "$host/Highway/WebCameras/CamerasByShield.html",
                "$host/Highway/WebCameras/"
            )
            else -> listOf(
                "$host/Highway/WebCameras/NonInterstate.html",
                "$host/Highway/WebCameras/CamerasByShield.html",
                "$host/Highway/WebCameras/"
            )
        }
    }

    fun webcamShieldsPageUrl(host: String): String =
        "$host/Highway/WebCameras/CamerasByShield.html"

    fun webcamLegacyRoutePageUrl(host: String, routeCode: String): String =
        "$host/Highway/webcams/$routeCode.html"

    fun isWyomingSiteUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
        if (scheme != "https" && scheme != "http") return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        return host == "wyoroad.info" || host.endsWith(".wyoroad.info")
    }

    fun normalizeWyoroadUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return trimmed
        val withScheme = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
        if (withScheme.startsWith("http://", ignoreCase = true)) {
            val hostPart = withScheme.substringAfter("://").substringBefore("/").substringBefore(":").lowercase(Locale.US)
            if (hostPart == "wyoroad.info" || hostPart.endsWith(".wyoroad.info")) {
                return "https://" + withScheme.substring(7)
            }
        }
        return withScheme
    }

    fun resolveUrl(raw: String, baseUrl: String, fallbackHost: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isBlank() ||
            trimmed.startsWith("javascript:", ignoreCase = true) ||
            trimmed.startsWith("mailto:", ignoreCase = true) ||
            trimmed.startsWith("data:", ignoreCase = true) ||
            trimmed.startsWith("#")
        ) {
            return null
        }
        val resolved = when {
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            else -> {
                val cleanBase = if (baseUrl.startsWith("http", ignoreCase = true)) baseUrl else fallbackHost
                runCatching { URI(cleanBase).resolve(trimmed).toString() }
                    .getOrElse {
                        if (trimmed.startsWith("/")) {
                            "${fallbackHost.trimEnd('/')}$trimmed"
                        } else {
                            "${fallbackHost.trimEnd('/')}/$trimmed"
                        }
                    }
            }
        }
        return normalizeWyoroadUrl(resolved)
    }

    const val ARCGIS_ONLINE_ORG_SERVICES_URL =
        "https://services3.arcgis.com/HVjI8GKrRtjcQ4Ry/arcgis/rest/services"

    val ARCGIS_REST_ROOT_URLS = listOf(
        "https://map.wyoroad.info/arcgis/rest/services",
        "https://gisservices.wyoroad.info/arcgis/rest/services"
    )

    val ARCGIS_MAPSERVER_URLS = listOf(
        "https://map.wyoroad.info/arcgis/rest/services/WTIMAP/Operational_v3/MapServer",
        "https://gisservices.wyoroad.info/arcgis/rest/services/WTIMAP/Operational_v3/MapServer"
    )

    val WYOROAD_HOSTS = listOf(
        "https://www.wyoroad.info",
        "https://wyoroad.info"
    )
}

internal suspend fun OkHttpClient.executeGetCancellable(
    url: String,
    acceptHeader: String,
    extraHeaders: Map<String, String> = emptyMap(),
    errorMessageBuilder: (Int) -> String
): String = suspendCancellableCoroutine { cont ->
    val reqBuilder = Request.Builder()
        .url(url)
        .header("User-Agent", WydotConstants.USER_AGENT)
        .header("Accept", acceptHeader)
        .header("Accept-Language", "en-US,en;q=0.9")
    extraHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }
    val call = newCall(reqBuilder.get().build())
    cont.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) {
                cont.resumeWithException(e)
            }
        }

        override fun onResponse(call: Call, response: Response) {
            response.use { resp ->
                if (!resp.isSuccessful) {
                    if (cont.isActive) {
                        cont.resumeWithException(
                            WydotFetchException(
                                userMessagePl = errorMessageBuilder(resp.code),
                                technicalDetail = "URL: $url"
                            )
                        )
                    }
                    return
                }
                val body = runCatching { resp.body?.string().orEmpty() }.getOrElse { ex ->
                    if (cont.isActive) cont.resumeWithException(ex)
                    return
                }
                if (cont.isActive) {
                    cont.resume(body)
                }
            }
        }
    })
}

object WydotConditionParser {

    private val timeFormatLocal = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val timeFormatWy = SimpleDateFormat("HH:mm", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("America/Denver")
    }

    fun formatLocalTime(epochMillis: Long): String = synchronized(timeFormatLocal) {
        timeFormatLocal.format(Date(epochMillis))
    }

    fun formatWyomingTime(epochMillis: Long): String = synchronized(timeFormatWy) {
        timeFormatWy.format(Date(epochMillis)) + " MT"
    }

    fun parseSurfaceCondition(rawText: String): SurfaceCondition {
        val cleaned = rawText.lowercase(Locale.US)
            .replace("no roadway closures", " ")
            .replace("no highway closures", " ")
            .replace("no road closures", " ")
            .replace("no active closures", " ")
            .replace("no closures", " ")
            .replace("road closed: no", " ")
            .replace("road closure: no", " ")
            .replace("highway closed: no", " ")
            .replace("closures: none", " ")
            .replace("closure: none", " ")
            .replace("closures: no", " ")
            .replace("closure: no", " ")
            .replace("closed: none", " ")
            .replace("closed: no", " ")
            .replace("not closed", " ")
            .replace("no restrictions", " ")
            .replace("open to all", " ")

        val isPartialHighProfileClosure = cleaned.contains("closed to light") ||
            cleaned.contains("closed to high profile") ||
            cleaned.contains("closed to high-profile") ||
            cleaned.contains("closed to empty") ||
            cleaned.contains("high-profile vehicle closure") ||
            cleaned.contains("high profile vehicle closure")

        val isSubElementClosureOnly = !cleaned.contains("all lanes closed") &&
            !cleaned.contains("road closed") &&
            !cleaned.contains("highway closed") &&
            !cleaned.contains("interstate closed") &&
            !cleaned.contains("closed to all") &&
            (cleaned.contains("ramp closed") ||
                cleaned.contains("on-ramp") ||
                cleaned.contains("on ramp") ||
                cleaned.contains("off-ramp") ||
                cleaned.contains("off ramp") ||
                cleaned.contains("exit ramp") ||
                cleaned.contains("overpass") ||
                cleaned.contains("rest area") ||
                cleaned.contains("parking") ||
                cleaned.contains("lane closed") ||
                cleaned.contains("shoulder closed") ||
                cleaned.contains("port of entry") ||
                cleaned.contains("turnout"))

        val isFullClosure = cleaned.contains("road closed") ||
            cleaned.contains("road closure") ||
            cleaned.contains("highway closed") ||
            cleaned.contains("interstate closed") ||
            cleaned.contains("closed to all") ||
            cleaned.contains("all lanes closed") ||
            cleaned.contains("impassable") ||
            (Regex("""\bclosed\b""").containsMatchIn(cleaned) &&
                !isPartialHighProfileClosure &&
                !isSubElementClosureOnly)

        return when {
            isFullClosure -> SurfaceCondition.CLOSED
            cleaned.contains("black ice") || cleaned.contains("freezing rain") ||
                cleaned.contains("freezing fog") ||
                cleaned.contains("ice") || cleaned.contains("icy") ||
                cleaned.contains("glazed") || cleaned.contains("frost") ->
                SurfaceCondition.ICE
            cleaned.contains("snow") || cleaned.contains("slush") || cleaned.contains("drifting") ||
                cleaned.contains("packed") || cleaned.contains("slick") || cleaned.contains("flurries") ->
                SurfaceCondition.SNOW
            cleaned.contains("wet") || cleaned.contains("rain") || cleaned.contains("damp") ->
                SurfaceCondition.WET
            cleaned.contains("dry") || cleaned.contains("clear") || cleaned.contains("normal") ||
                cleaned.contains("no roadway conditions") || cleaned.contains("open") ->
                SurfaceCondition.DRY
            else -> SurfaceCondition.UNKNOWN
        }
    }

    fun parseWarnings(rawText: String): List<RoadWarningType> {
        val lower = rawText.lowercase(Locale.US)
        val warnings = mutableListOf<RoadWarningType>()

        if (lower.contains("light, high profile") || lower.contains("high profile") ||
            lower.contains("high-profile") || lower.contains("blow over") ||
            lower.contains("extreme blow") || extractWeightClosureLbs(rawText) != null
        ) {
            warnings += RoadWarningType.LIGHT_HIGH_PROFILE_BAN
        }
        if (lower.contains("wind") || lower.contains("gust")) {
            warnings += RoadWarningType.HIGH_WIND
        }
        if (lower.contains("chain") || lower.contains("snow tires")) {
            warnings += RoadWarningType.CHAINS_REQUIRED
        }
        if (lower.contains("blowing snow") || lower.contains("ground blizzard") ||
            lower.contains("drifting snow")
        ) {
            warnings += RoadWarningType.BLOWING_SNOW
        }
        if (lower.contains("black ice") || lower.contains("frost")) {
            warnings += RoadWarningType.BLACK_ICE
        }
        if (lower.contains("visibility") || lower.contains("fog") || lower.contains("whiteout")) {
            warnings += RoadWarningType.LIMITED_VISIBILITY
        }
        if (lower.contains("construction") || lower.contains("road work") || lower.contains("maintenance") ||
            lower.contains("bridge damage") || lower.contains("width restriction")
        ) {
            warnings += RoadWarningType.CONSTRUCTION
        }

        return warnings.distinct()
    }

    fun translateConditionToPolish(rawText: String, fallbackCondition: SurfaceCondition): String {
        val lower = rawText.lowercase(Locale.US)
        val parts = mutableListOf<String>()

        when {
            fallbackCondition == SurfaceCondition.CLOSED ->
                parts += "Droga zamknięta"
            lower.contains("black ice") -> parts += "Czarny lód"
            lower.contains("freezing fog") -> parts += "Marznąca mgła"
            lower.contains("frost") -> parts += "Szron / oblodzenie"
            lower.contains("slush") -> parts += "Błoto pośniegowe"
            lower.contains("slick with snow") || lower.contains("snowpacked") ||
                lower.contains("snow packed") || lower.contains("snowfall") ->
                parts += "Ślisko, opady / ubity śnieg"
            lower.contains("slick in spots") -> parts += "Miejscami ślisko"
            lower.contains("slick") -> parts += "Śliska nawierzchnia"
            lower.contains("wet") -> parts += "Mokra nawierzchnia"
            lower.contains("dry") || lower.contains("no roadway conditions") -> parts += "Nawierzchnia sucha"
            else -> parts += fallbackCondition.labelPl
        }

        val weightLbs = extractWeightClosureLbs(rawText)
        if (weightLbs != null) {
            parts += "zamknięte poniżej ${formatWeightLbs(weightLbs)} GVW"
        } else if (lower.contains("closed to light") || lower.contains("closed to high profile") ||
            lower.contains("closed to high-profile")
        ) {
            parts += "zakaz dla lekkich/wysokoprofilowych pojazdów"
        }
        if (lower.contains("overpass") && lower.contains("closed")) {
            parts += "zamknięty wiadukt/zjazd"
        } else if (lower.contains("ramp") && lower.contains("closed")) {
            parts += "zamknięty zjazd"
        } else if (lower.contains("lane") && lower.contains("closed")) {
            parts += "zamknięty pas ruchu"
        }
        if (lower.contains("width restriction")) {
            parts += "ograniczenie szerokości"
        }
        if (lower.contains("strong wind") || lower.contains("high wind") || lower.contains("gust")) {
            parts += "silny wiatr"
        }
        if (lower.contains("blowing snow") || lower.contains("drifting")) {
            parts += "zawieje śnieżne"
        }
        if (lower.contains("chain law") || lower.contains("chains required")) {
            parts += "obowiązkowe łańcuchy"
        }
        if (lower.contains("reduced visibility") || lower.contains("fog")) {
            parts += "ograniczona widoczność"
        }

        return parts.distinct().joinToString(" • ").replaceFirstChar { it.uppercase() }
    }

    private val mphRegex = Regex("""\b(\d{2})\s*mph\b""", RegexOption.IGNORE_CASE)
    private val vslRegex = Regex(
        """(?:vsl|variable\s*speed\s*limit|speed\s*limit|reduced\s*speed)[^\d]{0,16}(\d{2})\b""",
        RegexOption.IGNORE_CASE
    )
    private val mpRangeRegex = Regex(
        """(?:m\.?p\.?|mm|mile\s*posts?|mile\s*markers?)[:\s-]*(\d{1,3}(?:\.\d+)?)\b[^\n]{0,45}?\s*(?:-|to|–|and|thru|through)\s*(?:(?:m\.?p\.?|mm|mile\s*posts?|mile\s*markers?)[:\s-]*)?(\d{1,3}(?:\.\d+)?)\b""",
        RegexOption.IGNORE_CASE
    )
    private val singleMpRegex = Regex(
        """(?:m\.?p\.?|mm|mile\s*posts?|mile\s*markers?)[:\s#-]*(\d{1,3}(?:\.\d+)?)\b""",
        RegexOption.IGNORE_CASE
    )
    private val mileWordRegex = Regex(
        """\bmile\s+(\d{1,3}(?:\.\d+)?)\b(?!\s*(?:of\b|east|west|north|south|wide|long))""",
        RegexOption.IGNORE_CASE
    )
    private val singleExitRegex = Regex("""\bexit[:\s#-]*(\d{1,3})\b""", RegexOption.IGNORE_CASE)

    private val betweenRangeRegex = Regex(
        """\bbetween\s+([^\n|•;]{3,65}?)\s+and\s+([^\n|•;]{3,65}?)(?:\s*(?:\||•|;|—|--|:|\.\s)|$)""",
        RegexOption.IGNORE_CASE
    )
    private val dashToRangeRegex = Regex(
        """^\s*([^\n|•;]{3,55}?)\s+(?:-|–|—|to)\s+([^\n|•;]{3,55})""",
        RegexOption.IGNORE_CASE
    )

    fun extractVslSpeedMph(text: String): Int? {
        val vslMatch = vslRegex.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (vslMatch != null && vslMatch in 25..80 && vslMatch % 5 == 0) return vslMatch

        for (match in mphRegex.findAll(text)) {
            val speed = match.groupValues.getOrNull(1)?.toIntOrNull() ?: continue
            if (speed !in 25..80 || speed % 5 != 0) continue
            val ctxStart = (match.range.first - 25).coerceAtLeast(0)
            val ctxEnd = (match.range.last + 25).coerceAtMost(text.length)
            val context = text.substring(ctxStart, ctxEnd).lowercase(Locale.US)
            val isWindContext = context.contains("wind") || context.contains("gust") ||
                context.contains("blow") || context.contains("breeze")
            if (!isWindContext) return speed
        }

        return null
    }

    fun extractMileMarkerRange(text: String): Pair<Double, Double>? {
        val betweenMatch = betweenRangeRegex.find(text)
        if (betweenMatch != null) {
            val p1 = extractBoundaryMilepost(betweenMatch.groupValues[1])
            val p2 = extractBoundaryMilepost(betweenMatch.groupValues[2])
            if (p1 != null && p2 != null) return minOf(p1, p2) to maxOf(p1, p2)
        }
        val range = mpRangeRegex.find(text)
        if (range != null) {
            val a = range.groupValues[1].toDoubleOrNull()
            val b = range.groupValues[2].toDoubleOrNull()
            if (a != null && b != null) return minOf(a, b) to maxOf(a, b)
        }
        val leadChunk = text.substringBefore("|").substringBefore("•")
        val dashMatch = dashToRangeRegex.find(leadChunk)
        if (dashMatch != null) {
            val p1 = extractBoundaryMilepost(dashMatch.groupValues[1])
            val p2 = extractBoundaryMilepost(dashMatch.groupValues[2])
            if (p1 != null && p2 != null) return minOf(p1, p2) to maxOf(p1, p2)
        }
        val single = singleMpRegex.find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
        if (single != null) return single to single
        return null
    }

    fun mileRangesOverlap(
        mStart: Double,
        mEnd: Double,
        refStart: Double,
        refEnd: Double
    ): Boolean {
        if (mEnd > mStart) {
            val overlap = minOf(mEnd, refEnd) - maxOf(mStart, refStart)
            val refLen = (refEnd - refStart).coerceAtLeast(0.5)
            val minRequired = if (refLen <= 2.5) 0.2 else 0.5
            return overlap >= minRequired
        }
        return mStart in (refStart - 0.25)..(refEnd + 0.25)
    }

    fun extractSingleMilepost(text: String): Double? {
        singleMpRegex.find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { return it }
        singleExitRegex.find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { return it }
        mileWordRegex.find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { return it }
        return null
    }

    private val i80BoundaryLandmarks: List<Pair<String, Double>> = listOf(
        "utah" to 0.0,
        "evanston" to 6.0,
        "bigelow" to 30.0,
        "fort bridger" to 34.0,
        "ft bridger" to 34.0,
        "lyman" to 39.0,
        "sweetwater county line" to 57.0,
        "county line" to 57.0,
        "granger" to 66.0,
        "little america" to 68.0,
        "la barge" to 83.0,
        "labarge" to 83.0,
        "green river" to 91.0,
        "rock springs" to 104.0,
        "baxter" to 111.0,
        "airport" to 111.0,
        "point of rocks" to 130.0,
        "bitter creek" to 142.0,
        "tipton" to 158.0,
        "wamsutter" to 173.0,
        "creston" to 187.0,
        "rawlins" to 214.0,
        "sinclair" to 221.0,
        "walcott" to 235.0,
        "elk mountain" to 255.0,
        "elk mtn" to 255.0,
        "wy 72" to 255.0,
        "wy-72" to 255.0,
        "wagonhound" to 267.0,
        "arlington" to 272.0,
        "cooper cove" to 279.0,
        "quealy" to 290.0,
        "laramie" to 313.0,
        "happy jack" to 323.0,
        "summit" to 323.0,
        "vedauwoo" to 329.0,
        "buford" to 335.0,
        "otto" to 348.0,
        "cheyenne" to 362.0,
        "college" to 364.0,
        "archer" to 370.0,
        "hillsdale" to 377.0,
        "burns" to 386.0,
        "pine bluffs" to 401.0,
        "nebraska" to 402.0
    )

    private fun extractBoundaryMilepost(part: String): Double? {
        var bestIndex = Int.MAX_VALUE
        var bestMp: Double? = null

        singleMpRegex.find(part)?.let { m ->
            val v = m.groupValues.getOrNull(1)?.toDoubleOrNull()
            if (v != null && m.range.first < bestIndex) {
                bestIndex = m.range.first
                bestMp = v
            }
        }
        singleExitRegex.find(part)?.let { m ->
            val v = m.groupValues.getOrNull(1)?.toDoubleOrNull()
            if (v != null && m.range.first < bestIndex) {
                bestIndex = m.range.first
                bestMp = v
            }
        }
        val lower = part.lowercase(Locale.US)
        for ((kw, mp) in i80BoundaryLandmarks) {
            val idx = lower.indexOf(kw)
            if (idx in 0 until bestIndex) {
                bestIndex = idx
                bestMp = mp
            }
        }
        return bestMp
    }

    fun fahrenheitToCelsius(tempF: Int): Int = kotlin.math.round((tempF - 32) * 5.0 / 9.0).toInt()

    fun formatTempPl(tempF: Int): String = "$tempF°F (${fahrenheitToCelsius(tempF)}°C)"

    private val weightExplicitRegex = Regex(
        """(?:under|less\s*than|below|<)\s*(\d{1,3}(?:,\d{3})+|\d{4,6})\s*(?:lbs?|pounds?|gvw)?\b""",
        RegexOption.IGNORE_CASE
    )
    private val weightGvwUnitRegex = Regex(
        """\b(\d{1,3}(?:,\d{3})+|\d{4,6})\s*(?:lbs?\.?\s*(?:gvw)?|pounds?\s*(?:gvw)?|gvw)\b""",
        RegexOption.IGNORE_CASE
    )
    private val weightKRegex = Regex(
        """(?:under|less\s*than|below|<)?\s*(\d{2})\s*k\s*(?:lbs?|gvw)\b""",
        RegexOption.IGNORE_CASE
    )

    fun extractWeightClosureLbs(text: String): Int? {
        val lower = text.lowercase(Locale.US)
        val hasClosureOrWeightContext = lower.contains("gvw") ||
            lower.contains("closed to") ||
            lower.contains("high profile") ||
            lower.contains("high-profile") ||
            lower.contains("blow over") ||
            lower.contains("blowover") ||
            lower.contains("light") ||
            lower.contains("weight")
        if (!hasClosureOrWeightContext) return null

        val explicitMatches = weightExplicitRegex.findAll(text)
            .mapNotNull { it.groupValues[1].replace(",", "").toIntOrNull() }
            .filter { it in 5_000..120_000 }
            .toList()
        if (explicitMatches.isNotEmpty()) return explicitMatches.maxOrNull()

        val unitMatches = weightGvwUnitRegex.findAll(text)
            .mapNotNull { it.groupValues[1].replace(",", "").toIntOrNull() }
            .filter { it in 5_000..120_000 }
            .toList()
        if (unitMatches.isNotEmpty()) return unitMatches.maxOrNull()

        val kMatches = weightKRegex.findAll(text)
            .mapNotNull { it.groupValues[1].toIntOrNull()?.times(1_000) }
            .filter { it in 5_000..120_000 }
            .toList()
        if (kMatches.isNotEmpty()) return kMatches.maxOrNull()

        return null
    }

    fun formatWeightLbs(lbs: Int): String {
        val digits = lbs.toString()
        val grouped = buildString {
            for (i in digits.indices) {
                if (i > 0 && (digits.length - i) % 3 == 0) append(' ')
                append(digits[i])
            }
        }
        return "$grouped lbs"
    }

    private val i80Pattern = Regex("""\b(?:i-?80|interstate\s*80|ml\s*80[ebw]?)\b""", RegexOption.IGNORE_CASE)
    private val i25Pattern = Regex("""\b(?:i-?25|interstate\s*25|ml\s*25[ns]?)\b""", RegexOption.IGNORE_CASE)
    private val i90Pattern = Regex("""\b(?:i-?90|interstate\s*90|ml\s*90[ew]?)\b""", RegexOption.IGNORE_CASE)
    private val otherPattern = Regex("""\b(?:us-?30|us-?287|wy-?28|wyo\s*28)\b""", RegexOption.IGNORE_CASE)
    private val anyHighwayPattern = Regex(
        """\b(?:i-?\d{1,3}|interstate\s*\d{1,3}|us-?\d{1,3}|wy-?\d{1,3}|wyo\s*\d{1,3})\b""",
        RegexOption.IGNORE_CASE
    )

    fun mentionsRoute(text: String, route: RoadRoute): Boolean = when (route) {
        RoadRoute.I80 -> i80Pattern.containsMatchIn(text)
        RoadRoute.I25 -> i25Pattern.containsMatchIn(text)
        RoadRoute.I90 -> i90Pattern.containsMatchIn(text)
        RoadRoute.OTHER -> otherPattern.containsMatchIn(text)
    }

    fun mentionsConflictingRoute(text: String, targetRoute: RoadRoute): Boolean {
        if (mentionsRoute(text, targetRoute)) return false
        return anyHighwayPattern.containsMatchIn(text)
    }

    fun mentionsConflictingPrimaryRoute(text: String, targetRoute: RoadRoute): Boolean {
        if (mentionsRoute(text, targetRoute)) return false
        val strippedJunctions = text
            .replace(
                Regex(
                    """\b(?:jct|junction|interchange|int\.?)\s*(?:of\s+|with\s+|to\s+|at\s+)?(?:i-?\d{1,3}|interstate\s*\d{1,3}|us-?\d{1,3}|wy-?\d{1,3}|wyo\s*\d{1,3})\b""",
                    RegexOption.IGNORE_CASE
                ),
                " "
            )
            .replace(
                Regex(
                    """\bexit\s*\d{1,3}\s*(?:,|at|to|-|/)?\s*(?:jct|junction|interchange)?\s*(?:i-?\d{1,3}|interstate\s*\d{1,3})\b""",
                    RegexOption.IGNORE_CASE
                ),
                " "
            )
            .replace(
                Regex(
                    """\b(?:i-?\d{1,3}|interstate\s*\d{1,3})\s*(?:interchange|jct|junction)\b""",
                    RegexOption.IGNORE_CASE
                ),
                " "
            )
        val interstatePattern = Regex("""\b(?:i-?\d{1,3}|interstate\s*\d{1,3})\b""", RegexOption.IGNORE_CASE)
        return when (targetRoute) {
            RoadRoute.I80, RoadRoute.I25, RoadRoute.I90 -> interstatePattern.containsMatchIn(strippedJunctions)
            RoadRoute.OTHER -> anyHighwayPattern.containsMatchIn(strippedJunctions)
        }
    }
}
