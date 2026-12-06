package com.wizscreensync.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import com.wizscreensync.app.MainActivity
import com.wizscreensync.app.R
import com.wizscreensync.app.color.SyncColor
import com.wizscreensync.app.color.SyncMode
import kotlinx.coroutines.flow.StateFlow

/**
 * Foreground Service that:
 *   1. Holds the MediaProjection token (required by Android 10+)
 *   2. Hosts the [ScreenCaptureEngine]
 *   3. Maintains CPU WakeLock + Low-Latency WifiLock so sync never drops mid-session
 *   4. Shows a persistent notification with a "Stop Sync" action
 */
class ScreenSyncService : LifecycleService() {

    inner class ScreenSyncBinder : Binder() {
        fun getEngine(): ScreenCaptureEngine = engine
        fun isRunning(): StateFlow<Boolean> = engine.isRunning
        fun currentColor(): StateFlow<SyncColor> = engine.currentColor
    }

    private val binder = ScreenSyncBinder()

    override fun onBind(intent: Intent): IBinder {
        super.onBind(intent)
        return binder
    }

    lateinit var engine: ScreenCaptureEngine
        private set

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        engine = ScreenCaptureEngine(applicationContext)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent == null) {
            handleStop()
            return START_NOT_STICKY
        }

        when (intent.action) {
            ACTION_START -> handleStart(intent)
            ACTION_STOP -> handleStop()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        engine.stop()
        releaseLocks()
        super.onDestroy()
    }

    private fun handleStart(intent: Intent) {
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, -1)
        val projectionData: Intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_PROJECTION_DATA)
        } ?: return

        val bulbIp = intent.getStringExtra(EXTRA_BULB_IP) ?: return
        val modeName = intent.getStringExtra(EXTRA_SYNC_MODE) ?: SyncMode.VIBRANT.name
        val satBoost = intent.getFloatExtra(EXTRA_SAT_BOOST, SyncMode.VIBRANT.saturationBoostDefault)
        val lerpAlpha = intent.getFloatExtra(EXTRA_LERP_ALPHA, SyncMode.VIBRANT.lerpAlphaDefault)
        val brightCap = intent.getIntExtra(EXTRA_BRIGHT_CAP, SyncMode.VIBRANT.maxBrightness)
        val minBright = intent.getIntExtra(EXTRA_MIN_BRIGHTNESS, SyncMode.VIBRANT.minBrightness)

        engine.bulbIp = bulbIp
        engine.syncMode = SyncMode.valueOf(modeName)
        engine.saturationBoost = satBoost
        engine.lerpAlpha = lerpAlpha
        engine.brightnessCap = brightCap
        engine.minBrightness = minBright

        val notification = buildNotification(bulbIp)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        acquireLocks()
        engine.start(resultCode, projectionData)
    }

    private fun handleStop() {
        engine.stop()
        releaseLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun acquireLocks() {
        releaseLocks()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "WizScreenSync::SyncWakeLock"
        ).apply {
            setReferenceCounted(false)
            acquire(12 * 60 * 60 * 1000L) // up to 12 hours
        }

        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wm != null) {
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "WizScreenSync::WifiLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {
        }
        wifiLock = null
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Screen Sync",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "WiZ Screen Sync active"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(bulbIp: String): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, ScreenSyncService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("WiZ Screen Sync Active")
            .setContentText("Syncing live colors to $bulbIp")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(
                R.drawable.ic_stop,
                "Stop Sync",
                stopIntent
            )
            .build()
    }

    companion object {
        const val ACTION_START = "com.wizscreensync.app.ACTION_START"
        const val ACTION_STOP = "com.wizscreensync.app.ACTION_STOP"

        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_PROJECTION_DATA = "projection_data"
        const val EXTRA_BULB_IP = "bulb_ip"
        const val EXTRA_SYNC_MODE = "sync_mode"
        const val EXTRA_SAT_BOOST = "sat_boost"
        const val EXTRA_LERP_ALPHA = "lerp_alpha"
        const val EXTRA_BRIGHT_CAP = "bright_cap"
        const val EXTRA_MIN_BRIGHTNESS = "min_brightness"

        private const val CHANNEL_ID = "wiz_sync_channel"
        private const val NOTIFICATION_ID = 1001

        fun buildStartIntent(
            context: Context,
            resultCode: Int,
            projectionData: Intent,
            bulbIp: String,
            syncMode: SyncMode,
            saturationBoost: Float,
            lerpAlpha: Float,
            brightnessCap: Int,
            minBrightness: Int
        ): Intent = Intent(context, ScreenSyncService::class.java).apply {
            action = ACTION_START
            putExtra(EXTRA_RESULT_CODE, resultCode)
            putExtra(EXTRA_PROJECTION_DATA, projectionData)
            putExtra(EXTRA_BULB_IP, bulbIp)
            putExtra(EXTRA_SYNC_MODE, syncMode.name)
            putExtra(EXTRA_SAT_BOOST, saturationBoost)
            putExtra(EXTRA_LERP_ALPHA, lerpAlpha)
            putExtra(EXTRA_BRIGHT_CAP, brightnessCap)
            putExtra(EXTRA_MIN_BRIGHTNESS, minBrightness)
        }

        fun buildStopIntent(context: Context): Intent =
            Intent(context, ScreenSyncService::class.java).apply {
                action = ACTION_STOP
            }
    }
}
