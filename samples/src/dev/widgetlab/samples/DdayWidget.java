package dev.widgetlab.samples;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.widget.RemoteViews;

public final class DdayWidget extends AppWidgetProvider {
    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        for (int id : ids) render(context, id);
    }

    @Override
    public void onDeleted(Context context, int[] ids) {
        SharedPreferences.Editor editor = selections(context).edit();
        for (int id : ids) editor.remove(Integer.toString(id));
        editor.apply();
    }

    static boolean owns(Context context, int id) {
        AppWidgetProviderInfo info = AppWidgetManager.getInstance(context).getAppWidgetInfo(id);
        return info != null && new ComponentName(context, DdayWidget.class).equals(info.provider);
    }

    static void choose(Context context, int id, String event) {
        selections(context).edit().putString(Integer.toString(id), event).apply();
        render(context, id);
    }

    private static void render(Context context, int id) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.d_day);
        views.setTextViewText(R.id.event_name, selections(context).getString(Integer.toString(id), "Start"));
        Intent open = new Intent(context, DdayConfigActivity.class)
                .setAction(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        views.setOnClickPendingIntent(R.id.whole_dday, PendingIntent.getActivity(context, id, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        AppWidgetManager.getInstance(context).updateAppWidget(id, views);
    }

    private static SharedPreferences selections(Context context) {
        return context.getSharedPreferences("test_event_selections", Context.MODE_PRIVATE);
    }
}
