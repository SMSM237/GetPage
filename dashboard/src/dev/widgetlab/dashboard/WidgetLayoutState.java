package dev.widgetlab.dashboard;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class WidgetLayoutState {
    static final int MAX_COLUMNS = 8;
    static final int MAX_ROWS = 9999;
    static final int MAX_SLOT_HEIGHT = 12;
    static final int DEFAULT_COLUMNS = 4;
    static final int DEFAULT_GAP_DP = 8;
    static final int MAX_GAP_DP = 24;
    static final int DEFAULT_BACKGROUND = 0x001B2636;
    static final int DEFAULT_CONTENT_SCALE = 100;
    static final int MIN_CONTENT_SCALE = 75;
    static final int MAX_CONTENT_SCALE = 125;
    static final int DEFAULT_ZOOM = 100;
    static final int MIN_ZOOM = 75;
    static final int MAX_ZOOM = 150;
    private static final int SNAPSHOT_SLOT_FIELDS = 7;
    private static final String CONTENT_SCALE_KEY = "grid_scale_";
    private static final String ZOOM_KEY = "grid_zoom_";
    private static final Comparator<Slot> GRID_ORDER =
            Comparator.comparingInt((Slot slot) -> slot.y).thenComparingInt(slot -> slot.x);

    final int columns;
    final int background;
    final int gapDp;
    final boolean showHomeEdit;
    final boolean showHomeTop;
    final List<Slot> slots;

    static final class Slot {
        final int id;
        final int x;
        final int y;
        final int width;
        final int height;
        final int contentScale;
        final int zoom;

        Slot(int id, int x, int y, int width, int height) {
            this(id, x, y, width, height, DEFAULT_CONTENT_SCALE, DEFAULT_ZOOM);
        }

        Slot(int id, int x, int y, int width, int height, int contentScale, int zoom) {
            this.id = id;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.contentScale = contentScale;
            this.zoom = zoom;
        }

        int bottom() {
            return y + height;
        }

        Slot at(int x, int y) {
            return new Slot(id, x, y, width, height, contentScale, zoom);
        }

        Slot withScales(int contentScale, int zoom) {
            return new Slot(id, x, y, width, height, contentScale, zoom);
        }

        boolean overlaps(Slot other) {
            return x < other.x + other.width && x + width > other.x
                    && y < other.bottom() && bottom() > other.y;
        }

        boolean fits(int columns) {
            return id > 0 && validScale(contentScale) && validZoom(zoom)
                    && x >= 0 && width > 0 && width <= columns && x <= columns - width
                    && y >= 0 && height > 0 && height <= MAX_SLOT_HEIGHT && y <= MAX_ROWS - height;
        }
    }

    private WidgetLayoutState(int columns, int background, int gapDp,
                              boolean showHomeEdit, boolean showHomeTop, List<Slot> slots) {
        this.columns = columns;
        this.background = background;
        this.gapDp = gapDp;
        this.showHomeEdit = showHomeEdit;
        this.showHomeTop = showHomeTop;
        ArrayList<Slot> sorted = new ArrayList<>(slots);
        sorted.sort(GRID_ORDER);
        this.slots = Collections.unmodifiableList(sorted);
    }

    static WidgetLayoutState read(Context context) {
        SharedPreferences preferences = preferences(context);
        int columns = Math.max(1, Math.min(MAX_COLUMNS, preferences.getInt("grid_columns", DEFAULT_COLUMNS)));
        int background = preferences.getInt("grid_background", DEFAULT_BACKGROUND);
        int gapDp = Math.max(0, Math.min(MAX_GAP_DP, preferences.getInt("grid_gap_dp", DEFAULT_GAP_DP)));
        ArrayList<Slot> slots = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        if (preferences.contains("grid_slots")) {
            for (String token : preferences.getString("grid_slots", "").split(";")) {
                String[] values = token.split(",", -1);
                if (values.length != 5) continue;
                try {
                    int id = Integer.parseInt(values[0]);
                    int scale = preferences.getInt(CONTENT_SCALE_KEY + id, DEFAULT_CONTENT_SCALE);
                    int zoom = preferences.getInt(ZOOM_KEY + id, DEFAULT_ZOOM);
                    Slot slot = new Slot(id, Integer.parseInt(values[1]), Integer.parseInt(values[2]),
                            Integer.parseInt(values[3]), Integer.parseInt(values[4]),
                            validScale(scale) ? scale : DEFAULT_CONTENT_SCALE, validZoom(zoom) ? zoom : DEFAULT_ZOOM);
                    if (available(slot, columns, slots) && seen.add(slot.id)) slots.add(slot);
                } catch (NumberFormatException ignored) {
                    // A malformed record cannot identify a usable placement.
                }
            }
        } else {
            AppWidgetManager manager = AppWidgetManager.getInstance(context);
            int nextRow = 0;
            for (String token : preferences.getString("ids", "").split(",")) {
                try {
                    int id = Integer.parseInt(token);
                    if (id <= 0 || !seen.add(id)) continue;
                    AppWidgetProviderInfo info = manager.getAppWidgetInfo(id);
                    Slot slot = new Slot(id, 0, nextRow, columns, span(context, info, false));
                    if (slot.fits(columns)) {
                        slots.add(slot);
                        nextRow = slot.bottom();
                    }
                } catch (NumberFormatException ignored) {
                    // The old list can contain an empty token.
                }
            }
        }
        return new WidgetLayoutState(columns, background, gapDp,
                preferences.getBoolean("show_home_edit", true), preferences.getBoolean("show_home_top", true), slots);
    }

    boolean sameLayout(WidgetLayoutState other) {
        return other != null && columns == other.columns && background == other.background
                && gapDp == other.gapDp && showHomeEdit == other.showHomeEdit && showHomeTop == other.showHomeTop
                && java.util.Arrays.equals(placementSnapshot(), other.placementSnapshot());
    }

    boolean save(Context context) {
        StringBuilder rectangles = new StringBuilder();
        StringBuilder ids = new StringBuilder();
        SharedPreferences preferences = preferences(context);
        SharedPreferences.Editor editor = preferences.edit();
        for (String key : preferences.getAll().keySet()) {
            if (key.startsWith(CONTENT_SCALE_KEY) || key.startsWith(ZOOM_KEY)) editor.remove(key);
        }
        for (Slot slot : slots) {
            if (rectangles.length() > 0) {
                rectangles.append(';');
                ids.append(',');
            }
            rectangles.append(slot.id).append(',').append(slot.x).append(',').append(slot.y)
                    .append(',').append(slot.width).append(',').append(slot.height);
            ids.append(slot.id);
            if (slot.contentScale != DEFAULT_CONTENT_SCALE) {
                editor.putInt(CONTENT_SCALE_KEY + slot.id, slot.contentScale);
            }
            if (slot.zoom != DEFAULT_ZOOM) editor.putInt(ZOOM_KEY + slot.id, slot.zoom);
        }
        return editor.putInt("grid_columns", columns)
                .putInt("grid_background", background).putInt("grid_gap_dp", gapDp)
                .putBoolean("show_home_edit", showHomeEdit).putBoolean("show_home_top", showHomeTop)
                .putString("grid_slots", rectangles.toString())
                .putString("ids", ids.toString()).commit();
    }

    int[] placementSnapshot() {
        int[] values = new int[1 + slots.size() * SNAPSHOT_SLOT_FIELDS];
        int index = 0;
        values[index++] = columns;
        for (Slot slot : slots) {
            values[index++] = slot.id;
            values[index++] = slot.x;
            values[index++] = slot.y;
            values[index++] = slot.width;
            values[index++] = slot.height;
            values[index++] = slot.contentScale;
            values[index++] = slot.zoom;
        }
        return values;
    }

    WidgetLayoutState restorePlacements(int[] values) {
        return restorePlacements(values, true);
    }

    WidgetLayoutState restorePlacements(int[] values, boolean savedWithZoom) {
        int fields = savedWithZoom ? SNAPSHOT_SLOT_FIELDS : 6;
        if (values == null || values.length < 1 || values[0] != columns
                || (values.length - 1) % fields != 0 || (values.length - 1) / fields > slots.size()) return null;
        ArrayList<Slot> restored = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (int i = 1; i < values.length; i += fields) {
            Slot slot = new Slot(values[i], values[i + 1], values[i + 2], values[i + 3], values[i + 4], values[i + 5],
                    savedWithZoom ? values[i + 6] : DEFAULT_ZOOM);
            if (find(slot.id) == null || !seen.add(slot.id) || !available(slot, columns, restored)) return null;
            restored.add(slot);
        }
        return withSlots(restored);
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("widget_order", Context.MODE_PRIVATE);
    }

    Slot find(int id) {
        for (Slot slot : slots) if (slot.id == id) return slot;
        return null;
    }

    int rows() {
        int bottom = 0;
        for (Slot slot : slots) bottom = Math.max(bottom, slot.bottom());
        return bottom;
    }

    WidgetLayoutState place(Slot updated) {
        if (!updated.fits(columns)) return null;
        boolean intersects = !available(updated, columns, slots);
        ArrayList<Slot> replacements = new ArrayList<>(slots.size() + 1);
        replacements.add(updated);
        // Keep the edited slot in place and move its neighbors in their original grid order.
        for (Slot slot : slots) {
            if (slot.id == updated.id) continue;
            Slot placed = intersects ? nextFreeRow(slot, columns, replacements) : slot;
            if (placed == null) return null;
            replacements.add(placed);
        }
        return withSlots(replacements);
    }

    WidgetLayoutState append(Context context, int id, AppWidgetProviderInfo info) {
        Slot shape = new Slot(id, 0, 0, Math.min(columns, span(context, info, true)), span(context, info, false));
        Slot slot = firstFit(shape, columns, slots);
        return slot == null ? null : place(slot);
    }

    WidgetLayoutState remove(int id) {
        ArrayList<Slot> remaining = new ArrayList<>(slots);
        remaining.removeIf(slot -> slot.id == id);
        return withSlots(remaining);
    }

    private WidgetLayoutState withSlots(List<Slot> updated) {
        return new WidgetLayoutState(columns, background, gapDp, showHomeEdit, showHomeTop, updated);
    }

    WidgetLayoutState homeButtons(boolean edit, boolean top) {
        return new WidgetLayoutState(columns, background, gapDp, edit, top, slots);
    }

    WidgetLayoutState appearance(int newColumns, int newColor, int newGapDp) {
        if (newColumns < 1 || newColumns > MAX_COLUMNS || newGapDp < 0 || newGapDp > MAX_GAP_DP) return null;
        if (newColumns == columns) {
            return new WidgetLayoutState(columns, newColor, newGapDp, showHomeEdit, showHomeTop, slots);
        }
        ArrayList<Slot> placements = new ArrayList<>();
        for (Slot old : slots) {
            int width = Math.min(old.width, newColumns);
            Slot slot = new Slot(old.id, Math.min(old.x, newColumns - width), old.y, width, old.height, old.contentScale, old.zoom);
            slot = nextFreeRow(slot, newColumns, placements);
            if (slot == null) return null;
            placements.add(slot);
        }
        return new WidgetLayoutState(newColumns, newColor, newGapDp, showHomeEdit, showHomeTop, placements);
    }

    private static Slot nextFreeRow(Slot candidate, int columns, List<Slot> occupied) {
        while (candidate.fits(columns)) {
            int nextRow = candidate.y;
            for (Slot slot : occupied) {
                if (candidate.overlaps(slot)) nextRow = Math.max(nextRow, slot.bottom());
            }
            if (nextRow == candidate.y) return candidate;
            candidate = candidate.at(candidate.x, nextRow);
        }
        return null;
    }

    private static Slot firstFit(Slot shape, int columns, List<Slot> occupied) {
        for (int row = shape.y; row <= MAX_ROWS - shape.height; row++) {
            for (int col = 0; col <= columns - shape.width; col++) {
                Slot candidate = shape.at(col, row);
                if (available(candidate, columns, occupied)) return candidate;
            }
        }
        return null;
    }

    private static boolean available(Slot candidate, int columns, List<Slot> occupied) {
        if (!candidate.fits(columns)) return false;
        for (Slot slot : occupied) {
            if (slot.id != candidate.id && candidate.overlaps(slot)) return false;
        }
        return true;
    }

    private static boolean validScale(int percent) {
        return percent >= MIN_CONTENT_SCALE && percent <= MAX_CONTENT_SCALE;
    }

    private static boolean validZoom(int percent) {
        return percent >= MIN_ZOOM && percent <= MAX_ZOOM;
    }

    static int span(Context context, AppWidgetProviderInfo info, boolean horizontal) {
        if (info == null) return horizontal ? DEFAULT_COLUMNS : 2;
        int requested = horizontal ? info.targetCellWidth : info.targetCellHeight;
        float density = context.getResources().getDisplayMetrics().density;
        int fallback = Math.round((horizontal ? info.minWidth : info.minHeight) / (density * 72));
        int maximum = horizontal ? MAX_COLUMNS : MAX_SLOT_HEIGHT;
        return Math.max(1, Math.min(maximum, requested > 0 ? requested : fallback));
    }

    static String label(Context context, AppWidgetProviderInfo info) {
        String name;
        try {
            name = info.loadLabel(context.getPackageManager());
        } catch (RuntimeException missing) {
            name = null;
        }
        if (name == null || name.trim().isEmpty()) return info.provider.getShortClassName();
        String clean = name.replaceAll("[\\p{Cc}\\p{Cf}]", "").trim();
        if (clean.isEmpty()) return info.provider.getShortClassName();
        return clean.substring(0, Math.min(128, clean.length()));
    }
}

