package com.factorynative;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** The game's config.ini as the app keeps it (paths, atlas cache, language, quick bar keys) and the game's language. */
final class GameConfig {
    private GameConfig() {}

    /** Factorio's languages (data/core/locale of 2.1): the phone's languages are matched against them. */
    private static final java.util.Set<String> GAME_LOCALES = new java.util.HashSet<>(java.util.Arrays.asList(
            "af", "ar", "be", "bg", "ca", "cs", "da", "de", "el", "en", "eo", "es-ES", "et", "eu", "fa", "fi", "fil",
            "fr", "fy-NL", "ga-IE", "he", "hr", "hu", "id", "is", "it", "ja", "ka", "kk", "ko", "lt", "lv", "nl", "no",
            "pl", "pt-BR", "pt-PT", "ro", "ru", "sk", "sl", "sq", "sr", "sv-SE", "th", "tr", "uk", "vi", "zh-CN", "zh-TW"));

    /**
     * The game's language for the phone's languages, in the player's order ("de", "pt-BR", "zh-TW"…): the first
     * one the list has and the game folder has too. Null if none.
     */
    static String gameLocale(File data) {
        android.os.LocaleList phone = android.os.LocaleList.getDefault();
        for (int i = 0; i < phone.size(); i++)
            for (String code : localeCandidates(phone.get(i)))
                if (GAME_LOCALES.contains(code) && new File(data, "core/locale/" + code).isDirectory()) return code;
        return null;
    }

    private static List<String> localeCandidates(java.util.Locale l) {
        String lang = l.getLanguage(), region = l.getCountry(), script = l.getScript();
        switch (lang) {  // Android's old and other codes for the same languages
            case "in": lang = "id"; break;
            case "iw": lang = "he"; break;
            case "nb": case "nn": lang = "no"; break;
            case "tl": lang = "fil"; break;
        }
        List<String> c = new ArrayList<>();
        if (lang.equals("zh")) {  // traditional characters: Taiwan, Hong Kong, Macau
            boolean traditional = script.equals("Hant") || (script.isEmpty() && (region.equals("TW") || region.equals("HK") || region.equals("MO")));
            c.add(traditional ? "zh-TW" : "zh-CN");
            return c;
        }
        if (!region.isEmpty()) c.add(lang + "-" + region);
        c.add(lang);
        // the languages the game keeps under one region only (es-ES, sv-SE, ga-IE…), and pt-BR / pt-PT for the other
        for (String g : GAME_LOCALES) if (g.startsWith(lang + "-") && !c.contains(g)) c.add(g);
        return c;
    }

    /** The value of [key] in [section] of the ini file, or null. */
    static String configValue(File config, String section, String key) {
        if (!config.isFile()) return null;
        try {
            String sec = "";
            for (String line : Files.readAllLines(config.toPath(), StandardCharsets.UTF_8)) {
                String t = line.trim();
                if (t.startsWith("[")) sec = t;
                else if (sec.equals(section) && t.startsWith(key + "=")) return t.substring(key.length() + 1).trim();
            }
        } catch (IOException ignored) {
            // as if there were none
        }
        return null;
    }

    /**
     * Keeps the game's own config.ini; sets [path] and the atlas cache keys of [graphics]. The lines before the
     * first section stay first: the game wants "; version=13" as the first line, else it says "Configuration file
     * has invalid contents" (up to v0.54 [path] went above it, and the question came on every start).
     */
    static void writePaths(File config, String readData, String writeData, boolean atlasCache, String locale) throws IOException {
        List<String> head = new ArrayList<>();
        List<String> out = new ArrayList<>();
        out.add("[path]");
        out.add("read-data=" + readData);
        out.add("write-data=" + writeData);
        String[] cacheKeys = {"cache-sprite-atlas=" + atlasCache, "compress-sprite-atlas-cache=true"};
        boolean graphicsSeen = false, generalSeen = false;
        if (config.exists()) {
            String section = "";
            for (String line : Files.readAllLines(config.toPath(), StandardCharsets.UTF_8)) {
                String t = line.trim();
                if (t.startsWith("[")) {
                    section = t;
                    if (section.equals("[path]")) continue;
                    out.add(line);
                    if (section.equals("[graphics]")) {
                        graphicsSeen = true;
                        java.util.Collections.addAll(out, cacheKeys);
                    }
                    if (section.equals("[general]") && locale != null) {
                        generalSeen = true;
                        out.add("locale=" + locale);
                    }
                    continue;
                }
                if (section.isEmpty()) {  // before the first section: "; version=13"
                    head.add(line);
                    continue;
                }
                if (section.equals("[path]")) continue;
                if (section.equals("[graphics]") && (t.startsWith("cache-sprite-atlas=") || t.startsWith("compress-sprite-atlas-cache=")))
                    continue;
                if (section.equals("[general]") && locale != null && t.startsWith("locale=")) continue;
                out.add(line);
            }
        }
        if (!graphicsSeen) {
            out.add("[graphics]");
            java.util.Collections.addAll(out, cacheKeys);
        }
        if (locale != null && !generalSeen) {
            out.add("[general]");
            out.add("locale=" + locale);
        }
        // the second quick bar row has no keys by default: Ctrl + 1…0 for the app's quick bar panel (the
        // player's own binding, an uncommented line, stays)
        java.util.Set<String> bound = new java.util.HashSet<>();
        String sec = "";
        for (String l : out) {
            String t = l.trim();
            if (t.startsWith("[")) sec = t;
            else if (sec.equals("[controls]") && t.matches("quick-bar-button-\\d+-secondary=.+")) bound.add(t.substring(0, t.indexOf('=')));
        }
        List<String> keys = new ArrayList<>();
        for (int n = 1; n <= 10; n++)
            if (!bound.contains("quick-bar-button-" + n + "-secondary")) keys.add("quick-bar-button-" + n + "-secondary=CONTROL + " + (n % 10));
        int at = out.indexOf("[controls]");
        if (at >= 0) out.addAll(at + 1, keys);
        else if (!keys.isEmpty()) {
            out.add("[controls]");
            out.addAll(keys);
        }
        boolean versioned = false;
        for (String l : head) versioned |= l.trim().startsWith("; version=");
        // the config format of Factorio 2.x (a file the game wrote itself keeps its own line)
        if (!versioned) head.add(0, "; version=13");
        head.addAll(out);
        try (FileOutputStream f = new FileOutputStream(config)) {
            f.write((String.join("\n", head) + "\n").getBytes(StandardCharsets.UTF_8));
        }
    }

    /** One key of one section; null: the line goes, the game takes its own default. */
    static void set(File config, String section, String key, String value) throws IOException {
        List<String> out = new ArrayList<>();
        String at = "";
        boolean put = value == null;
        for (String line : Files.readAllLines(config.toPath(), StandardCharsets.UTF_8)) {
            String t = line.trim();
            if (t.startsWith("[")) at = t;
            else if (at.equals(section) && t.startsWith(key + "=")) continue;
            out.add(line);
            if (!put && t.equals(section)) {
                out.add(key + "=" + value);
                put = true;
            }
        }
        if (!put) {
            out.add(section);
            out.add(key + "=" + value);
        }
        Files.write(config.toPath(), (String.join("\n", out) + "\n").getBytes(StandardCharsets.UTF_8));
    }
}
