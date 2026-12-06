package com.wizscreensync.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.wizscreensync.app.service.ScreenSyncService
import com.wizscreensync.app.ui.WizSyncApp
import com.wizscreensync.app.ui.theme.WizScreenSyncTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        viewModel.loadPreferences(this)
        bindToServiceIfRunning()

        setContent {
            val isSyncing by viewModel.isSyncing.collectAsState()
            val currentColor by viewModel.currentColor.collectAsState()
            // Avoid full-tree theme recomposition during 30fps sync; update theme smoothly on manual picks
            val themeSeed = androidx.compose.runtime.remember(isSyncing) {
                androidx.compose.ui.graphics.Color(currentColor.toAndroidColor())
            }.let {
                if (!isSyncing) androidx.compose.ui.graphics.Color(currentColor.toAndroidColor()) else it
            }
            WizScreenSyncTheme(seedColor = themeSeed) {
                val context = this

                val projectionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    if (result.resultCode == Activity.RESULT_OK) {
                        val data = result.data ?: return@rememberLauncherForActivityResult
                        viewModel.startSync(context, result.resultCode, data)
                    } else {
                        Toast.makeText(
                            context,
                            "Screen capture permission denied",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }

                val notifPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { /* result ignored; sync proceeds regardless */ }

                WizSyncApp(
                    viewModel = viewModel,
                    onStartSyncRequested = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            if (ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                        projectionLauncher.launch(viewModel.requestScreenCapture(context))
                    },
                    onStopSyncRequested = {
                        viewModel.stopSync(context)
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshBatteryOptimizationStatus(this)
        bindToServiceIfRunning()
    }

    private fun bindToServiceIfRunning() {
        try {
            bindService(
                Intent(this, ScreenSyncService::class.java),
                viewModel.serviceConnection,
                0
            )
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        try {
            unbindService(viewModel.serviceConnection)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }
}
