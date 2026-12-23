package com.factorynative;

import in.dragonbra.javasteam.enums.EDepotFileFlag;
import in.dragonbra.javasteam.types.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** SteamUpdate: what differs between two versions, and that a game is never left between them. */
public final class UpdateTest {
    static SteamDepot.Files depot(String... nameText) throws Exception {
        DepotManifest m = new DepotManifest();
        ArrayList<FileData> l = new ArrayList<>();
        for (int i = 0; i < nameText.length; i += 2) {
            byte[] h = java.security.MessageDigest.getInstance("SHA-1").digest(nameText[i + 1].getBytes());
            l.add(new FileData(nameText[i], new byte[20], new ArrayList<>(), EnumSet.noneOf(EDepotFileFlag.class), nameText[i + 1].length(), h, ""));
        }
        m.setFiles(l);
        return new SteamDepot.Files(1, new byte[32], m);
    }
    static void write(File f, String s) throws Exception { f.getParentFile().mkdirs(); Files.write(f.toPath(), s.getBytes()); }
    static String read(File f) throws Exception { return f.isFile() ? new String(Files.readAllBytes(f.toPath())) : null; }
    static int n;
    static void is(Object a, Object b, String what) { n++; if (!Objects.equals(a, b)) throw new AssertionError(what + ": " + a + ", not " + b); }

    static File game() throws Exception {
        File g = new File(Files.createTempDirectory("game").toFile(), "game");
        write(new File(g, "data/base/info.json"), "{\"name\": \"base\", \"version\": \"2.1.25\"}");
        write(new File(g, "data/a.png"), "a1"); write(new File(g, "data/old.png"), "o"); write(new File(g, "data/same.png"), "shrunk by the player");
        write(new File(g, "bin/arm64/factorio"), "bin1"); write(new File(g, "saves/x.zip"), "mine"); write(new File(g, "mods/m.zip"), "mod");
        return g;
    }

