package com.wyoroad.conditions.data.source

import com.wyoroad.conditions.data.model.RoadRoute
import com.wyoroad.conditions.data.model.RoadWeatherSensor
import com.wyoroad.conditions.data.model.RoadWebcam
import com.wyoroad.conditions.data.reference.WyomingCorridorCatalog
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class DiscoveredWydotLinks(
    val sensorUrls: List<String>,
    val cameraUrls: List<String>
)

data class ParsedWebcamExtraction(
    val webcams: List<RoadWebcam>,
    val followUpCameraPageUrls: List<String>
)

/**
 * Parser danych z sensorów pogodowych WYDOT RWIS (temperatura powietrza, temperatura nawierzchni,
 * prędkość i porywy wiatru, kierunek) oraz ujęć z kamer drogowych (`Highway/WebCameras`, `WRR.Cameras`, `/web-cam/cache`).
 */
object WydotSensorAndWebcamParser {

    fun discoverLinkedSensorAndCameraUrls(
        html: String,
        baseUrl: String,
        host: String,
        route: RoadRoute
    ): DiscoveredWydotLinks {
        val doc = Jsoup.parse(html, baseUrl)
        val sensorUrls = mutableListOf<String>()
        val cameraUrls = mutableListOf<String>()
        val routeCodes = route.wydotRouteCodes.map { it.lowercase(Locale.US) }

        val linkElements = doc.select("a[href], area[href]")
        for (el in linkElements) {
            val rawHref = el.attr("abs:href").ifBlank { el.attr("href") }
            val href = resolveUrl(rawHref, baseUrl, host) ?: continue
            val lowerHref = href.lowercase(Locale.US)
            val lowerText = (el.text() + " " + el.attr("alt") + " " + el.attr("title")).lowercase(Locale.US)
            val combined = "$lowerHref $lowerText"

            if (WydotConditionParser.mentionsConflictingPrimaryRoute("$lowerText $lowerHref", route)) {
                continue
            }

            val looksLikeSensor = combined.contains("wl.weather") ||
                combined.contains("rwis") ||
                combined.contains("weather") ||
                combined.contains("atmos") ||
                combined.contains("sensor") ||
                combined.contains("roadtemp")

            val looksLikeCamera = combined.contains("web-cam") ||
                combined.contains("webcam") ||
                combined.contains("webcamera") ||
                combined.contains("camera") ||
                lowerHref.contains("wrr.cam") ||
                lowerHref.contains("wrr.viewwebcam") ||
                lowerHref.contains("viewcam") ||
                lowerHref.contains("camerasbyshield")

            val mentionsOtherInterstate = (lowerHref.contains("i25") || lowerHref.contains("i-25") ||
                lowerHref.contains("i90") || lowerHref.contains("i-90")) &&
                routeCodes.none { lowerHref.replace("-", "").contains(it) }

            val routeMatchOrGeneral = routeCodes.any {
                combined.replace("-", "").contains(it)
            } || !mentionsOtherInterstate

            if (looksLikeSensor && routeMatchOrGeneral) {
                sensorUrls += href
            }
            if (looksLikeCamera && routeMatchOrGeneral) {
                cameraUrls += href
            }
        }

        for (frame in doc.select("iframe[src], frame[src]")) {
            val src = resolveUrl(frame.attr("abs:src").ifBlank { frame.attr("src") }, baseUrl, host) ?: continue
            val lower = src.lowercase(Locale.US)
            if (lower.contains("weather") || lower.contains("rwis") || lower.contains("atmos")) {
                sensorUrls += src
            }
            if (lower.contains("cam") || lower.contains("wrr.")) {
                cameraUrls += src
            }
        }

        // Linki ukryte w <script> lub onclick / <option value>
        val embeddedRegex = Regex(
            """["']((?:https?://[^"'\s<>]+|/?[A-Za-z0-9_./-]*(?:WebCameras|webcams|web-cam|WRR\.Cameras|WRR\.ViewWebCam|wl\.weather)[^"'\s<>]*))["']""",
            RegexOption.IGNORE_CASE
        )
        for (match in embeddedRegex.findAll(html)) {
            val raw = match.groupValues.getOrNull(1) ?: continue
            val resolved = resolveUrl(raw, baseUrl, host) ?: continue
            val lower = resolved.lowercase(Locale.US)
            if (WydotConditionParser.mentionsConflictingPrimaryRoute(lower, route)) continue
            if (lower.contains("wl.weather") || lower.contains("rwis")) {
                sensorUrls += resolved
            } else if (!looksLikeWebcamImageUrl(resolved, fromImgTag = false)) {
                cameraUrls += resolved
            }
        }

        return DiscoveredWydotLinks(
            sensorUrls = sensorUrls.filter { WydotConstants.isWyomingSiteUrl(it) }.distinct(),
            cameraUrls = cameraUrls.filter { WydotConstants.isWyomingSiteUrl(it) }.distinct()
        )
    }

