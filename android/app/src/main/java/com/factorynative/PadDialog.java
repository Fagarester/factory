package com.factorynative;

import android.app.Dialog;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * A window of the profile editor in the gear menu's look (PadLook): its frame, a heading, the content (scrolled,
 * the window at most about 92 % of the screen high) and buttons at the bottom right. Lists, a text to type, a question, any view.
 */
final class PadDialog {
    interface Pick {
        void got(int i);
    }

    final GameActivity a;
    final Dialog d;
    final LinearLayout root, buttons;
    private final ScrollView scroll;
    private final android.widget.FrameLayout body;
    private Runnable onCancel;

    PadDialog(GameActivity a, String title) {
        this.a = a;
        d = new Dialog(a);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(PadLook.frame(a));
        int pad = a.skinned() ? a.skin.px(14) : a.dp(12);
        root.setPadding(pad, pad, pad, pad);
        if (title != null) {
            TextView t = new TextView(a);
            t.setText(title);
            t.setTextSize(17);
            t.setPadding(a.dp(4), 0, a.dp(4), a.dp(8));
            PadLook.heading(a, t);
            titleRow = new LinearLayout(a);
            titleRow.setGravity(Gravity.TOP);
            titleRow.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            root.addView(titleRow);
        }
        body = new android.widget.FrameLayout(a);
        scroll = new ScrollView(a) {
            @Override
            protected void onMeasure(int w, int h) {  // at most most of the screen: the buttons stay seen
                int max = Math.round(a.getResources().getDisplayMetrics().heightPixels * 0.92f) - a.dp(90);
                super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(Math.max(a.dp(80), max), View.MeasureSpec.AT_MOST));
            }
        };
        scroll.addView(body);
        root.addView(scroll);
        buttons = new LinearLayout(a);
        buttons.setGravity(Gravity.END);
        buttons.setPadding(0, a.dp(8), 0, 0);
        root.addView(buttons);
        d.setContentView(root);
        d.setOnCancelListener(x -> {
            if (onCancel != null) onCancel.run();
        });
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
    }

    private LinearLayout titleRow;

    /** A close mark at the title's right, as the editors' panels have (the game's, or ✕). */
    PadDialog closeMark() {
        if (titleRow == null) return this;
        TextView x = new TextView(a);
        x.setText("✕");
        x.setTextSize(18);
        x.setTextColor(0xFFFFFFFF);
        x.setGravity(Gravity.CENTER);
        x.setTag("tab");
        x.setOnClickListener(v -> d.cancel());
        if (a.skinned()) {  // the game's close mark, as the gear menu's
            x.setText("");
            x.setBackground(a.skin.frameButton());
            android.graphics.drawable.Drawable ci = a.skin.closeIcon();
            if (ci != null) {
                ci.setBounds(0, 0, a.dp(18), a.dp(18));
                x.setCompoundDrawables(ci, null, null, null);
                x.setPadding(a.dp(8), 0, 0, 0);
            } else x.setText("✕");
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(a.dp(34), a.dp(34));
        lp.setMargins(a.dp(4), 0, 0, a.dp(4));
        titleRow.addView(x, lp);
        return this;
    }

    /** The content: rows themed as the gear menu's. */
    PadDialog content(View v) {
        body.removeAllViews();
        body.addView(v);
        return this;
    }

    /** A button at the bottom right; it closes the window after its action (null: only closes). */
    PadDialog button(String name, Runnable r) {
        return button(name, r, true);
    }

    /** A button at the bottom right; close: whether it closes the window after its action. */
    PadDialog button(String name, Runnable r, boolean close) {
        TextView t = new TextView(a);
        t.setText(name);
        t.setTextSize(14);
        t.setGravity(Gravity.CENTER);
        t.setMinWidth(a.dp(88));
        t.setPadding(a.dp(14), a.dp(6), a.dp(14), a.dp(6));
        PadLook.button(a, t);
        t.setOnClickListener(v -> {
            if (close) d.dismiss();
            if (r != null) r.run();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, a.dp(40));
        lp.setMargins(a.dp(6), 0, 0, 0);
        buttons.addView(t, lp);
        return this;
    }

    /** The content without the window's scroll (it scrolls itself; two scrolls in one another fight over the finger). */
    PadDialog noScroll() {
        scroll.removeView(body);
        int at = root.indexOfChild(scroll);
        root.removeView(scroll);
        root.addView(body, at);
        return this;
    }

    /** The height the content may have in a window without the scroll: the screen less the title and the buttons. */
    int contentRoom() {
        return Math.round(a.getResources().getDisplayMetrics().heightPixels * 0.92f) - a.dp(130);
    }

    /** What a cancel (the back key, a tap beside the window) does besides closing. */
    PadDialog onCancel(Runnable r) {
        onCancel = r;
        return this;
    }

    PadDialog show() {
        if (buttons.getChildCount() == 0) buttons.setVisibility(View.GONE);
        PadLook.rows(a, root);
        d.show();
        width(420);
        return this;
    }

    /** The window's width: most of the screen, at most maxDp. */
    void width(int maxDp) {
        if (d.getWindow() == null) return;
        android.util.DisplayMetrics dm = a.getResources().getDisplayMetrics();
        d.getWindow().setLayout(Math.min(Math.round(dm.widthPixels * 0.92f), a.dp(maxDp)), ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    void dismiss() {
        d.dismiss();
    }

    // ---- ready-made windows

    /** A list to pick one of (the current one lit, -1: none); a pick closes the window. */
    static void list(GameActivity a, String title, String[] names, int current, Pick got) {
        PadDialog w = new PadDialog(a, title);
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(PadLook.page(a));
        l.setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4));
        for (int i = 0; i < names.length; i++) {
            final int k = i;
            TextView t = new TextView(a);
            t.setText(names[i]);
            t.setTextSize(14);
            t.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            t.setPadding(a.dp(12), a.dp(6), a.dp(12), a.dp(6));
            PadLook.choice(a, t, i == current);
            t.setOnClickListener(v -> {
                w.dismiss();
                got.got(k);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(40));
            lp.setMargins(0, a.dp(2), 0, a.dp(2));
            l.addView(t, lp);
        }
        w.content(l).button(Tr.t("Отмена"), null).show();
    }

    interface Text {
        void got(String s);
    }

    /** A line of text to type (OK takes it). */
    static void ask(GameActivity a, String title, String value, Text got) {
        PadDialog w = new PadDialog(a, title);
        EditText e = new EditText(a);
        e.setText(value);
        e.setSingleLine(true);
        e.setSelectAllOnFocus(true);
        w.content(e).button(Tr.t("Отмена"), null).button("OK", () -> got.got(e.getText().toString())).show();
        e.requestFocus();
    }

    /** A question: yes runs on the yes button. */
    static void confirm(GameActivity a, String question, String yesName, Runnable yes) {
        new PadDialog(a, null).content(text(a, question)).button(Tr.t("Нет"), null).button(yesName, yes).show();
    }

    /** A text as the content (a question, a warning). */
    PadDialog message(String s) {
        return content(text(a, s));
    }

    /** Whether the back key and a tap beside the window close it (a question that must be answered: false). */
    PadDialog cancelable(boolean on) {
        d.setCancelable(on);
        return this;
    }

    /** A field to type in under an optional note; ok runs on the okName button. */
    static PadDialog field(GameActivity a, String title, String note, EditText e, String okName, Runnable ok) {
        PadDialog w = new PadDialog(a, title);
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        if (note != null) l.addView(text(a, note));
        e.setSingleLine(true);
        l.addView(e);
        w.content(l).button(Tr.t("Отмена"), null).button(okName, ok).show();
        e.requestFocus();
        return w;
    }

    /** A line of text for a window's content (a question, a note). */
    static TextView text(GameActivity a, String s) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(15);
        t.setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(8));
        return t;
    }
}
