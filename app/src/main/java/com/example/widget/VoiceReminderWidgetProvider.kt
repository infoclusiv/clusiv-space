package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R
import com.example.data.database.ReminderDatabase
import com.example.data.model.Reminder
import com.example.util.DateFormatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class VoiceReminderWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val nextReminder = queryNextUpcomingReminder(context)
                for (appWidgetId in appWidgetIds) {
                    val options = appWidgetManager.getAppWidgetOptions(appWidgetId)
                    val widthDp = resolveWidgetWidthDp(options)
                    val views = buildRemoteViews(context, widthDp, nextReminder)
                    appWidgetManager.updateAppWidget(appWidgetId, views)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val nextReminder = queryNextUpcomingReminder(context)
                val widthDp = resolveWidgetWidthDp(newOptions)
                val views = buildRemoteViews(context, widthDp, nextReminder)
                appWidgetManager.updateAppWidget(appWidgetId, views)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_CREATE_VOICE_REMINDER = "com.example.action.CREATE_VOICE_REMINDER"
        private const val REQUEST_CODE_VOICE_WIDGET = 7101
        private const val REQUEST_CODE_OPEN_APP = 7102
        private const val REQUEST_CODE_PIN_CALLBACK = 7103

        private const val DEFAULT_WIDTH_DP = 72
        private const val COMPACT_MAX_WIDTH_DP = 159
        private const val WIDE_MIN_WIDTH_DP = 230

        fun resolveWidgetWidthDp(options: Bundle?): Int {
            if (options == null) return DEFAULT_WIDTH_DP
            val minWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
            return if (minWidth > 0) minWidth else DEFAULT_WIDTH_DP
        }

        fun resolveLayoutResForWidth(widthDp: Int): Int {
            return when {
                widthDp <= COMPACT_MAX_WIDTH_DP -> R.layout.widget_voice_reminder_compact
                widthDp >= WIDE_MIN_WIDTH_DP -> R.layout.widget_voice_reminder_wide
                else -> R.layout.widget_voice_reminder_medium
            }
        }

        fun buildRemoteViews(
            context: Context,
            widthDp: Int,
            nextReminder: Reminder?
        ): RemoteViews {
            val layoutId = resolveLayoutResForWidth(widthDp)
            val views = RemoteViews(context.packageName, layoutId)
            val voicePendingIntent = createVoiceReminderPendingIntent(context)

            views.setOnClickPendingIntent(R.id.widget_voice_button, voicePendingIntent)

            if (layoutId == R.layout.widget_voice_reminder_wide) {
                views.setOnClickPendingIntent(
                    R.id.widget_info_container,
                    createOpenAppPendingIntent(context)
                )
                if (nextReminder != null) {
                    val timeLabel = DateFormatters.formatDateTime(nextReminder.dateTimeMillis)
                    views.setTextViewText(R.id.widget_header_label, "PRÓXIMO")
                    views.setTextViewText(R.id.widget_next_title, nextReminder.title)
                    views.setTextViewText(R.id.widget_next_time, timeLabel)
                } else {
                    views.setTextViewText(R.id.widget_header_label, "CLUSIV SPACE")
                    views.setTextViewText(
                        R.id.widget_next_title,
                        context.getString(R.string.widget_voice_label)
                    )
                    views.setTextViewText(
                        R.id.widget_next_time,
                        "Pulsa el micrófono para dictar"
                    )
                }
            }

            return views
        }

        fun createVoiceReminderPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_CREATE_VOICE_REMINDER
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            return PendingIntent.getActivity(
                context,
                REQUEST_CODE_VOICE_WIDGET,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        fun createOpenAppPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            return PendingIntent.getActivity(
                context,
                REQUEST_CODE_OPEN_APP,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        suspend fun queryNextUpcomingReminder(context: Context): Reminder? {
            return runCatching {
                val now = System.currentTimeMillis()
                val dao = ReminderDatabase.getDatabase(context.applicationContext).reminderDao()
                val paused = com.example.util.CategoryPauses.read(context)
                dao.getAllRemindersDirectly()
                    .filterNot { com.example.util.CategoryPauses.paused(it.category, paused) }
                    .filter { !it.isCompleted && it.dateTimeMillis > now }
                    .minByOrNull { it.dateTimeMillis }
            }.getOrNull()
        }

        fun updateAllWidgets(context: Context) {
            runCatching {
                val appContext = context.applicationContext
                val appWidgetManager = AppWidgetManager.getInstance(appContext)
                val componentName = ComponentName(appContext, VoiceReminderWidgetProvider::class.java)
                val widgetIds = appWidgetManager.getAppWidgetIds(componentName)
                if (widgetIds.isEmpty()) return

                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    val nextReminder = queryNextUpcomingReminder(appContext)
                    for (appWidgetId in widgetIds) {
                        val options = appWidgetManager.getAppWidgetOptions(appWidgetId)
                        val widthDp = resolveWidgetWidthDp(options)
                        val views = buildRemoteViews(appContext, widthDp, nextReminder)
                        appWidgetManager.updateAppWidget(appWidgetId, views)
                    }
                }
            }
        }

        fun isPinSupported(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
            return runCatching {
                AppWidgetManager.getInstance(context).isRequestPinAppWidgetSupported
            }.getOrDefault(false)
        }

        fun requestPinWidget(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
            return runCatching {
                val appWidgetManager = AppWidgetManager.getInstance(context)
                if (!appWidgetManager.isRequestPinAppWidgetSupported) return false
                val provider = ComponentName(context, VoiceReminderWidgetProvider::class.java)
                val callbackIntent = Intent(context, VoiceReminderWidgetProvider::class.java).apply {
                    action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                }
                val successCallback = PendingIntent.getBroadcast(
                    context,
                    REQUEST_CODE_PIN_CALLBACK,
                    callbackIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                appWidgetManager.requestPinAppWidget(provider, null, successCallback)
            }.getOrDefault(false)
        }
    }
}
