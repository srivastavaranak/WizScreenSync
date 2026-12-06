package com.wizscreensync.app.ui

import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.wizscreensync.app.MainViewModel

/**
 * Root Composable – hosts the NavScaffold and observes toast messages.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WizSyncApp(
    viewModel: MainViewModel,
    onStartSyncRequested: () -> Unit,
    onStopSyncRequested: () -> Unit
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsState()

    // Show one-shot Toast messages
    LaunchedEffect(uiState.toastMessage) {
        uiState.toastMessage?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            viewModel.clearToast()
        }
    }

    MainScreen(
        viewModel = viewModel,
        onStartSyncRequested = onStartSyncRequested,
        onStopSyncRequested = onStopSyncRequested
    )
}
