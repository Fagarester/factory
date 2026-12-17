package com.factorynative;

import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

/**
 * The "Тесты" screen (hold the app icon): logs, the benchmark and the lab run. An engineering screen, its texts are
 * Russian only (as the lab run's always were).
 *   Logs: check boxes of LogSettings, remembered in the launcher's preferences, used by every later start.
 *   Benchmark: the chosen save, 10 s warm-up, 60 s of samples, the game closes itself; bench-*.txt.
 *   Lab run: the save with each chosen renderer in turn, each in a fresh game process (the game ends itself after its
 *   measurement and the launcher comes back: onResume starts the next), a short pause between, several rounds in
 *   alternating order (the phone's heat does not favour one), then a summary against the base. State in the
 *   preferences ("labRun*"): it goes on after the launcher's process was gone.
 */
final class TestScreen {
    private final LauncherActivity act;
    private TextView status;
    private Button access;
    private final CheckBox[] logBoxes = new CheckBox[LogSettings.ITEMS.length];
    private TextView logInfo;
    private Spinner saves;
    private File[] saveFiles = new File[0];

    TestScreen(LauncherActivity act) {
        this.act = act;
    }

    private SharedPreferences prefs() {
        return act.prefs;
    }

    private int dp(int v) {
        return Math.round(v * act.getResources().getDisplayMetrics().density);
    }

