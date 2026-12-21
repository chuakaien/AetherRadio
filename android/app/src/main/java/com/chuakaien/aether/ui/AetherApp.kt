package com.chuakaien.aether.ui

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chuakaien.aether.BuildConfig
import com.chuakaien.aether.data.QualityTier
import com.chuakaien.aether.data.SourceKind
import com.chuakaien.aether.data.Station
import com.chuakaien.aether.data.StationQuality
import com.chuakaien.aether.data.StationRepository
import com.chuakaien.aether.data.StationScope
import com.chuakaien.aether.data.StationSource
import com.chuakaien.aether.player.PlaybackStatus
import com.chuakaien.aether.player.PlaybackUiState
import com.chuakaien.aether.ui.theme.AetherColors
import kotlin.math.abs
import kotlin.math.roundToInt

private val DISCOVER_COUNTRIES = listOf(
    "ALL" to "Global",
    "SG" to "Singapore",
    "MY" to "Malaysia",
    "US" to "US",
    "GB" to "UK",
    "AU" to "Australia",
    "JP" to "Japan",
    "KR" to "Korea",
    "CN" to "China",
    "HK" to "Hong Kong",
    "TW" to "Taiwan",
)

@Composable
fun AetherApp(
    viewModel: RadioViewModel,
    onLaunchFloatingPlayer: () -> Unit = {},
    onRequestOverlayPermission: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showAddDialog by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(AetherColors.Bg),
    ) {
        val isCarLandscape = maxWidth >= 640.dp

        if (isCarLandscape) {
            CarDashboardLayout(
                state = state,
                updateState = updateState,
                dockWidth = if (maxWidth >= 1080.dp) 360.dp else 310.dp,
                onSelectScope = viewModel::selectScope,
                onSearchChange = viewModel::setSearchQuery,
                onDiscoverQueryChange = viewModel::setDiscoverQuery,
                onDiscoverCountryChange = viewModel::setDiscoverCountry,
                onDiscoverSearch = viewModel::runDiscoverSearch,
                onPlayStation = viewModel::playStation,
                onTogglePlayPause = viewModel::togglePlayPause,
                onSkipNext = viewModel::skipNext,
                onSkipPrevious = viewModel::skipPrevious,
                onToggleFavorite = viewModel::toggleFavorite,
                onDeleteCustom = viewModel::deleteCustomStation,
                onOpenAdd = { showAddDialog = true },
                onOpenSettings = { showSettingsDialog = true },
                onLaunchFloatingPlayer = onLaunchFloatingPlayer,
                onInstallUpdate = {
                    showSettingsDialog = true
                    viewModel.downloadAndInstallUpdate(context)
                },
                onDismissUpdateBanner = viewModel::dismissUpdateBanner,
            )
        } else {
            PhonePortraitLayout(
                state = state,
                updateState = updateState,
                onSelectScope = viewModel::selectScope,
                onSearchChange = viewModel::setSearchQuery,
                onDiscoverQueryChange = viewModel::setDiscoverQuery,
                onDiscoverCountryChange = viewModel::setDiscoverCountry,
                onDiscoverSearch = viewModel::runDiscoverSearch,
                onPlayStation = viewModel::playStation,
                onTogglePlayPause = viewModel::togglePlayPause,
                onSkipNext = viewModel::skipNext,
                onSkipPrevious = viewModel::skipPrevious,
                onToggleFavorite = viewModel::toggleFavorite,
                onDeleteCustom = viewModel::deleteCustomStation,
                onOpenAdd = { showAddDialog = true },
                onOpenSettings = { showSettingsDialog = true },
                onLaunchFloatingPlayer = onLaunchFloatingPlayer,
                onInstallUpdate = {
                    showSettingsDialog = true
                    viewModel.downloadAndInstallUpdate(context)
                },
                onDismissUpdateBanner = viewModel::dismissUpdateBanner,
            )
        }
    }

    if (showAddDialog) {
        AddStationDialog(
            onDismiss = { showAddDialog = false },
            onAdd = { name, url, location, country, language, genre, format ->
                viewModel.addCustomStation(name, url, location, country, language, genre, format)
                showAddDialog = false
            },
        )
    }

    if (showSettingsDialog) {
        CarSettingsDialog(
            autoResume = state.settings.autoResumeOnOpen,
            autoVolumeLeveler = state.settings.autoVolumeLeveler,
            keepScreenOn = state.settings.keepScreenOn,
            autoOverlayOnLeave = state.settings.autoOverlayOnLeave,
            hasOverlayPermission = Settings.canDrawOverlays(context),
            totalStations = state.totalStations,
            top40Count = state.top40Count,
            updateState = updateState,
            onToggleAutoResume = viewModel::setAutoResume,
            onToggleAutoVolumeLeveler = viewModel::setAutoVolumeLeveler,
            onToggleKeepScreenOn = viewModel::setKeepScreenOn,
            onToggleAutoOverlay = { enabled ->
                viewModel.setAutoOverlayOnLeave(enabled)
                if (enabled && !Settings.canDrawOverlays(context)) {
                    onRequestOverlayPermission()
                }
            },
            onLaunchFloatingPlayer = {
                showSettingsDialog = false
                onLaunchFloatingPlayer()
            },
            onCheckUpdates = { viewModel.checkForUpdates(interactive = true) },
            onInstallUpdate = { viewModel.downloadAndInstallUpdate(context) },
            onDismiss = { showSettingsDialog = false },
        )
    }
}

