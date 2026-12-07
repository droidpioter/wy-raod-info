package com.wyoroad.conditions.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Construction
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.SevereCold
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wyoroad.conditions.data.model.RoadWarningType
import com.wyoroad.conditions.ui.theme.StatusCautionAmber
import com.wyoroad.conditions.ui.theme.StatusCautionContainer
import com.wyoroad.conditions.ui.theme.StatusDangerContainer
import com.wyoroad.conditions.ui.theme.StatusDangerRed

fun RoadWarningType.icon(): ImageVector = when (this) {
    RoadWarningType.HIGH_WIND -> Icons.Filled.Air
    RoadWarningType.LIGHT_HIGH_PROFILE_BAN -> Icons.Filled.LocalShipping
    RoadWarningType.CHAINS_REQUIRED -> Icons.Filled.Warning
    RoadWarningType.BLOWING_SNOW -> Icons.Filled.AcUnit
    RoadWarningType.BLACK_ICE -> Icons.Filled.SevereCold
    RoadWarningType.LIMITED_VISIBILITY -> Icons.Filled.VisibilityOff
    RoadWarningType.CONSTRUCTION -> Icons.Filled.Construction
}

fun RoadWarningType.isSevere(): Boolean = when (this) {
    RoadWarningType.LIGHT_HIGH_PROFILE_BAN,
    RoadWarningType.CHAINS_REQUIRED,
    RoadWarningType.BLACK_ICE -> true
    else -> false
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WarningBadgeRow(
    warnings: List<RoadWarningType>,
    useFullLabels: Boolean = false,
    weightClosureLbs: Int? = null,
    modifier: Modifier = Modifier
) {
    if (warnings.isEmpty()) return

    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        warnings.forEach { warning ->
            val severe = warning.isSevere()
            val accent: Color = if (severe) StatusDangerRed else StatusCautionAmber
            val container: Color = if (severe) StatusDangerContainer else StatusCautionContainer
            val labelText = if (warning == RoadWarningType.LIGHT_HIGH_PROFILE_BAN && weightClosureLbs != null) {
                val formatted = com.wyoroad.conditions.data.source.WydotConditionParser.formatWeightLbs(weightClosureLbs)
                if (useFullLabels) {
                    val tons = String.format(java.util.Locale.US, "%.1f", weightClosureLbs * 0.000453592)
                    "Zamknięte poniżej $formatted GVW (~$tons t)"
                } else {
                    "Zamkn. < $formatted"
                }
            } else {
                if (useFullLabels) warning.labelPl else warning.shortLabelPl
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = container,
                border = BorderStroke(1.dp, accent.copy(alpha = 0.65f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = warning.icon(),
                        contentDescription = labelText,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = labelText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = accent
                    )
                }
            }
        }
    }
}
