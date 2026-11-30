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

/**
 * The RMB ring: 8 round buttons around a centre (raw screen points in, overlay points drawn). The finger's
 * direction picks one (none in the middle); beyond the ring the centre follows the finger on a leash.
 */
final class RadialMenu extends View {
    private final android.graphics.Paint fill = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG),
            edge = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private float cx, cy;  // raw
    private int sel = -1;
    private float shown;  // 0..1, opening animation
    private android.animation.ValueAnimator anim;

    private final GameActivity a;

    RadialMenu(GameActivity a) {
        super(a);
        this.a = a;
        edge.setStyle(android.graphics.Paint.Style.STROKE);
        setVisibility(GONE);
    }

    float ring() { return a.dp(78f); }

    void open(float rawX, float rawY) {
        cx = rawX;
        cy = rawY;
        sel = -1;
        setVisibility(VISIBLE);
        animateTo(1f, null);
    }

    void close() {
        animateTo(0f, () -> setVisibility(GONE));
    }

    private void animateTo(float to, Runnable end) {
        if (anim != null) anim.cancel();
        anim = android.animation.ValueAnimator.ofFloat(shown, to);
        anim.setDuration(to > shown ? 180 : 140);
        anim.setInterpolator(to > shown ? new android.view.animation.OvershootInterpolator(1.3f)
                : new android.view.animation.AccelerateInterpolator());
        anim.addUpdateListener(a -> {
            shown = (float) a.getAnimatedValue();
            invalidate();
        });
        if (end != null) anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) {
                if (shown == 0f) end.run();
            }
        });
        anim.start();
    }

    void move(float rawX, float rawY) {
        float dx = rawX - cx, dy = rawY - cy, len = (float) Math.hypot(dx, dy), leash = ring() + a.dp(30f);
        if (len > leash) {  // pulled along, as the stick
            cx += dx / len * (len - leash);
            cy += dy / len * (len - leash);
            dx = rawX - cx;
            dy = rawY - cy;
            len = leash;
        }
        int s = -1;
        if (len > a.dp(30f)) {
            double deg = Math.toDegrees(Math.atan2(dx, -dy));  // 0 = up, clockwise
            s = (int) Math.round(((deg + 360) % 360) / 45.0) % 8;
        }
        sel = s;
        invalidate();  // every move: the centre may have been pulled along
    }

    int selected() { return sel; }
    float centreRawX() { return cx; }
    float centreRawY() { return cy; }

    @Override
    protected void onDraw(android.graphics.Canvas c) {
        if (shown <= 0f) return;
        int[] at = new int[2];
        getLocationOnScreen(at);
        float ox = cx - at[0], oy = cy - at[1], r = ring() * shown, br = a.dp(24f) * Math.min(1f, shown);
        int alpha = (int) (255 * Math.min(1f, shown));
        // a faint disc behind the buttons
        fill.setColor(0x40000000);
        fill.setAlpha((int) (0x40 * Math.min(1f, shown)));
        c.drawCircle(ox, oy, r + br + a.dp(6f), fill);
        for (int i = 0; i < 8; i++) {
            double ang = Math.toRadians(i * 45 - 90);
            float bx = ox + r * (float) Math.cos(ang), by = oy + r * (float) Math.sin(ang);
            boolean on = i == sel;
            fill.setColor(on ? a.style.pTop : a.style.top);
            fill.setAlpha(alpha * ((on ? a.style.pTop : a.style.top) >>> 24) / 255);
            c.drawCircle(bx, by, on ? br * 1.15f : br, fill);
            edge.setColor(on ? a.style.pStroke : a.style.stroke);
            edge.setAlpha(alpha);
            edge.setStrokeWidth(a.dp(on ? 2.5f : 1.5f));
            c.drawCircle(bx, by, on ? br * 1.15f : br, edge);
        }
    }
}
