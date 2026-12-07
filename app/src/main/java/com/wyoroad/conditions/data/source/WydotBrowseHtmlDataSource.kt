package com.wyoroad.conditions.data.source

import android.util.Log
import com.wyoroad.conditions.data.model.RoadRoute
import com.wyoroad.conditions.data.model.RoadSegment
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
import okhttp3.OkHttpClient
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder
import java.util.Collections
import java.util.Locale
import kotlin.math.abs

data class ParsedHtmlRow(
    val routeLabel: String,
    val segmentText: String,
    val conditionText: String,
    val mileStart: Double?,
    val mileEnd: Double?,
    val isMultiRoutePage: Boolean
)

data class WrrHtmlParseResult(
    val rows: List<ParsedHtmlRow>,
    val verifiedWydot: Boolean,
    val explicitClear: Boolean,
    val discoveredRouteResultUrls: List<String>
)

/**
 * Czysty parser stron tekstowych WYDOT 511 (`WRR.RoutesResults?SelectedRoute=...`,
 * `WRR.RouteSelector`, `WRR.Routes`). Wydzielony jako obiekt bez zależności od Android Context,
 * żeby można go było w pełni testować w testach jednostkowych JVM.
 */
object WydotWrrHtmlParser {

    fun parseDocument(
        html: String,
        baseUrl: String,
        host: String,
        route: RoadRoute,
        routeLabelOverride: String,
        isMultiRoutePage: Boolean
    ): WrrHtmlParseResult {
        val doc = Jsoup.parse(html, baseUrl)
        val pageTextLower = doc.text().lowercase(Locale.US)

        val verified = isGenuineWydotPage(pageTextLower)
        val explicitClear = verified &&
            !looksLikeErrorOr404Page(pageTextLower) &&
            indicatesClearNoAdvisories(pageTextLower)

        val discoveredUrls = extractSelectorResultUrls(doc, host, route)

        val workingDoc = doc.clone()
        // Uwaga: NIE usuwamy <form> ani <header>, bo Oracle PL/SQL WRR.RoutesResults często
        // otacza formularzem <form> całą zawartość lub pasek z wynikami trasy.
        workingDoc.select(
            "select, option, script, style, noscript, nav, footer, " +
                "[class*=legend], [id*=legend], [class*=menu], [id*=menu], " +
                "[class*=nav], [class*=footer]"
        ).remove()

        val rows = mutableListOf<ParsedHtmlRow>()

        // 1. Tabele z wynikami (obsługa nagłówków sekcji „Between A and B” w poprzednich wierszach lub nad tabelą)
        for (table in workingDoc.select("table")) {
            if (table.children().select("table").isNotEmpty()) continue

            val externalHeader = findPrecedingSectionHeader(table)
            var activeSectionText: String? = externalHeader?.first
            var activeSectionRange: Pair<Double, Double>? = externalHeader?.second

            for (tr in table.select("tr")) {
                if (tr.children().select("table").isNotEmpty()) continue

                val rawCellElements = tr.select("> th, > td").ifEmpty { tr.select("th, td") }
                val cellTexts = rawCellElements.map(::extractElementTextWithImgAlt).filter { it.isNotBlank() }
                if (cellTexts.isEmpty()) continue

                val hasTd = rawCellElements.any { it.tagName().equals("td", ignoreCase = true) }
                val joinedPipe = cellTexts.joinToString(" | ")
                val joinedLower = joinedPipe.lowercase(Locale.US)
                if (!hasTd && looksLikeTableHeaderRow(joinedLower)) continue
                if (looksLikeTableHeaderRow(joinedLower) && cellTexts.all { it.length < 30 }) continue

                val rowRange = WydotConditionParser.extractMileMarkerRange(joinedPipe)
                val looksSectionHeader = rowRange != null &&
                    (joinedLower.contains("between ") ||
                        !hasTd ||
                        rawCellElements.size == 1 ||
                        !looksLikeRoadConditionText(joinedPipe))

                if (rowRange != null && (looksSectionHeader || joinedLower.contains("between "))) {
                    activeSectionText = joinedPipe
                    activeSectionRange = rowRange
                }

                if (cellTexts.size >= 2) {
                    if (looksLikeRoadConditionText(joinedPipe)) {
                        val effectiveRange = rowRange ?: activeSectionRange
                        val sectionHeader = activeSectionText
                        val effectiveSegment = if (rowRange == null && !sectionHeader.isNullOrBlank()) {
                            sectionHeader
                        } else {
                            cellTexts.first()
                        }
                        val effectiveCondition = if (rowRange == null && !sectionHeader.isNullOrBlank()) {
                            "$sectionHeader • ${cellTexts.joinToString(" • ")}"
                        } else {
                            cellTexts.joinToString(" • ")
                        }
                        rows += ParsedHtmlRow(
                            routeLabel = routeLabelOverride,
                            segmentText = effectiveSegment,
                            conditionText = effectiveCondition,
                            mileStart = effectiveRange?.first,
                            mileEnd = effectiveRange?.second,
                            isMultiRoutePage = isMultiRoutePage
                        )
                    }
                } else {
                    val singleEl = rawCellElements.firstOrNull() ?: continue
                    val lines = splitElementLinesWithImgAlt(singleEl)
                    val fullCellText = lines.joinToString(" • ")
                    val linesWithRangeCount = lines.count { WydotConditionParser.extractMileMarkerRange(it) != null }
                    if (linesWithRangeCount <= 1 && fullCellText.length in 10..1400) {
                        if (looksLikeRoadConditionText(fullCellText)) {
                            val cellRange = WydotConditionParser.extractMileMarkerRange(fullCellText)
                            val effectiveRange = cellRange ?: activeSectionRange
                            val sectionHeader = activeSectionText
                            val effectiveSegment = if (cellRange == null && !sectionHeader.isNullOrBlank()) {
                                sectionHeader
                            } else {
                                lines.firstOrNull().orEmpty().ifBlank { fullCellText }
                            }
                            val effectiveCondition = if (cellRange == null && !sectionHeader.isNullOrBlank()) {
                                "$sectionHeader • $fullCellText"
                            } else {
                                fullCellText
                            }
                            rows += ParsedHtmlRow(
                                routeLabel = routeLabelOverride,
                                segmentText = effectiveSegment,
                                conditionText = effectiveCondition,
                                mileStart = effectiveRange?.first,
                                mileEnd = effectiveRange?.second,
                                isMultiRoutePage = isMultiRoutePage
                            )
                        }
                    } else {
                        for (line in lines) {
                            if (line.length !in 10..600) continue
                            val lineRange = WydotConditionParser.extractMileMarkerRange(line)
                            if (lineRange != null && line.lowercase(Locale.US).contains("between ")) {
                                activeSectionText = line
                                activeSectionRange = lineRange
                            }
                            if (!looksLikeRoadConditionText(line)) continue
                            val effectiveRange = lineRange ?: activeSectionRange
                            val sectionHeader = activeSectionText
                            val effectiveSegment = if (lineRange == null && !sectionHeader.isNullOrBlank()) {
                                sectionHeader
                            } else {
                                line
                            }
                            val effectiveCondition = if (lineRange == null && !sectionHeader.isNullOrBlank()) {
                                "$sectionHeader • $line"
                            } else {
                                line
                            }
                            rows += ParsedHtmlRow(
                                routeLabel = routeLabelOverride,
                                segmentText = effectiveSegment,
                                conditionText = effectiveCondition,
                                mileStart = effectiveRange?.first,
                                mileEnd = effectiveRange?.second,
                                isMultiRoutePage = isMultiRoutePage
                            )
                        }
                    }
                }
            }
        }

        // 2. Bloki tekstowe poza tabelami (nagłówki sekcji + <p>, <pre>, <div>, <li>, <dd>, <dt>)
        var blockSectionText: String? = null
        var blockSectionRange: Pair<Double, Double>? = null
        for (el in workingDoc.select("h1, h2, h3, h4, h5, p, li, div, pre, dd, dt, blockquote")) {
            if (el.closest("table") != null) continue
            if (el.children().select("h1, h2, h3, h4, h5, p, div, table, ul, ol").isNotEmpty()) continue

            val tagLower = el.tagName().lowercase(Locale.US)
            val lines = splitElementLinesWithImgAlt(el)
            val fullBlockText = lines.joinToString(" • ")

            val headerRange = WydotConditionParser.extractMileMarkerRange(fullBlockText)
            if (headerRange != null && (tagLower.startsWith("h") || fullBlockText.lowercase(Locale.US).contains("between ")) &&
                fullBlockText.length <= 160
            ) {
                blockSectionText = fullBlockText
                blockSectionRange = headerRange
            }
            if (tagLower.startsWith("h") && !looksLikeRoadConditionText(fullBlockText)) continue

            val linesWithRangeCount = lines.count { WydotConditionParser.extractMileMarkerRange(it) != null }
            val candidates = if (linesWithRangeCount <= 1 && fullBlockText.length in 10..1200) {
                listOf(fullBlockText)
            } else {
                lines
            }

            for (line in candidates) {
                if (line.length !in 10..700) continue
                val lineRange = WydotConditionParser.extractMileMarkerRange(line)
                if (lineRange != null && line.lowercase(Locale.US).contains("between ")) {
                    blockSectionText = line
                    blockSectionRange = lineRange
                }
                if (!looksLikeRoadConditionText(line)) continue

                val effectiveRange = lineRange ?: blockSectionRange
                val blockHeader = blockSectionText
                val effectiveSegment = if (lineRange == null && !blockHeader.isNullOrBlank()) {
                    blockHeader
                } else {
                    line
                }
                val effectiveCondition = if (lineRange == null && !blockHeader.isNullOrBlank()) {
                    "$blockHeader • $line"
                } else {
                    line
                }

                val mentionsAnyRoute = RoadRoute.entries.any { WydotConditionParser.mentionsRoute(effectiveCondition, it) }
                val matchesCatalogKeyword = WyomingCorridorCatalog.segmentsForRoute(route).any { ref ->
                    val lower = effectiveCondition.lowercase(Locale.US)
                    ref.keywords.any { kw -> Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(lower) }
                }
                if (effectiveRange == null && !mentionsAnyRoute && (isMultiRoutePage || !matchesCatalogKeyword)) {
                    continue
                }
                rows += ParsedHtmlRow(
                    routeLabel = routeLabelOverride,
                    segmentText = effectiveSegment,
                    conditionText = effectiveCondition,
                    mileStart = effectiveRange?.first,
                    mileEnd = effectiveRange?.second,
                    isMultiRoutePage = isMultiRoutePage
                )
            }
        }

        return WrrHtmlParseResult(
            rows = rows.distinctBy { "${it.segmentText}|${it.conditionText}" },
            verifiedWydot = verified,
            explicitClear = explicitClear,
            discoveredRouteResultUrls = discoveredUrls
        )
    }

