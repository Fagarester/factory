package com.factorynative;

import static com.factorynative.KeyStyles.*;
import java.io.File;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The gear menu page "Графика": auto-rotate, output resolution and render scale (changed live: the surface size here, the render scale through libfnative to libfnsdl), the renderer and the atlas cache for the next start. Saved in the launcher's settings (read there across processes). */
final class GraphicsPage {
    private final GameActivity a;

    GraphicsPage(GameActivity a) {
        this.a = a;
    }

    View graphicsPage() {
        android.content.SharedPreferences lp = a.launcherPrefs();
        LinearLayout g = new LinearLayout(a);
        g.setOrientation(LinearLayout.VERTICAL);
        android.widget.CheckBox rotate = new android.widget.CheckBox(a);
        // on: the screen stays as it is now (the pref keeps its old sense: autoRotate = not fixed)
        rotate.setText(Tr.t("Фиксировать ориентацию экрана"));
        rotate.setTextSize(15);
        rotate.setChecked(!a.gamePrefs().getBoolean("autoRotate", false));  // fixed by default
        rotate.setOnCheckedChangeListener((b, on) -> {
            a.gamePrefs().edit().putBoolean("autoRotate", !on).putInt("rotationLock", a.currentOrientation()).apply();
            a.applyRotation();
        });
        TextView outText = a.menuNote(""), scaleText = a.menuNote("");
        outText.setTextSize(15);
        scaleText.setTextSize(15);
        TickSeekBar outBar = new TickSeekBar(a);
        android.widget.SeekBar scaleBar = new android.widget.SeekBar(a);
        // 25 % ... up to 4K by 1 % (above 100 %: the game draws more pixels than the display has, the system scales
        // them down — sharper, heavier); the native size by default
        android.graphics.Point real = new android.graphics.Point();
        a.getWindowManager().getDefaultDisplay().getRealSize(real);
        int nh = Math.max(1, Math.min(real.x, real.y));
        int maxPct = Math.max(100, Math.min(200, Math.round(2160 * 100f / nh)));
        outBar.setMax(maxPct - 25);
        scaleBar.setMax(9);  // 50, 55 ... 95 %
        outBar.setProgress(Math.max(0, Math.min(maxPct - 25, lp.getInt("outputScale", 100) - 25)));
        {  // marks at the usual resolutions (by height) within the slider, and the native one
            int[] heights = {480, 720, 1080, 1440, 2160};
            String[] names = {"480p", "720p", "1080p", "2K", "4K"};
            java.util.List<Integer> at = new java.util.ArrayList<>();
            java.util.List<String> lab = new java.util.ArrayList<>();
            for (int i = 0; i < heights.length; i++) {
                int pct = Math.round(heights[i] * 100f / nh);
                if (pct >= 25 && pct <= maxPct && Math.abs(pct - 100) >= 6) {  // not on top of the native mark
                    at.add(pct - 25);
                    lab.add(names[i]);
                }
            }
            at.add(100 - 25);
            lab.add(Tr.t("родное"));
            int[] ai = new int[at.size()];
            for (int i = 0; i < ai.length; i++) ai[i] = at.get(i);
            outBar.setMarks(ai, lab.toArray(new String[0]), 2);
        }
        scaleBar.setProgress((lp.getInt("renderScale", 75) - 50) / 5);
        android.widget.CheckBox upOn = new android.widget.CheckBox(a);
        upOn.setText(Tr.t("Апскейл включён"));
        upOn.setTextSize(15);
        upOn.setChecked(lp.getBoolean("upscaleOn", false));
        android.widget.RadioGroup kind = new android.widget.RadioGroup(a);
        android.widget.RadioButton gsr = new android.widget.RadioButton(a), bil = new android.widget.RadioButton(a);
        gsr.setText(Tr.t("Snapdragon GSR — чётче (≈0,3 мс на кадр)"));
        bil.setText(Tr.t("Билинейный — мягче, дешевле (≈0,15 мс)"));
        for (android.widget.RadioButton rb : new android.widget.RadioButton[] {gsr, bil}) {
            rb.setId(View.generateViewId());
            rb.setTextSize(15);
            kind.addView(rb);
        }
        (("bilinear".equals(lp.getString("upscaler", "gsr"))) ? bil : gsr).setChecked(true);
        TextView info = a.menuNote("");
        Runnable describe = () -> {
            int o = 25 + outBar.getProgress(), p = 50 + scaleBar.getProgress() * 5;
            android.graphics.Point size = new android.graphics.Point();
            a.getWindowManager().getDefaultDisplay().getRealSize(size);
            int[] fit = GameActivity.aspectFit(a.launcherPrefs().getString("aspect", "native"), Math.max(size.x, size.y),
                    Math.min(size.x, size.y));  // the picture with the chosen aspect ratio
            int w = fit[0], h = fit[1];
            int ow = Math.round(w * o / 100f), oh = Math.round(h * o / 100f), rw = Math.round(ow * p / 100f), rh = Math.round(oh * p / 100f);
            outText.setText(Tr.t("Разрешение экрана: ") + o + "% — " + ow + "×" + oh + (o != 100 ? "" : Tr.t(" (родное)")));
            scaleText.setText(Tr.t("Масштаб рендера: ") + p + "%");
            boolean on = upOn.isChecked();
            scaleBar.setEnabled(on);
            a.dimOff(on, scaleBar, scaleText);
            gsr.setEnabled(on);
            bil.setEnabled(on);
            info.setText(on ? Tr.t("Игра рисует ") + rw + "×" + rh + Tr.t(" → апскейл до ") + ow + "×" + oh
                    + (o != 100 ? Tr.t(" → дисплей до ") + w + "×" + h : "") + Tr.t(". Интерфейс игры при апскейле крупнее.")
                    : Tr.t("Игра рисует ") + ow + "×" + oh + (o != 100 ? Tr.t(" → дисплей до ") + w + "×" + h : "") + ".");
        };
        Runnable applyOut = () -> {
            int o = 25 + outBar.getProgress();
            a.launcherPrefs().edit().putInt("outputScale", o).commit();
            a.outputScale = o / 100f;
            if (a.surface() != null) a.applyOutputScale(a.surface().getWidth(), a.surface().getHeight());
        };
        Runnable applyScale = () -> {
            int p = 50 + scaleBar.getProgress() * 5;
            boolean on = upOn.isChecked(), useGsr = gsr.isChecked();
            a.launcherPrefs().edit().putBoolean("upscaleOn", on).putInt("renderScale", p)
                    .putString("upscaler", useGsr ? "gsr" : "bilinear").commit();
            try {
                a.nativeSetRenderScale(on ? p / 100f : 1f, useGsr);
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
                if (b == outBar) {
                    outBar.setProgress(outBar.snapped(outBar.getProgress()));  // let go near a mark: onto it
                    applyOut.run();
                }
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
        LinearLayout res = framed(g);  // the resolution and the upscale in a framed box
        res.addView(outText);
        res.addView(outBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        // the aspect ratio: native (the whole screen) or one of the common ones, fitted with black bars
        TextView aspectBtn = new TextView(a);  // small, as the Vulkan driver's button
        aspectBtn.setGravity(Gravity.CENTER);
        aspectBtn.setSingleLine(true);
        PadLook.button(a, aspectBtn);
        aspectBtn.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
        aspectBtn.setTextSize(13);
        aspectBtn.setPadding(a.dp(10), 0, a.dp(10), 0);
        aspectBtn.setText(Tr.t("Выбрать") + "  ▾");
        TextView aspectNow = a.menuNote("");  // the ratio in use, left of the button
        aspectNow.setTextSize(15);
        Runnable aspectText = () -> {
            String cur = a.launcherPrefs().getString("aspect", "native");
            aspectNow.setText(Tr.t("Соотношение сторон: ") + ("native".equals(cur) ? Tr.t("родное") : cur));
        };
        aspectText.run();
        aspectBtn.setOnClickListener(v -> {
            PadDialog d = new PadDialog(a, Tr.t("Соотношение сторон"));
            d.message(Tr.t("Картинка игры с другим соотношением сторон — по центру экрана, с чёрными полосами."));
            android.widget.GridLayout grid = new android.widget.GridLayout(a);
            grid.setColumnCount(3);  // nine choices: three rows
            grid.setBackground(PadLook.page(a));
            grid.setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4));
            String cur = a.launcherPrefs().getString("aspect", "native");
            for (String asp : GameActivity.ASPECTS) {
                TextView b = new TextView(a);  // the chosen one lit as in the driver list (PadLook.choice)
                b.setText("native".equals(asp) ? Tr.t("родное") : asp);
                b.setTextSize(14);
                b.setGravity(Gravity.CENTER);
                PadLook.choice(a, b, asp.equals(cur));
                b.setOnClickListener(x -> {
                    d.dismiss();
                    a.launcherPrefs().edit().putString("aspect", asp).commit();
                    a.applyAspect();
                    aspectText.run();
                    describe.run();
                });
                // the columns share the dialog's width
                android.widget.GridLayout.LayoutParams gl = new android.widget.GridLayout.LayoutParams(
                        android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED),
                        android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f));
                gl.setMargins(a.dp(3), a.dp(3), a.dp(3), a.dp(3));
                gl.width = 0;
                gl.height = a.dp(46);
                grid.addView(b, gl);
            }
            d.content(grid).button(Tr.t("Отмена"), null).show();
        });
        LinearLayout aspectRow = new LinearLayout(a);  // "Соотношение сторон: …" on the left, the button on the right
        aspectRow.setOrientation(LinearLayout.HORIZONTAL);
        aspectRow.setGravity(Gravity.CENTER_VERTICAL);
        aspectRow.addView(aspectNow, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams abl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, a.dp(32));
        abl.setMargins(a.dp(6), 0, 0, 0);
        aspectRow.addView(aspectBtn, abl);
        LinearLayout.LayoutParams arl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        arl.setMargins(0, a.dp(4), 0, a.dp(4));
        res.addView(aspectRow, arl);
        res.addView(rotate);
        PadLook.line(a, res);  // the screen above, the upscale below
        res.addView(upOn);
        res.addView(scaleText);
        res.addView(scaleBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        res.addView(kind);
        res.addView(info);
        describe.run();
        g.addView(a.framesBox(), a.boxLp());  // between the resolution's box and the renderer's
        addRendererChoice(g, lp);
        android.widget.ScrollView sv = new android.widget.ScrollView(a);
        sv.addView(g);
        return sv;
    }

