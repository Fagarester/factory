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
 * A key with small hints in the label colour: a word in the top-right corner (what holding gives) and marks on
 * the right side: arrows up / down (where the key can be dragged), a cross (the key steers like the stick).
 */
final class MarkedKey extends TextView {
    private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Path path = new android.graphics.Path();
    String corner;
    int marks;
    boolean broken;  // an own key whose code failed: a red frame

    private final GameActivity a;

    MarkedKey(GameActivity a) {
        super(a);
        this.a = a;
    }

    private void triangle(android.graphics.Canvas c, float x, float y, float s, int dir) {  // dir 0 up 1 down 2 left 3 right
        path.reset();
        switch (dir) {
            case 0: path.moveTo(x, y - s); path.lineTo(x + s, y + s * 0.6f); path.lineTo(x - s, y + s * 0.6f); break;
            case 1: path.moveTo(x, y + s); path.lineTo(x + s, y - s * 0.6f); path.lineTo(x - s, y - s * 0.6f); break;
            case 2: path.moveTo(x - s, y); path.lineTo(x + s * 0.6f, y - s); path.lineTo(x + s * 0.6f, y + s); break;
            default: path.moveTo(x + s, y); path.lineTo(x - s * 0.6f, y - s); path.lineTo(x - s * 0.6f, y + s); break;
        }
        path.close();
        c.drawPath(path, p);
    }

    @Override
    protected void onDraw(android.graphics.Canvas c) {
        super.onDraw(c);
        p.setColor(getCurrentTextColor());
        if (corner != null) {
            p.setTextSize(a.dp(9f));
            p.setTextAlign(android.graphics.Paint.Align.RIGHT);
            c.drawText(Tr.t(corner), getWidth() - a.dp(4f), a.dp(11f), p);
        }
        float x = getWidth() - a.dp(8f), mid = getHeight() / 2f, s = a.dp(3f);
        p.setAlpha(210);
        if ((marks & a.MARK_UP) != 0 && (marks & a.MARK_DOWN) != 0 && (marks & a.MARK_RIGHT) != 0) {
            triangle(c, x, mid - a.dp(9f), s, 0);  // three: up, right, down in a column
            triangle(c, x, mid, s, 3);
            triangle(c, x, mid + a.dp(9f), s, 1);
        } else if ((marks & a.MARK_UP) != 0 && (marks & a.MARK_DOWN) != 0) {
            float lift = (marks & a.MARK_DRUM) != 0 ? a.dp(5f) : 0;  // clear of the drum in the corner
            triangle(c, x, mid - a.dp(6f) - lift, s, 0);
            triangle(c, x, mid + a.dp(6f) - lift, s, 1);
        } else if ((marks & a.MARK_UP) != 0) {
            triangle(c, x, mid - a.dp(7f), s, 0);  // a little high: clear of the label
        } else if ((marks & a.MARK_DOWN) != 0) {
            triangle(c, x, mid, s, 1);
        }
        if ((marks & a.MARK_RIGHT) != 0 && ((marks & a.MARK_UP) == 0 || (marks & a.MARK_DOWN) == 0))
            triangle(c, x, mid + a.dp(4f), s, 3);  // swipe right = the held action
        if ((marks & a.MARK_DRUM) != 0) {  // a revolver drum: a swipe right opens the ring of buttons
            // in the bottom-right corner, clear of the label
            float dx = getWidth() - a.dp(8.5f), dy = getHeight() - a.dp(8.5f), r = a.dp(5.5f);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeWidth(a.dp(1.2f));
            c.drawCircle(dx, dy, r, p);
            p.setStyle(android.graphics.Paint.Style.FILL);
            for (int i = 0; i < 6; i++) {
                double ang = Math.toRadians(i * 60 - 90);
                c.drawCircle(dx + r * 0.58f * (float) Math.cos(ang), dy + r * 0.58f * (float) Math.sin(ang), a.dp(1.1f), p);
            }
            c.drawCircle(dx, dy, a.dp(0.8f), p);
        }
        if ((marks & a.MARK_PLUSMINUS) != 0) {  // the wheel: "+" above, "−" below on the right side (as the R key)
            p.setAlpha(255);
            p.setTextSize(a.dp(13f));
            p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            p.setTextAlign(android.graphics.Paint.Align.CENTER);
            c.drawText("+", getWidth() - a.dp(9f), a.dp(14f), p);
            c.drawText("\u2212", getWidth() - a.dp(9f), getHeight() - a.dp(5f), p);
            p.setTypeface(android.graphics.Typeface.DEFAULT);
        }
        if ((marks & a.MARK_CROSS) != 0) {  // a small d-pad, low on the right (the corner word is above)
            float cy = getHeight() - a.dp(11f), d = a.dp(4.5f), t = a.dp(2.2f);
            triangle(c, x, cy - d, t, 0);
            triangle(c, x, cy + d, t, 1);
            triangle(c, x - d, cy, t, 2);
            triangle(c, x + d, cy, t, 3);
        }
        p.setAlpha(255);
        if (broken) {
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeWidth(a.dp(2f));
            p.setColor(0xFFFF4040);
            c.drawRect(a.dp(1f), a.dp(1f), getWidth() - a.dp(1f), getHeight() - a.dp(1f), p);
            p.setStyle(android.graphics.Paint.Style.FILL);
        }
    }
}
