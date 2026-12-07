package com.wyoroad.conditions.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.ImageLoader
import coil.compose.SubcomposeAsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.wyoroad.conditions.data.model.RoadRoute
import com.wyoroad.conditions.data.model.RoadWeatherSensor
import com.wyoroad.conditions.data.model.RoadWebcam
import com.wyoroad.conditions.data.source.WydotConditionParser
import com.wyoroad.conditions.data.source.WydotConstants
import com.wyoroad.conditions.data.source.WydotSensorAndWebcamParser
import com.wyoroad.conditions.ui.theme.InterstateBlueLight
import com.wyoroad.conditions.ui.theme.StatusCautionAmber
import com.wyoroad.conditions.ui.theme.StatusCautionContainer
import com.wyoroad.conditions.ui.theme.StatusDangerRed
import okhttp3.OkHttpClient
import java.util.Locale
import java.util.concurrent.TimeUnit

private object WydotImageLoaderHolder {
    @Volatile
    private var instance: ImageLoader? = null

    fun get(context: Context): ImageLoader {
        return instance ?: synchronized(this) {
            instance ?: buildLoader(context.applicationContext).also { instance = it }
        }
    }

    private fun buildLoader(appContext: Context): ImageLoader {
        val ipv4FirstDns = object : okhttp3.Dns {
            override fun lookup(hostname: String): List<java.net.InetAddress> {
                return okhttp3.Dns.SYSTEM.lookup(hostname)
                    .sortedBy { addr -> if (addr is java.net.Inet4Address) 0 else 1 }
            }
        }
        val okHttp = OkHttpClient.Builder()
            .dns(ipv4FirstDns)
            .connectTimeout(18, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val original = chain.request()
                val upgradedUrl = WydotConstants.normalizeWyoroadUrl(original.url.toString())
                val req = original.newBuilder()
                    .url(upgradedUrl)
                    .header("User-Agent", WydotConstants.USER_AGENT)
                    .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
                    .header("Referer", WydotConstants.WYOROAD_WEBCAMS_INDEX_URL)
                    .build()
                chain.proceed(req)
            }
            .build()
        return ImageLoader.Builder(appContext)
            .okHttpClient(okHttp)
            .crossfade(true)
            .build()
    }
}

@Composable
fun rememberWydotImageLoader(): ImageLoader {
    val context = LocalContext.current
    return remember(context) { WydotImageLoaderHolder.get(context) }
}

fun openUrlInBrowser(context: Context, url: String) {
    val normalized = WydotConstants.normalizeWyoroadUrl(url)
    val safeUrl = normalized.takeIf {
        it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
    } ?: WydotConstants.WYOROAD_HOME_URL
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

fun openCamerasOnWyoroad(context: Context, route: RoadRoute = RoadRoute.I80) {
    val targetUrl = if (route != RoadRoute.OTHER) {
        val code = route.wydotRouteCodes.firstOrNull() ?: "I80"
        WydotConstants.webcamRoutePageUrl(WydotConstants.WYOROAD_HOSTS.first(), code)
    } else {
        WydotConstants.WYOROAD_CAMERAS_URL
    }
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val opened = runCatching { context.startActivity(intent) }.isSuccess
    if (!opened) {
        openUrlInBrowser(context, WydotConstants.WYOROAD_CAMERAS_URL)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SegmentTelemetryStrip(
    sensors: List<RoadWeatherSensor>,
    webcams: List<RoadWebcam>,
    modifier: Modifier = Modifier
) {
    if (sensors.isEmpty() && webcams.isEmpty()) return

    val primarySensor = sensors.firstOrNull()
    val airTemp = primarySensor?.airTempF ?: sensors.firstNotNullOfOrNull { it.airTempF }
    val surfTemp = primarySensor?.surfaceTempF ?: sensors.firstNotNullOfOrNull { it.surfaceTempF }
    val windSensor = sensors.firstOrNull { it.windSpeedMph != null || it.windGustMph != null }
    val windSpeed = windSensor?.windSpeedMph
    val windGust = windSensor?.windGustMph
    val windDir = windSensor?.windDirection

    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (airTemp != null) {
            val freezing = airTemp <= 32
            TelemetryChip(
                icon = Icons.Filled.Thermostat,
                text = "Pow: ${WydotConditionParser.formatTempPl(airTemp)}",
                accentColor = if (freezing) InterstateBlueLight else MaterialTheme.colorScheme.onSurface
            )
        }
        if (surfTemp != null) {
            val icySurf = surfTemp <= 32
            TelemetryChip(
                icon = Icons.Filled.Thermostat,
                text = "Naw: ${WydotConditionParser.formatTempPl(surfTemp)}",
                accentColor = if (icySurf) StatusCautionAmber else MaterialTheme.colorScheme.onSurface
            )
        }
        if (windSpeed != null || windGust != null) {
            val windLabel = buildString {
                append("Wiatr: ")
                if (!windDir.isNullOrBlank()) append("$windDir ")
                if (windSpeed != null) append("$windSpeed")
                if (windGust != null && windGust > (windSpeed ?: 0)) {
                    append(" (porywy $windGust)")
                }
                append(" mph")
            }
            val strong = (windGust ?: windSpeed ?: 0) >= 40
            TelemetryChip(
                icon = Icons.Filled.Air,
                text = windLabel,
                accentColor = if (strong) StatusDangerRed else MaterialTheme.colorScheme.onSurface
            )
        }
        if (webcams.isNotEmpty()) {
            val uniqueCamCount = remember(webcams) {
                WydotSensorAndWebcamParser.mergeDuplicateWebcams(webcams).distinctBy { it.id }.size
            }
            TelemetryChip(
                icon = Icons.Filled.PhotoCamera,
                text = "$uniqueCamCount kam.",
                accentColor = InterstateBlueLight
            )
        }
    }
}

@Composable
private fun TelemetryChip(
    icon: ImageVector,
    text: String,
    accentColor: Color
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = text,
                tint = accentColor,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = accentColor
            )
        }
    }
}

