package com.factorynative;

import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import okhttp3.*;

/** SteamFetch against servers that give parts, give none, refuse them, cut them off. */
public final class FetchTest {
    static int n;
    static void is(boolean ok, String what) { n++; if (!ok) throw new AssertionError(what); }

    public static void main(String[] a) throws Exception {
        byte[] data = new byte[50_000_123]; new Random(1).nextBytes(data);
        AtomicInteger parts = new AtomicInteger(), whole = new AtomicInteger(), now = new AtomicInteger(), most = new AtomicInteger(), cuts = new AtomicInteger();
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); s.setExecutor(Executors.newCachedThreadPool());
        s.createContext("/", x -> {
            String r = x.getRequestHeaders().getFirst("Range"), how = x.getRequestURI().getPath();
            most.accumulateAndGet(now.incrementAndGet(), Math::max);
            try (OutputStream o = x.getResponseBody()) {
                if (r == null || how.equals("/none")) { whole.incrementAndGet(); x.sendResponseHeaders(200, data.length); o.write(data); return; }
                if (how.equals("/refused")) { x.sendResponseHeaders(403, -1); return; }
                parts.incrementAndGet();
                String[] p = r.substring(6).split("-"); int f = Integer.parseInt(p[0]), t = Integer.parseInt(p[1]);
                x.getResponseHeaders().set("Content-Range", "bytes " + f + "-" + t + "/" + data.length);
                x.sendResponseHeaders(206, t - f + 1);
                if (how.equals("/cut") && f > 0 && cuts.getAndIncrement() < 2) { o.write(data, f, 1000); return; }
                Thread.sleep(50); o.write(data, f, t - f + 1);
            } catch (InterruptedException | IOException e) { } finally { now.decrementAndGet(); }
        });
        s.start();
        OkHttpClient http = new OkHttpClient.Builder().protocols(List.of(Protocol.HTTP_1_1)).readTimeout(5, TimeUnit.SECONDS).build();
        File to = File.createTempFile("fetch", null); AtomicBoolean stop = new AtomicBoolean(); AtomicLong came = new AtomicLong();
        String u = "http://127.0.0.1:" + s.getAddress().getPort();
        for (String how : new String[] {"/parts", "/cut", "/none", "/refused"}) {
            came.set(0); parts.set(0); whole.set(0); most.set(0);
            new SteamFetch(http, 12, stop).get(new Request.Builder().url(u + how).build(), data.length, to, came::addAndGet);
            is(Arrays.equals(Files.readAllBytes(to.toPath()), data), how + ": the same bytes"); is(came.get() >= data.length, how + ": counted");
            is(how.equals("/parts") || how.equals("/cut") ? whole.get() == 0 && most.get() > 1 : whole.get() > 0, how + ": as it should " + parts + " " + whole + " " + most);
        }
        most.set(0); new SteamFetch(http, 2, stop).get(new Request.Builder().url(u + "/parts").build(), data.length, to, came::addAndGet); is(most.get() <= 3, "no more connections than allowed: " + most);
        stop.set(true);
        try { new SteamFetch(http, 12, stop).get(new Request.Builder().url(u + "/parts").build(), data.length, to, came::addAndGet); throw new AssertionError("not stopped"); } catch (IOException e) { is("cancelled".equals(e.getMessage()), "stopped"); }
        System.out.println("ALL OK (" + n + " checks)"); System.exit(0);
    }
}
