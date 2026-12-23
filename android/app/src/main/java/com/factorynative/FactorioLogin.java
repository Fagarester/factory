package com.factorynative;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;

import in.dragonbra.javasteam.steam.handlers.steamauthticket.SteamAuthTicket;
import in.dragonbra.javasteam.steam.handlers.steamauthticket.TicketInfo;
import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * The game's own sign-in (its updates, mods, online games) by the Steam account, as the Steam version of the game does
 * it (AuthServerConnector::steamLogin): a ticket from Steam made out to factorio.com, which answers with the name and
 * the key the game keeps in player-data.json. The game reads that file at its start and writes it over at its end: it is
 * put there before a start. The file is in the app's own storage, not in the game folder.
 */
final class FactorioLogin {
    private static final int GAME = 427520;
    private static final String SERVER = "https://auth.factorio.com/", TO = "factorio-7k0ULnCvaL";  // whom the ticket is for

    /** What the menu tells a missing name by (gameError). */
    static final String NO_NAME = "no name";

    private FactorioLogin() {}

    /** factorio.com said no; the text is its own. */
    static final class Refused extends IOException {
        Refused(String why) {
            super(why);
        }
    }

    /** {name, key} from factorio.com for the account the link is logged on with; Refused(NO_NAME): it has no name there yet. */
    static String[] fetch(SteamLink link) throws IOException {
        return ask(link, "api-steam-login", "require_game_ownership", "true");
    }

    /** The account's name at factorio.com, chosen by the player: made, and signed in with. */
    static String[] create(SteamLink link, String name) throws IOException {
        return ask(link, "create-steam-user", "username", name);
    }

    private static String[] ask(SteamLink link, String what, String field, String value) throws IOException {
        TicketInfo t = SteamLink.get(link.client.getHandler(SteamAuthTicket.class).getAuthTicketForWebApi(GAME, TO), 40);
        try {
            FormBody b = new FormBody.Builder().add("api_version", "6").add(field, value)
                    .add("steam_id", Long.toUnsignedString(link.client.getSteamID().convertToUInt64()))
                    .add("auth_ticket", SteamSaves.hex(t.getTicket())).build();
            try (Response r = new OkHttpClient().newCall(new Request.Builder().url(SERVER + what).post(b).build()).execute()) {
                return answer(r.code(), r.body().string());
            }
        } finally {
            t.close();
        }
    }

    static String[] answer(int code, String s) throws IOException {
        try {
            JSONObject o = new JSONObject(s);
            if (!o.optString("token").isEmpty()) return new String[] {o.optString("username"), o.getString("token")};
            if (o.has("account_exists") && !o.getBoolean("account_exists")) throw new Refused(NO_NAME);
            throw new Refused(o.optString("message", "factorio.com: " + code));
        } catch (JSONException e) {
            throw new IOException("factorio.com: " + code);
        }
    }

    /** The app's own folder for the game's player-data.json: other apps cannot open it (loader/private.c sends the game there). */
    static File own(Context c) {
        return new File(c.getFilesDir(), "player");
    }

    /** Before the game's start: its data in the app's own folder, and the sign-in kept from Steam into it, when it has none. */
    static void apply(Context c, File game) {
        File own = own(c);
        try {
            if (!own.isDirectory() && !own.mkdirs()) throw new IOException("no folder");
            GameFile.takeIn(game, own);
            String[] k = SteamAccount.game(c);
            if (k != null && !GameFile.signedIn(own)) GameFile.put(new File(own, GameFile.NAME_OF), k[0], k[1]);
        } catch (IOException e) {
            android.util.Log.w("FNative", "player-data.json: " + e);
        }
    }

    static boolean signedIn(Context c, File game) {
        return GameFile.signedIn(own(c)) || GameFile.signedIn(game);  // the game's folder: until the next start
    }
}
