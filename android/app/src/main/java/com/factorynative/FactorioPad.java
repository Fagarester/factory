package com.factorynative;

/**
 * The profile elements' looks (only the colours, lines and effects change; the forms — corner, aspect, turn, sizes —
 * stay the element's):
 *   FACTORIO the game's button (gui-new.png): grey with its edge (BEVEL), orange pressed in (INSET) while pressed, a
 *            dark line, a dark slot round it, dark labels — the bundled "Factorio" profiles, every new element by default;
 *   ORANGE   dark see-through buttons with an orange line and orange labels, filled orange (pressed in) while pressed;
 *   GLASS    light see-through glass: a faint white fill with a gleam along the top (BEVEL), a white line, white labels;
 *            pressed, brighter with a glow (BLOOM).
 * A profile keeps its look (PadProfile.look): the editor's new elements take it; "Профиль ▾" → «Стиль» puts a whole
 * profile in one.
 */
final class FactorioPad {
    private FactorioPad() {}

    static final String[] LOOKS = {"FACTORIO", "ORANGE", "GLASS"};

    // the game's button (gui-new.png): grey 0x8E8E8E with its edge (BEVEL), pressed orange 0xF0BE63 pressed in (INSET)
    static final int GREY = 0x8E8E8E, ORANGE = 0xF0BE63;
    static final int EDGE = 0x161616, EDGE_PRESSED = 0x3B2A10, SLOT = 0x242324, LABEL = 0x1E1E1E;
    // the orange look: the game's orange (the tutorial's ring, the chosen tab)
    static final int AMBER = 0xF29A1F, AMBER_LIGHT = 0xFFD27F, DARK_BODY = 0x231A10, AMBER_LABEL = 0xFFB54A;

    private static void plain(PadProfile.Layer l) {
        l.fillGrad = false;
        l.lineGrad = false;
        l.neon = false;
        l.pressAlpha = 0;
        l.morph = -1;
        l.anim = "NONE";
    }

    /** A face in the look; pressed: its pressed state; alpha: how see-through (a stick's knob over the world). */
    static void face(String look, PadProfile.Layer l, boolean pressed, float alpha) {
        plain(l);
        l.line = true;
        l.lineAlpha = 1f;
        switch (look) {
            case "ORANGE":
                l.color = pressed ? AMBER : DARK_BODY;
                l.alpha = pressed ? alpha : alpha * 0.72f;
                l.fx = pressed ? "INSET" : "BEVEL";
                l.fxStrength = pressed ? 0.6f : 0.45f;
                l.fxSize = 0.2f;
                l.lineColor = pressed ? AMBER_LIGHT : AMBER;
                break;
            case "GLASS":
                l.color = 0xFFFFFF;
                l.alpha = (pressed ? 0.34f : 0.14f) * alpha;
                l.fx = pressed ? "BLOOM" : "BEVEL";
                l.fxStrength = pressed ? 0.45f : 0.5f;
                l.fxSize = 0.25f;
                l.fxColor = 0xFFFFFF;
                l.lineColor = 0xFFFFFF;
                l.lineAlpha = pressed ? 0.9f : 0.55f;
                break;
            default:
                l.color = pressed ? ORANGE : GREY;
                l.alpha = alpha;
                l.fx = pressed ? "INSET" : "BEVEL";
                l.fxStrength = 0.7f;
                l.fxSize = 0.2f;  // thinner than the default, as the game's (the user: 20 %)
                l.lineColor = pressed ? EDGE_PRESSED : EDGE;
                break;
        }
    }

    /** What is behind a button (its slot), a drawer's panel or a stick's ring; strong: how much of it shows (0..1). */
    static void slot(String look, PadProfile.Layer l, float strong, boolean line) {
        plain(l);
        l.fx = "NONE";
        l.line = line;
        l.lineAlpha = 0.8f;
        switch (look) {
            case "ORANGE":
                l.color = 0x000000;
                l.alpha = strong * 0.45f;
                l.lineColor = AMBER;
                l.lineAlpha = 0.6f;
                break;
            case "GLASS":  // no slot under a glass button; a ring or a panel only a breath of white
                l.color = 0xFFFFFF;
                l.alpha = line ? strong * 0.12f : 0f;
                l.lineColor = 0xFFFFFF;
                l.lineAlpha = 0.4f;
                break;
            default:
                l.color = SLOT;
                l.alpha = strong;
                l.lineColor = EDGE;
                break;
        }
    }

