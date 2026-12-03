package com.factorynative;

import android.content.Context;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The own controls' layout: the keys (ID, label, place and size in dp from the screen's top-left, Lua code) and the
 * mechanics library (null: the app's controls/mech.lua). Kept in the app's folder as controls.json; without it the
 * default = our standard key column (assets controls/keys/*.lua).
 */
final class CustomLayout {
    static final class Spec {
        String id, label, code;
        float x, y, w, h;

        Spec copy() {
            Spec s = new Spec();
            s.id = id;
            s.label = label;
            s.code = code;
            s.x = x;
            s.y = y;
            s.w = w;
            s.h = h;
            return s;
        }
    }

    final List<Spec> keys = new ArrayList<>();
    String lib;
    /** Where it is saved: the standard keys' controls.json, or the driving keys' drive.json. */
    File where = file();

    /** The standard column, from the top: ID, label (as KeyStyles knows them for the icons). */
    private static final String[][] DEFAULT = {
        {"q", "Q"}, {"e", "E"}, {"rmb", "ПКМ"}, {"r", "R"}, {"alt", "Alt"}, {"shift", "Shift"}, {"ctrl", "Ctrl"}};

    static File file() {
        return Dirs.work("controls.json");
    }

    /** The driving keys' layout (gear menu → "Кнопки транспорта" ✎): shown while riding a car, a tank or a train. */
    static File driveFile() {
        return Dirs.work("drive.json");
    }

    /**
     * The driving keys: the saved ones, else forward / back / left / right (W S A D held while touched) where
     * places[i] = {left, top, width, height} dp say (the screen's size picks them).
     */
    static CustomLayout loadDrive(Context c, float[][] places) {
        File f = driveFile();
        if (f.isFile()) {
            try {
                CustomLayout l = parse(new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8"));
                l.where = f;
                return l;
            } catch (Exception e) {
                AppLog.i("drive.json unreadable, the default driving keys: " + e);
            }
        }
        CustomLayout l = new CustomLayout();
        l.where = f;
        String[][] keys = {{"forward", "▲", "w"}, {"back", "▼", "s"}, {"left", "◀", "a"}, {"right", "▶", "d"}};
        String template = asset(c, "templates/key.lua");
        for (int i = 0; i < 4; i++) {
            Spec s = new Spec();
            s.id = keys[i][0];
            s.label = keys[i][1];
            s.code = template.replace("local KEY = \"g\"", "local KEY = \"" + keys[i][2] + "\"");
            s.x = places[i][0];
            s.y = places[i][1];
            s.w = places[i][2];
            s.h = places[i][3];
            l.keys.add(s);
        }
        return l;
    }

    static String asset(Context c, String name) {
        try (java.io.InputStream in = c.getAssets().open("controls/" + name)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return out.toString("UTF-8");
        } catch (java.io.IOException e) {
            return "";
        }
    }

    /** Our standard keys as a layout: the column of v0.206 (left 11 dp, 45 dp apart, 56 x 42 dp). */
    static CustomLayout defaults(Context c) {
        CustomLayout l = new CustomLayout();
        for (int i = 0; i < DEFAULT.length; i++) {
            Spec s = new Spec();
            s.id = DEFAULT[i][0];
            s.label = DEFAULT[i][1];
            s.code = asset(c, "keys/" + s.id + ".lua");
            s.x = 11;
            s.y = 3 + i * 45;
            s.w = 56;
            s.h = 42;
            l.keys.add(s);
        }
        return l;
    }

    /** The saved layout, or the default one (no file, or a file that does not parse: said in the log). */
    static CustomLayout load(Context c) {
        File f = file();
        if (f.isFile()) {
            try {
                CustomLayout l = parse(new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8"));
                l.fullDefaultCode(c);
                return l;
            } catch (Exception e) {
                AppLog.i("controls.json unreadable, the default layout: " + e);
            }
        }
        return defaults(c);
    }

    /**
     * 0.209–0.211 saved the default keys as one library call (return mech.tap_hold{...}); since 0.212 they carry
     * their whole mechanic. A default key whose code is still that call, untouched (assets controls/old-short), gets
     * the full code; a changed one stays.
     */
    private void fullDefaultCode(Context c) {
        for (Spec s : keys) {
            String old = asset(c, "old-short/" + s.id + ".lua");
            if (!old.isEmpty() && old.trim().equals(s.code.trim())) s.code = asset(c, "keys/" + s.id + ".lua");
        }
    }

    static CustomLayout parse(String text) throws org.json.JSONException {
        JSONObject o = new JSONObject(text);
        CustomLayout l = new CustomLayout();
        JSONArray a = o.getJSONArray("keys");
        for (int i = 0; i < a.length(); i++) {
            JSONObject k = a.getJSONObject(i);
            Spec s = new Spec();
            s.id = k.getString("id");
            s.label = k.optString("label", s.id);
            s.code = k.optString("code", "");
            s.x = (float) k.optDouble("x", 11);
            s.y = (float) k.optDouble("y", 3);
            s.w = (float) k.optDouble("w", 56);
            s.h = (float) k.optDouble("h", 42);
            if (l.find(s.id) == null) l.keys.add(s);
        }
        l.lib = o.has("lib") && !o.isNull("lib") ? o.getString("lib") : null;
        return l;
    }

    String json() throws org.json.JSONException {
        JSONObject o = new JSONObject();
        o.put("version", 1);
        JSONArray a = new JSONArray();
        for (Spec s : keys) {
            JSONObject k = new JSONObject();
            k.put("id", s.id);
            k.put("label", s.label);
            k.put("x", Math.round(s.x));
            k.put("y", Math.round(s.y));
            k.put("w", Math.round(s.w));
            k.put("h", Math.round(s.h));
            k.put("code", s.code);
            a.put(k);
        }
        o.put("keys", a);
        if (lib != null) o.put("lib", lib);
        return o.toString(1);
    }

    /** Written through a temporary file: a failed write keeps the old layout. */
    void save() throws Exception {
        File f = where, tmp = new File(f.getPath() + ".tmp");
        File dir = f.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("no folder " + dir);
        java.nio.file.Files.write(tmp.toPath(), json().getBytes("UTF-8"));
        if (!tmp.renameTo(f)) throw new java.io.IOException("rename " + tmp);
    }

    CustomLayout copy() {
        CustomLayout l = new CustomLayout();
        for (Spec s : keys) l.keys.add(s.copy());
        l.lib = lib;
        l.where = where;
        return l;
    }

    String libCode(Context c) {
        return lib != null ? lib : asset(c, "mech.lua");
    }

    Spec find(String id) {
        for (Spec s : keys)
            if (s.id.equals(id)) return s;
        return null;
    }

    /** An ID not in use: base, base2, base3… */
    String freeId(String base) {
        if (find(base) == null) return base;
        for (int i = 2; ; i++)
            if (find(base + i) == null) return base + i;
    }
}
