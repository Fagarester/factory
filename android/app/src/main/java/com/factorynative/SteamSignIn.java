package com.factorynative;

import android.app.Activity;
import android.graphics.Bitmap;

import java.io.IOException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.TimeUnit;

/**
 * Signing in to Steam step by step: the name and password (or a QR code), a code, the question in the Steam app. What is
 * seen is the View's: the first start's screen (SteamSetup) or a window over the game (SteamWindow).
 */
final class SteamSignIn {
    /** Called on the UI thread, never after cancel(). */
    interface View {
        /** The name and the password are wanted; wrong: why the last try failed, or null. */
        void form(String wrong);

        void waiting(String what);

        /** A code is wanted: from an email to `email`, or (null) from the Steam app; wrong: the last one was. */
        void code(String email, boolean wrong);

        /** To be allowed in the Steam app. */
        void confirm();

        void qr(Bitmap code);

        /** Signed in, the key is kept (SteamAccount). */
        void done();
    }

    private final Activity a;
    private final View view;
    private final SynchronousQueue<String> codes = new SynchronousQueue<>();
    private int turn;  // a try left behind says nothing more (UI thread)

    SteamSignIn(Activity a, View view) {
        this.a = a;
        this.view = view;
    }

    void cancel() {
        turn++;
        code("");
    }

    /** The code typed in (empty: given up). */
    void code(String c) {
        new Thread(() -> {
            try {
                codes.offer(c, 3, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
        }, "steam-code").start();
    }

    private void ui(int of, Runnable r) {
        a.runOnUiThread(() -> {
            if (of == turn && !a.isFinishing()) r.run();
        });
    }

    void password(String name, String password) {
        int of = ++turn;
        view.waiting(Tr.t("Связываюсь со Steam…"));
        run(of, l -> {
            SteamLink.Key old = SteamAccount.key(a);
            return l.signIn(name, password, old == null ? null : old.guard, new SteamLink.Guard() {
                @Override
                public String code(String email, boolean wrong) {
                    ui(of, () -> view.code(email, wrong));
                    try {
                        String c = codes.poll(5, TimeUnit.MINUTES);
                        return c == null || c.isEmpty() ? null : c;
                    } catch (InterruptedException e) {
                        return null;
                    }
                }

                @Override
                public void confirmInApp() {
                    ui(of, view::confirm);
                }
            });
        });
    }

    void byQr(int size) {
        int of = ++turn;
        run(of, l -> l.signInByQr(url -> {
            Bitmap b = NetQr.make(url, size);
            ui(of, () -> view.qr(b));
        }));
    }

    private interface Way {
        SteamLink.Key in(SteamLink l) throws IOException;
    }

    private void run(int of, Way way) {
        new Thread(() -> {
            try (SteamLink l = SteamLink.open(SteamAccount.device())) {
                SteamLink.Key k = way.in(l);
                a.runOnUiThread(() -> {
                    if (of != turn || a.isFinishing()) return;
                    try {
                        SteamAccount.keep(a, k);
                        view.done();
                    } catch (IOException e) {
                        view.form(reason(e));
                    }
                });
            } catch (IOException | RuntimeException e) {
                android.util.Log.w("FNative", "Steam sign-in: " + e);
                ui(of, () -> view.form(reason(e)));
            }
        }, "steam-sign-in").start();
    }

    private static String reason(Exception e) {
        String m = String.valueOf(e.getMessage());
        return m.contains("InvalidPassword") ? Tr.t("Неверный логин или пароль.")
                : m.contains("RateLimit") ? Tr.t("Steam просит подождать: слишком много попыток входа.") : Tr.t("Не получилось: ") + m;
    }
}
