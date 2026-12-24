package dev.widgetlab.dashboard;

import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Some providers supply one pre-drawn calendar with no reflowable text. Only use
 * unambiguous, flat gutters. Every row and label must accept the same transform
 * before the first pixel is written. Never scale a subset of dates. */
final class WidgetArtworkFit {
    private static final int MAX_BLOCKS = 160;
    private final int width;
    private final int height;
    private final int[] pixels;
    private final int background;
    private final float cornerRadius;
    private final List<Rect> blocks = new ArrayList<>();
    private final List<Rect> hits = new ArrayList<>();

    private WidgetArtworkFit(Bitmap bitmap, WidgetControls.Actions actions, int background, float radius) {
        this.background = background;
        width = bitmap.getWidth();
        height = bitmap.getHeight();
        cornerRadius = Math.min(radius, Math.min(width, height) * .5f);
        pixels = new int[width * height];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        for (WidgetControls.Target hit : actions.controls) addHit(hit.bounds);
        if (actions.primary != null) addHit(actions.primary.bounds);
    }

    static int enlargeMonth(Bitmap bitmap, int requested, WidgetControls.Actions actions, float radius, boolean probe) {
        int w = bitmap.getWidth(), h = bitmap.getHeight();
        int[] pixels = new int[w * h];
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
        int[][] buttons = new int[actions.controls.size()][4];
        for (int i = 0; i < buttons.length; i++) {
            RectF hit = actions.controls.get(i).bounds;
            buttons[i][0] = Math.round(hit.left * w);
            buttons[i][1] = Math.round(hit.top * h);
            buttons[i][2] = Math.round(hit.right * w);
            buttons[i][3] = Math.round(hit.bottom * h);
        }
        MonthGridFit grid = MonthGridFit.plan(pixels, w, h, Math.round(radius), requested, buttons);
        if (probe || grid.percent <= 100) return grid.percent;
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        paint.setBlendMode(BlendMode.SRC);
        // A whole event can become two text fragments plus a background. Erase
        // the original exactly once before drawing any of the new lines.
        for (MonthGridFit.Part original : grid.parts) {
            paint.setColor(original.bg);
            canvas.drawRect(original.l, original.t, original.r, original.b, paint);
        }
        paint.setAntiAlias(true);
        for (MonthGridFit.Fill fill : grid.fills) {
            paint.setColor(fill.color);
            canvas.drawRoundRect(fill.x, fill.y, fill.x + fill.width, fill.y + fill.height,
                    fill.radius, fill.radius, paint);
        }
        paint.setAntiAlias(false);
        int widest = 1, tallest = 1;
        for (MonthGridFit.Patch p : grid.patches) {
            widest = Math.max(widest, p.right - p.left);
            tallest = Math.max(tallest, p.bottom - p.top);
        }
        paint.setAlpha(255);
        Bitmap patch = Bitmap.createBitmap(widest, tallest, Bitmap.Config.ARGB_8888);
        RectF dst = new RectF();
        try {
            for (MonthGridFit.Patch p : grid.patches) {
                // The software canvas filters across the source rectangle's edge.
                // Clamp to this patch instead of sampling a previous label's pixels.
                patch.reconfigure(p.right - p.left, p.bottom - p.top, Bitmap.Config.ARGB_8888);
                dst.set(p.x, p.y, p.x + p.width, p.y + p.height);
                patch.setPixels(pixels, p.top * w + p.left, w, 0, 0, patch.getWidth(), patch.getHeight());
                canvas.drawBitmap(patch, null, dst, paint);
            }
        } finally {
            patch.recycle();
        }
        return grid.percent;
    }

