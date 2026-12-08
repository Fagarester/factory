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
 * d-pad, stick, trackpad, a row of keys, the wheel, the radial menu ...). The file is FNative's .fnp (PadFormat).
 * Places: x, y = the element's centre as a part of the screen (0..1); sizes in steps of 1 % of the screen width
 * (PadView.unit), times the element's scale.
 */
final class PadProfile {
    static final String[] TYPES = {"BUTTON", "D_PAD", "STICK", "TRACKPAD", "RANGE_BUTTON", "SCROLL_WHEEL", "RADIAL_MENU",
        "SIDE_DRAWER", "CUSTOM_MENU", "VEHICLE"};
    /** The kinds a new element can be (the d-pad, the trackpad and the row of keys of older files still work). */
    static final String[] NEW_TYPES = {"BUTTON", "STICK", "SCROLL_WHEEL", "RADIAL_MENU", "SIDE_DRAWER", "CUSTOM_MENU", "VEHICLE"};
    /** How the transport element drives a car or a tank (a train: the keys always), as the standard controls' ways. */
    static final String[] DRIVES = {"KEYS", "FINGER", "STICK"};
    /** The kinds with a look set as a button's ("Слои"). */
    static final java.util.Set<String> LOOKS = new java.util.HashSet<>(java.util.Arrays.asList("BUTTON", "CUSTOM_MENU", "STICK",
        "SCROLL_WHEEL", "SIDE_DRAWER", "RADIAL_MENU"));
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
        float dx, dy, size = 2.5f;  // size: half size in steps (the base of its look)
        boolean hideOnPath;
        /** What it does and how it looks: a button's keys, label and look (its type is BUTTON). */
        Element face = Element.menuButton(PadBinding.NONE);
        final List<Node> children = new ArrayList<>();
        Node parent;

