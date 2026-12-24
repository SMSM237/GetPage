package dev.widgetlab.dashboard;

import android.appwidget.AppWidgetProviderInfo;
import android.graphics.Rect;
import android.text.Layout;
import android.util.SizeF;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Find a single zoom for the provider's entire view hierarchy before painting anything. */
final class WidgetScreenFit {
    final SizeF layout;
    final int percent;
    final boolean artwork;
    final boolean monthGrid;

    private WidgetScreenFit(SizeF layout, int percent, boolean artwork) {
        this(layout, percent, artwork, false);
    }

    private WidgetScreenFit(SizeF layout, int percent, boolean artwork, boolean monthGrid) {
        this.layout = layout;
        this.percent = percent;
        this.artwork = artwork;
        this.monthGrid = monthGrid;
    }

    static WidgetScreenFit measure(LiveWidgetView host, WidgetRenderSize size) {
        if (size.zoom <= 100) return new WidgetScreenFit(size.content, size.zoom, false);
        List<Element> elements = new ArrayList<>();
        boolean hasText = collect(host, host, elements);
        // A month label and weekday TextViews can sit above an image of all the weeks.
        // Remeasuring a smaller host then shrinks the dates as the header grows.
        if (bitmapMonth(host, elements, hasText)) {
            return new WidgetScreenFit(size.content, 100, true, true);
        }
        // A bitmap provider always scales its image back down to fit, even in a smaller viewport.
        if (!hasText) return new WidgetScreenFit(size.content, 100, true);

        int best = 100;
        int high = size.zoom;
        int trial = high;
        int measured = 100;
        while (best < high) {
            host.layoutForHome(viewport(size.content, trial));
            measured = trial;
            if (fits(host, elements)) best = trial;
            else high = trial - 1;
            trial = (best + high + 1) / 2;
        }
        SizeF layout = viewport(size.content, best);
        if (measured != best) host.layoutForHome(layout);
        return new WidgetScreenFit(layout, best, false);
    }

    private static boolean bitmapMonth(LiveWidgetView host, List<Element> elements, boolean hasText) {
        AppWidgetProviderInfo info = host.getAppWidgetInfo();
        if (info == null || info.provider == null) return false;
        String name = info.provider.getClassName().toLowerCase(Locale.ROOT);
        boolean samsung = "com.samsung.android.calendar".equals(info.provider.getPackageName());
        if (samsung && name.contains("month")) return true;
        if (!hasText || (!samsung && !name.contains("calendar"))) return false;
        int bodyLabels = 0;
        int headerLabels = 0;
        boolean wideImage = false;
        for (Element element : elements) {
            Rect box = element.bounds;
            if (element.characters > 0) {
                if (box.centerY() > host.getHeight() * .38f) bodyLabels++;
                else headerLabels++;
            }
            if (element.view instanceof ImageView && box.width() >= host.getWidth() * .65f
                    && box.height() >= host.getHeight() * .46f) wideImage = true;
        }
        // Keep native date grids, D-day tiles and agenda lists on their original path.
        return bodyLabels == 0 && headerLabels >= 7 && (samsung || wideImage);
    }

    private static SizeF viewport(SizeF size, int zoom) {
        if (zoom == 100) return size;
        return new SizeF(size.getWidth() * 100 / zoom, size.getHeight() * 100 / zoom);
    }

    private static boolean collect(LiveWidgetView host, View view, List<Element> elements) {
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() == 0) return false;
        boolean text = view instanceof TextView && ((TextView) view).length() != 0;
        if (text || view.hasOnClickListeners() || (view instanceof ImageView && ((ImageView) view).getDrawable() != null)) {
            Element element = new Element(host, view, text);
            if (element.visible > 0) elements.add(element);
            else text = false;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) text |= collect(host, group.getChildAt(i), elements);
        }
        return text;
    }

    private static boolean fits(LiveWidgetView host, List<Element> elements) {
        for (Element element : elements) if (!element.fits(host)) return false;
        return true;
    }

    // Keep the provider's own hierarchy and typography. Reject a trial for the entire
    // widget if it drops a button or hides more characters than were visible at 100%.
    private static final class Element {
        final View view;
        final Rect bounds = new Rect();
        final float visible;
        final int characters;
        final float textSize;

        Element(LiveWidgetView host, View view, boolean text) {
            this.view = view;
            visible = visibleFraction(host);
            characters = text ? visibleText((TextView) view) : -1;
            textSize = text ? ((TextView) view).getTextSize() : 0;
        }

        boolean fits(LiveWidgetView host) {
            if (view.getVisibility() != View.VISIBLE || visibleFraction(host) + .005f < visible) return false;
            if (characters < 0) return true;
            TextView label = (TextView) view;
            // Auto-sized text must not silently opt into a different magnification.
            return label.getTextSize() == textSize && visibleText(label) >= characters;
        }

        private float visibleFraction(LiveWidgetView host) {
            int width = view.getWidth();
            int height = view.getHeight();
            if (width <= 0 || height <= 0) return 0;
            bounds.set(0, 0, width, height);
            View child = view;
            while (child != host) {
                if (!(child.getParent() instanceof ViewGroup)) return 0;
                ViewGroup parent = (ViewGroup) child.getParent();
                bounds.offset(child.getLeft() - parent.getScrollX(), child.getTop() - parent.getScrollY());
                if (parent.getVisibility() != View.VISIBLE || ((parent.getClipChildren() || parent == host)
                        && !bounds.intersect(0, 0, parent.getWidth(), parent.getHeight()))) return 0;
                child = parent;
            }
            return (float) bounds.width() / width * bounds.height() / height;
        }

        private static int visibleText(TextView label) {
            Layout text = label.getLayout();
            if (text == null) return 0;
            int width = label.getWidth() - label.getCompoundPaddingLeft() - label.getCompoundPaddingRight();
            int height = label.getHeight() - label.getCompoundPaddingTop() - label.getCompoundPaddingBottom();
            int seen = 0;
            for (int line = 0; line < text.getLineCount(); line++) {
                if (text.getLineBaseline(line) + text.getLineDescent(line) > height + 1) break;
                if (text.getEllipsisCount(line) == 0 && text.getLineMax(line) > width + 1) break;
                seen += text.getLineEnd(line) - text.getLineStart(line) - text.getEllipsisCount(line);
            }
            return seen;
        }
    }
}
