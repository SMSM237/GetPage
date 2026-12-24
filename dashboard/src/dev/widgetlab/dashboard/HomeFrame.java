package dev.widgetlab.dashboard;

import android.graphics.Bitmap;
import android.net.Uri;

import java.util.List;

final class HomeFrame {
    final WidgetRenderSize size;
    final android.util.SizeF layoutSize;
    final int appliedZoom;
    final WidgetMotion motion;
    final Uri image;
    final Bitmap fallback;
    final int pixelsWide;
    final int pixelsHigh;
    final String accessibilityText;
    final WidgetControls.Target primary;
    final List<WidgetControls.Target> controls;

    HomeFrame(WidgetRenderSize size, LiveWidgetView.Preview preview, Uri image, Bitmap fallback) {
        this.size = size;
        this.layoutSize = preview.layoutSize;
        this.appliedZoom = preview.appliedZoom;
        this.motion = preview.motion;
        this.image = image;
        this.fallback = fallback;
        this.pixelsWide = image == null ? fallback.getWidth() : preview.bitmap.getWidth();
        this.pixelsHigh = image == null ? fallback.getHeight() : preview.bitmap.getHeight();
        this.accessibilityText = preview.accessibilityText;
        this.primary = preview.primary;
        this.controls = preview.controls;
    }

    private HomeFrame(HomeFrame frame) {
        size = frame.size;
        layoutSize = frame.layoutSize;
        appliedZoom = frame.appliedZoom;
        image = frame.image;
        fallback = frame.fallback;
        pixelsWide = frame.pixelsWide;
        pixelsHigh = frame.pixelsHigh;
        accessibilityText = frame.accessibilityText;
        primary = frame.primary;
        controls = frame.controls;
        motion = null;
    }

    HomeFrame still() {
        return motion == null ? this : new HomeFrame(this);
    }

    boolean hasAction(String key) {
        if (key == null) return false;
        if (primary != null && key.equals(primary.key)) return true;
        for (WidgetControls.Target control : controls) if (key.equals(control.key)) return true;
        return false;
    }

    boolean sameContent(HomeFrame other, boolean playing) {
        if (other == null || appliedZoom != other.appliedZoom || !layoutSize.equals(other.layoutSize)
                || (motion == null ? other.motion != null : !motion.sameSource(other.motion))
                || !size.matches(other.size) || (!playing && !accessibilityText.equals(other.accessibilityText))
                || !sameTarget(primary, other.primary) || controls.size() != other.controls.size()) return false;
        for (int i = 0; i < controls.size(); i++) {
            if (!sameTarget(controls.get(i), other.controls.get(i))) return false;
        }
        // A clock changing within the same delivery must not restart an adjacent slideshow.
        return (playing && motion != null) || (image != null ? image.equals(other.image)
                : other.fallback != null && fallback.sameAs(other.fallback));
    }

    private static boolean sameTarget(WidgetControls.Target first, WidgetControls.Target second) {
        return first == second || (first != null && second != null && first.key.equals(second.key)
                && first.label.equals(second.label) && first.bounds.equals(second.bounds));
    }
}
