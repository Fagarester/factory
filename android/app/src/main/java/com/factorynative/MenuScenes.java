package com.factorynative;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/**
 * The main menu's scenes for the benchmark ("Тесты" → "Замер сцен меню"): the game's main_menu_simulations, base
 * (vanilla) and Space Age with Elevated rails (DLC), names as in data/base and data/space-age data.lua (2.1.25).
 * A measurement starts the game with its own mod folder (--mod-directory Download/FactorioNative/bench-mods: the
 * player's mods folder is not touched; the idea from the Factory app's benchmark): the game's own mods as the player
 * has them on (base, elevated-rails, quality, recycler, space-age) and a small mod (data-final-fixes.lua): only the chosen
 * scenes stay, each runs the chosen seconds, and each one's start writes its name into script-output/
 * fnative-scene.txt (the benchmark tags its samples by it). The game picks the next scene itself, never the same one
 * twice in a row (proot, 2026-12-17); the atlas cache stays valid with the mod.
 */
final class MenuScenes {
    static final String MOD = "fnative-scenes";
    static final String[] VANILLA = {"nauvis_solar_power_construction", "nauvis_lab", "nauvis_burner_city",
            "nauvis_mining_defense", "nauvis_forest_fire", "nauvis_oil_pumpjacks", "nauvis_oil_refinery",
            "nauvis_early_smelting", "nauvis_train_station", "nauvis_logistic_robots", "nauvis_nuclear_power",
            "nauvis_train_junction", "nauvis_artillery", "nauvis_biter_base_spidertron", "nauvis_biter_base_artillery",
            "nauvis_biter_base_laser_defense", "nauvis_biter_base_player_attack", "nauvis_biter_base_steamrolled",
            "nauvis_chase_player", "nauvis_big_defense", "nauvis_brutal_defeat", "nauvis_spider_ponds",
            "nauvis_uranium_processing"};
    static final String[] DLC = {"nauvis_biolab", "nauvis_tank_building", "nauvis_power_up", "nauvis_bus",
            "nauvis_rocket_factory", "nauvis_ship_rails", "nauvis_river_bridge", "nauvis_t_section", "platform_science",
            "platform_moving", "platform_messy_nuclear", "vulcanus_lava_forge", "vulcanus_crossing",
            "vulcanus_punishment", "vulcanus_sulfur_drop", "gleba_agri_towers", "gleba_pentapod_ponds",
            "gleba_egg_escape", "gleba_farm_attack", "gleba_grotto", "fulgora_city_crossing", "fulgora_recycling_hell",
            "fulgora_nightfall", "fulgora_race", "aquilo_send_help", "aquilo_starter"};

    private MenuScenes() {}

    /** "gleba_grotto" -> "gleba grotto" (the list on the test screen) */
    static String label(String id) { return id.replace('_', ' '); }

    static final String[] BUILT_IN = {"base", "elevated-rails", "quality", "recycler", "space-age"};

    /** The benchmark's own mod folder (--mod-directory). */
    static File modsRoot() { return Dirs.work("bench-mods"); }

    static File modDir() { return new File(modsRoot(), MOD); }

    static File sceneFile(File gameDir) { return new File(gameDir, "script-output/fnative-scene.txt"); }

    /** The mod for these scenes, each [seconds] long. */
    static void writeMod(File gameDir, List<String> scenes, int seconds) throws java.io.IOException {
        File d = modDir();
        d.mkdirs();
        // the game's own mods on as in the player's mod-list.json (all on without one), ours too
        String list = "";
        try {
            list = new String(Files.readAllBytes(new File(gameDir, "mods/mod-list.json").toPath()), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            // no list: the game's own mods on
        }
        StringBuilder ml = new StringBuilder("{\n  \"mods\": [\n");
        for (String m : BUILT_IN) {
            if (!new File(gameDir, "data/" + m).isDirectory()) continue;
            java.util.regex.Matcher x = java.util.regex.Pattern.compile("\"name\"\\s*:\\s*\"" + java.util.regex.Pattern.quote(m)
                    + "\"\\s*,\\s*\"enabled\"\\s*:\\s*(true|false)").matcher(list);
            boolean on = !x.find() || x.group(1).equals("true");
            ml.append("    {\"name\": \"").append(m).append("\", \"enabled\": ").append(on).append("},\n");
        }
        ml.append("    {\"name\": \"").append(MOD).append("\", \"enabled\": true}\n  ]\n}\n");
        Files.write(new File(modsRoot(), "mod-list.json").toPath(), ml.toString().getBytes(StandardCharsets.UTF_8));
        Files.write(new File(d, "info.json").toPath(), ("{\"name\": \"" + MOD + "\", \"version\": \"1.0.0\", \"title\": "
                + "\"FNative menu scenes (benchmark)\", \"author\": \"FNative\", \"factorio_version\": \"2.1\", "
                + "\"dependencies\": [\"base\"]}\n").getBytes(StandardCharsets.UTF_8));
        StringBuilder want = new StringBuilder();
        for (String s : scenes) want.append(want.length() > 0 ? ", " : "").append('"').append(s).append('"');
        String lua = "-- written by FNative for a benchmark of the menu scenes; taken away by the next start\n"
                + "local want = {" + want + "}\n"
                + "local all = data.raw[\"utility-constants\"][\"default\"].main_menu_simulations or {}\n"
                + "local keep = {}\n"
                + "for _, name in pairs(want) do\n"
                + "  local s = all[name]\n"
                + "  if s then\n"
                + "    s.length = " + seconds * 60 + "\n"
                + "    s.init = \"helpers.write_file('fnative-scene.txt', '\" .. name .. \"', false)\\n\" .. (s.init or \"\")\n"
                + "    keep[name] = s\n"
                + "  end\n"
                + "end\n"
                + "if next(keep) then data.raw[\"utility-constants\"][\"default\"].main_menu_simulations = keep end\n";
        Files.write(new File(d, "data-final-fixes.lua").toPath(), lua.getBytes(StandardCharsets.UTF_8));
        sceneFile(gameDir).delete();
    }

    static String current(File gameDir) {
        try {
            return new String(Files.readAllBytes(sceneFile(gameDir).toPath()), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return "";
        }
    }
}
