package com.factorynative;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.json.JSONObject;

/**
 * Custom Vulkan drivers for the Vulkan renderer on Adreno (Turnip and the like, as Winlator, GameHub and the
 * emulators use): a driver zip in the AdrenoTools layout (meta.json with "name", "driverVersion" / "packageVersion",
 * "libraryName", and the .so) is unpacked into the app's own storage (files/vkdrivers/<id>/ — a driver cannot be
 * loaded from the shared storage), one is chosen (files/vkdrivers/chosen.txt, empty = the system's; the restart button hands it over too), and the game gets it
 * as FN_VK_DRIVER_DIR / FN_VK_DRIVER_NAME / FN_VK_HOOKS (libfnsdl vk_core.c loads it through libadrenotools; one that
 * does not load: the system's).
 */
final class VkDrivers {
    private VkDrivers() {}

    static final class Driver {
        String id, name, version, library;
        File dir;
    }

    static File root(Context c) {
        return new File(c.getFilesDir(), "vkdrivers");
    }

    /** Whether the phone has a Qualcomm chip / an Adreno GPU (the only ones such drivers are for). */
    static boolean adreno(Context c) {
        String soc = android.os.Build.VERSION.SDK_INT >= 31 ? String.valueOf(android.os.Build.SOC_MANUFACTURER) : "";
        String hw = String.valueOf(android.os.Build.HARDWARE) + " " + android.os.Build.BOARD;
        String gpu = c.getSharedPreferences("game", Context.MODE_PRIVATE).getString("gpuRenderer", "");
        return soc.equalsIgnoreCase("QTI") || soc.toLowerCase(java.util.Locale.ROOT).contains("qualcomm")
                || hw.toLowerCase(java.util.Locale.ROOT).contains("qcom") || gpu.contains("Adreno");
    }

    /** The drivers unpacked, by name. */
    static List<Driver> list(Context c) {
        List<Driver> l = new ArrayList<>();
        File[] ds = root(c).listFiles(File::isDirectory);
        if (ds == null) return l;
        for (File d : ds) {
            Driver dr = read(d);
            if (dr != null) l.add(dr);
        }
        l.sort((x, y) -> x.name.compareToIgnoreCase(y.name));
        return l;
    }

