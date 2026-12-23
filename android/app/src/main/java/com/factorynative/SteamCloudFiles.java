package com.factorynative;

import in.dragonbra.javasteam.enums.EResult;
import in.dragonbra.javasteam.protobufs.steamclient.Enums.ECloudStoragePersistState;
import in.dragonbra.javasteam.steam.handlers.steamcloud.AppFileChangeList;
import in.dragonbra.javasteam.steam.handlers.steamcloud.AppFileInfo;
import in.dragonbra.javasteam.steam.handlers.steamcloud.AppUploadBatchResponse;
import in.dragonbra.javasteam.steam.handlers.steamcloud.FileDownloadInfo;
import in.dragonbra.javasteam.steam.handlers.steamcloud.FileUploadBlockDetails;
import in.dragonbra.javasteam.steam.handlers.steamcloud.FileUploadInfo;
import in.dragonbra.javasteam.steam.handlers.steamcloud.HttpHeaders;
import in.dragonbra.javasteam.steam.handlers.steamcloud.SteamCloud;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;

/** Factorio's saves in Steam Cloud, as the Steam client of a PC keeps them (its Auto-Cloud: %root%Factorio/saves/...). */
final class SteamCloudFiles implements SteamSaves.Cloud {
    static final int APP = 427520;
    private static final String FOLDER = "Factorio/saves/";
    // the app's cloud root on every system (its settings name the other systems' folders as the same place)
    private static final String ROOT = "%WinAppDataRoaming%";

    private final SteamCloud cloud;
    private final SteamLink link;
    private final OkHttpClient http;
    private final SteamFetch fetch;
    private final String device;
    private final long client;  // this device's number for the uploads
    private String prefix = ROOT + FOLDER;

    /** stop: ends the downloads. */
    SteamCloudFiles(SteamLink link, String device, long client, java.util.concurrent.atomic.AtomicBoolean stop) {
        cloud = link.client.getHandler(SteamCloud.class);
        this.link = link;
        this.device = device;
        this.client = client;
        http = new OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .protocols(java.util.Collections.singletonList(okhttp3.Protocol.HTTP_1_1))  // a connection for each part
                .connectionPool(new okhttp3.ConnectionPool(12, 30, TimeUnit.SECONDS)).build();
        fetch = new SteamFetch(http, Math.min(12, SteamPieces.CONNECTIONS / 2), stop);
    }

    @Override
    public List<SteamSaves.Remote> list() throws IOException {
        AppFileChangeList l = SteamLink.get(cloud.getAppFileListChange(APP, 0), 40);
        List<SteamSaves.Remote> out = new ArrayList<>();
        for (AppFileInfo f : l.getFiles()) {
            if (f.getPersistState() != ECloudStoragePersistState.k_ECloudStoragePersistStatePersisted) continue;  // forgotten, deleted
            int i = f.getPathPrefixIndex();
            String full = (i >= 0 && i < l.getPathPrefixes().size() ? l.getPathPrefixes().get(i) : "") + f.getFilename();
            int at = full.replace('\\', '/').toLowerCase(java.util.Locale.ROOT).indexOf(FOLDER.toLowerCase(java.util.Locale.ROOT));
            if (at < 0) continue;  // the blueprint storage, the settings: the game's own business
            prefix = full.substring(0, at + FOLDER.length());
            out.add(new SteamSaves.Remote(full.substring(at + FOLDER.length()).replace('\\', '/'), SteamSaves.hex(f.getShaFile()),
                    f.getRawFileSize() & 0xFFFFFFFFL, f.getTimestamp().getTime()));
        }
        return out;
    }

