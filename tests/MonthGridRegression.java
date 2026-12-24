package dev.widgetlab.dashboard;

import java.util.Arrays;

/** Synthetic pixel fixtures, without Android fonts, screenshots, calendar data or a device. */
public final class MonthGridRegression {
    private static final int WIDTH = 720;
    private static final int HEADER = 120;
    private static final int[][] BUTTONS = {{112, 0, 182, 72}};
    private final int weeks, stride, height, paper, text;
    private final int[] pixels;

    private MonthGridRegression(int weeks, int stride, int paper, int text) {
        this.weeks = weeks;
        this.stride = stride;
        this.height = HEADER + weeks * stride;
        this.paper = paper;
        this.text = text;
        this.pixels = new int[WIDTH * height];
        Arrays.fill(pixels, paper);
        draw(38, 16, 54, 28, text);
        draw(137, 18, 12, 25, text);
        for (int col = 0; col < 7; col++) draw(52 + col * 100, 82, 16, 20, text);
        for (int week = 0; week < weeks; week++) {
            int y = HEADER + week * stride;
            draw(10, y, WIDTH - 20, 2, 0xff808080);
            for (int col = 0; col < 7; col++) draw(50 + col * 100, y + 12, 20, 18, text);
        }
        // A coloured all-day bar, two schedule lines, a lunar date and today's outline.
        int top = HEADER + stride;
        draw(312, top + 38, 96, 19, 0xff88d3a0);
        draw(316, top + 42, 30, 11, 0xff102a29);
        draw(218, top + 39, 38, 14, text);
        draw(218, top + 60, 42, 14, text);
        draw(40, top + 40, 40, 13, text);
        draw(512, top + 3, 96, 2, 0xff888888);
        draw(512, top + stride - 4, 96, 2, 0xff888888);
        draw(512, top + 3, 2, stride - 6, 0xff888888);
        draw(606, top + 3, 2, stride - 6, 0xff888888);
    }

