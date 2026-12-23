package com.factorynative;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongConsumer;

/**
 * Keeps the saves folder and Steam Cloud the same. Each save is compared three ways: here, in the cloud, and as both
 * were at the last sync. Changed on one side: that one goes to the other. Changed on both: a conflict — the player
 * chooses; until then both stay as they are. Nothing is ever deleted in the cloud, and a save about to be replaced here
 * is kept beside first (saves-before-steam, the last few). No Android here.
 */
final class SteamSaves {
    /** A save in the cloud; name: its path under the saves folder ("a.zip", "folder/b.zip"). */
    static final class Remote {
        final String name, sha;
        final long size, time;  // time: ms

        Remote(String name, String sha, long size, long time) {
            this.name = name;
            this.sha = sha;
            this.size = size;
            this.time = time;
        }
    }

    /** The cloud (SteamCloudFiles; a made-up one in the tests). */
    interface Cloud {
        List<Remote> list() throws IOException;

        /** The save's bytes into `to` (its checksum is checked by the caller); came: about how many came, as they come. */
        void get(Remote r, File to, LongConsumer came) throws IOException;

        /** These saves, one after another; `sent` of each that arrived. */
        void put(List<Local> saves, java.util.function.Consumer<Local> sent) throws IOException;
    }

    static final class Local {
        final String name, sha;
        final File file;
        final long size, time;

        Local(String name, String sha, File file) {
            this.name = name;
            this.sha = sha;
            this.file = file;
            size = file.length();
            time = file.lastModified();
        }
    }

    static final class Conflict {
        final Local here;
        final Remote there;

        Conflict(Local here, Remote there) {
            this.here = here;
            this.there = there;
        }
    }

    enum Choice {HERE, THERE, BOTH}

    interface Watcher {
        /** Something is on its way: up (into the cloud) or down. Called before each. */
        void moving(boolean up, String name);

        /** Of the saves to load: how many are here, how many bytes of them all. From any thread, often. */
        default void loaded(int n, int of, long have, long all) {}
    }

    static final class Result {
        int up, down;
        final List<Conflict> conflicts = new ArrayList<>();
        boolean waits;  // some saves were left for later (autosaves without Wi-Fi)
    }

    private static final int KEPT = 5;  // replaced saves kept beside, of each name

    private final File saves, kept, state;
    private JSONObject last;  // name -> {sha, size, time (of the file here), cloud (sha there), gone (deleted here)}

    /** saves: the game's folder; state: what is remembered of the last sync (one per account). */
    SteamSaves(File saves, File state) {
        this.saves = saves;
        this.state = state;
        kept = new File(saves.getParentFile(), "saves-before-steam");
    }

    static boolean autosave(String name) {
        return name.substring(name.lastIndexOf('/') + 1).startsWith("_autosave");
    }

    /** A save's file name (not one the game is still writing, not ours). */
    static boolean save(String name) {
        String n = name.substring(name.lastIndexOf('/') + 1);
        return n.endsWith(".zip") && !n.endsWith(".tmp.zip") && !n.startsWith(".");
    }

    // ---------------------------------------------------------------- the sync

    /**
     * One sync. autosaves: they go up too (else they wait: no Wi-Fi). choices: the player's answers to the conflicts of
     * an earlier one (name -> choice).
     */
    synchronized Result sync(Cloud cloud, boolean autosaves, Map<String, Choice> choices, Watcher w) throws IOException {
        load();
        Result r = new Result();
        Map<String, Remote> there = new TreeMap<>();
        for (Remote x : cloud.list()) if (save(x.name) && safe(x.name)) there.put(x.name, x);
        Map<String, Local> here = new TreeMap<>();
        boolean folder = saves.isDirectory();
        if (folder) find(saves, "", here);
        if (here.isEmpty()) forget();
        List<Local> up = new ArrayList<>();
        Map<Remote, Local> down = new java.util.HashMap<>();  // with the one here it replaces, or null
        TreeSet<String> names = new TreeSet<>(there.keySet());
        names.addAll(here.keySet());
        for (String n : names) {
            Local h = here.get(n);
            Remote c = there.get(n);
            JSONObject b = last.optJSONObject(n);
            String was = b == null ? null : b.optString("sha", null), wasThere = b == null ? null : b.optString("cloud", null);
            if (h == null) {
                if (b != null && b.optBoolean("gone") && c.sha.equals(wasThere)) continue;
                if (b != null && folder && c.sha.equals(wasThere) && !here.isEmpty()) {  // deleted here: not fetched again, stays in the cloud
                    put(n, was, 0, 0, wasThere, true);
                    continue;
                }
                down.put(c, null);
            } else if (c == null) {
                // new here; or deleted in the cloud since (by another computer): kept here, up again only when it changes
                if (wasThere != null && h.sha.equals(was)) continue;
                up.add(h);
            } else if (h.sha.equals(c.sha)) {
                put(n, h.sha, h.size, h.time, c.sha, false);
            } else if (h.sha.equals(was)) {  // only the cloud's changed
                down.put(c, h);
            } else if (c.sha.equals(wasThere)) {  // only this one changed
                up.add(h);
            } else {
                Choice q = choices == null ? null : choices.get(n);
                if (q == null && autosave(n)) q = h.time >= c.time ? Choice.HERE : Choice.THERE;  // the newer; the other is kept beside
                if (q == null) r.conflicts.add(new Conflict(h, c));
                else if (q == Choice.HERE) {
                    keepRemote(cloud, c, w);
                    up.add(h);
                } else {
                    if (q == Choice.BOTH) {  // the one here goes on under another name
                        File other = free(n);
                        Files.copy(h.file.toPath(), other.toPath(), StandardCopyOption.COPY_ATTRIBUTES);
                        up.add(new Local(name(other), h.sha, other));
                    }
                    down.put(c, h);
                }
            }
        }
        store();
        fetch(cloud, down, r, w);
        if (!autosaves) r.waits = up.removeIf(l -> autosave(l.name));
        up.sort((x, y) -> autosave(x.name) != autosave(y.name) ? (autosave(x.name) ? 1 : -1) : Long.compare(y.time, x.time));  // the player's own first, newest first
        if (!up.isEmpty()) {
            w.moving(true, up.get(0).name);
            IOException failed = null;
            try {
                cloud.put(up, l -> {
                    r.up++;
                    put(l.name, l.sha, l.size, l.time, l.sha, false);
                });
            } catch (IOException e) {
                failed = e;
            }
            store();
            if (failed != null) throw failed;
        }
        return r;
    }

