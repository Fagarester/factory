package com.factorynative;

import in.dragonbra.javasteam.enums.EDepotFileFlag;
import in.dragonbra.javasteam.enums.EResult;
import in.dragonbra.javasteam.steam.cdn.Client;
import in.dragonbra.javasteam.steam.cdn.Server;
import in.dragonbra.javasteam.steam.handlers.steamapps.PICSProductInfo;
import in.dragonbra.javasteam.steam.handlers.steamapps.PICSRequest;
import in.dragonbra.javasteam.steam.handlers.steamapps.SteamApps;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.DepotKeyCallback;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.PICSProductInfoCallback;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.PICSTokensCallback;
import in.dragonbra.javasteam.steam.handlers.steamcontent.SteamContent;
import in.dragonbra.javasteam.types.ChunkData;
import in.dragonbra.javasteam.types.DepotManifest;
import in.dragonbra.javasteam.types.FileData;
import in.dragonbra.javasteam.types.KeyValue;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Downloads an app's files from Steam as its owner (SteamLink logged on). What is on the disk already is checked piece by
 * piece and kept: a cut download goes on, another version takes only what differs. No Android here.
 */
final class SteamDepot {
    /** The account does not own it. */
    static final class NotOwned extends IOException {
        NotOwned(int depot) {
            super("depot " + depot);
        }
    }

    interface Progress {
        /** Bytes ready of all (as on the disk), and bytes that came over the network. */
        void at(long done, long total, long loaded);
    }

    interface Wanted {
        boolean want(String path);
    }

    /** A version of an app: a branch of Steam's. */
    static final class Branch {
        final String name;
        final long build;

        Branch(String name, long build) {
            this.name = name;
            this.build = build;
        }
    }

    private static final int TRIES = 8;

    private final SteamLink link;
    private final SteamApps apps;
    private final SteamContent content;
    private final Client cdn;  // never closed: that would shut the connection's shared HTTP client

    SteamDepot(SteamLink link) {
        this.link = link;
        apps = link.client.getHandler(SteamApps.class);
        content = link.client.getHandler(SteamContent.class);
        cdn = new Client(link.client);
    }

    // ---------------------------------------------------------------- what there is

    /** What Steam says of the app. */
    KeyValue info(int app) throws IOException {
        PICSTokensCallback t = SteamLink.get(apps.picsGetAccessTokens(app).toFuture(), 30);
        Long token = t.getAppTokens().get(app);
        PICSRequest r = token != null ? new PICSRequest(app, token) : new PICSRequest(app);
        for (Object c : SteamLink.get(apps.picsGetProductInfo(Collections.singletonList(r), Collections.emptyList()).toFuture(), 40).getResults()) {
            PICSProductInfo p = ((PICSProductInfoCallback) c).getApps().get(app);
            if (p != null) return p.getKeyValues();
        }
        throw new IOException("Steam: no data of app " + app);
    }

    /** The app's versions open to all, as Steam lists them. */
    static List<Branch> branches(KeyValue info) {
        List<Branch> out = new ArrayList<>();
        for (KeyValue b : info.get("depots").get("branches").getChildren())
            if (!"1".equals(b.get("pwdrequired").getValue())) out.add(new Branch(b.getName(), number(b.get("buildid").getValue())));
        return out;
    }

    /** The depot's manifest in a branch (0: it has none there). */
    static long manifest(KeyValue info, int depot, String branch) {
        return number(info.get("depots").get(String.valueOf(depot)).get("manifests").get(branch).get("gid").getValue());
    }

