package dev.widgetlab.dashboard;

import android.content.res.Resources;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.CompoundButton;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class WidgetControls {
    private static final int MAX_REGIONS = 56;

    static final class Target {
        final String key;
        final String label;
        final RectF bounds;

        Target(String key, String label, RectF bounds) {
            this.key = key;
            this.label = label;
            this.bounds = bounds;
        }
    }

    private static final class Control {
        final Target target;
        final View view;

        Control(Target target, View view) {
            this.target = target;
            this.view = view;
        }
    }

    static final class Actions {
        final Target primary;
        final List<Target> controls;

        Actions(Target primary, List<Target> controls) {
            this.primary = primary;
            this.controls = controls;
        }
    }

    private WidgetControls() {}

    static Actions capture(LiveWidgetView host, float zoom) {
        Target primary = null;
        List<Target> targets = new ArrayList<>();
        for (Control control : controls(host)) {
            Target original = control.target;
            Target visible = zoom == 1f ? original : zoomedTarget(original, zoom);
            if (visible == null) continue;
            if (original.bounds.width() >= .84f && original.bounds.height() >= .70f) primary = visible;
            else targets.add(visible);
        }
        return new Actions(primary, targets);
    }

    private static Target zoomedTarget(Target target, float zoom) {
        RectF original = target.bounds;
        RectF bounds = new RectF(original.left * zoom, original.top * zoom,
                original.right * zoom, original.bottom * zoom);
        // Mirror the reduced image at the top left of the widget slot.
        return bounds.intersect(0, 0, 1, 1) ? new Target(target.key, target.label, bounds) : null;
    }

    static boolean perform(View target) {
        if (target == null) return false;
        if (!(target instanceof CompoundButton)) return target.performClick();
        CompoundButton button = (CompoundButton) target;
        boolean before = button.isChecked();
        // CompoundButton may return false after sending a successful checked-change response.
        return button.performClick() || button.isChecked() != before;
    }

    static View findCurrent(LiveWidgetView host, String key) {
        if (key == null || key.length() > 250) return null;
        for (Control control : controls(host)) {
            if (key.equals(control.target.key)) return control.view;
        }
        return null;
    }

    private static List<Control> controls(LiveWidgetView host) {
        List<Control> result = new ArrayList<>();
        if (host.hasContent() && host.getWidth() > 0 && host.getHeight() > 0) {
            collect(host, host, "", result);
        }
        return result;
    }

    private static void collect(LiveWidgetView host, View view, String path, List<Control> result) {
        if (view.getVisibility() != View.VISIBLE || !view.isEnabled() || view.getAlpha() < .05f
                || view instanceof AdapterView || result.size() >= MAX_REGIONS || path.length() > 180) return;

        // RemoteViews can attach a checked-change response without an OnClickListener.
        if (view != host && (view.hasOnClickListeners() || (view instanceof CompoundButton && view.isClickable()))) {
            Rect hit = new Rect(0, 0, view.getWidth(), view.getHeight());
            host.offsetDescendantRectToMyCoords(view, hit);
            int width = host.getWidth();
            int height = host.getHeight();
            if (hit.intersect(0, 0, width, height)) {
                String label = label(view);
                RectF bounds = new RectF(hit.left / (float) width, hit.top / (float) height,
                        hit.right / (float) width, hit.bottom / (float) height);
                String key = path + ":" + view.getId() + ":" + view.getClass().getSimpleName();
                result.add(new Control(new Target(key, label.isEmpty() ? "위젯 동작" : label, bounds), view));
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount() && result.size() < MAX_REGIONS; i++) {
                collect(host, group.getChildAt(i), path + "." + i, result);
            }
        }
    }

    private static String label(View view) {
        CharSequence contents = view.getContentDescription();
        if ((contents == null || contents.length() == 0) && view instanceof TextView) {
            contents = ((TextView) view).getText();
        }
        if (contents != null && contents.toString().trim().length() > 0) {
            String value = contents.toString().trim();
            return value.length() > 72 ? value.substring(0, 72) : value;
        }

        String id = entryName(view);
        switch (id) {
            case "previous_month": case "prev_month": case "previous_month_button":
            case "month_previous": case "month_prev": case "go_to_previous_month": case "widgetmonth_prev_month":
                return "이전 달";
            case "next_month": case "next_month_button": case "month_next": case "go_to_next_month":
            case "widgetmonth_next_month":
                return "다음 달";
            case "play_pause": case "playpause": case "play_pause_button": case "button_play_pause":
            case "btn_play_pause": case "play_pause_btn": case "widget_play_pause": case "toggle_playback":
                return "재생·일시정지";
            case "previous_btn": case "button_previous": case "widget_previous": case "previous_track":
                return "이전 곡";
            case "next_btn": case "button_next": case "widget_next": case "next_track":
                return "다음 곡";
            default:
                return "";
        }
    }

    private static String entryName(View view) {
        if (view.getId() == View.NO_ID) return "";
        try {
            return view.getResources().getResourceEntryName(view.getId())
                    .replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
        } catch (Resources.NotFoundException exception) {
            return "";
        }
    }
}

