package com.wyoroad.conditions.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wyoroad.conditions.data.model.RoadRoute
import com.wyoroad.conditions.data.model.RoadWebcam
import com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser
import com.wyoroad.conditions.ui.WyoRoadUiState
import com.wyoroad.conditions.ui.components.ErrorStateCard
import com.wyoroad.conditions.ui.components.FullscreenWebcamDialog
import com.wyoroad.conditions.ui.components.SensorsDetailSection
import com.wyoroad.conditions.ui.components.WebcamsCarouselSection
import com.wyoroad.conditions.ui.components.accentColor
import com.wyoroad.conditions.ui.components.containerColor
import com.wyoroad.conditions.ui.components.openCamerasOnWyoroad
import com.wyoroad.conditions.ui.theme.InterstateBlue
import com.wyoroad.conditions.ui.theme.InterstateBlueLight
import java.util.Locale

private enum class TelemetryFilter(val labelPl: String) {
    ALL("Wszystko"),
    CAMERAS("Kamery"),
    SENSORS("Sensory RWIS")
}

@Composable
fun CamerasAndSensorsScreen(
    uiState: WyoRoadUiState,
    onSelectRoute: (RoadRoute) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var filter by remember { mutableStateOf(TelemetryFilter.ALL) }
    var activeWebcam by remember { mutableStateOf<RoadWebcam?>(null) }

    val totalCameras = remember(uiState.segments) {
        uiState.segments.sumOf {
            WydotSensorAndWebcamParser.mergeDuplicateWebcams(it.webcams).distinctBy { cam -> cam.id }.size
        }
    }
    val totalSensors = remember(uiState.segments) {
        uiState.segments.sumOf { it.sensors.size }
    }

    val filteredSegments = remember(uiState.segments, filter) {
        uiState.segments.filter { seg ->
            when (filter) {
                TelemetryFilter.ALL -> seg.webcams.isNotEmpty() || seg.sensors.isNotEmpty()
                TelemetryFilter.CAMERAS -> seg.webcams.isNotEmpty()
                TelemetryFilter.SENSORS -> seg.sensors.isNotEmpty()
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            // Pasek wyboru trasy + odświeżanie
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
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
                            selectedContainerColor = InterstateBlue,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("cameras_route_${route.id}")
                    )
                }

                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("cameras_refresh_button")
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Odśwież kamery i sensory")
                }
            }

            // Filtry widoku: Wszystko / Kamery / Sensory RWIS
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TelemetryFilter.entries.forEach { item ->
                    val countSuffix = when (item) {
                        TelemetryFilter.ALL -> ""
                        TelemetryFilter.CAMERAS -> " ($totalCameras)"
                        TelemetryFilter.SENSORS -> " ($totalSensors)"
                    }
                    FilterChip(
                        selected = filter == item,
                        onClick = { filter = item },
                        label = { Text("${item.labelPl}$countSuffix") },
                        leadingIcon = when (item) {
                            TelemetryFilter.CAMERAS -> {
                                { Icon(Icons.Filled.PhotoCamera, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            }
                            TelemetryFilter.SENSORS -> {
                                { Icon(Icons.Filled.Sensors, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            }
                            TelemetryFilter.ALL -> null
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("telemetry_filter_${item.name.lowercase(Locale.US)}")
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            when {
                uiState.isLoading && uiState.segments.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = InterstateBlueLight)
                            Spacer(modifier = Modifier.height(12.dp))
                            Text("Pobieranie kamer i sensorów RWIS z wyoroad.info...")
                        }
                    }
                }

                uiState.errorMessagePl != null && uiState.segments.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = 16.dp),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        ErrorStateCard(
                            errorMessagePl = uiState.errorMessagePl,
                            route = uiState.selectedRoute,
                            onRetry = onRefresh
                        )
                    }
                }

                filteredSegments.isEmpty() -> {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PhotoCamera,
                                contentDescription = "Brak kamer",
                                tint = InterstateBlueLight,
                                modifier = Modifier.size(40.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Brak odczytanych kamer lub stacji RWIS dla ${uiState.selectedRoute.displayName}",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Możesz odświeżyć dane lub otworzyć oficjalną stronę kamer wyoroad.info.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onRefresh,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Odśwież")
                                }
                                Button(
                                    onClick = { openCamerasOnWyoroad(context, uiState.selectedRoute) },
                                    modifier = Modifier
                                        .weight(1.2f)
                                        .heightIn(min = 48.dp)
                                        .testTag("open_wydot_cameras_button")
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Kamery WYDOT")
                                }
                            }
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        item(key = "telemetry_summary") {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${uiState.selectedRoute.displayName}: $totalCameras kamer • $totalSensors stacji RWIS",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                        uiState.lastUpdatedTimeText?.let { t ->
                                            Text(
                                                text = "Ostatni odczyt: $t",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { openCamerasOnWyoroad(context, uiState.selectedRoute) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Strona WWW")
                                    }
                                }
                            }
                        }

                        items(filteredSegments, key = { it.id }) { segment ->
                            val barColor = segment.surfaceCondition.tier.accentColor()
                            val badgeBg = segment.surfaceCondition.tier.containerColor()

                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = String.format(
                                                    Locale.US,
                                                    "MM %.0f–%.0f • %s",
                                                    segment.mileMarkerStart,
                                                    segment.mileMarkerEnd,
                                                    segment.name
                                                ),
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = badgeBg,
                                            border = BorderStroke(1.dp, barColor.copy(alpha = 0.5f))
                                        ) {
                                            Text(
                                                text = segment.surfaceCondition.labelPl.uppercase(Locale.getDefault()),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = barColor,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    }

                                    if ((filter == TelemetryFilter.ALL || filter == TelemetryFilter.CAMERAS) &&
                                        segment.webcams.isNotEmpty()
                                    ) {
                                        WebcamsCarouselSection(
                                            webcams = segment.webcams,
                                            onWebcamClick = { activeWebcam = it }
                                        )
                                    }

                                    if ((filter == TelemetryFilter.ALL || filter == TelemetryFilter.SENSORS) &&
                                        segment.sensors.isNotEmpty()
                                    ) {
                                        SensorsDetailSection(sensors = segment.sensors)
                                    }
                                }
                            }
                        }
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
