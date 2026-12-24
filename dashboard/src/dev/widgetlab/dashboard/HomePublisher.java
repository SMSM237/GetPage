package dev.widgetlab.dashboard;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.RectF;
import android.os.Bundle;
import android.util.Log;
import android.util.SizeF;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class HomePublisher extends AppWidgetProvider {
    private static final int DP = TypedValue.COMPLEX_UNIT_DIP;
    private static final float HOME_BUTTON_SIZE = 48f;

    static ComponentName component(Context context) {
        return new ComponentName(context, HomePublisher.class);
    }

    static int[] homeIds(Context context) {
        return AppWidgetManager.getInstance(context).getAppWidgetIds(component(context));
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())
                || Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            HomeSyncService.resumeIfEnabled(context);
        } else {
            super.onReceive(context, intent);
        }
    }

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] appWidgetIds) {
        if (!HomeSyncService.homeLayoutChanged()) {
            HomeSyncService.resumeIfEnabled(context);
            showNotice(context, context.getString(HomeSyncService.wasEnabled(context)
                    ? R.string.widget_setup : R.string.home_sync_enable));
        }
    }

    @Override
    public void onDeleted(Context context, int[] appWidgetIds) {
        HomeSyncService.homeLayoutChanged();
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) {
        HomeSyncService.homeLayoutChanged();
    }

    @Override
    public void onDisabled(Context context) {
        if (homeIds(context).length == 0) {
            previewSettings(context).edit().clear().apply();
            HomeSyncService.disable(context);
        }
    }

    static void showNotice(Context context, String label) {
        int[] ids = homeIds(context);
        if (ids.length == 0) return;
        RemoteViews views = base(context, WidgetLayoutState.read(context).background, R.layout.home);
        views.setTextViewText(R.id.home_empty, label);
        views.setViewVisibility(R.id.home_empty, View.VISIBLE);
        views.setViewVisibility(R.id.home_list, View.GONE);
        views.setViewVisibility(R.id.home_top, View.GONE);
        views.setViewVisibility(R.id.home_edit, View.GONE);
        views.setRemoteAdapter(R.id.home_list, new RemoteViews.RemoteCollectionItems.Builder().build());
        try {
            AppWidgetManager.getInstance(context).updateAppWidget(ids, views);
        } catch (RuntimeException unavailable) {
            Log.w("GetPage", "notice_delivery_failed");
        }
    }

    private static SharedPreferences previewSettings(Context context) {
        return context.getSharedPreferences("preview_home", Context.MODE_PRIVATE);
    }

    static void rememberVariant(Context context, int id, float width) {
        // Only record widths confirmed by a launcher action, never a screen capture.
        if (id <= 0 || !Float.isFinite(width) || width <= 0) return;
        String key = "width_" + context.getResources().getConfiguration().orientation;
        SharedPreferences prefs = previewSettings(context);
        if (prefs.getInt("id", 0) == id && prefs.getFloat(key, 0) == width) return;
        SharedPreferences.Editor change = prefs.edit();
        if (prefs.getInt("id", 0) != id) change.clear();
        change.putInt("id", id).putFloat(key, width).apply();
    }

    static float referenceWidth(Context context, int[] instances) {
        float width = previewWidth(context, instances);
        return width > 0 ? width : Math.max(120, context.getResources().getConfiguration().screenWidthDp - 24);
    }

    /** Zero means there is no launcher measurement and the editor should use its own width. */
    static float previewWidth(Context context, int[] instances) {
        if (instances.length == 0) return 0;
        SharedPreferences prefs = previewSettings(context);
        android.content.res.Configuration config = context.getResources().getConfiguration();
        android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        float available = context.getSystemService(android.view.WindowManager.class)
                .getMaximumWindowMetrics().getBounds().width() / metrics.density;
        HomeWidth selected = new HomeWidth(available, prefs.getInt("id", 0),
                prefs.getFloat("width_" + config.orientation, 0));
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        for (int id : instances) {
            Bundle options = manager.getAppWidgetOptions(id);
            for (SizeF size : reportedSizes(options)) selected.consider(id, size.getWidth());
        }
        return selected.value();
    }

    static Set<Float> viewportWidths(Context context, int[] instances) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        Set<Float> widths = new LinkedHashSet<>();
        for (int id : instances) {
            for (SizeF size : sizes(context, manager.getAppWidgetOptions(id))) widths.add(size.getWidth());
        }
        return widths;
    }

    static List<SizeF> sizes(Context context, Bundle options) {
        List<SizeF> reported = reportedSizes(options);
        return reported.isEmpty() ? Collections.singletonList(new SizeF(
                Math.max(120, context.getResources().getConfiguration().screenWidthDp - 24), 300)) : reported;
    }

    private static List<SizeF> reportedSizes(Bundle options) {
        ArrayList<SizeF> supplied = options.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES);
        List<SizeF> sizes = new ArrayList<>();
        if (supplied != null) {
            for (SizeF size : supplied) {
                if (size != null && Float.isFinite(size.getWidth()) && Float.isFinite(size.getHeight())
                        && size.getWidth() > 0 && size.getHeight() > 0
                        && !sizes.contains(size) && sizes.size() < 8) sizes.add(size);
            }
        }
        if (!sizes.isEmpty()) return sizes;
        int minWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH);
        int maxHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT);
        int maxWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH);
        int minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT);
        if (minWidth > 0 && maxHeight > 0) sizes.add(new SizeF(minWidth, maxHeight));
        if (maxWidth > 0 && minHeight > 0 && (maxWidth != minWidth || minHeight != maxHeight)) {
            sizes.add(new SizeF(maxWidth, minHeight));
        }
        return sizes;
    }

    static Set<Integer> publish(Context context, int[] instances, WidgetLayoutState state,
                        Map<Float, Map<Integer, HomeFrame>> frames, Map<Integer, String> labels,
                        boolean resetScroll, Set<Integer> alternateLayout, Set<Integer> topRequests, int anchor) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        Map<Integer, List<SizeF>> options = new LinkedHashMap<>();
        for (int id : instances) options.put(id, sizes(context, manager.getAppWidgetOptions(id)));
        // A single update includes every size of that instance, including repeated widths.
        Set<Integer> motion = new LinkedHashSet<>();
        int remaining = 192 * 1024;
        MotionLimits imagesBudget = new MotionLimits(LayeredMotion.budget(context.getResources().getDisplayMetrics()));
        Set<Integer> imageMotion = new LinkedHashSet<>();
        if (HomeFrameStore.defaultHome(context) != null) {
            candidates: for (WidgetLayoutState.Slot slot : state.slots) {
                int cost = 0;
                int images = 0;
                for (List<SizeF> variants : options.values()) {
                    int instanceBytes = 0;
                    int instanceImages = 0;
                    List<WidgetMotion> counted = new ArrayList<>();
                    for (SizeF variant : variants) {
                        HomeFrame frame = frames.getOrDefault(variant.getWidth(), Collections.emptyMap()).get(slot.id);
                        if (frame == null || frame.motion == null) continue candidates;
                        instanceBytes += frame.motion.bytes;
                        // Responsive variants share the root RemoteViews bitmap cache.
                        if (frame.motion.bitmapBytes() > 0 && counted.stream().noneMatch(frame.motion::sameSource)) {
                            counted.add(frame.motion);
                            instanceImages += frame.motion.bitmapBytes();
                        }
                    }
                    cost = Math.max(cost, instanceBytes);
                    images = Math.max(images, instanceImages);
                }
                if (cost > 0 && cost <= remaining && (images == 0 || imagesBudget.reserve(images))) {
                    remaining -= cost;
                    if (images > 0) imageMotion.add(slot.id);
                    motion.add(slot.id);
                }
            }
        }
        // Reapplying a visible ListView can leave Chronometer stopped in temporarily detached
        // rows. A fresh list delivers the visibility callback. Retain the row just operated on.
        boolean timer = false;
        for (Map<Integer, HomeFrame> variant : frames.values()) {
            for (int slot : motion) {
                HomeFrame frame = variant.get(slot);
                if (frame != null && frame.motion != null && frame.motion.timer) timer = true;
            }
        }
        for (int id : instances) {
            if ((timer || topRequests.contains(id)) && !alternateLayout.add(id)) alternateLayout.remove(id);
        }
        try {
            publishGrid(context, options, state, frames, labels, resetScroll, alternateLayout, motion,
                    topRequests, timer ? anchor : 0);
        } catch (RuntimeException rejected) {
            if (motion.isEmpty()) throw rejected;
            if (motion.removeAll(imageMotion) && !motion.isEmpty()) {
                // An OEM bitmap limit must not turn neighbouring clocks into stills.
                try {
                    publishGrid(context, options, state, frames, labels, resetScroll, alternateLayout, motion,
                            topRequests, timer ? anchor : 0);
                    return motion;
                } catch (RuntimeException ignored) { /* Retry once with stills only. */ }
            }
            Log.w("GetPage", "home_motion_unavailable");
            motion.clear();
            publishGrid(context, options, state, frames, labels, resetScroll, alternateLayout, motion, topRequests, 0);
        }
        return motion;
    }

    private static void publishGrid(Context context, Map<Integer, List<SizeF>> options, WidgetLayoutState state,
                        Map<Float, Map<Integer, HomeFrame>> frames, Map<Integer, String> labels,
                        boolean resetScroll, Set<Integer> alternateLayout, Set<Integer> motion,
                        Set<Integer> topRequests, int anchor) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        for (Map.Entry<Integer, List<SizeF>> instance : options.entrySet()) {
            int id = instance.getKey();
            Map<SizeF, RemoteViews> responsive = new LinkedHashMap<>();
            int layout = alternateLayout.contains(id) ? R.layout.home_at_top : R.layout.home;
            for (SizeF size : instance.getValue()) {
                Map<Integer, HomeFrame> previews = frames.getOrDefault(size.getWidth(), Collections.emptyMap());
                responsive.put(size, makeHome(context, id, layout, size, state, previews, labels, resetScroll, motion,
                        topRequests.contains(id) ? 0 : anchor));
            }
            manager.updateAppWidget(id, responsive.size() == 1 ? responsive.values().iterator().next()
                    : new RemoteViews(responsive));
        }
    }

    private static RemoteViews makeHome(Context context, int id, int layout, SizeF size, WidgetLayoutState state,
                                        Map<Integer, HomeFrame> previews, Map<Integer, String> labels,
                                        boolean resetScroll, Set<Integer> motion, int anchor) {
        GridGeometry grid = new GridGeometry(size.getWidth(), state.columns, state.gapDp);
        int totalRows = state.rows();
        WidgetLayoutState.Slot target = state.find(anchor);
        boolean atBottom = !resetScroll && target != null && grid.span(target.bottom()) > size.getHeight()
                && grid.start(totalRows - target.y) <= size.getHeight();
        if (atBottom) layout = layout == R.layout.home ? R.layout.home_bottom : R.layout.home_at_bottom;
        RemoteViews home = base(context, state.background, layout);
        RemoteViews.RemoteCollectionItems.Builder items =
                new RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true);
        int itemIndex = 0;
        int anchorIndex = 0;
        int first = 0;
        int previousBottom = 0;
        while (first < state.slots.size()) {
            WidgetLayoutState.Slot start = state.slots.get(first);
            if (start.y > previousBottom) {
                items.addItem(-1L - previousBottom, band(context, grid.start(start.y - previousBottom)));
                itemIndex++;
            }
            int bottom = start.bottom();
            int end = first + 1;
            // A band ends only at a horizontal line that does not cut through a widget.
            while (end < state.slots.size() && state.slots.get(end).y < bottom) {
                bottom = Math.max(bottom, state.slots.get(end).bottom());
                end++;
            }
            int rows = bottom - start.y;
            RemoteViews band = band(context, bottom == totalRows ? grid.span(rows) : grid.start(rows));
            for (int i = first; i < end; i++) {
                WidgetLayoutState.Slot slot = state.slots.get(i);
                if (slot.id == anchor) anchorIndex = itemIndex;
                String name = labels.getOrDefault(slot.id, "연결된 위젯");
                band.addStableView(R.id.row_band,
                        tile(context, slot, start.y, grid, size.getWidth(), name, previews.get(slot.id),
                                motion.contains(slot.id)), slot.id);
            }
            items.addItem(start.id, band);
            itemIndex++;
            first = end;
            previousBottom = bottom;
        }
        float contentHeight = grid.span(totalRows);
        boolean showEdit = state.showHomeEdit;
        boolean showTop = state.showHomeTop
                && contentHeight + (showEdit ? HOME_BUTTON_SIZE : 0) > size.getHeight() + 2;
        if ((showEdit || showTop) && contentHeight + HOME_BUTTON_SIZE > size.getHeight() + 2) {
            items.addItem(Long.MIN_VALUE, band(context, HOME_BUTTON_SIZE));
        }
        home.setRemoteAdapter(R.id.home_list, items.build());
        home.setPendingIntentTemplate(R.id.home_list, HomeTapActivity.template(context, id));
        home.setOnClickPendingIntent(R.id.home_top, showTop ? HomeControlReceiver.top(context, id) : null);
        home.setOnClickPendingIntent(R.id.home_edit, showEdit ? HomeEditActivity.open(context, id, size) : null);
        home.setViewVisibility(R.id.home_empty, View.GONE);
        home.setViewVisibility(R.id.home_list, View.VISIBLE);
        home.setViewVisibility(R.id.home_top, showTop ? View.VISIBLE : View.GONE);
        home.setViewVisibility(R.id.home_edit, showEdit ? View.VISIBLE : View.GONE);
        if (resetScroll) home.setScrollPosition(R.id.home_list, 0);
        else if (!atBottom && anchorIndex > 0 && contentHeight > size.getHeight()) {
            home.setScrollPosition(R.id.home_list, anchorIndex);
        }
        return home;
    }

    private static RemoteViews band(Context context, float height) {
        RemoteViews band = new RemoteViews(context.getPackageName(), R.layout.home_row);
        band.setViewLayoutHeight(R.id.row_band, height, DP);
        band.removeAllViews(R.id.row_band);
        return band;
    }

    private static RemoteViews tile(Context context, WidgetLayoutState.Slot slot, int row, GridGeometry grid,
                                    float viewportWidth, String label, HomeFrame preview, boolean allowMotion) {
        RemoteViews tile = new RemoteViews(context.getPackageName(), R.layout.home_tile);
        SizeF size = grid.size(slot.width, slot.height);
        if (preview != null && !new WidgetRenderSize(size, slot.contentScale, slot.zoom).matches(preview.size)) {
            preview = null;
        }
        float width = size.getWidth();
        float height = size.getHeight();
        position(tile, R.id.tile_root, grid.start(slot.x), grid.start(slot.y - row), width, height);
        tile.setViewOutlinePreferredRadiusDimen(R.id.tile_root, R.dimen.widget_corner_radius);
        String primary = preview == null || preview.primary == null ? null : preview.primary.key;
        Intent open = HomeTapActivity.fillIn(slot.id, viewportWidth, primary);
        tile.setOnClickFillInIntent(R.id.tile_image, open);
        tile.setOnClickFillInIntent(R.id.tile_empty, open);
        boolean image = preview != null;
        boolean live = image && allowMotion && preview.motion != null;
        tile.removeAllViews(R.id.tile_live);
        tile.setViewVisibility(R.id.tile_live, live ? View.VISIBLE : View.GONE);
        tile.removeAllViews(R.id.tile_touches);
        tile.setViewVisibility(R.id.tile_empty, image ? View.GONE : View.VISIBLE);
        tile.setViewVisibility(R.id.tile_image, image ? View.VISIBLE : View.GONE);
        tile.setTextViewText(R.id.tile_empty, label);
        if (!image) return tile;

        if (live) tile.setImageViewResource(R.id.tile_image, 0);
        else if (preview.image != null) tile.setImageViewUri(R.id.tile_image, preview.image);
        else tile.setImageViewBitmap(R.id.tile_image, preview.fallback);
        String description = live || preview.accessibilityText.isEmpty() ? label : label + " · " + preview.accessibilityText;
        tile.setContentDescription(R.id.tile_image, description);
        int region = 0;
        for (WidgetControls.Target action : preview.controls) {
            RectF bounds = action.bounds;
            RemoteViews touch = new RemoteViews(context.getPackageName(), R.layout.home_touch);
            // A collection fill-in is an actual click listener only below the nested layout root.
            position(touch, R.id.tile_action_bounds, bounds.left * width, bounds.top * height,
                    bounds.width() * width, bounds.height() * height);
            touch.setContentDescription(R.id.tile_action, action.label);
            touch.setOnClickFillInIntent(R.id.tile_action, HomeTapActivity.fillIn(slot.id, viewportWidth, action.key));
            tile.addStableView(R.id.tile_touches, touch, region++);
        }
        // Keep all click handling on the existing GetPage overlay, above the provider's UI.
        if (live) tile.addStableView(R.id.tile_live, preview.motion.homeContent(preview.size), slot.id);
        return tile;
    }

    private static void position(RemoteViews view, int id, float left, float top, float width, float height) {
        view.setViewLayoutMargin(id, RemoteViews.MARGIN_LEFT, left, DP);
        view.setViewLayoutMargin(id, RemoteViews.MARGIN_TOP, top, DP);
        view.setViewLayoutWidth(id, width, DP);
        view.setViewLayoutHeight(id, height, DP);
    }

    private static RemoteViews base(Context context, int color, int layout) {
        RemoteViews views = new RemoteViews(context.getPackageName(), layout);
        views.setInt(android.R.id.background, "setBackgroundColor", color);
        views.setViewOutlinePreferredRadiusDimen(android.R.id.background, R.dimen.widget_corner_radius);
        Intent open = new Intent(context, DashboardActivity.class)
                .setAction(DashboardActivity.HOME_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        views.setOnClickPendingIntent(R.id.home_empty, PendingIntent.getActivity(context, 1, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        return views;
    }
}

