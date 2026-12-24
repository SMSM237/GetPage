package dev.widgetlab.dashboard;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.util.Log;
import android.util.SizeF;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Collections;
import java.util.Map;
import java.util.Set;

@android.annotation.SuppressLint("ViewConstructor") // Programmatic view with required layout callbacks.
final class GridEditorView extends ViewGroup {
    interface Events {
        void select(int id);
        void place(WidgetLayoutState.Slot slot);
        void adjust(int id);
        default void previewApplied(int id, int percent) {}
    }

    private final ScrollView viewport;
    private final Events events;
    private final AppWidgetManager manager;
    private final boolean draftEditor;
    private float homeWidth;
    private GridGeometry homeGeometry;
    private boolean active;
    private boolean scheduled;
    private final Runnable render = this::refreshVisible;
    private final Runnable tick = this::tickLocalClocks;
    private final android.view.ViewTreeObserver.OnScrollChangedListener scrolling = this::scheduleRefresh;
    private final Map<Integer, Card> cards = new HashMap<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect visible = new Rect();
    private final int[] screen = new int[2];
    private final Runnable autoscroll = this::scrollWhileDragging;
    private WidgetLayoutState state;
    private WidgetLayoutState dragPreview;
    private WidgetLayoutState.Slot source;
    private WidgetLayoutState.Slot proposal;
    private GridGeometry grid;
    private int selected;
    private int extraRows;
    private boolean resizing;
    private float pressedX;
    private float pressedY;
    private float currentX;
    private float currentY;
    private int initialScroll;

    GridEditorView(Context context, ScrollView viewport, Events events) {
        this(context, viewport, events, 0);
    }

    GridEditorView(Context context, ScrollView viewport, Events events, float draftWidth) {
        super(context);
        this.viewport = viewport;
        this.events = events;
        draftEditor = draftWidth > 0;
        homeWidth = draftWidth;
        this.manager = AppWidgetManager.getInstance(context);
        setWillNotDraw(false);
        setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
    }

    void display(WidgetLayoutState state, int id) {
        if (source != null) end(false);
        this.state = state;
        active = true;
        this.selected = id;
        Set<Integer> ids = new HashSet<>();
        for (WidgetLayoutState.Slot slot : state.slots) {
            ids.add(slot.id);
            Card card = cards.get(slot.id);
            AppWidgetProviderInfo info = manager.getAppWidgetInfo(slot.id);
            if (card == null || (info == null) != card.missing) {
                if (card != null) {
                    card.release();
                    removeView(card);
                }
                card = new Card(slot, info == null ? "연결을 확인해 주세요" : WidgetLayoutState.label(getContext(), info),
                        info == null);
                cards.put(slot.id, card);
                addView(card);
            }
            card.slot = slot;
            card.setSelected(slot.id == selected);
        }
        cards.entrySet().removeIf(entry -> {
            if (ids.contains(entry.getKey())) return false;
            entry.getValue().release();
            removeView(entry.getValue());
            return true;
        });
        for (WidgetLayoutState.Slot slot : state.slots) cards.get(slot.id).bringToFront();
        extraRows = 0;
        requestLayout();
        invalidate();
    }

    void updateDraftSlot(WidgetLayoutState updated, WidgetLayoutState.Slot slot) {
        state = updated;
        Card card = cards.get(slot.id);
        if (card != null) card.slot = slot;
    }

    void setHomeWidth(float width) {
        if (homeWidth != width) {
            homeWidth = width;
            requestLayout();
        }
        scheduleRefresh();
    }

    float previewWidth() {
        return homeWidth > 0 ? homeWidth : getWidth() / getResources().getDisplayMetrics().density;
    }

    int appliedZoom(int id) {
        Card card = cards.get(id);
        return card == null ? 0 : card.appliedZoom;
    }

