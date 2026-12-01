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

    static int darker(int c) {
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        return (c & 0xFF000000) | ((r * 4 / 5) << 16) | ((g * 4 / 5) << 8) | (b * 4 / 5);
    }
}