    private static long number(String s) {
        try {
            return s == null ? 0 : Long.parseUnsignedLong(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ---------------------------------------------------------------- a depot's files

    /** A depot's list of files and its key. */
    static final class Files {
        final int depot;
        final byte[] key;
        final DepotManifest list;

        Files(int depot, byte[] key, DepotManifest list) {
            this.depot = depot;
            this.key = key;
            this.list = list;
        }
    }

    private List<Server> servers;
    private final AtomicInteger next = new AtomicInteger();

    /** The depot's key; NotOwned when the account has no right to it. */
    byte[] key(int app, int depot) throws IOException {
        DepotKeyCallback k = SteamLink.get(apps.getDepotDecryptionKey(depot, app).toFuture(), 30);
        if (k.getResult() == EResult.AccessDenied) throw new NotOwned(depot);
        if (k.getResult() != EResult.OK) throw new IOException("Steam: depot key " + k.getResult());
        return k.getDepotKey();
    }

    Files files(int app, int depot, long manifest, String branch) throws IOException {
        byte[] key = key(app, depot);
        if (servers == null) {
            List<Server> all = SteamLink.get(content.getServersForSteamPipe(null, 20, link.scope()), 30);
            servers = new ArrayList<>();
            for (Server s : all)
                if (!s.getSteamChinaOnly() && ("SteamCache".equals(s.getType()) || "CDN".equals(s.getType()))) servers.add(s);
            if (servers.isEmpty()) throw new IOException("Steam: no download servers");
            servers.sort((x, y) -> Float.compare(x.getWeightedLoad(), y.getWeightedLoad()));
        }
        long code = SteamLink.get(content.getManifestRequestCode(depot, app, manifest, branch, null, link.scope()), 30);
        IOException last = null;
        for (int i = 0; i < TRIES; i++)
            try {
                return new Files(depot, key, SteamLink.get(cdn.downloadManifestFuture(depot, manifest, code, server(), key), 60));
            } catch (IOException e) {
                last = e;
                next.incrementAndGet();
            }
        throw last;
    }

    private Server server() {
        return servers.get(Math.floorMod(next.get(), servers.size()));
    }

    /** A file to have on the disk. */
    private static final class Target {
        final Files of;
        final FileData file;
        final File at;
        RandomAccessFile out;
        int left;  // its pieces still to come

        Target(Files of, FileData file, File at) {
            this.of = of;
            this.file = file;
            this.at = at;
        }
    }

    /** A file to load (not a folder, not a link). */
    static boolean file(FileData f) {
        return !f.getFlags().contains(EDepotFileFlag.Directory) && !f.getFlags().contains(EDepotFileFlag.Symlink);
    }

    static String path(FileData f) throws IOException {
        String p = f.getFileName().replace('\\', '/');
        for (String part : p.split("/")) if (part.equals("..") || part.isEmpty()) throw new IOException("bad path " + p);
        return p;
    }

    /** The bytes the wanted files take (a later depot's file in the place of an earlier one's). */
    static long size(List<Files> depots, Wanted w) throws IOException {
        long n = 0;
        for (Target t : targets(depots, new File("."), w)) n += t.file.getTotalSize();
        return n;
    }

    static boolean has(List<Files> depots, String path) throws IOException {
        for (Files d : depots) for (FileData f : d.list.getFiles()) if (path(f).equals(path)) return true;
        return false;
    }

    private static List<Target> targets(List<Files> depots, File dir, Wanted w) throws IOException {
        Map<String, Target> all = new LinkedHashMap<>();
        for (Files d : depots)
            for (FileData f : d.list.getFiles()) {
                String p = path(f);
                if (!file(f) || !w.want(p)) continue;
                all.put(p, new Target(d, f, new File(dir, p)));
            }
        return new ArrayList<>(all.values());
    }

    /** Files in dir that are not of these depots go (another choice was begun there); not: a folder in it left alone, or null. */
    static void prune(List<Files> depots, File dir, Wanted w, String not) throws IOException {
        java.util.Set<File> keep = new java.util.HashSet<>();
        for (Target t : targets(depots, dir, w)) keep.add(t.at);
        keep.add(new File(dir, ".nomedia"));
        prune(dir, keep, not == null ? null : new File(dir, not));
    }

    private static void prune(File d, java.util.Set<File> keep, File not) {
        File[] all = d.listFiles();
        if (all != null)
            for (File f : all) {
                if (f.equals(not)) continue;
                if (f.isDirectory()) {
                    prune(f, keep, null);
                    f.delete();  // only when empty
                } else if (!keep.contains(f)) f.delete();
            }
    }

    /** The wanted files of the depots into dir; cancel: ends it with an IOException, what came stays for the next time. */
    void download(List<Files> depots, File dir, Wanted w, Progress p, AtomicBoolean cancel) throws IOException {
        List<Target> all = targets(depots, dir, w);
        long total = 0;
        for (Target t : all) total += t.file.getTotalSize();
        final long sum = total;
        AtomicLong done = new AtomicLong(), loaded = new AtomicLong();
        AtomicInteger file = new AtomicInteger();
        java.util.concurrent.LinkedBlockingDeque<Object[]> todo = new java.util.concurrent.LinkedBlockingDeque<>();  // {Target, ChunkData}
        java.util.concurrent.atomic.AtomicReference<IOException> failed = new java.util.concurrent.atomic.AtomicReference<>();
        SteamPieces pieces = new SteamPieces(servers);
        AtomicInteger open = new AtomicInteger(all.size());  // files not whole yet
        Thread[] pool = new Thread[SteamPieces.CONNECTIONS];
        AtomicInteger loading = new AtomicInteger(pool.length);
        try {
            for (int i = 0; i < pool.length; i++) {
                pool[i] = new Thread(() -> {
                    SteamPieces.Room room = new SteamPieces.Room();
                    try {
                        while (failed.get() == null && open.get() > 0) {
                            if (cancel.get()) throw new IOException("cancelled");
                            Object[] job = todo.poll();
                            if (job == null) {  // the pieces at hand are all taken: the next file
                                int k = file.getAndIncrement();
                                if (k >= all.size()) {
                                    file.set(all.size());
                                    Thread.sleep(20);
                                    continue;
                                }
                                Target t = all.get(k);
                                List<ChunkData> need = new ArrayList<>();
                                pieces.room(plain -> check(t, plain, need, done));
                                p.at(done.get(), sum, loaded.get());
                                if (need.isEmpty()) {
                                    close(t);
                                    open.decrementAndGet();
                                } else for (ChunkData c : need) todo.add(new Object[] {t, c});
                                continue;
                            }
                            Target t = (Target) job[0];
                            ChunkData c = (ChunkData) job[1];
                            try {
                                piece(pieces, room, t, c, loaded, cancel);
                            } catch (OutOfMemoryError e) {  // little memory: on with a connection less
                                if (loading.decrementAndGet() < 2) throw e;
                                todo.addFirst(job);
                                return;
                            }
                            done.addAndGet(c.getUncompressedLength());
                            boolean whole;
                            synchronized (t) {
                                whole = --t.left == 0;
                                if (whole) close(t);
                            }
                            if (whole) open.decrementAndGet();
                            p.at(done.get(), sum, loaded.get());
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } catch (IOException e) {
                        failed.compareAndSet(null, e);
                    } catch (Throwable e) {
                        failed.compareAndSet(null, new IOException(e.toString(), e));
                    }
                }, "steam-load-" + i);
                pool[i].start();
            }
            for (Thread t : pool)
                try {
                    t.join();
                } catch (InterruptedException e) {
                    cancel.set(true);
                    Thread.currentThread().interrupt();
                }
        } finally {
            for (Target t : all)
                synchronized (t) {
                    close(t);
                }
        }
        if (failed.get() != null) throw failed.get();
    }

    private static void close(Target t) throws IOException {
        if (t.out != null) t.out.close();
        t.out = null;
    }

    /** The file opened at its size; its pieces that are not there yet go to need. */
    private static void check(Target t, SteamPieces.Room room, List<ChunkData> need, AtomicLong done) throws IOException {
        File parent = t.at.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory()) throw new IOException("cannot make " + parent);
        boolean was = t.at.isFile();
        synchronized (t) {
            t.out = new RandomAccessFile(t.at, "rw");
            long had = was ? t.out.length() : 0;
            if (t.out.length() != t.file.getTotalSize()) t.out.setLength(t.file.getTotalSize());
            for (ChunkData c : t.file.getChunks()) {
                int n = c.getUncompressedLength();
                if (c.getOffset() + n <= had) {
                    byte[] b = room.of(n);
                    t.out.seek(c.getOffset());
                    t.out.readFully(b, 0, n);
                    if (sum(b, n) == c.getChecksum()) {
                        done.addAndGet(n);
                        continue;
                    }
                }
                need.add(c);
            }
            t.left = need.size();
        }
    }

    /** Steam's checksum of a piece: Adler-32 begun at 0. */
    static int sum(byte[] d, int n) {
        int a = 0, b = 0;
        for (int i = 0; i < n; ) {
            int end = Math.min(n, i + 3800);
            for (; i < end; i++) {
                a += d[i] & 0xFF;
                b += a;
            }
            a %= 65521;
            b %= 65521;
        }
        return a | b << 16;
    }

    private static void piece(SteamPieces from, SteamPieces.Room room, Target t, ChunkData c, AtomicLong loaded, AtomicBoolean cancel) throws IOException, InterruptedException {
        IOException last = null;
        for (int i = 0; i < TRIES; i++) {
            if (cancel.get()) throw new IOException("cancelled");
            try {
                from.load(t.of.depot, c, t.of.key, room, plain -> {
                    synchronized (t) {
                        if (t.out == null) throw new IOException("closed");
                        t.out.seek(c.getOffset());
                        t.out.write(plain, 0, c.getUncompressedLength());
                    }
                });
                loaded.addAndGet(c.getCompressedLength());
                return;
            } catch (IOException e) {
                if (String.valueOf(e.getMessage()).contains("ENOSPC")) throw e;
                last = e;  // the next try is at another server
                Thread.sleep(Math.min(5000L, 200L << i));
            }
        }
        throw last;
    }
}
