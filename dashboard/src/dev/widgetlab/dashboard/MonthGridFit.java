package dev.widgetlab.dashboard;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A month can have a native header and a pre-painted body. Work in the provider's
 * original coordinates so a week stays in its row and a date stays in its column.
 * All bounds are half open. Planning is read-only, including a failed probe.
 */
final class MonthGridFit {
    static final class Patch {
        final int left, top, right, bottom;
        final float x, y, width, height;

        Patch(int left, int top, int right, int bottom,
              float x, float y, float width, float height) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
        }
    }

    static final class Fill {
        final int color;
        final float x, y, width, height, radius;

        Fill(int color, float x, float y, float width, float height, float radius) {
            this.color = color;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.radius = radius;
        }
    }

    private static final class Band {
        final int first, end;
        Band(int first, int end) { this.first = first; this.end = end; }
    }

    private final int[] pixels;
    private final int w, h, paper;
    private final int radius;
    private final List<Band> rules = new ArrayList<>();
    final List<Part> parts = new ArrayList<>();
    final List<Patch> patches = new ArrayList<>();
    final List<Fill> fills = new ArrayList<>();
    int percent = 100;
    private int gridLeft, gridRight, pitch;

    private MonthGridFit(int[] pixels, int width, int height, int radius) {
        this.pixels = pixels;
        w = width;
        h = height;
        this.radius = Math.min(Math.min(w, h) / 2, radius);
        paper = majority(h / 3, h);
    }

    static MonthGridFit plan(int[] pixels, int width, int height, int radius, int requested, int[][] buttons) {
        MonthGridFit grid = new MonthGridFit(pixels, width, height, radius);
        if (requested <= 100 || width < 140 || height < 120 || !grid.findWeeks()) return grid;
        if (!grid.readCells() || !grid.readHeader(buttons)) return grid;
        int limit = 150;
        for (Part part : grid.parts) limit = Math.min(limit, part.maximum());
        if (limit <= 100) return grid;
        grid.percent = Math.min(limit, requested);
        float scale = grid.percent / 100f;
        MonthEventLayout events = new MonthEventLayout(pixels, width, grid, scale, limit / 100f);
        for (Part part : grid.parts) {
            if (part.event()) events.add(part);
            else grid.place(part, scale);
        }
        events.place();
        return grid;
    }

    private int majority(int top, int bottom) {
        int value = 0, votes = 0;
        for (int i = 0; i < 17; i++) {
            int y = top + (bottom - top) * (2 * i + 1) / 34;
            for (int j = 1; j < 40; j++) {
                int sample = pixels[w * y + w * j / 40];
                if (votes == 0) value = sample;
                votes += value == sample ? 1 : -1;
            }
        }
        return value;
    }

    static boolean different(int a, int b) {
        return a != b && (Math.abs((a & 255) - (b & 255)) > 8
                || Math.abs((a >>> 8 & 255) - (b >>> 8 & 255)) > 8
                || Math.abs((a >>> 16 & 255) - (b >>> 16 & 255)) > 8
                || Math.abs((a >>> 24) - (b >>> 24)) > 8);
    }

    private boolean ink(int x, int y) {
        return different(pixels[y * w + x], paper);
    }

    // Ignore rounded corners and require four to six evenly spaced week dividers.
    private boolean findWeeks() {
        List<Band> lines = new ArrayList<>();
        int start = -1;
        for (int y = h / 18; y < h; y++) {
            int marks = 0;
            for (int i = 3; i < 48; i++) if (ink(w * i / 50, y)) marks++;
            if (marks >= 38) {
                if (start < 0) start = y;
            } else if (start >= 0) {
                int maxRule = Math.max(5, h / 90);
                // A separately tinted header can run right up to the first divider.
                if (start == h / 18 && y - start > maxRule) {
                    int edge = y - 1;
                    while (edge > y - maxRule && !different(pixels[edge * w + w / 3], pixels[(edge - 1) * w + w / 3])) {
                        edge--;
                    }
                    if (edge > y - maxRule) start = edge;
                }
                if (y - start <= maxRule) lines.add(new Band(start, y));
                start = -1;
            }
        }
        if (lines.size() < 4 || lines.size() > 32) return false;
        for (int n = 6; n >= 4 && rules.isEmpty(); n--) {
            for (int i = 0; i + n <= lines.size(); i++) {
                Band first = lines.get(i);
                if (first.first > h * .43f) break;
                int step = Math.round((lines.get(i + n - 1).first - first.first) / (n - 1f));
                if (Math.abs(h - first.first - step * n) > step * .28f) continue;
                boolean regular = true;
                for (int j = 1; j < n; j++) {
                    if (Math.abs(lines.get(i + j).first - first.first - j * step) > Math.max(4, step / 16)) regular = false;
                }
                if (!regular) continue;
                rules.addAll(lines.subList(i, i + n));
                pitch = step;
                break;
            }
        }
        if (rules.isEmpty() || pitch < 20) return false;
        int[] edges = new int[rules.size()];
        for (int i = 0; i < rules.size(); i++) {
            Band rule = rules.get(i);
            int y = (rule.first + rule.end) / 2;
            int a = w / 12, b = w - 1 - a;
            while (a > 0 && ink(a - 1, y)) a--;
            while (b < w - 1 && ink(b + 1, y)) b++;
            edges[i] = (a + w - 1 - b) / 2;
        }
        Arrays.sort(edges);
        gridLeft = edges[edges.length / 2];
        gridRight = w - gridLeft;
        return gridRight - gridLeft >= 7 * 16;
    }

    private boolean readCells() {
        int dates = 0;
        for (int i = 0; i < rules.size(); i++) {
            Band line = rules.get(i);
            int edge = Math.max(1, w / 300);
            int bottom = i + 1 < rules.size() ? rules.get(i + 1).first - edge : Math.min(h - edge, line.first + pitch);
            for (int col = 0; col < 7; col++) {
                int left = gridLeft + Math.round(col * (gridRight - gridLeft) / 7f);
                int right = gridLeft + Math.round((col + 1) * (gridRight - gridLeft) / 7f);
                if (readDay(left, right, line.end + edge, bottom)) dates++;
                else {
                    // Some providers do not draw the neighbouring month's dates.
                    if (i != 0 && i != rules.size() - 1) return false;
                    for (int y = line.end + edge; y < bottom; y++) {
                        if (rowInk(left + edge, right - edge, y)) return false;
                    }
                }
            }
        }
        return dates >= 28;
    }

    private boolean rowInk(int left, int right, int y) {
        for (int x = left; x < right; x++) if (ink(x, y)) return true;
        return false;
    }

    private boolean columnInk(int x, int top, int bottom, int bg) {
        for (int y = top; y < bottom; y++) if (different(pixels[y * w + x], bg)) return true;
        return false;
    }

    // Keep the outline around today out of the ink used to size the number.
    private boolean border(int x, int top, int bottom) {
        int n = 0;
        for (int i = 2; i < 18; i++) if (ink(x, top + i * (bottom - top) / 20)) n++;
        return n >= 14;
    }

    private boolean readDay(int left, int right, int top, int bottom) {
        int cw = right - left, ch = bottom - top;
        int midL = left + cw / 4, midR = right - cw / 4;
        int l = left, r = right;
        for (int k = 0; k < cw / 8; k++) {
            if (border(left + k, top, bottom)) l = left + k + 2;
            if (border(right - 1 - k, top, bottom)) r = right - k - 2;
        }
        boolean framed = l > left && r < right;
        if (framed) {
            bottom -= Math.max(2, cw / 9);
            int trimEnd = top + ch / 14;
            for (int y = top; y < trimEnd; y++) {
                int count = 0;
                for (int x = midL; x < midR; x++) if (ink(x, y)) count++;
                if (count * 5 > (midR - midL) * 4) top = y + 1;
            }
        }
        if (bottom - top < 10) return false;
        int y0 = top, y1;
        // Ignore the thin antialiased edge of a rule. A date has several scan lines.
        do {
            while (y0 < bottom && !rowInk(midL, midR, y0)) y0++;
            y1 = y0;
            while (y1 < bottom && rowInk(midL, midR, y1)) y1++;
            if (y1 - y0 >= 3) break;
            y0 = y1;
        } while (y0 < bottom);
        if (y0 >= top + ch * .32f) return false;
        if (y1 - y0 < 3 || y1 - y0 > ch * .52f) return false;
        int x0 = midL, x1 = midR;
        while (x0 < x1 && !columnInk(x0, y0, y1, paper)) x0++;
        while (x1 > x0 && !columnInk(x1 - 1, y0, y1, paper)) x1--;
        while (x0 > l && columnInk(x0 - 1, y0, y1, paper)) x0--;
        while (x1 < r && columnInk(x1, y0, y1, paper)) x1++;
        if (x1 <= x0 || x1 - x0 > cw * .73f) return false;

        int eventTop = y1;
        while (eventTop < bottom && !rowInk(l, r, eventTop)) eventTop++;
        int end = bottom;
        int margin = Math.max(1, w / 160);
        while (end > eventTop) {
            int inset = curve(Math.max(0, h - end - margin)) + margin;
            int a = Math.max(l, inset), b = Math.min(r, w - inset);
            int count = 0;
            for (int x = a; x < b && count < 3; x++) if (ink(x, end - 1)) count++;
            if (count >= 3) break;
            end--;
        }
        // Keep thin final strokes, even if the very last line has only one pixel.
        if (end > eventTop) {
            while (end < bottom && rowInk(l, r, end)) end++;
        }
        int extent = eventTop < end ? end : y1;
        // Reserve the bottom corners for the final mask, without constraining the
        // whole last row when its text is well above the curve.
        int floor = bottom;
        if (l < radius || r > w - radius) floor = Math.min(floor, h - radius);
        parts.add(new Part(x0, y0, x1, y1, paper, l, r, y0, floor, extent));
        if (eventTop < end) {
            int a = l, b = r;
            while (a < b && !columnInk(a, eventTop, end, paper)) a++;
            while (b > a && !columnInk(b - 1, eventTop, end, paper)) b--;
            parts.add(new Part(a, eventTop, b, end, paper, l, r, y0, floor, extent));
        }
        return true;
    }

    // Month and weekday labels keep their original centers. Split only at empty
    // gutters, and reserve each header action's original hit region.
    private boolean readHeader(int[][] buttons) {
        int bottom = rules.get(0).first;
        int bg = majority(0, bottom);
        int inset = Math.max(gridLeft, w / 40);
        int[] rows = new int[bottom];
        for (int y = Math.max(1, w / 100); y < bottom - Math.max(1, w / 180); y++) {
            int edge = Math.max(inset, curve(y - w / 200) + w / 200);
            for (int x = edge; x < w - edge; x++) if (different(pixels[y * w + x], bg)) rows[y]++;
        }
        int gap = 0, middle = 0;
        for (int y = 0; y < bottom; ) {
            if (rows[y] != 0) { y++; continue; }
            int start = y;
            while (y < bottom && rows[y] == 0) y++;
            int center = (start + y) / 2;
            if (center > bottom / 4 && center < bottom * 4 / 5 && y - start > gap) {
                middle = center;
                gap = y - start;
            }
        }
        if (gap == 0) return false;
        for (int row = 0; row < 2; row++) {
            int top = row == 0 ? 0 : middle;
            int end = row == 0 ? middle : bottom;
            int a = top, b = end;
            while (a < b && rows[a] == 0) a++;
            while (b > a && rows[b - 1] == 0) b--;
            if (b - a < 2) return false;
            int edge = Math.max(inset, curve(a));
            List<Band> words = new ArrayList<>();
            int x = edge;
            while (x < w - edge) {
                if (!columnInk(x, a, b, bg)) { x++; continue; }
                int start = x, last = x;
                for (; x < w - edge && x - last <= Math.max(3, w / 48); x++) {
                    if (columnInk(x, a, b, bg)) last = x;
                }
                words.add(new Band(start, last + 1));
            }
            if (words.size() < (row == 0 ? 1 : 7) || words.size() > 14) return false;
            for (int i = 0; i < words.size(); i++) {
                Band word = words.get(i);
                int l = i == 0 ? edge : (words.get(i - 1).end + word.first) / 2;
                int r = i == words.size() - 1 ? w - edge : (words.get(i + 1).first + word.end) / 2;
                int cx = (word.first + word.end) / 2, cy = (a + b) / 2;
                for (int[] button : buttons) {
                    if (cx < button[0] || cx >= button[2] || cy < button[1] || cy >= button[3]) continue;
                    l = Math.max(l, Math.min(word.first, button[0]));
                    r = Math.min(r, Math.max(word.end, button[2]));
                }
                int yMin = Math.max(top, curve(Math.min(l, w - r)));
                parts.add(new Part(word.first, a, word.end, b, bg, l, r, Math.min(a, yMin), end, 0));
            }
        }
        return true;
    }

    private int curve(int d) {
        if (d >= radius) return 0;
        return radius - (int)Math.sqrt((long)d * (2 * radius - d));
    }

    // Vertical capacity is shared across the grid. A long title must not change
    // the size of just that day's number.
    static final class Part {
        final int l, t, r, b, bg;
        final int minX, maxX, minY, maxY;
        final int dayEnd; // zero for independently centred header labels

        Part(int l, int t, int r, int b, int bg, int minX, int maxX, int minY, int maxY, int dayEnd) {
            this.l = l;
            this.t = t;
            this.r = r;
            this.b = b;
            this.bg = bg;
            this.minX = minX;
            this.maxX = maxX;
            this.minY = minY;
            this.maxY = maxY;
            this.dayEnd = dayEnd;
        }

        boolean event() { return dayEnd > 0 && t > minY; }

        int maximum() {
            int height = dayEnd > 0 ? dayEnd - minY : b - t;
            int vertical = (maxY - minY) * 100 / height;
            return event() ? vertical : Math.min(vertical, (maxX - minX) * 100 / (r - l));
        }
    }

    private void place(Part p, float scale) {
        float height = (p.b - p.t) * scale;
        float y = p.dayEnd > 0 ? p.minY + (p.t - p.minY) * scale
                : Math.max(p.minY, Math.min(p.maxY - height, (p.t + p.b - height) / 2));
        float width = (p.r - p.l) * scale;
        float x = Math.max(p.minX, Math.min(p.maxX - width, (p.l + p.r - width) / 2));
        patches.add(new Patch(p.l, p.t, p.r, p.b, x, y, width, height));
    }
}
