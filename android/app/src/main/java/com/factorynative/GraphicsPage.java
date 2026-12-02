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
        rotate.setChecked(!a.gamePrefs().getBoolean("autoRotate", true));
        rotate.setOnCheckedChangeListener((b, on) -> {
            a.gamePrefs().edit().putBoolean("autoRotate", !on).putInt("rotationLock", a.currentOrientation()).apply();
            a.applyRotation();
        });
        TextView outText = a.menuNote(""), scaleText = a.menuNote("");
        outText.setTextSize(15);
        scaleText.setTextSize(15);
        android.widget.SeekBar outBar = new android.widget.SeekBar(a), scaleBar = new android.widget.SeekBar(a);
        outBar.setMax(10);   // 50, 55 ... 100 %
        scaleBar.setMax(9);  // 50, 55 ... 95 %
        outBar.setProgress((lp.getInt("outputScale", 100) - 50) / 5);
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
            int o = 50 + outBar.getProgress() * 5, p = 50 + scaleBar.getProgress() * 5;
            android.graphics.Point size = new android.graphics.Point();
            a.getWindowManager().getDefaultDisplay().getRealSize(size);
            int w = Math.max(size.x, size.y), h = Math.min(size.x, size.y);
            int ow = Math.round(w * o / 100f), oh = Math.round(h * o / 100f), rw = Math.round(ow * p / 100f), rh = Math.round(oh * p / 100f);
            outText.setText(Tr.t("Разрешение экрана: ") + o + "% — " + ow + "×" + oh + (o < 100 ? "" : Tr.t(" (родное)")));
            scaleText.setText(Tr.t("Масштаб рендера: ") + p + "%");
            boolean on = upOn.isChecked();
            scaleBar.setEnabled(on);
            a.dimOff(on, scaleBar, scaleText);
            gsr.setEnabled(on);
            bil.setEnabled(on);
            info.setText(on ? Tr.t("Игра рисует ") + rw + "×" + rh + Tr.t(" → апскейл до ") + ow + "×" + oh
                    + (o < 100 ? Tr.t(" → дисплей до ") + w + "×" + h : "") + Tr.t(". Интерфейс игры при апскейле крупнее.")
                    : Tr.t("Игра рисует ") + ow + "×" + oh + (o < 100 ? Tr.t(" → дисплей до ") + w + "×" + h : "") + ".");
        };
        Runnable applyOut = () -> {
            int o = 50 + outBar.getProgress() * 5;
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
        LinearLayout res = framed(g);  // the resolution and the upscale in a framed box
        res.addView(outText);
        res.addView(outBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        res.addView(upOn);
        res.addView(scaleText);
        res.addView(scaleBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        res.addView(kind);
        res.addView(info);
        describe.run();
        g.addView(rotate);  // between the resolution's box and the renderer's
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

    /** "Графика": OpenGL ES or Vulkan, and the game's atlas cache (on by default) — for the next start of the game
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
        android.widget.RadioGroup r = new android.widget.RadioGroup(a);
        android.widget.RadioButton gles = new android.widget.RadioButton(a), vk = new android.widget.RadioButton(a);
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
        box.addView(r);
        // ANGLE: only with OpenGL ES (the system's OpenGL ES on Vulkan), shown while OpenGL ES is chosen
        android.widget.CheckBox angle = new android.widget.CheckBox(a);
        angle.setText(Tr.t("ANGLE (системный, OpenGL ES через Vulkan)"));
        angle.setTextSize(15);
        angle.setChecked(lp.getBoolean("angle", false));
        android.widget.RadioGroup.LayoutParams al = new android.widget.RadioGroup.LayoutParams(
                android.widget.RadioGroup.LayoutParams.MATCH_PARENT, android.widget.RadioGroup.LayoutParams.WRAP_CONTENT);
        al.leftMargin = a.dp(28);  // right under the OpenGL ES choice, indented
        r.addView(angle, 1, al);
        // a plain restart: no save, no save loaded after it (the game starts at its main menu); highlighted while the
        // chosen renderer is not the running one
        android.widget.Button restart = a.menuButton(Tr.t("Перезапустить игру"));
        restart.setOnClickListener(v -> new android.app.AlertDialog.Builder(a)
                .setMessage(Tr.t("Перезапустить игру? Игра не сохраняется: несохранённый прогресс пропадёт."))
                .setPositiveButton(Tr.t("Перезапустить"), (d, w) -> a.restartThroughLauncher())
                .setNegativeButton(Tr.t("Отмена"), null)
                .show());
        android.content.res.ColorStateList plain = restart.getTextColors();
        Runnable mark = () -> {
            angle.setVisibility(vk.isChecked() ? View.GONE : View.VISIBLE);
            boolean diff = vk.isChecked() != nowVulkan || (!vk.isChecked() && angle.isChecked() != nowAngle);
            restart.setSelected(diff);  // the game's look: an orange button (FactorioSkin.button)
            if (!a.skinOn) restart.setTextColor(diff ? android.content.res.ColorStateList.valueOf(0xFFFF9F1C) : plain);
        };
        r.setOnCheckedChangeListener((gr, id) -> {
            a.launcherPrefs().edit().putBoolean("vulkan", id == vk.getId()).commit();
            mark.run();
        });
        angle.setOnCheckedChangeListener((b, on) -> {
            a.launcherPrefs().edit().putBoolean("angle", on).commit();
            mark.run();
        });
        mark.run();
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
            long mb = f != null && f.isFile() ? f.length() >> 20 : 0;
            new android.app.AlertDialog.Builder(a)
                    .setMessage(mb > 0 ? String.format(java.util.Locale.ROOT, Tr.t("Сбросить кэш атласов (%d МБ)? Игра соберёт его заново при следующем запуске (дольше обычного)."), mb)
                            : Tr.t("Кэша атласов нет."))
                    .setPositiveButton(mb > 0 ? Tr.t("Сбросить") : "OK", (d, w) -> {
                        if (mb > 0 && f.delete())
                            android.widget.Toast.makeText(a, Tr.t("Кэш атласов удалён"), android.widget.Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton(mb > 0 ? Tr.t("Отмена") : null, null)
                    .show();
        });
        LinearLayout cacheRow = new LinearLayout(a);
        cacheRow.setOrientation(LinearLayout.HORIZONTAL);
        cacheRow.setGravity(Gravity.CENTER_VERTICAL);
        cacheRow.setPadding(0, a.dp(8), 0, 0);
        cacheRow.addView(cache, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(a.dp(40), a.dp(32));
        tl.setMargins(a.dp(6), a.dp(2), 0, a.dp(2));
        cacheRow.addView(trash, tl);
        g.addView(cacheRow);
        g.addView(restart, a.fullWidth(a.dp(10)));  // at the very bottom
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
