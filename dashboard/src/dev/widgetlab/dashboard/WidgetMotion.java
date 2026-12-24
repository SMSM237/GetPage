package dev.widgetlab.dashboard;

import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.graphics.drawable.Animatable;
import android.os.Parcel;
import android.os.Process;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.AnalogClock;
import android.widget.Chronometer;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.RemoteViews;
import android.widget.TextClock;
import android.widget.ViewAnimator;
import android.widget.ViewFlipper;

/** Keep a provider's own time-driven controls alive without polling or recording frames. */
final class WidgetMotion {
    private static final int MAX_BYTES = 96 * 1024;
    private static final int MAX_NODES = 160;
    private final RemoteViews source;
    private final LayeredMotion layers;
    final int bytes;
    final boolean timer;

    private WidgetMotion(RemoteViews source, int bytes, boolean timer, LayeredMotion layers) {
        this.source = source;
        this.layers = layers;
        this.bytes = bytes;
        this.timer = timer;
    }

    RemoteViews copy(WidgetRenderSize size) {
        // Adding a child changes its RemoteViews root and bitmap cache.
        return layers == null ? new RemoteViews(source) : layers.copy(size);
    }

    boolean hasLayers() { return layers != null; }

    int bitmapBytes() {
        return layers == null ? 0 : layers.bitmapBytes;
    }

    RemoteViews homeContent(WidgetRenderSize size) {
        if (layers != null) return copy(size);
        // A ViewGroup resolves a child's root layout params with the *parent's* resources.
        // Use an empty framework FrameLayout in the provider's context so dimensions
        // supplied via provider-specific XML styles also work (e.g. Google Stopwatch).
        RemoteViews parent = new RemoteViews(source.getPackage(), android.R.layout.list_content, R.id.tile_live);
        parent.removeAllViews(R.id.tile_live);
        parent.addStableView(R.id.tile_live, copy(size), 0);
        return parent;
    }

    private boolean canNest(Context context) {
        // Launcher-side inflation failures happen after updateAppWidget has returned.
        // Test the actual package boundary before allowing this slot into a home row.
        RemoteViews tile = new RemoteViews(context.getPackageName(), R.layout.home_tile);
        tile.addStableView(R.id.tile_live, homeContent(null), 0);
        View test = tile.apply(context, new FrameLayout(context));
        ViewGroup slot = test.findViewById(R.id.tile_live);
        if (slot == null || slot.getChildCount() != 1 || !(slot.getChildAt(0) instanceof FrameLayout)) return false;
        if (layers != null) {
            ViewFlipper pages = slot.findViewById(R.id.motion_frames);
            return pages != null && pages.getChildCount() == layers.count && pages.isAutoStart();
        }
        return ((FrameLayout) slot.getChildAt(0)).getChildCount() == 1;
    }

    boolean sameSource(WidgetMotion other) {
        return other != null && source == other.source;
    }

    static WidgetMotion inspect(LiveWidgetView host, RemoteViews source) {
        if (source == null || !host.hasContent()) return null;
        try {
            AppWidgetProviderInfo info = host.getAppWidgetInfo();
            if (info == null || !Process.myUserHandle().equals(info.getProfile())
                    || !info.provider.getPackageName().equals(source.getPackage()) || source.getLayoutId() == 0) return null;
            Scan scan = new Scan();
            if (!scan.accept(host, false) || !scan.animated) return null;
            Parcel parcel = Parcel.obtain();
            try {
                source.writeToParcel(parcel, 0);
                LayeredMotion layers = null;
                if (parcel.hasFileDescriptors()) {
                    layers = LayeredMotion.read(host);
                    if (layers == null) return null;
                    parcel.setDataSize(0);
                    parcel.setDataPosition(0);
                    layers.views.writeToParcel(parcel, 0);
                }
                if (parcel.dataSize() > MAX_BYTES) return null;
                WidgetMotion candidate = new WidgetMotion(source, parcel.dataSize() + 512, scan.timer, layers);
                return candidate.canNest(host.getContext()) ? candidate : null;
            } finally {
                parcel.recycle();
            }
        } catch (RuntimeException unsupported) {
            android.util.Log.w("GetPage", "motion_preflight_failed");
            return null;
        }
    }

    private static final class Scan {
        int count;
        boolean animated;
        boolean timer;

        @SuppressWarnings("deprecation")
        boolean accept(View view, boolean changingTarget) {
            if (++count > MAX_NODES || view instanceof AdapterView
                    || (changingTarget && (view.isClickable() || view.hasOnClickListeners()))) return false;
            if (view.getVisibility() == View.VISIBLE) {
                if (view instanceof Chronometer) timer = true;
                if (view instanceof TextClock || view instanceof Chronometer || view instanceof AnalogClock
                        || (view instanceof ProgressBar && ((ProgressBar) view).isIndeterminate())
                        || (view instanceof ImageView && ((ImageView) view).getDrawable() instanceof Animatable)
                        || view.getBackground() instanceof Animatable) animated = true;
                if (view instanceof ViewAnimator && ((ViewAnimator) view).getChildCount() > 1) {
                    ViewAnimator pages = (ViewAnimator) view;
                    changingTarget = true;
                    if (pages.getInAnimation() != null || pages.getOutAnimation() != null
                            || (pages instanceof ViewFlipper && (((ViewFlipper) pages).isAutoStart()
                            || ((ViewFlipper) pages).isFlipping()))) animated = true;
                }
            }
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    if (!accept(group.getChildAt(i), changingTarget)) return false;
                }
            }
            return true;
        }
    }
}
