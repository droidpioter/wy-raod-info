package com.wyoroad.conditions.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wyoroad.conditions.data.local.WyoRoadDatabase
import com.wyoroad.conditions.data.model.RoadRoute
import com.wyoroad.conditions.data.model.RoadSegment
import com.wyoroad.conditions.data.model.RouteSummary
import com.wyoroad.conditions.data.repository.RefreshOutcome
import com.wyoroad.conditions.data.repository.RoadRepository
import com.wyoroad.conditions.data.source.WydotBrowseHtmlDataSource
import com.wyoroad.conditions.data.source.WydotConditionParser
import com.wyoroad.conditions.data.source.WydotWebViewExtractor
import com.wyoroad.conditions.location.CabLocationHelper
import com.wyoroad.conditions.location.NearestSegmentMatch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

data class WyoRoadUiState(
    val selectedRoute: RoadRoute = RoadRoute.I80,
    val segments: List<RoadSegment> = emptyList(),
    val summary: RouteSummary? = null,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isOffline: Boolean = false,
    val lastUpdatedTimeText: String? = null,
    val sourceLabel: String? = null,
    val errorMessagePl: String? = null,
    val statusBannerPl: String? = null,
    val nearestMatch: NearestSegmentMatch? = null,
    val hasLocationPermission: Boolean = false,
    val selectedSegmentId: String? = null,
    val isDarkTheme: Boolean = true
) {
    val activeDriveSegment: RoadSegment?
        get() {
            if (segments.isEmpty()) return null
            selectedSegmentId?.let { id ->
                segments.firstOrNull { it.id == id }?.let { return it }
            }
            nearestMatch?.let { match ->
                segments.firstOrNull { it.id == match.segmentId }?.let { return it }
            }
            return segments.firstOrNull()
        }
}

class WyoRoadViewModel(application: Application) : AndroidViewModel(application) {

    private val okHttpClient: OkHttpClient by lazy {
        val ipv4FirstDns = object : okhttp3.Dns {
            override fun lookup(hostname: String): List<java.net.InetAddress> {
                val all = okhttp3.Dns.SYSTEM.lookup(hostname)
                return all.sortedBy { addr -> if (addr is java.net.Inet4Address) 0 else 1 }
            }
        }
        OkHttpClient.Builder()
            .dns(ipv4FirstDns)
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val repository: RoadRepository by lazy {
        val db = WyoRoadDatabase.getInstance(application)
        val wyomingSiteSource = WydotBrowseHtmlDataSource(
            okHttpClient = okHttpClient,
            livePageExtractor = WydotWebViewExtractor(application)
        )
        RoadRepository(
            context = application,
            roadDao = db.roadDao(),
            dataSource = wyomingSiteSource
        )
    }

    private val locationHelper = CabLocationHelper(application)

    private val _uiState = MutableStateFlow(
        WyoRoadUiState(hasLocationPermission = locationHelper.hasCoarseLocationPermission())
    )
    val uiState: StateFlow<WyoRoadUiState> = _uiState.asStateFlow()

    private var observeJob: Job? = null
    private var refreshJob: Job? = null
    private var autoRefreshJob: Job? = null
    private var lastCoords: Pair<Double, Double>? = null

    init {
        selectRoute(RoadRoute.I80)
        startAutoRefreshLoop()
        if (locationHelper.hasCoarseLocationPermission()) {
            refreshLocation()
        }
    }

    fun selectRoute(route: RoadRoute) {
        _uiState.update {
            it.copy(
                selectedRoute = route,
                selectedSegmentId = null,
                errorMessagePl = null,
                statusBannerPl = null,
                isLoading = true
            )
        }
        observeRouteCache(route)
        refreshCurrentRoute(isAuto = false)
    }

    private fun observeRouteCache(route: RoadRoute) {
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            val offlineNow = !repository.isNetworkAvailable()
            repository.observeRouteSnapshot(route, offlineNow).collectLatest { snapshot ->
                val nearest = lastCoords?.let { (lat, lng) ->
                    locationHelper.findNearestSegment(lat, lng, snapshot.segments)
                }
                val timeText = snapshot.lastSuccessMillis?.let {
                    WydotConditionParser.formatLocalTime(it)
                }
                _uiState.update { current ->
                    current.copy(
                        segments = snapshot.segments,
                        summary = snapshot.summary,
                        lastUpdatedTimeText = timeText,
                        sourceLabel = snapshot.sourceLabel,
                        nearestMatch = nearest,
                        isOffline = !repository.isNetworkAvailable(),
                        isLoading = if (snapshot.segments.isNotEmpty()) false else current.isLoading,
                        errorMessagePl = if (snapshot.segments.isNotEmpty()) null else current.errorMessagePl
                    )
                }
            }
        }
    }

