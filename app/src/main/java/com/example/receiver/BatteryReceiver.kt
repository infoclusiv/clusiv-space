package com.example.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.util.NotificationHelper
import com.example.worker.BatteryWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class BatteryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (cachedAlertEnabled == false && intent.action == Intent.ACTION_BATTERY_CHANGED) {
            return
        }
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                checkBatteryAndNotify(appContext, intent)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val WORK_NAME = "BatteryWorker"

        @Volatile
        private var cachedAlertEnabled: Boolean? = null

        fun toggleBatteryWorker(context: Context, enabled: Boolean) {
            cachedAlertEnabled = enabled
            val workManager = WorkManager.getInstance(context)
            if (enabled) {
                val workRequest = PeriodicWorkRequestBuilder<BatteryWorker>(15, TimeUnit.MINUTES).build()
                workManager.enqueueUniquePeriodicWork(
                    WORK_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    workRequest
                )
            } else {
                workManager.cancelUniqueWork(WORK_NAME)
            }
        }

        fun checkBatteryAndNotify(context: Context, incomingIntent: Intent? = null) {
            val prefs = context.getSharedPreferences("battery_prefs", Context.MODE_PRIVATE)
            val isEnabled = prefs.getBoolean("battery_alert_enabled", false)
            cachedAlertEnabled = isEnabled
            if (!isEnabled) return

            val batteryStatus = if (incomingIntent?.action == Intent.ACTION_BATTERY_CHANGED) {
                incomingIntent
            } else {
                context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            } ?: return

            val status = batteryStatus.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL

            val level = batteryStatus.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = batteryStatus.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val percentage = if (level >= 0 && scale > 0) (level * 100 / scale) else -1

            val hasNotified = prefs.getBoolean("has_notified_battery_low", false)

            if (percentage > 20 || isCharging) {
                if (hasNotified) {
                    prefs.edit().putBoolean("has_notified_battery_low", false).apply()
                }
            } else if (percentage in 1..20 && !isCharging) {
                if (!hasNotified) {
                    val customMessage = prefs.getString(
                        "battery_alert_message",
                        "Cargar, recordar conectar antes de apagar"
                    ) ?: "Cargar, recordar conectar antes de apagar"
                    NotificationHelper.showNotification(
                        context,
                        202020, // unique notification ID for battery alert
                        "Alerta de Batería Baja (20%)",
                        customMessage,
                        "General"
                    )
                    prefs.edit().putBoolean("has_notified_battery_low", true).apply()
                }
            }
        }
    }
}