    private fun findPrecedingSectionHeader(el: Element): Pair<String, Pair<Double, Double>>? {
        var cur: Element? = el
        var depth = 0
        while (cur != null && depth < 3) {
            var prev = cur.previousElementSibling()
            var hops = 0
            while (prev != null && hops < 4) {
                val text = prev.text().trim()
                if (text.length in 6..180) {
                    val range = WydotConditionParser.extractMileMarkerRange(text)
                    if (range != null) {
                        return text to range
                    }
                }
                prev = prev.previousElementSibling()
                hops++
            }
            cur = cur.parent()
            depth++
        }
        return null
    }

    private fun extractSelectorResultUrls(
        doc: Document,
        host: String,
        route: RoadRoute
    ): List<String> {
        val selectEl = doc.selectFirst("select[name*=SelectedRoute i], select[name*=Route i]")
            ?: return emptyList()
        val formAction = selectEl.closest("form")?.attr("action")?.trim().orEmpty()
        val targetPath = when {
            formAction.startsWith("http") -> formAction
            formAction.startsWith("/") -> "$host$formAction"
            formAction.isNotBlank() -> "$host/pls/Browse/$formAction"
            else -> "$host/pls/Browse/WRR.RoutesResults"
        }
        val paramName = selectEl.attr("name").ifBlank { "SelectedRoute" }
        val normalizedTargets = route.wydotRouteCodes.map {
            it.lowercase(Locale.US).replace("-", "").replace(" ", "")
        }

        return selectEl.select("option").mapNotNull { opt ->
            val rawVal = opt.attr("value").trim()
            if (rawVal.isBlank()) return@mapNotNull null
            val normVal = rawVal.lowercase(Locale.US).replace("-", "").replace(" ", "")
            val normText = opt.text().lowercase(Locale.US).replace("-", "").replace(" ", "")
            val matches = normalizedTargets.any { code ->
                normVal == code || normVal.startsWith(code) || normText.startsWith(code)
            }
            if (!matches) return@mapNotNull null
            val encoded = URLEncoder.encode(rawVal, "UTF-8")
            val sep = if (targetPath.contains("?")) "&" else "?"
            "$targetPath$sep$paramName=$encoded"
        }.distinct()
    }

    private fun extractElementTextWithImgAlt(el: Element): String {
        val text = el.text().trim()
        val imgAlts = extractMeaningfulImgAlts(el)
        if (imgAlts.isEmpty()) return text
        val missingAlts = imgAlts.filter { alt -> !text.contains(alt, ignoreCase = true) }
        return if (missingAlts.isEmpty()) {
            text
        } else if (text.isBlank()) {
            missingAlts.joinToString(" ")
        } else {
            "$text ${missingAlts.joinToString(" ")}"
        }
    }

    private fun splitElementLinesWithImgAlt(el: Element): List<String> {
        val clone = el.clone()
        for (img in clone.select("img")) {
            val alt = img.attr("alt").ifBlank { img.attr("title") }.trim()
                .takeIf { it.isNotBlank() && !isIgnoredImgAlt(it) }
                ?: inferConditionFromImgSrc(img.attr("src"))
            if (!alt.isNullOrBlank()) {
                img.after(" $alt ")
            }
        }
        clone.select("br").after("\n")
        val raw = clone.wholeText()
        return raw.lineSequence()
            .map { it.replace(Regex("""\s+"""), " ").trim() }
            .filter { it.isNotBlank() }
            .toList()
    }

    private fun extractMeaningfulImgAlts(el: Element): List<String> {
        return el.select("img").mapNotNull { img ->
            val alt = img.attr("alt").ifBlank { img.attr("title") }.trim()
            if (alt.length >= 3 && !isIgnoredImgAlt(alt)) {
                alt
            } else {
                inferConditionFromImgSrc(img.attr("src"))
            }
        }
    }

    private fun inferConditionFromImgSrc(rawSrc: String): String? {
        val file = rawSrc.substringAfterLast('/').substringBefore('?').lowercase(Locale.US)
        if (file.isBlank() || file.contains("logo") || file.contains("spacer") || file.contains("banner")) {
            return null
        }
        return when {
            file.contains("black_ice") || file.contains("blackice") -> "Black Ice"
            file.contains("closed") || file.contains("closure") -> "Road Closed"
            file.contains("slick") -> "Slick"
            file.contains("snow") -> "Snow"
            file.contains("ice") -> "Ice"
            file.contains("slush") -> "Slush"
            file.contains("wet") -> "Wet"
            file.contains("dry") -> "Dry"
            file.contains("wind") -> "High Wind"
            else -> null
        }
    }

