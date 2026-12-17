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

    /** What one of the game file compressions (textures, sounds) says and does: the same section and dialogs. */
    private static final class Kind {
        String title, note, light, strong, nowStrong, nowLight, nowOriginal, lightName, strongName, back, warn, worse,
                last, working, done, result, report, thread;
        java.util.function.ToIntFunction<File> level;
        java.util.function.BooleanSupplier available;
        Compress compress;
        java.util.function.Consumer<File> afterShrunk;  // with something shrunk: what has to go (caches)
    }

    private interface Compress {
        TextureCompressor.Result run(File dir, int level, java.util.function.IntConsumer progress);
    }

    /** "Сжатие текстур игры" (TextureCompressor, ported from the Factory app): ×2 / ×5 in place, forever — two
     * warnings first; the game's atlas cache goes after it (else the game shows the old textures from it). */
    View textureCompressionSection() {
        Kind k = new Kind();
        k.title = Tr.t("Сжатие текстур игры");
        k.note = Tr.t("Уменьшает файлы текстур игры на диске: меньше места, качество картинки ниже. Видеопамять и FPS не меняются "
                + "(игра сама пережимает текстуры для видеокарты). Меню, интерфейс и иконки не трогаются. Навсегда: вернуть нельзя.");
        k.light = Tr.t("Лёгкое ×2\nпочти без потери качества");
        k.strong = Tr.t("Сильное ×5\nкачество заметно хуже");
        k.nowStrong = Tr.t("Сейчас: текстуры сжаты ×5 (сильное)");
        k.nowLight = Tr.t("Сейчас: текстуры сжаты ×2 (лёгкое)");
        k.nowOriginal = Tr.t("Сейчас: оригинальные текстуры");
        k.lightName = Tr.t("лёгкое ×2");
        k.strongName = Tr.t("сильное ×5");
        k.back = Tr.t("Вернуть оригинальные текстуры будет нельзя. Единственный путь назад — начать всё с нуля: удалить приложение "
                + "(и папку игры), установить FNative заново, затем скачать игру с официального сайта factorio.com или распаковать её из архива.");
        k.warn = Tr.t("Сжатие текстур (");
        k.worse = Tr.t("\n\nКартинка станет хуже, место на диске освободится. Скорость игры и видеопамять не изменятся.\n\n");
        k.last = Tr.t("Точно сжать текстуры навсегда? Обратно — только удаление приложения и новая установка игры с нуля "
                + "(скачать с factorio.com или распаковать архив).\n\nЭто займёт несколько минут. Сжатые текстуры игра покажет после перезапуска.");
        k.working = Tr.t("Сжимаю текстуры: ");
        k.done = Tr.t("Текстуры сжаты");
        k.result = Tr.t("Сжато %d из %d PNG, %d МБ → %d МБ. Игра покажет их после перезапуска "
                + "(кэш атласов соберётся заново, первая загрузка дольше).\nОтчёт: Download/FactorioNative/compression-report.txt");
        k.report = "compression-report.txt";
        k.thread = "fnative-texshrink";
        k.level = TextureCompressor::level;
        k.available = TextureCompressor::available;
        k.compress = TextureCompressor::compressInPlace;
        // made from the old textures: the game builds them again. The sprites' crop boxes too: with the old ones the
        // first start packs the atlases otherwise and its atlas cache does not fit the next start.
        k.afterShrunk = dir -> {
            for (String cache : new String[]{"atlas-cache.dat", "crop-cache.dat"}) {
                File f = new File(dir, cache);
                if (f.isFile()) f.delete();
            }
        };
        return compressionSection(k);
    }

    /** "Сжатие звука игры" (SoundCompressor): the game's Ogg Vorbis files ×2 / ×5 in place, forever. */
    View soundCompressionSection() {
        Kind k = new Kind();
        k.title = Tr.t("Сжатие звука игры");
        k.note = Tr.t("Уменьшает звуковые файлы игры на диске: меньше места, звук проще. Навсегда: вернуть нельзя.");
        k.light = Tr.t("Лёгкое ×2\nразница почти не слышна");
        k.strong = Tr.t("Сильное ×5\nкачество заметно хуже");  // the same rate now: not duller, coarser
        k.nowStrong = Tr.t("Сейчас: звук сжат ×5 (сильное)");
        k.nowLight = Tr.t("Сейчас: звук сжат ×2 (лёгкое)");
        k.nowOriginal = Tr.t("Сейчас: оригинальный звук");
        k.lightName = Tr.t("лёгкое ×2");
        k.strongName = Tr.t("сильное ×5");
        k.back = Tr.t("Вернуть оригинальный звук будет нельзя. Единственный путь назад — начать всё с нуля: удалить приложение "
                + "(и папку игры), установить FNative заново, затем скачать игру с официального сайта factorio.com или распаковать её из архива.");
        k.warn = Tr.t("Сжатие звука (");
        k.worse = Tr.t("\n\nЗвук станет проще, место на диске освободится. Скорость игры не изменится.\n\n");
        k.last = Tr.t("Точно сжать звук навсегда? Обратно — только удаление приложения и новая установка игры с нуля "
                + "(скачать с factorio.com или распаковать архив).\n\nЭто займёт несколько минут. Новый звук игра возьмёт после перезапуска.");
        k.working = Tr.t("Сжимаю звук: ");
        k.done = Tr.t("Звук сжат");
        k.result = Tr.t("Сжато %d из %d OGG, %d МБ → %d МБ. Игра возьмёт их после перезапуска.\n"
                + "Отчёт: Download/FactorioNative/sound-compression-report.txt");
        k.report = "sound-compression-report.txt";
        k.thread = "fnative-sndshrink";
        k.level = SoundCompressor::level;
        k.available = SoundCompressor::available;
        k.compress = SoundCompressor::compressInPlace;
        k.afterShrunk = dir -> {};
        return compressionSection(k);
    }

    private View compressionSection(Kind k) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, a.dp(4), 0, 0);  // in a framed box (the gear menu)
        TextView head = new TextView(a);
        head.setText(k.title);
        head.setTextSize(15);
        head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.setPadding(a.dp(8), 0, a.dp(8), a.dp(4));
        box.addView(head);
        File dir = a.gameDir();
        TextView state = a.menuNote("");
        state.setTextSize(13);
        box.addView(state);
        box.addView(a.menuNote(k.note));
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBaselineAligned(false);
        android.widget.Button light = a.menuButton(k.light), strong = a.menuButton(k.strong);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        half.setMargins(0, a.dp(4), a.dp(4), 0);
        row.addView(light, half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        half2.setMargins(a.dp(4), a.dp(4), 0, 0);
        row.addView(strong, half2);
        box.addView(row);
        Runnable show = () -> {
            int lvl = dir != null ? k.level.applyAsInt(dir) : TextureCompressor.ORIGINAL;
            state.setText(lvl == TextureCompressor.STRONG ? k.nowStrong : lvl == TextureCompressor.LIGHT ? k.nowLight : k.nowOriginal);
            boolean can = dir != null && k.available.getAsBoolean();
            light.setEnabled(can && lvl < TextureCompressor.LIGHT);
            strong.setEnabled(can && lvl < TextureCompressor.STRONG);
            a.dimOff(light.isEnabled(), light);
            a.dimOff(strong.isEnabled(), strong);
        };
        show.run();
        light.setOnClickListener(v -> confirmCompression(k, dir, TextureCompressor.LIGHT, show));
        strong.setOnClickListener(v -> confirmCompression(k, dir, TextureCompressor.STRONG, show));
        return box;
    }

    private void confirmCompression(Kind k, File dir, int level, Runnable after) {
        String name = level == TextureCompressor.STRONG ? k.strongName : k.lightName;
        new PadDialog(a, Tr.t("Внимание: это безвозвратно"))
                .message(k.warn + name + Tr.t(") навсегда изменит файлы игры в её папке:\n") + dir + k.worse + k.back)
                .button(Tr.t("Отмена"), null)
                .button(Tr.t("Понимаю, дальше"), () -> new PadDialog(a, Tr.t("Последнее предупреждение"))
                        .message(k.last)
                        .button(Tr.t("Отмена"), null)
                        .button(Tr.t("Сжать навсегда"), () -> runCompression(k, dir, level, after)).show())
                .show();
    }

    private void runCompression(Kind k, File dir, int level, Runnable after) {
        TextView text = a.menuNote(k.working + "0%");
        text.setTextSize(15);
        text.setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(8));
        PadDialog progress = new PadDialog(a, k.title).content(text).cancelable(false).show();
        new Thread(() -> {
            TextureCompressor.Result r = k.compress.run(dir, level, p -> a.runOnUiThread(() -> text.setText(k.working + p + "%")));
            if (r.shrunk > 0) k.afterShrunk.accept(dir);
            File log = Dirs.work(k.report);
            try {
                java.nio.file.Files.write(log.toPath(), r.report.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (Exception ignored) {
                // the report is extra
            }
            a.runOnUiThread(() -> {
                progress.dismiss();
                after.run();
                new PadDialog(a, r.ok ? k.done : Tr.t("Сжатие закончилось с ошибками"))
                        .message(String.format(java.util.Locale.ROOT, k.result, r.shrunk, r.total, r.inBytes >> 20, r.outBytes >> 20))
                        .button("OK", null).show();
            });
        }, k.thread).start();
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
                    String.format(java.util.Locale.ROOT, Tr.t("%.2f ГБ"), size / 1073741824.0))));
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
        move.setOnClickListener(v -> new PadDialog(a, move.getText().toString())
                .message(Tr.t("Игра закроется (сохрани её перед этим), файлы переместятся, затем игра запустится с нового места.\n\n")
                        + (internal ? Tr.t("Папка вернётся в Download/factorio (или factorio-2, если та занята).")
                                : Tr.t("Помни: при удалении приложения или «Очистить данные» игра с сохранениями удалится."))
                        + Tr.t("\n\nПеренос идёт по файлу: если он прервётся, то продолжится при следующем запуске."))
                .button(Tr.t("Отмена"), null)
                .button(Tr.t("Перенести"), () -> {
                    android.content.Intent go = new android.content.Intent(a, LauncherActivity.class)
                            .putExtra(LauncherActivity.EXTRA_MOVE_GAME, internal ? "shared" : "internal")
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    if (a.netPage() != null) a.netPage().destroy();
                    a.startActivity(go);
                    a.finishAndRemoveTask();  // its kept task would come back with the old start (GameActivity.restartThroughLauncher)
                    a.hudHandler.postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 300);
                }).show());
        box.addView(move, a.fullWidth(a.dp(4)));
        return box;
    }

}