    fun refreshCurrentRoute(isAuto: Boolean = false) {
        val route = _uiState.value.selectedRoute
        if (isAuto && refreshJob?.isActive == true) return
        refreshJob?.cancel()
        lateinit var launchedJob: Job
        launchedJob = viewModelScope.launch {
            if (!isAuto) {
                _uiState.update {
                    it.copy(
                        isRefreshing = it.segments.isNotEmpty(),
                        isLoading = it.segments.isEmpty(),
                        errorMessagePl = if (it.segments.isEmpty()) null else it.errorMessagePl,
                        statusBannerPl = null
                    )
                }
            }

            try {
                when (val outcome = repository.refreshRoute(route, isAutoRefresh = isAuto)) {
                    is RefreshOutcome.Updated -> {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                isRefreshing = false,
                                isOffline = false,
                                errorMessagePl = null,
                                statusBannerPl = null,
                                lastUpdatedTimeText = WydotConditionParser.formatLocalTime(outcome.timestampMillis),
                                sourceLabel = outcome.sourceLabel
                            )
                        }
                    }
                    is RefreshOutcome.Throttled -> {
                        val info = if (!isAuto) {
                            "Dane z ${WydotConditionParser.formatLocalTime(outcome.lastFetchMillis)} są aktualne (limit odpytywania: co 5 min)."
                        } else null
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                isRefreshing = false,
                                isOffline = !repository.isNetworkAvailable(),
                                errorMessagePl = null,
                                statusBannerPl = info
                            )
                        }
                    }
                    is RefreshOutcome.OfflineWithCache -> {
                        val timeStr = WydotConditionParser.formatLocalTime(outcome.lastFetchMillis)
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                isRefreshing = false,
                                isOffline = true,
                                errorMessagePl = null,
                                statusBannerPl = "Tryb offline — dane z $timeStr (${outcome.reasonPl})"
                            )
                        }
                    }
                    is RefreshOutcome.FailureNoCache -> {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                isRefreshing = false,
                                isOffline = !repository.isNetworkAvailable(),
                                errorMessagePl = outcome.messagePl
                            )
                        }
                    }
                }
            } finally {
                if (refreshJob === launchedJob) {
                    _uiState.update {
                        it.copy(isLoading = false, isRefreshing = false)
                    }
                }
            }
        }
        refreshJob = launchedJob
    }

    private fun startAutoRefreshLoop() {
        autoRefreshJob?.cancel()
        autoRefreshJob = viewModelScope.launch {
            while (isActive) {
                delay(RoadRepository.MIN_POLL_INTERVAL_MS)
                refreshCurrentRoute(isAuto = true)
            }
        }
    }

    fun selectSegment(segmentId: String?) {
        _uiState.update { it.copy(selectedSegmentId = segmentId) }
    }

    fun stepDriveSegment(delta: Int) {
        val list = _uiState.value.segments
        if (list.isEmpty()) return
        val active = _uiState.value.activeDriveSegment
        val currentIdx = list.indexOfFirst { it.id == active?.id }.coerceAtLeast(0)
        val nextIdx = (currentIdx + delta).coerceIn(0, list.lastIndex)
        _uiState.update { it.copy(selectedSegmentId = list[nextIdx].id) }
    }

    fun toggleTheme() {
        _uiState.update { it.copy(isDarkTheme = !it.isDarkTheme) }
    }

    fun onLocationPermissionResult(granted: Boolean) {
        _uiState.update { it.copy(hasLocationPermission = granted) }
        if (granted) refreshLocation()
    }

    fun refreshLocation() {
        viewModelScope.launch {
            val coords = locationHelper.getCurrentLocationOrNull() ?: return@launch
            lastCoords = coords
            val match = locationHelper.findNearestSegment(
                lat = coords.first,
                lng = coords.second,
                segments = _uiState.value.segments
            )
            _uiState.update { it.copy(nearestMatch = match) }
        }
    }

    fun clearBanner() {
        _uiState.update { it.copy(statusBannerPl = null) }
    }
}
