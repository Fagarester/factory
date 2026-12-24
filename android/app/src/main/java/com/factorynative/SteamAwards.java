package com.factorynative;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The account's achievements under the Steam page's box (SteamAchievements): four in a row, the reached ones first, the
 * others grey, with their counters; the base game's and, with Space Age, the expansion's apart. Loaded when the page is opened (SteamService); the last list and the icons are kept.
 */
final class SteamAwards {
    private static final int ROW = 4;
    private static final long FRESH = 10 * 60 * 1000L;

    private final GameActivity a;
    private final ExecutorService load = Executors.newFixedThreadPool(4, r -> new Thread(r, "fnative-icons"));
    private LinearLayout box;
    private String shown = "";
    private long asked;

    SteamAwards(GameActivity a) {
        this.a = a;
    }

    static File kept(android.content.Context c) {
        return new File(c.getFilesDir(), "steam-achievements-3.json");
    }

    View view() {
        box = a.kindBox();
        box.setBackground(PadLook.choiceBox(a, false));
        box.setVisibility(View.GONE);
        return box;
    }

    // ---- sending: what the game gives (loader/achieve.c) goes to Steam, when the player has switched it on. What it gives right
    // after a save is loaded, or many at once, is held: old saves give all they have ever reached; the player chooses.

    private static final String PENDING = "achievementsPending", HELD = "achievementsHeld";  // to go; to be asked for
    private static final int MANY = 3;

    static boolean sends(android.content.Context c) {
        return SteamAccount.signedIn(c) && SteamAccount.prefs(c).getBoolean("achievementsSend", false);
    }

    /** Names given by the game that go to Steam as soon as they can. */
    static String pending(android.content.Context c) {
        return SteamAccount.prefs(c).getString(PENDING, "");
    }

    static void pending(android.content.Context c, String name, boolean add) {
        change(c, PENDING, name, add);
    }

    private static synchronized void change(android.content.Context c, String list, String name, boolean add) {
        java.util.Set<String> s = names(c, list);
        if (add) s.add(name);
        else s.remove(name);
        SteamAccount.prefs(c).edit().putString(list, String.join(",", s)).commit();
    }

    private static java.util.Set<String> names(android.content.Context c, String list) {
        java.util.Set<String> s = new java.util.TreeSet<>(java.util.Arrays.asList(SteamAccount.prefs(c).getString(list, "").split(",")));
        s.remove("");
        return s;
    }

