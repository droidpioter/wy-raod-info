package com.wyoroad.conditions.data.source

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.wyoroad.conditions.data.model.LatLngPoint
import com.wyoroad.conditions.data.model.RoadRoute
import com.wyoroad.conditions.data.model.RoadWarningType
import com.wyoroad.conditions.data.model.SurfaceCondition
import com.wyoroad.conditions.data.reference.WyomingCorridorCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.util.Collections
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.exp

data class CapturedWydotRecord(
    val text: String,
    val condition: SurfaceCondition,
    val warnings: List<RoadWarningType>,
    val vslSpeedMph: Int?,
    val mileStart: Double?,
    val mileEnd: Double?,
    val point: LatLngPoint?,
    val fromJsonPayload: Boolean
)

/**
 * Opcjonalny ekstraktor runtime oparty na bezgłowym Android WebView.
 * Uruchamiany wyłącznie wtedy, gdy bezpośrednie zapytania REST/HTML zwrócą
 * dynamiczną powłokę SPA (React / Esri JS) bez otwartego API tekstowego.
 * Przechwytuje odpowiedzi `fetch`/`XMLHttpRequest` wysyłane przez oficjalną stronę WYDOT.
 */
interface WydotLivePageExtractor {
    suspend fun extractRouteRecords(route: RoadRoute): List<CapturedWydotRecord>
}

object WydotCapturedPayloadParser {

    private val json = Json { ignoreUnknownKeys = true }

    fun decodeJsString(raw: String?): String? {
        if (raw == null || raw == "null") return null
        return runCatching {
            json.parseToJsonElement(raw).jsonPrimitiveOrNull()?.contentOrNull
        }.getOrNull()
    }

    fun parseCapturedJsonPayload(
        rawBody: String,
        route: RoadRoute,
        catalog: List<WyomingCorridorCatalog.CorridorReference> = WyomingCorridorCatalog.segmentsForRoute(route)
    ): List<CapturedWydotRecord> {
        val trimmed = rawBody.trim()
        if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return emptyList()
        if (trimmed.length > 2_500_000) return emptyList()

        val root = runCatching { json.parseToJsonElement(trimmed) }.getOrNull() ?: return emptyList()
        val objects = mutableListOf<JsonObject>()
        collectFeatureObjects(root, objects, depth = 0)

        val records = mutableListOf<CapturedWydotRecord>()
        for (obj in objects) {
            val propsObj = (obj["attributes"] as? JsonObject)
                ?: (obj["properties"] as? JsonObject)
                ?: obj

            val propTextMap = propsObj.entries.associate { (k, v) ->
                k.lowercase(Locale.US) to (v.jsonPrimitiveOrNull()?.contentOrNull ?: "")
            }

            // Ignorujemy obiekty stylów/legendy/kamer
            if (propTextMap.containsKey("renderer") || propTextMap.containsKey("drawinginfo") ||
                propTextMap.keys.any { it.contains("camera") || it.contains("webcam") }
            ) {
                continue
            }

            val allText = propTextMap.values.filter { it.isNotBlank() && it != "null" }.joinToString(" | ")
            if (allText.length < 6) continue

            val statusRaw = propTextMap.entries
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

            val condition = WydotConditionParser.parseSurfaceCondition(statusRaw)
            val warnings = WydotConditionParser.parseWarnings(allText)
            val speedAttr = listOf("vsl", "speed_limit", "speedlimit", "posted_speed", "variable_speed", "cur_speed")
                .firstNotNullOfOrNull { key ->
                    propTextMap.entries.firstOrNull { (k, _) ->
                        k.contains(key) &&
                            !k.contains("wind") && !k.contains("gust") &&
                            !k.contains("id") && !k.contains("code") &&
                            !k.contains("station") && !k.contains("length") &&
                            !k.contains("mile") && !k.contains("mp")
                    }?.value?.trim()?.takeWhile { it.isDigit() }?.toIntOrNull()
                        ?.takeIf { it in 25..80 && it % 5 == 0 }
                }
            val vslSpeed = speedAttr ?: WydotConditionParser.extractVslSpeedMph(allText)

            if (condition == SurfaceCondition.UNKNOWN && vslSpeed == null && warnings.isEmpty()) {
                continue
            }

            val point = extractGeometryPoint(obj["geometry"])
            if (WydotConditionParser.mentionsConflictingRoute(allText, route)) continue

            val matchesRouteText = WydotConditionParser.mentionsRoute(allText, route)
            val matchesPoint = point != null && catalog.any { ref ->
                ref.geometry.any { polyPt ->
                    val dLat = point.lat - polyPt.lat
                    val dLng = point.lng - polyPt.lng
                    dLat * dLat + dLng * dLng < 0.004
                }
            }
            if (!matchesRouteText && !matchesPoint) continue

            val mpStart = propTextMap.entries.firstOrNull {
                (it.key.contains("start") || it.key.contains("beg") || it.key.contains("from")) &&
                    (it.key.contains("mp") || it.key.contains("mile") || it.key.contains("rm"))
            }?.value?.toDoubleOrNull()
            val mpEnd = propTextMap.entries.firstOrNull {
                (it.key.contains("end") || it.key.contains("to")) &&
                    (it.key.contains("mp") || it.key.contains("mile") || it.key.contains("rm"))
            }?.value?.toDoubleOrNull()

            val range = if (mpStart != null && mpEnd != null) {
                minOf(mpStart, mpEnd) to maxOf(mpStart, mpEnd)
            } else {
                WydotConditionParser.extractMileMarkerRange(allText)
            }

            records += CapturedWydotRecord(
                text = statusRaw,
                condition = condition,
                warnings = warnings,
                vslSpeedMph = vslSpeed,
                mileStart = range?.first,
                mileEnd = range?.second,
                point = point,
                fromJsonPayload = true
            )
        }
        return records
    }

