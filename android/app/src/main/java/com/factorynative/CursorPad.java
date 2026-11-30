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

final class CursorPad extends View {
    private final android.graphics.Paint fill = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG),
            edge = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Path arrow = new android.graphics.Path();
    private float lastX, lastY, travel;
    private long downTime, lastTapTime;
    private boolean dragging;

    private final GameActivity a;

    CursorPad(GameActivity a) {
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

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!a.cursorMode) return false;
        if (a.curX < 0) { a.curX = getWidth() / 2f; a.curY = getHeight() / 2f; }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = e.getX();
                lastY = e.getY();
                travel = 0;
                downTime = e.getEventTime();
                dragging = downTime - lastTapTime < a.doubleTapMs;  // second touch right after a tap (gear menu setting)
                if (dragging) a.mouseButton(MotionEvent.BUTTON_PRIMARY, true);
                return true;
            case MotionEvent.ACTION_MOVE: {
                float k = 1.5f * a.mouseSens;  // the touchpad's speed, times the one sensitivity setting (also the mouse's)
                float dx = (e.getX() - lastX) * k, dy = (e.getY() - lastY) * k;
                lastX = e.getX();
                lastY = e.getY();
                travel += Math.abs(dx) + Math.abs(dy);
                a.curX = Math.max(0, Math.min(getWidth() - 1, a.curX + dx));
                a.curY = Math.max(0, Math.min(getHeight() - 1, a.curY + dy));
                a.cameraFollowCursor();
                a.sendMouse(MotionEvent.ACTION_MOVE);
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragging) {
                    a.mouseButton(0, false);
                    dragging = false;
                    lastTapTime = 0;
                } else if (travel < a.dp(8) && e.getEventTime() - downTime < 250 && e.getActionMasked() == MotionEvent.ACTION_UP) {
                    if (a.keyboardShown()) a.clickPastKeyboard();
                    else {
                        a.mouseButton(MotionEvent.BUTTON_PRIMARY, true);
                        a.mouseButton(0, false);
                    }
                    lastTapTime = e.getEventTime();
                }
                return true;
        }
        return true;
    }

    @Override
    protected void onDraw(android.graphics.Canvas c) {
        if (!a.cursorMode || a.curX < 0) return;
        if (a.mouseCursor != null && a.mouseCursor.x >= 0) return;  // a real mouse is used: only its cursor
        c.save();
        c.translate(a.curX, a.curY);
        c.scale(a.cursorScale, a.cursorScale);  // the gear menu's "Размер курсора"
        c.drawPath(arrow, fill);
        c.drawPath(arrow, edge);
        c.restore();
    }
}