    private TextView text(ViewGroup root, String s, int sp, boolean bold) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextSize(sp);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(t);
        return t;
    }

    private Button button(ViewGroup root, String s, View.OnClickListener l) {
        Button b = new Button(act);
        b.setText(s);
        b.setOnClickListener(l);
        root.addView(b);
        return b;
    }

    View build() {
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));
        access = button(root, Tr.t("Разрешить доступ к файлам"), v -> act.requestAccess(null));
        status = text(root, "", 14, false);
        addLogs(root);
        addBench(root);
        addLabRun(root);
        ScrollView scroll = new ScrollView(act);
        scroll.addView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    void status(String s) {
        if (status != null) status.setText(s);
    }

    void onResume() {
        check();
        if (act.hasAccess()) loadSaves();
        labResumed();  // a lab run goes on
    }

    void onDestroy() {
        handler.removeCallbacks(labNext);
    }

    /** Whether the game can start: true when it can; else the reason in the status line. */
    boolean check() {
        if (access != null) access.setVisibility(act.hasAccess() ? View.GONE : View.VISIBLE);
        StringBuilder sb = new StringBuilder("\n");
        boolean ok = true;
        if (!act.hasAccess()) {
            sb.append(Tr.t("Нет доступа к файлам: нажмите «Разрешить доступ к файлам».\n"));
            ok = false;
        }
        File bin = new File(act.gameDir(), "bin/arm64/factorio");
        File data = new File(act.gameDir(), "data");
        if (ok && !bin.canRead()) {
            sb.append(Tr.t("Не найден ")).append(bin).append('\n');
            ok = false;
        }
        if (ok && !data.isDirectory()) {
            sb.append(Tr.t("Не найдена папка ")).append(data).append('\n');
            ok = false;
        }
        status(ok ? "" : sb.toString());
        return ok;
    }

    // ---------------------------------------------------------------- logs
    private void addLogs(LinearLayout root) {
        text(root, "\nЖурналы", 18, true);
        text(root, "Отмеченное пишется при каждом запуске игры в " + BuildConfig.WORK_DIR + " (fnative.log и файлы,"
                + " названные у галочек). Выключено всё — не пишется ничего и ничего не замедляется. Журналы с пометкой"
                + " «много строк» или «замедляет» включайте только для поиска ошибки.", 13, false);
        int group = -1;
        for (int i = 0; i < LogSettings.ITEMS.length; i++) {
            LogSettings.Item it = LogSettings.ITEMS[i];
            if (it.group != group) {
                group = it.group;
                TextView g = text(root, LogSettings.GROUPS[group], 15, true);
                g.setPadding(0, dp(12), 0, dp(2));
            }
            CheckBox b = new CheckBox(act);
            b.setText(it.label + " — " + it.help);
            b.setTextSize(13);
            b.setChecked(LogSettings.on(prefs(), it));
            b.setOnCheckedChangeListener((v, on) -> {
                prefs().edit().putBoolean(it.key(), on).apply();
                showLogInfo();
            });
            logBoxes[i] = b;
            root.addView(b);
        }
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        button(row, "Весь Vulkan", v -> setLogs(LogSettings.G_VK, true));
        button(row, "Снять все", v -> setLogs(-1, false));
        button(row, "Удалить журналы", v -> deleteLogs());
        root.addView(row);
        logInfo = text(root, "", 13, false);
        showLogInfo();
    }

    /** Every box of a group (-1: all) on or off. "Весь Vulkan" leaves the heavy trace and the validation layer off. */
    private void setLogs(int group, boolean on) {
        for (int i = 0; i < LogSettings.ITEMS.length; i++) {
            LogSettings.Item it = LogSettings.ITEMS[i];
            if (group >= 0 && it.group != group) continue;
            boolean want = on && !it.id.equals("vktrace") && !it.id.equals("vkval");
            logBoxes[i].setChecked(want);
        }
    }

    private static final String[] LOG_FILES = {"fnative.log", "threads.log", "prof.log", "sys.log", "app.log", "exits.log",
            "anr.log", "logcat.txt", "logcat.txt.1"};

    private void deleteLogs() {
        int n = 0;
        for (String name : LOG_FILES) n += Dirs.work(name).delete() ? 1 : 0;
        showLogInfo();
        status("\nУдалено файлов журналов: " + n);
    }

    private void showLogInfo() {
        if (logInfo == null) return;
        long bytes = 0;
        int files = 0;
        for (String name : LOG_FILES) {
            File f = Dirs.work(name);
            if (f.isFile()) {
                bytes += f.length();
                files++;
            }
        }
        logInfo.setText(String.format(Locale.ROOT, "Включено: %d из %d. Сейчас на диске: %d файлов журналов, %.1f МБ.",
                LogSettings.countOn(prefs()), LogSettings.ITEMS.length, files, bytes / 1048576.0));
    }

    // ---------------------------------------------------------------- benchmark
    private void addBench(LinearLayout root) {
        text(root, "\nЗамер производительности", 18, true);
        text(root, Tr.t("\nЗамер производительности: игра загрузит сохранение, 10 с прогреет, 60 с запишет")
                + Tr.t(" FPS, UPS, ватты, ЦП и ГП, сама закроется. Итог — файл bench-*.txt в Download/FactorioNative.")
                + Tr.t(" Не трогайте экран во время замера."), 13, false);
        saves = new Spinner(act);
        root.addView(saves);
        button(root, Tr.t("Запустить замер"), v -> {
            File save = chosenSave();
            if (save == null) return;
            prefs().edit().putString("benchSave", save.getName()).apply();
            if (!check()) return;
            String stamp = stamp(), name = save.getName().replaceAll("\\.zip$", "");
            act.launchGame(new LauncherActivity.Measure(save, 60, Dirs.work("bench-" + name + "-" + stamp + ".txt"),
                    benchInfo(save, -1), -1));
        });
        addSceneBench(root);
    }

    // The main menu's scenes instead of a save (MenuScenes): chosen with boxes in two groups, N seconds each.
    private void addSceneBench(LinearLayout root) {
        text(root, "\nЗамер сцен меню", 16, true);
        text(root, "Игра запустится в главное меню и будет показывать только отмеченные сцены, каждую выбранное время;"
                + " замер запишет FPS, UPS, ватты, ЦП и ГП по каждой сцене и сам закроется. Первые 3 с каждой сцены"
                + " (её загрузка) не считаются. Сцены DLC — только с включённым Space Age.", 13, false);
        TextView secsText = text(root, "", 14, false);
        android.widget.SeekBar secs = new android.widget.SeekBar(act);
        secs.setMax(10);  // 10..60 s by 5
        secs.setProgress((prefs().getInt("sceneSecs", 20) - 10) / 5);
        Runnable secsShow = () -> secsText.setText("На сцену: " + (10 + secs.getProgress() * 5) + " с");
        secsShow.run();
        secs.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int v, boolean user) {
                secsShow.run();
                if (user) prefs().edit().putInt("sceneSecs", 10 + v * 5).apply();
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) {}
        });
        root.addView(secs);
        java.util.List<CheckBox> boxes = new java.util.ArrayList<>();
        java.util.List<String> ids = new java.util.ArrayList<>();
        String[][] groups = {MenuScenes.VANILLA, MenuScenes.DLC};
        String[] titles = {"Ванильные (базовая игра)", "DLC (Space Age, Elevated rails)"};
        for (int g = 0; g < 2; g++) {
            text(root, "\n" + titles[g], 15, true);
            java.util.List<CheckBox> mine = new java.util.ArrayList<>();
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            button(row, "Все", v -> { for (CheckBox b : mine) b.setChecked(true); });
            button(row, "Ни одной", v -> { for (CheckBox b : mine) b.setChecked(false); });
            root.addView(row);
            for (String id : groups[g]) {
                CheckBox b = new CheckBox(act);
                b.setText(MenuScenes.label(id));
                b.setChecked(prefs().getBoolean("scene_" + id, false));
                b.setOnCheckedChangeListener((x, on) -> prefs().edit().putBoolean("scene_" + id, on).apply());
                root.addView(b);
                mine.add(b);
                boxes.add(b);
                ids.add(id);
            }
        }
        button(root, "Запустить замер сцен", v -> {
            java.util.ArrayList<String> chosen = new java.util.ArrayList<>();
            for (int i = 0; i < boxes.size(); i++) if (boxes.get(i).isChecked()) chosen.add(ids.get(i));
            if (chosen.isEmpty()) {
                status("\nОтметьте хотя бы одну сцену.");
                return;
            }
            if (!check()) return;
            int each = 10 + secs.getProgress() * 5;
            try {
                MenuScenes.writeMod(act.gameDir(), chosen, each);
            } catch (java.io.IOException e) {
                status("\nНе удалось записать мод сцен: " + e);
                return;
            }
            int limit = chosen.size() * each * 3 + 60;  // the game picks the next scene itself: room for repeats
            act.launchGame(new LauncherActivity.Measure(null, limit, Dirs.work("bench-scenes-" + stamp() + ".txt"),
                    benchInfo(null, -1) + "\nСцены: " + String.join(", ", chosen), -1, chosen, each));
        });
    }

    private File chosenSave() {
        int i = saves.getSelectedItemPosition();
        if (i < 0 || i >= saveFiles.length) {
            status(Tr.t("\nНет сохранений в ") + new File(act.gameDir(), "saves"));
            return null;
        }
        return saveFiles[i];
    }

    private static String stamp() {
        return new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new java.util.Date());
    }

    /** The result file's heading: the save, the version and the settings of this start. */
    private String benchInfo(File save, int renderer) {
        SharedPreferences p = prefs();
        int r = act.renderer(renderer >= 0 ? new LauncherActivity.Measure(save, 0, null, null, renderer) : null);  // save may be null
        String logs = LogSettings.nativeCategories(p);
        return (save != null ? Tr.t("Сохранение: ") + save.getName() : "Главное меню: сцены")
                + Tr.t("\nВерсия: ") + act.appVersion()
                + Tr.t("\nНастройки: экран ") + p.getInt("outputScale", 100) + Tr.t("%, апскейл ")
                + (p.getBoolean("upscaleOn", false) ? p.getInt("renderScale", 75) + "% "
                        + ("bilinear".equals(p.getString("upscaler", "gsr")) ? "bilinear" : "GSR") : Tr.t("выкл"))
                + ", ANGLE " + (r == LauncherActivity.RENDER_ANGLE ? Tr.t("вкл") : Tr.t("выкл"))
                + ", mimalloc " + (p.getBoolean("mimallocOn", true) ? Tr.t("вкл") : Tr.t("выкл"))
                + Tr.t(", рендер ") + (r == LauncherActivity.RENDER_VULKAN ? "Vulkan (nvk)" : "OpenGL ES")
                + (logs.isEmpty() ? "" : ", журналы " + logs)
                + Tr.t("\nПеременные: ") + String.join(" ", act.activeEnv());
    }

    /** Fills the save list, newest first. */
    private void loadSaves() {
        File[] files = new File(act.gameDir(), "saves").listFiles((d, n) -> n.endsWith(".zip"));
        if (files == null) files = new File[0];
        java.util.Arrays.sort(files, (x, y) -> Long.compare(y.lastModified(), x.lastModified()));
        saveFiles = files;
        String[] names = new String[files.length];
        int selected = 0;
        String last = prefs().getString("benchSave", "");
        for (int i = 0; i < files.length; i++) {
            names[i] = files[i].getName();
            if (names[i].equals(last)) selected = i;
        }
        android.widget.ArrayAdapter<String> a = new android.widget.ArrayAdapter<>(act, android.R.layout.simple_spinner_dropdown_item, names);
        saves.setAdapter(a);
        if (files.length > 0) saves.setSelection(selected);
    }

    // ---------------------------------------------------------------- lab run
    // The renderers to compare, chosen with check boxes (a bit mask in "labRunCfgs"); the first chosen is the base of
    // the summary. The other settings stay as set in the gear menu. File names keep these numbers.
    private static final String[] LAB_CFG_NAMES = {"OpenGL ES", "OpenGL ES (ANGLE)", "Vulkan"};
    private static final int[] LAB_RENDERER = {LauncherActivity.RENDER_GLES, LauncherActivity.RENDER_ANGLE,
            LauncherActivity.RENDER_VULKAN};
    private static final int LAB_COOL_S = 1;  // the pause between steps (was 30 s for cooling; the user's choice, 2026-11-25)
    private static final int DEFAULT_MASK = 1 | 1 << 2;
    private final CheckBox[] labBoxes = new CheckBox[LAB_CFG_NAMES.length];
    private Spinner labRounds;
    private TextView labStatus;
    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable labNext = this::labStep;

    private void addLabRun(LinearLayout root) {
        text(root, "\nЛабораторный прогон", 18, true);
        text(root, "Выбранное сохранение по очереди с каждым отмеченным рендером, каждый раз игра"
                + " запускается заново; пауза " + LAB_COOL_S + " с; круги в чередующемся порядке. Первый отмеченный — база"
                + " сравнения. Итог — " + BuildConfig.WORK_DIR + "/lab-*/summary.txt. Телефон не на зарядке (ватты по батарее),"
                + " экран не трогать.", 13, false);
        int mask = prefs().getInt("labRunCfgs", DEFAULT_MASK);
        for (int c = 0; c < LAB_CFG_NAMES.length; c++) {
            labBoxes[c] = new CheckBox(act);
            labBoxes[c].setText(LAB_CFG_NAMES[c]);
            labBoxes[c].setChecked((mask & 1 << c) != 0);
            root.addView(labBoxes[c]);
        }
        LinearLayout row = new LinearLayout(act);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        text(row, "Кругов: ", 14, false);
        labRounds = new Spinner(act);
        android.widget.ArrayAdapter<String> a = new android.widget.ArrayAdapter<>(act, android.R.layout.simple_spinner_item,
                new String[] {"1", "2", "3", "4"});
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        labRounds.setAdapter(a);
        labRounds.setSelection(Math.max(0, Math.min(3, prefs().getInt("labRunRounds", 2) - 1)));
        row.addView(labRounds);
        root.addView(row);
        button(root, "Лабораторный прогон", v -> labStart());
        button(root, "Остановить прогон", v -> labStop("Прогон остановлен."));
        labStatus = text(root, "", 13, false);
        labShowState();
    }

    /** The configurations of the run (indexes into LAB_CFG_NAMES), in order. */
    private int[] labCfgs() {
        int mask = prefs().getInt("labRunCfgs", DEFAULT_MASK), n = Integer.bitCount(mask), k = 0;
        int[] c = new int[n];
        for (int i = 0; i < LAB_CFG_NAMES.length; i++)
            if ((mask & 1 << i) != 0) c[k++] = i;
        return c;
    }

    private int labTotal() {
        return prefs().getInt("labRunRounds", 2) * labCfgs().length;
    }

    /** The configuration of step [s]: rounds alternate forward and backward. */
    private int labCfgOf(int s) {
        int[] c = labCfgs();
        int round = s / c.length, pos = s % c.length;
        return c[round % 2 == 0 ? pos : c.length - 1 - pos];
    }

    private File labDir() {
        return Dirs.work("lab-" + prefs().getString("labRunStamp", "x"));
    }

    private File labStepFile(int s) {
        return new File(labDir(), String.format(Locale.ROOT, "r%d-%d.txt", s / labCfgs().length + 1, labCfgOf(s)));
    }

    private void labStart() {
        File save = chosenSave();
        if (save == null) return;
        int mask = 0;
        for (int c = 0; c < labBoxes.length; c++)
            if (labBoxes[c].isChecked()) mask |= 1 << c;
        if (mask == 0) {
            labStatus.setText("Отметьте хотя бы один рендер.");
            return;
        }
        prefs().edit().putInt("labRunCfgs", mask).putString("benchSave", save.getName()).putString("labRunSave", save.getName())
                .putString("labRunStamp", stamp()).putInt("labRunRounds", labRounds.getSelectedItemPosition() + 1)
                .putInt("labRunStep", 0).putBoolean("labRunActive", true).apply();
        labDir().mkdirs();
        labStep();
    }

    private void labStop(String why) {
        handler.removeCallbacks(labNext);
        prefs().edit().putBoolean("labRunActive", false).apply();
        act.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (labStatus != null) labStatus.setText(why);
    }

    /** Starts the current step's game. */
    private void labStep() {
        if (!prefs().getBoolean("labRunActive", false)) return;
        int s = prefs().getInt("labRunStep", 0);
        File save = new File(new File(act.gameDir(), "saves"), prefs().getString("labRunSave", ""));
        if (!save.isFile()) {
            labStop("Прогон остановлен: нет сохранения " + save);
            return;
        }
        if (!check()) {
            labStop("Прогон остановлен: игра не запускается (см. выше).");
            return;
        }
        act.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);  // the pause must not sleep
        prefs().edit().putLong("labRunLaunched", System.currentTimeMillis()).apply();
        int renderer = LAB_RENDERER[labCfgOf(s)];
        act.launchGame(new LauncherActivity.Measure(save, 60, labStepFile(s), benchInfo(save, renderer), renderer));
    }

    /** Back from a step's game (onResume): its result, then the pause and the next step, or the summary. */
    private void labResumed() {
        if (!prefs().getBoolean("labRunActive", false)) return;
        long launched = prefs().getLong("labRunLaunched", 0);
        if (System.currentTimeMillis() - launched < 5000) return;  // the game is only starting
        int s = prefs().getInt("labRunStep", 0);
        if (!labStepFile(s).isFile()) {
            labStop("Прогон прерван: замер " + (s + 1) + " из " + labTotal() + " не записан (игра закрыта раньше?). Готовые — в " + labDir());
            labSummary(true);
            return;
        }
        s++;
        prefs().edit().putInt("labRunStep", s).apply();
        if (s >= labTotal()) {
            labStop("Прогон закончен.");
            labSummary(false);
            return;
        }
        labShowState();
        handler.removeCallbacks(labNext);
        handler.postDelayed(labNext, LAB_COOL_S * 1000L);
    }

    private void labShowState() {
        if (labStatus == null || !prefs().getBoolean("labRunActive", false)) return;
        int s = prefs().getInt("labRunStep", 0);
        labStatus.setText(String.format(Locale.ROOT, "Прогон: шаг %d из %d (%s, круг %d), пауза %d с перед ним…",
                s + 1, labTotal(), LAB_CFG_NAMES[labCfgOf(s)], s / labCfgs().length + 1, LAB_COOL_S));
    }

    /** {fps, ups, watts, cpu %, gpu %, update thread CPU ms per tick, game CPU ms per tick} from a step's "#lab" line, or null. */
    private static float[] labResult(File f) {
        try {
            for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                if (!line.startsWith("#lab ")) continue;
                float[] v = new float[7];
                String[] keys = {"fps", "ups", "w", "cpu", "gpu", "tickms", "gamems"};
                for (String part : line.substring(5).trim().split(" ")) {
                    int eq = part.indexOf('=');
                    if (eq < 0) continue;
                    for (int k = 0; k < keys.length; k++)
                        if (part.substring(0, eq).equals(keys[k])) v[k] = Float.parseFloat(part.substring(eq + 1));
                }
                return v;
            }
        } catch (Exception ignored) {
            // no result
        }
        return null;
    }

    /** summary.txt: each configuration's mean over the rounds, its spread, and the difference to the base. */
    private void labSummary(boolean partial) {
        int rounds = prefs().getInt("labRunRounds", 2), n = LAB_CFG_NAMES.length, base = labCfgs()[0];
        int[] cfgs = labCfgs();
        float[][] sum = new float[n][7], min = new float[n][7], max = new float[n][7];
        int[] count = new int[n];
        int[][] got = new int[n][7];  // values per metric: -1 = not measured (watts on the charger, GPU load) is left out
        for (int s = 0; s < rounds * cfgs.length; s++) {
            float[] v = labResult(labStepFile(s));
            if (v == null) continue;
            int c = labCfgOf(s);
            for (int k = 0; k < 7; k++) {
                if (v[k] < 0) continue;
                sum[c][k] += v[k];
                min[c][k] = got[c][k] == 0 ? v[k] : Math.min(min[c][k], v[k]);
                max[c][k] = got[c][k] == 0 ? v[k] : Math.max(max[c][k], v[k]);
                got[c][k]++;
            }
            count[c]++;
        }
        for (int c = 0; c < n; c++)
            for (int k = 0; k < 7; k++)
                if (got[c][k] > 0) sum[c][k] /= got[c][k];  // sum = mean from here on
                else sum[c][k] = -1;
        Locale L = Locale.ROOT;
        StringBuilder r = new StringBuilder();
        r.append(String.format(L, "FNative — лабораторный прогон %s%s\nСохранение: %s, кругов %d, замер 60 с после 10 с прогрева, пауза %d с\n",
                prefs().getString("labRunStamp", ""), partial ? " (прерван, неполный)" : "", prefs().getString("labRunSave", ""), rounds, LAB_COOL_S));
        r.append(String.format(L, "Устройство: %s %s, Android %s\n\n", android.os.Build.MANUFACTURER, android.os.Build.MODEL,
                android.os.Build.VERSION.RELEASE));
        r.append("Конфигурация                   | замеров |  UPS (мин–макс)      ΔUPS  |  FPS   |  Ватты (мин–макс)    ΔВт  | ЦП % |"
                + " шаг, мс ЦП (мин–макс)  Δшаг  | игра, мс ЦП на шаг\n");
        float baseUps = sum[base][1], baseW = sum[base][2], baseTick = sum[base][5];
        StringBuilder notes = new StringBuilder();
        for (int c : cfgs) {
            if (count[c] == 0) {
                r.append(String.format(L, "%-30s |    0    |  —\n", LAB_CFG_NAMES[c]));
                continue;
            }
            float ups = sum[c][1], w = sum[c][2], tick = sum[c][5];
            String watts = w < 0 ? "   —  (на зарядке)          " : String.format(L, "%5.2f (%4.2f–%4.2f) %+6.1f%%", w, min[c][2], max[c][2],
                    baseW > 0 ? (w / baseW - 1) * 100 : 0);
            r.append(String.format(L, "%-30s |    %d    | %5.1f (%4.1f–%4.1f) %+6.1f%% | %5.1f  | %s | %4.0f |"
                            + " %5.2f (%5.2f–%5.2f) %+6.1f%% | %6.2f\n",
                    LAB_CFG_NAMES[c], count[c], ups, min[c][1], max[c][1], baseUps > 0 ? (ups / baseUps - 1) * 100 : 0,
                    sum[c][0], watts, sum[c][3], tick, min[c][5], max[c][5], baseTick > 0 ? (tick / baseTick - 1) * 100 : 0, sum[c][6]));
            if (got[c][2] > 0 && got[c][2] < count[c])
                notes.append(String.format(L, "%s: ватты по %d из %d замеров (остальные — на зарядке).\n", LAB_CFG_NAMES[c], got[c][2], count[c]));
        }
        if (notes.length() > 0) r.append("\n").append(notes);
        r.append("\nΔ — от базы. Разница меньше разброса (мин–макс) — скорее шум, чем эффект.\n"
                + "Шаг — время ЦП потока симуляции на один шаг игры (меньше — дешевле; видно и при 60 UPS); игра — ЦП всех потоков на шаг.\n");
        File out = new File(labDir(), "summary.txt");
        try (java.io.FileOutputStream f = new java.io.FileOutputStream(out)) {
            f.write(r.toString().getBytes(StandardCharsets.UTF_8));
            if (labStatus != null) labStatus.setText(labStatus.getText() + "\nИтог: " + out + "\n\n" + r);
        } catch (IOException e) {
            if (labStatus != null) labStatus.setText(labStatus.getText() + "\nИтог не записан: " + e);
        }
    }
}