    /** A framed box (as the gear menu's other boxes) added to g. */
    private LinearLayout framed(LinearLayout g) {
        LinearLayout b = a.kindBox();
        b.setBackground(PadLook.choiceBox(a, false));
        g.addView(b, a.boxLp());
        return b;
    }

    /** Re-reads what runs now (the menu opens): "Сейчас работает" and the restart's light. */
    private Runnable rendererRefresh;

    void refresh() {
        if (rendererRefresh != null) rendererRefresh.run();
    }

    /** The Vulkan driver in use now: "system", a custom one's file name, or null (Vulkan not running). */
    private String runningDriver() {
        try {
            String[] p = new String(java.nio.file.Files.readAllBytes(Dirs.work("vk-status.txt").toPath()), "UTF-8").trim().split("\t", -1);
            if (p[0].equals("vulkan") && p.length > 2) return p[2];
        } catch (Exception ignored) {
            // no status: as the start's setting
        }
        String dir = a.startedWith("FN_VK_DRIVER_NAME");
        return dir != null ? dir : "system";
    }

    /** Whether this start draws with Vulkan: from its vk-status.txt; null: not written yet. */
    static Boolean vulkanNow() {
        try {
            String said = new String(java.nio.file.Files.readAllBytes(Dirs.work("vk-status.txt").toPath()), "UTF-8").trim();
            return said.isEmpty() ? null : (Boolean) said.startsWith("vulkan");  // empty: just being written
        } catch (Exception e) {
            return null;
        }
    }

