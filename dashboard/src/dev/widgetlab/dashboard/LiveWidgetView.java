package dev.widgetlab.dashboard;

import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.os.Bundle;
import android.util.Log;
import android.util.SizeF;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.Chronometer;
import android.widget.RemoteViews;
import android.widget.TextClock;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class LiveWidgetView extends AppWidgetHostView {
    static final int MAX_FRAME_PIXELS = 3_000_000;

    static final class Preview {
        final Bitmap bitmap;
        final String accessibilityText;
        final WidgetControls.Target primary;
        final List<WidgetControls.Target> controls;
        final SizeF layoutSize;
        final int appliedZoom;
        final WidgetMotion motion;

        Preview(Bitmap bitmap, String accessibilityText, WidgetControls.Actions actions, SizeF layoutSize,
                int appliedZoom, WidgetMotion motion) {
            this.bitmap = bitmap;
            this.accessibilityText = accessibilityText;
            this.primary = actions.primary;
            this.controls = actions.controls;
            this.layoutSize = layoutSize;
            this.appliedZoom = appliedZoom;
            this.motion = motion;
        }
    }

    private RemoteViews latest;
    private WidgetMotion playback;
    private View playbackRoot;
    private View errorView;
    private Runnable onDelivery;
    private List<SizeF> optionsSizes = Collections.emptyList();

    LiveWidgetView(Context context) {
        super(context);
    }

    @Override
    public void setAppWidget(int id, AppWidgetProviderInfo info) {
        super.setAppWidget(id, info);
        setPadding(0, 0, 0, 0);
        optionsSizes = Collections.emptyList();
    }

    @Override
    public void updateAppWidget(RemoteViews views) {
        super.updateAppWidget(views);
        latest = views;
        playbackRoot = null;
        playback = null;
        if (onDelivery != null) onDelivery.run();
    }

    @Override
    protected View getErrorView() {
        errorView = super.getErrorView();
        return errorView;
    }

    void setOnDelivery(Runnable listener) {
        onDelivery = listener;
    }

    boolean hasContent() {
        return latest != null && getChildCount() > 0
                && (errorView == null || errorView.getParent() != this);
    }

    void sendSize(float widthDp, float heightDp) {
        sendSizes(Collections.singletonList(new SizeF(widthDp, heightDp)));
    }

    void sendSizes(List<SizeF> sizes) {
        if (sizes.isEmpty() || sizes.equals(optionsSizes)) return;
        Bundle options = new Bundle();
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN);
        options.putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, new ArrayList<>(sizes));
        float minWidth = Float.MAX_VALUE;
        float minHeight = Float.MAX_VALUE;
        float maxWidth = 1;
        float maxHeight = 1;
        for (SizeF size : sizes) {
            minWidth = Math.min(minWidth, size.getWidth());
            minHeight = Math.min(minHeight, size.getHeight());
            maxWidth = Math.max(maxWidth, size.getWidth());
            maxHeight = Math.max(maxHeight, size.getHeight());
        }
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, Math.round(minWidth));
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, Math.round(minHeight));
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, Math.round(maxWidth));
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, Math.round(maxHeight));
        try {
            updateAppWidgetOptions(options);
            optionsSizes = new ArrayList<>(sizes);
        } catch (RuntimeException exception) {
            Log.w("GetPage", "size_delivery_failed");
        }
    }

    LiveWidgetView forHomeRendering() {
        if (!isAttachedToWindow() || latest == null) return this;
        return detachedCopy();
    }

    private LiveWidgetView detachedCopy() {
        if (latest == null) return null;
        LiveWidgetView copy = new LiveWidgetView(getContext());
        copy.setAppWidget(getAppWidgetId(), getAppWidgetInfo());
        copy.updateAppWidget(new RemoteViews(latest));
        return copy;
    }

    void layoutForHome(SizeF size) {
        float density = getResources().getDisplayMetrics().density;
        int width = Math.max(1, Math.round(size.getWidth() * density));
        int height = Math.max(1, Math.round(size.getHeight() * density));
        measureFrame(width, height);
        if (refreshClocks(this)) measureFrame(width, height);
        prepareTextForDraw(this);
    }

    private void measureFrame(int width, int height) {
        forceLayout();
        measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
        layout(getLeft(), getTop(), getLeft() + width, getTop() + height);
    }

    boolean needsVisualPoll() {
        return hasVisualUpdates(this);
    }

    WidgetMotion motion() {
        if (!hasContent()) return null;
        if (playbackRoot != getChildAt(0)) {
            playbackRoot = getChildAt(0);
            playback = WidgetMotion.inspect(this, latest);
        }
        return playback;
    }

    // Probe the editing limit separately from the requested zoom. A widget saved at
    // 100% must still be able to report (for example) a safe maximum of 131%.
    int maximumZoom(WidgetRenderSize probe) {
        if (!hasContent()) return 0;
        int width = getWidth(), height = getHeight();
        try {
            layoutForHome(probe.content);
            if (!hasContent()) return 0;
            WidgetScreenFit fit = WidgetScreenFit.measure(this, probe);
            if (!fit.artwork) return fit.percent;
            // Image-only widgets require the same full-resolution gutters and hit boxes
            // as the published frame. The probe is private and is never sent to Home.
            Preview preview = paintPreview(probe, MAX_FRAME_PIXELS, fit, true);
            if (preview == null) return 0;
            int maximum = preview.appliedZoom;
            preview.bitmap.recycle();
            return maximum;
        } finally {
            // The host is shared with Home. Do not leave its view at the probe size.
            if (width > 0 && height > 0 && (getWidth() != width || getHeight() != height)) {
                measureFrame(width, height);
                prepareTextForDraw(this);
            }
        }
    }

    Preview renderPreview(WidgetRenderSize size, int maxPixels) {
        if (!hasContent()) return null;
        layoutForHome(size.content);
        if (!hasContent()) return null;
        return paintPreview(size, maxPixels, WidgetScreenFit.measure(this, size), false);
    }

    private Preview paintPreview(WidgetRenderSize size, int maxPixels, WidgetScreenFit fit, boolean probe) {
        float density = getResources().getDisplayMetrics().density;
        int width = Math.max(1, Math.round(size.display.getWidth() * density));
        int height = Math.max(1, Math.round(size.display.getHeight() * density));
        float scale = (float) Math.min(1d, Math.min(2400f / width, Math.min(3200f / height,
                Math.sqrt(maxPixels / (double) width / height))));
        try {
            StringBuilder text = new StringBuilder();
            if (!probe) appendPreviewText(this, text);
            int pixelWidth = Math.max(1, Math.round(width * scale));
            int pixelHeight = Math.max(1, Math.round(height * scale));
            Bitmap bitmap = Bitmap.createBitmap(pixelWidth, pixelHeight, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            canvas.save();
            float zoom = size.canvasScale();
            canvas.scale(pixelWidth * zoom / getWidth(), pixelHeight * zoom / getHeight());
            draw(canvas);
            canvas.restore();
            WidgetControls.Actions actions = WidgetControls.capture(this, zoom);
            float radius = getResources().getDimension(R.dimen.widget_corner_radius) * scale;
            int applied = fit.percent;
            if (fit.monthGrid) applied = WidgetArtworkFit.enlargeMonth(bitmap, size.zoom, actions, radius, probe);
            else if (fit.artwork) applied = WidgetArtworkFit.enlarge(bitmap, size.zoom, actions, radius);
            if (!probe) roundFrame(canvas, bitmap, radius);
            WidgetMotion motion = probe ? null : motion();
            // Full-size fitCenter layers do not reflow with content scale. An artwork
            // edit that actually moved pixels must still use the rendered image.
            if (motion != null && (motion.hasLayers() ? applied > 100 : size.scale != 100 || size.zoom != 100)) {
                motion = null;
            }
            return new Preview(bitmap, text.toString(), actions, fit.layout, applied, motion);
        } catch (RuntimeException exception) {
            Log.w("GetPage", "preview_draw_failed");
            return null;
        }
    }

    private static void prepareTextForDraw(View view) {
        if (view.getVisibility() != VISIBLE || view.isAttachedToWindow()) return;
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            // A manually laid out TextView has no window traversal to bring centered, single-line text into view.
            if (text.isHorizontallyScrollable() && text.getLayout() != null) text.onPreDraw();
            else text.getViewTreeObserver().dispatchOnPreDraw();
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) prepareTextForDraw(group.getChildAt(i));
        }
    }

    private static boolean refreshClocks(View view) {
        boolean changed = false;
        if (view instanceof TextClock) {
            TextClock clock = (TextClock) view;
            clock.setTimeZone(clock.getTimeZone());
            return true;
        } else if (view instanceof Chronometer) {
            Chronometer clock = (Chronometer) view;
            clock.setBase(clock.getBase());
            return true;
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                changed |= refreshClocks(group.getChildAt(index));
            }
        }
        return changed;
    }

    private static boolean hasVisualUpdates(View view) {
        if (view instanceof TextClock || view instanceof Chronometer || view instanceof AdapterView) return true;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                if (hasVisualUpdates(group.getChildAt(index))) return true;
            }
        }
        return false;
    }

    private static void roundFrame(Canvas canvas, Bitmap bitmap, float radius) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        RectF frame = new RectF(0, 0, width, height);
        int left = 0;
        int right = width - 1;
        int top = 0;
        int bottom = height - 1;
        int x = width / 2;
        int y = height / 2;
        while (left < x && !painted(bitmap, left, y)) left++;
        while (right > x && !painted(bitmap, right, y)) right--;
        while (top < y && !painted(bitmap, x, top)) top++;
        while (bottom > y && !painted(bitmap, x, bottom)) bottom--;
        int probe = Math.max(1, Math.round(radius / 2f));
        // A provider can inset its colored background inside an otherwise transparent view.
        boolean rectangular = right - left > width * .73f && bottom - top > height * .73f
                && right - left > probe * 2 && bottom - top > probe * 2
                && painted(bitmap, left + probe, top + probe) && painted(bitmap, right - probe, top + probe)
                && painted(bitmap, left + probe, bottom - probe) && painted(bitmap, right - probe, bottom - probe);
        if (rectangular) {
            frame.set(left, top, right + 1, bottom + 1);
        }
        radius = Math.min(radius, Math.min(frame.width(), frame.height()) / 2f);
        if (rectangular && frame.width() >= width * .9f && frame.height() >= height * .9f) {
            // Keep the outer radius stable when a provider's near-opaque background scales with its content.
            extendBackgroundCorners(bitmap, frame, radius);
        }
        Path corners = new Path();
        corners.setFillType(Path.FillType.EVEN_ODD);
        corners.addRect(frame, Path.Direction.CW);
        corners.addRoundRect(frame, radius, radius, Path.Direction.CW);
        Paint erase = new Paint(Paint.ANTI_ALIAS_FLAG);
        erase.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        canvas.drawPath(corners, erase);
    }

    private static void extendBackgroundCorners(Bitmap bitmap, RectF frame, float radius) {
        int reach = Math.min(Math.round(radius * 1.6f), (int) Math.min(frame.width(), frame.height()) / 2);
        if (reach < 2) return;
        int[] patch = new int[reach * reach];
        int left = (int) frame.left;
        int right = (int) frame.right - reach;
        int top = (int) frame.top;
        int bottom = (int) frame.bottom - reach;
        extendCorner(bitmap, left, top, reach, false, patch);
        extendCorner(bitmap, right, top, reach, true, patch);
        extendCorner(bitmap, left, bottom, reach, false, patch);
        extendCorner(bitmap, right, bottom, reach, true, patch);
    }

    private static void extendCorner(Bitmap bitmap, int left, int top, int reach, boolean right, int[] patch) {
        bitmap.getPixels(patch, 0, reach, left, top, reach, reach);
        for (int row = 0; row < reach; row++) {
            int start = row * reach;
            int edge = right ? start + reach - 1 : start;
            int inside = right ? start : start + reach - 1;
            int direction = right ? -1 : 1;
            int alpha = patch[inside] >>> 24;
            if (alpha < 200) continue;
            int sample = edge;
            while (sample != inside && (patch[sample] >>> 24) < alpha - 12) sample += direction;
            for (int pixel = edge; pixel != sample; pixel += direction) patch[pixel] = patch[sample];
        }
        bitmap.setPixels(patch, 0, reach, left, top, reach, reach);
    }

    private static boolean painted(Bitmap bitmap, int x, int y) {
        return (bitmap.getPixel(x, y) >>> 24) >= 90;
    }

    private static void appendPreviewText(View view, StringBuilder text) {
        if (view.getVisibility() != VISIBLE || text.length() >= 160) return;
        if (view instanceof TextView) {
            String value = ((TextView) view).getText().toString().trim();
            if (!value.isEmpty()) {
                if (text.length() > 0) text.append(". ");
                text.append(value, 0, Math.min(value.length(), Math.max(0, 160 - text.length())));
            }
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount() && text.length() < 160; index++) {
                appendPreviewText(group.getChildAt(index), text);
            }
        }
    }
}

