package dev.widgetlab.dashboard;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.util.SizeF;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;

public final class DashboardActivity extends Activity implements GridEditorView.Events {
    static final String HOME_SETTINGS = "dev.widgetlab.dashboard.HOME_SETTINGS";
    private static final int REQUEST_BIND = 30;
    private final java.util.ArrayDeque<WidgetLayoutState> history = new java.util.ArrayDeque<>();
    private final Runnable refreshStatus = this::refreshHomePreview;
    private FrameLayout gridArea;
    private float previewWidth;
    private Button homeStatus;
    private View undo;
    private View boardHeader;
    private View top;
    private LinearLayout commands;
    private TextView homeDetail;
    private AlertDialog settingsDialog;
    private static final int REQUEST_CONFIGURE = 31;
    private static final int REQUEST_RECONFIGURE = 32;
    private AppWidgetManager manager;
    private AppWidgetHost host;
    private WidgetHostSession session;
    private WidgetLayoutState layout;
    private ScrollView scroll;
    private GridEditorView grid;
    private TextView selection;
    private View empty;
    private WidgetActions actions;
    private int pendingId;
    private int selected;
    private final WidgetHostSession.Listener providerUpdates = (id, removed) -> {
        if (removed && layout.find(id) != null) grid.display(layout, selected);
        else if (!removed) grid.providerChanged(id);
    };

