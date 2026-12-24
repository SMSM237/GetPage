package dev.widgetlab.dashboard;

import android.app.Application;

/** Only one AppWidgetHost may listen for our host id. Activities and the sync service share it. */
public final class GetPageApp extends Application {
    private WidgetHostSession host;

    WidgetHostSession widgets() {
        if (host == null) host = new WidgetHostSession(this);
        return host;
    }
}
