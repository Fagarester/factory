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
    private float outputScale = 1f;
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
        outputScale = getIntent().getFloatExtra(EXTRA_OUTPUT_SCALE, 1f);
        if (mSurface != null) {
            // Smaller surface buffer; the display compositor scales it to the screen (changed live: "Графика").
            mSurface.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> applyOutputScale(r - l, b - t));
        }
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
    private void restartThroughLauncher() {
        AppLog.i("restart through the launcher (the game updated itself)");
        android.content.Intent again = new android.content.Intent(GameActivity.this, LauncherActivity.class)
                .putExtra(LauncherActivity.EXTRA_RESTART_GAME, true)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
        if (netPage != null) netPage.destroy();
        startActivity(again);
        hudHandler.postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 300);
    }
    private final int[] gamePing = new int[5];
    static native void nativeCounters(long[] out);
    // CPU time per game tick so far (loader/tick.c): {ticks, update thread ns, game ns}
    static native void nativeTickCpu(long[] out);
    /** The 20 item names of the game's two visible quick bar rows ("" empty), or null without a game (libfnative). */
    static native String[] nativeQuickBar();
    /** 1 in a game, 0 in the menus, -1 unknown (libfnative, GameView hooks). */
    private static native int nativeInGame();
    /** The game's input method (0 keyboard and mouse, 1 game controller), switched on its main thread soon. */
    private static native void nativeSetInputMethod(int method);
    /** 1 while the game's text input is on (libfnsdl → libfnative). */
    private static native int nativeTextWanted();

    // ---- the keys only in a game: hidden in the menus (pausing does not hide them)
    private View keyColumn;
    private boolean keysShown = true;
    // the on-screen controls' opacity (gear menu "Управление": see-through buttons, off by default)
    private float buttonsAlpha = 1f;

    private static float buttonsAlphaOf(android.content.SharedPreferences prefs) {
        return prefs.getBoolean("buttonsSeeThrough", false) ? prefs.getInt("buttonsAlpha", 60) / 100f : 1f;
    }

    /** The keys, the stick and the on-screen gamepad at the chosen opacity (now, without the fade). */
    private void applyButtonsAlpha() {
        for (View v : new View[] {keysShown ? keyColumn : null, keysShown ? stickView : null, gamepad})
            if (v != null) {
                v.animate().cancel();
                v.setAlpha(buttonsAlpha);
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
            if (state < 0) state = android.os.SystemClock.uptimeMillis() - gameStateSince > 15000 ? 1 : 0;
            showKeys(state != 0);
            firstWorldTutorial(world);
            // SDL's joysticks run: the on-screen gamepad may be plugged in
            if (!sdlReady && org.libsdl.app.SDLControllerManager.fnJoysticksReady) {
                sdlReady = true;
                applyFpsLimit();
                applyUpsLimit();
                updateGamepad();  // the gamepad first: the game wants one for its controller method
                syncInputMethod();
            }
            hudHandler.postDelayed(this, 300);
        }
    };

    // a mouse or a keyboard plugged in: the on-screen keys are not needed
    private boolean externalInput;

    private void checkExternalInput() {
        boolean found = false, mouse = false, pad = false;
        String padName = null, inputName = null;
        for (int id : android.view.InputDevice.getDeviceIds()) {
            android.view.InputDevice d = android.view.InputDevice.getDevice(id);
            if (d == null || d.isVirtual()) continue;
            // a gamepad, also one built into a gaming phone (not "external")
            // (both kinds: a phone's own keys or a TV remote are only one of them)
            if (d.supportsSource(android.view.InputDevice.SOURCE_GAMEPAD) && d.supportsSource(android.view.InputDevice.SOURCE_JOYSTICK)) {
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
        for (View v : new View[] {keyColumn, stickView}) {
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
    private Hud hud;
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
    private float surfaceY(float overlayY) {
        return mSurface != null ? overlayY - mSurface.getTranslationY() : overlayY;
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
    private void cameraFollowCursor() {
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

    @Override
    protected boolean showOwnKeyboard(int inputType) {
        AppLog.i("text input asked (type 0x" + Integer.toHexString(inputType) + "): " + (ownKeyboardOn() ? "own keyboard" : "system keyboard"));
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
            if (ownKeyboard == null || !ownKeyboard.shown()) return;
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
            if (ownKeyboardClosed && wanted == 1) showOwnKeyboard(0);
        }, 300);
    }

    /** Whether the screen keyboard is on screen (the window's IME insets; SDL's text field focused as a fallback). */
    private boolean keyboardShown() {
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

    private MouseCursor mouseCursor;

    private static boolean isMouse(MotionEvent e) {
        return e.getPointerCount() > 0 && e.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE;
    }

    /** Our own screens open (the mouse is for them then): the gear menu, the tutorial, the quick bar panel. */
    private boolean ourUiOpen() {
        return menuOpen() || (tutorial != null && tutorial.getVisibility() == View.VISIBLE)
                || (qbLayer != null && qbLayer.getVisibility() == View.VISIBLE);
    }

    private boolean onView(View v, float x, float y) {
        if (v == null || v.getVisibility() != View.VISIBLE) return false;
        int[] a = new int[2];
        v.getLocationInWindow(a);
        return x >= a[0] && x < a[0] + v.getWidth() && y >= a[1] && y < a[1] + v.getHeight();
    }

    private void mouseToGame(int buttons, int action, float x, float y) {
        float bx = mSurface != null ? mSurface.toBufferX(x) : x, by = mSurface != null ? mSurface.toBufferY(surfaceY(y)) : y;
        SDLActivity.onNativeMouse(buttons, action, bx, by, false);
    }

    // a captured mouse (a mouse is plugged in): Android sends only movement; our cursor moves by it times the
    // sensitivity (gear menu), the system pointer never shows. Clicks on our screens are handed to them as touches.
    private boolean mousePresent, uiPress;
    private long uncapturedSince;  // a mouse event without the capture: since when
    private float mouseSens = 1.5f;  // the default sensitivity: 150 %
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
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN && ev.getX() > dp(80) && keyboardLift == 0
                && !onView(ownKeyboard, ev.getX(), ev.getY())) {  // typing on the own keyboard is not a touch of the game
            lastGameTouchY = ev.getY();  // a touch of the game (right of the key column): the field typed into
            lastGameTouchX = ev.getX();
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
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
    // keeps the GL context on a pbuffer, 30 FPS, sound paused; KeepRunningService keeps the process alive); without it
    // the game waits as before. Not with the native Vulkan renderer (its swapchain is the window's).
    private static native void nativeSetBackground(boolean background, boolean run);
    static volatile boolean inBackground;  // the voice of other players is not played then either

    private boolean backgroundRunWanted() {
        String renderer = startedWith("FN_RENDERER");
        return gamePrefs().getBoolean("backgroundRun", false) && (renderer == null || renderer.equals("gles"));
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
        if (hud != null) hud.stop();
        if (bench != null) bench.stop();
        hudHandler.removeCallbacks(gameStateTick);
        hudHandler.removeCallbacks(restartTick);  // re-posts itself every 0.5 s: it held this activity after the end
        hudHandler.removeCallbacks(ownKeyboardWatch);
        if (self == this) self = null;
        AppLog.i("destroy");
        AppLog.stop();
        super.onDestroy();
    }

    private void applyOutputScale(int viewW, int viewH) {
        if (viewW <= 0 || viewH <= 0) return;
        if (outputScale >= 0.999f) {  // native size again (after a live change)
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
    private android.widget.CheckBox[] styleBoxes;
    private View stylePanel;

    /** Key / panel background: gradient with an edge, effect, bevel lines. */
    private android.graphics.drawable.Drawable background(KeyStyle s, boolean pressed, boolean panel) {
        return background(s, pressed, panel, true);
    }

    /** Round key: the largest circle in the bounds, gradient fill, edge, light arc on top. */
    private class CircleBg extends android.graphics.drawable.Drawable {
        private final KeyStyle s;
        private final boolean pressed;
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        CircleBg(KeyStyle s, boolean pressed) { this.s = s; this.pressed = pressed; }

        @Override
        public void draw(android.graphics.Canvas c) {
            android.graphics.Rect b = getBounds();
            float cx = b.exactCenterX(), cy = b.exactCenterY(), sw = dp((float) s.strokeDp);
            float r = Math.min(b.width(), b.height()) / 2f - sw / 2 - dp(0.5f);
            p.setStyle(android.graphics.Paint.Style.FILL);
            p.setColor(0x60000000);  // drop shadow
            c.drawCircle(cx, cy + dp(1.5f), r, p);
            p.setShader(new android.graphics.LinearGradient(0, cy - r, 0, cy + r,
                    pressed ? s.pTop : s.top, pressed ? s.pBottom : s.bottom, android.graphics.Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, r, p);
            p.setShader(null);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            if (!pressed && s.highlight != 0) {
                p.setColor(s.highlight);
                p.setStrokeWidth(dp(1.2f));
                float k = r - sw - dp(1.5f);
                c.drawArc(cx - k, cy - k, cx + k, cy + k, 200, 140, false, p);
            }
            if (sw > 0) {
                p.setColor(pressed ? s.pStroke : s.stroke);
                p.setStrokeWidth(sw);
                c.drawCircle(cx, cy, r, p);
            }
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(android.graphics.ColorFilter f) {}
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    private android.graphics.drawable.Drawable background(KeyStyle s, boolean pressed, boolean panel, boolean round) {
        if (round && s.circle && !panel) return new CircleBg(s, pressed);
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

    private void styleText(TextView t, KeyStyle s, int color, boolean shadow) {
        t.setTextColor(color);
        t.setTypeface(s.mono ? android.graphics.Typeface.MONOSPACE : android.graphics.Typeface.DEFAULT,
                s.bold ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        if (shadow && s.shadow) t.setShadowLayer(dp(2f), 0, dp(1f), 0xCC000000);
        else t.setShadowLayer(0, 0, 0, 0);
    }

    /** Draws a key in style s: background, label, and in icon styles an icon over a small label. */
    private void paintKeyAs(TextView t, KeyStyle s, boolean pressed) {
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
            t.setText(s.noLabel ? "" : s.caps ? Tr.t(label).toUpperCase() : Tr.t(label));
            t.setTextSize(s.caps ? 8.5f : 9);
            t.setPadding(0, s.noLabel ? 0 : dp(2), 0, 0);
        } else {
            t.setCompoundDrawables(null, null, null, null);
            t.setText(s.caps ? Tr.t(label).toUpperCase() : Tr.t(label));
            t.setTextSize(label.length() > 4 ? 13 : 14);
            t.setPadding(0, 0, 0, 0);
        }
        styleText(t, s, color, !pressed);
    }

    /** Draws a key in the current style; remembers the state for restyling. */
    private void paintKey(View v, boolean pressed) {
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

    private void tintGroup(android.view.ViewGroup g) {
        for (int k = 0; k < g.getChildCount(); k++) {
            View c = g.getChildAt(k);
            if ("preview".equals(c.getTag()) || "tab".equals(c.getTag())) continue;  // previews and tabs keep their own look
            if (c instanceof android.widget.CompoundButton)
                ((android.widget.CompoundButton) c).setButtonTintList(android.content.res.ColorStateList.valueOf(style.accent));
            if (c instanceof TextView) styleText((TextView) c, style, style.panelText, true);
            else if (c instanceof android.view.ViewGroup) tintGroup((android.view.ViewGroup) c);
        }
    }

    private void applyStyle(int i) {
        style = STYLES[Math.max(0, Math.min(STYLES.length - 1, i))];
        getSharedPreferences("game", MODE_PRIVATE).edit().putString("keyStyleName", style.name).apply();
        for (TextView t : styledKeys) paintKey(t, Boolean.TRUE.equals(t.getTag()));
        if (modeGroup != null) paintPanel((android.view.ViewGroup) modeGroup);
        if (stylePanel != null) paintPanel((android.view.ViewGroup) stylePanel);
        paintTabs();
        paintMenuTabs();
        if (stylePanel != null && stylePanel.getBackground() != null) stylePanel.getBackground().setAlpha(225);  // see-through
        applySkin();
        if (stickView != null) stickView.invalidate();
        if (wheelPopup != null) wheelPopup.invalidate();
    }

    private int pickerTab;
    private TextView[] tabViews;

    private void paintTabs() {
        if (tabViews == null) return;
        for (int t = 0; t < tabViews.length; t++) {
            boolean on = t == pickerTab;
            if (skinned()) skinTab(tabViews[t], on);
            else {
                tabViews[t].setBackground(background(style, on, false, false));
                styleText(tabViews[t], style, on ? style.pText : style.text, !on);
            }
        }
    }

    /**
     * The gear menu's "Темы" page: a row of tabs (scrolls left/right), and the
     * styles of the chosen tab (scrolls up/down): checkbox with the name and a
     * sample key in that style. Only one style is on. A sideways swipe over the
     * list goes to the next / previous tab.
     */
    private View stylePicker() {
        android.content.SharedPreferences prefs = getSharedPreferences("game", MODE_PRIVATE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        android.widget.HorizontalScrollView tabScroll = new android.widget.HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabViews = new TextView[TABS.length];
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        android.widget.ScrollView[] scrollRef = new android.widget.ScrollView[1];
        styleBoxes = new android.widget.CheckBox[STYLES.length];

        java.util.function.IntConsumer showTab = new java.util.function.IntConsumer() {
            @Override
            public void accept(int t) {
                pickerTab = (t + TABS.length) % TABS.length;
                prefs.edit().putInt("keyStyleTab", pickerTab).apply();
                paintTabs();
                View tv = tabViews[pickerTab];
                tabScroll.post(() -> tabScroll.smoothScrollTo(Math.max(0, tv.getLeft() - dp(24)), 0));
                list.removeAllViews();
                java.util.Arrays.fill(styleBoxes, null);
                int chosenRow = -1;
                for (int k = 1; k < TABS[pickerTab].length; k++) {
                    final int n = styleIndex(TABS[pickerTab][k]);
                    LinearLayout row = new LinearLayout(GameActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    android.widget.CheckBox b = new android.widget.CheckBox(GameActivity.this);
                    b.setText(Tr.t(STYLES[n].name));
                    b.setTextSize(13);
                    b.setChecked(STYLES[n] == style);
                    if (STYLES[n] == style) chosenRow = k - 1;
                    View.OnClickListener pick = v -> {
                        for (android.widget.CheckBox o : styleBoxes) if (o != null) o.setChecked(o == styleBoxes[n]);  // a tap on the current one keeps it on
                        applyStyle(n);
                    };
                    b.setOnClickListener(pick);
                    styleBoxes[n] = b;
                    row.addView(b, new LinearLayout.LayoutParams(dp(150), dp(40)));
                    TextView sample = new TextView(GameActivity.this);
                    sample.setTag("preview");
                    sample.setText("R");
                    sample.setGravity(Gravity.CENTER);
                    paintKeyAs(sample, STYLES[n], false);
                    sample.setOnClickListener(pick);
                    LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(48), dp(36));
                    sp.setMargins(dp(4), dp(2), dp(2), dp(2));
                    row.addView(sample, sp);
                    list.addView(row);
                }
                tintGroup(list);
                if (skinned()) skin.skin(list);
                final int rowIndex = chosenRow;
                android.widget.ScrollView scroll = scrollRef[0];
                scroll.post(() -> {  // show the chosen style, else the top
                    View r = rowIndex >= 0 ? list.getChildAt(rowIndex) : null;
                    scroll.scrollTo(0, r != null ? Math.max(0, r.getTop() - scroll.getHeight() / 3) : 0);
                });
            }
        };

        for (int t = 0; t < TABS.length; t++) {
            final int n = t;
            TextView tv = new TextView(this);
            tv.setTag("tab");
            tv.setText(Tr.t(TABS[t][0]));
            tv.setTextSize(13);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(10), 0, dp(10), 0);
            tv.setOnClickListener(v -> showTab.accept(n));
            tabViews[t] = tv;
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34));
            tp.setMargins(dp(2), dp(2), dp(2), dp(4));
            tabRow.addView(tv, tp);
        }
        tabScroll.addView(tabRow);
        box.addView(tabScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // sideways swipe over the list = next / previous tab; up/down still scrolls
        android.view.GestureDetector swipe = new android.view.GestureDetector(this, new android.view.GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (a == null || Math.abs(vx) < dp(400) || Math.abs(vx) < Math.abs(vy) * 1.5f) return false;
                showTab.accept(pickerTab + (vx < 0 ? 1 : -1));
                return true;
            }
        });
        android.widget.ScrollView scroll = new android.widget.ScrollView(this) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent e) {
                if (swipe.onTouchEvent(e)) {  // a swipe is not a tap on the row under the finger
                    MotionEvent c = MotionEvent.obtain(e);
                    c.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(c);
                    c.recycle();
                    return true;
                }
                return super.dispatchTouchEvent(e);
            }
        };
        scroll.setScrollbarFadingEnabled(false);
        scrollRef[0] = scroll;
        scroll.addView(list);
        box.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        showTab.accept(prefs.getInt("keyStyleTab", tabOf(style.name)));
        return box;
    }

    // ---- the gear (bottom-right corner) and its menu over the on-screen keys:
    // Управление (touch / cursor), Темы (key styles), Производительность (HUD), Графика, Сеть (NetPage), Чат (NetChat).

    private View menuScrim, menuPanel;
    private final View[] menuPages = new View[6];
    private NetPage netPage;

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
        if (!on && netPage != null) netPage.onPause();  // the camera closes with the menu
        if (!on && netChat != null) {  // the chat's keyboard goes with the menu
            View f = getCurrentFocus();
            if (f instanceof android.widget.EditText)
                ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(f.getWindowToken(), 0);
        }
    }

    /** Controls of a switched-off option drawn pale (the game's theme draws a disabled slider as an enabled one). */
    private static void dimOff(boolean on, View... views) {
        for (View v : views) v.setAlpha(on ? 1f : 0.4f);
    }

    /** A gear menu button as on the network page: full width, 13 sp, at least 40 dp high. */
    private android.widget.Button menuButton(String text) {
        android.widget.Button b = new android.widget.Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(13);
        b.setMinHeight(dp(40));
        b.setMinimumHeight(dp(40));
        b.setPadding(dp(10), dp(6), dp(10), dp(6));
        return b;
    }

    private static LinearLayout.LayoutParams fullWidth(int top) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        l.topMargin = top;
        return l;
    }

    /** "Сжатие текстур игры" (TextureCompressor, ported from the Factory app): ×2 / ×5 in place, forever — two
     * warnings first; the game's atlas cache goes after it (else the game shows the old textures from it). */
    private View textureCompressionSection() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(16), 0, 0);
        TextView head = new TextView(this);
        head.setText(Tr.t("Сжатие текстур игры"));
        head.setTextSize(15);
        head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.setPadding(dp(8), 0, dp(8), dp(4));
        box.addView(head);
        File dir = gameDir();
        TextView state = menuNote("");
        state.setTextSize(13);
        box.addView(state);
        box.addView(menuNote(Tr.t("Уменьшает файлы текстур игры на диске: меньше места, качество картинки ниже. Видеопамять и FPS не меняются "
                + "(игра сама пережимает текстуры для видеокарты). Меню, интерфейс и иконки не трогаются. Навсегда: вернуть нельзя.")));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBaselineAligned(false);
        android.widget.Button light = menuButton(Tr.t("Лёгкое ×2\nпочти без потери качества")), strong = menuButton(Tr.t("Сильное ×5\nкачество заметно хуже"));
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        half.setMargins(0, dp(4), dp(4), 0);
        row.addView(light, half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        half2.setMargins(dp(4), dp(4), 0, 0);
        row.addView(strong, half2);
        box.addView(row);
        Runnable show = () -> {
            int lvl = dir != null ? TextureCompressor.level(dir) : TextureCompressor.ORIGINAL;
            state.setText(lvl == TextureCompressor.STRONG ? Tr.t("Сейчас: текстуры сжаты ×5 (сильное)")
                    : lvl == TextureCompressor.LIGHT ? Tr.t("Сейчас: текстуры сжаты ×2 (лёгкое)") : Tr.t("Сейчас: оригинальные текстуры"));
            boolean can = dir != null && TextureCompressor.available();
            light.setEnabled(can && lvl < TextureCompressor.LIGHT);
            strong.setEnabled(can && lvl < TextureCompressor.STRONG);
            dimOff(light.isEnabled(), light);
            dimOff(strong.isEnabled(), strong);
        };
        show.run();
        light.setOnClickListener(v -> confirmCompression(dir, TextureCompressor.LIGHT, show));
        strong.setOnClickListener(v -> confirmCompression(dir, TextureCompressor.STRONG, show));
        return box;
    }

    private void confirmCompression(File dir, int level, Runnable after) {
        String name = level == TextureCompressor.STRONG ? Tr.t("сильное ×5") : Tr.t("лёгкое ×2");
        String back = Tr.t("Вернуть оригинальные текстуры будет нельзя. Единственный путь назад — начать всё с нуля: удалить приложение "
                + "(и папку игры), установить FNative заново, затем скачать игру с официального сайта factorio.com или распаковать её из архива.");
        new android.app.AlertDialog.Builder(this)
                .setTitle(Tr.t("Внимание: это безвозвратно"))
                .setMessage(Tr.t("Сжатие текстур (") + name + Tr.t(") навсегда изменит файлы игры в её папке:\n") + dir
                        + Tr.t("\n\nКартинка станет хуже, место на диске освободится. Скорость игры и видеопамять не изменятся.\n\n") + back)
                .setPositiveButton(Tr.t("Понимаю, дальше"), (d, w) -> new android.app.AlertDialog.Builder(this)
                        .setTitle(Tr.t("Последнее предупреждение"))
                        .setMessage(Tr.t("Точно сжать текстуры навсегда? Обратно — только удаление приложения и новая установка игры с нуля "
                                + "(скачать с factorio.com или распаковать архив).\n\nЭто займёт несколько минут. Сжатые текстуры игра покажет после перезапуска."))
                        .setPositiveButton(Tr.t("Сжать навсегда"), (d2, w2) -> runCompression(dir, level, after))
                        .setNegativeButton(Tr.t("Отмена"), null).show())
                .setNegativeButton(Tr.t("Отмена"), null).show();
    }

    private void runCompression(File dir, int level, Runnable after) {
        TextView text = menuNote(Tr.t("Сжимаю текстуры: 0%"));
        text.setTextSize(15);
        text.setPadding(dp(20), dp(16), dp(20), dp(8));
        android.app.AlertDialog progress = new android.app.AlertDialog.Builder(this)
                .setTitle(Tr.t("Сжатие текстур игры")).setView(text).setCancelable(false).show();
        new Thread(() -> {
            TextureCompressor.Result r = TextureCompressor.compressInPlace(dir, level,
                    p -> runOnUiThread(() -> text.setText(Tr.t("Сжимаю текстуры: ") + p + "%")));
            File atlas = new File(dir, "atlas-cache.dat");  // made from the old textures: the game builds it again
            if (r.shrunk > 0 && atlas.isFile()) atlas.delete();
            File log = Dirs.work("compression-report.txt");
            try {
                java.nio.file.Files.write(log.toPath(), r.report.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (Exception ignored) {
                // the report is extra
            }
            runOnUiThread(() -> {
                progress.dismiss();
                after.run();
                new android.app.AlertDialog.Builder(this)
                        .setTitle(r.ok ? Tr.t("Текстуры сжаты") : Tr.t("Сжатие закончилось с ошибками"))
                        .setMessage(String.format(java.util.Locale.ROOT, Tr.t("Сжато %d из %d PNG, %d МБ → %d МБ. Игра покажет их после перезапуска "
                                + "(кэш атласов соберётся заново, первая загрузка дольше).\nОтчёт: Download/FactorioNative/compression-report.txt"),
                                r.shrunk, r.total, r.inBytes >> 20, r.outBytes >> 20))
                        .setPositiveButton("OK", null).show();
            });
        }, "fnative-texshrink").start();
    }

    /** "Расположение игры": where the folder is, what each place means, the move (done by the launcher, GameMover). */
    private View gameLocationSection() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(16), 0, 0);
        TextView head = new TextView(this);
        head.setText(Tr.t("Расположение игры"));
        head.setTextSize(15);
        head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.setPadding(dp(8), 0, dp(8), dp(4));
        box.addView(head);
        File dir = gameDir();
        boolean internal = GameMover.isInternal(this, dir);
        TextView where = menuNote((internal ? Tr.t("Сейчас: внутренняя память приложения") : Tr.t("Сейчас: общая память (Download)"))
                + "\n" + dir + Tr.t("\nРазмер: считаю…"));
        where.setTextSize(13);
        box.addView(where);
        new Thread(() -> {
            long size = dir != null ? GameMover.size(dir) : 0;
            runOnUiThread(() -> where.setText(where.getText().toString().replace(Tr.t("считаю…"),
                    String.format(java.util.Locale.ROOT, "%.2f ГБ", size / 1073741824.0))));
        }, "fnative-size").start();
        LinearLayout details = new LinearLayout(this);  // the pros and cons: folded, the button below stays
        details.setOrientation(LinearLayout.VERTICAL);
        details.setVisibility(View.GONE);
        android.widget.Button fold = menuButton(Tr.t("Описание (развернуть)"));  // a real button: plain text did not look pressable
        fold.setOnClickListener(v -> {
            boolean open = details.getVisibility() != View.VISIBLE;
            details.setVisibility(open ? View.VISIBLE : View.GONE);
            fold.setText(open ? Tr.t("Описание (свернуть)") : Tr.t("Описание (развернуть)"));
        });
        box.addView(fold, fullWidth(dp(4)));
        box.addView(details);
        details.addView(menuNote(Tr.t("Общая память (Download/factorio):\n"
                + "+ видна в файловом менеджере и с компьютера по USB: моды, сохранения, замена игры;\n"
                + "+ остаётся при удалении приложения; одна папка для FNative и FNative Lab (если установлена);\n"
                + "− медленнее: загрузка, сохранения и установка обновлений идут через прослойку Android (FUSE).")));
        details.addView(menuNote(Tr.t("Внутренняя память приложения (личная папка FNative, не сам APK):\n"
                + "+ без прослойки FUSE — должна быть быстрее (на телефонах ещё не замерено);\n"
                + "+ другие приложения её не видят;\n"
                + "− удаляется вместе с приложением и при «Очистить данные» — вместе с сохранениями и модами!\n"
                + "− файловый менеджер её не видит: моды и сохранения класть труднее;\n"
                + "− FNative Lab (если установлена) перестанет находить игру: у каждого приложения своя внутренняя память.")));
        android.widget.Button move = menuButton(internal ? Tr.t("Вернуть игру в общую память (Download)") : Tr.t("Перенести игру во внутреннюю память"));
        move.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                .setTitle(move.getText())
                .setMessage(Tr.t("Игра закроется (сохрани её перед этим), файлы переместятся, затем игра запустится с нового места.\n\n")
                        + (internal ? Tr.t("Папка вернётся в Download/factorio (или factorio-2, если та занята).")
                                : Tr.t("Помни: при удалении приложения или «Очистить данные» игра с сохранениями удалится."))
                        + Tr.t("\n\nПеренос идёт по файлу: если он прервётся, то продолжится при следующем запуске."))
                .setPositiveButton(Tr.t("Перенести"), (d, w) -> {
                    android.content.Intent go = new android.content.Intent(this, LauncherActivity.class)
                            .putExtra(LauncherActivity.EXTRA_MOVE_GAME, internal ? "shared" : "internal")
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    if (netPage != null) netPage.destroy();
                    startActivity(go);
                    hudHandler.postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 300);
                })
                .setNegativeButton(Tr.t("Отмена"), null).show());
        box.addView(move, fullWidth(dp(4)));
        return box;
    }

    // ---- "Графика": the launcher's resolution settings, changed live. The surface size (output) is set here; the
    // render scale goes to libfnsdl (fn_upscale.c) through libfnative. Saved in the launcher's settings (multi-process
    // read there), so the next start uses them too.
    private static native void nativeSetRenderScale(float scale, boolean gsr);

    // ---- the game's sound volume (1 = as set in the game): the walkie-talkie lowers it while someone talks (NetChat);
    // libfnsdl moves the game's audio devices to it smoothly
    private static native void nativeSetGameVolume(float v);

    static void setGameVolume(float v) {
        try {
            nativeSetGameVolume(v);
        } catch (UnsatisfiedLinkError ignored) {
            // no loader
        }
    }

    @SuppressWarnings("deprecation")  // MODE_MULTI_PROCESS: the launcher (another process) reads these again
    private android.content.SharedPreferences launcherPrefs() {
        return getSharedPreferences("launcher", MODE_MULTI_PROCESS);
    }

    // ---- auto-rotate ("Графика"): on = the screen follows the phone (all four sides, the phone's rotation lock not
    // asked); off = the side it shows now stays, however the phone turns — also at the next start (prefs rotationLock)

    /** The side the screen shows now, as an ActivityInfo orientation (phones and tablets: from the natural side). */
    private int currentOrientation() {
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

    private void applyRotation() {
        if (gamePrefs().getBoolean("autoRotate", true)) setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
        else setRequestedOrientation(gamePrefs().getInt("rotationLock", currentOrientation()));
    }

    /** SDL asks for an orientation when the game's window opens: ours (auto-rotate setting) instead. */
    @Override
    public void setOrientationBis(int w, int h, boolean resizable, String hint) {
        runOnUiThread(this::applyRotation);
    }

    private View graphicsPage() {
        android.content.SharedPreferences lp = launcherPrefs();
        LinearLayout g = new LinearLayout(this);
        g.setOrientation(LinearLayout.VERTICAL);
        android.widget.CheckBox rotate = new android.widget.CheckBox(this);
        rotate.setText(Tr.t("Автоповорот экрана"));
        rotate.setTextSize(15);
        rotate.setChecked(gamePrefs().getBoolean("autoRotate", true));
        rotate.setOnCheckedChangeListener((b, on) -> {
            gamePrefs().edit().putBoolean("autoRotate", on).putInt("rotationLock", currentOrientation()).apply();
            applyRotation();
        });
        g.addView(rotate);
        g.addView(menuNote(Tr.t("Выключен — экран остаётся в том положении, в котором он сейчас (книжное, альбомное влево или вправо), как ни поворачивай телефон.")));
        TextView outText = menuNote(""), scaleText = menuNote("");
        outText.setTextSize(15);
        scaleText.setTextSize(15);
        android.widget.SeekBar outBar = new android.widget.SeekBar(this), scaleBar = new android.widget.SeekBar(this);
        outBar.setMax(10);   // 50, 55 ... 100 %
        scaleBar.setMax(9);  // 50, 55 ... 95 %
        outBar.setProgress((lp.getInt("outputScale", 100) - 50) / 5);
        scaleBar.setProgress((lp.getInt("renderScale", 75) - 50) / 5);
        android.widget.CheckBox upOn = new android.widget.CheckBox(this);
        upOn.setText(Tr.t("Апскейл включён"));
        upOn.setTextSize(15);
        upOn.setChecked(lp.getBoolean("upscaleOn", false));
        android.widget.RadioGroup kind = new android.widget.RadioGroup(this);
        android.widget.RadioButton gsr = new android.widget.RadioButton(this), bil = new android.widget.RadioButton(this);
        gsr.setText(Tr.t("Snapdragon GSR — чётче (≈0,3 мс на кадр)"));
        bil.setText(Tr.t("Билинейный — мягче, дешевле (≈0,15 мс)"));
        for (android.widget.RadioButton rb : new android.widget.RadioButton[] {gsr, bil}) {
            rb.setId(View.generateViewId());
            rb.setTextSize(15);
            kind.addView(rb);
        }
        (("bilinear".equals(lp.getString("upscaler", "gsr"))) ? bil : gsr).setChecked(true);
        TextView info = menuNote("");
        Runnable describe = () -> {
            int o = 50 + outBar.getProgress() * 5, p = 50 + scaleBar.getProgress() * 5;
            android.graphics.Point size = new android.graphics.Point();
            getWindowManager().getDefaultDisplay().getRealSize(size);
            int w = Math.max(size.x, size.y), h = Math.min(size.x, size.y);
            int ow = Math.round(w * o / 100f), oh = Math.round(h * o / 100f), rw = Math.round(ow * p / 100f), rh = Math.round(oh * p / 100f);
            outText.setText(Tr.t("Разрешение экрана: ") + o + "% — " + ow + "×" + oh + (o < 100 ? "" : Tr.t(" (родное)")));
            scaleText.setText(Tr.t("Масштаб рендера: ") + p + "%");
            boolean on = upOn.isChecked();
            scaleBar.setEnabled(on);
            dimOff(on, scaleBar, scaleText);
            gsr.setEnabled(on);
            bil.setEnabled(on);
            info.setText(on ? Tr.t("Игра рисует ") + rw + "×" + rh + Tr.t(" → апскейл до ") + ow + "×" + oh
                    + (o < 100 ? Tr.t(" → дисплей до ") + w + "×" + h : "") + Tr.t(". Интерфейс игры при апскейле крупнее.")
                    : Tr.t("Игра рисует ") + ow + "×" + oh + (o < 100 ? Tr.t(" → дисплей до ") + w + "×" + h : "") + ".");
        };
        Runnable applyOut = () -> {
            int o = 50 + outBar.getProgress() * 5;
            launcherPrefs().edit().putInt("outputScale", o).commit();
            outputScale = o / 100f;
            if (mSurface != null) applyOutputScale(mSurface.getWidth(), mSurface.getHeight());
        };
        Runnable applyScale = () -> {
            int p = 50 + scaleBar.getProgress() * 5;
            boolean on = upOn.isChecked(), useGsr = gsr.isChecked();
            launcherPrefs().edit().putBoolean("upscaleOn", on).putInt("renderScale", p)
                    .putString("upscaler", useGsr ? "gsr" : "bilinear").commit();
            try {
                nativeSetRenderScale(on ? p / 100f : 1f, useGsr);
            } catch (UnsatisfiedLinkError ignored) {
                // no loader (not in the game)
            }
        };
        android.widget.SeekBar.OnSeekBarChangeListener l = new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int v, boolean user) {
                describe.run();
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) {  // applied on release: the game remakes its buffers once
                if (b == outBar) applyOut.run();
                else applyScale.run();
            }
        };
        outBar.setOnSeekBarChangeListener(l);
        scaleBar.setOnSeekBarChangeListener(l);
        upOn.setOnCheckedChangeListener((b, on) -> {
            describe.run();
            applyScale.run();
        });
        kind.setOnCheckedChangeListener((gr, id) -> applyScale.run());
        g.addView(outText);
        g.addView(outBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        g.addView(upOn);
        g.addView(scaleText);
        g.addView(scaleBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        g.addView(kind);
        g.addView(info);
        describe.run();
        addRendererChoice(g, lp);
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(g);
        return sv;
    }

    /** A setting this process was started with (the launcher's "--fn-env KEY=VALUE" arguments), or null. */
    private String startedWith(String key) {
        String[] args = getIntent().getStringArrayExtra(EXTRA_ARGS);
        if (args != null)
            for (String a : args)
                if (a.startsWith(key + "=")) return a.substring(key.length() + 1);
        return null;
    }

    /** "Графика": OpenGL ES or Vulkan, and the game's atlas cache (on by default) — for the next start of the game
     * (a renderer cannot be changed in a running game: every texture lives in the old one). Written to the launcher's
     * settings, which start the game. */
    private void addRendererChoice(LinearLayout g, android.content.SharedPreferences lp) {
        String renderer = startedWith("FN_RENDERER");
        boolean nowVulkan = renderer != null && !renderer.equals("gles"), nowAngle = "1".equals(startedWith("FN_ANGLE"));
        TextView head = new TextView(this);
        head.setText(Tr.t("Рендер"));
        head.setTextSize(16);  // a heading in the game's look (FactorioSkin: caption colour, bold)
        head.setPadding(0, dp(12), 0, 0);
        g.addView(head);
        android.widget.RadioGroup r = new android.widget.RadioGroup(this);
        android.widget.RadioButton gles = new android.widget.RadioButton(this), vk = new android.widget.RadioButton(this);
        // "native": the share of the game's graphics calls per frame that reach the driver without our layer
        // (FNGL_PROF, _autosave11 in proot, 2026-11-25: OpenGL ES 3150 of 3263; nvk draws in Vulkan only)
        gles.setText(Tr.t("OpenGL ES — нативный на 97 %"));
        vk.setText(Tr.t("Vulkan — нативный на 100 %"));
        for (android.widget.RadioButton rb : new android.widget.RadioButton[] {gles, vk}) {
            rb.setId(View.generateViewId());
            rb.setTextSize(15);
            r.addView(rb);
        }
        (lp.getBoolean("vulkan", false) ? vk : gles).setChecked(true);
        g.addView(r);
        // ANGLE: only with OpenGL ES (the system's OpenGL ES on Vulkan), shown while OpenGL ES is chosen
        android.widget.CheckBox angle = new android.widget.CheckBox(this);
        angle.setText(Tr.t("ANGLE (системный, OpenGL ES через Vulkan)"));
        angle.setTextSize(15);
        angle.setChecked(lp.getBoolean("angle", false));
        android.widget.RadioGroup.LayoutParams al = new android.widget.RadioGroup.LayoutParams(
                android.widget.RadioGroup.LayoutParams.MATCH_PARENT, android.widget.RadioGroup.LayoutParams.WRAP_CONTENT);
        al.leftMargin = dp(28);  // right under the OpenGL ES choice, indented
        r.addView(angle, 1, al);
        // a plain restart: no save, no save loaded after it (the game starts at its main menu); highlighted while the
        // chosen renderer is not the running one
        android.widget.Button restart = menuButton(Tr.t("Перезапустить игру"));
        restart.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                .setMessage(Tr.t("Перезапустить игру? Игра не сохраняется: несохранённый прогресс пропадёт."))
                .setPositiveButton(Tr.t("Перезапустить"), (d, w) -> restartThroughLauncher())
                .setNegativeButton(Tr.t("Отмена"), null)
                .show());
        android.content.res.ColorStateList plain = restart.getTextColors();
        Runnable mark = () -> {
            angle.setVisibility(vk.isChecked() ? View.GONE : View.VISIBLE);
            boolean diff = vk.isChecked() != nowVulkan || (!vk.isChecked() && angle.isChecked() != nowAngle);
            restart.setSelected(diff);  // the game's look: an orange button (FactorioSkin.button)
            if (!skinOn) restart.setTextColor(diff ? android.content.res.ColorStateList.valueOf(0xFFFF9F1C) : plain);
        };
        r.setOnCheckedChangeListener((gr, id) -> {
            launcherPrefs().edit().putBoolean("vulkan", id == vk.getId()).commit();
            mark.run();
        });
        angle.setOnCheckedChangeListener((b, on) -> {
            launcherPrefs().edit().putBoolean("angle", on).commit();
            mark.run();
        });
        mark.run();
        g.addView(restart, fullWidth(dp(4)));
        android.widget.CheckBox cache = new android.widget.CheckBox(this);
        cache.setText(Tr.t("Кэш атласов игры — быстрая загрузка со второго запуска"));
        cache.setTextSize(15);
        cache.setChecked(lp.getBoolean("atlasCache", true));
        cache.setOnCheckedChangeListener((b, on) -> launcherPrefs().edit().putBoolean("atlasCache", on).commit());
        // the game's trash icon: deletes the atlas cache (the game writes it again on its next start)
        android.widget.ImageButton trash = new android.widget.ImageButton(this);
        android.graphics.Bitmap ti = trashIcon();
        if (ti != null) trash.setImageBitmap(ti);
        else trash.setImageResource(android.R.drawable.ic_menu_delete);
        trash.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        trash.setContentDescription(Tr.t("Сбросить кэш атласов"));
        trash.setOnClickListener(v -> {
            File f = gameDir() != null ? new File(gameDir(), "atlas-cache.dat") : null;
            long mb = f != null && f.isFile() ? f.length() >> 20 : 0;
            new android.app.AlertDialog.Builder(this)
                    .setMessage(mb > 0 ? String.format(java.util.Locale.ROOT, Tr.t("Сбросить кэш атласов (%d МБ)? Игра соберёт его заново при следующем запуске (дольше обычного)."), mb)
                            : Tr.t("Кэша атласов нет."))
                    .setPositiveButton(mb > 0 ? Tr.t("Сбросить") : "OK", (d, w) -> {
                        if (mb > 0 && f.delete())
                            android.widget.Toast.makeText(this, Tr.t("Кэш атласов удалён"), android.widget.Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton(mb > 0 ? Tr.t("Отмена") : null, null)
                    .show();
        });
        LinearLayout cacheRow = new LinearLayout(this);
        cacheRow.setOrientation(LinearLayout.HORIZONTAL);
        cacheRow.setGravity(Gravity.CENTER_VERTICAL);
        cacheRow.setPadding(0, dp(8), 0, 0);
        cacheRow.addView(cache, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        int side = dp(44);
        cacheRow.addView(trash, new LinearLayout.LayoutParams(side, side));
        g.addView(cacheRow);
    }

    /** The game's trash icon (core/graphics/icons/mip/trash.png: 32 x 32 and its mips side by side), or null. */
    private android.graphics.Bitmap trashIcon() {
        File game = gameDir();
        if (game == null) return null;
        android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(new File(game, "data/core/graphics/icons/mip/trash.png").getPath());
        if (b == null) return null;
        int side = Math.min(b.getWidth(), b.getHeight());
        return android.graphics.Bitmap.createScaledBitmap(android.graphics.Bitmap.createBitmap(b, 0, 0, side, side), side * 2, side * 2, false);
    }

    private void showMenuPage(int i) {
        if (i != menuPage && netPage != null) netPage.onPause();  // leaving the network page: the camera closes
        menuPage = i;
        getSharedPreferences("game", MODE_PRIVATE).edit().putInt("menuPage", i).apply();
        for (int k = 0; k < menuPages.length; k++) menuPages[k].setVisibility(k == i ? View.VISIBLE : View.GONE);
        paintMenuTabs();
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
    private FactorioSkin skin;
    private View menuTabRow, menuTitleRow, menuGrip, menuCloseMark, menuPagesBox, menuHead;
    private TextView menuTitle;
    private android.widget.ImageView menuCloseBtn;
    private boolean skinOn;

    private boolean skinned() {
        return skinOn && skin != null;
    }

    private void skinTab(TextView t, boolean on) {
        t.setBackground(skin.tab(on));
        t.setTypeface(skin.semibold);
        t.setTextColor(on ? FactorioSkin.CAPTION : 0xFF000000);
        t.setShadowLayer(0, 0, 0, 0);
    }

    /** The menu in the game's look with the "Factorio" theme, else the theme's colours (applyStyle). */
    private void applySkin() {
        boolean on = skin != null && style == STYLES[0] && menuPanel != null;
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
        paintTabs();
        paintMenuTabs();
    }

    // ---- the FPS limit (gear menu -> Performance): libfnsdl waits before each swap (libfnative's fn_fps_limit)
    private static final int[] FPS_STEPS = {20, 25, 30, 35, 40, 45, 50, 55, 0};  // 0: none (the last step)
    private static native void nativeSetFpsLimit(int n);

    // ---- the UPS limit (gear menu -> Performance): the update thread sleeps at each tick (libfnative's loader/tick.c)
    private static final int[] UPS_STEPS = {10, 15, 20, 30, 40, 45, 50, 55, 0};  // 0: none (the last step)
    private static native void nativeSetUpsLimit(int n);

    private String upsLimitText(int n) {
        return Tr.t("Ограничение UPS: ") + (n > 0 ? String.valueOf(n) : Tr.t("нет"));
    }

    private void applyUpsLimit() {
        try {
            nativeSetUpsLimit(getSharedPreferences("game", MODE_PRIVATE).getInt("upsLimit", 0));
        } catch (UnsatisfiedLinkError ignored) {
            // the loader is not there yet: applied again later
        }
    }

    private String fpsLimitText(int n) {
        return Tr.t("Ограничение FPS: ") + (n > 0 ? String.valueOf(n) : Tr.t("нет"));
    }

    private void applyFpsLimit() {
        try {
            nativeSetFpsLimit(getSharedPreferences("game", MODE_PRIVATE).getInt("fpsLimit", 0));
        } catch (UnsatisfiedLinkError ignored) {
            // the game library is not loaded yet: done again once SDL runs
        }
    }

    private TextView menuNote(String text) {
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
        String[] names = {Tr.t("Управление"), Tr.t("Темы"), Tr.t("Производительность"), Tr.t("Графика"), Tr.t("Сеть"), Tr.t("Чат")};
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

        // Управление: touch / cursor
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        android.widget.RadioGroup mode = new android.widget.RadioGroup(this);
        mode.setOrientation(LinearLayout.VERTICAL);
        android.widget.RadioButton touchBtn = new android.widget.RadioButton(this), cursorBtn = new android.widget.RadioButton(this),
                padBtn = new android.widget.RadioButton(this);
        touchBtn.setText(Tr.t("Тач"));
        cursorBtn.setText(Tr.t("Курсор"));
        padBtn.setText(Tr.t("Геймпад"));
        for (android.widget.RadioButton rb : new android.widget.RadioButton[] {touchBtn, cursorBtn, padBtn}) {
            rb.setTextSize(15);
            rb.setId(View.generateViewId());
            mode.addView(rb);
            if (rb == touchBtn) mode.addView(menuNote(Tr.t("Касание экрана — клик в этом месте.")));
            if (rb == cursorBtn) mode.addView(menuNote(Tr.t("Экран как тачпад: палец двигает курсор, касание — клик, касание и сразу ведение — перетаскивание.")));
        }
        mode.addView(menuNote(Tr.t("Экранный геймпад вместо клавиш: игра включает своё управление для геймпада.")));
        int controlMode = controlMode(prefs);
        chosenMode = controlMode;
        cursorMode = controlMode == 1 && !physicalPad;
        gamepadMode = controlMode == 2;
        (controlMode == 2 ? padBtn : controlMode == 1 ? cursorBtn : touchBtn).setChecked(true);
        mode.setOnCheckedChangeListener((g, id) -> setControlMode(id == padBtn.getId() ? 2 : id == cursorBtn.getId() ? 1 : 0));
        controls.addView(mode);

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
        controls.addView(sizeText);
        controls.addView(size, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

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
        controls.addView(sensText);
        controls.addView(sens, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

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
        controls.addView(dblText);
        controls.addView(dbl, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        controls.addView(menuNote(Tr.t("Пауза между касаниями, за которую второе касание зажимает левую кнопку: двойной клик или перетаскивание.")));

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

        android.widget.Button learn = menuButton(Tr.t("Начать обучение управлению"));
        learn.setOnClickListener(v -> {
            showMenu(false);
            startTutorial();
        });
        controls.addView(learn, fullWidth(dp(12)));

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

        // Темы: the key styles
        menuPages[1] = stylePicker();

        // Производительность: the HUD and its panels
        LinearLayout perf = new LinearLayout(this);
        perf.setOrientation(LinearLayout.VERTICAL);
        android.widget.CheckBox hudOn = new android.widget.CheckBox(this);
        hudOn.setText(Tr.t("HUD сверху: FPS, UPS, ватты, загрузка ЦП и ГП"));
        hudOn.setTextSize(15);
        hudOn.setChecked(prefs.getBoolean("hud", getIntent().getBooleanExtra(EXTRA_POWER_METER, false)));
        hudOn.setOnCheckedChangeListener((b, on) -> hud.show(on));
        perf.addView(hudOn);
        perf.addView(menuNote(Tr.t("Панели под HUD:")));
        android.widget.CheckBox pingOn = new android.widget.CheckBox(this);
        pingOn.setText(Tr.t("Пинг в HUD: любая сетевая игра (LAN, серверы factorio.com, наша сеть)"));
        pingOn.setChecked(hud.pingOn());
        pingOn.setOnCheckedChangeListener((b, on) -> {
            prefs.edit().putBoolean("hudPing", on).apply();
            hud.setPing(on);
        });
        android.widget.CheckBox ramOn = new android.widget.CheckBox(this);
        ramOn.setText(Tr.t("RAM в HUD: память игры, как её считает Android (вместе с видеопамятью), раз в 5 с"));
        ramOn.setChecked(hud.ramOn());
        ramOn.setOnCheckedChangeListener((b, on) -> {
            prefs.edit().putBoolean("hudRam", on).apply();
            hud.setRam(on);
        });
        for (android.widget.CheckBox b : new android.widget.CheckBox[] {hud.graphBox, hud.cpuBox, hud.gpuBox, pingOn, ramOn}) {
            if (b == null) continue;
            b.setTypeface(android.graphics.Typeface.DEFAULT);
            b.setTextSize(15);
            perf.addView(b);
        }
        // the FPS limit, changed live: fewer frames, less power; the game's speed (UPS) stays
        TextView fpsText = menuNote("");
        fpsText.setTextSize(15);
        android.widget.SeekBar fpsBar = new android.widget.SeekBar(this);
        fpsBar.setMax(FPS_STEPS.length - 1);
        int limit = prefs.getInt("fpsLimit", 0), at = FPS_STEPS.length - 1;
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
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fl.topMargin = dp(12);
        perf.addView(fpsText, fl);
        perf.addView(fpsBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        perf.addView(menuNote(Tr.t("Меньше кадров — меньше расход батареи, скорость игры (UPS) та же. 30 кадров — примерно на пятую часть меньше ватт.")));
        // the UPS limit, changed live (loader/tick.c): the game itself runs slower — fewer watts, slower factory
        TextView upsText = menuNote("");
        upsText.setTextSize(15);
        android.widget.SeekBar upsBar = new android.widget.SeekBar(this);
        upsBar.setMax(UPS_STEPS.length - 1);
        int ulimit = prefs.getInt("upsLimit", 0), uat = UPS_STEPS.length - 1;
        for (int i = 0; i < UPS_STEPS.length; i++) if (UPS_STEPS[i] == ulimit) uat = i;
        upsBar.setProgress(uat);
        upsText.setText(upsLimitText(UPS_STEPS[uat]));
        upsBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int p, boolean user) {
                int n = UPS_STEPS[Math.max(0, Math.min(UPS_STEPS.length - 1, p))];
                upsText.setText(upsLimitText(n));
                getSharedPreferences("game", MODE_PRIVATE).edit().putInt("upsLimit", n).apply();
                applyUpsLimit();
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) {}
        });
        LinearLayout.LayoutParams ul = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ul.topMargin = dp(12);
        perf.addView(upsText, ul);
        perf.addView(upsBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        perf.addView(menuNote(Tr.t("Замедляет саму игру: при 30 UPS фабрика работает вдвое медленнее, зато телефон тратит меньше энергии. "
                + "В сетевой игре не включай: игра отстанет от сервера.")));
        android.widget.CheckBox bgRun = new android.widget.CheckBox(this);
        bgRun.setText(Tr.t("Работать в фоне"));
        bgRun.setTextSize(15);
        String rendererNow = startedWith("FN_RENDERER");
        boolean glesNow = rendererNow == null || rendererNow.equals("gles");
        bgRun.setChecked(gamePrefs().getBoolean("backgroundRun", false));
        bgRun.setEnabled(glesNow);
        bgRun.setOnCheckedChangeListener((b, on) -> gamePrefs().edit().putBoolean("backgroundRun", on).apply());
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bl.topMargin = dp(12);
        perf.addView(bgRun, bl);
        perf.addView(menuNote(glesNow ? Tr.t("Свёрнутая игра не останавливается: фабрика, сеть и чат работают дальше, звук не играет. В шторке висит уведомление. Тратит батарею.")
                : Tr.t("Только с рендером OpenGL ES («Графика» → «Рендер»): у нативного Vulkan игра в фоне останавливается.")));
        dimOff(glesNow, bgRun);
        perf.addView(textureCompressionSection());
        perf.addView(gameLocationSection());
        android.widget.ScrollView perfScroll = new android.widget.ScrollView(this);
        perfScroll.addView(perf);
        menuPages[2] = perfScroll;

        // Сеть: play together over the internet (NetPage)
        netPage = new NetPage(this, this::paintTab);
        menuPages[4] = netPage.view();
        // Чат: messages and the walkie-talkie over our network (NetChat)
        netChat = new NetChat(this, netPage);
        netPage.setChat(netChat);
        netChat.refresh();
        menuPages[5] = netChat.page();

        // Графика: resolution, upscaler, render scale — changed while the game runs
        menuPages[3] = graphicsPage();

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

        mLayout.addView(layer, new RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
        stylePanel = panel;
        showMenuPage(Math.max(0, Math.min(menuPages.length - 1, prefs.getInt("menuPage", 1))));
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
                Tr.t("Меню: «Управление» (Тач / Курсор, размер курсора, это обучение), «Темы» кнопок, «Производительность» (HUD), «Сеть» (игра по сети).")));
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
    private void firstWorldTutorial(boolean world) {
        if (getIntent().getIntExtra(EXTRA_BENCH_SECONDS, 0) > 0) return;  // a measurement: nothing over the game
        if (!world || !keysShown || externalInput) {
            worldSince = 0;
            return;
        }
        long now = android.os.SystemClock.uptimeMillis();
        if (worldSince == 0) worldSince = now;
        if (now - worldSince < 2000 || menuOpen()) return;
        android.content.SharedPreferences prefs = getSharedPreferences("game", MODE_PRIVATE);
        if (prefs.getBoolean("tutorialAutoShown", false)) return;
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
        rmb.setText("ПКМ");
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
            if (on) SDLActivity.onNativeKeyDown(keys[i]); else SDLActivity.onNativeKeyUp(keys[i]);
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

    /**
     * The RMB ring: 8 round buttons around a centre (raw screen points in, overlay points drawn). The finger's
     * direction picks one (none in the middle); beyond the ring the centre follows the finger on a leash.
     */
    private class RadialMenu extends View {
        private final android.graphics.Paint fill = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG),
                edge = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private float cx, cy;  // raw
        private int sel = -1;
        private float shown;  // 0..1, opening animation
        private android.animation.ValueAnimator anim;

        RadialMenu(android.content.Context c) {
            super(c);
            edge.setStyle(android.graphics.Paint.Style.STROKE);
            setVisibility(GONE);
        }

        float ring() { return dp(78f); }

        void open(float rawX, float rawY) {
            cx = rawX;
            cy = rawY;
            sel = -1;
            setVisibility(VISIBLE);
            animateTo(1f, null);
        }

        void close() {
            animateTo(0f, () -> setVisibility(GONE));
        }

        private void animateTo(float to, Runnable end) {
            if (anim != null) anim.cancel();
            anim = android.animation.ValueAnimator.ofFloat(shown, to);
            anim.setDuration(to > shown ? 180 : 140);
            anim.setInterpolator(to > shown ? new android.view.animation.OvershootInterpolator(1.3f)
                    : new android.view.animation.AccelerateInterpolator());
            anim.addUpdateListener(a -> {
                shown = (float) a.getAnimatedValue();
                invalidate();
            });
            if (end != null) anim.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator a) {
                    if (shown == 0f) end.run();
                }
            });
            anim.start();
        }

        void move(float rawX, float rawY) {
            float dx = rawX - cx, dy = rawY - cy, len = (float) Math.hypot(dx, dy), leash = ring() + dp(30f);
            if (len > leash) {  // pulled along, as the stick
                cx += dx / len * (len - leash);
                cy += dy / len * (len - leash);
                dx = rawX - cx;
                dy = rawY - cy;
                len = leash;
            }
            int s = -1;
            if (len > dp(30f)) {
                double a = Math.toDegrees(Math.atan2(dx, -dy));  // 0 = up, clockwise
                s = (int) Math.round(((a + 360) % 360) / 45.0) % 8;
            }
            sel = s;
            invalidate();  // every move: the centre may have been pulled along
        }

        int selected() { return sel; }
        float centreRawX() { return cx; }
        float centreRawY() { return cy; }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            if (shown <= 0f) return;
            int[] at = new int[2];
            getLocationOnScreen(at);
            float ox = cx - at[0], oy = cy - at[1], r = ring() * shown, br = dp(24f) * Math.min(1f, shown);
            int alpha = (int) (255 * Math.min(1f, shown));
            // a faint disc behind the buttons
            fill.setColor(0x40000000);
            fill.setAlpha((int) (0x40 * Math.min(1f, shown)));
            c.drawCircle(ox, oy, r + br + dp(6f), fill);
            for (int i = 0; i < 8; i++) {
                double a = Math.toRadians(i * 45 - 90);
                float bx = ox + r * (float) Math.cos(a), by = oy + r * (float) Math.sin(a);
                boolean on = i == sel;
                fill.setColor(on ? style.pTop : style.top);
                fill.setAlpha(alpha * ((on ? style.pTop : style.top) >>> 24) / 255);
                c.drawCircle(bx, by, on ? br * 1.15f : br, fill);
                edge.setColor(on ? style.pStroke : style.stroke);
                edge.setAlpha(alpha);
                edge.setStrokeWidth(dp(on ? 2.5f : 1.5f));
                c.drawCircle(bx, by, on ? br * 1.15f : br, edge);
            }
        }
    }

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
                        SDLActivity.onNativeKeyDown(KeyEvent.KEYCODE_R);
                        SDLActivity.onNativeKeyUp(KeyEvent.KEYCODE_R);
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
    static final int MARK_UP = 1, MARK_DOWN = 2, MARK_CROSS = 4, MARK_RIGHT = 8, MARK_DRUM = 16;

    /**
     * A key with small hints in the label colour: a word in the top-right corner (what holding gives) and marks on
     * the right side: arrows up / down (where the key can be dragged), a cross (the key steers like the stick).
     */
    private class MarkedKey extends TextView {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        String corner;
        int marks;

        MarkedKey(android.content.Context c) {
            super(c);
        }

        private void triangle(android.graphics.Canvas c, float x, float y, float s, int dir) {  // dir 0 up 1 down 2 left 3 right
            path.reset();
            switch (dir) {
                case 0: path.moveTo(x, y - s); path.lineTo(x + s, y + s * 0.6f); path.lineTo(x - s, y + s * 0.6f); break;
                case 1: path.moveTo(x, y + s); path.lineTo(x + s, y - s * 0.6f); path.lineTo(x - s, y - s * 0.6f); break;
                case 2: path.moveTo(x - s, y); path.lineTo(x + s * 0.6f, y - s); path.lineTo(x + s * 0.6f, y + s); break;
                default: path.moveTo(x + s, y); path.lineTo(x - s * 0.6f, y - s); path.lineTo(x - s * 0.6f, y + s); break;
            }
            path.close();
            c.drawPath(path, p);
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            super.onDraw(c);
            p.setColor(getCurrentTextColor());
            if (corner != null) {
                p.setTextSize(dp(9f));
                p.setTextAlign(android.graphics.Paint.Align.RIGHT);
                c.drawText(Tr.t(corner), getWidth() - dp(4f), dp(11f), p);
            }
            float x = getWidth() - dp(8f), mid = getHeight() / 2f, s = dp(3f);
            p.setAlpha(210);
            if ((marks & MARK_UP) != 0 && (marks & MARK_DOWN) != 0 && (marks & MARK_RIGHT) != 0) {
                triangle(c, x, mid - dp(9f), s, 0);  // three: up, right, down in a column
                triangle(c, x, mid, s, 3);
                triangle(c, x, mid + dp(9f), s, 1);
            } else if ((marks & MARK_UP) != 0 && (marks & MARK_DOWN) != 0) {
                float lift = (marks & MARK_DRUM) != 0 ? dp(5f) : 0;  // clear of the drum in the corner
                triangle(c, x, mid - dp(6f) - lift, s, 0);
                triangle(c, x, mid + dp(6f) - lift, s, 1);
            } else if ((marks & MARK_UP) != 0) {
                triangle(c, x, mid - dp(7f), s, 0);  // a little high: clear of the label
            } else if ((marks & MARK_DOWN) != 0) {
                triangle(c, x, mid, s, 1);
            }
            if ((marks & MARK_RIGHT) != 0 && ((marks & MARK_UP) == 0 || (marks & MARK_DOWN) == 0))
                triangle(c, x, mid + dp(4f), s, 3);  // swipe right = the held action
            if ((marks & MARK_DRUM) != 0) {  // a revolver drum: a swipe right opens the ring of buttons
                // in the bottom-right corner, clear of the label
                float dx = getWidth() - dp(8.5f), dy = getHeight() - dp(8.5f), r = dp(5.5f);
                p.setStyle(android.graphics.Paint.Style.STROKE);
                p.setStrokeWidth(dp(1.2f));
                c.drawCircle(dx, dy, r, p);
                p.setStyle(android.graphics.Paint.Style.FILL);
                for (int i = 0; i < 6; i++) {
                    double a = Math.toRadians(i * 60 - 90);
                    c.drawCircle(dx + r * 0.58f * (float) Math.cos(a), dy + r * 0.58f * (float) Math.sin(a), dp(1.1f), p);
                }
                c.drawCircle(dx, dy, dp(0.8f), p);
            }
            if ((marks & MARK_CROSS) != 0) {  // a small d-pad, low on the right (the corner word is above)
                float cy = getHeight() - dp(11f), d = dp(4.5f), t = dp(2.2f);
                triangle(c, x, cy - d, t, 0);
                triangle(c, x, cy + d, t, 1);
                triangle(c, x - d, cy, t, 2);
                triangle(c, x + d, cy, t, 3);
            }
            p.setAlpha(255);
        }
    }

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
            if (on) SDLActivity.onNativeKeyDown(keys[i]); else SDLActivity.onNativeKeyUp(keys[i]);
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
                        SDLActivity.onNativeKeyDown(KeyEvent.KEYCODE_ALT_LEFT);  // a tap: Alt
                        SDLActivity.onNativeKeyUp(KeyEvent.KEYCODE_ALT_LEFT);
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

    // ---- the quick bar panel (Ctrl swiped right): the game's two visible quick bar rows with the items' icons,
    // read from the game's memory (libfnative quickbar.c). A tap on a slot picks it (row 1: keys 1…0, row 2:
    // Ctrl + 1…0, which the launcher binds when the player has not); a tap beside the panel closes it.

    private View qbLayer, qbPanel;
    private final android.widget.ImageView[] qbIcons = new android.widget.ImageView[20];
    private final TextView[] qbNames = new TextView[20];
    private final java.util.Map<String, android.graphics.Bitmap> qbIconCache = new java.util.HashMap<>();

    /** The game folder: args[0] is <game>/bin/arm64/factorio. */
    private File gameDir() {
        String[] args = getArguments();
        if (args.length == 0) return null;
        File bin = new File(args[0]).getParentFile();
        return bin != null && bin.getParentFile() != null ? bin.getParentFile().getParentFile() : null;
    }

    /** The item's icon from the game's files (first mip level, 64 x 64), or null. */
    android.graphics.Bitmap itemIcon(String name) {
        if (qbIconCache.containsKey(name)) return qbIconCache.get(name);
        android.graphics.Bitmap icon = null;
        File game = gameDir();
        if (game != null) for (String mod : new String[] {"base", "space-age", "quality", "elevated-rails", "core"}) {
            File f = new File(game, "data/" + mod + "/graphics/icons/" + name + ".png");
            if (!f.isFile()) continue;
            android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(f.getPath());
            if (b != null) {
                int side = Math.min(b.getWidth(), b.getHeight());
                icon = side < b.getWidth() || side < b.getHeight() ? android.graphics.Bitmap.createBitmap(b, 0, 0, side, side) : b;
            }
            break;
        }
        qbIconCache.put(name, icon);
        return icon;
    }

    private android.graphics.drawable.Drawable qbSlotBackground() {
        // like the game's slots: dark, a little sunk (darker top edge)
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0xFF262626, 0xFF3A3A3A});
        g.setCornerRadius(dp(2f));
        g.setStroke(dp(1), 0xFF141414);
        return g;
    }

    private void addQuickBarPanel(FrameLayout overlay) {
        FrameLayout layer = new FrameLayout(this);
        layer.setClickable(true);  // a tap beside the panel closes it, the game gets nothing
        layer.setOnClickListener(v -> closeQuickBar());
        layer.setVisibility(View.GONE);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setClickable(true);
        android.graphics.drawable.GradientDrawable frame = new android.graphics.drawable.GradientDrawable();
        frame.setColor(0xF0313031);  // the game's frame
        frame.setCornerRadius(dp(4f));
        frame.setStroke(dp(1), 0xFF0E0E0E);
        panel.setBackground(frame);
        panel.setPadding(dp(6), dp(6), dp(6), dp(6));
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < 10; i++) {
                final int n = r * 10 + i;
                FrameLayout slot = new FrameLayout(this);
                slot.setBackground(qbSlotBackground());
                slot.setOnClickListener(v -> pickQuickBarSlot(n));
                android.widget.ImageView icon = new android.widget.ImageView(this);
                icon.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                icon.setPadding(dp(4), dp(4), dp(4), dp(4));
                slot.addView(icon, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
                TextView name = new TextView(this);  // no icon file: the item's name, small
                name.setTextColor(0xFFE0E0E0);
                name.setTextSize(7);
                name.setGravity(Gravity.CENTER);
                name.setMaxLines(3);
                slot.addView(name, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
                TextView key = new TextView(this);  // the slot's key, as on the game's bar
                key.setText(String.valueOf((i + 1) % 10));
                key.setTextColor(0xB0FFFFFF);
                key.setTextSize(8);
                key.setPadding(dp(2), 0, 0, 0);
                slot.addView(key, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));
                qbIcons[n] = icon;
                qbNames[n] = name;
                LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(40), dp(40));
                sp.setMargins(dp(1), dp(1), dp(1), dp(1));
                row.addView(slot, sp);
            }
            panel.addView(row);
        }
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        pp.setMargins(0, 0, 0, dp(2));  // bottom centre, over the game's own quick bar
        layer.addView(panel, pp);
        overlay.addView(layer, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        qbLayer = layer;
        qbPanel = panel;
    }

    private void openQuickBar() {
        String[] names = null;
        try {
            names = nativeQuickBar();
        } catch (UnsatisfiedLinkError e) {
            // an older libfnative: empty slots
        }
        for (int i = 0; i < 20; i++) {
            String n = names != null && i < names.length ? names[i] : "";
            android.graphics.Bitmap b = n.isEmpty() ? null : itemIcon(n);
            qbIcons[i].setImageBitmap(b);
            qbNames[i].setText(b == null ? n.replace('-', ' ') : "");
        }
        qbLayer.setVisibility(View.VISIBLE);
        qbPanel.animate().cancel();
        qbPanel.setAlpha(0f);
        qbPanel.post(() -> {
            qbPanel.setTranslationX(0);
            qbPanel.setTranslationY(qbPanel.getHeight() + dp(8));  // up from below the screen's edge
            qbPanel.setAlpha(1f);
            qbPanel.animate().translationY(0).setDuration(220)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        });
    }

    private void closeQuickBar() {
        qbPanel.animate().cancel();
        qbPanel.animate().translationY(qbPanel.getHeight() + dp(8)).setDuration(180)
                .withEndAction(() -> qbLayer.setVisibility(View.GONE)).start();
    }

    /** Slot n (0..19): row 1 = keys 1…0, row 2 = Ctrl + 1…0; then the panel closes. */
    private void pickQuickBarSlot(int n) {
        int i = n % 10, key = i == 9 ? KeyEvent.KEYCODE_0 : KeyEvent.KEYCODE_1 + i;
        boolean second = n >= 10;
        if (second) SDLActivity.onNativeKeyDown(KeyEvent.KEYCODE_CTRL_LEFT);
        SDLActivity.onNativeKeyDown(key);
        SDLActivity.onNativeKeyUp(key);
        if (second) SDLActivity.onNativeKeyUp(KeyEvent.KEYCODE_CTRL_LEFT);
        closeQuickBar();
    }

    private TextView altKey;  // Shift dragged onto it holds F
    private TextView comboCard;  // over the key a dragged key lies on: what is held ("Z", "F", "Ctrl / Shift")

    /**
     * The right mouse button pressed / let go where the game's mouse is: the cursor (cursor mode) or the last touch
     * of the game (touch mode).
     */
    private void rightAtGame(boolean down) {
        float x = cursorMode && curX >= 0 ? curX : lastGameTouchX, y = cursorMode && curY >= 0 ? curY : lastGameTouchY;
        if (x < 0 || y < 0 || mSurface == null) return;
        float bx = mSurface.toBufferX(x), by = mSurface.toBufferY(surfaceY(y));
        if (down) {
            SDLActivity.onNativeMouse(0, MotionEvent.ACTION_MOVE, bx, by, false);
            SDLActivity.onNativeMouse(MotionEvent.BUTTON_SECONDARY, MotionEvent.ACTION_DOWN, bx, by, false);
        } else {
            SDLActivity.onNativeMouse(0, MotionEvent.ACTION_UP, bx, by, false);
        }
    }

    /** The result card pops up above [target], in the key style, pressed look. */
    private void showComboCard(View target, String text) {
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

    private void hideComboCard() {
        if (comboCard == null || comboCard.getVisibility() != View.VISIBLE) return;
        comboCard.animate().cancel();
        comboCard.animate().alpha(0f).scaleX(0.8f).scaleY(0.8f).setDuration(120)
                .withEndAction(() -> comboCard.setVisibility(View.GONE)).start();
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
                            openQuickBar();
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

    private static void wheelNotch(float amount) {
        SDLActivity.onNativeMouse(0, MotionEvent.ACTION_SCROLL, 0, amount, false);
    }

    private boolean rightClickArmed, rightClickDown;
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
    private static final long STICK_SHOW_MS = 100;

    class Stick extends View {
        private final android.graphics.Paint ring = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG),
                knob = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private float cx, cy, kx, ky;
        private int pointer = -1;
        private long downTime;
        private boolean moved;
        private final boolean[] held = new boolean[4];  // W A S D
        private final int[] keys = {KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_D};

        Stick(android.content.Context c) {
            super(c);
            ring.setStyle(android.graphics.Paint.Style.STROKE);
            ring.setStrokeWidth(dp(3));
        }

        private boolean inZone(float x, float y) {
            return x >= 0 && y >= 0 && x < getWidth() && y < getHeight();  // the view is the zone
        }

        private void set(int i, boolean on) {
            if (held[i] == on) return;
            held[i] = on;
            if (on) SDLActivity.onNativeKeyDown(keys[i]); else SDLActivity.onNativeKeyUp(keys[i]);
        }

        private void releaseAll() {
            for (int i = 0; i < 4; i++) set(i, false);
        }

        private void steer(float x, float y) {
            float dx = x - cx, dy = y - cy, r = dp(60), dead = dp(14);
            float len = (float) Math.hypot(dx, dy);
            if (len > r) {
                // on a leash: the centre follows the finger, staying one radius behind it, so turning
                // back needs only about a radius of movement, not the whole way the finger went
                cx += dx / len * (len - r);
                cy += dy / len * (len - r);
                dx = x - cx;
                dy = y - cy;
                len = r;
            }
            if (len > dead) moved = true;
            kx = cx + (len > r ? dx / len * r : dx);
            ky = cy + (len > r ? dy / len * r : dy);
            if (len < dead) { releaseAll(); return; }
            // 8 directions: a key is held when the angle is within 67.5 deg of its axis
            double a = Math.atan2(dy, dx);
            double cos = Math.cos(a), sin = Math.sin(a);
            set(0, sin < -0.38);  // up = W
            set(2, sin > 0.38);   // down = S
            set(1, cos < -0.38);  // left = A
            set(3, cos > 0.38);   // right = D
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            int idx = e.getActionIndex();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_POINTER_DOWN:
                    if (rightClickArmed && pointer < 0) return false;  // RMB mode takes the next touch
                    // Only one finger is the stick; any other touch goes on to the
                    // views below (cursor pad, game) — also while the stick is held.
                    if (pointer >= 0 || !inZone(e.getX(idx), e.getY(idx))) return false;
                    pointer = e.getPointerId(idx);
                    cx = kx = e.getX(idx);
                    cy = ky = e.getY(idx);
                    downTime = e.getEventTime();
                    moved = false;
                    postInvalidateDelayed(STICK_SHOW_MS);  // the ring shows after 100 ms: a quick tap does not flash it
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (pointer < 0) return false;
                    int i = e.findPointerIndex(pointer);
                    if (i >= 0) { steer(e.getX(i), e.getY(i)); invalidate(); }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_POINTER_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (pointer < 0 || e.getPointerId(idx) != pointer) return false;
                    releaseAll();
                    pointer = -1;
                    invalidate();
                    if (!moved && e.getEventTime() - downTime < 300 && e.getActionMasked() != MotionEvent.ACTION_CANCEL) {
                        // tap: left click at the touch point (cursor mode: at the cursor)
                        if (cursorMode) {
                            mouseButton(MotionEvent.BUTTON_PRIMARY, true);
                            mouseButton(0, false);
                        } else {
                            float ox = cx + getLeft(), oy = cy + getTop();  // the stick's zone -> the screen
                            float x = mSurface != null ? mSurface.toBufferX(ox) : ox, y = mSurface != null ? mSurface.toBufferY(surfaceY(oy)) : oy;
                            SDLActivity.onNativeMouse(0, MotionEvent.ACTION_MOVE, x, y, false);
                            SDLActivity.onNativeMouse(MotionEvent.BUTTON_PRIMARY, MotionEvent.ACTION_DOWN, x, y, false);
                            SDLActivity.onNativeMouse(0, MotionEvent.ACTION_UP, x, y, false);
                        }
                    }
                    return true;
            }
            return pointer >= 0;
        }

        // the Alt/Space key steering (raw screen points): drawn like this stick
        private boolean ext;
        private float ecx, ecy, ekx, eky;

        void external(boolean on, float rawCx, float rawCy, float rawKx, float rawKy) {
            int[] at = new int[2];
            getLocationOnScreen(at);
            ext = on;
            ecx = rawCx - at[0];
            ecy = rawCy - at[1];
            ekx = rawKx - at[0];
            eky = rawKy - at[1];
            invalidate();
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            ring.setColor(style.ring);
            knob.setColor(style.knob);
            if (ext) {
                c.drawCircle(ecx, ecy, dp(60), ring);
                c.drawCircle(ekx, eky, dp(24), knob);
            }
            if (pointer < 0) return;
            if (!moved && android.os.SystemClock.uptimeMillis() - downTime < STICK_SHOW_MS) return;
            c.drawCircle(cx, cy, dp(60), ring);
            c.drawCircle(kx, ky, dp(24), knob);
        }
    }

    /** Wheel drawing for the wheel key: ridges follow the finger. */
    private class Wheel extends View {
        private final android.graphics.Paint bg = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG),
                fg = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        float offset;

        Wheel(android.content.Context c) {
            super(c);
            fg.setTextSize(dp(14));
            fg.setTextAlign(android.graphics.Paint.Align.CENTER);
            fg.setStrokeWidth(dp(2));
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            bg.setColor(style.wheelBg);
            fg.setColor(style.wheelFg);
            float w = getWidth(), h = getHeight(), r = dp(12);
            c.drawRoundRect(0, 0, w, h, r, r, bg);
            c.drawText("▲", w / 2, dp(22), fg);
            c.drawText("▼", w / 2, h - dp(10), fg);
            float gap = dp(12), shift = ((offset % gap) + gap) % gap;
            for (float y = dp(32) + shift; y < h - dp(28); y += gap) c.drawLine(w * 0.3f, y, w * 0.7f, y, fg);
        }
    }

    // ---- cursor mode: touchpad-style mouse

    private boolean cursorMode;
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
    private CursorPad cursorPad;
    private float curX = -1, curY = -1;  // cursor in view pixels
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

    private void sendMouse(int action) {
        float x = mSurface != null ? mSurface.toBufferX(curX) : curX, y = mSurface != null ? mSurface.toBufferY(surfaceY(curY)) : curY;
        SDLActivity.onNativeMouse(mouseButtons, action, x, y, false);
    }

    /**
     * A cursor click while the screen keyboard is up: the game gets the clicks (FNSDL_EVENT_TRACE, 2026-11-19) but
     * acts on them only while SDL does not call the keyboard shown. SDL is told "hidden" for the click, then "shown"
     * again if the game still types (nativeTextWanted), else the keyboard goes.
     */
    private void clickPastKeyboard() {
        if (mSurface == null) return;
        final float bx = mSurface.toBufferX(curX), by = mSurface.toBufferY(surfaceY(curY));
        // the keyboard stays on screen; only SDL is told it is hidden for the click: the game ignores clicks while
        // SDL says "screen keyboard shown" (confirmed on the phone, v0.103) — so nothing blinks
        SDLActivity.onNativeScreenKeyboardHidden();
        hudHandler.postDelayed(() -> {
            SDLActivity.onNativeMouse(0, MotionEvent.ACTION_MOVE, bx, by, false);
            SDLActivity.onNativeMouse(MotionEvent.BUTTON_PRIMARY, MotionEvent.ACTION_DOWN, bx, by, false);
            SDLActivity.onNativeMouse(0, MotionEvent.ACTION_UP, bx, by, false);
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
    private void mouseButton(int button, boolean down) {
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
    private float cursorScale = 0.6f;  // the default cursor size: 60 %
    private int doubleTapMs = 90;  // cursor mode: a second touch this soon after a tap holds the left button

    /** No Android pointer over [v] and everything in it (our cursor is drawn instead). */
    private void hidePointer(View v) {
        v.setPointerIcon(android.view.PointerIcon.getSystemIcon(this, android.view.PointerIcon.TYPE_NULL));
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) hidePointer(g.getChildAt(i));
        }
    }

    /** The mouse's cursor, over everything, where the mouse is; shown once the mouse moves, hidden after a touch. */
    private class MouseCursor extends View {
        private final android.graphics.Paint fill = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG),
                edge = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path arrow = new android.graphics.Path();
        private float x = -1, y = -1;

        MouseCursor(android.content.Context c) {
            super(c);
            fill.setColor(0xFFFFFFFF);
            edge.setColor(0xFF000000);
            edge.setStyle(android.graphics.Paint.Style.STROKE);
            edge.setStrokeWidth(dp(1.5f));
            float u = dp(1);
            arrow.moveTo(0, 0);
            arrow.lineTo(0, 18 * u);
            arrow.lineTo(5 * u, 13.5f * u);
            arrow.lineTo(8.5f * u, 21 * u);
            arrow.lineTo(11.5f * u, 19.5f * u);
            arrow.lineTo(8 * u, 12.5f * u);
            arrow.lineTo(14 * u, 12.5f * u);
            arrow.close();
        }

        void at(float nx, float ny) {
            boolean was = x >= 0;
            x = nx;
            y = ny;
            invalidate();
            if (nx >= 0) {  // the touchpad cursor goes where the mouse is (and is not drawn meanwhile)
                curX = nx;
                curY = ny;
            }
            if (was != (nx >= 0) && cursorPad != null) cursorPad.invalidate();
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) { return false; }  // only drawn

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            if (x < 0) return;
            c.save();
            c.translate(x, y);
            c.scale(cursorScale, cursorScale);
            c.drawPath(arrow, fill);
            c.drawPath(arrow, edge);
            c.restore();
        }
    }

    private class CursorPad extends View {
        private final android.graphics.Paint fill = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG),
                edge = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path arrow = new android.graphics.Path();
        private float lastX, lastY, travel;
        private long downTime, lastTapTime;
        private boolean dragging;

        CursorPad(android.content.Context c) {
            super(c);
            fill.setColor(0xFFFFFFFF);
            edge.setColor(0xFF000000);
            edge.setStyle(android.graphics.Paint.Style.STROKE);
            edge.setStrokeWidth(dp(1.5f));
            float u = dp(1);
            arrow.moveTo(0, 0);
            arrow.lineTo(0, 18 * u);
            arrow.lineTo(5 * u, 13.5f * u);
            arrow.lineTo(8.5f * u, 21 * u);
            arrow.lineTo(11.5f * u, 19.5f * u);
            arrow.lineTo(8 * u, 12.5f * u);
            arrow.lineTo(14 * u, 12.5f * u);
            arrow.close();
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (!cursorMode) return false;
            if (curX < 0) { curX = getWidth() / 2f; curY = getHeight() / 2f; }
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastX = e.getX();
                    lastY = e.getY();
                    travel = 0;
                    downTime = e.getEventTime();
                    dragging = downTime - lastTapTime < doubleTapMs;  // second touch right after a tap (gear menu setting)
                    if (dragging) mouseButton(MotionEvent.BUTTON_PRIMARY, true);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float k = 1.5f * mouseSens;  // the touchpad's speed, times the one sensitivity setting (also the mouse's)
                    float dx = (e.getX() - lastX) * k, dy = (e.getY() - lastY) * k;
                    lastX = e.getX();
                    lastY = e.getY();
                    travel += Math.abs(dx) + Math.abs(dy);
                    curX = Math.max(0, Math.min(getWidth() - 1, curX + dx));
                    curY = Math.max(0, Math.min(getHeight() - 1, curY + dy));
                    cameraFollowCursor();
                    sendMouse(MotionEvent.ACTION_MOVE);
                    invalidate();
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (dragging) {
                        mouseButton(0, false);
                        dragging = false;
                        lastTapTime = 0;
                    } else if (travel < dp(8) && e.getEventTime() - downTime < 250 && e.getActionMasked() == MotionEvent.ACTION_UP) {
                        if (keyboardShown()) clickPastKeyboard();
                        else {
                            mouseButton(MotionEvent.BUTTON_PRIMARY, true);
                            mouseButton(0, false);
                        }
                        lastTapTime = e.getEventTime();
                    }
                    return true;
            }
            return true;
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            if (!cursorMode || curX < 0) return;
            if (mouseCursor != null && mouseCursor.x >= 0) return;  // a real mouse is used: only its cursor
            c.save();
            c.translate(curX, curY);
            c.scale(cursorScale, cursorScale);  // the gear menu's "Размер курсора"
            c.drawPath(arrow, fill);
            c.drawPath(arrow, edge);
            c.restore();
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
        // hidden until a game runs: no flash of the keys while the game starts
        keysShown = false;
        left.setVisibility(View.GONE);
        left.setAlpha(0f);
        stick.setVisibility(View.GONE);
        stick.setAlpha(0f);
        gameStateSince = android.os.SystemClock.uptimeMillis();
        hudHandler.post(gameStateTick);

        addQuickBarPanel(overlay);

        // the gamepad mode: the on-screen gamepad instead of the keys and the stick
        gamepad = new GamepadView(this);
        gamepad.setVisibility(View.GONE);
        buttonsAlpha = buttonsAlphaOf(getSharedPreferences("game", MODE_PRIVATE));
        gamepad.setAlpha(buttonsAlpha);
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
            float x = mSurface != null ? mSurface.toBufferX(e.getX()) : e.getX();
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
