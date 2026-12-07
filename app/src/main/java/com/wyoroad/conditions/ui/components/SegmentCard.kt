package com.wyoroad.conditions.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wyoroad.conditions.data.model.RoadSegment
import com.wyoroad.conditions.data.model.StatusColorTier
import com.wyoroad.conditions.ui.theme.InterstateBlueLight
import com.wyoroad.conditions.ui.theme.StatusCautionAmber
import com.wyoroad.conditions.ui.theme.StatusCautionContainer
import com.wyoroad.conditions.ui.theme.StatusDangerContainer
import com.wyoroad.conditions.ui.theme.StatusDangerRed
import com.wyoroad.conditions.ui.theme.StatusDryContainer
import com.wyoroad.conditions.ui.theme.StatusDryGreen
import java.util.Locale

fun StatusColorTier.accentColor(): Color = when (this) {
    StatusColorTier.GREEN -> StatusDryGreen
    StatusColorTier.YELLOW -> StatusCautionAmber
    StatusColorTier.RED -> StatusDangerRed
}

fun StatusColorTier.containerColor(): Color = when (this) {
    StatusColorTier.GREEN -> StatusDryContainer
    StatusColorTier.YELLOW -> StatusCautionContainer
    StatusColorTier.RED -> StatusDangerContainer
}

@Composable
fun SegmentCard(
    segment: RoadSegment,
    isNearest: Boolean,
    nearestDistanceMiles: Double?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tier = segment.surfaceCondition.tier
    val barColor = tier.accentColor()
    val badgeBg = tier.containerColor()
    val borderStroke = if (isNearest) {
        BorderStroke(2.dp, InterstateBlueLight)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f))
    }

    Card(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .testTag("segment_card_${segment.id}"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = borderStroke
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
        ) {
            // Kolorowy pasek stanu po lewej (zielony = sucho, żółty = mokro/śnieg, czerwony = lód/zamknięte)
            Box(
                modifier = Modifier
                    .width(8.dp)
                    .fillMaxHeight()
                    .background(barColor)
            )

            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = badgeBg,
                            border = BorderStroke(1.dp, barColor.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = segment.surfaceCondition.labelPl.uppercase(Locale.getDefault()),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = barColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }

                        Text(
                            text = String.format(
                                Locale.US,
                                "MM %.0f–%.0f (%.0f mi)",
                                segment.mileMarkerStart,
                                segment.mileMarkerEnd,
                                segment.lengthMiles
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (isNearest) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = InterstateBlueLight.copy(alpha = 0.16f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.MyLocation,
                                    contentDescription = "Najbliższy odcinek",
                                    tint = InterstateBlueLight,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = if (nearestDistanceMiles != null) {
                                        String.format(Locale.US, "Najbliższy odcinek • %.1f mi", nearestDistanceMiles)
                                    } else {
                                        "Najbliższy odcinek"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = InterstateBlueLight
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = "${segment.routeLabel}: ${segment.name}",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = segment.conditionDetailPl,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (segment.warnings.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        WarningBadgeRow(
                            warnings = segment.warnings,
                            weightClosureLbs = segment.weightClosureThresholdLbs
                        )
                    }

                    if (segment.sensors.isNotEmpty() || segment.webcams.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        SegmentTelemetryStrip(
                            sensors = segment.sensors,
                            webcams = segment.webcams
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Schedule,
                            contentDescription = "Czas aktualizacji",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Aktualizacja: ${segment.updatedTimeText}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                CircularSpeedLimitSign(
                    speedMph = segment.vslSpeedMph,
                    isClosed = segment.isClosed,
                    isVslReduced = segment.isVslActive,
                    size = 78.dp
                )
            }
        }
    }
}
