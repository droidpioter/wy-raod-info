package com.wyoroad.conditions.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wyoroad.conditions.ui.theme.HighwaySignFontFamily
import com.wyoroad.conditions.ui.theme.InterstateBlue
import com.wyoroad.conditions.ui.theme.InterstateRed
import com.wyoroad.conditions.ui.theme.SignFaceWhite

@Composable
fun InterstateShield(
    routeLabel: String,
    modifier: Modifier = Modifier
) {
    val isInterstate = routeLabel.startsWith("I-", ignoreCase = true)
    if (isInterstate) {
        val number = routeLabel.removePrefix("I-").removePrefix("i-")
        Box(
            modifier = modifier.size(width = 44.dp, height = 42.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val w = size.width
                val h = size.height
                val crownH = h * 0.28f

                val shieldPath = Path().apply {
                    moveTo(w * 0.08f, h * 0.14f)
                    lineTo(w * 0.92f, h * 0.14f)
                    quadraticTo(w * 0.96f, h * 0.62f, w * 0.50f, h * 0.95f)
                    quadraticTo(w * 0.04f, h * 0.62f, w * 0.08f, h * 0.14f)
                    close()
                }
                drawPath(path = shieldPath, color = InterstateBlue)
                drawRect(
                    color = InterstateRed,
                    topLeft = Offset(w * 0.08f, h * 0.06f),
                    size = Size(w * 0.84f, crownH)
                )
                drawPath(
                    path = shieldPath,
                    color = SignFaceWhite,
                    style = Stroke(width = 2.dp.toPx())
                )
            }
            Text(
                text = number,
                fontFamily = HighwaySignFontFamily,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 18.sp,
                color = Color.White,
                modifier = Modifier.padding(top = 6.dp)
            )
        }
    } else {
        Box(
            modifier = modifier
                .height(34.dp)
                .background(SignFaceWhite, RoundedCornerShape(8.dp))
                .border(2.dp, Color(0xFF0F172A), RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = routeLabel,
                fontFamily = HighwaySignFontFamily,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 15.sp,
                color = Color(0xFF0F172A)
            )
        }
    }
}
