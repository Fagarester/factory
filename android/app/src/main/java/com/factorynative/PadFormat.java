package com.factorynative;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The profile file (.fnp, "format": "fnative-profile", "version": 2), the only format of the profile controls since
 * 0.250: a version for safe changes later; colours as "#AARRGGBB" text; the settings of each kind of element in their
 * own group ("label", "look", "row", "wheel", "radial", "drawer", "menu"); parts that are off (neon, effect, line)
 * simply absent; defaults left out.
 *
 * <pre>
 * { "format": "fnative-profile", "version": 2, "name": "control", "cursorSpeed": 1, "saved": true,
 *   "elements": [ { "type": "button", "at": [0.2, 0.4], "size": 1, "keys": ["KEY_E"],
 *                   "label": { "text": "", "icon": 102, "color": "#FFFFFFFF" },
 *                   "look": { "base": 3, "transitionMs": 180, "rest": STATE, "pressed": STATE,
 *                             "background": { "rest": STATE, "pressed": STATE } } } ] }
 * STATE: { "corner": 0.25, "rotation": 0, "aspect": 1, "size": 1,
 *          "fill": { "color": "#AARRGGBB" } | { "center": "#…", "edge": "#…", "centerReach": 0, "edgeReach": 0 },
 *          "line": { "color": "#AARRGGBB" | "style" }, "neon": { "color": "#RRGGBB", "size": 0.5, "over": false },
 *          "effect": { "type": "bloom" | "linear" | "radial", "strength": 0.5, "color": "#RRGGBB" } }
 * The transport element: { "type": "vehicle", "at": […], "drive": "keys" | "finger" | "stick" }; its parts are
 * ordinary elements with "part": "keys" (its buttons) or "stick" (its stick).
 * </pre>
 */
final class PadFormat {
    private PadFormat() {}

    static final String FORMAT = "fnative-profile";
    static final int VERSION = 2;

    private static final String[][] TYPES = {{"BUTTON", "button"}, {"D_PAD", "dpad"}, {"STICK", "stick"},
        {"TRACKPAD", "trackpad"}, {"RANGE_BUTTON", "keyRow"}, {"SCROLL_WHEEL", "wheel"}, {"RADIAL_MENU", "radial"},
        {"SIDE_DRAWER", "drawer"}, {"CUSTOM_MENU", "menu"}, {"VEHICLE", "vehicle"}};
    private static final String[][] RANGES = {{"FROM_A_TO_Z", "A-Z"}, {"FROM_0_TO_9", "0-9"}, {"FROM_F1_TO_F12", "F1-F12"},
        {"FROM_NP0_TO_NP9", "NP0-NP9"}};
    private static final String[][] FX = {{"BLOOM", "bloom"}, {"GRADIENT_L", "linear"}, {"GRADIENT_R", "radial"},
        {"BEVEL", "bevel"}, {"INSET", "inset"}};
    private static final String[] SIDES = {"left", "right", "top", "bottom"};
    private static final String[][] LAYOUTS = {{"VERTICAL", "column"}, {"HORIZONTAL", "row"}, {"GRID", "grid"}};
    private static String map(String[][] m, String v, int from) {
        for (String[] r : m) if (r[from].equals(v)) return r[1 - from];
        return null;
    }

    static boolean is(JSONObject o) {
        return FORMAT.equals(o.optString("format"));
    }

    // ---- colours as text

    static String argb(int rgb, float alpha) {
        int a = Math.round(Math.max(0, Math.min(1, alpha)) * 255);
        return String.format(Locale.ROOT, "#%02X%06X", a, rgb & 0xFFFFFF);
    }

    static String rgb(int rgb) {
        return String.format(Locale.ROOT, "#%06X", rgb & 0xFFFFFF);
    }