    fun parseWeatherSensorsFromHtml(
        html: String,
        baseUrl: String,
        route: RoadRoute
    ): List<RoadWeatherSensor> {
        val doc = Jsoup.parse(html, baseUrl)
        val workingDoc = doc.clone()
        workingDoc.select("script, style, noscript, nav, footer").remove()

        val sensors = mutableListOf<RoadWeatherSensor>()
        val isRouteScoped = isRouteScopedUrl(baseUrl, route)
        val host = extractHost(baseUrl)

        // 1. Tabele RWIS: zarówno poziome (nagłówek kolumn -> wiersze stacji), jak i pionowe (Parametr | Wartość)
        for (table in workingDoc.select("table")) {
            if (table.children().select("table").isNotEmpty()) continue
            val allRows = table.select("tr")
            if (allRows.isEmpty()) continue

            val verticalSensors = parseVerticalKeyValueSensorTable(
                table = table,
                allRows = allRows,
                baseUrl = baseUrl,
                host = host,
                route = route,
                isRouteScoped = isRouteScoped
            )
            if (verticalSensors.isNotEmpty()) {
                sensors += verticalSensors
                continue
            }

            var colAirIdx = -1
            var colSurfIdx = -1
            var colStatusIdx = -1
            var colWindIdx = -1
            var colGustIdx = -1
            var colDirIdx = -1
            var colMpIdx = -1
            var colVisIdx = -1
            var colTimeIdx = -1
            var colStationIdx = 0
            var foundHeader = false
            val dataRowCount = allRows.count { row ->
                row.select("td").isNotEmpty()
            }
            val safeTableHeadingCtx = findNearestHeadingText(table).takeUnless {
                dataRowCount > 1 && isMultiLocationHeading(it)
            }.orEmpty()

            for (tr in allRows) {
                val cells = tr.select("> th, > td").ifEmpty { tr.select("th, td") }
                if (cells.isEmpty()) continue
                val texts = cells.map { it.text().trim() }
                val lowerTexts = texts.map { it.lowercase(Locale.US) }
                val joinedRow = texts.joinToString(" | ")

                val looksHeader = texts.size >= 3 && lowerTexts.any {
                    it.contains("air") || it.contains("surface") || it.contains("pavement") ||
                        it.contains("road temp") || it.contains("wind") || it.contains("gust") ||
                        it.contains("station") || it.contains("sensor") || it.contains("rwis")
                } && (cells.any { it.tagName().equals("th", ignoreCase = true) } || !hasNumericWeatherReading(joinedRow))

                if (looksHeader) {
                    foundHeader = true
                    lowerTexts.forEachIndexed { idx, h ->
                        when {
                            h.contains("station") || h.contains("site") || h.contains("location") || h.contains("sensor") ->
                                colStationIdx = idx
                            h.contains("mile") || h == "mp" || h == "mm" ->
                                colMpIdx = idx
                            h.contains("air") || h.contains("ambient") || h == "temp" ->
                                colAirIdx = idx
                            (h.contains("surf") || h.contains("pave") || h.contains("road")) &&
                                (h.contains("temp") || h == "surface" || h == "pavement") ->
                                colSurfIdx = idx
                            (h.contains("surf") || h.contains("pave")) && h.contains("stat") ->
                                colStatusIdx = idx
                            h.contains("gust") || h.contains("peak") ->
                                colGustIdx = idx
                            h.contains("wind") && h.contains("dir") || h == "dir" || h == "direction" ->
                                colDirIdx = idx
                            h.contains("wind") || h.contains("sustained") ->
                                colWindIdx = idx
                            h.contains("vis") ->
                                colVisIdx = idx
                            h.contains("time") || h.contains("update") || h.contains("obs") ->
                                colTimeIdx = idx
                        }
                    }
                    continue
                }

                val conflict = if (isRouteScoped) {
                    WydotConditionParser.mentionsConflictingPrimaryRoute(joinedRow, route)
                } else {
                    WydotConditionParser.mentionsConflictingRoute(joinedRow, route)
                }
                if (conflict) continue

                if (foundHeader && texts.size >= 2) {
                    val stationRaw = texts.getOrNull(colStationIdx).orEmpty().ifBlank { texts.first() }
                    val airText = texts.getOrNull(colAirIdx) ?: joinedRow
                    val surfText = texts.getOrNull(colSurfIdx) ?: joinedRow
                    val windText = texts.getOrNull(colWindIdx) ?: joinedRow
                    val gustText = texts.getOrNull(colGustIdx) ?: windText
                    val dirText = texts.getOrNull(colDirIdx) ?: windText

                    val airTemp = extractTemperatureF(airText, preferKeyword = if (colAirIdx >= 0) null else "air")
                    val surfTemp = extractTemperatureF(surfText, preferKeyword = if (colSurfIdx >= 0) null else "surface")
                    val windTuple = extractWindReading(
                        windText = windText,
                        gustText = gustText,
                        dirText = dirText,
                        hasDedicatedWindCol = colWindIdx >= 0,
                        hasDedicatedGustCol = colGustIdx >= 0
                    )

                    if (airTemp != null || surfTemp != null || windTuple.speedMph != null || windTuple.gustMph != null) {
                        val rawMpCell = texts.getOrNull(colMpIdx)
                        val rowTextForMp = "$stationRaw $joinedRow"
                        val mp = rawMpCell?.trim()?.toDoubleOrNull()
                            ?: rawMpCell?.let { WydotConditionParser.extractSingleMilepost(it) }
                            ?: WydotConditionParser.extractSingleMilepost(rowTextForMp)
                            ?: resolveKnownTelemetryMilepost(stationRaw, route)
                            ?: safeTableHeadingCtx.takeIf { it.isNotBlank() }?.let { h ->
                                WydotConditionParser.extractSingleMilepost(h) ?: resolveKnownTelemetryMilepost(h, route)
                            }
                        val detailHref = tr.selectFirst("a[href]")?.let { a ->
                            resolveUrl(a.attr("abs:href").ifBlank { a.attr("href") }, baseUrl, host)
                        } ?: baseUrl

                        sensors += RoadWeatherSensor(
                            stationName = cleanStationName(stationRaw),
                            milepost = mp,
                            airTempF = airTemp,
                            surfaceTempF = surfTemp,
                            surfaceStatus = texts.getOrNull(colStatusIdx)?.takeIf { it.isNotBlank() && it != "-" },
                            windSpeedMph = windTuple.speedMph,
                            windGustMph = windTuple.gustMph,
                            windDirection = windTuple.direction,
                            visibilityText = texts.getOrNull(colVisIdx)?.takeIf { it.isNotBlank() && it != "-" },
                            updatedText = texts.getOrNull(colTimeIdx)?.takeIf { it.isNotBlank() && it != "-" },
                            detailsUrl = detailHref
                        )
                    }
                } else {
                    parseSensorFromFreeText(
                        text = joinedRow,
                        route = route,
                        baseUrl = baseUrl,
                        fallbackStationContext = safeTableHeadingCtx,
                        isRouteScoped = isRouteScoped
                    )?.let { sensors += it }
                }
            }
        }

        // 2. Bloki tekstowe poza tabelami (karty/sekcje RWIS z <br>, <p>, <div>, <li>)
        for (el in workingDoc.select("p, li, div, pre, dd, dt")) {
            if (el.closest("table") != null) continue
            if (el.children().select("p, div, table, ul, ol").isNotEmpty()) continue
            val normalized = normalizeElementTextWithBreaks(el)
            if (normalized.length !in 14..600) continue
            val conflict = if (isRouteScoped) {
                WydotConditionParser.mentionsConflictingPrimaryRoute(normalized, route)
            } else {
                WydotConditionParser.mentionsConflictingRoute(normalized, route)
            }
            if (conflict) continue
            val headingCtx = findNearestHeadingText(el).takeUnless { isMultiLocationHeading(it) }.orEmpty()
            parseSensorFromFreeText(
                text = normalized,
                route = route,
                baseUrl = baseUrl,
                fallbackStationContext = headingCtx,
                isRouteScoped = isRouteScoped
            )?.let { sensors += it }
        }

        return mergeDuplicateSensors(
            sensors.filter {
                it.airTempF != null || it.surfaceTempF != null ||
                    it.windSpeedMph != null || it.windGustMph != null
            }
        )
    }

    private fun parseVerticalKeyValueSensorTable(
        table: Element,
        allRows: List<Element>,
        baseUrl: String,
        host: String,
        route: RoadRoute,
        isRouteScoped: Boolean
    ): List<RoadWeatherSensor> {
        val kvPairs = mutableListOf<Pair<String, String>>()
        val results = mutableListOf<RoadWeatherSensor>()

        var currentStationTitle = table.selectFirst("caption")?.text()?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: findNearestHeadingText(table)
        var currentDetailUrl = baseUrl

        fun flushCurrent() {
            if (kvPairs.isEmpty()) return
            var airTemp: Int? = null
            var surfTemp: Int? = null
            var windSpeed: Int? = null
            var windGust: Int? = null
            var windDir: String? = null
            var surfStatus: String? = null
            var visibility: String? = null
            var updated: String? = null

            for ((rawKey, rawVal) in kvPairs) {
                val k = rawKey.lowercase(Locale.US)
                val v = rawVal.trim()
                if (v.isBlank() || v == "-" || v.equals("n/a", true) || v.equals("missing", true)) continue
                when {
                    (k.contains("surf") || k.contains("pave") || k.contains("road")) &&
                        k.contains("temp") -> {
                        surfTemp = surfTemp ?: extractTemperatureF(v, preferKeyword = null)
                    }
                    k.contains("air") || k.contains("ambient") || (k.contains("temp") && !k.contains("dew")) -> {
                        airTemp = airTemp ?: extractTemperatureF(v, preferKeyword = null)
                    }
                    (k.contains("surf") || k.contains("pave") || k.contains("road")) && k.contains("stat") -> {
                        surfStatus = surfStatus ?: v.take(40)
                    }
                    k.contains("gust") || k.contains("peak") -> {
                        val w = extractWindReading(v, v, v, hasDedicatedWindCol = false, hasDedicatedGustCol = true)
                        windGust = windGust ?: w.gustMph
                        windDir = windDir ?: w.direction
                    }
                    k.contains("wind") && k.contains("dir") || k == "dir" || k == "direction" -> {
                        val w = extractWindReading("", "", v)
                        windDir = windDir ?: w.direction
                    }
                    k.contains("wind") -> {
                        val w = extractWindReading(v, v, v, hasDedicatedWindCol = true, hasDedicatedGustCol = false)
                        windSpeed = windSpeed ?: w.speedMph
                        windGust = windGust ?: w.gustMph
                        windDir = windDir ?: w.direction
                    }
                    k.contains("vis") -> {
                        visibility = visibility ?: v.take(36)
                    }
                    k.contains("update") || k.contains("time") || k.contains("obs") -> {
                        updated = updated ?: v.take(36)
                    }
                }
            }

            if (airTemp != null || surfTemp != null || windSpeed != null || windGust != null) {
                val combinedHeader = "$currentStationTitle ${kvPairs.joinToString(" ") { "${it.first} ${it.second}" }}"
                val conflict = if (isRouteScoped) {
                    WydotConditionParser.mentionsConflictingPrimaryRoute(combinedHeader, route)
                } else {
                    WydotConditionParser.mentionsConflictingRoute(combinedHeader, route)
                }
                if (!conflict) {
                    val mp = WydotConditionParser.extractSingleMilepost(combinedHeader)
                        ?: resolveKnownTelemetryMilepost(combinedHeader, route)
                    val stationName = cleanStationName(
                        currentStationTitle.ifBlank {
                            mp?.let { "Stacja RWIS MM ${it.toInt()}" } ?: "Stacja RWIS ${route.displayName}"
                        }
                    )
                    results += RoadWeatherSensor(
                        stationName = stationName,
                        milepost = mp,
                        airTempF = airTemp,
                        surfaceTempF = surfTemp,
                        surfaceStatus = surfStatus,
                        windSpeedMph = windSpeed,
                        windGustMph = windGust,
                        windDirection = windDir,
                        visibilityText = visibility,
                        updatedText = updated,
                        detailsUrl = currentDetailUrl
                    )
                }
            }
            kvPairs.clear()
        }

        var metricPairCount = 0
        for (tr in allRows) {
            val cells = tr.select("> th, > td").ifEmpty { tr.select("th, td") }
            if (cells.isEmpty()) continue

            if (cells.size == 1 || (cells.size == 2 && cells[0].hasAttr("colspan"))) {
                val heading = cells[0].text().trim()
                if (heading.isNotBlank() && !isMetricLabel(heading)) {
                    flushCurrent()
                    currentStationTitle = heading
                    tr.selectFirst("a[href]")?.let { a ->
                        resolveUrl(a.attr("abs:href").ifBlank { a.attr("href") }, baseUrl, host)?.let {
                            currentDetailUrl = it
                        }
                    }
                }
                continue
            }

            if (cells.size == 2 || cells.size == 4) {
                val pairsInRow = if (cells.size == 2) {
                    listOf(cells[0].text().trim() to cells[1].text().trim())
                } else {
                    listOf(
                        cells[0].text().trim() to cells[1].text().trim(),
                        cells[2].text().trim() to cells[3].text().trim()
                    )
                }
                val anyMetricKey = pairsInRow.any { isMetricLabel(it.first) }
                if (anyMetricKey) {
                    metricPairCount += pairsInRow.count { isMetricLabel(it.first) }
                    kvPairs += pairsInRow.filter { it.first.isNotBlank() && it.second.isNotBlank() }
                } else if (pairsInRow.first().first.equals("station", true) ||
                    pairsInRow.first().first.equals("location", true) ||
                    pairsInRow.first().first.equals("site", true)
                ) {
                    flushCurrent()
                    currentStationTitle = pairsInRow.first().second
                }
            }
        }

        if (metricPairCount < 2) return emptyList()
        flushCurrent()
        return results
    }