    /** Download/FactorioNative/achievements.txt: what the game gave and what became of it. */
    static synchronized void log(android.content.Context c, String s) {
        android.util.Log.i("FNative", "achievement " + s);
        try {
            Files.write(Dirs.work("achievements.txt").toPath(), (new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss ", Locale.ROOT).format(new java.util.Date()) + s + "\n")
                    .getBytes(StandardCharsets.UTF_8), java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (IOException ignored) {
            // the log only
        }
    }

    /** The game process: the loader takes the achievements down only while the test is on; what was not sent goes now. */
    void start() {
        boolean on = sends(a) && SteamUpdate.fromSteam(a.gameDir());
        GameActivity.achievements(on);
        if (on && !pending(a).isEmpty()) SteamService.unlock(a);
    }

    private final List<String> came = new java.util.ArrayList<>();  // in the last moment
    private final Runnable sort = this::sort;
    private SteamPlate plate;

    void plates(android.widget.FrameLayout layer) {
        plate = new SteamPlate(a, layer);
    }

    /** The game has given one (and says it counts for Steam); "*": right after a save was loaded. */
    void gained(String name) {
        if (!sends(a)) return;
        came.add(name);
        box.removeCallbacks(sort);
        box.postDelayed(sort, 1500);  // many at once are seen as many
    }

    private void sort() {
        java.util.Map<String, SteamAchievements.One> known = known();
        boolean many = came.size() >= MANY, go = false;
        int held = 0;
        for (String s : came) {
            boolean early = s.startsWith("*");
            String name = early ? s.substring(1) : s;
            SteamAchievements.One x = known.get(name);
            if (x != null && x.time != 0) continue;  // Steam has it
            if (early || many) {
                change(a, HELD, name, true);
                held++;
            } else {
                pending(a, name, true);
                go = true;
            }
            log(a, name + ": given by the game" + (early ? " after loading" : many ? " with many others" : "") + (early || many ? ", to be asked for" : ", to be sent"));
        }
        came.clear();
        if (go) SteamService.unlock(a);
        if (held > 0) {
            shown = "";
            show(null);
            plate.show(null, String.format(Tr.t("Засчитано после загрузки: %d"), names(a, HELD).size()), Tr.t("Нажми, чтобы выбрать, что отправить в Steam."), this::ask);
        }
    }

    /** The kept list by the game's names. */
    private java.util.Map<String, SteamAchievements.One> known() {
        java.util.Map<String, SteamAchievements.One> m = new java.util.HashMap<>();
        try {
            for (SteamAchievements.One x : SteamAchievements.read(new String(Files.readAllBytes(kept(a).toPath()), StandardCharsets.UTF_8))) m.put(x.id, x);
        } catch (IOException | JSONException ignored) {
            // their own names do
        }
        return m;
    }

    /** Steam has it (or null: not yet). */
    void unlocked(String name) {
        if (name == null) {
            plate.show(null, Tr.t("Достижение"), Tr.t("Нет связи со Steam. Отправлю при следующем запуске."), null);
            return;
        }
        SteamAchievements.One x = known().get(name);
        plate.show(x == null ? null : v -> icon(v, x, true), x == null ? name : x.name, x == null || x.text.isEmpty() ? Tr.t("Достижение в Steam") : x.text, null);
        asked = 0;
        SteamService.achievements(a);
    }

    /** What is held: the player marks what goes. */
    private void ask() {
        java.util.Map<String, SteamAchievements.One> known = known();
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        l.addView(a.menuNote(Tr.t("Игра засчитала это сразу после загрузки сохранения или всё разом. Отметь, что отправить. Отменить отправленное нельзя.")));
        java.util.Map<String, android.widget.CheckBox> marks = new java.util.LinkedHashMap<>();
        for (String name : names(a, HELD)) {
            SteamAchievements.One x = known.get(name);
            if (x != null && x.time != 0) {
                change(a, HELD, name, false);
                continue;
            }
            LinearLayout row = new LinearLayout(a);
            row.setGravity(Gravity.CENTER_VERTICAL);
            if (x != null) {
                ImageView p = new ImageView(a);
                row.addView(p, new LinearLayout.LayoutParams(a.dp(36), a.dp(36)));
                icon(p, x, true);
            }
            android.widget.CheckBox c = new android.widget.CheckBox(a);
            c.setText(x == null ? name : x.name + (x.text.isEmpty() ? "" : "\n" + x.text));
            c.setTextSize(13);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.leftMargin = a.dp(6);
            row.addView(c, lp);
            l.addView(row, GameActivity.fullWidth(a.dp(4)));
            marks.put(name, c);
        }
        if (marks.isEmpty()) return;
        new PadDialog(a, Tr.t("Отправить в Steam?")).content(l).button(Tr.t("Отметить все"), () -> {
            for (android.widget.CheckBox c : marks.values()) c.setChecked(true);
        }, false).button(Tr.t("Не отправлять"), () -> {
            for (String name : marks.keySet()) change(a, HELD, name, false);
            log(a, "not to be sent: " + String.join(", ", marks.keySet()));
            again();
        }).button(Tr.t("Отправить отмеченные"), () -> {
            boolean any = false;
            for (java.util.Map.Entry<String, android.widget.CheckBox> e : marks.entrySet()) {
                if (!e.getValue().isChecked()) continue;
                change(a, HELD, e.getKey(), false);
                pending(a, e.getKey(), true);
                any = true;
            }
            if (any) SteamService.unlock(a);
            again();
        }).show();
    }

    private void again() {
        shown = "";
        show(null);
    }

    private void sending() {
        android.widget.CheckBox c = new android.widget.CheckBox(a);
        c.setText(Tr.t("Отправлять достижения в Steam"));
        c.setTextSize(13);
        c.setChecked(sends(a));
        c.setOnCheckedChangeListener((v, on) -> {
            android.content.SharedPreferences.Editor e = SteamAccount.prefs(a).edit().putBoolean("achievementsSend", on);
            if (!on) e.remove(PENDING).remove(HELD);  // switched off: nothing goes later either
            e.commit();
            start();
            box.post(this::again);
        });
        box.addView(c);
        int held = names(a, HELD).size();
        if (held > 0) {
            android.widget.Button b = a.menuButton(String.format(Tr.t("Засчитано игрой, не отправлено: %d"), held));
            b.setOnClickListener(v -> ask());
            box.addView(b, GameActivity.fullWidth(a.dp(4)));
        }
    }

    /** The page is opened: the kept list at once, a new one from Steam when it is old. */
    void opened() {
        show(null);
        long now = System.currentTimeMillis();
        if (!SteamAccount.signedIn(a) || now - Math.max(asked, kept(a).lastModified()) < FRESH) return;
        asked = now;
        SteamService.achievements(a);
    }

    /** What is kept; error: why there is no newer one (or null). */
    void show(String error) {
        boolean in = SteamAccount.signedIn(a);
        box.setVisibility(in ? View.VISIBLE : View.GONE);
        if (!in) {
            shown = "";
            return;
        }
        String s = null;
        try {
            s = new String(Files.readAllBytes(kept(a).toPath()), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            // not loaded yet
        }
        boolean expansion = SteamUpdate.spaceAge(a.gameDir()) || SteamAccount.prefs(a).getBoolean("ownsSpaceAge", false);
        if (s != null && (s + expansion).equals(shown)) return;
        box.removeAllViews();
        if (s != null) {
            try {
                fill(SteamAchievements.read(s), expansion);
                shown = s + expansion;
                PadLook.rows(a, box);
                return;
            } catch (JSONException e) {
                kept(a).delete();
            }
        }
        box.addView(title(Tr.t("Достижения")));
        box.addView(a.menuNote(error == null ? Tr.t("Загружаю достижения из Steam…") : Tr.t("Не получилось: ") + error));
        if (error != null) asked = 0;  // opened again: tried again
        PadLook.rows(a, box);
    }

    private TextView title(String s) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(15);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setPadding(a.dp(8), a.dp(2), a.dp(8), a.dp(2));
        return t;
    }

    private ProgressBar bar(double part) {
        ProgressBar b = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        b.setMax(1000);
        b.setProgress((int) (part * 1000));
        b.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFF29A1F));
        return b;
    }

    private void fill(List<SteamAchievements.One> all, boolean expansion) {
        List<SteamAchievements.One> base = new java.util.ArrayList<>(), more = new java.util.ArrayList<>();
        for (SteamAchievements.One x : all) {
            (x.spaceAge ? more : base).add(x);
            expansion |= x.spaceAge && x.time != 0;  // reached once: shown without it too
        }
        box.addView(title(Tr.t("Достижения")));
        box.addView(a.menuNote(Tr.t("Из твоего аккаунта Steam.")));
        if (SteamUpdate.fromSteam(a.gameDir())) sending();
        part("Factorio", base);
        if (expansion && !more.isEmpty()) part("Space Age", more);
    }

    private void part(String name, List<SteamAchievements.One> all) {
        int got = 0;
        for (SteamAchievements.One x : all) if (x.time != 0) got++;
        box.addView(title(name + ": " + String.format(Tr.t("%d из %d"), got, all.size())), GameActivity.fullWidth(a.dp(8)));
        box.addView(bar(all.isEmpty() ? 0 : (double) got / all.size()), GameActivity.fullWidth(0));
        LinearLayout row = null;
        for (int i = 0; i < all.size(); i++) {
            if (i % ROW == 0) {
                row = new LinearLayout(a);
                row.setBaselineAligned(false);
                box.addView(row, GameActivity.fullWidth(a.dp(6)));
            }
            row.addView(cell(all.get(i)), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        for (int i = all.size(); i % ROW != 0; i++) row.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
    }

    private View cell(SteamAchievements.One x) {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.setPadding(a.dp(3), a.dp(3), a.dp(3), a.dp(3));
        ImageView p = new ImageView(a);
        c.addView(p, new LinearLayout.LayoutParams(a.dp(52), a.dp(52)));
        icon(p, x, x.time != 0);
        c.addView(small(x.name, 2), GameActivity.fullWidth(a.dp(3)));
        if (x.time == 0) {
            c.setAlpha(0.75f);
            if (x.all > 0 && x.have >= 0) {
                c.addView(small(counter(x), 1), GameActivity.fullWidth(0));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(6));
                lp.setMargins(a.dp(10), a.dp(2), a.dp(10), 0);
                c.addView(bar(SteamAchievements.done(x)), lp);
            }
        }
        c.setOnClickListener(v -> about(x));
        return c;
    }

    private TextView small(String s, int lines) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(11);
        t.setGravity(Gravity.CENTER);
        t.setMaxLines(lines);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return t;
    }

    private static String counter(SteamAchievements.One x) {
        NumberFormat n = NumberFormat.getIntegerInstance();
        return String.format(Tr.t("%s из %s"), n.format(Math.min(x.have, x.all)), n.format(x.all));
    }

    private void about(SteamAchievements.One x) {
        String s = x.text;
        if (x.time > 1) s += "\n\n" + Tr.t("Получено: ") + java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG).format(new java.util.Date(x.time * 1000));
        else if (x.all > 0 && x.have >= 0) s += "\n\n" + counter(x);
        s += "\n" + String.format(Locale.getDefault(), Tr.t("Есть у %.1f %% игроков."), x.share);
        new PadDialog(a, x.name).message(s.trim()).button("OK", null).show();
    }

