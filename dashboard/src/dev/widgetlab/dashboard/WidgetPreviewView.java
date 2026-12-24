package dev.widgetlab.dashboard;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.widget.FrameLayout;
import android.widget.ImageView;

/** Read-only presentation shared by the page, home editor and size dialog. */
final class WidgetPreviewView extends FrameLayout {
    private final ImageView image;
    private final boolean fitCenter;
    private LiveWidgetView playback;
    private WidgetMotion motion;
    private WidgetRenderSize drawnSize;

    public WidgetPreviewView(Context context) {
        this(context, false);
    }

    WidgetPreviewView(Context context, boolean fitCenter) {
        super(context);
        this.fitCenter = fitCenter;
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        image = new ImageView(context);
        image.setScaleType(fitCenter ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.FIT_XY);
        image.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(image, new LayoutParams(-1, -1));
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        // Edits, scrolling and resizing must never trigger a provider action.
        return false;
    }

    WidgetMotion motion() {
        return motion;
    }

    void show(int id, Bitmap bitmap, WidgetRenderSize size, WidgetMotion next) {
        if (next != null && next.sameSource(motion) && size.matches(drawnSize)) return;
        if (playback != null) removeView(playback);
        playback = null;
        motion = null;
        drawnSize = size;
        image.setImageBitmap(bitmap);
        image.setVisibility(VISIBLE);
        if (next == null || bitmap == null) return;
        try {
            AppWidgetProviderInfo info = AppWidgetManager.getInstance(getContext()).getAppWidgetInfo(id);
            if (info == null) return;
            LiveWidgetView content = new LiveWidgetView(getContext());
            content.setAppWidget(id, info);
            content.updateAppWidget(next.copy(size));
            if (!content.hasContent()) return;
            content.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            content.setPivotX(0);
            content.setPivotY(0);
            if (fitCenter) {
                GradientDrawable outline = new GradientDrawable();
                outline.setColor(Color.TRANSPARENT);
                outline.setCornerRadius(getResources().getDimension(R.dimen.widget_corner_radius));
                content.setBackground(outline);
                content.setClipToOutline(true);
            }
            float density = getResources().getDisplayMetrics().density;
            // Measure at the true slot size. Shrinking just the dialog must not reflow its content.
            addView(content, new LayoutParams(Math.max(1, Math.round(size.display.getWidth() * density)),
                    Math.max(1, Math.round(size.display.getHeight() * density)), Gravity.TOP | Gravity.CENTER_HORIZONTAL));
            playback = content;
            motion = next;
            image.setVisibility(GONE);
        } catch (RuntimeException unsupported) {
            Log.w("GetPage", "widget_motion_preview_unavailable");
        }
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (playback == null) return;
        if (!playback.hasContent()) {
            playback.setVisibility(GONE);
            image.setVisibility(VISIBLE);
            motion = null;
            return;
        }
        float x = getWidth() / (float) Math.max(1, playback.getWidth());
        float y = getHeight() / (float) Math.max(1, playback.getHeight());
        if (fitCenter) x = y = Math.min(x, y);
        playback.setScaleX(x);
        playback.setScaleY(y);
        playback.setTranslationX((getWidth() - x * playback.getWidth()) / 2 - playback.getLeft());
        playback.setTranslationY((getHeight() - y * playback.getHeight()) / 2 - playback.getTop());
    }
}
