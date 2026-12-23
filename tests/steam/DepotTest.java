package com.factorynative;

import in.dragonbra.javasteam.types.KeyValue;
import java.io.File;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** SteamLink and SteamDepot against Steam itself, without an account: DepotTest <folder>. A small free depot is loaded,
 * loaded again (nothing to do), repaired, cut and gone on with. */
public final class DepotTest {
    public static void main(String[] a) throws Exception {
        java.security.Security.insertProviderAt(new org.bouncycastle.jce.provider.BouncyCastleProvider(), 1);
        File dir = new File(a[0]);
        try (SteamLink l = SteamLink.open("FNative test")) {
            l.logOnAnonymous();
            SteamDepot d = new SteamDepot(l);
            KeyValue game = d.info(427520);
            List<String> names = new ArrayList<>();
            for (SteamDepot.Branch b : SteamDepot.branches(game)) if (SteamDepot.manifest(game, 427523, b.name) != 0) names.add(b.name + ":" + b.build);
            System.out.println("Factorio: " + names);
            try {
                d.files(427520, 427523, SteamDepot.manifest(game, 427523, "public"), "public");
                throw new AssertionError("the game without owning it");
            } catch (java.io.IOException e) {
                System.out.println("not owned: " + e);
            }
            int app = Integer.parseInt(a[1]), depot = Integer.parseInt(a[2]);
            KeyValue i = d.info(app);
            SteamDepot.Files f = d.files(app, depot, SteamDepot.manifest(i, depot, "public"), "public");
            List<SteamDepot.Files> all = Collections.singletonList(f);
            System.out.println("files " + f.list.getFiles().size() + ", bytes " + SteamDepot.size(all, p -> true));
            long t = System.nanoTime();
            long first = run(d, all, dir, new AtomicBoolean());
            System.out.printf("first: %d bytes loaded in %.1f s%n", first, (System.nanoTime() - t) / 1e9);
            check(first > 0, "something came");
            check(run(d, all, dir, new AtomicBoolean()) == 0, "the second time nothing");
            File big = null;
            for (File x : walk(dir)) if (big == null || x.length() > big.length()) big = x;
            byte[] was = java.nio.file.Files.readAllBytes(big.toPath()), bad = was.clone();
            check(SteamUpdate.planLocal(dir, all, p -> true).load.isEmpty(), "Steam's sums of the files are ours");
            bad[bad.length / 2] ^= 1;
            java.nio.file.Files.write(big.toPath(), bad);
            check(SteamUpdate.planLocal(dir, all, p -> true).load.size() == 1, "the changed file is found");
            long fix = run(d, all, dir, new AtomicBoolean());
            check(fix > 0 && fix < first && Arrays.equals(was, java.nio.file.Files.readAllBytes(big.toPath())), "one piece repaired (" + fix + " bytes)");
            java.nio.file.Files.write(big.toPath(), Arrays.copyOf(was, was.length / 3));
            run(d, all, dir, new AtomicBoolean());
            check(Arrays.equals(was, java.nio.file.Files.readAllBytes(big.toPath())), "a cut file gone on with");
            AtomicBoolean stop = new AtomicBoolean(true);
            big.delete();
            try {
                run(d, all, dir, stop);
                throw new AssertionError("not cancelled");
            } catch (java.io.IOException e) {
                check("cancelled".equals(e.getMessage()), "cancelled");
            }
        }
        System.out.println("ALL OK");
        System.exit(0);
    }

    static long run(SteamDepot d, List<SteamDepot.Files> all, File dir, AtomicBoolean stop) throws Exception {
        long[] got = new long[3];
        d.download(all, dir, p -> true, (x, y, z) -> {
            synchronized (got) {
                got[0] = Math.max(got[0], x);
                got[1] = y;
                got[2] = Math.max(got[2], z);
            }
        }, stop);
        check(got[0] == got[1], "all of it: " + got[0]);
        return got[2];
    }

    static List<File> walk(File d) {
        List<File> o = new ArrayList<>();
        for (File f : Objects.requireNonNull(d.listFiles())) if (f.isDirectory()) o.addAll(walk(f)); else o.add(f);
        return o;
    }

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        System.out.println("ok: " + what);
    }
}
