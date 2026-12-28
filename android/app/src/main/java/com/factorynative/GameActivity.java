package com.factorynative;

import static com.factorynative.KeyStyles.*;
import com.factorynative.KeyStyles.KeyStyle;
import android.graphics.Color;
import java.io.File;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;

import org.libsdl.app.SDLActivity;

/** Runs the game: SDL3 + libfnative.so, which loads the official Linux binary. */
public class GameActivity extends SDLActivity {
    static final String EXTRA_ARGS = "args";
    /** Output resolution as a fraction of the screen (1 = native). */
    static final String EXTRA_OUTPUT_SCALE = "outputScale";
    static final String EXTRA_POWER_METER = "powerMeter";
    static final String EXTRA_BENCH_SECONDS = "benchSeconds";
    static final String EXTRA_BENCH_OUT = "benchOut";
    static final String EXTRA_BENCH_INFO = "benchInfo";
    float outputScale = 1f;
    private int fixedW, fixedH;

    @Override
    protected String[] getLibraries() {
        return new String[] {"SDL3", "fnative"};
    }

    @Override
    protected String getMainSharedObject() {
        return getApplicationInfo().nativeLibraryDir + "/libfnative.so";
    }

    @Override
    protected String[] getArguments() {
        String[] args = getIntent().getStringArrayExtra(EXTRA_ARGS);
        return args != null ? args : new String[0];
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        AppLog.start(this, getIntent().getIntExtra(AppLog.EXTRA, 0));
        Tr.init(this);  // the app's texts in the phone's language
        Haptics.init(this);
        hideSystemBarsNow();  // at once: the game sets full screen only later, the status bar strip showed meanwhile
        applyRotation();  // the auto-rotate setting ("Графика") from the start, before SDL asks
        if (gameDir() != null) AstcDiag.watch(this, new File(gameDir(), "atlas-cache.dat"));  // the diagnostic build
        outputScale = getIntent().getFloatExtra(EXTRA_OUTPUT_SCALE, 1f);
        if (mSurface != null) {
            // Smaller surface buffer; the display compositor scales it to the screen (changed live: "Графика").
            mSurface.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> applyOutputScale(r - l, b - t));
        }
        if (mLayout != null)  // the aspect ratio ("Графика"): the picture fitted in the screen with black bars
            mLayout.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if (r - l != or - ol || b - t != ob - ot) applyAspect();
            });
        self = this;
        getWindow().getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(this::liftForKeyboard);
        if (mLayout != null) addKeyOverlay();
        if (mLayout != null) addOwnKeyboard();  // over the keys, under the HUD and the gear menu
        dev = new DeviceStats(this);
        if (mLayout != null) {  // shown or not by the gear menu's setting (first: the launcher's)
            hud = new Hud(this, dev);
            hud.addTo(mLayout, gamePrefs().getBoolean("hud", getIntent().getBooleanExtra(EXTRA_POWER_METER, false)));
        }
        if (mLayout != null) addMenu();
        hudHandler.postDelayed(restartTick, 500);
        if (mLayout != null) {
            mouseCursor = new MouseCursor(this);
            mLayout.addView(mouseCursor, new RelativeLayout.LayoutParams(
                    RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
            hidePointer(mLayout);
            checkExternalInput();
            android.hardware.input.InputManager im = (android.hardware.input.InputManager) getSystemService(INPUT_SERVICE);
            if (im != null) im.registerInputDeviceListener(new android.hardware.input.InputManager.InputDeviceListener() {
                @Override public void onInputDeviceAdded(int id) { checkExternalInput(); }
                @Override public void onInputDeviceRemoved(int id) { checkExternalInput(); }
                @Override public void onInputDeviceChanged(int id) { checkExternalInput(); }
            }, hudHandler);
        }
        if (mLayout != null && getIntent().getIntExtra(EXTRA_BENCH_SECONDS, 0) > 0) {
            bench = new Benchmark(this, dev, getIntent().getIntExtra(EXTRA_BENCH_SECONDS, 60),
                    getIntent().getStringExtra(EXTRA_BENCH_OUT), getIntent().getStringExtra(EXTRA_BENCH_INFO));
            bench.start(mLayout);
        }
    }

    // ---- HUD: FPS, UPS (from libfnative) and battery watts, twice a second;
    // a checkbox shows a frame time graph.

    static native void nativeStats(float[] out);
    static native int nativeGenerated();  // frames made between the game's, since the start
    static native int nativeShown();      // frames the screen has shown, as Android tells (only with frame generation)
    static native void nativeFrames(float[] out);
    // the HUD's multiplayer ping (loader/netping.c): {peers, with a ping, lowest ms, highest ms, loopback without}
    static native void nativeGamePing(int[] out);
    static native void nativeSetGamePing(boolean on);
    private static native boolean nativeRestartWanted();
    private static native int nativeUpdatePackages();
    private TextView updateNote;  // "installing the update, not frozen" over the stopped picture
    private android.widget.ProgressBar updateBar;
    private int updatePackage;
    private long updatePackageSince;

    /** The game's updater is installing package n (its picture stands still meanwhile, ≈7 s per package). */
    private void showUpdateNote(int n) {
        if (mLayout == null) return;
        if (updateNote == null) {
            FrameLayout scrim = new FrameLayout(this);
            scrim.setBackgroundColor(0x99000000);
            scrim.setClickable(true);  // touches do not reach the game meanwhile
            LinearLayout win = new LinearLayout(this);
            win.setOrientation(LinearLayout.VERTICAL);
            updateNote = new TextView(this);
            updateNote.setTextColor(Color.WHITE);
            updateNote.setTextSize(15);
            updateBar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            updateBar.setMax(100);
            if (skin != null) {
                // a window of the game (as the gear menu's "Factorio" theme): frame, title with the grip, inner panel
                win.setBackground(skin.frame());
                win.setPadding(skin.px(16), skin.px(8), skin.px(16), skin.px(16));
                LinearLayout title = new LinearLayout(this);
                title.setGravity(Gravity.CENTER_VERTICAL);
                TextView t = new TextView(this);
                t.setText(Tr.t("Обновление игры"));
                t.setTextSize(17);
                t.setTypeface(skin.bold);
                t.setTextColor(FactorioSkin.CAPTION);
                title.addView(t);
                View grip = new View(this);
                grip.setBackground(skin.grip());
                LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(0, skin.px(24), 1f);
                gl.setMargins(dp(8), 0, 0, 0);
                title.addView(grip, gl);
                win.addView(title, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, skin.px(48)));
                LinearLayout inner = new LinearLayout(this);
                inner.setOrientation(LinearLayout.VERTICAL);
                inner.setBackground(skin.inner());
                inner.setPadding(skin.px(16), skin.px(12), skin.px(16), skin.px(16));
                updateNote.setTypeface(skin.regular);
                inner.addView(updateNote);
                updateBar.setProgressDrawable(skin.progressBar());
                LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, skin.px(24));
                bl.topMargin = skin.px(12);
                inner.addView(updateBar, bl);
                win.addView(inner);
            } else {
                win.setBackgroundColor(0xEE202020);
                win.setPadding(dp(24), dp(16), dp(24), dp(16));
                win.addView(updateNote);
                updateBar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFF29A1F));
                win.addView(updateBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            scrim.addView(win, new FrameLayout.LayoutParams(dp(480), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            mLayout.addView(scrim, new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
        }
        if (n != updatePackage) {  // a new package: its bar starts again
            updatePackage = n;
            updatePackageSince = android.os.SystemClock.uptimeMillis();
        }
        // the bar: about 7 s per package (measured on /sdcard, 2026-11-23), never full before the package is done
        long ms = android.os.SystemClock.uptimeMillis() - updatePackageSince;
        updateBar.setProgress((int) Math.min(95, ms * 100 / 7000));
        updateNote.setText(Tr.t("Устанавливается обновление игры") + (n > 1 ? " (" + Tr.t("пакет ") + n + ")" : "") + "\n\n"
                + Tr.t("Игра не зависла — пожалуйста, не закрывайте приложение.") + "\n"
                + Tr.t("Около 7 секунд на пакет, потом игра перезапустится сама."));
    }

    /**
     * The game's updater installed a new version and asked to restart (loader/restart.c): the launcher starts the game
     * again once this process is gone (it starts the new version), this process ends.
     */
    private boolean vkLoaded, vkLostTold;  // VkGuard
    private final long[] ticks = new long[2];
    private final Runnable restartTick = new Runnable() {
        @Override public void run() {
            boolean wanted;
            try {
                wanted = nativeRestartWanted();
            } catch (UnsatisfiedLinkError e) {
                return;  // the loader is not there yet: asked again
            } finally {
                hudHandler.postDelayed(this, 500);
            }
            int packages = 0;
            try {
                packages = nativeUpdatePackages();
            } catch (UnsatisfiedLinkError ignored) {
                // an older loader
            }
            if (packages > 0 && !wanted) showUpdateNote(packages);
            if (!vkLoaded) {
                nativeCounters(ticks);
                if (vkLoaded = ticks[0] > 60) VkGuard.loaded(GameActivity.this);
            }
            if (!vkLostTold && VkGuard.lost().isFile()) {
                vkLostTold = true;
                VkGuard.tellLost(GameActivity.this);
            }
            if (!wanted) return;
            if (updateNote != null) {
                updateNote.setText(Tr.t("Обновление установлено — перезапускаю игру…"));
                updateBar.setProgress(100);
            }
            hudHandler.removeCallbacks(this);
            android.widget.Toast.makeText(GameActivity.this, Tr.t("Игра обновилась — перезапускаю"), android.widget.Toast.LENGTH_SHORT).show();
            restartThroughLauncher();
        }
    };

    /** This process ends; the launcher starts the game again once it is gone (with the settings as saved now). */
    void restartThroughLauncher() {
        restartThroughLauncher(null, false);
    }

    /** version: this one from Steam first, with Space Age or without. */
    void restartThroughLauncher(String version, boolean spaceAge) {
        AppLog.i("restart through the launcher (the game updated itself)");
        android.content.Intent again = new android.content.Intent(GameActivity.this, LauncherActivity.class)
                .putExtra(LauncherActivity.EXTRA_RESTART_GAME, true)
                .putExtra(LauncherActivity.EXTRA_VK_DRIVER, VkDrivers.chosenId(this))  // no file read by the other process
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
        if (version != null) again.removeExtra(LauncherActivity.EXTRA_RESTART_GAME);
        if (version != null) again.putExtra(LauncherActivity.EXTRA_STEAM_VERSION, version).putExtra(LauncherActivity.EXTRA_STEAM_SPACE_AGE, spaceAge);
        if (netPage != null) netPage.destroy();
        startActivity(again);
        // the game's task goes too (as a close by hand): this singleInstance activity's kept task was brought back
        // with its first intent — the old start's settings (a driver, the renderer) — not the launcher's new one
        // (vk-choice.log 2026-12-09: the launcher handed the system's, the new process got the old Turnip)
        finishAndRemoveTask();
        hudHandler.postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 300);
    }

    static native void nativeCounters(long[] out);
    // CPU time per game tick so far (loader/tick.c): {ticks, update thread ns, game ns}
    static native void nativeTickCpu(long[] out);
    /** The 20 item names of the game's two visible quick bar rows ("" empty), or null without a game (libfnative). */
    static native String[] nativeQuickBar();
    /** The visible quick bar slots' counts as the game's bar has them (-1: not known; 0: none, drawn grey). */
    static native void nativeQuickBarCounts(float[] out);
    /** The shortcuts on the game's shortcut bar (their names), or null. */
    static native String[] nativeShortcuts();
    /** A shortcut of the game's bar used, as a click on its button (at the game's next event poll). */
    static native void nativeShortcut(String name);
    /** Per name of nativeShortcuts: bit 0 a switch, bit 1 on; or null. */
    static native int[] nativeShortcutStates();
    /** The tooltips of the game's icon buttons alive (the side menu's among them), or null. */
    static native String[] nativeSideButtons();
    /** The icon button with that tooltip clicked (at the game's next event poll). */
    static native void nativeSideButton(String tooltip);
    /** Where the button asked for is (game pixels): 1 in out, -1 not seen, 0 not answered yet. */
    static native int nativeSideClickPoint(int[] out);
    /** A blueprint's (book's) own icons in the visible quick bar slots: 4 per slot, "type/name" ("" none), or null. */
    static native String[] nativeQuickBarIcons();
    /** 1 in a game, 0 in the menus, -1 unknown (libfnative, GameView hooks). */
    private static native int nativeInGame();
    /** {vehicle kind: 0 none, 1 car/tank, 2 train, 3 spidertron; course in degrees; ms since the game last asked} */
    static native void nativeVehicle(float[] out);
    private DriveKeys drive;  // the driving keys of the standard controls (an experiment)
    private DriveEditor driveEditor;
    private ControlsEditor driveCodeEditor;

    void driveKeysForEditor(Boolean shown) {
        if (drive != null) drive.forEditor(shown);
    }

    void resetDriveKeys() {
        if (drive != null) drive.resetLayout();
    }
    private boolean driving;
    /** The game's input method (0 keyboard and mouse, 1 game controller), switched on its main thread soon. */
    private static native void nativeSetInputMethod(int method);
    /** 1 while the game's text input is on (libfnsdl → libfnative). */
    private static native int nativeTextWanted();
    /** The game's text input is a number field (1), text (0), not known (-1). */
    private static native int nativeTextNumeric();
    /** The game waits for a key (Settings → Controls, a binding being assigned): 1, 0, -1 not known. */
    private static native int nativeKeyWanted();
    /** The game stops waiting for a key (as its own stopAssigningControl): the keyboard was put away. */
    private static native void nativeStopKeyWait();
    private PadDialog keyPresser;  // the keyboard that presses keys while the game waits for one
    private boolean keyPresserPut;  // put away by the user during this wait: not again until the next

    // ---- the keys only in a game: hidden in the menus (pausing does not hide them)
    private View keyColumn;  // the keys in use: the standard column, or the own keys' layer
    private View standardColumn;
    CustomKeys customKeys;  // the own controls ("Управление" → "Редактор с помощью кода"), null until switched on
    ControlsEditor controlsEditor;

    PadControls pads;  // the profile controls ("Управление" → "Профили"), null until switched on
    PadEditor padEditor, gamepadEditor;  // the profiles' editor; the on-screen gamepad's (its layout)
    private View padAnchor;  // the place of the profile's elements in the keys' overlay; the "key column" of that kind

    static final int KIND_STANDARD = 0, KIND_PROFILE = 1, KIND_LUA = 2;

    /** The kind of on-screen keys of the gear menu (before 0.216 only the "customControls" check box: Lua or standard). */
    int controlsKind() {
        android.content.SharedPreferences p = getSharedPreferences("game", MODE_PRIVATE);
        int k = p.getInt("controlsKind", p.getBoolean("customControls", false) ? KIND_LUA : KIND_STANDARD);
        return k == KIND_LUA && !CustomKeys.available() ? KIND_STANDARD : k;
    }

    /** The own keys instead of the standard column (or back); the layout is built at the first use. */
    void useCustomControls(boolean on) {
        useControlsKind(on ? KIND_LUA : KIND_STANDARD);
    }

    /** The keys of the kind instead of the ones in use; a kind's keys are made at its first use. */
    void useControlsKind(int kind) {
        if (standardColumn == null) return;
        boolean on = kind == KIND_LUA;
        if (kind == KIND_PROFILE && pads == null) {
            android.view.ViewGroup parent = (android.view.ViewGroup) standardColumn.getParent();
            padAnchor = new View(this);
            padAnchor.setVisibility(View.GONE);
            parent.addView(padAnchor, parent.indexOfChild(standardColumn) + 1, new FrameLayout.LayoutParams(0, 0));
            PadProfile.installBundled(this);
            pads = new PadControls(this, (FrameLayout) parent, padAnchor);
            pads.apply(PadProfile.load(PadControls.chosen(this)));
        }
        if (on && customKeys == null) {
            customKeys = new CustomKeys(this);
            customKeys.layer.setVisibility(View.GONE);
            ((android.view.ViewGroup) standardColumn.getParent()).addView(customKeys.layer,
                    ((android.view.ViewGroup) standardColumn.getParent()).indexOfChild(standardColumn) + 1,
                    new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            customKeys.apply(CustomLayout.load(this));
        }
        View next = on ? customKeys.layer : kind == KIND_PROFILE ? padAnchor : standardColumn;
        if (next == keyColumn) return;
        if (keyColumn != null) {
            keyColumn.animate().cancel();
            keyColumn.setVisibility(View.GONE);
        }
        if (pads != null) pads.show(false);
        if (customKeys != null) customKeys.releaseAll();
        rmbButton = kind == KIND_STANDARD && rmbKeyView instanceof TextView ? (TextView) rmbKeyView : null;
        if (on) customKeys.apply(customKeys.layout);  // the own RMB key registers itself again
        keyColumn = next;
        if (keysShown) {
            if (next == padAnchor) {
                pads.setAlpha(buttonsAlpha);
                pads.show(true);
            } else {
                next.setVisibility(View.VISIBLE);
                next.setAlpha(buttonsAlpha);
            }
        }
        // the profiles bring their own stick: the dynamic stick of the left side is off with them
        if (stickView != null && keysShown) {
            stickView.animate().cancel();
            stickView.setVisibility(kind == KIND_PROFILE ? View.GONE : View.VISIBLE);
            stickView.setAlpha(buttonsAlpha);
        }
    }

    private boolean padsInUse() {
        return pads != null && keyColumn == padAnchor;
    }

    /** The profile editor over the game (the profiles switched on for it if they are not). */
    void openPadEditor() {
        if (!padsInUse()) {
            getSharedPreferences("game", MODE_PRIVATE).edit().putInt("controlsKind", KIND_PROFILE).apply();
            useControlsKind(KIND_PROFILE);
        }
        if (pads == null) return;
        if (padEditor == null) {
            padEditor = new PadEditor(this, pads);
            mLayout.addView(padEditor, new RelativeLayout.LayoutParams(
                    RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
        }
        showMenu(false);
        padEditor.open();
    }

    /** A profile's transport part steers (DriveKeys.steer) / lets go. */
    void driveSteer(View v, float dx, float dy, float deadPx) {
        if (drive != null) drive.steer(v, dx, dy, deadPx);
    }

    void driveSteerStop(View v) {
        if (drive != null) drive.steerStop(v);
    }

    /** The chosen profile's name while the profile controls are not in use (not loaded): from its file, not the file's name. */
    private String chosenPadName() {
        String file = PadControls.chosen(this);
        PadProfile.installBundled(this);  // a new install: the bundled ones may not be in the folder yet
        for (PadProfile p : PadProfile.list()) if (p.file.equals(file) && p.name != null && !p.name.isEmpty()) return p.name;
        return file.replace(PadProfile.EXT, "");
    }

    /** The driving keys' editor over the game: the code editor for their own keys (without Lua: places only). */
    void openDriveEditor() {
        if (drive == null) return;
        showMenu(false);
        if (drive.layoutReady()) {
            if (driveCodeEditor == null) {
                driveCodeEditor = new ControlsEditor(this, drive.custom, true);
                mLayout.addView(driveCodeEditor, new RelativeLayout.LayoutParams(
                        RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
            }
            driveCodeEditor.open();
            return;
        }
        driveEditor = new DriveEditor(this, drive);
        mLayout.addView(driveEditor, new RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
        driveEditor.open();
    }

    /** The on-screen gamepad's editor over the game (the gear menu's pencil sets the gamepad mode first). */
    void openGamepadEditor() {
        if (gamepad == null) return;
        if (gamepadEditor == null) {
            gamepadEditor = new PadEditor(this, gamepad.pads, true);
            mLayout.addView(gamepadEditor, new RelativeLayout.LayoutParams(
                    RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
        }
        showMenu(false);
        gamepadEditor.open();
    }

    /** The gamepad's elements for its editor: shown, not see-through; or back to the game's state. */
    void gamepadForEditor(boolean on) {
        if (gamepad == null) return;
        if (on) {
            gamepad.setVisibility(View.VISIBLE);
            gamepad.pads.setAlpha(1f);
        } else {
            gamepad.pads.setAlpha(buttonsAlpha);
            updateGamepad();
        }
    }

    /** The profile's elements for its editor: shown whatever the game shows, or null: back to the game's state. */
    void padsForEditor(Boolean shown) {
        if (pads == null) return;
        if (shown != null) {
            pads.setAlpha(1f);
            pads.show(shown);
        } else {
            pads.setAlpha(buttonsAlpha);
            pads.show(keysShown && padsInUse());
        }
    }

    /** The cursor moved by (dx, dy) view pixels (a profile's trackpad or stick): the game's mouse goes with it. */
    void moveCursorBy(float dx, float dy) {
        if (cursorPad == null) return;
        if (curX < 0) {
            curX = cursorPad.getWidth() / 2f;
            curY = cursorPad.getHeight() / 2f;
        }
        curX = Math.max(0, Math.min(cursorPad.getWidth() - 1, curX + dx));
        curY = Math.max(0, Math.min(cursorPad.getHeight() - 1, curY + dy));
        if (!cursorMode) {  // touch mode: the place the mouse buttons go to (mouseAtGame) moves too
            lastGameTouchX = curX;
            lastGameTouchY = curY;
        } else cameraFollowCursor();
        sendMouse(MotionEvent.ACTION_MOVE);
        cursorPad.invalidate();
    }

    /**
     * The own keys for the editor: shown whatever the game shows (its test), hidden (its previews stand in for them),
     * or null: back to the game's state.
     */
    void customKeysForEditor(Boolean shown) {
        if (customKeys == null) return;
        View l = customKeys.layer;
        l.animate().cancel();
        if (shown != null) {
            l.setVisibility(shown ? View.VISIBLE : View.GONE);
            l.setAlpha(1f);
        } else {
            boolean on = keysShown && keyColumn == l;
            l.setVisibility(on ? View.VISIBLE : View.GONE);
            l.setAlpha(on ? buttonsAlpha : 0f);
        }
    }

    /** "Стандартные кнопки": the own Lua keys when the player saved them (the code editor), else the plain column. */
    int standardKind() {
        return CustomKeys.available() && CustomLayout.file().isFile() ? KIND_LUA : KIND_STANDARD;
    }

    /** The code editor's "Сбросить": the plain standard keys again. */
    void useStandardKeys() {
        getSharedPreferences("game", MODE_PRIVATE).edit().putInt("controlsKind", KIND_STANDARD).putBoolean("customControls", false).apply();
        useControlsKind(KIND_STANDARD);
    }

    /** The pencil: the editor over the game (the own keys switched on for it if they are not). */
    void openControlsEditor() {
        if (!CustomKeys.available()) return;
        if (customKeys == null) useCustomControls(true);
        if (controlsEditor == null) {
            controlsEditor = new ControlsEditor(this, customKeys);
            mLayout.addView(controlsEditor, new RelativeLayout.LayoutParams(
                    RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
        }
        showMenu(false);
        controlsEditor.open();
    }

    private boolean editorOpen() {
        return (controlsEditor != null && controlsEditor.shown()) || (padEditor != null && padEditor.shown())
                || (driveEditor != null && driveEditor.shown()) || (driveCodeEditor != null && driveCodeEditor.shown())
                || (gamepadEditor != null && gamepadEditor.shown());
    }
    private boolean keysShown = true;
    // the on-screen controls' opacity (gear menu "Управление": see-through buttons, off by default)
    private float buttonsAlpha = 1f;

    private static float buttonsAlphaOf(android.content.SharedPreferences prefs) {
        return prefs.getBoolean("buttonsSeeThrough", false) ? prefs.getInt("buttonsAlpha", 60) / 100f : 1f;
    }

    /** The keys, the stick and the on-screen gamepad at the chosen opacity (now, without the fade). */
    private void applyButtonsAlpha() {
        if (keysShown && padsInUse()) pads.setAlpha(buttonsAlpha);
        if (drive != null) drive.setAlpha(buttonsAlpha);
        for (View v : new View[] {keysShown && !padsInUse() ? keyColumn : null, keysShown && !padsInUse() ? stickView : null, gamepad})
            if (v != null) {
                v.animate().cancel();
                v.setAlpha(buttonsAlpha);
            }
    }

    private TextView genScreen;  // the screen's frames a second, under the frame generation
    private int toldPlaying = -1;
    private ScreenRate screen;

    /**
     * The system told what runs, as games do: the surface's frame rate (60, or the FPS limit) and the game state
     * (playing / loading, Android 13+). MediaTek's frame governor (FPSGO) and the makers' game modes set the CPU clocks
     * by them: without them a Mali phone (9300+) kept the render thread at 0.7-1.5 GHz at ~30 FPS, its frame preparation
     * taking 19 ms (timeline 2026-12-12); a Snapdragon raises the clocks anyway. Sent on a change only.
     */
    private void tellSystemPlaying(boolean playing) {
        int limit = getSharedPreferences("game", MODE_PRIVATE).getInt("fpsLimit", 0);
        if (screen == null) screen = new ScreenRate(this);
        int base = limit > 0 ? limit : 60;
        screen.tick(mSurface, !frameGen() ? base : Math.min(base * (frameGenFour() ? 4 : 2), screen.most()), frameGen());
        int now = playing ? 1 : 0;
        if (android.os.Build.VERSION.SDK_INT >= 33 && now != toldPlaying) {
            android.app.GameManager gm = getSystemService(android.app.GameManager.class);
            if (gm != null) try {
                gm.setGameState(new android.app.GameState(!playing,
                        playing ? android.app.GameState.MODE_GAMEPLAY_UNINTERRUPTIBLE : android.app.GameState.MODE_NONE));
                AppLog.i("game state: " + (playing ? "playing" : "loading / menu"));
            } catch (RuntimeException e) {
                AppLog.i("game state refused: " + e);
            }
            toldPlaying = now;
        }
    }

    // loader/achieve.c: the achievements the game would tell Steam, while they are wanted
    private static native void nativeAchievements(boolean on);
    private static native String nativeAchievement();

    private static native void nativeSteamAccount(String[] names, int[] values);
    private static native boolean nativeSteamCounters();

    static void steamAccount(String[] names, int[] values) {
        try {
            nativeSteamAccount(names, values);
        } catch (UnsatisfiedLinkError ignored) {
            // no loader
        }
    }

    /** The game's counters written down for Steam (loader/achieve.c); false: nothing new. */
    static boolean steamCounters() {
        try {
            return nativeSteamCounters();
        } catch (UnsatisfiedLinkError e) {
            return false;
        }
    }

    /** From the loader, on the game's thread: the game has ended, this process goes right after. */
    @SuppressWarnings("unused")
    static void leaving() {
        android.content.Context c = org.libsdl.app.SDLActivity.getContext();
        if (!(c instanceof GameActivity) || ((GameActivity) c).awards == null) return;
        java.util.List<String> last = new java.util.ArrayList<>();
        for (String got = nativeAchievement(); got != null; got = nativeAchievement()) last.add(got);
        ((GameActivity) c).awards.leaving(last);
    }

    static void achievements(boolean on) {
        try {
            nativeAchievements(on);
        } catch (UnsatisfiedLinkError ignored) {
            // the game library is not loaded yet: SteamAwards.start comes again with SDL
        }
    }

    private long gameStateSince;  // when the checks began

    private final Runnable gameStateTick = new Runnable() {
        @Override public void run() {
            int state;
            try {
                state = nativeInGame();
            } catch (UnsatisfiedLinkError e) {
                state = -1;  // the game library is not loaded yet
            }
            // unknown (still starting, or a game version without the hooks): hidden at first, shown after 15 s
            boolean world = state > 0;  // the hooks saw a game world (not the 15 s guess below)
            tellSystemPlaying(world);
            if (genScreen != null && genScreen.isShown())
                genScreen.setText(screen.text());
            if (sdlReady && frameGen()) applyFpsLimit();  // the screen may have changed its rate
            if (state < 0) state = android.os.SystemClock.uptimeMillis() - gameStateSince > 15000 ? 1 : 0;
            showKeys(state != 0);
            firstWorldTutorial(world);
            keyWait();
            // in a car, a tank or a train: the driving keys instead of the left stick (the standard keys only)
            if (drive != null) {
                // "Стандартные кнопки": the plain column or the own Lua keys (the code editor's) — both drive
                boolean stdKeys = keyColumn == standardColumn || (customKeys != null && keyColumn == customKeys.layer);
                boolean std = keysShown && stdKeys && !editorOpen() && state > 0;
                // "Кастомное управление" with a transport element: its way to drive, the profile's sticks hidden then
                PadProfile.Element ve = padsInUse() ? pads.vehicle() : null;
                boolean prof = ve != null && keysShown && !editorOpen() && state > 0;
                boolean now = drive.update(std || prof, prof ? ve.drive : null);
                if (pads != null) pads.setDriving(prof && now ? drive.riding : 0);
                if (now != driving && stickView != null) {
                    driving = now;
                    stickView.animate().cancel();
                    stickView.setVisibility(now || !keysShown || !stdKeys ? View.GONE : View.VISIBLE);
                    if (!now) stickView.setAlpha(buttonsAlpha);
                }
            }
            if (sdlReady)
                for (String got = nativeAchievement(); got != null; got = nativeAchievement()) awards.gained(got);
            // SDL's joysticks run: the on-screen gamepad may be plugged in
            if (!sdlReady && org.libsdl.app.SDLControllerManager.fnJoysticksReady) {
                sdlReady = true;
                applyFpsLimit();
                awards.start();
                updateGamepad();  // the gamepad first: the game wants one for its controller method
                syncInputMethod();
            }
            hudHandler.postDelayed(this, 300);
        }
    };

    // a mouse or a keyboard plugged in: the on-screen keys are not needed
    private boolean externalInput;

    /**
     * A gamepad has a stick (X and Y) or a d-pad (hat X and Y). Not so the Mi 10T Pro's fingerprint sensor
     * (uinput-fpc): it says keyboard, gamepad and joystick with one GENERIC_1 axis — taken for a gamepad, it hid the
     * on-screen controls and put the game on its controller method (2026-12-15).
     */
    private static boolean hasStickAxes(android.view.InputDevice d) {
        int src = android.view.InputDevice.SOURCE_JOYSTICK;
        return (d.getMotionRange(android.view.MotionEvent.AXIS_X, src) != null && d.getMotionRange(android.view.MotionEvent.AXIS_Y, src) != null)
                || (d.getMotionRange(android.view.MotionEvent.AXIS_HAT_X, src) != null && d.getMotionRange(android.view.MotionEvent.AXIS_HAT_Y, src) != null);
    }

    private void checkExternalInput() {
        boolean found = false, mouse = false, pad = false;
        String padName = null, inputName = null;
        for (int id : android.view.InputDevice.getDeviceIds()) {
            android.view.InputDevice d = android.view.InputDevice.getDevice(id);
            if (d == null || d.isVirtual()) continue;
            // a gamepad, also one built into a gaming phone (not "external")
            // (both kinds: a phone's own keys or a TV remote are only one of them)
            if (d.supportsSource(android.view.InputDevice.SOURCE_GAMEPAD) && d.supportsSource(android.view.InputDevice.SOURCE_JOYSTICK)
                    && hasStickAxes(d)) {
                pad = true;
                if (padName == null) padName = d.getName();
            }
            if (!d.isExternal()) continue;
            if (d.supportsSource(android.view.InputDevice.SOURCE_MOUSE)) mouse = true;
            if (d.supportsSource(android.view.InputDevice.SOURCE_MOUSE)
                    || (d.supportsSource(android.view.InputDevice.SOURCE_KEYBOARD)
                        && d.getKeyboardType() == android.view.InputDevice.KEYBOARD_TYPE_ALPHABETIC)) {
                found = true;
                if (inputName == null) inputName = d.getName();
            }
        }
        boolean changed = pad != physicalPad || found != externalInput;
        if (changed) AppLog.i("input devices: gamepad " + (pad ? padName : "none") + ", keyboard/mouse "
                + (found ? inputName : "none") + (mouse ? " (a mouse)" : ""));
        if (changed) inputChanged(pad, padName, found, inputName);
        externalInput = found;
        physicalPad = pad;
        // a real gamepad: the game's controller method; a keyboard or a mouse: keyboard and mouse; no on-screen controls
        if (changed) applyControls();
        else updateGamepad();
        mousePresent = mouse;
        if (mouse && mSurface != null) mSurface.post(this::captureMouse);
        else if (!mouse && mSurface != null && mSurface.hasPointerCapture()) mSurface.releasePointerCapture();
    }

    /** The on-screen controls hide or come back because of a device: said on screen (which device). */
    private void inputChanged(boolean pad, String padName, boolean kbm, String kbmName) {
        String msg = pad ? String.format(Tr.t("Подключён геймпад «%s» — экранное управление скрыто"), padName)
                : kbm ? String.format(Tr.t("Подключены клавиатура или мышь «%s» — экранное управление скрыто"), kbmName)
                : physicalPad || externalInput ? Tr.t("Внешнее управление отключено — экранное управление снова на экране") : null;
        if (msg != null) android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show();
    }

    private void showKeys(boolean on) {
        on &= !externalInput && !gamepadMode && !physicalPad;
        if (on == keysShown || keyColumn == null) return;
        keysShown = on;
        if (padsInUse()) pads.fade(on);
        for (View v : padsInUse() ? new View[0] : new View[] {keyColumn, stickView}) {
            if (v == null) continue;
            v.animate().cancel();
            if (on) {
                v.setVisibility(View.VISIBLE);
                v.animate().alpha(buttonsAlpha).setDuration(200).start();
            } else {
                v.animate().alpha(0f).setDuration(200).withEndAction(() -> v.setVisibility(View.GONE)).start();
            }
        }
    }
    final android.os.Handler hudHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private DeviceStats dev;
    final QuickBarPanel qb = new QuickBarPanel(this);
    final GraphicsPage graphics = new GraphicsPage(this);
    final GameFilesSection files = new GameFilesSection(this);
    SteamSign steam;  // Steam Cloud: the sign by the gear
    SteamAwards awards;  // the account's achievements on the Steam page
    final StylePicker picker = new StylePicker(this);
    private Hud hud;

    Hud hud() {
        return hud;
    }
    private Benchmark bench;

    /**
     * Android back (button or gesture) = Escape in the game; the game is not
     * closed. Caught here, before SDL's view handler turns it into its own
     * "AC Back" key (unknown to the game) and consumes it.
     */
    // ---- the screen keyboard and back: one path (SDLDummyEdit.onKeyPreIme → backPreIme)
    private static GameActivity self;
    private static boolean backTaken;  // the back press that came while the keyboard was up
    private boolean ownBackTaken;      // the same for the own keyboard (FactorioKeyboard)

    /** Back while the keyboard is up: taken (down and up), and on release the keyboard is put away once. */
    public static boolean backPreIme(KeyEvent e) {
        GameActivity a = self;
        if (a == null) return false;
        boolean shown = a.keyboardShown();
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            backTaken = shown;
            return shown;
        }
        if (e.getAction() == KeyEvent.ACTION_UP && backTaken) {
            backTaken = false;
            a.hideKeyboard();
            return true;
        }
        return false;
    }

    // ---- the keyboard over the game (landscape): the game's picture is lifted so the place of typing — the cursor
    // (cursor mode) or the last touch of the game (touch mode) — stays above the keyboard, and follows the cursor.
    // The keys stay; the overlay's points are moved by the lift before they go to the game (surfaceY).

    private float lastGameTouchY = -1;  // overlay y of the last touch that went to the game (not a key)
    private float lastGameTouchX = -1;
    private int keyboardLift;           // pixels the picture is lifted now

    /** An overlay point's y on the (lifted) game picture. */
    float surfaceY(float overlayY) {
        return mSurface != null ? overlayY - mSurface.getTop() - mSurface.getTranslationY() : overlayY;
    }

    /** Overlay x -> the surface's own x (the picture with an aspect ratio of its own starts after the black bar). */
    float surfaceX(float overlayX) {
        return mSurface != null ? overlayX - mSurface.getLeft() - mSurface.getTranslationX() : overlayX;
    }

    /** The aspect ratios offered ("Графика"): "native" or long:short. */
    static final String[] ASPECTS = {"native", "16:9", "16:10", "18:9", "19.5:9", "20:9", "21:9", "3:2", "4:3"};

    /** The picture's size for the aspect ratio in a w x h screen (the largest that fits), or w x h for "native". */
    static int[] aspectFit(String aspect, int w, int h) {
        if (aspect == null || "native".equals(aspect) || w <= 0 || h <= 0) return new int[] {w, h};
        String[] p = aspect.split(":");
        double r;
        try {
            r = Double.parseDouble(p[0]) / Double.parseDouble(p[1]);
        } catch (RuntimeException e) {
            return new int[] {w, h};
        }
        if (h > w) r = 1 / r;  // portrait: the long side up
        int fw = w, fh = (int) Math.round(w / r);
        if (fh > h) {
            fh = h;
            fw = (int) Math.round(h * r);
        }
        return new int[] {fw, fh};
    }

    /** The surface as large as the chosen aspect ratio allows, centred (black bars around); native: all the screen. */
    void applyAspect() {
        if (mSurface == null || mLayout == null) return;
        String aspect = launcherPrefs().getString("aspect", "native");
        int w = mLayout.getWidth(), h = mLayout.getHeight();
        if (w <= 0 || h <= 0) return;
        int[] f = aspectFit(aspect, w, h);
        android.widget.RelativeLayout.LayoutParams lp = "native".equals(aspect)
                ? new android.widget.RelativeLayout.LayoutParams(android.widget.RelativeLayout.LayoutParams.MATCH_PARENT,
                        android.widget.RelativeLayout.LayoutParams.MATCH_PARENT)
                : new android.widget.RelativeLayout.LayoutParams(f[0], f[1]);
        lp.addRule(android.widget.RelativeLayout.CENTER_IN_PARENT);
        android.view.ViewGroup.LayoutParams old = mSurface.getLayoutParams();
        if (old != null && old.width == lp.width && old.height == lp.height) return;
        mSurface.setLayoutParams(lp);
    }

    private int keyboardHeight() {
        if (ownKeyboard != null && ownKeyboard.shown()) return ownKeyboard.getHeight();
        View decor = getWindow().getDecorView();
        if (android.os.Build.VERSION.SDK_INT >= 30 && decor.getRootWindowInsets() != null
                && decor.getRootWindowInsets().isVisible(android.view.WindowInsets.Type.ime()))
            return decor.getRootWindowInsets().getInsets(android.view.WindowInsets.Type.ime()).bottom;
        return 0;
    }

    private void setLift(int lift, boolean animate) {
        keyboardLift = lift;
        mSurface.animate().cancel();
        if (animate) mSurface.animate().translationY(-lift).setDuration(160).start();
        else mSurface.setTranslationY(-lift);
    }

    /**
     * While the keyboard is up the cursor pushes the camera at the edges of the part above the keyboard: down at the
     * bottom edge lifts the picture (at most until the game's bottom shows), up at the top edge lowers it again.
     * The cursor never goes under the keyboard.
     */
    void cameraFollowCursor() {
        if (mSurface == null || curY < 0) return;
        int kb = keyboardHeight();
        if (kb <= 0) return;
        float visibleBottom = getWindow().getDecorView().getHeight() - kb - dp(16), top = dp(24);
        int maxLift = kb;  // the game's bottom at the keyboard's top (kb + 16 dp left a black band, 0.198)
        if (curY > visibleBottom) {
            int lift = (int) Math.min(maxLift, keyboardLift + (curY - visibleBottom));
            curY -= lift - keyboardLift;
            setLift(lift, false);
            curY = Math.min(curY, visibleBottom);
        } else if (curY < top && keyboardLift > 0) {
            int lift = (int) Math.max(0, keyboardLift - (top - curY));
            curY += keyboardLift - lift;
            setLift(lift, false);
        }
    }

    /** Lifts (or lowers) the picture when the keyboard comes or goes (layout changes). */
    private void liftForKeyboard() {
        if (mSurface == null) return;
        int kb = keyboardHeight(), lift = 0;
        if (kb > 0) {
            float focus = cursorMode && curY >= 0 ? curY + keyboardLift : lastGameTouchY;  // a point of the picture
            if (focus >= 0) {
                float visibleBottom = getWindow().getDecorView().getHeight() - kb - dp(16);
                lift = (int) Math.min(kb, Math.max(0, focus + dp(36) - visibleBottom));  // never past the game's bottom
            }
        }
        // only when the keyboard comes (lift from 0) or goes (back to 0); in between the cursor moves the camera
        if (lift == keyboardLift || (kb > 0 && keyboardLift > 0)) return;
        // the cursor goes up with the picture: it stays on the same point of the game
        if (cursorMode && curY >= 0) curY = Math.max(0, curY - (lift - keyboardLift));
        setLift(lift, true);
        // the cursor sits on the picture: it moves with it
        if (cursorMode && cursorPad != null) cursorPad.invalidate();
    }

    private void hideSystemBarsNow() {
        getWindow().getAttributes().layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        View decor = getWindow().getDecorView();
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            android.view.WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(android.view.WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    // ---- the keyboard in the game's look (FactorioKeyboard) instead of the system one: SDL asks for it through
    // showOwnKeyboard (SDLActivity.ShowTextInputTask). SDL is not told "screen keyboard shown": the game then takes
    // clicks while it is up (no clickPastKeyboard). For the same reason SDL_StopTextInput does not hide it (SDL hides
    // only a keyboard it calls shown): the end of the game's input is watched here (nativeTextWanted).
    private FactorioKeyboard ownKeyboard;
    private boolean ownKeyboardClosed;  // put away by the user while the game still types: back on a tap of the game

    private void addOwnKeyboard() {
        ownKeyboard = new FactorioKeyboard(this, () -> {
            ownKeyboardClosed = true;
            ownKeyboard.hide();
            liftCorner();
        });
        ownKeyboard.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> liftCorner());
        ownKeyboard.setVisibility(View.GONE);
        RelativeLayout.LayoutParams p = new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.WRAP_CONTENT);
        p.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
        mLayout.addView(ownKeyboard, p);
    }

    /** The own keyboard: chosen in the gear menu, the game's files there (its look), no keyboard plugged in. */
    private boolean ownKeyboardOn() {
        return ownKeyboard != null && skin != null && !externalInput && gamePrefs().getBoolean("ownKeyboard", true);
    }

    /** While the game waits for a key: a keyboard that presses keys (KeyPicker.presser); it goes when the wait ends. */
    private void keyWait() {
        int w;
        try {
            w = nativeKeyWanted();
        } catch (UnsatisfiedLinkError e) {
            w = -1;
        }
        boolean wanted = w == 1 && !externalInput;
        if (wanted && keyPresser == null && !keyPresserPut) {
            keyPresser = KeyPicker.presser(this);
            keyPresser.onCancel(() -> {  // ✕, a tap beside it, Back: changed one's mind — the game stops waiting too
                keyPresser = null;
                keyPresserPut = true;  // until the wait has ended (the next poll)
                try {
                    nativeStopKeyWait();
                } catch (UnsatisfiedLinkError ignored) {
                    // an older libfnative: the game still waits
                }
            });
        } else if (!wanted) {
            if (keyPresser != null) keyPresser.dismiss();
            keyPresser = null;
            keyPresserPut = false;
        }
    }

    // ---- the number pad (NumPad) for the game's number fields; its two keys open the chosen keyboard past it
    private NumPad numPad;
    private boolean numPadBypass;  // the next keyboard asked is the one chosen (the pad's "Клавиатура" / "Символы")

    /**
     * The game's text input is a number field: the game says so itself (SDLWindow::updateTextInput starts the input
     * with SDL_TEXTINPUT_TYPE_NUMBER for a TextField set numeric; SDL gives it as TYPE_CLASS_NUMBER), or the loader
     * saw the field (textnum.c).
     */
    private boolean numberField(int inputType) {
        if (externalInput) return false;  // a keyboard plugged in types the digits
        if ((inputType & android.text.InputType.TYPE_MASK_CLASS) == android.text.InputType.TYPE_CLASS_NUMBER) return true;
        try {
            return nativeTextNumeric() == 1;
        } catch (UnsatisfiedLinkError e) {
            return false;
        }
    }

    private void showNumPad() {
        if (numPad == null) {
            numPad = new NumPad(this, () -> {
                ownKeyboardClosed = true;  // a tap of the game's field brings it back (ownKeyboardAfterTap)
                hideNumPad();
            }, symbols -> {
                hideNumPad();
                numPadBypass = true;
                org.libsdl.app.SDLActivity.showTextInput(symbols ? android.text.InputType.TYPE_CLASS_NUMBER
                        : android.text.InputType.TYPE_CLASS_TEXT, 0, 0, 1, 1);
            });
            RelativeLayout.LayoutParams p = new RelativeLayout.LayoutParams(NumPad.widthPx(this), RelativeLayout.LayoutParams.WRAP_CONTENT);
            p.addRule(RelativeLayout.ALIGN_PARENT_RIGHT);
            p.addRule(RelativeLayout.CENTER_VERTICAL);
            p.rightMargin = dp(76);  // clear of the right column of keys
            mLayout.addView(numPad, p);
        }
        if (keyboardShown()) hideKeyboard();  // the system one
        if (ownKeyboard != null && ownKeyboard.shown()) ownKeyboard.hide();
        ownKeyboardClosed = false;
        numPad.setVisibility(View.VISIBLE);
        numPad.bringToFront();
        liftCorner();
        hudHandler.removeCallbacks(ownKeyboardWatch);
        hudHandler.postDelayed(ownKeyboardWatch, 250);
    }

    private void hideNumPad() {
        if (numPad != null) numPad.setVisibility(View.GONE);
    }

    private boolean numPadShown() {
        return numPad != null && numPad.getVisibility() == View.VISIBLE;
    }

    /** A moment after a keyboard was asked: the game may mark the field a number field just after asking. */
    private final Runnable numberCheck = () -> {
        if (!numPadShown() && numberField(0) && (keyboardShown() || (ownKeyboard != null && ownKeyboard.shown()))) showNumPad();
    };

    private int lastInputType;  // the game's last text input's type (a tap of its field after ✕ asks again with it)

    @Override
    protected boolean showOwnKeyboard(int inputType) {
        if (inputType != 0) lastInputType = inputType;
        AppLog.i("text input asked (type 0x" + Integer.toHexString(inputType) + "): " + (ownKeyboardOn() ? "own keyboard" : "system keyboard"));
        hudHandler.removeCallbacks(numberCheck);
        if (numPadBypass) numPadBypass = false;  // the pad's keyboard keys: the chosen keyboard
        else {
            if (numberField(inputType)) {
                showNumPad();
                return true;
            }
            if (numPadShown()) return true;  // a call while the pad is up (the game does that): as it is
            hudHandler.postDelayed(numberCheck, 150);
        }
        if (!ownKeyboardOn()) return false;
        if (keyboardShown()) hideKeyboard();  // the system one, if it was up
        ownKeyboard.setSkin(skin);
        ownKeyboardClosed = false;
        if (!ownKeyboard.shown()) ownKeyboard.show(inputType);  // a call while up (the game does that): as it is
        hudHandler.removeCallbacks(ownKeyboardWatch);
        hudHandler.postDelayed(ownKeyboardWatch, 250);
        return true;
    }

    /** While the own keyboard is up: it goes when the game's input ends (a field left, Enter in the chat). */
    private final Runnable ownKeyboardWatch = new Runnable() {
        @Override
        public void run() {
            if ((ownKeyboard == null || !ownKeyboard.shown()) && !numPadShown()) return;
            int wanted;
            try {
                wanted = nativeTextWanted();
            } catch (UnsatisfiedLinkError e) {
                wanted = -1;
            }
            if (wanted == 0) hideOwnKeyboard();
            else hudHandler.postDelayed(this, 250);
        }
    };

    @Override
    protected void hideOwnKeyboard() {
        ownKeyboardClosed = false;
        hideNumPad();
        if (ownKeyboard != null) ownKeyboard.hide();
        liftCorner();
    }

    /** The gear, the walkie-talkie and the chat lines (bottom right) stand above the own keyboard while it is up. */
    private void liftCorner() {
        float y = ownKeyboard != null && ownKeyboard.shown() ? -ownKeyboard.getHeight() : 0;
        for (View v : new View[] {gearView, micView, netChat != null ? netChat.overlay() : null})
            if (v != null) v.setTranslationY(y);
    }

    /** After a tap of the game: the keyboard the user put away comes back if the game still types (a field tapped). */
    private void ownKeyboardAfterTap() {
        if (!ownKeyboardClosed) return;
        hudHandler.postDelayed(() -> {
            int wanted;
            try {
                wanted = nativeTextWanted();
            } catch (UnsatisfiedLinkError e) {
                wanted = 0;
            }
            if (ownKeyboardClosed && wanted == 1) showOwnKeyboard(lastInputType);
        }, 300);
    }

    /** Whether the screen keyboard is on screen (the window's IME insets; SDL's text field focused as a fallback). */
    boolean keyboardShown() {
        View decor = getWindow().getDecorView();
        if (android.os.Build.VERSION.SDK_INT >= 30 && decor.getRootWindowInsets() != null)
            return decor.getRootWindowInsets().isVisible(android.view.WindowInsets.Type.ime());
        return mTextEdit != null && mTextEdit.hasFocus() && mTextEdit.getWidth() > 0;
    }

    /**
     * Puts the keyboard away but leaves the text input on: told "focus lost", SDL stopped the input, the game's
     * field still had focus and the game started it again 33 ms later — the keyboard came back (keyboard.log,
     * v0.87). SDL is told only that the keyboard is hidden.
     */
    void hideKeyboard() {
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        View token = mTextEdit != null ? mTextEdit : getWindow().getDecorView();
        if (imm != null) imm.hideSoftInputFromWindow(token.getWindowToken(), 0);
        SDLActivity.onNativeScreenKeyboardHidden();
    }

    // ---- a real mouse: Android's pointer hidden (on all our views, and SDL's game cursor), our cursor drawn on top
    // where the mouse is, and every mouse event goes to the game with the picture's scale and lift (SDL's own
    // hover path did not scale: the game's cursor and clicks were apart). Our menus get the mouse as usual.

    MouseCursor mouseCursor;

    private static boolean isMouse(MotionEvent e) {
        return e.getPointerCount() > 0 && e.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE;
    }

    /** Our own screens open (the mouse is for them then): the gear menu, the tutorial, the quick bar panel. */
    private boolean ourUiOpen() {
        return menuOpen() || editorOpen() || (tutorial != null && tutorial.getVisibility() == View.VISIBLE)
                || (qb.qbLayer != null && qb.qbLayer.getVisibility() == View.VISIBLE);
    }

    private boolean onView(View v, float x, float y) {
        if (v == null || v.getVisibility() != View.VISIBLE) return false;
        int[] a = new int[2];
        v.getLocationInWindow(a);
        return x >= a[0] && x < a[0] + v.getWidth() && y >= a[1] && y < a[1] + v.getHeight();
    }

    private void mouseToGame(int buttons, int action, float x, float y) {
        float bx = mSurface != null ? mSurface.toBufferX(surfaceX(x)) : x, by = mSurface != null ? mSurface.toBufferY(surfaceY(y)) : y;
        SDLActivity.onNativeMouse(buttons, action, bx, by, false);
    }

    // a captured mouse (a mouse is plugged in): Android sends only movement; our cursor moves by it times the
    // sensitivity (gear menu), the system pointer never shows. Clicks on our screens are handed to them as touches.
    private boolean mousePresent, uiPress;
    private long uncapturedSince;  // a mouse event without the capture: since when
    float mouseSens = 1.5f;  // the default sensitivity: 150 %
    private int mouseButtons2;
    private long uiDownTime;

    private void captureMouse() {
        if (mSurface == null || !mousePresent || mSurface.hasPointerCapture()) return;
        mSurface.setOnCapturedPointerListener((v, e) -> onCapturedMouse(e));
        // the capture is the window's: no need to take the focus from a text field the game types into
        if (getCurrentFocus() == null) mSurface.requestFocus();
        mSurface.requestPointerCapture();
    }

    /**
     * Captured mouse events the focused view did not take (the focus on one of our views or SDL's text field, not
     * the surface with the listener): Android hands them on as trackball events. Before v0.127 they were lost:
     * the cursor stopped, then jumped.
     */
    @Override
    public boolean dispatchTrackballEvent(MotionEvent e) {
        if (e.isFromSource(android.view.InputDevice.SOURCE_MOUSE_RELATIVE)) return onCapturedMouse(e);
        return super.dispatchTrackballEvent(e);
    }

    private void uiTouch(int action) {
        long now = android.os.SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) uiDownTime = now;
        MotionEvent t = MotionEvent.obtain(uiDownTime, now, action, mouseCursor.x, mouseCursor.y, 0);
        t.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        super.dispatchTouchEvent(t);
        t.recycle();
    }

    private boolean onCapturedMouse(MotionEvent e) {
        uncapturedSince = 0;  // captured again
        if (mouseCursor == null) return false;
        View decor = getWindow().getDecorView();
        float x = mouseCursor.x < 0 ? decor.getWidth() / 2f : mouseCursor.x, y = mouseCursor.x < 0 ? decor.getHeight() / 2f : mouseCursor.y;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_HOVER_MOVE: {
                // all the movement: a fast mouse (1000 Hz) sends many moves per event, the earlier ones in its
                // history (only the last one was used before v0.127: the cursor crawled)
                float dx = e.getX(), dy = e.getY();
                for (int h = 0; h < e.getHistorySize(); h++) {
                    dx += e.getHistoricalX(h);
                    dy += e.getHistoricalY(h);
                }
                x = Math.max(0, Math.min(decor.getWidth() - 1, x + dx * mouseSens));
                y = Math.max(0, Math.min(decor.getHeight() - 1, y + dy * mouseSens));
                mouseCursor.at(x, y);
                if (uiPress) uiTouch(MotionEvent.ACTION_MOVE);
                else if (!ourUiOpen()) mouseToGame(mouseButtons2, MotionEvent.ACTION_MOVE, x, y);
                return true;
            }
            case MotionEvent.ACTION_BUTTON_PRESS: {
                mouseCursor.at(x, y);
                int state = e.getButtonState();
                if (ourUiOpen() || onView(gearView, x, y) || onView(micView, x, y)) {
                    if (!uiPress && (state & MotionEvent.BUTTON_PRIMARY) != 0) {
                        uiPress = true;
                        uiTouch(MotionEvent.ACTION_DOWN);
                    }
                } else {
                    mouseButtons2 = state;
                    mouseToGame(state, MotionEvent.ACTION_DOWN, x, y);
                }
                return true;
            }
            case MotionEvent.ACTION_BUTTON_RELEASE: {
                int state = e.getButtonState();
                if (uiPress) {
                    if ((state & MotionEvent.BUTTON_PRIMARY) == 0) {
                        uiPress = false;
                        uiTouch(MotionEvent.ACTION_UP);
                    }
                } else {
                    mouseButtons2 = state;
                    mouseToGame(state, MotionEvent.ACTION_UP, x, y);
                }
                return true;
            }
            case MotionEvent.ACTION_SCROLL:
                if (!ourUiOpen())
                    SDLActivity.onNativeMouse(mouseButtons2, MotionEvent.ACTION_SCROLL,
                            e.getAxisValue(MotionEvent.AXIS_HSCROLL), e.getAxisValue(MotionEvent.AXIS_VSCROLL), false);
                return true;
        }
        return true;
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) captureMouse();  // the capture ends with the focus (a dialog, the keyboard)
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        // a real gamepad's sticks, analog triggers and hat d-pad: straight to SDL. SDL takes them only in its
        // surface's listener, and Android gives them to the focused view — one of ours (keys, menu) on top of
        // the surface, so the sticks did nothing while the buttons (key events) worked
        if ((e.getSource() & android.view.InputDevice.SOURCE_CLASS_JOYSTICK) != 0 && e.getActionMasked() == MotionEvent.ACTION_MOVE
                && org.libsdl.app.SDLControllerManager.fnJoysticksReady  // SDL's joystick handler exists
                && org.libsdl.app.SDLControllerManager.isDeviceSDLJoystick(e.getDeviceId()))
            return org.libsdl.app.SDLControllerManager.handleJoystickMotionEvent(e);
        if (isMouse(e) && mousePresent && mSurface != null && !mSurface.hasPointerCapture()) {
            // the capture ended (the focus went away and came back): the system pointer's place is not ours —
            // our cursor stays, the capture comes back. If it does not within a second, the mouse goes on
            // uncaptured (the old way) rather than not at all.
            long now = android.os.SystemClock.uptimeMillis();
            if (uncapturedSince == 0) uncapturedSince = now;
            captureMouse();
            if (now - uncapturedSince < 1000) return true;
        }
        if (isMouse(e)) {
            if (mouseCursor != null) mouseCursor.at(e.getX(), e.getY());
            if (!ourUiOpen()) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_SCROLL:
                        SDLActivity.onNativeMouse(e.getButtonState(), MotionEvent.ACTION_SCROLL,
                                e.getAxisValue(MotionEvent.AXIS_HSCROLL), e.getAxisValue(MotionEvent.AXIS_VSCROLL), false);
                        return true;
                    case MotionEvent.ACTION_HOVER_ENTER:
                    case MotionEvent.ACTION_HOVER_MOVE:
                        mouseToGame(e.getButtonState(), MotionEvent.ACTION_MOVE, e.getX(), e.getY());
                        return true;
                    case MotionEvent.ACTION_BUTTON_PRESS:
                    case MotionEvent.ACTION_BUTTON_RELEASE:
                        return true;  // the buttons come as touches too (dispatchTouchEvent)
                }
            }
        }
        return super.dispatchGenericMotionEvent(e);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (isMouse(ev)) {
            if (mouseCursor != null) mouseCursor.at(ev.getX(), ev.getY());
            // pressed and dragged with the mouse: straight to the game (not the stick, not the keys) — but the gear
            // and our open screens take their clicks
            if (!ourUiOpen() && !onView(gearView, ev.getX(), ev.getY()) && !onView(micView, ev.getX(), ev.getY())) {
                mouseToGame(ev.getButtonState(), ev.getActionMasked(), ev.getX(), ev.getY());
                return true;
            }
        }
        else if (ev.getActionMasked() == MotionEvent.ACTION_DOWN && mouseCursor != null && mouseCursor.x >= 0) {
            mouseCursor.at(-1, -1);  // a finger again: the mouse's cursor goes until the mouse moves
            if (cursorPad != null) cursorPad.invalidate();
        }
        if (tutorial != null && tutorial.getVisibility() == View.VISIBLE) tutorial.observe(ev);
        if (ev.getActionMasked() == MotionEvent.ACTION_UP && ownKeyboardClosed && !ourUiOpen()) ownKeyboardAfterTap();
        boolean onKeys = keyColumn != null && customKeys != null && keyColumn == customKeys.layer
                ? customKeys.onKey(ev.getRawX(), ev.getRawY())
                : padsInUse() ? pads.onElement(ev.getRawX(), ev.getRawY()) : ev.getX() <= dp(80);
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN && !onKeys && !editorOpen() && keyboardLift == 0
                && !onView(ownKeyboard, ev.getX(), ev.getY())) {  // typing on the own keyboard is not a touch of the game
            lastGameTouchY = ev.getY();  // a touch of the game (right of the key column): the field typed into
            lastGameTouchX = ev.getX();
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && editorOpen()) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                if (padEditor != null && padEditor.shown()) padEditor.back();
                else if (gamepadEditor != null && gamepadEditor.shown()) gamepadEditor.back();
                else if (driveEditor != null && driveEditor.shown()) driveEditor.back();
                else if (driveCodeEditor != null && driveCodeEditor.shown()) driveCodeEditor.back();
                else controlsEditor.back();
            }
            return true;
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && tutorial != null && tutorial.getVisibility() == View.VISIBLE) {
            if (event.getAction() == KeyEvent.ACTION_UP) tutorial.finish();
            return true;
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && menuOpen()) {
            if (event.getAction() == KeyEvent.ACTION_UP) showMenu(false);
            return true;
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && ownKeyboard != null && (ownKeyboard.shown() || ownBackTaken)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) ownBackTaken = true;
            else if (event.getAction() == KeyEvent.ACTION_UP && ownBackTaken) {
                ownBackTaken = false;
                ownKeyboardClosed = true;
                ownKeyboard.hide();
                liftCorner();
            }
            return true;
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && (backTaken || keyboardShown())) {
            // the keyboard is up but SDL's text field did not get back first: the same single path
            if (backPreIme(event)) return true;
            if (event.getAction() == KeyEvent.ACTION_DOWN && keyboardShown()) {
                backTaken = true;
                return true;
            }
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0)
                SDLActivity.onNativeKeyDown(KeyEvent.KEYCODE_ESCAPE);
            else if (event.getAction() == KeyEvent.ACTION_UP)
                SDLActivity.onNativeKeyUp(KeyEvent.KEYCODE_ESCAPE);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        SDLActivity.onNativeKeyDown(KeyEvent.KEYCODE_ESCAPE);
        SDLActivity.onNativeKeyUp(KeyEvent.KEYCODE_ESCAPE);
    }

    // ---- "Работать в фоне" ("Производительность"): with it the game and the network go on behind other apps (libfnsdl
    // background.c: 30 FPS without the window, sound paused; KeepRunningService keeps the process alive); without it the
    // game waits as before.
    private static native void nativeSetBackground(boolean background, boolean run);
    static volatile boolean inBackground;  // the voice of other players is not played then either

    private boolean backgroundRunWanted() {
        return gamePrefs().getBoolean("backgroundRun", false);
    }

    private void setBackground(boolean bg) {
        inBackground = bg;
        org.libsdl.app.SDLControllerManager.fnBackground = bg;  // no rumble in the background (no sound either)
        if (bg) {  // a rumble that is on now stops at once
            android.os.Vibrator v = (android.os.Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v != null) v.cancel();
        }
        boolean run = backgroundRunWanted();
        try {
            nativeSetBackground(bg, run);
        } catch (UnsatisfiedLinkError ignored) {
            // no loader
        }
        KeepRunningService.start(this, bg && run);
    }

    @Override
    protected void onResume() {
        super.onResume();
        AppLog.i("resume");
        setBackground(false);
    }

    @Override
    protected void onPause() {
        AppLog.i("pause (background run " + (backgroundRunWanted() ? "on" : "off") + ")");
        setBackground(true);
        if (awards != null) awards.collect();
        if (pads != null) pads.releaseAll();  // nothing stays held while the game is away
        if (netPage != null) netPage.onPause();  // the camera
        if (netChat != null) netChat.onPause();  // the mic
        super.onPause();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == NetPage.REQ_CAMERA) {  // ours, not SDL's
            if (netPage != null) netPage.onCameraPermission(grantResults.length > 0 && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED);
            return;
        }
        if (requestCode == NetChat.REQ_MIC) {
            if (netChat != null) netChat.onMicPermission(grantResults.length > 0 && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED);
            return;
        }
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    @Override
    protected void onDestroy() {
        if (netPage != null) netPage.destroy();  // the players get a goodbye, the router's mapping goes
        if (netChat != null) netChat.destroy();
        KeepRunningService.start(this, false);
        if (steam != null) steam.stop();
        if (hud != null) hud.stop();
        if (bench != null) bench.stop();
        hudHandler.removeCallbacks(gameStateTick);
        hudHandler.removeCallbacks(restartTick);  // re-posts itself every 0.5 s: it held this activity after the end
        hudHandler.removeCallbacks(ownKeyboardWatch);
        if (customKeys != null) customKeys.close();
        if (pads != null) pads.remove();
        if (self == this) self = null;
        AppLog.i("destroy");
        AppLog.stop();
        super.onDestroy();
    }

    private void tellSurfaceOver() {
        try {
            nativeSetSurfaceOver(Math.max(1f, outputScale));
        } catch (UnsatisfiedLinkError ignored) {
            // the game library is not loaded yet: told again with the FPS limit
        }
    }

    void applyOutputScale(int viewW, int viewH) {
        if (viewW <= 0 || viewH <= 0) return;
        tellSurfaceOver();
        if (Math.abs(outputScale - 1f) < 0.001f) {  // native size again (after a live change); above 1: more pixels
            if (fixedW != 0) mSurface.getHolder().setSizeFromLayout();
            fixedW = fixedH = 0;
            return;
        }
        int w = Math.max(1, Math.round(viewW * outputScale)), h = Math.max(1, Math.round(viewH * outputScale));
        if (w == fixedW && h == fixedH) return;
        fixedW = w;
        fixedH = h;
        mSurface.getHolder().setFixedSize(w, h);
    }

    // ---- key styles (KeyStyles: the looks), picked in a scrolling list at the right edge.

    KeyStyle style = STYLES[0];  // Tutorial.java reads it
    private final java.util.List<TextView> styledKeys = new java.util.ArrayList<>();
    private View modeGroup;
    Stick stickView;
    android.widget.CheckBox[] styleBoxes;
    private View stylePanel;

    /** Key / panel background: gradient with an edge, effect, bevel lines. */
    android.graphics.drawable.Drawable background(KeyStyle s, boolean pressed, boolean panel) {
        return background(s, pressed, panel, true);
    }

    android.graphics.drawable.Drawable background(KeyStyle s, boolean pressed, boolean panel, boolean round) {
        if (round && s.circle && !panel) return new CircleBg(this, s, pressed);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                panel ? new int[] {s.panelTop, s.panelBottom} : pressed ? new int[] {s.pTop, s.pBottom} : new int[] {s.top, s.bottom});
        g.setCornerRadius(dp((float) s.radius));
        if (s.strokeDp > 0) g.setStroke(dp(s.strokeDp), pressed ? s.pStroke : s.stroke);
        java.util.List<android.graphics.drawable.Drawable> layers = new java.util.ArrayList<>();
        layers.add(g);
        if (!panel && s.effect != FX_NONE && !(pressed && s.effect == FX_GLOW)) layers.add(new Effect(s, getResources().getDisplayMetrics().density));
        int first = layers.size();
        boolean bevel = !pressed && (s.highlight != 0 || s.lowlight != 0);
        if (bevel) {
            // a light line inside the top edge, a dark one inside the bottom edge
            android.graphics.drawable.GradientDrawable hi = new android.graphics.drawable.GradientDrawable(),
                    lo = new android.graphics.drawable.GradientDrawable();
            hi.setColor(s.highlight);
            lo.setColor(s.lowlight);
            layers.add(hi);
            layers.add(lo);
        }
        if (layers.size() == 1) return g;
        android.graphics.drawable.LayerDrawable l = new android.graphics.drawable.LayerDrawable(
                layers.toArray(new android.graphics.drawable.Drawable[0]));
        if (bevel) {
            int e = dp(s.strokeDp), side = e + dp(Math.max(1, s.radius / 2));
            l.setLayerInset(first, side, e, side, 0);
            l.setLayerHeight(first, dp(1));
            l.setLayerGravity(first, Gravity.TOP | Gravity.FILL_HORIZONTAL);
            l.setLayerInset(first + 1, side, 0, side, e);
            l.setLayerHeight(first + 1, dp(1));
            l.setLayerGravity(first + 1, Gravity.BOTTOM | Gravity.FILL_HORIZONTAL);
        }
        return l;
    }

    void styleText(TextView t, KeyStyle s, int color, boolean shadow) {
        t.setTextColor(color);
        t.setTypeface(s.mono ? android.graphics.Typeface.MONOSPACE : android.graphics.Typeface.DEFAULT,
                s.bold ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        if (shadow && s.shadow) t.setShadowLayer(dp(2f), 0, dp(1f), 0xCC000000);
        else t.setShadowLayer(0, 0, 0, 0);
    }

    /** Draws a key in style s: background, label, and in icon styles an icon over a small label. */
    void paintKeyAs(TextView t, KeyStyle s, boolean pressed) {
        t.setBackground(background(s, pressed, false));
        // the key's own label is kept in the content description (the text may be CAPS or empty)
        if (t.getContentDescription() == null) t.setContentDescription(t.getText());
        String label = t.getContentDescription().toString();
        int color = pressed ? s.pText : s.text;
        int iconInk = pressed || s.iconColor == 0 ? color : s.iconColor;
        KeyIcon icon = s.icons ? new KeyIcon(label, iconInk, s.iconSet) : null;
        if (icon != null && !icon.empty()) {
            icon.setBounds(0, 0, dp(s.iconDp), dp(s.iconDp));
            t.setCompoundDrawables(null, icon, null, null);
            t.setText(s.noLabel ? "" : s.caps ? Tr.t(label).toUpperCase(java.util.Locale.ROOT) : Tr.t(label));
            t.setTextSize(s.caps ? 8.5f : 9);
            t.setPadding(0, s.noLabel ? 0 : dp(2), 0, 0);
        } else {
            t.setCompoundDrawables(null, null, null, null);
            t.setText(s.caps ? Tr.t(label).toUpperCase(java.util.Locale.ROOT) : Tr.t(label));
            t.setTextSize(label.length() > 4 ? 13 : 14);
            t.setPadding(0, 0, 0, 0);
        }
        styleText(t, s, color, !pressed);
    }

    /** Draws a key in the current style; remembers the state for restyling. */
    void paintKey(View v, boolean pressed) {
        v.setTag(pressed);
        if (!(v instanceof TextView)) { v.setBackground(background(style, pressed, false)); return; }
        TextView t = (TextView) v;
        if (!styledKeys.contains(t)) styledKeys.add(t);
        paintKeyAs(t, style, pressed);
    }

    /** Panel (picker, touch/cursor switch) background and its labels/checkboxes. */
    private void paintPanel(android.view.ViewGroup g) {
        g.setBackground(background(style, false, true));
        tintGroup(g);
    }

    void tintGroup(android.view.ViewGroup g) {
        for (int k = 0; k < g.getChildCount(); k++) {
            View c = g.getChildAt(k);
            if ("preview".equals(c.getTag()) || "tab".equals(c.getTag())) continue;  // previews and tabs keep their own look
            if (c instanceof android.widget.CompoundButton)
                ((android.widget.CompoundButton) c).setButtonTintList(android.content.res.ColorStateList.valueOf(style.accent));
            if (c instanceof TextView) styleText((TextView) c, style, style.panelText, true);
            else if (c instanceof android.view.ViewGroup) tintGroup((android.view.ViewGroup) c);
        }
    }

    void applyStyle(int i) {
        style = STYLES[Math.max(0, Math.min(STYLES.length - 1, i))];
        getSharedPreferences("game", MODE_PRIVATE).edit().putString("keyStyleName", style.name).apply();
        for (TextView t : styledKeys) paintKey(t, Boolean.TRUE.equals(t.getTag()));
        if (!skinned()) {  // the menu in the game's look keeps it (the themes are the keys')
            if (modeGroup != null) paintPanel((android.view.ViewGroup) modeGroup);
            if (stylePanel != null) paintPanel((android.view.ViewGroup) stylePanel);
            if (stylePanel != null && stylePanel.getBackground() != null) stylePanel.getBackground().setAlpha(225);  // see-through
        }
        picker.paintTabs();
        paintMenuTabs();
        applySkin();
        if (stickView != null) stickView.invalidate();
        if (wheelPopup != null) wheelPopup.invalidate();
    }

    // ---- the gear (bottom-right corner) and its menu over the on-screen keys:
    // Управление (touch / cursor; the key themes in a window from there), Производительность (HUD), Графика, Сеть (NetPage), Чат (NetChat).

    private View menuScrim, menuPanel;
    private final View[] menuPages = new View[6];
    private NetPage netPage;

    org.libsdl.app.SDLSurface surface() {
        return mSurface;
    }

    /** The game folder: args[0] is <game>/bin/arm64/factorio. */
    File gameDir() {
        String[] args = getArguments();
        if (args.length == 0) return null;
        File bin = new File(args[0]).getParentFile();
        return bin != null && bin.getParentFile() != null ? bin.getParentFile().getParentFile() : null;
    }

/** A setting this process was started with (the launcher's "--fn-env KEY=VALUE" arguments), or null. */
    String startedWith(String key) {
        String[] args = getIntent().getStringArrayExtra(EXTRA_ARGS);
        if (args != null)
            for (String a : args)
                if (a.startsWith(key + "=")) return a.substring(key.length() + 1);
        return null;
    }

    NetPage netPage() {
        return netPage;
    }
    private NetChat netChat;
    private TextView[] menuTabs;
    private int menuPage;

    private boolean menuOpen() {
        return menuPanel != null && menuPanel.getVisibility() == View.VISIBLE;
    }

    private void showMenu(boolean on) {
        menuScrim.setVisibility(on ? View.VISIBLE : View.GONE);
        menuPanel.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on && menuPage == 5) awards.opened();
        if (on) graphics.refresh();  // what runs now (written by the game after the menu was made)
        if (!on && netPage != null) netPage.onPause();  // the camera closes with the menu
        if (!on && netChat != null) {  // the chat's keyboard goes with the menu
            View f = getCurrentFocus();
            if (f instanceof android.widget.EditText)
                ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(f.getWindowToken(), 0);
        }
    }

    /** Controls of a switched-off option drawn pale (the game's theme draws a disabled slider as an enabled one). */
    static void dimOff(boolean on, View... views) {
        for (View v : views) v.setAlpha(on ? 1f : 0.4f);
    }

    /** A gear menu button as on the network page: full width, 13 sp, at least 40 dp high. */
    android.widget.Button menuButton(String text) {
        android.widget.Button b = new android.widget.Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(13);
        b.setMinHeight(dp(40));
        b.setMinimumHeight(dp(40));
        b.setPadding(dp(10), dp(6), dp(10), dp(6));
        return b;
    }

    static LinearLayout.LayoutParams fullWidth(int top) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        l.topMargin = top;
        return l;
    }

    // ---- "Графика": the launcher's resolution settings, changed live. The surface size (output) is set here; the
    // render scale goes to libfnsdl (fn_upscale.c) through libfnative. Saved in the launcher's settings (multi-process
    // read there), so the next start uses them too.
    static native void nativeSetRenderScale(float scale, boolean gsr);
    private static native void nativeSetSurfaceOver(float over);  // above 1: the renderer itself makes the picture as large as the screen

    // ---- the game's sound volume (1 = as set in the game): the walkie-talkie lowers it while someone talks (NetChat);
    // libfnsdl moves the game's audio devices to it smoothly
    private static native void nativeSetGameVolume(float v);
    private static native void nativeSetSoundBits(int bits);  // loader/sound.c

    static void setGameVolume(float v) {
        try {
            nativeSetGameVolume(v);
        } catch (UnsatisfiedLinkError ignored) {
            // no loader
        }
    }

    @SuppressWarnings("deprecation")  // MODE_MULTI_PROCESS: the launcher (another process) reads these again
    android.content.SharedPreferences launcherPrefs() {
        return getSharedPreferences("launcher", MODE_MULTI_PROCESS);
    }

    // ---- auto-rotate ("Графика"): on = the screen follows the phone (all four sides, the phone's rotation lock not
    // asked); off (the default) = the side it shows now stays, however the phone turns — also at the next start
    // (prefs rotationLock; never chosen: landscape, keys on top)

    /** The side the screen shows now, as an ActivityInfo orientation (phones and tablets: from the natural side). */
    int currentOrientation() {
        int rot = getWindowManager().getDefaultDisplay().getRotation();
        android.graphics.Point size = new android.graphics.Point();
        getWindowManager().getDefaultDisplay().getRealSize(size);
        boolean wide = size.x > size.y, sideways = rot == android.view.Surface.ROTATION_90 || rot == android.view.Surface.ROTATION_270;
        boolean naturalWide = wide != sideways;  // a tablet's natural side is landscape
        int[] phone = {android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT, android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE};
        return phone[(rot + (naturalWide ? 1 : 0)) & 3];
    }

    android.content.SharedPreferences gamePrefs() {
        return getSharedPreferences("game", MODE_PRIVATE);
    }

    /** Fixed by default (0.448): landscape with the phone's power and volume keys on top, as most hold it. */
    static final int DEFAULT_ORIENTATION = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;

    void applyRotation() {
        if (gamePrefs().getBoolean("autoRotate", false)) setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
        else setRequestedOrientation(gamePrefs().getInt("rotationLock", DEFAULT_ORIENTATION));
    }

    /** SDL asks for an orientation when the game's window opens: ours (auto-rotate setting) instead. */
    @Override
    public void setOrientationBis(int w, int h, boolean resizable, String hint) {
        runOnUiThread(this::applyRotation);
    }

    private void showMenuPage(int i) {
        if (i != menuPage && netPage != null) netPage.onPause();  // leaving the network page: the camera closes
        menuPage = i;
        if (i == 5 && menuPanel != null && menuPanel.getVisibility() == View.VISIBLE) awards.opened();
        getSharedPreferences("game", MODE_PRIVATE).edit().putInt("menuPage2", i).apply();
        for (int k = 0; k < menuPages.length; k++) menuPages[k].setVisibility(k == i ? View.VISIBLE : View.GONE);
        paintMenuTabs();
        TextView tab = menuTabs[i];  // the row scrolls when the tabs do not fit: the chosen one is seen whole
        tab.post(() -> tab.requestRectangleOnScreen(new android.graphics.Rect(0, 0, tab.getWidth(), tab.getHeight())));
    }

    private void paintMenuTabs() {
        if (menuTabs == null) return;
        for (int t = 0; t < menuTabs.length; t++) {
            paintTab(menuTabs[t], t == menuPage);
            // the game's look: the chosen tab reaches down over the pages' frame edge into them (its bottom has
            // the pages' colour); the others end at the edge (pagesTop pulls the pages up under the tab row)
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) menuTabs[t].getLayoutParams();
            int h = dp(36) + (skinned() && t == menuPage ? skin.px(8) : 0);
            if (lp.height != h) {
                lp.height = h;
                menuTabs[t].setLayoutParams(lp);
            }
        }
        if (netPage != null) netPage.paintTabs(skinned() ? skin : null);  // its own two tabs follow the theme too
    }

    /** The gap between the tab row and the pages (negative: the pages go up under the row, which is then drawn
     * over them: the chosen tab reaches in). */
    private void pagesTop(int gap) {
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) menuPagesBox.getLayoutParams();
        lp.topMargin = gap;
        menuPagesBox.setLayoutParams(lp);
        if (menuHead != null) menuHead.setTranslationZ(gap < 0 ? 1f : 0f);
    }

    /** A tab in the menu's look (the gear menu's own row, the network page's two). */
    void paintTab(TextView t, boolean on) {
        if (skinned()) skinTab(t, on);
        else {
            t.setBackground(background(style, on, false, false));
            styleText(t, style, on ? style.pText : style.text, !on);
        }
    }

    // ---- the "Factorio" theme: the menu in the game's own look (FactorioSkin, the game's sprites and fonts)
    FactorioSkin skin;
    private View menuTabRow, menuTitleRow, menuGrip, menuCloseMark, menuPagesBox, menuHead;
    private TextView menuTitle;
    private android.widget.ImageView menuCloseBtn;
    boolean skinOn;

    /** The menu and its windows in the game's look: always when its sprites are there (the themes are the keys' only). */
    boolean skinned() {
        return skin != null;  // not skinOn: that is set after the menu is built, its buttons would take the keys' theme
    }

    void skinTab(TextView t, boolean on) {
        t.setBackground(skin.tab(on));
        t.setTypeface(skin.semibold);
        t.setTextColor(on ? FactorioSkin.CAPTION : 0xFF000000);
        t.setShadowLayer(0, 0, 0, 0);
    }

    /** The menu in the game's look (the key themes no longer change it); without the game's sprites the theme's colours. */
    private void applySkin() {
        boolean on = skin != null && menuPanel != null;  // whatever the keys' theme: the themes are the keys' only
        if (!on && !skinOn) return;
        skinOn = on;
        if (menuTitleRow != null) menuTitleRow.setVisibility(on ? View.VISIBLE : View.GONE);
        if (menuCloseMark != null) menuCloseMark.setVisibility(on ? View.GONE : View.VISIBLE);
        if (on) {
            menuPanel.setBackground(skin.frame());  // opaque, as the game's windows
            menuPanel.setPadding(skin.px(16), skin.px(8), skin.px(16), skin.px(16));
            menuTitle.setTypeface(skin.bold);
            menuTitle.setTextColor(FactorioSkin.CAPTION);
            menuTitle.setShadowLayer(0, 0, 0, 0);
            menuGrip.setBackground(skin.grip());
            menuCloseBtn.setBackground(skin.frameButton());
            menuCloseBtn.setImageDrawable(skin.closeIcon());
            menuCloseBtn.setPadding(skin.px(8), skin.px(8), skin.px(8), skin.px(8));
            menuPagesBox.setBackground(skin.tabbed());
            if (menuTabRow != null) menuTabRow.setPadding(skin.px(12), 0, 0, 0);  // the game's tab_container: the first tab is not at the frame's corner
            pagesTop(-skin.px(8));
            menuPagesBox.setPadding(skin.px(16), skin.px(12), skin.px(16), skin.px(12));
            skin.skin(menuPagesBox);
        } else {
            skin.restore();
            menuPanel.setPadding(dp(8), dp(6), dp(8), dp(8));
            menuPagesBox.setBackground(null);
            if (menuTabRow != null) menuTabRow.setPadding(0, 0, 0, 0);
            pagesTop(dp(8));
            menuPagesBox.setPadding(0, 0, 0, 0);
            if (stylePanel != null) paintPanel((android.view.ViewGroup) stylePanel);
            if (stylePanel != null && stylePanel.getBackground() != null) stylePanel.getBackground().setAlpha(225);
        }
        picker.paintTabs();
        paintMenuTabs();
    }

    // ---- the FPS limit (gear menu -> Performance): libfnsdl waits before each swap (libfnative's fn_fps_limit)
    private static final int[] FPS_STEPS = {20, 25, 30, 35, 40, 45, 50, 55, 0};  // 0: none (the last step)
    private static native void nativeSetFpsLimit(int n);
    private static native void nativeSetFrameGen(int hz);  // the screen's frames a second, 0: off
    private static native void nativeSetFrameGenKind(int kind);  // 0: the world drawn anew, 1: moved with the camera, 2: and what moves in it, 3: the first and two of the last
    private static native void nativeSetEffectsStill(int level);  // 1: smoke, fire, explosions not between; 2: blood too

    /** The frame generator: the Vulkan renderer makes one more between two of the game's (fnsdl/nvk/nvk_fg.h). */
    private boolean frameGen() {
        return vulkanRuns() && gamePrefs().getBoolean("frameGen", false);
    }

    private Boolean vulkanRuns;  // known once the game has said it (vk-status.txt)

    /** Whether the game draws with Vulkan now; the choice in the menu is for its next start. */
    private boolean vulkanRuns() {
        if (vulkanRuns == null) vulkanRuns = GraphicsPage.vulkanNow();
        String asked = startedWith("FN_RENDERER");
        return vulkanRuns != null ? vulkanRuns : asked != null && !asked.equals("gles");
    }

    private Runnable framesRefresh;

    /** The frame generator is grey and cannot be touched while the game does not draw with Vulkan. */
    void framesRefresh() {
        if (framesRefresh != null) framesRefresh.run();
    }

    private static void enableAll(View v, boolean on) {
        v.setEnabled(on);
        if (v instanceof android.view.ViewGroup)
            for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) enableAll(((android.view.ViewGroup) v).getChildAt(i), on);
    }

    /** This chip's NPU has a network of the generator, and this APK has its files (one for each version of the NPU: Updates.pick). */
    private boolean npuKnown() {
        int v = Updates.npu();
        return v > 0 && new java.io.File(getApplicationInfo().nativeLibraryDir, "libQnnHtpV" + v + "Skel.so").exists();
    }

    /** Two light frames beside the native one: four in all. */
    private boolean frameGenFour() {
        int kind = gamePrefs().getInt("frameGenKind", 0);
        return kind == 0 && gamePrefs().getBoolean("frameGenFour", false) || kind == 4 && gamePrefs().getBoolean("frameGenNpuFour", false);
    }

    private String fpsLimitText(int n) {
        return Tr.t("Ограничение FPS: ") + (n > 0 ? String.valueOf(n) : Tr.t("нет"));
    }

    private void applyFpsLimit() {
        try {
            nativeSetFpsLimit(getSharedPreferences("game", MODE_PRIVATE).getInt("fpsLimit", 0));
            nativeSetFrameGen(frameGen() ? Math.max(1, screen == null ? 1 : screen.hz()) : 0);
            nativeSetSurfaceOver(Math.max(1f, outputScale));
            int kind = gamePrefs().getInt("frameGenKind", 0);
            nativeSetFrameGenKind(!frameGenFour() ? kind : kind == 4 ? 5 : 3);
            nativeSetEffectsStill(!gamePrefs().getBoolean("effectsStill", true) ? 0 : gamePrefs().getBoolean("bloodStill", false) ? 2 : 1);
        } catch (UnsatisfiedLinkError ignored) {
            // the game library is not loaded yet: done again once SDL runs
        }
    }

    /** "Графика": frame generation and under it the FPS limit, in one framed box. */
    LinearLayout framesBox() {
        // the FPS limit, changed live: fewer frames, less power; the game's speed (UPS) stays
        TextView fpsText = menuNote("");
        fpsText.setTextSize(15);
        android.widget.SeekBar fpsBar = new android.widget.SeekBar(this);
        fpsBar.setMax(FPS_STEPS.length - 1);
        int limit = gamePrefs().getInt("fpsLimit", 0), at = FPS_STEPS.length - 1;
        for (int i = 0; i < FPS_STEPS.length; i++) if (FPS_STEPS[i] == limit) at = i;
        fpsBar.setProgress(at);
        fpsText.setText(fpsLimitText(FPS_STEPS[at]));
        fpsBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int p, boolean user) {
                int n = FPS_STEPS[Math.max(0, Math.min(FPS_STEPS.length - 1, p))];
                fpsText.setText(fpsLimitText(n));
                getSharedPreferences("game", MODE_PRIVATE).edit().putInt("fpsLimit", n).apply();
                applyFpsLimit();
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) {}
        });
        // frame generation and the FPS limit in a framed box
        LinearLayout limits = kindBox();
        limits.setBackground(PadLook.choiceBox(this, false));
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fl.topMargin = dp(4);
        // the kinds of frame generation, or none (fnsdl/nvk/nvk_fg.h, nvk_warp.h); the native one has its own options under it
        TextView genHead = menuNote(Tr.t("Генератор кадров (Vulkan)"));
        genHead.setTextSize(15);
        limits.addView(genHead, fl);
        TextView needs = menuNote("");  // why it is grey, and what to do
        needs.setTextColor(0xFFFF9F1C);
        limits.addView(needs);
        LinearLayout nativeBox = new LinearLayout(this);
        nativeBox.setOrientation(LinearLayout.VERTICAL);
        nativeBox.setPadding(dp(24), 0, 0, dp(4));
        android.widget.CheckBox four = new android.widget.CheckBox(this), still = new android.widget.CheckBox(this), blood = new android.widget.CheckBox(this);
        four.setText(Tr.t("Ещё ×2: до 240 FPS"));
        still.setText(Tr.t("Дым, огонь и взрывы без генерации"));
        blood.setText(Tr.t("Кровь и ошмётки без генерации"));
        four.setChecked(gamePrefs().getBoolean("frameGenFour", false));
        still.setChecked(gamePrefs().getBoolean("effectsStill", true));
        blood.setChecked(gamePrefs().getBoolean("bloodStill", false));
        blood.setEnabled(still.isChecked());
        for (android.widget.CheckBox c : new android.widget.CheckBox[] {four, still, blood}) {
            c.setTextSize(14);
            nativeBox.addView(c);
            if (c == four) nativeBox.addView(menuNote(Tr.t("Добавляет облегчённые кадры. Экран берёт сколько может.")));
        }
        nativeBox.addView(menuNote(Tr.t("Меньше нагрузка в боях.")));
        four.setOnCheckedChangeListener((b, on) -> {
            gamePrefs().edit().putBoolean("frameGenFour", on).apply();
            applyFpsLimit();
        });
        still.setOnCheckedChangeListener((b, on) -> {
            gamePrefs().edit().putBoolean("effectsStill", on).apply();
            blood.setEnabled(on);
            applyFpsLimit();
        });
        blood.setOnCheckedChangeListener((b, on) -> {
            gamePrefs().edit().putBoolean("bloodStill", on).apply();
            applyFpsLimit();
        });
        LinearLayout npuBox = new LinearLayout(this);
        npuBox.setOrientation(LinearLayout.VERTICAL);
        npuBox.setPadding(dp(24), 0, 0, dp(4));
        android.widget.CheckBox npuFour = new android.widget.CheckBox(this);
        npuFour.setText(Tr.t("Ещё ×2: до 240 FPS"));
        npuFour.setTextSize(14);
        npuFour.setChecked(gamePrefs().getBoolean("frameGenNpuFour", false));
        npuFour.setOnCheckedChangeListener((b, on) -> {
            gamePrefs().edit().putBoolean("frameGenNpuFour", on).apply();
            applyFpsLimit();
        });
        npuBox.addView(npuFour);
        npuBox.addView(menuNote(Tr.t("Добавляет облегчённые кадры. Экран берёт сколько может.")));
        android.widget.RadioGroup gen = new android.widget.RadioGroup(this);
        String[] genNames = {Tr.t("Выключен"), Tr.t("Нативный ×2"), Tr.t("Стандартный ×2"), Tr.t("Облегчённый ×2"), Tr.t("Нейросеть (NPU) ×2")};
        String[] genNotes = {null, Tr.t("Лучшая картинка: кадр рисуется заново. Самый тяжёлый."), Tr.t("Плавно движется всё: и камера, и предметы. Края в движении слегка смазаны."), Tr.t("Самый лёгкий: плавной становится камера. Предметы в движении слегка двоятся."), Tr.t("Пробный: нейросеть сама находит движение по двум кадрам. Не успевает NPU — работает облегчённый.")};
        int[] kinds = {-1, 0, 2, 1, 4};  // as kept and told to the renderer
        int genNow = gamePrefs().getBoolean("frameGen", false) ? gamePrefs().getInt("frameGenKind", 0) : -1;
        for (int i = 0; i < genNames.length; i++) {
            int n = i;
            if (kinds[i] == 4 && !npuKnown()) continue;
            android.widget.RadioButton r = new android.widget.RadioButton(this);
            r.setId(View.generateViewId());
            r.setText(genNames[i]);
            r.setTextSize(15);
            r.setOnClickListener(v -> {
                android.content.SharedPreferences.Editor e = gamePrefs().edit().putBoolean("frameGen", n > 0);
                if (n > 0) e.putInt("frameGenKind", kinds[n]);
                e.apply();
                nativeBox.setVisibility(n == 1 ? View.VISIBLE : View.GONE);
                npuBox.setVisibility(kinds[n] == 4 ? View.VISIBLE : View.GONE);
                applyFpsLimit();
            });
            gen.addView(r);
            if (genNotes[i] != null) gen.addView(menuNote(genNotes[i]));
            if (i == 1) gen.addView(nativeBox);
            if (kinds[i] == 4) gen.addView(npuBox);
            if (kinds[i] == genNow) gen.check(r.getId());
        }
        nativeBox.setVisibility(genNow == 0 ? View.VISIBLE : View.GONE);
        npuBox.setVisibility(genNow == 4 ? View.VISIBLE : View.GONE);
        limits.addView(gen, fl);
        framesRefresh = () -> {
            boolean on = vulkanRuns(), chosen = launcherPrefs().getBoolean("vulkan", false), asked = startedWith("FN_RENDERER") != null && !"gles".equals(startedWith("FN_RENDERER"));
            enableAll(gen, on);
            blood.setEnabled(on && still.isChecked());
            dimOff(on, genHead, gen);
            needs.setVisibility(on ? View.GONE : View.VISIBLE);
            needs.setText(!chosen ? Tr.t("Нужен рендер Vulkan: выберите его ниже и перезапустите игру.")
                    : asked ? Tr.t("Vulkan не запустился, поэтому генератор не работает. Причина — ниже, у рендера.")
                    : Tr.t("Vulkan выбран. Генератор станет доступен после перезапуска игры."));
        };
        framesRefresh.run();
        genScreen = menuNote("");
        limits.addView(genScreen);
        limits.addView(fpsText, fl);
        limits.addView(fpsBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return limits;
    }

    /** A framed box for one kind of keys in the gear menu. */
    /** The key themes in a window: tabs that scroll sideways, the themes of a tab (StylePicker). The menu keeps its look. */
    private void themesWindow() {
        PadDialog w = new PadDialog(this, Tr.t("Темы кнопок"));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        w.noScroll();  // the themes' list scrolls itself, the tabs stay put
        box.addView(picker.stylePicker(), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                Math.max(dp(160), w.contentRoom())));
        w.content(box).button("OK", null).show();
        w.width(520);
    }

    LinearLayout.LayoutParams boxLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(3), 0, dp(3));
        return lp;
    }

    LinearLayout kindBox() {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(dp(6), dp(4), dp(6), dp(6));
        return b;
    }

    /** A button "title ▼" in [parent] and under it a part it opens and folds (folded by default; remembered in [key]).
     * Returns the part. */
    LinearLayout foldable(LinearLayout parent, String title, android.content.SharedPreferences prefs, String key) {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        android.widget.Button fold = menuButton("");
        Runnable show = () -> {
            boolean open = prefs.getBoolean(key, false);
            body.setVisibility(open ? View.VISIBLE : View.GONE);
            fold.setText(title + (open ? "  ▲" : "  ▼"));
        };
        fold.setOnClickListener(v -> {
            prefs.edit().putBoolean(key, !prefs.getBoolean(key, false)).apply();
            show.run();
        });
        show.run();
        parent.addView(fold);
        parent.addView(body);
        return body;
    }

    /** A radio button of a controls kind with the pencil of its editor on the right: a button with a drawn pencil. */
    private KindRow kindRow(android.widget.CompoundButton rb, View beside, String pencilName, Runnable pencilClick) {
        KindRow row = new KindRow(this);  // the buttons under the name when both do not fit
        row.addView(rb, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (beside != null) {  // left of the pencil (the profile in use), as high as it
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32));
            bp.setMargins(dp(4), dp(2), 0, dp(2));
            row.addView(beside, bp);
        }
        TextView pencil = new TextView(this);
        pencil.setTag("tab");  // the menu's theming leaves its look be
        boolean game = skinned();
        pencil.setBackground(game ? skin.button() : background(style, false, false, false));
        android.graphics.drawable.Drawable pd = PadLook.pencil(game ? 0xFF000000 : style.text);
        pd.setBounds(0, 0, dp(20), dp(20));
        android.text.SpannableString sp = new android.text.SpannableString(" ");
        sp.setSpan(new android.text.style.ImageSpan(pd, android.text.style.DynamicDrawableSpan.ALIGN_CENTER), 0, 1, 0);
        pencil.setText(sp);
        pencil.setGravity(Gravity.CENTER);
        pencil.setContentDescription(pencilName);
        pencil.setOnClickListener(v -> {
            if (rb.isEnabled()) pencilClick.run();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(40), dp(32));  // as high as the profile button
        lp.setMargins(dp(6), dp(2), 0, dp(2));
        row.addView(pencil, lp);
        return row;
    }

    /** The list of profiles: the chosen one becomes the profile in use. */
    void choosePadProfile(Runnable after) {
        PadProfile.installBundled(this);
        java.util.List<PadProfile> list = PadProfile.list();
        if (list.isEmpty()) return;
        String[] names = new String[list.size()];
        int cur = -1;
        for (int i = 0; i < names.length; i++) {
            names[i] = list.get(i).name;
            if (list.get(i).file.equals(PadControls.chosen(this))) cur = i;
        }
        PadDialog.list(this, Tr.t("Профиль"), names, cur, i -> {
            PadControls.choose(this, list.get(i).file);
            if (pads != null) pads.apply(list.get(i));
            if (after != null) after.run();
        });
    }

    /** The on-screen gamepad's layout to use (its profiles). */
    void chooseGamepadProfile(Runnable after) {
        java.util.List<PadProfile> list = GamepadView.list();
        if (list.isEmpty()) return;
        String[] names = new String[list.size()];
        int cur = -1;
        for (int i = 0; i < names.length; i++) {
            names[i] = list.get(i).name;
            if (list.get(i).file.equals(GamepadView.chosen(this))) cur = i;
        }
        PadDialog.list(this, Tr.t("Профиль геймпада"), names, cur, i -> {
            GamepadView.choose(this, list.get(i).file);
            if (gamepad != null) gamepad.pads.apply(GamepadView.load(this));
            if (after != null) after.run();
        });
    }

    TextView menuNote(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12);
        t.setPadding(dp(8), dp(2), dp(8), dp(8));
        return t;
    }

    private void addMenu() {
        android.content.SharedPreferences prefs = getSharedPreferences("game", MODE_PRIVATE);
        hud.setPing(prefs.getBoolean("hudPing", false));  // off until switched on
        FrameLayout layer = new FrameLayout(this);  // not clickable: touches pass to the game while closed

        menuScrim = new View(this);
        menuScrim.setBackgroundColor(0x40000000);
        menuScrim.setClickable(true);  // a tap beside the menu closes it, the game gets nothing
        menuScrim.setOnClickListener(v -> showMenu(false));
        layer.addView(menuScrim, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(8), dp(6), dp(8), dp(8));
        panel.setClickable(true);
        menuPanel = panel;
        skin = FactorioSkin.load(this, gameDir());

        // the "Factorio" theme's title bar, as the game's windows: title, grip, close button
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setTag("noskin");
        TextView title = new TextView(this);
        title.setText(getString(R.string.settings));
        title.setTextSize(17);
        titleRow.addView(title);
        View grip = new View(this);
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(0, skin != null ? skin.px(24) : dp(14), 1f);
        gl.setMargins(dp(8), 0, dp(8), 0);
        titleRow.addView(grip, gl);
        android.widget.ImageView closeBtn = new android.widget.ImageView(this);
        closeBtn.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        closeBtn.setOnClickListener(v -> showMenu(false));
        int cs = skin != null ? skin.px(48) : dp(28);
        titleRow.addView(closeBtn, new LinearLayout.LayoutParams(cs, cs));
        titleRow.setVisibility(View.GONE);
        panel.addView(titleRow, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        menuTitleRow = titleRow;
        menuTitle = title;
        menuGrip = grip;
        menuCloseBtn = closeBtn;

        // header: the pages (a row that scrolls sideways when they do not fit) and a close mark
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setGravity(Gravity.TOP);  // the tabs' tops in one line: the chosen one (longer) reaches down into the pages
        android.widget.HorizontalScrollView tabScroll = new android.widget.HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.addView(tabRow);
        menuTabRow = tabRow;
        String[] names = {Tr.t("Управление"), Tr.t("Производительность"), Tr.t("Графика"), Tr.t("Сеть"), Tr.t("Чат"), "Steam"};
        menuTabs = new TextView[names.length];
        for (int i = 0; i < names.length; i++) {
            final int n = i;
            TextView t = new TextView(this);
            t.setTag("tab");
            t.setText(names[i]);
            t.setTextSize(14);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(12), 0, dp(12), 0);
            t.setOnClickListener(v -> showMenuPage(n));
            menuTabs[i] = t;
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36));
            tp.setMargins(0, 0, dp(6), 0);
            tabRow.addView(t, tp);
        }
        head.addView(tabScroll, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = new TextView(this);
        close.setText("✕");
        close.setTextSize(20);
        close.setGravity(Gravity.CENTER);
        close.setOnClickListener(v -> showMenu(false));
        head.addView(close, new LinearLayout.LayoutParams(dp(40), dp(36)));
        menuCloseMark = close;
        panel.addView(head);
        menuHead = head;

        FrameLayout pages = new FrameLayout(this);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        pp.topMargin = dp(8);
        panel.addView(pages, pp);
        menuPagesBox = pages;

        // Управление: the kind of keys (standard, a profile of elements, own Lua keys; pencils of the editors),
        // then touch / cursor / gamepad
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        android.widget.RadioButton stdKind = new android.widget.RadioButton(this), padKind = new android.widget.RadioButton(this),
                luaKind = new android.widget.RadioButton(this);
        android.widget.RadioButton[] kinds = {stdKind, padKind, luaKind};
        stdKind.setText(Tr.t("Минимальное управление"));
        padKind.setText(Tr.t("Кастомное управление"));
        luaKind.setText(Tr.t("Редактор с помощью кода"));
        // the profile in use: a button of the menu's look (a plain line of text was hardly seen)
        TextView padName = new TextView(this);
        padName.setGravity(Gravity.CENTER);
        padName.setMaxWidth(dp(200));  // a long name ends in … (the radio's label keeps its room)
        Runnable showPadName = () -> {
            padName.setText(Tr.t("Профиль: ") + (pads != null && pads.profile != null ? pads.profile.name : chosenPadName()) + "  ▾");
            PadLook.button(this, padName);
            // as wide as its text (the look's shrinking needs a set width: off), a small button
            padName.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
            padName.setTextSize(14);
            padName.setPadding(dp(12), 0, dp(12), 0);
            padName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        };
        showPadName.run();
        padName.setOnClickListener(v -> choosePadProfile(showPadName));
        int kindNow = controlsKind();
        // the gamepad and the kinds of keys exclude each other (the keys are hidden in the gamepad mode): the gamepad
        // takes the kinds' mark off, a kind (or its pencil) brings back the last touch / cursor mode
        boolean[] kindSync = {false};  // marks set by hand: no kind switched
        Runnable[] leaveGamepad = {null};
        for (int i = 0; i < kinds.length; i++) {
            final int k = i;
            kinds[i].setTextSize(15);
            kinds[i].setChecked(i == (kindNow == KIND_LUA ? KIND_STANDARD : kindNow));  // the Lua keys show as "Стандартные"
            kinds[i].setOnCheckedChangeListener((b, checked) -> {
                if (!checked || kindSync[0]) return;
                for (android.widget.RadioButton o : kinds) if (o != b) o.setChecked(false);
                int kind = k == KIND_STANDARD ? standardKind() : k;
                prefs.edit().putInt("controlsKind", kind).putBoolean("customControls", kind == KIND_LUA).apply();
                useControlsKind(kind);
                showPadName.run();
                if (leaveGamepad[0] != null) leaveGamepad[0].run();  // a kind of keys: out of the gamepad mode
            });
        }
        // framed boxes: the standard keys and the own Lua keys (both of the keys' column) in one, first;
        // the custom profiles in another
        LinearLayout stdBox = kindBox(), padBox = kindBox();
        // the tutorial of the standard keys, on their row at the right: a small button of the menu's look
        TextView learn = new TextView(this);
        learn.setText(Tr.t("Начать обучение управлению"));
        learn.setGravity(Gravity.CENTER);
        PadLook.button(this, learn);
        learn.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
        learn.setTextSize(14);  // as the profile button
        learn.setPadding(dp(12), 0, dp(12), 0);
        learn.setOnClickListener(v -> {
            if (keyColumn != standardColumn) {
                android.widget.Toast.makeText(this, Tr.t("Обучение показывает минимальное управление: выбери «Минимальное управление»"),
                        android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            showMenu(false);
            startTutorial();
        });
        KindRow stdRow = kindRow(stdKind, null, Tr.t("Редактор с помощью кода"), () -> {  // the own keys in Lua
            if (!CustomKeys.available()) return;
            prefs.edit().putInt("controlsKind", KIND_LUA).putBoolean("customControls", true).apply();
            kindSync[0] = true;
            for (android.widget.RadioButton o : kinds) o.setChecked(o == stdKind);
            kindSync[0] = false;
            if (leaveGamepad[0] != null) leaveGamepad[0].run();
            useControlsKind(KIND_LUA);
            openControlsEditor();
        });
        TextView themes = new TextView(this);  // the key themes: the standard keys and the code editor's
        themes.setText(Tr.t("Темы"));
        themes.setGravity(Gravity.CENTER);
        PadLook.button(this, themes);
        themes.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
        themes.setTextSize(14);
        themes.setPadding(dp(12), 0, dp(12), 0);
        themes.setOnClickListener(v -> themesWindow());
        LinearLayout.LayoutParams themesLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32));
        themesLp.setMargins(dp(4), dp(2), 0, dp(2));
        stdRow.addView(themes, stdRow.getChildCount() - 1, themesLp);  // before the pencil: it goes last
        LinearLayout.LayoutParams learnLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32));
        learnLp.setMargins(dp(4), dp(2), 0, dp(2));  // as the profile button and the pencils
        stdRow.addView(learn, stdRow.getChildCount() - 1, learnLp);
        stdRow.shortWhenNarrow(learn, Tr.t("Обучение"));  // an upright screen: all on one line under the name
        stdBox.addView(stdRow);
        android.widget.CheckBox driveBox = new android.widget.CheckBox(this);
        driveBox.setText(Tr.t("Кнопки транспорта"));
        driveBox.setTextSize(14);
        driveBox.setChecked(DriveKeys.enabled(this));
        // the driving keys: folded under an arrow left of their pencil (open or not: remembered), the switch stays seen
        TextView fold = new TextView(this);
        fold.setTextSize(14);
        fold.setGravity(Gravity.CENTER);
        fold.setContentDescription(Tr.t("Свернуть или развернуть"));
        PadLook.button(this, fold);
        fold.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
        fold.setTextSize(14);
        fold.setMinWidth(dp(32));
        stdBox.addView(kindRow(driveBox, fold, Tr.t("Расположение кнопок транспорта"), this::openDriveEditor));
        LinearLayout driveBody = new LinearLayout(this);
        driveBody.setOrientation(LinearLayout.VERTICAL);
        stdBox.addView(driveBody);
        driveBody.addView(menuNote(Tr.t("В машине, танке и поезде: слева вперёд и назад, справа влево и вправо; стик на это время прячется. "
                + "Паукотрон — стиком.")));
        Runnable foldShow = () -> {
            boolean open = prefs.getBoolean("driveSectionOpen", false);
            fold.setText(open ? "▾" : "▸");
            driveBody.setVisibility(open ? View.VISIBLE : View.GONE);
        };
        fold.setOnClickListener(v -> {
            prefs.edit().putBoolean("driveSectionOpen", !prefs.getBoolean("driveSectionOpen", false)).apply();
            foldShow.run();
        });
        foldShow.run();
        // under the driving keys, one of two ways to drive (or none), only with the driving keys on
        android.widget.CheckBox fingerBox = new android.widget.CheckBox(this), stickDriveBox = new android.widget.CheckBox(this);
        fingerBox.setText(Tr.t("Езда за пальцем"));
        stickDriveBox.setText(Tr.t("Езда стиком"));
        fingerBox.setChecked(DriveKeys.fingerEnabled(this));
        stickDriveBox.setChecked(DriveKeys.stickEnabled(this) && !fingerBox.isChecked());
        TextView fingerNote = menuNote(Tr.t("Машина и танк: коснись середины экрана и тяни — едет за пальцем, вперёд или задом."));
        TextView stickNote = menuNote(Tr.t("Машина и танк: стик слева, машина едет туда, куда стик."));
        LinearLayout driveWays = new LinearLayout(this);
        driveWays.setOrientation(LinearLayout.VERTICAL);
        driveWays.setPadding(dp(24), 0, 0, 0);
        driveWays.addView(fingerBox);
        driveWays.addView(fingerNote);
        driveWays.addView(stickDriveBox);
        driveWays.addView(stickNote);
        driveBody.addView(driveWays);
        Runnable driveDim = () -> {
            boolean on = driveBox.isChecked();
            for (View v : new View[] {fingerBox, stickDriveBox}) v.setEnabled(on);
            dimOff(on, fingerBox, stickDriveBox, fingerNote, stickNote);
        };
        fingerBox.setOnCheckedChangeListener((b, on) -> {
            if (on) stickDriveBox.setChecked(false);  // one of the two
            gamePrefs().edit().putBoolean("fingerDrive", on).apply();
        });
        stickDriveBox.setOnCheckedChangeListener((b, on) -> {
            if (on) fingerBox.setChecked(false);
            gamePrefs().edit().putBoolean("stickDrive", on).apply();
        });
        driveBox.setOnCheckedChangeListener((b, on) -> {
            gamePrefs().edit().putBoolean("driveKeys", on).apply();
            driveDim.run();
        });
        driveDim.run();
        padBox.addView(kindRow(padKind, padName, Tr.t("Редактор профилей"), () -> {
            padKind.setChecked(true);
            openPadEditor();
        }));
        for (LinearLayout b : new LinearLayout[] {stdBox, padBox}) {
            b.setBackground(PadLook.choiceBox(this, false));
            controls.addView(b, boxLp());
        }
        padBox.setOnClickListener(v -> padKind.setChecked(true));  // a tap anywhere in its box chooses it
        dimOff(CustomKeys.available(), luaKind);
        luaKind.setEnabled(CustomKeys.available());
        // touch and cursor in one box, the gamepad in another (radios in boxes: no RadioGroup, one chosen by hand)
        LinearLayout touchBox = kindBox(), padModeBox = kindBox();
        android.widget.RadioButton touchBtn = new android.widget.RadioButton(this), cursorBtn = new android.widget.RadioButton(this),
                padBtn = new android.widget.RadioButton(this);
        touchBtn.setText(Tr.t("Тач"));
        cursorBtn.setText(Tr.t("Курсор"));
        padBtn.setText(Tr.t("Геймпад"));
        android.widget.RadioButton[] modes = {touchBtn, cursorBtn, padBtn};
        for (android.widget.RadioButton rb : modes) {
            rb.setTextSize(15);
            if (rb == padBtn) {
                // the gamepad's layout in use (its profiles: GamepadView.BUNDLED and the player's), as the custom one's
                TextView gpName = new TextView(this);
                gpName.setGravity(Gravity.CENTER);
                gpName.setSingleLine(true);
                gpName.setMaxWidth(dp(200));
                Runnable showGpName = () -> {
                    String name = gamepad != null && gamepad.pads.profile != null ? gamepad.pads.profile.name : null;
                    if (name == null) for (PadProfile p : GamepadView.list())  // the menu is made before the gamepad
                        if (p.file.equals(GamepadView.chosen(this))) name = p.name;
                    if (name == null) name = "Factorio";
                    gpName.setText(Tr.t("Профиль: ") + name + "  ▾");
                    PadLook.button(this, gpName);
                    gpName.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
                    gpName.setTextSize(14);
                    gpName.setPadding(dp(12), 0, dp(12), 0);
                    gpName.setEllipsize(android.text.TextUtils.TruncateAt.END);
                };
                showGpName.run();
                gpName.setOnClickListener(v -> chooseGamepadProfile(showGpName));
                padModeBox.addView(kindRow(padBtn, gpName, Tr.t("Редактор геймпада"), () -> {
                    padBtn.setChecked(true);
                    openGamepadEditor();
                }));
            }
            else touchBox.addView(rb);
            if (rb == touchBtn) touchBox.addView(menuNote(Tr.t("Касание экрана — клик в этом месте.")));
            if (rb == cursorBtn) touchBox.addView(menuNote(Tr.t("Экран как тачпад: палец двигает курсор, касание — клик, касание и сразу ведение — перетаскивание.")));
        }
        padModeBox.addView(menuNote(Tr.t("Экранный геймпад вместо клавиш: игра включает своё управление для геймпада.")));
        int controlMode = controlMode(prefs);
        chosenMode = controlMode;
        cursorMode = controlMode == 1 && !physicalPad;
        gamepadMode = controlMode == 2;
        (controlMode == 2 ? padBtn : controlMode == 1 ? cursorBtn : touchBtn).setChecked(true);
        for (int i = 0; i < modes.length; i++) {
            final int m = i;
            modes[i].setOnCheckedChangeListener((b, checked) -> {
                if (!checked) return;
                for (android.widget.RadioButton o : modes) if (o != b) o.setChecked(false);
                setControlMode(m);
                if (m != 2) prefs.edit().putInt("lastScreenMode", m).apply();
                kindSync[0] = true;
                int kindNow2 = controlsKind() == KIND_LUA ? KIND_STANDARD : controlsKind();
                for (int k = 0; k < kinds.length; k++) kinds[k].setChecked(m != 2 && k == kindNow2);
                kindSync[0] = false;
            });
        }
        leaveGamepad[0] = () -> {
            if (padBtn.isChecked()) modes[prefs.getInt("lastScreenMode", 1) == 0 ? 0 : 1].setChecked(true);
        };
        // the first game's choice of the controls (chooseControls): as the menu's own marks, so it stays in step
        pickStandard = () -> stdKind.setChecked(true);
        pickProfile = () -> padKind.setChecked(true);
        pickGamepad = () -> padBtn.setChecked(true);
        if (controlMode == 2) {  // the gamepad mode: no kind marked
            kindSync[0] = true;
            for (android.widget.RadioButton k : kinds) k.setChecked(false);
            kindSync[0] = false;
        }
        padModeBox.setOnClickListener(v -> padBtn.setChecked(true));
        for (LinearLayout b : new LinearLayout[] {touchBox, padModeBox}) {
            b.setBackground(PadLook.choiceBox(this, false));
            if (b == padModeBox) controls.addView(b, 0, boxLp());  // the gamepad first in the list (the user's wish)
            else controls.addView(b, boxLp());
        }

        // see-through buttons: the keys, the stick and the on-screen gamepad; off by default, 20..90 % opacity
        android.widget.CheckBox seeThrough = new android.widget.CheckBox(this);
        seeThrough.setText(Tr.t("Прозрачные кнопки"));
        seeThrough.setTextSize(15);
        seeThrough.setChecked(prefs.getBoolean("buttonsSeeThrough", false));
        TextView alphaText = menuNote("");
        alphaText.setTextSize(15);
        android.widget.SeekBar alphaBar = new android.widget.SeekBar(this);
        alphaBar.setMax(7);  // 20, 30, ... 90 %
        alphaBar.setProgress((prefs.getInt("buttonsAlpha", 60) - 20) / 10);
        Runnable alphaShow = () -> {
            int p = 20 + alphaBar.getProgress() * 10;
            alphaText.setText(Tr.t("Видимость кнопок: ") + p + "%");
            alphaBar.setEnabled(seeThrough.isChecked());
            dimOff(seeThrough.isChecked(), alphaBar, alphaText);
            prefs.edit().putBoolean("buttonsSeeThrough", seeThrough.isChecked()).putInt("buttonsAlpha", p).apply();
            buttonsAlpha = seeThrough.isChecked() ? p / 100f : 1f;
            applyButtonsAlpha();
        };
        seeThrough.setOnCheckedChangeListener((b, on) -> alphaShow.run());
        alphaBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int v, boolean user) { alphaShow.run(); }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) {}
        });
        alphaShow.run();
        controls.addView(seeThrough);
        controls.addView(alphaText);
        controls.addView(alphaBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // cursor size, 50..300 %
        TextView sizeText = menuNote("");
        sizeText.setTextSize(15);
        android.widget.SeekBar size = new android.widget.SeekBar(this);
        size.setMax(25);  // 50, 60, ... 300 %
        int pct = prefs.getInt("cursorScale", 60);
        cursorScale = pct / 100f;
        size.setProgress((pct - 50) / 10);
        sizeText.setText(Tr.t("Размер курсора: ") + pct + "%");
        size.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int v, boolean user) {
                int p = 50 + v * 10;
                cursorScale = p / 100f;
                sizeText.setText(Tr.t("Размер курсора: ") + p + "%");
                prefs.edit().putInt("cursorScale", p).apply();
                if (cursorPad != null) cursorPad.invalidate();
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) {}
        });
        // the cursor's sliders: in the box of touch and cursor, under the cursor
        touchBox.addView(sizeText);
        touchBox.addView(size, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // cursor sensitivity, 25..300 %: the touchpad (cursor mode) and a physical mouse alike
        TextView sensText = menuNote("");
        sensText.setTextSize(15);
        android.widget.SeekBar sens = new android.widget.SeekBar(this);
        sens.setMax(11);  // 25, 50, ... 300 %
        int sp0 = prefs.getInt("mouseSens", 150);
        mouseSens = sp0 / 100f;
        sens.setProgress((sp0 - 25) / 25);
        sensText.setText(Tr.t("Чувствительность курсора и мыши: ") + sp0 + "%");
        sens.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int v, boolean user) {
                int p = 25 + v * 25;
                mouseSens = p / 100f;
                sensText.setText(Tr.t("Чувствительность курсора и мыши: ") + p + "%");
                prefs.edit().putInt("mouseSens", p).apply();
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) {}
        });
        touchBox.addView(sensText);
        touchBox.addView(sens, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // the double tap window of the cursor (touchpad), 20..600 ms
        TextView dblText = menuNote("");
        dblText.setTextSize(15);
        android.widget.SeekBar dbl = new android.widget.SeekBar(this);
        dbl.setMax(58);  // 20, 30, ... 600 ms
        int dt0 = prefs.getInt("doubleTapMs", 90);
        doubleTapMs = dt0;
        dbl.setProgress(Math.max(0, Math.min(58, (dt0 - 20) / 10)));
        dblText.setText(Tr.t("Двойное касание курсора: ") + dt0 + Tr.t(" мс"));
        dbl.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int v, boolean user) {
                int ms = 20 + v * 10;
                doubleTapMs = ms;
                dblText.setText(Tr.t("Двойное касание курсора: ") + ms + Tr.t(" мс"));
                prefs.edit().putInt("doubleTapMs", ms).apply();
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) {}
        });
        touchBox.addView(dblText);
        touchBox.addView(dbl, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        touchBox.addView(menuNote(Tr.t("Пауза между касаниями, за которую второе касание зажимает левую кнопку: двойной клик или перетаскивание.")));

        android.widget.CheckBox ownKb = new android.widget.CheckBox(this);
        ownKb.setText(Tr.t("Клавиатура в стиле игры"));
        ownKb.setTextSize(15);
        ownKb.setChecked(prefs.getBoolean("ownKeyboard", true));
        ownKb.setOnCheckedChangeListener((b, on) -> {
            prefs.edit().putBoolean("ownKeyboard", on).apply();
            if (!on && ownKeyboard != null && ownKeyboard.shown()) hideOwnKeyboard();
        });
        LinearLayout.LayoutParams okp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        okp.topMargin = dp(8);
        controls.addView(ownKb, okp);
        controls.addView(menuNote(Tr.t("Экранная клавиатура из кнопок игры вместо системной: раскладка по языку телефона и английская, символы. С подключённой клавиатурой не появляется.")));

        // the game's rumble (game events; strength: the game's controller settings): with a gamepad, with the keys
        android.widget.CheckBox rumble = new android.widget.CheckBox(this), rumbleKeys = new android.widget.CheckBox(this);
        rumbleBox = rumble;
        rumbleKeysBox = rumbleKeys;
        rumble.setText(Tr.t("Вибрация геймпада (экранного или подключённого)"));
        rumble.setChecked(Haptics.pad());
        rumble.setOnCheckedChangeListener((b, on) -> Haptics.setPad(this, on));
        rumbleKeys.setText(Tr.t("Вибрация в режиме клавиатуры и мыши (Тач, Курсор)"));
        rumbleKeys.setChecked(Haptics.keys());
        rumbleKeys.setOnCheckedChangeListener((b, on) -> {
            Haptics.setKeys(this, on);
            updateGamepad();
        });
        for (android.widget.CheckBox b : new android.widget.CheckBox[] {rumble, rumbleKeys}) {
            b.setTextSize(15);
            LinearLayout.LayoutParams lpB = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lpB.topMargin = dp(8);
            controls.addView(b, lpB);
        }
        updateGamepad();  // which switch is for the controls in use
        android.widget.ScrollView controlsScroll = new android.widget.ScrollView(this);
        controlsScroll.addView(controls);
        menuPages[0] = controlsScroll;

        // Производительность: the HUD and its panels
        LinearLayout perf = new LinearLayout(this);
        perf.setOrientation(LinearLayout.VERTICAL);
        // the HUD in a framed box (as the kinds of controls): the switch, what the strip shows (in its order), the graph
        LinearLayout hudBox = kindBox();
        hudBox.setBackground(PadLook.choiceBox(this, false));
        LinearLayout hudBody = foldable(hudBox, "HUD", gamePrefs(), "hudOpen");
        android.widget.CheckBox hudOn = new android.widget.CheckBox(this);
        hudOn.setText(Tr.t("HUD сверху"));
        hudOn.setTextSize(15);
        hudOn.setChecked(prefs.getBoolean("hud", getIntent().getBooleanExtra(EXTRA_POWER_METER, false)));
        hudBody.addView(hudOn);
        hudBody.addView(menuNote(Tr.t("Полоса сверху: FPS · UPS · ватты · ЦП · ГП · RAM · пинг — что включено ниже, в этом порядке. "
                + "Полоса шириной по своим пунктам.")));
        java.util.List<View> hudParts = new java.util.ArrayList<>();
        android.widget.CheckBox gpuNameBox = new android.widget.CheckBox(this);  // first: it stands left of the strip
        gpuNameBox.setText(Tr.t("Название ГП — слева от полосы, она остаётся по центру своих пунктов"));
        gpuNameBox.setTextSize(14);
        gpuNameBox.setChecked(hud.gpuNameOn());
        gpuNameBox.setOnCheckedChangeListener((b, on) -> hud.setGpuName(on));
        hudParts.add(gpuNameBox);
        String[] itemNotes = {
            Tr.t("кадры в секунду"), Tr.t("скорость игры, обновления в секунду"), Tr.t("расход батареи (на зарядке — «зарядка»)"),
            Tr.t("нагрузка процессора"), Tr.t("нагрузка видеочипа"),
            Tr.t("память игры, как её считает Android (с видеопамятью), раз в 5 с"), Tr.t("в сетевой игре: LAN, серверы factorio.com, наша сеть"),
        };
        for (int i = 0; i < Hud.ITEMS.length; i++) {
            final int k = i;
            android.widget.CheckBox c = new android.widget.CheckBox(this);
            c.setText(Tr.t(Hud.ITEMS[i][1]) + " — " + itemNotes[i]);
            c.setTextSize(14);
            c.setChecked(hud.itemOn(i));
            c.setOnCheckedChangeListener((b, on) -> hud.setItem(k, on));
            hudParts.add(c);
        }
        if (hud.graphBox != null) {
            hud.graphBox.setText(Tr.t("График времени кадра — под полосой, по центру, её ширины"));
            hud.graphBox.setTypeface(android.graphics.Typeface.DEFAULT);
            hud.graphBox.setTextSize(14);
            hudParts.add(hud.graphBox);
        }
        for (View v : hudParts) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = dp(24);  // under the HUD switch
            hudBody.addView(v, lp);
        }
        Runnable hudDim = () -> dimOff(hudOn.isChecked(), hudParts.toArray(new View[0]));
        hudOn.setOnCheckedChangeListener((b, on) -> {
            hud.show(on);
            hudDim.run();
        });
        hudDim.run();
        perf.addView(hudBox, boxLp());
        android.widget.CheckBox bgRun = new android.widget.CheckBox(this);
        bgRun.setText(Tr.t("Работать в фоне"));
        bgRun.setTextSize(15);
        bgRun.setChecked(gamePrefs().getBoolean("backgroundRun", false));
        bgRun.setOnCheckedChangeListener((b, on) -> gamePrefs().edit().putBoolean("backgroundRun", on).apply());
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bl.topMargin = dp(12);
        perf.addView(bgRun, bl);
        perf.addView(menuNote(Tr.t("Свёрнутая игра не останавливается: фабрика, сеть и чат работают дальше, звук не играет. В шторке висит уведомление. Тратит батарею.")));
        // mimalloc for the game's allocations (loader/alloc.c): the allocator is chosen when the game process starts
        android.widget.CheckBox malloc = new android.widget.CheckBox(this);
        malloc.setText(Tr.t("Распределитель памяти mimalloc (быстрее системного: меньше нагрузка ЦП на шаг игры)"));
        malloc.setTextSize(15);
        malloc.setChecked(launcherPrefs().getBoolean("mimallocOn", true));
        malloc.setOnCheckedChangeListener((b, on) -> launcherPrefs().edit().putBoolean("mimallocOn", on).commit());
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ml.topMargin = dp(12);
        perf.addView(malloc, ml);
        perf.addView(menuNote(Tr.t("Действует после перезапуска игры («Графика» → «Перезапустить игру»). Выключи, если игра падает или ей не хватает памяти.")));
        // the sound in a framed box: the buffer, the precision in memory, none at all
        LinearLayout sound = kindBox();
        sound.setBackground(PadLook.choiceBox(this, false));
        LinearLayout soundBody = foldable(sound, Tr.t("Звук"), gamePrefs(), "soundOpen");
        // the sound's buffer (SDL's AAudio: 20 ms pieces, two of them, low latency by default): on a slow CPU the
        // game's mixer missed them — stutter (Snapdragon 685, 2026-12-16)
        android.widget.CheckBox smooth = new android.widget.CheckBox(this);
        smooth.setText(Tr.t("Звук без заиканий (больше звуковой буфер, задержка ≈50 мс)"));  // 4 pieces of 20 ms: +40 ms
        smooth.setTextSize(15);
        smooth.setChecked(launcherPrefs().getBoolean("smoothAudio", true));
        smooth.setOnCheckedChangeListener((b, on) -> launcherPrefs().edit().putBoolean("smoothAudio", on).commit());
        soundBody.addView(smooth);
        soundBody.addView(menuNote(Tr.t("Против треска и заиканий звука на слабых устройствах. Действует после перезапуска игры.")));
        // the decoded short sounds' precision (libfnsdl sound.c): at once, the sounds are read again in the background
        TextView bitsTitle = new TextView(this);
        bitsTitle.setText(Tr.t("Точность звуков в памяти"));
        bitsTitle.setTextSize(15);
        soundBody.addView(bitsTitle, ml);
        LinearLayout bitsRow = new LinearLayout(this);
        int[] bits = {32, 16, 8};
        TextView[] bitsKeys = new TextView[bits.length];
        for (int i = 0; i < bits.length; i++) {
            int b = bits[i];
            TextView t = bitsKeys[i] = new TextView(this);
            t.setText(b + " " + Tr.t("бит"));
            t.setTextSize(14);
            t.setGravity(Gravity.CENTER);
            PadLook.choice(this, t, launcherPrefs().getInt("soundBits", 16) == b);
            t.setOnClickListener(v -> {
                launcherPrefs().edit().putInt("soundBits", b).commit();
                nativeSetSoundBits(b);
                for (int k = 0; k < bits.length; k++) PadLook.choice(this, bitsKeys[k], bits[k] == b);
            });
            LinearLayout.LayoutParams kl = new LinearLayout.LayoutParams(0, dp(40), 1f);
            kl.setMargins(dp(2), dp(4), dp(2), 0);
            bitsRow.addView(t, kl);
        }
        soundBody.addView(bitsRow, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        soundBody.addView(menuNote(Tr.t("32 — как в игре, больше памяти. 16 — на слух то же, памяти вдвое меньше. 8 — меньше всего, но в тихих местах может шипеть. Меняется сразу, файлы игры не трогаются.")));
        // the game's own --disable-audio: no audio device, no sounds loaded (mega base, 8 Elite: 3.9 -> 3.3 GB, 7.1 -> 6.7 W)
        android.widget.CheckBox mute = new android.widget.CheckBox(this);
        mute.setText(Tr.t("Без звука игры (меньше памяти и ватт)"));
        mute.setTextSize(15);
        mute.setChecked(launcherPrefs().getBoolean("disableAudio", false));
        mute.setOnCheckedChangeListener((b, on) -> launcherPrefs().edit().putBoolean("disableAudio", on).commit());
        soundBody.addView(mute, ml);
        soundBody.addView(menuNote(Tr.t("Игра запускается совсем без звука: звуки не загружаются в память (на большой базе около 0,6 ГБ и 0,4 Вт). Действует после перезапуска игры.")));
        perf.addView(sound, perf.indexOfChild(hudBox) + 1, boxLp());  // the folded boxes together, under the HUD's
        // the game's files made smaller, for good: folded away
        LinearLayout pack = kindBox();
        pack.setBackground(PadLook.choiceBox(this, false));
        LinearLayout packBody = foldable(pack, Tr.t("Сжатие внутренних файлов"), gamePrefs(), "compressionOpen");
        packBody.addView(files.textureCompressionSection());
        packBody.addView(files.soundCompressionSection(), fullWidth(dp(12)));
        perf.addView(pack, perf.indexOfChild(sound) + 1, boxLp());
        LinearLayout place = kindBox();
        place.setBackground(PadLook.choiceBox(this, false));
        place.addView(files.gameLocationSection());
        perf.addView(place, boxLp());
        // at the very bottom: the update check (Updates) at the start, and now
        LinearLayout updBox = kindBox();
        updBox.setBackground(PadLook.choiceBox(this, false));
        LinearLayout updRow = new LinearLayout(this);
        updRow.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.CheckBox updAuto = new android.widget.CheckBox(this);
        updAuto.setText(Tr.t("Проверять обновления при запуске"));
        updAuto.setTextSize(14);
        updAuto.setChecked(Updates.auto(this));
        updAuto.setOnCheckedChangeListener((cb, on) -> gamePrefs().edit().putBoolean("updateCheck", on).apply());
        updRow.addView(updAuto, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView updNow = new TextView(this);
        updNow.setText(Tr.t("Проверить"));
        updNow.setGravity(Gravity.CENTER);
        PadLook.button(this, updNow);
        updNow.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
        updNow.setTextSize(14);
        updNow.setPadding(dp(12), 0, dp(12), 0);
        updNow.setOnClickListener(v -> Updates.check(this, true));
        LinearLayout.LayoutParams unl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32));
        unl.setMargins(dp(6), dp(2), 0, dp(2));
        updRow.addView(updNow, unl);
        updBox.addView(updRow);
        updBox.addView(menuNote(Tr.t("Спрашивает GitHub о новом релизе FNative; если он есть — окно со списком изменений. Установлено: ")
                + Updates.number(BuildConfig.VERSION_NAME) + "."));
        perf.addView(updBox, boxLp());
        android.widget.ScrollView perfScroll = new android.widget.ScrollView(this);
        perfScroll.addView(perf);
        menuPages[1] = perfScroll;

        // Сеть: play together over the internet (NetPage)
        netPage = new NetPage(this, this::paintTab);
        menuPages[3] = netPage.view();
        // Чат: messages and the walkie-talkie over our network (NetChat)
        netChat = new NetChat(this, netPage);
        netPage.setChat(netChat);
        netChat.refresh();
        menuPages[4] = netChat.page();
        // Steam: the sign-in, the saves' sync, the game's version (SteamSection)
        LinearLayout steamPage = new LinearLayout(this);
        steamPage.setOrientation(LinearLayout.VERTICAL);
        View steamBox = new SteamSection(this).view();
        steamBox.setBackground(PadLook.choiceBox(this, false));
        steamPage.addView(steamBox, boxLp());
        awards = new SteamAwards(this);
        steamPage.addView(awards.view(), boxLp());
        android.widget.ScrollView steamScroll = new android.widget.ScrollView(this);
        steamScroll.addView(steamPage);
        menuPages[5] = steamScroll;

        // Графика: resolution, upscaler, render scale — changed while the game runs
        menuPages[2] = graphics.graphicsPage();

        for (View page : menuPages)
            pages.addView(page, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        FrameLayout.LayoutParams panelLp = new FrameLayout.LayoutParams(dp(560), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER);
        panelLp.setMargins(dp(16), dp(16), dp(16), dp(16));
        layer.addView(panel, panelLp);
        // at most the screen's width less the margins: 560 dp went past both edges in portrait (0.200, the user's screenshot)
        layer.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int w = Math.min(dp(560), (r - l) - dp(32));
            if (w > 0 && panelLp.width != w) {
                panelLp.width = w;
                v.post(() -> panel.setLayoutParams(panelLp));
            }
        });

        // the gear: grey, see-through, no key around it
        android.widget.ImageView gear = new android.widget.ImageView(this);
        gearView = gear;
        gear.setImageResource(R.drawable.ic_settings);
        gear.setColorFilter(0xFFD0D0D0);
        gear.setAlpha(0.55f);
        gear.setPadding(dp(6), dp(6), dp(6), dp(6));
        gear.setOnClickListener(v -> showMenu(!menuOpen()));
        FrameLayout.LayoutParams gp = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.BOTTOM | Gravity.END);
        gp.setMargins(0, 0, dp(6), dp(4));
        layer.addView(gear, gp);
        // the walkie-talkie above the gear (while our network runs), the chat lines above it — the column the
        // on-screen gamepad leaves free
        FrameLayout.LayoutParams mp = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.BOTTOM | Gravity.END);
        mp.setMargins(0, 0, dp(6), dp(4 + 48 + 4));
        layer.addView(netChat.mic(), mp);
        micView = netChat.mic();
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        cp.setMargins(dp(16), 0, dp(10), dp(4 + 48 + 4 + 48 + 4));
        layer.addView(netChat.overlay(), cp);
        steam = new SteamSign(this, layer);
        steam.start();
        awards.plates(layer);

        mLayout.addView(layer, new RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
        stylePanel = panel;
        showMenuPage(Math.max(0, Math.min(menuPages.length - 1, prefs.getInt("menuPage2", 0))));  // "menuPage": with Темы
        showMenu(false);
        applyStyle(java.util.Arrays.asList(STYLES).indexOf(style));  // paints the keys and the menu
    }

    // ---- the controls tutorial (gear menu, "Управление"): steps over the screen — the key in question stays lit,
    // the rest is dimmed, a card explains it and a see-through finger shows the gesture, again and again.

    private View enterKey, qKey, rmbKeyView, rKeyView, ctrlKey, shiftKeyView, gearView, micView;
    static final int G_NONE = 0, G_TAP = 1, G_HOLD = 2, G_SWIPE = 3, G_DRAG = 4, G_STICK = 5, G_UPDOWN = 6,
            G_RING = 7, G_WHEEL = 8, G_QUICKBAR = 9, G_RAILDOWN = 10;

    static final class TutStep {
        final View target, target2;
        final boolean stickZone;
        final int gesture;
        final String title, text, result;  // result: the card a drag shows over its target ("Z", "F", "Ctrl\nShift")

        TutStep(View target, View target2, boolean stickZone, int gesture, String title, String text) {
            this(target, target2, stickZone, gesture, null, title, text);
        }

        TutStep(View target, View target2, boolean stickZone, int gesture, String result, String title, String text) {
            this.target = target; this.target2 = target2; this.stickZone = stickZone; this.gesture = gesture;
            this.result = result; this.title = title; this.text = text;
        }
    }

    private java.util.List<TutStep> tutorialSteps() {
        java.util.List<TutStep> s = new java.util.ArrayList<>();
        s.add(new TutStep(null, null, false, G_NONE, Tr.t("Обучение управлению"),
                Tr.t("Покажу, что делает каждая кнопка. Полупрозрачный палец повторяет жест. Нажимайте «Далее».")));
        s.add(new TutStep(null, null, true, G_STICK, Tr.t("Стик — левая часть экрана"),
                Tr.t("Коснитесь и ведите палец: персонаж идёт (W A S D). Центр стика — там, где коснулись. Уведёте палец далеко — центр потянется следом, как на поводке.")));
        s.add(new TutStep(null, null, true, G_TAP, Tr.t("Короткое касание"),
                Tr.t("Короткое касание в зоне стика — обычный клик в этом месте (в режиме «Курсор» — клик под курсором).")));
        s.add(new TutStep(enterKey, null, false, G_TAP, Tr.t("Q — пипетка"),
                Tr.t("Касание — Q: взять в руку такой же предмет, как под курсором, или убрать предмет из руки.")));
        s.add(new TutStep(enterKey, null, false, G_SWIPE, "Q → Enter",
                Tr.t("Удержание или свайп вправо — Enter: чат, сесть в транспорт.")));
        s.add(new TutStep(qKey, null, false, G_TAP, Tr.t("E — инвентарь"),
                Tr.t("Касание — E: открыть и закрыть инвентарь.")));
        s.add(new TutStep(qKey, null, false, G_SWIPE, "E → Tab",
                Tr.t("Удержание или свайп вправо — Tab: закрыть подсказки игры.")));
        s.add(new TutStep(rmbKeyView, null, false, G_TAP, Tr.t("ПКМ — правая кнопка мыши"),
                Tr.t("Режим «Тач»: коснитесь ПКМ, затем места в игре — там будет правый клик (добыча, отмена). Режим «Курсор»: ПКМ держит правую кнопку под курсором.")));
        s.add(new TutStep(rmbKeyView, null, false, G_STICK, Tr.t("ПКМ на бегу"),
                Tr.t("Удержание и движение пальцем — палец работает как стик. В режиме «Курсор» правая кнопка при этом держится: можно добывать и бежать.")));
        s.add(new TutStep(rKeyView, null, false, G_TAP, Tr.t("R — поворот"),
                Tr.t("Касание — повернуть предмет в руке. Можно касаться несколько раз подряд.")));
        s.add(new TutStep(rKeyView, null, false, G_WHEEL, Tr.t("R → колесо"),
                Tr.t("Удержание — рядом появится колесо: палец вверх — приблизить, вниз — отдалить.")));
        s.add(new TutStep(altKey, null, false, G_TAP, "Alt",
                Tr.t("Касание — Alt: подробный режим (значки рецептов и содержимого над машинами).")));
        s.add(new TutStep(altKey, null, false, G_HOLD, Tr.t("Alt → Пробел — стрельба"),
                Tr.t("Удержание на месте — Пробел: стрелять, пока держите.")));
        s.add(new TutStep(altKey, null, false, G_STICK, Tr.t("Стрельба на бегу"),
                Tr.t("Удержание и движение пальцем — стрельба и бег одним пальцем: палец работает как стик.")));
        s.add(new TutStep(shiftKeyView, null, false, G_HOLD, "Shift",
                Tr.t("Держите Shift и кликайте другим пальцем: перенос стака, призраки, копирование настроек машин.")));
        s.add(new TutStep(shiftKeyView, null, false, G_RING, Tr.t("Shift → кольцо"),
                Tr.t("Протяните Shift вправо дальше ширины кнопки — откроется кольцо из 8 кнопок. Выбор — направлением пальца, в центре — отмена. Кнопки кольца пока пустые.")));
        s.add(new TutStep(shiftKeyView, ctrlKey, false, G_DRAG, "Z", Tr.t("Shift на Ctrl — Z"),
                Tr.t("Не отпуская, ведите Shift вниз по «рельсе» до самого Ctrl — держится Z: выбросить предмет из руки. Над Ctrl появится карточка «Z».")));
        s.add(new TutStep(shiftKeyView, altKey, false, G_DRAG, "F", Tr.t("Shift на Alt — F"),
                Tr.t("Ведите Shift вверх до самого Alt — держится F: подобрать предметы с земли.")));
        s.add(new TutStep(ctrlKey, null, false, G_HOLD, "Ctrl",
                Tr.t("Держите Ctrl и кликайте: загрузить или забрать всё из машины, перенести все предметы одного типа.")));
        s.add(new TutStep(ctrlKey, shiftKeyView, false, G_DRAG, "Ctrl\nShift", Tr.t("Ctrl на Shift — Ctrl + Shift"),
                Tr.t("Ведите Ctrl вверх до самого Shift — держатся Ctrl и Shift: постройка чертежа со сносом деревьев и камней.")));
        s.add(new TutStep(ctrlKey, null, false, G_RAILDOWN, "Ctrl\nПКМ", Tr.t("Ctrl вниз — Ctrl + ПКМ"),
                Tr.t("Ведите Ctrl вниз по рельсе до конца — держатся Ctrl и правая кнопка мыши: забрать или положить половину в машину. ПКМ нажимается под курсором (режим «Курсор») или там, где вы последний раз коснулись игры (режим «Тач»).")));
        s.add(new TutStep(ctrlKey, null, false, G_QUICKBAR, Tr.t("Ctrl → панель предметов"),
                Tr.t("Свайп вправо — снизу по центру поднимается панель быстрого доступа с иконками (поверх панели игры). Касание слота — взять предмет, касание мимо — закрыть.")));
        s.add(new TutStep(gearView, null, false, G_TAP, Tr.t("Шестерёнка"),
                Tr.t("Меню: «Управление» (Тач / Курсор, размер курсора, темы кнопок, это обучение), «Производительность» (HUD), «Сеть» (игра по сети).")));
        s.add(new TutStep(null, null, false, G_NONE, Tr.t("Кнопка «Назад» Android"),
                Tr.t("Жест или кнопка «Назад» — это Esc: меню игры, закрыть окно. Обучение пройдено!")));
        return s;
    }

    private Tutorial tutorial;
    private long worldSince;  // when the player came into a game world, 0 outside

    /**
     * The tutorial once after the install: in the first game world (a new game or a save), 2 s after the player
     * is in it (the keys have slid in). Shown once, whether finished or closed; not with a mouse or a keyboard.
     */
    private Runnable pickStandard, pickProfile, pickGamepad;  // the gear menu's marks of the kinds and the gamepad

    /**
     * The first game of a new install: which controls (the standard keys, the custom profile, the on-screen gamepad),
     * in the gear menu's look; the standard keys' tutorial comes after choosing them.
     */
    private void chooseControls() {
        // a layer over the game (as the tutorial), not a window of its own: the window never showed on a new install
        // (0.358, cause not found)
        FrameLayout layer = new FrameLayout(this);
        layer.setBackgroundColor(0xB4000000);
        layer.setClickable(true);  // the game and the keys get nothing meanwhile
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(PadLook.frame(this));
        int pad = skinned() ? skin.px(14) : dp(12);
        panel.setPadding(pad, pad, pad, pad);
        panel.setClickable(true);
        TextView title = new TextView(this);
        title.setText(Tr.t("Выберите управление"));
        title.setTextSize(17);
        title.setPadding(dp(4), 0, dp(4), dp(8));
        PadLook.heading(this, title);
        panel.addView(title);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        String[][] rows = {
            {Tr.t("Минимальное управление"), Tr.t("Столбец Q, E, ПКМ, R, Alt, Shift, Ctrl и стик слева. Сразу "
                    + "после выбора — короткое обучение.")},
            {Tr.t("Кастомное управление"), Tr.t("Профиль «Factorio»: кнопки, ярлыки игры, шторка быстрой панели, "
                    + "радиальное меню. Всё двигается и настраивается карандашом.")},
            {Tr.t("Геймпад"), Tr.t("Экранный геймпад: игра включает своё управление для геймпада.")}};
        Runnable[] picks = {() -> {
            if (pickStandard != null) pickStandard.run();
            AppLog.i("first game: the minimal controls chosen, the tutorial next");
            hudHandler.postDelayed(() -> {
                if (tutorial == null || tutorial.getVisibility() != View.VISIBLE) startTutorial();
            }, 400);
        }, () -> {
            if (pickProfile != null) pickProfile.run();
        }, () -> {
            if (pickGamepad != null) pickGamepad.run();
        }};
        for (int i = 0; i < rows.length; i++) {
            final int k = i;
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackground(PadLook.choiceBox(this, false));
            box.setPadding(dp(8), dp(6), dp(8), dp(6));
            TextView b = new TextView(this);
            b.setText(rows[i][0]);
            b.setTextSize(15);
            b.setGravity(Gravity.CENTER);
            PadLook.button(this, b);
            b.setOnClickListener(v -> {
                mLayout.removeView(layer);
                chooser = null;
                // chosen: asked no more (only now: a choice never made asks again)
                getSharedPreferences("game", MODE_PRIVATE).edit().putBoolean("controlsChosen", true).putInt("controlsChoice", k)
                        .putBoolean("tutorialAutoShown", true).apply();
                AppLog.i("first game: controls chosen: " + k);
                picks[k].run();
            });
            box.addView(b, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)));
            TextView note = PadDialog.text(this, rows[i][1]);
            note.setTextSize(13);
            box.addView(note);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, dp(3), 0, dp(3));
            l.addView(box, lp);
        }
        TextView later = PadDialog.text(this, Tr.t("Поменять можно в любой момент: шестерёнка → «Управление»."));
        later.setTextSize(12);
        l.addView(later);
        android.widget.ScrollView sc = new android.widget.ScrollView(this);  // a low screen: the choices scroll
        sc.addView(l);
        panel.addView(sc);
        PadLook.rows(this, panel);
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        layer.addView(panel, new FrameLayout.LayoutParams(Math.min(Math.round(dm.widthPixels * 0.92f), dp(520)),
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        mLayout.addView(layer, new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
        layer.bringToFront();
        hidePointer(layer);
        if (mouseCursor != null) mouseCursor.bringToFront();
        chooser = layer;
        AppLog.i("first game: the controls' choice shown");
    }

    private View chooser;  // the first game's choice of the controls on the screen

    /**
     * Whether the first game's choice is made: chosen (controlsChoice, 0.359), or an older install that had its
     * tutorial already (asked nothing then); 0.358 marked it before showing (never seen): asked again.
     */
    private static boolean controlsAsked(android.content.SharedPreferences prefs) {
        return prefs.contains("controlsChoice")
                || (!prefs.getBoolean("controlsChosen", false) && prefs.getBoolean("tutorialAutoShown", false));
    }

    private void firstWorldTutorial(boolean world) {
        if (getIntent().getIntExtra(EXTRA_BENCH_SECONDS, 0) > 0) return;  // a measurement: nothing over the game
        if (world && !externalInput && !menuOpen()) {  // a new install's first game: the choice of the controls first
            android.content.SharedPreferences prefs = getSharedPreferences("game", MODE_PRIVATE);
            if (!controlsAsked(prefs)) {
                if (chooser != null && chooser.getParent() != null) return;  // on the screen: waiting for the choice
                long now = android.os.SystemClock.uptimeMillis();
                if (worldSince == 0) {
                    worldSince = now;
                    AppLog.i("first game: in a world, the controls' choice in 0.5 s");
                }
                if (now - worldSince < 500) return;  // the world drawn first (the checks run every 0.3 s)
                // the tutorial comes only with the minimal controls (chooseControls); the flags are set on the choice
                chooseControls();
                return;
            }
        }
        if (!world || !keysShown || externalInput || keyColumn != standardColumn) {
            worldSince = 0;
            return;
        }
        long now = android.os.SystemClock.uptimeMillis();
        if (worldSince == 0) worldSince = now;
        if (now - worldSince < 2000 || menuOpen()) return;
        android.content.SharedPreferences prefs = getSharedPreferences("game", MODE_PRIVATE);
        if (prefs.getBoolean("tutorialAutoShown", false) || !controlsAsked(prefs)) return;
        prefs.edit().putBoolean("tutorialAutoShown", true).apply();
        // already opened from the gear menu: that counts
        if (tutorial == null || tutorial.getVisibility() != View.VISIBLE) startTutorial();
    }

    private void startTutorial() {
        if (tutorial == null) {
            tutorial = new Tutorial(this);
            mLayout.addView(tutorial, new RelativeLayout.LayoutParams(
                    RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
            hidePointer(tutorial);
            if (mouseCursor != null) mouseCursor.bringToFront();
        }
        tutorial.start(tutorialSteps());
    }

    // ---- on-screen keys: held while the finger is down. All keys one size.

    private LinearLayout.LayoutParams keySize() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(56), dp(42));
        p.setMargins(dp(3), dp(1), dp(3), dp(2));  // 3 dp between keys
        return p;
    }

    /**
     * RMB. Touch mode: a tap arms a right click for the next touch on the game. Cursor mode: the right button is
     * held at the cursor (pressed 120 ms after the touch; a quicker tap is a click). Held and moved, the finger
     * steers like the stick (W A S D around the touch, on a leash) — in cursor mode with the right button still held:
     * mining while running.
     */
    private TextView rmbKey() {
        MarkedKey rmb = new MarkedKey(this);
        rmb.marks = MARK_CROSS;  // it steers like the stick
        rmb.setText(Tr.t("ПКМ"));
        rmb.setGravity(Gravity.CENTER);
        paintKey(rmb, false);
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        final float[] st = new float[2];  // the stick's centre (raw)
        final boolean[] pressed = new boolean[1], steer = new boolean[1], held = new boolean[4];  // held: W A S D
        final int[] keys = {KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_D};
        final View[] key = new View[1];
        final Runnable press = () -> {
            pressed[0] = true;
            paintKey(key[0], true);
            mouseButton(MotionEvent.BUTTON_SECONDARY, true);
        };
        final java.util.function.BiConsumer<Integer, Boolean> set = (i, on) -> {
            if (held[i] == on) return;
            held[i] = on;
            GameInput.key(keys[i], on);
        };
        rmb.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    key[0] = v;
                    st[0] = e.getRawX();
                    st[1] = e.getRawY();
                    pressed[0] = steer[0] = false;
                    if (cursorMode) h.postDelayed(press, 120);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - st[0], dy = e.getRawY() - st[1], len = (float) Math.hypot(dx, dy);
                    if (!steer[0] && len > dp(14)) {
                        steer[0] = true;
                        if (cursorMode && !pressed[0]) {  // moved before the 120 ms: the right button now
                            h.removeCallbacks(press);
                            press.run();
                        }
                        if (!cursorMode) paintKey(v, true);
                    }
                    if (!steer[0]) return true;
                    float r = dp(60);
                    if (len > r) {  // on a leash
                        st[0] += dx / len * (len - r);
                        st[1] += dy / len * (len - r);
                        dx = e.getRawX() - st[0];
                        dy = e.getRawY() - st[1];
                        len = r;
                    }
                    if (stickView != null) stickView.external(true, st[0], st[1], st[0] + dx, st[1] + dy);
                    boolean live = len > dp(14);
                    double a = Math.atan2(dy, dx), cos = Math.cos(a), sin = Math.sin(a);
                    set.accept(0, live && sin < -0.38);  // up = W
                    set.accept(2, live && sin > 0.38);   // down = S
                    set.accept(1, live && cos < -0.38);  // left = A
                    set.accept(3, live && cos > 0.38);   // right = D
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    h.removeCallbacks(press);
                    for (int i = 0; i < 4; i++) set.accept(i, false);
                    if (steer[0] && stickView != null) stickView.external(false, 0, 0, 0, 0);
                    if (cursorMode) {
                        if (!pressed[0] && !steer[0] && e.getActionMasked() == MotionEvent.ACTION_UP) press.run();  // a quick tap: a click
                        paintKey(v, false);
                        mouseButton(0, false);
                    } else if (steer[0]) {
                        paintKey(v, rightClickArmed);
                    } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {  // touch mode: arm for the next touch
                        rightClickArmed = !rightClickArmed;
                        paintKey(v, rightClickArmed);
                    }
                    pressed[0] = steer[0] = false;
                    return true;
            }
            return true;
        });
        rmbButton = rmb;
        return rmb;
    }

    /** A button of the ring (Shift swiped right) was chosen (0 = up, then clockwise), or -1. No actions yet. */
    private void onRadialChoice(int i) {
    }

    private RadialMenu radial;

    // R + wheel in one key: a tap (or several) rotates (R); held (or moved up/down) it becomes the wheel:
    // a wheel appears next to the key and scrolls with the finger (one notch per 24 dp; up = zoom in).
    // The key shows "R" with a small "+" above and "−" below on its right side.
    private Wheel wheelPopup;
    private static final int HOLD_MS = 300;

    private TextView rWheelKey() {
        TextView k = new TextView(this) {
            private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

            @Override
            protected void onDraw(android.graphics.Canvas c) {
                super.onDraw(c);
                p.setColor(getCurrentTextColor());
                p.setTextSize(dp(13f));
                p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                p.setTextAlign(android.graphics.Paint.Align.CENTER);
                float x = getWidth() - dp(9f);
                c.drawText("+", x, dp(14f), p);
                c.drawText("\u2212", x, getHeight() - dp(5f), p);
            }
        };
        k.setText("R");
        k.setGravity(Gravity.CENTER);
        paintKey(k, false);
        final float[] state = new float[3];  // last raw Y, accumulated offset, raw Y at the touch
        final boolean[] wheel = new boolean[1];
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        final View[] key = new View[1];
        final Runnable startWheel = () -> {
            if (wheel[0]) return;
            wheel[0] = true;
            View v = key[0];
            int[] at = new int[2], root = new int[2];
            v.getLocationOnScreen(at);
            ((View) wheelPopup.getParent()).getLocationOnScreen(root);
            wheelPopup.setX(at[0] - root[0] + v.getWidth() + dp(6));
            wheelPopup.setY(at[1] - root[1] + v.getHeight() / 2f - dp(85));
            wheelPopup.offset = 0;
            showWheel(true);
        };
        k.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    key[0] = v;
                    paintKey(v, true);
                    wheel[0] = false;
                    state[0] = state[2] = e.getRawY();
                    state[1] = 0;
                    h.postDelayed(startWheel, HOLD_MS);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    // moved up/down before the hold ends: the wheel at once
                    if (!wheel[0] && Math.abs(e.getRawY() - state[2]) > dp(12)) {
                        h.removeCallbacks(startWheel);
                        startWheel.run();
                    }
                    if (!wheel[0]) return true;
                    float dy = e.getRawY() - state[0];
                    state[0] = e.getRawY();
                    state[1] += dy;
                    wheelPopup.offset += dy;
                    float step = dp(24);
                    while (state[1] <= -step) { wheelNotch(1); state[1] += step; }  // finger up = wheel up
                    while (state[1] >= step) { wheelNotch(-1); state[1] -= step; }
                    wheelPopup.invalidate();
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    h.removeCallbacks(startWheel);
                    paintKey(v, false);
                    if (wheel[0]) {
                        showWheel(false);
                    } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                        // a tap: rotate
                        GameInput.tapKey(KeyEvent.KEYCODE_R);
                    }
                    wheel[0] = false;
                    return true;
            }
            return true;
        });
        return k;
    }

    /**
     * Two keys in one: a tap sends [tapCode]; held (HOLD_MS) it holds [holdCode] until released. The second key's
     * name is shown small in the top-right corner (Enter, held = Tab: the game's tips close with Tab; Q, held = E; Alt, held = Space).
     */
    static final int MARK_UP = 1, MARK_DOWN = 2, MARK_CROSS = 4, MARK_RIGHT = 8, MARK_DRUM = 16, MARK_PLUSMINUS = 32;

    private TextView tapHoldKey(String label, int tapCode, int holdCode, String holdMark) {
        MarkedKey k = new MarkedKey(this);
        k.corner = holdMark;
        k.marks = MARK_RIGHT;  // a swipe right gives the held key at once
        k.setText(label);
        k.setGravity(Gravity.CENTER);
        paintKey(k, false);
        final boolean[] held = new boolean[1];
        final float[] downX = new float[1];
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable hold = () -> {
            held[0] = true;
            SDLActivity.onNativeKeyDown(holdCode);
        };
        k.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.animate().cancel();
                    paintKey(v, true);
                    held[0] = false;
                    downX[0] = e.getRawX();
                    h.postDelayed(hold, HOLD_MS);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    // a swipe right, as Ctrl's: the key slides right on a rail; past its width the held key comes
                    // and the key springs back (the held key stays until the finger is up)
                    if (held[0]) return true;
                    float dx = e.getRawX() - downX[0];
                    if (dx > dp(10)) h.removeCallbacks(hold);  // sliding: not a hold
                    v.setTranslationX(Math.max(0, Math.min(dx, v.getWidth() * 1.1f)));
                    if (v.getTranslationX() >= v.getWidth()) {
                        hold.run();
                        v.animate().translationX(0).setDuration(260)
                                .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f)).start();
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    h.removeCallbacks(hold);
                    paintKey(v, false);
                    boolean slid = v.getTranslationX() > dp(8);  // a swipe not pulled through: nothing
                    if (v.getTranslationX() != 0)
                        v.animate().translationX(0).setDuration(220)
                                .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f)).start();
                    if (slid && !held[0]) {
                        held[0] = false;
                        return true;
                    }
                    if (held[0]) {
                        SDLActivity.onNativeKeyUp(holdCode);
                    } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                        SDLActivity.onNativeKeyDown(tapCode);
                        SDLActivity.onNativeKeyUp(tapCode);
                    }
                    held[0] = false;
                    return true;
            }
            return true;
        });
        return k;
    }

    /**
     * Alt / Space / stick in one key: a tap is Alt; held still, Space (shooting) until released; pressed and moved
     * (at once or after the hold), Space stays held and the finger steers like the stick (W A S D around the point
     * of the touch; the finger may go anywhere on the screen). Shooting while running needs one finger.
     */
    private TextView altSpaceKey() {
        TextView k = tapHoldKey("Alt", KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_SPACE, "Пробел");
        ((MarkedKey) k).marks = MARK_CROSS;  // it steers like the stick
        final float[] st = new float[2];  // raw point of the touch
        final boolean[] space = new boolean[1], steer = new boolean[1], held = new boolean[4];  // held: W A S D
        final int[] keys = {KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_D};
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable hold = () -> {
            space[0] = true;
            SDLActivity.onNativeKeyDown(KeyEvent.KEYCODE_SPACE);
        };
        final java.util.function.BiConsumer<Integer, Boolean> set = (i, on) -> {
            if (held[i] == on) return;
            held[i] = on;
            GameInput.key(keys[i], on);
        };
        k.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    paintKey(v, true);
                    space[0] = steer[0] = false;
                    st[0] = e.getRawX();
                    st[1] = e.getRawY();
                    h.postDelayed(hold, HOLD_MS);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - st[0], dy = e.getRawY() - st[1], len = (float) Math.hypot(dx, dy);
                    if (!steer[0] && len > dp(14)) {
                        // moved: Space held at once, the finger is the stick from here on
                        h.removeCallbacks(hold);
                        if (!space[0]) hold.run();
                        steer[0] = true;
                    }
                    if (!steer[0]) return true;
                    float r = dp(60);
                    if (len > r) {  // on a leash, as the stick: the centre follows the finger one radius behind
                        st[0] += dx / len * (len - r);
                        st[1] += dy / len * (len - r);
                        dx = e.getRawX() - st[0];
                        dy = e.getRawY() - st[1];
                        len = r;
                    }
                    float kx = st[0] + dx, ky = st[1] + dy;
                    if (stickView != null) stickView.external(true, st[0], st[1], kx, ky);
                    boolean live = len > dp(14);
                    double a = Math.atan2(dy, dx), cos = Math.cos(a), sin = Math.sin(a);
                    set.accept(0, live && sin < -0.38);  // up = W
                    set.accept(2, live && sin > 0.38);   // down = S
                    set.accept(1, live && cos < -0.38);  // left = A
                    set.accept(3, live && cos > 0.38);   // right = D
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    h.removeCallbacks(hold);
                    paintKey(v, false);
                    for (int i = 0; i < 4; i++) set.accept(i, false);
                    if (steer[0] && stickView != null) stickView.external(false, 0, 0, 0, 0);
                    if (space[0]) {
                        SDLActivity.onNativeKeyUp(KeyEvent.KEYCODE_SPACE);
                    } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                        GameInput.tapKey(KeyEvent.KEYCODE_ALT_LEFT);  // a tap: Alt
                    }
                    space[0] = steer[0] = false;
                    return true;
            }
            return true;
        });
        return k;
    }

    /** The wheel comes in fading and growing from the key's side, and fades out. */
    private void showWheel(boolean on) {
        wheelPopup.animate().cancel();
        wheelPopup.setPivotX(0);
        wheelPopup.setPivotY(dp(85));
        if (on) {
            wheelPopup.setAlpha(0f);
            wheelPopup.setScaleX(0.6f);
            wheelPopup.setScaleY(0.6f);
            wheelPopup.setVisibility(View.VISIBLE);
            wheelPopup.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        } else {
            wheelPopup.animate().alpha(0f).scaleX(0.8f).scaleY(0.8f).setDuration(140)
                    .withEndAction(() -> wheelPopup.setVisibility(View.GONE)).start();
        }
    }

    private TextView altKey;  // Shift dragged onto it holds F
    private TextView comboCard;  // over the key a dragged key lies on: what is held ("Z", "F", "Ctrl / Shift")

    /**
     * The right mouse button pressed / let go where the game's mouse is: the cursor (cursor mode) or the last touch
     * of the game (touch mode).
     */
    void rightAtGame(boolean down) {
        float x = cursorMode && curX >= 0 ? curX : lastGameTouchX, y = cursorMode && curY >= 0 ? curY : lastGameTouchY;
        if (x < 0 || y < 0 || mSurface == null) return;
        GameInput.button(MotionEvent.BUTTON_SECONDARY, down, mSurface.toBufferX(surfaceX(x)), mSurface.toBufferY(surfaceY(y)));
    }

    /** The result card pops up above [target], in the key style, pressed look. */
    void showComboCard(View target, String text) {
        if (comboCard == null) return;
        comboCard.setText(text);
        comboCard.setContentDescription(text);  // paintKeyAs takes the label from here
        paintKeyAs(comboCard, style, true);
        comboCard.setTextSize(text.contains("\n") ? 12 : 16);
        comboCard.setPadding(dp(8), dp(4), dp(8), dp(4));
        comboCard.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int w = Math.max(comboCard.getMeasuredWidth(), dp(56)), h = Math.max(comboCard.getMeasuredHeight(), dp(42));
        int[] at = new int[2], root = new int[2];
        target.getLocationOnScreen(at);
        ((View) comboCard.getParent()).getLocationOnScreen(root);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) comboCard.getLayoutParams();
        lp.width = w;
        lp.height = h;
        comboCard.setLayoutParams(lp);
        comboCard.setX(at[0] - root[0] + (target.getWidth() - w) / 2f);
        comboCard.setY(at[1] - root[1] - h - dp(6));
        comboCard.animate().cancel();
        comboCard.setPivotX(w / 2f);
        comboCard.setPivotY(h);
        comboCard.setAlpha(0f);
        comboCard.setScaleX(0.7f);
        comboCard.setScaleY(0.7f);
        comboCard.setVisibility(View.VISIBLE);
        comboCard.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150)
                .setInterpolator(new android.view.animation.OvershootInterpolator(1.4f)).start();
    }

    void hideComboCard() {
        if (comboCard == null || comboCard.getVisibility() != View.VISIBLE) return;
        comboCard.animate().cancel();
        comboCard.animate().alpha(0f).scaleX(0.8f).scaleY(0.8f).setDuration(120)
                .withEndAction(() -> comboCard.setVisibility(View.GONE)).start();
    }

    // ---- what the own controls' keys (CustomKeys) use of the standard ones

    /** A mouse button pressed / let go where the game's mouse is: at the cursor (cursor mode), else at the last touch. */
    void mouseAtGame(int button, boolean down) {
        if (cursorMode) {
            mouseButton(down ? button : 0, down);
            return;
        }
        float x = lastGameTouchX, y = lastGameTouchY;
        if (x < 0 || y < 0 || mSurface == null) return;
        GameInput.button(button, down, mSurface.toBufferX(surfaceX(x)), mSurface.toBufferY(surfaceY(y)));
    }

    RadialMenu radialMenu() {
        return radial;
    }

    /** The wheel next to key k (as the R key's), or away. */
    void wheelNextTo(View k, boolean on) {
        if (wheelPopup == null) return;
        if (!on) {
            wheelShown(false);
            return;
        }
        int[] at = new int[2], root = new int[2];
        k.getLocationOnScreen(at);
        ((View) wheelPopup.getParent()).getLocationOnScreen(root);
        wheelPopup.setX(at[0] - root[0] + k.getWidth() + dp(6));
        wheelPopup.setY(at[1] - root[1] + k.getHeight() / 2f - dp(85));
        wheelPopup.offset = 0;
        showWheel(true);
    }

    void wheelShown(boolean on) {
        if (wheelPopup != null && !on && wheelPopup.getVisibility() == View.VISIBLE) showWheel(false);
    }

    void wheelScroll(float dy) {
        if (wheelPopup == null) return;
        wheelPopup.offset += dy;
        wheelPopup.invalidate();
    }

    TextView rmbButtonView() {
        return rmbButton;
    }

    /** The RMB key whose look shows the armed right click (touch mode): the standard one or an own one. */
    void setRmbKey(TextView k) {
        rmbButton = k;
    }

    /** A key that is gone (the own keys rebuilt): no more restyling. */
    void forgetKey(TextView k) {
        styledKeys.remove(k);
    }

    /**
     * Shift and Ctrl: each held while the finger is down, and dragged (finger kept down) the key follows the finger:
     * Shift onto Ctrl = Z (drop), Shift onto Alt = F (pick up) — Shift itself is let go meanwhile; Ctrl onto Shift =
     * Ctrl + Shift (blueprints, forced building). Off the other key, its action stops; released, all are, and the
     * key springs back to its place.
     */
    private TextView[] modifierPair() {
        MarkedKey shift = new MarkedKey(this), ctrl = new MarkedKey(this);
        shift.marks = MARK_UP | MARK_DOWN | MARK_RIGHT;  // onto Alt (F), onto Ctrl (Z), swipe right (the ring) — as Ctrl's arrows
        ctrl.marks = MARK_UP | MARK_DOWN | MARK_RIGHT;  // onto Shift (Ctrl + Shift), right (the quick bar), down (Ctrl + RMB)
        shift.setText("Shift");
        ctrl.setText("Ctrl");
        TextView[] pair = {shift, ctrl};
        for (int i = 0; i < 2; i++) {
            final TextView self = pair[i];
            final boolean isShift = i == 0;
            final int own = isShift ? KeyEvent.KEYCODE_SHIFT_LEFT : KeyEvent.KEYCODE_CTRL_LEFT;
            self.setGravity(Gravity.CENTER);
            paintKey(self, false);
            final float[] start = new float[2];
            final int[] over = {-1};  // index into the targets below, -1: none
            final boolean[] qbOpened = new boolean[1];  // Ctrl swiped right: the quick bar panel
            final int[] axis = {0};  // rail: 0 not yet, 1 up/down, 2 right
            final boolean[] ringOpen = new boolean[1], shiftUp = new boolean[1];  // Shift's right rail
            final boolean[] ctrlRmb = new boolean[1];  // Ctrl's down rail: the right button held
            self.setOnTouchListener((v, e) -> {
                // the keys to drop onto and what they hold: {view, key code, whether this key stays held}
                View[] views = isShift ? new View[] {ctrl, altKey} : new View[] {shift};
                int[] codes = isShift ? new int[] {KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_F} : new int[] {KeyEvent.KEYCODE_SHIFT_LEFT};
                String[] results = isShift ? new String[] {"Z", "F"} : new String[] {"Ctrl\nShift"};
                boolean keepOwn = !isShift;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        v.animate().cancel();
                        start[0] = e.getRawX() - v.getTranslationX();
                        start[1] = e.getRawY() - v.getTranslationY();
                        over[0] = -1;
                        qbOpened[0] = false;
                        ringOpen[0] = shiftUp[0] = false;
                        axis[0] = 0;
                        v.setAlpha(1f);
                        v.setScaleX(1f);
                        v.setScaleY(1f);
                        v.setTranslationZ(dp(8));  // drawn over the other keys while dragged
                        paintKey(v, true);
                        SDLActivity.onNativeKeyDown(own);
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        if (qbOpened[0]) return true;
                        if (ringOpen[0]) {  // the ring follows the finger
                            radial.move(e.getRawX(), e.getRawY());
                            return true;
                        }
                        // on rails: Shift up/down (to Alt / to Ctrl) or right (the ring); Ctrl up (to Shift) or
                        // right (the quick bar panel); the first clear movement picks the rail
                        float dx = e.getRawX() - start[0], dy = e.getRawY() - start[1];
                        if (axis[0] == 0 && Math.hypot(dx, dy) > dp(10))
                            axis[0] = dx > Math.abs(dy) ? 2 : 1;
                        float up = 0, downPitch = 0;  // distances to the key above / below (key centre to centre)
                        View above = isShift ? altKey : shift, below = isShift ? ctrl : null;
                        if (above != null) up = v.getTop() - above.getTop();
                        if (below != null) downPitch = below.getTop() - v.getTop();
                        else if (!isShift) downPitch = v.getHeight();  // Ctrl's own rail down: Ctrl + RMB
                        if (axis[0] == 1) {
                            v.setTranslationX(0);
                            v.setTranslationY(Math.max(-up, Math.min(dy, downPitch)));
                        } else if (axis[0] == 2) {
                            v.setTranslationY(0);
                            v.setTranslationX(Math.max(0, Math.min(dx, v.getWidth() * 1.1f)));
                            if (isShift) {
                                // Shift's right rail: the key shrinks over the second half of its width, then the ring
                                if (!shiftUp[0]) {  // sliding to the ring: Shift is not held meanwhile
                                    shiftUp[0] = true;
                                    SDLActivity.onNativeKeyUp(own);
                                }
                                float tx = Math.min(v.getTranslationX(), v.getWidth()), half = v.getWidth() / 2f;
                                float k = tx <= half ? 1f : 1f - 0.45f * (tx - half) / half;
                                v.setScaleX(k);
                                v.setScaleY(k);
                                if (dx > v.getWidth()) {
                                    ringOpen[0] = true;
                                    v.animate().scaleX(0f).scaleY(0f).alpha(0f).setDuration(150).start();
                                    radial.open(e.getRawX(), e.getRawY());
                                }
                                return true;
                            }
                        }
                        // Ctrl along the right rail past one key width: Ctrl let go, the quick bar panel comes up
                        if (axis[0] == 2 && v.getTranslationX() >= v.getWidth()) {
                            qbOpened[0] = true;
                            SDLActivity.onNativeKeyUp(own);
                            paintKey(v, false);
                            v.animate().translationX(0).translationY(0).translationZ(0).setDuration(260)
                                    .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f)).start();
                            qb.openQuickBar();
                            return true;
                        }
                        // Ctrl down its rail (80 %): Ctrl + the right mouse button where the game's mouse is
                        float ty = v.getTranslationY();
                        if (!isShift && axis[0] == 1) {
                            boolean on = ty >= 0.8f * downPitch;
                            if (on != ctrlRmb[0]) {
                                ctrlRmb[0] = on;
                                if (on) {
                                    rightAtGame(true);
                                    showComboCard(v, "Ctrl\nПКМ");
                                } else {
                                    rightAtGame(false);
                                    hideComboCard();
                                }
                            }
                            if (on) return true;
                        }
                        // a combo only once the key is (nearly) on the other key: 80 % of the way
                        int now = -1;
                        if (axis[0] == 1 && up > 0 && ty <= -0.8f * up) now = isShift ? 1 : 0;  // Shift → Alt (F), Ctrl → Shift
                        if (axis[0] == 1 && downPitch > 0 && ty >= 0.8f * downPitch) now = 0;  // Shift → Ctrl (Z)
                        if (now != over[0]) {
                            if (over[0] >= 0) {
                                SDLActivity.onNativeKeyUp(codes[over[0]]);
                                paintKey(views[over[0]], false);
                                if (!keepOwn) SDLActivity.onNativeKeyDown(own);  // back to plain Shift
                            }
                            over[0] = now;
                            if (now >= 0) {
                                if (!keepOwn) SDLActivity.onNativeKeyUp(own);
                                paintKey(views[now], true);
                                SDLActivity.onNativeKeyDown(codes[now]);
                                showComboCard(views[now], results[now]);
                            } else {
                                hideComboCard();
                            }
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (qbOpened[0]) {  // the panel is open; Ctrl was let go already
                            qbOpened[0] = false;
                            return true;
                        }
                        if (ctrlRmb[0]) {  // Ctrl + RMB: the right button, then Ctrl
                            ctrlRmb[0] = false;
                            rightAtGame(false);
                            hideComboCard();
                        }
                        if (ringOpen[0] || shiftUp[0]) {  // Shift's right rail: the ring (or a swipe not pulled through)
                            if (ringOpen[0]) {
                                int chosen = e.getActionMasked() == MotionEvent.ACTION_UP ? radial.selected() : -1;
                                radial.close();
                                onRadialChoice(chosen);
                            }
                            ringOpen[0] = shiftUp[0] = false;
                            paintKey(v, false);
                            v.animate().translationX(0).translationY(0).translationZ(0).scaleX(1f).scaleY(1f).alpha(1f)
                                    .setDuration(260).setInterpolator(new android.view.animation.OvershootInterpolator(1.4f)).start();
                            return true;
                        }
                        if (over[0] >= 0) {
                            SDLActivity.onNativeKeyUp(codes[over[0]]);
                            paintKey(views[over[0]], false);
                            if (keepOwn) SDLActivity.onNativeKeyUp(own);
                        } else {
                            SDLActivity.onNativeKeyUp(own);
                        }
                        over[0] = -1;
                        hideComboCard();
                        paintKey(v, false);
                        v.animate().translationX(0).translationY(0).translationZ(0).setDuration(260)
                                .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f)).start();
                        return true;
                }
                return true;
            });
        }
        return pair;
    }

    static void wheelNotch(float amount) {
        SDLActivity.onNativeMouse(0, MotionEvent.ACTION_SCROLL, 0, amount, false);
    }

    boolean rightClickArmed, rightClickDown;
    private TextView rmbButton;

    float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private TextView key(String label, int keycode) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        paintKey(b, false);
        b.setOnTouchListener((View v, MotionEvent e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    paintKey(v, true);
                    SDLActivity.onNativeKeyDown(keycode);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    paintKey(v, false);
                    SDLActivity.onNativeKeyUp(keycode);
                    return true;
            }
            return true;
        });
        return b;
    }

    /**
     * Dynamic stick: a touch in the stick zone (left 40% of the screen, below
     * the top 25%) becomes the stick centre; the finger direction holds W/A/S/D
     * (diagonals hold two). A short tap without movement is a normal click.
     * The view covers only that zone: Android gives every further finger over a
     * view that already holds one to that view without asking, so a full-screen
     * stick took the cursor finger while held (v0.53 and before).
     */
    static final long STICK_SHOW_MS = 100;

    // ---- cursor mode: touchpad-style mouse

    boolean cursorMode;
    private boolean gamepadMode;
    private GamepadView gamepad;
    private boolean physicalPad;  // a real gamepad is there: it is the controls while plugged in
    private int chosenMode;  // the gear menu's choice: 0 touch, 1 cursor, 2 on-screen gamepad

    /**
     * The controls in use: a plugged-in gamepad wins (the game's controller method, no keys, no cursor pad, no
     * on-screen gamepad); unplugged, the gear menu's choice comes back.
     */
    private void applyControls() {
        cursorMode = chosenMode == 1 && !physicalPad;
        gamepadMode = chosenMode == 2;
        AppLog.i("controls: " + (physicalPad ? "a real gamepad" : cursorMode ? "cursor" : gamepadMode ? "on-screen gamepad" : "touch")
                + (externalInput ? ", keyboard/mouse plugged in" : ""));
        updateGamepad();
        syncInputMethod();
        if (cursorPad != null) cursorPad.invalidate();
    }
    private android.widget.CheckBox rumbleBox, rumbleKeysBox;
    private boolean sdlReady;  // SDL's joysticks run (SDLControllerManager.fnJoysticksReady)

    /**
     * The controller method is in use: a real gamepad (it wins), else the on-screen one unless a keyboard or a
     * mouse is plugged in (then keyboard and mouse); unplugged, the gear menu's choice again.
     */
    private boolean padInUse() {
        return physicalPad || (gamepadMode && !externalInput);
    }

    /** The game's input method follows the controls in use (padInUse): game controller, else keyboard and mouse. */
    private void syncInputMethod() {
        if (!sdlReady) return;
        try {
            nativeSetInputMethod(padInUse() ? 1 : 0);
        } catch (UnsatisfiedLinkError ignored) {
            // an older libfnative
        }
    }

    /**
     * The on-screen gamepad in the gamepad mode: shown, and plugged into SDL once SDL's joysticks run. Not with a
     * mouse or a keyboard plugged in (as the keys).
     */
    private void updateGamepad() {
        if (gamepad == null) return;
        boolean on = gamepadMode && !externalInput && !physicalPad;
        gamepad.setVisibility(on ? View.VISIBLE : View.GONE);
        // with the keys: plugged in unseen, for the game's rumble alone (a trial, gear menu switch)
        // a real gamepad: ours is not plugged in at all (the game takes the real one as its active gamepad)
        boolean plugged = on || (!padInUse() && Haptics.keys());
        Haptics.setPadMode(padInUse());
        // the switch for the controls in use: the gamepad's with the on-screen or a plugged-in gamepad, the keys'
        // with touch / cursor
        for (android.widget.CheckBox b : new android.widget.CheckBox[] {rumbleBox, rumbleKeysBox}) {
            if (b == null) continue;
            boolean usable = b == rumbleBox ? gamepadMode || physicalPad : !padInUse();
            b.setEnabled(usable);
            b.setAlpha(usable ? 1f : 0.4f);  // the menu's theme colours the text: dimmed by hand
        }
        if (plugged && sdlReady) gamepad.attachPad();
        else if (!plugged) gamepad.detachPad();
    }
    CursorPad cursorPad;
    float curX = -1, curY = -1;  // cursor in view pixels
    private int mouseButtons;

    /** 0 touch, 1 cursor, 2 gamepad (before v0.117 only the "cursorMode" flag). */
    private static int controlMode(android.content.SharedPreferences prefs) {
        return prefs.getInt("controlMode", prefs.getBoolean("cursorMode", true) ? 1 : 0);  // new installs: cursor
    }

    private void setControlMode(int mode) {
        chosenMode = mode;
        getSharedPreferences("game", MODE_PRIVATE).edit().putInt("controlMode", mode).putBoolean("cursorMode", mode == 1).apply();
        applyControls();
        rightClickArmed = false;
        if (rmbButton != null) paintKey(rmbButton, false);
        if (cursorPad != null) cursorPad.invalidate();
    }

    void sendMouse(int action) {
        float x = mSurface != null ? mSurface.toBufferX(surfaceX(curX)) : curX, y = mSurface != null ? mSurface.toBufferY(surfaceY(curY)) : curY;
        SDLActivity.onNativeMouse(mouseButtons, action, x, y, false);
    }

    /**
     * A cursor click while the screen keyboard is up: the game gets the clicks (FNSDL_EVENT_TRACE, 2026-11-19) but
     * acts on them only while SDL does not call the keyboard shown. SDL is told "hidden" for the click, then "shown"
     * again if the game still types (nativeTextWanted), else the keyboard goes.
     */
    void clickPastKeyboard() {
        if (mSurface == null) return;
        final float bx = mSurface.toBufferX(surfaceX(curX)), by = mSurface.toBufferY(surfaceY(curY));
        // the keyboard stays on screen; only SDL is told it is hidden for the click: the game ignores clicks while
        // SDL says "screen keyboard shown" (confirmed on the phone, v0.103) — so nothing blinks
        SDLActivity.onNativeScreenKeyboardHidden();
        hudHandler.postDelayed(() -> {
            GameInput.click(MotionEvent.BUTTON_PRIMARY, bx, by);
        }, 50);
        // after the click: still typing (a field) — SDL is told the keyboard is up again; the input ended (a
        // button) — the keyboard goes
        hudHandler.postDelayed(() -> {
            int wanted;
            try {
                wanted = nativeTextWanted();
            } catch (UnsatisfiedLinkError e) {
                wanted = 0;
            }
            if (wanted == 1) SDLActivity.onNativeScreenKeyboardShown();
            else if (keyboardShown()) hideKeyboard();
        }, 300);
    }

    /** Presses (button != 0) or releases all buttons at the cursor. */
    void mouseButton(int button, boolean down) {
        if (curX < 0) { curX = cursorPad.getWidth() / 2f; curY = cursorPad.getHeight() / 2f; }
        if (down) {
            mouseButtons = button;
            sendMouse(MotionEvent.ACTION_DOWN);
        } else {
            mouseButtons = 0;
            sendMouse(MotionEvent.ACTION_UP);
        }
    }

    /**
     * Touchpad: dragging moves the cursor (x1.5), a tap clicks at the cursor,
     * tap then touch again and drag = drag with the left button held.
     */
    float cursorScale = 0.6f;  // the default cursor size: 60 %
    int doubleTapMs = 90;  // cursor mode: a second touch this soon after a tap holds the left button

    /** No Android pointer over [v] and everything in it (our cursor is drawn instead). */
    private void hidePointer(View v) {
        v.setPointerIcon(android.view.PointerIcon.getSystemIcon(this, android.view.PointerIcon.TYPE_NULL));
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) hidePointer(g.getChildAt(i));
        }
    }

    private void addKeyOverlay() {
        FrameLayout overlay = new FrameLayout(this);

        // Cursor mode: the whole screen is a touchpad (under the stick and keys).
        cursorPad = new CursorPad(this);
        overlay.addView(cursorPad, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Left part of the screen: dynamic stick for W A S D. Added before the
        // keys so the keys above it get their touches.
        style = STYLES[styleIndex(getSharedPreferences("game", MODE_PRIVATE).getString("keyStyleName", STYLES[0].name))];
        Stick stick = new Stick(this);
        stickView = stick;
        overlay.addView(stick, new FrameLayout.LayoutParams(0, 0, Gravity.BOTTOM | Gravity.START));
        drive = new DriveKeys(this, overlay);
        overlay.setClipChildren(false);  // the ring may reach past the zone's edge
        // the zone: left 40 % of the screen, below the top quarter
        overlay.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int zw = Math.round((r - l) * 0.4f), zh = Math.round((b - t) * 0.75f);
            FrameLayout.LayoutParams zp = (FrameLayout.LayoutParams) stick.getLayoutParams();
            if (zp.width != zw || zp.height != zh) {
                zp.width = zw;
                zp.height = zh;
                v.post(() -> stick.setLayoutParams(zp));
            }
        });

        // Wheel popup: shown while the wheel key is held.
        wheelPopup = new Wheel(this);
        wheelPopup.setVisibility(View.GONE);
        overlay.addView(wheelPopup, new FrameLayout.LayoutParams(dp(64), dp(170)));

        int m = dp(3);
        // Left column (touch / cursor is in the gear menu)
        // (Escape is the Android back button / gesture, see onBackPressed; Tab and F4 removed in v0.56)
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);

        // from the top: Q(hold = Enter), E(hold = Tab), RMB, R(hold = wheel), Alt(hold = Space), Shift, Ctrl
        enterKey = tapHoldKey("Q", KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_ENTER, "Enter");  // tap = Q, hold = Enter
        left.addView(enterKey, keySize());
        qKey = tapHoldKey("E", KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_TAB, "Tab");  // tap = E, hold = Tab
        left.addView(qKey, keySize());
        rmbKeyView = rmbKey();
        left.addView(rmbKeyView, keySize());
        rKeyView = rWheelKey();
        left.addView(rKeyView, keySize());
        altKey = altSpaceKey();
        left.addView(altKey, keySize());  // tap = Alt, hold = Space, hold and move = Space + stick
        TextView[] mods = modifierPair();  // Shift onto Ctrl = Z, Shift onto Alt = F, Ctrl onto Shift = Ctrl + Shift
        shiftKeyView = mods[0];
        ctrlKey = mods[1];
        left.addView(mods[0], keySize());
        left.addView(mods[1], keySize());
        left.setClipChildren(false);  // a dragged key may leave the column a little

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        lp.setMargins(dp(8), dp(2), 0, 0);
        overlay.addView(left, lp);
        keyColumn = left;
        standardColumn = left;
        // hidden until a game runs: no flash of the keys while the game starts
        keysShown = false;
        left.setVisibility(View.GONE);
        left.setAlpha(0f);
        stick.setVisibility(View.GONE);
        stick.setAlpha(0f);
        useControlsKind(controlsKind());
        gameStateSince = android.os.SystemClock.uptimeMillis();
        hudHandler.post(gameStateTick);
        hudHandler.postDelayed(() -> Updates.atStart(this), 8000);  // a newer FNative on GitHub (when on), the game first

        qb.addQuickBarPanel(overlay);

        // the gamepad mode: the on-screen gamepad instead of the keys and the stick
        gamepad = new GamepadView(this);
        gamepad.setVisibility(View.GONE);
        buttonsAlpha = buttonsAlphaOf(getSharedPreferences("game", MODE_PRIVATE));
        gamepad.setAlpha(buttonsAlpha);
        if (drive != null) drive.setAlpha(buttonsAlpha);
        overlay.addView(gamepad, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        chosenMode = controlMode(getSharedPreferences("game", MODE_PRIVATE));
        gamepadMode = chosenMode == 2;
        cursorMode = chosenMode == 1 && !physicalPad;
        updateGamepad();

        radial = new RadialMenu(this);
        overlay.addView(radial, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        comboCard = new TextView(this);
        comboCard.setGravity(Gravity.CENTER);
        comboCard.setVisibility(View.GONE);
        overlay.addView(comboCard, new FrameLayout.LayoutParams(dp(56), dp(42)));

        // While RMB is armed, the next touch on the game is a right click
        // (held while the finger is down), then the mode switches off.
        overlay.setOnTouchListener((View v, MotionEvent e) -> {
            if (!rightClickArmed && !rightClickDown) return false;
            // overlay covers the surface view: view pixels -> buffer pixels
            float x = mSurface != null ? mSurface.toBufferX(surfaceX(e.getX())) : e.getX();
            float y = mSurface != null ? mSurface.toBufferY(surfaceY(e.getY())) : e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    rightClickDown = true;
                    SDLActivity.onNativeMouse(0, MotionEvent.ACTION_MOVE, x, y, false);
                    SDLActivity.onNativeMouse(MotionEvent.BUTTON_SECONDARY, MotionEvent.ACTION_DOWN, x, y, false);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    SDLActivity.onNativeMouse(MotionEvent.BUTTON_SECONDARY, MotionEvent.ACTION_MOVE, x, y, false);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    SDLActivity.onNativeMouse(0, MotionEvent.ACTION_UP, x, y, false);
                    rightClickDown = false;
                    rightClickArmed = false;
                    paintKey(rmbButton, false);
                    return true;
            }
            return true;
        });

        mLayout.addView(overlay, new RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
    }
}
