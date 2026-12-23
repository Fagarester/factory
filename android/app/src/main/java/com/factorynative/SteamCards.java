package com.factorynative;

import android.animation.TimeInterpolator;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;

/**
 * Which game to load: Factorio on the left, with Space Age on the right, as two cards lying one over the other's edge. The
 * chosen one comes out over the other. The pictures are factorio.com's own from its download page, kept once loaded;
 * without them the cards have their names only.
 */
final class SteamCards extends FrameLayout {
    private static final String[] PICTURES = {"https://cdn.factorio.com/assets/img/web/factorio-cover-gds-2019-rgb.jpg",
            "https://www.factorio.com/static/img/space-age-capsule.png"};
    private static final float[] LOGO = {0.52f, 0.47f};  // where the logo is in the picture's height
    private static final int WIDE = 236, HIGH = 128, OVER = 44, ROUND = 14;  // dp

    private final float dp;
    private final FrameLayout[] cards = new FrameLayout[2];
    private final View[] shades = new View[2];
    private final GradientDrawable[] rims = new GradientDrawable[2];
    private final Runnable changed;
    private int chosen;

    /** owned: Space Age is on the account; else its card only says so. */
    SteamCards(android.content.Context c, boolean owned, Runnable changed) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        this.changed = changed;
        chosen = owned ? 1 : 0;
        setClipChildren(false);
        setClipToPadding(false);
        setPadding(px(14), px(12), px(14), px(14));  // room for the chosen one's size and shadow
        for (int i = 0; i < 2; i++) {
            LayoutParams lp = new LayoutParams(px(WIDE), px(HIGH));
            lp.leftMargin = i * px(WIDE - OVER);
            addView(cards[i] = card(i, i == 0 ? "Factorio" : owned ? "Factorio + Space Age" : "Space Age " + Tr.t("(не куплено)")), lp);
            int k = i;
            cards[i].setOnClickListener(v -> {
                if (k == 1 && !owned) nudge(v);
                else choose(k);
            });
        }
        place(false);
    }

    boolean spaceAge() {
        return chosen == 1;
    }

    private int px(float v) {
        return Math.round(v * dp);
    }

    private FrameLayout card(int i, String name) {
        FrameLayout f = new FrameLayout(getContext());
        GradientDrawable back = new GradientDrawable(GradientDrawable.Orientation.TL_BR, i == 0 ? new int[] {0xFF5A3A14, 0xFF2A1C0E} : new int[] {0xFF2C3650, 0xFF10131E});
        f.setBackground(back);
        f.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), px(ROUND));
            }
        });
        f.setClipToOutline(true);
        f.setFocusable(true);
        f.setContentDescription(name);
        ImageView p = new ImageView(getContext());
        p.setScaleType(ImageView.ScaleType.CENTER_CROP);
        f.addView(p, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        TextView t = new TextView(getContext());
        t.setText(name);
        t.setTextSize(14);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setTextColor(Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(8), px(10), px(8), px(6));
        t.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[] {0xE0000000, 0x00000000}));
        f.addView(t, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        shades[i] = new View(getContext());
        shades[i].setBackgroundColor(0xFF000000);
        f.addView(shades[i], new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        rims[i] = new GradientDrawable();
        rims[i].setCornerRadius(px(ROUND));
        View rim = new View(getContext());
        rim.setBackground(rims[i]);
        f.addView(rim, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        new Thread(() -> {
            Bitmap b = picture(i);
            if (b != null) post(() -> {
                p.setAlpha(0f);
                p.setImageBitmap(b);
                p.animate().alpha(1f).setDuration(350).start();
            });
        }, "fnative-picture-" + i).start();
        return f;
    }

    private void choose(int i) {
        if (i == chosen) return;
        chosen = i;
        place(true);
        changed.run();
    }

    /** The chosen card in front: bigger, drawn towards the middle; the other behind, smaller and darker. */
    private void place(boolean move) {
        TimeInterpolator spring = new OvershootInterpolator(1.6f);
        for (int i = 0; i < 2; i++) {
            boolean on = i == chosen;
            float in = (i == 0 ? 1 : -1) * px(on ? 12 : 4), size = on ? 1.05f : 0.88f, shade = on ? 0f : 0.55f;
            cards[i].setTranslationZ(px(on ? 12 : 2));
            rims[i].setStroke(px(on ? 3 : 1), on ? 0xFFF29A1F : 0x60FFFFFF);
            cards[i].setSelected(on);
            if (!move) {
                cards[i].setTranslationX(in);
                cards[i].setScaleX(size);
                cards[i].setScaleY(size);
                shades[i].setAlpha(shade);
                continue;
            }
            cards[i].animate().translationX(in).scaleX(size).scaleY(size).setDuration(380).setInterpolator(spring).start();
            shades[i].animate().alpha(shade).setDuration(250).start();
        }
    }

    private void nudge(View v) {
        android.animation.ObjectAnimator.ofFloat(v, "rotation", 0f, -3f, 3f, -2f, 0f).setDuration(300).start();
    }

    /** The part around the logo in the card's shape: the kept copy, else from factorio.com; null without internet. */
    private Bitmap picture(int i) {
        File kept = new File(getContext().getCacheDir(), "steam-card-" + i + ".jpg");
        try {
            if (kept.isFile()) {
                Bitmap b = BitmapFactory.decodeFile(kept.getPath());
                if (b != null) return b;
            }
            byte[] d = QuickHttps.get(PICTURES[i], 5000, 15000, 8 << 20);
            Bitmap all = BitmapFactory.decodeByteArray(d, 0, d.length);
            if (all == null) return null;
            int h = Math.min(all.getHeight(), all.getWidth() * HIGH / WIDE);
            int top = Math.max(0, Math.min(all.getHeight() - h, Math.round(all.getHeight() * LOGO[i]) - h / 2));
            Bitmap b = Bitmap.createBitmap(all, 0, top, all.getWidth(), h);
            File part = new File(kept.getPath() + ".part");
            try (FileOutputStream o = new FileOutputStream(part)) {
                b.compress(Bitmap.CompressFormat.JPEG, 90, o);
            }
            part.renameTo(kept);
            return b;
        } catch (Throwable e) {
            return null;
        }
    }
}
