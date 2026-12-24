package dev.widgetlab.dashboard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.widget.SeekBar;

/** Keep the 75–150 scale fixed while the native control exposes only the usable range. */
@android.annotation.SuppressLint("ViewConstructor")
final class WidgetScaleSlider extends SeekBar {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int start;
    private final int end;
    private final float density;
    private int fullMaximum;
    private int tail;

    WidgetScaleSlider(Context context) {
        super(context);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        start = getPaddingLeft();
        end = getPaddingRight();
        density = getResources().getDisplayMetrics().density;
        paint.setColor(context.getColor(R.color.disabled_ink));
    }

    void range(int minimum, int maximum, int fullMaximum) {
        this.fullMaximum = fullMaximum;
        setMin(minimum);
        setMax(maximum);
        setKeyProgressIncrement(1);
        if (getWidth() > 0 && resizeTrack(getWidth())) {
            // AbsSeekBar derives both drawable bounds from the padded width on size changes.
            super.onSizeChanged(getWidth(), getHeight(), getWidth(), getHeight());
            invalidate();
        }
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        resizeTrack(width);
        super.onSizeChanged(width, height, oldWidth, oldHeight);
    }

    private boolean resizeTrack(int width) {
        int extent = Math.max(0, width - start - end);
        int next = fullMaximum <= getMax() ? 0 : Math.round(extent *
                ((fullMaximum - getMax()) / (float) (fullMaximum - getMin())));
        if (tail == next) return false;
        tail = next;
        // Touching the inactive tail maps to the real maximum, including during a drag.
        setPadding(start, getPaddingTop(), end + tail, getPaddingBottom());
        return true;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (tail > 0) {
            float stop = getWidth() - end - tail;
            float y = (getHeight() + getPaddingTop() - getPaddingBottom()) / 2f;
            paint.setAlpha(112);
            for (float x = stop + 6 * density; x <= getWidth() - end; x += 5 * density) {
                canvas.drawCircle(x, y, density, paint);
            }
            paint.setAlpha(255);
            canvas.drawRoundRect(stop - density, y - 5 * density, stop + density, y + 5 * density,
                    density, density, paint);
        }
        super.onDraw(canvas);
    }
}
