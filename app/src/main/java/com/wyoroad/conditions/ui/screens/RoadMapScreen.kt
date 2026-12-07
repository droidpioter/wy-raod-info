package com.wyoroad.conditions.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.wyoroad.conditions.data.model.RoadRoute
import com.wyoroad.conditions.data.model.RoadSegment
import com.wyoroad.conditions.data.model.RoadWebcam
import com.wyoroad.conditions.data.model.StatusColorTier
import com.wyoroad.conditions.data.source.WydotConstants
import com.wyoroad.conditions.ui.WyoRoadUiState
import com.wyoroad.conditions.ui.components.CircularSpeedLimitSign
import com.wyoroad.conditions.ui.components.ErrorStateCard
import com.wyoroad.conditions.ui.components.FullscreenWebcamDialog
import com.wyoroad.conditions.ui.components.SensorsDetailSection
import com.wyoroad.conditions.ui.components.WarningBadgeRow
import com.wyoroad.conditions.ui.components.WebcamsCarouselSection
import com.wyoroad.conditions.ui.components.accentColor
import com.wyoroad.conditions.ui.components.openWyoroadInBrowser
import com.wyoroad.conditions.ui.theme.InterstateBlue
import com.wyoroad.conditions.ui.theme.StatusCautionAmber
import com.wyoroad.conditions.ui.theme.StatusDangerRed
import com.wyoroad.conditions.ui.theme.StatusDryGreen
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File
import java.util.Locale

