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

/** The mouse's cursor, over everything, where the mouse is; shown once the mouse moves, hidden after a touch. */
final class MouseCursor extends View {
    private final android.graphics.Paint fill = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG),
            edge = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Path arrow = new android.graphics.Path();
    float x = -1, y = -1;

    private final GameActivity a;

    MouseCursor(GameActivity a) {
        super(a);
        this.a = a;
        fill.setColor(0xFFFFFFFF);
        edge.setColor(0xFF000000);
        edge.setStyle(android.graphics.Paint.Style.STROKE);
        edge.setStrokeWidth(a.dp(1.5f));
        float u = a.dp(1);
        arrow.moveTo(0, 0);
        arrow.lineTo(0, 18 * u);
        arrow.lineTo(5 * u, 13.5f * u);
        arrow.lineTo(8.5f * u, 21 * u);
        arrow.lineTo(11.5f * u, 19.5f * u);
        arrow.lineTo(8 * u, 12.5f * u);
        arrow.lineTo(14 * u, 12.5f * u);
        arrow.close();
    }

    void at(float nx, float ny) {
        boolean was = x >= 0;
        x = nx;
        y = ny;
        invalidate();
        if (nx >= 0) {  // the touchpad cursor goes where the mouse is (and is not drawn meanwhile)
            a.curX = nx;
            a.curY = ny;
        }
        if (was != (nx >= 0) && a.cursorPad != null) a.cursorPad.invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) { return false; }  // only drawn

    @Override
    protected void onDraw(android.graphics.Canvas c) {
        if (x < 0) return;
        c.save();
        c.translate(x, y);
        c.scale(a.cursorScale, a.cursorScale);
        c.drawPath(arrow, fill);
        c.drawPath(arrow, edge);
        c.restore();
    }
}
