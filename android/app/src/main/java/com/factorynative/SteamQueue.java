package com.factorynative;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Set;
import java.util.TreeSet;

/**
 * Names of achievements on their way to Steam: an empty file for each, a folder for each list. The game's process and the
 * service's both change them at any moment: a list in one file (the preferences, up to 0.487) could lose what the other one wrote.
 */
final class SteamQueue {
    static final String GO = "go", ASK = "ask", NO = "no";  // to be sent; to be asked for; the player said no

    private final File dir;

    SteamQueue(File dir) {
        this.dir = dir;
    }

    Set<String> names(String list) {
        Set<String> s = new TreeSet<>();
        String[] all = new File(dir, list).list();
        if (all != null) java.util.Collections.addAll(s, all);
        return s;
    }

    boolean has(String list, String name) {
        return new File(new File(dir, list), name).isFile();
    }

    void add(String list, String name) {
        if (!name.matches("[A-Za-z0-9_-]{1,100}")) return;
        File d = new File(dir, list), f = new File(d, name);
        try {
            Files.createDirectories(d.toPath());
            if (!f.isFile()) f.createNewFile();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    void remove(String list, String name) {
        new File(new File(dir, list), name).delete();
    }

    void move(String from, String to, String name) {
        add(to, name);
        remove(from, name);
    }

    void clear() {
        for (String list : new String[] {GO, ASK, NO}) for (String n : names(list)) remove(list, n);
    }
}
