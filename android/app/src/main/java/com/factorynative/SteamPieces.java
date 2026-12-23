package com.factorynative;

import com.github.luben.zstd.Zstd;

import in.dragonbra.javasteam.steam.cdn.Server;
import in.dragonbra.javasteam.types.ChunkData;
import in.dragonbra.javasteam.util.ZipUtil;
import in.dragonbra.javasteam.util.stream.MemoryStream;

import org.tukaani.xz.ArrayCache;
import org.tukaani.xz.BasicArrayCache;
import org.tukaani.xz.LZMAInputStream;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.TimeUnit;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import okhttp3.ConnectionPool;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;

/**
 * The pieces of a depot's files from Steam's servers: loaded over many connections at once, decrypted, unpacked, checked.
 * In the place of the library's own, which refuses a piece whose packed form is the longer one (pictures, sounds), keeps
 * to five requests a server and decrypts without the processor's AES. No Android here.
 */
final class SteamPieces {
    /** 32, fewer where the app is given little memory: each holds a piece, a megabyte. */
    static final int CONNECTIONS = (int) Math.max(6, Math.min(32, Runtime.getRuntime().maxMemory() / (8 << 20)));
    private static final int AT_ONCE = 8;  // servers in use; the others stand by

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .protocols(Collections.singletonList(Protocol.HTTP_1_1))  // a connection each: over one shared by all it is slow
            .connectionPool(new ConnectionPool(CONNECTIONS, 30, TimeUnit.SECONDS))
            .connectTimeout(6, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).callTimeout(40, TimeUnit.SECONDS).build();

    private static final class Source {
        final String url;
        int busy;
        double cost = 0.1;  // seconds a megabyte, of late

        Source(Server s) {
            String host = s.getVHost() != null ? s.getVHost() : s.getHost();
            url = (s.getProtocol() == Server.ConnectionProtocol.HTTP ? "http://" : "https://") + host + ":" + s.getPort() + "/depot/";
        }
    }

    /** What a thread reuses from piece to piece: a loading one the packed bytes, an unpacking one the plain. */
    static final class Room {
        byte[] bytes = new byte[0];

        byte[] of(int size) {
            if (bytes.length < size) {
                bytes = null;  // not both at once
                bytes = new byte[size];
            }
            return bytes;
        }
    }

    interface Use {
        void with(byte[] plain) throws IOException;
    }

    private final List<Source> sources = new ArrayList<>();  // the best first
    /** The unpacking's rooms, one a processor core: however many pieces are on the way, no more are unpacked at once. */
    private final LinkedBlockingDeque<Room> cores = new LinkedBlockingDeque<>();
    private final ArrayCache windows = new BasicArrayCache() {
        @Override
        public byte[] getByteArray(int size, boolean zeros) {
            byte[] b = super.getByteArray(size, zeros);
            b[b.length - 1] = 0;  // xz 1.7 takes it for the byte before the first and does not clear a used window
            return b;
        }
    };

    SteamPieces(List<Server> servers) {
        long n = Math.min(Runtime.getRuntime().availableProcessors() - 1, Runtime.getRuntime().maxMemory() / (16 << 20));
        for (int i = 0; i < Math.max(2, n); i++) cores.add(new Room());
        boolean safe = false;  // Android lets no plain http through
        for (Server s : servers) safe |= s.getProtocol() != Server.ConnectionProtocol.HTTP;
        for (Server s : servers) if (!safe || s.getProtocol() != Server.ConnectionProtocol.HTTP) sources.add(new Source(s));
    }

    /** One try of a piece: its bytes, checked, are given to `to`. A server that fails goes to the end of the row. */
    void load(int depot, ChunkData c, byte[] key, Room packed, Use to) throws IOException, InterruptedException {
        Source s = take();
        long t = System.nanoTime();
        boolean ok = false;
        try {
            fetch(s.url + depot + "/chunk/" + hex(c.getChunkID()), c.getCompressedLength(), packed.of(c.getCompressedLength()));
            ok = true;
        } finally {
            give(s, ok, (System.nanoTime() - t) / 1e9 / Math.max(0.1, c.getCompressedLength() / 1e6));
        }
        room(plain -> {
            byte[] b = plain.of(c.getUncompressedLength());
            unpack(c, key, packed.bytes, b);
            to.with(b);
        });
    }

    interface InRoom {
        void run(Room plain) throws IOException;
    }

    /** With one of the unpacking's rooms, when one is free. */
    void room(InRoom r) throws IOException, InterruptedException {
        Room plain = cores.takeFirst();  // the last used: the others may never need their megabyte
        try {
            r.run(plain);
        } finally {
            if (plain.bytes == null) plain.bytes = new byte[0];
            cores.addFirst(plain);
        }
    }

