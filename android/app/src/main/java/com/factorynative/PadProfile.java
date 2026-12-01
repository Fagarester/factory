package com.factorynative;

import android.content.Context;
import java.io.File;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * A profile of the on-screen elements ("Управление" → "Профили"): a name, the common look and the elements (buttons,
 * d-pad, stick, trackpad, a row of keys, the wheel, the radial menu ...). The file format is the one of Factory
 * (.icp, JSON), so its layouts load as they are; the fields this app does not know yet are kept in the file.
 * Places: x, y = the element's centre as a part of the screen (0..1); sizes in steps of 1 % of the screen width
 * (PadView.unit), times the element's scale.
 */
final class PadProfile {
    static final String[] TYPES = {"BUTTON", "D_PAD", "STICK", "TRACKPAD", "RANGE_BUTTON", "SCROLL_WHEEL", "RADIAL_MENU",
        "SIDE_DRAWER", "CUSTOM_MENU"};
    static final String[] SHAPES = {"CIRCLE", "RECT", "ROUND_RECT", "SQUARE"};
    static final String[] RANGES = {"FROM_A_TO_Z", "FROM_0_TO_9", "FROM_F1_TO_F12", "FROM_NP0_TO_NP9"};
    static final String[] SCROLL_STYLES = {"STRIP", "DIAL", "BUTTONS"};
    static final String[] RADIAL_STYLES = {"PIE", "BUBBLES"};
    static final String[] TRIGGERS = {"TAP", "HOLD", "HYBRID"};

    /** The look: null fields come from the profile's style, then from the defaults (as Factory's ControlStyle). */
    static final class Style {
        Boolean showOutline, iconFilter, iconGray;
        Integer outlineColor, contentColor, glowColor;  // 0xRRGGBB
        Float outlineAlpha, contentAlpha, glowStrength;  // 0..1

        static Style defaults() {
            Style s = new Style();
            s.showOutline = true;
            s.outlineColor = 0xFFFFFF;
            s.outlineAlpha = 1f;
            s.contentColor = 0xFFFFFF;
            s.contentAlpha = 1f;
            s.iconFilter = true;
            s.iconGray = false;
            s.glowColor = 0;
            s.glowStrength = 0f;
            return s;
        }

        private static <T> T pick(T a, T b, T c) {
            return a != null ? a : b != null ? b : c;
        }

        /** Every field set: the element's own, else the profile's, else the default. */
        static Style resolve(Style common, Style own) {
            Style d = defaults(), c = common != null ? common : new Style(), o = own != null ? own : new Style(), r = new Style();
            r.showOutline = pick(o.showOutline, c.showOutline, d.showOutline);
            r.outlineColor = pick(o.outlineColor, c.outlineColor, d.outlineColor);
            r.outlineAlpha = pick(o.outlineAlpha, c.outlineAlpha, d.outlineAlpha);
            r.contentColor = pick(o.contentColor, c.contentColor, d.contentColor);
            r.contentAlpha = pick(o.contentAlpha, c.contentAlpha, d.contentAlpha);
            r.iconFilter = pick(o.iconFilter, c.iconFilter, d.iconFilter);
            r.iconGray = pick(o.iconGray, c.iconGray, d.iconGray);
            r.glowColor = pick(o.glowColor, c.glowColor, d.glowColor);
            r.glowStrength = pick(o.glowStrength, c.glowStrength, d.glowStrength);
            return r;
        }

        boolean empty() {
            return showOutline == null && iconFilter == null && iconGray == null && outlineColor == null && contentColor == null
                    && glowColor == null && outlineAlpha == null && contentAlpha == null && glowStrength == null;
        }

        Style copy() {
            Style s = new Style();
            s.showOutline = showOutline;
            s.iconFilter = iconFilter;
            s.iconGray = iconGray;
            s.outlineColor = outlineColor;
            s.contentColor = contentColor;
            s.glowColor = glowColor;
            s.outlineAlpha = outlineAlpha;
            s.contentAlpha = contentAlpha;
            s.glowStrength = glowStrength;
            return s;
        }

