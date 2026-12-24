package dev.widgetlab.dashboard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static dev.widgetlab.dashboard.MonthGridFit.different;

/** Month-wide layout for the text already painted in a provider's day cells. */
final class MonthEventLayout {
    private final int[] pixels;
    private final int stride;
    private final MonthGridFit output;
    private final float scale, maximum;
    private final List<Day> days = new ArrayList<>();
    private final List<Integer> heights = new ArrayList<>();

    MonthEventLayout(int[] pixels, int stride, MonthGridFit output, float scale, float maximum) {
        this.pixels = pixels;
        this.stride = stride;
        this.output = output;
        this.scale = scale;
        this.maximum = maximum;
    }

    void add(MonthGridFit.Part cell) {
        days.add(new Day(cell));
    }

    void place() {
        // Short titles can have a different source size as well. Measure them
        // alongside the long ones, before committing any destination rectangle.
        Collections.sort(heights);
        int target = heights.isEmpty() ? 0 : Math.round(heights.get(heights.size() / 2) * scale);
        // At a smaller height each line needs the same or fewer rows. Search the
        // whole month, so one crowded day never shrinks only its own title.
        int lo = 0, hi = target;
        while (lo < hi) {
            int h = (lo + hi + 1) / 2;
            boolean fits = true;
            for (Day d : days) {
                if (!d.fit(h)) { fits = false; break; }
            }
            if (fits) lo = h;
            else hi = h - 1;
        }
        for (Day d : days) d.place(lo);
    }

    private final class Day {
        final MonthGridFit.Part cell;
        final List<Event> events = new ArrayList<>();
        final float start;
        final int width;
        boolean hasTitles;

        Day(MonthGridFit.Part cell) {
            this.cell = cell;
            width = cell.maxX - cell.minX;
            start = cell.minY + (cell.t - cell.minY) * scale;
            for (int top = cell.t; top < cell.b; ) {
                int bottom = top + 1;
                while (bottom < cell.b && ink(cell.l, cell.r, bottom, cell.bg)) bottom++;
                Event entry = new Event(this, top, bottom);
                events.add(entry);
                hasTitles |= !entry.lines.isEmpty();
                top = bottom;
                while (top < cell.b && !ink(cell.l, cell.r, top, cell.bg)) top++;
            }
        }

        boolean fit(int h) {
            if (!hasTitles) return true;
            // Reserve the date and any non-event annotations at their maximum.
            // Otherwise the last 1% slider step can remove space and shrink text.
            float space = cell.maxY - (float)Math.ceil(cell.minY + (cell.t - cell.minY) * maximum);
            for (Event e : events) {
                if (e.lines.isEmpty()) {
                    space -= (e.b - e.t) * e.rawRatio(maximum);
                } else {
                    if (!e.fit(h)) return false;
                    space -= e.height + 2 * padding(h);
                }
            }
            return space >= (events.size() - 1) * separator(h);
        }

        void place(int h) {
            if (h == 0 || !hasTitles || !fit(h)) {
                // Calendar annotations such as a centred lunar date stay intact.
                float ratio = Math.min(scale, width / (float)(cell.r - cell.l));
                intact(cell.l, cell.t, cell.r, cell.b, start, ratio);
                return;
            }
            int padding = padding(h);
            float top = (float)Math.ceil(start);
            for (Event e : events) {
                if (e.lines.isEmpty()) {
                    float ratio = e.rawRatio(scale);
                    intact(e.l, e.t, e.r, e.b, top, ratio);
                    top += (e.b - e.t) * ratio;
                } else {
                    e.place(top, h, padding);
                    top += e.height + 2 * padding;
                }
                top += separator(h);
            }
        }

        private void intact(int l, int t, int r, int b, float top, float ratio) {
            float w = (r - l) * ratio;
            float x = Math.max(cell.minX, Math.min(cell.maxX - w, (l + r - w) / 2));
            copy(l, t, r, b, x, top, w, (b - t) * ratio);
        }
    }