    public static void main(String[] args) throws Exception {
        SteamDepot.Wanted w = p -> !p.startsWith("bin/x64");
        List<SteamDepot.Files> was = List.of(depot("data/a.png", "a1", "data/old.png", "o", "data/same.png", "s", "bin/arm64/factorio", "bin1", "bin/x64/factorio", "x1", "data/base/info.json", "i1")),
                now = List.of(depot("data/a.png", "a2", "data/new/b.png", "b", "data/same.png", "s", "bin/arm64/factorio", "bin2", "bin/x64/factorio", "x2", "data/base/info.json", "i2"));
        SteamUpdate.Plan p = SteamUpdate.plan(was, now, w);
        is(p.load, Set.of("data/a.png", "data/new/b.png", "bin/arm64/factorio", "data/base/info.json"), "to load"); is(p.gone, List.of("data/old.png"), "to go");

        File g = game(); is(SteamUpdate.installed(g), "2.1.25", "the version"); is(SteamUpdate.finish(g), false, "nothing to finish");
        SteamUpdate.copyOld(g, p.load); is(read(new File(g, ".steam-update/data/a.png")), "a1", "the old one beside"); is(read(new File(g, "data/a.png")), "a1", "and in place");
        // cut short before the end: nothing of the game has changed, the next start finishes nothing
        write(new File(g, ".steam-update/data/a.png"), "a2"); is(SteamUpdate.finish(g), false, "not ready"); is(read(new File(g, "data/a.png")), "a1", "still the old game");
        write(new File(g, ".steam-update/data/new/b.png"), "b"); write(new File(g, ".steam-update/bin/arm64/factorio"), "bin2"); write(new File(g, ".steam-update/data/base/info.json"), "{\"version\": \"2.1.28\"}");
        SteamUpdate.ready(g, p.gone);
        // killed in the middle of putting in place: the next start goes on
        Files.move(new File(g, ".steam-update/data/a.png").toPath(), new File(g, "data/a.png").toPath(), StandardCopyOption.REPLACE_EXISTING);
        is(SteamUpdate.finish(g), true, "finished");
        is(read(new File(g, "data/a.png")), "a2", "a"); is(read(new File(g, "data/new/b.png")), "b", "b"); is(read(new File(g, "bin/arm64/factorio")), "bin2", "bin"); is(read(new File(g, "data/old.png")), null, "old gone");
        is(read(new File(g, "data/same.png")), "shrunk by the player", "an unchanged file is not touched"); is(read(new File(g, "saves/x.zip")), "mine", "saves"); is(read(new File(g, "mods/m.zip")), "mod", "mods");
        is(SteamUpdate.installed(g), "2.1.28", "the new version"); is(new File(g, ".steam-update").exists(), false, "nothing left"); is(SteamUpdate.finish(g), false, "once");
        g = game(); write(new File(g, ".steam-update/data/a.png"), "half"); SteamUpdate.drop(g); is(new File(g, ".steam-update").exists(), false, "dropped"); is(read(new File(g, "data/a.png")), "a1", "the game whole");
        g = game(); write(new File(g, ".steam-update/x"), "x"); SteamUpdate.ready(g, List.of("../out", "/etc/x")); File out = new File(g.getParentFile(), "out"); write(out, "o"); SteamUpdate.finish(g); is(out.exists(), true, "nothing outside goes"); out.delete();

        // Steam's program under its own name (FNative up to 0.447 does not see such a folder); factorio.com's keeps the usual one
        String usual = "bin/arm64/factorio", steam = "bin/arm64/factorio-steam";
        g = game(); SteamUpdate.setAside(g); is(read(new File(g, usual)), "bin1", "factorio.com's stays"); is(SteamUpdate.program(g), new File(g, usual), "its program");
        write(new File(g, "bin/arm64/libsteam_api.so"), "s"); SteamUpdate.setAside(g); is(new File(g, usual).exists(), false, "not under the usual name"); is(read(SteamUpdate.program(g)), "bin1", "Steam's program");
        SteamUpdate.setAside(g); is(read(SteamUpdate.program(g)), "bin1", "twice: the same");
        SteamUpdate.copyOld(g, Set.of(usual)); is(read(new File(g, ".steam-update/" + usual)), "bin1", "an update starts from it");
        write(new File(g, ".steam-update/" + usual), "bin2"); SteamUpdate.ready(g, List.of()); SteamUpdate.finish(g); is(read(new File(g, steam)), "bin2", "updated"); is(new File(g, usual).exists(), false, "again under its own name");
        write(new File(g, usual), "bin3"); is(read(SteamUpdate.program(g)), "bin3", "cut short: the newer one"); SteamUpdate.setAside(g); is(read(SteamUpdate.program(g)), "bin3", "and set aside"); is(new File(g, usual).exists(), false, "one is left");

        // factorio.com's game into Steam's: by the files on the disk
        g = game(); write(new File(g, "data/base/more.png"), "gone in Steam's"); write(new File(g, "data/mine/x.txt"), "mine"); write(new File(g, "data/server.json"), "mine"); write(new File(g, "fnative-texture-compression.txt"), "x");
        List<SteamDepot.Files> st = List.of(depot("data/a.png", "a1", "data/same.png", "s", "data/base/info.json", "{\"version\": \"2.1.28\"}", usual, "binS", "bin/arm64/libsteam_api.so", "api", "bin/x64/factorio", "x"),
                depot("data/space-age/info.json", "sa", "data/elevated-rails/info.json", "er"));
        p = SteamUpdate.planLocal(g, st, w);
        is(p.load, Set.of("data/same.png", "data/base/info.json", usual, "bin/arm64/libsteam_api.so", "data/space-age/info.json", "data/elevated-rails/info.json"), "what differs or is not there");
        is(new HashSet<>(p.gone), Set.of("data/base/more.png", "fnative-texture-compression.txt"), "only the game's own go");
        SteamUpdate.copyOld(g, p.load); is(read(new File(g, ".steam-update/" + usual)), "bin1", "pieces of the old program");
        for (String[] x : new String[][] {{"data/same.png", "s"}, {"data/base/info.json", "{\"version\": \"2.1.28\"}"}, {usual, "binS"}, {"bin/arm64/libsteam_api.so", "api"}, {"data/space-age/info.json", "sa"}, {"data/elevated-rails/info.json", "er"}}) write(new File(g, ".steam-update/" + x[0]), x[1]);
        SteamUpdate.ready(g, p.gone); is(SteamUpdate.finish(g), true, "switched"); is(SteamUpdate.fromSteam(g), true, "Steam's now"); is(read(new File(g, steam)), "binS", "its program aside"); is(SteamUpdate.spaceAge(g), true, "with Space Age");
        is(read(new File(g, "data/mine/x.txt")) + read(new File(g, "data/server.json")) + read(new File(g, "saves/x.zip")) + read(new File(g, "mods/m.zip")), "mineminemine" + "mod", "the player's stay");
        p = SteamUpdate.planLocal(g, st, w); is(p.load.size() + p.gone.size(), 0, "nothing more to do");

        // the room an update takes: the changed files only, less what is loaded already
        g = game(); List<SteamDepot.Files> a = List.of(depot("data/a", "aa", "data/b", "bb")), b = List.of(depot("data/a", "aa", "data/b", "bbbb", "data/c", "c"));
        is(SteamUpdate.bytes(b, SteamUpdate.plan(a, b, x -> true)), 5L, "changed and new");
        is(SteamUpdate.lack(g, 5) <= 0, true, "fits"); is(SteamUpdate.lack(g, Long.MAX_VALUE / 2) > 0, true, "does not");

        // Space Age taken out: its folders go too, others' files stay
        g = game(); write(new File(g, "data/space-age/info.json"), "x"); write(new File(g, "data/space-age/graphics/a.png"), "x"); write(new File(g, "data/quality/mine.txt"), "mine"); write(new File(g, "data/quality/info.json"), "x");
        SteamUpdate.Plan out2 = SteamUpdate.plan(List.of(depot("data/a", "aa"), depot("data/space-age/info.json", "x", "data/space-age/graphics/a.png", "x", "data/quality/info.json", "x")), List.of(depot("data/a", "aa")), x -> true);
        is(out2.load.size(), 0, "nothing to load"); SteamUpdate.beside(g).mkdirs(); SteamUpdate.ready(g, out2.gone); is(SteamUpdate.finish(g), true, "done");
        is(new File(g, "data/space-age").exists(), false, "no empty folder"); is(read(new File(g, "data/quality/mine.txt")), "mine", "not ours: stays"); is(new File(g, "data").isDirectory(), true, "the rest whole");

        // the game's sign-in file
        File f = new File(g, "player-data.json"); GameFile.put(f, "Some One", "0a1B"); is(read(f).replaceAll("\\s", ""), "{\"service-username\":\"SomeOne\",\"service-token\":\"0a1B\"}", "a new file"); new org.json.JSONObject(read(f));
        write(f, "{\n  \"a\": 1.50,\n  \"service-username\": \"\",\n  \"service-token\": \"\",\n  \"z\": [1,2]\n}\n"); GameFile.put(f, "me", "ff"); is(read(f), "{\n  \"a\": 1.50,\n  \"service-username\": \"me\",\n  \"service-token\": \"ff\",\n  \"z\": [1,2]\n}\n", "only the two change");
        write(f, "{\"a\": 1}"); GameFile.put(f, "me", "ff"); is(new org.json.JSONObject(read(f)).getInt("a"), 1, "the rest kept"); is(GameFile.signedIn(g), true, "signed in");
        try { GameFile.put(f, "a\"b", "ff"); throw new AssertionError("a quote"); } catch (IOException e) { n++; }
        // the sign-in out of the game folder into the app's own
        g = game(); File own = new File(g.getParentFile(), g.getName() + "-own"), there = new File(g, "player-data.json"), here = new File(own, "player-data.json");
        String in = "{\"service-token\": \"%s\"}";
        GameFile.takeIn(g, own); is(here.exists(), false, "nothing to take");
        write(there, String.format(in, "aa")); GameFile.takeIn(g, own); is(there.exists(), false, "gone from the folder"); is(GameFile.signedIn(own), true, "signed in"); is(GameFile.signedIn(g), false, "the folder is not");
        write(there, String.format(in, "")); GameFile.takeIn(g, own); is(read(here), String.format(in, "aa"), "a folder not signed in changes nothing"); is(there.exists(), false, "and is cleared");
        write(there, String.format(in, "bb")); there.setLastModified(here.lastModified() - 10000); GameFile.takeIn(g, own); is(read(here), String.format(in, "aa"), "an older one neither");
        write(there, String.format(in, "cc")); there.setLastModified(here.lastModified() + 10000); GameFile.takeIn(g, own); is(read(here), String.format(in, "cc"), "a newer one is taken"); is(there.exists(), false, "cleared");
        write(here, String.format(in, "")); write(there, String.format(in, "dd")); there.setLastModified(here.lastModified() - 10000); GameFile.takeIn(g, own); is(read(here), String.format(in, "dd"), "signed in before not");
        System.out.println("ALL OK (" + n + " checks)");
    }
}
