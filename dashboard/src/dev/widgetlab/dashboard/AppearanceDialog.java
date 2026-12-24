package dev.widgetlab.dashboard;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Locale;
import java.util.function.Predicate;

final class AppearanceDialog {
    private final Activity activity;
    private final WidgetLayoutState original;
    private final Predicate<WidgetLayoutState> save;
    private int columns;
    private EditText hex;
    private SeekBar gap;
    private TextView gapValue;
    private SeekBar opacity;
    private TextView percent;
    private TextView count;
    private Sample sample;
    private TextView error;
    private Button minus;
    private Button plus;
    private final Button[] swatches = new Button[4];
    private static final int[] COLORS = {0x001B2636, 0xD91B2636, 0xD9FFFFFF, 0xD9CFE4F5};

    AppearanceDialog(Activity activity, WidgetLayoutState original, Predicate<WidgetLayoutState> save) {
        this.activity = activity;
        this.original = original;
        this.save = save;
        columns = original.columns;
    }

    void show() {
        ScrollView scroll = new ScrollView(activity);
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(22), dp(3), dp(22), dp(10));
        form.setFocusableInTouchMode(true);
        scroll.addView(form);
        form.addView(PageUi.heading(activity, "홈 미리보기", 14));
        sample = new Sample(activity);
        sample.setContentDescription("위젯 간격과 배경 미리보기");
        sample.setBackground(PageUi.shape(activity, R.color.canvas, 15, 0));
        sample.setClipToOutline(true);
        LinearLayout.LayoutParams previewSize = new LinearLayout.LayoutParams(-1, dp(76));
        previewSize.topMargin = dp(7);
        previewSize.bottomMargin = dp(16);
        form.addView(sample, previewSize);

        form.addView(PageUi.heading(activity, "배치", 16));
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        count = label("", 15);
        row.addView(count, new LinearLayout.LayoutParams(0, -2, 1));
        minus = button("−", "열 줄이기", () -> setColumns(columns - 1));
        plus = button("+", "열 늘리기", () -> setColumns(columns + 1));
        LinearLayout.LayoutParams fewer = new LinearLayout.LayoutParams(dp(48), dp(48));
        fewer.setMarginEnd(dp(6));
        row.addView(minus, fewer);
        row.addView(plus, new LinearLayout.LayoutParams(dp(48), dp(48)));
        form.addView(row);
        form.addView(PageUi.text(activity, "열을 줄이면 겹치는 위젯은 아래로 이동합니다.", 12, false, R.color.muted));

        gapValue = label("", 14);
        LinearLayout.LayoutParams gapLabel = new LinearLayout.LayoutParams(-1, -2);
        gapLabel.topMargin = dp(10);
        form.addView(gapValue, gapLabel);
        gap = new SeekBar(activity);
        gap.setId(View.generateViewId());
        gapValue.setLabelFor(gap.getId());
        gap.setContentDescription("위젯 간격");
        gap.setMinHeight(dp(48));
        gap.setMax(WidgetLayoutState.MAX_GAP_DP);
        gap.setProgress(original.gapDp);
        form.addView(gap);
        TextView background = PageUi.heading(activity, "배경", 16);
        LinearLayout.LayoutParams startsBackground = new LinearLayout.LayoutParams(-1, -2);
        startsBackground.topMargin = dp(8);
        form.addView(background, startsBackground);
        LinearLayout palette = new LinearLayout(activity);
        String[] names = {"투명", "어두운색", "흰색", "푸른색"};
        for (int i = 0; i < COLORS.length; i++) {
            int color = COLORS[i];
            Button swatch = button(names[i], names[i], () -> {
                hex.setText(colorText(color));
                opacity.setProgress(Math.round(Color.alpha(color) * 100f / 255f));
            });
            swatch.setTextSize(12);
            swatch.setPaddingRelative(dp(2), dp(8), dp(2), dp(6));
            Drawable colorMark = new ColorMark(color);
            colorMark.setBounds(0, 0, dp(25), dp(25));
            swatch.setCompoundDrawables(null, colorMark, null, null);
            swatch.setCompoundDrawablePadding(dp(4));
            swatches[i] = swatch;
            LinearLayout.LayoutParams swatchSize = new LinearLayout.LayoutParams(0, -2, 1);
            if (i < COLORS.length - 1) swatchSize.setMarginEnd(dp(5));
            palette.addView(swatch, swatchSize);
        }
        LinearLayout.LayoutParams paletteSize = new LinearLayout.LayoutParams(-1, -2);
        paletteSize.setMargins(0, dp(8), 0, dp(12));
        form.addView(palette, paletteSize);
        TextView hexLabel = label("직접 입력", 14);
        form.addView(hexLabel);
        hex = new EditText(activity);
        hex.setId(View.generateViewId());
        hexLabel.setLabelFor(hex.getId());
        hex.setContentDescription("배경색 HEX");
        hex.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        hex.setSingleLine(true);
        hex.setText(colorText(original.background));
        hex.setHint("#1B2636");
        PageUi.input(activity, hex);
        LinearLayout.LayoutParams colorSize = new LinearLayout.LayoutParams(-1, -2);
        colorSize.setMargins(0, dp(4), 0, dp(10));
        form.addView(hex, colorSize);

