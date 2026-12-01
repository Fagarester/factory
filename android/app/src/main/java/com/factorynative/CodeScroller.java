package com.factorynative;

import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.OverScroller;

/**
 * The code of the controls editor: one EditText at its full size, scrolled in both directions at once by a finger
 * (with a fling), zoomed by two fingers (the text size, 7..28 sp, remembered). A tap and a long press stay the
 * text field's (the cursor, selecting); the field scrolls to the cursor while typing.
 */
final class CodeScroller extends FrameLayout {
    final EditText text;
    private final OverScroller scroller;
    private final ScaleGestureDetector zoom;
    private final int slop, minFling, maxFling;
    private VelocityTracker velocity;
    private float downX, downY, lastX, lastY;
    private long downAt;
    private boolean dragging, zooming;
    private float size;
    private final java.util.function.Consumer<Float> onSize;  // the new size (sp), to remember

    CodeScroller(android.content.Context c, EditText text, float sizeSp, java.util.function.Consumer<Float> onSize) {
        super(c);
        this.text = text;
        this.onSize = onSize;
        size = sizeSp;
        text.setTextSize(size);
        text.setHorizontallyScrolling(false);  // no scrolling of its own: it is as large as its text
        addView(text, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        scroller = new OverScroller(c);
        ViewConfiguration vc = ViewConfiguration.get(c);
        slop = vc.getScaledTouchSlop();
        minFling = vc.getScaledMinimumFlingVelocity();
        maxFling = vc.getScaledMaximumFlingVelocity();
        zoom = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                setSize(size * d.getScaleFactor());
                return true;
            }
        });
        setClipChildren(true);
    }

    float size() {
        return size;
    }

    private void setSize(float sp) {
        float s = Math.max(7f, Math.min(sp, 28f));
        if (Math.abs(s - size) < 0.05f) return;
        // keep the point under the fingers' middle: scroll scaled with the text
        float k = s / size;
        size = s;
        text.setTextSize(size);
        scrollTo((int) (getScrollX() * k), (int) (getScrollY() * k));
        if (onSize != null) onSize.accept(size);
    }

    @Override
    protected void onMeasure(int w, int h) {
        super.onMeasure(w, h);
        // the text field at least as large as this view (a tap anywhere below the last line still reaches it)
        int cw = Math.max(getMeasuredWidth(), text.getMeasuredWidth()), ch = Math.max(getMeasuredHeight(), text.getMeasuredHeight());
        if (cw != text.getMeasuredWidth() || ch != text.getMeasuredHeight())
            text.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY));
    }

    @Override
    protected void measureChild(View child, int parentW, int parentH) {
        child.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
    }

    @Override
    protected void measureChildWithMargins(View child, int parentW, int usedW, int parentH, int usedH) {
        measureChild(child, parentW, parentH);
    }

    private int maxX() {
        return Math.max(0, text.getWidth() - getWidth());
    }

    private int maxY() {
        return Math.max(0, text.getHeight() - getHeight());
    }

    @Override
    public void scrollTo(int x, int y) {
        super.scrollTo(Math.max(0, Math.min(x, maxX())), Math.max(0, Math.min(y, maxY())));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        scrollTo(getScrollX(), getScrollY());  // the text got smaller: back inside
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.getCurrX(), scroller.getCurrY());
            postInvalidateOnAnimation();
        }
    }

    /** Typing: the cursor stays on screen. */
    @Override
    public boolean requestChildRectangleOnScreen(View child, android.graphics.Rect r, boolean immediate) {
        int x = getScrollX(), y = getScrollY(), m = (int) (getResources().getDisplayMetrics().density * 16);
        if (r.left < x + m) x = r.left - m;
        else if (r.right > x + getWidth() - m) x = r.right - getWidth() + m;
        if (r.top < y) y = r.top - m;
        else if (r.bottom > y + getHeight()) y = r.bottom - getHeight() + m;
        if (x == getScrollX() && y == getScrollY()) return false;
        scrollTo(x, y);
        return true;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        zoom.onTouchEvent(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                scroller.forceFinished(true);
                downX = lastX = e.getX();
                downY = lastY = e.getY();
                downAt = e.getEventTime();
                dragging = zooming = false;
                track(e, true);
                return false;
            case MotionEvent.ACTION_POINTER_DOWN:
                zooming = true;  // two fingers: zoom, the text field gets nothing more
                return true;
            case MotionEvent.ACTION_MOVE:
                track(e, false);
                // a drag soon after the touch scrolls; after a long press the text field selects
                if (e.getEventTime() - downAt < ViewConfiguration.getLongPressTimeout()
                        && Math.hypot(e.getX() - downX, e.getY() - downY) > slop) {
                    dragging = true;
                    lastX = e.getX();
                    lastY = e.getY();
                    return true;
                }
                return false;
            default:
                return false;
        }
    }

    private void track(MotionEvent e, boolean reset) {
        if (velocity == null || reset) {
            if (velocity != null) velocity.recycle();
            velocity = VelocityTracker.obtain();
        }
        velocity.addMovement(e);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        zoom.onTouchEvent(e);
        track(e, false);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_POINTER_DOWN:
                zooming = true;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (zooming || e.getPointerCount() > 1) return true;
                scrollBy((int) (lastX - e.getX()), (int) (lastY - e.getY()));
                lastX = e.getX();
                lastY = e.getY();
                return true;
            case MotionEvent.ACTION_UP:
                if (dragging && !zooming) {
                    velocity.computeCurrentVelocity(1000, maxFling);
                    int vx = (int) -velocity.getXVelocity(), vy = (int) -velocity.getYVelocity();
                    if (Math.abs(vx) > minFling || Math.abs(vy) > minFling) {
                        scroller.fling(getScrollX(), getScrollY(), vx, vy, 0, maxX(), 0, maxY());
                        postInvalidateOnAnimation();
                    }
                }
                dragging = zooming = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                dragging = zooming = false;
                return true;
            default:
                return true;
        }
    }
}
