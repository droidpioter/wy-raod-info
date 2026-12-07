package com.wyoroad.conditions.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.wyoroad.conditions.data.model.RoadSegment
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class NearestSegmentMatch(
    val segmentId: String,
    val distanceMiles: Double
)

class CabLocationHelper(private val context: Context) {

    fun hasCoarseLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    suspend fun getCurrentLocationOrNull(): Pair<Double, Double>? {
        if (!hasCoarseLocationPermission()) return null
        val client = LocationServices.getFusedLocationProviderClient(context)

        return suspendCancellableCoroutine { cont ->
            val cts = CancellationTokenSource()
            cont.invokeOnCancellation { cts.cancel() }

            client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, cts.token)
                .addOnSuccessListener { loc ->
                    if (loc != null) {
                        cont.resume(loc.latitude to loc.longitude)
                    } else {
                        client.lastLocation
                            .addOnSuccessListener { last ->
                                cont.resume(last?.let { it.latitude to it.longitude })
                            }
                            .addOnFailureListener { cont.resume(null) }
                    }
                }
                .addOnFailureListener {
                    cont.resume(null)
                }
        }
    }

    fun findNearestSegment(
        lat: Double,
        lng: Double,
        segments: List<RoadSegment>
    ): NearestSegmentMatch? {
        if (segments.isEmpty()) return null
        var bestId: String? = null
        var bestMiles = Double.MAX_VALUE

        for (seg in segments) {
            val points = seg.coordinates.ifEmpty {
                listOf(com.wyoroad.conditions.data.model.LatLngPoint(seg.centerLat, seg.centerLng))
            }
            val minDist = points.minOf { pt -> haversineMiles(lat, lng, pt.lat, pt.lng) }
            if (minDist < bestMiles) {
                bestMiles = minDist
                bestId = seg.id
            }
        }
        return bestId?.let { NearestSegmentMatch(segmentId = it, distanceMiles = bestMiles) }
    }

    private fun haversineMiles(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val earthRadiusMiles = 3958.8
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        val c = 2 * asin(sqrt(a))
        return earthRadiusMiles * c
    }
}
