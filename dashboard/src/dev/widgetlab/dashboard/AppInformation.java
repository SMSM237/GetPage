package dev.widgetlab.dashboard;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

final class AppInformation {
    private AppInformation() {}

    static void show(Activity activity) {
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        int inset = PageUi.dp(activity, 20);
        column.setPadding(inset, inset / 2, inset, inset / 2);
        String version = "";
        try {
            version = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException ignored) {}
        column.addView(PageUi.heading(activity, "GetPage " + version + "  ·  SMSM", 16));
        String policy = asset(activity, "privacy-ko.txt");
        TextView text = PageUi.text(activity, policy, 14, false, R.color.ink);
        text.setTextIsSelectable(true);
        text.setLineSpacing(PageUi.dp(activity, 3), 1f);
        text.setPadding(0, inset, 0, inset);
        column.addView(text);
        license(activity, column, "GetPage · MIT", "GetPage-LICENSE.txt");
        license(activity, column, "Wanted Sans · OFL 1.1", "WantedSans-OFL.txt");
        showDialog(activity, "개인정보 및 라이선스", column);
    }

    private static String asset(Activity activity, String name) {
        StringBuilder text = new StringBuilder();
        try (BufferedReader input = new BufferedReader(new InputStreamReader(
                activity.getAssets().open(name), StandardCharsets.UTF_8))) {
            String line;
            while ((line = input.readLine()) != null) text.append(line).append('\n');
            return text.toString().trim();
        } catch (IOException missing) {
            return "문서를 열 수 없습니다.";
        }
    }

    private static void license(Activity activity, LinearLayout column, String name, String file) {
        android.widget.Button button = PageUi.button(activity, name, PageUi.Tone.TEXT, 0);
        button.setOnClickListener(v -> {
            TextView body = PageUi.text(activity, asset(activity, file), 14, false, R.color.ink);
            int inset = PageUi.dp(activity, 20);
            body.setPadding(inset, inset / 2, inset, inset / 2);
            body.setTextIsSelectable(true);
            showDialog(activity, name, body);
        });
        column.addView(button);
    }

    private static void showDialog(Activity activity, String title, android.view.View body) {
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(title).setView(scroll)
                .setNegativeButton("닫기", null).show();
        PageUi.styleDialog(dialog);
    }
}
