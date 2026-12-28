package com.factorynative;

import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * A newer FNative on GitHub: the latest release of the project (one request to GitHub's public API, nothing sent but
 * the request) compared with this app's version. At the game's start when "Проверять обновления при запуске" is on
 * (gear menu → Производительность, on by default), and by its "Проверить сейчас". A newer one: a window in the menu's
 * look with the release's short list of changes, "Скачать" (the APK for this phone's chip in the browser), "Позже", "Пропустить" (this
 * version is not offered by itself again).
 *
 * The short list: the release text's "### Коротко" (or "### In short") section's lines; without one, the bold
 * headings of its parts. At most 12 lines, one line each.
 */
final class Updates {
    private Updates() {}

    static final String API = "https://api.github.com/repos/Fagarester/factory/releases/latest";
    static final String PAGE = "https://github.com/Fagarester/factory/releases/latest";
    private static boolean checkedThisRun;

    static boolean auto(GameActivity a) {
        return a.gamePrefs().getBoolean("updateCheck", true);
    }

    /** At the game's start (once a run), when on: silent unless there is a newer version. */
    static void atStart(GameActivity a) {
        if (checkedThisRun || !auto(a)) return;
        checkedThisRun = true;
        check(a, false);
    }

    /** Asks GitHub in the background; manual: "Проверить сейчас" (it also says when there is nothing newer). */
    static void check(GameActivity a, boolean manual) {
        new Thread(() -> {
            String tag = null, body = "", apk = null;
            boolean failed = false;
            try {
                JSONObject o = new JSONObject(new String(QuickHttps.get(API, 6000, 10000, 1 << 20), "UTF-8"));
                tag = o.optString("tag_name", null);
                body = o.optString("body", "");
                JSONArray assets = o.optJSONArray("assets");
                String[] names = new String[assets == null ? 0 : assets.length()];
                for (int i = 0; i < names.length; i++) names[i] = assets.getJSONObject(i).optString("name");
                int which = pick(names, npu());
                if (which >= 0) apk = assets.getJSONObject(which).optString("browser_download_url", null);
            } catch (Exception e) {
                failed = true;
            }
            final String t = tag, b = body, url = apk != null ? apk : PAGE;
            final boolean f = failed || t == null;
            a.runOnUiThread(() -> {
                if (a.isFinishing()) return;
                if (f) {
                    if (manual) toast(a, Tr.t("Не удалось проверить обновления: нет связи с GitHub"));
                    return;
                }
                boolean newer = newer(t, BuildConfig.VERSION_NAME);
                if (!newer) {
                    if (manual) toast(a, Tr.t("Установлена последняя версия: ") + number(BuildConfig.VERSION_NAME));
                    return;
                }
                if (!manual && t.equals(a.gamePrefs().getString("updateSkipped", ""))) return;
                show(a, t, shortList(b), url);
            });
        }, "fn-update-check").start();
    }

    /**
     * The version of the NPU (Hexagon) of the chips the frame generator has a network for (fnsdl/npu/npu.c), 0: another chip:
     * Snapdragon 888; 8 and 8+ Gen 1; 8 Gen 2, 8s Gen 3, 7+ Gen 3; 8 Gen 3; 8 Elite; 8 Elite Gen 5, 8 Gen 5.
     */
    static int npu() {
        if (android.os.Build.VERSION.SDK_INT < 31) return 0;
        String[][] chips = {{"68", "SM8350"}, {"69", "SM8450", "SM8475"}, {"73", "SM8550", "SM8635", "SM7675"}, {"75", "SM8650"}, {"79", "SM8750"}, {"81", "SM8850", "SM8845"}};
        for (String[] c : chips)
            for (int i = 1; i < c.length; i++) if (android.os.Build.SOC_MODEL.startsWith(c[i])) return Integer.parseInt(c[0]);
        return 0;
    }

