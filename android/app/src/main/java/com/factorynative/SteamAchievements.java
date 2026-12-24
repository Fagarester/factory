package com.factorynative;

import in.dragonbra.javasteam.base.ClientMsgProtobuf;
import in.dragonbra.javasteam.enums.EMsg;
import in.dragonbra.javasteam.enums.EResult;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserverUserstats.CMsgClientStoreUserStats2;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserverUserstats.CMsgClientStoreUserStatsResponse;
import in.dragonbra.javasteam.steam.handlers.steamuserstats.AchievementBlocks;
import in.dragonbra.javasteam.steam.handlers.steamuserstats.Stats;
import in.dragonbra.javasteam.steam.handlers.steamuserstats.SteamUserStats;
import in.dragonbra.javasteam.steam.handlers.steamuserstats.callback.UserStatsCallback;
import in.dragonbra.javasteam.types.KeyValue;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The account's achievements in Factorio. Names, texts, icons and the counters' ends come from Steam's open list (in the
 * player's language); what is reached and how far the counters are, from the account's own stats. No Android here.
 */
final class SteamAchievements {
    private static final int APP = 427520;
    private static final String LIST = "https://api.steampowered.com/IPlayerService/GetGameAchievements/v1/?appid=" + APP + "&language=";
    static final String ICONS = "https://shared.akamai.steamstatic.com/community_assets/images/apps/" + APP + "/";

    private SteamAchievements() {}

    // ---------------------------------------------------------------- telling Steam of one the game has given

    /** Steam's answers to what is stored. */
    static final class Store extends in.dragonbra.javasteam.steam.handlers.ClientMsgHandler {
        final java.util.concurrent.BlockingQueue<CMsgClientStoreUserStatsResponse.Builder> answers = new java.util.concurrent.LinkedBlockingQueue<>();

        CMsgClientStoreUserStatsResponse.Builder send(int crc, int stat, int value) throws IOException {
            ClientMsgProtobuf<CMsgClientStoreUserStats2.Builder> m = new ClientMsgProtobuf<>(CMsgClientStoreUserStats2.class, EMsg.ClientStoreUserStats2);
            m.setSourceJobID(client.getNextJobID());
            long me = client.getSteamID().convertToUInt64();
            m.getBody().setGameId(APP).setSettorSteamId(me).setSetteeSteamId(me).setCrcStats(crc)
                    .addStats(CMsgClientStoreUserStats2.Stats.newBuilder().setStatId(stat).setStatValue(value));
            answers.clear();
            client.send(m);
            try {
                CMsgClientStoreUserStatsResponse.Builder r = answers.poll(30, java.util.concurrent.TimeUnit.SECONDS);
                if (r == null) throw new IOException("Steam: no answer");
                return r;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new java.io.InterruptedIOException();
            }
        }

        @Override
        public void handleMsg(in.dragonbra.javasteam.base.IPacketMsg p) {
            if (p.getMsgType() != EMsg.ClientStoreUserStatsResponse) return;
            ClientMsgProtobuf<CMsgClientStoreUserStatsResponse.Builder> r = new ClientMsgProtobuf<>(CMsgClientStoreUserStatsResponse.class, p);
            if (r.getBody().getGameId() == APP) answers.add(r.getBody());
        }
    }

    /** {its block, its place in it, the block's bits now}, or null: the account's schema has no such one. */
    static int[] place(String name, List<Stats> stats, KeyValue schema) {
        for (KeyValue s : schema.get("stats").getChildren()) {
            if (s.getName() == null || !s.getName().matches("\\d+")) continue;
            for (KeyValue b : s.get("bits").getChildren()) {
                String at = b.get("bit").getValue() != null ? b.get("bit").getValue() : b.getName();
                if (!name.equals(b.get("name").getValue()) || at == null || !at.matches("\\d{1,2}") || Integer.parseInt(at) > 31) continue;
                int id = Integer.parseInt(s.getName()), bits = 0;
                for (Stats x : stats) if (x.getStatId() == id) bits = x.getStatValue();
                return new int[] {id, Integer.parseInt(at), bits};
            }
        }
        return null;
    }

