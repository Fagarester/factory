package com.factorynative;

import java.nio.file.*;
import java.util.*;
import org.json.*;

/**
 * Host test of the profile controls' files (PadProfile, PadBinding): the bundled profiles (Factory's layouts) parse,
 * every binding is known, a write and a read give the same profile, the fields this app does not use stay.
 * Run: tests/pads/run.sh.
 */
public class PadTest {
    static int fails;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) fails++;
    }

    public static void main(String[] args) throws Exception {
        Path dir = Paths.get(args[0]), data = Paths.get(args[1]);
        List<Path> files = new ArrayList<>();
        for (Path d : new Path[] {dir, data})
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(d, "*.{icp,fnp}")) {
                for (Path f : ds) files.add(f);
            }
        {
            for (Path f : files) {
                String text = new String(Files.readAllBytes(f), "UTF-8");
                PadProfile p = PadProfile.parse(text);
                JSONObject src = new JSONObject(text);
                check(p.elements.size() == src.getJSONArray("elements").length(), f.getFileName() + ": " + p.name + ", " + p.elements.size() + " elements");
                boolean known = true;
                for (PadProfile.Element e : p.elements)
                    for (String b : e.bindings) if (!PadBinding.known(b)) { known = false; System.out.println("     unknown " + b); }
                check(known, f.getFileName() + ": every binding known");
                for (PadProfile.Element e : p.elements)
                    for (String b : e.bindings) if (b.startsWith("KEY_") && PadBinding.keyCode(b) == 0) check(false, "key code of " + b);
                PadProfile q = PadProfile.parse(p.json());
                check(q.json().equals(p.json()), f.getFileName() + ": write → read → write is the same");
                // .fnp loses nothing the app knows: each element's .icp form is the same after a trip through .fnp
                if (!PadFormat.is(src)) {
                    PadProfile v = PadProfile.parse(p.json());
                    boolean same = v.elements.size() == p.elements.size();
                    for (int i = 0; same && i < p.elements.size(); i++) {
                        JSONObject x = p.elements.get(i).json(), y2 = v.elements.get(i).json();
                        String why = near(x, y2, !p.elements.get(i).type.equals("BUTTON") && !p.elements.get(i).type.equals("CUSTOM_MENU"));
                        if (why != null) {
                            same = false;
                            System.out.println("     element " + i + " " + p.elements.get(i).type + ": " + why);
                        }
                    }
                    check(same, f.getFileName() + ": .icp → .fnp → read loses nothing");
                    // Factory's fields this app does not use are kept ("more")
                    JSONArray a0 = src.getJSONArray("elements");
                    boolean kept = true;
                    for (int i = 0; i < a0.length(); i++)
                        for (String k : a0.getJSONObject(i).keySet()) if (!v.elements.get(i).json().has(k) && !k.equals("opacity")) {
                            kept = false;
                            System.out.println("     lost " + k);
                        }
                    check(kept, f.getFileName() + ": all Factory element fields kept");
                }
                if (src.has("style") && !PadFormat.is(src) && src.getJSONObject("style").length() > 0) check(new JSONObject(q.json()).getJSONObject("style").similar(src.getJSONObject("style")) || styleSame(src.getJSONObject("style"), new JSONObject(q.json()).getJSONObject("style")), f.getFileName() + ": style kept");
            }
        }
        // Factory's own menu and drawer (controls-5): their buttons and the drawer's grid
        PadProfile fiveP = PadProfile.parse(new String(Files.readAllBytes(data.resolve("controls-5.icp")), "UTF-8"));
        check(PadFormat.is(new JSONObject(fiveP.json())), "profiles are written as .fnp");
        PadProfile five = PadProfile.parse(new String(Files.readAllBytes(data.resolve("controls-5.icp")), "UTF-8"));
        for (PadProfile.Element e : five.elements) {
            if (e.type.equals("CUSTOM_MENU")) check(e.nodes.size() == 4 && e.nodes.get(0).binding.equals("KEY_T") && e.nodes.get(0).dx == -9,
                    "own menu: 4 buttons, the first T at dx -9");
            if (e.type.equals("SIDE_DRAWER")) check(e.drawerSide == PadProfile.SIDE_TOP && Arrays.equals(e.grid(), new int[] {4, 1}),
                    "drawer: top edge, a row of 4");
        }
        PadProfile.Element g = PadProfile.Element.of("SIDE_DRAWER");
        g.drawerLayout = "GRID";
        g.gridColumns = 3;
        g.bindings = new String[7];
        check(Arrays.equals(g.grid(), new int[] {3, 3}), "drawer grid of 7 in 3 columns: 3 x 3");
        PadProfile.Element m = PadProfile.Element.of("CUSTOM_MENU");
        PadProfile.Node sub = new PadProfile.Node();
        sub.binding = "KEY_X";
        sub.parent = m.nodes.get(0);
        m.nodes.get(0).children.add(sub);
        PadProfile.Element m2 = PadProfile.Element.read(m.json());
        check(m2.nodes.get(0).children.size() == 1 && m2.nodes.get(0).children.get(0).binding.equals("KEY_X")
                && m2.nodes.get(0).children.get(0).parent == m2.nodes.get(0), "own menu: a nested button round trip");
        // the look: two states (rest, pressed); old shapes and older looks read into them
        PadProfile.Element rect = PadProfile.Element.read(new JSONObject("{\"type\":\"BUTTON\",\"shape\":\"RECT\"}"));
        float sq = (float) Math.sqrt(rect.look.rest.aspect);
        check(Math.abs(rect.look.base * sq - 4) < 1e-3 && Math.abs(rect.look.base / sq - 2) < 1e-3, "old RECT = 4 x 2 steps");
        check(rect.look.pressed.alpha == 1f && rect.look.pressed.color == 0xFFFFFF && rect.look.rest.alpha == 0,
                "a new look: pressed = filled white (as a press looked)");
        PadProfile.Element lk = PadProfile.Element.of("BUTTON");
        lk.look.rest.rotation = 45;
        lk.look.pressed.corner = 1;
        lk.look.pressed.neon = true;
        lk.look.pressed.fx = "BLOOM";
        lk.look.morphMs = 300;
        PadProfile.Element lk2 = PadProfile.Element.read(lk.json());
        check(lk2.look.rest.rotation == 45 && lk2.look.pressed.corner == 1 && lk2.look.pressed.neon && !lk2.look.rest.neon
                && lk2.look.pressed.fx.equals("BLOOM") && lk2.look.morphMs == 300, "two states round trip");
        lk.look.rest.aspect = 2;
        lk.look.rest.corner = 1;
        check(lk.json().getString("shape").equals("ROUND_RECT"), "a wide round button is written as Factory's ROUND_RECT");
        PadProfile.Element old = PadProfile.Element.read(new JSONObject("{\"type\":\"BUTTON\",\"look\":{\"form\":\"CIRCLE\",\"corner\":0}}"));
        check(old.look.rest.corner == 1f && old.json().getString("shape").equals("CIRCLE"), "0.219 circle = a square rounded all the way");
        PadProfile.Element circ = PadProfile.Element.read(new JSONObject("{\"type\":\"BUTTON\",\"shape\":\"CIRCLE\"}"));
        check(circ.look.rest.corner == 1f && circ.json().getString("shape").equals("CIRCLE"), "Factory's circle stays a circle");
        // 0.222-0.231: the button's press size, press colour and neon only while pressed become the pressed state
        PadProfile.Element v222 = PadProfile.Element.read(new JSONObject("{\"type\":\"BUTTON\",\"look\":{\"all\":[{\"lineColor\":16711680,"
                + "\"press\":-0.4,\"pressColor\":255,\"pressAlpha\":0.8,\"neon\":true,\"neonPress\":true},{\"scale\":1.2}]}}"));
        PadProfile.Layer pr = v222.look.pressed, rs = v222.look.rest;
        check(Math.abs(pr.scale - 0.6f) < 1e-6 && pr.color == 0x0000FF && Math.abs(pr.alpha - 0.8f) < 1e-6 && pr.neon && !rs.neon
                && rs.lineColor == 0xFF0000 && pr.lineColor == 0xFF0000, "0.222 press size, colour, neon → the pressed state");
        check(v222.look.bgRest.scale == 1.2f && v222.look.bgRest.alpha == 0.5f, "0.222 copy under the button → the background shape");
        PadProfile.Element fresh = PadProfile.Element.of("BUTTON");
        check(fresh.look.bgRest.alpha == 0 && !fresh.look.bgRest.line && !fresh.look.bgRest.neon && fresh.look.bgRest.fx.equals("NONE"),
                "a new button's background is unseen");
        fresh.look.bgPressed.alpha = 0.7f;
        fresh.look.bgPressed.neon = true;
        PadProfile.Element fresh2 = PadProfile.Element.read(fresh.json());
        check(fresh2.look.bgPressed.alpha == 0.7f && fresh2.look.bgPressed.neon && fresh2.look.bgRest.alpha == 0, "background states round trip");
        PadProfile.Element v232 = PadProfile.Element.read(new JSONObject("{\"type\":\"BUTTON\",\"look\":{\"states\":[{},{\"alpha\":1}]}}"));
        check(v232.look.bgRest.alpha == 0 && v232.look.pressed.alpha == 1, "0.232 look without a background reads");
        PadProfile.Element v219u = PadProfile.Element.read(new JSONObject("{\"type\":\"BUTTON\",\"look\":{\"under\":true,\"underScale\":1.3}}"));
        check(v219u.look.bgRest.scale == 1.3f && v219u.look.bgRest.alpha == 0.5f, "0.219 under-copy → the background shape");
        PadProfile.Element gl = PadProfile.Element.of("BUTTON");
        gl.look.rest.lineGrad = true;
        gl.look.rest.lineColor = 0xFF0000;
        gl.look.rest.lineColor2 = 0x0000FF;
        gl.look.rest.lineAlpha2 = 0.25f;
        PadProfile.Element gl2 = PadProfile.Element.read(gl.json());
        check(gl2.look.rest.lineGrad && gl2.look.rest.lineColor2 == 0x0000FF && gl2.look.rest.lineAlpha2 == 0.25f
                && !gl2.look.pressed.lineGrad, "gradient line round trip");
        PadProfile.Element fg = PadProfile.Element.of("BUTTON");
        fg.look.pressed.fillGrad = true;
        fg.look.pressed.color2 = 0x00FF00;
        fg.look.pressed.alpha2 = 0.5f;
        fg.look.pressed.gradIn = 0.85f;
        fg.look.pressed.gradOut = 0.05f;
        PadProfile.Element fg2 = PadProfile.Element.read(fg.json());
        check(fg2.look.pressed.fillGrad && fg2.look.pressed.color2 == 0x00FF00 && fg2.look.pressed.alpha2 == 0.5f && !fg2.look.rest.fillGrad
                && fg2.look.pressed.gradIn == 0.85f && fg2.look.pressed.gradOut == 0.05f,
                "gradient fill round trip");
        PadProfile.Element it = PadProfile.Element.of("BUTTON");
        it.iconTint = 0.4f;
        it.style.iconFilter = true;
        PadProfile.Element it2 = PadProfile.Element.read(it.json());
        check(it2.iconTint == 0.4f && Boolean.TRUE.equals(it2.style.iconFilter) && PadProfile.Element.of("BUTTON").iconTint == 1f,
                "icon filter and its strength round trip");
        // a morph into layer 2 → that layer is the pressed state
        PadProfile.Element mo = PadProfile.Element.read(new JSONObject("{\"type\":\"BUTTON\",\"look\":{\"all\":[{\"morph\":2},"
                + "{\"scale\":1.2},{\"corner\":0,\"rotation\":45}]}}"));
        check(mo.look.pressed.rotation == 45 && mo.look.pressed.corner == 0, "a 0.222 morph target → the pressed state");
        // a new element per type, its JSON round trip
        for (String t : PadProfile.TYPES) {
            PadProfile.Element e = PadProfile.Element.of(t);
            PadProfile.Element r = PadProfile.Element.read(e.json());
            check(r.type.equals(t) && Arrays.equals(r.bindings, e.bindings), "new " + t + " round trip");
        }
        PadProfile.Element r = PadProfile.Element.of("RADIAL_MENU");
        r.radialPartCounts = new int[] {6};
        r.fitRadialBindings();
        check(r.bindings.length == 6 && r.bindings[0].equals("KEY_1") && r.bindings[5].equals("NONE"), "radial menu grows to 6 bindings");
        PadProfile.Style s = PadProfile.Style.resolve(null, null);
        check(s.showOutline && s.outlineColor == 0xFFFFFF, "default style");
        System.out.println(fails == 0 ? "ALL OK" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }

    static final Set<String> DEAD = new HashSet<>(Arrays.asList("neonPress", "press", "morph", "pressColor", "pressAlpha", "anim",
        "animSpeed", "animAmount", "lineGrad", "lineColor2", "lineAlpha2"));

    /** Whether two JSON values match (numbers within 0.006, colours to the 1/255): null, or where they differ. */
    static String near(Object x, Object y, boolean noShape) {
        if (x instanceof JSONObject && y instanceof JSONObject) {
            JSONObject a = (JSONObject) x, b = (JSONObject) y;
            for (String k : a.keySet()) {
                if (noShape && k.equals("shape")) continue;  // an element without a look: its shape is not drawn, not kept
                if (DEAD.contains(k)) continue;  // fields of looks before 0.232 the app no longer uses
                if (!b.has(k)) return "no " + k;
                String w = near(a.get(k), b.get(k), false);
                if (w != null) return k + "." + w;
            }
            for (String k : b.keySet()) if (!a.has(k) && !(noShape && k.equals("shape")) && !DEAD.contains(k)) return "extra " + k;
            return null;
        }
        if (x instanceof JSONArray && y instanceof JSONArray) {
            JSONArray a = (JSONArray) x, b = (JSONArray) y;
            if (a.length() != b.length()) return "length";
            for (int i = 0; i < a.length(); i++) {
                String w = near(a.get(i), b.get(i), false);
                if (w != null) return "[" + i + "]" + w;
            }
            return null;
        }
        if (x instanceof Number && y instanceof Number)
            return Math.abs(((Number) x).doubleValue() - ((Number) y).doubleValue()) < 0.006 ? null : x + " ≠ " + y;
        return x.equals(y) ? null : x + " ≠ " + y;
    }

    static boolean styleSame(JSONObject a, JSONObject b) {
        for (String k : a.keySet()) {
            if (!b.has(k)) return false;
            Object x = a.get(k), y = b.get(k);
            if (x instanceof Number && y instanceof Number) { if (Math.abs(((Number) x).doubleValue() - ((Number) y).doubleValue()) > 1e-6) return false; }
            else if (!x.equals(y)) return false;
        }
        return true;
    }
}
