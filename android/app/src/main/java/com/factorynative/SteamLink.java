package com.factorynative;

import in.dragonbra.javasteam.enums.EOSType;
import in.dragonbra.javasteam.enums.EResult;
import in.dragonbra.javasteam.networking.steam3.ProtocolTypes;
import in.dragonbra.javasteam.steam.authentication.AuthPollResult;
import in.dragonbra.javasteam.steam.authentication.AuthSession;
import in.dragonbra.javasteam.steam.authentication.AuthSessionDetails;
import in.dragonbra.javasteam.steam.authentication.AuthenticationException;
import in.dragonbra.javasteam.steam.authentication.IAuthenticator;
import in.dragonbra.javasteam.steam.authentication.QrAuthSession;
import in.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails;
import in.dragonbra.javasteam.steam.handlers.steamuser.SteamUser;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager;
import in.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration;

import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import kotlinx.coroutines.Deferred;
import kotlinx.coroutines.future.FutureKt;

/**
 * A connection to Steam (JavaSteam): signing in with a name and password or a QR code, logging on with the key kept from
 * then. The password goes to Steam only and is kept nowhere. All calls wait (not for the UI thread). No Android here.
 */
final class SteamLink implements Closeable {
    /** The kept key is no longer good (signed out elsewhere, expired): sign in again. */
    static final class Denied extends IOException {
        Denied(String why) {
            super(why);
        }
    }

    /** Steam ended the connection in the middle of something: worth another try. */
    static final class Lost extends IOException {
        Lost() {
            super("Steam: disconnected");
        }
    }

    /**
     * The number of a log-on. Steam keeps one of a number: a second one logs the first off (the saves' sync at the game's
     * end and an update did that to each other), so each has its own; the PC client's is its address, another range.
     */
    private static final java.util.concurrent.atomic.AtomicInteger NEXT =
            new java.util.concurrent.atomic.AtomicInteger(0x464e0000 | new java.security.SecureRandom().nextInt(0x8000));

    /** Asked while signing in, on the signing thread. */
    interface Guard {
        /** A code: from an email to `email`, or (null) from the Steam app; wrong: the last one was. Null: given up. */
        String code(String email, boolean wrong);

        /** The Steam app shows a question: to be allowed there. */
        void confirmInApp();
    }

    /** What is kept of a sign-in. */
    static final class Key {
        final String account, token, guard;  // guard: this device is known to Steam Guard (may be null)

        Key(String account, String token, String guard) {
            this.account = account;
            this.token = token;
            this.guard = guard;
        }
    }

    final SteamClient client;
    /** Answers to stored achievements (SteamAchievements). */
    final SteamAchievements.Store store = new SteamAchievements.Store();
    private final Thread loop;
    private final String device;
    private volatile boolean closed;
    private volatile CompletableFuture<Void> connected = new CompletableFuture<>();
    private volatile CompletableFuture<EResult> loggedOn = new CompletableFuture<>();

    private SteamLink(ProtocolTypes way, String device) {
        this.device = device;
        client = new SteamClient(SteamConfiguration.create(b -> b.withProtocolTypes(way).withConnectionTimeout(12000L)));
        // before the connection: the library goes through its handlers on the network thread, one added later breaks that off
        // (ConcurrentModificationException, "disconnected")
        client.addHandler(store);
        CallbackManager m = new CallbackManager(client);
        m.subscribe(ConnectedCallback.class, c -> connected.complete(null));
        m.subscribe(DisconnectedCallback.class, c -> {
            IOException e = new Lost();
            connected.completeExceptionally(e);
            loggedOn.completeExceptionally(e);
        });
        m.subscribe(LoggedOnCallback.class, c -> loggedOn.complete(c.getResult()));
        loop = new Thread(() -> {
            while (!closed) m.runWaitCallbacks(300L);
        }, "steam-callbacks");
        loop.setDaemon(true);
        loop.start();
    }

    static {  // the library asks for the full Bouncy Castle by name; Android's own has less under the same one
        java.security.Security.removeProvider("BC");
        java.security.Security.addProvider(new org.bouncycastle.jce.provider.BouncyCastleProvider());
    }

    /** Connected: over TCP, else (a network that lets only the web through) over a web socket. */
    static SteamLink open(String device) throws IOException {
        IOException last = null;
        for (ProtocolTypes way : new ProtocolTypes[] {ProtocolTypes.TCP, ProtocolTypes.WEB_SOCKET, ProtocolTypes.TCP}) {
            SteamLink l = new SteamLink(way, device);
            try {
                l.client.connect();
                get(l.connected, 15);
                return l;
            } catch (IOException e) {
                last = e;
                l.close();
            }
        }
        throw last;
    }