    private fun collectFeatureObjects(
        element: JsonElement,
        out: MutableList<JsonObject>,
        depth: Int
    ) {
        if (depth > 5 || out.size >= 400) return
        when (element) {
            is JsonArray -> element.forEach { collectFeatureObjects(it, out, depth + 1) }
            is JsonObject -> {
                val features = element["features"] as? JsonArray
                if (features != null) {
                    features.forEach { el ->
                        (el as? JsonObject)?.let { out += it }
                    }
                    return
                }
                if (element.containsKey("attributes") || element.containsKey("properties")) {
                    out += element
                    return
                }
                val looksLikeSingleRecord = element.keys.any { k ->
                    val kl = k.lowercase(Locale.US)
                    kl.contains("route") || kl.contains("condition") || kl.contains("vsl") || kl.contains("road")
                }
                if (looksLikeSingleRecord) {
                    out += element
                } else {
                    element.values.forEach { collectFeatureObjects(it, out, depth + 1) }
                }
            }
            else -> Unit
        }
    }

    private fun extractGeometryPoint(geometryEl: JsonElement?): LatLngPoint? {
        val obj = geometryEl as? JsonObject ?: return null
        val paths = obj["paths"] as? JsonArray
        if (paths != null && paths.isNotEmpty()) {
            val firstPath = paths.firstOrNull() as? JsonArray ?: return null
            val pt = firstPath.firstOrNull() as? JsonArray ?: return null
            val lng = pt.getOrNull(0)?.jsonPrimitiveOrNull()?.doubleOrNull ?: return null
            val lat = pt.getOrNull(1)?.jsonPrimitiveOrNull()?.doubleOrNull ?: return null
            return toWgs84IfNeeded(lat, lng)
        }
        val coords = obj["coordinates"] as? JsonArray
        if (coords != null && coords.size >= 2) {
            val first = coords.firstOrNull()
            if (first is JsonArray) {
                val lng = first.getOrNull(0)?.jsonPrimitiveOrNull()?.doubleOrNull ?: return null
                val lat = first.getOrNull(1)?.jsonPrimitiveOrNull()?.doubleOrNull ?: return null
                return toWgs84IfNeeded(lat, lng)
            } else {
                val lng = coords.getOrNull(0)?.jsonPrimitiveOrNull()?.doubleOrNull ?: return null
                val lat = coords.getOrNull(1)?.jsonPrimitiveOrNull()?.doubleOrNull ?: return null
                return toWgs84IfNeeded(lat, lng)
            }
        }
        val x = obj["x"]?.jsonPrimitiveOrNull()?.doubleOrNull
        val y = obj["y"]?.jsonPrimitiveOrNull()?.doubleOrNull
        if (x != null && y != null) {
            return toWgs84IfNeeded(y, x)
        }
        return null
    }

