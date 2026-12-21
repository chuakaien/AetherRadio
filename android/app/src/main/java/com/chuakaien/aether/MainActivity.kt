package com.chuakaien.aether

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chuakaien.aether.player.RadioPlaybackService
import com.chuakaien.aether.ui.AetherApp
import com.chuakaien.aether.ui.RadioViewModel
import com.chuakaien.aether.ui.theme.AetherTheme

class MainActivity : ComponentActivity() {

    private val viewModel: RadioViewModel by viewModels()

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional — playback works with or without notification permission */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        requestNotificationPermissionIfNeeded()

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val keepAwake = uiState.settings.keepScreenOn && uiState.playback.isActive

            LaunchedEffect(keepAwake) {
                if (keepAwake) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            AetherTheme {
                AetherApp(
                    viewModel = viewModel,
                    onLaunchFloatingPlayer = { launchFloatingPlayer() },
                    onRequestOverlayPermission = { openOverlayPermissionSettings() },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        RadioPlaybackService.onAppForegroundChanged(inForeground = true)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            RadioPlaybackService.onAppForegroundChanged(inForeground = false)
        }
    }

    private fun launchFloatingPlayer() {
        if (!Settings.canDrawOverlays(this)) {
            openOverlayPermissionSettings()
            return
        }
        RadioPlaybackService.showOverlay(this)
        moveTaskToBack(true)
    }

    private fun openOverlayPermissionSettings() {
        Toast.makeText(
            this,
            "Enable \"Display over other apps\" for AetherRadio to float over Maps",
            Toast.LENGTH_LONG,
        ).show()
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName"),
        )
        runCatching { startActivity(intent) }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
