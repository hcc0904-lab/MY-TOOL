package com.bustool.bus1878

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class Bus1878WidgetProvider : AppWidgetProvider() {

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        schedulePeriodicRefresh(context)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        schedulePeriodicRefresh(context)
        for (appWidgetId in appWidgetIds) {
            updateAppWidget(context, appWidgetManager, appWidgetId, isRefreshing = false)
        }
        triggerBackgroundFetch(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH_WIDGET) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, Bus1878WidgetProvider::class.java))
            for (id in ids) {
                updateAppWidget(context, manager, id, isRefreshing = true)
            }
            triggerBackgroundFetch(context)
        }
    }

    private fun triggerBackgroundFetch(context: Context) {
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                Bus1878Repository.fetchAllStatuses(context.applicationContext)
                refreshAllWidgets(context.applicationContext)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_REFRESH_WIDGET = "com.bustool.bus1878.ACTION_REFRESH_WIDGET"
        private const val WORK_NAME = "bus1878_widget_periodic_refresh"

        fun schedulePeriodicRefresh(context: Context) {
            val req = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }

        fun refreshAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, Bus1878WidgetProvider::class.java))
            if (ids.isEmpty()) return
            manager.notifyAppWidgetViewDataChanged(ids, R.id.widgetRouteList)
            for (id in ids) {
                updateAppWidget(context, manager, id, isRefreshing = false)
            }
        }

        fun updateAppWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
            isRefreshing: Boolean
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_bus1878)
            val (updatedAt, totalBuses, _) = Bus1878Repository.readWidgetCache(context)

            val subtitle = if (isRefreshing) {
                "正在更新全部 1878 路線..."
            } else {
                "更新 $updatedAt · 共 $totalBuses 輛行駛中"
            }
            views.setTextViewText(R.id.widgetSubtitle, subtitle)

            val serviceIntent = Intent(context, Bus1878WidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            views.setRemoteAdapter(R.id.widgetRouteList, serviceIntent)
            views.setEmptyView(R.id.widgetRouteList, R.id.widgetEmptyView)

            // Row click template -> opens MainActivity focused on tapped route
            val itemIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val itemPendingIntent = PendingIntent.getActivity(
                context,
                appWidgetId,
                itemIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            views.setPendingIntentTemplate(R.id.widgetRouteList, itemPendingIntent)

            // Header / Map button -> opens MainActivity (All routes map)
            val mapIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val mapPending = PendingIntent.getActivity(
                context,
                1000 + appWidgetId,
                mapIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.btnWidgetMap, mapPending)
            views.setOnClickPendingIntent(R.id.widgetHeaderTitle, mapPending)

            // Refresh button -> triggers immediate API fetch
            val refreshIntent = Intent(context, Bus1878WidgetProvider::class.java).apply {
                action = ACTION_REFRESH_WIDGET
            }
            val refreshPending = PendingIntent.getBroadcast(
                context,
                2000 + appWidgetId,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.btnWidgetRefresh, refreshPending)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
