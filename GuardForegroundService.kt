package com.mike.shizuguard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class GuardForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var timerJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForegroundSafe()
        AlarmScheduler.scheduleWatchdog(this)
        AlarmScheduler.scheduleDailyClean(this)
        startTimerLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundSafe()
        if (intent?.action == ACTION_RESTART_TIMER) {
            startTimerLoop()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        timerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafe() {
        val notification = buildNotification("Protección activa • Esperando ciclo")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startTimerLoop() {
        timerJob?.cancel()
        timerJob = serviceScope.launch {
            val prefs = PrefsManager(applicationContext)
            var selfShieldApplied = false

            while (isActive) {
                if (ShizukuBridge.isReady() && !selfShieldApplied) {
                    selfShieldApplied = ShizukuBridge.applySelfShield(applicationContext)
                } else if (!ShizukuBridge.isReady()) {
                    selfShieldApplied = false
                }

                val intervalMs = prefs.intervalMinutes * 60L * 1000L
                val nextRun = System.currentTimeMillis() + intervalMs
                prefs.nextSweepTimeMs = nextRun

                val modeTag = if (ShizukuBridge.isReady()) "Shizuku" else "Respaldo"
                updateNotification("Modo $modeTag • Ciclo cada ${prefs.intervalMinutes} min")

                delay(intervalMs)

                if (prefs.autoGuardEnabled) {
                    val result = HybridEngine.performSoftClose(
                        applicationContext,
                        prefs.getUserWhitelist()
                    )
                    prefs.lastSweepTimeMs = result.timestampMs
                    prefs.lastSweepClosedCount = result.closedCount
                    val m = if (result.usedShizuku) "Shizuku" else "Respaldo"
                    updateNotification(
                        "Último cierre ($m): ${result.closedCount} apps • ${result.ramFreedMb} MB"
                    )
                }
            }
        }
    }

    private fun createChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "ShizuGuard Protección Activa",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "Mantiene activo el temporizador silencioso de ShizuGuard"
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_guard)
            .setContentTitle("ShizuGuard Blindado")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(pending)
            .build()
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    companion object {
        const val CHANNEL_ID = "shizuguard_guard_channel"
        const val NOTIFICATION_ID = 1042
        const val ACTION_RESTART_TIMER = "com.mike.shizuguard.RESTART_TIMER"

        fun start(context: Context, restartTimer: Boolean = false) {
            val intent = Intent(context, GuardForegroundService::class.java).apply {
                if (restartTimer) action = ACTION_RESTART_TIMER
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Exception) {
            }
        }
    }
}
