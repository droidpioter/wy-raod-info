package com.wyoroad.conditions.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.unit.dp
import com.wyoroad.conditions.data.model.RoadRoute
import com.wyoroad.conditions.data.model.RoadSegment
import com.wyoroad.conditions.data.model.RoadWebcam
import com.wyoroad.conditions.ui.WyoRoadUiState
import com.wyoroad.conditions.ui.components.CircularSpeedLimitSign
import com.wyoroad.conditions.ui.components.ErrorStateCard
import com.wyoroad.conditions.ui.components.FullscreenWebcamDialog
import com.wyoroad.conditions.ui.components.RouteSummaryHeader
import com.wyoroad.conditions.ui.components.SegmentCard
import com.wyoroad.conditions.ui.components.SensorsDetailSection
import com.wyoroad.conditions.ui.components.WarningBadgeRow
import com.wyoroad.conditions.ui.components.WebcamsCarouselSection
import com.wyoroad.conditions.ui.components.accentColor
import com.wyoroad.conditions.ui.components.openWyoroadInBrowser
import com.wyoroad.conditions.ui.theme.InterstateBlue
import com.wyoroad.conditions.ui.theme.InterstateBlueLight
import com.wyoroad.conditions.ui.theme.StatusCautionAmber
import com.wyoroad.conditions.ui.theme.StatusCautionContainer
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoadListScreen(
    uiState: WyoRoadUiState,
    onSelectRoute: (RoadRoute) -> Unit,
    onRefresh: () -> Unit,
    onLocationPermissionResult: (Boolean) -> Unit,
    onRefreshLocation: () -> Unit,
    onOpenMapForSegment: (RoadSegment) -> Unit,
    onOpenDriveForSegment: (RoadSegment) -> Unit,
    onDismissBanner: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var detailSegment by remember { mutableStateOf<RoadSegment?>(null) }
    var activeWebcam by remember { mutableStateOf<RoadWebcam?>(null) }

    val locationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        onLocationPermissionResult(granted)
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

            // Filtr dróg: I-80 (domyślnie), I-25, I-90, Inne + przycisk GPS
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
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = InterstateBlue,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("route_filter_${route.id}")
                    )
                }

                FilterChip(
                    selected = uiState.hasLocationPermission && uiState.nearestMatch != null,
                    onClick = {
                        if (uiState.hasLocationPermission) {
                            onRefreshLocation()
                        } else {
                            locationLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                        }
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.MyLocation,
                            contentDescription = "Najbliższy odcinek GPS",
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    label = {
                        Text(
                            text = if (uiState.hasLocationPermission) "GPS" else "Najbliższy",
                            style = MaterialTheme.typography.labelLarge
                        )
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("gps_nearest_chip")
                )

                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("manual_refresh_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = "Odśwież dane WYDOT"
                    )
                }
            }

            if (!uiState.statusBannerPl.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = StatusCautionContainer,
                    border = BorderStroke(1.dp, StatusCautionAmber.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Info,
                            contentDescription = null,
                            tint = StatusCautionAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = uiState.statusBannerPl,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onDismissBanner) {
                            Text("OK")
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            PullToRefreshBox(
                isRefreshing = uiState.isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.weight(1f)
            ) {
                when {
                    uiState.isLoading && uiState.segments.isEmpty() -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(color = InterstateBlueLight)
                                Spacer(modifier = Modifier.height(14.dp))
                                Text(
                                    text = "Pobieranie danych WYDOT dla ${uiState.selectedRoute.displayName}...",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    uiState.errorMessagePl != null && uiState.segments.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = 24.dp),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            ErrorStateCard(
                                errorMessagePl = uiState.errorMessagePl,
                                route = uiState.selectedRoute,
                                onRetry = onRefresh
                            )
                        }
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            uiState.summary?.let { summary ->
                                item(key = "summary_header") {
                                    RouteSummaryHeader(
                                        summary = summary,
                                        isOffline = uiState.isOffline,
                                        lastUpdatedTimeText = uiState.lastUpdatedTimeText
                                    )
                                }
                            }

                            items(
                                items = uiState.segments,
                                key = { it.id }
                            ) { segment ->
                                val isNearest = uiState.nearestMatch?.segmentId == segment.id
                                SegmentCard(
                                    segment = segment,
                                    isNearest = isNearest,
                                    nearestDistanceMiles = if (isNearest) uiState.nearestMatch?.distanceMiles else null,
                                    onClick = { detailSegment = segment }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    detailSegment?.let { seg ->
        ModalBottomSheet(
            onDismissRequest = { detailSegment = null },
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
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = String.format(
                                Locale.US,
                                "Słupki milowe: MM %.0f – MM %.0f (%.0f mi)",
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
                        size = 84.dp
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = "Stan nawierzchni: ${seg.surfaceCondition.labelPl}",
                    style = MaterialTheme.typography.titleMedium,
                    color = seg.surfaceCondition.tier.accentColor(),
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = seg.conditionDetailPl,
                    style = MaterialTheme.typography.bodyLarge
                )

                if (seg.warnings.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    WarningBadgeRow(
                        warnings = seg.warnings,
                        useFullLabels = true,
                        weightClosureLbs = seg.weightClosureThresholdLbs
                    )
                }

                if (seg.webcams.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(14.dp))
                    WebcamsCarouselSection(
                        webcams = seg.webcams,
                        onWebcamClick = { activeWebcam = it }
                    )
                }

                if (seg.sensors.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(14.dp))
                    SensorsDetailSection(sensors = seg.sensors)
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Źródło: ${seg.sourceLabel} • Aktualizacja: ${seg.updatedTimeText}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            detailSegment = null
                            onOpenMapForSegment(seg)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Filled.Map, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Mapa")
                    }
                    Button(
                        onClick = {
                            detailSegment = null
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

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedButton(
                    onClick = { openWyoroadInBrowser(context, seg.route) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Otwórz wyoroad.info")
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