    private fun isMetricLabel(rawLabel: String): Boolean {
        val l = rawLabel.lowercase(Locale.US).trim().trimEnd(':')
        if (l.length > 34) return false
        return l.contains("air temp") || l.contains("surface temp") || l.contains("pavement temp") ||
            l.contains("road temp") || l.contains("wind speed") || l.contains("wind avg") ||
            l.contains("wind gust") || l.contains("wind dir") || l.contains("gust") ||
            l.contains("dewpoint") || l.contains("dew point") || l.contains("humidity") ||
            l.contains("surface status") || l.contains("pavement status") || l.contains("visibility") ||
            l == "air" || l == "surface" || l == "wind" || l == "temp" || l == "temperature" ||
            l == "precipitation" || l == "precip"
    }

    fun parseWebcamsFromHtml(
        html: String,
        baseUrl: String,
        host: String,
        route: RoadRoute
    ): ParsedWebcamExtraction {
        val doc = Jsoup.parse(html, baseUrl)
        val pageHeading = listOfNotNull(
            doc.title().takeIf { it.isNotBlank() },
            doc.select("h1, h2").firstOrNull()?.text()?.trim()?.takeIf { it.isNotBlank() }
        ).distinct().joinToString(" • ")

        val workingDoc = doc.clone()
        workingDoc.select("script, style, noscript, nav, footer").remove()

        val webcams = mutableListOf<RoadWebcam>()
        val followUpUrls = mutableListOf<String>()
        val routeCodes = route.wydotRouteCodes.map { it.lowercase(Locale.US) }
        val isRouteScoped = isRouteScopedUrl(baseUrl, route) ||
            WydotConditionParser.mentionsRoute(pageHeading, route) ||
            (baseUrl.contains("webcam", ignoreCase = true) && matchesAnyRouteSignal(pageHeading, baseUrl, route))

        val distinctCamImgUrlsOnPage = workingDoc.select("img[src], img[data-src], img[data-original], video[poster]")
            .mapNotNull { img ->
                val rawSrc = extractRawImgSrc(img)
                resolveUrl(rawSrc, baseUrl, host)?.takeIf { looksLikeWebcamImageUrl(it, fromImgTag = true) }
            }
            .distinct()
        val pageLooksMultiLocation = distinctCamImgUrlsOnPage.size > 4 || isMultiLocationHeading(pageHeading)
        val safePageHeading = pageHeading.takeUnless { pageLooksMultiLocation }.orEmpty()

        val consumedLinkKeys = mutableSetOf<String>()

        // 1. Bezpośrednie obrazy kamer <img src="...">, lazy <img data-src/data-original> oraz <video poster>
        for (img in workingDoc.select("img[src], img[data-src], img[data-original], video[poster]")) {
            val rawSrc = extractRawImgSrc(img)
            val resolvedImg = resolveUrl(rawSrc, baseUrl, host) ?: continue
            if (!WydotConstants.isWyomingSiteUrl(resolvedImg)) continue
            if (!looksLikeWebcamImageUrl(resolvedImg, fromImgTag = true)) continue

            val parentLink = img.closest("a[href]")
            val parentHref = parentLink?.let { a ->
                resolveUrl(a.attr("abs:href").ifBlank { a.attr("href") }, baseUrl, host)
            }?.takeIf { WydotConstants.isWyomingSiteUrl(it) }
            val fullImageHref = parentHref?.takeIf {
                elementOwnsSingleWebcam(parentLink, baseUrl, host) &&
                    looksLikeWebcamImageUrl(it, fromImgTag = false)
            }
            val finalImgUrl = fullImageHref ?: resolvedImg
            if (fullImageHref != null) {
                consumedLinkKeys += canonicalWebcamImageKey(fullImageHref)
            }
            consumedLinkKeys += canonicalWebcamImageKey(resolvedImg)

            val altText = img.attr("alt").ifBlank { img.attr("title") }.trim()
            val linkText = img.closest("a")
                ?.takeIf { elementOwnsSingleWebcam(it, baseUrl, host) }
                ?.text()?.trim().orEmpty()
            val cellText = img.closest("td, th, li, figure")
                ?.takeIf { elementOwnsSingleWebcam(it, baseUrl, host) }
                ?.text()?.trim()?.take(220).orEmpty()
            val rowOrDivText = img.closest("tr, div, p")
                ?.takeIf { elementOwnsSingleWebcam(it, baseUrl, host) && it.text().length <= 260 }
                ?.text()?.trim().orEmpty()
            val rawHeading = findNearestHeadingText(img)
            val safeHeadingText = rawHeading.takeUnless { isMultiLocationHeading(it) }.orEmpty()
            val urlHints = extractCameraUrlHints(finalImgUrl)

            val ownSignals = listOf(altText, linkText, cellText, rowOrDivText, urlHints)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" | ")

            val fullContext = listOf(ownSignals, safeHeadingText, safePageHeading)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" | ")

            val conflictCheckText = ownSignals.ifBlank { fullContext }
            val conflict = if (isRouteScoped) {
                WydotConditionParser.mentionsConflictingPrimaryRoute(conflictCheckText, route)
            } else {
                WydotConditionParser.mentionsConflictingRoute(conflictCheckText, route)
            }
            if (conflict) continue

            if (!isRouteScoped && !matchesAnyRouteSignal("$fullContext $pageHeading", finalImgUrl, route)) {
                continue
            }

            val mp = WydotConditionParser.extractSingleMilepost(altText)
                ?: WydotConditionParser.extractSingleMilepost(linkText)
                ?: WydotConditionParser.extractSingleMilepost(cellText)
                ?: WydotConditionParser.extractSingleMilepost(rowOrDivText)
                ?: extractMilepostFromUrlHints(finalImgUrl)
                ?: resolveKnownTelemetryMilepost(ownSignals, route)
                ?: safeHeadingText.takeIf { it.isNotBlank() }?.let {
                    WydotConditionParser.extractSingleMilepost(it) ?: resolveKnownTelemetryMilepost(it, route)
                }
                ?: safePageHeading.takeIf { it.isNotBlank() }?.let {
                    WydotConditionParser.extractSingleMilepost(it) ?: resolveKnownTelemetryMilepost(it, route)
                }

            val title = buildCameraTitle(
                altText = altText,
                preferredText = linkText.ifBlank { cellText }.ifBlank { rowOrDivText }.ifBlank { safeHeadingText },
                fallbackText = safePageHeading,
                imageUrl = finalImgUrl
            )
            val dir = extractDirectionFromTitle("$altText $linkText $cellText $rowOrDivText $safeHeadingText $finalImgUrl")
            val linkPage = parentHref?.takeUnless { looksLikeWebcamImageUrl(it, fromImgTag = false) } ?: baseUrl

