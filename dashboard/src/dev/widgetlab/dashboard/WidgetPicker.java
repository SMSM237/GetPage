package dev.widgetlab.dashboard;

import android.app.Activity;
import android.app.Dialog;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Process;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.RemoteViews;
import android.widget.TextView;

import java.text.Collator;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.ArrayList;
import java.util.Locale;
import java.util.function.Consumer;

final class WidgetPicker extends Dialog {
    private static final String TAG = "WidgetLab";
    private final Activity activity;
    private final AppWidgetManager manager;
    private final ArrayList<Entry> all = new ArrayList<>();
    private final ArrayList<Choice> results = new ArrayList<>();
    private final Map<String, Drawable.ConstantState> icons = new HashMap<>();
    private final Set<String> sharedAppNames = new HashSet<>();
    private final Set<String> sharedWidgetNames = new HashSet<>();
    private TextView title;
    private View filtersBar;
    private View searchBar;
    private View back;
    private Choice variants;
    private int listPosition;
    private int listOffset;
    private boolean queryFailed;
    private final LruCache<ComponentName, Preview> previews = new LruCache<>(20);
    private final Typeface regular;
    private final Typeface bold;
    private GridView grid;
    private LinearLayout empty;
    private TextView emptyTitle;
    private TextView matches;
    private EditText search;
    private SizeFilter sizeFilter = SizeFilter.ALL;
    private PreviewAdapter adapter;

    static void open(Activity activity, AppWidgetManager manager,
                     Consumer<AppWidgetProviderInfo> select) {
        WidgetPicker picker = new WidgetPicker(activity, manager);
        picker.show();
        picker.build(select);
    }

    private WidgetPicker(Activity activity, AppWidgetManager manager) {
        super(activity, R.style.DashboardTheme);
        this.activity = activity;
        this.manager = manager;
        regular = activity.getResources().getFont(R.font.wanted_regular);
        bold = activity.getResources().getFont(R.font.wanted_bold);

        loadProviders();
    }

    private void loadProviders() {
        all.clear();
        sharedAppNames.clear();
        sharedWidgetNames.clear();
        Map<String, String> owners = new HashMap<>();
        queryFailed = false;
        Set<ComponentName> seen = new HashSet<>();
        Map<String, String> packages = new HashMap<>();
        List<AppWidgetProviderInfo> available;
        try {
            available = manager.getInstalledProvidersForProfile(Process.myUserHandle());
        } catch (RuntimeException unavailable) {
            queryFailed = true;
            return;
        }
        for (AppWidgetProviderInfo info : available) {
            if (info == null || info.provider == null
                    || info.provider.getPackageName().equals(activity.getPackageName())
                    || (info.widgetCategory & AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN) == 0
                    || (info.widgetFeatures & AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER) != 0
                    || !seen.add(info.provider)) continue;
            try {
                Entry entry = entry(info);
                String key = normalized(entry.appName);
                String other = packages.putIfAbsent(key, info.provider.getPackageName());
                if (other != null && !other.equals(info.provider.getPackageName())) sharedAppNames.add(key);
                String name = normalized(entry.name);
                String owner = owners.putIfAbsent(name, info.provider.getPackageName());
                if (owner != null && !owner.equals(info.provider.getPackageName())) sharedWidgetNames.add(name);
                all.add(entry);
            } catch (RuntimeException unavailable) {
                Log.w(TAG, "widget_metadata_unavailable");
            }
        }
        Collator order = Collator.getInstance();
        all.sort((a, b) -> {
            int byApp = order.compare(a.appName, b.appName);
            if (byApp != 0) return byApp;
            int byName = order.compare(normalized(a.name), normalized(b.name));
            if (byName != 0) return byName;
            if (a.width != b.width) return Integer.compare(a.width, b.width);
            if (a.height != b.height) return Integer.compare(a.height, b.height);
            return a.info.provider.compareTo(b.info.provider);
        });
    }

    // Ignore case, compatibility forms and invisible separators while keeping the provider identity.
    private static String normalized(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[\\p{Cf}\\p{Z}\\s]+", "");
    }

    @Override
    public void cancel() {
        if (variants == null) {
            super.cancel();
            return;
        }
        variants = null;
        title.setText("위젯 고르기");
        back.setContentDescription("닫기");
        searchBar.setVisibility(View.VISIBLE);
        filtersBar.setVisibility(View.VISIBLE);
        filter(search.getText().toString());
        grid.setSelectionFromTop(listPosition, listOffset);
    }

