package com.factorynative;

import in.dragonbra.javasteam.steam.handlers.steamuserstats.AchievementBlocks;
import in.dragonbra.javasteam.steam.handlers.steamuserstats.Stats;
import in.dragonbra.javasteam.types.KeyValue;
import java.util.*;

/** SteamAchievements: the open list (as Steam gives it) with an account's stats (made up). */
public final class AchievementsTest {
    static int n;
    static void is(Object a, Object b, String what) { n++; if (!Objects.equals(a, b)) throw new AssertionError(what + ": " + a + ", not " + b); }
    static KeyValue kv(String name, Object... in) {
        KeyValue k = new KeyValue(name);
        for (Object o : in) if (o instanceof KeyValue) k.getChildren().add((KeyValue) o); else k.setValue((String) o);
        return k;
    }
    static KeyValue stat(String id, String name, String type) { return kv(id, kv("name", name), kv("type", type)); }
    static KeyValue bit(String bit, String name, String of) { return kv(bit, kv("name", name), of == null ? kv("x", "") : kv("progress", kv("min_val", "0"), kv("value", kv("operation", "statvalue"), kv("operand1", of)))); }
    static KeyValue goal(String bit, String of, String end) { KeyValue p = kv("progress", kv("min_val", "0"), kv("value", kv("operation", "statvalue"), kv("operand1", of))); if (end != null) p.getChildren().add(kv("max_val", end)); return kv(bit, kv("name", "a" + bit), kv("bit", bit), p); }
    static String one(String name, int key, String more) { return "{\"internal_name\":\"" + name + "\",\"localized_name\":\"" + name.toUpperCase() + "\",\"localized_desc\":\"d\",\"icon\":\"i\",\"icon_gray\":\"g\",\"hidden\":false,\"internal_key\":" + key + ",\"archived\":false" + more + "}"; }

