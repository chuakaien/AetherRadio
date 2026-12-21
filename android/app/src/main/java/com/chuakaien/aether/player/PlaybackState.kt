package com.chuakaien.aether.player

import android.graphics.Bitmap
import com.chuakaien.aether.data.Station
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class PlaybackStatus {
    IDLE,
    BUFFERING,
    PLAYING,
    PAUSED,
    RECONNECTING,
    ERROR,
}

data class PlaybackUiState(
    val station: Station? = null,
    val status: PlaybackStatus = PlaybackStatus.IDLE,
    val nowPlaying: String? = null,
    val artworkUrl: String? = null,
    val artworkBitmap: Bitmap? = null,
    val stationLogoBitmap: Bitmap? = null,
    val streamKbs: Float? = null,
    val streamKbps: Int? = null,
    val levelerDb: Float? = null,
    val errorMessage: String? = null,
    val reconnectAttempt: Int = 0,
    val queueSize: Int = 0,
) {
    val isActive: Boolean
        get() = status == PlaybackStatus.PLAYING ||
            status == PlaybackStatus.BUFFERING ||
            status == PlaybackStatus.RECONNECTING

    val displayArtworkBitmap: Bitmap?
        get() = artworkBitmap ?: stationLogoBitmap

    val isStationLogoFallback: Boolean
        get() = artworkBitmap == null && stationLogoBitmap != null
}

/**
 * In-process reactive bridge between RadioPlaybackService and Compose UI,
 * complementing MediaController so live status, reconnect state, and
 * full Station metadata update instantaneously.
 */
object PlaybackBus {
    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    fun update(transform: (PlaybackUiState) -> PlaybackUiState) {
        _state.value = transform(_state.value)
    }
}
