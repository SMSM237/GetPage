package dev.widgetlab.samples;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.widget.RemoteViews;

/** Sends one layout per update. No scheduled refresh, background task or frame generation. */
public final class MotionWidget extends AppWidgetProvider {
    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        for (int id : ids) {
            RemoteViews widget = new RemoteViews(context.getPackageName(), R.layout.motion);
            widget.setChronometer(R.id.timer, SystemClock.elapsedRealtime(), null, true);
            Intent restart = new Intent(context, MotionWidget.class)
                    .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, new int[] {id});
            widget.setContentDescription(R.id.restart, "Restart timer");
            widget.setOnClickPendingIntent(R.id.restart, PendingIntent.getBroadcast(context, id, restart,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            manager.updateAppWidget(id, widget);
        }
    }
}
