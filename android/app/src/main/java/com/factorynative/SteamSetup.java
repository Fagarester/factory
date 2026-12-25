package com.factorynative;

import android.content.SharedPreferences;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import in.dragonbra.javasteam.types.KeyValue;

/**
 * Steam on the first start (a card of FirstRun): signing in, which game and version, its download, the saves from the
 * cloud. A download cut short goes on at the next start.
 */
final class SteamSetup implements SteamSignIn.View {
    /** The newest version tried with FNative: the one offered first. */
    static final String TRIED = "2.1.28";
    private static final int GAME = 427520, GAME_LINUX = 427523, SPACE_AGE_LINUX = 645391;
    private static final String BINARY = "bin/arm64/factorio", STAGING = ".factorio.steam", SAVES = "saves";

    interface Done {
        /** The game is in dir. */
        void done(File dir);
    }

    private final LauncherActivity a;
    private final Done done;
    private final Runnable back;
    private volatile AtomicBoolean cancel = new AtomicBoolean();
    private volatile SteamLink link;
    private int turn;  // of the screens: an answer of a left one is dropped

    SteamSetup(LauncherActivity a, Done done, Runnable back) {
        this.a = a;
        this.done = done;
        this.back = back;
    }

    /** A download was begun and not finished. */
    static boolean unfinished(android.content.Context c) {
        return SteamAccount.signedIn(c) && SteamAccount.prefs(c).contains("load");
    }

    void start() {
        if (noRoom()) return;
        if (SteamAccount.signedIn(a)) connect();
        else signIn(null);
    }

    // ---------------------------------------------------------------- the look: as the first start's screens

    private LinearLayout box;

    private int dp(float v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }

    private void screen(String title) {
        turn++;
        qr = null;
        a.keepOn(false);
        box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(24), dp(16), dp(24), dp(16));
        ImageView logo = new ImageView(a);
        logo.setImageResource(R.drawable.ic_cloud);
        logo.setColorFilter(0xFFF29A1F);
        box.addView(logo, new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView t = text(title, 20, 0xFFF29A1F);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        ScrollView s = new ScrollView(a);
        s.setFillViewport(true);
        s.setBackgroundResource(R.drawable.loading_background);
        LinearLayout mid = new LinearLayout(a);
        mid.setGravity(Gravity.CENTER);
        mid.addView(box, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        s.addView(mid);
        a.setContentView(s);
        a.fullScreen();
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setMaxWidth(dp(520));
        t.setPadding(0, dp(4), 0, dp(4));
        add(t);
        return t;
    }

    /** As wide as it needs: a view added to a column without a width of its own is squeezed to the widest that has one. */
    private void add(View v) {
        box.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private TextView note(String s) {
        return text(s, 13, 0xFFB8B0A8);
    }

    private EditText field(String hint, int type) {
        EditText e = new EditText(a);
        e.setHint(hint);
        e.setSingleLine();
        e.setInputType(type);
        e.setTextColor(0xFFFFFFFF);
        e.setHintTextColor(0xFF8A8278);
        e.setTextSize(16);
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        e.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFF29A1F));
        box.addView(e, new LinearLayout.LayoutParams(dp(320), ViewGroup.LayoutParams.WRAP_CONTENT));
        return e;
    }

