package com.factorynative;

import java.nio.file.*;
import java.util.*;

/**
 * Host test of the own controls' Lua (assets controls/api.lua, mech.lua, keys/*.lua): a fake app records the keys
 * the scripts press; the column layout of the default keys. Run: tests/lua/run.sh (needs HOST=1 tools/build-lua.sh).
 */
public class LuaTest {
    static final String A = "/root/factorio-native/android/app/src/main/assets/controls/";
    static List<String> out = new ArrayList<>();
    static Map<Integer, Runnable> timers = new HashMap<>();
    static Map<String, double[]> rect = new HashMap<>(), off = new HashMap<>();
    static String mode = "touch";
    static boolean armed;
    static long s;
    static Map<String, String> extra = new HashMap<>();  // keys beyond the default ones: ID -> code
    static int fails;

    static String read(String p) throws Exception { return new String(Files.readAllBytes(Paths.get(p)), "UTF-8"); }

    public static void main(String[] a) throws Exception {
        String[] ids = {"q", "e", "rmb", "r", "alt", "shift", "ctrl"};
        for (int i = 0; i < ids.length; i++) { rect.put(ids[i], new double[] {11, 3 + i * 45, 56, 42}); off.put(ids[i], new double[] {0, 0}); }
        s = Lua.open((name, args) -> {
            switch (name) {
                case "code": if (extra.containsKey(args[0])) return extra.get(args[0]);
                    try { return read(A + "keys/" + args[0] + ".lua"); } catch (Exception e) { throw new RuntimeException(e); }
                case "key": out.add(args[0] + ((Boolean) args[1] ? "+" : "-")); return null;
                case "mouse": out.add("mouse:" + args[0] + ((Boolean) args[1] ? "+" : "-")); return null;
                case "rmb_game": out.add("rmbgame" + ((Boolean) args[0] ? "+" : "-")); return null;
                case "wheel": out.add("wheel" + ((Double) args[0]).intValue()); return null;
                case "mode": return mode;
                case "dp": return (Double) args[0];
                case "now": return 0.0;
                case "after": { int id = ((Double) args[0]).intValue(); timers.put(id, () -> chk(Lua.call(s, "__timer", null, id, 0, 0))); return null; }
                case "cancel": timers.remove(((Double) args[0]).intValue()); return null;
                case "arm": armed = !armed; out.add("arm" + armed); return armed;
                case "armed": return armed;
                case "card": if (args[1] != null) out.add("card:" + args[1].toString().replace("\n", "/")); return null;
                case "ring_open": out.add("ring"); return null;
                case "ring_close": out.add("ringclose"); return 2.0;
                case "quickbar": out.add("quickbar"); return null;
                case "k_rect": return rect.get(args[0]).clone();
                case "k_move": off.put((String) args[0], new double[] {(Double) args[1], (Double) args[2]}); return null;
                case "k_offset": return off.get(args[0]).clone();
                case "k_back": off.put((String) args[0], new double[] {0, 0}); return null;
                case "k_wheel": out.add("wheelshow" + args[1]); return null;
                case "log": out.add("log:" + args[0]); return null;
                default: return null;  // paint, marks, corner, stick ...
            }
        });
        chk(Lua.run(s, "api", read(A + "api.lua")));
        chk(Lua.run(s, "mech", read(A + "mech.lua")));
        for (String id : ids) chk(Lua.call(s, "__load", id, 0, 0, 0));
        double[] q = c("q");
        // Q tap -> q; hold -> enter
        tap("q"); expect("Q tap", "q+ q-");
        down("q"); fire(); up("q"); expect("Q hold", "enter+ enter-");
        // Q swipe right past its width -> enter held until up
        down("q"); move("q", 30, 0); move("q", 60, 0); up("q"); expect("Q swipe", "enter+ enter-");
        // R: tap -> r; drag up 50 -> wheel show + two notches up
        tap("r"); expect("R tap", "r+ r-");
        down("r"); move("r", 0, -13); move("r", 0, -50); up("r"); expect("R wheel", "wheelshowtrue wheel1 wheel1 wheelshowfalse");
        // Alt: tap -> alt; hold -> space; drag up -> space + w
        tap("alt"); expect("Alt tap", "alt+ alt-");
        down("alt"); move("alt", 0, -30); up("alt"); expect("Alt steer", "space+ w+ w- space-");
        // RMB touch: tap arms; cursor: quick tap = click
        timers.clear();
        tap("rmb"); expect("RMB touch tap", "armtrue");
        mode = "cursor"; tap("rmb"); expect("RMB cursor tap", "mouse:right+ mouse:right-");
        down("rmb"); move("rmb", 40, 0); up("rmb"); expect("RMB cursor steer", "mouse:right+ d+ d- mouse:right-");
        mode = "touch";
        // Shift: hold = shift; onto Ctrl (45 down) -> z; onto Alt (45 up) -> f; right -> ring
        down("shift"); up("shift"); expect("Shift", "shift+ shift-");
        down("shift"); move("shift", 0, 15); move("shift", 0, 40); up("shift"); expect("Shift onto Ctrl", "shift+ shift- z+ card:Z z-");
        down("shift"); move("shift", 0, -15); move("shift", 0, -40); up("shift"); expect("Shift onto Alt", "shift+ shift- f+ card:F f-");
        down("shift"); move("shift", 15, 0); move("shift", 60, 0); up("shift"); expect("Shift ring", "shift+ shift- ring ringclose");
        // Ctrl: onto Shift (up) -> ctrl+shift; down -> ctrl + rmb at game; right -> quick bar
        down("ctrl"); move("ctrl", 0, -15); move("ctrl", 0, -40); up("ctrl"); expect("Ctrl onto Shift", "ctrl+ shift+ card:Ctrl/Shift shift- ctrl-");
        down("ctrl"); move("ctrl", 0, 15); move("ctrl", 0, 40); up("ctrl"); expect("Ctrl down", "ctrl+ rmbgame+ card:Ctrl/ПКМ rmbgame- ctrl-");
        down("ctrl"); move("ctrl", 15, 0); move("ctrl", 60, 0); up("ctrl"); expect("Ctrl quickbar", "ctrl+ ctrl- quickbar");
        // the other mechanics (the editor's templates)
        String[][] more = {
            {"g", "return mech.key(\"g\")"},
            {"tw", "return mech.toggle(\"w\")"},
            {"cz", "return mech.chord(\"ctrl\", \"z\")"},
            {"lmb", "return mech.mouse(\"left\")"},
            {"mac", "return mech.macro{\"e\", 150, {\"ctrl\", \"c\"}, \"q\"}"},
            {"own", "local x0\nfunction down(self, x, y)\n  self:paint(true)\n  x0 = x\nend\n"
                    + "function move(self, x, y)\n  self:move(math.max(0, x - x0), 0)\nend\n"
                    + "function up(self, x, y, ok)\n  self:paint(false)\n  self:back()\n  if not ok then return end\n"
                    + "  if x - x0 > dp(40) then press(\"f\") else press(\"g\") end\nend\n"},
            {"bad", "return mech.nothing()"},
        };
        // the editor's templates (full code, assets controls/templates): each loads, the simple ones press their keys
        String[] tpl = {"key", "tap_hold", "toggle", "chord", "mouse", "wheel", "macro", "own"};
        for (int i = 0; i < tpl.length; i++) {
            String id = "t_" + tpl[i];
            extra.put(id, read(A + "templates/" + tpl[i] + ".lua"));
            rect.put(id, new double[] {200 + i * 60, 200, 56, 42});
            off.put(id, new double[] {0, 0});
            chk(Lua.call(s, "__load", id, 0, 0, 0));
        }
        tap("t_key"); expect("template key", "g+ g-");
        tap("t_tap_hold"); expect("template tap_hold", "q+ q-");
        tap("t_toggle"); tap("t_toggle"); expect("template toggle", "w+ w-");
        tap("t_chord"); expect("template chord", "ctrl+ z+ z- ctrl-");
        tap("t_mouse"); expect("template mouse", "mouse:left+ mouse:left-");
        tap("t_wheel"); expect("template wheel", "r+ r-");
        tap("t_macro"); fire(); expect("template macro", "e+ e- e+ e-");
        tap("t_own"); expect("template own", "g+ g-");
        for (int i = 0; i < more.length; i++) {
            extra.put(more[i][0], more[i][1]);
            rect.put(more[i][0], new double[] {200 + i * 60, 10, 56, 42});
            off.put(more[i][0], new double[] {0, 0});
            String e = Lua.call(s, "__load", more[i][0], 0, 0, 0);
            if (more[i][0].equals("bad")) {
                System.out.println((e != null ? "ok   " : "FAIL ") + "broken key reports: " + (e == null ? null : e.split("\n")[0]));
                if (e == null) fails++;
            } else chk(e);
        }
        down("g"); up("g"); expect("mech.key", "g+ g-");
        tap("tw"); expect("mech.toggle on", "w+");
        tap("tw"); expect("mech.toggle off", "w-");
        tap("cz"); expect("mech.chord", "ctrl+ z+ z- ctrl-");
        tap("lmb"); expect("mech.mouse", "mouse:left+ mouse:left-");
        tap("mac"); expect("mech.macro before the pause", "e+ e-");
        fire(); expect("mech.macro after the pause", "ctrl+ c+ c- ctrl- q+ q-");
        tap("own"); expect("own code: tap", "g+ g-");
        down("own"); move("own", 50, 0); up2("own", 50); expect("own code: swipe", "f+ f-");
        // a runaway loop ends with an error, the state still works
        String err = Lua.run(s, "loop", "while true do end");
        System.out.println((err != null && err.contains("too long") ? "ok   " : "FAIL ") + "loop guard: " + err);
        if (err == null || !err.contains("too long")) fails++;
        err = Lua.run(s, "mem", "local t = {} for i = 1, 1e9 do t[i] = ('x'):rep(1000) .. i end");
        System.out.println((err != null && err.contains("memory") ? "ok   " : "FAIL ") + "memory cap: " + (err == null ? null : err.split("\n")[0]));
        if (err == null || !err.contains("memory")) fails++;
        err = Lua.run(s, "io", "return io.open('/etc/passwd')");
        System.out.println((err != null ? "ok   " : "FAIL ") + "no io: " + (err == null ? null : err.split("\n")[0]));
        if (err == null) fails++;
        tap("q"); expect("after errors", "q+ q-");
        Lua.close(s);
        System.out.println(fails == 0 ? "ALL OK" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }

    static double[] c(String id) { double[] r = rect.get(id); return new double[] {r[0] + r[2] / 2, r[1] + r[3] / 2}; }
    static double[] at;
    static void down(String id) { at = c(id); chk(Lua.call(s, "__event", id, 0, at[0], at[1])); }
    static void move(String id, double dx, double dy) { chk(Lua.call(s, "__event", id, 1, at[0] + dx, at[1] + dy)); }
    static void up(String id) { chk(Lua.call(s, "__event", id, 2, at[0], at[1])); }
    static void tap(String id) { down(id); up(id); }
    static void up2(String id, double dx) { chk(Lua.call(s, "__event", id, 2, at[0] + dx, at[1])); timers.clear(); }
    static void fire() { for (Runnable r : new ArrayList<>(timers.values())) r.run(); timers.clear(); }
    static void chk(String err) { if (err != null) { System.out.println("LUA ERROR: " + err); fails++; } }
    static void expect(String what, String want) {
        String got = String.join(" ", out);
        out.clear();
        boolean ok = got.equals(want);
        if (!ok) fails++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got [" + got + "] want [" + want + "]"));
    }
}
