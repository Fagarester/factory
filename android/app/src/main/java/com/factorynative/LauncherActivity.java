package com.factorynative;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Environment;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * The app's entry. A tap on the icon starts the game at once; the first time (no game known yet) the game is
 * searched for, and if it is not found the "where is the game" screen opens (FirstRun). Holding the app icon offers
 * "Тесты" (TestScreen: logs, the benchmark, the lab run); the settings are in the game's gear menu.
 */
public class LauncherActivity extends Activity {
    static final String EXTRA_OPEN_SETTINGS = "open_settings";
    // from the game after its own update (GameActivity.restartTick): start it again once its process has ended
    static final String EXTRA_RESTART_GAME = "restart_game";
    static final String EXTRA_STEAM_VERSION = "steam_version";  // the game: this version from Steam over it
    static final String EXTRA_STEAM_SPACE_AGE = "steam_space_age";  // with it: with Space Age or without (as it is)
    /** The Vulkan driver chosen in the game's menu, handed over by its restart (VkDrivers: id, "" the system's). */
    static final String EXTRA_VK_DRIVER = "vk_driver";
    // from the game's gear menu: move the game folder "internal" (the app's storage) or "shared" (Download), then start it
    static final String EXTRA_MOVE_GAME = "move_game";
    static final String DEFAULT_PATH = "/storage/emulated/0/Download/factorio";
    private static final int REQ_ACCESS = 1;
    SharedPreferences prefs;
    private TestScreen tests;  // the "Тесты" shortcut's screen, or null
    private FirstRun firstRun;
    private Runnable afterAccess;
    private boolean accessAsked;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Tr.init(this);  // the app's texts in the phone's language
        prefs = launcherPrefs();
        GameSource.init(getFilesDir());
        publishTestsShortcut();
        if (getIntent().getBooleanExtra(EXTRA_OPEN_SETTINGS, false)) {
            // the theme is full screen (for the start); the test screen keeps the status bar
            getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
            tests = new TestScreen(this);
            setContentView(tests.build());
            return;
        }
        // a move of the game folder: asked from the game, or one cut off before (it goes on first)
        String moveTo = getIntent().getStringExtra(EXTRA_MOVE_GAME);
        if (hasAccess() && (moveTo != null || GameMover.pending(this) != null)) {
            moveScreen();
            whenGameGone(System.currentTimeMillis(), () -> startMove(moveTo));
            return;
        }
        if (getIntent().getBooleanExtra(EXTRA_RESTART_GAME, false) && hasAccess() && GameSource.isGameFolder(gameDir())) {
            View cover = new View(this);
            cover.setBackgroundResource(R.drawable.loading_background);
            setContentView(cover);
            whenGameGone(System.currentTimeMillis(), () -> {
                launchGame(null);
                finish();
            });
            return;
        }
        // the test build over adb (no taps): `am start -n com.factorynative/.LauncherActivity --es load_save "<name>"
        // [--ei bench_seconds N]` loads that save of the game's saves folder (a measurement of N seconds: the test
        // screen's benchmark, its file in the work folder)
        String loadSave = BuildConfig.DEBUG ? getIntent().getStringExtra("load_save") : null;
        if (loadSave != null && hasAccess() && GameSource.isGameFolder(gameDir())) {
            File save = new File(gameDir(), "saves/" + (loadSave.endsWith(".zip") ? loadSave : loadSave + ".zip"));
            int secs = getIntent().getIntExtra("bench_seconds", 0);
            String stamp = new java.text.SimpleDateFormat("MMdd-HHmmss", java.util.Locale.ROOT).format(new java.util.Date());
            if (save.isFile()) {
                launchGame(new Measure(save, secs, Dirs.work("bench-adb-" + stamp + ".txt"), "adb: " + save.getName(), -1));
                finish();
                return;
            }
        }
        if (hasAccess() && GameSource.isGameFolder(gameDir())) {  // a version from Steam: asked for in the game, or cut short
            String version = getIntent().getStringExtra(EXTRA_STEAM_VERSION);
            try {
                SteamUpdate.finish(gameDir());
            } catch (IOException e) {
                android.widget.Toast.makeText(this, Tr.t("Обновление не удалось поставить: ") + e.getMessage(), android.widget.Toast.LENGTH_LONG).show();
            }
            if (version != null) {
                View cover = new View(this);
                cover.setBackgroundResource(R.drawable.loading_background);
                setContentView(cover);
                Runnable go = () -> play(false);
                whenGameGone(System.currentTimeMillis(), () -> new SteamSetup(this, dir -> go.run(), go).update(gameDir(), version, getIntent().getBooleanExtra(EXTRA_STEAM_SPACE_AGE, SteamUpdate.spaceAge(gameDir()))));
                return;
            }
        }
        // a normal start: the game known and in place starts right away, nothing of this screen shows — the first
        // time with the resolution never set, after the GPU test (GpuBench; the debug build: extra "gpu_bench" too)
        if (hasAccess() && GameSource.isGameFolder(gameDir())) {
            if (VkGuard.crashedLoading(this)) {
                setContentView(VkGuard.question(this, gameDir(), () -> {
                    prefs.edit().putBoolean("vulkan", false).commit();
                    launchGame(null);
                    finish();
                }, () -> {
                    launchGame(null);
                    finish();
                }));
                hideSystemBars();
                return;
            }
            play(BuildConfig.DEBUG && getIntent().getBooleanExtra("gpu_bench", false));
            return;
        }
        // the logo for the screens below: from the app's files, or downloading while the questions are on screen
        new Thread(GameSource::downloadLogo, "fnative-logo").start();
        View cover = new View(this);
        cover.setBackgroundResource(R.drawable.loading_background);
        setContentView(cover);
        hideSystemBars();  // after setContentView: before it the window has no decor (v0.49 crashed here)
        firstRun = new FirstRun(this);
        if (hasAccess()) firstRun.start();
        else requestAccess(() -> firstRun.start());  // refused: the screen asks again on a choice
    }

    /** The game, after the GPU test when that was never made (or test: made again). */
    private void play(boolean test) {
        if ((test || GpuBench.needed(prefs)) && GpuBench.possible(gameDir())) {
            gpuBench();
            return;
        }
        launchGame(null);
        finish();
    }

    private GpuBench bench;

    /** The GPU test on screen (landscape, as the game), its settings saved, then the game. */
    private void gpuBench() {
        setRequestedOrientation(GameActivity.DEFAULT_ORIENTATION);  // as the game's default: keys on top
        bench = new GpuBench(this, gameDir(), r -> {
            GpuBench.apply(prefs, r);
            launchGame(null);
            finish();
        });
        setContentView(bench.view());
        hideSystemBars();
    }

    /** Waits (up to 5 s) for the game's process to end (after its update, before a move), then `then`. */
    private void whenGameGone(long since, Runnable then) {
        boolean alive = false;
        android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
        java.util.List<android.app.ActivityManager.RunningAppProcessInfo> list = am != null ? am.getRunningAppProcesses() : null;
        if (list != null)
            for (android.app.ActivityManager.RunningAppProcessInfo p : list) alive |= p.processName.equals(getPackageName() + ":game");
        if (alive && System.currentTimeMillis() - since < 5000) {
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> whenGameGone(since, then), 200);
            return;
        }
        then.run();
    }

    // ---- moving the game folder (GameMover): a screen with progress, then the game from its new place

    private TextView moveWhere, movePercent, moveFile, moveText;
    private android.widget.ProgressBar moveBar;
    private LinearLayout moveBox;

    /** Multi-process: the game's "Графика" page (another process) writes the resolution settings here too. */
    @SuppressWarnings("deprecation")
    private android.content.SharedPreferences launcherPrefs() {
        return getSharedPreferences("launcher", MODE_MULTI_PROCESS);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** The move's screen, in the look of the first start (FirstRun): dark glow, logo, orange title and bar. */
    private void moveScreen() {
        moveBox = new LinearLayout(this);
        moveBox.setOrientation(LinearLayout.VERTICAL);
        moveBox.setGravity(android.view.Gravity.CENTER);
        moveBox.setBackgroundResource(R.drawable.loading_background);
        moveBox.setPadding(dp(48), dp(16), dp(48), dp(16));
        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        android.graphics.Bitmap known = GameSource.downloadedLogo();
        if (known != null) logo.setImageBitmap(known);
        else new Thread(() -> {
            android.graphics.Bitmap web = GameSource.downloadLogo();
            if (web != null) runOnUiThread(() -> logo.setImageBitmap(web));
        }, "fnative-logo").start();
        moveBox.addView(logo, new LinearLayout.LayoutParams(dp(300), dp(50)));
        TextView title = moveLine(20, 0xFFF29A1F);
        title.setText(Tr.t("Перенос игры"));
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setPadding(0, dp(18), 0, dp(4));
        moveWhere = moveLine(15, 0xFFFFE6C0);
        moveWhere.setPadding(0, 0, 0, dp(12));
        moveBar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        moveBar.setMax(1000);
        moveBar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFF29A1F));
        moveBox.addView(moveBar, new LinearLayout.LayoutParams(dp(420), LinearLayout.LayoutParams.WRAP_CONTENT));
        movePercent = moveLine(13, 0xFFB8B0A8);
        moveFile = moveLine(11, 0xFF8A8278);
        moveFile.setSingleLine();
        moveFile.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        moveText = moveLine(13, 0xFFFFB050);
        moveText.setPadding(0, dp(14), 0, 0);
        moveText.setText(Tr.t("Жду закрытия игры…"));
        setContentView(moveBox);
    }

    private TextView moveLine(int sp, int color) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(android.view.Gravity.CENTER);
        moveBox.addView(t, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return t;
    }

    private String placeName(File dir) {
        return GameMover.isInternal(this, dir) ? Tr.t("внутренняя память") : Tr.t("общая память (Download)");
    }

    private void startMove(String where) {
        File[] pend = GameMover.pending(this);
        File from, to;
        if (pend != null) {
            from = pend[0];
            to = pend[1];
        } else {
            from = gameDir();
            if (!GameSource.isGameFolder(from)) {
                moveFailed(Tr.t("Игра не найдена: ") + from, false);
                return;
            }
            boolean internal = "internal".equals(where);
            if (internal == GameMover.isInternal(this, from)) {
                launchGame(null);  // already there
                finish();
                return;
            }
            to = internal ? GameMover.internalDir(this) : GameMover.sharedTarget();
            String space = GameMover.spaceProblem(from, to);
            if (space != null) {
                moveFailed(Tr.t("Перенос не начат: ") + space, true);
                return;
            }
            try {
                GameMover.begin(this, from, to);
            } catch (IOException e) {
                moveFailed(Tr.t("Перенос не начат: ") + e.getMessage(), true);
                return;
            }
        }
        File src = from, dst = to;
        moveWhere.setText(placeName(src) + "  →  " + placeName(dst));
        moveText.setText(Tr.t("Не закрывайте приложение. Если перенос прервётся, он продолжится при следующем запуске."));
        long start = System.currentTimeMillis();
        new Thread(() -> {
            try {
                GameMover.run(this, src, dst, (done, total, file) -> runOnUiThread(() -> {
                    int permille = total > 0 ? (int) (done * 1000 / total) : 0;
                    moveBar.setProgress(permille);
                    double s = Math.max(0.1, (System.currentTimeMillis() - start) / 1000.0);
                    movePercent.setText(String.format(java.util.Locale.ROOT, Tr.t("%d %% · %.2f из %.2f ГБ · %.0f МБ/с"),
                            permille / 10, done / 1073741824.0, total / 1073741824.0, done / 1048576.0 / s));
                    moveFile.setText(file);
                }));
                runOnUiThread(() -> {
                    prefs.edit().putString("gamePath", dst.getAbsolutePath()).apply();
                    android.widget.Toast.makeText(this, Tr.t("Игра перенесена: ") + dst, android.widget.Toast.LENGTH_LONG).show();
                    launchGame(null);
                    finish();
                });
            } catch (Exception e) {
                runOnUiThread(() -> moveFailed(Tr.t("Перенос прервался: ") + e.getMessage()
                        + Tr.t("\nОн продолжится при следующем запуске приложения (или нажми «Повторить»)."), false));
            }
        }, "fnative-move").start();
    }

    /** A choice in the look of the first start's cards. */
    private TextView moveButton(String text, View.OnClickListener l) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextSize(16);
        b.setTextColor(0xFFFFFFFF);
        b.setGravity(android.view.Gravity.CENTER);
        b.setBackgroundResource(R.drawable.source_card);
        b.setPadding(dp(24), dp(12), dp(24), dp(12));
        b.setClickable(true);
        b.setOnClickListener(l);
        return b;
    }

    private void moveFailed(String why, boolean canPlay) {
        moveText.setText(why);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER);
        row.setPadding(0, dp(16), 0, 0);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bl.setMargins(dp(8), 0, dp(8), 0);
        row.addView(moveButton(Tr.t("Повторить"), v -> {
            moveBox.removeView(row);
            startMove(getIntent().getStringExtra(EXTRA_MOVE_GAME));
        }), bl);
        if (canPlay)  // nothing moved yet: the game is whole where it was
            row.addView(moveButton(Tr.t("Запустить игру"), v -> {
                launchGame(null);
                finish();
            }), bl);
        moveBox.addView(row);
    }

    /** First start screens: the whole screen, no status or navigation bar (a swipe from the edge shows them for a while). */
    private void hideSystemBars() {
        getWindow().getDecorView();  // makes the decor: the insets controller is null without it
        getWindow().getAttributes().layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            android.view.WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(android.view.WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // back from a picker, a dialog or Android's settings page: full screen again
        if (hasFocus && tests == null) hideSystemBars();
    }

    // Long press on the app icon -> "Тесты". A dynamic shortcut: it uses the real package name at run time.
    private void publishTestsShortcut() {
        try {
            android.content.pm.ShortcutManager sm = getSystemService(android.content.pm.ShortcutManager.class);
            if (sm == null) return;
            Intent intent = new Intent(this, LauncherActivity.class)
                    .setAction(Intent.ACTION_VIEW)
                    .putExtra(EXTRA_OPEN_SETTINGS, true);
            android.content.pm.ShortcutInfo shortcut = new android.content.pm.ShortcutInfo.Builder(this, "settings")
                    .setShortLabel(getString(R.string.tests))
                    .setLongLabel(getString(R.string.tests))
                    .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_settings))
                    .setIntent(intent)
                    .build();
            sm.setDynamicShortcuts(java.util.Collections.singletonList(shortcut));
        } catch (Exception ignored) {
            // no shortcut: the test screen is not reachable, the game still is
        }
    }

    /** The game found or chosen (FirstRun): remembered, hidden from the gallery, started; this screen closes. */
    void useGame(File dir) {
        prefs.edit().putString("gamePath", dir.getAbsolutePath()).commit();  // the Steam service reads it too
        firstRun = null;
        play(false);
    }

    /** For the screens of FirstRun and SteamSetup: no status and navigation bars; the screen on. */
    void fullScreen() {
        hideSystemBars();
    }

    void keepOn(boolean on) {
        if (on) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override
    public void onBackPressed() {
        if (firstRun != null && firstRun.busy) return;  // unpacking / downloading: the files would stay half-written
        super.onBackPressed();
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        if (firstRun != null) firstRun.onPicked(code, data.getData());
    }

    @Override
    protected void onResume() {
        super.onResume();
        // back from Android's "all files access" page: go on (allowed or not)
        if (accessAsked) {
            accessAsked = false;
            afterAccessAnswer();
        }
        // the game's "Графика" page (another process) may have changed settings: read them again
        prefs = launcherPrefs();
        if (tests != null) tests.onResume();
        if (bench != null) bench.resume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (bench != null) bench.pause();
    }

    @Override
    protected void onDestroy() {
        if (tests != null) tests.onDestroy();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code == REQ_ACCESS) afterAccessAnswer();
    }

    private void afterAccessAnswer() {
        if (tests != null) tests.check();
        Runnable then = afterAccess;
        afterAccess = null;
        if (then == null) return;
        if (hasAccess() || firstRun == null) then.run();
        else firstRun.showSource();  // refused: the choices, which ask again
    }

    /**
     * One question, "access to files": our note, then Android's "all files access" page with its one switch
     * (the old storage permission is split by Android 13+ into photos/videos and music/audio questions).
     * Afterwards [then] runs (also when refused). Without that page (rare): the old permission.
     */
    void requestAccess(Runnable then) {
        afterAccess = then;
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.storage_permission_title)
                .setMessage(R.string.storage_permission_needed)
                .setCancelable(false)
                .setNegativeButton(R.string.cancel, (d, w) -> afterAccessAnswer())
                .setPositiveButton(R.string.storage_permission_allow, (d, w) -> {
                    try {
                        if (android.os.Build.VERSION.SDK_INT < 30) throw new IllegalStateException("Android 10: no such page");
                        startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                android.net.Uri.fromParts("package", getPackageName(), null)));
                        accessAsked = true;
                    } catch (Exception e) {
                        requestPermissions(new String[] {Manifest.permission.READ_EXTERNAL_STORAGE,
                                Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_ACCESS);
                    }
                })
                .show();
    }

    /** All files access, or the old storage permission (given to earlier versions: still enough). */
    boolean hasAccess() {
        return (android.os.Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager())
                || checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    /** The game folder in the preferences (FirstRun or the game's location move put it there). */
    File gameDir() {
        return new File(prefs.getString("gamePath", DEFAULT_PATH));
    }

    // ---- starting the game

    /** What a test (TestScreen) changes for one start: the save to measure and where its result goes. */
    static final class Measure {
        final File save, out;
        final int seconds;
        final String info;     // the result file's heading
        final int renderer;    // RENDER_* of this start (a lab run's step), or -1: the gear menu's choice

        Measure(File save, int seconds, File out, String info, int renderer) {
            this.save = save;
            this.seconds = seconds;
            this.out = out;
            this.info = info;
            this.renderer = renderer;
        }
    }

    static final int RENDER_GLES = 0, RENDER_ANGLE = 1, RENDER_VULKAN = 2;

    /** The renderer of a start: a test's choice, else the gear menu's (ANGLE only with OpenGL ES). */
    int renderer(Measure m) {
        if (m != null && m.renderer >= 0) return m.renderer;
        if (prefs.getBoolean("vulkan", false)) return RENDER_VULKAN;
        return prefs.getBoolean("angle", false) ? RENDER_ANGLE : RENDER_GLES;
    }

    /** Settings for the game process, as "--fn-env KEY=VALUE" arguments (from the preferences). */
    private List<String> settingArgs(Measure m) {
        List<String> env = new ArrayList<>();
        int r = renderer(m);
        env.add("FN_ANGLE=" + (r == RENDER_ANGLE ? "1" : "0"));
        // mimalloc unless switched off in the gear menu ("Производительность"); with its freed memory returned at once
        // (loader/alloc.c purge_delay 0) the main menu takes 1.07 GB instead of 3.8 GB, ~1 % slower than before
        env.add("FN_MALLOC=" + (prefs.getBoolean("mimallocOn", true) ? "mimalloc" : "system"));
        // 4 sound pieces of 20 ms buffered instead of 2 (patches/sdl3-android-audio-pieces.patch): no stutter on a slow
        // CPU. (The freezes of 0.419-0.426 were the x5 sounds with the halved rate, not this.)
        if (prefs.getBoolean("smoothAudio", true)) env.add("FN_AUDIO_PIECES=4");
        env.add("FN_SOUND_BITS=" + prefs.getInt("soundBits", 16));  // the decoded sounds (loader/sound.c)
        env.add("FN_RENDERER=" + (r == RENDER_VULKAN ? "nvk" : "gles"));  // one Vulkan renderer: nvk
        int astc = astcMode(r);  // the sprite atlases as ASTC 8x8 (libfnsdl tex/astc.c), all of them
        if (astc > 0) env.add("FN_ASTC=8x8");
        if (astc > 0) env.add("FN_ATLAS_CACHE=" + atlasCacheFile().getAbsolutePath());  // Vulkan without ASTC drops it
        AstcDiag.launch(env, atlasCacheFile());  // the diagnostic build: its round (AstcDiag)
        if (r == RENDER_VULKAN) {  // a custom Vulkan driver (Adreno), if chosen
            env.addAll(VkDrivers.env(this, prefs, getIntent().getStringExtra(EXTRA_VK_DRIVER)));
        }
        env.add("FN_PROF_DIR=" + Dirs.work().getAbsolutePath());  // the profiler's files, nvk's caches
        env.add("FN_WRITE_DIR=" + gameDir().getAbsolutePath());  // the player's key to factorio.com: not in the shared storage
        env.add("FN_PRIVATE_DIR=" + FactorioLogin.own(this).getAbsolutePath());  // (loader/private.c)
        env.add("FN_ETC2_DIRECT_STATUS=" + etc2DirectStatus().getAbsolutePath());
        env.add("FN_ETC2_DIRECT_KEY=" + gameKey());
        if (prefs.getBoolean("upscaleOn", false)) {
            env.add("FN_RENDER_SCALE=" + (prefs.getInt("renderScale", 75) / 100f));
            env.add("FN_UPSCALER=" + ("bilinear".equals(prefs.getString("upscaler", "gsr")) ? "bilinear" : "gsr"));
        } else {
            env.add("FN_RENDER_SCALE=1");
        }
        // the logs of the test screen (all off by default)
        env.add("FN_LOG=" + LogSettings.nativeCategories(prefs));
        env.addAll(LogSettings.profilerEnv(prefs));
        // the test build over adb: --es fn_env "NAME=VALUE NAME=VALUE" for this start only
        String extra = BuildConfig.DEBUG ? getIntent().getStringExtra("fn_env") : null;
        if (extra != null) env.addAll(java.util.Arrays.asList(extra.trim().split("\\s+")));
        List<String> args = new ArrayList<>();
        for (String e : env) {
            args.add("--fn-env");
            args.add(e);
        }
        return args;
    }

    /**
     * Starts the game with the saved settings; with a measure it runs the benchmark on its save. The game folder gets
     * a .nomedia so the gallery does not fill with its textures.
     */
    void launchGame(Measure m) {
        GameSource.ensureNoMedia(gameDir());
        SteamUpdate.setAside(gameDir());
        FactorioLogin.apply(this, gameDir());  // the game's own sign-in, got by Steam
        Dirs.work("vk-status.txt").delete();  // the last start's: the gear menu waits for this start's
        VkGuard.starting(this, renderer(m) == RENDER_VULKAN);
        // The game's atlas cache holds BC (GPU with BC) or the ETC2 blocks the game wrote itself (no BC: libfnsdl
        // tex/direct.c). Dropped when that changes, and without BC when the last start with this game binary could not
        // make the game write ETC2: that cache was written from textures that cannot be read back.
        // With ASTC atlases the cache holds their ASTC blocks (libfnsdl tex/astc.c).
        int astc = astcMode(renderer(m));
        boolean directFailed = astc == 0 && !gpuHasBc() && etc2DirectFailed();
        // "astc8e": source pixels (0.403) and the atlases' last block rows read back right (0.405): older caches go once
        String cacheFormat = astc > 0 ? "astc8e" : gpuHasBc() ? "bc" : "etc2";
        if (!cacheFormat.equals(prefs.getString("atlasCacheFormat", cacheFormat)) || directFailed) {
            File old = atlasCacheFile();
            if (old.isFile()) old.delete();
            new File(gameDir(), "atlas-mips.dat").delete();
        }
        prefs.edit().putString("atlasCacheFormat", cacheFormat).apply();
        File ext = Dirs.work();
        // The game folder is the write-data folder, like the zip version of Factorio: saves, mods and player data are
        // the ones already there.
        File write = gameDir();
        File config = new File(ext, "config/config.ini");
        write.mkdirs();
        config.getParentFile().mkdirs();
        // the game's language follows the phone's on every start (English if the game lacks it), unless the player
        // picked another one in the game: a value in the config that the app did not write
        String locale = null, current = GameConfig.configValue(config, "[general]", "locale");
        String ours = prefs.getString("gameLocaleOurs", current);
        boolean playerChose = current != null && !current.isEmpty() && !current.equals("auto") && !current.equals(ours);
        if (!playerChose) {
            String want = GameConfig.gameLocale(new File(gameDir(), "data"));
            if (want == null) want = "en";
            if (!want.equals(current)) locale = want;
            ours = want;
        }
        try {
            GameConfig.writePaths(config, new File(gameDir(), "data").getAbsolutePath(), write.getAbsolutePath(),
                    (prefs.getBoolean("atlasCache", true) || AstcDiag.forcing()) && !directFailed, locale);
            prefs.edit().putString("gameLocaleOurs", ours).apply();
            if (prefs.getBoolean("updatesOff", false)) {  // 0.474 had switched the game's updates off
                GameConfig.set(config, "[other]", "check-updates", null);
                prefs.edit().remove("updatesOff").apply();
            }
        } catch (IOException e) {
            if (tests != null) tests.status(Tr.t("\nНе удалось записать config.ini: ") + e);
            else android.widget.Toast.makeText(this, Tr.t("Не удалось записать config.ini: ") + e, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        List<String> argList = new ArrayList<>();
        argList.add(SteamUpdate.program(gameDir()).getAbsolutePath());
        argList.add(new File(ext, "fnative.log").getAbsolutePath());
        argList.addAll(settingArgs(m));
        argList.add("-c");
        argList.add(config.getAbsolutePath());
        if (prefs.getBoolean("disableAudio", false)) argList.add("--disable-audio");  // "Производительность": no sound at all
        if (m != null) {
            argList.add("--load-game");
            argList.add(m.save.getAbsolutePath());
        }
        Intent game = new Intent(this, GameActivity.class).putExtra(GameActivity.EXTRA_ARGS, argList.toArray(new String[0]))
                .putExtra(GameActivity.EXTRA_OUTPUT_SCALE, prefs.getInt("outputScale", 100) / 100f)
                .putExtra(GameActivity.EXTRA_POWER_METER, prefs.getBoolean("powerMeter", false))  // the HUD: off on a new install (the gear menu turns it on)
                .putExtra(AppLog.EXTRA, LogSettings.appFlags(prefs));
        if (m != null)
            game.putExtra(GameActivity.EXTRA_BENCH_SECONDS, m.seconds)
                    .putExtra(GameActivity.EXTRA_BENCH_OUT, m.out.getAbsolutePath())
                    .putExtra(GameActivity.EXTRA_BENCH_INFO, m.info);
        startActivity(game);
    }

    String appVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    /** Uncommented lines of env.txt. */
    List<String> activeEnv() {
        List<String> out = new ArrayList<>();
        String text;
        try {
            text = new String(Files.readAllBytes(Dirs.work("env.txt").toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return out;
        }
        for (String l : text.split("\n")) {
            String t = l.trim();
            if (!t.isEmpty() && !t.startsWith("#") && t.contains("=")) out.add(t);
        }
        return out;
    }

    // ---- GPU probe and texture caches

    private String gpuName = "?";
    private boolean gpuHasBc;

    /** Whether the GPU has native BC (Adreno-like); probed once, then kept in the preferences. */
    private boolean gpuHasBc() {
        if (!prefs.contains("gpuHasBc")) {
            probeGpu();
            prefs.edit().putBoolean("gpuHasBc", gpuHasBc).putString("gpuName", String.valueOf(gpuName)).apply();
        }
        return prefs.getBoolean("gpuHasBc", false);
    }

    /** Short-lived EGL context: renderer name and whether BC (S3TC) is native. */
    private void probeGpu() {
        android.opengl.EGLDisplay d = android.opengl.EGL14.eglGetDisplay(android.opengl.EGL14.EGL_DEFAULT_DISPLAY);
        int[] v = new int[2];
        if (!android.opengl.EGL14.eglInitialize(d, v, 0, v, 1)) return;
        int[] attrs = {android.opengl.EGL14.EGL_RENDERABLE_TYPE, 0x40 /* ES3 */, android.opengl.EGL14.EGL_SURFACE_TYPE,
                android.opengl.EGL14.EGL_PBUFFER_BIT, android.opengl.EGL14.EGL_NONE};
        android.opengl.EGLConfig[] cfg = new android.opengl.EGLConfig[1];
        int[] n = new int[1];
        android.opengl.EGL14.eglChooseConfig(d, attrs, 0, cfg, 0, 1, n, 0);
        if (n[0] < 1) return;
        android.opengl.EGLSurface surf = android.opengl.EGL14.eglCreatePbufferSurface(d, cfg[0],
                new int[] {android.opengl.EGL14.EGL_WIDTH, 1, android.opengl.EGL14.EGL_HEIGHT, 1, android.opengl.EGL14.EGL_NONE}, 0);
        android.opengl.EGLContext ctx = android.opengl.EGL14.eglCreateContext(d, cfg[0], android.opengl.EGL14.EGL_NO_CONTEXT,
                new int[] {android.opengl.EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, android.opengl.EGL14.EGL_NONE}, 0);
        if (android.opengl.EGL14.eglMakeCurrent(d, surf, surf, ctx)) {
            gpuName = android.opengl.GLES30.glGetString(android.opengl.GLES30.GL_RENDERER);
            int[] num = new int[1];
            android.opengl.GLES30.glGetIntegerv(android.opengl.GLES30.GL_NUM_EXTENSIONS, num, 0);
            for (int i = 0; i < num[0]; i++)
                if ("GL_EXT_texture_compression_s3tc".equals(android.opengl.GLES30.glGetStringi(android.opengl.GLES30.GL_EXTENSIONS, i)))
                    gpuHasBc = true;
        }
        android.opengl.EGL14.eglMakeCurrent(d, android.opengl.EGL14.EGL_NO_SURFACE, android.opengl.EGL14.EGL_NO_SURFACE,
                android.opengl.EGL14.EGL_NO_CONTEXT);
        android.opengl.EGL14.eglDestroyContext(d, ctx);
        android.opengl.EGL14.eglDestroySurface(d, surf);
    }

    /** The game binary as "size-mtime": libfnsdl writes back whether the game wrote ETC2 itself with it. */
    private String gameKey() {
        File b = SteamUpdate.program(gameDir());
        return b.length() + "-" + b.lastModified();
    }

    private static File etc2DirectStatus() {
        return Dirs.work("etc2-direct.txt");
    }

    /** The last start with this game binary on a GPU without BC could not make the game write ETC2 (another game version). */
    private boolean etc2DirectFailed() {
        try {
            String s = new String(Files.readAllBytes(etc2DirectStatus().toPath()), StandardCharsets.UTF_8).trim();
            return s.equals(gameKey() + " off");
        } catch (IOException e) {
            return false;
        }
    }

    /** ASTC atlases for a start with renderer r: 0 off, 1 all sprites, 2 transparent sprites only (OpenGL ES only). */
    int astcMode(int r) {
        gpuHasBc();  // the GPU probe first: TexFormat needs its answer
        if (AstcDiag.forcing()) return 1;  // the diagnostic build's round
        return TexFormat.chosen(this, prefs) == TexFormat.ASTC ? 1 : 0;  // both renderers (nvk since 0.406)
    }

    private File atlasCacheFile() {
        return new File(gameDir(), "atlas-cache.dat");
    }
}
