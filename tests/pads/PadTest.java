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
        Path dir = Paths.get(args[0]);
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.icp")) {
            for (Path f : ds) {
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
