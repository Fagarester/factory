package com.factorynative;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * The colour picker of the profile editor: a ring of hues (a finger on it picks the hue), saturation (grey … vivid),
 * lightness (dark … light) and, where the colour has one, transparency; the code #RRGGBB by hand. The choice is
 * applied while it changes (the element shows it at once); "Отмена" brings back the colour it had.
 */
final class PadColor {
    interface Got {
        void got(int argb);
    }

    private PadColor() {}

    /** A swatch of a colour (a checker under it shows its transparency). */
    static final class Swatch extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final GameActivity a;
        int argb;

        Swatch(GameActivity a, int argb) {
            super(a);
            this.a = a;
            this.argb = argb;
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), s = a.dp(6f), r = a.dp(5f);
            c.save();
            android.graphics.Path clip = new android.graphics.Path();
            clip.addRoundRect(0, 0, w, h, r, r, android.graphics.Path.Direction.CW);
            c.clipPath(clip);
            for (int y = 0; y * s < h; y++)
                for (int x = 0; x * s < w; x++) {
                    p.setColor((x + y) % 2 == 0 ? 0xFFBDBDBD : 0xFF757575);
                    c.drawRect(x * s, y * s, x * s + s, y * s + s, p);
                }
            p.setColor(argb);
            c.drawRect(0, 0, w, h, p);
            c.restore();
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(a.dp(1.5f));
            p.setColor(0xFFE0E0E0);
            c.drawRoundRect(1, 1, w - 1, h - 1, r, r, p);
            p.setStyle(Paint.Style.FILL);
        }
    }

    /** Opens the picker for argb; alpha: whether its transparency is chosen too (else it stays opaque). */
    static void show(GameActivity a, String title, int argb, boolean alpha, Got got) {
        float[] hsl = new float[3];
        rgbToHsl(argb, hsl);
        final float[] st = {hsl[0], hsl[1], hsl[2], alpha ? Color.alpha(argb) / 255f : 1f};
        final int start = argb;
        final Runnable[] arrange = new Runnable[1];
        // the name above all; the ring and the bars below it (portrait) or side by side (landscape, all seen without
        // scrolling); a turn of the screen while open lays them out again (arrange)
        LinearLayout root = new LinearLayout(a) {
            @Override
            protected void onConfigurationChanged(android.content.res.Configuration c) {
                super.onConfigurationChanged(c);
                post(() -> arrange[0].run());
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(a.dp(4), 0, a.dp(4), 0);
        TextView name = new TextView(a);
        name.setText(title);
        name.setTextSize(17);
        PadLook.heading(a, name);
        root.addView(name);
        LinearLayout outer = new LinearLayout(a);
        outer.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(outer);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        final int[] now = {argb};
        Runnable[] refresh = new Runnable[1];
        Ring ring = new Ring(a, st, start, () -> refresh[0].run());
        outer.addView(ring);
        outer.addView(box);
        SeekBar sat = bar(a, box, Tr.t("Насыщенность"));
        SeekBar lig = bar(a, box, Tr.t("Яркость: тёмный … светлый"));
        SeekBar alp = alpha ? bar(a, box, Tr.t("Прозрачность … видимость")) : null;
        EditText hex = new EditText(a);
        hex.setSingleLine(true);
        hex.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        hex.setHint("#RRGGBB");
        // the code and, right of it, "Копировать" (to the clipboard, only on a tap)
        LinearLayout hexRow = new LinearLayout(a);
        hexRow.setGravity(Gravity.CENTER_VERTICAL);
        hexRow.addView(hex, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView copy = new TextView(a);  // a small button beside the code
        copy.setText(Tr.t("Копировать"));
        copy.setTextSize(12);
        copy.setGravity(android.view.Gravity.CENTER);
        copy.setPadding(a.dp(8), 0, a.dp(8), 0);
        PadLook.button(a, copy);
        copy.setOnClickListener(v -> {
            String code = String.format("#%06X", now[0] & 0xFFFFFF);
            android.content.ClipboardManager cm = (android.content.ClipboardManager) a.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText(Tr.t("Цвет"), code));
            android.widget.Toast.makeText(a, Tr.t("Скопировано: ") + code, android.widget.Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, a.dp(30));
        cp.leftMargin = a.dp(6);
        hexRow.addView(copy, cp);
        box.addView(hexRow);
        boolean[] typing = {false};
        refresh[0] = () -> {
            int rgb = hslToRgb(st[0], st[1], st[2]);
            now[0] = (Math.round(st[3] * 255) << 24) | rgb;
            sat.setProgress(Math.round(st[1] * 100));
            lig.setProgress(Math.round(st[2] * 100));
            if (alp != null) alp.setProgress(Math.round(st[3] * 100));
            // the bars show their range: grey … this hue, black … this hue … white, clear … this colour
            sat.setProgressDrawable(range(a, hslToRgb(st[0], 0, st[2]) | 0xFF000000, hslToRgb(st[0], 1, st[2]) | 0xFF000000));
            lig.setProgressDrawable(range(a, 0xFF000000, hslToRgb(st[0], st[1], 0.5f) | 0xFF000000, 0xFFFFFFFF));
            if (alp != null) alp.setProgressDrawable(range(a, rgb & 0x00FFFFFF, rgb | 0xFF000000));
            if (!typing[0]) hex.setText(String.format("#%06X", rgb));
            ring.now = now[0];
            ring.invalidate();
            got.got(now[0]);
        };
        SeekBar.OnSeekBarChangeListener l = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean user) {
                if (!user) return;
                if (s == sat) st[1] = v / 100f;
                else if (s == lig) st[2] = v / 100f;
                else st[3] = v / 100f;
                refresh[0].run();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        };
        sat.setOnSeekBarChangeListener(l);
        lig.setOnSeekBarChangeListener(l);
        if (alp != null) alp.setOnSeekBarChangeListener(l);
        hex.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int b, int c, int d) {}
            @Override public void onTextChanged(CharSequence s, int b, int c, int d) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                String t = s.toString().replace("#", "").trim();
                if (t.length() != 6 || !hex.hasFocus()) return;
                try {
                    int rgb = Integer.parseInt(t, 16);
                    float[] h = new float[3];
                    rgbToHsl(rgb, h);
                    st[0] = h[0];
                    st[1] = h[1];
                    st[2] = h[2];
                    typing[0] = true;
                    refresh[0].run();
                    typing[0] = false;
                } catch (NumberFormatException ignored) {
                    // not a code yet: wait for more
                }
            }
        });
        refresh[0].run();
        // the window in the gear menu's look (its own scroll: a very small screen still reaches all)
        PadDialog w = new PadDialog(a, null).content(root).button(Tr.t("Отмена"), () -> got.got(start)).button("OK", null)
                .onCancel(() -> got.got(start));
        android.app.Dialog dlg = w.d;
        arrange[0] = () -> {
            android.util.DisplayMetrics dm = a.getResources().getDisplayMetrics();
            boolean wide = dm.widthPixels > dm.heightPixels || dm.heightPixels / dm.density < 520;
            outer.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            if (wide) {
                int side = Math.min(a.dp(180), Math.round(dm.heightPixels * 0.55f));
                ring.setLayoutParams(new LinearLayout.LayoutParams(side, side));
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                bp.leftMargin = a.dp(16);
                box.setLayoutParams(bp);
            } else {
                ring.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, a.dp(200)));
                box.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            if (dlg.getWindow() != null)  // side by side needs width: most of the screen, at most 600 dp
                dlg.getWindow().setLayout(wide ? Math.min(Math.round(dm.widthPixels * 0.9f), a.dp(600))
                        : Math.min(Math.round(dm.widthPixels * 0.92f), a.dp(420)), android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            root.requestLayout();
        };
        arrange[0].run();
        // also when the game's screen changes its width (a turn), should the dialog not hear of the new configuration
        View decor = a.getWindow().getDecorView();
        View.OnLayoutChangeListener turned = (v, x0, y0, x1, y1, ox0, oy0, ox1, oy1) -> {
            if (x1 - x0 != ox1 - ox0) v.post(arrange[0]);
        };
        decor.addOnLayoutChangeListener(turned);
        dlg.setOnDismissListener(d -> decor.removeOnLayoutChangeListener(turned));
        w.show();
        arrange[0].run();  // the window's size is set once it is shown
    }

    private static SeekBar bar(GameActivity a, LinearLayout box, String name) {
        TextView t = new TextView(a);
        t.setText(name);
        t.setTextSize(12);
        t.setPadding(0, a.dp(4), 0, 0);
        box.addView(t);
        SeekBar s = new SeekBar(a);
        s.setTag("noskin");  // its track shows the colours of its range, not the game's bar
        s.setMax(100);
        s.setMinimumHeight(a.dp(28));
        if (a.skinned()) {  // the game's knob on it, as the gear menu's sliders
            s.setThumb(a.skin.knob());
            s.setThumbTintList(null);
            s.setSplitTrack(false);
        }
        box.addView(s);
        return s;
    }

    /** A bar's track painted with its range of colours. */
    private static android.graphics.drawable.Drawable range(GameActivity a, int... colors) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT, colors);
        if (a.skinned()) {  // square, framed dark: as the game's bars
            g.setCornerRadius(0);
            g.setStroke(a.dp(1), 0xFF1E1E1E);
            g.setSize(1, a.dp(12));
        } else {
            g.setCornerRadius(a.dp(4f));
            g.setSize(1, a.dp(10));
        }
        return g;
    }

    /** The ring of hues; the middle shows the old colour (left) and the new one (right). */
    private static final class Ring extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float[] st;
        private final int old;
        private final Runnable changed;
        int now;

        Ring(GameActivity a, float[] st, int old, Runnable changed) {
            super(a);
            this.st = st;
            this.old = old;
            this.changed = changed;
        }

        private float cx() { return getWidth() / 2f; }
        private float cy() { return getHeight() / 2f; }
        private float outer() { return Math.min(getWidth(), getHeight()) / 2f - 4; }
        private float thick() { return outer() * 0.28f; }

        @Override
        protected void onDraw(Canvas c) {
            float r = outer() - thick() / 2;
            int[] hues = new int[13];
            for (int i = 0; i < 13; i++) hues[i] = hslToRgb((i * 30) % 360, 1, 0.5f) | 0xFF000000;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(thick());
            p.setColor(0xFFFFFFFF);  // opaque: the paint's alpha (the last colour drawn) would fade the ring away
            android.graphics.SweepGradient sg = new android.graphics.SweepGradient(cx(), cy(), hues, null);
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.setRotate(-90, cx(), cy());  // red at the top
            sg.setLocalMatrix(m);
            p.setShader(sg);
            c.drawCircle(cx(), cy(), r, p);
            p.setShader(null);
            // the mark on the ring
            double ang = Math.toRadians(st[0] - 90);
            float mx = cx() + (float) Math.cos(ang) * r, my = cy() + (float) Math.sin(ang) * r;
            p.setStrokeWidth(4);
            p.setColor(0xFFFFFFFF);
            c.drawCircle(mx, my, thick() / 2, p);
            p.setColor(0xFF000000);
            c.drawCircle(mx, my, thick() / 2 + 3, p);
            // the old and the new colour in the middle (a checker shows transparency)
            float in = outer() - thick() - 8;
            p.setStyle(Paint.Style.FILL);
            for (int half = 0; half < 2; half++) {
                c.save();
                c.clipRect(half == 0 ? cx() - in : cx(), cy() - in, half == 0 ? cx() : cx() + in, cy() + in);
                p.setColor(0xFFBDBDBD);
                c.drawCircle(cx(), cy(), in, p);
                p.setColor(0xFF757575);
                float s = in / 3;
                for (int y = -3; y < 3; y++)
                    for (int x = -3; x < 3; x++)
                        if ((x + y) % 2 == 0) {
                            c.save();
                            android.graphics.Path cl = new android.graphics.Path();
                            cl.addCircle(cx(), cy(), in, android.graphics.Path.Direction.CW);
                            c.clipPath(cl);
                            c.drawRect(cx() + x * s, cy() + y * s, cx() + x * s + s, cy() + y * s + s, p);
                            c.restore();
                        }
                p.setColor(half == 0 ? old : now);
                c.drawCircle(cx(), cy(), in, p);
                c.restore();
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float dx = e.getX() - cx(), dy = e.getY() - cy(), d = (float) Math.hypot(dx, dy);
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN && d < outer() - thick() * 1.6f) return false;  // the middle: not the ring
            getParent().requestDisallowInterceptTouchEvent(true);
            st[0] = (float) ((Math.toDegrees(Math.atan2(dy, dx)) + 90 + 360) % 360);
            if (st[1] < 0.05f) st[1] = 1f;  // a grey picked a hue: give it colour
            if (st[2] < 0.05f || st[2] > 0.95f) st[2] = 0.5f;
            changed.run();
            return true;
        }
    }

    // ---- HSL (h 0..360, s and l 0..1) <-> 0xRRGGBB

    static int hslToRgb(float h, float s, float l) {
        float c = (1 - Math.abs(2 * l - 1)) * s, x = c * (1 - Math.abs((h / 60f) % 2 - 1)), m = l - c / 2;
        float r, g, b;
        if (h < 60) { r = c; g = x; b = 0; }
        else if (h < 120) { r = x; g = c; b = 0; }
        else if (h < 180) { r = 0; g = c; b = x; }
        else if (h < 240) { r = 0; g = x; b = c; }
        else if (h < 300) { r = x; g = 0; b = c; }
        else { r = c; g = 0; b = x; }
        int R = Math.round((r + m) * 255), G = Math.round((g + m) * 255), B = Math.round((b + m) * 255);
        return (clamp(R) << 16) | (clamp(G) << 8) | clamp(B);
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }

    static void rgbToHsl(int rgb, float[] out) {
        float r = ((rgb >> 16) & 0xFF) / 255f, g = ((rgb >> 8) & 0xFF) / 255f, b = (rgb & 0xFF) / 255f;
        float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b)), d = max - min;
        float l = (max + min) / 2, h, s;
        if (d == 0) h = s = 0;
        else {
            s = d / (1 - Math.abs(2 * l - 1));
            if (max == r) h = 60 * (((g - b) / d) % 6);
            else if (max == g) h = 60 * ((b - r) / d + 2);
            else h = 60 * ((r - g) / d + 4);
            if (h < 0) h += 360;
        }
        out[0] = h;
        out[1] = Math.min(1, s);
        out[2] = l;
    }
}
