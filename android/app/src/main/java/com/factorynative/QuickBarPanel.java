package com.factorynative;

import static com.factorynative.KeyStyles.*;
import com.factorynative.KeyStyles.KeyStyle;
import android.graphics.Color;
import java.io.File;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;
import org.libsdl.app.SDLActivity;

/** The quick bar panel (Ctrl swiped right): the game's two visible quick bar rows with the items' icons, read from the game's memory (libfnative quickbar.c). A tap on a slot picks it (row 1: keys 1…0, row 2: Ctrl + 1…0, which the launcher binds when the player has not); a tap beside the panel closes it. */
final class QuickBarPanel {
    private final GameActivity a;

    QuickBarPanel(GameActivity a) {
        this.a = a;
    }

    // ---- the quick bar panel (Ctrl swiped right): the game's two visible quick bar rows with the items' icons,
    // read from the game's memory (libfnative quickbar.c). A tap on a slot picks it (row 1: keys 1…0, row 2:
    // Ctrl + 1…0, which the launcher binds when the player has not); a tap beside the panel closes it.

    View qbLayer, qbPanel;
    private final android.widget.ImageView[] qbIcons = new android.widget.ImageView[20];
    private final TextView[] qbNames = new TextView[20];
    private final java.util.Map<String, android.graphics.Bitmap> qbIconCache = new java.util.HashMap<>();

    /** The item's icon from the game's files (first mip level, 64 x 64), or null. */
    android.graphics.Bitmap itemIcon(String name) {
        return icon(name, name);
    }

    /** The first of the game's icons graphics/icons/<rel>.png found in its mods (cached by key), or null. */
    private android.graphics.Bitmap icon(String key, String... rels) {
        if (qbIconCache.containsKey(key)) return qbIconCache.get(key);
        android.graphics.Bitmap icon = null;
        File game = a.gameDir();
        search:
        for (String rel : rels) {
            if (game == null) break;
            for (String mod : new String[] {"base", "space-age", "quality", "elevated-rails", "core"}) {
                File f = new File(game, "data/" + mod + "/graphics/icons/" + rel + ".png");
                if (!f.isFile()) continue;
                android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(f.getPath());
                if (b != null) {
                    int side = Math.min(b.getWidth(), b.getHeight());  // the first mip (the file holds them side by side)
                    icon = side < b.getWidth() || side < b.getHeight() ? android.graphics.Bitmap.createBitmap(b, 0, 0, side, side) : b;
                    break search;
                }
            }
        }
        qbIconCache.put(key, icon);
        return icon;
    }

    /** A blueprint's icon ("type/name" from the loader): where the game keeps each type's pictures. */
    private android.graphics.Bitmap signalIcon(String typed) {
        int slash = typed.indexOf('/');
        String type = slash > 0 ? typed.substring(0, slash) : "item", name = typed.substring(slash + 1);
        switch (type) {
            case "fluid": return icon(typed, "fluid/" + name, name);
            case "virtual": return icon(typed, "signal/" + name, "signal/" + name.replaceFirst("^signal-", "signal_"), name);
            case "quality": return icon(typed, "quality-" + name, name);
            case "space-location": return icon(typed, name, "starmap-planet-" + name);
            default: return icon(typed, name);
        }
    }