@Composable
fun SensorsDetailSection(
    sensors: List<RoadWeatherSensor>,
    modifier: Modifier = Modifier
) {
    if (sensors.isEmpty()) return

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Filled.Sensors,
                contentDescription = "Sensory pogodowe RWIS",
                tint = InterstateBlueLight,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Sensory drogowe WYDOT (${sensors.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }

        sensors.forEach { sensor ->
            SensorStationCard(sensor = sensor)
        }
    }
}

@Composable
fun SensorStationCard(
    sensor: RoadWeatherSensor,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = sensor.stationName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                sensor.milepost?.let { mp ->
                    Text(
                        text = String.format(Locale.US, "MM %.1f", mp),
                        style = MaterialTheme.typography.labelMedium,
                        color = InterstateBlueLight,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                sensor.airTempF?.let { temp ->
                    MetricPill(
                        label = "Powietrze",
                        value = WydotConditionParser.formatTempPl(temp),
                        highlight = temp <= 32,
                        modifier = Modifier.weight(1f)
                    )
                }
                sensor.surfaceTempF?.let { temp ->
                    MetricPill(
                        label = "Nawierzchnia",
                        value = WydotConditionParser.formatTempPl(temp),
                        highlight = temp <= 32,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (sensor.windSpeedMph != null || sensor.windGustMph != null) {
                    val windVal = buildString {
                        if (!sensor.windDirection.isNullOrBlank()) append("${sensor.windDirection} ")
                        append("${sensor.windSpeedMph ?: "--"} mph")
                        sensor.windGustMph?.let { g -> append(" / p.$g") }
                    }
                    MetricPill(
                        label = "Wiatr",
                        value = windVal,
                        highlight = (sensor.windGustMph ?: sensor.windSpeedMph ?: 0) >= 40,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            val extraInfo = listOfNotNull(
                sensor.surfaceStatus?.let { "Stan: $it" },
                sensor.visibilityText?.let { "Widoczność: $it" },
                sensor.updatedText?.let { "Odczyt: $it" }
            ).joinToString(" • ")

            if (extraInfo.isNotBlank() || !sensor.detailsUrl.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = extraInfo.ifBlank { "Stacja RWIS WYDOT" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    sensor.detailsUrl?.let { url ->
                        Text(
                            text = "Źródło ↗",
                            style = MaterialTheme.typography.labelSmall,
                            color = InterstateBlueLight,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { openUrlInBrowser(context, url) }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricPill(
    label: String,
    value: String,
    highlight: Boolean,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = if (highlight) StatusCautionContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (highlight) StatusCautionAmber.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
        )
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (highlight) StatusCautionAmber else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
fun WebcamsCarouselSection(
    webcams: List<RoadWebcam>,
    onWebcamClick: (RoadWebcam) -> Unit,
    modifier: Modifier = Modifier
) {
    val displayWebcams = remember(webcams) {
        WydotSensorAndWebcamParser.mergeDuplicateWebcams(webcams).distinctBy { it.id }
    }
    if (displayWebcams.isEmpty()) return

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Filled.PhotoCamera,
                contentDescription = "Kamery drogowe WYDOT",
                tint = InterstateBlueLight,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Ujęcia z kamer (${displayWebcams.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }

        LazyRow(
            contentPadding = PaddingValues(end = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(displayWebcams, key = { it.id }) { webcam ->
                WebcamThumbnailCard(
                    webcam = webcam,
                    onClick = { onWebcamClick(webcam) },
                    modifier = Modifier.width(210.dp)
                )
            }
        }
    }
}

@Composable
fun WebcamThumbnailCard(
    webcam: RoadWebcam,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val imageLoader = rememberWydotImageLoader()

    Card(
        onClick = onClick,
        modifier = modifier.testTag("webcam_card_${webcam.id}"),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center
            ) {
                SubcomposeAsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(WydotConstants.normalizeWyoroadUrl(webcam.imageUrl))
                        .crossfade(true)
                        .build(),
                    imageLoader = imageLoader,
                    contentDescription = webcam.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    loading = {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            color = InterstateBlueLight,
                            strokeWidth = 2.dp
                        )
                    },
                    error = {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.BrokenImage,
                                contentDescription = "Brak podglądu",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Dotknij, aby otworzyć",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                )
            }

            Column(modifier = Modifier.padding(10.dp)) {
                Text(
                    text = webcam.title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = listOfNotNull(
                    webcam.milepost?.let { String.format(Locale.US, "MM %.0f", it) },
                    webcam.directionLabel
                ).joinToString(" • ")
                if (subtitle.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun FullscreenWebcamDialog(
    webcam: RoadWebcam,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val imageLoader = rememberWydotImageLoader()
    var refreshCounter by remember { mutableIntStateOf(0) }

    val normalizedImageUrl = remember(webcam.imageUrl) {
        WydotConstants.normalizeWyoroadUrl(webcam.imageUrl)
    }
    val imageUrlWithBust = remember(normalizedImageUrl, refreshCounter) {
        if (refreshCounter == 0) {
            normalizedImageUrl
        } else {
            val sep = if (normalizedImageUrl.contains("?")) "&" else "?"
            "${normalizedImageUrl}${sep}_r=${System.currentTimeMillis()}"
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = webcam.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        val meta = listOfNotNull(
                            webcam.milepost?.let { String.format(Locale.US, "MM %.1f", it) },
                            webcam.directionLabel
                        ).joinToString(" • ")
                        if (meta.isNotBlank()) {
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("close_webcam_dialog_button")
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Zamknij podgląd kamery")
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(4f / 3f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.background),
                    contentAlignment = Alignment.Center
                ) {
                    SubcomposeAsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(imageUrlWithBust)
                            .memoryCachePolicy(
                                if (refreshCounter > 0) CachePolicy.DISABLED else CachePolicy.ENABLED
                            )
                            .diskCachePolicy(
                                if (refreshCounter > 0) CachePolicy.DISABLED else CachePolicy.ENABLED
                            )
                            .crossfade(true)
                            .build(),
                        imageLoader = imageLoader,
                        contentDescription = webcam.title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                        loading = {
                            CircularProgressIndicator(color = InterstateBlueLight)
                        },
                        error = {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(16.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.BrokenImage,
                                    contentDescription = "Nie udało się załadować obrazu z kamery",
                                    tint = StatusDangerRed,
                                    modifier = Modifier.size(36.dp)
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Nie udało się wczytać obrazu bezpośrednio. Możesz otworzyć stronę WYDOT.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { refreshCounter++ },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("refresh_webcam_button")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Odśwież ujęcie")
                    }
                    Button(
                        onClick = { openUrlInBrowser(context, webcam.pageUrl ?: webcam.imageUrl) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("open_webcam_source_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("wyoroad.info")
                    }
                }
            }
        }
    }
}
