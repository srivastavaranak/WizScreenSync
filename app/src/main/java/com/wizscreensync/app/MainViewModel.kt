package com.wizscreensync.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.media.projection.MediaProjectionManager
import android.os.IBinder
import android.os.PowerManager
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wizscreensync.app.color.SyncColor
import com.wizscreensync.app.color.SyncMode
import com.wizscreensync.app.network.WizBulb
import com.wizscreensync.app.network.WizUdpClient
import com.wizscreensync.app.service.ScreenSyncService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "wiz_prefs")

class MainViewModel : ViewModel() {

    private object Keys {
        val PREFS_VERSION = intPreferencesKey("prefs_version")
        val BULB_IP = stringPreferencesKey("bulb_ip")
        val SYNC_MODE = stringPreferencesKey("sync_mode")
        val SAT_BOOST = floatPreferencesKey("sat_boost")
        val LERP_ALPHA = floatPreferencesKey("lerp_alpha")
        val BRIGHT_CAP = intPreferencesKey("bright_cap")
        val MIN_BRIGHT = intPreferencesKey("min_bright")
    }

    private companion object {
        const val CURRENT_PREFS_VERSION = 2
    }

    private val _uiState = MutableStateFlow(WizUiState())
    val uiState: StateFlow<WizUiState> = _uiState.asStateFlow()

    private val _discoveredBulbs = MutableStateFlow<List<WizBulb>>(emptyList())
    val discoveredBulbs: StateFlow<List<WizBulb>> = _discoveredBulbs.asStateFlow()

    private val _currentColor = MutableStateFlow(SyncColor.White)
    val currentColor: StateFlow<SyncColor> = _currentColor.asStateFlow()

    private val _colorTrail = MutableStateFlow<List<SyncColor>>(emptyList())
    val colorTrail: StateFlow<List<SyncColor>> = _colorTrail.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private var serviceBinder: ScreenSyncService.ScreenSyncBinder? = null
    private var serviceColorJob: Job? = null
    private var serviceRunningJob: Job? = null

    val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            val binder = service as ScreenSyncService.ScreenSyncBinder
            serviceBinder = binder
            serviceColorJob?.cancel()
            serviceRunningJob?.cancel()

            serviceColorJob = viewModelScope.launch {
                binder.currentColor().collect { color ->
                    _currentColor.value = color
                    _colorTrail.update { trail ->
                        val last = trail.firstOrNull()
                        val diff = if (last == null) 999 else {
                            kotlin.math.abs(last.r - color.r) +
                                kotlin.math.abs(last.g - color.g) +
                                kotlin.math.abs(last.b - color.b)
                        }
                        if (diff > 45) (listOf(color) + trail).take(7) else trail
                    }
                }
            }
            serviceRunningJob = viewModelScope.launch {
                binder.isRunning().collect { running ->
                    _isSyncing.value = running
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            serviceBinder = null
            serviceColorJob?.cancel()
            serviceRunningJob?.cancel()
            _isSyncing.value = false
        }
    }

    fun loadPreferences(context: Context) {
        refreshBatteryOptimizationStatus(context)
        viewModelScope.launch {
            context.dataStore.data.firstOrNull()?.let { prefs ->
                val savedVersion = prefs[Keys.PREFS_VERSION] ?: 1
                val savedMode = runCatching {
                    SyncMode.valueOf(prefs[Keys.SYNC_MODE] ?: SyncMode.VIBRANT.name)
                }.getOrDefault(SyncMode.VIBRANT)

                val useFreshDefaults = savedVersion < CURRENT_PREFS_VERSION
                val satBoost = if (useFreshDefaults) savedMode.saturationBoostDefault
                else prefs[Keys.SAT_BOOST] ?: savedMode.saturationBoostDefault
                val lerpAlpha = if (useFreshDefaults) savedMode.lerpAlphaDefault
                else prefs[Keys.LERP_ALPHA] ?: savedMode.lerpAlphaDefault
                val brightCap = if (useFreshDefaults) savedMode.maxBrightness
                else prefs[Keys.BRIGHT_CAP] ?: savedMode.maxBrightness
                val minBright = if (useFreshDefaults) savedMode.minBrightness
                else prefs[Keys.MIN_BRIGHT] ?: savedMode.minBrightness

                if (useFreshDefaults) {
                    context.dataStore.edit { editPrefs ->
                        editPrefs[Keys.PREFS_VERSION] = CURRENT_PREFS_VERSION
                        editPrefs[Keys.SAT_BOOST] = satBoost
                        editPrefs[Keys.LERP_ALPHA] = lerpAlpha
                        editPrefs[Keys.BRIGHT_CAP] = brightCap
                        editPrefs[Keys.MIN_BRIGHT] = minBright
                    }
                }

                _uiState.update { state ->
                    state.copy(
                        bulbIp = prefs[Keys.BULB_IP]?.takeIf { it.isNotBlank() } ?: "192.168.0.110",
                        syncMode = savedMode,
                        saturationBoost = satBoost,
                        lerpAlpha = lerpAlpha,
                        brightnessCap = brightCap,
                        minBrightness = minBright
                    )
                }
            }
        }
    }

