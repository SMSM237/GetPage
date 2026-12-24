package dev.widgetlab.dashboard;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.util.SizeF;
import android.view.View;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class HomeSyncService extends Service {
    private static final String CHANNEL = "home_updates";
    private static final String ACTION_STOP = "dev.widgetlab.dashboard.STOP_HOME_SYNC";
    private static final String WAIT_FOR_PIN = "wait_for_home_pin";
    private static final String MODE_KEY = "mode";
    private static final long PIN_TIMEOUT_MS = 60_000;
    private static final int MAX_BATCH_PIXELS = 6_000_000;
    private static final int INLINE_TOTAL_PIXELS = 900_000;

    private static HomeSyncService running;
    private final Handler main = new Handler(Looper.getMainLooper());
    // Serialise writes and revocations even if the user quickly stops and restarts syncing.
    private static final ExecutorService files = Executors.newSingleThreadExecutor();
    private static final Set<Runnable> observers = new HashSet<>();
    private static boolean starting;
    private static boolean failed;
    private static long lastPublished;
    private int retries;
    private final Runnable recover = this::retryPublish;
    private final Map<Float, Map<Integer, HomeFrame>> frames = new HashMap<>();
    // Only expose completed publications to the editor. The working map may be mid-batch.
    private final Map<Float, Map<Integer, HomeFrame>> published = new HashMap<>();
    private final Map<Float, Map<Integer, WidgetRenderSize>> attemptedSizes = new HashMap<>();
    private final Map<Integer, Runnable> settle = new HashMap<>();
    private final Set<Integer> changed = new HashSet<>();
    private final Set<Integer> dynamicViews = new HashSet<>();
    private final Set<Integer> alternateHomeLayouts = new HashSet<>();
    private final Set<Integer> homeTopRequests = new HashSet<>();
    private final Runnable publish = this::publishLatest;
    private final Runnable minute = this::refreshDynamicViews;
    private final WidgetHostSession.Listener providerUpdates = this::providerChanged;
    private final BroadcastReceiver displayEvents = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                for (WidgetLayoutState.Slot slot : WidgetLayoutState.read(context).slots) changed.add(slot.id);
                schedule();
            }
            scheduleMinute();
        }
    };
    private WidgetHostSession session;
    private AppWidgetManager manager;
    private HomeFrameStore store;
    private String launcher;
    private String inlineLauncher;
    private Set<Uri> displayedImages = Collections.emptySet();
    private boolean encoding;
    private boolean continuingBatch;
    private boolean captureFailed;
    private boolean redraw = true;
    private int layoutVersion;
    private boolean resetScroll;
    private boolean hadHome;
    private long waitForPinUntil;
    private int lastClickId;
    private String lastClickKey;
    private long lastClickTime;

    private static final class Capture {
        final float width;
        final int id;
        final WidgetRenderSize size;
        final LiveWidgetView.Preview preview;
        HomeFrame stored;

        Capture(float width, int id, WidgetRenderSize size, LiveWidgetView.Preview preview) {
            this.width = width;
            this.id = id;
            this.size = size;
            this.preview = preview;
        }
    }

    static boolean isRunning() {
        return running != null;
    }

    static void observe(Runnable listener) {
        observers.add(listener);
    }

    static void unobserve(Runnable listener) {
        observers.remove(listener);
    }

    private static void signal() {
        for (Runnable observer : new ArrayList<>(observers)) observer.run();
    }

    static String status(Context context) {
        if (failed) return "갱신 확인 필요";
        if (starting) return "연결 중";
        if (HomePublisher.homeIds(context).length == 0) return "홈에 추가";
        if (running == null) return "갱신 꺼짐";
        return lastPublished == 0 ? "홈 반영 중" : "자동 갱신 중";
    }

    static long lastPublished() {
        return lastPublished;
    }

    static boolean hasProblem() {
        return failed;
    }

    static void refresh(Context context) {
        if (running == null) {
            enable(context, false);
            return;
        }
        running.retries = 0;
        running.main.removeCallbacks(running.recover);
        running.attemptedSizes.clear();
        homeLayoutChanged();
    }

    private void retryPublish() {
        if (this != running) return;
        attemptedSizes.clear();
        redraw = true;
        schedule();
    }

    private void reportFailure() {
        failed = true;
        signal();
        if (retries < 3 && !main.hasCallbacks(recover)) {
            main.postDelayed(recover, 1500L << retries++);
        }
    }

    static boolean wasEnabled(Context context) {
        return settings(context).contains(MODE_KEY);
    }

    static void resumeIfEnabled(Context context) {
        if (!isRunning() && !starting && wasEnabled(context) && HomePublisher.homeIds(context).length > 0) {
            try {
                context.startForegroundService(new Intent(context, HomeSyncService.class));
                starting = true;
                signal();
            } catch (RuntimeException error) {
                failed = true;
                signal();
            }
        }
    }

    static void enable(Context context, boolean waitForPin) {
        SharedPreferences preferences = settings(context);
        String previous = preferences.getString(MODE_KEY, null);
        if (!preferences.edit().putString(MODE_KEY, "PREVIEW").commit()) {
            throw new IllegalStateException("Could not save home update setting");
        }
        try {
            context.startForegroundService(new Intent(context, HomeSyncService.class)
                    .putExtra(WAIT_FOR_PIN, waitForPin));
            starting = running == null;
            failed = false;
            signal();
        } catch (RuntimeException error) {
            preferences.edit().putString(MODE_KEY, previous).apply();
            throw error;
        }
    }

    static void disable(Context context) {
        settings(context).edit().remove(MODE_KEY).apply();
        if (running != null) {
            running.main.removeCallbacksAndMessages(null);
            running = null;
        }
        starting = false;
        failed = false;
        lastPublished = 0;
        context.stopService(new Intent(context, HomeSyncService.class));
        HomePublisher.showNotice(context, context.getString(R.string.home_sync_enable));
        HomeFrameStore store = new HomeFrameStore(context.getApplicationContext());
        files.execute(() -> {
            store.share(null, Collections.emptySet());
            store.clear();
        });
        signal();
    }

    static boolean homeLayoutChanged() {
        if (running == null) return false;
        running.layoutVersion++;
        running.continuingBatch = false;
        running.redraw = true;
        running.schedule();
        return true;
    }

    static HomeFrame publishedFrame(float width, int id, WidgetRenderSize requested) {
        HomeSyncService service = running;
        if (service == null) return null;
        HomeFrame result = service.published.getOrDefault(width, Collections.emptyMap()).get(id);
        return result != null && requested.matches(result.size) ? result : null;
    }

    static void readPublished(HomeFrame frame, java.util.function.Consumer<Bitmap> ready) {
        HomeSyncService service = running;
        if (service == null) {
            ready.accept(null);
            return;
        }
        files.execute(() -> {
            Bitmap decoded;
            try {
                decoded = service.store.editBitmap(frame);
            } catch (RuntimeException unavailable) {
                decoded = null;
            }
            Bitmap bitmap = decoded;
            service.main.post(() -> ready.accept(service == running ? bitmap : null));
        });
    }

    static void scrollHomeToTop(int id) {
        HomeSyncService service = running;
        if (service == null) return;
        service.homeTopRequests.add(id);
        service.redraw = true;
        service.schedule();
    }

    static boolean runHomeControl(int id, float width, String key) {
        HomeSyncService service = running;
        if (service == null) return false;
        // The action belongs to the frame the launcher received, not an in-flight resize.
        HomeFrame frame = service.published.getOrDefault(width, Collections.emptyMap()).get(id);
        if (frame == null || !frame.hasAction(key)) return false;
        long now = SystemClock.elapsedRealtime();
        if (id == service.lastClickId && key.equals(service.lastClickKey) && now - service.lastClickTime < 230) {
            return true;
        }
        LiveWidgetView view = service.session.viewFor(id, service.manager.getAppWidgetInfo(id));
        if (view == null) return false;
        view = view.forHomeRendering();
        view.layoutForHome(frame.layoutSize);
        View target = WidgetControls.findCurrent(view, key);
        if (!WidgetControls.perform(target)) {
            service.markChanged(id);
            return false;
        }
        service.lastClickId = id;
        service.lastClickKey = key;
        service.lastClickTime = now;
        service.markChanged(id);
        service.requestSettledFrame(id);
        return true;
    }

    private void requestSettledFrame(int id) {
        Runnable retry = settle.remove(id);
        if (retry != null) main.removeCallbacks(retry);
        Runnable frame = () -> {
            settle.remove(id);
            markChanged(id);
        };
        settle.put(id, frame);
        main.postDelayed(frame, 1_250);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        manager = AppWidgetManager.getInstance(this);
        session = WidgetHostSession.get(this);
        store = new HomeFrameStore(getApplicationContext());
        IntentFilter events = new IntentFilter(Intent.ACTION_SCREEN_ON);
        events.addAction(Intent.ACTION_SCREEN_OFF);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(displayEvents, events, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(displayEvents, events);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        starting = false;
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            disable(this);
            return START_NOT_STICKY;
        }
        boolean homePresent = HomePublisher.homeIds(this).length > 0;
        boolean waiting = intent != null && intent.getBooleanExtra(WAIT_FOR_PIN, false);
        if (!wasEnabled(this) || (!homePresent && !waiting)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        hadHome = homePresent;
        waitForPinUntil = waiting ? SystemClock.elapsedRealtime() + PIN_TIMEOUT_MS : 0;
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(47, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(47, notification());
            }
            session.subscribe(providerUpdates);
        } catch (RuntimeException unavailable) {
            failed = true;
            signal();
            HomePublisher.showNotice(this, getString(R.string.widget_setup));
            stopSelf();
            return START_NOT_STICKY;
        }
        if (running != this) {
            resetScroll = true;
            lastPublished = 0;
        }
        running = this;
        failed = false;
        signal();
        schedule();
        scheduleMinute();
        if (waiting) main.postDelayed(this::schedule, PIN_TIMEOUT_MS);
        return START_STICKY;
    }

    private void providerChanged(int id, boolean removed) {
        if (removed) {
            for (Map<Integer, HomeFrame> variant : frames.values()) variant.remove(id);
            dynamicViews.remove(id);
            Runnable retry = settle.remove(id);
            if (retry != null) main.removeCallbacks(retry);
            layoutVersion++;
            redraw = true;
        } else {
            requestSettledFrame(id);
        }
        markChanged(id);
    }

    private void markChanged(int id) {
        changed.add(id);
        schedule();
    }

    private void schedule() {
        if (running == this && !encoding && !main.hasCallbacks(publish)) main.postDelayed(publish, 300);
    }

    private void refreshDynamicViews() {
        changed.addAll(dynamicViews);
        if (!changed.isEmpty()) schedule();
        scheduleMinute();
    }

    private void scheduleMinute() {
        main.removeCallbacks(minute);
        if (running != this || !getSystemService(PowerManager.class).isInteractive()) return;
        main.postDelayed(minute, 60_000 - System.currentTimeMillis() % 60_000 + 200);
    }

    @Override
    public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        attemptedSizes.clear();
        homeLayoutChanged();
    }

    private void publishLatest() {
        try {
            collectFrames();
        } catch (RuntimeException unavailable) {
            encoding = false;
            reportFailure();
        }
    }

    private void collectFrames() {
        if (encoding || running != this || !wasEnabled(this)) return;
        int[] instances = HomePublisher.homeIds(this);
        if (instances.length == 0) {
            if (hadHome || SystemClock.elapsedRealtime() >= waitForPinUntil) {
                disable(this);
            }
            return;
        }
        hadHome = true;
        WidgetLayoutState layout = WidgetLayoutState.read(this);
        if (layout.slots.isEmpty()) {
            disable(this);
            HomePublisher.showNotice(this, "위젯 추가");
            return;
        }

        String hostPackage = HomeFrameStore.defaultHome(this);
        if (!Objects.equals(launcher, hostPackage)) {
            launcher = hostPackage;
            inlineLauncher = null;
            frames.clear();
            published.clear();
            attemptedSizes.clear();
            redraw = true;
        }
        // Finish the current pass before consuming new events, so a frequently changing first
        // widget cannot prevent the last widget on a long page from ever getting a turn.
        Set<Integer> dirty = continuingBatch ? Collections.emptySet() : new HashSet<>(changed);
        if (!continuingBatch) {
            changed.clear();
            captureFailed = false;
        }
        continuingBatch = false;
        Set<Float> widths = HomePublisher.viewportWidths(this, instances);
        Set<Integer> present = new HashSet<>();
        for (WidgetLayoutState.Slot slot : layout.slots) present.add(slot.id);
        frames.keySet().retainAll(widths);
        attemptedSizes.keySet().retainAll(widths);
        dynamicViews.retainAll(present);
        for (Map<Integer, HomeFrame> variant : frames.values()) variant.keySet().retainAll(present);
        for (Map<Integer, WidgetRenderSize> variant : attemptedSizes.values()) {
            variant.keySet().retainAll(present);
            variant.keySet().removeAll(dirty);
        }

        Map<Integer, String> labels = new HashMap<>();
        Map<Float, GridGeometry> grids = new LinkedHashMap<>();
        for (float width : widths) grids.put(width, new GridGeometry(width, layout.columns, layout.gapDp));
        List<Capture> batch = new ArrayList<>();
        int pixels = 0;
        boolean deferred = false;
        long deadline = SystemClock.uptimeMillis() + 32;
        float density = getResources().getDisplayMetrics().density;
        for (WidgetLayoutState.Slot slot : layout.slots) {
            AppWidgetProviderInfo info = manager.getAppWidgetInfo(slot.id);
            labels.put(slot.id, info == null ? "연결을 확인해 주세요" : WidgetLayoutState.label(this, info));
            LiveWidgetView canonical;
            try {
                canonical = session.viewFor(slot.id, info);
            } catch (RuntimeException error) {
                captureFailed = true;
                Log.w("GetPage", "home_widget_attach_failed");
                continue;
            }
            Map<Float, WidgetRenderSize> sizes = new LinkedHashMap<>();
            List<SizeF> placementSizes = new ArrayList<>();
            for (Map.Entry<Float, GridGeometry> entry : grids.entrySet()) {
                WidgetRenderSize size = new WidgetRenderSize(entry.getValue().size(slot.width, slot.height),
                        slot.contentScale, slot.zoom);
                sizes.put(entry.getKey(), size);
                placementSizes.add(size.display);
            }
            // Content scale is a host-side rendering choice. Providers get the actual slot sizes.
            if (canonical != null) canonical.sendSizes(placementSizes);
            LiveWidgetView view = null;
            for (Map.Entry<Float, WidgetRenderSize> entry : sizes.entrySet()) {
                float width = entry.getKey();
                WidgetRenderSize size = entry.getValue();
                Map<Integer, WidgetRenderSize> attempts = attemptedSizes.computeIfAbsent(width, ignored -> new HashMap<>());
                if (size.matches(attempts.get(slot.id))) continue;
                int estimate = (int) Math.min(LiveWidgetView.MAX_FRAME_PIXELS,
                        (double) Math.round(size.display.getWidth() * density)
                                * Math.round(size.display.getHeight() * density));
                if (canonical != null && !batch.isEmpty()
                        && (pixels + estimate > MAX_BATCH_PIXELS || SystemClock.uptimeMillis() >= deadline)) {
                    deferred = true;
                    continue;
                }
                attempts.put(slot.id, size);
                if (canonical == null) {
                    Map<Integer, HomeFrame> variant = frames.get(width);
                    if (variant != null && variant.remove(slot.id) != null) redraw = true;
                    continue;
                }
                try {
                    if (view == null) view = canonical.forHomeRendering();
                    LiveWidgetView.Preview preview = view.renderPreview(size, LiveWidgetView.MAX_FRAME_PIXELS);
                    if ((preview == null || preview.motion == null) && view.needsVisualPoll()) dynamicViews.add(slot.id);
                    if (preview != null) {
                        batch.add(new Capture(width, slot.id, size, preview));
                        pixels += preview.bitmap.getWidth() * preview.bitmap.getHeight();
                    } else {
                        captureFailed = true;
                    }
                } catch (RuntimeException error) {
                    captureFailed = true;
                    Log.w("GetPage", "home_widget_capture_failed");
                }
            }
        }

        if (batch.isEmpty()) {
            if (redraw || captureFailed) send(instances, layout, labels, hostPackage);
            if (!changed.isEmpty()) schedule();
            return;
        }
        boolean more = deferred;
        int version = layoutVersion;
        int inlinePixels = Math.max(1, INLINE_TOTAL_PIXELS / layout.slots.size() / Math.max(1, widths.size()));
        boolean useFiles = hostPackage != null && !hostPackage.equals(inlineLauncher);
        encoding = true;
        files.execute(() -> {
            for (Capture capture : batch) {
                try {
                    capture.stored = store.store(capture.size, capture.preview, useFiles, inlinePixels);
                } catch (RuntimeException error) {
                    Log.w("GetPage", "home_frame_encode_failed");
                }
            }
            main.post(() -> {
                encoding = false;
                if (running != this || !wasEnabled(this)) return;
                if (version != layoutVersion) {
                    attemptedSizes.clear();
                    schedule();
                    return;
                }
                for (Capture capture : batch) {
                    if (capture.stored == null) {
                        captureFailed = true;
                        continue;
                    }
                    Map<Integer, HomeFrame> variant = frames.computeIfAbsent(capture.width, ignored -> new HashMap<>());
                    HomeFrame visible = published.getOrDefault(capture.width, Collections.emptyMap()).get(capture.id);
                    if (capture.stored.sameContent(variant.get(capture.id), visible != null && visible.motion != null)) continue;
                    variant.put(capture.id, capture.stored);
                    redraw = true;
                }
                if (more) {
                    // Yield to input between captures. Only deliver a complete page to the launcher.
                    continuingBatch = true;
                    main.removeCallbacks(publish);
                    main.postDelayed(publish, 16);
                    return;
                }
                if (redraw || captureFailed) send(instances, layout, labels, hostPackage);
                if (!changed.isEmpty()) schedule();
            });
        });
    }

    private void send(int[] instances, WidgetLayoutState layout, Map<Integer, String> labels, String hostPackage) {
        Set<Uri> images = new HashSet<>();
        for (Map<Integer, HomeFrame> variant : frames.values()) {
            for (HomeFrame frame : variant.values()) if (frame.image != null) images.add(frame.image);
        }
        try {
            store.share(hostPackage, images);
        } catch (RuntimeException error) {
            if (Objects.equals(hostPackage, inlineLauncher)) {
                reportFailure();
                return;
            }
            Log.w("GetPage", "home_frame_share_unavailable");
            inlineLauncher = hostPackage;
            frames.clear();
            attemptedSizes.clear();
            schedule();
            return;
        }
        try {
            Set<Integer> currentHomes = new HashSet<>();
            for (int id : instances) currentHomes.add(id);
            alternateHomeLayouts.retainAll(currentHomes);
            int anchor = SystemClock.elapsedRealtime() - lastClickTime < 4_000 ? lastClickId : 0;
            Set<Integer> motion = HomePublisher.publish(this, instances, layout, frames, labels,
                    resetScroll, alternateHomeLayouts, homeTopRequests, anchor);
            homeTopRequests.clear();
            published.clear();
            for (Map.Entry<Float, Map<Integer, HomeFrame>> variant : frames.entrySet()) {
                Map<Integer, HomeFrame> visible = new HashMap<>();
                for (Map.Entry<Integer, HomeFrame> entry : variant.getValue().entrySet()) {
                    HomeFrame frame = entry.getValue();
                    if (frame.motion != null && !motion.contains(entry.getKey())) dynamicViews.add(entry.getKey());
                    visible.put(entry.getKey(), motion.contains(entry.getKey()) ? frame : frame.still());
                }
                published.put(variant.getKey(), visible);
            }
            dynamicViews.removeAll(motion);
            resetScroll = false;
            redraw = false;
            boolean incomplete = captureFailed;
            for (float width : HomePublisher.viewportWidths(this, instances)) {
                Map<Integer, HomeFrame> published = frames.getOrDefault(width, Collections.emptyMap());
                GridGeometry grid = new GridGeometry(width, layout.columns, layout.gapDp);
                for (WidgetLayoutState.Slot slot : layout.slots) {
                    HomeFrame frame = published.get(slot.id);
                    if (frame == null || !new WidgetRenderSize(grid.size(slot.width, slot.height),
                            slot.contentScale, slot.zoom).matches(frame.size)) {
                        incomplete = true;
                        break;
                    }
                }
            }
            if (incomplete) {
                reportFailure();
            } else {
                lastPublished = System.currentTimeMillis();
                retries = 0;
                failed = false;
                main.removeCallbacks(recover);
                signal();
            }
            Set<Uri> keep = new HashSet<>(displayedImages);
            keep.addAll(images);
            displayedImages = images;
            files.execute(() -> store.prune(keep));
        } catch (RuntimeException error) {
            Log.w("GetPage", "home_grid_publish_failed");
            reportFailure();
        }
    }

    private static SharedPreferences settings(Context context) {
        return context.getSharedPreferences("home_sync", MODE_PRIVATE);
    }

    private Notification notification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "홈 위젯 자동 갱신",
                NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 40,
                new Intent(this, DashboardActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 41,
                new Intent(this, HomeSyncService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.app_icon_notification).setContentTitle(getString(R.string.home_sync_title))
                .setContentIntent(open).setOngoing(true).setShowWhen(false).setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(new Notification.Action.Builder(null, "갱신 끄기", stop).build()).build();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        unregisterReceiver(displayEvents);
        session.unsubscribe(providerUpdates);
        if (running == this) {
            running = null;
            lastPublished = 0;
        }
        signal();
        super.onDestroy();
    }
}

