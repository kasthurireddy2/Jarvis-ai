package com.kasthuri.jarvis;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/** Home screen shortcut into Ultron Pilot. Own code. */
public class JarvisWidgetProvider extends AppWidgetProvider {
    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        for (int id : ids) {
            RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_jarvis);
            Intent intent = new Intent(context, MainActivity.class)
                    .putExtra(MainActivity.EXTRA_OPEN_PILOT, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pending = PendingIntent.getActivity(context, 22, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            views.setOnClickPendingIntent(R.id.widget_root, pending);
            views.setTextViewText(R.id.widget_status,
                    PilotSessionService.running ? "Pilot session on" : "Tap to open Ultron Pilot");
            manager.updateAppWidget(id, views);
        }
    }
}