    /** The game's own picture, see-through around the gear; else (no Space Age in the game) Steam's, on black: cut out. */
    private void icon(ImageView v, SteamAchievements.One x, boolean colour) {
        load.execute(() -> {
            boolean grey = !colour;
            File own = new File(a.gameDir(), "data/" + (x.spaceAge ? "space-age" : "base") + "/graphics/achievement/" + x.id + ".png");
            Bitmap b = x.id.matches("[a-z0-9-]+") && own.isFile() ? BitmapFactory.decodeFile(own.getPath()) : null;
            boolean game = b != null;
            if (!game) b = steams(grey ? x.grey : x.icon);
            Bitmap ready = b;
            if (ready != null) v.post(() -> {
                v.setImageBitmap(ready);
                if (!game || !grey) return;
                android.graphics.ColorMatrix m = new android.graphics.ColorMatrix();
                m.setSaturation(0);
                v.setColorFilter(new android.graphics.ColorMatrixColorFilter(m));
            });
        });
    }

    /** Steam's picture: the kept copy, else loaded; null without internet. */
    private Bitmap steams(String name) {
        if (!name.matches("[0-9a-f]{40}\\.jpg")) return null;
        File dir = new File(a.getCacheDir(), "achievements"), f = new File(dir, name);
        try {
            if (!f.isFile()) {
                byte[] b = QuickHttps.get(SteamAchievements.ICONS + name, 8000, 15000, 1 << 20);
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no folder");
                File t = File.createTempFile("icon", null, dir);
                Files.write(t.toPath(), b);
                Files.move(t.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            Bitmap b = BitmapFactory.decodeFile(f.getPath());
            if (b == null) {
                f.delete();
                return null;
            }
            int w = b.getWidth(), h = b.getHeight();
            int[] p = new int[w * h];
            b.getPixels(p, 0, w, 0, 0, w, h);
            cutOut(p, w, h);
            return Bitmap.createBitmap(p, w, h, Bitmap.Config.ARGB_8888);
        } catch (Exception e) {
            android.util.Log.w("FNative", "achievement icon: " + e);
            return null;
        }
    }

    /** The black that reaches the picture's edge becomes see-through; what borders on it, by its brightness. */
    private static void cutOut(int[] p, int w, int h) {
        boolean[] out = new boolean[p.length];
        java.util.ArrayDeque<Integer> next = new java.util.ArrayDeque<>();
        for (int i = 0; i < p.length; i++)
            if ((i % w == 0 || i % w == w - 1 || i < w || i >= p.length - w) && bright(p[i]) < BLACK) {
                out[i] = true;
                next.add(i);
            }
        while (!next.isEmpty())
            for (int k : around(next.poll(), w, h))
                if (k >= 0 && !out[k] && bright(p[k]) < BLACK) {
                    out[k] = true;
                    next.add(k);
                }
        for (int i = 0; i < p.length; i++) {
            if (out[i]) {
                p[i] = 0;
                continue;
            }
            for (int k : around(i, w, h))
                if (k >= 0 && out[k]) {
                    p[i] = Math.min(255, bright(p[i]) * 4) << 24 | p[i] & 0xffffff;
                    break;
                }
        }
    }

    private static final int BLACK = 26;

    private static int bright(int c) {
        return Math.max(c >> 16 & 255, Math.max(c >> 8 & 255, c & 255));
    }

    private static int[] around(int i, int w, int h) {
        return new int[] {i % w > 0 ? i - 1 : -1, i % w < w - 1 ? i + 1 : -1, i >= w ? i - w : -1, i < w * (h - 1) ? i + w : -1};
    }
}