    static int enlarge(Bitmap bitmap, int requested, WidgetControls.Actions actions, float radius) {
        int w = bitmap.getWidth(), h = bitmap.getHeight();
        if (requested <= 100 || w < 16 || h < 16) return 100;
        // Require a dominant solid background. Photos, patterns and gradients stay intact.
        int color = 0, votes = 0;
        int[] samples = new int[256];
        for (int i = 0; i < samples.length; i++) {
            int sample = bitmap.getPixel((2 * (i % 16) + 1) * w / 32, (2 * (i / 16) + 1) * h / 32);
            samples[i] = sample;
            if (votes == 0) color = sample;
            votes += sample == color ? 1 : -1;
        }
        int count = 0;
        for (int sample : samples) if (sample == color) count++;
        if (count <= samples.length / 2) return 100;
        WidgetArtworkFit fit = new WidgetArtworkFit(bitmap, actions, color, radius);
        if (!fit.partition()) return 100;
        int low = 100, high = requested;
        while (low < high) {
            int trial = (low + high + 1) / 2;
            if (fit.fits(trial)) low = trial;
            else high = trial - 1;
        }
        if (low > 100) fit.paint(bitmap, low);
        return low;
    }

    private void addHit(RectF hit) {
        hits.add(new Rect(Math.round(hit.left * width), Math.round(hit.top * height),
                Math.round(hit.right * width), Math.round(hit.bottom * height)));
    }

    // Keep horizontal rules in place. Identify full-resolution lines of ink, then words
    // within each line, retaining every component (including a lone digit or a dot).
    private boolean partition() {
        boolean[] columns = new boolean[width];
        int start = -1;
        for (int y = 0; y <= height; y++) {
            boolean ink = false;
            if (y < height) {
                int end = (y + 1) * width;
                for (int i = y * width; i < end; i++) {
                    if (pixels[i] != background) {
                        ink = true;
                        columns[i % width] = true;
                    }
                }
            }
            if (ink && start < 0) start = y;
            if (ink || start < 0) continue;
            int line = y - start;
            int first = 0, last = width - 1;
            while (!columns[first]) first++;
            while (!columns[last]) last--;
            boolean rule = line <= Math.max(6, height / 80) && last - first > width * .65f;
            for (int x = first; rule && x <= last; x++) rule = columns[x];
            if (!rule) {
                int begin = first, previous = first;
                for (int x = first + 1; x <= last + 1; x++) {
                    if (x <= last && !columns[x]) continue;
                    if (x > last || x - previous > Math.max(5, line / 2)) {
                        if (blocks.size() == MAX_BLOCKS || begin < 2 || previous >= width - 2
                                || start < 2 || y > height - 2) return false;
                        blocks.add(new Rect(begin - 1, start - 1, previous + 2, y + 1));
                        begin = x;
                    }
                    previous = x;
                }
            }
            start = -1;
            Arrays.fill(columns, false);
        }
        return !blocks.isEmpty();
    }

    private static RectF scaled(Rect source, int zoom) {
        float dx = source.width() * (zoom - 100) / 200f;
        float dy = source.height() * (zoom - 100) / 200f;
        RectF target = new RectF(source);
        target.inset(-dx, -dy);
        return target;
    }

    private boolean fits(int zoom) {
        List<Rect> used = new ArrayList<>();
        for (Rect block : blocks) {
            Rect target = new Rect();
            scaled(block, zoom).roundOut(target);
            if (target.left < 0 || target.top < 0 || target.right > width || target.bottom > height) return false;
            float dx = Math.max(0f, cornerRadius - Math.min(target.left, width - target.right));
            float dy = Math.max(0f, cornerRadius - Math.min(target.top, height - target.bottom));
            if (dx * dx + dy * dy > cornerRadius * cornerRadius) return false;
            for (Rect hit : hits) if (Rect.intersects(hit, target) && !hit.contains(target)) return false;
            for (Rect other : used) if (Rect.intersects(other, target)) return false;
            for (int y = target.top; y < target.bottom; y++) {
                int row = width * y;
                boolean inside = y >= block.top && y < block.bottom;
                for (int x = target.left; x < target.right; x++) {
                    if (inside && x == block.left) x = block.right;
                    if (x < target.right && pixels[row + x] != background) return false;
                }
            }
            used.add(target);
        }
        return true;
    }

    private void paint(Bitmap bitmap, int zoom) {
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        paint.setBlendMode(BlendMode.SRC);
        for (Rect block : blocks) {
            Bitmap source = Bitmap.createBitmap(pixels, block.top * width + block.left, width,
                    block.width(), block.height(), Bitmap.Config.ARGB_8888);
            canvas.drawBitmap(source, null, scaled(block, zoom), paint);
            source.recycle();
        }
    }
}
