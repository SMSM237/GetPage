package dev.widgetlab.dashboard;

import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.RemoteViews;
import android.widget.ViewFlipper;

/** A still background and a noninteractive sequence of transparent, full-size images. */
final class LayeredMotion {
    final RemoteViews views;
    final int bitmapBytes;
    final int count;

    private LayeredMotion(RemoteViews views, int bitmapBytes, int count) {
        this.views = views;
        this.bitmapBytes = bitmapBytes;
        this.count = count;
    }

    static int budget(DisplayMetrics metrics) {
        // Reserve headroom for the rest of the page, independent of Binder parcel size.
        return MotionLimits.bitmapBudget(metrics.widthPixels, metrics.heightPixels);
    }

    RemoteViews copy(WidgetRenderSize size) {
        RemoteViews copy = new RemoteViews(views);
        if (size != null && size.zoom < 100) {
            // Match the preview's top-left canvas transform for both layers.
            for (int id : new int[]{R.id.motion_background, R.id.motion_frames}) {
                copy.setViewLayoutWidth(id, size.display.getWidth() * size.canvasScale(), TypedValue.COMPLEX_UNIT_DIP);
                copy.setViewLayoutHeight(id, size.display.getHeight() * size.canvasScale(), TypedValue.COMPLEX_UNIT_DIP);
            }
        }
        return copy;
    }

    static LayeredMotion read(LiveWidgetView host) {
        View root = host.getChildAt(0);
        if (!(root instanceof FrameLayout) || !plain(root) || root.getVisibility() != View.VISIBLE) return null;
        FrameLayout stack = (FrameLayout) root;
        if (stack.getChildCount() != 2 || !(stack.getChildAt(1) instanceof ViewFlipper)) return null;
        ViewFlipper flipper = (ViewFlipper) stack.getChildAt(1);
        int count = flipper.getChildCount();
        int delay = flipper.getFlipInterval();
        if (!plain(flipper) || !flipper.isAutoStart() || flipper.getVisibility() != View.VISIBLE
                || flipper.getInAnimation() != null || flipper.getOutAnimation() != null
                || !MotionLimits.accepts(count, delay)) return null;
        View base = stack.getChildAt(0);
        Bitmap background = image(base);
        if (background == null || base.getVisibility() != View.VISIBLE) return null;
        MotionLimits memory = new MotionLimits(budget(host.getResources().getDisplayMetrics()));
        if (!memory.reserve(background.getAllocationByteCount())) return null;
        Bitmap[] frames = new Bitmap[count];
        for (int i = 0; i < count; i++) {
            Bitmap frame = image(flipper.getChildAt(i));
            if (frame == null || !memory.reserve(frame.getAllocationByteCount())) return null;
            frames[i] = frame;
        }
        // Do not forward a provider parcel with opaque descriptors, URIs or intents.
        // Reuse immutable Android bitmaps. The launcher's ViewFlipper owns the clock.
        String pkg = host.getContext().getPackageName();
        RemoteViews result = new RemoteViews(pkg, R.layout.motion_layers);
        result.setImageViewBitmap(R.id.motion_background, background);
        result.setInt(R.id.motion_frames, "setFlipInterval", delay);
        result.removeAllViews(R.id.motion_frames);
        for (int i = 0; i < count; i++) {
            RemoteViews pose = new RemoteViews(pkg, R.layout.motion_frame);
            pose.setImageViewBitmap(R.id.motion_frame, frames[i]);
            result.addStableView(R.id.motion_frames, pose, i);
        }
        return new LayeredMotion(result, memory.used(), count);
    }

    private static boolean plain(View view) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params == null || params.width != ViewGroup.LayoutParams.MATCH_PARENT
                || params.height != ViewGroup.LayoutParams.MATCH_PARENT) return false;
        if (params instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams p = (ViewGroup.MarginLayoutParams) params;
            if (p.leftMargin != 0 || p.rightMargin != 0 || p.topMargin != 0 || p.bottomMargin != 0) return false;
        }
        return view.getBackground() == null && view.getForeground() == null && view.getAlpha() == 1f
                && view.getMatrix().isIdentity() && view.getPaddingLeft() == 0 && view.getPaddingTop() == 0
                && view.getPaddingRight() == 0 && view.getPaddingBottom() == 0;
    }

    private static Bitmap image(View child) {
        if (!(child instanceof ImageView) || !plain(child)) return null;
        ImageView image = (ImageView) child;
        if (image.getScaleType() != ImageView.ScaleType.FIT_CENTER || image.getImageAlpha() != 255
                || image.getColorFilter() != null || image.getImageTintList() != null
                || !(image.getDrawable() instanceof BitmapDrawable)) return null;
        Bitmap bitmap = ((BitmapDrawable) image.getDrawable()).getBitmap();
        return bitmap != null && !bitmap.isRecycled() && !bitmap.isMutable()
                && bitmap.getConfig() == Bitmap.Config.ARGB_8888 ? bitmap : null;
    }
}
