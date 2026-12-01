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
    static final String[] DRAWER_LAYOUTS = {"VERTICAL", "HORIZONTAL", "GRID"};
    static final int SIDE_LEFT = 0, SIDE_RIGHT = 1, SIDE_TOP = 2, SIDE_BOTTOM = 3;

    /**
     * A button of an own menu (CUSTOM_MENU): it flies out of its parent (the root button or another node) to dx, dy
     * steps from the parent's centre; size = half size in steps; its own buttons fly out of it in the same way.
     */
    static final class Node {
        String binding = PadBinding.NONE, shape = "CIRCLE", text = "";
        float dx, dy, size = 2.5f;
        int iconId;
        boolean hideOnPath;
        final List<Node> children = new ArrayList<>();
        Node parent;

        static List<Node> readAll(JSONArray a, Node parent) {
            List<Node> l = new ArrayList<>();
            if (a == null) return l;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                Node n = new Node();
                n.parent = parent;
                n.binding = o.optString("binding", PadBinding.NONE);
                n.dx = (float) o.optDouble("dx", 0);
                n.dy = (float) o.optDouble("dy", 0);
                n.size = Math.max(1f, Math.min(8f, (float) o.optDouble("size", 2.5)));
                n.shape = o.optString("shape", "CIRCLE");
                n.text = o.optString("text", "");
                n.iconId = o.optInt("iconId", 0);
                n.hideOnPath = o.optBoolean("hideOnPath", false);
                n.children.addAll(readAll(o.optJSONArray("nodes"), n));
                l.add(n);
            }
            return l;
        }

        static JSONArray jsonAll(List<Node> l) throws org.json.JSONException {
            JSONArray a = new JSONArray();
            for (Node n : l) {
                JSONObject o = new JSONObject();
                o.put("binding", n.binding);
                o.put("dx", (double) n.dx);
                o.put("dy", (double) n.dy);
                o.put("size", (double) n.size);
                o.put("shape", n.shape);
                if (!n.text.isEmpty()) o.put("text", n.text);
                if (n.iconId != 0) o.put("iconId", n.iconId);
                if (n.hideOnPath) o.put("hideOnPath", true);
                if (!n.children.isEmpty()) o.put("nodes", jsonAll(n.children));
                a.put(o);
            }
            return a;
        }
    }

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

    static final String[] FX = {"NONE", "BLOOM", "GRADIENT_L", "GRADIENT_R"};


    /**
     * A layer of a button's look. Layer 0 is the button itself; layers 1, 2 … are copies under it (1 nearest). Each has
     * its own form (corners, turn, aspect, size), fill and line, neon, effect and an idle animation. A layer may turn
     * into another one while the button is pressed (morph: its form, colours and glow flow into the other's); the other
     * one is then only that pressed look, not drawn by itself.
     */
    static final class Layer {
        // the form
        float corner = 0.25f, rotation, aspect = 1f, scale = 1f;  // corner 0..1 (1: round ends); aspect = width / height
        // fill and line
        int color = 0xFFFFFF;
        float alpha;  // the fill's alpha, 0 = none
        // the fill as a gradient round the centre: color (with alpha) to color2 (with alpha2) and back
        boolean fillGrad;
        int color2 = 0xFFFFFF;
        float alpha2;
        float gradIn, gradOut;  // the centre colour solid out to gradIn, the edge colour solid in from 1 - gradOut (0..1)
        boolean line = true;
        int lineColor = -1;  // -1: the profile style's outline colour and alpha
        float lineAlpha = 1f;
        // the line as a gradient round the shape (0.237-0.239; no longer drawn, kept in the file)
        boolean lineGrad;
        int lineColor2 = 0xFFFFFF;
        float lineAlpha2;
        // pressed: size times (1 + press), -1..1 (below 0 shrinks, above grows); or a morph into layer morph (-1: none)
        float press;
        // pressed (no morph): the shape filled with this colour as the press goes (alpha 0: no fill)
        int pressColor = 0xFFFFFF;
        float pressAlpha = 1f;
        int morph = -1;
        // glow and effect
        boolean neon, neonPress = true, neonOver;  // neonPress: only while pressed; neonOver: over the shape (else under)
        int neonColor = 0x00E5FF;
        float neonSize = 0.5f;  // 0..1
        String fx = "NONE";
        float fxStrength = 0.5f;  // 0..1
        int fxColor = 0xFF9F1C;  // the gradient's second colour, the bloom's colour
        // the idle animation: NONE, PULSE, BREATHE, SPIN, FLICKER, WAVE
        String anim = "NONE";
        float animSpeed = 0.5f, animAmount = 0.5f;  // speed in turns a second (0.05..3), amount 0..1

        /** A copy under the button, as layers were made before 0.222. */
        static Layer copy() {
            Layer l = new Layer();
            l.scale = 1.12f;
            l.press = -0.15f;
            l.alpha = 0.5f;
            l.line = false;
            l.pressAlpha = 0;
            return l;
        }

        Layer load(JSONObject o) {
            if (o == null) return this;
            corner = (float) o.optDouble("corner", corner);
            rotation = (float) o.optDouble("rotation", rotation);
            aspect = Math.max(0.25f, Math.min(4f, (float) o.optDouble("aspect", aspect)));
            scale = (float) o.optDouble("scale", scale);
            color = o.optInt("color", color) & 0xFFFFFF;
            alpha = (float) o.optDouble("alpha", alpha);
            fillGrad = o.optBoolean("fillGrad", fillGrad);
            color2 = o.optInt("color2", color2) & 0xFFFFFF;
            alpha2 = (float) o.optDouble("alpha2", alpha2);
            gradIn = (float) o.optDouble("gradIn", gradIn);
            gradOut = (float) o.optDouble("gradOut", gradOut);
            line = o.optBoolean("line", line);
            lineColor = o.has("lineColor") ? o.optInt("lineColor", -1) : lineColor;
            lineAlpha = (float) o.optDouble("lineAlpha", lineAlpha);
            lineGrad = o.optBoolean("lineGrad", lineGrad);
            lineColor2 = o.optInt("lineColor2", lineColor2) & 0xFFFFFF;
            lineAlpha2 = (float) o.optDouble("lineAlpha2", lineAlpha2);
            press = Math.max(-1f, Math.min(1f, (float) o.optDouble("press", press)));
            morph = o.optInt("morph", -1);
            pressColor = o.optInt("pressColor", pressColor) & 0xFFFFFF;
            pressAlpha = (float) o.optDouble("pressAlpha", pressAlpha);
            neon = o.optBoolean("neon", false);
            neonPress = o.optBoolean("neonPress", true);
            neonOver = o.optBoolean("neonOver", false);
            neonColor = o.optInt("neonColor", 0x00E5FF) & 0xFFFFFF;
            neonSize = (float) o.optDouble("neonSize", 0.5);
            fx = o.optString("fx", "NONE");
            fxStrength = (float) o.optDouble("fxStrength", 0.5);
            fxColor = o.optInt("fxColor", 0xFF9F1C) & 0xFFFFFF;
            anim = o.optString("anim", "NONE");
            animSpeed = (float) o.optDouble("animSpeed", 0.5);
            animAmount = (float) o.optDouble("animAmount", 0.5);
            return this;
        }

        JSONObject json() throws org.json.JSONException {
            JSONObject o = new JSONObject();
            o.put("corner", (double) corner);
            o.put("rotation", (double) rotation);
            o.put("aspect", (double) aspect);
            o.put("scale", (double) scale);
            o.put("color", color);
            o.put("alpha", (double) alpha);
            o.put("fillGrad", fillGrad);
            o.put("color2", color2);
            o.put("alpha2", (double) alpha2);
            o.put("gradIn", (double) gradIn);
            o.put("gradOut", (double) gradOut);
            o.put("line", line);
            o.put("lineColor", lineColor);
            o.put("lineAlpha", (double) lineAlpha);
            o.put("lineGrad", lineGrad);
            o.put("lineColor2", lineColor2);
            o.put("lineAlpha2", (double) lineAlpha2);
            o.put("press", (double) press);
            o.put("morph", morph);
            o.put("pressColor", pressColor);
            o.put("pressAlpha", (double) pressAlpha);
            o.put("neon", neon);
            o.put("neonPress", neonPress);
            o.put("neonOver", neonOver);
            o.put("neonColor", neonColor);
            o.put("neonSize", (double) neonSize);
            o.put("fx", fx);
            o.put("fxStrength", (double) fxStrength);
            o.put("fxColor", fxColor);
            o.put("anim", anim);
            o.put("animSpeed", (double) animSpeed);
            o.put("animAmount", (double) animAmount);
            return o;
        }
    }

    /**
     * FNative's own look of a button (JSON "look"; Factory skips it): two states, "До нажатия" (rest) and "При нажатии"
     * (pressed), set alike (form, fill, line, neon, effect); a press flows smoothly from one into the other in morphMs.
     * Older looks (0.219-0.231: a form, copies under the button, a press size or colour, a morph into another layer) are
     * read into the two states: what changed on a press becomes the pressed state; extra copies are dropped.
     */
    static final class Look {
        float base = 3f;  // half size in steps for scale 1 (the old shapes: 3, 2.5, about 2.83)
        int morphMs = 180;  // how long the flow between the states takes
        Layer rest = new Layer(), pressed = pressedOf(rest);
        // the background shape behind the button, in both states (unseen until it gets a fill, a line or a glow)
        Layer bgRest = background(), bgPressed = background();

        static Layer background() {
            Layer b = new Layer();
            b.scale = 1.15f;
            b.alpha = 0;
            b.line = false;
            b.pressAlpha = 0;
            return b;
        }

        /** The pressed state as a press used to look: the rest one filled with its press colour, its press size. */
        static Layer pressedOf(Layer r) {
            Layer p = cloneOf(r);
            p.scale = r.scale * (1 + r.press);
            if (r.pressAlpha > 0) {
                p.color = r.pressColor;
                p.alpha = r.pressAlpha;
            }
            p.neon = r.neon;
            return p;
        }

        static Layer cloneOf(Layer r) {
            try {
                return new Layer().load(r.json());
            } catch (org.json.JSONException e) {
                throw new IllegalStateException(e);
            }
        }

        static Look fromShape(String shape) {
            Look l = new Look();
            Layer t = l.rest;
            switch (shape) {
                case "RECT": t.aspect = 2f; t.corner = 0; l.base = (float) Math.sqrt(8); break;
                case "ROUND_RECT": t.aspect = 2f; t.corner = 1f; l.base = (float) Math.sqrt(8); break;
                case "SQUARE": t.corner = 0.3f; l.base = 2.5f; break;
                default: t.corner = 1f; break;  // CIRCLE: a square rounded all the way
            }
            l.pressed = pressedOf(t);
            return l;
        }

        static Look read(JSONObject o, String shape) {
            if (o == null) return fromShape(shape);
            Look l = new Look();
            l.base = (float) o.optDouble("base", 3);
            l.morphMs = o.optInt("morphMs", 180);
            JSONArray states = o.optJSONArray("states");
            if (states != null && states.length() == 2) {  // 0.232 on
                l.rest = new Layer().load(states.optJSONObject(0));
                l.pressed = new Layer().load(states.optJSONObject(1));
                JSONArray bg = o.optJSONArray("bgStates");  // 0.234 on
                if (bg != null && bg.length() == 2) {
                    l.bgRest = background().load(bg.optJSONObject(0));
                    l.bgPressed = background().load(bg.optJSONObject(1));
                }
                return l;
            }
            List<Layer> layers = new ArrayList<>();
            JSONArray all = o.optJSONArray("all");
            if (all != null && all.length() > 0) {  // 0.222-0.231
                for (int i = 0; i < all.length(); i++) {
                    JSONObject y = all.optJSONObject(i);
                    Layer n = i > 0 ? Layer.copy() : new Layer();  // copies: a copy's defaults (no press fill before 0.229)
                    layers.add(n.load(y));
                }
            } else {  // 0.219-0.221: the form on the look, "top" the button's glow
                Layer t = new Layer().load(o.optJSONObject("top"));
                t.corner = o.optString("form", "SQUARE").equals("CIRCLE") ? 1f : (float) o.optDouble("corner", 0.25);
                t.rotation = (float) o.optDouble("rotation", 0);
                t.aspect = Math.max(0.25f, Math.min(4f, (float) o.optDouble("aspect", 1)));
                t.scale = 1f;
                t.press = 0;
                t.alpha = 0;
                t.line = true;
                t.lineColor = -1;
                t.morph = -1;
                layers.add(t);
                JSONArray ls = o.optJSONArray("layers");  // 0.221: copies under the button, with its form
                List<JSONObject> copies = new ArrayList<>();
                if (ls != null) for (int i = 0; i < ls.length(); i++) copies.add(ls.optJSONObject(i));
                else if (o.optBoolean("under", false)) {  // 0.219-0.220: one under-copy
                    try {
                        JSONObject u = new JSONObject(o.optJSONObject("bottom") != null ? o.optJSONObject("bottom").toString() : "{}");
                        u.put("scale", o.optDouble("underScale", 1.12));
                        u.put("press", o.optDouble("underPress", 0.85) - 1);
                        u.put("alpha", o.optDouble("underAlpha", 0.5));
                        u.put("color", o.optInt("underColor", 0xFFFFFF));
                        copies.add(u);
                    } catch (org.json.JSONException ignored) {
                        // numbers only: no error
                    }
                }
                for (JSONObject c : copies) {
                    Layer y = Layer.copy();
                    y.corner = t.corner;
                    y.rotation = t.rotation;
                    y.aspect = t.aspect;
                    layers.add(y.load(c));
                }
            }
            Layer r = layers.get(0);
            Layer p = r.morph >= 1 && r.morph < layers.size() ? cloneOf(layers.get(r.morph)) : pressedOf(r);
            for (int i = 1; i < layers.size(); i++) {  // the first copy under the button (not its morph target): the background
                if (i == r.morph) continue;
                Layer b = layers.get(i);
                Layer bp = pressedOf(b);
                if (b.neon && b.neonPress) b.neon = false;
                b.morph = -1;
                bp.morph = -1;
                l.bgRest = b;
                l.bgPressed = bp;
                break;
            }
            if (r.neon && r.neonPress) r.neon = false;  // a neon "only while pressed": off at rest, on when pressed
            r.morph = -1;
            p.morph = -1;
            l.rest = r;
            l.pressed = p;
            return l;
        }

        JSONObject json() throws org.json.JSONException {
            JSONObject o = new JSONObject();
            o.put("base", (double) base);
            o.put("morphMs", morphMs);
            JSONArray st = new JSONArray();
            st.put(rest.json());
            st.put(pressed.json());
            o.put("states", st);
            JSONArray bg = new JSONArray();
            bg.put(bgRest.json());
            bg.put(bgPressed.json());
            o.put("bgStates", bg);
            return o;
        }

        /** The nearest of Factory's four shapes (written as "shape" too, for Factory). */
        String shape() {
            if (Math.abs(rest.aspect - 1) < 0.2f) return rest.corner > 0.9f ? "CIRCLE" : "SQUARE";
            return rest.corner > 0.7f ? "ROUND_RECT" : "RECT";
        }
    }

    static final class Element {
        String type = "BUTTON", shape = "CIRCLE", text = "";
        String[] bindings = {PadBinding.NONE, PadBinding.NONE, PadBinding.NONE, PadBinding.NONE};
        float x = 0.5f, y = 0.5f, scale = 1f, opacity = 1f, iconScale = 1f;
        float iconTint = 1f;  // with the icon filter on: 0 the original picture … 1 all in the text colour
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
        // the side drawer
        int drawerSide = SIDE_LEFT, gridColumns = 3, gridRows = 3;
        String drawerLayout = "VERTICAL";
        boolean gridByRows, autoClose;
        /** The look of a button and of an own menu's root (null until read or made). */
        Look look = new Look();
        // the own menu: the root's buttons (a tree)
        final List<Node> nodes = new ArrayList<>();
        boolean rootAsButton;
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
                case "SIDE_DRAWER":
                    e.bindings = new String[] {"KEY_1", "KEY_2", "KEY_3", "KEY_4"};
                    e.shape = "SQUARE";
                    e.x = 0;
                    break;
                case "CUSTOM_MENU": {
                    e.bindings = new String[] {PadBinding.NONE};
                    e.text = "☰";
                    e.autoClose = true;
                    String[] keys = {"KEY_T", "KEY_P", "KEY_L"};
                    for (int i = 0; i < keys.length; i++) {
                        Node n = new Node();
                        n.binding = keys[i];
                        n.dx = (i - 1) * 6;
                        n.dy = 7;
                        e.nodes.add(n);
                    }
                    break;
                }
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
            e.look = Look.read(o.optJSONObject("look"), e.shape);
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
            e.iconTint = (float) o.optDouble("iconTint", 1);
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
            e.drawerSide = o.optInt("drawerSide", SIDE_LEFT);
            e.drawerLayout = o.optString("drawerLayout", "VERTICAL");
            e.gridColumns = Math.max(1, o.optInt("gridColumns", 3));
            e.gridRows = Math.max(1, o.optInt("gridRows", 3));
            e.gridByRows = o.optBoolean("gridByRows", false);
            e.autoClose = o.optBoolean("drawerAutoClose", e.type.equals("CUSTOM_MENU"));
            e.nodes.addAll(Node.readAll(o.optJSONArray("nodes"), null));
            e.rootAsButton = o.optBoolean("rootAsButton", false);
            return e;
        }

        JSONObject json() throws org.json.JSONException {
            JSONObject o = new JSONObject(extra.toString());
            o.put("type", type);
            if (type.equals("BUTTON") || type.equals("CUSTOM_MENU")) {
                o.put("look", look.json());
                shape = look.shape();
            }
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
            if (iconTint != 1f) o.put("iconTint", (double) iconTint);
            else o.remove("iconTint");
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
            if (type.equals("SIDE_DRAWER")) {
                o.put("drawerSide", drawerSide);
                o.put("drawerLayout", drawerLayout);
                o.put("gridColumns", gridColumns);
                o.put("gridRows", gridRows);
                o.put("gridByRows", gridByRows);
            }
            if (type.equals("SIDE_DRAWER") || type.equals("CUSTOM_MENU")) o.put("drawerAutoClose", autoClose);
            if (type.equals("CUSTOM_MENU")) {
                o.put("nodes", Node.jsonAll(nodes));
                o.put("rootAsButton", rootAsButton);
            }
            return o;
        }

        /** The drawer's {columns, rows}: one is the setting, the other follows from the button count. */
        int[] grid() {
            int n = Math.max(1, bindings.length);
            switch (drawerLayout) {
                case "HORIZONTAL": return new int[] {n, 1};
                case "GRID":
                    if (gridByRows) {
                        int r = Math.max(1, Math.min(gridRows, n)), c = (n + r - 1) / r;
                        return new int[] {c, (n + c - 1) / c};
                    } else {
                        int c = Math.max(1, Math.min(gridColumns, n));
                        return new int[] {c, (n + c - 1) / c};
                    }
                default: return new int[] {1, n};
            }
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

    /** A profile file: FNative's .fnp (PadFormat), or Factory's .icp (as it was read before 0.249). */
    static PadProfile parse(String text) throws org.json.JSONException {
        JSONObject o = new JSONObject(text);
        if (PadFormat.is(o)) return PadFormat.read(o);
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

    /** The profile as FNative's file (.fnp, PadFormat). */
    String json() throws org.json.JSONException {
        return PadFormat.write(this);
    }

    /** The profile as Factory's .icp (for Factory; the app writes .fnp). */
    String icpJson() throws org.json.JSONException {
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

    // ---- the files: Download/FactorioNative/profiles/*.fnp (older *.icp are turned into .fnp, kept in profiles/old);
    //      the bundled ones come from assets pads/profiles

    static final String EXT = ".fnp";

    /** The .fnp name of a file name (an .icp one keeps its base). */
    static String fnpName(String file) {
        return file.endsWith(".icp") ? file.substring(0, file.length() - 4) + EXT : file;
    }

    static File dir() {
        return Dirs.work("profiles");
    }

    /** Writes the profile (whole, through a temporary file: a cut write leaves the old one). */
    void save() throws Exception {
        File d = dir();
        if (!d.isDirectory() && !d.mkdirs()) throw new java.io.IOException("no folder " + d);
        file = fnpName(file);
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
            // bundled in 0.216-0.220, gone since 0.221 (the user kept one profile): removed unless the player saved them
            for (String n : RETIRED) {
                File f = new File(d, n);
                try {
                    if (f.isFile() && !parse(read(f)).userModified && !f.delete()) f.deleteOnExit();
                } catch (Exception broken) {
                    // a broken file of the player's: left as it is
                }
            }
            convertOld(d);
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

    private static final String[] RETIRED = {"controls-2.icp", "controls-3.icp", "controls-4.icp", "controls-5.icp"};

    /**
     * Every .icp in the folder written again as .fnp (same base name, unless that exists already), the .icp moved into
     * profiles/old: nothing is lost, the app reads .fnp from then on.
     */
    static void convertOld(File d) {
        File[] old = d.listFiles((dd, n) -> n.endsWith(".icp"));
        if (old == null) return;
        File keep = new File(d, "old");
        for (File f : old) {
            try {
                PadProfile p = parse(read(f));
                p.file = fnpName(f.getName());
                if (!new File(d, p.file).exists()) p.save();
                if (!keep.isDirectory() && !keep.mkdirs()) continue;
                File to = new File(keep, f.getName());
                if (to.exists() && !to.delete()) continue;
                if (!f.renameTo(to)) to.delete();
            } catch (Exception broken) {
                // a broken file is left where it is
            }
        }
    }

    static String read(File f) throws java.io.IOException {
        return new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8");
    }

    /** All profiles in the folder, by name; files that do not parse are left out. */
    static List<PadProfile> list() {
        List<PadProfile> l = new ArrayList<>();
        File[] fs = dir().listFiles((dd, n) -> n.endsWith(EXT) || n.endsWith(".icp"));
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
        for (PadProfile p : l) if (p.file.equals(file) || p.file.equals(fnpName(file))) return p;
        if (!l.isEmpty()) return l.get(0);
        PadProfile p = new PadProfile();
        p.file = "profile-1" + EXT;
        return p;
    }

    /** A free file name for a new profile. */
    static String freeFile() {
        for (int i = 1; ; i++) {
            File f = new File(dir(), "profile-" + i + EXT);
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
