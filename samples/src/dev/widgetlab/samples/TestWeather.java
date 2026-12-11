package dev.widgetlab.samples;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;
import android.widget.RemoteViews;

public final class TestWeather extends AppWidgetProvider {
    private static final String ADVANCE = "dev.widgetlab.samples.ADVANCE";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (ADVANCE.equals(intent.getAction())) {
            int id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0);
            if (owns(context, id)) {
                Log.i("WidgetLabTest", "provider_tap id=" + id);
                advance(context, id);
            }
        } else {
            super.onReceive(context, intent);
        }
    }

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        for (int id : ids) {
            render(context, id);
        }
    }

    @Override
    public void onDeleted(Context context, int[] ids) {
        SharedPreferences.Editor editor = state(context).edit();
        for (int id : ids) {
            editor.remove("count_" + id).remove("unit_" + id);
        }
        editor.apply();
    }

    static int[] ids(Context context) {
        return AppWidgetManager.getInstance(context).getAppWidgetIds(new ComponentName(context, TestWeather.class));
    }

    static boolean owns(Context context, int id) {
        for (int existing : ids(context)) {
            if (existing == id) {
                return true;
            }
        }
        return false;
    }

    static void configure(Context context, int id, boolean fahrenheit) {
        state(context).edit().putBoolean("unit_" + id, fahrenheit).apply();
        render(context, id);
    }

    static void advance(Context context, int id) {
        SharedPreferences state = state(context);
        state.edit().putInt("count_" + id, state.getInt("count_" + id, 0) + 1).apply();
        render(context, id);
    }

    private static void render(Context context, int id) {
        SharedPreferences state = state(context);
        int count = state.getInt("count_" + id, 0);
        boolean fahrenheit = state.getBoolean("unit_" + id, false);
        int celsius = 20 + count % 7;
        int reading = fahrenheit ? Math.round(celsius * 9f / 5f + 32f) : celsius;

        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.counter);
        views.setTextViewText(R.id.sample_reading, "Test weather · " + reading + (fahrenheit ? " °F" : " °C"));
        views.setTextViewText(R.id.sample_count, "Provider updates " + count);
        Intent action = new Intent(context, TestWeather.class).setAction(ADVANCE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        views.setOnClickPendingIntent(R.id.sample_step, PendingIntent.getBroadcast(context, id, action,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        AppWidgetManager.getInstance(context).updateAppWidget(id, views);
        Log.i("WidgetLabTest", "provider_sent id=" + id + " count=" + count);
    }

    private static SharedPreferences state(Context context) {
        return context.getSharedPreferences("test_values", Context.MODE_PRIVATE);
    }
}