        static Style read(JSONObject o) {
            Style s = new Style();
            if (o == null) return s;
            if (o.has("showOutline")) s.showOutline = o.optBoolean("showOutline", true);
            if (o.has("iconFilter")) s.iconFilter = o.optBoolean("iconFilter", true);
            if (o.has("iconGray")) s.iconGray = o.optBoolean("iconGray", false);
            if (o.has("outlineColor")) s.outlineColor = o.optInt("outlineColor") & 0xFFFFFF;
            if (o.has("contentColor")) s.contentColor = o.optInt("contentColor") & 0xFFFFFF;
            if (o.has("glowColor")) s.glowColor = o.optInt("glowColor") & 0xFFFFFF;
            if (o.has("outlineAlpha")) s.outlineAlpha = (float) o.optDouble("outlineAlpha", 1);
            if (o.has("contentAlpha")) s.contentAlpha = (float) o.optDouble("contentAlpha", 1);
            if (o.has("glowStrength")) s.glowStrength = (float) o.optDouble("glowStrength", 0);
            return s;
        }

        JSONObject json() throws org.json.JSONException {
            JSONObject o = new JSONObject();
            if (showOutline != null) o.put("showOutline", showOutline);
            if (outlineColor != null) o.put("outlineColor", (int) outlineColor);
            if (outlineAlpha != null) o.put("outlineAlpha", (double) outlineAlpha);
            if (contentColor != null) o.put("contentColor", (int) contentColor);
            if (contentAlpha != null) o.put("contentAlpha", (double) contentAlpha);
            if (iconFilter != null) o.put("iconFilter", iconFilter);
            if (iconGray != null) o.put("iconGray", iconGray);
            if (glowColor != null) o.put("glowColor", (int) glowColor);
            if (glowStrength != null) o.put("glowStrength", (double) glowStrength);
            return o;
        }
    }

    static final class Element {
        String type = "BUTTON", shape = "CIRCLE", text = "";
        String[] bindings = {PadBinding.NONE, PadBinding.NONE, PadBinding.NONE, PadBinding.NONE};
        float x = 0.5f, y = 0.5f, scale = 1f, opacity = 1f, iconScale = 1f;
        boolean toggle, mouseMoveMode;
        int iconId;
        Style style = new Style();
        // a row of keys
        String range = "FROM_0_TO_9";
        int orientation;  // 0 across, 1 up and down (the row, the wheel)
        // the wheel
        String scrollStyle = "STRIP";
        // the radial menu
        String radialStyle = "PIE", trigger = "TAP";
        int radialParts = 1, radialPartMask = 1;
        int[] radialPartCounts = {3};
        float radialAngle, radialDistance = 1f;
        /** The element's whole JSON as read: the fields this app does not use stay in the file. */
        JSONObject extra = new JSONObject();

        /** A new element of the type with its defaults (as Factory's ControlElement.reset). */
        static Element of(String type) {
            Element e = new Element();
            e.type = type;
            switch (type) {
                case "D_PAD":
                case "STICK":
                    e.bindings = new String[] {"KEY_W", "KEY_D", "KEY_S", "KEY_A"};
                    break;
                case "TRACKPAD":
                    e.bindings = new String[] {"MOUSE_MOVE_UP", "MOUSE_MOVE_RIGHT", "MOUSE_MOVE_DOWN", "MOUSE_MOVE_LEFT"};
                    break;
                case "SCROLL_WHEEL":
                    e.bindings = new String[] {"MOUSE_SCROLL_UP", "MOUSE_SCROLL_DOWN"};
                    e.orientation = 1;
                    break;
                case "RADIAL_MENU":
                    e.bindings = new String[] {"KEY_1", "KEY_2", "KEY_3"};
                    break;
                case "BUTTON":
                    e.bindings[0] = "KEY_G";
                    break;
                default:
                    break;
            }
            return e;
        }

        String binding(int i) {
            return i < bindings.length ? bindings[i] : PadBinding.NONE;
        }

        Element copy() {
            try {
                return read(json());
            } catch (org.json.JSONException e) {
                throw new IllegalStateException(e);
            }
        }