    // Every day gets the same first-line inset, including days with a second title.
    private static int padding(int h) { return Math.max(1, Math.round(h * .085f)); }
    private static int separator(int h) { return Math.max(1, h / 12); }
    private static int lineGap(int h) { return Math.max(2, Math.round(h * .12f)); }

    private final class Event {
        final Day day;
        final int l, t, r, b;
        final int bg;
        final List<Line> lines = new ArrayList<>();
        int barEnd, inset, leading, space, height, sourceHeight;

        Event(Day day, int t, int b) {
            this.day = day;
            this.t = t;
            this.b = b;
            MonthGridFit.Part cell = day.cell;
            int left = cell.l, right = cell.r;
            while (left < right && blank(left, t, b, cell.bg)) left++;
            while (right > left && blank(right - 1, t, b, cell.bg)) right--;
            l = left;
            r = right;
            int h = b - t;
            bg = h >= 5 && r - l > h ? fillColor(l, t, r, b, cell.bg) : cell.bg;
            if (h < 5 || r - l < 3 || l - cell.minX >= day.width / 4) return;
            int low = t, high = b;
            barEnd = l;
            if (bg != cell.bg) {
                // Identify solid gutters just inside the rounded ends of a chip.
                int trim = Math.max(1, h / 7);
                low += trim;
                high -= trim;
                while (left < right && !blank(left, low, high, bg)) left++;
                while (right > left && !blank(right - 1, low, high, bg)) right--;
                if (left - l > trim + 1 || r - right > trim + 1 || right <= left) return;
                while (low > t && blank(left, low - 1, low, bg)
                        && blank(right - 1, low - 1, low, bg)) low--;
                while (high < b && blank(left, high, high + 1, bg)
                        && blank(right - 1, high, high + 1, bg)) high++;
            } else {
                int end = l;
                while (end < r && !blank(end, t, b, bg)) end++;
                if (end - l <= h * .4f && end < r) {
                    int mid = (l + end) / 2;
                    int color = pixels[((t + b) / 2) * stride + mid];
                    // Rounded stripe ends include several anti-aliased rows.
                    int cap = Math.max(1, h / 7);
                    if (different(color, bg) && blank(mid, t + cap, b - cap, color)) barEnd = end;
                }
                left = barEnd;
                // Leave unresolved multi-line artwork intact.
                if (barEnd == l && h * 4 > day.width) return;
            }
            // A stripe can already span several lines of provider text.
            int first = high, end = low;
            for (int y = low; y < high; y++) {
                if (!ink(left, right, y, bg)) continue;
                if (first < end && y - end >= Math.max(3, h / 10)) {
                    lines.add(new Line(left, first, right, end, bg));
                    first = high;
                }
                first = Math.min(y, first);
                end = y + 1;
            }
            if (first < end) lines.add(new Line(left, first, right, end, bg));
            if (lines.isEmpty()) return;
            inset = Math.min((day.width - (r - l)) / 2, Math.max(1, h / 12));
            int edge = bg == cell.bg ? 0 : Math.max(2, h / 7);
            leading = barEnd > l ? lines.get(0).l - l : edge;
            space = day.width - 2 * inset - leading - edge;
            for (Line line : lines) {
                if (line.height < 4 || line.r - line.l < 3 || space < 3) {
                    lines.clear();
                    return;
                }
                sourceHeight = Math.max(sourceHeight, line.height);
            }
            // One vote and one source scale per title, even for a provider-wrapped
            // final line containing only small glyphs or punctuation.
            heights.add(sourceHeight);
        }

        float rawRatio(float zoom) { return Math.min(zoom, day.width / (float)(r - l)); }

        boolean fit(int h) {
            int rows = 0;
            for (Line line : lines) {
                if (!line.fit((float)space * sourceHeight / h)) return false;
                rows += line.cut == line.r ? 1 : 2;
            }
            height = rows * h + (rows - 1) * lineGap(h);
            return true;
        }