    /** "Сейчас работает: …" from this start's vk-status.txt (libfnsdl vk_window.c write_status), or "". */
    private String runningNow() {
        java.io.File f = Dirs.work("vk-status.txt");
        if (!f.isFile()) return "";
        try {
            String[] p = new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8").trim().split("\t", -1);
            if (p[0].equals("vulkan")) {
                String drv = p.length > 2 && !p[2].equals("system") ? p[2] : Tr.t("системный");
                VkDrivers.Driver d = VkDrivers.chosen(a, a.launcherPrefs());
                if (d != null && p.length > 2 && p[2].equals(d.library)) drv = d.name;
                String info = p.length > 3 && !p[3].trim().isEmpty() ? " (" + p[3].trim() + ")" : "";
                String failed = p.length > 4 && p[4].equals("custom-failed") ? Tr.t(". Свой драйвер не загрузился — взят системный") : "";
                return Tr.t("Сейчас работает: Vulkan, ") + p[1] + Tr.t("; драйвер: ") + drv + info + failed + ".";
            }
            String why = p.length > 1 ? p[1].trim() : "";
            if (why.isEmpty()) return Tr.t("Сейчас работает: OpenGL ES.");
            return Tr.t("Сейчас работает: OpenGL ES — Vulkan не запустился (")
                    + (why.equals("renderer") ? Tr.t("Vulkan-рендер не подходит к этой версии игры") : why) + ").";
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * The custom Vulkan driver (VkDrivers): the system's or one imported (a zip from Download, as Winlator's), the
     * chosen lit; a long press deletes one. For the next start of the game (as the renderer).
     */
    private void driverMenu(Runnable after) {
        java.util.List<VkDrivers.Driver> list = VkDrivers.list(a);
        VkDrivers.Driver now = VkDrivers.chosen(a, a.launcherPrefs());
        int extra = list.isEmpty() ? 1 : 2;  // import; delete (when there is one)
        String[] names = new String[list.size() + 1 + extra];
        names[0] = Tr.t("Системный");
        for (int i = 0; i < list.size(); i++) {
            VkDrivers.Driver d = list.get(i);
            names[i + 1] = d.name + (d.version.isEmpty() ? "" : "  (" + d.version + ")");
        }
        int imp = list.size() + 1, del = list.size() + 2;
        names[imp] = "＋ " + Tr.t("Импорт .zip из Download");
        if (extra == 2) names[del] = Tr.t("Удалить драйвер…");
        int found = 0;
        for (int i = 0; i < list.size(); i++) if (now != null && list.get(i).id.equals(now.id)) found = i + 1;
        PadDialog.list(a, Tr.t("Драйвер Vulkan (Adreno)"), names, found, i -> {
            if (i == imp) {
                importDriver(after);
                return;
            }
            if (i == del) {
                String[] dn = java.util.Arrays.copyOfRange(names, 1, list.size() + 1);
                PadDialog.list(a, Tr.t("Удалить драйвер"), dn, -1, k -> {
                    VkDrivers.Driver d = list.get(k);
                    PadDialog.confirm(a, Tr.t("Удалить драйвер «") + d.name + "»?", Tr.t("Удалить"), () -> {
                        VkDrivers.delete(d.dir);
                        if (now != null && now.id.equals(d.id)) VkDrivers.choose(a, "");
                        after.run();
                    });
                });
                return;
            }
            VkDrivers.choose(a, i == 0 ? "" : list.get(i - 1).id);
            after.run();
        });
    }

    /** A driver zip from Download (its top level and Download/FNative-drivers) unpacked and chosen. */
    private void importDriver(Runnable after) {
        java.io.File dl = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS);
        java.util.List<java.io.File> zips = new java.util.ArrayList<>();
        for (java.io.File d : new java.io.File[] {dl, new java.io.File(dl, "FNative-drivers")}) {
            java.io.File[] fs = d.listFiles((x, n) -> n.toLowerCase(java.util.Locale.ROOT).endsWith(".zip"));
            if (fs != null) zips.addAll(java.util.Arrays.asList(fs));
        }
        zips.sort((x, y) -> Long.compare(y.lastModified(), x.lastModified()));  // the newest first
        if (zips.isEmpty()) {
            new PadDialog(a, Tr.t("Импорт драйвера")).message(Tr.t("В папке Download нет .zip. Положи туда архив драйвера "
                    + "(Turnip и т. п., как для Winlator) и нажми снова.")).button("OK", null).show();
            return;
        }
        String[] names = new String[zips.size()];
        for (int i = 0; i < names.length; i++) names[i] = zips.get(i).getName();
        PadDialog.list(a, Tr.t("Архив драйвера"), names, -1, i -> {
            java.io.File z = zips.get(i);
            new Thread(() -> {
                String err = null;
                VkDrivers.Driver d = null;
                try {
                    d = VkDrivers.importZip(a, android.net.Uri.fromFile(z), z.getName());
                } catch (Exception e) {
                    err = e.getMessage();
                }
                final String fe = err;
                final VkDrivers.Driver fd = d;
                a.runOnUiThread(() -> {
                    if (fd == null) {
                        new PadDialog(a, Tr.t("Импорт драйвера")).message(Tr.t("Не получилось: ") + fe).button("OK", null).show();
                        return;
                    }
                    VkDrivers.choose(a, fd.id);
                    android.widget.Toast.makeText(a, Tr.t("Драйвер «") + fd.name + Tr.t("» выбран — нужен перезапуск игры"),
                            android.widget.Toast.LENGTH_LONG).show();
                    after.run();
                });
            }, "fn-driver-import").start();
        });
    }