        percent = label("", 14);
        form.addView(percent);
        opacity = new SeekBar(activity);
        opacity.setId(View.generateViewId());
        percent.setLabelFor(opacity.getId());
        opacity.setMax(100);
        opacity.setContentDescription("배경 불투명도");
        opacity.setMinHeight(dp(48));
        opacity.setProgress(Math.round(Color.alpha(original.background) * 100f / 255f));
        form.addView(opacity);
        error = label("", 13);
        error.setTextColor(activity.getColor(R.color.danger));
        error.setVisibility(View.GONE);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        form.addView(error);
        setColumns(columns);

        hex.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { updateSample(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        SeekBar.OnSeekBarChangeListener preview = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) { updateSample(); }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        };
        gap.setOnSeekBarChangeListener(preview);
        opacity.setOnSeekBarChangeListener(preview);

        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("격자와 배경").setView(scroll)
                .setNegativeButton("취소", null).setPositiveButton("저장", null).create();
        dialog.setOnShowListener(listener -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            Integer color = readColor();
            if (color == null) {
                showError("# 뒤에 여섯 자리 색상 코드를 넣어 주세요.");
                error.post(() -> scroll.scrollTo(0, form.getHeight()));
                return;
            }
            WidgetLayoutState updated = original.appearance(columns, color, gap.getProgress());
            if (updated == null) {
                showError("이 열 수에는 모든 위젯을 배치할 수 없습니다.");
            } else if (save.test(updated)) {
                dialog.dismiss();
            }
        }));
        dialog.show();
        PageUi.styleDialog(dialog);
        if (dialog.getWindow() != null) dialog.getWindow().setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        form.requestFocus();
    }

    private void setColumns(int columns) {
        this.columns = Math.max(1, Math.min(columns, WidgetLayoutState.MAX_COLUMNS));
        count.setText(activity.getString(R.string.grid_columns, this.columns));
        minus.setEnabled(this.columns > 1);
        plus.setEnabled(this.columns < WidgetLayoutState.MAX_COLUMNS);
        updateSample();
    }

    private void updateSample() {
        if (opacity == null) return;
        String spacing = gap.getProgress() + " dp";
        gapValue.setText(activity.getString(R.string.grid_spacing, spacing));
        gap.setStateDescription(spacing);
        percent.setText(activity.getString(R.string.background_opacity, opacity.getProgress()));
        opacity.setStateDescription(opacity.getProgress() + "%");
        Integer color = readColor();
        if (color != null) {
            sample.background = color;
            error.setVisibility(View.GONE);
        }
        for (int i = 0; i < swatches.length; i++) {
            boolean selected = color != null && (color == COLORS[i]
                    || Color.alpha(color) == 0 && Color.alpha(COLORS[i]) == 0);
            Button swatch = swatches[i];
            if (swatch.isSelected() == selected) continue;
            swatch.setSelected(selected);
            swatch.setStateDescription(selected ? "선택됨" : null);
            swatch.setBackground(PageUi.actionBackground(activity, selected ? R.color.accent_surface : R.color.tile_surface,
                    selected ? R.color.accent : 0, R.color.ink, 12));
        }
        sample.invalidate();
    }

    private void showError(String message) {
        error.setText(message);
        error.setVisibility(View.VISIBLE);
    }

    private Integer readColor() {
        String rgb = hex.getText().toString().trim();
        if (rgb.matches("[0-9A-Fa-f]{6}")) rgb = "#" + rgb;
        if (!rgb.matches("#[0-9A-Fa-f]{6}")) return null;
        int color = Color.parseColor(rgb);
        int alpha = Math.round(opacity.getProgress() * 255f / 100f);
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private static String colorText(int color) {
        return String.format(Locale.ROOT, "#%06X", color & 0x00FFFFFF);
    }

    private Button button(String title, String name, Runnable click) {
        Button button = PageUi.button(activity, title, PageUi.Tone.TONAL, 0);
        button.setContentDescription(name);
        button.setText(title);
        button.setOnClickListener(view -> click.run());
        return button;
    }

    private TextView label(String title, float size) {
        return PageUi.text(activity, title, size, false, R.color.ink);
    }

    private int dp(float value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private final class ColorMark extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int color;

        ColorMark(int color) { this.color = color; }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            float r = Math.min(bounds.width(), bounds.height()) / 2f - dp(1);
            float x = bounds.exactCenterX();
            float y = bounds.exactCenterY();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.alpha(color) == 0 ? activity.getColor(R.color.white) : color | 0xFF000000);
            canvas.drawCircle(x, y, r, paint);
            if (Color.alpha(color) == 0) {
                Path circle = new Path();
                circle.addCircle(x, y, r, Path.Direction.CW);
                canvas.save();
                canvas.clipPath(circle);
                paint.setColor(activity.getColor(R.color.line));
                canvas.drawRect(x - r, y - r, x, y, paint);
                canvas.drawRect(x, y, x + r, y + r, paint);
                canvas.restore();
            }
            paint.setColor(activity.getColor(R.color.muted));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            canvas.drawCircle(x, y, r, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private final class Sample extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int surface;
        private final int outline;
        int background;

        Sample(Activity context) {
            super(context);
            surface = context.getColor(R.color.tile_surface);
            outline = context.getColor(R.color.line);
        }

        private GridGeometry grid;

        @Override
        protected void onDraw(Canvas canvas) {
            int square = dp(12);
            for (int y = 0; y < getHeight(); y += square) {
                for (int x = 0; x < getWidth(); x += square) {
                    paint.setColor((x / square + y / square) % 2 == 0 ? 0xFFC4CFDB : 0xFFE4EAF1);
                    canvas.drawRect(x, y, x + square, y + square, paint);
                }
            }
            canvas.drawColor(background);
            grid = GridGeometry.reuse(grid, getWidth(), columns, dp(gap.getProgress()));
            float cardHeight = (getHeight() - grid.gap) / 2f;
            float radius = Math.min(dp(7), Math.min(grid.span(1), cardHeight) / 2f);
            for (int column = 0; column < columns; column++) {
                float left = grid.start(column);
                float right = left + grid.span(1);
                drawCard(canvas, left, 0, right, cardHeight, radius);
                drawCard(canvas, left, cardHeight + grid.gap, right, getHeight(), radius);
            }
        }

        private void drawCard(Canvas canvas, float left, float top, float right, float bottom, float radius) {
            paint.setColor(surface);
            canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint);
            paint.setColor(outline);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1f);
            canvas.drawRoundRect(left + .5f, top + .5f, right - .5f, bottom - .5f, radius, radius, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }
}

