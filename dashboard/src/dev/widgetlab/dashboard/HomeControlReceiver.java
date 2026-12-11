package dev.widgetlab.dashboard;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

public final class HomeControlReceiver extends BroadcastReceiver {
    private static final String ACTION = "dev.widgetlab.dashboard.SCROLL_HOME_TOP";

    static PendingIntent top(Context context, int id) {
        Intent intent = new Intent(context, HomeControlReceiver.class).setAction(ACTION)
                .setData(Uri.fromParts("widgetlab-home", Integer.toString(id), null))
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        return PendingIntent.getBroadcast(context, 0, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!ACTION.equals(intent.getAction())) return;
        int id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0);
        for (int boundId : HomePublisher.homeIds(context)) {
            if (boundId != id) continue;
            HomeSyncService.scrollHomeToTop(id);
            return;
        }
    }
}