        static Element read(JSONObject o) {
            Element e = new Element();
            e.extra = o;
            e.type = o.optString("type", "BUTTON");
            e.shape = o.optString("shape", "CIRCLE");
            JSONArray b = o.optJSONArray("bindings");
            if (b != null) {
                e.bindings = new String[b.length()];
                for (int i = 0; i < b.length(); i++) e.bindings[i] = b.optString(i, PadBinding.NONE);
            }
            e.scale = (float) o.optDouble("scale", 1);
            e.opacity = (float) o.optDouble("opacity", 1);
            e.x = (float) o.optDouble("x", 0.5);
            e.y = (float) o.optDouble("y", 0.5);
            e.toggle = o.optBoolean("toggleSwitch", false);
            e.mouseMoveMode = o.optBoolean("mouseMoveMode", false);
            e.text = o.optString("text", "");
            e.iconId = o.optInt("iconId", 0);
            e.iconScale = (float) o.optDouble("iconScale", 1);
            e.style = Style.read(o.optJSONObject("style"));
            e.range = o.optString("range", "FROM_0_TO_9");
            e.orientation = o.optInt("orientation", e.type.equals("SCROLL_WHEEL") ? 1 : 0);
            e.scrollStyle = o.optString("scrollStyle", "STRIP");
            e.radialStyle = o.optString("radialStyle", "PIE");
            e.trigger = o.optString("radialTrigger", "TAP");
            e.radialParts = Math.max(1, o.optInt("radialParts", 1));
            e.radialPartMask = o.optInt("radialPartMask", 1);
            JSONArray c = o.optJSONArray("radialPartCounts");
            if (c != null && c.length() > 0) {
                e.radialPartCounts = new int[c.length()];
                for (int i = 0; i < c.length(); i++) e.radialPartCounts[i] = Math.max(1, c.optInt(i, 1));
            } else {
                e.radialPartCounts = new int[] {Math.max(1, e.bindings.length)};
            }
            e.radialAngle = (float) o.optDouble("radialAngle", 0);
            e.radialDistance = (float) o.optDouble("radialDistance", 1);
            return e;
        }

        JSONObject json() throws org.json.JSONException {
            JSONObject o = new JSONObject(extra.toString());
            o.put("type", type);
            o.put("shape", shape);
            JSONArray b = new JSONArray();
            for (String s : bindings) b.put(s);
            o.put("bindings", b);
            o.put("scale", (double) scale);
            if (opacity < 1f) o.put("opacity", (double) opacity);
            else o.remove("opacity");
            o.put("x", (double) x);
            o.put("y", (double) y);
            o.put("toggleSwitch", toggle);
            if (mouseMoveMode) o.put("mouseMoveMode", true);
            else o.remove("mouseMoveMode");
            o.put("text", text);
            o.put("iconId", iconId);
            if (iconScale != 1f) o.put("iconScale", (double) iconScale);
            else o.remove("iconScale");
            if (!style.empty()) o.put("style", style.json());
            else o.remove("style");
            if (type.equals("RANGE_BUTTON")) {
                o.put("range", range);
                o.put("orientation", orientation);
            }
            if (type.equals("SCROLL_WHEEL")) {
                o.put("scrollStyle", scrollStyle);
                o.put("orientation", orientation);
            }
            if (type.equals("RADIAL_MENU")) {
                o.put("radialStyle", radialStyle);
                o.put("radialParts", radialParts);
                o.put("radialPartMask", radialPartMask);
                JSONArray c = new JSONArray();
                for (int n : radialPartCounts) c.put(n);
                o.put("radialPartCounts", c);
                o.put("radialAngle", (double) radialAngle);
                o.put("radialDistance", (double) radialDistance);
            }
            if (type.equals("RADIAL_MENU") || type.equals("CUSTOM_MENU")) o.put("radialTrigger", trigger);
            return o;
        }

        /** The radial menu's binding count: the sum of its parts' counts (the bindings array follows it). */
        void fitRadialBindings() {
            int n = 0;
            for (int c : radialPartCounts) n += c;
            if (n == bindings.length) return;
            String[] b = new String[n];
            for (int i = 0; i < n; i++) b[i] = binding(i);
            bindings = b;
        }
    }

    String name = "Профиль";
    float cursorSpeed = 1f;
    Style style = new Style();
    final List<Element> elements = new ArrayList<>();
    boolean userModified;
    /** The profile's file name in the profiles folder (bundled ones: the asset's name). */
    String file;
    private JSONObject extra = new JSONObject();

