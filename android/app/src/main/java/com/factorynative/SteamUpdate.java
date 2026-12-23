package com.factorynative;

import in.dragonbra.javasteam.types.FileData;
import in.dragonbra.javasteam.types.KeyValue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Another version of the game from Steam over the one that is there: only the files the two versions differ in, loaded
 * beside (.steam-update) and put in place all at once at the end. Cut short before that, the game is as it was. The saves,
 * mods and settings are none of Steam's files. No Android here.
 */
final class SteamUpdate {
    private static final String BESIDE = ".steam-update", READY = ".ready";

    private SteamUpdate() {}

    /** The version of the game in this folder ("2.1.25"), or null. */
    static String installed(File game) {
        try {
            Matcher m = Pattern.compile("\"version\"\\s*:\\s*\"(\\d+\\.\\d+\\.\\d+)\"").matcher(
                    new String(Files.readAllBytes(new File(game, "data/base/info.json").toPath()), StandardCharsets.UTF_8));
            return m.find() ? m.group(1) : null;
        } catch (IOException e) {
            return null;
        }
    }

    /** The game from Steam: it has no updater of its own. The one from factorio.com has, and is left to it. */
    static boolean fromSteam(File game) {
        return new File(game, "bin/arm64/libsteam_api.so").isFile();
    }

    static final String PROGRAM = "bin/arm64/factorio", STEAM_PROGRAM = "bin/arm64/factorio-steam";

    /** The game's program. Steam's one has a name of its own (setAside); with both there the usual name is the newer one. */
    static File program(File game) {
        File usual = new File(game, PROGRAM), steam = new File(game, STEAM_PROGRAM);
        return usual.isFile() || !steam.isFile() ? usual : steam;
    }

