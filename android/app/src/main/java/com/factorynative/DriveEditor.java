package com.factorynative;

import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The driving keys' editor (gear menu → the pencil by "Кнопки транспорта"), over the game, as the code editor
 * (ControlsEditor): a touch chooses a key (an orange frame) and moves it, the orange corner of the chosen key sizes
 * it (width and height apart); the tools at the top, the chosen key's size under them. "Готово" keeps it, "Отмена"
 * drops it, "Сбросить" puts the keys back where they were first.
 */
final class DriveEditor extends FrameLayout {
    private final GameActivity a;
    private final DriveKeys drive;
    private final TextView[] keys = new TextView[4];
    private final String[] names;
    private final float[][] place = new float[4][];  // {middle x, middle y (parts of the screen), width dp, height dp}
    private final View handle;  // sizes the chosen key
    private final TextView info;
    private int chosen = -1;
    private final float[] drag = new float[4];  // the finger at the touch (raw), the key's place or size then

    DriveEditor(GameActivity a, DriveKeys drive) {
        super(a);
        this.a = a;
        this.drive = drive;
        setBackgroundColor(0x99000000);  // as the code editor
        setClickable(true);  // the game gets nothing while editing
        setOnClickListener(v -> choose(-1));  // a tap beside the keys: none chosen
        String[] labels = {"▲", "▼", "◀", "▶"};
        names = new String[] {Tr.t("Вперёд"), Tr.t("Назад"), Tr.t("Влево"), Tr.t("Вправо")};
        for (int i = 0; i < 4; i++) {
            final int k = i;
            TextView t = new TextView(a);
            t.setText(labels[i]);
            t.setContentDescription(labels[i]);
            t.setGravity(Gravity.CENTER);
            t.setTextSize(22);
            a.paintKeyAs(t, a.style, false);
            t.setOnTouchListener((v, e) -> moveTouch(k, e));
            keys[i] = t;
            addView(t, new LayoutParams(1, 1));
        }
        handle = new View(a) {  // the code editor's corner: an orange triangle
            private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Path t = new android.graphics.Path();

            @Override
            protected void onDraw(android.graphics.Canvas c) {
                p.setColor(0xFFFF9F1C);
                t.reset();
                t.moveTo(getWidth(), 0);
                t.lineTo(getWidth(), getHeight());
                t.lineTo(0, getHeight());
                t.close();
                c.drawPath(t, p);
            }
        };
        handle.setVisibility(GONE);
        handle.setOnTouchListener((v, e) -> resizeTouch(e));
        addView(handle, new LayoutParams(a.dp(22), a.dp(22)));

        // the tools: one row at the top right that scrolls sideways, the chosen key's size under it
        LinearLayout top = new LinearLayout(a);
        top.setOrientation(LinearLayout.VERTICAL);
        LinearLayout bar = new LinearLayout(a);
        HorizontalScrollView barScroll = new HorizontalScrollView(a);
        barScroll.setHorizontalScrollBarEnabled(false);
        barScroll.addView(bar);
        top.addView(barScroll);
        info = new TextView(a);
        info.setTextSize(12);
        info.setTextColor(0xFFEEEEEE);
        info.setShadowLayer(a.dp(2f), 0, a.dp(1f), 0xFF000000);
        info.setPadding(a.dp(6), a.dp(2), a.dp(6), a.dp(2));
        top.addView(info);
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
        LayoutParams tl = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        tl.leftMargin = a.dp(80);  // clear of the standard column, as the code editor's
        addView(top, tl);
        addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) post(this::load);
        });
    }

    private TextView tool(String name, Runnable r) {
        TextView t = new TextView(a);
        t.setText(name);
        t.setTextSize(13);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(a.dp(36));
        t.setPadding(a.dp(10), a.dp(4), a.dp(10), a.dp(4));
        PadLook.button(a, t);
        t.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(a.dp(3), a.dp(3), a.dp(3), a.dp(3));
        t.setLayoutParams(lp);
        return t;
    }

    /** The places as they are kept (or the first ones after "Сбросить"). */
    private void load() {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        for (int i = 0; i < 4; i++) place[i] = drive.placeOf(i, w, h);
        for (int i = 0; i < 4; i++) layoutKey(i);
        choose(chosen);
    }

    private void layoutKey(int i) {
        int w = getWidth(), h = getHeight(), kw = Math.round(a.dp(place[i][2])), kh = Math.round(a.dp(place[i][3]));
        LayoutParams lp = (LayoutParams) keys[i].getLayoutParams();
        lp.width = kw;
        lp.height = kh;
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.leftMargin = Math.round(Math.max(0, Math.min(w - kw, place[i][0] * w - kw / 2f)));
        lp.topMargin = Math.round(Math.max(0, Math.min(h - kh, place[i][1] * h - kh / 2f)));
        keys[i].setLayoutParams(lp);
        if (i == chosen) placeHandle(lp);
    }

    private void placeHandle(LayoutParams k) {
        LayoutParams lp = (LayoutParams) handle.getLayoutParams();
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.leftMargin = k.leftMargin + k.width - a.dp(14);
        lp.topMargin = k.topMargin + k.height - a.dp(14);
        handle.setLayoutParams(lp);
    }

    /** Key i chosen (-1: none): its orange frame, the corner, its size in the line under the tools. */
    private void choose(int i) {
        chosen = i;
        for (int k = 0; k < 4; k++) {
            if (k == i) {
                android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
                g.setColor(0);
                g.setStroke(a.dp(2), 0xFFFF9F1C);
                g.setCornerRadius(a.dp(4f));
                keys[k].setForeground(g);
            } else keys[k].setForeground(null);
        }
        handle.setVisibility(i >= 0 ? VISIBLE : GONE);
        if (i >= 0 && place[i] != null) {
            placeHandle((LayoutParams) keys[i].getLayoutParams());
            handle.bringToFront();
            info.setText(names[i] + "  " + Math.round(place[i][2]) + "×" + Math.round(place[i][3]) + " dp");
        } else info.setText(Tr.t("Перетащи кнопку — сдвинуть, уголок — размер"));
    }

    private boolean moveTouch(int i, MotionEvent e) {
        if (place[i] == null) return true;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                choose(i);
                drag[0] = e.getRawX();
                drag[1] = e.getRawY();
                drag[2] = place[i][0];
                drag[3] = place[i][1];
                return true;
            case MotionEvent.ACTION_MOVE:
                place[i][0] = Math.max(0, Math.min(1, drag[2] + (e.getRawX() - drag[0]) / getWidth()));
                place[i][1] = Math.max(0, Math.min(1, drag[3] + (e.getRawY() - drag[1]) / getHeight()));
                layoutKey(i);
                return true;
            default:
                return true;
        }
    }

    /** The corner: width and height apart (as the code editor: 32..240 × 28..240 dp), the key's top left stays. */
    private boolean resizeTouch(MotionEvent e) {
        if (chosen < 0) return true;
        float[] p = place[chosen];
        float density = a.getResources().getDisplayMetrics().density;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                drag[0] = e.getRawX();
                drag[1] = e.getRawY();
                drag[2] = p[2];
                drag[3] = p[3];
                return true;
            case MotionEvent.ACTION_MOVE: {
                float nw = Math.round(Math.max(32, Math.min(drag[2] + (e.getRawX() - drag[0]) / density, 240)));
                float nh = Math.round(Math.max(28, Math.min(drag[3] + (e.getRawY() - drag[1]) / density, 240)));
                p[0] += (nw - p[2]) * density / 2f / getWidth();  // the middle moves half the growth: the top left stays
                p[1] += (nh - p[3]) * density / 2f / getHeight();
                p[2] = nw;
                p[3] = nh;
                layoutKey(chosen);
                choose(chosen);
                return true;
            }
            default:
                return true;
        }
    }

    void open() {
        load();
        choose(-1);
        setVisibility(VISIBLE);
        bringToFront();
    }

    private void close() {
        ((android.view.ViewGroup) getParent()).removeView(this);
    }

    /** The back key: as "Отмена". */
    void back() {
        close();
    }

    boolean shown() {
        return getParent() != null;
    }
}
