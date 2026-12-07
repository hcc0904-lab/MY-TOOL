package com.bustool.bus1878

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews
import android.widget.RemoteViewsService

class Bus1878WidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        return Bus1878RemoteViewsFactory(applicationContext)
    }
}

private class Bus1878RemoteViewsFactory(
    private val context: Context
) : RemoteViewsService.RemoteViewsFactory {

    private var rows: List<WidgetRouteRow> = emptyList()

    override fun onCreate() {
        loadData()
    }

    override fun onDataSetChanged() {
        loadData()
    }

    private fun loadData() {
        val (_, _, list) = Bus1878Repository.readWidgetCache(context)
        rows = list
    }

    override fun onDestroy() {
        rows = emptyList()
    }

    override fun getCount(): Int = rows.size

    override fun getViewAt(position: Int): RemoteViews {
        val row = rows.getOrNull(position)
            ?: return RemoteViews(context.packageName, R.layout.widget_bus1878_row)

        val views = RemoteViews(context.packageName, R.layout.widget_bus1878_row)
        views.setTextViewText(R.id.rowRouteTitle, row.title)
        views.setTextViewText(R.id.rowStatusBadge, row.summaryText)
        views.setTextViewText(R.id.rowDetailText, row.detailText)

        val barColor = try {
            Color.parseColor(row.colorHex)
        } catch (_: Exception) {
            Color.parseColor("#0EA5E9")
        }
        views.setInt(R.id.rowColorBar, "setBackgroundColor", barColor)

        val badgeColor = when (row.summaryState) {
            "running" -> Color.parseColor("#86EFAC")
            "scheduled" -> Color.parseColor("#7DD3FC")
            "error" -> Color.parseColor("#FCA5A5")
            else -> Color.parseColor("#94A3B8")
        }
        views.setTextColor(R.id.rowStatusBadge, badgeColor)

        val fillInIntent = Intent().apply {
            putExtra(MainActivity.EXTRA_ROUTE_KEY, row.key)
        }
        views.setOnClickFillInIntent(R.id.widgetRowRoot, fillInIntent)

        return views
    }

    override fun getLoadingView(): RemoteViews? = null

    override fun getViewTypeCount(): Int = 1

    override fun getItemId(position: Int): Long = position.toLong()

    override fun hasStableIds(): Boolean = true
}
