package dev.widgetlab.dashboard;

import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;

import java.util.ArrayList;
import java.util.List;

/** Enlarges visible artwork into its own padding, using the same pixels and bounds sent to Home. */
final class WidgetScreenFit {
    private static final int SAMPLE_LIMIT = 256;
    private static final int EDGE_THRESHOLD = 16;
    private static final int BACKGROUND_TOLERANCE = 7;
    private static final int MAX_REGIONS = 160;
    private static final float[] CENTRE_THEN_SIDES = {.5f, 0f, 1f};

    enum Result { ORIGINAL, ENLARGED, NO_SPACE }

    private WidgetScreenFit() {}

    static Result enlarge(Bitmap bitmap, int zoom, WidgetControls.Actions actions) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        if (zoom <= 100) return Result.ORIGINAL;
        if (width < 12 || height < 12) return Result.NO_SPACE;

        float ratio = Math.min(1f, SAMPLE_LIMIT / (float) Math.max(width, height));
        int scanWidth = Math.max(1, Math.round(width * ratio));
        int scanHeight = Math.max(1, Math.round(height * ratio));
        Bitmap sample = Bitmap.createScaledBitmap(bitmap, scanWidth, scanHeight, true);
        int[] scan = new int[scanWidth * scanHeight];
        sample.getPixels(scan, 0, scanWidth, 0, 0, scanWidth, scanHeight);
        if (sample != bitmap) sample.recycle();
        List<Rect> candidates = regions(scan, scanWidth, scanHeight);
        if (candidates.isEmpty()) return Result.NO_SPACE;