    private void draw(int x, int y, int w, int h, int color) {
        for (int line = y; line < y + h; line++) {
            Arrays.fill(pixels, WIDTH * line + x, WIDTH * line + x + w, color);
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private MonthGridFit plan(int request) {
        return MonthGridFit.plan(pixels, WIDTH, height, 28, request, BUTTONS);
    }

    private void verify(int request, int expected) {
        int[] original = pixels.clone();
        MonthGridFit grid = plan(request);
        check(Arrays.equals(original, pixels), "probe changed its input");
        check(grid.percent == expected, "expected " + expected + " got " + grid.percent);
        if (expected == 100) {
            check(grid.patches.isEmpty(), "partial zoom after failed fit");
            return;
        }
        int dates = 0, events = 0;
        boolean button = false;
        for (MonthGridFit.Patch p : grid.patches) {
            float scale = expected / 100f;
            check(p.x >= 0 && p.y >= 0 && p.x + p.width <= WIDTH + .01f
                    && p.y + p.height <= height + .01f, "patch outside canvas");
            // Event ink uses whole pixels. Headings and dates keep the original scale.
            float delta = Math.abs(p.height - (p.bottom - p.top) * scale);
            check(delta <= .501f, "incorrect scale");
            if (p.top < HEADER) {
                check(delta < .01f, "incorrect header scale");
                if (p.left == 137) {
                    button = true;
                    check(p.x >= 112 && p.x + p.width <= 182, "month button escaped");
                }
                continue;
            }
            int week = (p.top - HEADER) / stride;
            int col = (p.left - 10) / 100;
            check(p.x >= 10 + col * 100 - .01f && p.x + p.width <= 110 + col * 100 + .01f,
                    "wrong day column");
            check(p.y >= HEADER + week * stride && p.y + p.height <= HEADER + (week + 1) * stride,
                    "crossed a week divider");
            if (p.top == HEADER + week * stride + 12) {
                dates++;
                check(delta < .01f, "incorrect date scale");
                check(Math.abs(p.width - 20 * scale) < .01f, "date width");
                check(Math.abs(p.top - p.y) < .01f, "misaligned dates");
            } else events++;
        }
        check(button && dates == 7 * weeks && events >= 3, "lost date, schedule or action");
    }

    private void checkTitle(boolean chip, boolean solid, int offset) {
        // The date column [310,410) is only 100px wide. At 150% the two
        // 38px words need separate lines. A solid block has no safe break.
        int y = HEADER + 39;
        int color = 0xff336688;
        if (chip) draw(312, y, 96, 18, 0xffbde3ca);
        else draw(312, y, 3, 18, color);
        draw(320, y + 3, solid ? 84 : 38, 12, text);
        draw(366, y + 3, 38, 12, text);
        if (offset > 0) draw(317, y + offset, 34, 13, text);
        // A large blank gap before the next appointment can now be used for wrapping.
        boolean wrap = !solid;
        int[] input = pixels.clone();
        MonthGridFit grid = plan(150);
        check(grid.percent == 150 && Arrays.equals(input, pixels), "changed zoom or source");
        float first = -1, next = -1, nextBottom = -1, after = -1;
        for (MonthGridFit.Patch p : grid.patches) {
            if (p.top >= y + 64 || p.bottom <= y || p.right <= 310 || p.left >= 410) continue;
            check(p.x >= 310 && p.x + p.width <= 410.01f, "title crossed day");
            check(p.y + p.height <= HEADER + stride, "title crossed week");
            boolean word1 = p.left <= 320 && p.right > 320;
            boolean word2 = p.left <= 366 && p.right > 366;
            if (p.top <= y + 3 && p.bottom > y + 3 && (word1 || word2)) {
                float sx = p.width / (p.right - p.left), sy = p.height / (p.bottom - p.top);
                check(Math.abs(sx - sy) < .001f, "distorted title: " + sx + " vs " + sy);
                if (wrap) check(Math.abs(sx - 1.5f) < .001f, "unnecessary shrink");
                if (word1) first = p.y;
                if (word2) {
                    next = p.y;
                    nextBottom = p.y + p.height;
                }
            }
            if (offset > 0 && p.top <= y + offset && p.bottom > y + offset
                    && p.left <= 325 && p.right > 325) after = p.y;
        }
        check(first >= 0 && (wrap ? next >= first + 18 : next == first),
                "wrong line break: chip=" + chip + ", solid=" + solid + ", offset=" + offset
                        + ", line starts=" + first + " and " + next);
        if (offset > 0) check(after > nextBottom, "second event overlapped or missing");
        if (chip) {
            MonthGridFit.Fill fill = grid.fills.stream().filter(f -> f.y < HEADER + stride
                    && f.x >= 310 && f.x < 410).findFirst().orElseThrow();
            check(fill.color == 0xffbde3ca && fill.y <= first && fill.y + fill.height >= next + 12
                    && fill.x + fill.width <= 410.01f, "tint or background lost");
        }
    }

    private void checkContinuousTitle() {
        int y = HEADER + 39;
        draw(312, y, 3, 18, 0xff336688);
        // Six unspaced glyphs with an extra pixel of tracking before the last one.
        for (int i = 0; i < 6; i++) draw(320 + 14 * i + (i == 5 ? 1 : 0), y + 3, 12, 12, text);
        MonthGridFit grid = plan(150);
        int fragments = 0;
        for (MonthGridFit.Patch p : grid.patches) {
            if (p.top != y + 3 || p.left < 320 || p.right > 410) continue;
            check(p.right - p.left >= 26, "orphaned final glyph");
            check(Math.abs(p.width - 1.5f * (p.right - p.left)) < .01f, "incorrect glyph scale");
            fragments++;
        }
        check(fragments == 2, "continuous title did not wrap");
    }

    private void checkCommonEventSize(boolean joined) {
        // A provider paints a long title and a short title at different sizes.
        // Both days have a second event. A third event lives in a different week.
        int top = HEADER + 39;
        int tint = 0xffa7dcbd;
        for (int x : new int[]{310, 410}) {
            draw(x + 3, top, 4, 20, 0xff2087ab);
            // A rounded stripe has lighter ends. They are not part of the title.
            draw(x + 3, top + 1, 4, 1, 0xff45aed2);
            draw(x + 3, top + 18, 4, 1, 0xff45aed2);
            draw(x + 3, top + 21, 4, 20, 0xff345ac2);
            draw(x + 10, top + 24, 28, 13, text);
        }
        draw(320, top + 3, joined ? 84 : 43, 13, text);
        draw(370, top + 3, 34, 13, text);
        draw(420, top + 3, 34, 15, text);
        int last = top + 2 * stride;
        draw(312, last, 96, 21, tint);
        draw(316, last + 3, 37, 14, 0xff111111);
        draw(360, last + 3, 39, 14, 0xff111111);
        float previous = 0;
        for (int percent = 101; percent <= 150; percent++) {
            MonthGridFit grid = plan(percent);
            check(grid.percent == percent, "month zoom changed");
            int count = 0, firstLines = 0;
            float common = -1, end = 0, second = -1, startLeft = Float.MAX_VALUE, startRight = -1;
            for (MonthGridFit.Patch p : grid.patches) {
                if (p.left < 310 || p.left >= 510 || p.right - p.left < 15) continue;
                if (p.top < top || (p.top > top + 40 && p.top < last) || p.top > last + 20) continue;
                check(Math.abs(p.width / (p.right - p.left) - p.height / (p.bottom - p.top)) < .001f,
                        "schedule aspect changed");
                if (common < 0) common = p.height;
                check(Math.abs(p.height - common) < .01f, "different title heights: " + p.height + " and " + common);
                int column = p.left < 410 ? 310 : 410;
                check(p.x >= column && p.x + p.width <= column + 100.01f, "schedule crossed a day");
                if (p.left < 410 && p.top < top + 20) {
                    startLeft = Math.min(startLeft, p.y);
                    end = Math.max(end, p.y + p.height);
                    firstLines++;
                }
                if (p.left >= 410 && p.top < top + 20) startRight = p.y;
                if (p.left < 410 && p.top >= top + 21 && p.top < top + 40) second = p.y;
                count++;
            }
            check(count >= 5 && second > end, "missing or overlapping event");
            check(startLeft == startRight, "different first-line positions");
            check(common >= previous, "larger zoom shrank the schedule");
            previous = common;
            if (percent == 150) {
                check(firstLines == (joined ? 1 : 2), "unsafe or missing wrap");
                check(joined ? common >= 12 : common >= 19, "unnecessary global reduction");
            }
        }
    }

    private void checkProviderLines() {
        // The provider already wrapped one title. The last line has no tall
        // letters. Both fragments should retain the same isotropic transform.
        int top = HEADER + 39;
        draw(312, top, 4, 39, 0xff2087ab);
        draw(320, top + 3, 43, 13, text);
        draw(320, top + 24, 19, 9, text);
        float first = 0, last = 0;
        for (MonthGridFit.Patch p : plan(150).patches) {
            if (p.left != 320) continue;
            if (p.top == top + 3) first = p.width / 43;
            if (p.top == top + 24) last = p.width / 19;
        }
        check(first > 1 && Math.abs(last - first) < .001f, "different zoom within one title: " + first + ", " + last);
    }

    public static void main(String[] args) {
        for (int paper : new int[]{0xfffafafa, 0xff111111, 0}) {
            int ink = paper == 0xfffafafa ? 0xff171717 : 0xfff9f9f9;
            new MonthGridRegression(5, 138, paper, ink).checkCommonEventSize(false);
            new MonthGridRegression(6, 122, paper, ink).checkCommonEventSize(true);
            new MonthGridRegression(5, 138, paper, ink).checkProviderLines();
        }
        for (boolean chip : new boolean[]{false, true}) {
            for (boolean solid : new boolean[]{false, true}) {
                for (int offset : new int[]{0, 23, 50}) {
                    new MonthGridRegression(5, 150, 0xfffafafa, 0xff151515).checkTitle(chip, solid, offset);
                }
            }
        }
        for (int n = 4; n <= 6; n++) {
            for (int paper : new int[]{0xfffafafa, 0xff111111, 0}) {
                int ink = paper == 0xfffafafa ? 0xff101010 : 0xfff9f9f9;
                new MonthGridRegression(n, 136, paper, ink).checkContinuousTitle();
                MonthGridRegression m = new MonthGridRegression(n, 136, paper, ink);
                for (int z : new int[]{100, 101, 117, 131, 150}) m.verify(z, z);
                m.verify(200, 150);
                m.draw(0, 0, WIDTH, HEADER, 0xffaaeebb);
                m.verify(150, 100);
            }
        }
        MonthGridRegression narrow = new MonthGridRegression(6, 92, 0xffffffff, 0xff101010);
        // The packed weekday bounds all rows, including days without events.
        int cap = narrow.plan(150).percent;
        check(cap > 100 && cap < 150, "tight grid should limit zoom");
        narrow.verify(150, cap);
        narrow.verify(cap - 1, cap - 1);
        narrow.draw(211, HEADER + 92 + 3, 98, 88, narrow.text);
        narrow.verify(150, 100);
        MonthGridRegression empty = new MonthGridRegression(5, 145, 0xffeeeeee, 0xff111111);
        Arrays.fill(empty.pixels, empty.paper);
        empty.verify(150, 100);
        System.out.println("Month-grid zoom passed for 4/5/6 weeks, light, dark, transparent, dense, wrapped and stacked events, common title size and alignment.");
    }
}