    fun refreshBatteryOptimizationStatus(context: Context) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val ignoring = pm?.isIgnoringBatteryOptimizations(context.packageName) ?: true
        _uiState.update { it.copy(isBatteryUnrestricted = ignoring) }
    }

    fun updateBulbIp(ip: String, context: Context) {
        _uiState.update { it.copy(bulbIp = ip) }
        viewModelScope.launch {
            context.dataStore.edit { it[Keys.BULB_IP] = ip }
        }
        serviceBinder?.getEngine()?.bulbIp = ip.trim()
    }

    fun selectBulb(bulb: WizBulb, context: Context) {
        updateBulbIp(bulb.ip, context)
        _uiState.update { it.copy(selectedBulb = bulb) }
    }

    fun setSyncMode(mode: SyncMode, context: Context) {
        _uiState.update {
            it.copy(
                syncMode = mode,
                saturationBoost = mode.saturationBoostDefault,
                lerpAlpha = mode.lerpAlphaDefault,
                brightnessCap = mode.maxBrightness,
                minBrightness = mode.minBrightness
            )
        }
        viewModelScope.launch {
            context.dataStore.edit { prefs ->
                prefs[Keys.SYNC_MODE] = mode.name
                prefs[Keys.SAT_BOOST] = mode.saturationBoostDefault
                prefs[Keys.LERP_ALPHA] = mode.lerpAlphaDefault
                prefs[Keys.BRIGHT_CAP] = mode.maxBrightness
                prefs[Keys.MIN_BRIGHT] = mode.minBrightness
            }
        }
        serviceBinder?.getEngine()?.also { engine ->
            engine.syncMode = mode
            engine.saturationBoost = mode.saturationBoostDefault
            engine.lerpAlpha = mode.lerpAlphaDefault
            engine.brightnessCap = mode.maxBrightness
            engine.minBrightness = mode.minBrightness
        }
    }

    fun setSaturationBoost(value: Float, context: Context) {
        _uiState.update { it.copy(saturationBoost = value) }
        viewModelScope.launch { context.dataStore.edit { it[Keys.SAT_BOOST] = value } }
        serviceBinder?.getEngine()?.saturationBoost = value
    }

    fun setLerpAlpha(value: Float, context: Context) {
        _uiState.update { it.copy(lerpAlpha = value) }
        viewModelScope.launch { context.dataStore.edit { it[Keys.LERP_ALPHA] = value } }
        serviceBinder?.getEngine()?.lerpAlpha = value
    }

    fun setBrightnessCap(value: Int, context: Context) {
        val clamped = value.coerceAtLeast(_uiState.value.minBrightness)
        _uiState.update { it.copy(brightnessCap = clamped) }
        viewModelScope.launch { context.dataStore.edit { it[Keys.BRIGHT_CAP] = clamped } }
        serviceBinder?.getEngine()?.brightnessCap = clamped
    }

    fun setMinBrightness(value: Int, context: Context) {
        val clamped = value.coerceAtMost(_uiState.value.brightnessCap)
        _uiState.update { it.copy(minBrightness = clamped) }
        viewModelScope.launch { context.dataStore.edit { it[Keys.MIN_BRIGHT] = clamped } }
        serviceBinder?.getEngine()?.minBrightness = clamped
    }

    fun scanNetwork(context: Context) {
        val appContext = context.applicationContext
        _uiState.update { it.copy(isScanning = true, scanError = null) }
        _discoveredBulbs.value = emptyList()
        viewModelScope.launch(Dispatchers.IO) {
            WizUdpClient.scanNetwork(
                context = appContext,
                onFound = { ip, mac, name ->
                    val bulb = WizBulb(ip, mac, name)
                    _discoveredBulbs.update { current ->
                        current.filterNot { it.ip == ip } + bulb
                    }
                },
                onFinished = { wifiInfo ->
                    _uiState.update { state ->
                        val localInfo = wifiInfo.localIp?.let { " (Phone Wi-Fi: $it)" } ?: " (No active Wi-Fi)"
                        state.copy(
                            isScanning = false,
                            scanError = if (_discoveredBulbs.value.isEmpty())
                                "No WiZ bulbs found on local Wi-Fi$localInfo. Ensure bulbs are powered on, on the same Wi-Fi, and router AP Isolation is disabled."
                            else null
                        )
                    }
                }
            )
        }
    }

    fun testBulb(context: Context) {
        val ip = _uiState.value.bulbIp.trim()
        if (ip.isBlank()) {
            _uiState.update { it.copy(toastMessage = "Enter or select a bulb IP first") }
            return
        }
        _uiState.update { it.copy(isTesting = true, scanError = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = WizUdpClient.testBulb(context.applicationContext, ip)
            _uiState.update { state ->
                when (result) {
                    is WizUdpClient.TestBulbResult.Success -> state.copy(
                        isTesting = false,
                        scanError = null,
                        toastMessage = "Connected to ${result.name} (${result.ip}) — R/G/B/White tested!"
                    )
                    is WizUdpClient.TestBulbResult.Unreachable -> state.copy(
                        isTesting = false,
                        scanError = result.message,
                        toastMessage = "Bulb unreachable on local Wi-Fi"
                    )
                }
            }
        }
    }

    fun requestScreenCapture(context: Context): Intent {
        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        return mpm.createScreenCaptureIntent()
    }

    fun startSync(context: Context, resultCode: Int, projectionData: Intent) {
        val state = _uiState.value
        val cleanIp = state.bulbIp.trim()
        if (cleanIp.isBlank()) {
            _uiState.update { it.copy(toastMessage = "No bulb IP configured") }
            return
        }
        val serviceIntent = ScreenSyncService.buildStartIntent(
            context = context,
            resultCode = resultCode,
            projectionData = projectionData,
            bulbIp = cleanIp,
            syncMode = state.syncMode,
            saturationBoost = state.saturationBoost,
            lerpAlpha = state.lerpAlpha,
            brightnessCap = state.brightnessCap,
            minBrightness = state.minBrightness
        )
        context.startForegroundService(serviceIntent)
        context.bindService(
            Intent(context, ScreenSyncService::class.java),
            serviceConnection,
            Context.BIND_AUTO_CREATE
        )
    }

    fun stopSync(context: Context) {
        try {
            context.unbindService(serviceConnection)
        } catch (_: Exception) {
        }
        context.startService(ScreenSyncService.buildStopIntent(context))
        _isSyncing.value = false
    }

    fun setManualColor(context: Context, r: Int, g: Int, b: Int, brightness: Int = _uiState.value.manualBrightness) {
        val ip = _uiState.value.bulbIp.trim()
        val clampedBright = brightness.coerceIn(10, 100)
        val color = SyncColor(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255), clampedBright)
        _currentColor.value = color
        _uiState.update { it.copy(isBulbOn = true, manualBrightness = clampedBright) }
        if (ip.isBlank()) {
            _uiState.update { it.copy(toastMessage = "Enter or select a bulb IP first") }
            return
        }
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            WizUdpClient.sendColor(appContext, ip, color.r, color.g, color.b, color.brightness)
        }
    }

    fun setManualBrightness(context: Context, brightness: Int) {
        val c = _currentColor.value
        setManualColor(context, c.r, c.g, c.b, brightness)
    }

    fun setBulbPower(context: Context, on: Boolean) {
        val ip = _uiState.value.bulbIp.trim()
        _uiState.update { it.copy(isBulbOn = on) }
        if (!on) {
            _currentColor.value = SyncColor.Off
        } else {
            val c = _currentColor.value
            if (c == SyncColor.Off) {
                _currentColor.value = SyncColor.White
            }
        }
        if (ip.isBlank()) {
            _uiState.update { it.copy(toastMessage = "Enter or select a bulb IP first") }
            return
        }
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            WizUdpClient.setPower(appContext, ip, on)
        }
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }
}

data class WizUiState(
    val bulbIp: String = "192.168.0.110",
    val selectedBulb: WizBulb? = null,
    val syncMode: SyncMode = SyncMode.VIBRANT,
    val saturationBoost: Float = SyncMode.VIBRANT.saturationBoostDefault,
    val lerpAlpha: Float = SyncMode.VIBRANT.lerpAlphaDefault,
    val brightnessCap: Int = SyncMode.VIBRANT.maxBrightness,
    val minBrightness: Int = SyncMode.VIBRANT.minBrightness,
    val isScanning: Boolean = false,
    val isTesting: Boolean = false,
    val isBulbOn: Boolean = true,
    val manualBrightness: Int = 85,
    val isBatteryUnrestricted: Boolean = true,
    val scanError: String? = null,
    val toastMessage: String? = null
)