        String binding() {
            return face.binding(0);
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

    // BEVEL / INSET: the game's button edge (gui-new.png): raised — light along the top, darker sides, a dark bottom;
    // pressed in — dark along the top and the sides (drawn over the fill, along the form)
    static final String[] FX = {"NONE", "BLOOM", "GRADIENT_L", "GRADIENT_R", "BEVEL", "INSET"};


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
        float fxSize = 0.4f;  // the edge effects' (BEVEL, INSET) width, 0..1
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
            fxSize = (float) o.optDouble("fxSize", 0.4);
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
            o.put("fxSize", (double) fxSize);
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

        /** The nearest of the four old shapes (an element's shape: a round button is round to touch). */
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
        float iconPixel;  // pixelation of the icon: 0 none … 1 coarse blocks (with the filter or without)
        float iconRotation;  // the icon's (and text's) own turn, degrees
        boolean iconBound = true;  // the icon and text turn with the button's form (its turn, its turn on a press)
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
        int radialHidden;  // the radial menu's buttons not shown (bit per binding; the others keep their places)
        /** The radial menu's buttons' one look ("Слои: кнопки"); null: the plain sectors / bubbles. */
        Look sectorLook;
        float radialAngle, radialDistance = 1f;
        // the side drawer
        int drawerSide = SIDE_LEFT, gridColumns = 3, gridRows = 3;
        float handleAt;  // the drawer's handle along its edge: -1 (left / top end of the panel) .. 0 the middle .. 1
        String drawerLayout = "VERTICAL";
        boolean gridByRows, autoClose;
        /** The look of a button and of an own menu's root (null until read or made). */
        Look look = new Look();
        // the stick: its zone (a touch there puts the stick under the finger), parts of the screen
        float zoneW = 0.4f, zoneH = 0.7f;
        boolean stickShown;  // the stick drawn at rest in its zone's middle (else only under a finger)
        boolean stickFollow;  // a gamepad stick on a leash: its centre follows the finger past the edge (else it stops)
        String drive = "KEYS";  // the transport element: DRIVES (in the game it is not seen, only in the editor)
        // a part of the transport element (null: none): "KEYS" its four keys (a train's always), "STICK" its stick —
        // ordinary elements, seen in the game only while that way drives
        String vehiclePart;
        // the own menu: the root's buttons (a tree)
        final List<Node> nodes = new ArrayList<>();
        boolean rootAsButton;

        /** A new element of the type with its defaults (as Factory's ControlElement.reset). */
        static Element of(String type) {
            Element e = new Element();
            e.type = type;
            switch (type) {
                case "D_PAD":
                    e.bindings = new String[] {"KEY_W", "KEY_D", "KEY_S", "KEY_A"};
                    break;
                case "STICK": {
                    e.bindings = new String[] {"KEY_W", "KEY_D", "KEY_S", "KEY_A"};
                    e.x = 0.2f;
                    e.y = 0.62f;
                    // the knob ("Форма") and the ring ("Фон формы"); "При нажатии" = pushed all the way
                    Look l = e.look;
                    l.rest.corner = l.pressed.corner = 1f;
                    l.rest.alpha = 0.55f;
                    l.pressed.alpha = 0.85f;
                    l.pressed.color = l.rest.color = 0xFFFFFF;
                    l.bgRest.corner = l.bgPressed.corner = 1f;
                    l.bgRest.scale = l.bgPressed.scale = 2.4f;
                    l.bgRest.line = l.bgPressed.line = true;
                    l.bgRest.lineColor = l.bgPressed.lineColor = 0xFFFFFF;
                    l.bgRest.lineAlpha = 0.6f;
                    l.bgPressed.lineAlpha = 0.9f;
                    l.bgRest.alpha = l.bgPressed.alpha = 0.08f;
                    break;
                }
                case "TRACKPAD":
                    e.bindings = new String[] {"MOUSE_MOVE_UP", "MOUSE_MOVE_RIGHT", "MOUSE_MOVE_DOWN", "MOUSE_MOVE_LEFT"};
                    break;
                case "SCROLL_WHEEL": {
                    e.bindings = new String[] {"MOUSE_SCROLL_UP", "MOUSE_SCROLL_DOWN"};
                    e.orientation = 1;
                    // a strip 5 x 16 steps, round ends; lit a little while the finger is on it
                    Look l = e.look;
                    l.base = (float) Math.sqrt(2.5 * 8);
                    l.rest.aspect = l.pressed.aspect = 2.5f / 8f;
                    l.rest.corner = l.pressed.corner = 1f;
                    l.pressed.alpha = 0.2f;
                    break;
                }
                case "RADIAL_MENU": {
                    e.bindings = new String[] {"KEY_1", "KEY_2", "KEY_3"};
                    Look l = e.look;  // its middle button: round, as it was drawn before it had a look
                    l.rest.corner = 1f;
                    l.pressed = Look.pressedOf(l.rest);
                    break;
                }
                case "BUTTON":
                    e.bindings[0] = "KEY_G";
                    break;
                case "VEHICLE":
                    e.text = "🚗";
                    e.x = 0.5f;
                    e.y = 0.15f;
                    break;
                case "SIDE_DRAWER":
                    // its buttons look as a button ("Форма"), its panel is the background ("Фон формы", none at first)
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
                        n.face = menuButton(keys[i]);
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

        /** A button of an own menu: round, its key, as a button otherwise. */
        static Element menuButton(String key) {
            Element f = of("BUTTON");
            f.bindings = new String[] {key, PadBinding.NONE, PadBinding.NONE, PadBinding.NONE};
            f.look.rest.corner = f.look.pressed.corner = 1f;
            return f;
        }

        /** The transport element's four keys (W, S, A, D): forward and back on the left, left and right on the right. */
        static List<Element> vehicleKeys() {
            String[] keys = {"KEY_W", "KEY_S", "KEY_A", "KEY_D"}, labels = {"▲", "▼", "◀", "▶"};
            float[][] at = {{0.1f, 0.55f}, {0.1f, 0.8f}, {0.76f, 0.8f}, {0.9f, 0.8f}};
            List<Element> l = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                Element b = of("BUTTON");
                b.bindings[0] = keys[i];
                b.text = labels[i];
                b.x = at[i][0];
                b.y = at[i][1];
                b.vehiclePart = "KEYS";
                l.add(b);
            }
            return l;
        }

        /** The transport element's stick: in the left part, it steers the car where it points (DriveKeys). */
        static Element vehicleStick() {
            Element s = of("STICK");
            s.vehiclePart = "STICK";
            return s;
        }

        Element copy() {
            try {
                return PadFormat.readElement(PadFormat.writeElement(this));
            } catch (org.json.JSONException e) {
                throw new IllegalStateException(e);
            }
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
        // a radial menu's or side drawer's button as a button: its keys pressed together (bindings[i], then more[i]),
        // its own icon over the picture of a slot / shortcut (0: none)
        String[][] itemMore = new String[0][];
        int[] itemIcons = new int[0];

        /** Button i's keys, pressed together (none: empty). */
        String[] itemKeys(int i) {
            java.util.List<String> l = new java.util.ArrayList<>();
            if (!binding(i).equals(PadBinding.NONE)) l.add(binding(i));
            if (i < itemMore.length && itemMore[i] != null)
                for (String k : itemMore[i]) if (k != null && !k.equals(PadBinding.NONE)) l.add(k);
            return l.toArray(new String[0]);
        }

        void setItemKeys(int i, java.util.List<String> keys) {
            if (i >= bindings.length) {
                String[] nb = java.util.Arrays.copyOf(bindings, i + 1);
                for (int k = bindings.length; k <= i; k++) nb[k] = PadBinding.NONE;
                bindings = nb;
            }
            bindings[i] = keys.isEmpty() ? PadBinding.NONE : keys.get(0);
            if (itemMore.length <= i) itemMore = java.util.Arrays.copyOf(itemMore, i + 1);
            itemMore[i] = keys.size() > 1 ? keys.subList(1, keys.size()).toArray(new String[0]) : null;
        }

        int itemIcon(int i) {
            return i < itemIcons.length ? itemIcons[i] : 0;
        }

        void setItemIcon(int i, int id) {
            if (itemIcons.length <= i) itemIcons = java.util.Arrays.copyOf(itemIcons, i + 1);
            itemIcons[i] = id;
        }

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
    /** The profile's look (FactorioPad.LOOKS): new elements of the editor take it. */
    String look = "FACTORIO";
    Style style = new Style();
    final List<Element> elements = new ArrayList<>();
    boolean userModified;
    /** The profile's file name in the profiles folder (bundled ones: the asset's name). */
    String file;

    /** A profile file (.fnp, PadFormat). */
    static PadProfile parse(String text) throws org.json.JSONException {
        JSONObject o = new JSONObject(text);
        if (!PadFormat.is(o)) throw new org.json.JSONException("not an FNative profile");
        return PadFormat.read(o);
    }

    /** The profile as its file (.fnp, PadFormat). */
    String json() throws org.json.JSONException {
        return PadFormat.write(this);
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

    // ---- the files: Download/FactorioNative/profiles/*.fnp; the bundled ones come from assets pads/profiles

    static final String EXT = ".fnp";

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
        installBundled(c, false);
        if (list().isEmpty()) installBundled(c, true);  // never none: the deleted bundled ones come back then
    }

    /** The bundled profiles the player deleted (not brought back by installBundled). */
    private static java.util.Set<String> deleted(Context c) {
        return new java.util.HashSet<>(c.getSharedPreferences("game", Context.MODE_PRIVATE)
                .getStringSet("padDeleted", java.util.Collections.emptySet()));
    }

    /** The file of a profile deleted by the player: a bundled one stays away from now on. */
    static void forget(Context c, String file) {
        java.util.Set<String> s = deleted(c);
        s.add(file);
        c.getSharedPreferences("game", Context.MODE_PRIVATE).edit().putStringSet("padDeleted", s).apply();
    }

    /** Bundled profiles no longer shipped: their unchanged copies go; the one in use becomes the default. */
    private static final String[] RETIRED = {"controls-1.fnp"};  // "control" (0.320: "Factorio" replaces it)

    private static void retire(Context c, File d) {
        for (String n : RETIRED) {
            File f = new File(d, n);
            if (!f.isFile()) continue;
            try {
                if (parse(read(f)).userModified) continue;  // the player's work stays
            } catch (Exception broken) {
                continue;
            }
            android.content.SharedPreferences prefs = c.getSharedPreferences("game", Context.MODE_PRIVATE);
            if (f.delete() && n.equals(prefs.getString("padProfile", n)))  // PadControls.chosen / choose
                prefs.edit().putString("padProfile", "controls-2" + EXT).apply();
        }
    }

    /** As installBundled, and with all: the deleted bundled ones too (none of the player's is left). */
    static void installBundled(Context c, boolean all) {
        try {
            if (dir().isDirectory()) retire(c, dir());
            String[] names = c.getAssets().list("pads/profiles");
            if (names == null) return;
            File d = dir();
            if (!d.isDirectory() && !d.mkdirs()) return;
            java.util.Set<String> gone = deleted(c);
            if (all && !gone.isEmpty()) {
                c.getSharedPreferences("game", Context.MODE_PRIVATE).edit().remove("padDeleted").apply();
                gone.clear();
            }
            for (String n : names) {
                if (gone.contains(n)) continue;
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
        File[] fs = dir().listFiles((dd, n) -> n.endsWith(EXT));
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

}
