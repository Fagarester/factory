package com.factorynative;

import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.function.Consumer;

/**
 * A flat plate in the menu's look (the game's window) that slides in from the right edge of the screen above the gear: a
 * picture, a name, a line. It stays for a while and slides back; several come one after another. Touches go through it to
 * the game, unless there is something to choose.
 */
final class SteamPlate {
    private static final long STAY = 6000, STAY_TO_CHOOSE = 15000;

    private final GameActivity a;
    private final FrameLayout layer;
    private final ArrayDeque<Runnable> next = new ArrayDeque<>();
    private View on;  // the one on the screen

    SteamPlate(GameActivity a, FrameLayout layer) {
        this.a = a;
        this.layer = layer;
    }

    /** picture: puts it in (null: none); touched: what a touch does (null: nothing). */
    void show(Consumer<ImageView> picture, String name, String line, Runnable touched) {
        next.add(() -> slide(picture, name, line, touched));
        if (on == null) next.poll().run();
    }

    private void slide(Consumer<ImageView> picture, String name, String line, Runnable touched) {
        LinearLayout p = new LinearLayout(a);
        p.setGravity(Gravity.CENTER_VERTICAL);
        p.setBackground(PadLook.frame(a));
        int pad = a.skinned() ? a.skin.px(10) : a.dp(8);
        p.setPadding(pad, pad, pad + a.dp(4), pad);
        if (picture != null) {
            ImageView v = new ImageView(a);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(a.dp(48), a.dp(48));
            lp.rightMargin = a.dp(10);
            p.addView(v, lp);
            picture.accept(v);
        }
        LinearLayout t = new LinearLayout(a);
        t.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(name, 15, 1);
        t.addView(title);
        t.addView(text(line, 12, 2));
        PadLook.rows(a, t);
        PadLook.heading(a, title);
        p.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        lp.bottomMargin = a.dp(4 + 48 + 8);  // the gear stays free
        p.setVisibility(View.INVISIBLE);
        layer.addView(p, lp);
        on = p;
        Runnable back = () -> away(p);
        if (touched != null) p.setOnClickListener(v -> {
            v.setOnClickListener(null);
            v.removeCallbacks(back);
            away(v);
            touched.run();
        });
        p.post(() -> {  // its width is known now
            p.setTranslationX(p.getWidth());
            p.setVisibility(View.VISIBLE);
            p.animate().translationX(0).setDuration(450).setInterpolator(new DecelerateInterpolator(1.8f)).start();
            p.postDelayed(back, touched != null ? STAY_TO_CHOOSE : STAY);
        });
    }

    private void away(View p) {
        p.animate().translationX(p.getWidth()).setDuration(350).setInterpolator(new AccelerateInterpolator(1.5f)).withEndAction(() -> {
            layer.removeView(p);
            on = null;
            if (!next.isEmpty()) next.poll().run();
        }).start();
    }

    private TextView text(String s, int size, int lines) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(size);
        t.setMaxLines(lines);
        t.setMaxWidth(a.dp(260));
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }
}
