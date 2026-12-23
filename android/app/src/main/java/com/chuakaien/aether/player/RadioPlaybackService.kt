package com.chuakaien.aether.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import com.chuakaien.aether.MainActivity
import com.chuakaien.aether.data.ArtworkResolver
import com.chuakaien.aether.data.NowPlayingCleaner
import com.chuakaien.aether.data.ResolvedArtwork
import com.chuakaien.aether.data.Station
import com.chuakaien.aether.data.StationRepository
import com.chuakaien.aether.data.StationScope
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.log10
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
class RadioPlaybackService : MediaLibraryService() {

    private lateinit var repository: StationRepository
    private lateinit var artworkResolver: ArtworkResolver
    private lateinit var overlayController: FloatingOverlayController
    private lateinit var exoPlayer: ExoPlayer
    private lateinit var carPlayer: CarRadioPlayer
    private lateinit var loudnessLeveler: LoudnessLevelerAudioProcessor
    private var mediaLibrarySession: MediaLibrarySession? = null

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var reconnectJob: Job? = null
    private var artworkJob: Job? = null
    private var logoJob: Job? = null
    private var telemetryJob: Job? = null
    private var reconnectAttempts = 0
    private var autoHealAttemptedStationId: String? = null
    private var lastArtworkTrack: String? = null
    private var currentStationLogo: ResolvedArtwork? = null

    // Live network throughput counter (bytes downloaded across direct & HLS segments)
    private val transferredBytes = AtomicLong(0L)
    @Volatile
    private var telemetryResetToken = 0L

    // Station cache keyed by mediaId so ephemeral Discover stations resolve cleanly too
    private val stationCache = LinkedHashMap<String, Station>()