        void place(float top, int h, int padding) {
            float x = day.cell.minX + inset;
            float total = height + 2 * padding;
            if (bg != day.cell.bg) {
                output.fills.add(new MonthGridFit.Fill(bg, x, top, day.width - 2 * inset, total,
                        Math.max(2, (b - t) / 7)));
            } else if (barEnd > l) {
                copy(l, t, barEnd, b, x, top, barEnd - l, total);
            }
            float y = top + padding;
            float ratio = h / (float)sourceHeight;
            for (Line line : lines) {
                float inkHeight = line.height * ratio;
                float offset = (h - inkHeight) / 2;
                copy(line.l, line.t, line.cut, line.b, x + leading, y + offset, (line.cut - line.l) * ratio, inkHeight);
                y += h + lineGap(h);
                if (line.cut < line.r) {
                    copy(line.resume, line.t, line.r, line.b, x + leading, y + offset, (line.r - line.resume) * ratio, inkHeight);
                    y += h + lineGap(h);
                }
            }
        }
    }

    private final class Line {
        final int l, t, r, b, height;
        final List<int[]> gaps = new ArrayList<>();
        int cut, resume;

        Line(int left, int top, int right, int bottom, int bg) {
            t = top;
            b = bottom;
            height = b - t;
            while (left < right && blank(left, t, b, bg)) left++;
            while (right > left && blank(right - 1, t, b, bg)) right--;
            l = left;
            r = right;
            // Scan the source only once, even when testing several target heights.
            for (int x = l + 1; x < r; ) {
                if (!blank(x, t, b, bg)) { x++; continue; }
                int start = x;
                while (x < r && blank(x, t, b, bg)) x++;
                if (Math.min(start - l, r - x) >= height * .5f) gaps.add(new int[]{start, x});
            }
        }

        boolean fit(float maxWidth) {
            cut = resume = r;
            if (r - l <= maxWidth) return true;
            float best = -Float.MAX_VALUE;
            int wordGap = Math.max(3, Math.round(height * .23f));
            int firstWord = 0;
            for (int[] gap : gaps) {
                if (gap[1] - gap[0] < wordGap) continue;
                firstWord = gap[0] - l;
                break;
            }
            for (int[] gap : gaps) {
                int before = gap[0] - l, after = r - gap[1];
                if (Math.max(before, after) > maxWidth) continue;
                boolean word = gap[1] - gap[0] >= wordGap;
                int span = firstWord > maxWidth ? firstWord : before + after;
                float balance = Math.abs(before / (float)span - .60f);
                float score = (word ? 2 : 0) - 3 * balance;
                if (Math.min(before, after) < height * 1.12f) score -= 3;
                if (score > best) {
                    best = score;
                    cut = gap[0];
                    resume = gap[1];
                }
            }
            return cut != r;
        }
    }

    private boolean ink(int l, int r, int y, int bg) {
        for (int x = l; x < r; x++) if (different(pixels[y * stride + x], bg)) return true;
        return false;
    }

    private boolean blank(int x, int top, int bottom, int bg) {
        for (int y = top; y < bottom; y++) if (different(pixels[y * stride + x], bg)) return false;
        return true;
    }

    private int fillColor(int l, int t, int r, int b, int paper) {
        int start = l + (r - l) / 10, end = r - (r - l) / 10;
        int inset = Math.max(1, (b - t) / 12);
        int color = pixels[(t + inset) * stride + (l + r) / 2];
        if (!different(color, paper)) return paper;
        // A long stroke at the top of a title is not a filled background.
        // Check both edges, away from the rounded corners.
        for (int y : new int[]{t + inset, b - 1 - inset}) {
            int matches = 0;
            for (int x = start; x < end; x++) {
                if (!different(pixels[y * stride + x], color)) matches++;
            }
            if (matches * 10 < (end - start) * 9) return paper;
        }
        return color;
    }

    private void copy(int l, int t, int r, int b, float x, float y, float width, float height) {
        output.patches.add(new MonthGridFit.Patch(l, t, r, b, x, y, width, height));
    }
}
