package com.factorynative;

import android.content.SharedPreferences;

/**
 * The texture format of the sprite atlases (Графика, under the renderer): the device's own by default — BC where the
 * GPU has it (newer Snapdragon), ETC2 on others (Mali, …) — or ASTC instead; older Adreno without BC (their drivers have
 * neither BC nor fast ETC2 there: Mi 10T Pro, 2026-12-15) have ASTC only. The launcher's preferences: gpuHasBc /
 * gpuName from its GPU probe, texFormat "auto" or "astc" (the old astcAtlases 1 counts as "astc").
 */
final class TexFormat {
    static final int ASTC = 0, ETC2 = 1, BC = 2;

    private TexFormat() {}

    /** The device's own format. */
    static int own(SharedPreferences lp) {
        if (lp.getBoolean("gpuHasBc", false)) return BC;
        return String.valueOf(lp.getString("gpuName", "")).contains("Adreno") ? ASTC : ETC2;
    }

    /** The format the game starts with. */
    static int chosen(SharedPreferences lp) {
        int own = own(lp);
        if (own == ASTC) return ASTC;
        String c = lp.getString("texFormat", lp.getInt("astcAtlases", 0) > 0 ? "astc" : "auto");
        return "astc".equals(c) ? ASTC : own;
    }

    static void choose(SharedPreferences lp, boolean astc) {
        lp.edit().putString("texFormat", astc ? "astc" : "auto").remove("astcAtlases").commit();
    }
}
