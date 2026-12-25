package com.yawave.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle

/**
 * Large 4x2 YaWave home screen widget with playback controls and 5 quick-launch tiles.
 */
class YaWaveWidgetLargeProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        WidgetUpdater.updateProvider(context, appWidgetManager, appWidgetIds, WidgetSize.Large)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        WidgetUpdater.updateProvider(context, appWidgetManager, intArrayOf(appWidgetId), WidgetSize.Large)
    }
}

/**
 * Medium 4x1 YaWave home screen widget with cover, track metadata, and 3 playback buttons.
 */
class YaWaveWidgetMediumProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        WidgetUpdater.updateProvider(context, appWidgetManager, appWidgetIds, WidgetSize.Medium)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        WidgetUpdater.updateProvider(context, appWidgetManager, intArrayOf(appWidgetId), WidgetSize.Medium)
    }
}

/**
 * Small 2x2 YaWave home screen widget with a 2x2 grid (cover, play/pause, like, next).
 */
class YaWaveWidgetSmallProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        WidgetUpdater.updateProvider(context, appWidgetManager, appWidgetIds, WidgetSize.Small)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        WidgetUpdater.updateProvider(context, appWidgetManager, intArrayOf(appWidgetId), WidgetSize.Small)
    }
}
