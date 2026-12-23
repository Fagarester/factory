package com.factorynative;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * When Vulkan fails: a start that crashed while the game was loading (a driver's shader compiler, 2026-12-21) is asked
 * about at the next one — OpenGL ES or Vulkan again; a GPU lost in play (libfnsdl's vk-lost.txt) is told in the game.
 * A start with Vulkan leaves a mark, taken away once the game ticks; the mark alone says little (an app swiped away
 * leaves it too), so Android's own record of how the process ended must be a crash.
 */
final class VkGuard {
    private VkGuard() {}

    private static File mark(Context c) { return new File(c.getFilesDir(), "vk-loading"); }

    static File lost() { return Dirs.work("vk-lost.txt"); }

    /** The launcher starts the game (vulkan: with that renderer). */
    static void starting(Context c, boolean vulkan) {
        lost().delete();
        if (!vulkan) {
            mark(c).delete();
            return;
        }
        try (FileOutputStream o = new FileOutputStream(mark(c))) {
            o.write('1');
        } catch (IOException ignored) {
            // no mark: nothing is asked
        }
    }

    /** The game: it has loaded. */
    static void loaded(Context c) { mark(c).delete(); }

    /** Whether the last start with Vulkan crashed while loading; asked once. */
    static boolean crashedLoading(Context c) {
        File m = mark(c);
        long at = m.lastModified();
        if (at == 0 || !m.delete() || android.os.Build.VERSION.SDK_INT < 30) return false;
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            for (ApplicationExitInfo e : am.getHistoricalProcessExitReasons(c.getPackageName(), 0, 8)) {  // newest first
                if (e.getTimestamp() < at) return false;
                if (!e.getProcessName().endsWith(":game")) continue;
                int r = e.getReason(), s = e.getStatus();
                return r == ApplicationExitInfo.REASON_CRASH_NATIVE
                        || r == ApplicationExitInfo.REASON_SIGNALED && (s == 4 || s == 6 || s == 7 || s == 8 || s == 11);
            }
        } catch (RuntimeException ignored) {
            // no record: nothing is asked
        }
        return false;
    }

    /** The question in the launcher, in the game's look (its files, else plain): the choice runs one of the two. */
    static View question(Activity a, File game, Runnable gles, Runnable vulkan) {
        FactorioSkin skin = FactorioSkin.load(a, game);
        float dp = a.getResources().getDisplayMetrics().density;
        FrameLayout root = new FrameLayout(a);
        root.setBackgroundResource(R.drawable.loading_background);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Math.round(12 * dp);
        box.setPadding(p, p, p, p);
        if (skin != null) box.setBackground(skin.frame());
        else box.setBackgroundColor(0xFF302E2F);
        TextView title = new TextView(a);
        title.setText(Tr.t("Vulkan: сбой при загрузке"));
        title.setTextSize(16);
        title.setTextColor(FactorioSkin.CAPTION);
        title.setTypeface(skin != null ? skin.bold : Typeface.DEFAULT_BOLD);
        box.addView(title);
        TextView text = new TextView(a);
        text.setText(Tr.t("Прошлый запуск с Vulkan оборвался, пока игра загружалась. Запустить с OpenGL ES? Вернуть Vulkan можно в «Графика»."));
        text.setTextSize(14);
        text.setTextColor(0xFFFFFFFF);
        if (skin != null) text.setTypeface(skin.regular);
        text.setPadding(0, p / 2, 0, p);
        box.addView(text);
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.END);
        box.addView(row);
        String[] names = {Tr.t("Ещё раз Vulkan"), "OpenGL ES"};
        Runnable[] acts = {vulkan, gles};
        for (int i = 0; i < 2; i++) {
            TextView b = new TextView(a);
            b.setText(names[i]);
            b.setTextSize(14);
            b.setTextColor(0xFF000000);
            b.setGravity(Gravity.CENTER);
            b.setPadding(p, p / 2, p, p / 2);
            if (skin != null) {
                b.setBackground(skin.button());
                b.setTypeface(skin.semibold);
            } else b.setBackgroundColor(0xFFB8B0A8);
            Runnable r = acts[i];
            b.setOnClickListener(v -> r.run());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMarginStart(p);
            row.addView(b, lp);
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Math.min(Math.round(440 * dp), a.getResources().getDisplayMetrics().widthPixels - 2 * p), -2, Gravity.CENTER);
        root.addView(box, lp);
        return root;
    }

    /** In the game: its picture has stopped. */
    static void tellLost(GameActivity a) {
        new PadDialog(a, Tr.t("Видеочип перестал отвечать"))
                .message(Tr.t("Картинка остановилась, но игра ещё работает: можно подождать автосохранения. Продолжить можно только после перезапуска."))
                .button(Tr.t("Подождать"), null)
                .button(Tr.t("Перезапустить"), a::restartThroughLauncher)
                .button(Tr.t("Перезапустить с OpenGL ES"), () -> {
                    a.launcherPrefs().edit().putBoolean("vulkan", false).commit();
                    a.restartThroughLauncher();
                })
                .show();
    }
}