    private void build(Consumer<AppWidgetProviderInfo> select) {
        LinearLayout page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(activity.getColor(R.color.paper));
        page.setFocusableInTouchMode(true);
        page.setAccessibilityPaneTitle("위젯 고르기");
        page.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets system = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            Insets keyboard = insets.getInsets(WindowInsets.Type.ime());
            int width = activity.getWindowManager().getCurrentWindowMetrics().getBounds().width();
            int gutter = dp(17) + Math.max(0, (width - system.left - system.right - dp(760)) / 2);
            view.setPadding(gutter + system.left, dp(5) + system.top,
                    gutter + system.right, dp(8) + Math.max(system.bottom, keyboard.bottom));
            return WindowInsets.CONSUMED;
        });

        LinearLayout heading = new LinearLayout(activity);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        View close = PageUi.iconButton(activity, R.drawable.ui_back, "닫기", false);
        back = close;
        close.setOnClickListener(view -> cancel());
        LinearLayout.LayoutParams backSize = new LinearLayout.LayoutParams(dp(48), dp(48));
        backSize.setMarginEnd(dp(6));
        heading.addView(close, backSize);
        title = PageUi.heading(activity, "위젯 고르기", 23);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setLetterSpacing(-.022f);
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(heading);

        LinearLayout searchBox = new LinearLayout(activity);
        searchBar = searchBox;
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setBackground(PageUi.shape(activity, R.color.white, 18, R.color.line));
        ImageView magnifier = new ImageView(activity);
        magnifier.setImageResource(R.drawable.ui_search);
        magnifier.setColorFilter(activity.getColor(R.color.muted));
        magnifier.setScaleType(ImageView.ScaleType.CENTER);
        magnifier.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        searchBox.addView(magnifier, new LinearLayout.LayoutParams(dp(44), dp(48)));
        search = new EditText(activity);
        search.setHint("앱 또는 위젯 검색");
        search.setSingleLine(true);
        search.setTypeface(regular);
        search.setTextColor(activity.getColor(R.color.ink));
        search.setHintTextColor(activity.getColor(R.color.muted));
        search.setMinHeight(dp(48));
        search.setPadding(0, dp(6), 0, dp(6));
        search.setTextSize(16);
        search.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setOnFocusChangeListener((field, focused) -> searchBox.setBackground(
                PageUi.shape(activity, R.color.white, 18, focused ? R.color.accent : R.color.line)));
        search.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            activity.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(), 0);
            search.clearFocus();
            return true;
        });
        searchBox.addView(search, new LinearLayout.LayoutParams(0, -2, 1));
        View clear = PageUi.iconButton(activity, R.drawable.ui_close, "검색어 지우기", false);
        clear.setVisibility(View.INVISIBLE);
        clear.setOnClickListener(view -> search.setText(""));
        searchBox.addView(clear, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(-1, -2);
        searchParams.setMargins(0, dp(9), 0, dp(6));
        page.addView(searchBox, searchParams);

        RadioGroup filters = new RadioGroup(activity);
        filters.setOrientation(LinearLayout.HORIZONTAL);
        int first = addSizeFilters(filters);
        HorizontalScrollView filterBar = new HorizontalScrollView(activity);
        filtersBar = filterBar;
        filterBar.setHorizontalScrollBarEnabled(false);
        filterBar.addView(filters);
        page.addView(filterBar);

        matches = caption("", 13, true, R.color.muted);
        matches.setPadding(dp(2), dp(8), 0, dp(8));
        matches.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        page.addView(matches);

        empty = new LinearLayout(activity);
        empty.setOrientation(LinearLayout.VERTICAL);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(12), dp(12), dp(12), dp(12));
        emptyTitle = PageUi.heading(activity, "", 17);
        emptyTitle.setGravity(Gravity.CENTER);
        empty.addView(emptyTitle);
        {
            Button reset = PageUi.button(activity, all.isEmpty() ? "다시 불러오기" : "검색 및 크기 초기화", PageUi.Tone.TEXT, 0);
            reset.setOnClickListener(view -> {
                if (all.isEmpty()) {
                    loadProviders();
                    reset.setText(all.isEmpty() ? "다시 불러오기" : "검색 및 크기 초기화");
                }
                filters.check(first);
                search.setText("");
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
            params.topMargin = dp(8);
            empty.addView(reset, params);
        }
        page.addView(empty, new LinearLayout.LayoutParams(-1, 0, 1));

        grid = new GridView(activity);
        grid.setId(R.id.widget_picker_grid);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(dp(activity.getResources().getConfiguration().fontScale > 1.18f ? 200 : 148));
        grid.setHorizontalSpacing(dp(12));
        grid.setVerticalSpacing(dp(12));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setGravity(Gravity.CENTER);
        grid.setClipToPadding(false);
        grid.setPadding(0, 0, 0, dp(8));
        grid.setSelector(PageUi.actionBackground(activity, 0, 0, R.color.accent, 17));
        grid.setDrawSelectorOnTop(true);
        page.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        adapter = new PreviewAdapter();
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((parent, view, position, rowId) -> {
            if (position < 0 || position >= results.size()) return;
            Choice chosen = results.get(position);
            if (chosen.items.size() > 1) {
                listPosition = grid.getFirstVisiblePosition();
                listOffset = grid.getChildCount() == 0 ? 0 : grid.getChildAt(0).getTop();
                activity.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(), 0);
                search.clearFocus();
                variants = chosen;
                title.setText(chosen.first().name);
                back.setContentDescription("위젯 목록으로");
                searchBar.setVisibility(View.GONE);
                filtersBar.setVisibility(View.GONE);
                filter("");
                return;
            }
            dismiss();
            select.accept(chosen.first().info);
        });

        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                clear.setVisibility(s.length() == 0 ? View.INVISIBLE : View.VISIBLE);
                filter(s.toString());
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });
        filters.check(first);
        filters.setOnCheckedChangeListener((group, checkedId) -> {
            View child = group.findViewById(checkedId);
            if (child == null) return;
            sizeFilter = (SizeFilter) child.getTag();
            filter(search.getText().toString());
        });
        filter("");
        setContentView(page);
        Window window = getWindow();
        window.setLayout(-1, -1);
        window.setDecorFitsSystemWindows(false);
        int appearance = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        boolean dark = (activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        WindowInsetsController controller = window.getInsetsController();
        if (controller != null) controller.setSystemBarsAppearance(dark ? 0 : appearance, appearance);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        page.requestFocus();
        page.requestApplyInsets();
    }

    private int addSizeFilters(RadioGroup row) {
        int first = 0;
        for (SizeFilter filter : SizeFilter.values()) {
            RadioButton chip = new RadioButton(activity);
            chip.setId(View.generateViewId());
            chip.setTag(filter);
            chip.setText(filter.label);
            chip.setTextSize(14);
            chip.setTypeface(bold);
            chip.setAllCaps(false);
            chip.setButtonDrawable(null);
            chip.setMinHeight(dp(48));
            chip.setMinWidth(dp(56));
            chip.setPaddingRelative(dp(13), 0, dp(13), 0);
            chip.setGravity(Gravity.CENTER);
            int[] checked = {android.R.attr.state_checked};
            int[] normal = {};
            chip.setTextColor(new ColorStateList(new int[][]{checked, normal},
                    new int[]{activity.getColor(R.color.accent), activity.getColor(R.color.ink)}));
            StateListDrawable style = new StateListDrawable();
            style.addState(checked, PageUi.actionBackground(activity, R.color.accent_surface, R.color.accent, R.color.accent, 14));
            style.addState(normal, PageUi.actionBackground(activity, R.color.tile_surface, 0, R.color.ink, 14));
            chip.setBackground(style);
            RadioGroup.LayoutParams spec = new RadioGroup.LayoutParams(-2, -2);
            spec.setMarginEnd(dp(6));
            row.addView(chip, spec);
            if (first == 0) first = chip.getId();
        }
        return first;
    }

    private void filter(String query) {
        String term = normalized(query);
        results.clear();
        if (variants == null) {
            Map<String, Choice> groups = new LinkedHashMap<>();
            for (Entry entry : all) {
                if (!entry.searchKey.contains(term) || (sizeFilter != SizeFilter.ALL && entry.sizeFilter != sizeFilter)) continue;
                String key = entry.info.provider.getPackageName() + "/" + normalized(entry.name);
                groups.computeIfAbsent(key, ignored -> new Choice()).items.add(entry);
            }
            results.addAll(groups.values());
            matches.setText(activity.getString(R.string.widget_count, results.size()));
        } else {
            for (Entry entry : variants.items) {
                Choice choice = new Choice();
                choice.items.add(entry);
                results.add(choice);
            }
            matches.setText(activity.getString(R.string.choose_variant, variants.first().appName, results.size()));
        }
        adapter.notifyDataSetChanged();
        grid.setSelection(0);
        emptyTitle.setText(queryFailed ? "위젯 목록을 불러오지 못했어요"
                : all.isEmpty() ? "추가할 수 있는 위젯이 없어요"
                : term.isEmpty() ? "선택한 크기의 위젯이 없어요" : "일치하는 위젯이 없어요");
        empty.setVisibility(results.isEmpty() ? View.VISIBLE : View.GONE);
        grid.setVisibility(results.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private Entry entry(AppWidgetProviderInfo info) {
        String name = WidgetLayoutState.label(activity, info);
        String packageName = info.provider.getPackageName();
        String appName = packageName;
        try {
            PackageManager packages = activity.getPackageManager();
            appName = packages.getApplicationLabel(packages.getApplicationInfo(packageName, 0)).toString();
        } catch (PackageManager.NameNotFoundException ignored) {
            // A package can be removed while the picker is being opened.
        }
        String description = "";
        try {
            CharSequence value = info.loadDescription(activity);
            if (value != null) description = value.toString().trim();
        } catch (RuntimeException ignored) {
            // Descriptions are optional and may belong to a disabled resource package.
        }
        int width = WidgetLayoutState.span(activity, info, true);
        int height = WidgetLayoutState.span(activity, info, false);
        return new Entry(info, name, appName, packageName, description, width, height,
                info.targetCellWidth <= 0 || info.targetCellHeight <= 0);
    }

    private Drawable icon(Entry entry) {
        String pkg = entry.info.provider.getPackageName();
        Drawable.ConstantState state = icons.get(pkg);
        if (state != null) return state.newDrawable(activity.getResources());
        try {
            Drawable icon = activity.getPackageManager().getApplicationIcon(pkg);
            if (icon.getConstantState() != null) icons.put(pkg, icon.getConstantState());
            return icon;
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
            return null;
        }
    }

    private Preview preview(Entry entry) {
        AppWidgetProviderInfo info = entry.info;
        if (Build.VERSION.SDK_INT >= 35 && (info.generatedPreviewCategories
                & AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN) != 0) {
            try {
                Drawable result = drawPreview(entry, manager.getWidgetPreview(info.provider,
                        info.getProfile(), AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN));
                if (result != null) {
                    return new Preview(result, "", "generated");
                }
            } catch (RuntimeException exception) {
                // Fall through to the provider layout or preview image.
            }
        }
        if (info.previewLayout != 0) {
            Preview layout = inflatePreview(entry, info.previewLayout, "", "layout");
            if (layout != null) {
                return layout;
            }
        }
        if (info.previewImage != 0) {
            Drawable drawable = info.loadPreviewImage(activity, activity.getResources().getDisplayMetrics().densityDpi);
            if (drawable != null) {
                return new Preview(drawable, "", "image");
            }
        }
        if (info.initialLayout != 0) {
            Preview template = inflatePreview(entry, info.initialLayout, "기본 화면", "initial");
            if (template != null) {
                return template;
            }
        }
        return new Preview(info.loadIcon(activity, activity.getResources().getDisplayMetrics().densityDpi),
                "제공된 미리보기 없음", "icon");
    }

    private Preview inflatePreview(Entry entry, int layoutId, String caption, String origin) {
        try {
            RemoteViews layout = new RemoteViews(entry.info.provider.getPackageName(), layoutId);
            Drawable drawable = drawPreview(entry, layout);
            return drawable == null ? null : new Preview(drawable, caption, origin);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private Drawable drawPreview(Entry entry, RemoteViews remoteViews) {
        if (remoteViews == null) {
            return null;
        }
        View widget = remoteViews.apply(activity, null);
        int width = dp(Math.max(150, Math.min(380, entry.width * 68)));
        int height = dp(Math.max(62, Math.min(320, entry.height * 62)));
        widget.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        widget.layout(0, 0, width, height);

        float scale = Math.min(1f, Math.min(420f / width, 270f / height));
        Bitmap bitmap = Bitmap.createBitmap(Math.max(1, Math.round(width * scale)),
                Math.max(1, Math.round(height * scale)), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.scale(scale, scale);
        widget.draw(canvas);
        return new BitmapDrawable(activity.getResources(), bitmap);
    }

    private TextView caption(String message, int sp, boolean strong, int color) {
        TextView text = new TextView(activity);
        text.setText(message);
        text.setTypeface(strong ? bold : regular);
        text.setTextColor(activity.getColor(color));
        text.setTextSize(sp);
        return text;
    }

    private int dp(float value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private final class PreviewAdapter extends BaseAdapter {
        @Override public int getCount() { return results.size(); }
        @Override public Entry getItem(int position) { return results.get(position).first(); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Cell cell = convertView instanceof Cell ? (Cell) convertView : new Cell();
            Entry entry = getItem(position);
            cell.assign(results.get(position), position);
            Preview known = previews.get(entry.info.provider);
            if (known != null) {
                cell.show(entry, known);
            } else {
                grid.post(() -> {
                    if (!isShowing() || cell.getTag() != entry) {
                        return;
                    }
                    Preview value = previews.get(entry.info.provider);
                    if (value == null) {
                        try {
                            value = preview(entry);
                        } catch (RuntimeException exception) {
                            value = new Preview(null, "제공된 미리보기 없음", "fallback");
                        }
                        previews.put(entry.info.provider, value);
                    }
                    cell.show(entry, value);
                });
            }
            return cell;
        }
    }

    private final class Cell extends LinearLayout {
        private final ImageView image;
        private final TextView source;
        private final TextView title;
        private final TextView appName;
        private final ImageView appIcon;
        private final ImageView addMark;
        private final TextView size;

        Cell() {
            super(activity);
            setLayoutParams(new AbsListView.LayoutParams(-1, -2));
            setOrientation(VERTICAL);
            setPadding(dp(10), dp(10), dp(10), dp(10));
            setBackground(PageUi.shape(activity, R.color.white, 20, 0));
            setScreenReaderFocusable(true);

            FrameLayout stage = new FrameLayout(activity);
            stage.setBackground(PageUi.shape(activity, R.color.canvas, 12, 0));
            stage.setClipToOutline(true);
            addView(stage, new LinearLayout.LayoutParams(-1, dp(122)));
            image = new ImageView(activity);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            stage.addView(image, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
            source = caption("", 11, false, R.color.muted);
            source.setGravity(Gravity.CENTER);
            source.setPadding(dp(2), 0, dp(2), dp(5));
            stage.addView(source, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

            title = caption("", 15, true, R.color.ink);
            title.setMinLines(2);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams titleSize = new LinearLayout.LayoutParams(-1, -2);
            titleSize.setMargins(dp(2), dp(7), dp(2), 0);
            addView(title, titleSize);
            LinearLayout app = new LinearLayout(activity);
            app.setGravity(Gravity.CENTER_VERTICAL);
            appIcon = new ImageView(activity);
            appIcon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            app.addView(appIcon, new LinearLayout.LayoutParams(dp(18), dp(18)));
            appName = caption("", 12, false, R.color.muted);
            appName.setSingleLine();
            appName.setEllipsize(TextUtils.TruncateAt.END);
            appName.setPadding(dp(5), 0, dp(1), 0);
            app.addView(appName, new LinearLayout.LayoutParams(0, -2, 1));
            addView(app);
            LinearLayout details = new LinearLayout(activity);
            details.setGravity(Gravity.CENTER_VERTICAL);
            size = caption("", 13, true, R.color.accent);
            size.setSingleLine();
            size.setEllipsize(TextUtils.TruncateAt.END);
            size.setPadding(dp(2), dp(2), 0, dp(2));
            details.addView(size, new LinearLayout.LayoutParams(0, -2, 1));
            addMark = new ImageView(activity);
            addMark.setImageResource(R.drawable.ui_add);
            addMark.setColorFilter(activity.getColor(R.color.accent));
            addMark.setPadding(dp(5), dp(5), dp(5), dp(5));
            addMark.setBackground(PageUi.shape(activity, R.color.accent_surface, 10, 0));
            addMark.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            details.addView(addMark, new LinearLayout.LayoutParams(dp(26), dp(26)));
            LinearLayout.LayoutParams bottom = new LinearLayout.LayoutParams(-1, -2);
            bottom.topMargin = dp(6);
            addView(details, bottom);
        }

        void assign(Choice choice, int position) {
            Entry entry = choice.first();
            setTag(entry);
            boolean grouped = choice.items.size() > 1;
            String label = sharedWidgetNames.contains(normalized(entry.name))
                    ? entry.appName + " · " + entry.name : entry.name;
            if (variants != null) {
                String detail = entry.description.isEmpty() || normalized(entry.name).equals(normalized(entry.description))
                        ? "모양" : entry.description;
                label = (position + 1) + ". " + detail;
            }
            title.setText(label);
            String appLabel = sharedAppNames.contains(normalized(entry.appName))
                    ? entry.info.provider.getPackageName() : entry.appName;
            if (grouped && !sharedAppNames.contains(normalized(entry.appName))) {
                Set<String> dimensions = new java.util.LinkedHashSet<>();
                for (Entry item : choice.items) {
                    dimensions.add((item.estimated ? "약 " : "") + item.width + "×" + item.height);
                }
                String sizes = TextUtils.join(" · ", dimensions);
                appLabel = sharedWidgetNames.contains(normalized(entry.name)) ? sizes : appLabel + "  ·  " + sizes;
            }
            appName.setText(appLabel);
            appIcon.setImageDrawable(icon(entry));
            String dimensions = (entry.estimated ? "약 " : "") + entry.width + " × " + entry.height + "칸";
            String action = grouped ? "모양 " + choice.items.size() + "개" : dimensions;
            size.setText(action);
            size.setContentDescription(grouped ? action : (entry.estimated ? "예상 크기, " : "권장 크기, ")
                    + "가로 " + entry.width + "칸, 세로 " + entry.height + "칸");
            addMark.setImageResource(grouped ? R.drawable.ui_forward : R.drawable.ui_add);
            setContentDescription(label + ", " + appLabel + ", " + size.getContentDescription()
                    + (grouped ? ", 모양 선택" : ", 추가"));
            image.setImageDrawable(null);
            source.setText("");
        }

        void show(Entry entry, Preview preview) {
            if (getTag() != entry) {
                return;
            }
            boolean icon = "icon".equals(preview.origin) || "fallback".equals(preview.origin);
            int size = icon ? dp(44) : -1;
            int padding = icon ? 0 : dp(8);
            image.setPadding(padding, padding, padding, padding);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(size, size, Gravity.CENTER);
            if (!preview.caption.isEmpty()) {
                params.bottomMargin = dp(18);
            }
            image.setLayoutParams(params);
            image.setImageDrawable(preview.image);
            source.setText(preview.caption);
        }
    }

    private enum SizeFilter {
        ALL("전체"), SMALL("소형"), WIDE("가로형"), LARGE("대형");

        final String label;

        SizeFilter(String label) { this.label = label; }

        static SizeFilter forSize(int width, int height) {
            if (width <= 2 && height <= 2) return SMALL;
            return width > height ? WIDE : LARGE;
        }
    }

    private static final class Choice {
        final List<Entry> items = new ArrayList<>();

        Entry first() {
            return items.get(0);
        }
    }

    private static final class Entry {
        final AppWidgetProviderInfo info;
        final String name;
        final String appName;
        final String searchKey;
        final String description;
        final int width;
        final int height;
        final boolean estimated;
        final SizeFilter sizeFilter;

        Entry(AppWidgetProviderInfo info, String name, String appName, String packageName,
              String description, int width, int height, boolean estimated) {
            this.info = info;
            this.name = name;
            this.appName = appName;
            this.description = description;
            this.searchKey = normalized(name) + "\n" + normalized(appName) + "\n" + normalized(packageName)
                    + "\n" + normalized(description) + "\n" + width + "x" + height + "\n" + width + "×" + height;
            this.width = width;
            this.height = height;
            this.estimated = estimated;
            this.sizeFilter = SizeFilter.forSize(width, height);
        }
    }

    private static final class Preview {
        final Drawable image;
        final String caption;
        final String origin;

        Preview(Drawable image, String caption, String origin) {
            this.image = image;
            this.caption = caption;
            this.origin = origin;
        }
    }
}
