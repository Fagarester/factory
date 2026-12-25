package com.factorynative;

import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The gear menu's "Steam" page: signed in or not, the saves' sync, when it was last. */
final class SteamSection {
    private final GameActivity a;
    private LinearLayout box;

    SteamSection(GameActivity a) {
        this.a = a;
    }

    View view() {
        box = a.kindBox();
        fill();
        // back from the sign-in (another screen), after a sync: as it is now
        box.getViewTreeObserver().addOnWindowFocusChangeListener(f -> {
            if (f) fill();
        });
        return box;
    }

    private String shown;

    private void fill() {
        boolean in = SteamAccount.signedIn(a);
        long last = SteamAccount.prefs(a).getLong("lastSync", 0);
        String error = SteamAccount.prefs(a).getString("lastError", null);
        boolean game = FactorioLogin.signedIn(a, a.gameDir());
        String version = SteamAccount.prefs(a).getString("newVersion", null), gameError = SteamAccount.prefs(a).getString("gameError", null);
        String now = game + "|" + version + "|" + gameError + "|" + in + "|" + last + "|" + error + "|" + SteamAccount.name(a);
        if (now.equals(shown)) return;
        shown = now;
        box.removeAllViews();
        TextView note = new TextView(a);
        note.setTextSize(12);
        note.setText(!in ? Tr.t("Одни и те же сохранения на телефоне и на ПК, обновления игры, вход в Factorio для модов и игры по сети. Игра должна быть куплена в Steam.")
                : Tr.t("Аккаунт: ") + SteamAccount.name(a) + "\n" + (error != null ? Tr.t("Не получилось: ") + error + ". " + Tr.t("Повторю, когда будет сеть.")
                : last == 0 ? Tr.t("Синхронизации ещё не было.") : Tr.t("Последняя синхронизация: ")
                + new java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.getDefault()).format(new java.util.Date(last)))
                + "\n" + (game ? Tr.t("Вход в Factorio: есть (обновления, моды, игра по сети).")
                : SteamAccount.game(a) != null ? Tr.t("Вход в Factorio: подействует после перезапуска игры.")
                : FactorioLogin.NO_NAME.equals(gameError) ? Tr.t("Вход в Factorio: у этого аккаунта Steam ещё нет имени в Factorio. Оно нужно для модов и игры по сети.")
                : gameError != null ? Tr.t("Вход в Factorio не получился: ") + gameError : Tr.t("Вход в Factorio: ещё не проверен."))
                + "\n" + (SteamUpdate.fromSteam(a.gameDir()) ? Tr.t("Игра из Steam: обновляется здесь.") : Tr.t("Игра с factorio.com: обновляется сама, в своём меню.")));
        box.addView(note);
        if (!in) {
            TextView b = SteamWindow.blueButton(a, Tr.t("Войти в Steam"), () -> SteamWindow.signIn(a, () -> {
                fill();
                a.steam.signedIn();
            }));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, a.dp(42));
            lp.topMargin = a.dp(6);
            box.addView(b, lp);
        } else {
            if (FactorioLogin.NO_NAME.equals(gameError))
                button(Tr.t("Выбрать имя в Factorio"), v -> PadDialog.ask(a, Tr.t("Имя в Factorio (его видят другие игроки)"), "", name -> {
                    if (name.trim().isEmpty()) return;
                    SteamAccount.prefs(a).edit().putString("gameWantName", name.trim()).commit();
                    SteamService.sync(a, "name");
                }));
            if (version != null && SteamUpdate.fromSteam(a.gameDir())) {
                box.addView(SteamWindow.blueButton(a, Tr.t("Обновить Factorio до ") + version, () -> SteamSign.update(a, version, false)),
                        new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, a.dp(42)));
            }
            if (SteamUpdate.fromSteam(a.gameDir()))
                button(Tr.t("Версия игры: ") + SteamUpdate.installed(a.gameDir()) + (SteamUpdate.spaceAge(a.gameDir()) ? " + Space Age" : ""), v -> a.steam.versions());
            else button(Tr.t("Перейти на версию из Steam"), v -> a.steam.versions());
            check(Tr.t("Синхронизировать сохранения"), SteamAccount.prefs(a).getBoolean("sync", true), on -> {
                SteamAccount.prefs(a).edit().putBoolean("sync", on).commit();
                if (on) a.steam.start();
            });
            check(Tr.t("Автосохранения и по мобильной сети (большие)"), SteamAccount.autosavesAnywhere(a), on ->
                    SteamAccount.prefs(a).edit().putBoolean("autosavesMobile", on).commit());
            button(Tr.t("Синхронизировать сейчас"), v -> SteamService.sync(a, "button"));
            button(Tr.t("Выйти из Steam"), v -> PadDialog.confirm(a, Tr.t("Выйти из Steam на этом телефоне? Сохранения останутся и здесь, и в облаке."),
                    Tr.t("Выйти"), () -> {
                        SteamAccount.forget(a);
                        fill();
                        a.awards.start();
                        a.awards.show(null);
                        PadLook.rows(a, box);
                    }));
        }
        PadLook.rows(a, box);
    }

    private void button(String text, View.OnClickListener l) {
        Button b = a.menuButton(text);
        b.setOnClickListener(l);
        box.addView(b, GameActivity.fullWidth(a.dp(4)));
    }

    private void check(String text, boolean on, java.util.function.Consumer<Boolean> l) {
        CheckBox c = new CheckBox(a);
        c.setText(text);
        c.setTextSize(13);
        c.setChecked(on);
        c.setOnCheckedChangeListener((v, now) -> l.accept(now));
        box.addView(c);
    }
}