    private void buttons(Object... nameRunnable) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, dp(12), 0, 0);
        for (int i = 0; i < nameRunnable.length; i += 2) {
            Runnable r = (Runnable) nameRunnable[i + 1];
            TextView b = new TextView(a);
            b.setText((String) nameRunnable[i]);
            b.setTextSize(15);
            b.setTextColor(0xFFFFFFFF);
            b.setGravity(Gravity.CENTER);
            b.setBackgroundResource(i == 0 ? R.drawable.source_card_accent : R.drawable.source_card);
            b.setPadding(dp(20), dp(10), dp(20), dp(10));
            b.setClickable(true);
            b.setFocusable(true);
            b.setOnClickListener(v -> r.run());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(dp(6), 0, dp(6), 0);
            row.addView(b, lp);
        }
        add(row);
    }

    private TextView busy(String what) {
        ProgressBar p = new ProgressBar(a);
        p.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0xFFF29A1F));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(36), dp(36));
        lp.setMargins(0, dp(14), 0, dp(6));
        box.addView(p, lp);
        return note(what);
    }

    /** On the UI thread, unless this screen was left meanwhile. */
    private void ui(int of, Runnable r) {
        a.runOnUiThread(() -> {
            if (of == turn && !a.isFinishing()) r.run();
        });
    }

    private void leave() {
        cancel.set(true);
        turn++;
        if (in != null) in.cancel();
        drop();
        SteamService.hold(a, null);
        a.keepOn(false);
        back.run();
    }

    private void drop() {
        SteamLink l = link;
        link = null;
        if (l != null) new Thread(l::close, "steam-close").start();
    }

    private void failed(String title, String why, Runnable again) {
        screen(title);
        text(why, 15, 0xFFFFE6C0);
        buttons(Tr.t("Повторить"), again, Tr.t("Назад"), (Runnable) this::leave);
    }

    private int lost;

    /** Cut off by Steam: twice it is gone on with by itself. */
    private boolean again(Throwable e, int of, Runnable r) {
        if (!(e instanceof SteamLink.Lost) || lost++ >= 2) return false;
        drop();
        ui(of, r);
        return true;
    }

    private static String reason(Throwable e) {
        if (e instanceof SteamLink.Lost) return Tr.t("Связь со Steam прервалась.");
        for (Throwable x = e; x != null; x = x.getCause())
            if (x instanceof java.net.SocketException || x instanceof java.net.UnknownHostException || x instanceof java.io.InterruptedIOException || x instanceof javax.net.ssl.SSLException)
                return Tr.t("Серверы Steam не отвечают. Проверь интернет.");
        String m = e.getMessage();
        return m == null || m.isEmpty() ? e.toString() : m;
    }

    // ---------------------------------------------------------------- signing in

    private SteamSignIn in;
    private ImageView qr;

    private static final long LEAST = 2400L << 20;  // Factorio without Space Age; the exact size is known after the sign-in

    /** Too little room for any version: said before the password is asked for. */
    private boolean noRoom() {
        File d = GameSource.downloads();
        long lack = LEAST - staged() + SPARE - d.getUsableSpace();
        if (lack <= 0) return false;
        screen(Tr.t("Не хватает места"));
        text(freeMore(lack), 15, 0xFFFFE6C0);
        note(String.format(Locale.ROOT, Tr.t("Factorio занимает около 2,4 ГБ, со Space Age — около 7,7 ГБ. На телефоне свободно %.1f ГБ."), d.getUsableSpace() / 1e9));
        buttons(Tr.t("Проверить снова"), (Runnable) this::start, Tr.t("Назад"), (Runnable) this::leave);
        return true;
    }

    private void signIn(String wrong) {
        if (in == null) in = new SteamSignIn(a, this);
        form(wrong);
    }

    @Override
    public void form(String wrong) {
        screen(Tr.t("Вход в Steam"));
        if (wrong != null) text(wrong, 14, 0xFFFF8060);
        EditText name = field(Tr.t("Логин"), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        name.setText(SteamAccount.name(a));
        EditText pass = field(Tr.t("Пароль"), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        buttons(Tr.t("Войти"), (Runnable) () -> {
            String n = name.getText().toString().trim(), p = pass.getText().toString();
            pass.setText("");
            if (n.isEmpty() || p.isEmpty()) return;
            android.view.inputmethod.InputMethodManager im = a.getSystemService(android.view.inputmethod.InputMethodManager.class);
            if (im != null) im.hideSoftInputFromWindow(name.getWindowToken(), 0);
            in.password(n, p);
        }, Tr.t("По QR-коду"), (Runnable) () -> in.byQr(dp(180)), Tr.t("Назад"), (Runnable) this::leave);
    }

    @Override
    public void waiting(String what) {
        screen(Tr.t("Вход в Steam"));
        busy(what);
        buttons(Tr.t("Назад"), (Runnable) this::leave);
    }

    @Override
    public void code(String email, boolean wrong) {
        screen(Tr.t("Код Steam Guard"));
        note(email == null ? Tr.t("Введи код из приложения Steam.") : Tr.t("Steam прислал код на почту ") + email);
        if (wrong) text(Tr.t("Код не подошёл, попробуй ещё раз."), 14, 0xFFFF8060);
        EditText code = field(Tr.t("Код"), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        buttons("OK", (Runnable) () -> {
            String c = code.getText().toString().trim();
            if (c.isEmpty()) return;
            waiting(Tr.t("Проверяю код…"));
            in.code(c);
        }, Tr.t("Назад"), (Runnable) this::leave);
    }

    @Override
    public void confirm() {
        waiting(Tr.t("Открой приложение Steam и разреши вход для «FNative»."));
    }

    @Override
    public void qr(android.graphics.Bitmap b) {
        if (qr == null) {
            screen(Tr.t("Вход по QR-коду"));
            note(Tr.t("Открой приложение Steam на другом телефоне: Steam Guard → «Сканировать QR-код»."));
            qr = new ImageView(a);
            box.addView(qr, new LinearLayout.LayoutParams(dp(180), dp(180)));
            buttons(Tr.t("Назад"), (Runnable) () -> {
                in.cancel();
                form(null);
            });
        }
        qr.setImageBitmap(b);
    }

    @Override
    public void done() {
        connect();
    }

    // ---------------------------------------------------------------- which game

    private void connect() {
        screen("Steam");
        busy(Tr.t("Узнаю, какие версии игры есть…"));
        buttons(Tr.t("Назад"), (Runnable) this::leave);
        int of = turn;
        cancel = new AtomicBoolean();
        new Thread(() -> {
            SteamLink l = null;
            try {
                l = SteamLink.open(SteamAccount.device());
                SteamLink.Key k = SteamAccount.key(a);
                if (k == null) throw new SteamLink.Denied("no key");
                l.logOn(k);
                SteamDepot d = new SteamDepot(l);
                KeyValue info = d.info(GAME);
                boolean spaceAge = owns(d, info, SPACE_AGE_LINUX);
                if (!owns(d, info, GAME_LINUX)) throw new SteamDepot.NotOwned(GAME_LINUX);
                SteamLink now = link = l;
                SharedPreferences p = SteamAccount.prefs(a);
                String cut = p.getString("load", null);
                ui(of, () -> {
                    if (cut != null) load(now, d, info, cut, p.getBoolean("loadSpaceAge", false));
                    else choose(now, d, info, spaceAge);
                });
            } catch (SteamLink.Denied e) {
                if (l != null) l.close();
                SteamAccount.expired(a);
                ui(of, () -> signIn(Tr.t("Steam просит войти снова.")));
            } catch (SteamDepot.NotOwned e) {
                l.close();
                ui(of, () -> notOwned());
            } catch (IOException | RuntimeException e) {
                if (l != null) l.close();
                android.util.Log.w("FNative", "Steam: " + e);
                ui(of, () -> failed(Tr.t("Нет связи со Steam"), reason(e), this::connect));
            }
        }, "steam-connect").start();
    }

    static boolean ownsSpaceAge(SteamDepot d) throws IOException {
        return owns(d, null, SPACE_AGE_LINUX);
    }

    private static boolean owns(SteamDepot d, KeyValue info, int depot) throws IOException {
        try {
            d.key(GAME, depot);
            return true;
        } catch (SteamDepot.NotOwned e) {
            return false;
        }
    }

    private void notOwned() {
        screen(Tr.t("Factorio нет на этом аккаунте"));
        text(String.format(Tr.t("На аккаунте %s не куплена Factorio. Если она куплена на factorio.com, выбери архив с сайта."), SteamAccount.name(a)), 15, 0xFFFFE6C0);
        buttons(Tr.t("Другой аккаунт"), (Runnable) () -> {
            SteamAccount.forget(a);
            signIn(null);
        }, Tr.t("Назад"), (Runnable) this::leave);
    }

    /** The branches that may be offered: a version's own, 2.1.19 and later (arm64 is in none before). */
    static List<String> versions(KeyValue info) {
        List<String> out = new ArrayList<>();
        for (SteamDepot.Branch b : SteamDepot.branches(info))
            if (b.name.matches("\\d+\\.\\d+\\.\\d+") && compare(b.name, "2.1.19") >= 0 && SteamDepot.manifest(info, GAME_LINUX, b.name) != 0) out.add(b.name);
        out.sort((x, y) -> compare(y, x));
        return out;
    }

    static int compare(String x, String y) {
        String[] a = x.split("\\."), b = y.split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int d = Integer.compare(i < a.length ? Integer.parseInt(a[i]) : 0, i < b.length ? Integer.parseInt(b[i]) : 0);
            if (d != 0) return d;
        }
        return 0;
    }

    private void choose(SteamLink l, SteamDepot d, KeyValue info, boolean spaceAge) {
        List<String> all = versions(info);
        if (all.isEmpty()) {
            failed("Steam", Tr.t("В Steam нет версий для arm64."), this::connect);
            return;
        }
        screen(Tr.t("Что скачать?"));
        box.removeViewAt(0);  // the cloud: the cards need its room
        Runnable[] show = {null};
        SteamCards cards = new SteamCards(a, spaceAge, () -> show[0].run());
        add(cards);
        String now = SteamUpdate.newest(info), first = all.contains(now) ? now : all.get(0);  // what a PC gets from Steam
        String[] version = {first};
        TextView v = new TextView(a);
        v.setTextSize(16);
        v.setTextColor(0xFFFFFFFF);
        v.setBackgroundResource(R.drawable.source_card);
        v.setPadding(dp(18), dp(8), dp(18), dp(8));
        TextView size = new TextView(a);
        show[0] = () -> {
            v.setText(Tr.t("Версия: ") + version[0] + "  ▾");
            long load = load(info, GAME_LINUX, version[0], "download") + (cards.spaceAge() ? load(info, SPACE_AGE_LINUX, version[0], "download") : 0);
            long lack = lack(info, version[0], cards.spaceAge());
            size.setText(String.format(Locale.ROOT, Tr.t("Скачать до %.1f ГБ, займёт до %.1f ГБ. На телефоне свободно %.1f ГБ."), load / 1e9,
                    takes(info, version[0], cards.spaceAge()) / 1e9, GameSource.downloads().getUsableSpace() / 1e9) + "\n"
                    + (lack > 0 ? freeMore(lack)
                    : Tr.t("На ПК и на телефоне нужна одна версия: старая не откроет сохранение из новой.")));
            size.setTextColor(lack > 0 ? 0xFFFF8060 : 0xFFB8B0A8);
        };
        v.setOnClickListener(x -> {
            String[] names = all.toArray(new String[0]);
            new android.app.AlertDialog.Builder(a).setTitle(Tr.t("Версия игры")).setItems(names, (q, i) -> {
                version[0] = all.get(i);
                show[0].run();
            }).show();
        });
        LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vl.topMargin = dp(8);
        box.addView(v, vl);
        size.setTextSize(13);
        size.setTextColor(0xFFB8B0A8);
        size.setGravity(Gravity.CENTER);
        size.setMaxWidth(dp(520));
        size.setPadding(0, dp(8), 0, 0);
        add(size);
        show[0].run();
        buttons(Tr.t("Скачать"), (Runnable) () -> {
            show[0].run();  // room made meanwhile counts
            if (lack(info, version[0], cards.spaceAge()) <= 0) load(l, d, info, version[0], cards.spaceAge());
        }, Tr.t("Назад"), (Runnable) this::leave);
    }

    private static final long SPARE = 1L << 30;  // left free: the game's own cache, saves, Android itself

    private static long takes(KeyValue info, String version, boolean spaceAge) {
        return load(info, GAME_LINUX, version, "size") + (spaceAge ? load(info, SPACE_AGE_LINUX, version, "size") : 0);
    }

    /** Bytes to free before the download fits (what an earlier try has loaded counts); 0 or less: it fits. */
    private static long lack(KeyValue info, String version, boolean spaceAge) {
        File d = GameSource.downloads();
        return takes(info, version, spaceAge) - staged() + SPARE - d.getUsableSpace();
    }

    private static long load(KeyValue info, int depot, String branch, String what) {
        try {
            return Long.parseLong(info.get("depots").get(String.valueOf(depot)).get("manifests").get(branch).get(what).getValue());
        } catch (RuntimeException e) {
            return 0;
        }
    }

    // ---------------------------------------------------------------- the download

    /** What of the depots the phone needs: the arm64 game and its data. */
    private static boolean wanted(String path) {
        return !path.startsWith("bin/") && !path.startsWith("doc-html/") || path.startsWith("bin/arm64/");
    }

    private void load(SteamLink l, SteamDepot d, KeyValue info, String version, boolean spaceAge) {
        SteamAccount.prefs(a).edit().putString("load", version).putBoolean("loadSpaceAge", spaceAge).commit();
        screen("Factorio " + version + (spaceAge ? " + Space Age" : ""));
        TextView state = text(Tr.t("Получаю список файлов…"), 16, 0xFFFFE6C0);
        ProgressBar bar = bar();
        TextView much = note("");
        Count count = new Count();
        count.on(note(""), null);
        note(Tr.t("Можно свернуть приложение: скачивание продолжится. Если прервётся, продолжится с этого места."));
        AtomicBoolean stop = cancel = new AtomicBoolean();
        buttons(Tr.t("Остановить"), (Runnable) () -> {
            SteamAccount.prefs(a).edit().remove("load").commit();  // what came stays: a new "Скачать" goes on from it
            leave();
        });
        a.keepOn(true);
        SteamService.hold(a, Tr.t("Скачиваю Factorio из Steam"));
        int of = turn;
        File staging = new File(GameSource.downloads(), STAGING);
        java.util.concurrent.atomic.AtomicReference<Thread> side = new java.util.concurrent.atomic.AtomicReference<>();
        new Thread(() -> {
            try {
                List<SteamDepot.Files> depots = depots(d, info, version, spaceAge);
                if (!SteamDepot.has(depots, BINARY)) throw new IOException(Tr.t("В этой версии нет сборки arm64."));
                long need = SteamDepot.size(depots, SteamSetup::wanted) - staged();
                room(need, GameSource.downloads());
                noMedia(staging);
                SteamDepot.prune(depots, staging, SteamSetup::wanted, SAVES);
                side.set(beside(l, new File(staging, SAVES), stop, Math.max(0, need), count));
                d.download(depots, staging, SteamSetup::wanted, progress(of, state, bar, much), stop);
                ui(of, () -> saves(l, side.get(), count, stop, version, spaceAge));
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                if (stop.get()) return;
                android.util.Log.w("FNative", "Steam download: " + e);
                stop.set(true);  // the saves too: they go on with the next try
                if (side.get() != null) SteamFetch.join(side.get());
                if (again(e, of, this::connect)) return;
                drop();
                ui(of, () -> {
                    SteamService.hold(a, null);
                    failed(Tr.t("Скачивание прервалось"), reason(e) + "\n" + Tr.t("Скачанное сохранено, «Повторить» продолжит с этого места."), this::connect);
                });
            }
        }, "steam-download").start();
    }

    /** The saves while the game comes: into its folder to be; leave: the bytes the game still takes. What fails is done after it. */
    private Thread beside(SteamLink l, File saves, AtomicBoolean stop, long leave, Count count) {
        Thread t = new Thread(() -> {
            try {
                SteamService.run(a, l, saves, true, null, count, stop, leave);
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                android.util.Log.w("FNative", "Steam saves beside the game: " + e);
            }
        }, "steam-saves");
        t.start();
        return t;
    }

    /** How far the saves are: kept from the download's screen to the one after it. */
    private final class Count implements SteamSaves.Watcher {
        private int n, of;
        private long have, all, shown;
        private TextView text;
        private ProgressBar bar;

        /** Shown here from now on (the UI thread); bar: may be null. */
        void on(TextView text, ProgressBar bar) {
            this.text = text;
            this.bar = bar;
            show();
        }

        @Override
        public void moving(boolean up, String name) {}

        @Override
        public synchronized void loaded(int n, int of, long have, long all) {
            boolean step = n != this.n || of != this.of;
            this.n = n;
            this.of = of;
            this.have = have;
            this.all = all;
            long now = System.currentTimeMillis();
            if (!step && now - shown < 400) return;
            shown = now;
            a.runOnUiThread(this::show);
        }

        private synchronized void show() {
            if (of == 0) return;
            text.setText(String.format(Locale.ROOT, Tr.t("Синхронизация: %d из %d · %.0f из %.0f МБ"), n, of, have / 1e6, all / 1e6));
            if (bar == null) return;
            bar.setVisibility(View.VISIBLE);
            bar.setProgress((int) (have * 1000 / Math.max(1, all)));
        }
    }

    /** Bytes of the game an earlier try has loaded (not the saves with it). */
    private static long staged() {
        File d = new File(GameSource.downloads(), STAGING);
        return GameMover.size(d) - GameMover.size(new File(d, SAVES));
    }

    private static void noMedia(File dir) throws IOException {  // the gallery does not show the game's pictures
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException(Tr.t("не создать ") + dir);
        new File(dir, ".nomedia").createNewFile();
    }

    // ---------------------------------------------------------------- another version over the game

    /** The version from Steam (newer or older), with Space Age or without, in the place of the game's in dir; done and back: the game starts. */
    void update(File dir, String version, boolean spaceAge) {
        String have = SteamUpdate.installed(dir);
        boolean had = SteamUpdate.spaceAge(dir);
        screen("Factorio " + have + (had && !spaceAge ? " + Space Age" : "") + " → " + version + (spaceAge ? " + Space Age" : ""));
        TextView state = text(Tr.t("Связываюсь со Steam…"), 16, 0xFFFFE6C0);
        ProgressBar bar = bar();
        TextView much = note("");
        note(Tr.t("Качаются только изменившиеся файлы. Пока всё не скачано, игра остаётся прежней."));
        AtomicBoolean stop = cancel = new AtomicBoolean();
        buttons(Tr.t("Не обновлять"), (Runnable) () -> {
            leave();
            new Thread(() -> SteamUpdate.drop(dir), "steam-drop").start();
        });
        a.keepOn(true);
        SteamService.hold(a, Tr.t("Скачиваю Factorio из Steam"));
        int of = turn;
        new Thread(() -> {
            try {
                SteamLink l = link = SteamLink.open(SteamAccount.device());
                SteamLink.Key k = SteamAccount.key(a);
                if (k == null) throw new SteamLink.Denied(Tr.t("Steam просит войти снова."));
                l.logOn(k);
                SteamDepot d = new SteamDepot(l);
                KeyValue info = d.info(GAME);
                ui(of, () -> state.setText(Tr.t("Получаю список файлов…")));
                List<SteamDepot.Files> now = depots(d, info, version, spaceAge);
                if (!SteamDepot.has(now, BINARY)) throw new IOException(Tr.t("В этой версии нет сборки arm64."));
                if (!SteamUpdate.fromSteam(dir)) ui(of, () -> state.setText(Tr.t("Сверяю файлы игры…")));
                SteamUpdate.Plan p = plan(d, info, dir, now);
                SteamDepot.Wanted w = p.load::contains;
                long lack = SteamUpdate.lack(dir, SteamUpdate.bytes(now, p));
                if (lack > 0) {
                    drop();
                    ui(of, () -> {
                        SteamService.hold(a, null);
                        failed(Tr.t("Не хватает места"), freeMore(lack) + "\n" + Tr.t("Игра осталась прежней."), () -> update(dir, version, spaceAge));
                    });
                    return;
                }
                noMedia(SteamUpdate.beside(dir));
                SteamDepot.prune(now, SteamUpdate.beside(dir), w, null);
                SteamUpdate.copyOld(dir, p.load);
                d.download(now, SteamUpdate.beside(dir), w, progress(of, state, bar, much), stop);
                new File(SteamUpdate.beside(dir), ".nomedia").delete();
                SteamUpdate.ready(dir, p.gone);
                SteamUpdate.finish(dir);
                if (!version.equals(SteamUpdate.installed(dir)) || spaceAge != SteamUpdate.spaceAge(dir)) throw new IOException("installed " + SteamUpdate.installed(dir));
                SteamAccount.prefs(a).edit().putString("version", version).putBoolean("spaceAge", spaceAge).remove("newVersion").commit();
                ui(of, () -> {
                    turn++;
                    drop();
                    SteamService.hold(a, null);
                    a.keepOn(false);
                    done.done(dir);
                });
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                if (stop.get()) return;
                android.util.Log.w("FNative", "Steam update: " + e);
                if (again(e, of, () -> update(dir, version, spaceAge))) return;
                drop();
                ui(of, () -> {
                    SteamService.hold(a, null);
                    failed(Tr.t("Скачивание прервалось"), reason(e) + "\n" + Tr.t("Игра осталась прежней. «Повторить» продолжит с этого места."), () -> update(dir, version, spaceAge));
                });
            }
        }, "steam-update").start();
    }

    /** What the update of the game in dir takes, known before anything is loaded. */
    static long updateBytes(SteamDepot d, KeyValue info, File dir, String version, boolean spaceAge) throws IOException {
        List<SteamDepot.Files> now = depots(d, info, version, spaceAge);
        return SteamUpdate.bytes(now, plan(d, info, dir, now));
    }

    private static SteamUpdate.Plan plan(SteamDepot d, KeyValue info, File dir, List<SteamDepot.Files> now) throws IOException {
        if (!SteamUpdate.fromSteam(dir)) return SteamUpdate.planLocal(dir, now, SteamSetup::wanted);
        return SteamUpdate.plan(depots(d, info, SteamUpdate.installed(dir), SteamUpdate.spaceAge(dir)), now, SteamSetup::wanted);
    }

    static String freeMore(long lack) {
        return String.format(Locale.ROOT, Tr.t("Не хватает места: освободи ещё %.1f ГБ."), Math.max(0.1, lack / 1e9));
    }

    private static List<SteamDepot.Files> depots(SteamDepot d, KeyValue info, String version, boolean spaceAge) throws IOException {
        List<SteamDepot.Files> l = new ArrayList<>();
        for (int depot : spaceAge ? new int[] {GAME_LINUX, SPACE_AGE_LINUX} : new int[] {GAME_LINUX}) {
            long m = SteamDepot.manifest(info, depot, version);
            if (m == 0) throw new IOException(Tr.t("В Steam нет версии ") + version);
            l.add(d.files(GAME, depot, m, version));
        }
        return l;
    }

    private static void room(long need, File at) throws IOException {
        if (at.getUsableSpace() < need + SPARE / 2)
            throw new IOException(String.format(Locale.ROOT, Tr.t("мало места: нужно около %.1f ГБ, свободно %.1f ГБ"), need / 1e9, at.getUsableSpace() / 1e9));
    }

    private ProgressBar bar() {
        ProgressBar bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFF29A1F));
        box.addView(bar, new LinearLayout.LayoutParams(dp(420), ViewGroup.LayoutParams.WRAP_CONTENT));
        return bar;
    }

    private SteamDepot.Progress progress(int of, TextView state, ProgressBar bar, TextView much) {
        long[] mark = {System.currentTimeMillis(), 0, 0};  // of the speed: since, bytes then, shown at
        return (have, all, came) -> {
            long now = System.currentTimeMillis();
            double speed;
            synchronized (mark) {
                if (now - mark[2] < 400 && have < all) return;
                mark[2] = now;
                double secs = Math.max(0.5, (now - mark[0]) / 1000.0);
                speed = (came - mark[1]) / secs;
                if (secs > 8) {
                    mark[0] = now;
                    mark[1] = came;
                }
            }
            ui(of, () -> {
                state.setText(came == 0 && have > 0 ? Tr.t("Проверяю, что уже скачано…") : Tr.t("Скачиваю…"));
                bar.setProgress((int) (have * 1000 / Math.max(1, all)));
                much.setText(String.format(Locale.ROOT, Tr.t("%d %% · %.2f из %.2f ГБ · %.0f МБ/с"), have * 100 / Math.max(1, all), have / 1e9, all / 1e9, speed / 1e6));
            });
        };
    }

    // ---------------------------------------------------------------- the saves

    /** The game is loaded: the rest of its saves, the folder in its place, the game's sign-in. */
    private void saves(SteamLink l, Thread side, Count count, AtomicBoolean stop, String version, boolean spaceAge) {
        screen(Tr.t("Синхронизация сохранений"));
        TextView what = busy(Tr.t("Синхронизация со Steam…"));
        ProgressBar bar = bar();
        bar.setVisibility(View.INVISIBLE);  // until there is something to load
        count.on(note(""), bar);
        java.util.concurrent.atomic.AtomicReference<File> ready = new java.util.concurrent.atomic.AtomicReference<>();
        AtomicBoolean gone = new AtomicBoolean();
        Runnable end = () -> {
            if (gone.getAndSet(true)) return;
            turn++;
            drop();
            SteamService.hold(a, null);
            a.keepOn(false);
            done.done(ready.get());
        };
        buttons(Tr.t("Пропустить"), (Runnable) () -> {  // the rest comes while the game loads
            stop.set(true);
            if (ready.get() != null) end.run();
        });
        int of = turn;
        new Thread(() -> {
            SteamFetch.join(side);
            ui(of, () -> what.setText(Tr.t("Последняя проверка, почти готово…")));
            File game = new File(GameSource.downloads(), "factorio"), staging = new File(GameSource.downloads(), STAGING);
            for (int i = 2; game.exists(); i++) game = new File(GameSource.downloads(), "factorio-" + i);
            if (!GameSource.isGameFolder(staging) || !staging.renameTo(game)) {
                String why = Tr.t("не создать ") + game;
                drop();
                ui(of, () -> {
                    SteamService.hold(a, null);
                    failed(Tr.t("Скачивание прервалось"), why, this::connect);
                });
                return;
            }
            SteamAccount.prefs(a).edit().remove("load").putString("version", version).putBoolean("spaceAge", spaceAge).commit();
            SteamUpdate.setAside(game);
            ready.set(game);
            try {
                if (!stop.get()) SteamService.gameLogin(a, l, game);  // before the first start: no restart for it
                try {
                    if (!stop.get()) SteamAwards.load(a, l, Locale.getDefault().getLanguage());  // the game begins with what is reached
                } catch (IOException e) {
                    android.util.Log.w("FNative", "Steam achievements: " + e);
                }
                if (!stop.get()) SteamService.run(a, l, new File(game, SAVES), true, null, count, stop, 0);
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                android.util.Log.w("FNative", "Steam saves: " + e);  // again at the game's start
            }
            ui(of, end);
        }, "steam-finish").start();
    }
}
