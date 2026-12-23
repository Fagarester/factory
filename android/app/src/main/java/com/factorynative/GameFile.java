package com.factorynative;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The sign-in in the game's player-data.json (its name and key on factorio.com). No Android here. */
final class GameFile {
    private GameFile() {}

    private static final Pattern NAME = Pattern.compile("(\"service-username\"\\s*:\\s*)\"([^\"]*)\""), KEY = Pattern.compile("(\"service-token\"\\s*:\\s*)\"([^\"]*)\"");

    static final String NAME_OF = "player-data.json";

    /** Whether the game with its data in this folder is signed in. */
    static boolean signedIn(File dir) {
        try {
            Matcher m = KEY.matcher(read(new File(dir, NAME_OF)));
            return m.find() && !m.group(2).isEmpty();
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * The player's data out of the game folder (open to other apps) into the app's own: the one signed in, of two such
     * the newer. The folder's file goes only when the own one is whole.
     */
    static void takeIn(File game, File own) throws IOException {
        File there = new File(game, NAME_OF), here = new File(own, NAME_OF);
        if (!there.isFile() || game.equals(own)) return;
        Files.createDirectories(own.toPath());
        boolean better = !here.isFile() || signedIn(game) && (!signedIn(own) || there.lastModified() > here.lastModified());
        if (better) {
            File t = new File(own, NAME_OF + ".fnative");
            byte[] b = Files.readAllBytes(there.toPath());
            Files.write(t.toPath(), b);
            if (!java.util.Arrays.equals(b, Files.readAllBytes(t.toPath()))) throw new IOException("not copied whole");
            Files.move(t.toPath(), here.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        Files.delete(there.toPath());
    }

    private static String read(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    /** The name and the key into the file; the rest of it as it is. */
    static void put(File f, String name, String key) throws IOException {
        if (!name.matches("[^\"\\\\\\p{Cntrl}]+") || !key.matches("[0-9A-Za-z]+")) throw new IOException("an odd sign-in");
        String s = f.isFile() ? read(f) : "{\n}\n";
        Matcher n = NAME.matcher(s), k = KEY.matcher(s);
        if (n.find() && k.find()) {
            s = NAME.matcher(s).replaceFirst("$1\"" + Matcher.quoteReplacement(name) + "\"");
            s = KEY.matcher(s).replaceFirst("$1\"" + key + "\"");
        } else {
            int at = s.indexOf('{');
            if (at < 0) throw new IOException("not the game's file");
            boolean empty = s.substring(at + 1).trim().startsWith("}");
            s = s.substring(0, at + 1) + "\n  \"service-username\": \"" + name + "\",\n  \"service-token\": \"" + key + "\"" + (empty ? "" : ",") + s.substring(at + 1);
        }
        File t = new File(f.getPath() + ".fnative");
        Files.write(t.toPath(), s.getBytes(StandardCharsets.UTF_8));
        Files.move(t.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
}
