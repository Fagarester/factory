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

/** Round key: the largest circle in the bounds, gradient fill, edge, light arc on top. */
final class CircleBg extends android.graphics.drawable.Drawable {
    private final KeyStyle s;
    private final boolean pressed;
    private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

    private final GameActivity a;

    CircleBg(GameActivity a, KeyStyle s, boolean pressed) {
        this.a = a;
        this.s = s;
        this.pressed = pressed;
    }

    @Override
    public void draw(android.graphics.Canvas c) {
        android.graphics.Rect b = getBounds();
        float cx = b.exactCenterX(), cy = b.exactCenterY(), sw = a.dp((float) s.strokeDp);
        float r = Math.min(b.width(), b.height()) / 2f - sw / 2 - a.dp(0.5f);
        p.setStyle(android.graphics.Paint.Style.FILL);
        p.setColor(0x60000000);  // drop shadow
        c.drawCircle(cx, cy + a.dp(1.5f), r, p);
        p.setShader(new android.graphics.LinearGradient(0, cy - r, 0, cy + r,
                pressed ? s.pTop : s.top, pressed ? s.pBottom : s.bottom, android.graphics.Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, p);
        p.setShader(null);
        p.setStyle(android.graphics.Paint.Style.STROKE);
        if (!pressed && s.highlight != 0) {
            p.setColor(s.highlight);
            p.setStrokeWidth(a.dp(1.2f));
            float k = r - sw - a.dp(1.5f);
            c.drawArc(cx - k, cy - k, cx + k, cy + k, 200, 140, false, p);
        }
        if (sw > 0) {
            p.setColor(pressed ? s.pStroke : s.stroke);
            p.setStrokeWidth(sw);
            c.drawCircle(cx, cy, r, p);
        }
    }

    @Override public void setAlpha(int a) {}
    @Override public void setColorFilter(android.graphics.ColorFilter f) {}
    @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
}
