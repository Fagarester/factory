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

/** Wheel drawing for the wheel key: ridges follow the finger. */
final class Wheel extends View {
    private final android.graphics.Paint bg = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG),
            fg = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    float offset;

    private final GameActivity a;

    Wheel(GameActivity a) {
        super(a);
        this.a = a;
        fg.setTextSize(a.dp(14));
        fg.setTextAlign(android.graphics.Paint.Align.CENTER);
        fg.setStrokeWidth(a.dp(2));
    }

    @Override
    protected void onDraw(android.graphics.Canvas c) {
        bg.setColor(a.style.wheelBg);
        fg.setColor(a.style.wheelFg);
        float w = getWidth(), h = getHeight(), r = a.dp(12);
        c.drawRoundRect(0, 0, w, h, r, r, bg);
        c.drawText("▲", w / 2, a.dp(22), fg);
        c.drawText("▼", w / 2, h - a.dp(10), fg);
        float gap = a.dp(12), shift = ((offset % gap) + gap) % gap;
        for (float y = a.dp(32) + shift; y < h - a.dp(28); y += gap) c.drawLine(w * 0.3f, y, w * 0.7f, y, fg);
    }
}