    static PadProfile parse(String text) throws org.json.JSONException {
        JSONObject o = new JSONObject(text);
        PadProfile p = new PadProfile();
        p.extra = o;
        p.name = o.optString("name", "Профиль");
        p.cursorSpeed = (float) o.optDouble("cursorSpeed", 1);
        p.style = Style.read(o.optJSONObject("style"));
        p.userModified = o.optBoolean("userModified", false);
        JSONArray els = o.optJSONArray("elements");
        if (els != null) for (int i = 0; i < els.length(); i++) {
            JSONObject e = els.optJSONObject(i);
            if (e != null) p.elements.add(Element.read(e));
        }
        return p;
    }

    String json() throws org.json.JSONException {
        JSONObject o = new JSONObject(extra.toString());
        o.put("name", name);
        o.put("cursorSpeed", (double) cursorSpeed);
        o.put("style", style.json());
        if (userModified) o.put("userModified", true);
        JSONArray els = new JSONArray();
        for (Element e : elements) els.put(e.json());
        o.put("elements", els);
        return o.toString(1);
    }

    PadProfile copy() {
        try {
            PadProfile p = parse(json());
            p.file = file;
            return p;
        } catch (org.json.JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- the files: Download/FactorioNative/profiles/*.icp; the bundled ones come from assets pads/profiles

    static File dir() {
        return Dirs.work("profiles");
    }

    /** Writes the profile (whole, through a temporary file: a cut write leaves the old one). */
    void save() throws Exception {
        File d = dir();
        if (!d.isDirectory() && !d.mkdirs()) throw new java.io.IOException("no folder " + d);
        File f = new File(d, file), t = new File(d, file + ".tmp");
        java.nio.file.Files.write(t.toPath(), json().getBytes("UTF-8"));
        if (!t.renameTo(f)) throw new java.io.IOException("cannot write " + f);
    }

    /**
     * The bundled profiles into the folder: a missing one is written, one the player never saved is brought up to the
     * app's version; one the player saved (userModified) is kept.
     */
    static void installBundled(Context c) {
        try {
            String[] names = c.getAssets().list("pads/profiles");
            if (names == null) return;
            File d = dir();
            if (!d.isDirectory() && !d.mkdirs()) return;
            for (String n : names) {
                File f = new File(d, n);
                if (f.isFile()) {
                    try {
                        if (parse(read(f)).userModified) continue;
                    } catch (Exception broken) {
                        continue;  // a broken file of the player's: not overwritten
                    }
                }
                try (java.io.InputStream in = c.getAssets().open("pads/profiles/" + n)) {
                    java.nio.file.Files.copy(in, f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (java.io.IOException ignored) {
            // no folder access yet: the profiles come at the next start
        }
    }

    static String read(File f) throws java.io.IOException {
        return new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8");
    }

    /** All profiles in the folder, by name; files that do not parse are left out. */
    static List<PadProfile> list() {
        List<PadProfile> l = new ArrayList<>();
        File[] fs = dir().listFiles((dd, n) -> n.endsWith(".icp"));
        if (fs == null) return l;
        for (File f : fs) {
            try {
                PadProfile p = parse(read(f));
                p.file = f.getName();
                l.add(p);
            } catch (Exception ignored) {
                // a broken file is skipped (it stays in the folder)
            }
        }
        l.sort((x, y) -> x.name.compareToIgnoreCase(y.name));
        return l;
    }

    /** The profile by file name, else the first one, else an empty one. */
    static PadProfile load(String file) {
        List<PadProfile> l = list();
        for (PadProfile p : l) if (p.file.equals(file)) return p;
        if (!l.isEmpty()) return l.get(0);
        PadProfile p = new PadProfile();
        p.file = "profile-1.icp";
        return p;
    }

    /** A free file name for a new profile. */
    static String freeFile() {
        for (int i = 1; ; i++) {
            File f = new File(dir(), "profile-" + i + ".icp");
            if (!f.exists()) return f.getName();
        }
    }

    /** Drops the fields of one type from the extras when an element changes its type. */
    static void forgetExtras(Element e) {
        for (Iterator<String> it = e.extra.keys(); it.hasNext(); ) {
            String k = it.next();
            if (!k.equals("type")) it.remove();
        }
    }
}
