package dev.widgetlab.dashboard;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.TextView;

final class WidgetScaleControl extends LinearLayout {
    private static final String CONTENT_SCALE = "내용 크기";
    private static final String SCREEN_ZOOM = "화면 배율";

    interface Listener {
        void onChange(int contentScale, int zoom);
    }

    private final RadioGroup modes;
    private final RadioButton contentMode;
    private final RadioButton zoomMode;
    private final SeekBar slider;
    private final Button smaller;
    private final Button larger;
    private final TextView previewStatus;
    private int contentScale = WidgetLayoutState.DEFAULT_CONTENT_SCALE;
    private int zoom = WidgetLayoutState.DEFAULT_ZOOM;
    private boolean previewUnavailable;
    private boolean noZoomRoom;
    private Listener listener;

    WidgetScaleControl(Context context) {
        super(context);
        setOrientation(VERTICAL);
        modes = new RadioGroup(context);
        modes.setOrientation(HORIZONTAL);
        contentMode = modeButton();
        zoomMode = modeButton();
        RadioGroup.LayoutParams first = new RadioGroup.LayoutParams(0, -2, 1);
        first.setMarginEnd(dp(6));
        modes.addView(contentMode, first);
        modes.addView(zoomMode, new RadioGroup.LayoutParams(0, -2, 1));
        modes.check(contentMode.getId());
        addView(modes, new LayoutParams(-1, -2));

        slider = new SeekBar(context);
        slider.setId(View.generateViewId());
        int touchSize = dp(48);
        slider.setMinHeight(touchSize);
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(6), 0, 0);
        smaller = stepButton("−", -1);
        larger = stepButton("+", 1);
        row.addView(smaller, new LayoutParams(touchSize, touchSize));
        row.addView(slider, new LayoutParams(0, -2, 1));
        row.addView(larger, new LayoutParams(touchSize, touchSize));
        addView(row, new LayoutParams(-1, -2));

        previewStatus = PageUi.text(context, "", 12, false, R.color.muted);
        previewStatus.setPadding(dp(3), dp(4), dp(3), 0);
        previewStatus.setVisibility(GONE);
        addView(previewStatus, new LayoutParams(-1, -2));

        modes.setOnCheckedChangeListener((group, checkedId) -> showActiveScale());
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) applySliderValue();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        showActiveScale();
    }

    void onScalesChanged(Listener listener) {
        this.listener = listener;
    }

    void setScales(int contentScale, int zoom) {
        this.contentScale = contentScale;
        this.zoom = zoom;
        setPreviewStatus(false, false);
        showActiveScale();
    }

    int contentPercent() {
        return contentScale;
    }

    int zoomPercent() {
        return zoom;
    }

    boolean zoomSelected() {
        return modes.getCheckedRadioButtonId() == zoomMode.getId();
    }

    void setZoomSelected(boolean selected) {
        modes.check(selected ? zoomMode.getId() : contentMode.getId());
    }

    void setPreviewStatus(boolean unavailable, boolean noRoom) {
        previewUnavailable = unavailable;
        noZoomRoom = noRoom;
        updatePreviewStatus();
    }

    private void updatePreviewStatus() {
        String status = "";
        if (previewUnavailable) status = "미리보기 대기 중";
        else if (zoomSelected() && zoom > 100 && noZoomRoom) status = "이 칸에서 확대할 여백이 없습니다";
        else if ((zoomSelected() ? zoom : contentScale) != 100) status = "선택한 버튼을 다시 누르면 100%";
        previewStatus.setText(status);
        previewStatus.setVisibility(status.isEmpty() ? GONE : VISIBLE);
    }

    private void showActiveScale() {
        boolean zoomActive = zoomSelected();
        int minimum = minimum();
        int maximum = zoomActive ? WidgetLayoutState.MAX_ZOOM : WidgetLayoutState.MAX_CONTENT_SCALE;
        slider.setMax(maximum - minimum);
        slider.setKeyProgressIncrement(1);
        slider.setProgress((zoomActive ? zoom : contentScale) - minimum);
        String label = zoomActive ? SCREEN_ZOOM : CONTENT_SCALE;
        slider.setContentDescription(label);
        smaller.setContentDescription(label + " 1% 줄이기");
        larger.setContentDescription(label + " 1% 늘리기");
        smaller.setTooltipText(smaller.getContentDescription());
        larger.setTooltipText(larger.getContentDescription());
        updateLabels();
        updatePreviewStatus();
    }

    private void applySliderValue() {
        int percent = minimum() + slider.getProgress();
        if (zoomSelected()) zoom = percent;
        else contentScale = percent;
        updateLabels();
        updatePreviewStatus();
        if (listener != null) listener.onChange(contentScale, zoom);
    }

    private void updateLabels() {
        contentMode.setText(CONTENT_SCALE + " " + contentScale + "%");
        zoomMode.setText(SCREEN_ZOOM + " " + zoom + "%");
        resetHint(contentMode, contentScale);
        resetHint(zoomMode, zoom);
        slider.setStateDescription((zoomSelected() ? zoom : contentScale) + "%");
        smaller.setEnabled(slider.getProgress() > 0);
        larger.setEnabled(slider.getProgress() < slider.getMax());
    }

    private int minimum() {
        return zoomSelected() ? WidgetLayoutState.MIN_ZOOM : WidgetLayoutState.MIN_CONTENT_SCALE;
    }

    private RadioButton modeButton() {
        RadioButton button = new RadioButton(getContext()) {
            @Override public void toggle() {
                if (!isChecked()) {
                    super.toggle();
                } else if (slider.getProgress() != 100 - minimum()) {
                    slider.setProgress(100 - minimum());
                    applySliderValue();
                }
            }
        };
        button.setId(View.generateViewId());
        button.setButtonDrawable(null);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(4), dp(4), dp(4), dp(4));
        button.setMinWidth(0);
        button.setMinHeight(dp(48));
        button.setTextSize(14);
        button.setTypeface(getResources().getFont(R.font.wanted_bold));
        int[] checked = {android.R.attr.state_checked};
        int[] normal = {};
        button.setTextColor(new ColorStateList(new int[][]{checked, normal},
                new int[]{getContext().getColor(R.color.accent), getContext().getColor(R.color.ink)}));
        StateListDrawable background = new StateListDrawable();
        background.addState(checked, PageUi.shape(getContext(), R.color.accent_surface, 13, R.color.accent));
        background.addState(new int[]{android.R.attr.state_focused},
                PageUi.shape(getContext(), R.color.tile_surface, 13, R.color.accent));
        background.addState(normal, PageUi.shape(getContext(), R.color.tile_surface, 13, 0));
        int ripple = (getContext().getColor(R.color.accent) & 0x00FFFFFF) | 0x22000000;
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), background, null));
        return button;
    }

    private void resetHint(RadioButton button, int percent) {
        String hint = button.isChecked() && percent != 100 ? "다시 누르면 100%" : null;
        button.setTooltipText(hint);
        button.setStateDescription(hint);
    }

    private Button stepButton(String symbol, int step) {
        Button button = PageUi.button(getContext(), symbol, PageUi.Tone.TONAL, 0);
        button.setTextSize(20);
        button.setPadding(0, 0, 0, 0);
        button.setMinWidth(0);
        button.setOnClickListener(view -> {
            slider.setProgress(slider.getProgress() + step);
            applySliderValue();
        });
        return button;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