    /** One achievement for this account; true: Steam has it from now, false: it had it already. Nothing else is changed. */
    static boolean unlock(SteamLink link, String name) throws IOException {
        for (int i = 0; ; i++) {
            UserStatsCallback c = SteamLink.get(link.client.getHandler(SteamUserStats.class).getUserStats(APP, link.client.getSteamID()).toFuture(), 40);
            if (c.getResult() != EResult.OK || c.getSchema().isEmpty()) throw new IOException("Steam: achievements " + c.getResult());
            int[] p = place(name, c.getStats(), c.getSchemaKeyValues());
            if (p == null) throw new IOException("Steam does not know " + name);
            if ((p[2] >>> p[1] & 1) != 0) return i > 0;  // read again after the store: it is there
            if (i == 3) throw new IOException("Steam did not take it");
            CMsgClientStoreUserStatsResponse.Builder r = link.store.send(c.getCrcStats(), p[0], p[2] | 1 << p[1]);
            if (r.getEresult() != EResult.OK.code() && !r.getStatsOutOfDate()) throw new IOException("Steam: " + EResult.from(r.getEresult()));
        }
    }

    /** One, as shown. */
    static final class One {
        String id, name, text, icon, grey;  // id: the game's own name of it
        long time;       // when it was reached, seconds; 0: not yet
        long have, all;  // its counter; all 0: it has none. have -1: Steam does not tell
        double share;    // of the players who have it, %
        boolean spaceAge;  // the expansion's
    }

    /** Steam's name of the language; what it has not got (or has back to front: Arabic) in English. */
    static String language(String code) {
        switch (code) {
            case "ru": return "russian";
            case "uk": return "ukrainian";
            case "de": return "german";
            case "fr": return "french";
            case "es": return "spanish";
            case "it": return "italian";
            case "pt": return "brazilian";
            case "pl": return "polish";
            case "cs": return "czech";
            case "nl": return "dutch";
            case "zh": return "schinese";
            default: return "english";
        }
    }

    static String listUrl(String code) {
        return LIST + language(code);
    }

    /** The open list with what this account has, to be kept. */
    static String fetch(SteamLink link, String list) throws IOException {
        UserStatsCallback c = SteamLink.get(link.client.getHandler(SteamUserStats.class).getUserStats(APP, link.client.getSteamID()).toFuture(), 40);
        if (c.getResult() != EResult.OK) throw new IOException("Steam: achievements " + c.getResult());
        return merge(list, c.getAchievementBlocks(), c.getStats(), c.getSchema().isEmpty() ? null : c.getSchemaKeyValues());
    }

    /**
     * The account has its achievements in blocks of 32 with the times, and the schema tells which name is at which place of a
     * block (without it: internal_key, the block's number << 9 and the place). A counter is a stat, named by the schema too.
     */
    static String merge(String list, List<AchievementBlocks> blocks, List<Stats> stats, KeyValue schema) throws IOException {
        try {
            JSONArray all = new JSONObject(list).getJSONObject("response").getJSONArray("achievements"), out = new JSONArray();
            java.util.Set<Integer> expansion = new java.util.HashSet<>();  // the list's groups that belong to a DLC
            JSONArray groups = new JSONObject(list).getJSONObject("response").optJSONArray("groups");
            for (int i = 0; groups != null && i < groups.length(); i++)
                if (groups.getJSONObject(i).optInt("dlcappid") != 0) expansion.add(groups.getJSONObject(i).optInt("groupid"));
            Map<Integer, List<Integer>> times = new HashMap<>();
            for (AchievementBlocks b : blocks) times.put(b.getAchievementId(), b.getUnlockTime());
            Map<String, Long> reached = reached(times, stats, schema);
            Map<String, Long> counters = counters(stats, schema);
            for (int i = 0; i < all.length(); i++) {
                JSONObject a = all.getJSONObject(i);
                if (a.optBoolean("archived")) continue;
                Long at = reached.get(a.getString("internal_name"));
                long time = at != null ? at : time(times.get(a.getInt("internal_key") >> 9), a.getInt("internal_key") & 511), end = a.optLong("max_progress_int", 0);
                Long have = counters.get(a.getString("internal_name"));
                out.put(new JSONObject().put("id", a.optString("internal_name")).put("name", a.optString("localized_name")).put("text", a.optBoolean("hidden") && time == 0 ? "" : a.optString("localized_desc"))
                        .put("icon", a.optString("icon")).put("grey", a.optString("icon_gray")).put("time", time)
                        .put("have", have == null ? -1 : have).put("all", end).put("share", a.optDouble("player_percent_unlocked", 0)).put("spaceAge", expansion.contains(a.optInt("groupid"))));
            }
            return new JSONObject().put("list", out).toString();
        } catch (JSONException e) {
            throw new IOException("Steam: the list of achievements: " + e.getMessage(), e);
        }
    }

