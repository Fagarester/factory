package com.factorynative;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongConsumer;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * One file over HTTP into a file: a big one in parts at the same time, when the server gives parts; else as a whole.
 * No Android here.
 */
final class SteamFetch {
    private static final long PART = 8L << 20;
    private static final int PARTS = 4, TRIES = 3;

    private final OkHttpClient http;
    private final Semaphore room;  // connections of all files together
    private final AtomicBoolean stop;

    SteamFetch(OkHttpClient http, int connections, AtomicBoolean stop) {
        this.http = http;
        this.stop = stop;
        room = new Semaphore(Math.max(1, connections));
    }

    /** The answer to q (size bytes) into `to`; came: bytes as they come (a part tried again counts again). */
    void get(Request q, long size, File to, LongConsumer came) throws IOException {
        try (FileChannel out = FileChannel.open(to.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            if (size >= 2 * PART && q.header("Range") == null && parts(q, size, out, came)) return;
            out.truncate(0);
            take();
            try (Response a = http.newCall(q).execute()) {
                if (!a.isSuccessful()) throw new IOException("Steam Cloud: " + a.code());
                copy(a.body().byteStream(), out, 0, Long.MAX_VALUE, came);
            } finally {
                room.release();
            }
        }
    }

    /** False: the server gives no parts. */
    private boolean parts(Request q, long size, FileChannel out, LongConsumer came) throws IOException {
        if (!part(q, 0, size, out, came)) return false;
        AtomicLong next = new AtomicLong(PART);
        AtomicReference<IOException> failed = new AtomicReference<>();
        Thread[] pool = new Thread[PARTS];
        for (int i = 0; i < PARTS; i++) {
            pool[i] = new Thread(() -> {
                for (long at; failed.get() == null && (at = next.getAndAdd(PART)) < size; )
                    try {
                        if (!part(q, at, size, out, came)) throw new IOException("Steam Cloud: no part");
                    } catch (IOException e) {
                        failed.compareAndSet(null, e);
                    } catch (RuntimeException | OutOfMemoryError e) {
                        failed.compareAndSet(null, new IOException(e.toString(), e));
                    }
            }, "steam-part-" + i);
            pool[i].start();
        }
        for (Thread t : pool) join(t);
        if (failed.get() != null) throw failed.get();
        return true;
    }

    private boolean part(Request q, long at, long size, FileChannel out, LongConsumer came) throws IOException {
        long end = Math.min(size, at + PART);
        for (int i = 1; ; i++) {
            take();
            try (Response a = http.newCall(q.newBuilder().header("Range", "bytes=" + at + "-" + (end - 1)).build()).execute()) {
                if (a.code() != 206 || !("bytes " + at + "-" + (end - 1) + "/" + size).equals(a.header("Content-Range"))) return false;
                if (copy(a.body().byteStream(), out, at, end - at, came) != end - at) throw new IOException("Steam Cloud: cut off");
                return true;
            } catch (IOException e) {
                if (i >= TRIES || stop.get()) throw e;
            } finally {
                room.release();
            }
        }
    }

    private long copy(InputStream in, FileChannel out, long at, long most, LongConsumer came) throws IOException {
        byte[] b = new byte[1 << 16];
        long n = 0;
        for (int k; n < most && (k = in.read(b, 0, (int) Math.min(b.length, most - n))) > 0; n += k) {
            if (stop.get()) throw new IOException("cancelled");
            for (ByteBuffer x = ByteBuffer.wrap(b, 0, k); x.hasRemaining(); ) out.write(x, at + n + x.position());
            came.accept(k);
        }
        return n;
    }

    private void take() throws IOException {
        room.acquireUninterruptibly();
        if (!stop.get()) return;
        room.release();
        throw new IOException("cancelled");
    }

    static void join(Thread t) {
        boolean cut = false;
        while (true)
            try {
                t.join();
                break;
            } catch (InterruptedException e) {
                cut = true;
            }
        if (cut) Thread.currentThread().interrupt();
    }
}