    /** "#RRGGBB" or "#AARRGGBB" → 0xAARRGGBB (no alpha: opaque); a broken text → the fallback. */
    static int color(String s, int fallback) {
        if (s == null) return fallback;
        String t = s.trim().replace("#", "");
        try {
            if (t.length() == 6) return 0xFF000000 | Integer.parseInt(t, 16);
            if (t.length() == 8) return (int) Long.parseLong(t, 16);
        } catch (NumberFormatException ignored) {
            // the fallback
        }
        return fallback;
    }

    private static float alphaOf(int argb) {
        return ((argb >>> 24) & 0xFF) / 255f;
    }

    private static double r3(float v) {  // numbers short in the file: 3 decimals
        return Math.round(v * 1000) / 1000.0;
    }

    private static double r4(float v) {  // places: 4 decimals (a free grid places by the pixel)
        return Math.round(v * 10000) / 10000.0;
    }

    // ---- writing

    static String write(PadProfile p) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("format", FORMAT);
        o.put("version", VERSION);
        o.put("name", p.name);
        if (p.cursorSpeed != 1f) o.put("cursorSpeed", r3(p.cursorSpeed));
        if (!p.look.equals("FACTORIO")) o.put("look", p.look.toLowerCase(Locale.ROOT));
        if (p.userModified) o.put("saved", true);
        if (!p.style.empty()) o.put("style", p.style.json());
        JSONArray els = new JSONArray();
        for (PadProfile.Element e : p.elements) els.put(writeElement(e));
        o.put("elements", els);
        return o.toString(1);
    }

    static JSONObject writeElement(PadProfile.Element e) throws JSONException {
        JSONObject o = new JSONObject();
        String type = map(TYPES, e.type, 0);
        o.put("type", type != null ? type : e.type);
        o.put("at", new JSONArray().put(r4(e.x)).put(r4(e.y)));
        if (e.scale != 1f) o.put("size", r3(e.scale));
        if (e.opacity != 1f) o.put("opacity", r3(e.opacity));
        JSONArray keys = new JSONArray();
        boolean button = e.type.equals("BUTTON");
        for (String b : e.bindings) {
            if (button && b.equals(PadBinding.NONE)) continue;  // a button: its keys only
            keys.put(b.equals(PadBinding.NONE) ? JSONObject.NULL : b);
        }
        if (!e.type.equals("RANGE_BUTTON")) o.put("keys", keys);
        if (e.toggle) o.put("toggle", true);
        if (e.mouseMoveMode) o.put("mouseMove", true);
        JSONObject label = label(e);
        if (label.length() > 0) o.put("label", label);
        PadProfile.Style rest = e.style.copy();  // the element's other style fields (from Factory)
        rest.contentColor = null;
        rest.contentAlpha = null;
        rest.iconFilter = null;
        if (!rest.empty()) o.put("style", rest.json());
        if (LOOKED.contains(e.type)) o.put("look", look(e.look));
        // a radial menu's / drawer's buttons: their further keys and their own icons (by the button's index)
        JSONArray more = new JSONArray(), icons = new JSONArray();
        boolean anyMore = false, anyIcon = false;
        for (int i = 0; i < Math.max(e.itemMore.length, e.itemIcons.length); i++) {
            JSONArray m = new JSONArray();
            if (i < e.itemMore.length && e.itemMore[i] != null) for (String k : e.itemMore[i]) m.put(k);
            anyMore |= m.length() > 0;
            more.put(m);
            int ic = e.itemIcon(i);
            anyIcon |= ic != 0;
            icons.put(ic);
        }
        if (anyMore || anyIcon) {
            JSONObject items = new JSONObject();
            if (anyMore) items.put("moreKeys", more);
            if (anyIcon) items.put("icons", icons);
            o.put("items", items);
        }
        if (e.type.equals("STICK")) o.put("zone", new JSONArray().put(r4(e.zoneW)).put(r4(e.zoneH)));
        if (e.type.equals("STICK")) o.put("shown", e.stickShown);  // always written: a file without it is older
        if (e.type.equals("STICK") && e.stickFollow) o.put("follow", true);
        if (e.type.equals("VEHICLE")) o.put("drive", e.drive.toLowerCase(java.util.Locale.ROOT));
        if (e.vehiclePart != null) o.put("part", e.vehiclePart.toLowerCase(java.util.Locale.ROOT));
        return typeGroups(e, o);
    }

    /** The kinds whose look (two states and the background) is set as a button's. */
    static final Set<String> LOOKED = new HashSet<>(Arrays.asList("BUTTON", "CUSTOM_MENU", "STICK", "SCROLL_WHEEL", "SIDE_DRAWER",
            "RADIAL_MENU"));

    /** The label: text, icon and their colour (the element's own text colour). */
    private static JSONObject label(PadProfile.Element e) throws JSONException {
        JSONObject label = new JSONObject();
        if (!e.text.isEmpty()) label.put("text", e.text);
        if (e.iconId != 0) label.put("icon", e.iconId);
        if (e.iconScale != 1f) label.put("iconSize", r3(e.iconScale));
        if (e.style.iconFilter != null) label.put("iconFilter", e.style.iconFilter);
        if (e.iconTint != 1f) label.put("iconTint", r3(e.iconTint));
        if (e.iconPixel > 0) label.put("iconPixel", r3(e.iconPixel));
        if (e.iconRotation != 0) label.put("rotation", r3(e.iconRotation));
        if (!e.iconBound) label.put("bound", false);
        if (e.style.contentColor != null || e.style.contentAlpha != null) {
            label.put("color", argb(e.style.contentColor != null ? e.style.contentColor : 0xFFFFFF,
                    e.style.contentAlpha != null ? e.style.contentAlpha : 1f));
        }
        return label;
    }

    /** Each kind's own group of settings. */
    private static JSONObject typeGroups(PadProfile.Element e, JSONObject o) throws JSONException {
        switch (e.type) {
            case "RANGE_BUTTON":
                o.put("row", new JSONObject().put("keys", map(RANGES, e.range, 0)).put("count", e.bindings.length)
                        .put("vertical", e.orientation == 1));
                break;
            case "SCROLL_WHEEL":
                o.put("wheel", new JSONObject().put("style", e.scrollStyle.toLowerCase(Locale.ROOT)).put("vertical", e.orientation == 1));
                break;
            case "RADIAL_MENU": {
                JSONArray counts = new JSONArray();
                for (int c : e.radialPartCounts) counts.put(c);
                o.put("radial", new JSONObject().put("style", e.radialStyle.toLowerCase(Locale.ROOT))
                        .put("open", e.trigger.toLowerCase(Locale.ROOT)).put("parts", e.radialParts).put("mask", e.radialPartMask)
                        .put("counts", counts).put("angle", r3(e.radialAngle)).put("distance", r3(e.radialDistance)));
                if (e.radialHidden != 0) o.getJSONObject("radial").put("hidden", e.radialHidden);
                if (e.sectorLook != null) o.getJSONObject("radial").put("buttonsLook", look(e.sectorLook));
                break;
            }
            case "SIDE_DRAWER":
                o.put("drawer", new JSONObject().put("side", SIDES[Math.max(0, Math.min(3, e.drawerSide))])
                        .put("layout", map(LAYOUTS, e.drawerLayout, 0)).put("columns", e.gridColumns).put("rows", e.gridRows)
                        .put("byRows", e.gridByRows).put("autoClose", e.autoClose));
                if (e.handleAt != 0) o.getJSONObject("drawer").put("handle", r3(e.handleAt));
                break;
            case "CUSTOM_MENU":
                o.put("menu", new JSONObject().put("open", e.trigger.toLowerCase(Locale.ROOT)).put("autoClose", e.autoClose)
                        .put("rootKey", e.rootAsButton).put("buttons", nodes(e.nodes)));
                break;
            default:
                break;
        }
        return o;
    }

    private static JSONArray nodes(List<PadProfile.Node> l) throws JSONException {
        JSONArray a = new JSONArray();
        for (PadProfile.Node n : l) {
            JSONObject o = new JSONObject();
            o.put("at", new JSONArray().put(r4(n.dx)).put(r4(n.dy)));
            o.put("size", r3(n.size));
            JSONArray keys = new JSONArray();
            for (String b : n.face.bindings) if (!b.equals(PadBinding.NONE)) keys.put(b);
            o.put("keys", keys);
            JSONObject label = label(n.face);
            if (label.length() > 0) o.put("label", label);
            o.put("look", look(n.face.look));
            if (n.hideOnPath) o.put("hideOnPath", true);
            if (!n.children.isEmpty()) o.put("buttons", nodes(n.children));
            a.put(o);
        }
        return a;
    }

    private static JSONObject look(PadProfile.Look l) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("base", r3(l.base));
        o.put("transitionMs", l.morphMs);
        o.put("rest", state(l.rest));
        o.put("pressed", state(l.pressed));
        o.put("background", new JSONObject().put("rest", state(l.bgRest)).put("pressed", state(l.bgPressed)));
        return o;
    }

    private static JSONObject state(PadProfile.Layer y) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("corner", r3(y.corner));
        if (y.rotation != 0) o.put("rotation", r3(y.rotation));
        if (y.aspect != 1f) o.put("aspect", r3(y.aspect));
        o.put("size", r3(y.scale));
        if (y.fillGrad) {
            o.put("fill", new JSONObject().put("center", argb(y.color, y.alpha)).put("edge", argb(y.color2, y.alpha2))
                    .put("centerReach", r3(y.gradIn)).put("edgeReach", r3(y.gradOut)));
        } else o.put("fill", new JSONObject().put("color", argb(y.color, y.alpha)));
        if (y.line) o.put("line", new JSONObject().put("color", y.lineColor < 0 ? "style" : argb(y.lineColor, y.lineAlpha)));
        if (y.neon) o.put("neon", new JSONObject().put("color", rgb(y.neonColor)).put("size", r3(y.neonSize)).put("over", y.neonOver));
        String fx = map(FX, y.fx, 0);
        if (fx != null) {
            JSONObject ef = new JSONObject().put("type", fx).put("strength", r3(y.fxStrength)).put("color", rgb(y.fxColor));
            if (y.fx.equals("BEVEL") || y.fx.equals("INSET")) ef.put("size", r3(y.fxSize));
            o.put("effect", ef);
        }
        return o;
    }

    // ---- reading

    static PadProfile read(JSONObject o) {
        PadProfile p = new PadProfile();
        p.name = o.optString("name", "Профиль");
        p.cursorSpeed = (float) o.optDouble("cursorSpeed", 1);
        String look = o.optString("look", "factorio").toUpperCase(Locale.ROOT);
        p.look = Arrays.asList(FactorioPad.LOOKS).contains(look) ? look : "FACTORIO";
        p.userModified = o.optBoolean("saved", false);
        p.style = PadProfile.Style.read(o.optJSONObject("style"));
        JSONArray els = o.optJSONArray("elements");
        if (els != null) for (int i = 0; i < els.length(); i++) {
            JSONObject e = els.optJSONObject(i);
            if (e != null) p.elements.add(readElement(e));
        }
        return p;
    }

    static PadProfile.Element readElement(JSONObject o) {
        String t = map(TYPES, o.optString("type", "button"), 1);
        PadProfile.Element e = PadProfile.Element.of(t != null ? t : "BUTTON");
        JSONArray at = o.optJSONArray("at");
        if (at != null) {
            e.x = (float) at.optDouble(0, 0.5);
            e.y = (float) at.optDouble(1, 0.5);
        }
        e.scale = (float) o.optDouble("size", 1);
        e.opacity = (float) o.optDouble("opacity", 1);
        JSONArray keys = o.optJSONArray("keys");
        if (keys != null) {
            int n = e.type.equals("BUTTON") ? Math.max(4, keys.length()) : keys.length();
            String[] b = new String[n];
            Arrays.fill(b, PadBinding.NONE);
            for (int i = 0; i < keys.length(); i++) b[i] = keys.isNull(i) ? PadBinding.NONE : keys.optString(i, PadBinding.NONE);
            e.bindings = b;
        }
        e.toggle = o.optBoolean("toggle", false);
        e.mouseMoveMode = o.optBoolean("mouseMove", false);
        e.style = PadProfile.Style.read(o.optJSONObject("style"));
        readLabel(o.optJSONObject("label"), e);
        JSONArray zone = o.optJSONArray("zone");
        if (zone != null) {
            e.zoneW = (float) Math.max(0.05, Math.min(1, zone.optDouble(0, 0.4)));
            e.zoneH = (float) Math.max(0.05, Math.min(1, zone.optDouble(1, 0.7)));
        }
        e.stickShown = o.optBoolean("shown", false);
        e.stickFollow = o.optBoolean("follow", false);
        String drive = o.optString("drive", "keys").toUpperCase(java.util.Locale.ROOT);
        e.drive = java.util.Arrays.asList(PadProfile.DRIVES).contains(drive) ? drive : "KEYS";
        String part = o.optString("part", "").toUpperCase(java.util.Locale.ROOT);
        e.vehiclePart = part.equals("KEYS") || (part.equals("STICK") && e.type.equals("STICK")) ? part : null;
        return readGroups(o, e);
    }

    private static void readLabel(JSONObject label, PadProfile.Element e) {
        e.text = "";
        e.iconId = 0;
        if (label != null) {
            e.text = label.optString("text", "");
            e.iconId = label.optInt("icon", 0);
            e.iconScale = (float) label.optDouble("iconSize", 1);
            if (label.has("iconFilter")) e.style.iconFilter = label.optBoolean("iconFilter", true);
            e.iconTint = (float) label.optDouble("iconTint", 1);
            e.iconPixel = (float) Math.max(0, Math.min(1, label.optDouble("iconPixel", 0)));
            e.iconRotation = (float) label.optDouble("rotation", 0);
            e.iconBound = label.optBoolean("bound", true);
            if (label.has("color")) {
                int c = color(label.optString("color"), 0xFFFFFFFF);
                e.style.contentColor = c & 0xFFFFFF;
                e.style.contentAlpha = alphaOf(c);
            }
        }
    }

    private static PadProfile.Element readGroups(JSONObject o, PadProfile.Element e) {
        JSONObject r = o.optJSONObject("row");
        if (r != null) {
            String range = map(RANGES, r.optString("keys", "0-9"), 1);
            e.range = range != null ? range : "FROM_0_TO_9";
            String[] b = new String[Math.max(2, r.optInt("count", 4))];
            Arrays.fill(b, PadBinding.NONE);
            e.bindings = b;
            e.orientation = r.optBoolean("vertical", false) ? 1 : 0;
        }
        JSONObject w = o.optJSONObject("wheel");
        if (w != null) {
            e.scrollStyle = w.optString("style", "strip").toUpperCase(Locale.ROOT);
            e.orientation = w.optBoolean("vertical", true) ? 1 : 0;
        }
        JSONObject rad = o.optJSONObject("radial");
        if (rad != null) {
            e.radialStyle = rad.optString("style", "pie").toUpperCase(Locale.ROOT);
            e.trigger = rad.optString("open", "tap").toUpperCase(Locale.ROOT);
            e.radialParts = Math.max(1, rad.optInt("parts", 1));
            e.radialPartMask = rad.optInt("mask", 1);
            JSONArray c = rad.optJSONArray("counts");
            if (c != null && c.length() > 0) {
                e.radialPartCounts = new int[c.length()];
                for (int i = 0; i < c.length(); i++) e.radialPartCounts[i] = Math.max(1, c.optInt(i, 1));
            }
            e.radialAngle = (float) rad.optDouble("angle", 0);
            e.radialHidden = rad.optInt("hidden", 0);
            if (rad.optJSONObject("buttonsLook") != null) e.sectorLook = look(rad.optJSONObject("buttonsLook"));
            e.radialDistance = (float) rad.optDouble("distance", 1);
        }
        JSONObject d = o.optJSONObject("drawer");
        if (d != null) {
            e.drawerSide = Math.max(0, Arrays.asList(SIDES).indexOf(d.optString("side", "left")));
            String lay = map(LAYOUTS, d.optString("layout", "column"), 1);
            e.drawerLayout = lay != null ? lay : "VERTICAL";
            e.gridColumns = Math.max(1, d.optInt("columns", 3));
            e.gridRows = Math.max(1, d.optInt("rows", 3));
            e.gridByRows = d.optBoolean("byRows", false);
            e.autoClose = d.optBoolean("autoClose", false);
            e.handleAt = (float) Math.max(-1, Math.min(1, d.optDouble("handle", 0)));
        }
        JSONObject m = o.optJSONObject("menu");
        if (m != null) {
            e.trigger = m.optString("open", "tap").toUpperCase(Locale.ROOT);
            e.autoClose = m.optBoolean("autoClose", true);
            e.rootAsButton = m.optBoolean("rootKey", false);
            e.nodes.clear();
            e.nodes.addAll(nodes(m.optJSONArray("buttons"), null));
        }
        JSONObject lk = o.optJSONObject("look");
        if (lk != null) e.look = look(lk);
        JSONObject items = o.optJSONObject("items");
        if (items != null) {
            JSONArray more = items.optJSONArray("moreKeys"), icons = items.optJSONArray("icons");
            if (more != null) {
                e.itemMore = new String[more.length()][];
                for (int i = 0; i < more.length(); i++) {
                    JSONArray mk = more.optJSONArray(i);
                    if (mk == null || mk.length() == 0) continue;
                    e.itemMore[i] = new String[mk.length()];
                    for (int k = 0; k < mk.length(); k++) e.itemMore[i][k] = mk.optString(k, PadBinding.NONE);
                }
            }
            if (icons != null) {
                e.itemIcons = new int[icons.length()];
                for (int i = 0; i < icons.length(); i++) e.itemIcons[i] = icons.optInt(i, 0);
            }
        }
        e.shape = e.look.shape();
        return e;
    }

    private static List<PadProfile.Node> nodes(JSONArray a, PadProfile.Node parent) {
        List<PadProfile.Node> l = new java.util.ArrayList<>();
        if (a == null) return l;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            PadProfile.Node n = new PadProfile.Node();
            n.parent = parent;
            n.face = PadProfile.Element.menuButton(PadBinding.NONE);
            JSONArray keys = o.optJSONArray("keys");
            if (keys != null) {  // 0.253 on: keys, label and look as a button's
                String[] b = new String[Math.max(4, keys.length())];
                Arrays.fill(b, PadBinding.NONE);
                for (int k = 0; k < keys.length(); k++) b[k] = keys.optString(k, PadBinding.NONE);
                n.face.bindings = b;
            } else n.face.bindings[0] = o.optString("key", PadBinding.NONE);  // 0.249-0.252: one key, its text and icon
            readLabel(o.optJSONObject("label"), n.face);
            if (o.has("text")) n.face.text = o.optString("text", "");
            if (o.has("icon")) n.face.iconId = o.optInt("icon", 0);
            JSONObject lk = o.optJSONObject("look");
            if (lk != null) n.face.look = look(lk);
            else switch (o.optString("shape", "circle")) {  // 0.249-0.252: a shape of four
                case "square": n.face.look.rest.corner = n.face.look.pressed.corner = 0.3f; break;
                case "rect": n.face.look.rest.corner = n.face.look.pressed.corner = 0; n.face.look.rest.aspect = n.face.look.pressed.aspect = 1.556f; break;
                case "round_rect": n.face.look.rest.aspect = n.face.look.pressed.aspect = 1.556f; break;
                default: break;
            }
            JSONArray at = o.optJSONArray("at");
            if (at != null) {
                n.dx = (float) at.optDouble(0, 0);
                n.dy = (float) at.optDouble(1, 0);
            }
            n.size = Math.max(1f, Math.min(8f, (float) o.optDouble("size", 2.5)));
            n.hideOnPath = o.optBoolean("hideOnPath", false);
            n.children.addAll(nodes(o.optJSONArray("buttons"), n));
            l.add(n);
        }
        return l;
    }

    private static PadProfile.Look look(JSONObject o) {
        PadProfile.Look l = new PadProfile.Look();
        l.base = (float) o.optDouble("base", 3);
        l.morphMs = o.optInt("transitionMs", 180);
        l.rest = state(o.optJSONObject("rest"), new PadProfile.Layer());
        l.pressed = state(o.optJSONObject("pressed"), new PadProfile.Layer());
        JSONObject bg = o.optJSONObject("background");
        l.bgRest = state(bg != null ? bg.optJSONObject("rest") : null, PadProfile.Look.background());
        l.bgPressed = state(bg != null ? bg.optJSONObject("pressed") : null, PadProfile.Look.background());
        return l;
    }

    /** A state over the defaults y: a part absent in the file is off (no line, no neon, no effect). */
    private static PadProfile.Layer state(JSONObject o, PadProfile.Layer y) {
        if (o == null) return y;
        y.corner = (float) o.optDouble("corner", y.corner);
        y.rotation = (float) o.optDouble("rotation", 0);
        y.aspect = Math.max(0.25f, Math.min(4f, (float) o.optDouble("aspect", 1)));
        y.scale = (float) o.optDouble("size", y.scale);
        JSONObject f = o.optJSONObject("fill");
        if (f != null) {
            if (f.has("center")) {
                y.fillGrad = true;
                int c1 = color(f.optString("center"), 0xFFFFFFFF), c2 = color(f.optString("edge"), 0x00FFFFFF);
                y.color = c1 & 0xFFFFFF;
                y.alpha = alphaOf(c1);
                y.color2 = c2 & 0xFFFFFF;
                y.alpha2 = alphaOf(c2);
                y.gradIn = (float) f.optDouble("centerReach", 0);
                y.gradOut = (float) f.optDouble("edgeReach", 0);
            } else {
                int c = color(f.optString("color"), 0x00FFFFFF);
                y.fillGrad = false;
                y.color = c & 0xFFFFFF;
                y.alpha = alphaOf(c);
            }
        }
        JSONObject ln = o.optJSONObject("line");
        y.line = ln != null;
        if (ln != null) {
            String c = ln.optString("color", "style");
            if (c.equals("style")) y.lineColor = -1;
            else {
                int v = color(c, 0xFFFFFFFF);
                y.lineColor = v & 0xFFFFFF;
                y.lineAlpha = alphaOf(v);
            }
        }
        JSONObject ne = o.optJSONObject("neon");
        y.neon = ne != null;
        if (ne != null) {
            y.neonColor = color(ne.optString("color"), 0xFF00E5FF) & 0xFFFFFF;
            y.neonSize = (float) ne.optDouble("size", 0.5);
            y.neonOver = ne.optBoolean("over", false);
        }
        JSONObject fx = o.optJSONObject("effect");
        String type = fx != null ? map(FX, fx.optString("type"), 1) : null;
        y.fx = type != null ? type : "NONE";
        if (fx != null) {
            y.fxStrength = (float) fx.optDouble("strength", 0.5);
            y.fxSize = (float) Math.max(0, Math.min(1, fx.optDouble("size", 0.4)));
            y.fxColor = color(fx.optString("color"), 0xFFFF9F1C) & 0xFFFFFF;
        }
        y.press = 0;
        y.morph = -1;
        y.neonPress = false;
        return y;
    }
}