        int[] pixels = new int[width * height];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        Rect frame = new Rect(0, 0, width, height);
        List<Rect> hitBoxes = new ArrayList<>();
        for (WidgetControls.Target target : actions.controls) hitBoxes.add(pixels(target.bounds, width, height));
        if (actions.primary != null) hitBoxes.add(pixels(actions.primary.bounds, width, height));

        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        paint.setBlendMode(BlendMode.SRC);
        List<Rect> painted = new ArrayList<>();
        for (Rect candidate : candidates) {
            Rect source = sourceRect(candidate, 1, width, height, scanWidth, scanHeight);
            RectF destination = fit(source, zoom, frame, pixels, hitBoxes, painted);
            if (destination == null) {
                source = sourceRect(candidate, 0, width, height, scanWidth, scanHeight);
                destination = fit(source, zoom, frame, pixels, hitBoxes, painted);
            }
            if (destination == null) continue;
            Bitmap art = Bitmap.createBitmap(pixels, source.top * width + source.left, width,
                    source.width(), source.height(), Bitmap.Config.ARGB_8888);
            canvas.drawBitmap(art, null, destination, paint);
            art.recycle();
            painted.add(outside(destination));
        }
        return painted.isEmpty() ? Result.NO_SPACE : Result.ENLARGED;
    }

    private static RectF fit(Rect source, int requested, Rect frame, int[] pixels,
                             List<Rect> hits, List<Rect> painted) {
        if (!frame.contains(source) || source.width() <= 2 || source.height() <= 2) return null;
        int width = frame.width();
        Rect inner = new Rect(source);
        inner.inset(1, 1);
        int background = pixels[source.top * width + source.left];
        // Check the full-resolution border before treating the enclosed artwork as one piece.
        if (!quietRing(pixels, width, source, inner, background)) return null;
        int good = 100;
        int high = requested;
        RectF fitted = null;
        while (good < high) {
            int trial = (good + high + 1) / 2;
            RectF destination = findRoom(source, trial, frame, pixels, background, hits, painted);
            if (destination != null) {
                good = trial;
                fitted = destination;
            } else high = trial - 1;
        }
        return fitted;
    }

    private static RectF findRoom(Rect source, int zoom, Rect frame, int[] pixels, int background,
                                  List<Rect> hits, List<Rect> painted) {
        float extraWidth = source.width() * ((zoom - 100) / 100f);
        float extraHeight = source.height() * ((zoom - 100) / 100f);
        // A date printed just below a divider can grow down into its own row.
        for (float x : CENTRE_THEN_SIDES) {
            for (float y : CENTRE_THEN_SIDES) {
                RectF destination = new RectF(source.left - extraWidth * x, source.top - extraHeight * y,
                        source.right + extraWidth * (1f - x), source.bottom + extraHeight * (1f - y));
                Rect target = outside(destination);
                if (frame.contains(target) && keepsHits(source, target, hits) && clearOf(target, painted)
                        && quietRing(pixels, frame.width(), target, source, background)) return destination;
            }
        }
        return null;
    }

    private static boolean keepsHits(Rect source, Rect target, List<Rect> hits) {
        // Preserve the meaning of the original click regions, including smaller buttons inside a card.
        for (Rect hit : hits) {
            if (Rect.intersects(hit, target) && (!hit.contains(source) || !hit.contains(target))) return false;
        }
        return true;
    }

    private static boolean clearOf(Rect target, List<Rect> painted) {
        for (Rect other : painted) if (Rect.intersects(target, other)) return false;
        return true;
    }

    private static boolean quietRing(int[] pixels, int stride, Rect outer, Rect inner, int color) {
        for (int y = outer.top; y < outer.bottom; y++) {
            int row = y * stride;
            if (y < inner.top || y >= inner.bottom) {
                if (!same(pixels, row + outer.left, row + outer.right, color)) return false;
            } else if (!same(pixels, row + outer.left, row + inner.left, color)
                    || !same(pixels, row + inner.right, row + outer.right, color)) return false;
        }
        return true;
    }

    private static boolean same(int[] pixels, int start, int end, int color) {
        for (int i = start; i < end; i++) {
            int pixel = pixels[i];
            if (pixel == color) continue;
            // Allow small color fluctuations in a flat background while protecting edges and alpha.
            if ((pixel >>> 24) != (color >>> 24) || colorDistance(pixel, color) > BACKGROUND_TOLERANCE) return false;
        }
        return true;
    }

    private static int colorDistance(int a, int b) {
        int blue = Math.abs((a & 255) - (b & 255));
        int green = Math.abs(((a >>> 8) & 255) - ((b >>> 8) & 255));
        int red = Math.abs(((a >>> 16) & 255) - ((b >>> 16) & 255));
        return Math.max(blue, Math.max(green, red));
    }

    private static Rect outside(RectF bounds) {
        Rect rect = new Rect();
        bounds.roundOut(rect);
        return rect;
    }

    private static Rect pixels(RectF bounds, int width, int height) {
        return outside(new RectF(bounds.left * width, bounds.top * height,
                bounds.right * width, bounds.bottom * height));
    }

    private static Rect sourceRect(Rect r, int padding, int width, int height, int scanWidth, int scanHeight) {
        float sx = width / (float) scanWidth;
        float sy = height / (float) scanHeight;
        return outside(new RectF((r.left - padding) * sx, (r.top - padding) * sy,
                (r.right + padding) * sx, (r.bottom + padding) * sy));
    }

    private static List<Rect> regions(int[] pixels, int width, int height) {
        boolean[] edges = new boolean[pixels.length];
        markEdges(edges, pixels, width, height, 1, width);
        markEdges(edges, pixels, height, width, width, 1);

        List<Rect> regions = new ArrayList<>();
        int[] queue = new int[pixels.length];
        for (int i = 0; i < edges.length && regions.size() < MAX_REGIONS; i++) {
            if (!edges[i]) continue;
            int size = 1;
            queue[0] = i;
            edges[i] = false;
            Rect area = new Rect(i % width, i / width, i % width + 1, i / width + 1);
            for (int index = 0; index < size; index++) {
                int x = queue[index] % width;
                int y = queue[index] / width;
                area.union(x, y, x + 1, y + 1);
                for (int row = Math.max(0, y - 1); row <= Math.min(height - 1, y + 1); row++) {
                    // Nearby strokes in one line should grow together, including gaps between letters.
                    for (int col = Math.max(0, x - 2); col <= Math.min(width - 1, x + 2); col++) {
                        int next = row * width + col;
                        if (edges[next]) {
                            edges[next] = false;
                            queue[size++] = next;
                        }
                    }
                }
            }
            if (size >= 7 && area.width() >= 2 && area.height() >= 3) regions.add(area);
        }
        return regions;
    }

    private static void markEdges(boolean[] edges, int[] pixels, int lineLength, int lines,
                                  int along, int across) {
        for (int line = 1; line < lines; line++) {
            int base = line * across;
            int start = -1;
            for (int i = 0; i <= lineLength; i++) {
                int at = base + i * along;
                if (i < lineLength && contrast(pixels[at], pixels[at - across])) {
                    if (start == -1) start = i;
                } else if (start != -1) {
                    // Long straight borders still block growth in the original pixels.
                    if (i - start <= Math.max(12, lineLength / 3)) {
                        for (int j = start; j < i; j++) {
                            int edge = base + j * along;
                            edges[edge] = true;
                            edges[edge - across] = true;
                        }
                    }
                    start = -1;
                }
            }
        }
    }

    private static boolean contrast(int a, int b) {
        int alphaA = a >>> 24;
        int alphaB = b >>> 24;
        if (Math.abs(alphaA - alphaB) >= EDGE_THRESHOLD) return true;
        int alpha = Math.min(alphaA, alphaB);
        if (alpha == 0) return false;
        return colorDistance(a, b) * alpha >= EDGE_THRESHOLD * 255;
    }
}