    private synchronized Source take() {
        Source best = null;
        for (Source s : sources.subList(0, Math.min(AT_ONCE, sources.size())))
            if (best == null || (s.busy + 1) * s.cost < (best.busy + 1) * best.cost) best = s;
        best.busy++;
        return best;
    }

    private synchronized void give(Source s, boolean ok, double cost) {
        s.busy--;
        s.cost = ok ? s.cost * 0.8 + cost / (s.busy + 1) * 0.2 : 0.1;
        if (!ok && sources.remove(s)) sources.add(s);
    }

    private static void fetch(String url, int size, byte[] to) throws IOException {
        try (Response r = HTTP.newCall(new Request.Builder().url(url).build()).execute()) {
            if (!r.isSuccessful()) throw new IOException("Steam: server " + r.code());
            InputStream in = r.body().byteStream();
            int n = 0;
            for (int k; n < size && (k = in.read(to, n, size - n)) > 0; ) n += k;
            if (n != size || in.read() >= 0) throw new IOException("Steam: a piece of another size");
        }
    }

    /** d (the piece as it came; it is lost) into plain. */
    private void unpack(ChunkData c, byte[] key, byte[] d, byte[] plain) throws IOException {
        int size = c.getUncompressedLength(), n = decrypt(d, c.getCompressedLength(), key);
        long got = 0;
        if (n > 23 && d[0] == 'V' && d[1] == 'S' && d[2] == 'Z' && d[3] == 'a')  // 8 bytes before the frame, 15 after
            try {
                got = Zstd.decompressByteArray(plain, 0, size, d, 8, n - 23);
            } catch (RuntimeException e) {
                throw new IOException("Steam: a broken piece", e);
            }
        else if (n > 22 && d[0] == 'V' && d[1] == 'Z' && d[2] == 'a') got = lzma(d, n, plain, size);
        else if (n > 16 && d[0] == 'P' && d[1] == 'K' && d[2] == 3 && d[3] == 4) {
            byte[] out = new byte[size];
            try (MemoryStream m = new MemoryStream(d, 0, n)) {
                got = ZipUtil.decompress(m, out, false);
            } catch (RuntimeException e) {
                throw new IOException("Steam: a broken piece", e);
            }
            System.arraycopy(out, 0, plain, 0, size);
        } else throw new IOException("Steam: a piece packed in an unknown way");
        if (got != size || SteamDepot.sum(plain, size) != c.getChecksum()) throw new IOException("Steam: a broken piece");
    }

    /**
     * "VZa", 4 bytes, the LZMA properties, the window's size, the stream, 10 bytes. The window is never more than the
     * piece: the 8 MB it is packed with (the library takes them for every thread) filled the app's memory.
     */
    private int lzma(byte[] d, int n, byte[] out, int size) throws IOException {
        int window = d[8] & 255 | (d[9] & 255) << 8 | (d[10] & 255) << 16 | (d[11] & 255) << 24;
        if (window < 0 || window > size) window = size;
        if (NativeXz.available()) return NativeXz.lzma(d, 12, n - 22, d[7] & 255, Math.max(4096, window), out, size) ? size : 0;
        try (LZMAInputStream in = new LZMAInputStream(new ByteArrayInputStream(d, 12, n - 22), size, d[7], Math.max(4096, window), null, windows)) {
            int got = 0;
            for (int k; got < size && (k = in.read(out, got, size - got)) > 0; ) got += k;
            return got;
        }
    }

    /** In place, to the beginning of d; how many bytes. The first 16 are the IV (ECB), the rest CBC. */
    private static int decrypt(byte[] d, int size, byte[] key) throws IOException {
        if (size < 32 || size % 16 != 0) throw new IOException("Steam: a broken piece");
        try {
            SecretKeySpec k = new SecretKeySpec(key, "AES");
            Cipher ecb = aes("AES/ECB/NoPadding"), cbc = aes("AES/CBC/NoPadding");
            ecb.init(Cipher.DECRYPT_MODE, k);
            cbc.init(Cipher.DECRYPT_MODE, k, new IvParameterSpec(ecb.doFinal(d, 0, 16)));
            int n = cbc.doFinal(d, 16, size - 16, d, 0), pad = d[n - 1];
            if (pad < 1 || pad > 16) throw new IOException("Steam: a broken piece");
            return n - pad;
        } catch (GeneralSecurityException e) {
            throw new IOException("Steam: a broken piece", e);
        }
    }

    /** The system's own (by the processor's AES), not Bouncy Castle's. */
    private static Cipher aes(String how) throws GeneralSecurityException {
        for (String p : new String[] {"AndroidOpenSSL", "SunJCE"})
            if (java.security.Security.getProvider(p) != null)
                try {
                    return Cipher.getInstance(how, p);
                } catch (GeneralSecurityException ignored) {
                }
        return Cipher.getInstance(how);
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16));
        return s.toString();
    }
}
