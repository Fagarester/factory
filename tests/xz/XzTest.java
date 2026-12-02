package com.factorynative;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/**
 * Host test of the native .xz decoder (NativeXz.java + fnxz/fnxz.c, built with HOST=1 tools/build-xz.sh):
 * concatenated streams, many blocks (threads), a cut, a broken and a non-.xz file, an empty one, an early close;
 * with an archive given (args[0]): its SHA-256 against `xz -dc`. Run: tests/xz/run.sh [game.tar.xz].
 */
public class XzTest {
    static int fails;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) fails++;
    }

    static byte[] xz(byte[] data, String... opts) throws Exception {
        List<String> cmd = new ArrayList<>(Arrays.asList("xz", "-c"));
        cmd.addAll(Arrays.asList(opts));
        Process p = new ProcessBuilder(cmd).start();
        Thread feed = new Thread(() -> {
            try (OutputStream o = p.getOutputStream()) {
                o.write(data);
            } catch (IOException ignored) {
            }
        });
        feed.start();
        byte[] out = p.getInputStream().readAllBytes();
        feed.join();
        p.waitFor();
        return out;
    }

    static byte[] decode(byte[] xz) throws IOException {
        try (InputStream d = NativeXz.decoder(new ByteArrayInputStream(xz))) {
            return d.readAllBytes();
        }
    }

    /** The error text of decoding, or null when it decoded. */
    static String error(byte[] xz) {
        try {
            decode(xz);
            return null;
        } catch (IOException e) {
            return e.getMessage();
        }
    }

    static String hex(byte[] h) {
        StringBuilder sb = new StringBuilder();
        for (byte b : h) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    public static void main(String[] args) throws Exception {
        check(NativeXz.available(), "libfnxz loads");
        Random rnd = new Random(7);
        byte[] a = new byte[3_000_000], b = new byte[2_500_000];
        for (int i = 0; i < a.length; i++) a[i] = (byte) (rnd.nextInt(16) + 'a');  // compressible
        rnd.nextBytes(b);  // not
        byte[] ax = xz(a), bx = xz(b);
        check(Arrays.equals(decode(ax), a), "one stream");
        byte[] both = new byte[ax.length + bx.length];
        System.arraycopy(ax, 0, both, 0, ax.length);
        System.arraycopy(bx, 0, both, ax.length, bx.length);
        byte[] ab = new byte[a.length + b.length];
        System.arraycopy(a, 0, ab, 0, a.length);
        System.arraycopy(b, 0, ab, a.length, b.length);
        check(Arrays.equals(decode(both), ab), "concatenated streams: both decoded whole");
        byte[] many = xz(ab, "-T4", "--block-size=262144");
        check(Arrays.equals(decode(many), ab), "many blocks (threads): " + ab.length + " bytes");
        String cut = error(Arrays.copyOf(ax, ax.length / 2));
        check("архив оборван".equals(cut), "a cut archive: " + cut);
        byte[] broken = ax.clone();
        broken[broken.length / 2] ^= 0x55;
        String br = error(broken);
        check(br != null && (br.equals("архив повреждён") || br.equals("архив оборван")), "a broken archive: " + br);
        byte[] junk = new byte[100_000];
        rnd.nextBytes(junk);
        check("это не архив .xz".equals(error(junk)), "not .xz: " + error(junk));
        check(error(new byte[0]) != null, "an empty input: " + error(new byte[0]));
        // an early close: the worker ends, nothing hangs
        int before = Thread.activeCount();
        long t0 = System.nanoTime();
        InputStream d = NativeXz.decoder(new ByteArrayInputStream(many));
        d.read(new byte[1000]);
        d.close();
        Thread.sleep(300);
        check((System.nanoTime() - t0) / 1e9 < 3 && Thread.activeCount() <= before, "an early close ends the worker");
        if (args.length > 0) {  // a real archive against xz -dc
            Path f = Paths.get(args[0]);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            long t1 = System.nanoTime(), total = 0;
            try (InputStream in = NativeXz.decoder(new BufferedInputStream(Files.newInputStream(f), 1 << 20))) {
                byte[] buf = new byte[1 << 20];
                for (int n; (n = in.read(buf)) > 0; ) {
                    md.update(buf, 0, n);
                    total += n;
                }
            }
            String mine = hex(md.digest());
            double secs = (System.nanoTime() - t1) / 1e9;
            System.out.printf("     native: %d bytes in %.1f s (%.0f MB/s), %s%n", total, secs, total / secs / 1e6, mine);
            long t2 = System.nanoTime();
            Process p = new ProcessBuilder("sh", "-c", "xz -dc '" + f + "' | sha256sum").start();
            String ref = new String(p.getInputStream().readAllBytes()).trim().split(" ")[0];
            p.waitFor();
            System.out.printf("     xz -dc: %.1f s, %s%n", (System.nanoTime() - t2) / 1e9, ref);
            check(mine.equals(ref), "the real archive: SHA-256 as xz -dc");
        }
        System.out.println(fails == 0 ? "ALL OK" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