    @Override
    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        manager = AppWidgetManager.getInstance(this);
        session = WidgetHostSession.get(this);
        host = session.host;
        layout = WidgetLayoutState.read(this);
        if (saved != null) {
            pendingId = saved.getInt("pending");
            selected = saved.getInt("selected");
        }
        buildScreen();
        // Bind the grid once, in onResume after the host is listening.
        acknowledgeHomeConfiguration(getIntent());
        if (saved == null) openRequestedSettings(getIntent());
        if (saved != null) scroll.post(() -> scroll.scrollTo(0, saved.getInt("scroll")));
    }

    @Override
    protected void onStart() {
        super.onStart();
        HomeSyncService.observe(refreshStatus);
        try {
            session.subscribe(providerUpdates);
        } catch (RuntimeException error) {
            Log.w("GetPage", "dashboard_listen_failed");
            tell("Android 위젯에 연결하지 못했습니다.");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        HomeSyncService.resumeIfEnabled(this);
        WidgetLayoutState current = WidgetLayoutState.read(this);
        if (!layout.sameLayout(current)) history.clear();
        layout = current;
        showGrid();
    }

    @Override
    protected void onStop() {
        grid.detachWidgets();
        session.unsubscribe(providerUpdates);
        HomeSyncService.unobserve(refreshStatus);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        grid.detachWidgets();
        if (settingsDialog != null) settingsDialog.dismiss();
        if (isFinishing() && pendingId > 0) session.delete(pendingId);
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("pending", pendingId);
        state.putInt("selected", selected);
        state.putInt("scroll", scroll.getScrollY());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        acknowledgeHomeConfiguration(intent);
        openRequestedSettings(intent);
    }

    private void openRequestedSettings(Intent intent) {
        if (intent == null || !HOME_SETTINGS.equals(intent.getAction())) return;
        scroll.post(() -> {
            if (!isFinishing() && !isDestroyed() && !layout.slots.isEmpty()) homeSettings();
        });
    }

    private void acknowledgeHomeConfiguration(Intent intent) {
        if (intent == null || !AppWidgetManager.ACTION_APPWIDGET_CONFIGURE.equals(intent.getAction())) return;
        int id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        for (int homeId : HomePublisher.homeIds(this)) {
            if (homeId == id) {
                setResult(RESULT_OK, new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id));
                return;
            }
        }
    }

    private void buildScreen() {
        LinearLayout root = vertical();
        root.setBackgroundColor(getColor(R.color.paper));
        getWindow().setDecorFitsSystemWindows(false);
        int lightAppearance = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets safe = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            int width = getWindowManager().getCurrentWindowMetrics().getBounds().width() - safe.left - safe.right;
            int gutter = Math.max(0, (width - dp(680)) / 2);
            view.setPadding(safe.left + gutter, safe.top, safe.right + gutter, safe.bottom);
            return insets;
        });

        LinearLayout header = horizontal();
        header.setPadding(dp(18), dp(4), dp(12), 0);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.app_icon);
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams mark = new LinearLayout.LayoutParams(dp(28), dp(28));
        mark.setMarginEnd(dp(9));
        header.addView(logo, mark);
        boolean compact = compactHeader();
        TextView title = PageUi.heading(this, getString(R.string.app_name), 23);
        title.setSingleLine();
        title.setAutoSizeTextTypeUniformWithConfiguration(14, 23, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        if (compact) logo.setVisibility(View.GONE);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        homeStatus = PageUi.button(this, "홈 설정", PageUi.Tone.TONAL, compact ? 0 : R.drawable.ui_home);
        homeStatus.setTooltipText("홈 설정");
        homeStatus.setOnClickListener(view -> homeSettings());
        header.addView(homeStatus, new LinearLayout.LayoutParams(-2, -2));
        root.addView(header);

        LinearLayout bar = horizontal();
        boardHeader = bar;
        bar.setPadding(dp(18), dp(2), dp(12), dp(6));
        selection = PageUi.heading(this, "", 16);
        bar.addView(selection, new LinearLayout.LayoutParams(0, -2, 1));
        undo = PageUi.iconButton(this, R.drawable.ui_undo, "실행 취소", false);
        undo.setOnClickListener(view -> undoChange());
        bar.addView(undo, new LinearLayout.LayoutParams(dp(48), dp(48)));
        Button appearance = PageUi.button(this, "격자·배경", PageUi.Tone.TEXT, compact ? 0 : R.drawable.ui_grid);
        appearance.setOnClickListener(view -> new AppearanceDialog(this, layout, updated -> {
            if (!save(updated)) return false;
            showGrid();
            return true;
        }).show());
        bar.addView(appearance);
        root.addView(boardHeader);

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        grid = new GridEditorView(this, scroll, this);
        scroll.addView(grid, new ScrollView.LayoutParams(-1, -2));
        gridArea = new FrameLayout(this);
        gridArea.setBackground(PageUi.shape(this, R.color.canvas, 23, 0));
        gridArea.setClipToOutline(true);
        gridArea.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        empty = emptyState();
        ScrollView introduction = new ScrollView(this);
        introduction.setFillViewport(true);
        introduction.addView(empty, new ScrollView.LayoutParams(-1, -2));
        gridArea.addView(introduction, new FrameLayout.LayoutParams(-1, -1));
        empty = introduction;
        LinearLayout.LayoutParams board = new LinearLayout.LayoutParams(-1, 0, 1);
        board.setMargins(dp(12), dp(3), dp(12), dp(10));
        root.addView(gridArea, board);
        root.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> fitBoard());

        root.addView(PageUi.divider(this));
        LinearLayout footer = vertical();
        footer.setBackgroundColor(getColor(R.color.white));
        footer.setPadding(dp(16), dp(8), dp(16), dp(10));
        actions = new WidgetActions(this, () -> adjust(selected), () -> openWidgetSettings(selected),
                () -> removeWidget(selected), this::clearSelection);
        LinearLayout.LayoutParams context = new LinearLayout.LayoutParams(-1, -2);
        context.bottomMargin = dp(10);
        footer.addView(actions, context);

        commands = horizontal();
        Button add = PageUi.button(this, "위젯 추가", PageUi.Tone.PRIMARY, R.drawable.ui_add);
        add.setGravity(Gravity.CENTER);
        add.setTextSize(16);
        add.setMinHeight(dp(54));
        add.setPaddingRelative(dp(18), dp(9), dp(36), dp(9));
        add.setOnClickListener(view -> WidgetPicker.open(this, manager, this::chooseWidget));
        LinearLayout.LayoutParams primary = new LinearLayout.LayoutParams(0, -2, 1);
        commands.addView(add, primary);
        top = PageUi.iconButton(this, R.drawable.ui_arrow_up, "맨 위로", true);
        top.setVisibility(View.GONE);
        top.setOnClickListener(view -> scroll.scrollTo(0, 0));
        scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) ->
                top.setVisibility(y > dp(24) && !layout.slots.isEmpty() ? View.VISIBLE : View.GONE));
        LinearLayout.LayoutParams topSize = new LinearLayout.LayoutParams(dp(54), dp(54));
        topSize.setMarginStart(dp(8));
        commands.addView(top, topSize);
        footer.addView(commands);
        root.addView(footer);
        setContentView(root);
        WindowInsetsController bars = getWindow().getInsetsController();
        if (bars != null) bars.setSystemBarsAppearance(dark ? 0 : lightAppearance, lightAppearance);
    }

    private View emptyState() {
        LinearLayout prompt = vertical();
        prompt.setGravity(Gravity.CENTER);
        prompt.setPadding(dp(18), dp(24), dp(18), dp(24));
        ImageView gridMark = new ImageView(this);
        gridMark.setImageResource(R.drawable.ui_first_page);
        gridMark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams mark = new LinearLayout.LayoutParams(dp(196), dp(142));
        mark.bottomMargin = dp(22);
        prompt.addView(gridMark, mark);
        TextView title = PageUi.heading(this, "첫 위젯을 골라 보세요", 22);
        title.setGravity(Gravity.CENTER);
        prompt.addView(title);
        TextView note = PageUi.text(this, "자주 보는 위젯을 모은 뒤\n홈 화면에 한 번에 추가할 수 있어요.", 15, false, R.color.muted);
        note.setLineSpacing(dp(3), 1);
        note.setPadding(0, dp(9), 0, 0);
        note.setGravity(Gravity.CENTER);
        prompt.addView(note);
        return prompt;
    }

    private boolean save(WidgetLayoutState next) {
        return save(next, true);
    }

    private boolean save(WidgetLayoutState next, boolean remember) {
        WidgetLayoutState current = WidgetLayoutState.read(this);
        if (!layout.sameLayout(current)) {
            history.clear();
            layout = current;
            showGrid();
            tell("다른 화면에서 배치가 바뀌었어요. 다시 시도해 주세요.");
            return false;
        }
        if (layout.sameLayout(next)) return true;
        if (next == null || !next.save(this)) {
            tell("배치를 저장하지 못했습니다.");
            return false;
        }
        if (layout.slots.size() != next.slots.size()) {
            history.clear();
        } else if (remember) {
            if (history.size() == 20) history.removeFirst();
            history.addLast(layout);
        }
        layout = next;
        undo.setEnabled(!history.isEmpty());
        if (!HomeSyncService.homeLayoutChanged()) HomeSyncService.resumeIfEnabled(this);
        return true;
    }

    private void undoChange() {
        WidgetLayoutState previous = history.peekLast();
        if (previous == null || !save(previous, false)) return;
        history.removeLast();
        showGrid();
        if (selected != 0) grid.reveal(selected);
        selection.announceForAccessibility("이전 배치로 되돌렸습니다.");
    }

    private void showStatus() {
        String status = layout.slots.isEmpty() ? "홈 설정" : HomeSyncService.status(this);
        boolean problem = HomeSyncService.hasProblem() && !layout.slots.isEmpty();
        long last = HomeSyncService.lastPublished();
        boolean active = !problem && HomeSyncService.isRunning() && last > 0;
        int ink = problem ? R.color.danger : active ? R.color.positive : R.color.accent;
        int fill = active ? R.color.positive_surface : R.color.accent_surface;
        homeStatus.setText(status);
        homeStatus.setContentDescription("홈 설정, " + status);
        homeStatus.setTextColor(getColor(ink));
        homeStatus.setCompoundDrawableTintList(PageUi.actionTint(this, ink));
        homeStatus.setBackground(PageUi.actionBackground(this, fill, 0, ink, 18));
        if (homeDetail != null) {
            String time = last == 0 ? "" : "마지막 홈 반영  " +
                    android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date(last));
            if (HomeSyncService.hasProblem()) {
                homeDetail.setText(getString(R.string.check_home, time).trim());
            } else if (last > 0) {
                homeDetail.setText(time);
            } else if (HomePublisher.homeIds(this).length == 0) {
                homeDetail.setText(R.string.link_home);
            } else {
                homeDetail.setText(status);
            }
        }
    }

    private boolean compactHeader() {
        Configuration config = getResources().getConfiguration();
        return config.screenWidthDp < 320 * Math.max(1, config.fontScale);
    }

    private void refreshHomePreview() {
        syncPreviewWidth();
        showStatus();
    }

    private void syncPreviewWidth() {
        previewWidth = HomePublisher.previewWidth(this, HomePublisher.homeIds(this));
        grid.setHomeWidth(previewWidth);
        fitBoard();
    }

    // Use the launcher's physical width when possible. In a narrow window the
    // grid scales the completed image, never asking the provider for a new layout.
    private void fitBoard() {
        View parent = (View) gridArea.getParent();
        int available = parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight();
        if (available <= 0) return;
        int width = previewWidth > 0 && !layout.slots.isEmpty()
                ? Math.min(available, Math.max(1, dp(previewWidth))) : Math.max(1, available - 2 * dp(12));
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) gridArea.getLayoutParams();
        if (params.width == width) return;
        params.width = width;
        params.gravity = Gravity.CENTER_HORIZONTAL;
        params.setMargins(0, dp(3), 0, dp(10));
        gridArea.setLayoutParams(params);
    }

    private void showGrid() {
        syncPreviewWidth();
        if (layout.find(selected) == null) selected = 0;
        grid.display(layout, selected);
        empty.setVisibility(layout.slots.isEmpty() ? View.VISIBLE : View.GONE);
        scroll.setVisibility(layout.slots.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        updateSelection();
    }

    private void updateSelection() {
        WidgetLayoutState.Slot slot = layout.find(selected);
        String summary = getString(R.string.page_summary, layout.slots.size(), layout.columns);
        selection.setText(compactHeader() ? getString(R.string.widget_count, layout.slots.size()) : summary);
        selection.setContentDescription(summary);
        boardHeader.setVisibility(layout.slots.isEmpty() ? View.GONE : View.VISIBLE);
        undo.setEnabled(!history.isEmpty());
        top.setVisibility(!layout.slots.isEmpty() && scroll.getScrollY() > dp(24) ? View.VISIBLE : View.GONE);
        commands.setVisibility(slot != null && getResources().getConfiguration().screenHeightDp < 540
                ? View.GONE : View.VISIBLE);
        showStatus();
        if (slot == null) {
            actions.setVisibility(View.GONE);
        } else {
            AppWidgetProviderInfo info = manager.getAppWidgetInfo(slot.id);
            actions.showWidget(name(slot.id), slot.width, slot.height,
                    info != null && info.configure != null);
        }
    }

    private void clearSelection() {
        selected = 0;
        grid.select(0);
        updateSelection();
    }

    @Override
    public void select(int id) {
        if (layout.find(id) == null) return;
        selected = id;
        grid.select(id);
        updateSelection();
    }

    @Override
    public void place(WidgetLayoutState.Slot slot) {
        WidgetLayoutState next = layout.place(slot);
        if (next == null) {
            tell("이 위치에 위젯을 놓을 공간이 부족합니다.");
            return;
        }
        if (save(next)) showGrid();
    }

    @Override
    public void adjust(int id) {
        WidgetLayoutState.Slot original = layout.find(id);
        if (original == null) return;
        PlacementDialog.show(this, name(id), layout, original, grid, "저장", updated -> {
            if (!save(updated)) return false;
            showGrid();
            grid.reveal(id);
            return true;
        });
    }

    private void openWidgetSettings(int id) {
        try {
            host.startAppWidgetConfigureActivityForResult(this, id, 0, REQUEST_RECONFIGURE, null);
        } catch (RuntimeException error) {
            tell("이 위젯의 설정 화면을 열지 못했습니다.");
        }
    }

    private void removeWidget(int id) {
        if (layout.find(id) == null) return;
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("위젯을 삭제할까요?")
                .setMessage(name(id)).setNegativeButton("취소", null)
                .setPositiveButton("삭제", (answer, which) -> {
                    if (layout.find(id) != null && save(layout.remove(id))) {
                        session.delete(id);
                        showGrid();
                    }
                }).show();
        PageUi.styleDialog(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(getColor(R.color.danger));
    }

    private String name(int id) {
        AppWidgetProviderInfo info = manager.getAppWidgetInfo(id);
        return info == null ? "연결된 위젯" : WidgetLayoutState.label(this, info);
    }

    private void chooseWidget(AppWidgetProviderInfo info) {
        if (pendingId > 0) return;
        try {
            pendingId = host.allocateAppWidgetId();
            Bundle options = sizeOptions(info);
            if (manager.bindAppWidgetIdIfAllowed(pendingId, info.getProfile(), info.provider, options)) {
                configureOrAdd();
            } else {
                Intent consent = new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingId)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.getProfile())
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, options);
                startActivityForResult(consent, REQUEST_BIND);
            }
        } catch (RuntimeException error) {
            Log.w("GetPage", "bind_failed");
            cancelAdd("시스템 위젯 승인 화면을 열지 못했습니다.");
        }
    }

    private void configureOrAdd() {
        AppWidgetProviderInfo info = manager.getAppWidgetInfo(pendingId);
        if (info == null) {
            cancelAdd("이 위젯에 연결하지 못했습니다.");
            return;
        }
        if (info.configure == null) {
            finishAdd();
            return;
        }
        try {
            host.startAppWidgetConfigureActivityForResult(this, pendingId, 0, REQUEST_CONFIGURE, null);
        } catch (RuntimeException error) {
            Log.w("GetPage", "configuration_failed");
            if (optionalConfiguration(info)) finishAdd();
            else cancelAdd("이 위젯의 설정 화면을 열지 못했습니다.");
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if ((request != REQUEST_BIND && request != REQUEST_CONFIGURE) || pendingId <= 0) return;
        int returnedId = data == null ? pendingId : data.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingId);
        if (result != RESULT_OK || returnedId != pendingId) {
            cancelAdd("위젯 추가를 취소했습니다.");
        } else if (request == REQUEST_BIND) {
            configureOrAdd();
        } else {
            finishAdd();
        }
    }

    private static boolean optionalConfiguration(AppWidgetProviderInfo info) {
        return info != null && (info.widgetFeatures & AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL) != 0;
    }

    private void finishAdd() {
        AppWidgetProviderInfo info = manager.getAppWidgetInfo(pendingId);
        if (info == null) {
            cancelAdd("이 위젯에 연결하지 못했습니다.");
            return;
        }
        layout = WidgetLayoutState.read(this);
        WidgetLayoutState next = layout.append(this, pendingId, info);
        if (next == null || !save(next)) {
            cancelAdd("위젯을 놓을 빈 칸을 확보하지 못했습니다.");
            return;
        }
        selected = pendingId;
        pendingId = 0;
        showGrid();
        grid.reveal(selected);
    }

    private void cancelAdd(String message) {
        if (pendingId > 0) {
            session.delete(pendingId);
            pendingId = 0;
        }
        tell(message);
    }

    private void homeSettings() {
        if (settingsDialog != null && settingsDialog.isShowing()) return;
        boolean enabled = HomeSyncService.isRunning();
        int homes = HomePublisher.homeIds(this).length;
        LinearLayout form = vertical();
        form.setPadding(dp(22), dp(4), dp(22), dp(8));
        String heading = homes > 0 ? "홈에 배치됨  ·  " + homes + "개" : "홈에 연결하기";
        form.addView(PageUi.heading(this, heading, 18));
        homeDetail = PageUi.text(this, "", 14, false, R.color.muted);
        homeDetail.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        addWithTopMargin(form, homeDetail, 4);
        showStatus();
        Button sync = PageUi.button(this, homes == 0 ? "홈에 추가하고 갱신 켜기"
                : enabled ? "지금 홈에 반영" : "자동 갱신 켜기", PageUi.Tone.PRIMARY, 0);
        sync.setEnabled(!layout.slots.isEmpty());
        addWithTopMargin(form, sync, 12);
        String help = layout.slots.isEmpty() ? "배치 화면에서 위젯을 먼저 골라 주세요."
                : "원본 앱이 보낸 위젯 화면을 홈 앱에 전달합니다. 자동 갱신 중에는 알림이 표시됩니다. 날씨 등 새 데이터는 원본 앱이 제공합니다.";
        addWithTopMargin(form, PageUi.text(this, help, 13, false, R.color.muted), 10);
        if (!layout.slots.isEmpty()) {
            String sizing = previewWidth > 0 ? "홈 미리보기 기준 너비  " + dp(previewWidth) + "px"
                    + (homes > 1 ? "\n다른 크기로 보려면 홈에서 그 위젯의 편집 버튼을 눌러 주세요." : "")
                    : "홈에서 위젯 크기를 확인하기 전에는 앱 너비로 미리 봅니다.";
            addWithTopMargin(form, PageUi.text(this, sizing, 13, false, R.color.muted), 10);
        }
        if (homes > 0) {
            Button pin = PageUi.button(this, "홈에 하나 더 추가", PageUi.Tone.TEXT, R.drawable.ui_add);
            pin.setOnClickListener(view -> {
                settingsDialog.dismiss();
                if (!pinWidget()) tell(getString(R.string.pin_from_home));
            });
            addWithTopMargin(form, pin, 6);
        }
        if (enabled || HomeSyncService.wasEnabled(this)) {
            Button stop = PageUi.button(this, "자동 갱신 끄기", PageUi.Tone.TEXT, 0);
            stop.setOnClickListener(view -> {
                settingsDialog.dismiss();
                HomeSyncService.disable(this);
                showStatus();
            });
            addWithTopMargin(form, stop, 0);
        }
        addWithTopMargin(form, PageUi.divider(this), 10);
        addWithTopMargin(form, PageUi.heading(this, "홈 편집 도구", 16), 16);
        Switch edit = homeSwitch("편집 버튼 표시", layout.showHomeEdit);
        Switch top = homeSwitch("맨 위로 버튼 표시", layout.showHomeTop);
        form.addView(edit, new LinearLayout.LayoutParams(-1, -2));
        form.addView(PageUi.divider(this));
        form.addView(top, new LinearLayout.LayoutParams(-1, -2));
        View.OnClickListener visibilityChanged = view -> {
            if (!save(layout.homeButtons(edit.isChecked(), top.isChecked()))) {
                edit.setChecked(layout.showHomeEdit);
                top.setChecked(layout.showHomeTop);
            }
        };
        edit.setOnClickListener(visibilityChanged);
        top.setOnClickListener(visibilityChanged);

        addWithTopMargin(form, PageUi.divider(this), 8);
        Button info = PageUi.button(this, "개인정보 및 라이선스", PageUi.Tone.TEXT, 0);
        info.setOnClickListener(view -> AppInformation.show(this));
        addWithTopMargin(form, info, 6);
        ScrollView settings = new ScrollView(this);
        settings.addView(form);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("홈 설정").setView(settings)
                .setNegativeButton("닫기", null).create();
        settingsDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (settingsDialog == dialog) {
                settingsDialog = null;
                homeDetail = null;
            }
        });
        sync.setOnClickListener(view -> {
            if (enabled && homes > 0) {
                try {
                    HomeSyncService.refresh(this);
                    homeDetail.setText("현재 위젯 화면을 홈에 반영하고 있어요.");
                } catch (RuntimeException unavailable) {
                    homeDetail.setText("자동 갱신을 다시 켜 주세요.");
                }
            } else {
                dialog.dismiss();
                startSync();
            }
        });
        dialog.show();
        PageUi.styleDialog(dialog);
    }

    private void addWithTopMargin(LinearLayout column, View child, int margin) {
        LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(-1, -2);
        space.topMargin = dp(margin);
        column.addView(child, space);
    }

    private Switch homeSwitch(String title, boolean shown) {
        Switch control = new Switch(this);
        control.setText(title);
        control.setTextSize(15);
        control.setTextColor(getColor(R.color.ink));
        control.setTypeface(getResources().getFont(R.font.wanted_regular));
        control.setMinHeight(dp(48));
        control.setChecked(shown);
        return control;
    }

    private boolean pinWidget() {
        try {
            return manager.isRequestPinAppWidgetSupported()
                    && manager.requestPinAppWidget(HomePublisher.component(this), null, null);
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private void startSync() {
        if (layout.slots.isEmpty()) {
            tell("배치에 위젯을 먼저 추가해 주세요.");
            return;
        }
        boolean needPin = HomePublisher.homeIds(this).length == 0;
        if (needPin && !manager.isRequestPinAppWidgetSupported()) {
            tell(getString(R.string.pin_before_sync));
            return;
        }
        try {
            HomeSyncService.enable(this, needPin);
            if (needPin && !pinWidget()) {
                HomeSyncService.disable(this);
                tell(getString(R.string.pin_from_widget_menu));
            } else if (!needPin && Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    && !getPreferences(MODE_PRIVATE).getBoolean("home_notification_prompted", false)) {
                getPreferences(MODE_PRIVATE).edit().putBoolean("home_notification_prompted", true).apply();
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 42);
            }
        } catch (RuntimeException error) {
            Log.w("GetPage", "home_grid_start_failed");
            tell("홈 자동 갱신을 시작하지 못했습니다.");
        }
    }

    private Bundle sizeOptions(AppWidgetProviderInfo info) {
        float viewportWidth = HomePublisher.referenceWidth(this, HomePublisher.homeIds(this));
        GridGeometry grid = new GridGeometry(viewportWidth, layout.columns, layout.gapDp);
        SizeF size = grid.size(Math.min(layout.columns, WidgetLayoutState.span(this, info, true)),
                WidgetLayoutState.span(this, info, false));
        int width = Math.round(size.getWidth());
        int height = Math.round(size.getHeight());
        Bundle options = new Bundle();
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN);
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, width);
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, width);
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, height);
        options.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, height);
        options.putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES,
                new ArrayList<>(Collections.singletonList(size)));
        return options;
    }

    private LinearLayout vertical() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout horizontal() {
        LinearLayout layout = new LinearLayout(this);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void tell(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}

