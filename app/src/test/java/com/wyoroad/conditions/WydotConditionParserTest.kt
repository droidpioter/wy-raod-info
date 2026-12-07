package com.wyoroad.conditions

import com.wyoroad.conditions.data.model.RoadWarningType
import com.wyoroad.conditions.data.model.SurfaceCondition
import com.wyoroad.conditions.data.reference.WyomingCorridorCatalog
import com.wyoroad.conditions.data.source.WydotConditionParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WydotConditionParserTest {

    @Test
    fun `i80 catalog has all 32 WYDOT segments ordered strictly west to east without gaps`() {
        val i80 = WyomingCorridorCatalog.i80Segments
        assertEquals(32, i80.size)
        assertEquals(0.0, i80.first().mileStart, 0.01)
        assertTrue(i80.first().fromLocation.contains("Granica UT"))
        assertTrue(i80.first().toLocation.contains("Evanston"))
        assertTrue(i80.last().fromLocation.contains("Pine Bluffs"))
        assertTrue(i80.last().toLocation.contains("Nebraska"))
        assertTrue(i80.last().mileEnd >= 402.0)
        for (i in 0 until i80.lastIndex) {
            assertTrue(i80[i].mileStart < i80[i + 1].mileStart)
            assertEquals(i80[i].mileEnd, i80[i + 1].mileStart, 0.01)
        }
    }

    @Test
    fun `parses surface conditions and high profile trailer ban`() {
        val raw = "Slick with snow, Black Ice, Blowing Snow. Closed to light, high profile vehicles. VSL 45 mph."
        assertEquals(SurfaceCondition.ICE, WydotConditionParser.parseSurfaceCondition(raw))

        val warnings = WydotConditionParser.parseWarnings(raw)
        assertTrue(warnings.contains(RoadWarningType.LIGHT_HIGH_PROFILE_BAN))
        assertTrue(warnings.contains(RoadWarningType.BLOWING_SNOW))
        assertTrue(warnings.contains(RoadWarningType.BLACK_ICE))
        assertEquals(45, WydotConditionParser.extractVslSpeedMph(raw))
    }

    @Test
    fun `extracts milepost range`() {
        val range = WydotConditionParser.extractMileMarkerRange("I-80 MP 235 - 272 Elk Mountain")
        assertEquals(235.0 to 272.0, range)

        val pluralRange = WydotConditionParser.extractMileMarkerRange(
            "Wet. Closed to high-profile vehicles under 50,000 GVW near mileposts 3 to 6.2"
        )
        assertEquals(3.0 to 6.2, pluralRange)
        assertEquals(
            SurfaceCondition.WET,
            WydotConditionParser.parseSurfaceCondition("Wet. Closed to high-profile vehicles under 50,000 GVW")
        )
    }

    @Test
    fun `does not treat overpass or ramp closure or negations as full highway closure`() {
        assertEquals(
            SurfaceCondition.DRY,
            WydotConditionParser.parseSurfaceCondition("Dry. No road closures. Higley Blvd overpass at Exit 214 is closed.")
        )
        assertEquals(
            SurfaceCondition.WET,
            WydotConditionParser.parseSurfaceCondition("Wet. Eastbound ramp closed at Exit 211.")
        )
        assertEquals(
            SurfaceCondition.CLOSED,
            WydotConditionParser.parseSurfaceCondition("Road Closed between Rawlins and Laramie due to winter conditions.")
        )
    }

    @Test
    fun `does not confuse wind gusts with VSL speed limit and rejects 080 false route match`() {
        assertEquals(
            null,
            WydotConditionParser.extractVslSpeedMph("Strong winds with gusts up to 55 mph. High-profile warning.")
        )
        assertEquals(
            55,
            WydotConditionParser.extractVslSpeedMph("Wind gusts 45 mph. Variable Speed Limit 55 mph active.")
        )
        assertEquals(
            false,
            WydotConditionParser.mentionsRoute("ObjectID 10802 WY-130 Snowy Range Closed", com.wyoroad.conditions.data.model.RoadRoute.I80)
        )
        assertEquals(
            true,
            WydotConditionParser.mentionsConflictingRoute("WY-130 Snowy Range Closed", com.wyoroad.conditions.data.model.RoadRoute.I80)
        )
    }

    @Test
    fun `parses captured SPA JSON payload and DOM lines accurately`() {
        val sampleJson = """
            {
              "features": [
                {
                  "attributes": {
                    "ROUTE": "I-80",
                    "ROAD_CONDITION": "Dry",
                    "VSL_SPEED": "80",
                    "BEG_MP": 235.0,
                    "END_MP": 272.0,
                    "ADVISORY": "No road closures. Wind gusts up to 45 mph."
                  },
                  "geometry": { "x": -106.41, "y": 41.73 }
                },
                {
                  "attributes": {
                    "ROUTE": "WY-130",
                    "ROAD_CONDITION": "Road Closed",
                    "ADVISORY": "Seasonal Closure Snowy Range"
                  },
                  "geometry": { "x": -106.30, "y": 41.35 }
                }
              ]
            }
        """.trimIndent()

        val parsed = com.wyoroad.conditions.data.source.WydotCapturedPayloadParser.parseCapturedJsonPayload(
            rawBody = sampleJson,
            route = com.wyoroad.conditions.data.model.RoadRoute.I80
        )
        assertEquals(1, parsed.size)
        assertEquals(SurfaceCondition.DRY, parsed.first().condition)
        assertEquals(80, parsed.first().vslSpeedMph)
        assertEquals(235.0, parsed.first().mileStart ?: 0.0, 0.01)
        assertEquals(272.0, parsed.first().mileEnd ?: 0.0, 0.01)
        assertTrue(parsed.first().warnings.contains(RoadWarningType.HIGH_WIND))

        val domText = """
            Travel Information Legend - Dry - Closed
            I-80 MM 235-272 Elk Mountain: Slick with snow, reduced speed 55 mph, closed to light high profile vehicles.
            WY-130 Snowy Range: Road Closed
        """.trimIndent()
        val domRecords = com.wyoroad.conditions.data.source.WydotCapturedPayloadParser.parseRenderedDomLines(
            bodyText = domText,
            route = com.wyoroad.conditions.data.model.RoadRoute.I80
        )
        assertEquals(1, domRecords.size)
        assertEquals(SurfaceCondition.SNOW, domRecords.first().condition)
        assertEquals(55, domRecords.first().vslSpeedMph)
        assertTrue(domRecords.first().warnings.contains(RoadWarningType.LIGHT_HIGH_PROFILE_BAN))
    }

    @Test
    fun `parses WRR RoutesResults I80 HTML tables inside form with th td img alt and br`() {
        val wrrHtml = """
            <html>
            <body>
            <h2>WYDOT Travel Information - Road Conditions (I-80)</h2>
            <form action="WRR.RoutesResults" method="get">
                <select name="SelectedRoute">
                    <option value="I80">I-80</option>
                    <option value="I25">I-25</option>
                </select>
                <table>
                    <tr><th>Section</th><th>Condition</th><th>Advisory</th></tr>
                    <tr>
                        <th>Milepost 0 to Milepost 41 (Evanston - Lyman)</th>
                        <td><img src="dry.gif" alt="Dry"></td>
                        <td>No restrictions</td>
                    </tr>
                    <tr>
                        <td>MP 235 to MP 255 Elk Mountain<br>Slick with snow, VSL 55 mph<br>Closed to light, high profile vehicles</td>
                    </tr>
                </table>
            </form>
            </body>
            </html>
        """.trimIndent()

        val result = com.wyoroad.conditions.data.source.WydotWrrHtmlParser.parseDocument(
            html = wrrHtml,
            baseUrl = "https://www.wyoroad.info/pls/Browse/WRR.RoutesResults?SelectedRoute=I80",
            host = "https://www.wyoroad.info",
            route = com.wyoroad.conditions.data.model.RoadRoute.I80,
            routeLabelOverride = "I80",
            isMultiRoutePage = false
        )

        assertTrue(result.verifiedWydot)
        assertEquals(2, result.rows.size)

        val row0 = result.rows[0]
        assertEquals(0.0 to 41.0, row0.mileStart to row0.mileEnd)
        assertEquals(SurfaceCondition.DRY, WydotConditionParser.parseSurfaceCondition(row0.conditionText))

        val elkRow = result.rows[1]
        assertEquals(235.0 to 255.0, elkRow.mileStart to elkRow.mileEnd)
        assertEquals(SurfaceCondition.SNOW, WydotConditionParser.parseSurfaceCondition(elkRow.conditionText))
        assertEquals(55, WydotConditionParser.extractVslSpeedMph(elkRow.conditionText))
        assertTrue(
            WydotConditionParser.parseWarnings(elkRow.conditionText)
                .contains(RoadWarningType.LIGHT_HIGH_PROFILE_BAN)
        )

        assertEquals(
            0.0 to 41.0,
            WydotConditionParser.extractMileMarkerRange("Milepost 0 to Milepost 41")
        )
    }

    @Test
    fun `extracts GVW weight closure thresholds in lbs and includes them in Polish text`() {
        assertEquals(
            40_000,
            WydotConditionParser.extractWeightClosureLbs(
                "Dry. Closed to light, high profile vehicles under 40,000 lbs GVW. Wind gusts 60 mph."
            )
        )
        assertEquals(
            20_000,
            WydotConditionParser.extractWeightClosureLbs(
                "Closed to high-profile vehicles under 20,000 GVW."
            )
        )
        assertEquals(
            50_000,
            WydotConditionParser.extractWeightClosureLbs(
                "Blow over risk: closed to vehicles less than 50k lbs."
            )
        )
        assertEquals(
            null,
            WydotConditionParser.extractWeightClosureLbs(
                "Dry. VSL 65 mph. Exit 214 overpass closed."
            )
        )
        assertEquals("40 000 lbs", WydotConditionParser.formatWeightLbs(40_000))

        val detail = WydotConditionParser.translateConditionToPolish(
            "Dry. Closed to light, high profile vehicles under 40,000 GVW.",
            SurfaceCondition.DRY
        )
        assertTrue(detail.contains("40 000 lbs GVW"))
    }

    @Test
    fun `parses WYDOT Between ranges cleanly without adjacent segment bleed or cross-highway false conflicts`() {
        val r1 = WydotConditionParser.extractMileMarkerRange("Between Exit 18, US 189 and Exit 30, Bigelow Rd")
        assertEquals(18.0 to 30.0, r1)

        val r2 = WydotConditionParser.extractMileMarkerRange("Between Exit 187, Creston Jct and Rawlins • Slick in spots at Milepost 205")
        assertEquals(187.0 to 214.0, r2)

        val r3 = WydotConditionParser.extractMileMarkerRange("Between Exit 348, Otto Rd and Exit 359, Jct I-25")
        assertEquals(348.0 to 359.0, r3)

        val r4 = WydotConditionParser.extractMileMarkerRange("Between Pine Bluffs and Nebraska State Line")
        assertEquals(401.0 to 402.0, r4)

        assertEquals(
            false,
            WydotConditionParser.mentionsConflictingPrimaryRoute(
                "Between Exit 348, Otto Rd and Exit 359, Jct I-25 | Dry",
                com.wyoroad.conditions.data.model.RoadRoute.I80
            )
        )

        val i80 = WyomingCorridorCatalog.i80Segments
        val matchedForCrestonToRawlins = i80.filter { ref ->
            WydotConditionParser.mileRangesOverlap(187.0, 214.0, ref.mileStart, ref.mileEnd)
        }
        assertEquals(listOf("I80_MM187_214"), matchedForCrestonToRawlins.map { it.id })

        val matchedForPineBluffsToNe = i80.filter { ref ->
            WydotConditionParser.mileRangesOverlap(401.0, 402.0, ref.mileStart, ref.mileEnd)
        }
        assertEquals(listOf("I80_MM401_402"), matchedForPineBluffsToNe.map { it.id })
    }

    @Test
    fun `parses WYDOT RWIS weather sensors and webcams from HTML and matches to segments`() {
        val sensorAndCamHtml = """
            <html>
            <body>
            <a href="/Highway/webcams/I80.html">I-80 Web Cameras</a>
            <a href="/pls/Browse/WRR.Weather?SelectedRoute=I80">I-80 RWIS Weather Sensors</a>
            <table>
                <tr>
                    <th>Station</th>
                    <th>MP</th>
                    <th>Air Temp</th>
                    <th>Surface Temp</th>
                    <th>Surface Status</th>
                    <th>Wind</th>
                    <th>Gust</th>
                    <th>Dir</th>
                </tr>
                <tr>
                    <td>Arlington RWIS</td>
                    <td>272.1</td>
                    <td>21°F</td>
                    <td>18°F</td>
                    <td>Snow</td>
                    <td>34 mph</td>
                    <td>52 mph</td>
                    <td>WSW</td>
                </tr>
            </table>
            <div>
                Vedauwoo Summit MP 329<br>
                Air Temp: -5°C • Surface Temp: 20°F • Wind Avg: 28 mph Gusts 44 mph NW
            </div>
            <div class="cam">
                <a href="/pls/Browse/WRR.Cameras?cam=123">
                    <img src="/web-cam/cache?ref=arlington_eb_272" alt="I-80 Arlington MP 272 Eastbound">
                </a>
            </div>
            </body>
            </html>
        """.trimIndent()

        val links = com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.discoverLinkedSensorAndCameraUrls(
            html = sensorAndCamHtml,
            baseUrl = "https://www.wyoroad.info/pls/Browse/WRR.RoutesResults?SelectedRoute=I80",
            host = "https://www.wyoroad.info",
            route = com.wyoroad.conditions.data.model.RoadRoute.I80
        )
        assertTrue(links.cameraUrls.any { it.contains("webcams/I80.html") })
        assertTrue(links.sensorUrls.any { it.contains("WRR.Weather") })

        val sensors = com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.parseWeatherSensorsFromHtml(
            html = sensorAndCamHtml,
            baseUrl = "https://www.wyoroad.info/pls/Browse/WRR.RoutesResults?SelectedRoute=I80",
            route = com.wyoroad.conditions.data.model.RoadRoute.I80
        )
        assertEquals(2, sensors.size)

        val arlingtonSensor = sensors.first { it.stationName.contains("Arlington") }
        assertEquals(272.1, arlingtonSensor.milepost ?: 0.0, 0.01)
        assertEquals(21, arlingtonSensor.airTempF)
        assertEquals(18, arlingtonSensor.surfaceTempF)
        assertEquals(34, arlingtonSensor.windSpeedMph)
        assertEquals(52, arlingtonSensor.windGustMph)
        assertEquals("WSW", arlingtonSensor.windDirection)

        val vedauwooSensor = sensors.first { it.stationName.contains("Vedauwoo") }
        assertEquals(329.0, vedauwooSensor.milepost ?: 0.0, 0.01)
        assertEquals(23, vedauwooSensor.airTempF)
        assertEquals(20, vedauwooSensor.surfaceTempF)

        val camExtract = com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.parseWebcamsFromHtml(
            html = sensorAndCamHtml,
            baseUrl = "https://www.wyoroad.info/pls/Browse/WRR.RoutesResults?SelectedRoute=I80",
            host = "https://www.wyoroad.info",
            route = com.wyoroad.conditions.data.model.RoadRoute.I80
        )
        assertEquals(1, camExtract.webcams.size)
        val cam = camExtract.webcams.first()
        assertTrue(cam.imageUrl.contains("/web-cam/cache?ref=arlington_eb_272"))
        assertEquals(272.0, cam.milepost ?: 0.0, 0.01)
        assertEquals("Widok na wschód (EB)", cam.directionLabel)

        val arlingtonRef = WyomingCorridorCatalog.i80Segments.first { it.id == "I80_MM272_279" }
        assertTrue(com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.matchSensorToReference(arlingtonSensor, arlingtonRef))
        assertTrue(com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.matchWebcamToReference(cam, arlingtonRef))
    }

    @Test
    fun `parses multi-row Between section headers, Road Closed No negations, and dash ranges`() {
        assertEquals(
            SurfaceCondition.DRY,
            WydotConditionParser.parseSurfaceCondition("Road Condition: Dry • Road Closed: No • On Ramp Closed at Exit 214")
        )
        assertEquals(
            0.0 to 6.0,
            WydotConditionParser.extractMileMarkerRange("Utah State Line - Evanston")
        )
        assertEquals(
            214.0 to 235.0,
            WydotConditionParser.extractMileMarkerRange("Between Rawlins and Walcott Jct Slick in spots at Milepost 222")
        )

        val multiRowHtml = """
            <html><body>
            <h2>WYDOT Travel Information - I-80</h2>
            <table>
                <tr><th colspan="2">Between Sweetwater County Line and Granger Jct</th></tr>
                <tr><td>Road Condition</td><td><img src="/img/dry.png" alt=""> Road Closed: No</td></tr>
            </table>
            <h3>Between Arlington and Cooper Cove Rd</h3>
            <div>
                Slick in spots, Blowing Snow. Closed to light, high profile vehicles under 35,000 GVW.
            </div>
            </body></html>
        """.trimIndent()

        val result = com.wyoroad.conditions.data.source.WydotWrrHtmlParser.parseDocument(
            html = multiRowHtml,
            baseUrl = "https://www.wyoroad.info/pls/Browse/WRR.RoutesResults?SelectedRoute=I80",
            host = "https://www.wyoroad.info",
            route = com.wyoroad.conditions.data.model.RoadRoute.I80,
            routeLabelOverride = "I80",
            isMultiRoutePage = false
        )

        assertTrue(result.rows.size >= 2)
        val grangerRow = result.rows.first { it.mileStart == 57.0 }
        assertEquals(66.0, grangerRow.mileEnd ?: 0.0, 0.01)
        assertEquals(SurfaceCondition.DRY, WydotConditionParser.parseSurfaceCondition(grangerRow.conditionText))

        val arlingtonRow = result.rows.first { it.mileStart == 272.0 }
        assertEquals(279.0, arlingtonRow.mileEnd ?: 0.0, 0.01)
        assertEquals(SurfaceCondition.SNOW, WydotConditionParser.parseSurfaceCondition(arlingtonRow.conditionText))
        assertEquals(35_000, WydotConditionParser.extractWeightClosureLbs(arlingtonRow.conditionText))
    }

    @Test
    fun `parses vertical RWIS key-value tables and multi-location webcams without losing cameras`() {
        val telemetryHtml = """
            <html><body>
            <a href="/pls/Browse/wl.weather?SelectedRoute=I80">I-80 Weather</a>
            <a href="/Highway/WebCameras/I80WebCams.html">I-80 Cameras</a>
            <h3>Bitter Creek RWIS (MP 142.3)</h3>
            <table>
                <tr><td>Air Temp</td><td>19 °F</td></tr>
                <tr><td>Surface Temp</td><td>15 °F</td></tr>
                <tr><td>Wind Speed</td><td>31 mph</td></tr>
                <tr><td>Wind Gust</td><td>49 mph</td></tr>
                <tr><td>Wind Dir</td><td>WNW</td></tr>
            </table>
            <table>
                <tr>
                    <td><a href="/pls/Browse/WRR.ViewWebCam?cam=1"><img src="/web-cam/cache?ref=evanston_eb"></a></td>
                    <td>I-80 Evanston MP 4 Eastbound</td>
                </tr>
                <tr>
                    <td><a href="/pls/Browse/WRR.ViewWebCam?cam=2"><img src="/web-cam/cache?ref=arlington_wb"></a></td>
                    <td>I-80 Arlington MP 272 Westbound</td>
                </tr>
                <tr>
                    <td><a href="/pls/Browse/WRR.ViewWebCam?cam=3"><img src="/web-cam/cache?ref=pine_bluffs"></a></td>
                    <td>I-80 Pine Bluffs Exit 401 Eastbound</td>
                </tr>
            </table>
            </body></html>
        """.trimIndent()

        val links = com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.discoverLinkedSensorAndCameraUrls(
            html = telemetryHtml,
            baseUrl = "https://www.wyoroad.info/",
            host = "https://www.wyoroad.info",
            route = com.wyoroad.conditions.data.model.RoadRoute.I80
        )
        assertTrue(links.sensorUrls.any { it.contains("wl.weather") })
        assertTrue(links.cameraUrls.any { it.contains("I80WebCams.html") })

        val sensors = com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.parseWeatherSensorsFromHtml(
            html = telemetryHtml,
            baseUrl = "https://www.wyoroad.info/pls/Browse/wl.weather?SelectedRoute=I80",
            route = com.wyoroad.conditions.data.model.RoadRoute.I80
        )
        assertEquals(1, sensors.size)
        assertEquals(142.3, sensors.first().milepost ?: 0.0, 0.01)
        assertEquals(19, sensors.first().airTempF)
        assertEquals(15, sensors.first().surfaceTempF)
        assertEquals(31, sensors.first().windSpeedMph)
        assertEquals(49, sensors.first().windGustMph)
        assertEquals("WNW", sensors.first().windDirection)

        val camExtract = com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.parseWebcamsFromHtml(
            html = telemetryHtml,
            baseUrl = "https://www.wyoroad.info/Highway/WebCameras/I80WebCams.html",
            host = "https://www.wyoroad.info",
            route = com.wyoroad.conditions.data.model.RoadRoute.I80
        )
        assertEquals(3, camExtract.webcams.size)

        val evanstonRef = WyomingCorridorCatalog.i80Segments.first { it.id == "I80_MM0_6" }
        val arlingtonRef = WyomingCorridorCatalog.i80Segments.first { it.id == "I80_MM272_279" }
        val pineBluffsRef = WyomingCorridorCatalog.i80Segments.first { it.id == "I80_MM401_402" }

        assertTrue(com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.matchWebcamToReference(camExtract.webcams[0], evanstonRef))
        assertTrue(com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.matchWebcamToReference(camExtract.webcams[1], arlingtonRef))
        assertTrue(com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.matchWebcamToReference(camExtract.webcams[2], pineBluffsRef))
    }

    @Test
    fun `composite data source preserves authoritative HTML status, sensors, and webcams even when ArcGIS finishes first`() =
        kotlinx.coroutines.runBlocking {
            val baseRef = WyomingCorridorCatalog.i80Segments.first()
            val arcGisSegment = com.wyoroad.conditions.data.model.RoadSegment(
                id = baseRef.id,
                route = baseRef.route,
                routeLabel = baseRef.routeLabel,
                name = baseRef.displayName,
                fromLocation = baseRef.fromLocation,
                toLocation = baseRef.toLocation,
                mileMarkerStart = baseRef.mileStart,
                mileMarkerEnd = baseRef.mileEnd,
                surfaceCondition = SurfaceCondition.ICE,
                conditionDetailPl = "Stary status ArcGIS",
                warnings = emptyList(),
                warningDetailsPl = emptyList(),
                vslSpeedMph = 65,
                isVslActive = true,
                isClosed = false,
                updatedAtMillis = 1000L,
                updatedTimeText = "10:00",
                coordinates = baseRef.geometry,
                centerLat = baseRef.centerLat,
                centerLng = baseRef.centerLng,
                sourceLabel = "ArcGIS"
            )
            val htmlSegment = arcGisSegment.copy(
                surfaceCondition = SurfaceCondition.DRY,
                conditionDetailPl = "Nawierzchnia sucha",
                vslSpeedMph = baseRef.defaultMaxMph,
                isVslActive = false,
                sensors = listOf(
                    com.wyoroad.conditions.data.model.RoadWeatherSensor(
                        stationName = "Evanston RWIS",
                        milepost = 3.0,
                        airTempF = 34,
                        surfaceTempF = 36,
                        windSpeedMph = 12
                    )
                ),
                webcams = listOf(
                    com.wyoroad.conditions.data.model.RoadWebcam(
                        id = "cam_1",
                        title = "Evanston EB",
                        milepost = 3.0,
                        imageUrl = "https://www.wyoroad.info/web-cam/cache?ref=evanston"
                    )
                ),
                sourceLabel = "WYDOT 511"
            )

            val fastArcGis = object : com.wyoroad.conditions.data.source.RoadDataSource {
                override val sourceName = "ArcGIS"
                override suspend fun fetchRoute(route: com.wyoroad.conditions.data.model.RoadRoute) =
                    Result.success(
                        com.wyoroad.conditions.data.source.RoadFeedPayload(
                            route = route,
                            segments = listOf(arcGisSegment),
                            fetchedAtMillis = 1000L,
                            sourceLabel = sourceName
                        )
                    )
            }
            val slowerHtml = object : com.wyoroad.conditions.data.source.RoadDataSource {
                override val sourceName = "WYDOT 511"
                override suspend fun fetchRoute(route: com.wyoroad.conditions.data.model.RoadRoute): Result<com.wyoroad.conditions.data.source.RoadFeedPayload> {
                    kotlinx.coroutines.delay(150L)
                    return Result.success(
                        com.wyoroad.conditions.data.source.RoadFeedPayload(
                            route = route,
                            segments = listOf(htmlSegment),
                            fetchedAtMillis = 2000L,
                            sourceLabel = sourceName
                        )
                    )
                }
            }

            val composite = com.wyoroad.conditions.data.source.CompositeWydotDataSource(fastArcGis, slowerHtml)
            val result = composite.fetchRoute(com.wyoroad.conditions.data.model.RoadRoute.I80).getOrThrow()
            val merged = result.segments.first()

            assertEquals(SurfaceCondition.DRY, merged.surfaceCondition)
            assertEquals("Nawierzchnia sucha", merged.conditionDetailPl)
            assertEquals(1, merged.sensors.size)
            assertEquals(1, merged.webcams.size)
            assertEquals(65, merged.vslSpeedMph)
        }

    @Test
    fun `resolves Highway WebCameras I80 relative links, upgrades http to https, and parses JS webcam cache URLs`() {
        val baseUrl = com.wyoroad.conditions.data.source.WydotConstants.webcamRoutePageUrl(
            host = "https://www.wyoroad.info",
            routeCode = "I80"
        )
        assertEquals("https://www.wyoroad.info/Highway/WebCameras/I80.html", baseUrl)

        assertEquals(
            "https://www.wyoroad.info/Highway/WebCameras/Arlington.html",
            com.wyoroad.conditions.data.source.WydotConstants.resolveUrl(
                raw = "Arlington.html",
                baseUrl = baseUrl,
                fallbackHost = "https://www.wyoroad.info"
            )
        )
        assertEquals(
            "https://www.wyoroad.info/web-cam/cache?ref=elk_eb",
            com.wyoroad.conditions.data.source.WydotConstants.normalizeWyoroadUrl(
                "http://www.wyoroad.info/web-cam/cache?ref=elk_eb"
            )
        )

        val singleCamSubpageHtml = """
            <html>
            <head><title>I-80 Arlington (MP 272) Web Cameras</title></head>
            <body>
                <h1>Arlington Interchange - MP 272</h1>
                <a href="Vedauwoo.html">Next: Vedauwoo</a>
                <img src="http://www.wyoroad.info/Highway/WebCameras/I80/DryCreek_EB.jpg" alt="Camera">
                <script>
                    var camFeed = "/web-cam/cache?ref=arlington_east_272";
                </script>
            </body>
            </html>
        """.trimIndent()

        val extract = com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.parseWebcamsFromHtml(
            html = singleCamSubpageHtml,
            baseUrl = "https://www.wyoroad.info/Highway/WebCameras/Arlington.html",
            host = "https://www.wyoroad.info",
            route = com.wyoroad.conditions.data.model.RoadRoute.I80
        )

        assertEquals(2, extract.webcams.size)
        assertTrue(extract.webcams.all { it.imageUrl.startsWith("https://") })
        assertTrue(extract.webcams.any { it.imageUrl.contains("DryCreek_EB.jpg") })
        assertTrue(extract.webcams.any { it.imageUrl.contains("/web-cam/cache?ref=arlington_east_272") })
        assertTrue(extract.followUpCameraPageUrls.contains("https://www.wyoroad.info/Highway/WebCameras/Vedauwoo.html"))
        assertEquals(272.0, extract.webcams.first().milepost ?: 0.0, 0.01)
    }

    @Test
    fun `parses ArcGIS public camera and RWIS feature JSON with HTTPS normalization`() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val camFeature = json.parseToJsonElement(
            """
            {
              "attributes": {
                "CAM_NAME": "I-80 Summit / Happy Jack",
                "MP": "323.2",
                "IMAGE_URL": "http://www.wyoroad.info/web-cam/cache?ref=summit_wb",
                "PAGE_URL": "http://www.wyoroad.info/Highway/WebCameras/I80.html"
              },
              "geometry": { "x": -105.437, "y": 41.236 }
            }
            """.trimIndent()
        ) as kotlinx.serialization.json.JsonObject

        val parsedCam = com.wyoroad.conditions.data.source.WydotArcGisDataSource.parseArcGisWebcamFeature(camFeature)
        assertTrue(parsedCam != null)
        assertEquals("https://www.wyoroad.info/web-cam/cache?ref=summit_wb", parsedCam?.webcam?.imageUrl)
        assertEquals("https://www.wyoroad.info/Highway/WebCameras/I80.html", parsedCam?.webcam?.pageUrl)
        assertEquals(323.2, parsedCam?.webcam?.milepost ?: 0.0, 0.01)
        assertEquals("Widok na zachód (WB)", parsedCam?.webcam?.directionLabel)

        val rwisFeature = json.parseToJsonElement(
            """
            {
              "attributes": {
                "STATION_NAME": "Vedauwoo RWIS",
                "MILEPOST": "329.0",
                "AIR_TEMP": "24.6",
                "SURFACE_TEMP": "21.2",
                "WIND_SPEED": "35",
                "WIND_GUST": "52",
                "WIND_DIR": "NW"
              },
              "geometry": { "x": -105.382, "y": 41.158 }
            }
            """.trimIndent()
        ) as kotlinx.serialization.json.JsonObject

        val parsedSensor = com.wyoroad.conditions.data.source.WydotArcGisDataSource.parseArcGisSensorFeature(rwisFeature)
        assertTrue(parsedSensor != null)
        assertEquals("Vedauwoo RWIS", parsedSensor?.sensor?.stationName)
        assertEquals(25, parsedSensor?.sensor?.airTempF)
        assertEquals(21, parsedSensor?.sensor?.surfaceTempF)
        assertEquals(35, parsedSensor?.sensor?.windSpeedMph)
        assertEquals(52, parsedSensor?.sensor?.windGustMph)
    }

    @Test
    fun `composite data source does not hang when ArcGIS stalls for 30s while HTML succeeds fast`() =
        kotlinx.coroutines.runBlocking {
            val baseRef = WyomingCorridorCatalog.i80Segments.first()
            val htmlSegment = com.wyoroad.conditions.data.model.RoadSegment(
                id = baseRef.id,
                route = baseRef.route,
                routeLabel = baseRef.routeLabel,
                name = baseRef.displayName,
                fromLocation = baseRef.fromLocation,
                toLocation = baseRef.toLocation,
                mileMarkerStart = baseRef.mileStart,
                mileMarkerEnd = baseRef.mileEnd,
                surfaceCondition = SurfaceCondition.DRY,
                conditionDetailPl = "Nawierzchnia sucha",
                warnings = emptyList(),
                warningDetailsPl = emptyList(),
                vslSpeedMph = baseRef.defaultMaxMph,
                isVslActive = false,
                isClosed = false,
                updatedAtMillis = 2000L,
                updatedTimeText = "10:05",
                coordinates = baseRef.geometry,
                centerLat = baseRef.centerLat,
                centerLng = baseRef.centerLng,
                sourceLabel = "WYDOT 511"
            )

            val stallingArcGis = object : com.wyoroad.conditions.data.source.RoadDataSource {
                override val sourceName = "ArcGIS"
                override suspend fun fetchRoute(route: com.wyoroad.conditions.data.model.RoadRoute): Result<com.wyoroad.conditions.data.source.RoadFeedPayload> {
                    kotlinx.coroutines.delay(30_000L)
                    return Result.failure(IllegalStateException("Should have been cancelled"))
                }
            }
            val fastHtml = object : com.wyoroad.conditions.data.source.RoadDataSource {
                override val sourceName = "WYDOT 511"
                override suspend fun fetchRoute(route: com.wyoroad.conditions.data.model.RoadRoute) =
                    Result.success(
                        com.wyoroad.conditions.data.source.RoadFeedPayload(
                            route = route,
                            segments = listOf(htmlSegment),
                            fetchedAtMillis = 2000L,
                            sourceLabel = sourceName
                        )
                    )
            }

            val startMs = System.currentTimeMillis()
            val composite = com.wyoroad.conditions.data.source.CompositeWydotDataSource(stallingArcGis, fastHtml)
            val result = composite.fetchRoute(com.wyoroad.conditions.data.model.RoadRoute.I80)
            val elapsedMs = System.currentTimeMillis() - startMs

            assertTrue(result.isSuccess)
            assertEquals("Nawierzchnia sucha", result.getOrThrow().segments.first().conditionDetailPl)
            assertTrue("Expected fast completion (< 3500ms) but took ${elapsedMs}ms", elapsedMs < 3_500L)
        }

    @Test
    fun `multi-camera I80 gallery avoids cross-cell milepost bleed and assigns every landmark camera to its official segment`() {
        val galleryHtml = """
            <html>
            <head><title>I-80 Web Cameras - Utah State Line to Pine Bluffs MP 0 - 402</title></head>
            <body>
                <h1>WYDOT I-80 Web Cameras (Utah State Line to Nebraska MP 0 - 402)</h1>
                <table>
                    <tr>
                        <td>
                            <a href="/pls/Browse/WRR.ViewWebCam?cam=evanston_poe">
                                <img src="/web-cam/cache?ref=evanston_poe_eb" alt="Evanston POE" />
                                Evanston Port of Entry
                            </a>
                        </td>
                        <td>
                            <a href="/pls/Browse/WRR.ViewWebCam?cam=first_divide">
                                <img src="/web-cam/cache?ref=first_divide_wb" alt="First Divide" />
                                First Divide
                            </a>
                        </td>
                        <td>
                            <a href="/pls/Browse/WRR.ViewWebCam?cam=church_butte">
                                <img src="/web-cam/cache?ref=church_butte_eb" alt="Church Butte" />
                                Church Butte
                            </a>
                        </td>
                        <td>
                            <a href="/pls/Browse/WRR.ViewWebCam?cam=black_butte">
                                <img src="/web-cam/cache?ref=black_butte_eb" alt="Black Butte" />
                                Black Butte
                            </a>
                        </td>
                        <td>
                            <a href="/pls/Browse/WRR.ViewWebCam?cam=halleck_ridge">
                                <img src="/web-cam/cache?ref=halleck_ridge_wb" alt="Halleck Ridge" />
                                Halleck Ridge
                            </a>
                        </td>
                    </tr>
                    <tr>
                        <td>
                            <a href="/pls/Browse/WRR.ViewWebCam?cam=strouss_hill">
                                <img src="/web-cam/cache?ref=strouss_hill_eb" alt="Strouss Hill" />
                                Strouss Hill
                            </a>
                        </td>
                        <td>
                            <a href="/pls/Browse/WRR.ViewWebCam?cam=arlington">
                                <img src="/web-cam/cache?ref=arlington_eb" alt="Arlington" />
                                Arlington
                            </a>
                        </td>
                        <td>
                            <a href="/pls/Browse/WRR.ViewWebCam?cam=vedauwoo">
                                <img src="/web-cam/cache?ref=vedauwoo_wb" alt="Vedauwoo" />
                                Vedauwoo
                            </a>
                        </td>
                        <td>
                            <a href="/pls/Browse/WRR.ViewWebCam?cam=roundtop">
                                <img src="/web-cam/cache?ref=roundtop_eb" alt="Roundtop" />
                                Roundtop
                            </a>
                        </td>
                        <td>
                            <a href="/pls/Browse/WRR.ViewWebCam?cam=pine_bluffs">
                                <img src="/web-cam/cache?ref=pine_bluffs_wb" alt="Pine Bluffs" />
                                Pine Bluffs
                            </a>
                        </td>
                    </tr>
                </table>
            </body>
            </html>
        """.trimIndent()

        val extraction = com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.parseWebcamsFromHtml(
            html = galleryHtml,
            baseUrl = "https://www.wyoroad.info/Highway/WebCameras/I80.html",
            host = "https://www.wyoroad.info",
            route = com.wyoroad.conditions.data.model.RoadRoute.I80
        )

        assertEquals(10, extraction.webcams.size)

        val expectedSegments = mapOf(
            "evanston_poe_eb" to "I80_MM0_6",
            "first_divide_wb" to "I80_MM6_18",
            "church_butte_eb" to "I80_MM39_57",
            "black_butte_eb" to "I80_MM130_142",
            "halleck_ridge_wb" to "I80_MM235_255",
            "strouss_hill_eb" to "I80_MM279_290",
            "arlington_eb" to "I80_MM272_279",
            "vedauwoo_wb" to "I80_MM323_335",
            "roundtop_eb" to "I80_MM348_359",
            "pine_bluffs_wb" to "I80_MM401_402"
        )

        val catalog = WyomingCorridorCatalog.i80Segments
        val lastSeg = catalog.last()
        for ((refKey, expectedId) in expectedSegments) {
            val cam = extraction.webcams.first { it.imageUrl.contains(refKey) }
            val mp = com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.effectiveWebcamMilepost(
                cam,
                com.wyoroad.conditions.data.model.RoadRoute.I80
            )
            assertTrue("Expected milepost for $refKey", mp != null)
            val bestSegment = catalog.minByOrNull { ref ->
                com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.matchDistanceFallback(
                    mp = mp,
                    ref = ref,
                    isLastSegment = (ref === lastSeg)
                )
            }
            assertEquals("Wrong segment for $refKey (mp=$mp)", expectedId, bestSegment?.id)
        }
    }

    @Test
    fun `mergeDuplicateWebcams prefers detailed subpage metadata over shallow gallery stub`() {
        val shallowStub = com.wyoroad.conditions.data.model.RoadWebcam(
            id = "cam_1",
            title = "Kamera WYDOT",
            directionLabel = null,
            milepost = null,
            imageUrl = "http://www.wyoroad.info/web-cam/cache?ref=arlington_eb",
            pageUrl = "https://www.wyoroad.info/Highway/WebCameras/I80.html"
        )
        val detailedSubpage = com.wyoroad.conditions.data.model.RoadWebcam(
            id = "cam_1",
            title = "I-80 Arlington Eastbound",
            directionLabel = "Widok na wschód (EB)",
            milepost = 272.1,
            imageUrl = "https://www.wyoroad.info/web-cam/cache?ref=arlington_eb",
            pageUrl = "https://www.wyoroad.info/pls/Browse/WRR.ViewWebCam?cam=arlington"
        )

        val merged = com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.mergeDuplicateWebcams(
            listOf(shallowStub, detailedSubpage)
        )
        assertEquals(1, merged.size)
        assertEquals("I-80 Arlington Eastbound", merged.first().title)
        assertEquals(272.1, merged.first().milepost ?: 0.0, 0.01)
        assertEquals("Widok na wschód (EB)", merged.first().directionLabel)
    }

    @Test
    fun `airport RWIS stations do not falsely match Rock Springs airport and ArcGIS ignores OBJECTID`() {
        val rockSpringsExit104 = WyomingCorridorCatalog.i80Segments.first { it.id == "I80_MM104_111" }
        val cheyenneAirport = com.wyoroad.conditions.data.model.RoadWeatherSensor(
            stationName = "Cheyenne Airport RWIS",
            milepost = null,
            airTempF = 30
        )
        val rawlinsAirport = com.wyoroad.conditions.data.model.RoadWeatherSensor(
            stationName = "Rawlins Airport",
            milepost = null,
            airTempF = 24
        )
        assertFalse(
            com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.matchSensorToReference(
                cheyenneAirport,
                rockSpringsExit104
            )
        )
        assertFalse(
            com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.matchSensorToReference(
                rawlinsAirport,
                rockSpringsExit104
            )
        )

        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val mercatorCam = json.parseToJsonElement(
            """
            {
              "attributes": {
                "OBJECTID": 108,
                "CAM_NAME": "I-80 Bitter Creek",
                "IMAGE_URL": "https://www.wyoroad.info/web-cam/cache?ref=bitter_creek_wb"
              },
              "geometry": { "x": -12084154.0, "y": 5106570.0 }
            }
            """.trimIndent()
        ) as kotlinx.serialization.json.JsonObject

        val parsed = com.wyoroad.conditions.data.source.WydotArcGisDataSource.parseArcGisWebcamFeature(mercatorCam)
        assertTrue(parsed != null)
        assertTrue("OBJECTID must not become milepost", parsed?.webcam?.milepost == null)
        assertTrue("Web Mercator geometry should convert to Wyoming lat/lng", parsed?.point != null)
        assertTrue((parsed?.point?.lat ?: 0.0) in 41.0..42.5)
    }

    @Test
    fun `composite merge does not duplicate HTML-assigned webcam onto an adjacent segment from ArcGIS`() =
        kotlinx.coroutines.runBlocking {
            val segA = WyomingCorridorCatalog.i80Segments.first { it.id == "I80_MM272_279" }
            val segB = WyomingCorridorCatalog.i80Segments.first { it.id == "I80_MM279_290" }
            val cam = com.wyoroad.conditions.data.model.RoadWebcam(
                id = "cam_arlington",
                title = "Arlington EB",
                milepost = 272.1,
                imageUrl = "https://www.wyoroad.info/web-cam/cache?ref=arlington_eb"
            )
            fun makeSeg(ref: WyomingCorridorCatalog.CorridorReference, cams: List<com.wyoroad.conditions.data.model.RoadWebcam>) =
                com.wyoroad.conditions.data.model.RoadSegment(
                    id = ref.id,
                    route = ref.route,
                    routeLabel = ref.routeLabel,
                    name = ref.displayName,
                    fromLocation = ref.fromLocation,
                    toLocation = ref.toLocation,
                    mileMarkerStart = ref.mileStart,
                    mileMarkerEnd = ref.mileEnd,
                    surfaceCondition = SurfaceCondition.DRY,
                    conditionDetailPl = "Sucho",
                    warnings = emptyList(),
                    warningDetailsPl = emptyList(),
                    vslSpeedMph = ref.defaultMaxMph,
                    isVslActive = false,
                    isClosed = false,
                    updatedAtMillis = 1000L,
                    updatedTimeText = "10:00",
                    coordinates = ref.geometry,
                    centerLat = ref.centerLat,
                    centerLng = ref.centerLng,
                    sourceLabel = "test",
                    webcams = cams
                )

            val htmlDs = object : com.wyoroad.conditions.data.source.RoadDataSource {
                override val sourceName = "WYDOT 511"
                override suspend fun fetchRoute(route: com.wyoroad.conditions.data.model.RoadRoute) =
                    Result.success(
                        com.wyoroad.conditions.data.source.RoadFeedPayload(
                            route = route,
                            segments = listOf(makeSeg(segA, listOf(cam)), makeSeg(segB, emptyList())),
                            fetchedAtMillis = 2000L,
                            sourceLabel = sourceName
                        )
                    )
            }
            val arcDs = object : com.wyoroad.conditions.data.source.RoadDataSource {
                override val sourceName = "ArcGIS"
                override suspend fun fetchRoute(route: com.wyoroad.conditions.data.model.RoadRoute) =
                    Result.success(
                        com.wyoroad.conditions.data.source.RoadFeedPayload(
                            route = route,
                            segments = listOf(makeSeg(segA, emptyList()), makeSeg(segB, listOf(cam))),
                            fetchedAtMillis = 1000L,
                            sourceLabel = sourceName
                        )
                    )
            }

            val merged = com.wyoroad.conditions.data.source.CompositeWydotDataSource(arcDs, htmlDs)
                .fetchRoute(com.wyoroad.conditions.data.model.RoadRoute.I80)
                .getOrThrow()
                .segments
            assertEquals(1, merged.first { it.id == "I80_MM272_279" }.webcams.size)
            assertEquals(0, merged.first { it.id == "I80_MM279_290" }.webcams.size)
        }

    @Test
    fun `isWyomingSiteUrl and HTML parsers strictly accept wyoroad_info and reject third-party domains`() {
        assertTrue(com.wyoroad.conditions.data.source.WydotConstants.isWyomingSiteUrl("https://www.wyoroad.info/pls/Browse/WRR.RoutesResults?SelectedRoute=I80"))
        assertTrue(com.wyoroad.conditions.data.source.WydotConstants.isWyomingSiteUrl("https://wyoroad.info/Highway/WebCameras/I80.html"))
        assertTrue(com.wyoroad.conditions.data.source.WydotConstants.isWyomingSiteUrl("https://map.wyoroad.info/wtimap/index.html"))
        assertFalse(com.wyoroad.conditions.data.source.WydotConstants.isWyomingSiteUrl("https://services3.arcgis.com/HVjI8GKrRtjcQ4Ry/arcgis/rest/services"))
        assertFalse(com.wyoroad.conditions.data.source.WydotConstants.isWyomingSiteUrl("https://wyoroad.info.evil.com/web-cam/cache?ref=arlington"))
        assertFalse(com.wyoroad.conditions.data.source.WydotConstants.isWyomingSiteUrl("javascript:alert(1)"))

        val mixedHtml = """
            <html>
            <body>
                <a href="https://www.wyoroad.info/Highway/WebCameras/Arlington.html">Arlington Camera</a>
                <a href="https://services3.arcgis.com/external/webcam">External ArcGIS Camera</a>
                <a href="https://www.wyoroad.info/pls/Browse/wl.weather?SelectedRoute=I80">I-80 RWIS</a>
                <a href="https://example.com/rwis">External Weather</a>
                <img src="https://www.wyoroad.info/web-cam/cache?ref=arlington_eb" alt="I-80 Arlington EB" />
                <img src="https://cdn.example.com/web-cam/cache?ref=arlington_wb" alt="I-80 Arlington WB" />
            </body>
            </html>
        """.trimIndent()

        val links = com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.discoverLinkedSensorAndCameraUrls(
            html = mixedHtml,
            baseUrl = "https://www.wyoroad.info/Highway/WebCameras/I80.html",
            host = "https://www.wyoroad.info",
            route = com.wyoroad.conditions.data.model.RoadRoute.I80
        )
        assertTrue(links.cameraUrls.all { com.wyoroad.conditions.data.source.WydotConstants.isWyomingSiteUrl(it) })
        assertTrue(links.sensorUrls.all { com.wyoroad.conditions.data.source.WydotConstants.isWyomingSiteUrl(it) })
        assertFalse(links.cameraUrls.any { it.contains("arcgis.com") })
        assertFalse(links.sensorUrls.any { it.contains("example.com") })

        val webcams = com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.parseWebcamsFromHtml(
            html = mixedHtml,
            baseUrl = "https://www.wyoroad.info/Highway/WebCameras/I80.html",
            host = "https://www.wyoroad.info",
            route = com.wyoroad.conditions.data.model.RoadRoute.I80
        ).webcams
        assertEquals(1, webcams.size)
        assertTrue(webcams.first().imageUrl.startsWith("https://www.wyoroad.info/"))
    }

    @Test
    fun `deduplicates linked thumbnail full-size image and script cache-buster for the same camera`() {
        val html = """
            <html>
            <body>
                <h1>I-80 Arlington (MP 272)</h1>
                <a href="https://www.wyoroad.info/Highway/WebCameras/I80/Arlington_EB.jpg">
                    <img src="https://www.wyoroad.info/Highway/WebCameras/I80/thumbs/Arlington_EB_thumb.jpg?v=12" alt="Arlington Eastbound MP 272" />
                </a>
                <script>
                    var refreshUrl = "https://wyoroad.info/Highway/WebCameras/I80/Arlington_EB.jpg?t=1733160000";
                </script>
            </body>
            </html>
        """.trimIndent()

        val webcams = com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.parseWebcamsFromHtml(
            html = html,
            baseUrl = "https://www.wyoroad.info/Highway/WebCameras/Arlington.html",
            host = "https://www.wyoroad.info",
            route = com.wyoroad.conditions.data.model.RoadRoute.I80
        ).webcams

        assertEquals(1, webcams.size)
        assertEquals(
            "https://www.wyoroad.info/Highway/WebCameras/I80/Arlington_EB.jpg",
            webcams.first().imageUrl
        )
    }

    @Test
    fun `mergeDuplicateWebcams collapses host cache-buster and cross-endpoint duplicates while preserving EB and WB views`() {
        val dupEb1 = com.wyoroad.conditions.data.model.RoadWebcam(
            id = "old_1",
            title = "Arlington EB",
            directionLabel = "Widok na wschód (EB)",
            milepost = 272.1,
            imageUrl = "https://www.wyoroad.info/Highway/WebCameras/I80/Arlington_EB.jpg?t=100",
            pageUrl = "https://www.wyoroad.info/Highway/WebCameras/Arlington.html"
        )
        val dupEb2 = com.wyoroad.conditions.data.model.RoadWebcam(
            id = "old_2",
            title = "Kamera WYDOT",
            directionLabel = null,
            milepost = null,
            imageUrl = "http://wyoroad.info/Highway/WebCameras/I80/thumbs/Arlington_EB_thumb.jpg?cb=200",
            pageUrl = "https://wyoroad.info/Highway/WebCameras/I80.html"
        )
        val dupEbCache = com.wyoroad.conditions.data.model.RoadWebcam(
            id = "old_3",
            title = "Arlington East",
            directionLabel = null,
            milepost = 272.1,
            imageUrl = "https://www.wyoroad.info/web-cam/cache?ref=arlington_east&ts=300",
            pageUrl = "https://www.wyoroad.info/pls/Browse/WRR.ViewWebCam?cam=arlington"
        )
        val distinctWb = com.wyoroad.conditions.data.model.RoadWebcam(
            id = "old_4",
            title = "Arlington WB",
            directionLabel = "Widok na zachód (WB)",
            milepost = 272.1,
            imageUrl = "https://www.wyoroad.info/Highway/WebCameras/I80/Arlington_WB.jpg",
            pageUrl = "https://www.wyoroad.info/Highway/WebCameras/Arlington.html"
        )
        val distinctDryCreek = com.wyoroad.conditions.data.model.RoadWebcam(
            id = "old_5",
            title = "Dry Creek EB",
            directionLabel = "Widok na wschód (EB)",
            milepost = 272.0,
            imageUrl = "https://www.wyoroad.info/Highway/WebCameras/I80/DryCreek_EB.jpg",
            pageUrl = "https://www.wyoroad.info/Highway/WebCameras/Arlington.html"
        )

        val merged = com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser.mergeDuplicateWebcams(
            listOf(dupEb2, dupEbCache, dupEb1, distinctWb, distinctDryCreek)
        )

        assertEquals(3, merged.size)
        assertTrue(merged.any { it.directionLabel?.contains("EB") == true && it.imageUrl.contains("Arlington_EB.jpg") })
        assertTrue(merged.any { it.directionLabel?.contains("WB") == true && it.imageUrl.contains("Arlington_WB.jpg") })
        assertTrue(merged.any { it.imageUrl.contains("DryCreek_EB.jpg") })
    }
}