    /** Of a release's files the APK for this phone: "FNative-0.546-V79.apk" for that version of the NPU, else the one without "-V". -1: none. */
    static int pick(String[] names, int npu) {
        int plain = -1;
        for (int i = 0; i < names.length; i++) {
            if (!names[i].endsWith(".apk")) continue;
            if (npu > 0 && names[i].endsWith("-V" + npu + ".apk")) return i;
            if (!names[i].matches(".*-V\\d+\\.apk")) plain = i;
        }
        return plain;
    }

    private static void toast(GameActivity a, String s) {
        android.widget.Toast.makeText(a, s, android.widget.Toast.LENGTH_LONG).show();
    }

    /** "v0.369", "0.370-native-test" → "0.369", "0.370". */
    static String number(String v) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d+(\\.\\d+)*").matcher(v);
        return m.find() ? m.group() : v;
    }

    /** Whether version tag is newer than version have (number by number). */
    static boolean newer(String tag, String have) {
        String[] x = number(tag).split("\\."), y = number(have).split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            long p = i < x.length ? parse(x[i]) : 0, q = i < y.length ? parse(y[i]) : 0;
            if (p != q) return p > q;
        }
        return false;
    }

    private static long parse(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** The release text's short list (see the class note), without the Markdown marks. */
    static java.util.List<String> shortList(String body) {
        java.util.List<String> l = new java.util.ArrayList<>();
        String[] lines = body.replace("\r", "").split("\n");
        boolean in = false;
        for (String line : lines) {
            String s = line.trim();
            if (s.startsWith("#")) {
                if (in) break;
                String h = s.replaceAll("^#+\\s*", "").toLowerCase(java.util.Locale.ROOT);
                in = h.startsWith("коротко") || h.startsWith("in short");
                continue;
            }
            if (in && (s.startsWith("- ") || s.startsWith("* "))) l.add(clean(s.substring(2)));
        }
        boolean below = false;  // under the first "###" heading (the head's notes are not changes)
        if (l.isEmpty())  // no short section: the parts' bold headings ("**Fixed** — …", "- **Looks:** …")
            for (String line : lines) {
                String s = line.trim();
                below |= s.startsWith("###");
                if (!below || s.startsWith("#")) continue;
                if (s.startsWith("- ")) s = s.substring(2).trim();
                if (!s.startsWith("**")) continue;
                int end = s.indexOf("**", 2);
                if (end > 2) l.add(clean(s.substring(2, end)).replaceAll("[:\\s]+$", ""));
            }
        return l.size() > 12 ? l.subList(0, 12) : l;
    }

    /** Markdown marks off: bold, code, links ([text](url) → text). */
    private static String clean(String s) {
        return s.replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1").replace("**", "").replace("`", "").replace("*", "").trim();
    }

    private static void show(GameActivity a, String tag, java.util.List<String> changes, String url) {
        PadDialog w = new PadDialog(a, Tr.t("Вышло обновление ") + number(tag));
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        TextView now = PadDialog.text(a, Tr.t("Установлена ") + number(BuildConfig.VERSION_NAME) + Tr.t(", новая — ") + number(tag) + ".");
        now.setTextSize(13);
        l.addView(now);
        for (String c : changes) {
            TextView t = new TextView(a);
            t.setText("• " + c);
            t.setTextSize(14);
            t.setGravity(Gravity.START);
            t.setPadding(a.dp(8), a.dp(2), a.dp(4), a.dp(2));
            l.addView(t);
        }
        if (changes.isEmpty()) l.addView(PadDialog.text(a, Tr.t("Список изменений — на странице релиза.")));
        w.content(l)
                .button(Tr.t("Пропустить"), () -> a.gamePrefs().edit().putString("updateSkipped", tag).apply())
                .button(Tr.t("Позже"), null)
                .button(Tr.t("Скачать"), () -> {
                    try {
                        a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                    } catch (Exception e) {
                        toast(a, Tr.t("Нет браузера: ") + PAGE);
                    }
                });
        w.show().width(520);
    }
}