    /**
     * Into an empty folder (a new game folder): all of the cloud's saves come, and what was in the old one is forgotten
     * first. Else, cut off in the middle, those still to come would pass for deleted here. The deleted stay so.
     */
    private void forget() throws IOException {
        for (java.util.Iterator<String> i = last.keys(); i.hasNext(); ) {
            JSONObject b = last.optJSONObject(i.next());
            if (b == null || !b.optBoolean("gone")) i.remove();
        }
        store();
    }

    private static final int AT_ONCE = 4;

    /** Several at once, the player's own newest first. What came stays when another fails; the first failure is thrown. */
    private void fetch(Cloud cloud, Map<Remote, Local> down, Result r, Watcher w) throws IOException {
        if (down.isEmpty()) return;
        List<Remote> all = new ArrayList<>(down.keySet());
        all.sort((x, y) -> autosave(x.name) != autosave(y.name) ? (autosave(x.name) ? 1 : -1) : Long.compare(y.time, x.time));
        AtomicInteger next = new AtomicInteger();
        AtomicReference<IOException> failed = new AtomicReference<>();
        Thread[] pool = new Thread[Math.min(AT_ONCE, all.size())];
        long sum = 0;
        for (Remote x : all) sum += x.size;
        final long bytes = sum;
        AtomicLong have = new AtomicLong();
        w.loaded(0, all.size(), 0, bytes);
        for (int i = 0; i < pool.length; i++) {
            pool[i] = new Thread(() -> {
                for (int k; failed.get() == null && (k = next.getAndIncrement()) < all.size(); )
                    try {
                        Remote c = all.get(k);
                        AtomicLong mine = new AtomicLong();
                        fetch(cloud, c, down.get(c), w, n -> {  // never more than its size
                            long was = mine.getAndAdd(n);
                            w.loaded(r.down, all.size(), have.addAndGet(Math.min(c.size, was + n) - Math.min(c.size, was)), bytes);
                        });
                        synchronized (r) {
                            r.down++;
                            w.loaded(r.down, all.size(), have.addAndGet(c.size - Math.min(c.size, mine.get())), bytes);
                        }
                    } catch (IOException e) {
                        failed.compareAndSet(null, e);
                    } catch (RuntimeException | OutOfMemoryError e) {
                        failed.compareAndSet(null, new IOException(e.toString(), e));
                    }
            }, "steam-save-" + i);
            pool[i].start();
        }
        for (Thread t : pool) SteamFetch.join(t);
        if (failed.get() != null) throw failed.get();
    }

