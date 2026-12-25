package com.factorynative;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * The Steam account signed in to (SteamSetup) and the choices of the saves' sync. Steam's key for this device lies
 * encrypted, its cipher key in Android's keystore; the password is never kept. Read by both processes.
 */
final class SteamAccount {
    private static final String ALIAS = "steam";

    private SteamAccount() {}

    @SuppressWarnings("deprecation")
    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("steam", Context.MODE_MULTI_PROCESS);
    }

    static boolean signedIn(Context c) {
        return prefs(c).contains("token");
    }

    static String name(Context c) {
        return prefs(c).getString("account", "");
    }

    static void keep(Context c, SteamLink.Key k) throws java.io.IOException {
        if (!k.account.equalsIgnoreCase(name(c))) {  // what the other one was to get is not this one's
            SteamAwards.nothing(c);
            SteamAwards.kept(c).delete();
        }
        SharedPreferences.Editor e = prefs(c).edit().putString("account", k.account).putString("token", seal(k.token));
        if (k.guard != null) e.putString("guard", seal(k.guard));
        if (!e.commit()) throw new java.io.IOException("cannot store the sign-in");
    }

    /** What was kept, or null: not signed in (or the keystore lost its key: sign in again). */
    static SteamLink.Key key(Context c) {
        SharedPreferences p = prefs(c);
        String t = open(p.getString("token", null));
        return t == null ? null : new SteamLink.Key(p.getString("account", ""), t, open(p.getString("guard", null)));
    }

    /** Signed out on this device; the guard stays (the next sign-in needs no code), the saves stay. */
    static void forget(Context c) {
        prefs(c).edit().remove("token").remove("gameKey").commit();
        SteamAwards.nothing(c);
        SteamAwards.kept(c).delete();
    }

    /** Steam wants a new sign-in: what waits to be sent stays for it. */
    static void expired(Context c) {
        prefs(c).edit().remove("token").remove("gameKey").commit();
    }

    /** The game's own sign-in got by this account (FactorioLogin): {name, key}, or null. */
    static String[] game(Context c) {
        String k = open(prefs(c).getString("gameKey", null));
        return k == null ? null : new String[] {prefs(c).getString("gameName", ""), k};
    }

    static void keepGame(Context c, String[] nameKey) throws java.io.IOException {
        prefs(c).edit().putString("gameName", nameKey[0]).putString("gameKey", seal(nameKey[1])).putLong("gameKeyAt", System.currentTimeMillis()).commit();
    }

    /** This device's number for the cloud's uploads. */
    static long client(Context c) {
        SharedPreferences p = prefs(c);
        long n = p.getLong("client", 0);
        if (n == 0) p.edit().putLong("client", n = new java.security.SecureRandom().nextLong() >>> 1 | 1).commit();
        return n;
    }

    /** As Steam shows this device. */
    static String device() {
        return "FNative (" + android.os.Build.MODEL + ")";
    }

    /** What is remembered of this account's last sync. */
    static File state(Context c) {
        return new File(c.getFilesDir(), "steam-saves-" + Integer.toHexString(name(c).hashCode()) + ".json");
    }

    static boolean syncOn(Context c) {
        return signedIn(c) && prefs(c).getBoolean("sync", true);
    }

    static boolean autosavesAnywhere(Context c) {
        return prefs(c).getBoolean("autosavesMobile", false);
    }

    // ---------------------------------------------------------------- the seal

    private static SecretKey secret() throws Exception {
        KeyStore s = KeyStore.getInstance("AndroidKeyStore");
        s.load(null);
        if (s.containsAlias(ALIAS)) return (SecretKey) s.getKey(ALIAS, null);
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }

    private static String seal(String s) throws java.io.IOException {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, secret());
            byte[] iv = c.getIV(), d = c.doFinal(s.getBytes(StandardCharsets.UTF_8)), all = new byte[1 + iv.length + d.length];
            all[0] = (byte) iv.length;
            System.arraycopy(iv, 0, all, 1, iv.length);
            System.arraycopy(d, 0, all, 1 + iv.length, d.length);
            return Base64.encodeToString(all, Base64.NO_WRAP);
        } catch (Exception e) {
            throw new java.io.IOException("Android keystore: " + e, e);
        }
    }

    private static String open(String s) {
        if (s == null) return null;
        try {
            byte[] all = Base64.decode(s, Base64.NO_WRAP);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, secret(), new GCMParameterSpec(128, all, 1, all[0]));
            return new String(c.doFinal(all, 1 + all[0], all.length - 1 - all[0]), StandardCharsets.UTF_8);
        } catch (Exception e) {
            android.util.Log.w("FNative", "Steam: the kept sign-in cannot be read: " + e.getClass().getSimpleName());
            return null;
        }
    }
}
