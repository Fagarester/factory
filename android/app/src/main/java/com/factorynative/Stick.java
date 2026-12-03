package com.factorynative;

import static com.factorynative.KeyStyles.*;
import com.factorynative.KeyStyles.KeyStyle;
import android.graphics.Color;
import java.io.File;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;
import org.libsdl.app.SDLActivity;

final class Stick extends View {
    private final android.graphics.Paint ring = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG),
            knob = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private float cx, cy, kx, ky;
    private int pointer = -1;
    private long downTime;
    private boolean moved;
    private final boolean[] held = new boolean[4];  // W A S D
    private final int[] keys = {KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_D};

    private final GameActivity a;

    Stick(GameActivity a) {
        super(a);
        this.a = a;
        ring.setStyle(android.graphics.Paint.Style.STROKE);
        ring.setStrokeWidth(a.dp(3));
    }

    private boolean inZone(float x, float y) {
        return x >= 0 && y >= 0 && x < getWidth() && y < getHeight();  // the view is the zone
    }

    private void set(int i, boolean on) {
        if (held[i] == on) return;
        held[i] = on;
        if (on) SDLActivity.onNativeKeyDown(keys[i]); else SDLActivity.onNativeKeyUp(keys[i]);
    }

    private void releaseAll() {
        for (int i = 0; i < 4; i++) set(i, false);
    }

    private void steer(float x, float y) {
        float dx = x - cx, dy = y - cy, r = a.dp(60), dead = a.dp(14);
        float len = (float) Math.hypot(dx, dy);
        if (len > r) {
            // on a leash: the centre follows the finger, staying one radius behind it, so turning
            // back needs only about a radius of movement, not the whole way the finger went
            cx += dx / len * (len - r);
            cy += dy / len * (len - r);
            dx = x - cx;
            dy = y - cy;
            len = r;
        }
        if (len > dead) moved = true;
        kx = cx + (len > r ? dx / len * r : dx);
        ky = cy + (len > r ? dy / len * r : dy);
        if (len < dead) { releaseAll(); return; }
        // 8 directions: a key is held when the angle is within 67.5 deg of its axis
        double ang = Math.atan2(dy, dx);
        double cos = Math.cos(ang), sin = Math.sin(ang);
        set(0, sin < -0.38);  // up = W
        set(2, sin > 0.38);   // down = S
        set(1, cos < -0.38);  // left = A
        set(3, cos > 0.38);   // right = D
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int idx = e.getActionIndex();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                if (a.rightClickArmed && pointer < 0) return false;  // RMB mode takes the next touch
                // Only one finger is the stick; any other touch goes on to the
                // views below (cursor pad, game) — also while the stick is held.
                if (pointer >= 0 || !inZone(e.getX(idx), e.getY(idx))) return false;
                pointer = e.getPointerId(idx);
                cx = kx = e.getX(idx);
                cy = ky = e.getY(idx);
                downTime = e.getEventTime();
                moved = false;
                postInvalidateDelayed(a.STICK_SHOW_MS);  // the ring shows after 100 ms: a quick tap does not flash it
                return true;
            case MotionEvent.ACTION_MOVE:
                if (pointer < 0) return false;
                int i = e.findPointerIndex(pointer);
                if (i >= 0) { steer(e.getX(i), e.getY(i)); invalidate(); }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
            case MotionEvent.ACTION_CANCEL:
                if (pointer < 0 || e.getPointerId(idx) != pointer) return false;
                releaseAll();
                pointer = -1;
                invalidate();
                if (!moved && e.getEventTime() - downTime < 300 && e.getActionMasked() != MotionEvent.ACTION_CANCEL) {
                    // tap: left click at the touch point (cursor mode: at the cursor)
                    if (a.cursorMode) {
                        a.mouseButton(MotionEvent.BUTTON_PRIMARY, true);
                        a.mouseButton(0, false);
                    } else {
                        float ox = cx + getLeft(), oy = cy + getTop();  // the stick's zone -> the screen
                        float x = a.surface() != null ? a.surface().toBufferX(ox) : ox, y = a.surface() != null ? a.surface().toBufferY(a.surfaceY(oy)) : oy;
                        SDLActivity.onNativeMouse(0, MotionEvent.ACTION_MOVE, x, y, false);
                        SDLActivity.onNativeMouse(MotionEvent.BUTTON_PRIMARY, MotionEvent.ACTION_DOWN, x, y, false);
                        SDLActivity.onNativeMouse(0, MotionEvent.ACTION_UP, x, y, false);
                    }
                }
                return true;
        }
        return pointer >= 0;
    }

    // the Alt/Space key steering (raw screen points): drawn like this stick
    private boolean ext;
    private float ecx, ecy, ekx, eky;

    void external(boolean on, float rawCx, float rawCy, float rawKx, float rawKy) {
        int[] at = new int[2];
        getLocationOnScreen(at);
        ext = on;
        ecx = rawCx - at[0];
        ecy = rawCy - at[1];
        ekx = rawKx - at[0];
        eky = rawKy - at[1];
        invalidate();
    }

    /**
     * No layer of its own when see-through (gear menu): Android's layer is cut to the zone, and the ring reaches past
     * the zone's top (it was cut square there). The alpha goes to each drawing instead.
     */
    @Override
    public boolean hasOverlappingRendering() {
        return false;
    }

    @Override
    protected void onDraw(android.graphics.Canvas c) {
        ring.setColor(a.style.ring);
        knob.setColor(a.style.knob);
        if (ext) {
            c.drawCircle(ecx, ecy, a.dp(60), ring);
            c.drawCircle(ekx, eky, a.dp(24), knob);
        }
        if (pointer < 0) return;
        if (!moved && android.os.SystemClock.uptimeMillis() - downTime < a.STICK_SHOW_MS) return;
        c.drawCircle(cx, cy, a.dp(60), ring);
        c.drawCircle(kx, ky, a.dp(24), knob);
    }
}