    /** "Графика": OpenGL ES or Vulkan, ASTC atlases (OpenGL ES), and the game's atlas cache (on by default) — for the next start of the game
     * (a renderer cannot be changed in a running game: every texture lives in the old one). Written to the launcher's
     * settings, which start the game. */
    private void addRendererChoice(LinearLayout g, android.content.SharedPreferences lp) {
        String renderer = a.startedWith("FN_RENDERER");
        boolean nowVulkan = renderer != null && !renderer.equals("gles"), nowAngle = "1".equals(a.startedWith("FN_ANGLE"));
        TextView head = new TextView(a);
        head.setText(Tr.t("Рендер"));
        head.setTextSize(16);  // a heading in the game's look (FactorioSkin: caption colour, bold)
        LinearLayout box = framed(g);  // the renderer in a framed box
        head.setPadding(0, 0, 0, 0);
        box.addView(head);
        // the two renderers as radios by hand (the Vulkan one shares its row with the driver button: no RadioGroup)
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.VERTICAL);
        android.widget.RadioButton gles = new android.widget.RadioButton(a), vk = new android.widget.RadioButton(a);
        // "native": the game's draw calls reach the driver as they are (OpenGL ES: no wrapper on any draw; only repeats of
        // state already set are left out, fngl_fast.c); nvk draws in Vulkan only
        gles.setText(Tr.t("OpenGL ES — нативный на 100 %"));
        vk.setText(Tr.t("Vulkan — нативный на 100 %"));
        for (android.widget.RadioButton rb : new android.widget.RadioButton[] {gles, vk}) {
            rb.setId(View.generateViewId());
            rb.setTextSize(15);
        }
        r.addView(gles);
        // Vulkan, and at its right the custom driver's button (Adreno / Qualcomm only: Turnip and the like)
        LinearLayout vkRow = new LinearLayout(a);
        vkRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        vkRow.addView(vk, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView driver = new TextView(a);
        driver.setGravity(android.view.Gravity.CENTER);
        driver.setSingleLine(true);
        driver.setMaxWidth(a.dp(170));
        driver.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if (VkDrivers.adreno(a)) {
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, a.dp(32));
            dl.setMargins(a.dp(6), a.dp(2), 0, a.dp(2));
            vkRow.addView(driver, dl);
        }
        r.addView(vkRow);
        (lp.getBoolean("vulkan", false) ? vk : gles).setChecked(true);
        box.addView(r);
        // what the game runs now (libfnsdl's vk-status.txt of this start; read anew each time the menu opens: the menu
        // is made before the game writes it)
        TextView running = a.menuNote("");
        box.addView(running);
        // ANGLE: only with OpenGL ES (the system's OpenGL ES on Vulkan), shown while OpenGL ES is chosen
        android.widget.CheckBox angle = new android.widget.CheckBox(a);
        angle.setText(Tr.t("ANGLE (системный, OpenGL ES через Vulkan)"));
        angle.setTextSize(15);
        angle.setChecked(lp.getBoolean("angle", false));
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        al.leftMargin = a.dp(28);  // right under the OpenGL ES choice, indented
        r.addView(angle, 1, al);
        // a plain restart: no save, no save loaded after it (the game starts at its main menu); highlighted while the
        // chosen renderer is not the running one
        android.widget.Button restart = a.menuButton(Tr.t("Перезапустить игру"));
        restart.setOnClickListener(v -> new PadDialog(a, null)
                .message(Tr.t("Перезапустить игру? Игра не сохраняется: несохранённый прогресс пропадёт."))
                .button(Tr.t("Отмена"), null).button(Tr.t("Перезапустить"), a::restartThroughLauncher).show());
        android.content.res.ColorStateList plain = restart.getTextColors();
        // the atlases' texture format (TexFormat): the device's own (BC / ETC2) or ASTC; ASTC only on older Adreno.
        // One of three ticked; the ones this GPU cannot use are grey. Both renderers (OpenGL ES: tex/astc.c; Vulkan:
        // nvk_res.c); applies at the next start (the launcher drops an atlas cache of the other format).
        String[] fmtNames = {"ASTC", "ETC2", "BC"};
        String[] fmtNotes = {
                Tr.t("Атласы кодируются из исходных картинок игры: в 3–4 раза меньше видеопамяти и меньше нагрузка на память видеочипа (меньше нагрев). Первая загрузка дольше, дальше — из кэша."),
                Tr.t("Для Mali и других видеочипов без BC: игра сама сжимает картинки в ETC2. Первая загрузка быстрее, чем с ASTC, видеопамяти — как у BC."),
                Tr.t("Родной формат игры, как на ПК: самая быстрая первая загрузка, больше всего видеопамяти. Только для видеочипов с BC.")};
        android.widget.CheckBox[] fmt = new android.widget.CheckBox[3];
        LinearLayout fmtBox = new LinearLayout(a);
        fmtBox.setOrientation(LinearLayout.VERTICAL);
        fmtBox.setPadding(0, a.dp(4), 0, 0);
        TextView fmtHead = a.menuNote("");
        fmtBox.addView(fmtHead);
        TextView[] fmtNote = new TextView[3];
        for (int i = 0; i < 3; i++) {
            fmt[i] = new android.widget.CheckBox(a);
            fmt[i].setText(fmtNames[i]);
            fmt[i].setTextSize(15);
            fmtNote[i] = a.menuNote(fmtNotes[i]);
            fmtNote[i].setTextSize(12);
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            nl.leftMargin = a.dp(32);  // under its box
            fmtBox.addView(fmt[i]);
            fmtBox.addView(fmtNote[i], nl);
        }
        // again when the renderer or the Vulkan driver changes (mark): Turnip has BC where the system's driver has not
        Runnable fmtRefresh = () -> {
            int own = TexFormat.own(a, a.launcherPrefs()), chosen = TexFormat.chosen(a, a.launcherPrefs());
            fmtHead.setText(own == TexFormat.ASTC ? Tr.t("Формат текстур: этот видеочип работает только с ASTC")
                    : Tr.t("Формат текстур (выбран для этого видеочипа; применится после перезапуска)"));
            for (int i = 0; i < 3; i++) {
                fmt[i].setChecked(chosen == i);
                fmt[i].setEnabled(own != TexFormat.ASTC && (i == TexFormat.ASTC || i == own));
                a.dimOff(fmt[i].isEnabled(), fmt[i], fmtNote[i]);
            }
        };
        for (int i = 0; i < 3; i++) {
            int me = i;
            fmt[i].setOnClickListener(v -> {
                TexFormat.choose(a.launcherPrefs(), me == TexFormat.ASTC);
                fmtRefresh.run();
            });
        }
        box.addView(fmtBox, box.indexOfChild(running) + 1);  // right under "Сейчас работает…"
        // the driver Vulkan runs on now ("system" or its file), from libfnsdl's vk-status.txt (what "Сейчас работает"
        // shows); without it (not Vulkan now) the start's own setting
        Runnable mark = () -> {
            fmtRefresh.run();
            a.framesRefresh();
            String now = runningNow();
            running.setText(now);
            running.setVisibility(now.isEmpty() ? View.GONE : View.VISIBLE);
            String nowDriver = runningDriver();
            angle.setVisibility(vk.isChecked() ? View.GONE : View.VISIBLE);
            VkDrivers.Driver d = VkDrivers.chosen(a, a.launcherPrefs());
            driver.setText(Tr.t("Драйвер: ") + (d != null ? d.name : Tr.t("системный")) + "  ▾");
            PadLook.button(a, driver);
            driver.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
            driver.setTextSize(13);
            driver.setPadding(a.dp(10), 0, a.dp(10), 0);
            String want = d != null ? d.library : "system";
            boolean diff = vk.isChecked() != nowVulkan || (!vk.isChecked() && angle.isChecked() != nowAngle)
                    || (vk.isChecked() && !java.util.Objects.equals(want, nowDriver));
            restart.setSelected(diff);  // the game's look: an orange button (FactorioSkin.button)
            if (!a.skinOn) restart.setTextColor(diff ? android.content.res.ColorStateList.valueOf(0xFFFF9F1C) : plain);
        };
        android.widget.CompoundButton.OnCheckedChangeListener pickRenderer = (b, on) -> {
            if (!on) return;
            (b == vk ? gles : vk).setChecked(false);
            a.launcherPrefs().edit().putBoolean("vulkan", b == vk).commit();
            mark.run();
        };
        gles.setOnCheckedChangeListener(pickRenderer);
        vk.setOnCheckedChangeListener(pickRenderer);
        driver.setOnClickListener(v -> driverMenu(mark));
        angle.setOnCheckedChangeListener((b, on) -> {
            a.launcherPrefs().edit().putBoolean("angle", on).commit();
            mark.run();
        });
        mark.run();
        rendererRefresh = mark;
        android.widget.CheckBox cache = new android.widget.CheckBox(a);
        cache.setText(Tr.t("Кэш атласов игры — быстрая загрузка со второго запуска"));
        cache.setTextSize(15);
        cache.setChecked(lp.getBoolean("atlasCache", true));
        cache.setOnCheckedChangeListener((b, on) -> a.launcherPrefs().edit().putBoolean("atlasCache", on).commit());
        // the game's trash icon: deletes the atlas cache (the game writes it again on its next start)
        android.widget.ImageButton trash = new android.widget.ImageButton(a);
        android.graphics.Bitmap ti = trashIcon();
        if (ti != null) trash.setImageBitmap(ti);
        else trash.setImageResource(android.R.drawable.ic_menu_delete);
        trash.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        // a button as the editors' pencils: the game's button (or the theme's key), 40 x 32
        trash.setTag("tab");
        trash.setBackground(a.skinned() ? a.skin.button() : a.background(a.style, false, false, false));
        trash.setPadding(a.dp(6), a.dp(4), a.dp(6), a.dp(4));
        trash.setContentDescription(Tr.t("Сбросить кэш атласов"));
        trash.setOnClickListener(v -> {
            File f = a.gameDir() != null ? new File(a.gameDir(), "atlas-cache.dat") : null;
            File mips = f != null ? new File(f.getParentFile(), "atlas-mips.dat") : null;  // ours beside it (tex/astc.c)
            long mb = f != null && f.isFile() ? (f.length() + mips.length()) >> 20 : 0;
            PadDialog w = new PadDialog(a, null).message(mb > 0
                    ? String.format(java.util.Locale.ROOT, Tr.t("Сбросить кэш атласов (%d МБ)? Игра соберёт его заново при следующем запуске (дольше обычного)."), mb)
                    : Tr.t("Кэша атласов нет."));
            if (mb > 0) w.button(Tr.t("Отмена"), null).button(Tr.t("Сбросить"), () -> {
                mips.delete();
                if (f.delete()) android.widget.Toast.makeText(a, Tr.t("Кэш атласов удалён"), android.widget.Toast.LENGTH_SHORT).show();
            });
            else w.button("OK", null);
            w.show();
        });
        LinearLayout cacheRow = new LinearLayout(a);
        cacheRow.setOrientation(LinearLayout.HORIZONTAL);
        cacheRow.setGravity(Gravity.CENTER_VERTICAL);
        cacheRow.setPadding(0, a.dp(8), 0, 0);
        cacheRow.addView(cache, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(a.dp(40), a.dp(32));
        tl.setMargins(a.dp(6), a.dp(2), 0, a.dp(2));
        cacheRow.addView(trash, tl);
        box.addView(cacheRow);  // with the formats it keeps
        box.addView(restart, a.fullWidth(a.dp(10)));
    }

    /** The game's trash icon (core/graphics/icons/mip/trash.png: 32 x 32 and its mips side by side), or null. */
    private android.graphics.Bitmap trashIcon() {
        File game = a.gameDir();
        if (game == null) return null;
        android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(new File(game, "data/core/graphics/icons/mip/trash.png").getPath());
        if (b == null) return null;
        int side = Math.min(b.getWidth(), b.getHeight());
        return android.graphics.Bitmap.createScaledBitmap(android.graphics.Bitmap.createBitmap(b, 0, 0, side, side), side * 2, side * 2, false);
    }
}
