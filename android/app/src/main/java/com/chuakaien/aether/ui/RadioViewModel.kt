package com.chuakaien.aether.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.chuakaien.aether.BuildConfig
import com.chuakaien.aether.data.AppSettings
import com.chuakaien.aether.data.AppUpdater
import com.chuakaien.aether.data.Station
import com.chuakaien.aether.data.StationRepository
import com.chuakaien.aether.data.StationScope
import com.chuakaien.aether.data.UpdateInfo
import com.chuakaien.aether.player.PlaybackBus
import com.chuakaien.aether.player.PlaybackUiState
import com.chuakaien.aether.player.RadioPlaybackService
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import java.io.File

data class DiscoverState(
    val query: String = "",
    val countryCode: String = "ALL",
    val stations: List<Station> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val hasLoaded: Boolean = false,
)

data class UpdateUiState(
    val checking: Boolean = false,
    val info: UpdateInfo? = null,
    val downloading: Boolean = false,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val stage: String = "",
    val statusMessage: String? = null,
    val error: String? = null,
    val dismissedBanner: Boolean = false,
    val readyApk: File? = null,
) {
    val progressFraction: Float?
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            null
        }
}

data class MainUiState(
    val selectedScope: StationScope = StationScope.FAVORITES,
    val searchQuery: String = "",
    val visibleStations: List<Station> = emptyList(),
    val libraryByStreamKey: Map<String, Station> = emptyMap(),
    val totalStations: Int = 0,
    val top40Count: Int = 0,
    val favorites: Set<String> = emptySet(),
    val settings: AppSettings = AppSettings(),
    val playback: PlaybackUiState = PlaybackUiState(),
    val discover: DiscoverState = DiscoverState(),
)

class RadioViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = StationRepository.getInstance(application)

    private val _selectedScope = MutableStateFlow(StationScope.FAVORITES)
    private val _searchQuery = MutableStateFlow("")
    private val _discover = MutableStateFlow(DiscoverState())
    private val _updateState = MutableStateFlow(UpdateUiState())
    val updateState: StateFlow<UpdateUiState> = _updateState.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private var autoResumeAttempted = false

    private data class BrowserInputs(
        val stations: List<Station>,
        val favorites: Set<String>,
        val scope: StationScope,
        val query: String,
        val discover: DiscoverState,
    )

    private val browserInputs = combine(
        repository.stations,
        repository.favorites,
        _selectedScope,
        _searchQuery,
        _discover,
    ) { stations, favs, scope, query, discover ->
        BrowserInputs(stations, favs, scope, query, discover)
    }

    val uiState: StateFlow<MainUiState> = combine(
        browserInputs,
        repository.settings,
        PlaybackBus.state,
    ) { inputs, settings, playback ->
        val scoped = StationRepository.filterByScope(
            scope = inputs.scope,
            allStations = inputs.stations,
            favorites = inputs.favorites,
            exploreStations = inputs.discover.stations,
        )
        val q = inputs.query.trim().lowercase()
        val filtered = if (q.isEmpty() || inputs.scope == StationScope.DISCOVER) {
            scoped
        } else {
            scoped.filter { st ->
                st.name.lowercase().contains(q) ||
                    st.location.lowercase().contains(q) ||
                    st.genre.lowercase().contains(q) ||
                    st.language.lowercase().contains(q)
            }
        }
        val libMap = LinkedHashMap<String, Station>(inputs.stations.size)
        for (st in inputs.stations) {
            val key = StationRepository.normalizeStreamUrl(st.url)
            if (key.isNotEmpty() && key !in libMap) {
                libMap[key] = st
            }
        }
        MainUiState(
            selectedScope = inputs.scope,
            searchQuery = inputs.query,
            visibleStations = filtered,
            libraryByStreamKey = libMap,
            totalStations = inputs.stations.size,
            top40Count = inputs.stations.count { it.isTop40 },
            favorites = inputs.favorites,
            settings = settings,
            playback = playback,
            discover = inputs.discover,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MainUiState(selectedScope = StationScope.FAVORITES),
    )

    init {
        connectMediaController()
        viewModelScope.launch {
            delay(2_500L)
            checkForUpdates(interactive = false)
        }
    }

    private fun connectMediaController() {
        val app = getApplication<Application>()
        val token = SessionToken(app, ComponentName(app, RadioPlaybackService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        controllerFuture = future
        viewModelScope.launch {
            runCatching {
                val controller = future.await()
                mediaController = controller
                maybeAutoResume(controller)
            }
        }
    }

    private fun maybeAutoResume(controller: MediaController) {
        if (autoResumeAttempted) return
        autoResumeAttempted = true
        val settings = repository.settings.value
        if (!settings.autoResumeOnOpen) return
        if (controller.isPlaying || controller.mediaItemCount > 0) return

        val lastId = settings.lastStationId ?: return
        val lastStation = repository.findStationById(lastId) ?: return
        val favList = repository.stationsForScope(StationScope.FAVORITES)
        val scopeList = when {
            favList.any { it.id == lastStation.id } -> {
                _selectedScope.value = StationScope.FAVORITES
                favList
            }
            else -> {
                val savedList = repository.stationsForScope(settings.lastScope)
                if (savedList.any { it.id == lastStation.id }) {
                    _selectedScope.value = settings.lastScope
                    savedList
                } else {
                    repository.stations.value
                }
            }
        }

        playStationFromList(lastStation, scopeList)
    }

    fun selectScope(scope: StationScope) {
        _selectedScope.value = scope
        if (scope != StationScope.DISCOVER) {
            repository.updateSettings { it.copy(lastScope = scope) }
        } else if (!_discover.value.hasLoaded && !_discover.value.loading) {
            runDiscoverSearch()
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setDiscoverQuery(query: String) {
        _discover.value = _discover.value.copy(query = query)
    }

    fun setDiscoverCountry(countryCode: String) {
        _discover.value = _discover.value.copy(countryCode = countryCode)
        runDiscoverSearch()
    }

    fun runDiscoverSearch() {
        val current = _discover.value
        _discover.value = current.copy(loading = true, error = null)
        viewModelScope.launch {
            val result = repository.searchRadioBrowser(
                query = current.query,
                countryCode = current.countryCode,
            )
            result.onSuccess { list ->
                _discover.value = _discover.value.copy(
                    stations = list,
                    loading = false,
                    error = null,
                    hasLoaded = true,
                )
            }.onFailure { err ->
                _discover.value = _discover.value.copy(
                    loading = false,
                    error = err.message ?: "Failed to load global stations",
                    hasLoaded = true,
                )
            }
        }
    }

    fun playStation(station: Station) {
        val resolved = if (_selectedScope.value == StationScope.DISCOVER) {
            repository.findMatchingLibraryStation(station) ?: station
        } else {
            station
        }
        val list = if (resolved.id != station.id) {
            repository.stations.value.ifEmpty { listOf(resolved) }
        } else {
            uiState.value.visibleStations.ifEmpty { listOf(resolved) }
        }
        playStationFromList(resolved, list)
    }

    private fun playStationFromList(station: Station, list: List<Station>) {
        val controller = mediaController ?: return
        val queue = if (list.any { it.id == station.id }) list else listOf(station) + list
        val startIndex = queue.indexOfFirst { it.id == station.id }.coerceAtLeast(0)
        val items = queue.map { RadioPlaybackService.stationToMediaItem(it) }
        controller.setMediaItems(items, startIndex, 0L)
        controller.prepare()
        controller.play()
        repository.recordLastPlayed(station.id)
    }

    fun togglePlayPause() {
        val controller = mediaController ?: return
        val state = PlaybackBus.state.value
        if (state.isActive) {
            controller.pause()
        } else if (controller.mediaItemCount > 0) {
            controller.prepare()
            controller.play()
        } else {
            // Start last station or first visible station
            val fallback = repository.settings.value.lastStationId?.let { repository.findStationById(it) }
                ?: uiState.value.visibleStations.firstOrNull()
                ?: repository.stations.value.firstOrNull()
            if (fallback != null) {
                playStation(fallback)
            }
        }
    }

    fun skipNext() {
        stepInActiveTab(direction = 1)
    }

    fun skipPrevious() {
        stepInActiveTab(direction = -1)
    }

    private fun stepInActiveTab(direction: Int) {
        val list = uiState.value.visibleStations.ifEmpty {
            repository.stationsForScope(repository.settings.value.lastScope)
                .ifEmpty { repository.stations.value }
        }
        if (list.isEmpty()) return
        val curId = PlaybackBus.state.value.station?.id
        val idx = list.indexOfFirst { it.id == curId }
        val target = if (direction >= 0) {
            if (idx < 0) list.first() else list[(idx + 1) % list.size]
        } else {
            if (idx <= 0) list.last() else list[idx - 1]
        }
        playStationFromList(target, list)
    }

    fun toggleFavorite(station: Station) {
        val existing = repository.findMatchingLibraryStation(station)
        if (existing != null) {
            repository.toggleFavorite(existing.id)
            return
        }
        repository.saveDiscoverStationToLibrary(station)
        repository.toggleFavorite(station.id)
    }

    fun addCustomStation(
        name: String,
        url: String,
        location: String,
        country: String,
        language: String,
        genre: String,
        format: String,
    ) {
        val added = repository.addCustomStation(
            name = name,
            url = url,
            location = location,
            country = country,
            language = language,
            genre = genre,
            format = format,
        )
        if (added.id !in repository.favorites.value) {
            repository.toggleFavorite(added.id)
        }
        playStation(added)
    }

    fun deleteCustomStation(stationId: String) {
        repository.deleteCustomStation(stationId)
    }

    fun setAutoResume(enabled: Boolean) {
        repository.updateSettings { it.copy(autoResumeOnOpen = enabled) }
    }

    fun setAutoVolumeLeveler(enabled: Boolean) {
        repository.updateSettings { it.copy(autoVolumeLeveler = enabled) }
    }

    fun setKeepScreenOn(enabled: Boolean) {
        repository.updateSettings { it.copy(keepScreenOn = enabled) }
    }

    fun setAutoOverlayOnLeave(enabled: Boolean) {
        repository.updateSettings { it.copy(autoOverlayOnLeave = enabled) }
    }

    fun checkForUpdates(interactive: Boolean) {
        if (_updateState.value.checking || _updateState.value.downloading) return
        _updateState.value = _updateState.value.copy(
            checking = true,
            error = null,
            statusMessage = if (interactive) "Checking GitHub Releases..." else _updateState.value.statusMessage,
        )
        viewModelScope.launch {
            val result = AppUpdater.checkForUpdate(
                client = repository.httpClient,
                currentVersion = BuildConfig.VERSION_NAME,
            )
            result.onSuccess { info ->
                _updateState.value = _updateState.value.copy(
                    checking = false,
                    info = info,
                    error = null,
                    dismissedBanner = if (interactive) false else _updateState.value.dismissedBanner,
                    statusMessage = when {
                        info.hasUpdate -> "Pureband v${info.latestVersion} is available."
                        interactive -> "You're up to date (v${info.currentVersion})."
                        else -> null
                    },
                )
            }.onFailure { err ->
                _updateState.value = _updateState.value.copy(
                    checking = false,
                    error = if (interactive) (err.message ?: "Update check failed") else null,
                    statusMessage = if (interactive) null else _updateState.value.statusMessage,
                )
            }
        }
    }

    fun dismissUpdateBanner() {
        _updateState.value = _updateState.value.copy(dismissedBanner = true)
    }

    fun downloadAndInstallUpdate(context: Context) {
        val current = _updateState.value
        val info = current.info ?: return
        if (!info.hasUpdate || current.downloading) return

        // If already downloaded & verified, trigger install directly
        val existing = current.readyApk
        if (existing != null && existing.exists() && existing.name == info.assetName) {
            triggerApkInstall(context, existing)
            return
        }

        _updateState.value = current.copy(
            downloading = true,
            downloadedBytes = 0L,
            totalBytes = info.assetSize ?: 0L,
            stage = "Starting download...",
            error = null,
            statusMessage = null,
        )

        viewModelScope.launch {
            val result = AppUpdater.downloadAndVerifyApk(
                context = context.applicationContext,
                client = repository.httpClient,
                info = info,
                onProgress = { downloaded, total, stage ->
                    _updateState.value = _updateState.value.copy(
                        downloadedBytes = downloaded,
                        totalBytes = total,
                        stage = stage,
                    )
                },
            )
            result.onSuccess { apkFile ->
                _updateState.value = _updateState.value.copy(
                    downloading = false,
                    readyApk = apkFile,
                    stage = "",
                    statusMessage = "SHA-256 verified. Ready to install.",
                    error = null,
                )
                triggerApkInstall(context, apkFile)
            }.onFailure { err ->
                _updateState.value = _updateState.value.copy(
                    downloading = false,
                    stage = "",
                    error = err.message ?: "Update download failed",
                )
            }
        }
    }

    private fun triggerApkInstall(context: Context, apkFile: File) {
        if (!AppUpdater.canRequestPackageInstalls(context)) {
            _updateState.value = _updateState.value.copy(
                statusMessage = "Allow \"Install unknown apps\" for Pureband, then tap Install APK.",
            )
            runCatching {
                context.startActivity(AppUpdater.buildInstallUnknownAppsIntent(context))
            }
            return
        }
        runCatching {
            context.startActivity(AppUpdater.buildInstallApkIntent(context, apkFile))
            _updateState.value = _updateState.value.copy(
                statusMessage = "Installer opened — tap Update to finish.",
                error = null,
            )
        }.onFailure { err ->
            _updateState.value = _updateState.value.copy(
                error = "Could not launch installer: ${err.message}",
            )
        }
    }

    override fun onCleared() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        mediaController = null
        super.onCleared()
    }
}