    private fun isIgnoredImgAlt(alt: String): Boolean {
        val lower = alt.lowercase(Locale.US)
        return lower == "wydot" || lower.contains("logo") || lower.contains("banner") ||
            lower.contains("spacer") || lower.contains("bullet") || lower == "wyoming" ||
            lower == "511" || lower == "print" || lower == "back" || lower == "icon"
    }

    private fun looksLikeTableHeaderRow(lowerText: String): Boolean {
        return (lowerText.contains("location") || lowerText.contains("section") || lowerText.contains("milepost")) &&
            (lowerText.contains("condition") || lowerText.contains("surface") ||
                lowerText.contains("advisory") || lowerText.contains("restriction") ||
                lowerText.contains("status") || lowerText.contains("impact"))
    }

    fun isGenuineWydotPage(lowerText: String): Boolean {
        return lowerText.contains("wyoming") ||
            lowerText.contains("wydot") ||
            lowerText.contains("wyoroad") ||
            lowerText.contains("road conditions") ||
            lowerText.contains("travel information") ||
            lowerText.contains("variable speed limit") ||
            lowerText.contains("road impact")
    }

    private fun looksLikeErrorOr404Page(lowerText: String): Boolean {
        return lowerText.contains("404 not found") ||
            lowerText.contains("cannot get") ||
            lowerText.contains("page not found") ||
            lowerText.contains("oracle error")
    }

    fun indicatesClearNoAdvisories(lowerText: String): Boolean {
        return lowerText.contains("no current advisories") ||
            lowerText.contains("no active advisories") ||
            lowerText.contains("no road closures or restrictions") ||
            lowerText.contains("none reported") ||
            lowerText.contains("no restrictions reported") ||
            lowerText.contains("no impacts reported") ||
            lowerText.contains("no advisories reported") ||
            lowerText.contains("no conditions reported") ||
            lowerText.contains("no road conditions reported") ||
            lowerText.contains("currently no road closures") ||
            lowerText.contains("no current impacts")
    }

    fun looksLikeRoadConditionText(text: String): Boolean {
        val lower = text.lowercase(Locale.US)
        if (lower.contains("javascript") || lower.contains("copyright") ||
            lower.contains("privacy") || lower.contains("disclaimer") ||
            lower.contains("select a route") || lower.contains("select route") ||
            lower.contains("511 notify") || lower.contains("download the app") ||
            lower.contains("cookies") || lower.contains("dial 511") ||
            lower.contains("condition legend")
        ) {
            return false
        }
        return lower.contains("dry") ||
            lower.contains("wet") ||
            lower.contains("slick") ||
            lower.contains("snow") ||
            lower.contains("slush") ||
            lower.contains("ice") ||
            lower.contains("icy") ||
            lower.contains("frost") ||
            lower.contains("fog") ||
            lower.contains("damp") ||
            lower.contains("drifting") ||
            lower.contains("blowing") ||
            lower.contains("impassable") ||
            lower.contains("closed") ||
            lower.contains("no restrictions") ||
            lower.contains("no advisories") ||
            lower.contains("no impacts") ||
            lower.contains("no closures") ||
            lower.contains("no road closures") ||
            lower.contains("no roadway conditions") ||
            lower.contains("clear") ||
            lower.contains("normal") ||
            lower.contains("road is open") ||
            lower.contains("wind") ||
            lower.contains("gust") ||
            lower.contains("blow over") ||
            lower.contains("vsl") ||
            lower.contains("mph") ||
            lower.contains("speed limit") ||
            lower.contains("variable speed") ||
            lower.contains("high profile") ||
            lower.contains("high-profile") ||
            lower.contains("gvw") ||
            lower.contains("chain") ||
            lower.contains("traction") ||
            lower.contains("advisory") ||
            lower.contains("advisories") ||
            lower.contains("restriction") ||
            lower.contains("visibility") ||
            lower.contains("construction") ||
            lower.contains("road work") ||
            lower.contains("overpass") ||
            lower.contains("black ice") ||
            lower.contains("pavement")
    }
}

/**
 * Źródło HTML WYDOT 511 korzystające w pierwszej kolejności z lekkich raportów tekstowych
 * Oracle PL/SQL (`https://www.wyoroad.info/pls/Browse/WRR.RoutesResults?SelectedRoute=...`)
 * oraz wykrywanych selektorów/ramek i (w ostateczności, dla stron SPA) z ekstraktora WebView.
 */