@Composable
private fun CarDashboardLayout(
    state: MainUiState,
    updateState: UpdateUiState,
    dockWidth: Dp,
    onSelectScope: (StationScope) -> Unit,
    onSearchChange: (String) -> Unit,
    onDiscoverQueryChange: (String) -> Unit,
    onDiscoverCountryChange: (String) -> Unit,
    onDiscoverSearch: () -> Unit,
    onPlayStation: (Station) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onToggleFavorite: (Station) -> Unit,
    onDeleteCustom: (String) -> Unit,
    onOpenAdd: () -> Unit,
    onOpenSettings: () -> Unit,
    onLaunchFloatingPlayer: () -> Unit,
    onInstallUpdate: () -> Unit,
    onDismissUpdateBanner: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Left Car Control Dock
        CarNowPlayingDock(
            modifier = Modifier
                .width(dockWidth)
                .fillMaxHeight(),
            playback = state.playback,
            isFavorite = state.playback.station?.id?.let { it in state.favorites } == true,
            onTogglePlayPause = onTogglePlayPause,
            onSkipNext = onSkipNext,
            onSkipPrevious = onSkipPrevious,
            onToggleFavorite = { state.playback.station?.let(onToggleFavorite) },
            onOpenAdd = onOpenAdd,
            onOpenSettings = onOpenSettings,
            onLaunchFloatingPlayer = onLaunchFloatingPlayer,
        )

        // Right Station Browser
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (updateState.info?.hasUpdate == true && !updateState.dismissedBanner) {
                UpdateAvailableBanner(
                    version = updateState.info.latestVersion,
                    downloading = updateState.downloading,
                    onUpdate = onInstallUpdate,
                    onDismiss = onDismissUpdateBanner,
                )
            }

            CategoryTabsBar(
                selected = state.selectedScope,
                onSelect = onSelectScope,
                carMode = true,
            )

            if (state.selectedScope == StationScope.DISCOVER) {
                DiscoverControlsBar(
                    discover = state.discover,
                    onQueryChange = onDiscoverQueryChange,
                    onCountryChange = onDiscoverCountryChange,
                    onSearch = onDiscoverSearch,
                )
            } else {
                LocalSearchBar(
                    query = state.searchQuery,
                    count = state.visibleStations.size,
                    scopeLabel = state.selectedScope.label,
                    onQueryChange = onSearchChange,
                )
            }

            StationGridSection(
                modifier = Modifier.weight(1f),
                stations = state.visibleStations,
                libraryByStreamKey = state.libraryByStreamKey,
                favorites = state.favorites,
                activeStationId = state.playback.station?.id,
                playbackStatus = state.playback.status,
                isDiscover = state.selectedScope == StationScope.DISCOVER,
                discoverLoading = state.discover.loading,
                discoverError = state.discover.error,
                minCellWidth = 230.dp,
                onPlay = onPlayStation,
                onToggleFavorite = onToggleFavorite,
                onDeleteCustom = onDeleteCustom,
            )
        }
    }
}

private enum class PortraitPane {
    PLAYER,
    STATIONS,
}

