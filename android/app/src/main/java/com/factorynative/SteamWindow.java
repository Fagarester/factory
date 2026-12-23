package com.factorynative;

import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Steam's windows over the game, which goes on under them: signing in, a new version of the game. The window is the gear
 * menu's, what is Steam's own in it (the fields, the main button) looks as Steam's.
 */
final class SteamWindow implements SteamSignIn.View {
    private static final int BLUE = 0xFF1999FF, FIELD = 0xFF32353C, GREY = 0xFFAFAFAF;

    private final GameActivity a;
    private final Runnable done;
    private final PadDialog w;
    private final SteamSignIn in;
    private LinearLayout box;
    private boolean over;

    private SteamWindow(GameActivity a, Runnable done) {
        this.a = a;
        this.done = done;
        w = new PadDialog(a, Tr.t("Вход в Steam"));
        in = new SteamSignIn(a, this);
        w.onCancel(this::close);
    }

    /** The sign-in; done: signed in. */
    static void signIn(GameActivity a, Runnable done) {
        SteamWindow s = new SteamWindow(a, done);
        s.form(null);
        s.w.closeMark().show();
        s.w.d.setCanceledOnTouchOutside(false);  // a tap beside does not lose what was typed
        s.w.width(440);
        s.paint();
    }

    private void close() {
        over = true;
        in.cancel();
    }

    // ---- the steps

    @Override
    public void form(String wrong) {
        step();
        if (wrong != null) line(wrong, 13, 0xFFFF7060);
        EditText name = field(Tr.t("Логин"), BLUE, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        name.setText(SteamAccount.name(a));
        EditText pass = field(Tr.t("Пароль"), GREY, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        Runnable go = () -> {
            String n = name.getText().toString().trim(), p = pass.getText().toString();
            if (n.isEmpty() || p.isEmpty()) return;
            pass.setText("");
            hideKeyboard(name);
            in.password(n, p);
        };
        pass.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        pass.setOnEditorActionListener((v, id, e) -> {
            go.run();
            return true;
        });
        blue(Tr.t("Войти в Steam"), go);
        w.button(Tr.t("По QR-коду"), () -> in.byQr(a.dp(190)), false);
        paint();
    }

    @Override
    public void waiting(String what) {
        step();
        android.widget.ProgressBar p = new android.widget.ProgressBar(a);
        p.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(BLUE));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(a.dp(40), a.dp(40));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.setMargins(0, a.dp(14), 0, a.dp(6));
        box.addView(p, lp);
        line(what, 14, 0xFFFFFFFF).setGravity(Gravity.CENTER);
        paint();
    }

    @Override
    public void code(String email, boolean wrong) {
        step();
        note(email == null ? Tr.t("Введи код из приложения Steam.") : Tr.t("Steam прислал код на почту ") + email);
        if (wrong) line(Tr.t("Код не подошёл, попробуй ещё раз."), 13, 0xFFFF7060);
        EditText c = field(Tr.t("Код Steam Guard"), BLUE, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        c.setTextSize(20);
        c.setLetterSpacing(0.3f);
        c.setGravity(Gravity.CENTER);
        blue(Tr.t("Подтвердить"), () -> {
            String s = c.getText().toString().trim();
            if (s.isEmpty()) return;
            hideKeyboard(c);
            waiting(Tr.t("Проверяю код…"));
            in.code(s);
        });
        paint();
        c.requestFocus();
    }

    @Override
    public void confirm() {
        waiting(Tr.t("Открой приложение Steam и разреши вход для «FNative»."));
    }

    private ImageView qr;

    @Override
    public void qr(Bitmap b) {
        if (qr == null) {
            step();
            note(Tr.t("Открой приложение Steam на другом телефоне: Steam Guard → «Сканировать QR-код»."));
            qr = new ImageView(a);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(a.dp(190), a.dp(190));
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            box.addView(qr, lp);
            w.button(Tr.t("Логин и пароль"), () -> {
                in.cancel();
                form(null);
            }, false);
            paint();
        }
        qr.setImageBitmap(b);
    }

    @Override
    public void done() {
        if (over) return;
        w.dismiss();
        done.run();
    }

    // ---- the look

    private void step() {
        qr = null;
        box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(a.dp(6), a.dp(2), a.dp(6), a.dp(2));
        w.content(box);
        w.buttons.removeAllViews();
        w.buttons.setVisibility(android.view.View.VISIBLE);
    }

    private void paint() {
        PadLook.rows(a, w.root);
        if (w.buttons.getChildCount() == 0) w.buttons.setVisibility(android.view.View.GONE);
    }

    private TextView line(String s, int sp, int color) {
        TextView t = PadDialog.text(a, s);
        t.setTag("tab");  // keeps its look in the menu's
        t.setTextColor(color);
        t.setTextSize(sp);
        if (a.skinned()) t.setTypeface(a.skin.regular);
        box.addView(t);
        return t;
    }

    private void note(String s) {
        line(s, 12, 0xFFC8C2BA);
    }

    private EditText field(String name, int color, int type) {
        TextView l = line(name.toUpperCase(java.util.Locale.getDefault()), 11, color);
        l.setPadding(a.dp(2), a.dp(6), 0, a.dp(2));
        EditText e = new EditText(a);
        e.setSingleLine();
        e.setInputType(type);
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        e.setTag("tab");
        GradientDrawable g = new GradientDrawable();
        g.setColor(FIELD);
        g.setCornerRadius(a.dp(2));
        e.setBackground(g);
        e.setTextColor(0xFFFFFFFF);
        e.setTextSize(16);
        e.setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8));
        box.addView(e, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return e;
    }

    private void blue(String name, Runnable r) {
        TextView b = blueButton(a, name, r);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(44));
        lp.setMargins(0, a.dp(14), 0, a.dp(2));
        box.addView(b, lp);
    }

    /** Steam's main button: blue, white letters. */
    static TextView blueButton(GameActivity a, String name, Runnable r) {
        TextView b = new TextView(a);
        b.setText(name);
        b.setGravity(Gravity.CENTER);
        b.setPadding(a.dp(18), 0, a.dp(18), 0);
        b.setTag("tab");
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[] {0xFF06BFFF, 0xFF2D73FF});
        g.setCornerRadius(a.dp(2));
        b.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x50FFFFFF), g, null));
        b.setTextColor(0xFFFFFFFF);
        b.setTextSize(16);
        if (a.skinned()) b.setTypeface(a.skin.semibold);
        b.setClickable(true);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private void hideKeyboard(android.view.View v) {
        android.view.inputmethod.InputMethodManager m = a.getSystemService(android.view.inputmethod.InputMethodManager.class);
        if (m != null) m.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }
}
