package dev.widgetlab.samples;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class TestActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(20 * getResources().getDisplayMetrics().density);
        body.setPadding(padding, padding, padding, padding);
        TextView title = new TextView(this);
        title.setTextSize(18);
        body.addView(title);
        setContentView(body);

        if (AppWidgetManager.ACTION_APPWIDGET_CONFIGURE.equals(getIntent().getAction())) {
            int id = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0);
            Intent result = new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
            setResult(RESULT_CANCELED, result);
            if (!TestWeather.owns(this, id)) {
                finish();
                return;
            }
            title.setText("Configure test weather");
            addButton(body, "Use Celsius", () -> accept(id, false, result));
            addButton(body, "Use Fahrenheit", () -> accept(id, true, result));
            addButton(body, "Cancel configuration", this::finish);
            return;
        }

        title.setText("Synthetic weather widget for update and touch tests.");
        Context app = getApplicationContext();
        addButton(body, "Advance in 6 seconds", () -> {
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                for (int id : TestWeather.ids(app)) {
                    TestWeather.advance(app, id);
                }
            }, 6_000);
            finish();
        });
        addButton(body, "Close", this::finish);
    }

    private void accept(int id, boolean fahrenheit, Intent result) {
        TestWeather.configure(this, id, fahrenheit);
        setResult(RESULT_OK, result);
        finish();
    }

    private void addButton(LinearLayout layout, String caption, Runnable action) {
        Button button = new Button(this);
        button.setText(caption);
        button.setAllCaps(false);
        button.setOnClickListener(view -> action.run());
        layout.addView(button);
    }
}