@Composable
private fun PhonePortraitLayout(
    state: MainUiState,
    updateState: UpdateUiState,
    onSelectScope: (StationScope) -> Unit,
    onSearchChange: (String) -> Unit,
    onDiscoverQueryChange: (String) -> Unit,
    onDiscoverCountryChange: (String) -> Unit,
    onDiscoverSearch: () -> Unit,
    onPlayStation: (Station) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onToggleFavorite: (Station) -> Unit,
    onDeleteCustom: (String) -> Unit,
    onOpenAdd: () -> Unit,
    onOpenSettings: () -> Unit,
    onLaunchFloatingPlayer: () -> Unit,
    onInstallUpdate: () -> Unit,
    onDismissUpdateBanner: () -> Unit,
) {
    var activePane by rememberSaveable {
        mutableStateOf(
            if (state.playback.station != null) PortraitPane.PLAYER else PortraitPane.STATIONS
        )
    }
    var autoLandedOnPlayer by rememberSaveable {
        mutableStateOf(state.playback.station != null)
    }

    LaunchedEffect(state.playback.station?.id, state.playback.isActive) {
        if (!autoLandedOnPlayer && (state.playback.isActive || state.playback.station != null)) {
            activePane = PortraitPane.PLAYER
            autoLandedOnPlayer = true
        }
    }

    val isLive = state.playback.status == PlaybackStatus.PLAYING
    val artAmbient = remember(state.playback.displayArtworkBitmap, isLive) {
        val fallback = if (isLive) Color(0xFF132636) else Color(0xFF111822)
        ArtworkPalette.extractAmbientColor(state.playback.displayArtworkBitmap, fallback)
    }
    val targetGlow = if (activePane == PortraitPane.PLAYER) artAmbient else AetherColors.Bg
    val topGlow by animateColorAsState(
        targetValue = targetGlow,
        animationSpec = tween(650),
        label = "portraitTopGlow",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0.0f to topGlow,
                    0.54f to AetherColors.Bg,
                    1.0f to AetherColors.Bg,
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Unified Top Header: Aether dot + Player / Stations segmented switcher + utility icons
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(listOf(AetherColors.AccentHover, AetherColors.Accent))
                        ),
                )
                PortraitPaneSwitcher(
                    active = activePane,
                    onSelect = { activePane = it },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                IconButton(onClick = onLaunchFloatingPlayer, modifier = Modifier.size(38.dp)) {
                    Icon(
                        Icons.Rounded.PictureInPictureAlt,
                        contentDescription = "Float over Maps",
                        tint = AetherColors.AccentText,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(onClick = onOpenAdd, modifier = Modifier.size(38.dp)) {
                    Icon(
                        Icons.Rounded.Add,
                        contentDescription = "Add station",
                        tint = AetherColors.Text.copy(alpha = 0.85f),
                        modifier = Modifier.size(22.dp),
                    )
                }
                IconButton(onClick = onOpenSettings, modifier = Modifier.size(38.dp)) {
                    Icon(
                        Icons.Rounded.Settings,
                        contentDescription = "Settings",
                        tint = AetherColors.Text.copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        if (updateState.info?.hasUpdate == true && !updateState.dismissedBanner) {
            Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                UpdateAvailableBanner(
                    version = updateState.info.latestVersion,
                    downloading = updateState.downloading,
                    onUpdate = onInstallUpdate,
                    onDismiss = onDismissUpdateBanner,
                )
            }
        }

        AnimatedContent(
            targetState = activePane,
            transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
            label = "portraitPane",
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) { pane ->
            when (pane) {
                PortraitPane.PLAYER -> {
                    PortraitNowPlayingScreen(
                        playback = state.playback,
                        isFavorite = state.playback.station?.id?.let { it in state.favorites } == true,
                        onTogglePlayPause = onTogglePlayPause,
                        onSkipNext = onSkipNext,
                        onSkipPrevious = onSkipPrevious,
                        onToggleFavorite = { state.playback.station?.let(onToggleFavorite) },
                        onOpenStations = { activePane = PortraitPane.STATIONS },
                    )
                }

                PortraitPane.STATIONS -> {
                    val isLive = state.playback.status == PlaybackStatus.PLAYING
    val targetGlow = when {
        activePane != PortraitPane.PLAYER -> AetherColors.Bg
        isLive -> Color(0xFF331418)
        else -> Color(0xFF211315)
    }
    val topGlow by animateColorAsState(
        targetValue = targetGlow,
        animationSpec = tween(260),
        label = "portraitTopGlow",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0.0f to topGlow,
                    0.42f to AetherColors.Bg,
                    1.0f to AetherColors.Bg,
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CategoryTabsBar(
                                selected = state.selectedScope,
                                onSelect = onSelectScope,
                                carMode = false,
                            )

                            if (state.selectedScope == StationScope.DISCOVER) {
                                DiscoverControlsBar(
                                    discover = state.discover,
                                    onQueryChange = onDiscoverQueryChange,
                                    onCountryChange = onDiscoverCountryChange,
                                    onSearch = onDiscoverSearch,
                                )
                            } else {
                                LocalSearchBar(
                                    query = state.searchQuery,
                                    count = state.visibleStations.size,
                                    scopeLabel = state.selectedScope.label,
                                    onQueryChange = onSearchChange,
                                )
                            }

                            StationGridSection(
                                modifier = Modifier.weight(1f),
                                stations = state.visibleStations,
                                libraryByStreamKey = state.libraryByStreamKey,
                                favorites = state.favorites,
                                activeStationId = state.playback.station?.id,
                                playbackStatus = state.playback.status,
                                isDiscover = state.selectedScope == StationScope.DISCOVER,
                                discoverLoading = state.discover.loading,
                                discoverError = state.discover.error,
                                minCellWidth = 300.dp,
                                onPlay = { st ->
                                    onPlayStation(st)
                                    activePane = PortraitPane.PLAYER
                                },
                                onToggleFavorite = onToggleFavorite,
                                onDeleteCustom = onDeleteCustom,
                            )
                        }

                        // Slim Bottom Mini Player Bar — tapping switches to full-pane Player
                        PortraitNowPlayingBar(
                            playback = state.playback,
                            isFavorite = state.playback.station?.id?.let { it in state.favorites } == true,
                            onTogglePlayPause = onTogglePlayPause,
                            onSkipNext = onSkipNext,
                            onSkipPrevious = onSkipPrevious,
                            onToggleFavorite = { state.playback.station?.let(onToggleFavorite) },
                            onOpenPlayer = { activePane = PortraitPane.PLAYER },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PortraitPaneSwitcher(
    active: PortraitPane,
    onSelect: (PortraitPane) -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf(
            PortraitPane.PLAYER to "Player",
            PortraitPane.STATIONS to "Stations",
        ).forEach { (pane, label) ->
            val selected = pane == active
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (selected) Color.White else Color.Transparent)
                    .clickable { onSelect(pane) }
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (selected) AetherColors.Bg else Color.White.copy(alpha = 0.72f),
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ChuaLabsByline(compact: Boolean = false) {
    val context = LocalContext.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 5.dp),
    ) {
        Text(
            text = "by",
            color = AetherColors.Muted,
            fontSize = if (compact) 10.sp else 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Surface(
            onClick = {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("https://chualabs.com/"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            },
            shape = RoundedCornerShape(999.dp),
            color = Color(0xFF18201A),
            contentColor = Color(0xFFF5F4EF),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
        ) {
            Text(
                text = "ChuaLabs",
                modifier = Modifier.padding(
                    horizontal = if (compact) 7.dp else 9.dp,
                    vertical = if (compact) 2.dp else 3.dp,
                ),
                fontSize = if (compact) 10.sp else 11.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.3).sp,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun BrandMark() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Box(
            modifier = Modifier
                .size(11.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(listOf(AetherColors.AccentHover, AetherColors.Accent))
                ),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "ChuaWave",
                color = AetherColors.Text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp,
                maxLines = 1,
            )
            ChuaLabsByline(compact = true)
        }
    }
}

@Composable
private fun CarNowPlayingDock(
    modifier: Modifier,
    playback: PlaybackUiState,
    isFavorite: Boolean,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenAdd: () -> Unit,
    onOpenSettings: () -> Unit,
    onLaunchFloatingPlayer: () -> Unit,
) {
    val station = playback.station
    val isLive = playback.status == PlaybackStatus.PLAYING
    val artAmbient = remember(playback.displayArtworkBitmap, isLive) {
        val fallback = if (isLive) Color(0xFF152736) else Color(0xFF131822)
        ArtworkPalette.extractAmbientColor(playback.displayArtworkBitmap, fallback)
    }
    val dockTopGlow by animateColorAsState(
        targetValue = artAmbient,
        animationSpec = tween(650),
        label = "carDockGlow",
    )

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        color = AetherColors.Elevated,
        border = BorderStroke(1.dp, AetherColors.Border),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to dockTopGlow,
                        0.55f to AetherColors.Elevated,
                        1.0f to AetherColors.Elevated,
                    )
                )
                .padding(horizontal = 18.dp, vertical = 16.dp),
        ) {
            val showHeroArt = maxHeight >= 420.dp
            val heroArtSize = minOf(maxWidth - 4.dp, maxHeight - 255.dp)
                .coerceIn(136.dp, 260.dp)

            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Header row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    BrandMark()
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Surface(
                            onClick = onLaunchFloatingPlayer,
                            shape = RoundedCornerShape(10.dp),
                            color = AetherColors.AccentSoft,
                            border = BorderStroke(1.dp, AetherColors.Accent.copy(alpha = 0.35f)),
                            modifier = Modifier.size(38.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Rounded.PictureInPictureAlt,
                                    contentDescription = "Float over Maps",
                                    tint = AetherColors.AccentText,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                        Surface(
                            onClick = onOpenAdd,
                            shape = RoundedCornerShape(10.dp),
                            color = Color.White.copy(alpha = 0.08f),
                            modifier = Modifier.size(38.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Rounded.Add,
                                    contentDescription = "Add station",
                                    tint = AetherColors.Text,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                        Surface(
                            onClick = onOpenSettings,
                            shape = RoundedCornerShape(10.dp),
                            color = Color.White.copy(alpha = 0.08f),
                            modifier = Modifier.size(38.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Rounded.Settings,
                                    contentDescription = "Car settings",
                                    tint = AetherColors.Text,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                    }
                }

                // Artwork + Borderless Typography + Live Broadcast Strip
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (showHeroArt) {
                        EqualizerBadge(
                            status = playback.status,
                            size = heroArtSize,
                            artwork = playback.displayArtworkBitmap,
                            isStationLogo = playback.isStationLogoFallback,
                            cornerRadius = 18.dp,
                            animateScaleOnPlay = true,
                        )
                        TrackMetadataLockup(
                            playback = playback,
                            isFavorite = isFavorite,
                            titleSizeSp = 20f,
                            onToggleFavorite = onToggleFavorite,
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            EqualizerBadge(
                                status = playback.status,
                                size = 86.dp,
                                artwork = playback.displayArtworkBitmap,
                                isStationLogo = playback.isStationLogoFallback,
                                cornerRadius = 14.dp,
                            )
                            Box(modifier = Modifier.weight(1f)) {
                                TrackMetadataLockup(
                                    playback = playback,
                                    isFavorite = isFavorite,
                                    titleSizeSp = 18f,
                                    onToggleFavorite = onToggleFavorite,
                                )
                            }
                        }
                    }

                    LiveBroadcastStrip(playback = playback)
                }

                // Symmetrical Big Three Transport Controls
                TransportControlsRow(
                    playback = playback,
                    playSize = 70.dp,
                    skipSize = 54.dp,
                    onSkipPrevious = onSkipPrevious,
                    onTogglePlayPause = onTogglePlayPause,
                    onSkipNext = onSkipNext,
                )
            }
        }
    }
}

@Composable
private fun PortraitNowPlayingBar(
    playback: PlaybackUiState,
    isFavorite: Boolean,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenPlayer: () -> Unit,
) {
    val station = playback.station

    Surface(
        color = AetherColors.Elevated,
        border = BorderStroke(1.dp, AetherColors.Border),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = station != null) { onOpenPlayer() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                EqualizerBadge(
                    status = playback.status,
                    size = 58.dp,
                    artwork = playback.displayArtworkBitmap,
                    isStationLogo = playback.isStationLogoFallback,
                    cornerRadius = 12.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = station?.name ?: "Pick a Station",
                            color = AetherColors.Text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (playback.status != PlaybackStatus.IDLE) {
                            StatusPill(status = playback.status, reconnectAttempt = playback.reconnectAttempt)
                        }
                    }
                    val sub = playback.errorMessage
                        ?: playback.nowPlaying
                        ?: station?.let { "${it.location} • ${it.genre}" }
                        ?: "Tap any station to tune in"
                    Text(
                        text = sub,
                        color = if (playback.errorMessage != null) AetherColors.Warning
                        else if (playback.nowPlaying != null) AetherColors.AccentText
                        else AetherColors.Muted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                    )
                }

                IconButton(onClick = onSkipPrevious, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = AetherColors.Text)
                }
                Surface(
                    onClick = onTogglePlayPause,
                    shape = CircleShape,
                    color = Color.White,
                    modifier = Modifier.size(42.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (playback.status == PlaybackStatus.BUFFERING ||
                            playback.status == PlaybackStatus.RECONNECTING
                        ) {
                            CircularProgressIndicator(
                                color = AetherColors.Bg,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(18.dp),
                            )
                        } else {
                            Icon(
                                imageVector = if (playback.isActive) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = "Play or pause",
                                tint = AetherColors.Bg,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                }
                IconButton(onClick = onSkipNext, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = AetherColors.Text)
                }
                IconButton(
                    onClick = onToggleFavorite,
                    enabled = station != null,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                        contentDescription = "Favorite",
                        tint = if (isFavorite) AetherColors.Accent else AetherColors.Muted,
                    )
                }
            }
        }
    }
}

@Composable
private fun CategoryTabsBar(
    selected: StationScope,
    onSelect: (StationScope) -> Unit,
    carMode: Boolean,
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 2.dp),
    ) {
        items(StationScope.entries) { scope ->
            val isSelected = scope == selected
            Surface(
                onClick = { onSelect(scope) },
                shape = RoundedCornerShape(999.dp),
                color = if (isSelected) Color.White else AetherColors.Card,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isSelected) Color.White else AetherColors.Border,
                ),
                modifier = Modifier.height(if (carMode) 42.dp else 36.dp),
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = if (carMode) 16.dp else 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = scope.label,
                        color = if (isSelected) AetherColors.Bg else AetherColors.Text.copy(alpha = 0.85f),
                        fontSize = if (carMode) 14.sp else 13.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalSearchBar(
    query: String,
    count: Int,
    scopeLabel: String,
    onQueryChange: (String) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = {
                Text(
                    "Filter $scopeLabel ($count stations)...",
                    color = AetherColors.Muted,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingIcon = {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = AetherColors.Muted)
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = AetherColors.Muted)
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = AetherColors.Card,
                unfocusedContainerColor = AetherColors.Card,
                focusedBorderColor = AetherColors.Accent,
                unfocusedBorderColor = AetherColors.Border,
                focusedTextColor = AetherColors.Text,
                unfocusedTextColor = AetherColors.Text,
                cursorColor = AetherColors.Accent,
            ),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DiscoverControlsBar(
    discover: DiscoverState,
    onQueryChange: (String) -> Unit,
    onCountryChange: (String) -> Unit,
    onSearch: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = discover.query,
                onValueChange = onQueryChange,
                placeholder = {
                    Text(
                        "Search global stations...",
                        color = AetherColors.Muted,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = AetherColors.Muted)
                },
                trailingIcon = {
                    if (discover.query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = AetherColors.Muted)
                        }
                    }
                },
                singleLine = true,
                maxLines = 1,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    focusManager.clearFocus()
                    onSearch()
                }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = AetherColors.Card,
                    unfocusedContainerColor = AetherColors.Card,
                    focusedBorderColor = AetherColors.Accent,
                    unfocusedBorderColor = AetherColors.Border,
                    focusedTextColor = AetherColors.Text,
                    unfocusedTextColor = AetherColors.Text,
                    cursorColor = AetherColors.Accent,
                ),
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = {
                    focusManager.clearFocus()
                    onSearch()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = AetherColors.Bg,
                ),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
                modifier = Modifier.height(56.dp),
            ) {
                Text(
                    text = "Search",
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(DISCOVER_COUNTRIES) { (code, label) ->
                val active = discover.countryCode == code
                Surface(
                    onClick = { onCountryChange(code) },
                    shape = RoundedCornerShape(999.dp),
                    color = if (active) Color.White else AetherColors.Card,
                    border = BorderStroke(
                        1.dp,
                        if (active) Color.White else AetherColors.Border,
                    ),
                ) {
                    Text(
                        text = label,
                        color = if (active) AetherColors.Bg else AetherColors.Muted,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun StationGridSection(
    modifier: Modifier,
    stations: List<Station>,
    libraryByStreamKey: Map<String, Station>,
    favorites: Set<String>,
    activeStationId: String?,
    playbackStatus: PlaybackStatus,
    isDiscover: Boolean,
    discoverLoading: Boolean,
    discoverError: String?,
    minCellWidth: Dp,
    onPlay: (Station) -> Unit,
    onToggleFavorite: (Station) -> Unit,
    onDeleteCustom: (String) -> Unit,
) {
    Box(modifier = modifier.fillMaxWidth()) {
        when {
            isDiscover && discoverLoading -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(color = AetherColors.Accent)
                    Text("Searching Radio Browser...", color = AetherColors.Muted, fontSize = 14.sp)
                }
            }

            isDiscover && discoverError != null && stations.isEmpty() -> {
                Text(
                    text = discoverError,
                    color = AetherColors.Warning,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                )
            }

            stations.isEmpty() -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        Icons.Rounded.Radio,
                        contentDescription = null,
                        tint = AetherColors.Muted,
                        modifier = Modifier.size(36.dp),
                    )
                    Text(
                        text = "No stations match this filter",
                        color = AetherColors.Muted,
                        fontSize = 15.sp,
                    )
                }
            }

            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = minCellWidth),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 14.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(stations, key = { it.id }) { station ->
                        val matchedLibrary = if (isDiscover) {
                            libraryByStreamKey[StationRepository.normalizeStreamUrl(station.url)]
                        } else {
                            null
                        }
                        val effectiveStation = matchedLibrary ?: station
                        val isActive = effectiveStation.id == activeStationId || station.id == activeStationId
                        val isFav = effectiveStation.id in favorites
                        val libraryBadge = matchedLibrary?.let { lib ->
                            if (lib.name.equals(station.name, ignoreCase = true)) {
                                "In Library"
                            } else {
                                "In Library · ${lib.name}"
                            }
                        }
                        StationCard(
                            station = station,
                            isActive = isActive,
                            isPlaying = isActive && playbackStatus == PlaybackStatus.PLAYING,
                            isFavorite = isFav,
                            showSource = true,
                            libraryMatchLabel = libraryBadge,
                            onClick = { onPlay(effectiveStation) },
                            onToggleFavorite = { onToggleFavorite(effectiveStation) },
                            onDeleteCustom = if (station.custom) ({ onDeleteCustom(station.id) }) else null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StationCard(
    station: Station,
    isActive: Boolean,
    isPlaying: Boolean,
    isFavorite: Boolean,
    showSource: Boolean = false,
    libraryMatchLabel: String? = null,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDeleteCustom: (() -> Unit)?,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isActive) AetherColors.ActiveCard else AetherColors.Card,
        border = BorderStroke(
            width = if (isActive) 1.5.dp else 1.dp,
            color = if (isActive) AetherColors.Accent else AetherColors.Border,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Band 1: Station Name + Live dot + Favorite Star
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (isPlaying) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(AetherColors.Accent),
                    )
                }
                Text(
                    text = station.name,
                    color = AetherColors.Text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (onDeleteCustom != null) {
                    IconButton(
                        onClick = onDeleteCustom,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = "Remove custom station",
                            tint = AetherColors.Muted,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                IconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                        contentDescription = "Favorite",
                        tint = if (isFavorite) AetherColors.Accent else AetherColors.Muted,
                        modifier = Modifier.size(21.dp),
                    )
                }
            }

            // Band 2: Location + Genre
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    Icons.Rounded.LocationOn,
                    contentDescription = null,
                    tint = AetherColors.Muted,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "${station.location} • ${station.genre}",
                    color = AetherColors.Muted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Band 3: Language left, Quality badge right
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color.White.copy(alpha = 0.07f),
                ) {
                    Text(
                        text = station.language,
                        color = AetherColors.Muted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))
                QualityPill(formatStr = station.format)
            }

            if (showSource) {
                val src = remember(station.url, station.homepage) {
                    StationSource.parse(station.url, station.homepage)
                }
                HorizontalDivider(color = AetherColors.Border)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (libraryMatchLabel != null) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color.White.copy(alpha = 0.10f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                        ) {
                            Text(
                                text = libraryMatchLabel,
                                color = AetherColors.Text,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    if (src.label.isNotEmpty()) {
                        SourceBadge(kind = src.kind, label = src.label)
                    }
                    Text(
                        text = src.host,
                        color = AetherColors.Muted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun SourceBadge(kind: SourceKind, label: String) {
    val (bg, fg) = when (kind) {
        SourceKind.DIRECT -> AetherColors.QualityHighBg to AetherColors.QualityHighText
        SourceKind.BROADCAST -> AetherColors.QualityStdBg to AetherColors.QualityStdText
        SourceKind.IHEART -> AetherColors.CoralBg to AetherColors.CoralText
        SourceKind.RELAY -> AetherColors.WarningBg to AetherColors.Warning
        SourceKind.WEB -> Color.White.copy(alpha = 0.08f) to AetherColors.Muted
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun QualityPill(formatStr: String) {
    val meta = remember(formatStr) { StationQuality.parse(formatStr) }
    val (bg, fg) = when (meta.tier) {
        QualityTier.HD -> AetherColors.QualityHdBg to AetherColors.QualityHdText
        QualityTier.HIGH -> AetherColors.QualityHighBg to AetherColors.QualityHighText
        QualityTier.STD -> AetherColors.QualityStdBg to AetherColors.QualityStdText
        QualityTier.LOW -> AetherColors.QualityLowBg to AetherColors.QualityLowText
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg,
    ) {
        Text(
            text = "${meta.label} · ${meta.raw}",
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun StatusPill(status: PlaybackStatus, reconnectAttempt: Int) {
    val (label, bg, fg) = when (status) {
        PlaybackStatus.PLAYING -> Triple("LIVE", AetherColors.AccentSoft, AetherColors.AccentText)
        PlaybackStatus.BUFFERING -> Triple("BUFFERING", Color.White.copy(alpha = 0.10f), AetherColors.Text)
        PlaybackStatus.RECONNECTING -> Triple("RECONNECTING ($reconnectAttempt)", AetherColors.WarningBg, AetherColors.Warning)
        PlaybackStatus.PAUSED -> Triple("PAUSED", Color.White.copy(alpha = 0.08f), AetherColors.Muted)
        PlaybackStatus.ERROR -> Triple("SIGNAL LOST", AetherColors.WarningBg, AetherColors.Danger)
        PlaybackStatus.IDLE -> Triple("READY", Color.White.copy(alpha = 0.08f), AetherColors.Muted)
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg,
        border = BorderStroke(1.dp, fg.copy(alpha = 0.35f)),
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun PortraitNowPlayingScreen(
    playback: PlaybackUiState,
    isFavorite: Boolean,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenStations: () -> Unit,
) {
    val station = playback.station

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 14.dp),
    ) {
        val artSize = minOf(maxWidth, maxHeight * 0.48f).coerceIn(156.dp, 360.dp)

        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(modifier = Modifier.height(2.dp))

            // Hero Artwork + Borderless Metadata Lockup + Hairline Live Broadcast Strip
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                EqualizerBadge(
                    status = playback.status,
                    size = artSize,
                    artwork = playback.displayArtworkBitmap,
                    isStationLogo = playback.isStationLogoFallback,
                    cornerRadius = 20.dp,
                    animateScaleOnPlay = true,
                )

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    TrackMetadataLockup(
                        playback = playback,
                        isFavorite = isFavorite,
                        titleSizeSp = 23f,
                        onToggleFavorite = onToggleFavorite,
                    )

                    LiveBroadcastStrip(playback = playback)
                }
            }

            // Symmetrical Big Three Transport Controls (or Browse CTA when idle)
            if (station != null) {
                Box(modifier = Modifier.padding(bottom = 14.dp)) {
                    TransportControlsRow(
                        playback = playback,
                        playSize = 76.dp,
                        skipSize = 60.dp,
                        onSkipPrevious = onSkipPrevious,
                        onTogglePlayPause = onTogglePlayPause,
                        onSkipNext = onSkipNext,
                    )
                }
            } else {
                Button(
                    onClick = onOpenStations,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = AetherColors.Bg,
                    ),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp)
                        .height(54.dp),
                ) {
                    Text("Browse Stations", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun TrackMetadataLockup(
    playback: PlaybackUiState,
    isFavorite: Boolean,
    titleSizeSp: Float,
    onToggleFavorite: () -> Unit,
) {
    val station = playback.station
    val headline = remember(playback.nowPlaying, station) {
        NowPlayingFormatter.format(playback.nowPlaying, station)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = headline.primary,
                color = Color.White,
                fontSize = titleSizeSp.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                maxLines = 1,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
            )
            if (headline.secondary.isNotEmpty()) {
                Text(
                    text = headline.secondary,
                    color = Color.White.copy(alpha = 0.68f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (playback.errorMessage != null) {
                Text(
                    text = playback.errorMessage,
                    color = AetherColors.Warning,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (station != null) {
            IconButton(
                onClick = onToggleFavorite,
                modifier = Modifier.size(44.dp),
            ) {
                Icon(
                    imageVector = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                    contentDescription = "Favorite",
                    tint = if (isFavorite) AetherColors.Accent else Color.White.copy(alpha = 0.55f),
                    modifier = Modifier.size(26.dp),
                )
            }
        }
    }
}

@Composable
private fun LiveBroadcastStrip(playback: PlaybackUiState) {
    val station = playback.station
    val isLive = playback.status == PlaybackStatus.PLAYING
    val isBusy = playback.status == PlaybackStatus.BUFFERING ||
        playback.status == PlaybackStatus.RECONNECTING

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Hairline broadcast indicator track in the natural scrubber slot
        if (isBusy) {
            LinearProgressIndicator(
                color = AetherColors.Accent,
                trackColor = Color.White.copy(alpha = 0.12f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .clip(RoundedCornerShape(99.dp)),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(
                        if (isLive) {
                            Brush.horizontalGradient(
                                listOf(
                                    AetherColors.Accent,
                                    AetherColors.Accent.copy(alpha = 0.45f),
                                    Color.White.copy(alpha = 0.14f),
                                )
                            )
                        } else {
                            Brush.horizontalGradient(
                                listOf(
                                    Color.White.copy(alpha = 0.16f),
                                    Color.White.copy(alpha = 0.10f),
                                )
                            )
                        }
                    ),
            )
        }

        // Micro-telemetry row directly underneath the hairline
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val (statusLabel, dotColor) = when (playback.status) {
                PlaybackStatus.PLAYING -> "LIVE" to AetherColors.Accent
                PlaybackStatus.BUFFERING -> "BUFFERING" to AetherColors.AccentHover
                PlaybackStatus.RECONNECTING -> "RECONNECTING (${playback.reconnectAttempt})" to AetherColors.Warning
                PlaybackStatus.PAUSED -> "PAUSED" to AetherColors.Muted
                PlaybackStatus.ERROR -> "SIGNAL LOST" to AetherColors.Danger
                PlaybackStatus.IDLE -> "READY" to AetherColors.Muted
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f, fill = false),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
                Text(
                    text = statusLabel,
                    color = if (isLive) AetherColors.AccentText else dotColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.6.sp,
                    maxLines = 1,
                )
                if (station != null) {
                    val fmt = remember(station.format) { StationQuality.parse(station.format) }
                    Text(
                        text = "· ${fmt.raw}",
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (playback.isActive && (playback.streamKbs != null || playback.levelerDb != null)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    playback.streamKbs?.let { kbs ->
                        Text(
                            text = String.format(java.util.Locale.US, "%.1f KB/s", kbs),
                            color = Color.White.copy(alpha = 0.62f),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                    playback.levelerDb?.let { db ->
                        val rounded = (db * 10f).roundToInt() / 10f
                        val isFlat = abs(rounded) < 0.15f
                        val isBoost = rounded > 0f && !isFlat
                        val lvlText = if (isFlat) {
                            "LVL 0.0 dB"
                        } else {
                            val sign = if (rounded > 0f) "+" else ""
                            String.format(java.util.Locale.US, "LVL %s%.1f dB", sign, rounded)
                        }
                        val lvlColor = when {
                            isFlat -> Color.White.copy(alpha = 0.50f)
                            isBoost -> AetherColors.AccentText
                            else -> AetherColors.Warning
                        }
                        if (playback.streamKbs != null) {
                            Text(
                                text = "·",
                                color = Color.White.copy(alpha = 0.30f),
                                fontSize = 11.sp,
                            )
                        }
                        Text(
                            text = lvlText,
                            color = lvlColor,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TransportControlsRow(
    playback: PlaybackUiState,
    playSize: Dp,
    skipSize: Dp,
    onSkipPrevious: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        IconButton(
            onClick = onSkipPrevious,
            modifier = Modifier.size(skipSize),
        ) {
            Icon(
                Icons.Rounded.SkipPrevious,
                contentDescription = "Previous station",
                tint = Color.White.copy(alpha = 0.90f),
                modifier = Modifier.size(36.dp),
            )
        }

        Surface(
            onClick = onTogglePlayPause,
            shape = CircleShape,
            color = Color.White,
            shadowElevation = 8.dp,
            modifier = Modifier.size(playSize),
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (playback.status == PlaybackStatus.BUFFERING ||
                    playback.status == PlaybackStatus.RECONNECTING
                ) {
                    CircularProgressIndicator(
                        color = AetherColors.Bg,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(30.dp),
                    )
                } else {
                    Icon(
                        imageVector = if (playback.isActive) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playback.isActive) "Pause" else "Play",
                        tint = AetherColors.Bg,
                        modifier = Modifier.size(38.dp),
                    )
                }
            }
        }

        IconButton(
            onClick = onSkipNext,
            modifier = Modifier.size(skipSize),
        ) {
            Icon(
                Icons.Rounded.SkipNext,
                contentDescription = "Next station",
                tint = Color.White.copy(alpha = 0.90f),
                modifier = Modifier.size(36.dp),
            )
        }
    }
}

@Composable
private fun LiveSpeedPill(streamKbs: Float) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = Color.White.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(AetherColors.Success),
            )
            Text(
                text = String.format(java.util.Locale.US, "%.1f KB/s", streamKbs),
                color = AetherColors.Text,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun LevelerPill(levelerDb: Float) {
    val rounded = (levelerDb * 10f).roundToInt() / 10f
    val isFlat = abs(rounded) < 0.15f
    val isBoost = rounded > 0f && !isFlat
    val label = if (isFlat) {
        "LVL 0.0 dB"
    } else {
        val sign = if (rounded > 0f) "+" else ""
        String.format(java.util.Locale.US, "LVL %s%.1f dB", sign, rounded)
    }
    val (bg, border, fg) = when {
        isFlat -> Triple(
            Color.White.copy(alpha = 0.07f),
            Color.White.copy(alpha = 0.14f),
            AetherColors.Muted,
        )
        isBoost -> Triple(
            AetherColors.QualityStdBg,
            AetherColors.QualityStdText.copy(alpha = 0.35f),
            AetherColors.QualityStdText,
        )
        else -> Triple(
            AetherColors.WarningBg,
            AetherColors.Warning.copy(alpha = 0.35f),
            AetherColors.Warning,
        )
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg,
        border = BorderStroke(1.dp, border),
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun EqualizerBadge(
    status: PlaybackStatus,
    size: Dp,
    artwork: Bitmap? = null,
    isStationLogo: Boolean = false,
    cornerRadius: Dp = 14.dp,
    animateScaleOnPlay: Boolean = false,
) {
    val playing = status == PlaybackStatus.PLAYING
    val artScale by animateFloatAsState(
        targetValue = if (!animateScaleOnPlay || playing) 1.0f else 0.94f,
        animationSpec = spring(stiffness = Spring.StiffnessLow, dampingRatio = 0.8f),
        label = "artScale",
    )

    if (artwork != null) {
        val frameStyle = remember(artwork, isStationLogo) {
            ArtworkFraming.classify(artwork, isStationLogo)
        }

        when (frameStyle) {
            ArtworkFrameStyle.FULL_BLEED_SQUARE -> {
                // Track album art or full-bleed square station logo: clean sharp square, zero outer box
                Surface(
                    shape = RectangleShape,
                    color = AetherColors.Card,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                    shadowElevation = if (size >= 120.dp) 16.dp else 2.dp,
                    modifier = Modifier
                        .size(size)
                        .graphicsLayer {
                            scaleX = artScale
                            scaleY = artScale
                        },
                ) {
                    Image(
                        bitmap = artwork.asImageBitmap(),
                        contentDescription = if (isStationLogo) "Station logo" else "Album artwork",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            ArtworkFrameStyle.SQUIRCLE_CLIP -> {
                // Rounded app icon baked onto white corners: clip cleanly to slice off white corner triangles
                Surface(
                    shape = RoundedCornerShape(size * 0.22f),
                    color = Color.Transparent,
                    shadowElevation = if (size >= 120.dp) 14.dp else 2.dp,
                    modifier = Modifier
                        .size(size)
                        .graphicsLayer {
                            scaleX = artScale
                            scaleY = artScale
                        },
                ) {
                    Image(
                        bitmap = artwork.asImageBitmap(),
                        contentDescription = "Station logo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = 1.04f
                                scaleY = 1.04f
                            },
                    )
                }
            }

            ArtworkFrameStyle.TRANSPARENT_FLOAT -> {
                // Transparent floating logo: display logo cleanly over ambient canvas without a box
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(size)
                        .graphicsLayer {
                            scaleX = artScale
                            scaleY = artScale
                        },
                ) {
                    Image(
                        bitmap = artwork.asImageBitmap(),
                        contentDescription = "Station logo",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            ArtworkFrameStyle.FITTED_BANNER -> {
                // Non-square opaque banner logo: neatly fitted inside a subtle tile so nothing clips
                Surface(
                    shape = RoundedCornerShape(cornerRadius),
                    color = Color.White.copy(alpha = 0.05f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                    shadowElevation = if (size >= 120.dp) 10.dp else 2.dp,
                    modifier = Modifier
                        .size(size)
                        .graphicsLayer {
                            scaleX = artScale
                            scaleY = artScale
                        },
                ) {
                    Image(
                        bitmap = artwork.asImageBitmap(),
                        contentDescription = "Station logo",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(size * 0.08f),
                    )
                }
            }
        }
        return
    }

    val transition = rememberInfiniteTransition(label = "eq")
    val bar1 by transition.animateFloat(
        initialValue = 0.3f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(tween(420, easing = LinearEasing), RepeatMode.Reverse),
        label = "b1",
    )
    val bar2 by transition.animateFloat(
        initialValue = 0.85f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(tween(540, easing = LinearEasing), RepeatMode.Reverse),
        label = "b2",
    )
    val bar3 by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(380, easing = LinearEasing), RepeatMode.Reverse),
        label = "b3",
    )
    val bar4 by transition.animateFloat(
        initialValue = 0.7f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(tween(490, easing = LinearEasing), RepeatMode.Reverse),
        label = "b4",
    )

    val heights = if (playing) listOf(bar1, bar2, bar3, bar4) else listOf(0.32f, 0.58f, 0.42f, 0.28f)

    Surface(
        shape = RoundedCornerShape(cornerRadius),
        color = Color.White.copy(alpha = 0.05f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.09f)),
        modifier = Modifier
            .size(size)
            .graphicsLayer {
                scaleX = artScale
                scaleY = artScale
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = size * 0.24f, vertical = size * 0.24f),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(if (size >= 120.dp) 10.dp else 3.dp),
        ) {
            heights.forEach { frac ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(frac)
                        .clip(RoundedCornerShape(99.dp))
                        .background(
                            if (playing) {
                                Brush.verticalGradient(listOf(AetherColors.AccentHover, AetherColors.Accent))
                            } else {
                                Brush.verticalGradient(
                                    listOf(
                                        Color.White.copy(alpha = 0.38f),
                                        Color.White.copy(alpha = 0.20f),
                                    )
                                )
                            }
                        ),
                )
            }
        }
    }
}

@Composable
private fun UpdateAvailableBanner(
    version: String,
    downloading: Boolean,
    onUpdate: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = AetherColors.AccentSoft,
        border = BorderStroke(1.dp, AetherColors.Accent.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Rounded.SystemUpdate,
                contentDescription = null,
                tint = AetherColors.AccentText,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "ChuaWave v$version available",
                color = AetherColors.Text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = onUpdate,
                enabled = !downloading,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = AetherColors.Bg,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.height(34.dp),
            ) {
                Text(
                    text = if (downloading) "Updating..." else "Update",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = "Dismiss update banner",
                    tint = AetherColors.Muted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun CarSettingsDialog(
    autoResume: Boolean,
    autoVolumeLeveler: Boolean,
    keepScreenOn: Boolean,
    autoOverlayOnLeave: Boolean,
    hasOverlayPermission: Boolean,
    totalStations: Int,
    top40Count: Int,
    updateState: UpdateUiState,
    onToggleAutoResume: (Boolean) -> Unit,
    onToggleAutoVolumeLeveler: (Boolean) -> Unit,
    onToggleKeepScreenOn: (Boolean) -> Unit,
    onToggleAutoOverlay: (Boolean) -> Unit,
    onLaunchFloatingPlayer: () -> Unit,
    onCheckUpdates: () -> Unit,
    onInstallUpdate: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AetherColors.Elevated,
        titleContentColor = AetherColors.Text,
        textContentColor = AetherColors.Text,
        icon = {
            Icon(Icons.Rounded.DirectionsCar, contentDescription = null, tint = AetherColors.Accent)
        },
        title = { Text("Car & Playback Settings", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Auto-resume on launch", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text(
                            "Resume your last radio station automatically when ChuaWave opens.",
                            color = AetherColors.Muted,
                            fontSize = 12.sp,
                        )
                    }
                    Switch(
                        checked = autoResume,
                        onCheckedChange = onToggleAutoResume,
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = AetherColors.Accent),
                    )
                }

                HorizontalDivider(color = AetherColors.Border)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Auto volume leveler", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text(
                            "Automatically boosts quiet stations (+12 dB) and balances volume across channels.",
                            color = AetherColors.Muted,
                            fontSize = 12.sp,
                        )
                    }
                    Switch(
                        checked = autoVolumeLeveler,
                        onCheckedChange = onToggleAutoVolumeLeveler,
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = AetherColors.Accent),
                    )
                }

                HorizontalDivider(color = AetherColors.Border)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Keep screen awake while playing", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text(
                            "Prevents the head unit screen from dimming while ChuaWave is visible.",
                            color = AetherColors.Muted,
                            fontSize = 12.sp,
                        )
                    }
                    Switch(
                        checked = keepScreenOn,
                        onCheckedChange = onToggleKeepScreenOn,
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = AetherColors.Accent),
                    )
                }

                HorizontalDivider(color = AetherColors.Border)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Auto-float over Maps / Waze", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text(
                            if (hasOverlayPermission) {
                                "Automatically show the floating mini-player when switching away while playing."
                            } else {
                                "Show a floating mini-player over Google Maps or Waze. Requires \"Display over other apps\" permission."
                            },
                            color = if (hasOverlayPermission) AetherColors.Muted else AetherColors.AccentText,
                            fontSize = 12.sp,
                        )
                    }
                    Switch(
                        checked = autoOverlayOnLeave,
                        onCheckedChange = onToggleAutoOverlay,
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = AetherColors.Accent),
                    )
                }

                Button(
                    onClick = onLaunchFloatingPlayer,
                    colors = ButtonDefaults.buttonColors(containerColor = AetherColors.AccentSoft),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        Icons.Rounded.PictureInPictureAlt,
                        contentDescription = null,
                        tint = AetherColors.AccentText,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Launch Floating Mini-Player Now", color = AetherColors.AccentText, fontWeight = FontWeight.SemiBold)
                }

                HorizontalDivider(color = AetherColors.Border)

                // App Updates section (GitHub Releases + SHA-256 verification)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "App Updates",
                            color = AetherColors.AccentText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "v${BuildConfig.VERSION_NAME}",
                            color = AetherColors.Muted,
                            fontSize = 12.sp,
                        )
                    }

                    val info = updateState.info
                    if (updateState.downloading) {
                        val frac = updateState.progressFraction
                        if (frac != null) {
                            LinearProgressIndicator(
                                progress = { frac },
                                color = AetherColors.Accent,
                                trackColor = Color.White.copy(alpha = 0.14f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(99.dp)),
                            )
                        } else {
                            LinearProgressIndicator(
                                color = AetherColors.Accent,
                                trackColor = Color.White.copy(alpha = 0.14f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(99.dp)),
                            )
                        }
                        val progressLabel = if (updateState.totalBytes > 0L) {
                            val pct = ((updateState.downloadedBytes * 100L) / updateState.totalBytes).coerceIn(0, 100)
                            "${updateState.stage} $pct%"
                        } else {
                            updateState.stage
                        }
                        Text(progressLabel, color = AetherColors.Muted, fontSize = 12.sp)
                    } else if (updateState.error != null) {
                        Text(updateState.error, color = AetherColors.Danger, fontSize = 12.sp)
                    } else if (updateState.statusMessage != null) {
                        Text(
                            updateState.statusMessage,
                            color = if (info?.hasUpdate == true) AetherColors.Text else AetherColors.Success,
                            fontSize = 12.sp,
                        )
                    }

                    if (info?.hasUpdate == true && !info.downloadUrl.isNullOrBlank()) {
                        val ready = updateState.readyApk?.exists() == true &&
                            updateState.readyApk.name == info.assetName
                        Button(
                            onClick = onInstallUpdate,
                            enabled = !updateState.downloading,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = AetherColors.Bg,
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(
                                Icons.Rounded.SystemUpdate,
                                contentDescription = null,
                                tint = AetherColors.Bg,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = when {
                                    updateState.downloading -> "Downloading v${info.latestVersion}..."
                                    ready -> "Install ChuaWave v${info.latestVersion}"
                                    else -> "Download & Update to v${info.latestVersion}"
                                },
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    } else {
                        OutlinedButton(
                            onClick = onCheckUpdates,
                            enabled = !updateState.checking && !updateState.downloading,
                            border = BorderStroke(1.dp, AetherColors.BorderStrong),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = if (updateState.checking) "Checking GitHub Releases..." else "Check for Updates",
                                color = AetherColors.Text,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }

                HorizontalDivider(color = AetherColors.Border)

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Always Active Car Integrations",
                        color = AetherColors.AccentText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "• Steering wheel Next / Previous & Play / Pause\n" +
                            "• Auto-ducking for Waze, Google Maps & phone calls\n" +
                            "• Auto-reconnect after tunnel / basement signal drops\n" +
                            "• Android Auto MediaLibraryService browse tree",
                        color = AetherColors.Muted,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "ChuaWave v${BuildConfig.VERSION_NAME} • $totalStations stations ($top40Count Top 40)",
                        color = AetherColors.Muted,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    ChuaLabsByline(compact = true)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = AetherColors.Bg,
                ),
            ) {
                Text("Done", fontWeight = FontWeight.Bold)
            }
        },
    )
}

@Composable
private fun AddStationDialog(
    onDismiss: () -> Unit,
    onAdd: (
        name: String,
        url: String,
        location: String,
        country: String,
        language: String,
        genre: String,
        format: String,
    ) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var location by remember { mutableStateOf("Singapore, SG") }
    var country by remember { mutableStateOf("SG") }
    var language by remember { mutableStateOf("English") }
    var genre by remember { mutableStateOf("Top 40 / Hits") }
    var format by remember { mutableStateOf("AAC 128k") }

    val valid = name.isNotBlank() &&
        (url.trim().startsWith("http://") || url.trim().startsWith("https://"))

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AetherColors.Elevated,
        titleContentColor = AetherColors.Text,
        textContentColor = AetherColors.Text,
        title = { Text("Add Custom Station", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DialogField("Station Name *", name) { name = it }
                DialogField("Stream URL (http/https) *", url) { url = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        DialogField("Location", location) { location = it }
                    }
                    Box(Modifier.width(86.dp)) {
                        DialogField("Code", country) { country = it.take(2).uppercase() }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        DialogField("Language", language) { language = it }
                    }
                    Box(Modifier.weight(1f)) {
                        DialogField("Format", format) { format = it }
                    }
                }
                DialogField("Genre", genre) { genre = it }
            }
        },
        confirmButton = {
            Button(
                onClick = { onAdd(name, url, location, country, language, genre, format) },
                enabled = valid,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = AetherColors.Bg,
                ),
            ) {
                Text("Add & Play", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = AetherColors.Muted)
            }
        },
    )
}

@Composable
private fun DialogField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, fontSize = 12.sp) },
        singleLine = true,
        shape = RoundedCornerShape(10.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = AetherColors.Accent,
            unfocusedBorderColor = AetherColors.Border,
            focusedLabelColor = AetherColors.AccentText,
            unfocusedLabelColor = AetherColors.Muted,
            focusedTextColor = AetherColors.Text,
            unfocusedTextColor = AetherColors.Text,
            cursorColor = AetherColors.Accent,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}
