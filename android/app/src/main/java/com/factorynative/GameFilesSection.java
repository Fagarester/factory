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

/** The gear menu's game files: shrinking the game's textures on disk (TextureCompressor) and moving the game folder (GameMover through the launcher). */
final class GameFilesSection {
    private final GameActivity a;

    GameFilesSection(GameActivity a) {
        this.a = a;
    }

    /** "Сжатие текстур игры" (TextureCompressor, ported from the Factory app): ×2 / ×5 in place, forever — two
     * warnings first; the game's atlas cache goes after it (else the game shows the old textures from it). */
    View textureCompressionSection() {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, a.dp(4), 0, 0);  // in a framed box (the gear menu)
        TextView head = new TextView(a);
        head.setText(Tr.t("Сжатие текстур игры"));
        head.setTextSize(15);
        head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.setPadding(a.dp(8), 0, a.dp(8), a.dp(4));
        box.addView(head);
        File dir = a.gameDir();
        TextView state = a.menuNote("");
        state.setTextSize(13);
        box.addView(state);
        box.addView(a.menuNote(Tr.t("Уменьшает файлы текстур игры на диске: меньше места, качество картинки ниже. Видеопамять и FPS не меняются "
                + "(игра сама пережимает текстуры для видеокарты). Меню, интерфейс и иконки не трогаются. Навсегда: вернуть нельзя.")));
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBaselineAligned(false);
        android.widget.Button light = a.menuButton(Tr.t("Лёгкое ×2\nпочти без потери качества")), strong = a.menuButton(Tr.t("Сильное ×5\nкачество заметно хуже"));
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        half.setMargins(0, a.dp(4), a.dp(4), 0);
        row.addView(light, half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        half2.setMargins(a.dp(4), a.dp(4), 0, 0);
        row.addView(strong, half2);
        box.addView(row);
        Runnable show = () -> {
            int lvl = dir != null ? TextureCompressor.level(dir) : TextureCompressor.ORIGINAL;
            state.setText(lvl == TextureCompressor.STRONG ? Tr.t("Сейчас: текстуры сжаты ×5 (сильное)")
                    : lvl == TextureCompressor.LIGHT ? Tr.t("Сейчас: текстуры сжаты ×2 (лёгкое)") : Tr.t("Сейчас: оригинальные текстуры"));
            boolean can = dir != null && TextureCompressor.available();
            light.setEnabled(can && lvl < TextureCompressor.LIGHT);
            strong.setEnabled(can && lvl < TextureCompressor.STRONG);
            a.dimOff(light.isEnabled(), light);
            a.dimOff(strong.isEnabled(), strong);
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
        new android.app.AlertDialog.Builder(a)
                .setTitle(Tr.t("Внимание: это безвозвратно"))
                .setMessage(Tr.t("Сжатие текстур (") + name + Tr.t(") навсегда изменит файлы игры в её папке:\n") + dir
                        + Tr.t("\n\nКартинка станет хуже, место на диске освободится. Скорость игры и видеопамять не изменятся.\n\n") + back)
                .setPositiveButton(Tr.t("Понимаю, дальше"), (d, w) -> new android.app.AlertDialog.Builder(a)
                        .setTitle(Tr.t("Последнее предупреждение"))
                        .setMessage(Tr.t("Точно сжать текстуры навсегда? Обратно — только удаление приложения и новая установка игры с нуля "
                                + "(скачать с factorio.com или распаковать архив).\n\nЭто займёт несколько минут. Сжатые текстуры игра покажет после перезапуска."))
                        .setPositiveButton(Tr.t("Сжать навсегда"), (d2, w2) -> runCompression(dir, level, after))
                        .setNegativeButton(Tr.t("Отмена"), null).show())
                .setNegativeButton(Tr.t("Отмена"), null).show();
    }

    private void runCompression(File dir, int level, Runnable after) {
        TextView text = a.menuNote(Tr.t("Сжимаю текстуры: 0%"));
        text.setTextSize(15);
        text.setPadding(a.dp(20), a.dp(16), a.dp(20), a.dp(8));
        android.app.AlertDialog progress = new android.app.AlertDialog.Builder(a)
                .setTitle(Tr.t("Сжатие текстур игры")).setView(text).setCancelable(false).show();
        new Thread(() -> {
            TextureCompressor.Result r = TextureCompressor.compressInPlace(dir, level,
                    p -> a.runOnUiThread(() -> text.setText(Tr.t("Сжимаю текстуры: ") + p + "%")));
            File atlas = new File(dir, "atlas-cache.dat");  // made from the old textures: the game builds it again
            if (r.shrunk > 0 && atlas.isFile()) atlas.delete();
            File log = Dirs.work("compression-report.txt");
            try {
                java.nio.file.Files.write(log.toPath(), r.report.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (Exception ignored) {
                // the report is extra
            }
            a.runOnUiThread(() -> {
                progress.dismiss();
                after.run();
                new android.app.AlertDialog.Builder(a)
                        .setTitle(r.ok ? Tr.t("Текстуры сжаты") : Tr.t("Сжатие закончилось с ошибками"))
                        .setMessage(String.format(java.util.Locale.ROOT, Tr.t("Сжато %d из %d PNG, %d МБ → %d МБ. Игра покажет их после перезапуска "
                                + "(кэш атласов соберётся заново, первая загрузка дольше).\nОтчёт: Download/FactorioNative/compression-report.txt"),
                                r.shrunk, r.total, r.inBytes >> 20, r.outBytes >> 20))
                        .setPositiveButton("OK", null).show();
            });
        }, "fnative-texshrink").start();
    }

    /** "Расположение игры": where the folder is, what each place means, the move (done by the launcher, GameMover). */
    View gameLocationSection() {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, a.dp(4), 0, 0);  // in a framed box (the gear menu)
        TextView head = new TextView(a);
        head.setText(Tr.t("Расположение игры"));
        head.setTextSize(15);
        head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.setPadding(a.dp(8), 0, a.dp(8), a.dp(4));
        box.addView(head);
        File dir = a.gameDir();
        boolean internal = GameMover.isInternal(a, dir);
        TextView where = a.menuNote((internal ? Tr.t("Сейчас: внутренняя память приложения") : Tr.t("Сейчас: общая память (Download)"))
                + "\n" + dir + Tr.t("\nРазмер: считаю…"));
        where.setTextSize(13);
        box.addView(where);
        new Thread(() -> {
            long size = dir != null ? GameMover.size(dir) : 0;
            a.runOnUiThread(() -> where.setText(where.getText().toString().replace(Tr.t("считаю…"),
                    String.format(java.util.Locale.ROOT, "%.2f ГБ", size / 1073741824.0))));
        }, "fnative-size").start();
        LinearLayout details = new LinearLayout(a);  // the pros and cons: folded, the button below stays
        details.setOrientation(LinearLayout.VERTICAL);
        details.setVisibility(View.GONE);
        android.widget.Button fold = a.menuButton(Tr.t("Описание (развернуть)"));  // a real button: plain text did not look pressable
        fold.setOnClickListener(v -> {
            boolean open = details.getVisibility() != View.VISIBLE;
            details.setVisibility(open ? View.VISIBLE : View.GONE);
            fold.setText(open ? Tr.t("Описание (свернуть)") : Tr.t("Описание (развернуть)"));
        });
        box.addView(fold, a.fullWidth(a.dp(4)));
        box.addView(details);
        details.addView(a.menuNote(Tr.t("Общая память (Download/factorio):\n"
                + "+ видна в файловом менеджере и с компьютера по USB: моды, сохранения, замена игры;\n"
                + "+ остаётся при удалении приложения; одна папка для FNative и FNative Lab (если установлена);\n"
                + "− медленнее: загрузка, сохранения и установка обновлений идут через прослойку Android (FUSE).")));
        details.addView(a.menuNote(Tr.t("Внутренняя память приложения (личная папка FNative, не сам APK):\n"
                + "+ без прослойки FUSE — должна быть быстрее (на телефонах ещё не замерено);\n"
                + "+ другие приложения её не видят;\n"
                + "− удаляется вместе с приложением и при «Очистить данные» — вместе с сохранениями и модами!\n"
                + "− файловый менеджер её не видит: моды и сохранения класть труднее;\n"
                + "− FNative Lab (если установлена) перестанет находить игру: у каждого приложения своя внутренняя память.")));
        android.widget.Button move = a.menuButton(internal ? Tr.t("Вернуть игру в общую память (Download)") : Tr.t("Перенести игру во внутреннюю память"));
        move.setOnClickListener(v -> new android.app.AlertDialog.Builder(a)
                .setTitle(move.getText())
                .setMessage(Tr.t("Игра закроется (сохрани её перед этим), файлы переместятся, затем игра запустится с нового места.\n\n")
                        + (internal ? Tr.t("Папка вернётся в Download/factorio (или factorio-2, если та занята).")
                                : Tr.t("Помни: при удалении приложения или «Очистить данные» игра с сохранениями удалится."))
                        + Tr.t("\n\nПеренос идёт по файлу: если он прервётся, то продолжится при следующем запуске."))
                .setPositiveButton(Tr.t("Перенести"), (d, w) -> {
                    android.content.Intent go = new android.content.Intent(a, LauncherActivity.class)
                            .putExtra(LauncherActivity.EXTRA_MOVE_GAME, internal ? "shared" : "internal")
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    if (a.netPage() != null) a.netPage().destroy();
                    a.startActivity(go);
                    a.hudHandler.postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 300);
                })
                .setNegativeButton(Tr.t("Отмена"), null).show());
        box.addView(move, a.fullWidth(a.dp(4)));
        return box;
    }

}
