package com.genui.learn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Short-lived Foreground Service that runs ONLY while an LLM response is actively streaming.
 * Uses a silent IMPORTANCE_DEFAULT channel + FOREGROUND_SERVICE_IMMEDIATE + PARTIAL_WAKE_LOCK + WifiLock
 * so the status bar icon surfaces immediately and OEM process managers treat it as active foreground work.
 */
class GenerationKeepAliveService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        val notification = buildNotification()
        // Always satisfy startForeground contract first to avoid ForegroundServiceDidNotStartInTimeException
        val enteredForeground = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        }.getOrDefault(false)

        if (!enteredForeground) {
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_STOP_GENERATION -> {
                (application as? LuminaApplication)?.coordinator?.stopGeneration()
                stopSelfCleanly()
                return START_NOT_STICKY
            }
            ACTION_FINISH -> {
                stopSelfCleanly()
                return START_NOT_STICKY
            }
            else -> {
                acquireLocks()
                val stillGenerating = (application as? LuminaApplication)?.coordinator?.isGenerating?.value == true
                if (!stillGenerating) {
                    stopSelfCleanly()
                }
                return START_NOT_STICKY
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelfCleanly()
    }

    override fun onDestroy() {
        releaseLocks()
        serviceStarted = false
        super.onDestroy()
    }

    private fun stopSelfCleanly() {
        releaseLocks()
        serviceStarted = false
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun acquireLocks() {
        val existingWake = wakeLock
        if (existingWake == null || !existingWake.isHeld) {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Lumina:GenerationKeepAlive")?.apply {
                setReferenceCounted(false)
                runCatching { acquire(15 * 60 * 1000L) }
            }
        }
        val existingWifi = wifiLock
        if (existingWifi == null || !existingWifi.isHeld) {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = runCatching {
                wm?.createWifiLock(mode, "Lumina:GenerationWifi")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()
        }
    }

    private fun releaseLocks() {
        wakeLock?.let { wl ->
            wakeLock = null
            if (wl.isHeld) runCatching { wl.release() }
        }
        wifiLock?.let { wfl ->
            wifiLock = null
            if (wfl.isHeld) runCatching { wfl.release() }
        }
    }

    private fun ensureChannel() {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
            // Silent IMPORTANCE_DEFAULT ensures the status-bar icon is immediately visible on OEM ROMs
            // without making any sound or vibration.
            val channel = NotificationChannel(
                CHANNEL_ID,
                "后台回答生成",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "保持 AI 流式回答在切换应用或息屏后继续生成"
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
            }
            mgr.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = Intent(this, GenerationKeepAliveService::class.java).apply {
            action = ACTION_STOP_GENERATION
        }
        val stopPi = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_lumina_notif)
            .setContentTitle("Lumina 正在后台生成回答")
            .setContentText("点击返回查看实时进度")
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(openPi)
            .addAction(0, "停止生成", stopPi)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "lumina_bg_generation_v2"
        private const val NOTIFICATION_ID = 4202
        private const val ACTION_START = "com.genui.learn.action.GEN_START"
        private const val ACTION_FINISH = "com.genui.learn.action.GEN_FINISH"
        private const val ACTION_STOP_GENERATION = "com.genui.learn.action.GEN_STOP"

        @Volatile
        private var serviceStarted = false

        fun sync(context: Context, active: Boolean) {
            val appCtx = context.applicationContext
            if (active) {
                val intent = Intent(appCtx, GenerationKeepAliveService::class.java).apply {
                    action = ACTION_START
                }
                val started = runCatching {
                    ContextCompat.startForegroundService(appCtx, intent)
                    true
                }.getOrDefault(false)
                if (started) serviceStarted = true
            } else if (serviceStarted) {
                serviceStarted = false
                val finishIntent = Intent(appCtx, GenerationKeepAliveService::class.java).apply {
                    action = ACTION_FINISH
                }
                val sent = runCatching {
                    appCtx.startService(finishIntent)
                    true
                }.getOrDefault(false)
                if (!sent) {
                    runCatching { appCtx.stopService(Intent(appCtx, GenerationKeepAliveService::class.java)) }
                }
            }
        }
    }
}