class WydotBrowseHtmlDataSource(
    private val okHttpClient: OkHttpClient,
    private val livePageExtractor: WydotLivePageExtractor? = null
) : RoadDataSource {

    override val sourceName: String = "WYDOT 511 (wyoroad.info)"

    private data class FetchCandidate(
        val url: String,
        val host: String,
        val isMultiRoute: Boolean,
        val routeLabelOverride: String
    )

    private data class FetchedHtmlPage(
        val url: String,
        val host: String,
        val html: String
    )

    private data class TelemetryBundle(
        val sensors: List<RoadWeatherSensor>,
        val webcams: List<RoadWebcam>
    )

    override suspend fun fetchRoute(route: RoadRoute): Result<RoadFeedPayload> =
        withContext(Dispatchers.IO) {
            try {
                val collectedRows = mutableListOf<ParsedHtmlRow>()
                val fetchedPages = mutableListOf<FetchedHtmlPage>()
                var lastError: Exception? = null
                var sawExplicitClearReport = false
                var loadedSpaWithoutApiData = false

                // 1. Bezpośrednie tekstowe raporty WRR.RoutesResults?SelectedRoute=... (najszybsze, czysty tekst)
                val primaryTextCandidates = buildList {
                    val primaryHost = WydotConstants.WYOROAD_HOSTS.first()
                    if (route == RoadRoute.OTHER) {
                        listOf("US30", "US287", "WY28", "WYO28").forEach { code ->
                            add(
                                FetchCandidate(
                                    url = WydotConstants.routesResultsUrl(primaryHost, code),
                                    host = primaryHost,
                                    isMultiRoute = false,
                                    routeLabelOverride = code
                                )
                            )
                        }
                    } else {
                        for (host in WydotConstants.WYOROAD_HOSTS) {
                            for (code in route.wydotRouteCodes) {
                                add(
                                    FetchCandidate(
                                        url = WydotConstants.routesResultsUrl(host, code),
                                        host = host,
                                        isMultiRoute = false,
                                        routeLabelOverride = route.id
                                    )
                                )
                            }
                        }
                    }
                }.distinctBy { it.url }

                for ((index, candidate) in primaryTextCandidates.withIndex()) {
                    val perCandidateTimeoutMs = if (route == RoadRoute.OTHER) 3_500L else if (index == 0) 7_000L else 4_500L
                    val outcome = withTimeoutOrNull(perCandidateTimeoutMs) {
                        fetchSinglePageWithSubframes(
                            candidate = candidate,
                            route = route,
                            onError = { lastError = it }
                        )
                    }
                    if (outcome == null) {
                        if (lastError == null) {
                            lastError = WydotFetchException("Przekroczono czas oczekiwania na ${candidate.host}.")
                        }
                        continue
                    }
                    if (outcome.explicitClear) sawExplicitClearReport = true
                    collectedRows += outcome.rows
                    fetchedPages += outcome.fetchedPages

                    // Dla jednej autostrady (I-80 / I-25 / I-90) kończymy od razu po udanym pobraniu tekstu
                    if (route != RoadRoute.OTHER && (collectedRows.isNotEmpty() || sawExplicitClearReport)) {
                        break
                    }
                }

                // 2. Fallback: WRR.RouteSelector / WRR.Routes oraz główne portale (jeśli #1 nic nie zwrócił)
                if (collectedRows.isEmpty() && !sawExplicitClearReport) {
                    val fallbackCandidates = buildList {
                        for (host in WydotConstants.WYOROAD_HOSTS) {
                            add(FetchCandidate("$host/pls/Browse/WRR.RouteSelector", host, isMultiRoute = true, routeLabelOverride = route.id))
                            add(FetchCandidate("$host/pls/Browse/WRR.Routes", host, isMultiRoute = true, routeLabelOverride = route.id))
                        }
                        add(FetchCandidate(WydotConstants.WYOROAD_HOME_URL, WydotConstants.WYOROAD_HOSTS.first(), isMultiRoute = true, routeLabelOverride = route.id))
                        add(FetchCandidate(WydotConstants.WYOROAD_WTIMAP_URL, "https://map.wyoroad.info", isMultiRoute = true, routeLabelOverride = route.id))
                    }.distinctBy { it.url }

                    withTimeoutOrNull(5_000L) {
                        for (candidate in fallbackCandidates) {
                            val outcome = fetchSinglePageWithSubframes(
                                candidate = candidate,
                                route = route,
                                onError = { lastError = it }
                            )
                            if (outcome.explicitClear) sawExplicitClearReport = true
                            if (outcome.verifiedWydot && outcome.rows.isEmpty() && !outcome.explicitClear) {
                                loadedSpaWithoutApiData = true
                            }
                            collectedRows += outcome.rows
                            fetchedPages += outcome.fetchedPages

                            if (collectedRows.isNotEmpty() || sawExplicitClearReport) break
                        }
                    }
                }

                // 3. Jeśli portal załadował dynamiczną powłokę JS/SPA, próbujemy przechwycić dane w runtime przez WebView
                if (collectedRows.isEmpty() && !sawExplicitClearReport && loadedSpaWithoutApiData && livePageExtractor != null) {
                    val captured = try {
                        livePageExtractor.extractRouteRecords(route)
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        emptyList()
                    }
                    val nowMillis = System.currentTimeMillis()
                    val catalog = WyomingCorridorCatalog.segmentsForRoute(route)
                    val matchedSegments = buildSegmentsFromCapturedRecords(
                        route = route,
                        catalog = catalog,
                        captured = captured,
                        nowMillis = nowMillis
                    )
                    if (matchedSegments != null) {
                        val telemetry = try {
                            fetchSensorsAndWebcams(route = route, initialPages = fetchedPages)
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            null
                        }
                        val enriched = if (telemetry != null) {
                            val sMap = assignSensorsToCatalog(telemetry.sensors, catalog)
                            val cMap = assignWebcamsToCatalog(telemetry.webcams, catalog)
                            matchedSegments.map { seg ->
                                seg.copy(
                                    sensors = sMap[seg.id].orEmpty(),
                                    webcams = cMap[seg.id].orEmpty()
                                )
                            }
                        } else {
                            matchedSegments
                        }
                        return@withContext Result.success(
                            RoadFeedPayload(
                                route = route,
                                segments = enriched,
                                fetchedAtMillis = nowMillis,
                                sourceLabel = "$sourceName • Live"
                            )
                        )
                    }
                }

                // Nigdy nie udajemy stanu „Sucho”, jeśli żadne źródło nie zwróciło raportu dla trasy
                if (collectedRows.isEmpty() && !sawExplicitClearReport) {
                    val detail = when {
                        loadedSpaWithoutApiData ->
                            "Portal wyoroad.info nie zwrócił otwartego raportu tekstowego ani danych mapy dla ${route.displayName}."
                        lastError != null -> lastError.message ?: "Brak odpowiedzi z wyoroad.info."
                        else -> "Brak odpowiedzi z wyoroad.info."
                    }
                    return@withContext Result.failure(
                        WydotFetchException(
                            userMessagePl = detail,
                            technicalDetail = lastError?.toString() ?: detail,
                            cause = lastError
                        )
                    )
                }

                // 4. Równoległe, nieblokujące pobranie ujęć z kamer i sensorów pogodowych (RWIS) ze stron WYDOT
                val telemetry = fetchSensorsAndWebcams(route = route, initialPages = fetchedPages)

                val nowMillis = System.currentTimeMillis()
                val catalog = WyomingCorridorCatalog.segmentsForRoute(route)

                val sensorAssignments = assignSensorsToCatalog(telemetry.sensors, catalog)
                val webcamAssignments = assignWebcamsToCatalog(telemetry.webcams, catalog)

                val mappedSegments = catalog.map { ref ->
                    val matchingRows = collectedRows.filter { row -> matchesReference(row, ref) }
                    val combinedText = matchingRows.joinToString(" | ") {
                        "${it.segmentText} ${it.conditionText}"
                    }

                    val condition = if (matchingRows.isEmpty()) {
                        SurfaceCondition.DRY
                    } else {
                        matchingRows.map { WydotConditionParser.parseSurfaceCondition(it.conditionText) }
                            .filter { it != SurfaceCondition.UNKNOWN }
                            .maxByOrNull { it.severityRank } ?: SurfaceCondition.DRY
                    }

                    val isClosed = condition == SurfaceCondition.CLOSED
                    val warnings = WydotConditionParser.parseWarnings(combinedText)
                    val weightClosureLbs = matchingRows.mapNotNull {
                        WydotConditionParser.extractWeightClosureLbs("${it.segmentText} ${it.conditionText}")
                    }.maxOrNull()
                    val vslSpeed = if (isClosed) {
                        null
                    } else {
                        WydotConditionParser.extractVslSpeedMph(combinedText) ?: ref.defaultMaxMph
                    }

                    val detailPl = when {
                        matchingRows.isNotEmpty() ->
                            WydotConditionParser.translateConditionToPolish(combinedText, condition)
                        sawExplicitClearReport ->
                            "Brak aktywnych utrudnień na trasie (raport WYDOT)"
                        else ->
                            "Nawierzchnia sucha / brak zgłoszonych utrudnień"
                    }

                    RoadSegment(
                        id = ref.id,
                        route = ref.route,
                        routeLabel = ref.routeLabel,
                        name = ref.displayName,
                        fromLocation = ref.fromLocation,
                        toLocation = ref.toLocation,
                        mileMarkerStart = ref.mileStart,
                        mileMarkerEnd = ref.mileEnd,
                        surfaceCondition = condition,
                        conditionDetailPl = detailPl,
                        warnings = warnings,
                        warningDetailsPl = warnings.map { it.labelPl },
                        weightClosureThresholdLbs = weightClosureLbs,
                        vslSpeedMph = vslSpeed,
                        isVslActive = vslSpeed != null && vslSpeed < ref.defaultMaxMph,
                        isClosed = isClosed,
                        updatedAtMillis = nowMillis,
                        updatedTimeText = WydotConditionParser.formatLocalTime(nowMillis),
                        coordinates = ref.geometry,
                        centerLat = ref.centerLat,
                        centerLng = ref.centerLng,
                        sourceLabel = sourceName,
                        sensors = sensorAssignments[ref.id].orEmpty(),
                        webcams = webcamAssignments[ref.id].orEmpty()
                    )
                }.let { list ->
                    if (route == RoadRoute.I80 || route == RoadRoute.I90) {
                        list.sortedBy { it.mileMarkerStart }
                    } else {
                        list
                    }
                }

                Result.success(
                    RoadFeedPayload(
                        route = route,
                        segments = mappedSegments,
                        fetchedAtMillis = nowMillis,
                        sourceLabel = sourceName
                    )
                )
            } catch (e: WydotFetchException) {
                Result.failure(e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(
                    WydotFetchException(
                        userMessagePl = "Błąd połączenia z wyoroad.info: ${e.message ?: "nieznany błąd"}",
                        technicalDetail = e.toString(),
                        cause = e
                    )
                )
            }
        }

    private suspend fun fetchSensorsAndWebcams(
        route: RoadRoute,
        initialPages: List<FetchedHtmlPage>
    ): TelemetryBundle {
        val sensors = Collections.synchronizedList(mutableListOf<RoadWeatherSensor>())
        val webcams = Collections.synchronizedList(mutableListOf<RoadWebcam>())
        val followUpPages = Collections.synchronizedList(mutableListOf<String>())
        val discoveredSubpageUrls = mutableListOf<String>()
        val primaryHost = initialPages.firstOrNull()?.host ?: WydotConstants.WYOROAD_HOSTS.first()
        val semaphore = Semaphore(4)

        // 1. Parsujemy inline sensory, kamery i linki z już pobranych stron tekstowych WYDOT
        for (page in initialPages) {
            sensors += WydotSensorAndWebcamParser.parseWeatherSensorsFromHtml(
                html = page.html,
                baseUrl = page.url,
                route = route
            )
            val camExtract = WydotSensorAndWebcamParser.parseWebcamsFromHtml(
                html = page.html,
                baseUrl = page.url,
                host = page.host,
                route = route
            )
            webcams += camExtract.webcams
            followUpPages += camExtract.followUpCameraPageUrls

            val discovered = WydotSensorAndWebcamParser.discoverLinkedSensorAndCameraUrls(
                html = page.html,
                baseUrl = page.url,
                host = page.host,
                route = route
            )
            discoveredSubpageUrls += discovered.cameraUrls.take(6)
            discoveredSubpageUrls += discovered.sensorUrls.take(4)
        }

        // 2. Oficjalne punkty końcowe kamer (Highway/WebCameras/I80.html, WRR.Cameras) i RWIS (wl.weather) mają pierwszeństwo
        val candidateSubpageUrls = mutableListOf<String>()
        if (route != RoadRoute.OTHER) {
            route.wydotRouteCodes.forEach { code ->
                candidateSubpageUrls += WydotConstants.webcamRoutePageUrl(primaryHost, code)
                candidateSubpageUrls += WydotConstants.weatherRouteUrl(primaryHost, code)
                candidateSubpageUrls += "$primaryHost/pls/Browse/WRR.Cameras?SelectedRoute=$code"
                candidateSubpageUrls += WydotConstants.webcamAltRoutePageUrls(primaryHost, code)
            }
        } else {
            candidateSubpageUrls += WydotConstants.webcamRoutePageUrl(primaryHost, "OTHER")
            candidateSubpageUrls += WydotConstants.webcamAltRoutePageUrls(primaryHost, "OTHER")
        }
        candidateSubpageUrls += WydotConstants.WYOROAD_CAMERAS_URL
        candidateSubpageUrls += WydotConstants.WYOROAD_WEATHER_URL
        candidateSubpageUrls += discoveredSubpageUrls

        val alreadyVisited = Collections.synchronizedSet(
            initialPages.map { WydotConstants.normalizeWyoroadUrl(it.url) }.toMutableSet()
        )

        withTimeoutOrNull(4_800L) {
            val toFetch = candidateSubpageUrls
                .map { WydotConstants.normalizeWyoroadUrl(it) }
                .filter { WydotConstants.isWyomingSiteUrl(it) }
                .distinct()
                .filter { it !in alreadyVisited }
                .take(10)

            if (toFetch.isNotEmpty()) {
                alreadyVisited.addAll(toFetch)
                withTimeoutOrNull(2_200L) {
                    coroutineScope {
                        toFetch.map { subUrl ->
                            async(Dispatchers.IO) {
                                semaphore.withPermit {
                                    val fetched = fetchTelemetryPageFollowingRefreshAndFrames(
                                        url = subUrl,
                                        defaultHost = primaryHost
                                    )
                                    for (page in fetched) {
                                        alreadyVisited.add(WydotConstants.normalizeWyoroadUrl(page.url))
                                        sensors += WydotSensorAndWebcamParser.parseWeatherSensorsFromHtml(
                                            html = page.html,
                                            baseUrl = page.url,
                                            route = route
                                        )
                                        val camExtract = WydotSensorAndWebcamParser.parseWebcamsFromHtml(
                                            html = page.html,
                                            baseUrl = page.url,
                                            host = page.host,
                                            route = route
                                        )
                                        webcams += camExtract.webcams
                                        followUpPages += camExtract.followUpCameraPageUrls

                                        val nestedLinks = WydotSensorAndWebcamParser.discoverLinkedSensorAndCameraUrls(
                                            html = page.html,
                                            baseUrl = page.url,
                                            host = page.host,
                                            route = route
                                        )
                                        followUpPages += nestedLinks.cameraUrls.take(18)
                                        followUpPages += nestedLinks.sensorUrls.take(8)
                                    }
                                }
                            }
                        }.awaitAll()
                    }
                }
            }

            // 3. Pobieramy równolegle (max 4 na raz) do 18 podstron konkretnych kamer i stacji RWIS
            val round4FollowUps = Collections.synchronizedList(mutableListOf<String>())
            val followUps = synchronized(followUpPages) { followUpPages.toList() }
                .map { WydotConstants.normalizeWyoroadUrl(it) }
                .filter { WydotConstants.isWyomingSiteUrl(it) }
                .distinct()
                .filter { it !in alreadyVisited }
                .take(18)

            if (followUps.isNotEmpty()) {
                alreadyVisited.addAll(followUps)
                withTimeoutOrNull(1_600L) {
                    coroutineScope {
                        followUps.map { subUrl ->
                            async(Dispatchers.IO) {
                                semaphore.withPermit {
                                    val fetched = fetchTelemetryPageFollowingRefreshAndFrames(
                                        url = subUrl,
                                        defaultHost = primaryHost
                                    )
                                    for (page in fetched) {
                                        alreadyVisited.add(WydotConstants.normalizeWyoroadUrl(page.url))
                                        sensors += WydotSensorAndWebcamParser.parseWeatherSensorsFromHtml(
                                            html = page.html,
                                            baseUrl = page.url,
                                            route = route
                                        )
                                        val camExtract = WydotSensorAndWebcamParser.parseWebcamsFromHtml(
                                            html = page.html,
                                            baseUrl = page.url,
                                            host = page.host,
                                            route = route
                                        )
                                        webcams += camExtract.webcams
                                        round4FollowUps += camExtract.followUpCameraPageUrls
                                    }
                                }
                            }
                        }.awaitAll()
                    }
                }
            }

            // 4. Drugi skok podstron kamer (np. I80.html -> sekcja/region -> widok kamery)
            val deeperPages = synchronized(round4FollowUps) { round4FollowUps.toList() }
                .map { WydotConstants.normalizeWyoroadUrl(it) }
                .filter { WydotConstants.isWyomingSiteUrl(it) }
                .distinct()
                .filter { it !in alreadyVisited }
                .take(12)

            if (deeperPages.isNotEmpty()) {
                alreadyVisited.addAll(deeperPages)
                withTimeoutOrNull(1_000L) {
                    coroutineScope {
                        deeperPages.map { subUrl ->
                            async(Dispatchers.IO) {
                                semaphore.withPermit {
                                    val fetched = fetchTelemetryPageFollowingRefreshAndFrames(
                                        url = subUrl,
                                        defaultHost = primaryHost
                                    )
                                    for (page in fetched) {
                                        sensors += WydotSensorAndWebcamParser.parseWeatherSensorsFromHtml(
                                            html = page.html,
                                            baseUrl = page.url,
                                            route = route
                                        )
                                        val camExtract = WydotSensorAndWebcamParser.parseWebcamsFromHtml(
                                            html = page.html,
                                            baseUrl = page.url,
                                            host = page.host,
                                            route = route
                                        )
                                        webcams += camExtract.webcams
                                    }
                                }
                            }
                        }.awaitAll()
                    }
                }
            }
        }

        val finalSensors = synchronized(sensors) {
            WydotSensorAndWebcamParser.mergeDuplicateSensors(sensors.toList())
        }
        val finalWebcams = synchronized(webcams) {
            WydotSensorAndWebcamParser.mergeDuplicateWebcams(webcams.toList())
        }

        return TelemetryBundle(sensors = finalSensors, webcams = finalWebcams)
    }

    private suspend fun executeGetOrNull(url: String): String? {
        return try {
            executeGet(url)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            null
        }
    }

    private suspend fun fetchTelemetryPageFollowingRefreshAndFrames(
        url: String,
        defaultHost: String
    ): List<FetchedHtmlPage> {
        val normalizedUrl = WydotConstants.normalizeWyoroadUrl(url)
        val collected = mutableListOf<FetchedHtmlPage>()
        val host = extractHost(normalizedUrl, defaultHost)
        val html = executeGetOrNull(normalizedUrl) ?: return emptyList()
        collected += FetchedHtmlPage(url = normalizedUrl, host = host, html = html)

        val doc = Jsoup.parse(html, normalizedUrl)
        val metaRefreshUrl = doc.selectFirst("meta[http-equiv~=refresh]")
            ?.attr("content")
            ?.substringAfter("url=", "")
            ?.trim()
            ?.trim('\'', '"')
            ?.takeIf { it.isNotBlank() }

        if (metaRefreshUrl != null) {
            val resolved = WydotConstants.resolveUrl(metaRefreshUrl, normalizedUrl, host)
            if (resolved != null && resolved != normalizedUrl && WydotConstants.isWyomingSiteUrl(resolved)) {
                executeGetOrNull(resolved)?.let { refreshHtml ->
                    collected += FetchedHtmlPage(url = resolved, host = extractHost(resolved, host), html = refreshHtml)
                }
            }
        }

        val frameUrls = doc.select("iframe[src], frame[src]")
            .mapNotNull { it.attr("abs:src").ifBlank { it.attr("src") } }
            .filter { it.isNotBlank() && !it.startsWith("javascript:", true) }
            .distinct()
            .take(3)

        for (frameUrl in frameUrls) {
            val resolved = WydotConstants.resolveUrl(frameUrl, normalizedUrl, host) ?: continue
            if (resolved == normalizedUrl || !WydotConstants.isWyomingSiteUrl(resolved)) continue
            executeGetOrNull(resolved)?.let { frameHtml ->
                collected += FetchedHtmlPage(url = resolved, host = extractHost(resolved, host), html = frameHtml)
            }
        }

        return collected
    }

    private fun assignSensorsToCatalog(
        sensors: List<RoadWeatherSensor>,
        catalog: List<WyomingCorridorCatalog.CorridorReference>
    ): Map<String, List<RoadWeatherSensor>> {
        if (sensors.isEmpty() || catalog.isEmpty()) return emptyMap()
        val route = catalog.first().route
        val lastSeg = catalog.last()
        val result = catalog.associate { it.id to mutableListOf<RoadWeatherSensor>() }
        for (sensor in sensors) {
            val effectiveMp = WydotSensorAndWebcamParser.effectiveSensorMilepost(sensor, route)
            val normalizedSensor = if (sensor.milepost == null && effectiveMp != null) {
                sensor.copy(milepost = effectiveMp)
            } else {
                sensor
            }
            val directMatches = catalog.filter { ref ->
                WydotSensorAndWebcamParser.matchSensorToReference(normalizedSensor, ref)
            }
            if (directMatches.isNotEmpty()) {
                val bestRef = if (effectiveMp != null && directMatches.size > 1) {
                    directMatches.minByOrNull {
                        WydotSensorAndWebcamParser.matchDistanceFallback(effectiveMp, it, isLastSegment = (it === lastSeg))
                    } ?: directMatches.first()
                } else {
                    directMatches.first()
                }
                result[bestRef.id]?.add(normalizedSensor)
            } else if (effectiveMp != null) {
                val nearest = catalog.minByOrNull {
                    WydotSensorAndWebcamParser.matchDistanceFallback(effectiveMp, it, isLastSegment = (it === lastSeg))
                }
                if (nearest != null) {
                    val edgeDist = if (effectiveMp in nearest.mileStart..nearest.mileEnd) {
                        0.0
                    } else {
                        minOf(abs(effectiveMp - nearest.mileStart), abs(effectiveMp - nearest.mileEnd))
                    }
                    if (edgeDist <= 5.0) {
                        result[nearest.id]?.add(normalizedSensor)
                    }
                }
            }
        }
        return result.mapValues { (_, list) ->
            WydotSensorAndWebcamParser.mergeDuplicateSensors(list)
                .sortedBy { WydotSensorAndWebcamParser.effectiveSensorMilepost(it, route) ?: Double.MAX_VALUE }
        }
    }

    private fun assignWebcamsToCatalog(
        webcams: List<RoadWebcam>,
        catalog: List<WyomingCorridorCatalog.CorridorReference>
    ): Map<String, List<RoadWebcam>> {
        if (webcams.isEmpty() || catalog.isEmpty()) return emptyMap()
        val route = catalog.first().route
        val lastSeg = catalog.last()
        val result = catalog.associate { it.id to mutableListOf<RoadWebcam>() }
        for (cam in webcams) {
            val effectiveMp = WydotSensorAndWebcamParser.effectiveWebcamMilepost(cam, route)
            val normalizedCam = if (cam.milepost == null && effectiveMp != null) {
                cam.copy(milepost = effectiveMp)
            } else {
                cam
            }
            val directMatches = catalog.filter { ref ->
                WydotSensorAndWebcamParser.matchWebcamToReference(normalizedCam, ref)
            }
            if (directMatches.isNotEmpty()) {
                val bestRef = if (effectiveMp != null && directMatches.size > 1) {
                    directMatches.minByOrNull {
                        WydotSensorAndWebcamParser.matchDistanceFallback(effectiveMp, it, isLastSegment = (it === lastSeg))
                    } ?: directMatches.first()
                } else {
                    directMatches.first()
                }
                result[bestRef.id]?.add(normalizedCam)
            } else if (effectiveMp != null) {
                val nearest = catalog.minByOrNull {
                    WydotSensorAndWebcamParser.matchDistanceFallback(effectiveMp, it, isLastSegment = (it === lastSeg))
                }
                if (nearest != null) {
                    val edgeDist = if (effectiveMp in nearest.mileStart..nearest.mileEnd) {
                        0.0
                    } else {
                        minOf(abs(effectiveMp - nearest.mileStart), abs(effectiveMp - nearest.mileEnd))
                    }
                    if (edgeDist <= 5.0) {
                        result[nearest.id]?.add(normalizedCam)
                    }
                }
            }
        }
        return result.mapValues { (_, list) ->
            WydotSensorAndWebcamParser.mergeDuplicateWebcams(list)
                .sortedBy { WydotSensorAndWebcamParser.effectiveWebcamMilepost(it, route) ?: Double.MAX_VALUE }
        }
    }

    private fun extractHost(url: String, fallbackHost: String): String {
        val slash = url.indexOf('/', startIndex = 8)
        return if (slash > 0) url.substring(0, slash) else fallbackHost
    }

    private data class PageFetchOutcome(
        val rows: List<ParsedHtmlRow>,
        val verifiedWydot: Boolean,
        val explicitClear: Boolean,
        val fetchedPages: List<FetchedHtmlPage>
    )

    private suspend fun fetchSinglePageWithSubframes(
        candidate: FetchCandidate,
        route: RoadRoute,
        onError: (Exception) -> Unit
    ): PageFetchOutcome {
        val url = candidate.url
        val host = candidate.host
        val rows = mutableListOf<ParsedHtmlRow>()
        val pages = mutableListOf<FetchedHtmlPage>()
        var verified = false
        var explicitClear = false

        try {
            val html = executeGet(url)
            pages += FetchedHtmlPage(url = url, host = host, html = html)
            val parsed = WydotWrrHtmlParser.parseDocument(
                html = html,
                baseUrl = url,
                host = host,
                route = route,
                routeLabelOverride = candidate.routeLabelOverride,
                isMultiRoutePage = candidate.isMultiRoute
            )
            if (parsed.verifiedWydot) verified = true
            if (parsed.explicitClear) explicitClear = true
            rows += parsed.rows

            val doc = Jsoup.parse(html, url)

            // Jeśli strona zawiera selektor <select name="SelectedRoute"> (np. WRR.RouteSelector),
            // odpytujemy bezpośrednio wykryte URL-e WRR.RoutesResults?SelectedRoute=...
            if (rows.isEmpty() && parsed.discoveredRouteResultUrls.isNotEmpty()) {
                for (resultUrl in parsed.discoveredRouteResultUrls.take(3)) {
                    if (resultUrl == url) continue
                    try {
                        val subHtml = executeGet(resultUrl)
                        pages += FetchedHtmlPage(url = resultUrl, host = host, html = subHtml)
                        val subParsed = WydotWrrHtmlParser.parseDocument(
                            html = subHtml,
                            baseUrl = resultUrl,
                            host = host,
                            route = route,
                            routeLabelOverride = candidate.routeLabelOverride,
                            isMultiRoutePage = false
                        )
                        if (subParsed.verifiedWydot) verified = true
                        if (subParsed.explicitClear) explicitClear = true
                        rows += subParsed.rows
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                    }
                }
            }

            // Obsługa przekierowania <meta http-equiv="refresh" content="0;url=...">
            val metaRefreshUrl = doc.selectFirst("meta[http-equiv~=refresh]")
                ?.attr("content")
                ?.substringAfter("url=", "")
                ?.trim()
                ?.trim('\'', '"')
                ?.takeIf { it.isNotBlank() }
            if (rows.isEmpty() && metaRefreshUrl != null) {
                try {
                    val resolved = WydotConstants.resolveUrl(metaRefreshUrl, url, host) ?: url
                    val refreshHtml = executeGet(resolved)
                    pages += FetchedHtmlPage(url = resolved, host = extractHost(resolved, host), html = refreshHtml)
                    val refreshParsed = WydotWrrHtmlParser.parseDocument(
                        html = refreshHtml,
                        baseUrl = resolved,
                        host = host,
                        route = route,
                        routeLabelOverride = candidate.routeLabelOverride,
                        isMultiRoutePage = candidate.isMultiRoute
                    )
                    if (refreshParsed.verifiedWydot) verified = true
                    if (refreshParsed.explicitClear) explicitClear = true
                    rows += refreshParsed.rows
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Log.w("WydotHtml", "Meta refresh $metaRefreshUrl error: ${e.message}")
                }
            }

            // Osadzone ramki <iframe> / <frame>
            if (rows.isEmpty()) {
                val iframeSrcs = doc.select("iframe[src], frame[src]")
                    .mapNotNull { it.attr("abs:src").ifBlank { it.attr("src") } }
                    .filter { it.isNotBlank() }
                    .distinct()
                for (frameUrl in iframeSrcs.take(3)) {
                    try {
                        val resolved = WydotConstants.resolveUrl(frameUrl, url, host) ?: continue
                        val frameHtml = executeGet(resolved)
                        pages += FetchedHtmlPage(url = resolved, host = extractHost(resolved, host), html = frameHtml)
                        val frameParsed = WydotWrrHtmlParser.parseDocument(
                            html = frameHtml,
                            baseUrl = resolved,
                            host = host,
                            route = route,
                            routeLabelOverride = candidate.routeLabelOverride,
                            isMultiRoutePage = candidate.isMultiRoute
                        )
                        if (frameParsed.verifiedWydot) verified = true
                        if (frameParsed.explicitClear) explicitClear = true
                        rows += frameParsed.rows
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        Log.w("WydotHtml", "Iframe $frameUrl error: ${e.message}")
                    }
                }
            }

            // Linki z głównej strony warunków pasujące do wybranej trasy
            if (rows.isEmpty()) {
                val linkedUrls = extractMatchingConditionLinks(doc, url, host, route)
                for (linkUrl in linkedUrls.take(3)) {
                    try {
                        val linkedHtml = executeGet(linkUrl)
                        pages += FetchedHtmlPage(url = linkUrl, host = extractHost(linkUrl, host), html = linkedHtml)
                        val linkedParsed = WydotWrrHtmlParser.parseDocument(
                            html = linkedHtml,
                            baseUrl = linkUrl,
                            host = host,
                            route = route,
                            routeLabelOverride = candidate.routeLabelOverride,
                            isMultiRoutePage = false
                        )
                        if (linkedParsed.verifiedWydot) verified = true
                        if (linkedParsed.explicitClear) explicitClear = true
                        rows += linkedParsed.rows
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                    }
                }
            }

            // Skanujemy osadzone odwołania do plików JSON warunków (np. wtimap/data/*.json)
            if (rows.isEmpty()) {
                val jsonUrls = extractEmbeddedConditionJsonUrls(doc.html(), url, host)
                for (jsonUrl in jsonUrls.take(3)) {
                    try {
                        val rawJson = executeGet(jsonUrl)
                        rows += parseEmbeddedJsonRows(rawJson, candidate.routeLabelOverride, candidate.isMultiRoute)
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                    }
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w("WydotHtml", "Fetch $url error: ${e.message}")
            onError(e)
        }

        return PageFetchOutcome(
            rows = rows,
            verifiedWydot = verified,
            explicitClear = explicitClear,
            fetchedPages = pages
        )
    }

    private fun extractEmbeddedConditionJsonUrls(rawHtml: String, baseUrl: String, host: String): List<String> {
        val jsonUrlRegex = Regex("""["']((?:https?://[^"'\s]+|/?[A-Za-z0-9_./-]*)\.json)["']""")
        return jsonUrlRegex.findAll(rawHtml)
            .mapNotNull { match ->
                val path = match.groupValues.getOrNull(1) ?: return@mapNotNull null
                val lower = path.lowercase(Locale.US)
                if (lower.contains("camera") || lower.contains("package") || lower.contains("manifest")) {
                    return@mapNotNull null
                }
                val looksRelevant = lower.contains("condition") || lower.contains("road") ||
                    lower.contains("vsl") || lower.contains("speed") || lower.contains("closure") ||
                    lower.contains("impact") || lower.contains("wtimap")
                if (!looksRelevant) return@mapNotNull null
                WydotConstants.resolveUrl(path, baseUrl, host)
                    ?.takeIf { WydotConstants.isWyomingSiteUrl(it) }
            }
            .distinct()
            .toList()
    }

    private fun parseEmbeddedJsonRows(
        rawJson: String,
        routeCode: String,
        isMultiRoutePage: Boolean
    ): List<ParsedHtmlRow> {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return emptyList()
        val rows = mutableListOf<ParsedHtmlRow>()
        val lineChunks = trimmed.split("},")
        for (chunk in lineChunks) {
            val lower = chunk.lowercase(Locale.US)
            if (lower.contains("\"renderer\"") || lower.contains("\"symbol\"") ||
                lower.contains("\"legend\"") || lower.contains("\"drawinginfo\"")
            ) {
                continue
            }
            if (chunk.length in 16..800 && WydotWrrHtmlParser.looksLikeRoadConditionText(chunk)) {
                val range = WydotConditionParser.extractMileMarkerRange(chunk)
                val hasRouteOrMp = range != null ||
                    RoadRoute.entries.any { WydotConditionParser.mentionsRoute(chunk, it) }
                if (hasRouteOrMp) {
                    rows += ParsedHtmlRow(
                        routeLabel = routeCode,
                        segmentText = chunk,
                        conditionText = chunk,
                        mileStart = range?.first,
                        mileEnd = range?.second,
                        isMultiRoutePage = isMultiRoutePage
                    )
                }
            }
        }
        return rows
    }

    private fun extractMatchingConditionLinks(
        doc: Document,
        baseUrl: String,
        host: String,
        route: RoadRoute
    ): List<String> {
        val codes = route.wydotRouteCodes.map { it.lowercase(Locale.US) }
        return doc.select("a[href]")
            .mapNotNull { a ->
                val href = a.attr("abs:href").ifBlank { a.attr("href") }
                val norm = (a.text() + " " + href).lowercase(Locale.US).replace("-", "")
                val relevant = (href.contains("WRR.RoutesResults", true) ||
                    href.contains("conditions", true) || href.contains("WRR", true)) &&
                    codes.any { norm.contains(it) }
                if (relevant) {
                    WydotConstants.resolveUrl(href, baseUrl, host)
                } else null
            }
            .distinct()
    }

    private fun buildSegmentsFromCapturedRecords(
        route: RoadRoute,
        catalog: List<WyomingCorridorCatalog.CorridorReference>,
        captured: List<CapturedWydotRecord>,
        nowMillis: Long
    ): List<RoadSegment>? {
        if (captured.isEmpty()) return null

        val hasAnyMatchedMeaningfulRecord = catalog.any { ref ->
            captured.any { rec ->
                recordMatchesReference(rec, ref) &&
                    (rec.condition != SurfaceCondition.UNKNOWN || rec.vslSpeedMph != null || rec.warnings.isNotEmpty())
            }
        }
        if (!hasAnyMatchedMeaningfulRecord) return null

        val liveSourceLabel = "$sourceName • Live"
        return catalog.map { ref ->
            val matching = captured.filter { recordMatchesReference(it, ref) }
            val worstCondition = matching
                .map { it.condition }
                .filter { it != SurfaceCondition.UNKNOWN }
                .maxByOrNull { it.severityRank }
                ?: SurfaceCondition.DRY

            val isClosed = worstCondition == SurfaceCondition.CLOSED
            val warnings = matching.flatMap { it.warnings }.distinct()
            val weightClosureLbs = matching.mapNotNull {
                WydotConditionParser.extractWeightClosureLbs(it.text)
            }.maxOrNull()
            val vslSpeed = if (isClosed) {
                null
            } else {
                matching.mapNotNull { it.vslSpeedMph }.minOrNull() ?: ref.defaultMaxMph
            }

            val combinedText = matching.joinToString(" | ") { it.text }
            val detailPl = if (matching.isNotEmpty() && combinedText.isNotBlank()) {
                WydotConditionParser.translateConditionToPolish(combinedText, worstCondition)
            } else {
                "Nawierzchnia sucha / brak zgłoszonych utrudnień"
            }

            RoadSegment(
                id = ref.id,
                route = ref.route,
                routeLabel = ref.routeLabel,
                name = ref.displayName,
                fromLocation = ref.fromLocation,
                toLocation = ref.toLocation,
                mileMarkerStart = ref.mileStart,
                mileMarkerEnd = ref.mileEnd,
                surfaceCondition = worstCondition,
                conditionDetailPl = detailPl,
                warnings = warnings,
                warningDetailsPl = warnings.map { it.labelPl },
                weightClosureThresholdLbs = weightClosureLbs,
                vslSpeedMph = vslSpeed,
                isVslActive = vslSpeed != null && vslSpeed < ref.defaultMaxMph,
                isClosed = isClosed,
                updatedAtMillis = nowMillis,
                updatedTimeText = WydotConditionParser.formatLocalTime(nowMillis),
                coordinates = ref.geometry,
                centerLat = ref.centerLat,
                centerLng = ref.centerLng,
                sourceLabel = liveSourceLabel
            )
        }.let { list ->
            if (route == RoadRoute.I80 || route == RoadRoute.I90) {
                list.sortedBy { it.mileMarkerStart }
            } else {
                list
            }
        }
    }

    private fun recordMatchesReference(
        record: CapturedWydotRecord,
        ref: WyomingCorridorCatalog.CorridorReference
    ): Boolean {
        if (WydotConditionParser.mentionsConflictingPrimaryRoute(record.text, ref.route)) {
            return false
        }

        val mStart = record.mileStart
        val mEnd = record.mileEnd
        if (mStart != null && mEnd != null) {
            return WydotConditionParser.mileRangesOverlap(mStart, mEnd, ref.mileStart, ref.mileEnd)
        }

        val pt = record.point
        if (pt != null) {
            val nearPolyline = ref.geometry.any { polyPt ->
                val dLat = pt.lat - polyPt.lat
                val dLng = pt.lng - polyPt.lng
                dLat * dLat + dLng * dLng < 0.008
            }
            if (nearPolyline) return true
        }

        val text = record.text.lowercase(Locale.US)
        return ref.keywords.any { kw ->
            Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(text)
        }
    }

    private fun matchesReference(
        row: ParsedHtmlRow,
        ref: WyomingCorridorCatalog.CorridorReference
    ): Boolean {
        val rawCombined = row.segmentText + " " + row.conditionText
        val conflicting = if (row.isMultiRoutePage || ref.route == RoadRoute.OTHER) {
            WydotConditionParser.mentionsConflictingRoute(rawCombined, ref.route)
        } else {
            WydotConditionParser.mentionsConflictingPrimaryRoute(rawCombined, ref.route)
        }
        if (conflicting) {
            return false
        }
        // Dla trasy „Inne” (US30, US287, WY28) upewniamy się, że wiersz z innego dokumentu (np. US30) nie wpada do WY28
        if (ref.route == RoadRoute.OTHER) {
            val targetCode = ref.routeLabel.replace("-", "").lowercase(Locale.US)
            val rowCode = row.routeLabel.replace("-", "").lowercase(Locale.US)
            if (rowCode.isNotBlank() && rowCode != "other" &&
                !(rowCode == targetCode || (targetCode == "wy28" && rowCode == "wyo28"))
            ) {
                return false
            }
        }

        val text = rawCombined.lowercase(Locale.US)
        if (row.isMultiRoutePage) {
            val matchesTargetRoute = WydotConditionParser.mentionsRoute(rawCombined, ref.route)
            val matchesKeyword = ref.keywords.any { kw ->
                Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(text)
            }
            if (!matchesTargetRoute && !matchesKeyword) return false
        }

        val mStart = row.mileStart
        val mEnd = row.mileEnd
        if (mStart != null && mEnd != null) {
            return WydotConditionParser.mileRangesOverlap(mStart, mEnd, ref.mileStart, ref.mileEnd)
        }
        return ref.keywords.any { kw ->
            Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(text)
        }
    }

    private suspend fun executeGet(url: String): String {
        if (!WydotConstants.isWyomingSiteUrl(url)) {
            throw WydotFetchException(
                userMessagePl = "Dozwolone jest pobieranie danych wyłącznie ze strony wyoroad.info.",
                technicalDetail = "Blocked non-Wyoming URL: $url"
            )
        }
        return okHttpClient.executeGetCancellable(
            url = url,
            acceptHeader = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            errorMessageBuilder = { code -> "Strona wyoroad.info odpowiedziała kodem HTTP $code." }
        )
    }
}
