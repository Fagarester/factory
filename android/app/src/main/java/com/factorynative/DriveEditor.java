package com.factorynative;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The driving keys' editor (gear menu → the pencil by "Кнопки транспорта"), over the game, as the code editor: drag a
 * key to move it, its corner to size it (square). "Готово" keeps it, "Отмена" drops it, "Сбросить" puts the keys back
 * where they were first.
 */
final class DriveEditor extends FrameLayout {
    private final GameActivity a;
    private final DriveKeys drive;
    private final TextView[] keys = new TextView[4];
    private final float[][] place = new float[4][];  // {middle x, middle y (parts of the screen), size dp}
    private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int dragged = -1;
    private boolean sizing;
    private float downX, downY, startX, startY, startS;

    DriveEditor(GameActivity a, DriveKeys drive) {
        super(a);
        this.a = a;
        this.drive = drive;
        setWillNotDraw(false);
        setClickable(true);  // the game gets nothing while editing
        setBackgroundColor(0x66000000);
        String[] labels = {"▲", "▼", "◀", "▶"};
        for (int i = 0; i < 4; i++) {
            TextView t = new TextView(a);
            t.setText(labels[i]);
            t.setContentDescription(labels[i]);
            t.setGravity(Gravity.CENTER);
            t.setTextSize(22);
            a.paintKeyAs(t, a.style, false);
            keys[i] = t;
            addView(t, new LayoutParams(1, 1));
        }
        // the tools at the top, in the gear menu's look
        LinearLayout bar = new LinearLayout(a);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView hint = new TextView(a);
        hint.setText(Tr.t("Тяни кнопку — сдвинуть, уголок — размер"));
        hint.setTextColor(0xFFFFFFFF);
        hint.setShadowLayer(a.dp(2f), 0, a.dp(1f), 0xFF000000);
        hint.setPadding(a.dp(8), 0, a.dp(8), 0);
        bar.addView(hint);
        bar.addView(tool(Tr.t("Сбросить"), () -> {
            DriveKeys.reset(a);
            load();
        }));
        bar.addView(tool(Tr.t("Отмена"), this::close));
        bar.addView(tool(Tr.t("Готово"), () -> {
            for (int i = 0; i < 4; i++) drive.save(i, place[i]);
            drive.place();
            close();
        }));
        addView(bar, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END));
        mark.setColor(0xFFFFB55A);
        mark.setStrokeWidth(a.dp(3f));
        addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) post(this::load);
        });
    }

    private TextView tool(String name, Runnable r) {
        TextView t = new TextView(a);
        t.setText(name);
        t.setTextSize(14);
        t.setGravity(Gravity.CENTER);
        t.setPadding(a.dp(12), 0, a.dp(12), 0);
        PadLook.button(a, t);
        t.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, a.dp(40));
        lp.setMargins(a.dp(3), a.dp(6), a.dp(3), a.dp(3));
        t.setLayoutParams(lp);
        return t;
    }

    /** The places as they are kept (or the first ones after "Сбросить"). */
    private void load() {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        for (int i = 0; i < 4; i++) place[i] = drive.placeOf(i, w, h);
        layoutKeys();
    }

    private void layoutKeys() {
        int w = getWidth(), h = getHeight();
        for (int i = 0; i < 4; i++) {
            int s = Math.round(a.dp(place[i][2]));
            LayoutParams lp = (LayoutParams) keys[i].getLayoutParams();
            lp.width = lp.height = s;
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.leftMargin = Math.round(Math.max(0, Math.min(w - s, place[i][0] * w - s / 2f)));
            lp.topMargin = Math.round(Math.max(0, Math.min(h - s, place[i][1] * h - s / 2f)));
            keys[i].setLayoutParams(lp);
        }
        invalidate();
    }

    void open() {
        load();
        setVisibility(VISIBLE);
        bringToFront();
    }

    private void close() {
        dragged = -1;
        ((android.view.ViewGroup) getParent()).removeView(this);
    }

    /** The back key: as "Отмена". */
    void back() {
        close();
    }

    boolean shown() {
        return getParent() != null;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragged = -1;
                for (int i = 3; i >= 0; i--) {
                    View k = keys[i];
                    float corner = a.dp(28);
                    if (x >= k.getLeft() && x <= k.getRight() + corner / 2 && y >= k.getTop() && y <= k.getBottom() + corner / 2) {
                        dragged = i;
                        sizing = x >= k.getRight() - corner && y >= k.getBottom() - corner;
                        break;
                    }
                }
                downX = x;
                downY = y;
                if (dragged >= 0) {
                    startX = place[dragged][0];
                    startY = place[dragged][1];
                    startS = place[dragged][2];
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dragged < 0) return true;
                if (sizing) {  // the corner: a square, from its top left
                    float grow = Math.max(x - downX, y - downY) / a.getResources().getDisplayMetrics().density;
                    float s = Math.max(40, Math.min(160, startS + grow));
                    float d = (s - startS) * a.getResources().getDisplayMetrics().density / 2f;  // the middle moves half
                    place[dragged][2] = s;
                    place[dragged][0] = startX + d / getWidth();
                    place[dragged][1] = startY + d / getHeight();
                } else {
                    place[dragged][0] = Math.max(0, Math.min(1, startX + (x - downX) / getWidth()));
                    place[dragged][1] = Math.max(0, Math.min(1, startY + (y - downY) / getHeight()));
                }
                layoutKeys();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragged = -1;
                return true;
        }
        return true;
    }

    /** Each key's corner to size it by: an orange mark. */
    @Override
    protected void dispatchDraw(Canvas c) {
        super.dispatchDraw(c);
        float m = a.dp(14);
        for (TextView k : keys) {
            float r = k.getRight(), b = k.getBottom();
            c.drawLine(r - m, b, r, b - m, mark);
            c.drawLine(r - m / 2, b, r, b - m / 2, mark);
        }
    }
}
