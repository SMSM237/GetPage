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
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Collections;
import java.util.Map;
import java.util.Set;

final class GridEditorView extends ViewGroup {
    interface Events {
        void select(int id);
        void place(WidgetLayoutState.Slot slot);
        void adjust(int id);
    }

    private final ScrollView viewport;
    private final Events events;
    private final WidgetHostSession session;
    private final AppWidgetManager manager;
    private final Map<Integer, Bitmap> homeFrames;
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
        this(context, viewport, events, null);
    }

    GridEditorView(Context context, ScrollView viewport, Events events, Map<Integer, Bitmap> homeFrames) {
        super(context);
        this.viewport = viewport;
        this.events = events;
        this.homeFrames = homeFrames;
        this.manager = AppWidgetManager.getInstance(context);
        this.session = WidgetHostSession.get(context);
        setWillNotDraw(false);
        setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
    }

    void display(WidgetLayoutState state, int id) {
        this.state = state;
        this.selected = id;
        Set<Integer> ids = new HashSet<>();
        for (WidgetLayoutState.Slot slot : state.slots) {
            ids.add(slot.id);
            Card card = cards.get(slot.id);
            AppWidgetProviderInfo info = manager.getAppWidgetInfo(slot.id);
            LiveWidgetView live = homeFrames == null ? session.viewFor(slot.id, info) : null;
            Bitmap frame = homeFrames == null ? null : homeFrames.get(slot.id);
            if (card == null || card.live != live || (live != null && live.getParent() != card)) {
                if (card != null) removeView(card);
                card = new Card(slot, info == null ? "연결을 확인해 주세요" : WidgetLayoutState.label(getContext(), info),
                        live, frame);
                cards.put(slot.id, card);
                addView(card);
            } else if (homeFrames != null && card.frame != frame) {
                card.setFrame(frame);
            }
            card.slot = slot;
            card.setSelected(slot.id == selected);
        }
        cards.entrySet().removeIf(entry -> {
            if (ids.contains(entry.getKey())) return false;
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

    LiveWidgetView.Preview previewDraft(WidgetLayoutState.Slot slot, SizeF displaySize) {
        if (homeFrames == null) return null;
        try {
            LiveWidgetView live = session.viewFor(slot.id, manager.getAppWidgetInfo(slot.id));
            if (live == null) return null;
            LiveWidgetView.Preview preview = live.forHomeRendering().renderPreview(
                    new WidgetRenderSize(displaySize, slot.contentScale, slot.zoom), LiveWidgetView.MAX_FRAME_PIXELS);
            if (preview == null) return null;
            homeFrames.put(slot.id, preview.bitmap);
            Card card = cards.get(slot.id);
            if (card != null) card.setFrame(preview.bitmap);
            return preview;
        } catch (RuntimeException error) {
            Log.w("WidgetLab", "home_draft_preview_failed id=" + slot.id, error);
            return null;
        }
    }

    void providerChanged(int id) {
        Card card = cards.get(id);
        if (card == null || card.live == null) return;
        card.fittedSize = null;
        card.updateFitPreview();
    }

    void select(int id) {
        if (selected == id) return;
        if (selected != 0 && cards.containsKey(selected)) cards.get(selected).setSelected(false);
        selected = id;
        if (cards.containsKey(id)) cards.get(id).setSelected(true);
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
        removeCallbacks(autoscroll);
        for (Card card : cards.values()) {
            card.removeCallbacks(card.drawFittedPreview);
            if (card.live != null && card.live.getParent() == card) card.removeView(card.live);
        }
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int columns = state == null ? WidgetLayoutState.DEFAULT_COLUMNS : state.columns;
        float gap = state == null ? 0 : state.gapDp * getResources().getDisplayMetrics().density;
        grid = new GridGeometry(width, columns, gap);
        int rows = contentRows();
        int height = Math.max(MeasureSpec.getSize(heightSpec), edge(rows + 3 + extraRows));
        setMeasuredDimension(width, height);
        for (Card card : cards.values()) {
            WidgetLayoutState.Slot slot = card.slot;
            int cardWidth = Math.max(1, trailingEdge(slot.x + slot.width) - edge(slot.x));
            int cardHeight = Math.max(1, trailingEdge(slot.bottom()) - edge(slot.y));
            card.measure(MeasureSpec.makeMeasureSpec(cardWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(cardHeight, MeasureSpec.EXACTLY));
        }
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        WidgetLayoutState visibleLayout = dragPreview == null ? state : dragPreview;
        if (visibleLayout == null) return;
        for (WidgetLayoutState.Slot placement : visibleLayout.slots) {
            Card card = cards.get(placement.id);
            // Leave the dragged card under its touch target and draw its proposed bounds separately.
            WidgetLayoutState.Slot slot = source != null && source.id == placement.id ? source : placement;
            int x = edge(slot.x);
            int y = edge(slot.y);
            card.layout(x, y, x + card.getMeasuredWidth(), y + card.getMeasuredHeight());
            if (source == null && card.live != null) {
                card.updateFitPreview();
                if (!HomeSyncService.isRunning()) {
                    float density = getResources().getDisplayMetrics().density;
                    card.live.sendSize(card.getMeasuredWidth() / density, card.getMeasuredHeight() / density);
                }
            }
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(getContext().getColor(R.color.canvas));
        if (state == null || grid.step < 1) return;
        canvas.getClipBounds(visible);
        paint.setColor(getContext().getColor(R.color.line));
        paint.setStrokeWidth(dp(1));
        for (int column = 1; column < state.columns; column++) {
            float x = grid.start(column) - grid.gap / 2f;
            canvas.drawLine(x, visible.top, x, visible.bottom, paint);
        }
        for (int row = Math.max(1, (int) (visible.top / grid.step)); row <= visible.bottom / grid.step + 1; row++) {
            float y = grid.start(row) - grid.gap / 2f;
            canvas.drawLine(0, y, getWidth(), y, paint);
        }
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (proposal == null) return;
        boolean valid = dragPreview != null;
        int color = getContext().getColor(valid ? R.color.accent : R.color.danger);
        int x = edge(proposal.x);
        int y = edge(proposal.y);
        int right = trailingEdge(proposal.x + proposal.width);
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
        final LiveWidgetView live;
        Bitmap frame;
        private final ImageView previewImage;
        private TextView previewLabel;
        private WidgetRenderSize fittedSize;
        private final Runnable drawFittedPreview = this::showFittedPreview;
        final Handle handle;

        Card(WidgetLayoutState.Slot slot, String name, LiveWidgetView live, Bitmap frame) {
            super(GridEditorView.this.getContext());
            this.slot = slot;
            this.live = live;
            GradientDrawable surface = new GradientDrawable();
            surface.setColor(getContext().getColor(R.color.tile_surface));
            surface.setCornerRadius(getResources().getDimension(R.dimen.widget_corner_radius));
            setBackground(surface);
            setClipToOutline(true);
            if (live != null) {
                if (live.getParent() instanceof ViewGroup) ((ViewGroup) live.getParent()).removeView(live);
                live.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
                live.setPivotX(0);
                live.setPivotY(0);
                addView(live, new LayoutParams(-1, -1));
            } else {
                previewLabel = new TextView(getContext());
                previewLabel.setText(name);
                previewLabel.setGravity(Gravity.CENTER);
                previewLabel.setTextColor(getContext().getColor(R.color.ink));
                addView(previewLabel, new LayoutParams(-1, -1));
            }
            previewImage = new ImageView(getContext());
            previewImage.setScaleType(ImageView.ScaleType.FIT_XY);
            if (live != null) previewImage.setBackgroundColor(getContext().getColor(R.color.tile_surface));
            addView(previewImage, new LayoutParams(-1, -1));
            setFrame(frame);

            View controls = new View(getContext());
            controls.setContentDescription(name + " 배치");
            controls.setFocusable(true);
            controls.setOnClickListener(view -> events.select(this.slot.id));
            controls.setOnLongClickListener(view -> {
                begin(this, false);
                return true;
            });
            controls.setOnTouchListener((view, event) -> track(event, false));
            addView(controls, new LayoutParams(-1, -1));

            handle = new Handle(getContext());
            handle.setContentDescription(name + " 크기 조절");
            handle.setFocusable(true);
            handle.setOnClickListener(view -> events.adjust(this.slot.id));
            handle.setOnTouchListener((view, event) -> track(event, true));
            addView(handle, new LayoutParams(dp(48), dp(48), Gravity.BOTTOM | Gravity.END));
        }

        void setFrame(Bitmap bitmap) {
            frame = bitmap;
            previewImage.setImageBitmap(bitmap);
            previewImage.setVisibility(bitmap == null ? GONE : VISIBLE);
            if (previewLabel != null) previewLabel.setVisibility(bitmap == null ? VISIBLE : GONE);
        }

        void updateFitPreview() {
            removeCallbacks(drawFittedPreview);
            if (slot.zoom <= WidgetLayoutState.DEFAULT_ZOOM) {
                fittedSize = null;
                if (frame != null) setFrame(null);
            } else if (getWidth() > 0 && getHeight() > 0 && !fitSize().matches(fittedSize)) {
                postOnAnimation(drawFittedPreview);
            }
        }

        private WidgetRenderSize fitSize() {
            float density = getResources().getDisplayMetrics().density;
            return new WidgetRenderSize(new SizeF(getWidth() / density, getHeight() / density), slot.contentScale, slot.zoom);
        }

        private void showFittedPreview() {
            if (!isAttachedToWindow() || live == null || live.getParent() != this || getWidth() <= 0 || getHeight() <= 0) return;
            fittedSize = fitSize();
            LiveWidgetView.Preview preview = live.forHomeRendering().renderPreview(fittedSize, 1_200_000);
            setFrame(preview == null ? null : preview.bitmap);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            if (live != null) {
                int width = MeasureSpec.getSize(widthSpec);
                int height = MeasureSpec.getSize(heightSpec);
                float factor = slot.contentScale / 100f;
                LayoutParams content = (LayoutParams) live.getLayoutParams();
                content.width = Math.max(1, Math.round(width / factor));
                content.height = Math.max(1, Math.round(height / factor));
                float zoom = Math.min(1f, slot.zoom / 100f);
                live.setScaleX(width * zoom / content.width);
                live.setScaleY(height * zoom / content.height);
            }
            super.onMeasure(widthSpec, heightSpec);
        }

        private boolean track(MotionEvent event, boolean handle) {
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
                    end(true);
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