    @Override
    public void get(SteamSaves.Remote r, File to, java.util.function.LongConsumer came) throws IOException {
        FileDownloadInfo d = SteamLink.get(cloud.clientFileDownload(APP, prefix + r.name), 40);
        if (d.getUrlHost() == null || d.getUrlHost().isEmpty()) throw new IOException("Steam Cloud: no address of " + r.name);
        if (d.getEncrypted()) throw new IOException("Steam Cloud: " + r.name + " is encrypted");
        Request.Builder q = new Request.Builder().url((d.getUseHttps() ? "https://" : "http://") + d.getUrlHost() + d.getUrlPath());
        headers(q, d.getRequestHeaders());
        if (d.getFileSize() == d.getRawFileSize()) {
            fetch.get(q.build(), r.size, to, came);
            return;
        }
        // kept packed in the cloud when that is smaller: a zip with the one file
        File packed = new File(to.getPath() + ".z");
        try {
            long size = d.getFileSize() & 0xFFFFFFFFL;
            double grows = (double) r.size / Math.max(1, size);  // counted as unpacked
            fetch.get(q.build(), size, packed, n -> came.accept(Math.round(n * grows)));
            try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(new java.io.BufferedInputStream(new java.io.FileInputStream(packed), 1 << 16));
                 OutputStream out = new FileOutputStream(to)) {
                if (z.getNextEntry() == null) throw new IOException("Steam Cloud: an empty package of " + r.name);
                byte[] b = new byte[1 << 16];
                for (int n; (n = z.read(b)) > 0; ) out.write(b, 0, n);
            }
        } finally {
            packed.delete();
        }
    }

    @Override
    public void put(List<SteamSaves.Local> saves, Consumer<SteamSaves.Local> sent) throws IOException {
        List<String> names = new ArrayList<>();
        for (SteamSaves.Local l : saves) names.add(prefix + l.name);
        AppUploadBatchResponse batch = SteamLink.get(cloud.beginAppUploadBatch(APP, device, names, new ArrayList<>(), client, 0), 40);
        boolean all = false;
        IOException one = null;
        List<SteamSaves.Local> gone = new ArrayList<>();
        try {
            for (SteamSaves.Local l : saves)
                try {
                    if (l.size > Integer.MAX_VALUE) throw new IOException("too big");
                    if (put(l, batch.getBatchID())) gone.add(l);
                } catch (java.net.UnknownHostException | java.net.SocketException e) {
                    throw e;  // no network: the rest later
                } catch (IOException e) {  // this one is refused (too big, no room): the others still go
                    one = new IOException(l.name + ": " + e.getMessage(), e);
                }
            all = one == null;
        } finally {
            try {
                SteamLink.get(cloud.completeAppUploadBatch(APP, batch.getBatchID(), all ? EResult.OK : EResult.Fail), 30);
            } catch (IOException e) {
                if (all) throw e;
            }
        }
        // sent is what the cloud's own list has now
        java.util.Map<String, String> there = new java.util.HashMap<>();
        for (SteamSaves.Remote r : list()) there.put(r.name, r.sha);
        for (SteamSaves.Local l : gone)
            if (l.sha.equals(there.get(l.name))) sent.accept(l);
            else if (one == null) one = new IOException("Steam Cloud does not list " + l.name);
        if (one != null) throw one;
    }

    /** One save into the cloud; false: it changed while it was read (the next sync takes it). */
    private boolean put(SteamSaves.Local l, long batch) throws IOException {
        byte[] sha = bytes(l.sha);
        FileUploadInfo u = SteamLink.get(cloud.beginFileUpload(APP, (int) l.size, (int) l.size, sha, new Date(l.time), prefix + l.name,
                -1, 0, false, false, null, batch, link.scope()), 40);
        if (u.getBlockRequests().isEmpty()) return true;  // the cloud has these very bytes
        boolean ok = false;
        try {
            for (FileUploadBlockDetails b : u.getBlockRequests()) send(l, b);
            ok = l.file.length() == l.size && l.file.lastModified() == l.time;
        } finally {
            boolean in = SteamLink.get(cloud.commitFileUpload(ok, APP, sha, prefix + l.name), 60);
            if (ok && !in) throw new IOException("Steam Cloud did not take it");
        }
        return ok;
    }

    private void send(SteamSaves.Local l, FileUploadBlockDetails b) throws IOException {
        byte[] given = b.getExplicitBodyData();
        long from = b.getBlockOffset(), n = b.getBlockLength() > 0 ? b.getBlockLength() : l.size - from;
        String type = null;
        for (HttpHeaders h : b.getRequestHeaders()) if (h.getName().equalsIgnoreCase("Content-Type")) type = h.getValue();
        MediaType media = type == null ? null : MediaType.parse(type);
        RequestBody body = given != null && given.length > 0 ? RequestBody.create(given, media) : new RequestBody() {
            @Override
            public MediaType contentType() {
                return media;
            }

            @Override
            public long contentLength() {
                return n;
            }

            @Override
            public void writeTo(BufferedSink out) throws IOException {
                try (RandomAccessFile f = new RandomAccessFile(l.file, "r")) {
                    f.seek(from);
                    byte[] d = new byte[1 << 16];
                    for (long left = n; left > 0; ) {
                        int k = f.read(d, 0, (int) Math.min(d.length, left));
                        if (k < 0) throw new IOException("the save got shorter");
                        out.write(d, 0, k);
                        left -= k;
                    }
                }
            }
        };
        Request.Builder q = new Request.Builder().url((b.getUseHttps() ? "https://" : "http://") + b.getUrlHost() + b.getUrlPath());
        headers(q, b.getRequestHeaders());
        // Steam's numbers of the methods (EHTTPMethod): 3 POST, 4 PUT
        q.method(b.getHttpMethod() == 3 ? "POST" : "PUT", body);
        try (Response a = http.newCall(q.build()).execute()) {
            if (!a.isSuccessful()) throw new IOException("Steam Cloud: " + a.code());
        }
    }

    private static void headers(Request.Builder q, List<HttpHeaders> h) {
        for (HttpHeaders x : h)
            if (!x.getName().equalsIgnoreCase("Content-Length") && !x.getName().equalsIgnoreCase("Host") && !x.getName().equalsIgnoreCase("Content-Type"))
                q.addHeader(x.getName(), x.getValue());
    }

    private static byte[] bytes(String hex) {
        byte[] b = new byte[hex.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        return b;
    }
}