    /**
     * Steam's program under its own name: FNative up to 0.447 takes a folder with the usual one for a game it can run and
     * ends at the first call of Steam. Without it such a version does not see the folder and asks for a game.
     */
    static void setAside(File game) {
        if (!fromSteam(game) || !new File(game, PROGRAM).isFile()) return;
        try {
            Files.move(new File(game, PROGRAM).toPath(), new File(game, STEAM_PROGRAM).toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            // it stays under the usual name and runs all the same
        }
    }

    static boolean spaceAge(File game) {
        return new File(game, "data/space-age/info.json").isFile();
    }

    /** The version Steam gives everybody now: the one of the version branches with its build; null: none has it. */
    static String newest(KeyValue info) {
        long build = 0;
        List<SteamDepot.Branch> all = SteamDepot.branches(info);
        for (SteamDepot.Branch b : all) if (b.name.equals("public")) build = b.build;
        for (SteamDepot.Branch b : all) if (b.build == build && b.name.matches("\\d+\\.\\d+\\.\\d+")) return b.name;
        return null;
    }

    /** What differs: paths to load, paths to go. */
    static final class Plan {
        final Set<String> load = new HashSet<>();
        final List<String> gone = new ArrayList<>();
    }

    static Plan plan(List<SteamDepot.Files> from, List<SteamDepot.Files> to, SteamDepot.Wanted w) throws IOException {
        Map<String, byte[]> was = hashes(from, w), now = hashes(to, w);
        Plan p = new Plan();
        for (Map.Entry<String, byte[]> e : now.entrySet()) if (!Arrays.equals(e.getValue(), was.get(e.getKey()))) p.load.add(e.getKey());
        for (String s : was.keySet()) if (!now.containsKey(s)) p.gone.add(s);
        return p;
    }

    private static final Pattern OURS = Pattern.compile("data/(base|core|elevated-rails|quality|recycler|space-age)/.*");

    /**
     * The game from factorio.com into the one from Steam: by the files themselves, whatever they are. Its own files that
     * Steam's version has not got go; everything else in the folder stays.
     */
    static Plan planLocal(File game, List<SteamDepot.Files> to, SteamDepot.Wanted w) throws IOException {
        Map<String, FileData> now = new HashMap<>();
        for (SteamDepot.Files d : to)
            for (FileData f : d.list.getFiles()) {
                String p = SteamDepot.path(f);
                if (SteamDepot.file(f) && w.want(p)) now.put(p, f);
            }
        Plan p = new Plan();
        byte[] buffer = new byte[1 << 18];
        for (Map.Entry<String, FileData> e : now.entrySet()) {
            File f = e.getKey().equals(PROGRAM) ? program(game) : new File(game, e.getKey());
            if (f.length() != e.getValue().getTotalSize() || !f.isFile() || !Arrays.equals(sha1(f, buffer), e.getValue().getFileHash())) p.load.add(e.getKey());
        }
        gone(new File(game, "data"), "data/", now.keySet(), p.gone);
        for (String mark : new String[] {"fnative-texture-compression.txt", "fnative-sound-compression.txt"})  // the compressors' MARKER
            if (new File(game, mark).isFile()) p.gone.add(mark);  // the files come anew, not compressed
        return p;
    }

    private static void gone(File dir, String path, Set<String> keep, List<String> out) {
        File[] all = dir.listFiles();
        if (all != null) for (File f : all) {
            String p = path + f.getName();
            if (f.isDirectory()) gone(f, p + "/", keep, out);
            else if (OURS.matcher(p).matches() && !keep.contains(p)) out.add(p);
        }
    }

    private static byte[] sha1(File f, byte[] buffer) throws IOException {
        try (java.io.InputStream in = Files.newInputStream(f.toPath())) {
            java.security.MessageDigest d = java.security.MessageDigest.getInstance("SHA-1");
            for (int n; (n = in.read(buffer)) > 0; ) d.update(buffer, 0, n);
            return d.digest();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private static Map<String, byte[]> hashes(List<SteamDepot.Files> depots, SteamDepot.Wanted w) throws IOException {
        Map<String, byte[]> m = new HashMap<>();
        for (SteamDepot.Files d : depots)
            for (FileData f : d.list.getFiles()) {
                String p = SteamDepot.path(f);
                if (SteamDepot.file(f) && w.want(p)) m.put(p, f.getFileHash());
            }
        return m;
    }

    static final long SPARE = 512L << 20;  // left free by an update

    /** Bytes the plan's files take beside the game until they are in its place. */
    static long bytes(List<SteamDepot.Files> to, Plan p) throws IOException {
        return SteamDepot.size(to, p.load::contains);
    }

    /** Bytes to free before an update of so many fits (what an earlier try has loaded counts); 0 or less: it fits. */
    static long lack(File game, long bytes) {
        return bytes - size(beside(game)) + SPARE - game.getUsableSpace();
    }

    private static long size(File f) {
        File[] all = f.listFiles();
        if (all == null) return f.length();
        long n = 0;
        for (File x : all) n += size(x);
        return n;
    }

    static File beside(File game) {
        return new File(game, BESIDE);
    }

    /** The files there are, copied beside: of a big one only the changed pieces come over the network. */
    static void copyOld(File game, Set<String> load) throws IOException {
        for (String p : load) {
            File old = p.equals(PROGRAM) ? program(game) : new File(game, p), to = new File(beside(game), p);
            if (!old.isFile() || to.exists()) continue;
            Files.createDirectories(to.getParentFile().toPath());
            Files.copy(old.toPath(), to.toPath());
        }
    }

    /** All is loaded: from now on it is finished whatever happens (finish, at the next start too). */
    static void ready(File game, List<String> gone) throws IOException {
        Files.write(new File(beside(game), READY).toPath(), String.join("\n", gone).getBytes(StandardCharsets.UTF_8));
    }

    /** A loaded update put in place; false: there is none. */
    static boolean finish(File game) throws IOException {
        File b = beside(game), r = new File(b, READY);
        if (!r.isFile()) return false;
        String gone = new String(Files.readAllBytes(r.toPath()), StandardCharsets.UTF_8);
        move(b, game, r);
        for (String p : gone.split("\n")) if (!p.isEmpty() && !p.startsWith("/") && !Arrays.asList(p.split("/")).contains("..")) {
            File f = new File(game, p);
            f.delete();
            // the folders left empty too: the game takes a folder in data for a mod
            for (File d = f.getParentFile(); !d.equals(game) && d.delete(); ) d = d.getParentFile();
        }
        delete(b);  // the mark goes last: its folder with it
        setAside(game);
        return true;
    }

    private static void move(File from, File to, File not) throws IOException {
        File[] all = from.listFiles();
        if (all == null) throw new IOException("cannot read " + from);
        for (File f : all) {
            if (f.equals(not)) continue;
            File t = new File(to, f.getName());
            if (f.isDirectory()) {
                Files.createDirectories(t.toPath());
                move(f, t, not);
            } else Files.move(f.toPath(), t.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static void drop(File game) {
        delete(beside(game));
    }

    private static void delete(File f) {
        File[] all = f.listFiles();
        if (all != null) {
            for (File x : all) if (!x.getName().equals(READY)) delete(x);
            new File(f, READY).delete();
        }
        f.delete();
    }
}
