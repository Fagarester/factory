package com.factorynative;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.FileObserver;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;

/**
 * Steam Cloud over the game: a small cloud beside the gear while saves move (an arrow up or down), struck through for a
 * while when they could not; a save the game has written asks for the sync (SteamService); the question which of two
 * saves stays. Nothing of it when not signed in.
 */
final class SteamSign {
    private final GameActivity a;
    private final ImageView sign;
    private final Runnable hide;
    private FileObserver watch;  // Android tells of new files: no polling
    private BroadcastReceiver ear;
    private PadDialog asking;

    SteamSign(GameActivity a, FrameLayout layer) {
        this.a = a;
        sign = new ImageView(a);
        sign.setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4));
        sign.setVisibility(View.GONE);
        hide = () -> sign.setVisibility(View.GONE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(a.dp(32), a.dp(32), Gravity.BOTTOM | Gravity.END);
        lp.setMargins(0, 0, a.dp(6 + 48), a.dp(4 + 8));  // left of the gear
        layer.addView(sign, lp);
    }

    /** From the game's start: the saves of other computers come, new ones here go. */
    void start() {
        if (ear == null) {
            ear = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    state(i.getIntExtra("state", SteamService.DONE), i.getStringExtra("name"));
                }
            };
            IntentFilter f = new IntentFilter(SteamService.STATE);
            if (android.os.Build.VERSION.SDK_INT >= 33) a.registerReceiver(ear, f, Context.RECEIVER_NOT_EXPORTED);
            else a.registerReceiver(ear, f);
        }
        if (!SteamAccount.syncOn(a)) return;
        SteamService.sync(a, "start");
        File saves = SteamService.saves(a);
        if (watch != null || !(saves.isDirectory() || saves.mkdirs())) return;
        // the game writes a save beside and renames it when it is whole
        watch = new FileObserver(saves, FileObserver.MOVED_TO | FileObserver.CLOSE_WRITE) {
            @Override
            public void onEvent(int event, String name) {
                if (name != null && SteamSaves.save(name)) SteamService.sync(a, "save " + name);
            }
        };
        watch.startWatching();
    }

    /** The game ends: what is not in the cloud yet goes now, in the service's own process. */
    void stop() {
        if (watch != null) {
            watch.stopWatching();
            SteamService.sync(a, "exit");
        }
        watch = null;
        if (ear != null) a.unregisterReceiver(ear);
        ear = null;
    }

    private void state(int s, String name) {
        if (s != SteamService.LOGIN && s != SteamService.UPDATE && s != SteamService.PLAN && s != SteamService.ACHIEVEMENTS && s != SteamService.UNLOCKED) sign.removeCallbacks(hide);
        switch (s) {
            case SteamService.DOWN: show(R.drawable.ic_cloud_down); break;
            case SteamService.UP: show(R.drawable.ic_cloud_up); break;
            case SteamService.LOOK: show(R.drawable.ic_cloud); break;
            case SteamService.OFFLINE:
                show(R.drawable.ic_cloud_off);
                sign.postDelayed(hide, 8000);
                break;
            case SteamService.DENIED:
                show(R.drawable.ic_cloud_off);
                sign.postDelayed(hide, 8000);
                android.widget.Toast.makeText(a, Tr.t("Steam: войди снова (шестерёнка → «Steam»)"), android.widget.Toast.LENGTH_LONG).show();
                break;
            case SteamService.LOGIN:
                askRestart();
                break;
            case SteamService.UPDATE:
                offer(name);
                break;
            case SteamService.UNLOCKED:
                a.awards.unlocked(name);
                break;
            case SteamService.ACHIEVEMENTS:
                a.awards.show(name);
                break;
            case SteamService.PLAN:
                planned(name);
                break;
            case SteamService.ASK:
                sign.postDelayed(hide, 1500);
                ask();
                break;
            default: sign.postDelayed(hide, 1200);
        }
    }

    /** Signed in from the menu: the saves, the game's own sign-in, the versions. */
    void signedIn() {
        a.awards.start();
        a.awards.opened();
        if (watch == null) start();
        else SteamService.sync(a, "signed in");
    }

    /** The game reads its sign-in at the start only. */
    private void askRestart() {
        if (a.isFinishing() || FactorioLogin.signedIn(a, a.gameDir())) return;
        new PadDialog(a, Tr.t("Вход в Factorio готов")).message(Tr.t("Steam подтвердил покупку: в игре будут работать обновления, моды и игра по сети. Вход подействует после перезапуска игры. Несохранённая игра пропадёт."))
                .button(Tr.t("Позже"), null).button(Tr.t("Перезапустить"), a::restartThroughLauncher).show();
    }

    private boolean offered;  // once a run

    private void offer(String version) {
        if (offered || version == null || a.isFinishing() || version.equals(SteamAccount.prefs(a).getString("versionSkipped", null))) return;
        offered = true;
        update(a, version, true);
    }

    /** A newer version of the game in Steam: load it? skip: with "do not offer this one again". */
    static void update(GameActivity a, String version, boolean skip) {
        boolean tried = SteamSetup.compare(version, SteamSetup.TRIED) <= 0;
        long bytes = SteamAccount.prefs(a).getLong("newVersionBytes", 0), lack = SteamUpdate.lack(a.gameDir(), bytes);
        PadDialog d = new PadDialog(a, "Factorio " + version).message(String.format(Tr.t("В Steam вышла версия %s, установлена %s."), version, SteamUpdate.installed(a.gameDir()))
                + (tried ? "" : "\n\n" + Tr.t("С FNative эта версия ещё не проверена: часть кнопок и панелей может не работать."))
                + "\n\n" + String.format(java.util.Locale.ROOT, Tr.t("Для обновления нужно %.1f ГБ, свободно %.1f ГБ."), bytes / 1e9, a.gameDir().getUsableSpace() / 1e9)
                + (lack > 0 ? " " + SteamSetup.freeMore(lack) : "\n\n" + Tr.t("Игра закроется, скачает изменения и запустится снова. Несохранённая игра пропадёт. На ПК должна быть та же версия.")));
        if (skip) d.button(Tr.t("Пропустить эту"), () -> SteamAccount.prefs(a).edit().putString("versionSkipped", version).commit());
        d.button(Tr.t("Позже"), null);
        if (lack > 0) d.button(Tr.t("Проверить снова"), () -> update(a, version, skip));
        else d.button(Tr.t("Обновить"), () -> {
            if (SteamUpdate.lack(a.gameDir(), bytes) > 0) update(a, version, skip);  // filled up since
            else a.restartThroughLauncher(version, SteamUpdate.spaceAge(a.gameDir()));
        });
        d.show();
    }

    // ---- another version, newer or older; with Space Age or without

    private PadDialog counting;  // the size is being asked for
    private String wanted;       // of what: "version|1"

    void versions() {
        android.content.SharedPreferences p = SteamAccount.prefs(a);
        String all = p.getString("versions", "");
        if (all.isEmpty()) {
            SteamService.sync(a, "button");
            android.widget.Toast.makeText(a, Tr.t("Список версий ещё не получен. Попробуй через минуту."), android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        String[] names = all.split(",");
        String have = SteamUpdate.installed(a.gameDir());
        boolean had = SteamUpdate.spaceAge(a.gameDir()), owned = had || p.getBoolean("ownsSpaceAge", false);
        PadDialog w = new PadDialog(a, Tr.t("Версия игры"));
        android.widget.LinearLayout l = new android.widget.LinearLayout(a);
        l.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.CheckBox dlc = new android.widget.CheckBox(a);
        dlc.setText("Space Age" + (owned ? "" : " " + Tr.t("(не куплено)")));
        dlc.setChecked(had);
        dlc.setEnabled(owned);
        l.addView(dlc);
        String[] pick = {java.util.Arrays.asList(names).contains(have) ? have : names[0]};
        TextView[] rows = new TextView[names.length];
        Runnable lit = () -> {
            for (int i = 0; i < names.length; i++) PadLook.choice(a, rows[i], names[i].equals(pick[0]));
        };
        for (int i = 0; i < names.length; i++) {
            String n = names[i];
            TextView t = rows[i] = new TextView(a);
            t.setText(n.equals(have) ? n + "  " + Tr.t("(установлена)") : n);
            t.setTextSize(14);
            t.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            t.setPadding(a.dp(12), a.dp(6), a.dp(12), a.dp(6));
            t.setOnClickListener(v -> {
                pick[0] = n;
                lit.run();
            });
            android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, a.dp(40));
            lp.setMargins(0, a.dp(2), 0, a.dp(2));
            l.addView(t, lp);
        }
        lit.run();
        w.content(l).button(Tr.t("Отмена"), null).button(Tr.t("Дальше"), () -> {
            if (!SteamUpdate.fromSteam(a.gameDir()) || !pick[0].equals(have) || dlc.isChecked() != had) count(pick[0], dlc.isChecked());
        }).show();
        lit.run();  // after the window's own look of its rows
    }

    private void count(String version, boolean spaceAge) {
        wanted = version + "|" + (spaceAge ? 1 : 0);
        counting = new PadDialog(a, "Factorio " + version).message(Tr.t("Узнаю у Steam, сколько нужно скачать…"))
                .onCancel(() -> wanted = null).button(Tr.t("Отмена"), () -> wanted = null).show();
        SteamService.plan(a, version, spaceAge);
    }

    private void planned(String s) {
        int at = s == null ? -1 : s.lastIndexOf('|');
        if (at < 0 || !s.substring(0, at).equals(wanted) || a.isFinishing()) return;
        wanted = null;
        counting.dismiss();
        change(s.substring(0, s.indexOf('|')), s.charAt(at - 1) == '1', Long.parseLong(s.substring(at + 1)));
    }

    private void change(String version, boolean spaceAge, long bytes) {
        String have = SteamUpdate.installed(a.gameDir()), name = "Factorio " + version + (spaceAge ? " + Space Age" : "");
        if (bytes < 0) {
            new PadDialog(a, name).message(bytes == SteamService.NOT_OWNED ? Tr.t("На этом аккаунте Steam это не куплено.") : Tr.t("Нет связи со Steam")).button("OK", null).show();
            return;
        }
        boolean older = have != null && SteamSetup.compare(version, have) < 0, without = !spaceAge && SteamUpdate.spaceAge(a.gameDir());
        long lack = SteamUpdate.lack(a.gameDir(), bytes);
        PadDialog d = new PadDialog(a, name).message(String.format(java.util.Locale.ROOT, Tr.t("Для замены нужно %.1f ГБ, свободно %.1f ГБ."), bytes / 1e9, a.gameDir().getUsableSpace() / 1e9)
                + (lack > 0 ? " " + SteamSetup.freeMore(lack) : "")
                + (older ? "\n\n" + String.format(Tr.t("Это откат: сохранения, сделанные в %s, старая версия не откроет. Они останутся целы."), have) : "")
                + (SteamUpdate.fromSteam(a.gameDir()) ? "" : "\n\n" + Tr.t("Игра с factorio.com станет версией из Steam и будет обновляться здесь. Сохранения, моды и настройки останутся. Сжатые текстуры и звуки станут обычными."))
                + (without ? "\n\n" + Tr.t("Без Space Age не откроются сохранения, которые с ним начаты.") : "")
                + (lack > 0 ? "" : "\n\n" + Tr.t("Моды останутся как есть. Игра закроется, скачает изменения и запустится снова. Несохранённая игра пропадёт.")));
        d.button(Tr.t("Отмена"), null);
        if (lack > 0) d.button(Tr.t("Проверить снова"), () -> change(version, spaceAge, bytes));
        else d.button(Tr.t("Поставить"), () -> {
            String newest = SteamAccount.prefs(a).getString("newest", null);  // the choice stands: that one is not offered at each start
            SteamAccount.prefs(a).edit().putString("versionSkipped", version.equals(newest) ? null : newest).commit();
            a.restartThroughLauncher(version, spaceAge);
        });
        d.show();
    }

    private void show(int icon) {
        sign.setImageResource(icon);
        if (icon != R.drawable.ic_cloud_off) sign.setColorFilter(0xFFD0D0D0);
        else sign.clearColorFilter();
        sign.setAlpha(0.8f);
        sign.setVisibility(View.VISIBLE);
    }

    // ---- both changed: which one stays

    private void ask() {
        if (asking != null || a.isFinishing()) return;
        try {
            JSONArray l = new JSONArray(SteamAccount.prefs(a).getString("conflicts", "[]"));
            if (l.length() > 0) ask(l, 0, new JSONObject());
        } catch (JSONException ignored) {
        }
    }

    private void ask(JSONArray l, int i, JSONObject answers) throws JSONException {
        asking = null;
        if (i >= l.length()) {
            if (answers.length() > 0) SteamService.sync(a, "answer", answers.toString());
            return;
        }
        JSONObject c = l.getJSONObject(i);
        String name = c.getString("name");
        TextView t = PadDialog.text(a, String.format(Tr.t("Сохранение «%s» изменилось и на телефоне, и на другом компьютере."), name)
                + "\n\n" + Tr.t("На телефоне: ") + when(c.getLong("hereTime"), c.getLong("hereSize"))
                + "\n" + Tr.t("В облаке Steam: ") + when(c.getLong("thereTime"), c.getLong("thereSize"))
                + "\n\n" + Tr.t("Замещённое сохранение останется копией в папке saves-before-steam."));
        PadDialog d = new PadDialog(a, Tr.t("Какое сохранение оставить?")).content(t);
        for (SteamSaves.Choice q : new SteamSaves.Choice[] {SteamSaves.Choice.HERE, SteamSaves.Choice.THERE, SteamSaves.Choice.BOTH})
            d.button(q == SteamSaves.Choice.HERE ? Tr.t("С телефона") : q == SteamSaves.Choice.THERE ? Tr.t("Из облака") : Tr.t("Оба"), () -> {
                try {
                    answers.put(name, q.name());
                    ask(l, i + 1, answers);
                } catch (JSONException e) {
                    asking = null;
                }
            });
        d.onCancel(() -> asking = null);  // later: the next sync asks again, both stay as they are
        asking = d;
        d.show();
    }

    static String when(long time, long size) {
        return new java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.getDefault()).format(new java.util.Date(time))
                + String.format(java.util.Locale.ROOT, ", %.1f ", size / 1048576.0) + Tr.t("МБ");
    }
}