            val canonicalKey = canonicalWebcamImageKey(finalImgUrl)
            webcams += RoadWebcam(
                id = "cam_${canonicalKey.hashCode().toUInt()}",
                title = title,
                directionLabel = dir,
                milepost = mp,
                imageUrl = finalImgUrl,
                pageUrl = linkPage
            )
        }

        // 2. Linki do podstron kamer i bezpośrednich zdjęć (a[href], area[href])
        for (a in workingDoc.select("a[href], area[href]")) {
            val rawHref = a.attr("abs:href").ifBlank { a.attr("href") }
            val href = resolveUrl(rawHref, baseUrl, host) ?: continue
            val lowerHref = href.lowercase(Locale.US)
            val pathOnly = lowerHref.substringBefore('?').substringBefore('#')

            val linkText = (a.text() + " " + a.attr("alt") + " " + a.attr("title")).trim()
            val rowContext = a.closest("td, th, li, p, tr, div")
                ?.takeIf { elementOwnsSingleWebcam(it, baseUrl, host) && it.text().length <= 260 }
                ?.text()?.trim().orEmpty()
            val rawHeading = findNearestHeadingText(a)
            val safeHeadingText = rawHeading.takeUnless { isMultiLocationHeading(it) }.orEmpty()
            val combined = listOf(linkText, rowContext, safeHeadingText, safePageHeading, lowerHref)
                .filter { it.isNotBlank() }
                .joinToString(" ")

            val conflictText = "$linkText $rowContext $lowerHref"
            val conflict = if (isRouteScoped) {
                WydotConditionParser.mentionsConflictingPrimaryRoute(conflictText, route)
            } else {
                WydotConditionParser.mentionsConflictingRoute(conflictText, route)
            }
            if (conflict) continue

            if (looksLikeWebcamImageUrl(href, fromImgTag = false)) {
                if (!WydotConstants.isWyomingSiteUrl(href)) continue
                val hrefKey = canonicalWebcamImageKey(href)
                if (hrefKey in consumedLinkKeys) continue
                if (!isRouteScoped && !matchesAnyRouteSignal("$combined $pageHeading", href, route)) continue
                val urlHints = extractCameraUrlHints(href)
                val ownSignals = "$linkText $rowContext $urlHints"
                val mp = WydotConditionParser.extractSingleMilepost(linkText)
                    ?: WydotConditionParser.extractSingleMilepost(rowContext)
                    ?: extractMilepostFromUrlHints(href)
                    ?: resolveKnownTelemetryMilepost(ownSignals, route)
                    ?: safeHeadingText.takeIf { it.isNotBlank() }?.let {
                        WydotConditionParser.extractSingleMilepost(it) ?: resolveKnownTelemetryMilepost(it, route)
                    }
                    ?: safePageHeading.takeIf { it.isNotBlank() }?.let {
                        WydotConditionParser.extractSingleMilepost(it) ?: resolveKnownTelemetryMilepost(it, route)
                    }
                val title = buildCameraTitle(
                    altText = linkText,
                    preferredText = rowContext.ifBlank { safeHeadingText },
                    fallbackText = safePageHeading,
                    imageUrl = href
                )
                consumedLinkKeys += hrefKey
                webcams += RoadWebcam(
                    id = "cam_${hrefKey.hashCode().toUInt()}",
                    title = title,
                    directionLabel = extractDirectionFromTitle("$linkText $rowContext $safeHeadingText $href"),
                    milepost = mp,
                    imageUrl = href,
                    pageUrl = baseUrl
                )
            } else {
                val isNavGarbage = lowerHref.contains("routesresults") ||
                    lowerHref.contains("wl.weather") ||
                    lowerHref.contains("privacy") ||
                    lowerHref.contains("disclaimer") ||
                    lowerHref.contains("mailto:") ||
                    lowerHref.endsWith("/index.html")
                val looksLikeCameraPage = !isNavGarbage && (
                    lowerHref.contains("web-cam") || lowerHref.contains("webcam") ||
                        lowerHref.contains("webcamera") || lowerHref.contains("camera") ||
                        lowerHref.contains("wrr.cam") || lowerHref.contains("wrr.viewwebcam") ||
                        lowerHref.contains("viewcam") || lowerHref.contains("camerasbyshield") ||
                        (baseUrl.contains("webcam", ignoreCase = true) && pathOnly.endsWith(".html"))
                    )
                if (looksLikeCameraPage) {
                    val targetCheck = "$linkText $rowContext $lowerHref $pageHeading"
                    val matchesTarget = routeCodes.any { targetCheck.lowercase(Locale.US).replace("-", "").contains(it) } ||
                        WyomingCorridorCatalog.segmentsForRoute(route).any { ref ->
                            val cl = targetCheck.lowercase(Locale.US)
                            ref.keywords.any { kw -> Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(cl) }
                        } ||
                        WydotConditionParser.extractSingleMilepost("$linkText $rowContext") != null ||
                        isRouteScoped
                    if (matchesTarget && WydotConstants.isWyomingSiteUrl(href)) {
                        followUpUrls += href
                    }
                }
            }
        }

        // 2b. Selektor trasy / kamery (<select name="SelectedRoute"> lub opcje z adresami URL)
        for (selectEl in doc.select("select")) {
            val selectName = selectEl.attr("name").lowercase(Locale.US)
            val formAction = selectEl.closest("form")?.attr("action")?.trim().orEmpty()
            val targetPath = when {
                formAction.isNotBlank() -> resolveUrl(formAction, baseUrl, host) ?: baseUrl.substringBefore("?")
                else -> baseUrl.substringBefore("?")
            }
            val paramName = selectEl.attr("name").ifBlank { "SelectedRoute" }
            val normalizedTargets = routeCodes.map { it.replace("-", "").replace(" ", "") }
            val isRouteSelector = selectName.contains("selectedroute") || selectName.contains("route")

            for (opt in selectEl.select("option")) {
                val rawVal = opt.attr("value").trim()
                if (rawVal.isBlank()) continue
                val normVal = rawVal.lowercase(Locale.US).replace("-", "").replace(" ", "")
                val normText = opt.text().lowercase(Locale.US).replace("-", "").replace(" ", "")
                if (isRouteSelector) {
                    if (normalizedTargets.any { normVal == it || normVal.startsWith(it) || normText.startsWith(it) }) {
                        val encoded = URLEncoder.encode(rawVal, "UTF-8")
                        val sep = if (targetPath.contains("?")) "&" else "?"
                        val candidateUrl = "$targetPath$sep$paramName=$encoded"
                        if (WydotConstants.isWyomingSiteUrl(candidateUrl)) {
                            followUpUrls += candidateUrl
                        }
                    }
                } else if (rawVal.contains(".html", ignoreCase = true) ||
                    rawVal.contains("wrr.", ignoreCase = true) ||
                    rawVal.contains("web-cam", ignoreCase = true)
                ) {
                    val resolvedOpt = resolveUrl(rawVal, baseUrl, host)
                        ?.takeIf { WydotConstants.isWyomingSiteUrl(it) }
                        ?: continue
                    val optCombined = "${opt.text()} $resolvedOpt"
                    if (!WydotConditionParser.mentionsConflictingPrimaryRoute(optCombined, route) &&
                        (isRouteScoped || matchesAnyRouteSignal(optCombined, resolvedOpt, route))
                    ) {
                        if (looksLikeWebcamImageUrl(resolvedOpt, fromImgTag = false)) {
                            val optHints = extractCameraUrlHints(resolvedOpt)
                            val optMp = WydotConditionParser.extractSingleMilepost(optCombined)
                                ?: extractMilepostFromUrlHints(resolvedOpt)
                                ?: resolveKnownTelemetryMilepost("${opt.text()} $optHints", route)
                            val optKey = canonicalWebcamImageKey(resolvedOpt)
                            webcams += RoadWebcam(
                                id = "cam_${optKey.hashCode().toUInt()}",
                                title = opt.text().trim().ifBlank { buildCameraTitle("", "", "", resolvedOpt) },
                                directionLabel = extractDirectionFromTitle(optCombined),
                                milepost = optMp,
                                imageUrl = resolvedOpt,
                                pageUrl = baseUrl
                            )
                        } else {
                            followUpUrls += resolvedOpt
                        }
                    }
                }
            }
        }

        // 3. Bezpośrednie linki do /web-cam/cache lub obrazów kamer w <script>, onclick oraz atrybutach HTML
        val alreadyExtractedKeys = webcams.mapTo(mutableSetOf()) { canonicalWebcamImageKey(it.imageUrl) }
        alreadyExtractedKeys.addAll(consumedLinkKeys)
        val jsImageRegex = Regex(
            """["']((?:https?://[^"'\s<>]+|/?[A-Za-z0-9_./?&=%-]*web-cam/cache\?[^"'\s<>]+|/?[A-Za-z0-9_./-]*(?:WebCameras|webcams|web-cam)/[^"'\s<>]+\.(?:jpg|jpeg|png|webp)))["']""",
            RegexOption.IGNORE_CASE
        )
        for (match in jsImageRegex.findAll(html)) {
            val rawUrl = match.groupValues.getOrNull(1) ?: continue
            val resolvedImg = resolveUrl(rawUrl, baseUrl, host) ?: continue
            if (!WydotConstants.isWyomingSiteUrl(resolvedImg)) continue
            val imgKey = canonicalWebcamImageKey(resolvedImg)
            if (imgKey in alreadyExtractedKeys) continue
            if (!looksLikeWebcamImageUrl(resolvedImg, fromImgTag = true)) continue

            // Zacieśniamy kontekst do bieżącego elementu/instrukcji JS bez przechodzenia przez znaczniki sąsiednich kamer
            val rawBefore = html.substring((match.range.first - 100).coerceAtLeast(0), match.range.first)
                .substringAfterLast("<tr")
                .substringAfterLast("<td")
                .substringAfterLast("<div")
                .substringAfterLast(';')
                .substringAfterLast('\n')
            val rawAfter = html.substring(match.range.last + 1, (match.range.last + 100).coerceAtMost(html.length))
                .substringBefore("</tr>")
                .substringBefore("</td>")
                .substringBefore("</div>")
                .substringBefore(';')
                .substringBefore('\n')
            val isolatedSnippet = Jsoup.parse("$rawBefore $rawAfter").text().trim()
                .takeIf { it.length in 3..140 }
                .orEmpty()
            val urlHints = extractCameraUrlHints(resolvedImg)
            val combinedCtx = listOf(isolatedSnippet, urlHints, safePageHeading)
                .filter { it.isNotBlank() }
                .joinToString(" ")

            if (WydotConditionParser.mentionsConflictingPrimaryRoute(combinedCtx, route)) continue
            if (!isRouteScoped && !matchesAnyRouteSignal("$combinedCtx $pageHeading", resolvedImg, route)) continue

            val mp = WydotConditionParser.extractSingleMilepost(isolatedSnippet)
                ?: extractMilepostFromUrlHints(resolvedImg)
                ?: resolveKnownTelemetryMilepost("$isolatedSnippet $urlHints", route)
                ?: safePageHeading.takeIf { it.isNotBlank() }?.let {
                    WydotConditionParser.extractSingleMilepost(it) ?: resolveKnownTelemetryMilepost(it, route)
                }
            val title = buildCameraTitle(
                altText = "",
                preferredText = safePageHeading,
                fallbackText = isolatedSnippet,
                imageUrl = resolvedImg
            )
            alreadyExtractedKeys += imgKey
            webcams += RoadWebcam(
                id = "cam_${imgKey.hashCode().toUInt()}",
                title = title,
                directionLabel = extractDirectionFromTitle("$combinedCtx $resolvedImg"),
                milepost = mp,
                imageUrl = resolvedImg,
                pageUrl = baseUrl
            )
        }

        return ParsedWebcamExtraction(
            webcams = mergeDuplicateWebcams(webcams),
            followUpCameraPageUrls = followUpUrls.distinct().filter { it != baseUrl }
        )
    }

    private fun parseSensorFromFreeText(
        text: String,
        route: RoadRoute,
        baseUrl: String,
        fallbackStationContext: String = "",
        isRouteScoped: Boolean = false
    ): RoadWeatherSensor? {
        if (!hasNumericWeatherReading(text)) return null
        val lower = text.lowercase(Locale.US)
        if (lower.contains("speed limit") || lower.contains("vsl ")) return null

        val hasSensorCue = lower.contains("air temp") || lower.contains("surface temp") ||
            lower.contains("pavement temp") || lower.contains("road temp") ||
            lower.contains("rwis") || lower.contains("dewpoint") || lower.contains("humidity") ||
            lower.contains("wind avg") || lower.contains("wind speed") || lower.contains("wind:") ||
            lower.contains("temp:") ||
            ((lower.contains("°f") || lower.contains("°c")) && (lower.contains("temp") || lower.contains("wind") || lower.contains("gust"))) ||
            (lower.contains("temp") && (lower.contains("wind") || lower.contains("gust")))
        if (!hasSensorCue) return null

        val airTemp = extractTemperatureF(text, preferKeyword = "air")
        val surfTemp = extractTemperatureF(text, preferKeyword = "surface")
        val windTuple = extractWindReading(text, text, text)
        if (airTemp == null && surfTemp == null && windTuple.speedMph == null && windTuple.gustMph == null) {
            return null
        }

        val combinedText = "$text $fallbackStationContext"
        val conflict = if (isRouteScoped) {
            WydotConditionParser.mentionsConflictingPrimaryRoute(combinedText, route)
        } else {
            WydotConditionParser.mentionsConflictingRoute(combinedText, route)
        }
        if (conflict) return null

        val mp = WydotConditionParser.extractSingleMilepost(text)
            ?: resolveKnownTelemetryMilepost(text, route)
            ?: fallbackStationContext.takeIf { it.isNotBlank() && !isMultiLocationHeading(it) }?.let { h ->
                WydotConditionParser.extractSingleMilepost(h) ?: resolveKnownTelemetryMilepost(h, route)
            }
        val stationGuess = text.substringBefore("|")
            .substringBefore("•")
            .substringBefore("Air")
            .substringBefore("Surface")
            .substringBefore("Road Temp")
            .substringBefore("Wind")
            .trim()
            .takeIf { it.length >= 4 && !isMetricLabel(it) }
            ?: fallbackStationContext.takeIf { it.length >= 4 }
            ?: mp?.let { "Stacja RWIS MM ${it.toInt()}" }
            ?: "Stacja RWIS ${route.displayName}"

        return RoadWeatherSensor(
            stationName = cleanStationName(stationGuess),
            milepost = mp,
            airTempF = airTemp,
            surfaceTempF = surfTemp,
            surfaceStatus = null,
            windSpeedMph = windTuple.speedMph,
            windGustMph = windTuple.gustMph,
            windDirection = windTuple.direction,
            visibilityText = null,
            updatedText = null,
            detailsUrl = baseUrl
        )
    }

    private fun isRouteScopedUrl(url: String, route: RoadRoute): Boolean {
        val lower = url.lowercase(Locale.US).replace("-", "")
        if (lower.contains("selectedroute=")) return true
        return route.wydotRouteCodes.any { code ->
            lower.contains(code.lowercase(Locale.US).replace("-", ""))
        }
    }

    private fun matchesAnyRouteSignal(context: String, imageUrl: String, route: RoadRoute): Boolean {
        if (WydotConditionParser.mentionsRoute(context, route)) return true
        if (WydotConditionParser.extractSingleMilepost(context) != null) return true
        val lower = "$context $imageUrl".lowercase(Locale.US)
        if (route.wydotRouteCodes.any { lower.replace("-", "").contains(it.lowercase(Locale.US)) }) return true
        return WyomingCorridorCatalog.segmentsForRoute(route).any { ref ->
            ref.keywords.any { kw -> Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(lower) }
        }
    }

    private fun findNearestHeadingText(el: Element): String {
        var cur: Element? = el
        var steps = 0
        while (cur != null && steps < 6) {
            var prev = cur.previousElementSibling()
            var prevChecks = 0
            while (prev != null && prevChecks < 3) {
                val tag = prev.tagName().lowercase(Locale.US)
                if (tag in setOf("h1", "h2", "h3", "h4", "h5", "caption", "strong", "b", "legend")) {
                    val t = prev.text().trim()
                    if (t.length in 3..90) return t
                }
                prev.selectFirst("h1, h2, h3, h4, h5")?.text()?.trim()?.takeIf { it.length in 3..90 }?.let {
                    return it
                }
                prev = prev.previousElementSibling()
                prevChecks++
            }
            cur = cur.parent()
            steps++
        }
        return ""
    }

    private data class WindReading(
        val speedMph: Int?,
        val gustMph: Int?,
        val direction: String?
    )

    private fun extractWindReading(
        windText: String,
        gustText: String,
        dirText: String,
        hasDedicatedWindCol: Boolean = false,
        hasDedicatedGustCol: Boolean = false
    ): WindReading {
        val gustMatch = Regex("""(?:gusts?|peak)\D{0,10}(\d{1,3})\s*(?:mph)?\b""", RegexOption.IGNORE_CASE)
            .find(gustText)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?.takeIf { it in 0..160 }
            ?: if (hasDedicatedGustCol) {
                Regex("""\b(\d{1,3})\s*(?:mph)?\b""", RegexOption.IGNORE_CASE)
                    .find(gustText)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    ?.takeIf { it in 0..160 }
            } else null

        val speedMatch = Regex("""(?:wind(?:\s*speed|\s*avg)?|avg)\D{0,16}(\d{1,3})\s*(?:mph)?\b""", RegexOption.IGNORE_CASE)
            .find(windText)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?.takeIf { it in 0..150 }
            ?: if (hasDedicatedWindCol) {
                Regex("""\b(\d{1,3})\s*(?:mph)?\b""", RegexOption.IGNORE_CASE)
                    .find(windText)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    ?.takeIf { it in 0..150 }
            } else {
                Regex("""\b(\d{1,3})\s*mph\b""", RegexOption.IGNORE_CASE)
                    .find(windText)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    ?.takeIf { it in 0..150 }
            }

        val dir = Regex("""\b(NNE|NNW|SSE|SSW|ENE|ESE|WNW|WSW|NE|NW|SE|SW|N|S|E|W)\b""")
            .find(dirText)?.groupValues?.getOrNull(1)

        return WindReading(speedMph = speedMatch, gustMph = gustMatch, direction = dir)
    }

    private fun extractTemperatureF(text: String, preferKeyword: String?): Int? {
        if (preferKeyword != null) {
            val kwPattern = when (preferKeyword) {
                "air" -> """(?:air(?:\s*temp(?:erature)?)?|ambient)(?:(?!-\d)\D){0,14}(-?\d{1,3}(?:\.\d+)?)\s*°?\s*([FC])?\b"""
                else -> """(?:surface(?:\s*temp(?:erature)?)?|pavement(?:\s*temp)?|road\s*temp)(?:(?!-\d)\D){0,14}(-?\d{1,3}(?:\.\d+)?)\s*°?\s*([FC])?\b"""
            }
            val match = Regex(kwPattern, RegexOption.IGNORE_CASE).find(text)
            if (match != null) {
                return normalizeTempToF(match.groupValues[1], match.groupValues.getOrNull(2))
            }
            return null
        }

        val generic = Regex("""(-?\d{1,3}(?:\.\d+)?)\s*°?\s*([FC])?\b""", RegexOption.IGNORE_CASE).find(text)
            ?: return null
        return normalizeTempToF(generic.groupValues[1], generic.groupValues.getOrNull(2))
    }

    private fun normalizeTempToF(numStr: String, unit: String?): Int? {
        val value = numStr.toDoubleOrNull() ?: return null
        val tempF = if (unit.equals("C", ignoreCase = true)) {
            (value * 9.0 / 5.0 + 32.0).roundToInt()
        } else {
            value.roundToInt()
        }
        return tempF.takeIf { it in -60..145 }
    }

    private fun hasNumericWeatherReading(text: String): Boolean {
        return Regex("""-?\d{1,3}\s*(?:°|mph|f\b|c\b)""", RegexOption.IGNORE_CASE).containsMatchIn(text)
    }

    private fun looksLikeWebcamImageUrl(url: String, fromImgTag: Boolean): Boolean {
        val lower = url.lowercase(Locale.US)
        val pathOnly = lower.substringBefore('?').substringBefore('#')
        val fileName = pathOnly.substringAfterLast('/')
        if (pathOnly.endsWith(".html") || pathOnly.endsWith(".htm") ||
            pathOnly.endsWith(".php") || pathOnly.endsWith(".asp") ||
            pathOnly.endsWith(".aspx") || pathOnly.endsWith(".jsp")
        ) {
            return false
        }
        if (!fromImgTag && (lower.contains("wrr.cam") || lower.contains("wrr.route") ||
                lower.contains("wrr.viewwebcam") || lower.contains("wl.weather"))
        ) {
            return false
        }
        val statusIconNames = setOf(
            "dry.png", "dry.gif", "wet.png", "wet.gif", "slick.png", "slick.gif",
            "closed.png", "closed.gif", "snow.png", "snow.gif", "ice.png", "ice.gif",
            "black_ice.png", "black_ice.gif", "clear.png", "clear.gif"
        )
        if (lower.contains("logo") || lower.contains("banner") || lower.contains("icon") ||
            lower.contains("shield") || lower.contains("spacer") || lower.contains("bullet") ||
            lower.contains("legend") || lower.contains("favicon") || lower.contains("button") ||
            pathOnly.endsWith(".svg") || pathOnly.endsWith(".gif") ||
            fileName in statusIconNames
        ) {
            return false
        }
        if (pathOnly.endsWith(".jpg") || pathOnly.endsWith(".jpeg") || pathOnly.endsWith(".webp") ||
            lower.contains("web-cam/cache") || lower.contains("camimg") ||
            lower.contains("webcam") || lower.contains("wrr.camimg")
        ) {
            return true
        }
        if (pathOnly.endsWith(".png") && (lower.contains("cam") || lower.contains("view") || lower.contains("img"))) {
            return true
        }
        return fromImgTag && (
            lower.contains("web-cam") || lower.contains("webcam") ||
                lower.contains("camera") || lower.contains("wrr.cam") || lower.contains("wrr.viewwebcam")
            )
    }

    private fun buildCameraTitle(
        altText: String,
        preferredText: String,
        fallbackText: String,
        imageUrl: String
    ): String {
        val ignoredLabels = setOf("camera", "webcam", "image", "photo", "click to enlarge", "enlarge", "view")
        val cleanAlt = altText.takeUnless {
            it.length < 4 || it.lowercase(Locale.US) in ignoredLabels
        }
        val cleanPreferred = preferredText.takeIf {
            it.length in 4..84 && it.lowercase(Locale.US) !in ignoredLabels
        }
        val cleanFallback = fallbackText.takeIf {
            it.length in 4..84 && it.lowercase(Locale.US) !in ignoredLabels
        }
        val queryRef = imageUrl.substringAfter("ref=", "").substringBefore('&')
            .takeIf { it.isNotBlank() && it.length >= 3 }
        val fileStem = imageUrl.substringAfterLast('/').substringBefore('?').substringBeforeLast('.')
        val fromUrl = (queryRef ?: fileStem).replace('_', ' ').replace('-', ' ').trim()
        val candidate = cleanAlt
            ?: cleanPreferred
            ?: cleanFallback
            ?: fromUrl
        return candidate.replace(Regex("""\s+"""), " ").trim().take(72).ifBlank { "Kamera WYDOT" }
    }

    private fun extractDirectionFromTitle(text: String): String? {
        val lower = text.lowercase(Locale.US)
        return when {
            lower.contains("eastbound") || lower.contains("looking east") || lower.contains("view east") ||
                Regex("""\b_eb\b|\beb_\b|_eb_|_e\.jpg""").containsMatchIn(lower) -> "Widok na wschód (EB)"
            lower.contains("westbound") || lower.contains("looking west") || lower.contains("view west") ||
                Regex("""\b_wb\b|\bwb_\b|_wb_|_w\.jpg""").containsMatchIn(lower) -> "Widok na zachód (WB)"
            lower.contains("northbound") || lower.contains("looking north") || lower.contains("view north") -> "Widok na północ (NB)"
            lower.contains("southbound") || lower.contains("looking south") || lower.contains("view south") -> "Widok na południe (SB)"
            lower.contains("gate") -> "Widok na bramki (Gate)"
            else -> null
        }
    }

    private fun cleanStationName(raw: String): String {
        return raw.replace(Regex("""\s+"""), " ").trim().take(64).ifBlank { "Stacja RWIS" }
    }

    private fun normalizeElementTextWithBreaks(el: Element): String {
        val clone = el.clone()
        clone.select("br").after(" | ")
        return clone.text().replace(Regex("""\s+"""), " ").trim()
    }

    private fun resolveUrl(raw: String, baseUrl: String, host: String): String? {
        return WydotConstants.resolveUrl(raw = raw, baseUrl = baseUrl, fallbackHost = host)
    }

    private fun extractHost(url: String): String {
        val slash = url.indexOf('/', startIndex = 8)
        return if (slash > 0) url.substring(0, slash) else url.trimEnd('/')
    }

    fun matchSensorToReference(
        sensor: RoadWeatherSensor,
        ref: WyomingCorridorCatalog.CorridorReference
    ): Boolean {
        if (WydotConditionParser.mentionsConflictingPrimaryRoute(sensor.stationName, ref.route)) return false
        val mp = effectiveSensorMilepost(sensor, ref.route)
        if (mp != null) {
            return mp in (ref.mileStart - 0.5)..(ref.mileEnd + 0.5)
        }
        val lower = sensor.stationName.lowercase(Locale.US)
        return ref.keywords.any { kw ->
            !kw.startsWith("exit ") && Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(lower)
        }
    }

    fun matchWebcamToReference(
        webcam: RoadWebcam,
        ref: WyomingCorridorCatalog.CorridorReference
    ): Boolean {
        if (WydotConditionParser.mentionsConflictingPrimaryRoute(webcam.title, ref.route)) return false
        val ownMeta = "${webcam.title} ${extractCameraUrlHints(webcam.imageUrl)}"
        val mp = effectiveWebcamMilepost(webcam, ref.route)
        if (mp != null) {
            return mp in (ref.mileStart - 0.5)..(ref.mileEnd + 0.5)
        }
        val lower = ownMeta.lowercase(Locale.US)
        return ref.keywords.any { kw ->
            !kw.startsWith("exit ") && Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(lower)
        }
    }

    fun effectiveWebcamMilepost(webcam: RoadWebcam, route: RoadRoute): Double? {
        return webcam.milepost
            ?: extractMilepostFromUrlHints(webcam.imageUrl)
            ?: resolveKnownTelemetryMilepost("${webcam.title} ${extractCameraUrlHints(webcam.imageUrl)}", route)
    }

    fun effectiveSensorMilepost(sensor: RoadWeatherSensor, route: RoadRoute): Double? {
        return sensor.milepost ?: resolveKnownTelemetryMilepost(sensor.stationName, route)
    }

    fun matchDistanceFallback(
        mp: Double?,
        ref: WyomingCorridorCatalog.CorridorReference,
        isLastSegment: Boolean = false
    ): Double {
        if (mp == null) return Double.MAX_VALUE
        val strictlyContained = if (isLastSegment) {
            mp >= ref.mileStart && mp <= ref.mileEnd
        } else {
            mp >= ref.mileStart && mp < ref.mileEnd
        }
        if (strictlyContained) {
            return 0.0
        }
        if (mp == ref.mileEnd) {
            return 0.5
        }
        val edgeDist = minOf(abs(mp - ref.mileStart), abs(mp - ref.mileEnd))
        return 10.0 + edgeDist
    }

    fun canonicalWebcamImageKey(imageUrl: String): String {
        val normalized = WydotConstants.normalizeWyoroadUrl(imageUrl).trim()
        val parsed = runCatching { URI(normalized) }.getOrNull()
        val rawHost = (parsed?.host ?: normalized.substringAfter("://", "").substringBefore('/'))
            .lowercase(Locale.US)
            .removePrefix("www.")
        val rawPath = (parsed?.rawPath ?: normalized.substringAfter("://", "")
            .substringAfter('/', "")
            .substringBefore('?')
            .substringBefore('#'))
            .lowercase(Locale.US)
        val cleanPath = rawPath
            .replace(Regex("""/+"""), "/")
            .replace(Regex("""/(?:thumbs?|thumbnails?|small|medium|large|full)/"""), "/")
            .replace(Regex("""(?:[_-](?:thumb|thumbnail|small|sm|med|medium|lg|large|full))(?=\.(?:jpg|jpeg|png|webp)$)"""), "")
            .replace(Regex("""\.jpeg$"""), ".jpg")
            .trimEnd('/')

        val rawQuery = parsed?.rawQuery ?: normalized.substringAfter('?', "").substringBefore('#')
        val volatileParams = setOf(
            "t", "ts", "time", "timestamp", "rand", "rnd", "cb", "cache",
            "nocache", "_", "v", "ver", "version", "w", "h", "width",
            "height", "size", "quality", "token", "seq", "refresh"
        )
        val keptQuery = rawQuery.split('&')
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .filterNot { param ->
                val eqIdx = param.indexOf('=')
                if (eqIdx < 0) {
                    param.all { ch -> ch.isDigit() }
                } else {
                    param.substring(0, eqIdx).lowercase(Locale.US) in volatileParams
                }
            }
            .map { it.lowercase(Locale.US) }
            .sorted()
            .joinToString("&")

        return if (keptQuery.isEmpty()) "$rawHost$cleanPath" else "$rawHost$cleanPath?$keptQuery"
    }

    private fun isThumbnailWebcamUrl(imageUrl: String): Boolean {
        val lower = imageUrl.lowercase(Locale.US)
        return Regex("""/(?:thumbs?|thumbnails?|small|sm)/""").containsMatchIn(lower) ||
            Regex("""[_-](?:thumb|thumbnail|small|sm)(?:\.(?:jpg|jpeg|png|webp)|\b)""").containsMatchIn(lower)
    }

    private fun normalizedWebcamUrlStemKey(cam: RoadWebcam): String {
        val hints = extractCameraUrlHints(cam.imageUrl).lowercase(Locale.US)
        val noiseWords = setOf(
            "cam", "camera", "webcam", "web", "cache", "camimg", "viewwebcam", "wrr",
            "thumb", "thumbs", "thumbnail", "small", "sm", "med", "medium", "lg", "large", "full",
            "view", "img", "image", "pic", "photo", "i80", "i25", "i90"
        )
        val rawTokens = hints.split(Regex("""[^a-z0-9]+"""))
            .filter { it.isNotBlank() && it !in noiseWords }
        if (rawTokens.none { token -> token.count { it in 'a'..'z' } >= 4 }) return ""

        val normalizedTokens = rawTokens.map { token ->
            when (token) {
                "east", "eastbound" -> "eb"
                "west", "westbound" -> "wb"
                "north", "northbound" -> "nb"
                "south", "southbound" -> "sb"
                else -> token
            }
        }

        val dirSource = cam.directionLabel ?: extractDirectionFromTitle(hints)
        val explicitDir = when {
            dirSource == null -> null
            dirSource.contains("EB", ignoreCase = true) -> "eb"
            dirSource.contains("WB", ignoreCase = true) -> "wb"
            dirSource.contains("NB", ignoreCase = true) -> "nb"
            dirSource.contains("SB", ignoreCase = true) -> "sb"
            dirSource.contains("Gate", ignoreCase = true) -> "gate"
            else -> null
        }
        val effectiveDir = explicitDir
            ?: normalizedTokens.lastOrNull()?.takeIf { it in setOf("eb", "wb", "nb", "sb", "gate") }
            ?: ""

        return "${normalizedTokens.joinToString(" ")}|$effectiveDir"
    }

    fun mergeDuplicateWebcams(raw: List<RoadWebcam>): List<RoadWebcam> {
        if (raw.size <= 1) return raw
        val genericTitles = setOf("kamera wydot", "camera", "webcam", "image", "photo")

        fun pickBestFromGroup(group: List<RoadWebcam>): RoadWebcam {
            val scored = group.sortedByDescending { cam ->
                var score = 0
                if (!isThumbnailWebcamUrl(cam.imageUrl)) score += 6
                if (cam.milepost != null) score += 10
                if (cam.title.lowercase(Locale.US) !in genericTitles && cam.title.length in 5..72) score += 5
                if (!cam.directionLabel.isNullOrBlank()) score += 4
                if (cam.imageUrl.contains("/WebCameras/", ignoreCase = true)) score += 2
                val pageL = cam.pageUrl.orEmpty().lowercase(Locale.US)
                if (pageL.contains("viewwebcam") || pageL.contains("wrr.cam=")) score += 2
                if (cam.imageUrl.lowercase(Locale.US).startsWith("https://www.wyoroad.info")) score += 1
                score
            }
            val best = scored.first()
            val canonicalId = "cam_${canonicalWebcamImageKey(best.imageUrl).hashCode().toUInt()}"
            return best.copy(
                id = canonicalId,
                milepost = best.milepost ?: scored.firstNotNullOfOrNull { it.milepost },
                directionLabel = best.directionLabel ?: scored.firstNotNullOfOrNull { it.directionLabel },
                pageUrl = best.pageUrl ?: scored.firstNotNullOfOrNull { it.pageUrl }
            )
        }

        // Przebieg 1: dokładne dopasowanie po kanonicznym URL obrazu (bez www, bez thumb/cache-busterów)
        val byCanonicalUrl = raw
            .groupBy { canonicalWebcamImageKey(it.imageUrl) }
            .values
            .map(::pickBestFromGroup)

        if (byCanonicalUrl.size <= 1) return byCanonicalUrl

        // Przebieg 2: scalanie tych samych kamer pochodzących z różnych endpointów (np. WebCameras/*.jpg i /web-cam/cache?ref=*)
        val result = mutableListOf<RoadWebcam>()
        val stemBuckets = LinkedHashMap<String, MutableList<RoadWebcam>>()
        for (cam in byCanonicalUrl) {
            val stemKey = normalizedWebcamUrlStemKey(cam)
            if (stemKey.isBlank()) {
                result += cam
            } else {
                stemBuckets.getOrPut(stemKey) { mutableListOf() }.add(cam)
            }
        }
        stemBuckets.values.forEach { group ->
            result += if (group.size == 1) group.first() else pickBestFromGroup(group)
        }
        return result
    }

    fun mergeDuplicateSensors(raw: List<RoadWeatherSensor>): List<RoadWeatherSensor> {
        if (raw.size <= 1) return raw
        return raw.groupBy { s ->
            val normName = s.stationName.lowercase(Locale.US)
                .replace(Regex("""\b(?:i-?80|i-?25|i-?90|rwis|weather|station|stacja|wydot)\b"""), "")
                .replace(Regex("""\s+"""), " ")
                .trim()
            val roundedMp = s.milepost?.roundToInt()
            "$normName|$roundedMp"
        }.values.map { group ->
            val scored = group.sortedByDescending { s ->
                var score = 0
                if (s.milepost != null) score += 10
                if (s.airTempF != null) score += 3
                if (s.surfaceTempF != null) score += 3
                if (s.windSpeedMph != null) score += 3
                if (s.windGustMph != null) score += 2
                if (!s.windDirection.isNullOrBlank()) score += 1
                score
            }
            val best = scored.first()
            best.copy(
                milepost = best.milepost ?: scored.firstNotNullOfOrNull { it.milepost },
                airTempF = best.airTempF ?: scored.firstNotNullOfOrNull { it.airTempF },
                surfaceTempF = best.surfaceTempF ?: scored.firstNotNullOfOrNull { it.surfaceTempF },
                surfaceStatus = best.surfaceStatus ?: scored.firstNotNullOfOrNull { it.surfaceStatus },
                windSpeedMph = best.windSpeedMph ?: scored.firstNotNullOfOrNull { it.windSpeedMph },
                windGustMph = best.windGustMph ?: scored.firstNotNullOfOrNull { it.windGustMph },
                windDirection = best.windDirection ?: scored.firstNotNullOfOrNull { it.windDirection },
                visibilityText = best.visibilityText ?: scored.firstNotNullOfOrNull { it.visibilityText },
                updatedText = best.updatedText ?: scored.firstNotNullOfOrNull { it.updatedText },
                detailsUrl = best.detailsUrl ?: scored.firstNotNullOfOrNull { it.detailsUrl }
            )
        }
    }

    private fun extractRawImgSrc(img: Element): String {
        return img.attr("abs:src")
            .ifBlank { img.attr("abs:data-src") }
            .ifBlank { img.attr("abs:data-original") }
            .ifBlank { img.attr("abs:poster") }
            .ifBlank { img.attr("src") }
            .ifBlank { img.attr("data-src") }
            .ifBlank { img.attr("data-original") }
            .ifBlank { img.attr("poster") }
    }

    private fun elementOwnsSingleWebcam(el: Element?, baseUrl: String, host: String): Boolean {
        if (el == null) return false
        val imgUrls = el.select("img[src], img[data-src], img[data-original], video[poster]")
            .mapNotNull { img ->
                resolveUrl(extractRawImgSrc(img), baseUrl, host)
                    ?.takeIf { looksLikeWebcamImageUrl(it, fromImgTag = true) }
            }
            .distinct()
        if (imgUrls.size > 1) return false
        val camLinkUrls = el.select("a[href]")
            .mapNotNull { a -> resolveUrl(a.attr("abs:href").ifBlank { a.attr("href") }, baseUrl, host) }
            .filter { href ->
                val l = href.lowercase(Locale.US)
                looksLikeWebcamImageUrl(href, fromImgTag = false) ||
                    l.contains("viewwebcam") || l.contains("wrr.cam")
            }
            .distinct()
        return camLinkUrls.size <= 1
    }

    private fun isMultiLocationHeading(heading: String): Boolean {
        if (heading.isBlank()) return false
        val lower = heading.lowercase(Locale.US)
        val range = WydotConditionParser.extractMileMarkerRange(heading)
        if (range != null && abs(range.second - range.first) > 2.0) return true
        return lower.contains("cameras by") ||
            lower.contains("all cameras") ||
            lower.contains("camera list") ||
            lower.contains("weather stations") ||
            lower.contains("rwis stations") ||
            lower.contains("utah state line to") ||
            lower.contains("rawlins to") ||
            lower.contains("laramie to") ||
            lower.contains("rock springs to") ||
            lower.contains("cheyenne to")
    }

    fun extractCameraUrlHints(imageUrl: String): String {
        val queryRef = imageUrl.substringAfter("ref=", "").substringBefore('&')
        val fileStem = imageUrl.substringAfterLast('/').substringBefore('?').substringBeforeLast('.')
        val raw = listOf(queryRef, fileStem).filter { it.isNotBlank() }.joinToString(" ")
        return raw
            .replace(Regex("""([a-z])([A-Z])"""), "$1 $2")
            .replace(Regex("""([A-Za-z])(\d)"""), "$1 $2")
            .replace(Regex("""(\d)([A-Za-z])"""), "$1 $2")
            .replace('_', ' ')
            .replace('-', ' ')
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private fun extractMilepostFromUrlHints(imageUrl: String): Double? {
        val hints = extractCameraUrlHints(imageUrl)
        return WydotConditionParser.extractSingleMilepost(hints)
    }

    fun resolveKnownTelemetryMilepost(text: String, route: RoadRoute): Double? {
        if (text.isBlank()) return null
        val normalized = text
            .replace(Regex("""([a-z])([A-Z])"""), "$1 $2")
            .replace('_', ' ')
            .replace('-', ' ')
            .lowercase(Locale.US)
            .replace(Regex("""\s+"""), " ")
            .trim()

        val table = when (route) {
            RoadRoute.I80 -> i80KnownTelemetryLandmarks
            RoadRoute.I25 -> i25KnownTelemetryLandmarks
            RoadRoute.I90 -> i90KnownTelemetryLandmarks
            RoadRoute.OTHER -> emptyList()
        }
        for ((phrase, mp) in table) {
            if (Regex("""\b${Regex.escape(phrase)}\b""").containsMatchIn(normalized)) {
                return mp
            }
        }
        return null
    }

    // Oficjalne lokalizacje kamer i stacji RWIS WYDOT wzdłuż I-80 (najdłuższe frazy pierwsze)
    private val i80KnownTelemetryLandmarks: List<Pair<String, Double>> = listOf(
        "evanston port of entry" to 0.1,
        "sweetwater county line" to 57.0,
        "green river tunnels" to 89.5,
        "green river tunnel" to 89.5,
        "rock springs airport" to 111.5,
        "rock springs west" to 102.0,
        "rock springs east" to 107.0,
        "continental divide" to 184.3,
        "lincoln monument" to 322.9,
        "telephone canyon" to 318.0,
        "nebraska state line" to 402.0,
        "utah state line" to 0.1,
        "little america" to 69.7,
        "point of rocks" to 129.8,
        "cheyenne west" to 357.5,
        "cheyenne east" to 367.0,
        "evanston poe" to 0.1,
        "port of entry" to 0.1,
        "bear river dr" to 5.0,
        "first divide" to 13.6,
        "fort bridger" to 34.5,
        "church butte" to 52.65,
        "three sisters" to 50.0,
        "bitter creek" to 141.83,
        "patrick draw" to 146.0,
        "elk mountain" to 255.2,
        "halleck ridge" to 252.16,
        "strouss hill" to 283.75,
        "herrick lane" to 297.66,
        "laramie west" to 311.1,
        "laramie east" to 316.0,
        "college drive" to 364.0,
        "rawlins west" to 211.0,
        "rawlins east" to 215.5,
        "black butte" to 134.99,
        "granger jct" to 66.0,
        "green river" to 90.5,
        "rock springs" to 103.5,
        "creston jct" to 187.42,
        "walcott jct" to 235.2,
        "cooper cove" to 279.1,
        "quealy dome" to 290.1,
        "pine bluffs" to 401.8,
        "flaming gorge" to 89.0,
        "purple sage" to 95.0,
        "pilot butte" to 102.5,
        "red desert" to 166.0,
        "table rock" to 150.0,
        "fort steele" to 221.0,
        "dana ridge" to 244.8,
        "wagonhound" to 266.8,
        "happy jack" to 322.9,
        "college dr" to 364.0,
        "bear river" to 5.0,
        "ft bridger" to 34.5,
        "blacks fork" to 61.0,
        "baxter rd" to 111.5,
        "salt wells" to 122.0,
        "wamsutter" to 173.2,
        "ft steele" to 221.0,
        "arlington" to 272.1,
        "vedauwoo" to 329.5,
        "harriman" to 343.24,
        "roundtop" to 357.9,
        "hillsdale" to 377.2,
        "carpenter" to 386.0,
        "evanston" to 4.2,
        "bigelow" to 30.0,
        "la barge" to 83.0,
        "labarge" to 83.0,
        "granger" to 66.0,
        "baxter" to 111.5,
        "tipton" to 156.72,
        "creston" to 187.42,
        "hadsell" to 206.0,
        "rawlins" to 214.5,
        "sinclair" to 221.0,
        "walcott" to 235.2,
        "elk mtn" to 255.2,
        "halleck" to 252.16,
        "strouss" to 283.75,
        "herrick" to 297.66,
        "laramie" to 312.5,
        "summit" to 322.9,
        "buford" to 335.2,
        "remount" to 340.5,
        "warren" to 345.0,
        "cheyenne" to 361.5,
        "archer" to 370.2,
        "egbert" to 391.0,
        "lyman" to 38.8,
        "quealy" to 290.1,
        "burns" to 386.0,
        "hanna" to 238.0,
        "otto" to 348.2
    )

    private val i25KnownTelemetryLandmarks: List<Pair<String, Double>> = listOf(
        "horse creek" to 16.0,
        "crazy woman" to 280.0,
        "chugwater" to 54.0,
        "wheatland" to 80.0,
        "evansville" to 185.0,
        "whitaker" to 34.0,
        "bordeaux" to 65.0,
        "cheyenne" to 9.0,
        "glenrock" to 165.0,
        "douglas" to 126.0,
        "midwest" to 227.0,
        "tisdale" to 235.0,
        "buffalo" to 298.0,
        "glendo" to 111.0,
        "casper" to 186.0,
        "kaycee" to 254.0
    )

    private val i90KnownTelemetryLandmarks: List<Pair<String, Double>> = listOf(
        "spotted horse" to 102.0,
        "piney creek" to 44.0,
        "powder river" to 91.0,
        "ranchester" to 9.0,
        "moorcroft" to 153.0,
        "pine haven" to 165.0,
        "sheridan" to 23.0,
        "gillette" to 124.0,
        "sundance" to 185.0,
        "buffalo" to 56.0,
        "beulah" to 205.0
    )
}
