package com.factorynative;

import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.TextView;

/**
 * The gear menu's look for the profile editor and its windows (PadEditor, PadDialog, PadColor): with the "Factorio"
 * theme the game's sprites and fonts (FactorioSkin), else the key theme's colours (GameActivity.background, styleText).
 * Views given a look here are tagged "tab", so the theming of a whole panel (rows) leaves them be.
 */
final class PadLook {
    private PadLook() {}

    /** A button: the game's button, or a key of the theme. */
    static void button(GameActivity a, TextView t) {
        t.setTag("tab");
        fit(t);
        if (a.skinned()) {
            t.setBackground(a.skin.button());
            t.setTypeface(a.skin.semibold);
            t.setTextColor(0xFF000000);
            t.setShadowLayer(0, 0, 0, 0);
        } else {
            t.setBackground(a.background(a.style, false, false, false));
            a.styleText(t, a.style, a.style.text, true);
        }
    }

    /** One of a few choices: the game's button, the chosen one lit orange; in another theme the chosen key pressed. */
    static void choice(GameActivity a, TextView t, boolean on) {
        t.setTag("tab");
        fit(t);
        if (a.skinned()) {
            t.setBackground(a.skin.button());
            t.setSelected(on);
            t.setTypeface(a.skin.semibold);
            t.setTextColor(0xFF000000);
            t.setShadowLayer(0, 0, 0, 0);
        } else {
            t.setBackground(a.background(a.style, on, false, false));
            a.styleText(t, a.style, on ? a.style.pText : a.style.text, !on);
        }
    }

    /** A tab, chosen or not, as the gear menu's. */
    static void tab(GameActivity a, TextView t, boolean on) {
        t.setTag("tab");
        fit(t);
        a.paintTab(t, on);
    }

    /** A label on a button stays one line: it gets smaller instead of breaking in the middle of a word. */
    private static void fit(TextView t) {
        if (t.getText() instanceof android.text.Spanned) return;  // a drawn sign (the bin)
        t.setMaxLines(1);
        float sp = t.getTextSize() / t.getResources().getDisplayMetrics().scaledDensity;
        t.setAutoSizeTextTypeUniformWithConfiguration(8, Math.max(9, Math.round(sp)), 1, android.util.TypedValue.COMPLEX_UNIT_SP);
    }

    /** Texts, check boxes, sliders inside root in the gear menu's look (buttons and tabs keep theirs). */
    static void rows(GameActivity a, View root) {
        if (a.skinned()) a.skin.skin(root);
        else if (root instanceof android.view.ViewGroup) a.tintGroup((android.view.ViewGroup) root);
    }

    /** A window's frame: the game's window, or the theme's panel. */
    static Drawable frame(GameActivity a) {
        return a.skinned() ? a.skin.frame() : a.background(a.style, false, true);
    }

    /** A page in a window (under tabs, a list): the game's tabbed pane, or the theme's panel a shade darker, an edge. */
    static Drawable page(GameActivity a) {
        if (a.skinned()) return a.skin.tabbed();
        GradientDrawable g = new GradientDrawable();
        g.setColor(darker(a.style.panelBottom));
        g.setCornerRadius(a.dp(4f));
        g.setStroke(a.dp(1), a.style.stroke);
        return g;
    }

    /** A heading's look: the game's bold caption colour, or the theme's panel text. */
    static void heading(GameActivity a, TextView t) {
        if (a.skinned()) {
            t.setTypeface(a.skin.bold);
            t.setTextColor(FactorioSkin.CAPTION);
            t.setShadowLayer(0, 0, 0, 0);
        } else a.styleText(t, a.style, a.style.panelText, true);
    }

    /** A pencil drawn in ink (the editors' buttons): a slanted body, its sharpened tip, a band at the top. */
    static Drawable pencil(int ink) {
        return new Drawable() {
            private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Path path = new android.graphics.Path();

            @Override
            public void draw(android.graphics.Canvas c) {
                android.graphics.Rect b = getBounds();
                float s = Math.min(b.width(), b.height()), x = b.left + (b.width() - s) / 2f, y = b.top + (b.height() - s) / 2f;
                c.save();
                c.translate(x + s / 2, y + s / 2);
                c.rotate(45);
                float w = s * 0.2f, top = -s * 0.46f, tipStart = s * 0.22f, tip = s * 0.46f;
                p.setColor(ink);
                p.setStyle(android.graphics.Paint.Style.FILL);
                c.drawRect(-w / 2, top + s * 0.14f, w / 2, tipStart, p);           // the body
                c.drawRect(-w / 2, top, w / 2, top + s * 0.1f, p);                  // the band at the top
                path.reset();                                                       // the sharpened wood
                path.moveTo(-w / 2, tipStart + s * 0.02f);
                path.lineTo(w / 2, tipStart + s * 0.02f);
                path.lineTo(0, tip);
                path.close();
                c.drawPath(path, p);
                c.restore();
            }

            @Override public void setAlpha(int a) {}
            @Override public void setColorFilter(android.graphics.ColorFilter cf) {}
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        };
    }

    /** A framed box of one choice among a few (the gear menu's kinds of keys): all alike, the radio shows the chosen. */
    static Drawable choiceBox(GameActivity a, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(a.dp(3f));
        if (a.skinned()) {
            g.setColor(0x22000000);  // a shade darker
            g.setStroke(a.dp(1), 0xFF5A5A5A);
        } else {
            g.setColor(0x14000000);
            g.setStroke(a.dp(1), a.style.stroke);
        }
        return g;
    }

    /** A line across a framed box between two groups of it, in the frame's colour; the box's own padding (6 dp, about a millimetre)
     * keeps it off the frame at both ends. */
    static void line(GameActivity a, android.widget.LinearLayout box) {
        android.view.View v = new android.view.View(a);
        v.setBackgroundColor(a.skinned() ? 0xFF5A5A5A : a.style.stroke);
        android.widget.LinearLayout.LayoutParams l = new android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.MATCH_PARENT, a.dp(1));
        l.setMargins(0, a.dp(8), 0, a.dp(8));
        box.addView(v, l);
    }

    static int darker(int c) {
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        return (c & 0xFF000000) | ((r * 4 / 5) << 16) | ((g * 4 / 5) << 8) | (b * 4 / 5);
    }
}