    // ---------------------------------------------------------------- signing in

    /** With the name and password; known: the guard of an earlier Key (or null). */
    Key signIn(String name, String password, String known, Guard guard) throws IOException {
        AuthSessionDetails d = details();
        d.username = name;
        d.password = password;
        d.guardData = known;
        d.authenticator = new IAuthenticator() {
            @Override
            public CompletableFuture<String> getDeviceCode(boolean wrong) {
                return code(guard, null, wrong);
            }

            @Override
            public CompletableFuture<String> getEmailCode(String email, boolean wrong) {
                return code(guard, email == null ? "" : email, wrong);
            }

            @Override
            public CompletableFuture<Boolean> acceptDeviceConfirmation() {
                guard.confirmInApp();
                return CompletableFuture.completedFuture(true);
            }
        };
        try {
            return finish(get(client.getAuthentication().beginAuthSessionViaCredentials(d), 40), known);
        } catch (AuthenticationException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    private static CompletableFuture<String> code(Guard g, String email, boolean wrong) {
        return CompletableFuture.supplyAsync(() -> {
            String c = g.code(email, wrong);
            if (c == null) throw new java.util.concurrent.CancellationException();
            return c.trim();
        });
    }

    /** With a QR code the Steam app of another phone reads; url: the code to show, again whenever it changes. */
    Key signInByQr(java.util.function.Consumer<String> url) throws IOException {
        try {
            QrAuthSession s = get(client.getAuthentication().beginAuthSessionViaQR(details()), 40);
            s.setChallengeUrlChanged(q -> url.accept(q.getChallengeUrl()));
            url.accept(s.getChallengeUrl());
            return finish(s, null);
        } catch (AuthenticationException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    private AuthSessionDetails details() {
        AuthSessionDetails d = new AuthSessionDetails();
        d.deviceFriendlyName = device;
        d.persistentSession = true;
        return d;
    }

    private Key finish(AuthSession s, String known) throws IOException {
        try {
            AuthPollResult r = get(s.pollingWaitForResult(), 300);
            return new Key(r.getAccountName(), r.getRefreshToken(), r.getNewGuardData() != null ? r.getNewGuardData() : known);
        } catch (AuthenticationException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    // ---------------------------------------------------------------- logging on

    void logOn(Key k) throws IOException {
        LogOnDetails d = new LogOnDetails();
        d.setUsername(k.account);
        d.setAccessToken(k.token);
        d.setShouldRememberPassword(true);
        d.setLoginID(NEXT.incrementAndGet());
        d.setMachineName(device);
        d.setClientOSType(EOSType.AndroidUnknown);
        user().logOn(d);
        result(true);
    }

    void logOnAnonymous() throws IOException {
        user().logOnAnonymous();
        result(false);
    }

    private void result(boolean key) throws IOException {
        EResult r = get(loggedOn, 30);
        if (r == EResult.OK) return;
        if (key && (r == EResult.InvalidPassword || r == EResult.AccessDenied || r == EResult.Expired || r == EResult.Revoked
                || r == EResult.InvalidLoginAuthCode || r == EResult.AccountLogonDenied)) throw new Denied(r.name());
        throw new IOException("Steam: " + r.name());
    }

    /** For the library's calls that want one. */
    kotlinx.coroutines.CoroutineScope scope() {
        return client.getDefaultScope$javasteam();
    }

    private SteamUser user() {
        return client.getHandler(SteamUser.class);
    }

    @Override
    public void close() {
        if (closed) return;
        try {
            client.disconnect();
        } catch (RuntimeException ignored) {
        }
        closed = true;
    }

    // ---------------------------------------------------------------- waiting

    static <T> T get(Deferred<T> d, int seconds) throws IOException {
        return get(FutureKt.asCompletableFuture(d), seconds);
    }

    /** Its value, waited for at most so long; what went wrong as an IOException. */
    static <T> T get(java.util.concurrent.Future<T> f, int seconds) throws IOException {
        try {
            return f.get(seconds, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            Throwable c = e.getCause() != null ? e.getCause() : e;
            if (c instanceof java.util.concurrent.CompletionException && c.getCause() != null) c = c.getCause();
            if (c instanceof IOException) throw (IOException) c;
            throw new IOException(c.getMessage() != null ? c.getMessage() : c.toString(), c);
        } catch (TimeoutException e) {
            f.cancel(true);
            throw new IOException("Steam: no answer");
        } catch (java.util.concurrent.CancellationException e) {
            throw new Lost();  // the library drops what was asked when the connection ends
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new java.io.InterruptedIOException();
        }
    }
}
