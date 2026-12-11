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
    private final ExecutorService files = Executors.newSingleThreadExecutor();
    private final Map<Float, Map<Integer, HomeFrame>> frames = new HashMap<>();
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

    static boolean wasEnabled(Context context) {
        return settings(context).contains(MODE_KEY);
    }

    static void resumeIfEnabled(Context context) {
        if (!isRunning() && wasEnabled(context) && HomePublisher.homeIds(context).length > 0) {
            try {
                context.startForegroundService(new Intent(context, HomeSyncService.class));
            } catch (RuntimeException error) {
                Log.i("WidgetLab", "home_resume_requires_foreground");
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
        } catch (RuntimeException error) {
            preferences.edit().putString(MODE_KEY, previous).commit();
            throw error;
        }
    }

    static void disable(Context context) {
        settings(context).edit().remove(MODE_KEY).apply();
        if (running != null) running.main.removeCallbacksAndMessages(null);
        context.stopService(new Intent(context, HomeSyncService.class));
        HomePublisher.showNotice(context, context.getString(R.string.home_sync_enable));
        new HomeFrameStore(context).share(null, Collections.emptySet());
    }

    static boolean homeLayoutChanged() {
        if (running == null) return false;
        running.layoutVersion++;
        running.redraw = true;
        running.schedule();
        return true;
    }

    static Map<Integer, Bitmap> editingFrames(float width) {
        Map<Integer, Bitmap> frames = new HashMap<>();
        if (running != null) {
            Map<Integer, HomeFrame> variant = running.frames.getOrDefault(width, Collections.emptyMap());
            for (Map.Entry<Integer, HomeFrame> entry : variant.entrySet()) {
                Bitmap bitmap = running.store.editBitmap(entry.getValue());
                if (bitmap != null) frames.put(entry.getKey(), bitmap);
            }
        }
        return frames;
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
        HomeFrame frame = service.frames.getOrDefault(width, Collections.emptyMap()).get(id);
        if (frame == null || !frame.hasAction(key)) return false;
        long now = SystemClock.elapsedRealtime();
        if (id == service.lastClickId && key.equals(service.lastClickKey) && now - service.lastClickTime < 230) {
            return true;
        }
        LiveWidgetView view = service.session.viewFor(id, service.manager.getAppWidgetInfo(id));
        if (view == null) return false;
        view = view.forHomeRendering();
        view.layoutForHome(frame.size.content);
        View target = WidgetControls.findCurrent(view, key);
        if (target == null || !target.performClick()) {
            service.markChanged(id);
            return false;
        }
        service.lastClickId = id;
        service.lastClickKey = key;
        service.lastClickTime = now;
        service.markChanged(id);
        service.requestSettledFrame(id);
        Log.i("WidgetLab", "home_control_dispatched id=" + id);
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
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(47, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(47, notification());
        }
        if (running != this) resetScroll = true;
        running = this;
        try {
            session.subscribe(providerUpdates);
        } catch (RuntimeException error) {
            Log.w("WidgetLab", "home_listener_start_failed", error);
            HomePublisher.showNotice(this, getString(R.string.widget_setup));
            stopSelf();
            return START_NOT_STICKY;
        }
        schedule();
        scheduleMinute();
        if (waiting) main.postDelayed(this::schedule, PIN_TIMEOUT_MS);
        Log.i("WidgetLab", "home_grid_sync_started");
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
        if (encoding || running != this || !wasEnabled(this)) return;
        int[] instances = HomePublisher.homeIds(this);
        if (instances.length == 0) {
            if (hadHome || SystemClock.elapsedRealtime() >= waitForPinUntil) {
                settings(this).edit().remove(MODE_KEY).apply();
                stopSelf();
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
            attemptedSizes.clear();
            redraw = true;
        }
        Set<Integer> dirty = new HashSet<>(changed);
        changed.clear();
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
        float density = getResources().getDisplayMetrics().density;
        for (WidgetLayoutState.Slot slot : layout.slots) {
            AppWidgetProviderInfo info = manager.getAppWidgetInfo(slot.id);
            labels.put(slot.id, info == null ? "연결을 확인해 주세요" : WidgetLayoutState.label(this, info));
            LiveWidgetView canonical;
            try {
                canonical = session.viewFor(slot.id, info);
            } catch (RuntimeException error) {
                Log.w("WidgetLab", "home_widget_attach_failed id=" + slot.id, error);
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
                if (canonical != null && pixels + estimate > MAX_BATCH_PIXELS) {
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
                    if (view.needsVisualPoll()) dynamicViews.add(slot.id);
                    if (preview != null) {
                        batch.add(new Capture(width, slot.id, size, preview));
                        pixels += preview.bitmap.getWidth() * preview.bitmap.getHeight();
                    }
                } catch (RuntimeException error) {
                    Log.w("WidgetLab", "home_widget_capture_failed id=" + slot.id, error);
                }
            }
        }

        if (batch.isEmpty()) {
            if (redraw) send(instances, layout, labels, hostPackage);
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
                    Log.w("WidgetLab", "home_frame_encode_failed id=" + capture.id, error);
                }
            }
            main.post(() -> {
                encoding = false;
                if (running != this || !wasEnabled(this)) return;
                for (Capture capture : batch) {
                    if (capture.stored == null) continue;
                    Map<Integer, HomeFrame> variant = frames.computeIfAbsent(capture.width, ignored -> new HashMap<>());
                    if (capture.stored.sameContent(variant.get(capture.id))) continue;
                    variant.put(capture.id, capture.stored);
                    redraw = true;
                    Log.i("WidgetLab", "home_frame_ready id=" + capture.id + " widthDp=" + capture.width
                            + " pixels=" + capture.stored.pixelsWide + "x" + capture.stored.pixelsHigh
                            + " scale=" + capture.size.scale
                            + " zoom=" + capture.size.zoom
                            + " uri=" + (capture.stored.image != null));
                }
                if (redraw && version == layoutVersion) send(instances, layout, labels, hostPackage);
                if (more || version != layoutVersion || !changed.isEmpty()) schedule();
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
        } catch (SecurityException error) {
            Log.w("WidgetLab", "home_frame_share_unavailable", error);
            inlineLauncher = hostPackage;
            frames.clear();
            attemptedSizes.clear();
            schedule();
            return;
        }
        try {
            Set<Integer> currentHomes = new HashSet<>();
            for (int id : instances) currentHomes.add(id);
            for (int id : homeTopRequests) {
                if (!currentHomes.contains(id)) continue;
                // A fresh ListView starts at the top even when the launcher uses size variants.
                if (!alternateHomeLayouts.add(id)) alternateHomeLayouts.remove(id);
                Log.i("WidgetLab", "home_scroll_reset id=" + id);
            }
            homeTopRequests.clear();
            alternateHomeLayouts.retainAll(currentHomes);
            HomePublisher.publish(this, instances, layout, frames, labels, resetScroll, alternateHomeLayouts);
            resetScroll = false;
            redraw = false;
            Set<Uri> keep = new HashSet<>(displayedImages);
            keep.addAll(images);
            displayedImages = images;
            files.execute(() -> store.prune(keep));
        } catch (RuntimeException error) {
            Log.w("WidgetLab", "home_grid_publish_failed", error);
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
        if (running == this) running = null;
        files.shutdown();
        super.onDestroy();
    }
}

