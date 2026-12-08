package com.factorynative;

/**
 * The game's look for the profile elements (the bundled "Factorio" profile, every new element of the profile editor,
 * "Стиль Factorio" for a whole profile): a grey button with the game's edge (light top, shade at the sides and the
 * bottom: the BEVEL effect), a dark line, a dark slot round it, orange pressed in while pressed, dark labels. Only the colours, lines
 * and effects change; the forms (corner, aspect, turn, sizes) stay the element's.
 */
final class FactorioPad {
    private FactorioPad() {}

    // the game's button (gui-new.png): grey 0x8E8E8E with its edge (BEVEL), pressed orange 0xF0BE63 pressed in (INSET)
    static final int GREY = 0x8E8E8E, ORANGE = 0xF0BE63;
    static final int EDGE = 0x161616, EDGE_PRESSED = 0x3B2A10, SLOT = 0x242324, LABEL = 0x1E1E1E;

    /** A face with the game's edge: grey and raised at rest, orange and pressed in. */
    static void face(PadProfile.Layer l, boolean pressed, float alpha) {
        l.fillGrad = false;
        l.color = pressed ? ORANGE : GREY;
        l.alpha = alpha;
        l.fx = pressed ? "INSET" : "BEVEL";
        l.fxStrength = 0.7f;
        l.fxSize = 0.2f;  // thinner than the default, as the game's (the user: 20 %)
        l.line = true;
        l.lineColor = pressed ? EDGE_PRESSED : EDGE;
        l.lineAlpha = 1f;
        l.lineGrad = false;
        l.neon = false;
        l.pressAlpha = 0;
        l.morph = -1;
        l.anim = "NONE";
    }

    /** The dark slot round a button (or a panel, a ring): no line, no effect. */
    static void slot(PadProfile.Layer l, float alpha, boolean line) {
        l.fillGrad = false;
        l.color = SLOT;
        l.alpha = alpha;
        l.fx = "NONE";
        l.line = line;
        l.lineColor = EDGE;
        l.lineAlpha = 0.8f;
        l.lineGrad = false;
        l.neon = false;
        l.pressAlpha = 0;
        l.morph = -1;
        l.anim = "NONE";
    }

    /** A button's look: the face in both states, the slot behind. */
    static void button(PadProfile.Look l) {
        face(l.rest, false, 1f);
        face(l.pressed, true, 1f);
        slot(l.bgRest, 0.85f, false);
        slot(l.bgPressed, 0.85f, false);
        l.morphMs = 120;
    }

    /** The element in the game's look (its kind's parts: an own menu's buttons, a radial menu's ring too). */
    static void style(PadProfile.Element e) {
        switch (e.type) {
            case "STICK":  // the knob a little see-through over the world, the ring a dark see-through slot
                face(e.look.rest, false, 0.85f);
                face(e.look.pressed, true, 0.9f);
                slot(e.look.bgRest, 0.3f, true);
                slot(e.look.bgPressed, 0.4f, true);
                break;
            case "SIDE_DRAWER":  // its buttons the face, its panel the slot with an edge
                button(e.look);
                slot(e.look.bgRest, 0.9f, true);
                slot(e.look.bgPressed, 0.9f, true);
                break;
            case "RADIAL_MENU":
                button(e.look);
                if (e.sectorLook == null) {  // the ring's buttons in the look too: rounded sectors
                    e.sectorLook = new PadProfile.Look();
                    e.sectorLook.rest.corner = e.sectorLook.pressed.corner = 0.3f;
                }
                button(e.sectorLook);
                break;
            case "CUSTOM_MENU":
                button(e.look);
                nodes(e.nodes);
                break;
            case "VEHICLE":
                return;  // seen only in the editor
            default:  // a button, a wheel, the older kinds
                button(e.look);
                break;
        }
        e.style.contentColor = LABEL;
        e.style.contentAlpha = 1f;
    }

    private static void nodes(java.util.List<PadProfile.Node> l) {
        for (PadProfile.Node n : l) {
            style(n.face);
            nodes(n.children);
        }
    }

    /** A new element of the editor: the look, and a button's form as the game's (nearly square, pushed in a little). */
    static void fresh(PadProfile.Element e) {
        if (e.type.equals("BUTTON")) {
            e.look.rest.corner = e.look.pressed.corner = 0.18f;
            e.look.bgRest.corner = e.look.bgPressed.corner = 0.2f;
            e.look.bgRest.scale = e.look.bgPressed.scale = 1.1f;
            e.look.pressed.scale = e.look.rest.scale * 0.92f;
        }
        style(e);
    }
}