    private fun toWgs84IfNeeded(latOrY: Double, lngOrX: Double): LatLngPoint? {
        if (latOrY in 40.0..46.0 && lngOrX in -112.0..-103.5) {
            return LatLngPoint(lat = latOrY, lng = lngOrX)
        }
        // Konwersja z Web Mercator (EPSG:3857) używanego czasem domyślnie przez ArcGIS JS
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

    fun parseRenderedDomLines(bodyText: String, route: RoadRoute): List<CapturedWydotRecord> {
        val records = mutableListOf<CapturedWydotRecord>()
        for (rawLine in bodyText.lineSequence()) {
            val line = rawLine.trim()
            if (line.length !in 20..350) continue
            val lower = line.lowercase(Locale.US)
            if (lower.contains("legend") || lower.contains("copyright") ||
                lower.contains("disclaimer") || lower.contains("privacy") ||
                lower.contains("511 notify") || lower.contains("dial 511") ||
                lower.contains("select a route")
            ) {
                continue
            }
            if (WydotConditionParser.mentionsConflictingRoute(line, route)) continue
            val range = WydotConditionParser.extractMileMarkerRange(line)
            val mentionsRoute = WydotConditionParser.mentionsRoute(line, route)
            if (!mentionsRoute && range == null) continue

            val cond = WydotConditionParser.parseSurfaceCondition(line)
            val warnings = WydotConditionParser.parseWarnings(line)
            val vsl = WydotConditionParser.extractVslSpeedMph(line)
            if (cond == SurfaceCondition.UNKNOWN && warnings.isEmpty() && vsl == null) continue

            records += CapturedWydotRecord(
                text = line,
                condition = cond,
                warnings = warnings,
                vslSpeedMph = vsl,
                mileStart = range?.first,
                mileEnd = range?.second,
                point = null,
                fromJsonPayload = false
            )
        }
        return records
    }

    private fun JsonElement.jsonPrimitiveOrNull() = (this as? JsonPrimitive)
}

class WydotWebViewExtractor(
    private val appContext: Context
) : WydotLivePageExtractor {

    override suspend fun extractRouteRecords(route: RoadRoute): List<CapturedWydotRecord> {
        val urlsToTry = listOf(
            WydotConstants.WYOROAD_HOME_URL,
            WydotConstants.WYOROAD_WTIMAP_URL
        )

        for (targetUrl in urlsToTry) {
            val records = withTimeoutOrNull(8_000L) {
                loadAndInterceptUrl(targetUrl, route)
            }.orEmpty()
            if (records.isNotEmpty()) return records
        }
        return emptyList()
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private suspend fun loadAndInterceptUrl(
        targetUrl: String,
        route: RoadRoute
    ): List<CapturedWydotRecord> = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            val webView = WebView(appContext)
            val mainHandler = Handler(Looper.getMainLooper())
            val collected = Collections.synchronizedList(mutableListOf<CapturedWydotRecord>())
            val catalog = WyomingCorridorCatalog.segmentsForRoute(route)
            var finished = false
            var pollCount = 0
            var lastCollectedSize = 0
            var stablePolls = 0

            fun snapshotCollected(): List<CapturedWydotRecord> =
                synchronized(collected) { collected.toList() }

            fun completeOnce(result: List<CapturedWydotRecord>) {
                if (finished) return
                finished = true
                mainHandler.removeCallbacksAndMessages(null)
                runCatching {
                    webView.stopLoading()
                    webView.removeJavascriptInterface("WyoBridge")
                    webView.destroy()
                }
                if (cont.isActive) {
                    cont.resume(result)
                }
            }

            val hookJs = """
                (function() {
                    if (window.__wyoRoadHooked) return;
                    window.__wyoRoadHooked = true;
                    function notify(url, text) {
                        try {
                            if (!url || !text || text.length < 24 || !window.WyoBridge) return;
                            window.WyoBridge.onNetworkPayload(String(url), String(text));
                        } catch (e) {}
                    }
                    var origFetch = window.fetch;
                    if (origFetch) {
                        window.fetch = function() {
                            var reqUrl = '';
                            try {
                                reqUrl = (arguments[0] && arguments[0].url) ? arguments[0].url : String(arguments[0] || '');
                            } catch (e) {}
                            return origFetch.apply(this, arguments).then(function(resp) {
                                try {
                                    resp.clone().text().then(function(t) { notify(reqUrl, t); });
                                } catch (e) {}
                                return resp;
                            });
                        };
                    }
                    var origOpen = XMLHttpRequest.prototype.open;
                    var origSend = XMLHttpRequest.prototype.send;
                    XMLHttpRequest.prototype.open = function(method, url) {
                        this.__wyoUrl = url;
                        return origOpen.apply(this, arguments);
                    };
                    XMLHttpRequest.prototype.send = function() {
                        this.addEventListener('load', function() {
                            try {
                                var body = '';
                                if (this.responseType === '' || this.responseType === 'text') {
                                    body = this.responseText || '';
                                } else if (this.responseType === 'json' && this.response) {
                                    body = JSON.stringify(this.response);
                                }
                                notify(this.__wyoUrl || '', body);
                            } catch (e) {}
                        });
                        return origSend.apply(this, arguments);
                    };
                })();
            """.trimIndent()

            val replayEarlyApiJs = """
                (function() {
                    if (window.__wyoReplayDone || !window.performance || !window.fetch) return;
                    window.__wyoReplayDone = true;
                    try {
                        var entries = performance.getEntriesByType('resource') || [];
                        entries.forEach(function(e) {
                            var u = (e && e.name) ? String(e.name) : '';
                            var ul = u.toLowerCase();
                            if ((ul.indexOf('query') >= 0 || ul.indexOf('/api/') >= 0 ||
                                 ul.indexOf('.json') >= 0 || ul.indexOf('condition') >= 0 ||
                                 ul.indexOf('vsl') >= 0) &&
                                ul.indexOf('.js') < 0 && ul.indexOf('.css') < 0 &&
                                ul.indexOf('camera') < 0 && ul.indexOf('tile') < 0) {
                                window.fetch(u).catch(function(){});
                            }
                        });
                    } catch (err) {}
                })();
            """.trimIndent()

            val bridge = object {
                @JavascriptInterface
                fun onNetworkPayload(url: String, body: String) {
                    val lowerUrl = url.lowercase(Locale.US)
                    if ((lowerUrl.startsWith("http://") || lowerUrl.startsWith("https://")) &&
                        !WydotConstants.isWyomingSiteUrl(url)
                    ) {
                        return
                    }
                    if (lowerUrl.contains("webcam") || lowerUrl.contains("camera") ||
                        lowerUrl.contains(".png") || lowerUrl.contains(".jpg") ||
                        lowerUrl.contains(".webp") || lowerUrl.contains(".css") ||
                        lowerUrl.contains("tile") || lowerUrl.contains("basemap")
                    ) {
                        return
                    }
                    val parsed = WydotCapturedPayloadParser.parseCapturedJsonPayload(body, route, catalog)
                    if (parsed.isNotEmpty()) {
                        synchronized(collected) {
                            collected.addAll(parsed)
                        }
                        if (collected.size >= 15) {
                            mainHandler.post { completeOnce(snapshotCollected()) }
                        }
                    }
                }
            }

            webView.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                javaScriptCanOpenWindowsAutomatically = false
                cacheMode = WebSettings.LOAD_NO_CACHE
                userAgentString = WydotConstants.USER_AGENT
            }
            webView.addJavascriptInterface(bridge, "WyoBridge")

            val pollRunnable = object : Runnable {
                override fun run() {
                    if (finished) return
                    pollCount++
                    val currentSize = collected.size
                    if (currentSize > 0) {
                        if (currentSize == lastCollectedSize) {
                            stablePolls++
                        } else {
                            lastCollectedSize = currentSize
                            stablePolls = 0
                        }
                        if (stablePolls >= 2 || pollCount >= 8) {
                            completeOnce(snapshotCollected())
                            return
                        }
                    } else if (pollCount == 2) {
                        webView.evaluateJavascript(replayEarlyApiJs, null)
                    }

                    webView.evaluateJavascript(
                        "(function(){ return document.body ? document.body.innerText : ''; })();"
                    ) { rawResult ->
                        if (finished) return@evaluateJavascript
                        val unquoted = WydotCapturedPayloadParser.decodeJsString(rawResult)
                        if (!unquoted.isNullOrBlank()) {
                            val domRecords = WydotCapturedPayloadParser.parseRenderedDomLines(unquoted, route)
                            if (domRecords.isNotEmpty()) {
                                synchronized(collected) {
                                    collected.addAll(domRecords)
                                }
                                completeOnce(snapshotCollected())
                                return@evaluateJavascript
                            }
                        }
                        if (pollCount >= 9) {
                            completeOnce(snapshotCollected())
                        } else {
                            mainHandler.postDelayed(this, 1000L)
                        }
                    }
                }
            }

            webView.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val urlStr = request?.url?.toString() ?: return true
                    return !WydotConstants.isWyomingSiteUrl(urlStr)
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    view?.evaluateJavascript(hookJs, null)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    view?.evaluateJavascript(hookJs, null)
                    mainHandler.postDelayed(pollRunnable, 1400L)
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        Log.w("WydotWebView", "Main frame error on $targetUrl: ${error?.description}")
                        completeOnce(emptyList())
                    }
                }
            }

            cont.invokeOnCancellation {
                mainHandler.post { completeOnce(emptyList()) }
            }

            webView.loadUrl(targetUrl)
        }
    }
}
