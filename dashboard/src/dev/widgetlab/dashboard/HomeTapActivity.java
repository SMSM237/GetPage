package dev.widgetlab.dashboard;

import android.app.Activity;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.content.Intent;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

import java.util.List;

public final class HomeTapActivity extends Activity {
    private static final String ACTION = "dev.widgetlab.dashboard.TAP_WIDGET";
    private static final String SLOT = "slot";
    private static final String CONTROL = "control";
    private static final String WIDTH = "width";

    static PendingIntent template(Context context) {
        Intent intent = new Intent(context, HomeTapActivity.class).setAction(ACTION)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION
                        | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
        return PendingIntent.getActivity(context, 2, intent,
                PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static Intent fillIn(int slot, float width, String control) {
        return new Intent().putExtra(SLOT, slot).putExtra(WIDTH, width).putExtra(CONTROL, control);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            Intent intent = getIntent();
            if (!ACTION.equals(intent.getAction())) return;
            int id = intent.getIntExtra(SLOT, 0);
            if (WidgetLayoutState.read(this).find(id) == null) return;
            String control = intent.getStringExtra(CONTROL);
            if (control != null) {
                if (!HomeSyncService.runHomeControl(id, intent.getFloatExtra(WIDTH, 0), control)) {
                    Toast.makeText(this, "위젯 화면을 갱신 중입니다. 잠시 뒤 다시 눌러 주세요.",
                            Toast.LENGTH_SHORT).show();
                }
            } else {
                openProvider(id);
            }
        } catch (RuntimeException error) {
            Log.w("WidgetLab", "home_tile_tap_failed", error);
            Toast.makeText(this, "위젯을 열지 못했습니다.", Toast.LENGTH_SHORT).show();
        } finally {
            finish();
        }
    }

    private void openProvider(int id) {
        AppWidgetProviderInfo info = AppWidgetManager.getInstance(this).getAppWidgetInfo(id);
        if (info == null) return;
        String name = info.provider.getPackageName();
        LauncherApps launcher = getSystemService(LauncherApps.class);
        List<LauncherActivityInfo> activities = launcher.getActivityList(name, info.getProfile());
        if (activities.isEmpty()) {
            Toast.makeText(this, "이 위젯에 연결된 앱 화면이 없습니다.", Toast.LENGTH_SHORT).show();
            return;
        }
        launcher.startMainActivity(activities.get(0).getComponentName(), info.getProfile(), null, null);
        Log.i("WidgetLab", "home_provider_opened id=" + id + " package=" + name);
    }
}

