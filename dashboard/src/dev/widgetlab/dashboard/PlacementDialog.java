package dev.widgetlab.dashboard;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.function.Predicate;

final class PlacementDialog {
    private PlacementDialog() {}

    static void show(Activity activity, String name, WidgetLayoutState layout, WidgetLayoutState.Slot original,
                     boolean editScales, String confirm, Predicate<WidgetLayoutState> save) {
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(activity, 22), dp(activity, 4), dp(activity, 22), dp(activity, 10));
        form.setFocusableInTouchMode(true);
        form.addView(PageUi.heading(activity, "위치", 16));
        LinearLayout position = new LinearLayout(activity);
        EditText column = number(activity, position, "시작 열", original.x + 1);
        EditText row = number(activity, position, "시작 행", original.y + 1);
        form.addView(position);
        TextView dimensions = PageUi.heading(activity, "크기", 16);
        LinearLayout.LayoutParams section = new LinearLayout.LayoutParams(-1, -2);
        section.topMargin = dp(activity, 10);
        form.addView(dimensions, section);
        LinearLayout span = new LinearLayout(activity);
        EditText width = number(activity, span, "가로 칸", original.width);
        EditText height = number(activity, span, "세로 칸", original.height);
        form.addView(span);
        WidgetScaleControl scale = editScales ? new WidgetScaleControl(activity) : null;
        if (scale != null) {
            scale.setScales(original.contentScale, original.zoom);
            LinearLayout.LayoutParams controls = new LinearLayout.LayoutParams(-1, -2);
            controls.topMargin = dp(activity, 12);
            form.addView(scale, controls);
        }
        TextView error = caption(activity, "", R.color.danger);
        error.setVisibility(View.GONE);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        form.addView(error);
        TextView behavior = caption(activity, "겹치는 위젯은 아래로 이동합니다.", R.color.muted);
        behavior.setPadding(0, dp(activity, 8), 0, 0);
        form.addView(behavior);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(form);
        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(name).setView(scroll).setNegativeButton("취소", null)
                .setPositiveButton(confirm, null);
        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(listener -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                int x = number(column);
                int y = number(row);
                WidgetLayoutState.Slot slot = new WidgetLayoutState.Slot(original.id,
                        x - 1, y - 1, number(width), number(height),
                        scale == null ? original.contentScale : scale.contentPercent(),
                        scale == null ? original.zoom : scale.zoomPercent());
                if (x <= 0 || y <= 0 || !slot.fits(layout.columns)) {
                    showError(error, scroll, form, "열과 행의 범위, 가로와 세로 칸 수를 확인해 주세요.");
                } else {
                    WidgetLayoutState placed = layout.place(slot);
                    if (placed == null) {
                        showError(error, scroll, form, "아래로 옮길 공간이 부족합니다.");
                    } else if (save.test(placed)) {
                        dialog.dismiss();
                    }
                }
            } catch (NumberFormatException invalid) {
                showError(error, scroll, form, "빈 칸 없이 숫자를 입력해 주세요.");
            }
        }));
        dialog.show();
        PageUi.styleDialog(dialog);
        if (dialog.getWindow() != null) dialog.getWindow().setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        form.requestFocus();
    }

    private static void showError(TextView error, ScrollView scroll, View form, String message) {
        error.setText(message);
        error.setVisibility(View.VISIBLE);
        error.post(() -> scroll.scrollTo(0, form.getHeight()));
    }

    private static EditText number(Activity activity, LinearLayout pair, String label, int value) {
        LinearLayout field = new LinearLayout(activity);
        field.setOrientation(LinearLayout.VERTICAL);
        EditText input = new EditText(activity);
        input.setId(View.generateViewId());
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(Integer.toString(value));
        input.setContentDescription(label);
        input.setSelectAllOnFocus(true);
        PageUi.input(activity, input);
        TextView caption = caption(activity, label, R.color.muted);
        caption.setLabelFor(input.getId());
        field.addView(caption);
        LinearLayout.LayoutParams inputBox = new LinearLayout.LayoutParams(-1, -2);
        inputBox.topMargin = dp(activity, 4);
        field.addView(input, inputBox);
        LinearLayout.LayoutParams fieldBox = new LinearLayout.LayoutParams(0, -2, 1);
        if (pair.getChildCount() == 0) fieldBox.setMarginEnd(dp(activity, 10));
        pair.addView(field, fieldBox);
        return input;
    }

    private static TextView caption(Activity activity, String label, int color) {
        return PageUi.text(activity, label, 13, false, color);
    }

    private static int number(EditText input) {
        return Integer.parseInt(input.getText().toString().trim());
    }

    private static int dp(Activity activity, float value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