    private static long time(List<Integer> block, int place) {
        return block == null || block.size() <= place ? 0 : block.get(place) & 0xffffffffL;
    }

    /** When each was reached, by its internal name (1: reached, Steam has no time of it; 0: not reached); none: not in the schema. */
    private static Map<String, Long> reached(Map<Integer, List<Integer>> times, List<Stats> stats, KeyValue schema) {
        Map<String, Long> out = new HashMap<>();
        if (schema == null) return out;
        Map<Integer, Integer> bits = new HashMap<>();  // a block's own stat: a bit for each reached
        for (Stats s : stats) bits.put(s.getStatId(), s.getStatValue());
        for (KeyValue s : schema.get("stats").getChildren()) {
            if (s.getName() == null || !s.getName().matches("\\d+")) continue;
            int id = Integer.parseInt(s.getName());
            for (KeyValue b : s.get("bits").getChildren()) {
                String name = b.get("name").getValue(), place = b.get("bit").getValue() != null ? b.get("bit").getValue() : b.getName();
                if (name == null || place == null || !place.matches("\\d+")) continue;
                int k = Integer.parseInt(place);
                long t = time(times.get(id), k);
                Integer set = bits.get(id);
                if (set != null && k < 32) {  // the bit decides: an achievement taken back keeps its time
                    if ((set >>> k & 1) == 0) t = 0;
                    else if (t == 0) t = 1;
                }
                out.put(name, t);
            }
        }
        return out;
    }

    /** How far each achievement's counter is, by the achievement's internal name. */
    private static Map<String, Long> counters(List<Stats> stats, KeyValue schema) {
        Map<String, Long> out = new HashMap<>();
        if (schema == null) return out;
        Map<Integer, Integer> raw = new HashMap<>();
        for (Stats s : stats) raw.put(s.getStatId(), s.getStatValue());
        Map<String, Long> byName = new HashMap<>();
        for (KeyValue s : schema.get("stats").getChildren()) {
            String name = s.get("name").getValue(), type = s.get("type").getValue();
            if (name == null || s.getName() == null || !s.getName().matches("\\d+")) continue;
            Integer v = raw.get(Integer.parseInt(s.getName()));
            boolean real = "2".equals(type) || "3".equals(type) || "FLOAT".equalsIgnoreCase(type) || "AVGRATE".equalsIgnoreCase(type);
            byName.put(name, v == null ? 0 : real ? (long) Float.intBitsToFloat(v) : (long) v);
        }
        for (KeyValue s : schema.get("stats").getChildren())
            for (KeyValue b : s.get("bits").getChildren()) {
                String name = b.get("name").getValue(), of = b.get("progress").get("value").get("operand1").getValue();
                if (name != null && of != null && byName.containsKey(of)) out.put(name, byName.get(of));
            }
        return out;
    }

    /** As kept, in the order shown: the reached ones, the newest first; then those nearest to their end, then the commonest. */
    static List<One> read(String kept) throws JSONException {
        List<One> l = new ArrayList<>();
        JSONArray a = new JSONObject(kept).getJSONArray("list");
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            One x = new One();
            x.id = o.getString("id");
            x.name = o.getString("name");
            x.text = o.getString("text");
            x.icon = o.getString("icon");
            x.grey = o.getString("grey");
            x.time = o.getLong("time");
            x.have = o.getLong("have");
            x.all = o.getLong("all");
            x.share = o.getDouble("share");
            x.spaceAge = o.optBoolean("spaceAge");
            l.add(x);
        }
        l.sort((x, y) -> {
            if (x.time != 0 || y.time != 0) return x.time == 0 ? 1 : y.time == 0 ? -1 : Long.compare(y.time, x.time);
            int c = Double.compare(done(y), done(x));
            return c != 0 ? c : Double.compare(y.share, x.share);
        });
        return l;
    }

    /** How much of its counter, 0…1. */
    static double done(One x) {
        return x.all <= 0 || x.have <= 0 ? 0 : Math.min(1, (double) x.have / x.all);
    }
}
