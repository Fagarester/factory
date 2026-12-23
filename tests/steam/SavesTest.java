package com.factorynative;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** SteamSaves against a made-up cloud: what must never happen is a save lost. */
public final class SavesTest {
    static final class Fake implements SteamSaves.Cloud {
        final Map<String, byte[]> data = new TreeMap<>();
        final Map<String, Long> time = new TreeMap<>();
        boolean cutUp, damaged;
        int puts, gets;
        String bad;

        void set(String n, String v, long t) { data.put(n, v.getBytes()); time.put(n, t); }

        public List<SteamSaves.Remote> list() throws IOException {
            List<SteamSaves.Remote> o = new ArrayList<>();
            for (String n : data.keySet()) o.add(new SteamSaves.Remote(n, sha(data.get(n)), data.get(n).length, time.get(n)));
            return o;
        }
        public void get(SteamSaves.Remote r, File to, java.util.function.LongConsumer came) throws IOException {
            synchronized (this) { gets++; }
            if (r.name.equals(bad)) throw new IOException("network");
            came.accept(1); came.accept(100);  // more than its size: a part tried again
            Files.write(to.toPath(), damaged ? "bad".getBytes() : data.get(r.name));
        }
        public void put(List<SteamSaves.Local> l, java.util.function.Consumer<SteamSaves.Local> sent) throws IOException {
            for (SteamSaves.Local x : l) {
                if (cutUp && puts > 0) throw new IOException("network");
                puts++;
                data.put(x.name, Files.readAllBytes(x.file.toPath()));
                time.put(x.name, x.time);
                sent.accept(x);
            }
        }
    }
    static String sha(byte[] b) { try { return SteamSaves.hex(java.security.MessageDigest.getInstance("SHA-1").digest(b)); } catch (Exception e) { throw new RuntimeException(e); } }

    static File root, saves; static Fake cloud; static SteamSaves s; static int n;
    static void fresh() throws Exception {
        root = Files.createTempDirectory("saves").toFile(); saves = new File(root, "saves"); saves.mkdirs(); cloud = new Fake(); again();
    }
    static void again() { s = new SteamSaves(saves, new File(root, "state/steam.json")); }  // the app started anew
    static void write(String name, String v, long t) throws Exception {
        File f = new File(saves, name); f.getParentFile().mkdirs(); Files.write(f.toPath(), v.getBytes()); f.setLastModified(t);
    }
    static String read(String name) throws Exception { File f = new File(saves, name); return f.isFile() ? new String(Files.readAllBytes(f.toPath())) : null; }
    static String there(String name) { byte[] b = cloud.data.get(name); return b == null ? null : new String(b); }
    static SteamSaves.Result sync() throws Exception { return sync(true, null); }
    static SteamSaves.Result sync(boolean auto, Map<String, SteamSaves.Choice> c) throws Exception { again(); return s.sync(cloud, auto, c, (u, x) -> { }); }
    static Set<String> kept() throws Exception {
        Set<String> o = new TreeSet<>(); File[] f = new File(root, "saves-before-steam").listFiles();
        if (f != null) for (File x : f) o.add(new String(Files.readAllBytes(x.toPath())));
        return o;
    }
    static void is(Object a, Object b, String what) { n++; if (!Objects.equals(a, b)) throw new AssertionError(what + ": " + a + ", not " + b); }

