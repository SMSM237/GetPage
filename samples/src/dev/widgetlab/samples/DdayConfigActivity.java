package dev.widgetlab.samples;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class DdayConfigActivity extends Activity {
    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        int id = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0);
        Intent result = new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        setResult(RESULT_CANCELED, result);
        if (!DdayWidget.owns(this, id)) {
            finish();
            return;
        }
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(20 * getResources().getDisplayMetrics().density);
        body.setPadding(padding, padding, padding, padding);
        TextView title = new TextView(this);
        title.setText("Choose an existing test event");
        body.addView(title);
        for (String event : new String[]{"Project Alpha", "Project Beta"}) {
            Button choice = new Button(this);
            choice.setAllCaps(false);
            choice.setText(event);
            choice.setOnClickListener(view -> {
                DdayWidget.choose(this, id, event);
                setResult(RESULT_OK, result);
                finish();
            });
            body.addView(choice);
        }
        setContentView(body);
    }
}
