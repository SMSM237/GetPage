package dev.widgetlab.dashboard;

import android.util.SizeF;

final class WidgetRenderSize {
    final SizeF display;
    final SizeF content;
    final int scale;
    final int zoom;

    WidgetRenderSize(SizeF display, int scale, int zoom) {
        this.display = display;
        this.scale = scale;
        this.zoom = zoom;
        float factor = scale / 100f;
        content = scale == 100 ? display : new SizeF(display.getWidth() / factor, display.getHeight() / factor);
    }

    boolean matches(WidgetRenderSize other) {
        return other != null && scale == other.scale && zoom == other.zoom && display.equals(other.display);
    }

    float canvasScale() {
        return Math.min(1f, zoom / 100f);
    }
}