    public static void main(String[] a) throws Exception {
        fresh(); write("a.zip", "A1", 1000); write("sub/b.zip", "B1", 2000); cloud.set("c.zip", "C1", 3000);
        SteamSaves.Result r = sync();
        is(r.up, 2, "new ones up"); is(r.down, 1, "new one down"); is(read("c.zip"), "C1", "c here"); is(there("sub/b.zip"), "B1", "b there");
        is(new File(saves, "c.zip").lastModified(), 3000L, "its time kept");
        r = sync(); is(r.up + r.down, 0, "nothing the second time");
        write("a.zip", "A2", 5000); r = sync(); is(r.up, 1, "changed here: up"); is(there("a.zip"), "A2", "a there");
        cloud.set("a.zip", "A3", 6000); r = sync(); is(r.down, 1, "changed there: down"); is(read("a.zip"), "A3", "a here"); is(kept(), Set.of("A2"), "the replaced one kept");
        // both changed: nothing moves until the player chooses
        write("a.zip", "A4here", 7000); cloud.set("a.zip", "A4there", 8000); r = sync();
        is(r.conflicts.size(), 1, "a conflict"); is(r.up + r.down, 0, "nothing moved"); is(read("a.zip"), "A4here", "here as it was"); is(there("a.zip"), "A4there", "there as it was");
        r = sync(true, Map.of("a.zip", SteamSaves.Choice.BOTH));
        is(read("a.zip"), "A4there", "the cloud's under its name"); is(read("a (2).zip"), "A4here", "the one here beside"); is(there("a (2).zip"), "A4here", "and in the cloud");
        is(sync().conflicts.size(), 0, "settled");
        write("a.zip", "A5here", 9000); cloud.set("a.zip", "A5there", 9500); sync(true, Map.of("a.zip", SteamSaves.Choice.HERE));
        is(there("a.zip"), "A5here", "mine won"); is(kept().contains("A5there"), true, "the cloud's kept");
        write("a.zip", "A6here", 9600); cloud.set("a.zip", "A6there", 9700); sync(true, Map.of("a.zip", SteamSaves.Choice.THERE));
        is(read("a.zip"), "A6there", "the cloud's won"); is(kept().contains("A6here"), true, "mine kept");
        // autosaves: the newer without asking, the other kept
        write("_autosave1.zip", "Xhere", 100); cloud.set("_autosave1.zip", "Xthere", 200); r = sync();
        is(r.conflicts.size(), 0, "no question of an autosave"); is(read("_autosave1.zip"), "Xthere", "the newer"); is(kept().contains("Xhere"), true, "the older kept");
        write("_autosave2.zip", "Y", 300); r = sync(false, null); is(r.waits, true, "waits for Wi-Fi"); is(there("_autosave2.zip"), null, "not sent"); r = sync(true, null); is(there("_autosave2.zip"), "Y", "sent on Wi-Fi");
        // deleted here: the cloud keeps it, it does not come back; changed there later: it does
        new File(saves, "c.zip").delete(); r = sync(); is(there("c.zip"), "C1", "the cloud keeps it"); is(read("c.zip"), null, "not back"); is(sync().down, 0, "not back later");
        cloud.set("c.zip", "C2", 9999); sync(); is(read("c.zip"), "C2", "a newer one comes");
        // deleted there: kept here, not sent until it changes
        cloud.data.remove("sub/b.zip"); r = sync(); is(read("sub/b.zip"), "B1", "kept here"); is(there("sub/b.zip"), null, "not sent"); write("sub/b.zip", "B2", 10000); sync(); is(there("sub/b.zip"), "B2", "sent when changed");
        // the saves folder gone (the game moved or put anew): all comes back, the cloud is not touched
        Map<String, byte[]> before = new TreeMap<>(cloud.data); for (File f : Files.walk(saves.toPath()).sorted(Comparator.reverseOrder()).map(Path::toFile).toArray(File[]::new)) f.delete();
        r = sync(); is(r.down, cloud.data.size(), "all back"); is(cloud.data.keySet(), before.keySet(), "the cloud whole");
        for (File f : Files.walk(saves.toPath()).filter(Files::isRegularFile).map(Path::toFile).toArray(File[]::new)) f.delete();
        r = sync(); is(r.down, cloud.data.size(), "all back into an emptied folder");
        // what is remembered is lost: equal ones are fine, different ones are asked about
        new File(root, "state/steam.json").delete(); write("a.zip", "other", 1); r = sync(); is(r.conflicts.size(), 1, "asked"); is(read("a.zip"), "other", "untouched"); is(there("a.zip"), "A6there", "untouched there");
        // a cut upload: what arrived is remembered, the rest goes next time
        fresh(); write("1.zip", "1", 1000); write("2.zip", "2", 2000); cloud.cutUp = true;
        try { sync(); throw new AssertionError("no error"); } catch (IOException e) { n++; }
        is(cloud.data.size(), 1, "one arrived"); is(there("2.zip"), "2", "the newest first"); cloud.cutUp = false; is(sync().up, 1, "only the rest");
        // a damaged download replaces nothing
        cloud.set("1.zip", "1new", 5000); cloud.damaged = true; try { sync(); throw new AssertionError("no error"); } catch (IOException e) { n++; }
        is(read("1.zip"), "1", "still the old one"); is(saves.list((d, x) -> x.contains(".part")).length, 0, "nothing left over"); cloud.damaged = false; sync(); is(read("1.zip"), "1new", "then the new one");
        // no room: nothing is loaded or replaced
        cloud.set("1.zip", "1more", 50000); again(); s.spare = Long.MAX_VALUE / 2;
        try { s.sync(cloud, true, null, (u, x) -> { }); throw new AssertionError("no error"); } catch (SteamSaves.NoRoom e) { n++; }
        is(read("1.zip"), "1new", "as it was"); sync(); is(read("1.zip"), "1more", "with room it comes");
        // many at once: all come whole; one that fails leaves the others, and nothing passes for deleted here afterwards
        fresh(); for (int i = 0; i < 30; i++) cloud.set("m" + i + ".zip", "M" + i, 1000 + i); int[] seen = {0, 0}; long[] bytes = {0, 0};
        s.sync(cloud, true, null, new SteamSaves.Watcher() { public void moving(boolean u, String x) { } public synchronized void loaded(int k, int all, long h, long t) { seen[0] = Math.max(seen[0], k); seen[1] = all; bytes[0] = Math.max(bytes[0], h); bytes[1] = t; } });
        for (int i = 0; i < 30; i++) is(read("m" + i + ".zip"), "M" + i, "one of many"); is(seen[0] + "/" + seen[1], "30/30", "counted"); is(bytes[0], bytes[1], "all bytes, no more"); is(bytes[1], 80L, "their sum"); is(sync().down, 0, "all known");
        saves = new File(root, "new/saves"); cloud.bad = "m7.zip";  // a new game folder, cut off in the middle
        try { sync(); throw new AssertionError("no error"); } catch (IOException e) { n++; }
        is(read("m7.zip"), null, "the bad one is not here"); is(read("m29.zip"), "M29", "the newest came"); cloud.bad = null; sync();
        for (int i = 0; i < 30; i++) is(read("m" + i + ".zip"), "M" + i, "the rest came later");
        saves = new File(root, "saves"); is(sync().down, 0, "back in the old folder");
        // names that would leave the folder; files that are no saves
        cloud.set("../evil.zip", "x", 1); cloud.set("notes.txt", "x", 1); write("big.tmp.zip", "half", 1); r = sync(); is(r.up + r.down, 0, "ignored"); is(new File(root, "evil.zip").exists(), false, "nothing outside");
        for (int i = 0; i < 12; i++) { cloud.set("1.zip", "v" + i, 100000 + 2000L * i); sync(); }
        is(new File(root, "saves-before-steam").list().length <= 5, true, "only the last few kept");
        System.out.println("ALL OK (" + n + " checks)");
    }
}
