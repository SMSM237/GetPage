package dev.widgetlab.dashboard;

import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.util.Log;
import android.view.ContextThemeWrapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** One host and one view per bound ID, shared by the activity and the service on the main thread. */
final class WidgetHostSession {
    interface Listener {
        void onWidgetChanged(int id, boolean removed);
    }

    private static final int HOST_ID = 47;

    final AppWidgetHost host;
    private final Context context;
    private final Map<Integer, LiveWidgetView> views = new HashMap<>();
    private final Set<Listener> listeners = new LinkedHashSet<>();

    static WidgetHostSession get(Context context) {
        return ((GetPageApp) context.getApplicationContext()).widgets();
    }

    WidgetHostSession(GetPageApp app) {
        context = new ContextThemeWrapper(app, R.style.DashboardTheme);
        host = new AppWidgetHost(app, HOST_ID) {
            @Override
            protected AppWidgetHostView onCreateView(Context viewContext, int id, AppWidgetProviderInfo info) {
                LiveWidgetView view = new LiveWidgetView(viewContext);
                view.setOnDelivery(() -> dispatch(id, false));
                return view;
            }

            @Override
            public void onAppWidgetRemoved(int id) {
                super.onAppWidgetRemoved(id);
                views.remove(id);
                dispatch(id, true);
            }
        };
    }

    void subscribe(Listener listener) {
        if (!listeners.add(listener) || listeners.size() != 1) {
            return;
        }
        try {
            host.startListening();
        } catch (RuntimeException exception) {
            listeners.remove(listener);
            throw exception;
        }
    }

    void unsubscribe(Listener listener) {
        if (listeners.remove(listener) && listeners.isEmpty()) {
            try {
                host.stopListening();
            } catch (RuntimeException unavailable) {
                Log.w("GetPage", "widget_listener_unavailable");
            }
        }
    }

    LiveWidgetView viewFor(int id, AppWidgetProviderInfo info) {
        if (info == null) {
            return null;
        }
        LiveWidgetView view = views.get(id);
        if (view == null) {
            try {
                view = (LiveWidgetView) host.createView(context, id, info);
            } catch (RuntimeException unavailable) {
                Log.w("GetPage", "widget_view_unavailable");
                return null;
            }
            if (view != null) {
                views.put(id, view);
            }
        }
        return view;
    }

    void delete(int id) {
        views.remove(id);
        try {
            host.deleteAppWidgetId(id);
        } catch (RuntimeException error) {
            Log.w("GetPage", "widget_release_failed");
        }
    }

    private void dispatch(int id, boolean removed) {
        for (Listener listener : new ArrayList<>(listeners)) {
            listener.onWidgetChanged(id, removed);
        }
    }
}
