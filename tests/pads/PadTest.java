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
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(d, "*.icp")) {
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
                // every source field survives (values may be re-typed, e.g. 1 → 1.0)
                JSONArray a = src.getJSONArray("elements"), b = new JSONObject(q.json()).getJSONArray("elements");
                boolean kept = true;
                for (int i = 0; i < a.length(); i++)
                    for (String k : a.getJSONObject(i).keySet()) if (!b.getJSONObject(i).has(k)) { kept = false; System.out.println("     lost " + k); }
                check(kept, f.getFileName() + ": all element fields kept");
                for (int i = 0; i < a.length(); i++) {
                    JSONObject x = a.getJSONObject(i), y = b.getJSONObject(i);
                    if (Math.abs(x.getDouble("x") - y.getDouble("x")) > 1e-6 || !x.getString("type").equals(y.getString("type"))) {
                        check(false, f.getFileName() + ": element " + i + " moved or changed type");
                    }
                }
                if (src.has("style")) check(new JSONObject(q.json()).getJSONObject("style").similar(src.getJSONObject("style")) || styleSame(src.getJSONObject("style"), new JSONObject(q.json()).getJSONObject("style")), f.getFileName() + ": style kept");
            }
        }
        // Factory's own menu and drawer (controls-5): their buttons and the drawer's grid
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
        // the free form: an old shape gives the same size; the look survives a round trip; "shape" follows it
        PadProfile.Element rect = PadProfile.Element.read(new JSONObject("{\"type\":\"BUTTON\",\"shape\":\"RECT\"}"));
        float sq = (float) Math.sqrt(rect.look.aspect);
        check(Math.abs(rect.look.base * sq - 4) < 1e-3 && Math.abs(rect.look.base / sq - 2) < 1e-3, "old RECT = 4 x 2 steps in the free form");
        PadProfile.Element lk = PadProfile.Element.of("BUTTON");
        lk.look.rotation = 45;
        PadProfile.Layer y1 = new PadProfile.Layer(), y2 = new PadProfile.Layer();
        y1.press = 0.3f;
        y2.press = -0.5f;
        y2.fx = "BLOOM";
        lk.look.layers.add(y1);
        lk.look.layers.add(y2);
        lk.look.top.neon = true;
        lk.look.top.neonColor = 0xFF00FF;
        PadProfile.Element lk2 = PadProfile.Element.read(lk.json());
        check(lk2.look.rotation == 45 && lk2.look.layers.size() == 2 && Math.abs(lk2.look.layers.get(0).press - 0.3f) < 1e-6
                && lk2.look.layers.get(1).press == -0.5f && lk2.look.top.neon && lk2.look.top.neonColor == 0xFF00FF
                && lk2.look.layers.get(1).fx.equals("BLOOM"), "look with two layers round trip");
        PadProfile.Element v219 = PadProfile.Element.read(new JSONObject("{\"type\":\"BUTTON\",\"look\":{\"under\":true,\"underPress\":0.85,"
                + "\"underScale\":1.2,\"bottom\":{\"neon\":true}}}"));
        check(v219.look.layers.size() == 1 && Math.abs(v219.look.layers.get(0).press + 0.15f) < 1e-6 && v219.look.layers.get(0).scale == 1.2f
                && v219.look.layers.get(0).neon, "0.219 under-copy becomes layer 1 (press 0.85 = -15 %)");
        lk.look.aspect = 2;
        lk.look.corner = 1;
        check(lk.json().getString("shape").equals("ROUND_RECT"), "a wide round square is written as Factory's ROUND_RECT");
        PadProfile.Element old = PadProfile.Element.read(new JSONObject("{\"type\":\"BUTTON\",\"look\":{\"form\":\"CIRCLE\",\"corner\":0}}"));
        check(old.look.corner == 1f && old.json().getString("shape").equals("CIRCLE"), "0.219 circle = a square rounded all the way");
        PadProfile.Element circ = PadProfile.Element.read(new JSONObject("{\"type\":\"BUTTON\",\"shape\":\"CIRCLE\"}"));
        check(circ.look.corner == 1f && circ.json().getString("shape").equals("CIRCLE"), "Factory's circle stays a circle");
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
