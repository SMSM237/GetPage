package dev.widgetlab.dashboard;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

final class PageUi {
    enum Tone { PRIMARY, TONAL, TEXT, DANGER }

    private PageUi() {}

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static TextView text(Context context, CharSequence title, float size, boolean bold, int color) {
        TextView view = new TextView(context);
        view.setText(title);
        view.setTextSize(size);
        view.setTextColor(context.getColor(color));
        view.setTypeface(context.getResources().getFont(bold ? R.font.wanted_bold : R.font.wanted_regular));
        return view;
    }

    static TextView heading(Context context, String title, float size) {
        TextView view = text(context, title, size, true, R.color.ink);
        view.setAccessibilityHeading(true);
        return view;
    }

    static GradientDrawable shape(Context context, int fill, float radius, int line) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill == 0 ? Color.TRANSPARENT : context.getColor(fill));
        shape.setCornerRadius(dp(context, radius));
        if (line != 0) shape.setStroke(dp(context, 1), context.getColor(line));
        return shape;
    }

    static Drawable actionBackground(Context context, int fill, int outline, int ink, float radius) {
        StateListDrawable state = new StateListDrawable();
        state.addState(new int[]{-android.R.attr.state_enabled},
                shape(context, fill == R.color.accent ? R.color.tile_surface : fill, radius, outline));
        state.addState(new int[]{android.R.attr.state_focused},
                shape(context, fill, radius, fill == R.color.accent ? R.color.on_accent : R.color.accent));
        state.addState(new int[]{}, shape(context, fill, radius, outline));
        int ripple = (context.getColor(ink) & 0x00FFFFFF) | 0x22000000;
        return new RippleDrawable(ColorStateList.valueOf(ripple), state, shape(context, R.color.white, radius, 0));
    }

    static ColorStateList actionTint(Context context, int color) {
        return new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                new int[]{context.getColor(R.color.disabled_ink), context.getColor(color)});
    }

    static Button button(Context context, String text, Tone tone, int icon) {
        Button view = new Button(context, null, android.R.attr.borderlessButtonStyle);
        view.setText(text);
        view.setTypeface(context.getResources().getFont(R.font.wanted_bold));
        view.setTextSize(14);
        view.setAllCaps(false);
        view.setMinWidth(dp(context, 48));
        view.setMinimumWidth(dp(context, 48));
        view.setMinHeight(dp(context, 48));
        view.setMinimumHeight(dp(context, 48));
        view.setPaddingRelative(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8));
        view.setGravity(Gravity.CENTER);
        view.setStateListAnimator(null);
        int fill = tone == Tone.PRIMARY ? R.color.accent : tone == Tone.TONAL ? R.color.tile_surface : 0;
        int ink = tone == Tone.PRIMARY ? R.color.on_accent : tone == Tone.DANGER ? R.color.danger
                : tone == Tone.TONAL ? R.color.ink : R.color.accent;
        view.setBackground(actionBackground(context, fill, 0, ink, 14));
        view.setTextColor(actionTint(context, ink));
        if (icon != 0) {
            view.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            Drawable mark = context.getDrawable(icon).mutate();
            int size = dp(context, 18);
            mark.setBounds(0, 0, size, size);
            view.setCompoundDrawablesRelative(mark, null, null, null);
            view.setCompoundDrawableTintList(actionTint(context, ink));
            view.setCompoundDrawablePadding(dp(context, 6));
        }
        return view;
    }

    static ImageButton iconButton(Context context, int icon, String label, boolean tonal) {
        ImageButton view = new ImageButton(context);
        view.setImageResource(icon);
        view.setImageTintList(actionTint(context, R.color.ink));
        view.setScaleType(ImageView.ScaleType.CENTER);
        view.setBackground(actionBackground(context, tonal ? R.color.tile_surface : 0, 0, R.color.ink, 14));
        view.setContentDescription(label);
        view.setTooltipText(label);
        view.setMinimumWidth(dp(context, 48));
        view.setMinimumHeight(dp(context, 48));
        return view;
    }

    static void input(Context context, EditText view) {
        view.setTypeface(context.getResources().getFont(R.font.wanted_regular));
        view.setTextColor(context.getColor(R.color.ink));
        view.setHintTextColor(context.getColor(R.color.muted));
        view.setTextSize(16);
        view.setMinHeight(dp(context, 48));
        view.setPaddingRelative(dp(context, 12), dp(context, 9), dp(context, 12), dp(context, 9));
        StateListDrawable state = new StateListDrawable();
        state.addState(new int[]{android.R.attr.state_focused}, shape(context, R.color.white, 12, R.color.accent));
        state.addState(new int[]{}, shape(context, R.color.white, 12, R.color.line));
        view.setBackground(state);
    }

    static View divider(Context context) {
        View divider = new View(context);
        divider.setBackgroundColor(context.getColor(R.color.line));
        divider.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(context, 1)));
        return divider;
    }

    static void styleDialog(AlertDialog dialog) {
        Window window = dialog.getWindow();
        if (window == null) return;
        Context context = dialog.getContext();
        Rect bounds = context.getSystemService(WindowManager.class).getCurrentWindowMetrics().getBounds();
        window.setBackgroundDrawable(new InsetDrawable(shape(context, R.color.white, 25, 0),
                dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12)));
        window.setLayout(Math.min(bounds.width(), dp(context, 476)), WindowManager.LayoutParams.WRAP_CONTENT);
        window.setDimAmount(.44f);
        for (int which : new int[]{AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_POSITIVE}) {
            Button button = dialog.getButton(which);
            if (button == null || button.getVisibility() != View.VISIBLE) continue;
            button.setAllCaps(false);
            button.setTypeface(context.getResources().getFont(R.font.wanted_bold));
            button.setMinHeight(dp(context, 48));
            button.setTextColor(context.getColor(R.color.accent));
            button.setBackground(actionBackground(context, which == AlertDialog.BUTTON_POSITIVE
                    ? R.color.accent_surface : 0, 0, R.color.accent, 12));
        }
    }
}
