package com.wyoroad.conditions.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wyoroad.conditions.data.model.RoadWebcam
import com.wyoroad.conditions.ui.WyoRoadUiState
import com.wyoroad.conditions.ui.components.CircularSpeedLimitSign
import com.wyoroad.conditions.ui.components.ErrorStateCard
import com.wyoroad.conditions.ui.components.FullscreenWebcamDialog
import com.wyoroad.conditions.ui.components.InterstateShield
import com.wyoroad.conditions.ui.components.SegmentTelemetryStrip
import com.wyoroad.conditions.ui.components.WarningBadgeRow
import com.wyoroad.conditions.ui.components.accentColor
import com.wyoroad.conditions.ui.components.containerColor
import com.wyoroad.conditions.ui.theme.InterstateBlueLight
import com.wyoroad.conditions.ui.theme.StatusCautionAmber
import java.util.Locale

/**
 * Tryb „Jazda” (Cab Cockpit Mode) — minimalny, maksymalnie kontrastowy ekran
 * z największym znakiem limitu prędkości VSL i stanem najbliższego/wybranego odcinka.
 */
@Composable
fun DriveModeScreen(
    uiState: WyoRoadUiState,
    onStepSegment: (Int) -> Unit,
    onRefresh: () -> Unit,
    onLocationPermissionResult: (Boolean) -> Unit,
    onSnapToNearest: () -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    val locationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        onLocationPermissionResult(granted)
    }

    var activeWebcam by remember { mutableStateOf<RoadWebcam?>(null) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        val segment = uiState.activeDriveSegment

        when {
            uiState.isLoading && segment == null -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = InterstateBlueLight)
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Ładowanie trybu jazdy...")
                }
            }

            uiState.errorMessagePl != null && segment == null -> {
                ErrorStateCard(
                    errorMessagePl = uiState.errorMessagePl,
                    route = uiState.selectedRoute,
                    onRetry = onRefresh,
                    modifier = Modifier.widthIn(max = 560.dp)
                )
            }

            segment != null -> {
                val idx = uiState.segments.indexOfFirst { it.id == segment.id }.coerceAtLeast(0)
                val tier = segment.surfaceCondition.tier
                val accent = tier.accentColor()
                val container = tier.containerColor()
                val isNearest = uiState.nearestMatch?.segmentId == segment.id

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 600.dp)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    // Nagłówek odcinka
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            InterstateShield(routeLabel = segment.routeLabel)
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "MM %.0f – %.0f  •  Odcinek %d/%d",
                                    segment.mileMarkerStart,
                                    segment.mileMarkerEnd,
                                    idx + 1,
                                    uiState.segments.size
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = segment.name,
                            style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onBackground
                        )

                        if (isNearest && uiState.nearestMatch != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "Najbliższy odcinek GPS (%.1f mi)",
                                    uiState.nearestMatch.distanceMiles
                                ),
                                style = MaterialTheme.typography.labelLarge,
                                color = InterstateBlueLight,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        if (uiState.isOffline && uiState.lastUpdatedTimeText != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Filled.CloudOff,
                                    contentDescription = "Offline",
                                    tint = StatusCautionAmber,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Offline — dane z ${uiState.lastUpdatedTimeText}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = StatusCautionAmber
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Największy znak VSL w centrum uwagi kierowcy
                    CircularSpeedLimitSign(
                        speedMph = segment.vslSpeedMph,
                        isClosed = segment.isClosed,
                        isVslReduced = segment.isVslActive,
                        size = 216.dp,
                        modifier = Modifier.testTag("drive_mode_speed_sign")
                    )

                    Spacer(modifier = Modifier.height(18.dp))

                    // Główna karta stanu nawierzchni i ostrzeżeń
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = container,
                        border = BorderStroke(2.dp, accent)
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = segment.surfaceCondition.labelPl.uppercase(Locale.getDefault()),
                                style = MaterialTheme.typography.headlineLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = accent
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = segment.conditionDetailPl,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center
                            )

                            if (segment.warnings.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(14.dp))
                                WarningBadgeRow(
                                    warnings = segment.warnings,
                                    useFullLabels = true,
                                    weightClosureLbs = segment.weightClosureThresholdLbs
                                )
                            }

                            if (segment.sensors.isNotEmpty() || segment.webcams.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(12.dp))
                                SegmentTelemetryStrip(
                                    sensors = segment.sensors,
                                    webcams = segment.webcams
                                )
                            }

                            if (segment.webcams.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                OutlinedButton(
                                    onClick = { activeWebcam = segment.webcams.first() },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("drive_webcam_preview_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.PhotoCamera,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Podgląd kamery (${segment.webcams.size})")
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Aktualizacja: ${segment.updatedTimeText}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Duże przyciski nawigacyjne do obsługi w kabinie
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onStepSegment(-1) },
                                enabled = idx > 0,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 56.dp)
                                    .testTag("drive_prev_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Poprzedni", style = MaterialTheme.typography.titleMedium)
                            }

                            Button(
                                onClick = { onStepSegment(1) },
                                enabled = idx < uiState.segments.lastIndex,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 56.dp)
                                    .testTag("drive_next_button"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            ) {
                                Text("Następny", style = MaterialTheme.typography.titleMedium)
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                if (uiState.hasLocationPermission) {
                                    onSnapToNearest()
                                } else {
                                    locationLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 50.dp)
                                .testTag("drive_gps_button")
                        ) {
                            Icon(Icons.Filled.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (uiState.hasLocationPermission) {
                                    "Wskaż najbliższy odcinek (GPS)"
                                } else {
                                    "Włącz GPS, aby wskazać najbliższy odcinek"
                                }
                            )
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