    /** The cloud's save in the place of the one here (kept beside), whole or not at all. */
    private void fetch(Cloud cloud, Remote c, Local old, Watcher w, LongConsumer came) throws IOException {
        w.moving(false, c.name);
        File to = new File(saves, c.name), part = new File(to.getParentFile(), "." + to.getName() + ".part");
        Files.createDirectories(to.getParentFile().toPath());
        long need = c.size + (old == null ? 0 : old.size);  // the new one and the old one's copy
        room(need + coming.getAndAdd(need));
        try {
            cloud.get(c, part, came);
            if (part.length() != c.size || !sha(part).equals(c.sha)) throw new IOException("Steam Cloud: a damaged copy of " + c.name);
            if (old != null) {
                if (!sha(old.file).equals(old.sha)) return;  // the game wrote it meanwhile: the next sync looks again
                keep(old.file, c.name);
            } else if (to.exists()) return;
            part.setLastModified(c.time);
            Files.move(part.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            coming.addAndGet(-need);
            part.delete();
        }
        synchronized (last) {
            put(c.name, c.sha, to.length(), to.lastModified(), c.sha, false);
            store();
        }
    }

    private final AtomicLong coming = new AtomicLong();  // bytes of the saves on their way

    long spare = 200L << 20;  // never filled up: the game needs room to write its own saves

    static final class NoRoom extends IOException {
        final long lack;

        NoRoom(long lack) {
            super("no room: " + (lack >> 20) + " MB more");
            this.lack = lack;
        }
    }

    private void room(long need) throws NoRoom {
        long lack = need + spare - saves.getParentFile().getUsableSpace();
        if (lack > 0) throw new NoRoom(lack);
    }

    private void keepRemote(Cloud cloud, Remote c, Watcher w) throws IOException {
        w.moving(false, c.name);
        room(c.size);
        File to = place(c.name, c.time, "cloud");
        cloud.get(c, to, n -> { });
        if (!sha(to).equals(c.sha)) {
            to.delete();
            throw new IOException("Steam Cloud: a damaged copy of " + c.name);
        }
        to.setLastModified(c.time);
        thin(c.name);
    }

    private void keep(File f, String name) throws IOException {
        Files.copy(f.toPath(), place(name, f.lastModified(), "phone").toPath(), StandardCopyOption.COPY_ATTRIBUTES, StandardCopyOption.REPLACE_EXISTING);
        thin(name);
    }

    private File place(String name, long time, String from) throws IOException {
        Files.createDirectories(kept.toPath());
        String t = new java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", java.util.Locale.ROOT).format(new java.util.Date(time));
        return new File(kept, flat(name) + "." + t + "." + from + ".zip");
    }

    private static String flat(String name) {
        return name.substring(0, name.length() - 4).replace('/', '_');
    }

    private void thin(String name) {
        File[] f = kept.listFiles((d, n) -> n.startsWith(flat(name) + ".") && n.length() == flat(name).length() + 1 + 19 + 1 + 5 + 4);
        if (f == null || f.length <= KEPT) return;
        java.util.Arrays.sort(f, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (int i = KEPT; i < f.length; i++) f[i].delete();
    }

    /** "name (2).zip", the first that is free. */
    private File free(String n) {
        String stem = n.substring(0, n.length() - 4);
        for (int i = 2; ; i++) {
            File f = new File(saves, stem + " (" + i + ").zip");
            if (!f.exists()) return f;
        }
    }

    private String name(File f) {
        return saves.toPath().relativize(f.toPath()).toString().replace(File.separatorChar, '/');
    }

    private static boolean safe(String name) {
        for (String p : name.split("/", -1)) if (p.isEmpty() || p.equals("..") || p.equals(".")) return false;
        return name.indexOf('\\') < 0 && name.indexOf('\0') < 0;
    }

    // ---------------------------------------------------------------- what is here

    private void find(File dir, String under, Map<String, Local> out) throws IOException {
        File[] all = dir.listFiles();
        if (all == null) throw new IOException("cannot read " + dir);
        for (File f : all) {
            String n = under + f.getName();
            if (f.isDirectory()) {
                if (!f.getName().startsWith(".")) find(f, n + "/", out);
            } else if (save(n) && f.length() > 0) {
                JSONObject b = last.optJSONObject(n);  // the checksum of an untouched file is known
                boolean same = b != null && !b.optBoolean("gone") && b.optLong("size") == f.length() && b.optLong("time") == f.lastModified();
                out.put(n, new Local(n, same ? b.optString("sha") : sha(f), f));
            }
        }
    }

    static String sha(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest d = MessageDigest.getInstance("SHA-1");
            byte[] b = new byte[1 << 16];
            for (int n; (n = in.read(b)) > 0; ) d.update(b, 0, n);
            return hex(d.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16));
        return s.toString();
    }

    // ---------------------------------------------------------------- what is remembered

    private void load() {
        if (last != null) return;
        last = new JSONObject();
        try {
            if (state.isFile()) last = new JSONObject(new String(Files.readAllBytes(state.toPath()), StandardCharsets.UTF_8));
        } catch (IOException | JSONException e) {
            // nothing remembered: saves that differ are conflicts then, none is overwritten
        }
    }

    private void put(String name, String sha, long size, long time, String cloud, boolean gone) {
        try {
            last.put(name, new JSONObject().put("sha", sha).put("size", size).put("time", time).put("cloud", cloud).put("gone", gone));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private void store() throws IOException {
        File t = new File(state.getPath() + ".new");
        Files.createDirectories(state.getParentFile().toPath());
        Files.write(t.toPath(), last.toString().getBytes(StandardCharsets.UTF_8));
        Files.move(t.toPath(), state.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    static long bytes(Collection<Local> l) {
        long n = 0;
        for (Local x : l) n += x.size;
        return n;
    }
}
