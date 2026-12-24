package dev.widgetlab.dashboard;

public final class MotionRegression {
    private static void require(boolean value) {
        if (!value) throw new AssertionError("Unexpected motion admission");
    }

    public static void main(String[] args) {
        require(MotionLimits.accepts(16, 150));
        require(MotionLimits.accepts(2, 50) && MotionLimits.accepts(32, 60_000));
        require(!MotionLimits.accepts(1, 150) && !MotionLimits.accepts(33, 150));
        require(!MotionLimits.accepts(16, 0) && !MotionLimits.accepts(16, 60_001));
        require(MotionLimits.bitmapBudget(0, 2400) == 0);
        require(MotionLimits.bitmapBudget(Integer.MAX_VALUE, Integer.MAX_VALUE) == 32 * 1024 * 1024);
        for (int[] display : new int[][]{{1080, 2400}, {720, 1600}, {1440, 3200}, {904, 2316}, {1856, 2160}}) {
            int limit = MotionLimits.bitmapBudget(display[0], display[1]);
            int screen = display[0] * display[1];
            require(limit <= screen * 4.5);
            MotionLimits images = new MotionLimits(limit);
            int width = Math.min(display[0], 920);
            int poses = Math.min(512, (int) Math.sqrt((screen - width * width * 165.0 / 384) * 384 / (165 * 16)));
            int background = width * Math.round(width * 165f / 384) * 4;
            int frame = poses * Math.round(poses * 165f / 384) * 4;
            require(images.reserve(background));
            for (int i = 0; i < 16; i++) require(images.reserve(frame));
            int total = images.used();
            require(total == background + 16 * frame);
            require(!images.reserve(-1) && !images.reserve(Integer.MAX_VALUE));
            require(images.used() == total);
            MotionLimits page = new MotionLimits(limit);
            int fits = limit / total;
            require(fits == (display[0] == 1440 || display[0] == 1856 ? 2 : 1));
            for (int i = 0; i < fits; i++) require(page.reserve(total));
            require(!page.reserve(total));
            require(page.used() == fits * total);
        }
        System.out.println("PASS layered animation: 16 poses, frame rate, 5 displays, page and overflow limits");
    }
}
