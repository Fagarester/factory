package com.factorynative;

import java.nio.file.*;
import java.util.*;
import org.json.*;

/**
 * Host test of the profile controls' files (.fnp: PadProfile, PadFormat, PadBinding): the bundled profile and the test
 * profile (tests/pads/data: Factory's layout with a drawer, an own menu, a radial menu and a wheel) read, every binding
 * is known, a write and a read give the same file, each part of an element survives. Run: tests/pads/run.sh.
 */
public class PadTest {
    static int fails;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) fails++;
    }

    static PadProfile.Element trip(PadProfile.Element e) throws Exception {
        return PadFormat.readElement(new JSONObject(PadFormat.writeElement(e).toString()));
    }

    public static void main(String[] args) throws Exception {
        List<Path> files = new ArrayList<>();
        for (String d : args)
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(Paths.get(d), "*" + PadProfile.EXT)) {
                for (Path f : ds) files.add(f);
            }
        check(files.size() >= 2, "profiles found: " + files.size());
        for (Path f : files) {
            String text = new String(Files.readAllBytes(f), "UTF-8");
            JSONObject src = new JSONObject(text);
            check(PadFormat.is(src) && src.optInt("version") == PadFormat.VERSION, f.getFileName() + ": an .fnp of version " + PadFormat.VERSION);
            PadProfile p = PadProfile.parse(text);
            check(p.elements.size() == src.getJSONArray("elements").length(), f.getFileName() + ": " + p.name + ", " + p.elements.size() + " elements");
            boolean known = true;
            for (PadProfile.Element e : p.elements)
                for (String b : e.bindings) if (!PadBinding.known(b)) { known = false; System.out.println("     unknown " + b); }
            check(known, f.getFileName() + ": every binding known");
            for (PadProfile.Element e : p.elements)
                for (String b : e.bindings) if (b.startsWith("KEY_") && PadBinding.keyCode(b) == 0) check(false, "key code of " + b);
            PadProfile q = PadProfile.parse(p.json());
            check(q.json().equals(p.json()), f.getFileName() + ": write → read → write is the same");
        }
        boolean notFnp = false;
        try {
            PadProfile.parse("{\"name\":\"x\",\"elements\":[]}");
        } catch (JSONException e) {
            notFnp = true;
        }
        check(notFnp, "a file that is not .fnp is refused");

        // the test profile: a drawer, an own menu (with its buttons), a radial menu, a wheel, a row of keys
        PadProfile five = null;
        for (Path f : files) if (f.getFileName().toString().equals("controls-5.fnp")) five = PadProfile.parse(new String(Files.readAllBytes(f), "UTF-8"));
        check(five != null, "test profile controls-5.fnp");
        if (five != null) for (PadProfile.Element e : five.elements) {
            if (e.type.equals("CUSTOM_MENU")) check(e.nodes.size() == 4 && e.nodes.get(0).binding().equals("KEY_T") && e.nodes.get(0).dx == -9,
                    "own menu: 4 buttons, the first T at dx -9");
            if (e.type.equals("SIDE_DRAWER")) check(e.drawerSide == PadProfile.SIDE_TOP && Arrays.equals(e.grid(), new int[] {4, 1})
                    && e.autoClose, "drawer: top edge, a row of 4, closes after a press");
            if (e.type.equals("RADIAL_MENU")) check(e.bindings.length >= 2, "radial menu: its keys");
        }
        PadProfile.Element g = PadProfile.Element.of("SIDE_DRAWER");
        g.drawerLayout = "GRID";
        g.gridColumns = 3;
        g.bindings = new String[7];
        Arrays.fill(g.bindings, PadBinding.NONE);
        check(Arrays.equals(g.grid(), new int[] {3, 3}), "drawer grid of 7 in 3 columns: 3 x 3");
        PadProfile.Element m = PadProfile.Element.of("CUSTOM_MENU");
        PadProfile.Node sub = new PadProfile.Node();
        sub.face = PadProfile.Element.menuButton("KEY_X");
        sub.parent = m.nodes.get(0);
        m.nodes.get(0).children.add(sub);
        PadProfile.Element m2 = trip(m);
        check(m2.nodes.get(0).children.size() == 1 && m2.nodes.get(0).children.get(0).binding().equals("KEY_X")
                && m2.nodes.get(0).children.get(0).parent == m2.nodes.get(0), "own menu: a nested button round trip");

        // a button of an own menu is set as a button: its keys, label and look
        PadProfile.Node face = m.nodes.get(1);
        face.face.bindings = new String[] {"KEY_CTRL_L", "KEY_C", PadBinding.NONE, PadBinding.NONE};
        face.face.text = "⧉";
        face.face.iconId = 67;
        face.face.look.pressed.neon = true;
        face.face.look.rest.corner = 0.2f;
        PadProfile.Node f2 = trip(m).nodes.get(1);
        check(f2.face.bindings[1].equals("KEY_C") && f2.face.text.equals("⧉") && f2.face.iconId == 67 && f2.face.look.pressed.neon
                && f2.face.look.rest.corner == 0.2f, "own menu button: keys, label, look round trip");
        PadProfile.Element oldNode = PadFormat.readElement(new JSONObject("{\"type\":\"menu\",\"menu\":{\"buttons\":[{\"key\":\"KEY_T\","
                + "\"text\":\"T!\",\"icon\":5,\"shape\":\"square\",\"at\":[1,2],\"size\":3}]}}"));
        PadProfile.Node on = oldNode.nodes.get(0);
        check(on.binding().equals("KEY_T") && on.face.text.equals("T!") && on.face.iconId == 5 && on.face.look.rest.corner == 0.3f
                && on.dx == 1 && on.size == 3, "0.249-0.252 own menu button (key, text, icon, shape) reads");
        // the stick: its zone and its look (knob, ring)
        PadProfile.Element st = PadProfile.Element.of("STICK");
        check(st.look.bgRest.scale > 2 && st.look.rest.corner == 1 && st.zoneW == 0.4f, "stick: a round knob in a bigger ring, a zone");
        st.zoneW = 0.3f;
        st.zoneH = 0.55f;
        PadProfile.Element st2 = trip(st);
        check(st2.zoneW == 0.3f && st2.zoneH == 0.55f && st2.look.bgRest.scale == st.look.bgRest.scale, "stick zone and look round trip");
        check(PadFormat.writeElement(PadProfile.Element.of("SCROLL_WHEEL")).has("look") && PadProfile.Element.of("SCROLL_WHEEL").look.rest.aspect < 1,
                "wheel: a high strip, its look written");
        PadProfile.Element dr = PadProfile.Element.of("SIDE_DRAWER");
        check(dr.look.bgRest.alpha == 0 && !dr.look.bgRest.line && trip(dr).look.bgRest.alpha == 0, "drawer: no dark panel at first");
        check(!Arrays.asList(PadProfile.NEW_TYPES).contains("D_PAD") && !Arrays.asList(PadProfile.NEW_TYPES).contains("TRACKPAD")
                && !Arrays.asList(PadProfile.NEW_TYPES).contains("RANGE_BUTTON"), "new elements: no d-pad, trackpad, row of keys");
        // a button's look: two states and the background, every part
        PadProfile.Element lk = PadProfile.Element.of("BUTTON");
        check(lk.look.pressed.alpha == 1f && lk.look.pressed.color == 0xFFFFFF && lk.look.rest.alpha == 0 && lk.look.bgRest.alpha == 0,
                "a new button: pressed filled white, rest and background unfilled");
        lk.look.rest.rotation = 45;
        lk.look.rest.aspect = 2;
        lk.look.rest.corner = 1;
        lk.look.rest.lineColor = 0xFF0000;
        lk.look.rest.lineAlpha = 0.6f;
        lk.look.pressed.neon = true;
        lk.look.pressed.neonColor = 0xFF00FF;
        lk.look.pressed.neonOver = true;
        lk.look.pressed.fx = "BLOOM";
        lk.look.pressed.fxStrength = 0.7f;
        lk.look.pressed.fillGrad = true;
        lk.look.pressed.color2 = 0x00FF00;
        lk.look.pressed.alpha2 = 0.5f;
        lk.look.pressed.gradIn = 0.85f;
        lk.look.pressed.gradOut = 0.05f;
        lk.look.bgPressed.alpha = 0.7f;
        lk.look.bgPressed.line = true;
        lk.look.bgPressed.lineColor = -1;
        lk.look.morphMs = 300;
        PadProfile.Element lk2 = trip(lk);
        PadProfile.Layer r = lk2.look.rest, pr = lk2.look.pressed;
        check(r.rotation == 45 && r.aspect == 2 && r.corner == 1 && r.lineColor == 0xFF0000 && Math.abs(r.lineAlpha - 0.6f) < 0.003,
                "rest state: form and own line colour");
        check(pr.neon && pr.neonColor == 0xFF00FF && pr.neonOver && !r.neon && pr.fx.equals("BLOOM") && pr.fxStrength == 0.7f,
                "pressed state: neon and bloom (off at rest)");
        check(pr.fillGrad && pr.color2 == 0x00FF00 && Math.abs(pr.alpha2 - 0.5f) < 0.003 && pr.gradIn == 0.85f && pr.gradOut == 0.05f && !r.fillGrad,
                "pressed state: radial fill with its reaches");
        check(Math.abs(lk2.look.bgPressed.alpha - 0.7f) < 0.003 && lk2.look.bgPressed.line && lk2.look.bgPressed.lineColor == -1
                && lk2.look.bgRest.alpha == 0 && lk2.look.morphMs == 300, "background states and the transition time");
        check(PadFormat.writeElement(lk).getString("type").equals("button") && lk2.shape.equals("ROUND_RECT"),
                "type written by name; a wide round button's shape (touch) is a capsule");
        // the label: text, icon, its filter and strength, the text colour
        PadProfile.Element lb = PadProfile.Element.of("BUTTON");
        lb.text = "🗺";
        lb.iconId = 102;
        lb.iconScale = 1.3f;
        lb.iconTint = 0.4f;
        lb.iconPixel = 0.6f;
        lb.iconRotation = 30;
        lb.iconBound = false;
        lb.style.iconFilter = true;
        lb.style.contentColor = 0x123456;
        lb.style.contentAlpha = 0.5f;
        PadProfile.Element lb2 = trip(lb);
        check(lb2.text.equals("🗺") && lb2.iconId == 102 && lb2.iconScale == 1.3f && lb2.iconTint == 0.4f && lb2.iconPixel == 0.6f && lb2.iconRotation == 30 && !lb2.iconBound
                && PadProfile.Element.of("BUTTON").iconBound
                && Boolean.TRUE.equals(lb2.style.iconFilter) && lb2.style.contentColor == 0x123456
                && Math.abs(lb2.style.contentAlpha - 0.5f) < 0.003, "label round trip");
        // a button's keys: no padding in the file, four places in the app
        PadProfile.Element k = PadProfile.Element.of("BUTTON");
        k.bindings = new String[] {"KEY_CTRL_L", "KEY_Z", PadBinding.NONE, PadBinding.NONE};
        check(PadFormat.writeElement(k).getJSONArray("keys").length() == 2 && trip(k).bindings.length == 4
                && trip(k).bindings[1].equals("KEY_Z"), "button keys: [Ctrl, Z] in the file, four places in the app");
        // every type round trip
        for (String t : PadProfile.TYPES) {
            PadProfile.Element e = PadProfile.Element.of(t);
            e.x = 0.1234f;
            e.y = 0.5678f;
            PadProfile.Element r2 = trip(e);
            check(r2.type.equals(t) && Arrays.equals(r2.bindings, e.bindings) && r2.x == 0.1234f && r2.y == 0.5678f, "new " + t + " round trip");
        }
        PadProfile.Element rm = PadProfile.Element.of("RADIAL_MENU");
        rm.radialPartCounts = new int[] {6};
        rm.fitRadialBindings();
        check(rm.bindings.length == 6 && rm.bindings[0].equals("KEY_1") && rm.bindings[5].equals("NONE"), "radial menu grows to 6 bindings");
        check(PadFormat.color("#80FF0000", 0) == 0x80FF0000 && PadFormat.color("#00FF00", 0) == 0xFF00FF00 && PadFormat.color("x", 7) == 7,
                "colour text: #AARRGGBB, #RRGGBB, a broken one");
        // the on-screen gamepad's bindings: buttons, triggers, sticks; kept through the file
        check(PadBinding.padKey("GAMEPAD_A") == android.view.KeyEvent.KEYCODE_BUTTON_A && PadBinding.padKey("GAMEPAD_LT") == 0
                && PadBinding.padTrigger("GAMEPAD_RT") == PadBinding.AXIS_RT && PadBinding.padStick("GAMEPAD_RSTICK") == PadBinding.AXIS_RX
                && PadBinding.padStick("KEY_W") == -1 && PadBinding.padKey("GAMEPAD_DPAD_LEFT") == android.view.KeyEvent.KEYCODE_DPAD_LEFT,
                "gamepad bindings: button key codes, trigger and stick axes");
        int padControls = 0;
        for (String pc : PadBinding.GAMEPAD) {
            String b = "GAMEPAD_" + pc;
            if (PadBinding.padKey(b) != 0 || PadBinding.padTrigger(b) >= 0 || PadBinding.padStick(b) >= 0) padControls++;
        }
        check(padControls == PadBinding.GAMEPAD.length && PadBinding.padButtons().size() == PadBinding.GAMEPAD.length - 1,
                "every gamepad control sends something; buttons offer all but the two sticks (and none)");
        PadProfile.Element gs = PadProfile.Element.of("STICK");
        gs.bindings = new String[] {"GAMEPAD_LSTICK", PadBinding.NONE, PadBinding.NONE, PadBinding.NONE};
        PadProfile.Element gb = PadProfile.Element.of("BUTTON");
        gb.bindings = new String[] {"GAMEPAD_LT", "GAMEPAD_A", PadBinding.NONE, PadBinding.NONE};
        check(trip(gs).binding(0).equals("GAMEPAD_LSTICK") && trip(gb).bindings[0].equals("GAMEPAD_LT")
                && trip(gb).bindings[1].equals("GAMEPAD_A"), "gamepad stick and button bindings round trip");
        gs.stickShown = true;
        PadProfile.Element hid = PadProfile.Element.of("STICK");
        check(trip(gs).stickShown && !trip(hid).stickShown && PadFormat.writeElement(hid).has("shown"),
                "stick shown at rest: round trip, written also when off");
        gs.stickFollow = true;
        check(trip(gs).stickFollow && !trip(hid).stickFollow, "gamepad stick follow mode: round trip");
        // quick bar slots (a radial menu's 🎒): known, 1..20 only, kept through the file
        PadProfile.Element rq = PadProfile.Element.of("RADIAL_MENU");
        rq.bindings[0] = "QUICKBAR_1";
        rq.bindings[1] = "QUICKBAR_20";
        check(PadBinding.known("QUICKBAR_12") && PadBinding.quickBarSlot("QUICKBAR_12") == 11 && PadBinding.quickBarSlot("QUICKBAR_21") == -1
                && PadBinding.quickBarSlot("QUICKBAR_0") == -1 && trip(rq).bindings[1].equals("QUICKBAR_20"),
                "quick bar slot bindings: 1..20, round trip");
        rq.bindings[2] = "SHORTCUT_give-blueprint";
        check(PadBinding.known("SHORTCUT_toggle-alt-mode") && !PadBinding.isShortcut("SHORTCUT_")
                && PadBinding.shortcutName("SHORTCUT_copy").equals("copy") && trip(rq).bindings[2].equals("SHORTCUT_give-blueprint"),
                "shortcut bindings: known, named, round trip");
        rq.bindings[0] = "SIDE_production-statistics";
        check(PadBinding.known("SIDE_technology") && !PadBinding.isSide("SIDE_") && trip(rq).bindings[0].equals("SIDE_production-statistics"),
                "side menu bindings: known, round trip");
        PadProfile.Element ve = PadProfile.Element.of("VEHICLE");
        check(ve.drive.equals("KEYS") && trip(ve).type.equals("VEHICLE") && trip(ve).drive.equals("KEYS"), "transport: keys by default, round trip");
        ve.drive = "FINGER";
        PadProfile.Element ve2 = trip(ve);
        ve.drive = "STICK";
        JSONObject vo = PadFormat.writeElement(ve);
        vo.put("drive", "fly");
        check(ve2.drive.equals("FINGER") && trip(ve).drive.equals("STICK") && PadFormat.readElement(vo).drive.equals("KEYS")
                && vo.getString("type").equals("vehicle"), "transport: finger, stick, unknown way → keys");
        List<PadProfile.Element> vk = PadProfile.Element.vehicleKeys();
        PadProfile.Element vs = PadProfile.Element.vehicleStick();
        JSONObject wrongPart = PadFormat.writeElement(vk.get(0));
        wrongPart.put("part", "stick");  // a button can't be the stick part
        check(vk.size() == 4 && vk.get(0).binding(0).equals("KEY_W") && vk.get(3).binding(0).equals("KEY_D")
                && "KEYS".equals(trip(vk.get(1)).vehiclePart) && trip(vk.get(2)).type.equals("BUTTON")
                && "STICK".equals(trip(vs).vehiclePart) && trip(PadProfile.Element.of("BUTTON")).vehiclePart == null
                && PadFormat.readElement(wrongPart).vehiclePart == null, "transport parts: four keys, a stick, round trip");
        // the game's look: colours only, the forms stay; every kind; an own menu's buttons and the ring too
        PadProfile.Element fb = PadProfile.Element.of("SCROLL_WHEEL"), fm = PadProfile.Element.of("CUSTOM_MENU"),
                fr = PadProfile.Element.of("RADIAL_MENU"), fs = PadProfile.Element.of("STICK");
        float aspect = fb.look.rest.aspect, ring = fs.look.bgRest.scale;
        for (PadProfile.Element x : new PadProfile.Element[] {fb, fm, fr, fs}) FactorioPad.style(x);
        PadProfile.Element fb2 = trip(fb), fm2 = trip(fm), fr2 = trip(fr);
        check(Math.abs(fb2.look.rest.aspect - aspect) < 1e-3 && fb2.look.rest.fx.equals("BEVEL") && fb2.look.pressed.fx.equals("INSET") && fb2.look.rest.color == FactorioPad.GREY
                && fb2.look.pressed.color == FactorioPad.ORANGE && fb2.style.contentColor == FactorioPad.LABEL,
                "Factorio look: a wheel's colours, its form kept, round trip");
        // the profile's look: kept in the file, every element in it (orange, glass), an unknown one → Factorio
        PadProfile lp = new PadProfile();
        lp.name = "x";
        lp.elements.add(PadProfile.Element.of("BUTTON"));
        lp.elements.add(PadProfile.Element.of("STICK"));
        FactorioPad.profile(lp, "ORANGE");
        PadProfile lp2 = PadProfile.parse(lp.json());
        check(lp2.look.equals("ORANGE") && lp2.elements.get(0).look.rest.lineColor == FactorioPad.AMBER
                && lp2.elements.get(0).look.pressed.color == FactorioPad.AMBER && lp2.elements.get(0).style.contentColor == FactorioPad.AMBER_LABEL,
                "profile look: orange, round trip");
        FactorioPad.profile(lp, "GLASS");
        lp2 = PadProfile.parse(lp.json());
        check(lp2.look.equals("GLASS") && lp2.elements.get(0).look.rest.alpha < 0.2f && lp2.elements.get(0).look.pressed.fx.equals("BLOOM")
                && lp2.elements.get(0).look.bgRest.alpha == 0f && lp2.elements.get(1).look.bgRest.line, "profile look: glass, round trip");
        check(PadProfile.parse(new JSONObject(lp.json()).put("look", "neon").toString()).look.equals("FACTORIO")
                && !new JSONObject(new PadProfile().json()).has("look"), "profile look: unknown → Factorio, Factorio not written");
        PadProfile.Element rb = PadProfile.Element.of("BUTTON");
        rb.look.rest.corner = 1f;
        rb.look.rest.aspect = 1.7f;
        FactorioPad.style(rb, "GLASS");
        PadProfile.Element rb2 = trip(rb), knob = PadProfile.Element.of("STICK");
        float ringScale = knob.look.bgRest.scale;
        FactorioPad.style(knob, "ORANGE");
        check(rb2.look.bgRest.corner == 1f && Math.abs(rb2.look.bgPressed.aspect - 1.7f) < 1e-3 && knob.look.bgRest.scale == ringScale,
                "looks: the slot of the button's form (round, wide), a stick's ring kept");
        PadProfile.Element hd = PadProfile.Element.of("SIDE_DRAWER");
        check(trip(hd).handleAt == 0 && !PadFormat.writeElement(hd).getJSONObject("drawer").has("handle"), "drawer handle: middle by default, not written");
        hd.handleAt = -0.6f;
        JSONObject hj = PadFormat.writeElement(hd);
        hj.getJSONObject("drawer").put("handle", 5);
        check(Math.abs(trip(hd).handleAt + 0.6f) < 1e-3 && PadFormat.readElement(hj).handleAt == 1f, "drawer handle: round trip, kept within -1..1");
        PadProfile.Element bv = PadProfile.Element.of("BUTTON");
        bv.look.rest.fx = "BEVEL";
        bv.look.rest.fxSize = 0.25f;
        bv.look.pressed.fx = "INSET";
        PadProfile.Element bv2 = trip(bv);
        check(bv2.look.rest.fx.equals("BEVEL") && Math.abs(bv2.look.rest.fxSize - 0.25f) < 1e-3 && bv2.look.pressed.fx.equals("INSET")
                && Math.abs(bv2.look.pressed.fxSize - 0.4f) < 1e-3 && Math.abs(fb2.look.rest.fxSize - 0.2f) < 1e-3,
                "edge effects: bevel, inset, their width round trip");
        check(fm2.nodes.get(0).face.look.rest.color == FactorioPad.GREY && fm2.nodes.get(0).face.look.rest.corner == 1f,
                "Factorio look: an own menu's buttons");
        check(fr2.sectorLook != null && fr2.sectorLook.pressed.color == FactorioPad.ORANGE, "Factorio look: the radial ring");
        check(fs.look.bgRest.scale == ring && fs.look.bgRest.line, "Factorio look: the stick's ring kept");
        PadProfile.Element rl = PadProfile.Element.of("RADIAL_MENU");
        rl.radialHidden = 0b101;
        rl.sectorLook = new PadProfile.Look();
        rl.sectorLook.base = 1.7f;
        rl.look.rest.rotation = 30;
        PadProfile.Element rl2 = trip(rl);
        check(rl2.radialHidden == 0b101 && rl2.sectorLook != null && Math.abs(rl2.sectorLook.base - 1.7f) < 1e-3
                && rl2.look.rest.rotation == 30 && trip(PadProfile.Element.of("RADIAL_MENU")).sectorLook == null,
                "radial menu: hidden buttons, the ring's look, the middle's look round trip");
        PadProfile.Element ri = PadProfile.Element.of("RADIAL_MENU");
        ri.setItemKeys(1, java.util.Arrays.asList("KEY_CTRL_L", "KEY_C"));
        ri.setItemIcon(2, 305);
        PadProfile.Element ri2 = trip(ri);
        check(java.util.Arrays.equals(ri2.itemKeys(1), new String[] {"KEY_CTRL_L", "KEY_C"}) && ri2.itemIcon(2) == 305
                && ri2.itemKeys(0).length == 1 && ri2.itemIcon(0) == 0, "radial / drawer buttons: key combos and own icons round trip");
        System.out.println(fails == 0 ? "ALL OK" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
