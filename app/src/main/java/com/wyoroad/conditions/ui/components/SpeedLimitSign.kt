package com.wyoroad.conditions.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wyoroad.conditions.ui.theme.HighwaySignFontFamily
import com.wyoroad.conditions.ui.theme.SignFaceWhite
import com.wyoroad.conditions.ui.theme.SignInkBlack
import com.wyoroad.conditions.ui.theme.StatusCautionAmber
import com.wyoroad.conditions.ui.theme.StatusDangerRed

/**
 * Duży, czytelny w kabinie okrągły znak limitu prędkości VSL w stylu „SPEED LIMIT 80”.
 */
@Composable
fun CircularSpeedLimitSign(
    speedMph: Int?,
    isClosed: Boolean,
    isVslReduced: Boolean,
    size: Dp = 76.dp,
    modifier: Modifier = Modifier
) {
    val scale = size.value / 76f
    val borderColor = when {
        isClosed -> StatusDangerRed
        isVslReduced -> StatusCautionAmber
        else -> SignInkBlack
    }
    val faceColor = if (isClosed) StatusDangerRed else SignFaceWhite
    val inkColor = if (isClosed) Color.White else SignInkBlack

    val accessibilityLabel = when {
        isClosed -> "Droga zamknięta"
        speedMph != null -> "Limit prędkości VSL $speedMph mil na godzinę"
        else -> "Brak danych o limicie prędkości"
    }

    Surface(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = accessibilityLabel },
        shape = CircleShape,
        color = faceColor,
        border = BorderStroke((3f * scale).coerceAtLeast(2f).dp, borderColor),
        shadowElevation = 4.dp
    ) {
        Box(
            modifier = Modifier
                .padding((4f * scale).dp)
                .clip(CircleShape)
                .background(faceColor),
            contentAlignment = Alignment.Center
        ) {
            if (isClosed) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "DROGA",
                        fontFamily = HighwaySignFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = (11f * scale).coerceAtLeast(9f).sp,
                        color = inkColor,
                        letterSpacing = 0.6.sp
                    )
                    Text(
                        text = "ZAMKNIĘTA",
                        fontFamily = HighwaySignFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = (13f * scale).coerceAtLeast(10f).sp,
                        color = inkColor,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "SPEED LIMIT",
                        fontFamily = HighwaySignFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = (8.5f * scale).coerceAtLeast(8f).sp,
                        lineHeight = (9.5f * scale).sp,
                        color = inkColor,
                        letterSpacing = 0.4.sp
                    )
                    Text(
                        text = speedMph?.toString() ?: "--",
                        fontFamily = HighwaySignFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = (30f * scale).coerceAtLeast(22f).sp,
                        lineHeight = (31f * scale).sp,
                        color = inkColor
                    )
                    Text(
                        text = "MPH",
                        fontFamily = HighwaySignFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = (8.5f * scale).coerceAtLeast(8f).sp,
                        lineHeight = (9.5f * scale).sp,
                        color = if (isVslReduced) Color(0xFFB45309) else inkColor.copy(alpha = 0.78f),
                        letterSpacing = 0.8.sp
                    )
                }
            }
        }
    }
}
