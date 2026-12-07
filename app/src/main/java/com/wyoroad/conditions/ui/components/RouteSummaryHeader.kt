package com.wyoroad.conditions.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wyoroad.conditions.data.model.RouteSummary
import com.wyoroad.conditions.data.source.WydotConditionParser
import com.wyoroad.conditions.ui.theme.HighwaySignFontFamily
import com.wyoroad.conditions.ui.theme.StatusCautionAmber
import com.wyoroad.conditions.ui.theme.StatusCautionContainer

@Composable
fun RouteSummaryHeader(
    summary: RouteSummary,
    isOffline: Boolean,
    lastUpdatedTimeText: String?,
    modifier: Modifier = Modifier
) {
    val tier = summary.overallStatus.tier
    val accent = tier.accentColor()
    val container = tier.containerColor()
    val displayTime = lastUpdatedTimeText ?: WydotConditionParser.formatLocalTime(summary.lastUpdatedMillis)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.5.dp, accent.copy(alpha = 0.7f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    InterstateShield(routeLabel = summary.route.displayName)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "${summary.route.displayName}: ${summary.overallStatus.labelPl}",
                            style = MaterialTheme.typography.headlineMedium,
                            color = accent,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (summary.route.id == "I80") {
                                "Kolejność: Zachód → Wschód (Evanston → Cheyenne)"
                            } else {
                                summary.route.fullTitlePl
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Najniższy limit prędkości na trasie
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = container,
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Speed,
                            contentDescription = "Najniższy limit na trasie",
                            tint = accent,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Najniższy limit na trasie",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = summary.lowestLimitMph?.let { "$it mph" } ?: "Brak przejazdu",
                                fontFamily = HighwaySignFontFamily,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                // Znacznik czasu / trybu offline
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isOffline) StatusCautionContainer else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (isOffline) StatusCautionAmber else MaterialTheme.colorScheme.outline
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isOffline) {
                            Icon(
                                imageVector = Icons.Filled.CloudOff,
                                contentDescription = "Tryb offline",
                                tint = StatusCautionAmber,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Column {
                            Text(
                                text = if (isOffline) "Offline (cache)" else "Ostatni odczyt",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isOffline) StatusCautionAmber else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "dane z $displayTime",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (isOffline) StatusCautionAmber else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}
