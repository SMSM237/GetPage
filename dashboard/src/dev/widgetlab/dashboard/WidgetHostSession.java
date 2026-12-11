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
    private static WidgetHostSession instance;

    final AppWidgetHost host;
    private final Context context;
    private final Map<Integer, LiveWidgetView> views = new HashMap<>();
    private final Set<Listener> listeners = new LinkedHashSet<>();

    static WidgetHostSession get(Context context) {
        if (instance == null) {
            instance = new WidgetHostSession(context.getApplicationContext());
        }
        return instance;
    }

    private WidgetHostSession(Context app) {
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
            host.stopListening();
        }
    }

    LiveWidgetView viewFor(int id, AppWidgetProviderInfo info) {
        if (info == null) {
            return null;
        }
        LiveWidgetView view = views.get(id);
        if (view == null) {
            view = (LiveWidgetView) host.createView(context, id, info);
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
            Log.w("WidgetLab", "widget_release_failed id=" + id, error);
        }
    }

    private void dispatch(int id, boolean removed) {
        for (Listener listener : new ArrayList<>(listeners)) {
            listener.onWidgetChanged(id, removed);
        }
    }
}
