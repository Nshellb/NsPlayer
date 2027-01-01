package com.nshell.nsplayer.ui.widget.recent

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import com.nshell.nsplayer.R
import com.nshell.nsplayer.data.recent.RecentPlaybackStore
import com.nshell.nsplayer.ui.player.PlayerActivity

class RecentPlaybackWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        appWidgetIds.forEach { appWidgetId ->
            updateWidget(context, appWidgetManager, appWidgetId)
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle
    ) {
        updateWidget(context, appWidgetManager, appWidgetId)
    }

    companion object {
        // Serialize resize/initial updates with background playback refreshes.
        @Synchronized
        fun refreshAll(context: Context) {
            val appContext = context.applicationContext
            val appWidgetManager = AppWidgetManager.getInstance(appContext)
            val component = ComponentName(appContext, RecentPlaybackWidgetProvider::class.java)
            val appWidgetIds = appWidgetManager.getAppWidgetIds(component)
            if (appWidgetIds.isEmpty()) {
                return
            }
            // Update the existing widget's labels and data without rebuilding its click template.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val items = RecentPlaybackStore(appContext).loadRecent(MAX_ROWS)
                appWidgetIds.forEach { appWidgetId ->
                    val views = createLabelViews(appContext)
                    setCollectionItems(views, appContext, appWidgetId, items)
                    appWidgetManager.partiallyUpdateAppWidget(appWidgetId, views)
                }
            } else {
                appWidgetManager.partiallyUpdateAppWidget(appWidgetIds, createLabelViews(appContext))
                notifyLegacyDataChanged(appWidgetManager, appWidgetIds)
            }
        }

        internal fun resolveMaxRows(context: Context, appWidgetId: Int): Int {
            if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
                return MAX_ROWS
            }
            val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(appWidgetId)
            val maxHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
            val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
            val heightDp = if (maxHeight > 0) maxHeight else minHeight
            val rows = when {
                heightDp <= 0 -> MAX_ROWS
                heightDp < HEIGHT_TWO_ROWS_DP -> 1
                heightDp < HEIGHT_THREE_ROWS_DP -> 2
                else -> 3
            }
            return rows.coerceIn(1, MAX_ROWS)
        }

        @Synchronized
        private fun updateWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val views = createLabelViews(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val items = RecentPlaybackStore(context).loadRecent(MAX_ROWS)
                setCollectionItems(views, context, appWidgetId, items)
            } else {
                setLegacyAdapter(views, context, appWidgetId)
            }
            views.setEmptyView(R.id.widgetRecentList, R.id.widgetRecentEmpty)

            val templateIntent = PlayerActivity.createLaunchIntent(context)
            val clickTemplate = PendingIntent.getActivity(
                context,
                appWidgetId,
                templateIntent,
                pendingIntentFlags()
            )
            views.setPendingIntentTemplate(R.id.widgetRecentList, clickTemplate)

            appWidgetManager.updateAppWidget(appWidgetId, views)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                notifyLegacyDataChanged(appWidgetManager, intArrayOf(appWidgetId))
            }
        }

        private fun createLabelViews(context: Context): RemoteViews =
            RemoteViews(context.packageName, R.layout.widget_recent_playback).apply {
                setTextViewText(
                    R.id.widgetRecentHeader,
                    context.getString(R.string.widget_recent_playback_title)
                )
                setTextViewText(
                    R.id.widgetRecentEmpty,
                    context.getString(R.string.widget_recent_empty)
                )
            }

        @RequiresApi(Build.VERSION_CODES.S)
        private fun setCollectionItems(
            views: RemoteViews,
            context: Context,
            appWidgetId: Int,
            items: List<RecentPlaybackStore.Item>
        ) {
            val collection = RemoteViews.RemoteCollectionItems.Builder()
                .setHasStableIds(true)
                .setViewTypeCount(1)
            items.take(resolveMaxRows(context, appWidgetId)).forEach { item ->
                collection.addItem(
                    item.uri.hashCode().toLong(),
                    createRecentPlaybackRow(context, item)
                )
            }
            views.setRemoteAdapter(R.id.widgetRecentList, collection.build())
        }

        // Android 10 and 11 require the service-backed adapter.
        @Suppress("DEPRECATION")
        private fun setLegacyAdapter(
            views: RemoteViews,
            context: Context,
            appWidgetId: Int
        ) {
            val serviceIntent = Intent(context, RecentPlaybackWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            views.setRemoteAdapter(R.id.widgetRecentList, serviceIntent)
        }

        @Suppress("DEPRECATION")
        private fun notifyLegacyDataChanged(
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray
        ) {
            appWidgetManager.notifyAppWidgetViewDataChanged(
                appWidgetIds, R.id.widgetRecentList
            )
        }

        private fun pendingIntentFlags(): Int {
            var flags = PendingIntent.FLAG_UPDATE_CURRENT
            flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                flags or PendingIntent.FLAG_MUTABLE
            } else {
                flags
            }
            return flags
        }

        private const val MAX_ROWS = 3
        private const val HEIGHT_TWO_ROWS_DP = 110
        private const val HEIGHT_THREE_ROWS_DP = 170
    }
}
