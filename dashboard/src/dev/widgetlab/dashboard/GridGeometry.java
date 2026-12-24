package dev.widgetlab.dashboard;

import android.util.SizeF;

/** Shared grid dimensions in either dp or pixels, depending on the caller. */
final class GridGeometry {
    final float gap;
    final float step;

    GridGeometry(float width, int columns, float requestedGap) {
        // On a very narrow grid, leave at least as much room for a cell as for its gap.
        gap = Math.min(requestedGap, width / (2 * columns - 1));
        step = (width + gap) / columns;
    }

    static GridGeometry reuse(GridGeometry old, float width, int columns, float requestedGap) {
        float effective = Math.min(requestedGap, width / (2 * columns - 1));
        if (old != null && old.gap == effective && old.step == (width + effective) / columns) return old;
        return new GridGeometry(width, columns, requestedGap);
    }

    float start(int index) {
        return index * step;
    }

    float span(int count) {
        return count == 0 ? 0 : start(count) - gap;
    }

    SizeF size(int columns, int rows) {
        return new SizeF(span(columns), span(rows));
    }
}
