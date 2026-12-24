package dev.widgetlab.dashboard;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.SizeF;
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
    private final WidgetScaleSlider slider;
    private final Button smaller;
    private final Button larger;
    private final TextView previewStatus;
    private int contentScale = WidgetLayoutState.DEFAULT_CONTENT_SCALE;
    private int zoom = WidgetLayoutState.DEFAULT_ZOOM;
    private String previewHint = "";
    private boolean previewUnavailable;
    private boolean motionSupported;
    private boolean layeredMotion;
    private int widgetId;
    private int limit = 100;
    private WidgetRenderSize measured;
    private Runnable redraw;
    private final Runnable changed = () -> {
        if (isAttachedToWindow() && redraw != null && isShown()) redraw.run();
    };
    private final WidgetHostSession.Listener providerUpdates = (id, removed) -> {
        if (widgetId != id) return;
        measured = null;
        removeCallbacks(changed);
        postOnAnimation(changed);
    };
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

        slider = new WidgetScaleSlider(context);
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
        previewUnavailable = true;
        limit = 100;
        measured = null;
        showActiveScale();
    }

    int contentPercent() {
        return contentScale;
    }

    int zoomPercent() {
        return Math.min(zoom, limit);
    }

    int zoomForSave() {
        return previewUnavailable ? zoom : zoomPercent();
    }

    void onProviderChanged(Runnable redraw) {
        this.redraw = redraw;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        try {
            WidgetHostSession.get(getContext()).subscribe(providerUpdates);
        } catch (RuntimeException unavailable) {
            android.util.Log.w("GetPage", "zoom_refresh_unavailable");
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(changed);
        WidgetHostSession.get(getContext()).unsubscribe(providerUpdates);
        super.onDetachedFromWindow();
    }

    // Only the selected widget is probed. Zoom motion itself does not invalidate
    // the limit. Content scale, slot geometry and a fresh provider delivery do.
    void measureLimit(int id, SizeF display) {
        WidgetRenderSize probe = new WidgetRenderSize(display, contentScale, WidgetLayoutState.MAX_ZOOM);
        if (widgetId == id && probe.matches(measured)) return;
        widgetId = id;
        int result = GridEditorView.maximumZoom(getContext(), id, probe);
        if (result > 0) {
            try {
                LiveWidgetView host = WidgetHostSession.get(getContext()).viewFor(id,
                        android.appwidget.AppWidgetManager.getInstance(getContext()).getAppWidgetInfo(id));
                WidgetMotion motion = host == null ? null : host.motion();
                motionSupported = motion != null;
                layeredMotion = motion != null && motion.hasLayers();
            } catch (RuntimeException unavailable) {
                motionSupported = false;
            }
        } else motionSupported = false;
        measured = result > 0 ? probe : null;
        previewUnavailable = result <= 0;
        limit = Math.max(100, Math.min(WidgetLayoutState.MAX_ZOOM, result));
        showActiveScale();
    }

    boolean zoomSelected() {
        return modes.getCheckedRadioButtonId() == zoomMode.getId();
    }

    void setZoomSelected(boolean selected) {
        modes.check(selected ? zoomMode.getId() : contentMode.getId());
    }

    void setPreviewHint(String hint) {
        previewHint = hint;
        updatePreviewStatus();
    }

    void setPreviewStatus(int percent) {
        if (percent <= 0) {
            previewUnavailable = true;
            measured = null;
        } else if (measured != null) {
            previewUnavailable = false;
            // A delivery may have changed the actual layout between probe and draw.
            if (percent < zoomPercent() && zoomPercent() > 100) {
                limit = Math.max(100, percent);
                measured = null;
            }
        }
        showActiveScale();
    }

    private void updatePreviewStatus() {
        String status = previewHint;
        if (previewUnavailable) status = "미리보기 대기 중";
        else if (motionSupported) {
            boolean plays = layeredMotion ? zoomPercent() <= 100 : contentScale == 100 && zoomPercent() == 100;
            status = (zoomSelected() ? "최대 " + limit + "%  ·  " : "")
                    + (plays ? "모션 지원" : layeredMotion ? "화면 배율 100% 이하에서 모션 재생" : "두 설정 모두 100%에서 모션 재생");
        } else if (zoomSelected()) {
            status = "최대 " + limit + "%" + (zoomPercent() == 100 ? "" : "  ·  다시 누르면 100%");
        } else if (contentScale != 100) status = "선택한 버튼을 다시 누르면 100%";
        previewStatus.setText(status);
        previewStatus.setVisibility(status.isEmpty() ? GONE : VISIBLE);
    }

    private void showActiveScale() {
        boolean zoomActive = zoomSelected();
        int maximum = zoomActive ? limit : WidgetLayoutState.MAX_CONTENT_SCALE;
        slider.range(minimum(), maximum, zoomActive ? WidgetLayoutState.MAX_ZOOM : maximum);
        slider.setProgress(zoomActive ? zoomPercent() : contentScale);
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
        int percent = slider.getProgress();
        if (zoomSelected()) zoom = percent;
        else contentScale = percent;
        updateLabels();
        updatePreviewStatus();
        if (listener != null) listener.onChange(contentScale, zoom);
    }

    private void updateLabels() {
        contentMode.setText(getContext().getString(R.string.scale_percentage, CONTENT_SCALE, contentScale));
        zoomMode.setText(getContext().getString(R.string.scale_percentage, SCREEN_ZOOM, zoomPercent()));
        resetHint(contentMode, contentScale);
        resetHint(zoomMode, zoomPercent());
        slider.setStateDescription(slider.getProgress() + "%, 최대 " + slider.getMax() + "%");
        boolean ready = !zoomSelected() || !previewUnavailable;
        slider.setEnabled(ready);
        smaller.setEnabled(ready && slider.getProgress() > slider.getMin());
        larger.setEnabled(ready && slider.getProgress() < slider.getMax());
    }

    private int minimum() {
        return zoomSelected() ? WidgetLayoutState.MIN_ZOOM : WidgetLayoutState.MIN_CONTENT_SCALE;
    }

    private RadioButton modeButton() {
        RadioButton button = new RadioButton(getContext()) {
            @Override public void toggle() {
                if (!isChecked()) {
                    super.toggle();
                } else if (slider.getProgress() != 100) {
                    slider.setProgress(100);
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
