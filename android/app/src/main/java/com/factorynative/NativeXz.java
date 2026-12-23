package com.factorynative;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

/**
 * The game archive's .xz decoder on liblzma (libfnxz.so, fnxz/fnxz.c): faster than the Java one (org.tukaani XZInputStream,
 * FirstRun's fallback without the library). A worker thread reads the compressed stream and decodes ahead into a queue
 * of blocks (liblzma itself decodes the file's blocks on several threads); the reader takes them. Concatenated .xz
 * streams are read whole. A cut or broken archive is an IOException with the reason; the decoder's memory is freed when
 * the stream ends, fails or is closed.
 */
final class NativeXz {
    private NativeXz() {}

    private static final boolean LOADED;

    static {
        boolean ok;
        try {
            System.loadLibrary("fnxz");
            ok = true;
        } catch (Throwable e) {
            ok = false;
        }
        LOADED = ok;
    }

    /** Whether libfnxz.so is in the app (else the Java decoder is used). */
    static boolean available() {
        return LOADED;
    }

    /** The decoded stream of the .xz data in; closing it closes in. */
    static InputStream decoder(InputStream in) throws IOException {
        if (!LOADED) throw new IOException("libfnxz.so missing");
        int cores = Runtime.getRuntime().availableProcessors();
        // threads for liblzma: leave a core to the reader that writes the files
        return new Decoder(in, Math.max(1, Math.min(6, cores - 1)), 768L << 20);
    }

    // ---- the library (fnxz.c)

    private static final int GOING_ON = 0, AT_END = 1;

    private static native long nOpen(int threads, long memlimit);

    private static native int nStep(long handle, byte[] in, int inOff, int inLen, boolean last, byte[] out, int outOff,
            int outLen, int[] counts);

    private static native void nClose(long handle);

    private static native int nLzma(byte[] in, int inOff, int inLen, int props, int window, byte[] out, int size);

    /** One raw LZMA stream into the first `size` bytes of out (SteamPieces); false: it is broken. */
    static boolean lzma(byte[] in, int inOff, int inLen, int props, int window, byte[] out, int size) {
        return nLzma(in, inOff, inLen, props, window, out, size) == 0;
    }

    /** A liblzma error as words (lzma/base.h). */
    static String why(int code) {
        switch (code) {
            case 5: return Tr.t("не хватает памяти для распаковки");
            case 6: return Tr.t("распаковке нужно больше памяти, чем разрешено");
            case 7: return Tr.t("это не архив .xz");
            case 8: return Tr.t("параметры сжатия не поддерживаются");
            case 9: return Tr.t("архив повреждён");
            case 10: return Tr.t("архив оборван");
            default: return Tr.t("ошибка распаковки, код ") + code;
        }
    }

    // ---- the stream

    private static final int IN_SIZE = 256 << 10, OUT_SIZE = 1 << 20, AHEAD = 8;  // read-ahead: up to 8 MB decoded
    private static final Object END = new Object();

    private static final class Decoder extends InputStream {
        private final InputStream in;
        private final BlockingQueue<Object> ready = new ArrayBlockingQueue<>(AHEAD);
        private final Thread worker;
        private volatile boolean closed;
        private byte[] block;  // the block being read: block[0 .. blockLen), at pos
        private int blockLen, pos;
        private boolean ended;

        Decoder(InputStream in, int threads, long memlimit) throws IOException {
            this.in = in;
            long handle = nOpen(threads, memlimit);
            if (handle == 0) throw new IOException(why(5));
            worker = new Thread(() -> work(handle), "fnxz");
            worker.setDaemon(true);
            worker.start();
        }

        /** The worker: reads, decodes, hands full blocks on; the decoder is freed here when it ends in any way. */
        private void work(long handle) {
            byte[] src = new byte[IN_SIZE];
            int[] counts = new int[2];
            int start = 0, len = 0;
            boolean eof = false;
            byte[] out = new byte[OUT_SIZE];
            int made = 0;
            try {
                while (!closed) {
                    if (len == 0 && !eof) {  // the input is used up: the next piece
                        int n = in.read(src, 0, src.length);
                        if (n < 0) eof = true;
                        else {
                            start = 0;
                            len = n;
                        }
                    }
                    int r = nStep(handle, src, start, len, eof, out, made, out.length - made, counts);
                    start += counts[0];
                    len -= counts[0];
                    made += counts[1];
                    if (r < 0) throw new IOException(why(-r));
                    if (made == out.length || (r == AT_END && made > 0)) {  // a full block (or the last one) goes on
                        put(made == out.length ? out : java.util.Arrays.copyOf(out, made));
                        out = new byte[OUT_SIZE];
                        made = 0;
                    }
                    if (r == AT_END) {
                        put(END);
                        return;
                    }
                    // the end of the input without the end of the data: liblzma says so (LZMA_BUF_ERROR) at FINISH
                }
            } catch (InterruptedException closing) {
                // closed: nothing more to hand on
            } catch (Throwable t) {
                try {
                    put(t);
                } catch (InterruptedException ignored) {
                    // closed meanwhile
                }
            } finally {
                nClose(handle);
            }
        }

        private void put(Object o) throws InterruptedException {
            while (!closed) {
                if (ready.offer(o, 200, java.util.concurrent.TimeUnit.MILLISECONDS)) return;
            }
            throw new InterruptedException();
        }

        /** The next block, or false at the end; an error of the worker is thrown here. */
        private boolean next() throws IOException {
            if (ended) return false;
            Object o;
            try {
                o = ready.take();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new java.io.InterruptedIOException();
            }
            if (o == END) {
                ended = true;
                return false;
            }
            if (o instanceof Throwable) {
                ended = true;
                Throwable t = (Throwable) o;
                throw t instanceof IOException ? (IOException) t : new IOException(t);
            }
            block = (byte[]) o;
            blockLen = block.length;
            pos = 0;
            return true;
        }

        @Override
        public int read(byte[] b, int off, int n) throws IOException {
            if (closed) throw new IOException("closed");
            if (n == 0) return 0;
            while (block == null || pos >= blockLen) {
                if (!next()) return -1;
            }
            int k = Math.min(n, blockLen - pos);
            System.arraycopy(block, pos, b, off, k);
            pos += k;
            return k;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n < 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int available() {
            return block != null ? blockLen - pos : 0;
        }

        /** Stops the worker (it frees the decoder), closes the compressed stream. */
        @Override
        public void close() throws IOException {
            if (closed) return;
            closed = true;
            worker.interrupt();
            ready.clear();
            try {
                in.close();  // also wakes a worker waiting in read()
            } finally {
                try {
                    worker.join(2000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }
}
