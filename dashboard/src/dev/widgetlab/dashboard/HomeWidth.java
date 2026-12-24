package dev.widgetlab.dashboard;

/** Picks a width supplied by the launcher, keeping the last used home when its size changes. */
final class HomeWidth {
    private final float available;
    private final int lastId;
    private final float lastWidth;
    private int best = -1;
    private float distance = Float.MAX_VALUE;
    private float width;

    HomeWidth(float available, int lastId, float lastWidth) {
        this.available = available;
        this.lastId = lastId;
        this.lastWidth = lastWidth;
    }

    void consider(int id, float candidate) {
        if (!Float.isFinite(candidate) || candidate <= 0) return;
        // A click identifies the precise responsive RemoteViews variant. Otherwise prefer
        // a variant that fits this display to a wider (usually landscape) alternative.
        int priority = (id == lastId ? 2 : 0) + (candidate <= available + 1 ? 1 : 0);
        if (id == lastId && lastWidth == candidate) priority = 4;
        float delta = Math.abs(available - candidate);
        if (priority > best || (priority == best && delta < distance)) {
            width = candidate;
            distance = delta;
            best = priority;
        }
    }

    float value() {
        return best == -1 ? 0 : width;
    }
}
