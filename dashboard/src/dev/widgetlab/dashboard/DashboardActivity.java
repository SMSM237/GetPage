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
    private static final int REQUEST_BIND = 30;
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
        } else {
            for (int id : host.getAppWidgetIds()) {
                if (layout.find(id) == null) session.delete(id);
            }
        }
        buildScreen();
        showGrid();
        acknowledgeHomeConfiguration(getIntent());
        if (saved != null) scroll.post(() -> scroll.scrollTo(0, saved.getInt("scroll")));
    }

    @Override
    protected void onStart() {
        super.onStart();
        try {
            session.subscribe(providerUpdates);
        } catch (RuntimeException error) {
            Log.w("WidgetLab", "dashboard_listen_failed", error);
            tell("Android 위젯에 연결하지 못했습니다.");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        HomeSyncService.resumeIfEnabled(this);
        layout = WidgetLayoutState.read(this);
        showGrid();
    }

    @Override
    protected void onStop() {
        grid.detachWidgets();
        session.unsubscribe(providerUpdates);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        grid.detachWidgets();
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
        TextView title = PageUi.heading(this, getString(R.string.app_name), 23);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button home = PageUi.button(this, "홈 설정", PageUi.Tone.TEXT, R.drawable.ui_home);
        home.setOnClickListener(view -> homeSettings());
        header.addView(home, new LinearLayout.LayoutParams(-2, -2));
        root.addView(header);

        LinearLayout boardHeader = horizontal();
        boardHeader.setPadding(dp(18), dp(15), dp(16), dp(12));
        LinearLayout boardTitle = vertical();
        TextView editorTitle = PageUi.heading(this, "위젯 배치", 26);
        editorTitle.setLetterSpacing(-.025f);
        boardTitle.addView(editorTitle);
        selection = PageUi.text(this, "", 13, false, R.color.muted);
        boardTitle.addView(selection);
        boardHeader.addView(boardTitle, new LinearLayout.LayoutParams(0, -2, 1));
        Button appearance = PageUi.button(this, "격자·배경", PageUi.Tone.TONAL, R.drawable.ui_grid);
        appearance.setOnClickListener(view -> new AppearanceDialog(this, layout, updated -> {
            if (!save(updated)) return false;
            showGrid();
            return true;
        }).show());
        boardHeader.addView(appearance);
        root.addView(boardHeader);

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        grid = new GridEditorView(this, scroll, this);
        scroll.addView(grid, new ScrollView.LayoutParams(-1, -2));
        FrameLayout gridArea = new FrameLayout(this);
        gridArea.setBackground(PageUi.shape(this, R.color.canvas, 18, 0));
        gridArea.setClipToOutline(true);
        gridArea.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        empty = emptyState();
        gridArea.addView(empty, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        LinearLayout.LayoutParams board = new LinearLayout.LayoutParams(-1, 0, 1);
        board.setMargins(dp(16), 0, dp(16), dp(12));
        root.addView(gridArea, board);

        root.addView(PageUi.divider(this));
        LinearLayout footer = vertical();
        footer.setBackgroundColor(getColor(R.color.white));
        footer.setPadding(dp(16), dp(8), dp(16), dp(10));
        actions = new WidgetActions(this, () -> adjust(selected), () -> openWidgetSettings(selected),
                () -> removeWidget(selected), this::clearSelection);
        LinearLayout.LayoutParams context = new LinearLayout.LayoutParams(-1, -2);
        context.bottomMargin = dp(10);
        footer.addView(actions, context);

        LinearLayout commands = horizontal();
        Button add = PageUi.button(this, "위젯 추가", PageUi.Tone.PRIMARY, R.drawable.ui_add);
        add.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        add.setPaddingRelative(dp(17), dp(9), dp(16), dp(9));
        add.setOnClickListener(view -> WidgetPicker.open(this, manager, this::chooseWidget));
        LinearLayout.LayoutParams primary = new LinearLayout.LayoutParams(0, -2, 1);
        primary.setMarginEnd(dp(8));
        commands.addView(add, primary);
        View top = PageUi.iconButton(this, R.drawable.ui_arrow_up, "맨 위로", true);
        top.setEnabled(false);
        top.setOnClickListener(view -> scroll.scrollTo(0, 0));
        scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) ->
                top.setEnabled(y > 0));
        commands.addView(top, new LinearLayout.LayoutParams(dp(48), dp(48)));
        footer.addView(commands);
        root.addView(footer);
        setContentView(root);
        WindowInsetsController bars = getWindow().getInsetsController();
        if (bars != null) bars.setSystemBarsAppearance(dark ? 0 : lightAppearance, lightAppearance);
    }

    private View emptyState() {
        LinearLayout prompt = vertical();
        prompt.setGravity(Gravity.CENTER_HORIZONTAL);
        prompt.setPadding(dp(18), dp(17), dp(18), dp(17));
        ImageView gridMark = new ImageView(this);
        gridMark.setImageResource(R.drawable.ui_grid);
        gridMark.setColorFilter(getColor(R.color.accent));
        gridMark.setScaleType(ImageView.ScaleType.CENTER);
        gridMark.setBackground(PageUi.shape(this, R.color.accent_surface, 14, 0));
        gridMark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams mark = new LinearLayout.LayoutParams(dp(48), dp(48));
        mark.bottomMargin = dp(10);
        prompt.addView(gridMark, mark);
        TextView title = PageUi.heading(this, "아직 배치한 위젯이 없어요", 18);
        title.setGravity(Gravity.CENTER);
        prompt.addView(title);
        TextView note = PageUi.text(this, "아래에서 첫 위젯을 추가해 보세요.", 14, false, R.color.muted);
        note.setGravity(Gravity.CENTER);
        prompt.addView(note);
        return prompt;
    }

    private boolean save(WidgetLayoutState next) {
        if (next == null || !next.save(this)) {
            tell("배치를 저장하지 못했습니다.");
            return false;
        }
        layout = next;
        HomeSyncService.homeLayoutChanged();
        return true;
    }

    private void showGrid() {
        if (layout.find(selected) == null) selected = 0;
        grid.display(layout, selected);
        empty.setVisibility(layout.slots.isEmpty() ? View.VISIBLE : View.GONE);
        scroll.setVisibility(layout.slots.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        updateSelection();
    }

    private void updateSelection() {
        WidgetLayoutState.Slot slot = layout.find(selected);
        selection.setText("가로 " + layout.columns + "열 · 위젯 " + layout.slots.size() + "개");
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
        PlacementDialog.show(this, name(id), layout, original, true, "저장", updated -> {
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
        pendingId = host.allocateAppWidgetId();
        Bundle options = sizeOptions(info);
        try {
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
            Log.w("WidgetLab", "bind_failed", error);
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
            Log.w("WidgetLab", "configuration_failed", error);
            if (optionalConfiguration(info)) finishAdd();
            else cancelAdd("이 위젯의 설정 화면을 열지 못했습니다.");
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if ((request != REQUEST_BIND && request != REQUEST_CONFIGURE) || pendingId <= 0) return;
        int returnedId = data == null ? pendingId : data.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingId);
        if (request == REQUEST_CONFIGURE && result == RESULT_CANCELED && returnedId == pendingId
                && optionalConfiguration(manager.getAppWidgetInfo(pendingId))) {
            finishAdd();
        } else if (result != RESULT_OK || returnedId != pendingId) {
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
        boolean enabled = HomeSyncService.isRunning();
        int homes = HomePublisher.homeIds(this).length;
        LinearLayout form = vertical();
        form.setPadding(dp(22), dp(4), dp(22), dp(10));
        TextView connection = PageUi.text(this, homes == 0 ? "홈에 배치되지 않았어요" : "홈에 배치됨 · " + homes + "개",
                14, true, homes == 0 ? R.color.muted : R.color.positive);
        connection.setBackground(PageUi.shape(this, homes == 0 ? R.color.tile_surface : R.color.positive_surface, 13, 0));
        connection.setPadding(dp(12), dp(9), dp(12), dp(9));
        form.addView(connection);

        Button pin = PageUi.button(this, "홈에 위젯 추가", homes == 0 ? PageUi.Tone.PRIMARY : PageUi.Tone.TONAL,
                R.drawable.ui_add);
        addWithTopMargin(form, pin, 8);
        TextView syncState = PageUi.heading(this, enabled ? "자동 갱신 켜짐" : "자동 갱신 꺼짐", 16);
        addWithTopMargin(form, syncState, 18);
        form.addView(PageUi.text(this, "날씨, 일정 등 위젯이 보내는 변경을 홈에 반영합니다.", 13, false, R.color.muted));
        Button sync = PageUi.button(this, enabled ? "자동 갱신 끄기" : "자동 갱신 켜기", PageUi.Tone.TONAL, 0);
        addWithTopMargin(form, sync, 8);

        addWithTopMargin(form, PageUi.heading(this, "홈 편집 도구", 16), 18);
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

        ScrollView settings = new ScrollView(this);
        settings.addView(form);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("홈 설정").setView(settings)
                .setNegativeButton("닫기", null).create();
        sync.setOnClickListener(view -> {
            dialog.dismiss();
            if (enabled) HomeSyncService.disable(this);
            else startSync();
        });
        pin.setOnClickListener(view -> {
            dialog.dismiss();
            if (!pinWidget()) tell(getString(R.string.pin_from_home));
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
        return manager.isRequestPinAppWidgetSupported()
                && manager.requestPinAppWidget(HomePublisher.component(this), null, null);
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
            Log.w("WidgetLab", "home_grid_start_failed", error);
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