    public static void main(String[] args) throws Exception {
        String list = "{\"response\":{\"achievements\":[" + String.join(",", one("rare", 512, ",\"player_percent_unlocked\":\"1.5\""), one("common", 513, ",\"player_percent_unlocked\":\"60.1\""),
                one("old", 514, ""), one("new", 3584, ",\"groupid\":1"), one("half", 3585, ",\"max_progress_int\":100"), one("float", 3586, ",\"max_progress_int\":20000000"), one("untold", 3615, ",\"max_progress_int\":10")) + "],\"groups\":[{\"groupid\":0,\"dlcappid\":0},{\"groupid\":1,\"dlcappid\":645390}]}}";
        Integer[] a = new Integer[32], b = new Integer[32];
        Arrays.fill(a, 0); Arrays.fill(b, 0);
        a[2] = 1600000000; b[0] = 1700000000;
        List<AchievementBlocks> blocks = List.of(new AchievementBlocks(1, Arrays.asList(a), null, null, null, null, null, false), new AchievementBlocks(7, Arrays.asList(b), null, null, null, null, null, false));
        KeyValue schema = kv("427520", kv("stats", stat("3", "robots", "1"), stat("2", "plates", "2"), kv("1", kv("type", "4"), kv("bits", bit("0", "rare", null), bit("2", "old", null))),
                kv("7", kv("type", "4"), kv("bits", bit("0", "new", null), bit("1", "half", "robots"), bit("2", "float", "plates")))));
        List<Stats> stats = List.of(new Stats(3, 50), new Stats(2, Float.floatToIntBits(5000000f)));
        List<SteamAchievements.One> l = SteamAchievements.read(SteamAchievements.merge(list, blocks, stats, schema));
        List<String> order = new ArrayList<>();
        for (SteamAchievements.One x : l) order.add(x.name);
        is(order, List.of("NEW", "OLD", "HALF", "FLOAT", "COMMON", "RARE", "UNTOLD"), "reached first, the newest; then by the counter, then the commonest");
        is(l.get(0).time, 1700000000L, "when"); is(l.get(0).spaceAge, true, "the expansion's"); is(l.get(1).spaceAge, false, "the base game's"); is(l.get(2).have + "/" + l.get(2).all, "50/100", "a counter"); is(l.get(3).have, 5000000L, "a counter in fractions");
        is(l.get(6).have, -1L, "no counter told"); is(l.get(4).share, 60.1, "the share");
        // the block's bits without times; a schema that does not come: by internal_key
        l = SteamAchievements.read(SteamAchievements.merge(list, List.of(), List.of(new Stats(7, 1)), schema)); is(l.get(0).name + l.get(0).time, "NEW1", "reached, no time"); is(l.get(1).time, 0L, "the others not");
        l = SteamAchievements.read(SteamAchievements.merge(list, blocks, stats, null)); is(l.get(0).name + l.get(1).name + l.get(2).time, "NEWOLD0", "without the schema");
        // taken back: the bit is off, the time stays
        l = SteamAchievements.read(SteamAchievements.merge(list, blocks, List.of(new Stats(7, 0), new Stats(1, 4)), schema)); is(l.get(0).name + l.get(1).time, "OLD0", "the bit decides");
        // where one is, and what else is set there
        is(Arrays.toString(SteamAchievements.place("float", List.of(new Stats(7, 1), new Stats(1, 4)), schema)), "[7, 2, 1]", "its place, the others' bits"); is(SteamAchievements.place("nobody", stats, schema), null, "unknown");
        // the game's counters: only up, and not to the end of an achievement Steam has not got
        KeyValue sc = kv("427520", kv("stats", stat("3", "plates", "INT"), stat("4", "robots", "INT"), stat("5", "far", "FLOAT"), stat("6", "free", "INT"),
                kv("7", kv("type", "ACHIEVEMENTS"), kv("bits", goal("0", "plates", "1000"), goal("1", "plates", "5000"), goal("2", "plates", "20000"), goal("3", "robots", "100"), goal("4", "odd", null)))));
        List<Stats> has = List.of(new Stats(3, 1200), new Stats(4, 60), new Stats(7, 1));
        is(SteamAchievements.counters(Map.of("plates", 1500, "robots", 70), has, sc).toString(), "{3=1500, 4=70}", "both up");
        is(SteamAchievements.counters(Map.of("plates", 1100, "robots", 60), has, sc).toString(), "{}", "never down");
        is(SteamAchievements.counters(Map.of("plates", 90000, "robots", 100), has, sc).toString(), "{3=4999, 4=99}", "up to the next one not reached");
        is(SteamAchievements.counters(Map.of("plates", 90000), List.of(new Stats(3, 1200), new Stats(7, 7)), sc).toString(), "{3=90000}", "all reached: free");
        is(SteamAchievements.counters(Map.of("free", 5, "far", 9, "nobody", 1, "odd", 3), has, sc).toString(), "{6=5}", "only whole known ones");
        is(SteamAchievements.forGame(SteamAchievements.merge(list, blocks, stats, schema)).toString(), "{new=1, old=1, =robots=50}", "for the game");
        // the loader's file of counters: read; gone when sent, but not what the game has written meanwhile
        java.nio.file.Path d = java.nio.file.Files.createTempDirectory("awards"), f = d.resolve("steam-counters.txt");
        java.nio.file.Files.writeString(f, "robots=70\nplates=2147483647\nbad\nx=-1\n");
        Map<String, Integer> w = SteamAchievements.written(f.toFile());
        is(w, Map.of("robots", 70, "plates", Integer.MAX_VALUE), "the file, up to the largest number");
        java.nio.file.Files.writeString(f, "robots=71\n"); SteamAchievements.sent(f.toFile(), w); is(SteamAchievements.written(f.toFile()), Map.of("robots", 71), "written meanwhile: stays");
        SteamAchievements.sent(f.toFile(), Map.of("robots", 71)); is(d.toFile().list().length, 0, "sent: gone"); is(SteamAchievements.written(f.toFile()), Map.of(), "none");
        // the lists: two hands at once lose nothing (the game and the service)
        SteamQueue q1 = new SteamQueue(d.toFile()), q2 = new SteamQueue(d.toFile());
        for (int i = 0; i < 100; i++) q1.add(SteamQueue.GO, "a" + i);
        Thread t1 = new Thread(() -> { for (int i = 0; i < 100; i++) q1.remove(SteamQueue.GO, "a" + i); }), t2 = new Thread(() -> { for (int i = 0; i < 100; i++) q2.add(SteamQueue.GO, "b" + i); });
        t1.start(); t2.start(); t1.join(); t2.join();
        is(q1.names(SteamQueue.GO).size(), 100, "all new ones there, all sent ones gone"); is(q1.has(SteamQueue.GO, "b7"), true, "one of them");
        q1.move(SteamQueue.GO, SteamQueue.NO, "b7"); is(q2.has(SteamQueue.GO, "b7") + " " + q2.names(SteamQueue.NO), "false [b7]", "moved");
        q1.add(SteamQueue.GO, "../x"); q1.add(SteamQueue.GO, ""); is(q1.names(SteamQueue.GO).size(), 99, "no such names"); q1.clear(); is(q1.names(SteamQueue.GO).size() + q1.names(SteamQueue.NO).size(), 0, "cleared");
        // an account that has never played: no blocks, no stats, no schema
        l = SteamAchievements.read(SteamAchievements.merge(list, List.of(), List.of(), null));
        is(l.size(), 7, "all of them"); is(l.get(0).time, 0L, "none reached"); is(l.get(0).name, "COMMON", "the commonest first");
        l = SteamAchievements.read(SteamAchievements.merge(list, blocks, List.of(), schema)); for (SteamAchievements.One x : l) if (x.name.equals("HALF") || x.name.equals("FLOAT")) is(x.have, 0L, "a counter not begun is 0");
        try { SteamAchievements.merge("{\"response\":{}}", blocks, stats, schema); throw new AssertionError("no list"); } catch (java.io.IOException e) { n++; }
        System.out.println("ALL OK (" + n + " checks)");
    }
}
