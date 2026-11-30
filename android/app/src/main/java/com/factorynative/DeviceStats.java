package com.factorynative;

import android.content.Context;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Readings of the phone for the HUD and the benchmark: CPU load per core and of the game, core clocks, GPU load and
 * clock, battery watts. Each reads what the system allows ("–" / -1 otherwise). Load values are differences since
 * the previous call of the same instance.
 */
final class DeviceStats {
    private final Context ctx;
    final int cores = Runtime.getRuntime().availableProcessors();
    private long[] prevCoreBusy, prevCoreTotal;
    private long prevProcTicks, prevProcTime;

    DeviceStats(Context ctx) {
        this.ctx = ctx;
    }

    static String readLine(String path) {
        try (BufferedReader r = new BufferedReader(new FileReader(path))) {
            String l = r.readLine();
            return l != null ? l.trim() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static long readLong(String path) {
        String l = readLine(path);
        try {
            return l != null ? Long.parseLong(l) : Long.MIN_VALUE;
        } catch (NumberFormatException e) {
            return Long.MIN_VALUE;
        }
    }

    // ---- CPU

    /** Per-core busy %, from /proc/stat (null when the system hides it, or on the first call). */
    int[] coreLoads() {
        long[] busy = new long[cores], total = new long[cores];
        boolean any = false;
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/stat"))) {
            String l;
            while ((l = r.readLine()) != null) {
                if (!l.startsWith("cpu") || l.startsWith("cpu ")) continue;
                String[] f = l.trim().split("\\s+");
                int c = Integer.parseInt(f[0].substring(3));
                if (c >= cores) continue;
                long idle = Long.parseLong(f[4]) + Long.parseLong(f[5]), sum = 0;
                for (int i = 1; i < f.length && i <= 8; i++) sum += Long.parseLong(f[i]);
                busy[c] = sum - idle;
                total[c] = sum;
                any = true;
            }
        } catch (Exception e) {
            return null;
        }
        if (!any) return null;
        int[] load = null;
        if (prevCoreTotal != null) {
            load = new int[cores];
            for (int c = 0; c < cores; c++) {
                long dt = total[c] - prevCoreTotal[c];
                load[c] = dt > 0 ? (int) Math.round(100.0 * (busy[c] - prevCoreBusy[c]) / dt) : 0;
            }
        }
        prevCoreBusy = busy;
        prevCoreTotal = total;
        return load;
    }

    /** CPU time of the game process, % of all cores; -1 unknown. */
    int processLoad() {
        String l = readLine("/proc/self/stat");
        if (l == null) return -1;
        String[] f = l.substring(l.lastIndexOf(')') + 2).split(" ");
        long ticks = Long.parseLong(f[11]) + Long.parseLong(f[12]);  // utime + stime (fields 14, 15)
        long now = android.os.SystemClock.elapsedRealtime();
        int r = -1;
        if (prevProcTime > 0 && now > prevProcTime)
            // ticks are 1/100 s: % = (ticks / 100) / (ms / 1000) / cores * 100
            r = (int) Math.round((ticks - prevProcTicks) * 1000.0 / ((now - prevProcTime) * (double) cores));
        prevProcTicks = ticks;
        prevProcTime = now;
        return r;
    }

    /** Mean of all cores, else the game's share; -1 unknown. */
    float cpuNow() {
        int[] loads = coreLoads();
        if (loads != null) {
            int sum = 0;
            for (int v : loads) sum += v;
            return sum / (float) cores;
        }
        return processLoad();
    }

    static String coreMhz(int core, String file) {
        String v = readLine("/sys/devices/system/cpu/cpu" + core + "/cpufreq/" + file);
        try {
            return v != null ? String.valueOf(Long.parseLong(v) / 1000) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The fastest core's clock now, MHz; -1 unknown. */
    float maxCoreMhz() {
        long best = -1;
        for (int c = 0; c < cores; c++) {
            String v = coreMhz(c, "scaling_cur_freq");
            if (v != null) best = Math.max(best, Long.parseLong(v));
        }
        return best;
    }

    // ---- GPU: Adreno (kgsl), Mali (MediaTek / Samsung / generic devfreq)
    static final String[] GPU_BUSY = {
        "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
        "/sys/kernel/ged/hal/gpu_utilization",
        "/sys/class/misc/mali0/device/utilization",
        "/sys/kernel/gpu/gpu_busy",
    };
    static final String[] GPU_FREQ = {
        "/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq",
        "/sys/kernel/ged/hal/current_freqency",
        "/sys/class/misc/mali0/device/devfreq/cur_freq",
        "/sys/kernel/gpu/gpu_clock",
    };
    static final String[] GPU_MAX = {
        "/sys/class/kgsl/kgsl-3d0/max_gpuclk",
        "/sys/class/misc/mali0/device/devfreq/max_freq",
        "/sys/kernel/gpu/gpu_max_clock",
    };
    private static final String[] GPU_NAMES = {"Adreno (kgsl)", "Mali (MediaTek GED)", "Mali", "GPU"};
    private static final Pattern NUMBER = Pattern.compile("\\d+");

    /** The first number of the first readable file; -1 none. */
    static long firstNumber(String[] paths) {
        for (String p : paths) {
            String l = readLine(p);
            if (l == null) continue;
            Matcher m = NUMBER.matcher(l);
            if (m.find()) return Long.parseLong(m.group());
        }
        return -1;
    }

    /** Which of the GPU_BUSY files answers (its GPU's name), "GPU" when none. */
    static String gpuName() {
        for (int i = 0; i < GPU_BUSY.length; i++)
            if (readLine(GPU_BUSY[i]) != null) return GPU_NAMES[i];
        return "GPU";
    }

    static long toMhz(long v) {
        return v > 10_000_000 ? v / 1_000_000 : v > 10_000 ? v / 1000 : v;  // Hz, kHz or MHz
    }

    // ---- battery

    /** Whole phone, from the battery: current x voltage, "%.1f W"; "зарядка" while charging, "– W" unknown. */
    String batteryWatts() {
        android.content.Intent bat = ctx.registerReceiver(null, new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
        android.os.BatteryManager bm = (android.os.BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
        if (bat == null || bm == null) return "– W";
        // Kernel values first (pack voltage: dual-cell phones may report one cell's voltage through BatteryManager),
        // else BatteryManager.
        long uv = readLong("/sys/class/power_supply/battery/voltage_now");
        long ua = readLong("/sys/class/power_supply/battery/current_now");
        if (uv <= 0 || ua == Long.MIN_VALUE) {
            uv = bat.getIntExtra(android.os.BatteryManager.EXTRA_VOLTAGE, 0) * 1000L;
            if (uv > 0 && uv < 1000000) uv *= 1000;  // a few devices report volts
            ua = bm.getLongProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        }
        if (ua == Long.MIN_VALUE || ua == 0 || uv <= 0) return "– W";
        double volts = uv / 1e6, amps = Math.abs(ua) / 1e6;
        if (amps * volts < 0.05) amps *= 1000;  // device reports milliamps
        boolean charging = bat.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0;
        return charging ? Tr.t("зарядка") : String.format(Locale.ROOT, "%.1f W", amps * volts);
    }

    /** Watts as a number; -1 unknown or charging. */
    float wattsNow() {
        String w = batteryWatts();
        try {
            return Float.parseFloat(w.replace(" W", ""));
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