    private static Driver read(File d) {
        try {
            JSONObject m = new JSONObject(new String(java.nio.file.Files.readAllBytes(new File(d, "meta.json").toPath()), "UTF-8"));
            Driver dr = new Driver();
            dr.id = d.getName();
            dr.dir = d;
            dr.library = m.optString("libraryName", "");
            dr.name = m.optString("name", dr.id);
            dr.version = m.optString("driverVersion", m.optString("packageVersion", ""));
            return !dr.library.isEmpty() && new File(d, dr.library).isFile() ? dr : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * The chosen driver, or null: the system's. Kept in files/vkdrivers/chosen.txt (the app's own storage, read anew
     * by each process). Not the preferences (another process's copy can be stale: 0.372–0.376) and not Download
     * (0.378–0.379: a file the game's process had just written was read stale by the launcher's a second later — the
     * restart button started the old driver). The restart button also hands the choice over in its intent.
     */
    static Driver chosen(Context c, SharedPreferences unused) {
        return byId(c, chosenId(c));
    }

    static String chosenId(Context c) {
        try {
            File f = new File(root(c), "chosen.txt"), old = Dirs.work("vk-driver.txt");  // old: 0.378–0.379's place
            File use = f.isFile() && (!old.isFile() || f.lastModified() >= old.lastModified()) ? f : old.isFile() ? old : null;
            if (use != null) return new String(java.nio.file.Files.readAllBytes(use.toPath()), "UTF-8").trim();
        } catch (IOException e) {
            // none: the system's
        }
        return "";
    }

    static Driver byId(Context c, String id) {
        if (id == null || id.isEmpty() || id.contains("/") || id.contains("..")) return null;
        return read(new File(root(c), id));
    }

    /** The driver to use from the next start of the game ("" : the system's). */
    static void choose(Context c, String id) {
        try {
            File root = root(c);
            if (!root.isDirectory() && !root.mkdirs()) throw new IOException("no folder " + root);
            File t = new File(root, "chosen.txt.tmp"), f = new File(root, "chosen.txt");
            java.nio.file.Files.write(t.toPath(), id.getBytes("UTF-8"));
            if (!t.renameTo(f)) java.nio.file.Files.write(f.toPath(), id.getBytes("UTF-8"));
            Dirs.work("vk-driver.txt").delete();  // 0.378–0.379's place: no longer read
            // a trace of the choices (read by nobody: to check a start against the choice made before it)
            try (java.io.FileWriter w = new java.io.FileWriter(Dirs.work("vk-choice.log"), true)) {
                w.write(new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date())
                        + " chosen [" + id + "]\n");
            }
        } catch (IOException e) {
            android.widget.Toast.makeText(c, Tr.t("Выбор драйвера не записан: ") + e.getMessage(), android.widget.Toast.LENGTH_LONG).show();
        }
    }

    /** The game's settings for the chosen driver (none: the system's). */
    static List<String> env(Context c, SharedPreferences launcher, String handedId) {
        List<String> l = new ArrayList<>();
        Driver d = handedId != null ? byId(c, handedId) : chosen(c, launcher);  // the restart button's choice first
        if (d == null) return l;
        l.add("FN_VK_DRIVER_DIR=" + d.dir.getAbsolutePath() + "/");  // libadrenotools joins it with the name
        l.add("FN_VK_DRIVER_NAME=" + d.library);
        l.add("FN_VK_HOOKS=" + c.getApplicationInfo().nativeLibraryDir);
        return l;
    }

    /**
     * A driver zip unpacked (only its files' own names: no paths out of the folder); without meta.json the first .so
     * is the driver, named after the zip. Returns the driver, or throws with what is wrong.
     */
    static Driver importZip(Context c, Uri uri, String zipName) throws IOException {
        File root = root(c);
        if (!root.isDirectory() && !root.mkdirs()) throw new IOException("no folder " + root);
        File d = new File(root, "d" + System.currentTimeMillis());
        if (!d.mkdirs()) throw new IOException("no folder " + d);
        String firstSo = null;
        boolean meta = false;
        try (InputStream in = c.getContentResolver().openInputStream(uri); ZipInputStream z = new ZipInputStream(in)) {
            ZipEntry e;
            byte[] buf = new byte[1 << 16];
            long total = 0;
            while ((e = z.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String name = new File(e.getName()).getName();  // its own name only
                if (name.isEmpty() || name.startsWith(".")) continue;
                if (name.endsWith(".so") && firstSo == null) firstSo = name;
                meta |= name.equals("meta.json");
                try (FileOutputStream out = new FileOutputStream(new File(d, name))) {
                    int n;
                    while ((n = z.read(buf)) > 0) {
                        total += n;
                        if (total > (512L << 20)) throw new IOException("too big");
                        out.write(buf, 0, n);
                    }
                }
            }
        } catch (IOException | RuntimeException x) {
            delete(d);
            throw x instanceof IOException ? (IOException) x : new IOException(x);
        }
        if (firstSo == null) {
            delete(d);
            throw new IOException(Tr.t("в архиве нет драйвера (.so)"));
        }
        if (!meta) try {
            String n = zipName != null ? zipName.replaceAll("\\.zip$", "") : firstSo;
            java.nio.file.Files.write(new File(d, "meta.json").toPath(),
                    new JSONObject().put("name", n).put("libraryName", firstSo).toString().getBytes("UTF-8"));
        } catch (org.json.JSONException x) {
            throw new IOException(x);
        }
        Driver dr = read(d);
        if (dr == null) {
            delete(d);
            throw new IOException(Tr.t("в meta.json нет файла драйвера (libraryName)"));
        }
        return dr;
    }

    static void delete(File d) {
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) f.delete();
        d.delete();
    }
}