    /**
     * A blueprint (book) as the game's bar draws it: its own picture, its icons over it (one big in the middle, two side
     * by side, three or four in a square).
     */
    private android.graphics.Bitmap blueprint(android.graphics.Bitmap base, String[] icons) {
        java.util.List<android.graphics.Bitmap> got = new java.util.ArrayList<>();
        for (String n : icons) if (n != null && !n.isEmpty()) {
            android.graphics.Bitmap b = signalIcon(n);
            if (b != null) got.add(b);
        }
        if (got.isEmpty() || base == null) return base;
        int s = 64;
        android.graphics.Bitmap out = android.graphics.Bitmap.createBitmap(s, s, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(out);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);
        c.drawBitmap(base, null, new android.graphics.RectF(0, 0, s, s), p);
        float m = s * 0.12f, w = s - 2 * m;
        android.graphics.RectF[] at;
        if (got.size() == 1) at = new android.graphics.RectF[] {new android.graphics.RectF(s * 0.2f, s * 0.2f, s * 0.8f, s * 0.8f)};
        else if (got.size() == 2) at = new android.graphics.RectF[] {
                new android.graphics.RectF(m, s / 2f - w / 4, m + w / 2, s / 2f + w / 4),
                new android.graphics.RectF(m + w / 2, s / 2f - w / 4, s - m, s / 2f + w / 4)};
        else at = new android.graphics.RectF[] {
                new android.graphics.RectF(m, m, m + w / 2, m + w / 2), new android.graphics.RectF(m + w / 2, m, s - m, m + w / 2),
                new android.graphics.RectF(m, m + w / 2, m + w / 2, s - m), new android.graphics.RectF(m + w / 2, m + w / 2, s - m, s - m)};
        for (int i = 0; i < got.size() && i < at.length; i++) c.drawBitmap(got.get(i), null, at[i], p);
        return out;
    }

