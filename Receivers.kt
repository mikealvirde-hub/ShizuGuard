package com.mike.shizuguard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (
            action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            val prefs = PrefsManager(context)
            if (prefs.autoStartOnBoot) {
                GuardForegroundService.start(context)
            }
            AlarmScheduler.scheduleDailyClean(context)
            AlarmScheduler.scheduleWatchdog(context)
        }
    }
}

class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val prefs = PrefsManager(context)
        if (prefs.autoGuardEnabled) {
            GuardForegroundService.start(context)
        }
        AlarmScheduler.scheduleWatchdog(context)
    }
}

class ScheduledCleanReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            // PARTIAL_WAKE_LOCK mantiene la CPU despierta sin encender la pantalla
            val wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "ShizuGuard::SilentDeepClean"
            )
            try {
                wakeLock.acquire(3L * 60L * 1000L)
                if (ShizukuBridge.isReady()) {
                    ShizukuBridge.applySelfShield(context)
                }
                HybridEngine.performDeepClean(context, triggerLabel = "Horario")
                AlarmScheduler.scheduleDailyClean(context)
            } finally {
                if (wakeLock.isHeld) wakeLock.release()
                pendingResult.finish()
            }
        }
    }
}