private val CartoDarkMatterTileSource = XYTileSource(
    "CartoDarkMatter",
    0,
    19,
    256,
    ".png",
    arrayOf(
        "https://a.basemaps.cartocdn.com/dark_all/",
        "https://b.basemaps.cartocdn.com/dark_all/",
        "https://c.basemaps.cartocdn.com/dark_all/"
    ),
    "© OpenStreetMap • CARTO"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoadMapScreen(
    uiState: WyoRoadUiState,
    onSelectRoute: (RoadRoute) -> Unit,
    onSelectSegment: (String?) -> Unit,
    onRefresh: () -> Unit,
    onOpenDriveForSegment: (RoadSegment) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var sheetSegment by remember { mutableStateOf<RoadSegment?>(null) }
    var activeWebcam by remember { mutableStateOf<RoadWebcam?>(null) }

    // Konfiguracja OSMDroid bez uprawnień do pamięci masowej i bez żadnych kluczy API
    remember(context) {
        Configuration.getInstance().apply {
            userAgentValue = WydotConstants.USER_AGENT
            osmdroidBasePath = context.cacheDir
            osmdroidTileCache = File(context.cacheDir, "osmdroid_tiles").apply { mkdirs() }
        }
        true
    }

    val mapView = remember(context) {
        MapView(context).apply {
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(6.8)
            controller.setCenter(GeoPoint(42.15, -107.55))
        }
    }

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onDetach()
        }
    }

    var lastZoomKey by remember { mutableStateOf<String?>(null) }

    Box(modifier = modifier.fillMaxSize()) {
        if (uiState.errorMessagePl != null && uiState.segments.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                ErrorStateCard(
                    errorMessagePl = uiState.errorMessagePl,
                    route = uiState.selectedRoute,
                    onRetry = onRefresh
                )
            }
        } else {
            AndroidView(
                factory = { mapView },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("osm_map_view"),
                update = { view ->
                    val desiredTileSource = if (uiState.isDarkTheme) {
                        CartoDarkMatterTileSource
                    } else {
                        TileSourceFactory.MAPNIK
                    }
                    if (view.tileProvider.tileSource.name() != desiredTileSource.name()) {
                        view.setTileSource(desiredTileSource)
                    }

                    view.overlays.clear()

                    // Rysowanie pokolorowanych odcinków dróg
                    uiState.segments.forEach { segment ->
                        val geoPoints = segment.coordinates.map { GeoPoint(it.lat, it.lng) }
                        if (geoPoints.size >= 2) {
                            val isSelected = sheetSegment?.id == segment.id || uiState.selectedSegmentId == segment.id
                            val polyline = Polyline(view).apply {
                                setPoints(geoPoints)
                                outlinePaint.color = segment.surfaceCondition.tier.accentColor().toArgb()
                                outlinePaint.strokeWidth = if (isSelected) 20f else 13f
                                outlinePaint.strokeCap = Paint.Cap.ROUND
                                outlinePaint.strokeJoin = Paint.Join.ROUND
                                setOnClickListener { _, _, _ ->
                                    sheetSegment = segment
                                    onSelectSegment(segment.id)
                                    true
                                }
                            }
                            view.overlays.add(polyline)
                        }
                    }

                    // Znaczniki VSL / zamknięcia na środku każdego odcinka
                    uiState.segments.forEach { segment ->
                        val marker = Marker(view).apply {
                            position = GeoPoint(segment.centerLat, segment.centerLng)
                            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                            icon = createSpeedBadgeDrawable(context, segment)
                            title = "${segment.routeLabel}: ${segment.name}"
                            setOnMarkerClickListener { _, _ ->
                                sheetSegment = segment
                                onSelectSegment(segment.id)
                                true
                            }
                        }
                        view.overlays.add(marker)
                    }

                    val zoomKey = "${uiState.selectedRoute.id}_${uiState.segments.size}_${uiState.selectedSegmentId}"
                    if (lastZoomKey != zoomKey && uiState.segments.isNotEmpty()) {
                        lastZoomKey = zoomKey
                        val highlighted = uiState.segments.firstOrNull { it.id == uiState.selectedSegmentId }
                        if (highlighted != null) {
                            view.controller.animateTo(
                                GeoPoint(highlighted.centerLat, highlighted.centerLng),
                                9.2,
                                500L
                            )
                            sheetSegment = highlighted
                        } else {
                            val allPoints = uiState.segments.flatMap { it.coordinates }
                            if (allPoints.size >= 2) {
                                val minLat = allPoints.minOf { it.lat }
                                val maxLat = allPoints.maxOf { it.lat }
                                val minLng = allPoints.minOf { it.lng }
                                val maxLng = allPoints.maxOf { it.lng }
                                val box = BoundingBox(
                                    maxLat + 0.35,
                                    maxLng + 0.45,
                                    minLat - 0.35,
                                    minLng - 0.45
                                )
                                view.post {
                                    runCatching { view.zoomToBoundingBox(box, true, 72) }
                                }
                            }
                        }
                    }

                    view.invalidate()
                }
            )

            // Nakładka u góry: filtr dróg + legenda
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RoadRoute.entries.forEach { route ->
                        val selected = uiState.selectedRoute == route
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectRoute(route) },
                            label = {
                                Text(
                                    text = route.displayName,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                                selectedContainerColor = InterstateBlue,
                                selectedLabelColor = Color.White
                            ),
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LegendDot(color = StatusDryGreen, label = "Sucho")
                        LegendDot(color = StatusCautionAmber, label = "Mokro / Śnieg")
                        LegendDot(color = StatusDangerRed, label = "Lód / Zamknięte")
                    }
                }
            }

            // Przyciski +/- zoom po prawej stronie
            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalIconButton(
                    onClick = { mapView.controller.zoomIn() },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Filled.Add, contentDescription = "Przybliż mapę")
                }
                FilledTonalIconButton(
                    onClick = { mapView.controller.zoomOut() },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Filled.Remove, contentDescription = "Oddal mapę")
                }
            }

            // Atrybucja OpenStreetMap / CARTO nad paskiem odcinków
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                    modifier = Modifier
                        .align(Alignment.End)
                        .padding(end = 12.dp)
                ) {
                    Text(
                        text = "© OpenStreetMap • CARTO",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }

                if (uiState.segments.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        uiState.segments.forEach { seg ->
                            val accent = seg.surfaceCondition.tier.accentColor()
                            Surface(
                                onClick = {
                                    sheetSegment = seg
                                    onSelectSegment(seg.id)
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                                border = BorderStroke(1.5.dp, accent),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = seg.fromLocation.substringBefore(" ("),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (seg.isClosed) "ZAMKN." else "${seg.vslSpeedMph ?: "--"} mph",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = accent,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Dolny panel ze szczegółami po dotknięciu odcinka na mapie
    sheetSegment?.let { seg ->
        ModalBottomSheet(
            onDismissRequest = { sheetSegment = null },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${seg.routeLabel}: ${seg.name}",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.size(4.dp))
                        Text(
                            text = String.format(
                                Locale.US,
                                "MM %.0f – MM %.0f (%.0f mi)",
                                seg.mileMarkerStart,
                                seg.mileMarkerEnd,
                                seg.lengthMiles
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    CircularSpeedLimitSign(
                        speedMph = seg.vslSpeedMph,
                        isClosed = seg.isClosed,
                        isVslReduced = seg.isVslActive,
                        size = 82.dp
                    )
                }

                Spacer(modifier = Modifier.size(12.dp))

                Text(
                    text = "${seg.surfaceCondition.labelPl} — ${seg.conditionDetailPl}",
                    style = MaterialTheme.typography.titleMedium,
                    color = seg.surfaceCondition.tier.accentColor(),
                    fontWeight = FontWeight.Bold
                )

                if (seg.warnings.isNotEmpty()) {
                    Spacer(modifier = Modifier.size(10.dp))
                    WarningBadgeRow(
                        warnings = seg.warnings,
                        useFullLabels = true,
                        weightClosureLbs = seg.weightClosureThresholdLbs
                    )
                }

                if (seg.webcams.isNotEmpty()) {
                    Spacer(modifier = Modifier.size(12.dp))
                    WebcamsCarouselSection(
                        webcams = seg.webcams,
                        onWebcamClick = { activeWebcam = it }
                    )
                }

                if (seg.sensors.isNotEmpty()) {
                    Spacer(modifier = Modifier.size(12.dp))
                    SensorsDetailSection(sensors = seg.sensors)
                }

                Spacer(modifier = Modifier.size(8.dp))
                Text(
                    text = "Aktualizacja: ${seg.updatedTimeText} • ${seg.sourceLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.size(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { openWyoroadInBrowser(context, seg.route) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("wyoroad.info")
                    }
                    Button(
                        onClick = {
                            sheetSegment = null
                            onOpenDriveForSegment(seg)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Filled.DirectionsCar, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Tryb jazdy")
                    }
                }
            }
        }
    }

    activeWebcam?.let { cam ->
        FullscreenWebcamDialog(
            webcam = cam,
            onDismiss = { activeWebcam = null }
        )
    }
}

private fun createSpeedBadgeDrawable(context: Context, segment: RoadSegment): BitmapDrawable {
    val density = context.resources.displayMetrics.density
    val widthPx = (52f * density).toInt()
    val heightPx = (32f * density).toInt()
    val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val bgColor = when {
        segment.isClosed -> StatusDangerRed.toArgb()
        segment.surfaceCondition.tier == StatusColorTier.RED -> StatusDangerRed.toArgb()
        segment.surfaceCondition.tier == StatusColorTier.YELLOW -> 0xFF1E293B.toInt()
        else -> 0xFF0F172A.toInt()
    }
    val borderColor = segment.surfaceCondition.tier.accentColor().toArgb()

    val rect = RectF(2f * density, 2f * density, widthPx - 2f * density, heightPx - 2f * density)
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = bgColor
        style = Paint.Style.FILL
    }
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = borderColor
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }
    val radius = 8f * density
    canvas.drawRoundRect(rect, radius, radius, fillPaint)
    canvas.drawRoundRect(rect, radius, radius, strokePaint)

    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = 13f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    val label = if (segment.isClosed) "X" else (segment.vslSpeedMph?.toString() ?: "--")
    val textY = heightPx / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
    canvas.drawText(label, widthPx / 2f, textY, textPaint)

    return BitmapDrawable(context.resources, bitmap)
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(
            modifier = Modifier.size(10.dp),
            shape = CircleShape,
            color = color
        ) {}
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
