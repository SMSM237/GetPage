package dev.widgetlab.dashboard;

import android.content.Context;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

@android.annotation.SuppressLint("ViewConstructor") // Programmatic view with required action callbacks.
final class WidgetActions extends LinearLayout {
    private final TextView name;
    private final TextView dimensions;
    private final Button settings;

    WidgetActions(Context context, Runnable adjust, Runnable configure, Runnable remove, Runnable clear) {
        super(context);
        setOrientation(VERTICAL);
        setAccessibilityPaneTitle("선택한 위젯 도구");
        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout identity = new LinearLayout(context);
        identity.setOrientation(VERTICAL);
        name = PageUi.heading(context, "", 16);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        identity.addView(name);
        dimensions = PageUi.text(context, "", 12, false, R.color.muted);
        identity.addView(dimensions);
        header.addView(identity, new LayoutParams(0, -2, 1));
        View close = PageUi.iconButton(context, R.drawable.ui_close, "위젯 선택 해제", false);
        close.setOnClickListener(view -> clear.run());
        header.addView(close, new LayoutParams(dp(48), dp(48)));
        addView(header);

        LinearLayout row = new LinearLayout(context);
        row.addView(button("배치", "선택한 위젯 위치와 크기 조정", R.drawable.ui_position, false, adjust), actionSize());
        settings = button("앱 설정", "선택한 위젯 앱 설정", R.drawable.ui_settings, false, configure);
        row.addView(settings, actionSize());
        row.addView(button("삭제", "선택한 위젯 삭제", R.drawable.ui_delete, true, remove), new LayoutParams(0, -2, 1));
        addView(row, new LayoutParams(-1, -2));
    }

    void showWidget(String label, int width, int height, boolean canConfigure) {
        name.setText(label);
        dimensions.setText(getContext().getString(R.string.widget_dimensions, width, height));
        settings.setVisibility(canConfigure ? VISIBLE : GONE);
        setVisibility(VISIBLE);
    }

    private LayoutParams actionSize() {
        LayoutParams item = new LayoutParams(0, -2, 1);
        item.setMarginEnd(dp(6));
        return item;
    }

    private Button button(String title, String description, int icon, boolean dangerous, Runnable action) {
        Button button = PageUi.button(getContext(), title, dangerous ? PageUi.Tone.DANGER : PageUi.Tone.TONAL, icon);
        button.setPaddingRelative(dp(7), dp(8), dp(7), dp(8));
        button.setContentDescription(description);
        button.setTooltipText(description);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private int dp(float value) {
        return PageUi.dp(getContext(), value);
    }
}