    private android.graphics.drawable.Drawable qbSlotBackground() {
        // like the game's slots: dark, a little sunk (darker top edge)
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0xFF262626, 0xFF3A3A3A});
        g.setCornerRadius(a.dp(2f));
        g.setStroke(a.dp(1), 0xFF141414);
        return g;
    }

    void addQuickBarPanel(FrameLayout overlay) {
        FrameLayout layer = new FrameLayout(a);
        layer.setClickable(true);  // a tap beside the panel closes it, the game gets nothing
        layer.setOnClickListener(v -> closeQuickBar());
        layer.setVisibility(View.GONE);

        LinearLayout panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setClickable(true);
        android.graphics.drawable.GradientDrawable frame = new android.graphics.drawable.GradientDrawable();
        frame.setColor(0xF0313031);  // the game's frame
        frame.setCornerRadius(a.dp(4f));
        frame.setStroke(a.dp(1), 0xFF0E0E0E);
        panel.setBackground(frame);
        panel.setPadding(a.dp(6), a.dp(6), a.dp(6), a.dp(6));
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < 10; i++) {
                final int n = r * 10 + i;
                FrameLayout slot = new FrameLayout(a);
                slot.setBackground(qbSlotBackground());
                slot.setOnClickListener(v -> pickQuickBarSlot(n));
                android.widget.ImageView icon = new android.widget.ImageView(a);
                icon.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                icon.setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4));
                slot.addView(icon, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
                TextView name = new TextView(a);  // no icon file: the item's name, small
                name.setTextColor(0xFFE0E0E0);
                name.setTextSize(7);
                name.setGravity(Gravity.CENTER);
                name.setMaxLines(3);
                slot.addView(name, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
                TextView key = new TextView(a);  // the slot's key, as on the game's bar
                key.setText(String.valueOf((i + 1) % 10));
                key.setTextColor(0xB0FFFFFF);
                key.setTextSize(8);
                key.setPadding(a.dp(2), 0, 0, 0);
                slot.addView(key, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));
                qbIcons[n] = icon;
                qbNames[n] = name;
                LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(a.dp(40), a.dp(40));
                sp.setMargins(a.dp(1), a.dp(1), a.dp(1), a.dp(1));
                row.addView(slot, sp);
            }
            panel.addView(row);
        }
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        pp.setMargins(0, 0, 0, a.dp(2));  // bottom centre, over the game's own quick bar
        layer.addView(panel, pp);
        overlay.addView(layer, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        qbLayer = layer;
        qbPanel = panel;
    }

    private static final android.graphics.ColorMatrixColorFilter GREY;

    static {
        android.graphics.ColorMatrix m = new android.graphics.ColorMatrix();
        m.setSaturation(0);
        GREY = new android.graphics.ColorMatrixColorFilter(m);
    }

    void openQuickBar() {
        String[] names = null;
        try {
            names = a.nativeQuickBar();
        } catch (UnsatisfiedLinkError e) {
            // an older libfnative: empty slots
        }
        String[] bpIcons = null;
        try {
            bpIcons = GameActivity.nativeQuickBarIcons();
        } catch (UnsatisfiedLinkError e) {
            // an older libfnative: plain blueprints
        }
        float[] counts = new float[20];
        java.util.Arrays.fill(counts, -1);
        try {
            GameActivity.nativeQuickBarCounts(counts);
        } catch (UnsatisfiedLinkError e) {
            // an older libfnative: every slot as having its item
        }
        for (int i = 0; i < 20; i++) {
            String n = names != null && i < names.length ? names[i] : "";
            android.graphics.Bitmap b = n.isEmpty() ? null : itemIcon(n);
            if (b != null && bpIcons != null && bpIcons.length >= 80)
                b = blueprint(b, java.util.Arrays.copyOfRange(bpIcons, i * 4, i * 4 + 4));
            qbIcons[i].setImageBitmap(b);
            qbNames[i].setText(b == null ? n.replace('-', ' ') : "");
            // none in the inventory: grey and dim, as the game's own bar draws it
            boolean none = counts[i] == 0 && !n.isEmpty();
            qbIcons[i].setColorFilter(none ? GREY : null);
            qbIcons[i].setImageAlpha(none ? 110 : 255);
        }
        qbLayer.setVisibility(View.VISIBLE);
        qbPanel.animate().cancel();
        qbPanel.setAlpha(0f);
        qbPanel.post(() -> {
            qbPanel.setTranslationX(0);
            qbPanel.setTranslationY(qbPanel.getHeight() + a.dp(8));  // up from below the screen's edge
            qbPanel.setAlpha(1f);
            qbPanel.animate().translationY(0).setDuration(220)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        });
    }

    private void closeQuickBar() {
        qbPanel.animate().cancel();
        qbPanel.animate().translationY(qbPanel.getHeight() + a.dp(8)).setDuration(180)
                .withEndAction(() -> qbLayer.setVisibility(View.GONE)).start();
    }

    /** Slot n (0..19): row 1 = keys 1…0, row 2 = Ctrl + 1…0; then the panel closes. */
    private void pickQuickBarSlot(int n) {
        pressSlot(n);
        closeQuickBar();
    }

    /** Slot n (0..19) picked in the game as its bar's key does (a profile's radial menu too). */
    static void pressSlot(int n) {
        int i = n % 10, key = i == 9 ? KeyEvent.KEYCODE_0 : KeyEvent.KEYCODE_1 + i;
        boolean second = n >= 10;
        if (second) SDLActivity.onNativeKeyDown(KeyEvent.KEYCODE_CTRL_LEFT);
        SDLActivity.onNativeKeyDown(key);
        SDLActivity.onNativeKeyUp(key);
        if (second) SDLActivity.onNativeKeyUp(KeyEvent.KEYCODE_CTRL_LEFT);
    }

    // ---- the slots' pictures for others (a profile's radial menu, its editor): asked of the loader at most twice a
    //      second, as the panel draws them (the item, a blueprint with its icons; none of it: grey)
    private final android.graphics.Bitmap[] slotPic = new android.graphics.Bitmap[20];
    private final float[] slotCount = new float[20];
    private final String[] slotName = new String[20];
    private long slotsAt;

    void refreshSlots(boolean now) {
        long t = android.os.SystemClock.uptimeMillis();
        if (!now && t - slotsAt < 500) return;
        slotsAt = t;
        String[] names = null, bp = null;
        java.util.Arrays.fill(slotCount, -1);
        try {
            names = a.nativeQuickBar();
            bp = GameActivity.nativeQuickBarIcons();
            GameActivity.nativeQuickBarCounts(slotCount);
        } catch (UnsatisfiedLinkError e) {
            // an older libfnative: no pictures
        }
        for (int i = 0; i < 20; i++) {
            String n = names != null && i < names.length ? names[i] : "";
            slotName[i] = n;
            android.graphics.Bitmap b = n.isEmpty() ? null : itemIcon(n);
            if (b != null && bp != null && bp.length >= 80) b = blueprint(b, java.util.Arrays.copyOfRange(bp, i * 4, i * 4 + 4));
            slotPic[i] = b;
        }
    }

    /** Slot n's picture (null: an empty slot, or no game). */
    android.graphics.Bitmap slotPicture(int n) {
        refreshSlots(false);
        return n >= 0 && n < 20 ? slotPic[n] : null;
    }

    /** Slot n holds an item none of which is in the inventory (the game draws it grey). */
    boolean slotNone(int n) {
        return n >= 0 && n < 20 && slotCount[n] == 0 && slotName[n] != null && !slotName[n].isEmpty();
    }

    static final android.graphics.ColorMatrixColorFilter GREY_FILTER = GREY;

    // ---- the shortcuts' pictures: prototypes/shortcuts.lua of the game's mods names each one's icon file
    private java.util.Map<String, String> shortcutFiles;
    private final java.util.Map<String, Integer> shortcutColours = new java.util.HashMap<>();

    /** A shortcut's button colour as the game draws it (its style: blue, red, green; else 0, the plain grey). */
    int shortcutColour(String shortcut) {
        shortcutFiles();
        Integer c = shortcutColours.get(shortcut);
        return c != null ? c : 0;
    }

    /** The shortcuts the game's files know (name → its icon, a path in the game's folder), in their order. */
    java.util.Map<String, String> shortcutFiles() {
        if (shortcutFiles != null) return shortcutFiles;
        shortcutFiles = new java.util.LinkedHashMap<>();
        File game = a.gameDir();
        if (game == null) return shortcutFiles;
        java.util.regex.Pattern block = java.util.regex.Pattern.compile("type\\s*=\\s*\"shortcut\"");
        java.util.regex.Pattern name = java.util.regex.Pattern.compile("name\\s*=\\s*\"([^\"]+)\"");
        java.util.regex.Pattern style = java.util.regex.Pattern.compile("\\bstyle\\s*=\\s*\"([a-z]+)\"");
        java.util.regex.Pattern icon = java.util.regex.Pattern.compile("\\bicon\\s*=\\s*\"__([a-z0-9-]+)__/([^\"]+)\"");
        for (String mod : new String[] {"base", "space-age", "quality", "elevated-rails", "core"}) {
            File f = new File(game, "data/" + mod + "/prototypes/shortcuts.lua");
            if (!f.isFile()) continue;
            String text;
            try {
                text = new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8");
            } catch (java.io.IOException e) {
                continue;
            }
            java.util.regex.Matcher b = block.matcher(text);
            java.util.List<Integer> starts = new java.util.ArrayList<>();
            while (b.find()) starts.add(b.start());
            starts.add(text.length());
            for (int i = 0; i + 1 < starts.size(); i++) {  // each shortcut's part of the file: its name, its icon
                String part = text.substring(starts.get(i), starts.get(i + 1));
                java.util.regex.Matcher n = name.matcher(part), ic = icon.matcher(part), st = style.matcher(part);
                if (n.find() && ic.find()) {
                    shortcutFiles.put(n.group(1), "data/" + ic.group(1) + "/" + ic.group(2));
                    if (st.find()) switch (st.group(1)) {  // the game's shortcut button colours
                        case "blue": shortcutColours.put(n.group(1), 0xFF3B79B5); break;
                        case "red": shortcutColours.put(n.group(1), 0xFFB53B3B); break;
                        case "green": shortcutColours.put(n.group(1), 0xFF3B9A3B); break;
                        default: break;
                    }
                }
            }
        }
        return shortcutFiles;
    }

    /** A shortcut's picture (null: not known). */
    android.graphics.Bitmap shortcutIcon(String shortcut) {
        String key = "shortcut:" + shortcut;
        if (qbIconCache.containsKey(key)) return qbIconCache.get(key);
        String rel = shortcutFiles().get(shortcut);
        android.graphics.Bitmap b = null;
        File game = a.gameDir();
        if (rel != null && game != null) b = android.graphics.BitmapFactory.decodeFile(new File(game, rel).getPath());
        if (b != null && b.getWidth() != b.getHeight()) {  // 84 x 56: the icon, then its smaller mips beside it
            int side = Math.min(b.getWidth(), b.getHeight());
            b = android.graphics.Bitmap.createBitmap(b, 0, 0, side, side);
        }
        qbIconCache.put(key, b);
        return b;
    }

    // ---- the game's buttons by the minimap (SideMenu), clicked as a mouse click on them does (loader/sidemenu.c):
    //      known by their tooltip, the game's translation of gui-side-menu.<name>; pictures from side-menu-buttons.png

    /** The side menu's buttons the app offers, with their row on side-menu-buttons.png (utility-sprites.lua). */
    static final String[][] SIDE = {
        {"production-statistics", "1"}, {"technology", "11"}, {"factoriopedia", "10"}, {"blueprint-library", "0"},
        {"trains", "4"}, {"logistic-networks", "9"}, {"space-platforms", "8"}, {"achievements", "5"}, {"bonuses", "2"},
        {"map", "7"}, {"players", "12"}, {"alerts-config", "13"}, {"tips-and-tricks", "3"}, {"master-mute", "15"}};
    private java.util.Map<String, String> sideTexts;  // a tooltip's start → the button's name

    /** The game's language's (and English) gui-side-menu texts, each cut before its key hint. */
    private java.util.Map<String, String> sideTexts() {
        if (sideTexts != null) return sideTexts;
        sideTexts = new java.util.LinkedHashMap<>();
        File game = a.gameDir();
        if (game == null) return sideTexts;
        String locale = "en";
        try {
            for (String l : java.nio.file.Files.readAllLines(new File(Dirs.work(), "config/config.ini").toPath()))
                if (l.startsWith("locale=")) locale = l.substring(7).trim();
        } catch (Exception e) {
            // English
        }
        for (String loc : locale.equals("en") ? new String[] {"en"} : new String[] {locale, "en"}) {
            File f = new File(game, "data/core/locale/" + loc + "/core.cfg");
            if (!f.isFile()) continue;
            try {
                boolean in = false;
                for (String l : java.nio.file.Files.readAllLines(f.toPath())) {
                    if (l.startsWith("[")) {
                        in = l.trim().equals("[gui-side-menu]");
                        continue;
                    }
                    int eq = l.indexOf('=');
                    if (!in || eq < 0) continue;
                    String key = l.substring(0, eq).trim().replace("-locked", "");
                    if (key.startsWith("master-mute")) key = "master-mute";
                    String text = l.substring(eq + 1);
                    for (String cut : new String[] {"(", "\\n", "__"}) {
                        int c = text.indexOf(cut);
                        if (c > 0) text = text.substring(0, c);
                    }
                    text = text.trim();
                    if (!text.isEmpty() && !sideTexts.containsKey(text)) sideTexts.put(text, key);
                }
            } catch (Exception e) {
                // not this language
            }
        }
        return sideTexts;
    }

    /** The side menu's buttons alive now: name → tooltip (to click it by). */
    java.util.Map<String, String> sideButtons() {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        String[] tips = null;
        try {
            tips = GameActivity.nativeSideButtons();
        } catch (UnsatisfiedLinkError e) {
            // an older libfnative
        }
        if (tips == null) return out;
        for (String tip : tips) {
            if (tip == null) continue;
            String best = null;
            for (java.util.Map.Entry<String, String> t : sideTexts().entrySet())
                if (tip.startsWith(t.getKey()) && (best == null || t.getKey().length() > best.length())) best = t.getKey();
            if (best != null) out.putIfAbsent(sideTexts.get(best), tip);
        }
        return out;
    }

    /**
     * A side menu button clicked in the game as a finger does: the loader says where the button that is seen is (game
     * pixels, answered at the game's next event poll), the app clicks there (false: it is not there now).
     */
    boolean pressSide(String name) {
        String tip = sideButtons().get(name);
        if (tip == null) return false;
        GameActivity.nativeSideButton(tip);
        int[] at = new int[2];
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        Runnable[] ask = {null};
        int[] tries = {0};
        ask[0] = () -> {
            int r = GameActivity.nativeSideClickPoint(at);
            if (r == 1) {
                SDLActivity.onNativeMouse(0, android.view.MotionEvent.ACTION_MOVE, at[0], at[1], false);
                SDLActivity.onNativeMouse(android.view.MotionEvent.BUTTON_PRIMARY, android.view.MotionEvent.ACTION_DOWN, at[0], at[1], false);
                SDLActivity.onNativeMouse(0, android.view.MotionEvent.ACTION_UP, at[0], at[1], false);
            } else if (r == 0 && ++tries[0] < 10) h.postDelayed(ask[0], 30);
        };
        h.postDelayed(ask[0], 30);
        return true;
    }

    /** A side menu button's picture (its row of side-menu-buttons.png, 64 px). */
    android.graphics.Bitmap sideIcon(String name) {
        String key = "side:" + name;
        if (qbIconCache.containsKey(key)) return qbIconCache.get(key);
        android.graphics.Bitmap b = null;
        File game = a.gameDir();
        for (String[] s : SIDE)
            if (s[0].equals(name) && game != null) {
                android.graphics.Bitmap sheet = android.graphics.BitmapFactory.decodeFile(
                        new File(game, "data/core/graphics/side-menu-buttons.png").getPath());
                int y = Integer.parseInt(s[1]) * 64;
                if (sheet != null && sheet.getHeight() >= y + 64) b = android.graphics.Bitmap.createBitmap(sheet, 0, y, 64, 64);
            }
        qbIconCache.put(key, b);
        return b;
    }

    private final java.util.Map<String, Integer> shortcutStates = new java.util.HashMap<>();
    private String[] stateNames;  // the names the states go with (asked anew every 2 s, or when their count changes)
    private int[] lastStates;
    private long namesAt;
    private int statesVersion;

    /**
     * The switch shortcuts' states asked of the game now (one small int array; the names only every 2 s): their version,
     * one more each time one changed (each PadControls redraws when it differs from the one it drew).
     */
    int refreshShortcutStates() {
        long t = android.os.SystemClock.uptimeMillis();
        try {
            int[] st = GameActivity.nativeShortcutStates();
            if (stateNames == null || st == null || st.length != stateNames.length || t - namesAt > 2000) {
                stateNames = GameActivity.nativeShortcuts();
                namesAt = t;
                st = GameActivity.nativeShortcutStates();
            }
            boolean changed = !java.util.Arrays.equals(st, lastStates);
            lastStates = st;
            if (changed) {
                shortcutStates.clear();
                if (stateNames != null && st != null)
                    for (int i = 0; i < Math.min(stateNames.length, st.length); i++) shortcutStates.put(stateNames[i], st[i]);
            }
            if (changed) statesVersion++;
            return statesVersion;
        } catch (UnsatisfiedLinkError e) {
            return statesVersion;  // an older libfnative
        }
    }

    /** A switch shortcut (exoskeleton, personal roboport, alt mode…) is on now (as last asked: refreshShortcutStates). */
    boolean shortcutOn(String name) {
        if (lastStates == null) refreshShortcutStates();
        Integer s = shortcutStates.get(name);
        return s != null && (s & 2) != 0;
    }

    /** The shortcuts to offer: those on the game's bar now, else all the game's files know. */
    java.util.List<String> shortcuts() {
        String[] live = null;
        try {
            live = GameActivity.nativeShortcuts();
        } catch (UnsatisfiedLinkError e) {
            // an older libfnative
        }
        if (live != null && live.length > 0) return java.util.Arrays.asList(live);
        return new java.util.ArrayList<>(shortcutFiles().keySet());
    }

}