    /** A button's look: the face in both states, the slot behind (of the face's form). */
    static void button(String look, PadProfile.Look l) {
        face(look, l.rest, false, 1f);
        face(look, l.pressed, true, 1f);
        slot(look, l.bgRest, 0.85f, false);
        slot(look, l.bgPressed, 0.85f, false);
        l.morphMs = 120;
        followForm(l);
    }

    /**
     * The slot behind a button of the button's own form: its corner, aspect and turn (a round button on a round slot,
     * a wide one on a wide one; 0.367 had square slots under round buttons). Its size stays a little bigger.
     */
    static void followForm(PadProfile.Look l) {
        for (PadProfile.Layer b : new PadProfile.Layer[] {l.bgRest, l.bgPressed}) {
            b.corner = l.rest.corner;
            b.aspect = l.rest.aspect;
            b.rotation = l.rest.rotation;
        }
    }

    /** Every button-like look of the element (an own menu's buttons, the radial ring too) with slots of its form. */
    static void followForms(PadProfile.Element e) {
        if (e.type.equals("STICK") || e.type.equals("SIDE_DRAWER") || e.type.equals("VEHICLE")) return;  // ring, panel
        followForm(e.look);
        if (e.sectorLook != null) followForm(e.sectorLook);
        java.util.ArrayDeque<PadProfile.Node> todo = new java.util.ArrayDeque<>(e.nodes);
        while (!todo.isEmpty()) {
            PadProfile.Node n = todo.poll();
            followForm(n.face.look);
            todo.addAll(n.children);
        }
    }

    static int label(String look) {
        switch (look) {
            case "ORANGE": return AMBER_LABEL;
            case "GLASS": return 0xFFFFFF;
            default: return LABEL;
        }
    }

    static void style(PadProfile.Element e) {
        style(e, "FACTORIO");
    }

    /** The element in the look (its kind's parts: an own menu's buttons, a radial menu's ring too). */
    static void style(PadProfile.Element e, String look) {
        switch (e.type) {
            case "STICK":  // the knob a little see-through over the world, the ring a see-through slot with an edge
                face(look, e.look.rest, false, 0.85f);
                face(look, e.look.pressed, true, 0.9f);
                slot(look, e.look.bgRest, 0.3f, true);
                slot(look, e.look.bgPressed, 0.4f, true);
                break;
            case "SIDE_DRAWER":  // its buttons the face, its panel the slot with an edge
                button(look, e.look);
                slot(look, e.look.bgRest, 0.9f, true);
                slot(look, e.look.bgPressed, 0.9f, true);
                break;
            case "RADIAL_MENU":
                button(look, e.look);
                if (e.sectorLook == null) {  // the ring's buttons in the look too: rounded sectors
                    e.sectorLook = new PadProfile.Look();
                    e.sectorLook.rest.corner = e.sectorLook.pressed.corner = 0.3f;
                }
                button(look, e.sectorLook);
                break;
            case "CUSTOM_MENU":
                button(look, e.look);
                nodes(e.nodes, look);
                break;
            case "VEHICLE":
                return;  // seen only in the editor
            default:  // a button, a wheel, the older kinds
                button(look, e.look);
                break;
        }
        e.style.contentColor = label(look);
        e.style.contentAlpha = 1f;
    }

    private static void nodes(java.util.List<PadProfile.Node> l, String look) {
        for (PadProfile.Node n : l) {
            style(n.face, look);
            nodes(n.children, look);
        }
    }

    static void fresh(PadProfile.Element e) {
        fresh(e, "FACTORIO");
    }

    /** A new element of the editor: the look, and a button's form as the game's (nearly square, pushed in a little). */
    static void fresh(PadProfile.Element e, String look) {
        if (e.type.equals("BUTTON")) {
            e.look.rest.corner = e.look.pressed.corner = 0.18f;
            e.look.bgRest.scale = e.look.bgPressed.scale = 1.1f;
            e.look.pressed.scale = e.look.rest.scale * 0.92f;
        }
        style(e, look);
    }

    /** A whole profile in the look (it keeps it for its new elements). */
    static void profile(PadProfile p, String look) {
        p.look = look;
        for (PadProfile.Element e : p.elements) style(e, look);
    }
}
