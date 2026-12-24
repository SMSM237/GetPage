package dev.widgetlab.dashboard;

import android.app.Activity;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.content.Intent;
import android.graphics.Insets;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.util.SizeF;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Arrays;

public final class HomeEditActivity extends Activity implements GridEditorView.Events {
    private static final String ACTION = "dev.widgetlab.dashboard.EDIT_HOME";
    private static final String WIDTH = "width_dp";
    private static final String HEIGHT = "height_dp";
    private static final int CONFIGURE_WIDGET = 1;

    private AppWidgetManager manager;
    private FrameLayout root;
    private LinearLayout panel;
    private ScrollView scroll;
    private GridEditorView grid;
    private final Runnable publishedPreview = this::refreshPreview;
    private TextView title;
    private View undo;
    private final java.util.ArrayDeque<WidgetLayoutState> history = new java.util.ArrayDeque<>();
    private long scaleChangedAt;
    private int scaleChangedId;
    private ScrollView controls;
    private WidgetActions actions;
    private WidgetScaleControl scaleControl;
    private int pendingPreviewSlot;
    private final Runnable drawScalePreview = this::renderScalePreview;
    private int homeId;
    private int selected;
    private int[] original;
    private boolean configuration;
    private WidgetLayoutState draft;
    private Rect anchor;
    private SizeF widgetSize;
    private Insets insets = Insets.NONE;

    static PendingIntent open(Context context, int homeId, SizeF size) {
        Intent edit = new Intent(context, HomeEditActivity.class).setAction(ACTION)
                .setData(Uri.fromParts("widgetlab-edit", homeId + "/" + size.getWidth() + "/" + size.getHeight(), null))
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, homeId)
                .putExtra(WIDTH, size.getWidth()).putExtra(HEIGHT, size.getHeight())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION
                        | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
        // The explicit target and size are fixed. The host supplies the clicked view's screen bounds.
        return PendingIntent.getActivity(context, 0, edit, PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Intent intent = getIntent();
        configuration = AppWidgetManager.ACTION_APPWIDGET_CONFIGURE.equals(intent.getAction());
        homeId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        if ((!configuration && !ACTION.equals(intent.getAction())) || !ownsHome()) {
            finish();
            return;
        }
        if (configuration) {
            setResult(RESULT_OK, new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, homeId));
        }

