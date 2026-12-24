package dev.widgetlab.dashboard;

/** Memory held by shared images is not accounted for in Parcel.dataSize(). */
final class MotionLimits {
    private final int limit;
    private int used;

    MotionLimits(int limit) {
        this.limit = limit;
    }

    static int bitmapBudget(int width, int height) {
        if (width <= 0 || height <= 0) return 0;
        // Frame dimensions round to whole pixels. Leave room for that rounding
        // and still keep at least a quarter of Android's 1.5-screen allowance free.
        long pixels = Math.min(8L * 1024 * 1024, (long) width * height);
        return (int) Math.min(32L * 1024 * 1024, pixels * 9 / 2);
    }

    static boolean accepts(int frames, int interval) {
        return frames >= 2 && frames <= 32 && interval >= 50 && interval <= 60_000;
    }

    boolean reserve(int bytes) {
        if (bytes <= 0 || bytes > limit - used) return false;
        used += bytes;
        return true;
    }

    int used() {
        return used;
    }
}