    Bitmap matchingImage(int id, WidgetRenderSize size) {
        Card card = cards.get(id);
        return card != null && !card.invalidated && size.matches(card.drawnSize) ? card.frame : null;
    }

    WidgetMotion matchingMotion(int id) {
        Card card = cards.get(id);
        return card == null ? null : card.previewImage.motion();
    }

    // Without the service only clocks using an image need a minute tick.
    private void tickLocalClocks() {
        if (!active || HomeSyncService.isRunning()) return;
        for (Card card : cards.values()) {
            if (card.frame == null || card.missing || card.previewImage.motion() != null) continue;
            LiveWidgetView live = WidgetHostSession.get(getContext()).viewFor(card.slot.id,
                    manager.getAppWidgetInfo(card.slot.id));
            if (live != null && live.needsVisualPoll()) card.invalidated = true;
        }
        scheduleRefresh();
    }

    private void scheduleRefresh() {
        if (!active || scheduled || !isAttachedToWindow()) return;
        scheduled = true;
        postOnAnimation(render);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnScrollChangedListener(scrolling);
        scheduleRefresh();
    }

    @Override
    protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnScrollChangedListener(scrolling);
        detachWidgets();
        super.onDetachedFromWindow();
    }

    // Long pages must not decode every full-resolution calendar just to show the first one.
    private void refreshVisible() {
        scheduled = false;
        if (!active || source != null || state == null || homeGeometry == null || !isAttachedToWindow()) return;
        if (!HomeSyncService.isRunning() && !getHandler().hasCallbacks(tick)) {
            postDelayed(tick, 60_200 - System.currentTimeMillis() % 60_000);
        }
        int top = viewport.getScrollY();
        int bottom = top + viewport.getHeight();
        int buffer = Math.min(dp(180), viewport.getHeight() / 2);
        boolean rendered = false;
        for (Card card : cards.values()) {
            if (card.getBottom() <= top - buffer || card.getTop() >= bottom + buffer) {
                if (card.frame != null || card.loading != null) card.release();
                continue;
            }
            if (card.missing || card.getWidth() == 0) continue;
            WidgetRenderSize size = card.renderSize();
            HomeFrame published = HomeSyncService.publishedFrame(homeWidth, card.slot.id, size);
            if (published != null && published != card.unreadable) {
                if (card.applied != published && card.loading != published) card.load(published);
                continue;
            }
            // New/changed slots and unpinned pages use the exact same renderer and pixel budget.
            card.loading = null;
            if (!card.invalidated && size.matches(card.drawnSize) && card.applied == null) continue;
            if (rendered) {
                scheduleRefresh();
                continue;
            }
            rendered = true;
            LiveWidgetView.Preview preview = drawProvider(getContext(), card.slot.id, size, !draftEditor);
            card.show(preview, size);
        }
    }

    static int maximumZoom(Context context, int id, WidgetRenderSize probe) {
        try {
            AppWidgetProviderInfo info = AppWidgetManager.getInstance(context).getAppWidgetInfo(id);
            LiveWidgetView live = WidgetHostSession.get(context).viewFor(id, info);
            return live == null ? 0 : live.forHomeRendering().maximumZoom(probe);
        } catch (RuntimeException unavailable) {
            Log.w("GetPage", "widget_zoom_limit_unavailable");
            return 0;
        }
    }

    static LiveWidgetView.Preview drawProvider(Context context, int id, WidgetRenderSize size, boolean notifySize) {
        try {
            AppWidgetProviderInfo info = AppWidgetManager.getInstance(context).getAppWidgetInfo(id);
            LiveWidgetView live = WidgetHostSession.get(context).viewFor(id, info);
            if (live == null) return null;
            if (notifySize && !HomeSyncService.isRunning()) {
                live.sendSize(size.display.getWidth(), size.display.getHeight());
            }
            return live.forHomeRendering().renderPreview(size, LiveWidgetView.MAX_FRAME_PIXELS);
        } catch (RuntimeException error) {
            Log.w("GetPage", "widget_preview_unavailable");
            return null;
        }
    }

    LiveWidgetView.Preview previewDraft(WidgetLayoutState.Slot slot, SizeF displaySize) {
        WidgetRenderSize size = new WidgetRenderSize(displaySize, slot.contentScale, slot.zoom);
        LiveWidgetView.Preview preview = drawProvider(getContext(), slot.id, size, false);
        Card card = cards.get(slot.id);
        if (card != null) card.show(preview, size);
        return preview;
    }

    void providerChanged(int id) {
        Card card = cards.get(id);
        if (card == null) return;
        card.invalidated = true;
        card.unreadable = null;
        scheduleRefresh();
    }

    void select(int id) {
        if (selected == id) return;
        if (selected != 0 && cards.containsKey(selected)) cards.get(selected).setSelected(false);
        selected = id;
        if (cards.containsKey(id)) cards.get(id).setSelected(true);
        invalidate();
    }

    void reveal(int id) {
        post(() -> {
            Card card = cards.get(id);
            if (card == null) return;
            if (card.getTop() < viewport.getScrollY() || card.getBottom() > viewport.getScrollY() + viewport.getHeight()) {
                viewport.scrollTo(0, Math.max(0, card.getTop() - dp(8)));
            }
        });
    }

    void detachWidgets() {
        if (source != null) end(false);
        removeCallbacks(autoscroll);
        active = false;
        removeCallbacks(render);
        removeCallbacks(tick);
        scheduled = false;
        for (Card card : cards.values()) card.release();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int columns = state == null ? WidgetLayoutState.DEFAULT_COLUMNS : state.columns;
        float density = getResources().getDisplayMetrics().density;
        float gap = state == null ? 0 : state.gapDp;
        float logicalWidth = homeWidth > 0 ? homeWidth : width / density;
        homeGeometry = GridGeometry.reuse(homeGeometry, logicalWidth, columns, gap);
        // On a narrower editor scale the finished page, including gaps, as a single unit.
        float factor = Math.round(logicalWidth * density) == width ? density : width / logicalWidth;
        grid = GridGeometry.reuse(grid, logicalWidth * factor, columns, gap * factor);
        int rows = contentRows();
        int height = Math.max(MeasureSpec.getSize(heightSpec), edge(rows + 3 + extraRows));
        setMeasuredDimension(width, height);
        for (Card card : cards.values()) {
            WidgetLayoutState.Slot slot = card.slot;
            int cardWidth = Math.max(1, trailingEdge(slot.width));
            int cardHeight = Math.max(1, trailingEdge(slot.height));
            card.measure(MeasureSpec.makeMeasureSpec(cardWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(cardHeight, MeasureSpec.EXACTLY));
        }
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        WidgetLayoutState visibleLayout = dragPreview == null ? state : dragPreview;
        if (visibleLayout == null) return;
        // The launcher rounds each list band's height separately. Margins inside
        // a band use pixel offsets (truncate), whereas tile dimensions round.
        int topPx = 0;
        int firstRow = 0;
        int bottomRow = 0;
        for (WidgetLayoutState.Slot slot : visibleLayout.slots) {
            if (slot.y >= bottomRow) {
                topPx += edge(bottomRow - firstRow) + edge(slot.y - bottomRow);
                firstRow = slot.y;
            }
            bottomRow = Math.max(bottomRow, slot.bottom());
            // Leave the dragged card under its touch target and draw its proposed bounds separately.
            if (source != null && source.id == slot.id) continue;
            Card card = cards.get(slot.id);
            int x = (int) grid.start(slot.x);
            int y = topPx + (int) grid.start(slot.y - firstRow);
            card.layout(x, y, x + card.getMeasuredWidth(), y + card.getMeasuredHeight());
        }
        scheduleRefresh();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(getContext().getColor(R.color.canvas));
        if (state != null) canvas.drawColor(state.background);
        if (state == null || grid.step < 1) return;
        canvas.getClipBounds(visible);
        int guideLayer = canvas.save();
        for (Card card : cards.values()) {
            if (card.getBottom() > visible.top && card.getTop() < visible.bottom) {
                canvas.clipOutRect(card.getLeft(), card.getTop(), card.getRight(), card.getBottom());
            }
        }
        paint.setColor(getContext().getColor(R.color.line));
        paint.setStrokeWidth(Math.max(1f, dp(1) * .65f));
        if (source == null && selected == 0) {
            for (int row = Math.max(0, (int) (visible.top / grid.step)); row <= visible.bottom / grid.step + 1; row++) {
                for (int column = 0; column < state.columns; column++) {
                    canvas.drawCircle(grid.start(column) + grid.span(1) / 2,
                            grid.start(row) + grid.span(1) / 2, dp(1.6f), paint);
                }
            }
            canvas.restoreToCount(guideLayer);
            return;
        }
        for (int column = 1; column < state.columns; column++) {
            float x = grid.start(column) - grid.gap / 2f;
            canvas.drawLine(x, visible.top, x, visible.bottom, paint);
        }
        for (int row = Math.max(1, (int) (visible.top / grid.step)); row <= visible.bottom / grid.step + 1; row++) {
            float y = grid.start(row) - grid.gap / 2f;
            canvas.drawLine(0, y, getWidth(), y, paint);
        }
        canvas.restoreToCount(guideLayer);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (proposal == null) return;
        boolean valid = dragPreview != null;
        int color = getContext().getColor(valid ? R.color.accent : R.color.danger);
        int x = (int) grid.start(proposal.x);
        int y = edge(proposal.y);
        int right = x + trailingEdge(proposal.width);
        int bottom = trailingEdge(proposal.bottom());
        paint.setStyle(Paint.Style.FILL);
        paint.setColor((color & 0x00FFFFFF) | 0x30000000);
        canvas.drawRoundRect(x, y, right, bottom, dp(12), dp(12), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2));
        paint.setColor(color);
        canvas.drawRoundRect(x, y, right, bottom, dp(12), dp(12), paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void begin(Card card, boolean resize) {
        events.select(card.slot.id);
        source = card.slot;
        proposal = source;
        dragPreview = state;
        resizing = resize;
        initialScroll = viewport.getScrollY();
        currentX = pressedX;
        currentY = pressedY;
        viewport.requestDisallowInterceptTouchEvent(true);
        card.setAlpha(.62f);
        scheduleAutoscroll();
    }

    private void dragTo(float x, float y) {
        currentX = x;
        currentY = y;
        if (source == null || grid.step <= 0) return;
        int columns = state.columns;
        int dx = Math.round((x - pressedX) / grid.step);
        int dy = Math.round((y - pressedY + viewport.getScrollY() - initialScroll) / grid.step);
        WidgetLayoutState.Slot next;
        if (resizing) {
            next = new WidgetLayoutState.Slot(source.id, source.x, source.y,
                    clamp(source.width + dx, 1, columns - source.x),
                    clamp(source.height + dy, 1,
                            Math.min(WidgetLayoutState.MAX_SLOT_HEIGHT, WidgetLayoutState.MAX_ROWS - source.y)),
                    source.contentScale, source.zoom);
        } else {
            next = source.at(clamp(source.x + dx, 0, columns - source.width),
                    clamp(source.y + dy, 0, WidgetLayoutState.MAX_ROWS - source.height));
        }
        if (samePlacement(next, proposal)) return;
        proposal = next;
        dragPreview = state.place(next);
        requestLayout();
        invalidate();
    }

    private void end(boolean save) {
        WidgetLayoutState.Slot old = source;
        WidgetLayoutState.Slot moved = proposal;
        source = null;
        proposal = null;
        dragPreview = null;
        removeCallbacks(autoscroll);
        viewport.requestDisallowInterceptTouchEvent(false);
        if (old == null) return;
        Card card = cards.get(old.id);
        if (card != null) card.setAlpha(1f);
        if (save && moved != null && !samePlacement(moved, old)) {
            events.place(moved);
        }
        extraRows = 0;
        requestLayout();
        invalidate();
    }

    private static boolean samePlacement(WidgetLayoutState.Slot a, WidgetLayoutState.Slot b) {
        return a.x == b.x && a.y == b.y && a.width == b.width && a.height == b.height;
    }

    private int contentRows() {
        if (state == null) return 0;
        return dragPreview == null ? state.rows() : Math.max(state.rows(), dragPreview.rows());
    }

    private void scheduleAutoscroll() {
        removeCallbacks(autoscroll);
        postDelayed(autoscroll, 28);
    }

    private void scrollWhileDragging() {
        if (source == null) return;
        viewport.getLocationOnScreen(screen);
        int top = screen[1];
        int bottom = top + viewport.getHeight();
        int margin = dp(58);
        if (currentY > bottom - margin && currentY - pressedY > dp(12)) {
            if (viewport.getScrollY() + viewport.getHeight() >= getHeight() - margin
                    && contentRows() + extraRows < WidgetLayoutState.MAX_ROWS) {
                extraRows += 3;
                requestLayout();
            }
            viewport.scrollBy(0, dp(10));
            dragTo(currentX, currentY);
        } else if (currentY < top + margin && pressedY - currentY > dp(12)) {
            viewport.scrollBy(0, -dp(10));
            dragTo(currentX, currentY);
        }
        scheduleAutoscroll();
    }

    private int edge(int cells) {
        return Math.round(grid.start(cells));
    }

    private int trailingEdge(int cells) {
        return Math.round(grid.span(cells));
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }

    private final class Card extends FrameLayout {
        WidgetLayoutState.Slot slot;
        final boolean missing;
        Bitmap frame;
        private final WidgetPreviewView previewImage;
        private final TextView previewLabel;
        private WidgetRenderSize drawnSize;
        private HomeFrame loading;
        private HomeFrame applied;
        private HomeFrame unreadable;
        private boolean invalidated;
        final Handle handle;

        Card(WidgetLayoutState.Slot slot, String name, boolean missing) {
            super(GridEditorView.this.getContext());
            this.slot = slot;
            this.missing = missing;
            GradientDrawable surface = new GradientDrawable();
            surface.setColor(Color.TRANSPARENT);
            surface.setCornerRadius(getResources().getDimension(R.dimen.widget_corner_radius));
            setBackground(surface);
            setClipToOutline(true);
            previewLabel = new TextView(getContext());
            previewLabel.setText(name);
            previewLabel.setGravity(Gravity.CENTER);
            previewLabel.setTextColor(getContext().getColor(R.color.ink));
            previewLabel.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(previewLabel, new LayoutParams(-1, -1));
            previewImage = new WidgetPreviewView(getContext());
            previewImage.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(previewImage, new LayoutParams(-1, -1));

            View controls = new View(getContext());
            controls.setContentDescription(name + " 배치");
            controls.setFocusable(true);
            controls.setOnClickListener(view -> events.select(this.slot.id));
            controls.setOnLongClickListener(view -> {
                begin(this, false);
                return true;
            });
            controls.setOnTouchListener(this::track);
            addView(controls, new LayoutParams(-1, -1));

            handle = new Handle(getContext());
            handle.setContentDescription(name + " 크기 조절");
            handle.setFocusable(true);
            handle.setOnClickListener(view -> events.adjust(this.slot.id));
            handle.setOnTouchListener(this::track);
            addView(handle, new LayoutParams(dp(48), dp(48), Gravity.BOTTOM | Gravity.END));
        }

        WidgetRenderSize renderSize() {
            return new WidgetRenderSize(homeGeometry.size(slot.width, slot.height), slot.contentScale, slot.zoom);
        }

        void load(HomeFrame wanted) {
            loading = wanted;
            HomeSyncService.readPublished(wanted, bitmap -> {
                if (loading != wanted || !active || !isAttachedToWindow()) return;
                loading = null;
                WidgetRenderSize size = renderSize();
                if (HomeSyncService.publishedFrame(homeWidth, slot.id, size) != wanted) {
                    scheduleRefresh();
                    return;
                }
                if (bitmap == null) {
                    unreadable = wanted;
                    scheduleRefresh();
                } else {
                    show(bitmap, size, wanted, wanted.appliedZoom, wanted.motion);
                }
            });
        }

        private int appliedZoom;

        void show(LiveWidgetView.Preview preview, WidgetRenderSize size) {
            show(preview == null ? null : preview.bitmap, size, null,
                    preview == null ? 0 : preview.appliedZoom, preview == null ? null : preview.motion);
        }

        void show(Bitmap bitmap, WidgetRenderSize size, HomeFrame published, int percent, WidgetMotion next) {
            appliedZoom = percent;
            loading = null;
            applied = published;
            drawnSize = size;
            invalidated = false;
            frame = bitmap;
            previewImage.show(slot.id, bitmap, size, next);
            previewLabel.setVisibility(bitmap == null ? VISIBLE : GONE);
            if (size != null && selected == slot.id) events.previewApplied(slot.id, appliedZoom);
        }

        void release() {
            unreadable = null;
            show(null, null, null, 0, null);
        }

        private boolean track(View target, MotionEvent event) {
            boolean handle = target == this.handle;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    pressedX = event.getRawX();
                    pressedY = event.getRawY();
                    if (handle) begin(this, true);
                    return handle;
                case MotionEvent.ACTION_MOVE:
                    if (source == null) return false;
                    dragTo(event.getRawX(), event.getRawY());
                    return true;
                case MotionEvent.ACTION_UP:
                    if (source == null) return false;
                    boolean tap = handle && samePlacement(source, proposal)
                            && Math.hypot(event.getRawX() - pressedX, event.getRawY() - pressedY)
                            <= android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
                    end(true);
                    if (tap) target.performClick();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    if (source == null) return false;
                    end(false);
                    return true;
                default:
                    return source != null;
            }
        }

        @Override
        public void setSelected(boolean selected) {
            super.setSelected(selected);
            handle.setVisibility(selected ? View.VISIBLE : View.GONE);
            GradientDrawable border = new GradientDrawable();
            border.setColor(Color.TRANSPARENT);
            border.setCornerRadius(getResources().getDimension(R.dimen.widget_corner_radius));
            border.setStroke(dp(selected ? 2 : 1), getContext().getColor(selected ? R.color.accent : R.color.line));
            setForeground(border);
        }
    }

    private final class Handle extends View {
        private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);

        Handle(Context context) {
            super(context);
        }

        @Override
        public boolean performClick() {
            return super.performClick();
        }

        @Override
        protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            super.onSizeChanged(width, height, oldWidth, oldHeight);
            // Keep the system back gesture everywhere except this small resize grip.
            setSystemGestureExclusionRects(Collections.singletonList(new Rect(0, 0, width, height)));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float x = getWidth() - dp(14);
            float y = getHeight() - dp(14);
            ink.setColor(getContext().getColor(R.color.accent));
            canvas.drawRoundRect(x - dp(12), y - dp(12), x + dp(11), y + dp(11), dp(8), dp(8), ink);
            ink.setColor(getContext().getColor(R.color.on_accent));
            ink.setStrokeWidth(dp(1.5f));
            ink.setStrokeCap(Paint.Cap.ROUND);
            canvas.drawLine(x - dp(4), y + dp(4), x + dp(4), y - dp(4), ink);
            canvas.drawLine(x, y + dp(5), x + dp(5), y, ink);
        }
    }
}