        manager = AppWidgetManager.getInstance(this);
        WidgetLayoutState stored = WidgetLayoutState.read(this);
        if (stored.slots.isEmpty()) {
            tell(getString(R.string.add_before_editing));
            finish();
            return;
        }
        original = stored.placementSnapshot();
        draft = stored;
        if (saved != null) {
            boolean savedWithZoom = saved.getBoolean("zoomDraft");
            WidgetLayoutState base = stored.restorePlacements(saved.getIntArray("original"), savedWithZoom);
            WidgetLayoutState restored = stored.restorePlacements(saved.getIntArray("draft"), savedWithZoom);
            if (base == null || !Arrays.equals(original, base.placementSnapshot()) || restored == null) {
                tell("홈 배치가 바뀌었습니다. 편집을 다시 열어 주세요.");
                finish();
                return;
            }
            draft = restored;
            selected = saved.getInt("selected");
        }
        anchor = intent.getSourceBounds();
        float width = intent.getFloatExtra(WIDTH, 0);
        float height = intent.getFloatExtra(HEIGHT, 0);
        widgetSize = width > 0 && height > 0 && Float.isFinite(width) && Float.isFinite(height)
                ? new SizeF(width, height) : HomePublisher.sizes(this, manager.getAppWidgetOptions(homeId)).get(0);
        if (!configuration && width == widgetSize.getWidth()) HomePublisher.rememberVariant(this, homeId, width);
        build();
        HomeSyncService.observe(publishedPreview);
        if (saved != null) {
            scaleControl.setZoomSelected(saved.getBoolean("zoomSelected"));
            for (WidgetLayoutState.Slot slot : draft.slots) {
                WidgetLayoutState.Slot previous = stored.find(slot.id);
                if (slot.contentScale != previous.contentScale || slot.zoom != previous.zoom || slot.width != previous.width
                        || slot.height != previous.height) refreshDraftPreview(slot);
            }
        }
        drawDraft();
        if (saved != null) scroll.post(() -> scroll.scrollTo(0, saved.getInt("scroll")));
    }

    private void refreshPreview() {
        grid.setHomeWidth(widgetSize.getWidth());
    }

    private void build() {
        getWindow().setDecorFitsSystemWindows(false);
        root = new FrameLayout(this);
        // The launcher supplies absolute display coordinates, even in RTL locales.
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setAccessibilityPaneTitle("위젯 배치 편집");
        GradientDrawable background = new GradientDrawable();
        background.setColor(getColor(R.color.white));
        background.setCornerRadius(getResources().getDimension(R.dimen.widget_corner_radius));
        background.setStroke(dp(1), getColor(R.color.line));
        panel.setBackground(background);
        panel.setClipToOutline(true);

        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(4), dp(2), dp(4), dp(2));
        Button cancel = PageUi.button(this, "취소", PageUi.Tone.TEXT, 0);
        cancel.setTextColor(PageUi.actionTint(this, R.color.ink));
        cancel.setOnClickListener(view -> discardOrClose());
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::discardOrClose);
        }
        toolbar.addView(cancel, new LinearLayout.LayoutParams(-2, -2));
        title = PageUi.heading(this, "배치 편집", 16);
        title.setGravity(Gravity.CENTER);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        toolbar.addView(title, new LinearLayout.LayoutParams(0, -1, 1));
        undo = PageUi.iconButton(this, R.drawable.ui_undo, "실행 취소", false);
        undo.setOnClickListener(view -> undoChange());
        toolbar.addView(undo, new LinearLayout.LayoutParams(dp(48), dp(48)));
        Button save = PageUi.button(this, "저장", PageUi.Tone.PRIMARY, 0);
        save.setOnClickListener(view -> save());
        toolbar.addView(save, new LinearLayout.LayoutParams(-2, -2));
        panel.addView(toolbar, new LinearLayout.LayoutParams(-1, -2));
        panel.addView(PageUi.divider(this));

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        grid = new GridEditorView(this, scroll, this, widgetSize.getWidth());
        scroll.addView(grid, new ScrollView.LayoutParams(-1, -2));
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(panel, new FrameLayout.LayoutParams(0, 0));
        LinearLayout selectedTools = new LinearLayout(this);
        selectedTools.setOrientation(LinearLayout.VERTICAL);
        selectedTools.setPadding(dp(12), dp(8), dp(12), dp(8));
        actions = new WidgetActions(this, () -> adjust(selected), () -> openWidgetSettings(selected), this::removeSelected,
                this::clearSelection);
        selectedTools.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        scaleControl = new WidgetScaleControl(this);
        scaleControl.setPadding(0, dp(10), 0, 0);
        scaleControl.onScalesChanged(this::setDraftScales);
        scaleControl.onProviderChanged(() -> {
            WidgetLayoutState.Slot slot = draft.find(selected);
            if (slot != null) refreshDraftPreview(slot);
        });
        selectedTools.addView(scaleControl, new LinearLayout.LayoutParams(-1, -2));
        controls = new ScrollView(this);
        controls.addView(selectedTools);
        controls.setBackground(PageUi.shape(this, R.color.white, 17, R.color.line));
        controls.setClipToOutline(true);
        controls.setVisibility(View.GONE);
        root.addView(controls, new FrameLayout.LayoutParams(0, 0));
        root.setOnApplyWindowInsetsListener((view, applied) -> {
            insets = applied.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            positionPanel();
            return applied;
        });
        root.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> positionPanel());
        setContentView(root);
    }

    private void positionPanel() {
        int right = root.getWidth() - insets.right;
        int bottom = root.getHeight() - insets.bottom;
        int availableWidth = right - insets.left;
        int availableHeight = bottom - insets.top;
        if (availableWidth <= 0 || availableHeight <= 0) return;
        int[] origin = new int[2];
        root.getLocationOnScreen(origin);
        Rect local = anchor == null ? null : new Rect(anchor);
        if (local != null) local.offset(-origin[0], -origin[1]);
        boolean anchored = local != null && !local.isEmpty() && new Rect(0, 0, root.getWidth(), root.getHeight())
                .contains(local.centerX(), local.centerY());
        boolean fullAnchor = configuration && anchored && local.width() >= dp(110) && local.height() >= dp(110);
        int width = Math.min(availableWidth, Math.max(dp(214),
                fullAnchor ? local.width() : dp(widgetSize.getWidth())));
        int height = Math.min(availableHeight, fullAnchor ? local.height() : dp(widgetSize.getHeight()));
        int x = anchored ? local.left : insets.left + (availableWidth - width) / 2;
        int y = anchored ? local.bottom - height : insets.top + (availableHeight - height) / 2;
        x = Math.max(insets.left, Math.min(x, right - width));
        y = Math.max(insets.top, Math.min(y, bottom - height));
        if (controls.getVisibility() == View.VISIBLE) {
            int toolsWidth = Math.min(availableWidth, Math.max(width, dp(300)));
            int toolsX = Math.max(insets.left, Math.min(right - toolsWidth, x + (width - toolsWidth) / 2));
            controls.measure(View.MeasureSpec.makeMeasureSpec(toolsWidth, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int gap = dp(8);
            int minimumPanel = Math.min(Math.min(height, dp(116)), availableHeight / 2);
            int controlsHeight = Math.min(controls.getMeasuredHeight(),
                    Math.max(0, availableHeight - minimumPanel - gap));
            int required = controlsHeight + gap;
            int controlsY;
            if (bottom - (y + height) >= required) {
                controlsY = y + height + gap;
            } else if (y - insets.top >= required) {
                controlsY = y - required;
            } else {
                height = Math.min(height, Math.max(0, availableHeight - required));
                y = Math.max(insets.top, Math.min(y, bottom - height - required));
                controlsY = Math.min(y + height + gap, bottom - controlsHeight);
            }
            placeSurface(controls, toolsX, controlsY, toolsWidth, controlsHeight);
        }
        placeSurface(panel, x, y, width, height);
        boolean narrow = width < dp(265);
        title.setVisibility(width < dp(215) ? View.GONE : View.VISIBLE);
        undo.setVisibility(width < dp(182) && history.isEmpty() ? View.GONE : View.VISIBLE);
        if (!TextUtils.equals(title.getText(), narrow ? "편집" : "배치 편집")) {
            title.setText(narrow ? "편집" : "배치 편집");
        }
    }

    private void placeSurface(View view, int x, int y, int width, int height) {
        FrameLayout.LayoutParams old = (FrameLayout.LayoutParams) view.getLayoutParams();
        if (old.width == width && old.height == height && old.leftMargin == x && old.topMargin == y) return;
        FrameLayout.LayoutParams next = new FrameLayout.LayoutParams(width, height, Gravity.TOP | Gravity.START);
        next.leftMargin = x;
        next.topMargin = y;
        view.setLayoutParams(next);
    }

    @Override
    public void select(int id) {
        if (draft.find(id) == null || id == selected) return;
        renderScalePreview();
        selected = id;
        grid.select(id);
        updateToolbar();
    }

    private void clearSelection() {
        renderScalePreview();
        selected = 0;
        grid.select(0);
        updateToolbar();
    }

    @Override
    public void place(WidgetLayoutState.Slot slot) {
        WidgetLayoutState.Slot before = draft.find(slot.id);
        WidgetLayoutState updated = draft.place(slot);
        if (updated == null) {
            tell("이 위치에 위젯을 놓을 공간이 부족합니다.");
            return;
        }
        remember();
        draft = updated;
        if (before != null && (before.width != slot.width || before.height != slot.height)) refreshDraftPreview(slot);
        drawDraft();
    }

    @Override
    public void adjust(int id) {
        renderScalePreview();
        WidgetLayoutState.Slot slot = draft.find(id);
        if (slot == null) return;
        AppWidgetProviderInfo info = manager.getAppWidgetInfo(id);
        String label = info == null ? "연결된 위젯" : WidgetLayoutState.label(this, info);
        PlacementDialog.show(this, label, draft, slot, null, "적용", updated -> {
            remember();
            draft = updated;
            WidgetLayoutState.Slot after = updated.find(id);
            if (slot.width != after.width || slot.height != after.height) refreshDraftPreview(after);
            drawDraft();
            grid.reveal(id);
            return true;
        });
    }

    private void removeSelected() {
        if (draft.find(selected) == null) return;
        renderScalePreview();
        remember();
        draft = draft.remove(selected);
        drawDraft();
        tell("저장하면 위젯이 삭제됩니다.");
    }

    private void setDraftScales(int contentScale, int zoom) {
        WidgetLayoutState.Slot slot = draft.find(selected);
        if (slot == null || (slot.contentScale == contentScale && slot.zoom == zoom)) return;
        WidgetLayoutState.Slot resized = slot.withScales(contentScale, zoom);
        WidgetLayoutState updated = draft.place(resized);
        if (updated == null) return;
        long now = SystemClock.uptimeMillis();
        if (scaleChangedId != slot.id || now - scaleChangedAt > 650) remember();
        scaleChangedId = slot.id;
        scaleChangedAt = now;
        draft = updated;
        grid.updateDraftSlot(draft, resized);
        boolean schedule = pendingPreviewSlot == 0;
        pendingPreviewSlot = resized.id;
        if (schedule) grid.postOnAnimation(drawScalePreview);
    }

    private void renderScalePreview() {
        if (pendingPreviewSlot == 0) return;
        grid.removeCallbacks(drawScalePreview);
        WidgetLayoutState.Slot slot = draft.find(pendingPreviewSlot);
        pendingPreviewSlot = 0;
        if (slot == null) return;
        refreshDraftPreview(slot);
    }

    @Override
    public void previewApplied(int id, int percent) {
        if (selected != id || scaleControl == null) return;
        WidgetLayoutState.Slot slot = draft.find(selected);
        if (slot != null && percent > 0) scaleControl.measureLimit(id, displaySize(slot));
        scaleControl.setPreviewStatus(percent);
        positionPanel();
    }

    private SizeF displaySize(WidgetLayoutState.Slot slot) {
        return new GridGeometry(widgetSize.getWidth(), draft.columns, draft.gapDp)
                .size(slot.width, slot.height);
    }

    private void refreshDraftPreview(WidgetLayoutState.Slot slot) {
        SizeF size = displaySize(slot);
        if (slot.id == selected) scaleControl.measureLimit(slot.id, size);
        grid.previewDraft(slot, size);
    }

    private void openWidgetSettings(int id) {
        try {
            WidgetHostSession.get(this).host.startAppWidgetConfigureActivityForResult(
                    this, id, 0, CONFIGURE_WIDGET, null);
        } catch (RuntimeException error) {
            Log.w("GetPage", "home_widget_configuration_failed");
            tell("이 위젯의 설정 화면을 열지 못했습니다.");
        }
    }

    private void remember() {
        scaleChangedId = 0;
        if (history.size() == 20) history.removeFirst();
        history.addLast(draft);
        undo.setEnabled(true);
    }

    private void undoChange() {
        if (history.isEmpty()) return;
        renderScalePreview();
        scaleChangedId = 0;
        WidgetLayoutState current = draft;
        draft = history.removeLast();
        for (WidgetLayoutState.Slot slot : draft.slots) {
            WidgetLayoutState.Slot before = current.find(slot.id);
            if (before == null) selected = slot.id;
            if (before == null || before.contentScale != slot.contentScale || before.zoom != slot.zoom
                    || before.width != slot.width || before.height != slot.height) refreshDraftPreview(slot);
        }
        drawDraft();
        if (selected != 0) grid.reveal(selected);
        undo.announceForAccessibility("이전 배치로 되돌렸습니다.");
    }

    // Android 12 compatibility. API 33+ uses the predictive back dispatcher in build().
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override
    public void onBackPressed() {
        discardOrClose();
    }

    private void discardOrClose() {
        if (draft == null || Arrays.equals(original, draft.placementSnapshot())) {
            finish();
            return;
        }
        android.app.AlertDialog question = new android.app.AlertDialog.Builder(this)
                .setTitle("변경한 배치를 저장할까요?")
                .setNegativeButton("계속 편집", null)
                .setNeutralButton("변경 취소", (dialog, which) -> finish())
                .setPositiveButton("저장", (dialog, which) -> save()).show();
        PageUi.styleDialog(question);
    }

    private void drawDraft() {
        undo.setEnabled(!history.isEmpty());
        if (draft.find(selected) == null) selected = 0;
        grid.display(draft, selected);
        updateToolbar();
    }

    private void updateToolbar() {
        WidgetLayoutState.Slot slot = draft.find(selected);
        controls.setVisibility(slot == null ? View.GONE : View.VISIBLE);
        if (slot != null) {
            AppWidgetProviderInfo info = manager.getAppWidgetInfo(slot.id);
            actions.showWidget(info == null ? "연결된 위젯" : WidgetLayoutState.label(this, info), slot.width, slot.height,
                    info != null && info.configure != null);
            scaleControl.setScales(slot.contentScale, slot.zoom);
            scaleControl.measureLimit(slot.id, displaySize(slot));
            int shown = grid.appliedZoom(slot.id);
            if (shown > 0) scaleControl.setPreviewStatus(shown);
        }
        positionPanel();
    }

    private void save() {
        WidgetLayoutState latest = WidgetLayoutState.read(this);
        if (!ownsHome() || !Arrays.equals(original, latest.placementSnapshot())) {
            tell("홈 배치가 바뀌었습니다. 편집을 다시 열어 주세요.");
            finish();
            return;
        }
        renderScalePreview();
        WidgetLayoutState.Slot slot = draft.find(selected);
        if (slot != null) {
            scaleControl.measureLimit(slot.id, displaySize(slot));
            int visible = scaleControl.zoomForSave();
            if (slot.zoom != visible) {
                WidgetLayoutState adjusted = draft.place(slot.withScales(slot.contentScale, visible));
                if (adjusted == null) {
                    tell("배율을 저장하지 못했습니다.");
                    return;
                }
                draft = adjusted;
            }
        }
        int[] finalPositions = draft.placementSnapshot();
        if (!Arrays.equals(original, finalPositions)) {
            WidgetLayoutState updated = latest.restorePlacements(finalPositions);
            if (updated == null || !updated.save(this)) {
                tell("배치를 저장하지 못했습니다. 다시 시도해 주세요.");
                return;
            }
            WidgetHostSession session = WidgetHostSession.get(this);
            for (WidgetLayoutState.Slot previous : latest.slots) {
                if (updated.find(previous.id) == null) session.delete(previous.id);
            }
            if (!HomeSyncService.homeLayoutChanged()) HomeSyncService.resumeIfEnabled(this);
        }
        finish();
    }

    private boolean ownsHome() {
        for (int id : HomePublisher.homeIds(this)) if (id == homeId) return true;
        return false;
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (draft == null || scroll == null) return;
        state.putIntArray("original", original);
        state.putIntArray("draft", draft.placementSnapshot());
        state.putBoolean("zoomDraft", true);
        state.putBoolean("zoomSelected", scaleControl.zoomSelected());
        state.putInt("selected", selected);
        state.putInt("scroll", scroll.getScrollY());
    }

    @Override
    protected void onDestroy() {
        HomeSyncService.unobserve(publishedPreview);
        if (grid != null) {
            grid.removeCallbacks(drawScalePreview);
            grid.detachWidgets();
        }
        super.onDestroy();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void tell(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
