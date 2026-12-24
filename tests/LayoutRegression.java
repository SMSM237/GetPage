package dev.widgetlab.dashboard;

import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** Runs against the production layout and grid classes without launching Android. */
public final class LayoutRegression {
    static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }

    static WidgetLayoutState create(WidgetLayoutState.Slot... slots) throws Exception {
        var constructor = WidgetLayoutState.class.getDeclaredConstructor(
                int.class, int.class, int.class, boolean.class, boolean.class, List.class);
        constructor.setAccessible(true);
        return constructor.newInstance(4, 0, 8, false, true, List.of(slots));
    }

    static WidgetLayoutState.Slot item(int id, int x, int y) {
        return new WidgetLayoutState.Slot(id, x, y, 2, 1);
    }

    public static void main(String[] args) throws Exception {
        var target = new HomeWidth(411, 22, 266.25f);
        check(target.value()==0, "unplaced");
        target.consider(8,360);
        target.consider(22,467);
        target.consider(22,266.25f);
        target.consider(22,Float.NaN);
        check(target.value()==266.25f, "exact active variant");
        var resizedHome = new HomeWidth(411, 22, 266.25f);
        resizedHome.consider(8,360);
        resizedHome.consider(22,442);
        resizedHome.consider(22,287);
        check(resizedHome.value()==287, "resized active home");
        var removed = new HomeWidth(411, 33, 350);
        removed.consider(8,360);
        removed.consider(8,430);
        check(removed.value()==360, "removed home and orientation fallback");
        var landscape = new HomeWidth(890, 0, 0);
        landscape.consider(8,360);
        landscape.consider(8,627.8f);
        check(landscape.value()==627.8f, "landscape");
        var state = create(item(10,0,0), item(20,0,1), item(30,0,2), item(40,2,1));
        var moved = state.place(item(10,0,1));
        check(moved.find(10).y==1 && moved.find(20).y==2 && moved.find(30).y==3, "chained push");
        check(moved.find(40).y==1 && moved.find(40).x==2, "unrelated placement");
        check(state.find(20).y==1 && state.find(30).y==2, "mutated original");
        var resized = state.place(new WidgetLayoutState.Slot(10,0,0,2,3));
        check(resized.find(20).y==3 && resized.find(30).y==4, "resize did not push");
        var bottom = create(item(11,0,0), item(22,0,9998));
        check(bottom.place(item(11,0,9998))==null && bottom.find(22).y==9998, "boundary");
        check(state.restorePlacements(new int[]{4,10,0,0,2,1,99}, true)==null, "truncated snapshot");
        var old = state.restorePlacements(new int[]{4,10,0,0,2,1,99,20,0,2,2,1,100}, false);
        check(old!=null && old.find(10).contentScale==99 && old.find(10).zoom==100, "legacy");
        int[] duplicate = state.placementSnapshot();
        duplicate[8] = duplicate[1];
        check(state.restorePlacements(duplicate)==null, "duplicate id");
        check(state.place(state.find(10).withScales(100,151))==null, "zoom range");
        check(!state.sameLayout(state.homeButtons(true,true)), "button preferences");
        check(!state.sameLayout(state.appearance(4, 0, 9)), "gap preference");
        Random rng = new Random(1700);
        for (int step=0; step<5000; step++) {
            int columns = 1+rng.nextInt(8);
            int gap = rng.nextInt(25);
            var board = state.appearance(columns, rng.nextInt(), gap);
            check(board!=null, "reflow");
            var previous = board.placementSnapshot();
            int id = 10*(1+rng.nextInt(4));
            int width = 1+rng.nextInt(columns);
            var slot = new WidgetLayoutState.Slot(id, rng.nextInt(columns-width+1), rng.nextInt(12),
                    width, 1+rng.nextInt(8), 75+rng.nextInt(51), 75+rng.nextInt(76));
            state = board.place(slot);
            check(Arrays.equals(previous,board.placementSnapshot()), "changed draft source");
            check(state!=null && state.slots.size()==4 && state.find(id).zoom==slot.zoom
                    && state.find(id).contentScale==slot.contentScale, "scale or count");
            for (var a : state.slots) {
                check(a.fits(columns), "out of bounds");
                for (var b : state.slots) check(a.id==b.id || !a.overlaps(b), "overlap");
            }
            check(state.sameLayout(board.restorePlacements(state.placementSnapshot())), "round trip");
            int w = 40+rng.nextInt(3000);
            var grid = GridGeometry.reuse(null, w, columns, gap);
            check(grid==GridGeometry.reuse(grid,w,columns,gap), "repeated grid");
            check(Math.abs(grid.span(columns)-w)<0.001f && grid.span(1)>0, "geometry");
        }
        System.out.println("PASS 5000 layouts, migration, boundaries, duplicate IDs, snapshots and grid widths");
    }
}