    override fun onCreate() {
        super.onCreate()
        repository = StationRepository.getInstance(this)
        artworkResolver = ArtworkResolver(repository.httpClient)
        refreshStationCache()

        val okHttp = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .addInterceptor { chain ->
                val req = chain.request()
                val resp = chain.proceed(req)
                // Some broadcasters (e.g. SomaFM) block custom player User-Agents with 403;
                // retry once with a standard browser User-Agent while keeping default UA first for strict hosts.
                if (resp.code == 403) {
                    resp.close()
                    val retryReq = req.newBuilder()
                        .header(
                            "User-Agent",
                            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
                        )
                        .build()
                    chain.proceed(retryReq)
                } else {
                    resp
                }
            }
            .build()

        val transferListener = object : TransferListener {
            override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}
            override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}
            override fun onBytesTransferred(
                source: DataSource,
                dataSpec: DataSpec,
                isNetwork: Boolean,
                bytesTransferred: Int,
            ) {
                if (isNetwork && bytesTransferred > 0) {
                    transferredBytes.addAndGet(bytesTransferred.toLong())
                }
            }
            override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}
        }

        val dataSourceFactory = OkHttpDataSource.Factory(okHttp)
            .setUserAgent(StationRepository.USER_AGENT)
            .setTransferListener(transferListener)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 45_000,
                /* bufferForPlaybackMs = */ 1_500,
                /* bufferForPlaybackAfterRebufferMs = */ 3_000,
            )
            .build()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        loudnessLeveler = LoudnessLevelerAudioProcessor(
            enabled = repository.settings.value.autoVolumeLeveler,
        )

        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(loudnessLeveler))
                    .build()
            }
        }

        exoPlayer = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        serviceScope.launch {
            repository.settings.collect { settings ->
                loudnessLeveler.enabled = settings.autoVolumeLeveler
                val active = exoPlayer.playWhenReady &&
                    exoPlayer.currentMediaItem != null &&
                    (exoPlayer.playbackState == Player.STATE_READY ||
                        exoPlayer.playbackState == Player.STATE_BUFFERING)
                val nextLvl = currentLevelerDb(active)
                PlaybackBus.update { cur ->
                    if (cur.levelerDb != nextLvl) cur.copy(levelerDb = nextLvl) else cur
                }
            }
        }

        exoPlayer.repeatMode = Player.REPEAT_MODE_ALL

        carPlayer = CarRadioPlayer(exoPlayer)
        exoPlayer.addListener(playerListener)

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        mediaLibrarySession = MediaLibrarySession.Builder(this, carPlayer, libraryCallback)
            .setSessionActivity(sessionActivityPendingIntent)
            .build()

        overlayController = FloatingOverlayController(
            context = this,
            repository = repository,
            onTogglePlayPause = { handleOverlayTogglePlayPause() },
            onSkipPrevious = { handleOverlaySkip(-1) },
            onSkipNext = { handleOverlaySkip(1) },
            onToggleFavorite = { st -> repository.toggleFavorite(st.id) },
            onPlayStation = { st, list -> handleOverlayPlayStation(st, list) },
        )

        activeInstance = this

        serviceScope.launch {
            combine(PlaybackBus.state, repository.favorites) { state, favs ->
                state to favs
            }.collect { (state, favs) ->
                overlayController.render(state, favs)
            }
        }

        startTelemetryTicker()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SHOW_OVERLAY -> showFloatingOverlay(startCollapsed = false)
            ACTION_HIDE_OVERLAY -> hideFloatingOverlay()
            ACTION_APP_FOREGROUND -> hideFloatingOverlay()
            ACTION_APP_BACKGROUND -> handleAppBackgrounded()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    private fun showFloatingOverlay(startCollapsed: Boolean = false) {
        if (::overlayController.isInitialized) {
            overlayController.show(startCollapsed = startCollapsed)
        }
    }

    private fun hideFloatingOverlay() {
        if (::overlayController.isInitialized) {
            overlayController.hide()
        }
    }

    private fun handleAppBackgrounded() {
        if (
            ::overlayController.isInitialized &&
            repository.settings.value.autoOverlayOnLeave &&
            PlaybackBus.state.value.isActive &&
            overlayController.canDrawOverlays()
        ) {
            overlayController.show()
        }
    }

    private fun handleOverlayTogglePlayPause() {
        val state = PlaybackBus.state.value
        if (state.isActive) {
            exoPlayer.pause()
        } else if (exoPlayer.mediaItemCount > 0) {
            exoPlayer.prepare()
            exoPlayer.play()
        } else {
            val scopeStations = repository.stationsForScope(repository.settings.value.lastScope)
                .ifEmpty { repository.stations.value }
            val fallback = repository.settings.value.lastStationId?.let { repository.findStationById(it) }
                ?: scopeStations.firstOrNull()
            if (fallback != null) {
                handleOverlayPlayStation(fallback, scopeStations)
            }
        }
    }

    private fun handleOverlaySkip(direction: Int) {
        val list = repository.stationsForScope(repository.settings.value.lastScope)
            .ifEmpty { repository.stations.value }
        if (list.isNotEmpty()) {
            val curId = PlaybackBus.state.value.station?.id
            val idx = list.indexOfFirst { it.id == curId }
            val target = if (direction >= 0) {
                if (idx < 0) list.first() else list[(idx + 1) % list.size]
            } else {
                if (idx <= 0) list.last() else list[idx - 1]
            }
            handleOverlayPlayStation(target, list)
        } else if (exoPlayer.mediaItemCount > 1) {
            if (direction >= 0) carPlayer.seekToNext() else carPlayer.seekToPrevious()
            exoPlayer.prepare()
            exoPlayer.play()
        }
    }

    private fun handleOverlayPlayStation(station: Station, list: List<Station>) {
        val queue = if (list.any { it.id == station.id }) list else listOf(station) + list
        val startIndex = queue.indexOfFirst { it.id == station.id }.coerceAtLeast(0)
        val items = queue.map { stationToMediaItem(it) }
        exoPlayer.setMediaItems(items, startIndex, 0L)
        exoPlayer.prepare()
        exoPlayer.play()
        repository.recordLastPlayed(station.id)
    }

    private fun currentLevelerDb(active: Boolean): Float? {
        if (!active || !loudnessLeveler.enabled) return null
        val gain = loudnessLeveler.currentGainValue().toDouble().coerceAtLeast(0.01)
        val db = 20.0 * log10(gain)
        return (db * 10.0).roundToInt() / 10.0f
    }

    private fun resetTelemetryWindow() {
        telemetryResetToken += 1L
        PlaybackBus.update {
            if (it.streamKbs != null || it.streamKbps != null || it.levelerDb != null) {
                it.copy(streamKbs = null, streamKbps = null, levelerDb = null)
            } else {
                it
            }
        }
    }

    private fun startTelemetryTicker() {
        telemetryJob?.cancel()
        telemetryJob = serviceScope.launch {
            val window = ArrayDeque<Pair<Long, Long>>() // (timestampMs, totalBytes)
            var lastToken = telemetryResetToken
            var stalledBufferingTicks = 0
            var lastSeenTotalBytes = transferredBytes.get()
            while (true) {
                delay(1_500L)
                val curToken = telemetryResetToken
                val active = exoPlayer.playWhenReady &&
                    exoPlayer.currentMediaItem != null &&
                    (exoPlayer.playbackState == Player.STATE_READY ||
                        exoPlayer.playbackState == Player.STATE_BUFFERING)
                val lvlDb = currentLevelerDb(active)

                if (!active || curToken != lastToken) {
                    window.clear()
                    lastToken = curToken
                    stalledBufferingTicks = 0
                    lastSeenTotalBytes = transferredBytes.get()
                    if (!active) {
                        PlaybackBus.update {
                            if (it.streamKbs != null || it.streamKbps != null || it.levelerDb != null) {
                                it.copy(streamKbs = null, streamKbps = null, levelerDb = null)
                            } else {
                                it
                            }
                        }
                    } else {
                        window.addLast(System.currentTimeMillis() to transferredBytes.get())
                        PlaybackBus.update { cur ->
                            if (cur.levelerDb != lvlDb) cur.copy(levelerDb = lvlDb) else cur
                        }
                    }
                    continue
                }

                val now = System.currentTimeMillis()
                val total = transferredBytes.get()

                // Buffering stall watchdog: if ExoPlayer hangs in STATE_BUFFERING with zero bytes
                // for ~10.5s (half-open socket after network hiccup), nudge reconnect cleanly.
                if (exoPlayer.playbackState == Player.STATE_BUFFERING && reconnectJob?.isActive != true) {
                    if (total == lastSeenTotalBytes) {
                        stalledBufferingTicks += 1
                        if (stalledBufferingTicks >= 7 && reconnectAttempts < MAX_RECONNECT_ATTEMPTS) {
                            stalledBufferingTicks = 0
                            scheduleReconnect("Connection timed out")
                            continue
                        }
                    } else {
                        stalledBufferingTicks = 0
                    }
                } else {
                    stalledBufferingTicks = 0
                }
                lastSeenTotalBytes = total
                if (window.isEmpty()) {
                    window.addLast(now to total)
                    PlaybackBus.update { cur ->
                        if (cur.levelerDb != lvlDb) cur.copy(levelerDb = lvlDb) else cur
                    }
                    continue
                }
                window.addLast(now to total)
                // Keep a ~6-second sliding window so HLS burst downloads average smoothly
                while (window.size > 5) {
                    window.removeFirst()
                }

                val oldest = window.first()
                val elapsedSec = (now - oldest.first) / 1000.0
                val deltaBytes = (total - oldest.second).coerceAtLeast(0L)
                val measuredKbs = if (elapsedSec >= 0.5 && deltaBytes > 0L) {
                    (((deltaBytes / elapsedSec) / 1000.0) * 10.0).roundToInt() / 10.0f
                } else {
                    null
                }
                val liveKbps = exoPlayer.audioFormat?.bitrate
                    ?.takeIf { it > 0 }
                    ?.let { (it + 500) / 1000 }

                PlaybackBus.update { cur ->
                    val nextKbs = measuredKbs ?: cur.streamKbs
                    val nextKbps = liveKbps ?: cur.streamKbps
                    if (cur.streamKbs != nextKbs || cur.streamKbps != nextKbps || cur.levelerDb != lvlDb) {
                        cur.copy(streamKbs = nextKbs, streamKbps = nextKbps, levelerDb = lvlDb)
                    } else {
                        cur
                    }
                }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaLibrarySession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaLibrarySession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        if (::overlayController.isInitialized) {
            overlayController.hide()
        }
        reconnectJob?.cancel()
        artworkJob?.cancel()
        logoJob?.cancel()
        telemetryJob?.cancel()
        serviceScope.cancel()
        mediaLibrarySession?.run {
            player.release()
            release()
            mediaLibrarySession = null
        }
        PlaybackBus.update { PlaybackUiState() }
        super.onDestroy()
    }

    private fun refreshStationCache() {
        for (st in repository.stations.value) {
            stationCache[st.id] = st
        }
    }

    private fun currentStationFromPlayer(): Station? {
        val item = exoPlayer.currentMediaItem ?: return null
        return stationFromMediaItem(item)
    }

    private fun stationFromMediaItem(item: MediaItem): Station? {
        val id = stripCategoryPrefix(item.mediaId)
        // Prefer latest repository station first so updated logos/metadata are always fresh
        repository.findStationById(id)?.let {
            stationCache[id] = it
            return it
        }
        stationCache[id]?.let { return it }
        val extras = item.mediaMetadata.extras ?: return null
        val url = extras.getString(EXTRA_URL) ?: item.localConfiguration?.uri?.toString() ?: return null
        val name = extras.getString(EXTRA_NAME) ?: item.mediaMetadata.title?.toString() ?: return null
        return Station(
            id = id.ifEmpty { "stream-${url.hashCode()}" },
            name = name,
            location = extras.getString(EXTRA_LOCATION) ?: "Global",
            country = extras.getString(EXTRA_COUNTRY) ?: "GL",
            language = extras.getString(EXTRA_LANGUAGE) ?: "Unknown",
            genre = extras.getString(EXTRA_GENRE) ?: "Radio",
            format = extras.getString(EXTRA_FORMAT) ?: "Stream",
            url = url,
            logo = extras.getString(EXTRA_LOGO),
            custom = extras.getBoolean(EXTRA_CUSTOM, false),
            top40 = extras.getBoolean(EXTRA_TOP40, false),
        ).also { stationCache[it.id] = it }
    }

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            cancelReconnect()
            artworkJob?.cancel()
            logoJob?.cancel()
            lastArtworkTrack = null
            currentStationLogo = null
            resetTelemetryWindow()
            loudnessLeveler.resetGain()
            val station = mediaItem?.let { stationFromMediaItem(it) }
            if (station?.id != autoHealAttemptedStationId) {
                autoHealAttemptedStationId = null
            }
            carPlayer.updateStationContext(station, null, null)
            if (station != null) {
                repository.recordLastPlayed(station.id)
            }
            PlaybackBus.update {
                it.copy(
                    station = station,
                    nowPlaying = null,
                    artworkUrl = null,
                    artworkBitmap = null,
                    stationLogoBitmap = null,
                    streamKbs = null,
                    streamKbps = null,
                    levelerDb = if (loudnessLeveler.enabled && exoPlayer.playWhenReady) 0.0f else null,
                    errorMessage = null,
                    reconnectAttempt = 0,
                    queueSize = exoPlayer.mediaItemCount,
                    status = deriveStatus(),
                )
            }
            if (station != null) {
                ensureStationLogoLoaded(station)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                cancelReconnect()
            }
            val station = currentStationFromPlayer()
            if (playbackState == Player.STATE_READY && station != null) {
                ensureStationLogoLoaded(station)
            }
            PlaybackBus.update {
                it.copy(
                    station = station ?: it.station,
                    status = deriveStatus(),
                    queueSize = exoPlayer.mediaItemCount,
                    errorMessage = if (playbackState == Player.STATE_READY) null else it.errorMessage,
                )
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                cancelReconnect()
                currentStationFromPlayer()?.let { ensureStationLogoLoaded(it) }
            }
            PlaybackBus.update {
                it.copy(
                    station = currentStationFromPlayer() ?: it.station,
                    status = deriveStatus(),
                )
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady) {
                cancelReconnect()
                resetTelemetryWindow()
            }
            PlaybackBus.update {
                it.copy(
                    station = currentStationFromPlayer() ?: it.station,
                    status = deriveStatus(),
                )
            }
        }

        override fun onMetadata(metadata: Metadata) {
            var rawTitle: String? = null
            var id3Artist: String? = null
            var id3Title: String? = null

            for (i in 0 until metadata.length()) {
                when (val entry = metadata.get(i)) {
                    is IcyInfo -> {
                        if (!entry.title.isNullOrBlank()) {
                            rawTitle = entry.title
                        }
                    }
                    is TextInformationFrame -> {
                        val value = entry.values.firstOrNull()?.trim()
                        if (!value.isNullOrEmpty()) {
                            when (entry.id) {
                                "TIT2" -> id3Title = value
                                "TPE1" -> id3Artist = value
                            }
                        }
                    }
                }
            }

            if (rawTitle == null && id3Title != null) {
                rawTitle = if (!id3Artist.isNullOrEmpty() && !id3Artist.equals(id3Title, ignoreCase = true)) {
                    "$id3Artist - $id3Title"
                } else {
                    id3Title
                }
            }

            rawTitle?.let { applyRawNowPlaying(it) }
        }

        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
            val station = currentStationFromPlayer() ?: return
            val raw = mediaMetadata.title?.toString()?.trim()
            if (!raw.isNullOrEmpty() && !raw.equals(station.name, ignoreCase = true)) {
                applyRawNowPlaying(raw)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val station = currentStationFromPlayer()
            val reason = error.localizedMessage ?: error.errorCodeName
            if (station != null && exoPlayer.playWhenReady && reconnectAttempts < MAX_RECONNECT_ATTEMPTS) {
                scheduleReconnect(reason)
            } else {
                PlaybackBus.update {
                    it.copy(
                        station = station ?: it.station,
                        status = PlaybackStatus.ERROR,
                        errorMessage = "Stream unavailable ($reason)",
                    )
                }
            }
        }
    }

    private fun applyRawNowPlaying(raw: String) {
        val station = currentStationFromPlayer() ?: return
        val cleaned = NowPlayingCleaner.clean(raw)
        val filtered = if (cleaned != null && cleaned.equals(station.name, ignoreCase = true)) {
            null
        } else {
            cleaned
        }
        val trackChanged = filtered != lastArtworkTrack
        if (trackChanged) {
            artworkJob?.cancel()
            lastArtworkTrack = filtered
            carPlayer.updateStationContext(station, filtered, currentStationLogo)
            PlaybackBus.update {
                it.copy(
                    nowPlaying = filtered,
                    artworkUrl = null,
                    artworkBitmap = null,
                )
            }
            if (!filtered.isNullOrBlank()) {
                val targetStationId = station.id
                artworkJob = serviceScope.launch {
                    val art = artworkResolver.resolve(filtered)
                    val curStation = currentStationFromPlayer()
                    if (curStation?.id == targetStationId && lastArtworkTrack == filtered && art != null) {
                        carPlayer.updateStationContext(curStation, filtered, art)
                        PlaybackBus.update {
                            it.copy(
                                artworkUrl = art.url,
                                artworkBitmap = art.bitmap,
                            )
                        }
                    }
                }
            }
        } else {
            PlaybackBus.update { it.copy(nowPlaying = filtered) }
        }
    }

    private fun deriveStatus(): PlaybackStatus {
        if (reconnectJob?.isActive == true) return PlaybackStatus.RECONNECTING
        if (exoPlayer.playerError != null) return PlaybackStatus.ERROR
        return when (exoPlayer.playbackState) {
            Player.STATE_BUFFERING -> if (exoPlayer.playWhenReady) PlaybackStatus.BUFFERING else PlaybackStatus.PAUSED
            Player.STATE_READY -> if (exoPlayer.playWhenReady) PlaybackStatus.PLAYING else PlaybackStatus.PAUSED
            Player.STATE_ENDED -> PlaybackStatus.PAUSED
            else -> if (exoPlayer.currentMediaItem != null) PlaybackStatus.PAUSED else PlaybackStatus.IDLE
        }
    }

    private fun cancelReconnect() {
        reconnectJob?.cancel()
        reconnectJob = null
        reconnectAttempts = 0
    }

    private fun ensureStationLogoLoaded(station: Station) {
        val logoUrl = station.logo?.trim().orEmpty()
        if (logoUrl.isEmpty()) return
        if (currentStationLogo?.url == logoUrl && PlaybackBus.state.value.stationLogoBitmap != null) return
        if (logoJob?.isActive == true) return
        val targetStationId = station.id
        logoJob = serviceScope.launch {
            val logo = artworkResolver.resolveLogo(logoUrl)
            val curStation = currentStationFromPlayer()
            if (curStation?.id == targetStationId && logo != null) {
                currentStationLogo = logo
                val hasTrackArt = PlaybackBus.state.value.artworkBitmap != null
                if (!hasTrackArt) {
                    carPlayer.updateStationContext(curStation, lastArtworkTrack, logo)
                }
                PlaybackBus.update {
                    if (it.station?.id == targetStationId) {
                        it.copy(stationLogoBitmap = logo.bitmap)
                    } else {
                        it
                    }
                }
            }
        }
    }

    private fun scheduleReconnect(reason: String) {
        reconnectJob?.cancel()
        reconnectAttempts += 1
        val attempt = reconnectAttempts
        val delayMs = when (attempt) {
            1 -> 1_000L
            2 -> 2_500L
            else -> (attempt * 2_000L).coerceAtMost(8_000L)
        }

        PlaybackBus.update {
            it.copy(
                status = PlaybackStatus.RECONNECTING,
                reconnectAttempt = attempt,
                errorMessage = "Signal lost — reconnecting ($attempt/$MAX_RECONNECT_ATTEMPTS)...",
            )
        }

        reconnectJob = serviceScope.launch {
            val curStation = currentStationFromPlayer()
            // Only fall back to Radio Browser after 2 direct retries fail so brief hiccups never replace a good feed
            if (attempt == 3 && curStation != null && autoHealAttemptedStationId != curStation.id) {
                autoHealAttemptedStationId = curStation.id
                PlaybackBus.update {
                    it.copy(
                        status = PlaybackStatus.RECONNECTING,
                        reconnectAttempt = attempt,
                        errorMessage = "Checking Radio Browser for updated stream...",
                    )
                }
                val replacementUrl = repository.findReplacementStreamUrl(curStation)
                val stillSame = currentStationFromPlayer()?.id == curStation.id
                if (stillSame && replacementUrl != null) {
                    val healed = curStation.copy(url = replacementUrl)
                    stationCache[healed.id] = healed
                    val idx = exoPlayer.currentMediaItemIndex
                    if (idx >= 0 && idx < exoPlayer.mediaItemCount) {
                        exoPlayer.replaceMediaItem(idx, stationToMediaItem(healed))
                        exoPlayer.prepare()
                        exoPlayer.play()
                        return@launch
                    }
                }
            }
            delay(delayMs)
            if (exoPlayer.currentMediaItem != null) {
                exoPlayer.seekToDefaultPosition()
                exoPlayer.prepare()
                exoPlayer.play()
            }
        }
    }

    /**
     * Wraps ExoPlayer so that:
     * 1. Steering wheel / Android Auto Previous & Next ALWAYS switch radio stations
     *    (never seek back to 0:00 of the current live stream).
     * 2. Clean live track metadata is pushed to MediaSession (Android Auto, car cluster,
     *    head unit launcher widget, and notification shade) without interrupting audio.
     */
    private class CarRadioPlayer(player: ExoPlayer) : ForwardingPlayer(player) {
        private var currentStation: Station? = null
        private var liveTrackTitle: String? = null
        private var liveArtwork: ResolvedArtwork? = null
        private val externalListeners = CopyOnWriteArraySet<Player.Listener>()

        private val listenerWrappers = LinkedHashMap<Player.Listener, Player.Listener>()

        fun updateStationContext(station: Station?, trackTitle: String?, artwork: ResolvedArtwork?) {
            currentStation = station
            liveTrackTitle = trackTitle
            liveArtwork = artwork
            val meta = buildLiveMediaMetadata()
            for (listener in externalListeners) {
                listener.onMediaMetadataChanged(meta)
            }
        }

        private fun buildLiveMediaMetadata(): MediaMetadata {
            val st = currentStation ?: return super.getMediaMetadata()
            val track = liveTrackTitle
            val art = liveArtwork
            val builder = MediaMetadata.Builder()
                .setTitle(track ?: st.name)
                .setArtist(if (track != null) st.name else "${st.location} • ${st.genre}")
                .setSubtitle(st.location)
                .setAlbumTitle("Pureband")
                .setDisplayTitle(track ?: st.name)
                .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
            if (art != null) {
                builder.setArtworkUri(Uri.parse(art.url))
                builder.setArtworkData(art.bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            }
            return builder.build()
        }

        override fun getMediaMetadata(): MediaMetadata = buildLiveMediaMetadata()

        override fun addListener(listener: Player.Listener) {
            externalListeners.add(listener)
            val wrapper = object : Player.Listener by listener {
                override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                    listener.onMediaMetadataChanged(buildLiveMediaMetadata())
                }
            }
            synchronized(listenerWrappers) {
                listenerWrappers[listener] = wrapper
            }
            super.addListener(wrapper)
        }

        override fun removeListener(listener: Player.Listener) {
            externalListeners.remove(listener)
            val wrapper = synchronized(listenerWrappers) { listenerWrappers.remove(listener) }
            super.removeListener(wrapper ?: listener)
        }

        override fun seekToNext() {
            if (mediaItemCount > 1) {
                seekToNextMediaItem()
            }
        }

        override fun seekToPrevious() {
            if (mediaItemCount > 1) {
                seekToPreviousMediaItem()
            }
        }

        override fun hasNextMediaItem(): Boolean = mediaItemCount > 1

        override fun hasPreviousMediaItem(): Boolean = mediaItemCount > 1

        override fun getAvailableCommands(): Player.Commands {
            val base = super.getAvailableCommands()
            return if (mediaItemCount > 1) {
                base.buildUpon()
                    .addAll(
                        COMMAND_SEEK_TO_NEXT,
                        COMMAND_SEEK_TO_PREVIOUS,
                        COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                        COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    )
                    .build()
            } else {
                base
            }
        }
    }

    // -------------------------------------------------------------------------
    // Android Auto & Head Unit MediaBrowser Browse Tree
    // -------------------------------------------------------------------------
    private val libraryCallback = object : MediaLibrarySession.Callback {

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val root = MediaItem.Builder()
                .setMediaId(ROOT_ID)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle("Pureband")
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                        .build()
                )
                .build()
            return Futures.immediateFuture(LibraryResult.ofItem(root, params))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            refreshStationCache()
            val items: List<MediaItem> = when (parentId) {
                ROOT_ID -> AUTO_CATEGORIES.map { (scope, subtitle) ->
                    val count = repository.stationsForScope(scope).size
                    MediaItem.Builder()
                        .setMediaId("$CAT_PREFIX${scope.key}")
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle(scope.label)
                                .setSubtitle("$count stations • $subtitle")
                                .setIsBrowsable(true)
                                .setIsPlayable(false)
                                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_RADIO_STATIONS)
                                .build()
                        )
                        .build()
                }
                else -> {
                    val scopeKey = parentId.removePrefix(CAT_PREFIX)
                    val scope = StationScope.fromKey(scopeKey)
                    repository.stationsForScope(scope).map { st ->
                        stationToMediaItem(st, categoryPrefix = scope.key)
                    }
                }
            }
            return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(items), params))
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            refreshStationCache()
            val cleanId = stripCategoryPrefix(mediaId)
            val station = stationCache[cleanId] ?: repository.findStationById(cleanId)
            return if (station != null) {
                Futures.immediateFuture(LibraryResult.ofItem(stationToMediaItem(station), null))
            } else {
                Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE))
            }
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> {
            refreshStationCache()
            val resolved = mediaItems.map { item -> resolvePlayableMediaItem(item) }.toMutableList()
            return Futures.immediateFuture(resolved)
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaItemsWithStartPosition> {
            refreshStationCache()
            // If Android Auto sends a single station item (e.g. "cat:top40|kiis-1027"),
            // expand it to the full category playlist so steering wheel Next/Prev works!
            if (mediaItems.size == 1 && mediaItems[0].localConfiguration?.uri == null) {
                val rawId = mediaItems[0].mediaId
                val scopeKey = extractCategoryPrefix(rawId)
                val stationId = stripCategoryPrefix(rawId)
                val scope = if (scopeKey != null) StationScope.fromKey(scopeKey) else StationScope.ALL
                val siblingStations = repository.stationsForScope(scope)
                val targetIndex = siblingStations.indexOfFirst { it.id == stationId }
                if (targetIndex >= 0) {
                    val playlist = siblingStations.map { stationToMediaItem(it) }
                    return Futures.immediateFuture(
                        MediaItemsWithStartPosition(playlist, targetIndex, C.TIME_UNSET)
                    )
                }
            }

            val resolved = mediaItems.map { resolvePlayableMediaItem(it) }
            val safeStart = startIndex.coerceIn(0, (resolved.size - 1).coerceAtLeast(0))
            return Futures.immediateFuture(
                MediaItemsWithStartPosition(resolved, safeStart, C.TIME_UNSET)
            )
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> {
            val matches = searchLocalStations(query)
            session.notifySearchResultChanged(browser, query, matches.size, params)
            return Futures.immediateFuture(LibraryResult.ofVoid(params))
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val matches = searchLocalStations(query).map { stationToMediaItem(it) }
            return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(matches), params))
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaItemsWithStartPosition> {
            refreshStationCache()
            val settings = repository.settings.value
            val scopeStations = repository.stationsForScope(settings.lastScope)
                .ifEmpty { repository.stations.value }
            val lastId = settings.lastStationId
            val idx = scopeStations.indexOfFirst { it.id == lastId }.takeIf { it >= 0 } ?: 0
            val playlist = scopeStations.map { stationToMediaItem(it) }
            return Futures.immediateFuture(
                MediaItemsWithStartPosition(playlist, idx, C.TIME_UNSET)
            )
        }
    }

    private fun resolvePlayableMediaItem(item: MediaItem): MediaItem {
        if (item.localConfiguration?.uri != null) {
            stationFromMediaItem(item) // ensure cached
            return item
        }
        val cleanId = stripCategoryPrefix(item.mediaId)
        val station = stationCache[cleanId] ?: repository.findStationById(cleanId)
        return if (station != null) stationToMediaItem(station) else item
    }

    private fun searchLocalStations(query: String): List<Station> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return repository.stationsForScope(StationScope.TOP40)
        return repository.stations.value.filter { st ->
            st.name.lowercase().contains(q) ||
                st.location.lowercase().contains(q) ||
                st.genre.lowercase().contains(q) ||
                st.language.lowercase().contains(q)
        }
    }

    companion object {
        private const val ROOT_ID = "aether_root"
        private const val CAT_PREFIX = "cat:"
        private const val MAX_RECONNECT_ATTEMPTS = 5

        private const val ACTION_SHOW_OVERLAY = "com.chuakaien.aether.action.SHOW_OVERLAY"
        private const val ACTION_HIDE_OVERLAY = "com.chuakaien.aether.action.HIDE_OVERLAY"
        private const val ACTION_APP_FOREGROUND = "com.chuakaien.aether.action.APP_FOREGROUND"
        private const val ACTION_APP_BACKGROUND = "com.chuakaien.aether.action.APP_BACKGROUND"

        @Volatile
        private var activeInstance: RadioPlaybackService? = null

        fun showOverlay(context: android.content.Context) {
            val running = activeInstance
            if (running != null) {
                running.showFloatingOverlay(startCollapsed = false)
            } else {
                runCatching {
                    context.startService(
                        Intent(context, RadioPlaybackService::class.java).apply {
                            action = ACTION_SHOW_OVERLAY
                        }
                    )
                }
            }
        }

        fun hideOverlay() {
            activeInstance?.hideFloatingOverlay()
        }

        fun onAppForegroundChanged(inForeground: Boolean) {
            val running = activeInstance ?: return
            if (inForeground) {
                running.hideFloatingOverlay()
            } else {
                running.handleAppBackgrounded()
            }
        }

        const val EXTRA_URL = "station_url"
        const val EXTRA_NAME = "station_name"
        const val EXTRA_LOCATION = "station_location"
        const val EXTRA_COUNTRY = "station_country"
        const val EXTRA_LANGUAGE = "station_language"
        const val EXTRA_GENRE = "station_genre"
        const val EXTRA_FORMAT = "station_format"
        const val EXTRA_LOGO = "station_logo"
        const val EXTRA_CUSTOM = "station_custom"
        const val EXTRA_TOP40 = "station_top40"

        private val AUTO_CATEGORIES = listOf(
            StationScope.FAVORITES to "Your Starred Stations",
            StationScope.TOP40 to "Global Hit Music & CHR",
            StationScope.SINGAPORE to "Mediacorp, SPH & More",
            StationScope.MALAYSIA to "MY FM, Hitz, Fly & More",
            StationScope.CHINA_HK_TW to "Shanghai SMG, RTHK, Taiwan",
            StationScope.JP_KR to "Tokyo, KBS & Asian Hits",
            StationScope.WEST to "US, UK, AU & Europe",
            StationScope.ALL to "Full Curated Catalog",
        )

        private fun stripCategoryPrefix(mediaId: String): String {
            val pipe = mediaId.indexOf('|')
            return if (pipe >= 0) mediaId.substring(pipe + 1) else mediaId
        }

        private fun extractCategoryPrefix(mediaId: String): String? {
            if (!mediaId.startsWith(CAT_PREFIX)) return null
            val pipe = mediaId.indexOf('|')
            return if (pipe > CAT_PREFIX.length) mediaId.substring(CAT_PREFIX.length, pipe) else null
        }

        fun stationToMediaItem(station: Station, categoryPrefix: String? = null): MediaItem {
            val extras = Bundle().apply {
                putString(EXTRA_URL, station.url)
                putString(EXTRA_NAME, station.name)
                putString(EXTRA_LOCATION, station.location)
                putString(EXTRA_COUNTRY, station.country)
                putString(EXTRA_LANGUAGE, station.language)
                putString(EXTRA_GENRE, station.genre)
                putString(EXTRA_FORMAT, station.format)
                putString(EXTRA_LOGO, station.logo)
                putBoolean(EXTRA_CUSTOM, station.custom)
                putBoolean(EXTRA_TOP40, station.top40)
            }

            val mediaId = if (categoryPrefix != null) {
                "$CAT_PREFIX$categoryPrefix|${station.id}"
            } else {
                station.id
            }

            val builder = MediaItem.Builder()
                .setMediaId(mediaId)
                .setUri(Uri.parse(station.url))
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(station.name)
                        .setArtist("${station.location} • ${station.genre}")
                        .setSubtitle(station.location)
                        .setAlbumTitle("Pureband")
                        .setIsBrowsable(false)
                        .setIsPlayable(true)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                        .setExtras(extras)
                        .build()
                )

            if (station.url.contains(".m3u8", ignoreCase = true)) {
                builder.setMimeType(MimeTypes.APPLICATION_M3U8)
            }
            return builder.build()
        }
    }
}
