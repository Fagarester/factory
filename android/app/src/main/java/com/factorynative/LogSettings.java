package com.factorynative;

import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * The log switches of the test screen ("Журналы"): what each one writes, and how it reaches the game process.
 * Native categories go as FN_LOG=<names> (common/fnlog.h: loader and libfnsdl, fnative.log); the CPU profiler as its
 * FN_PROF_* variables (threads.log, prof.log, sys.log); the app's own logs as AppLog flags. All off by default:
 * nothing is written then (the user's decision of 0.204: logs cost; now each one is a choice).
 */
final class LogSettings {
    /** One check box: preference key "log_<id>", its label and what it writes. */
    static final class Item {
        final String id, label, help;
        final int group;

        Item(int group, String id, String label, String help) {
            this.group = group;
            this.id = id;
            this.label = label;
            this.help = help;
        }

        String key() {
            return "log_" + id;
        }
    }

    static final int G_COMMON = 0, G_GL = 1, G_VK = 2, G_PROF = 3, G_APP = 4;
    static final String[] GROUPS = {"Общее (fnative.log)", "OpenGL ES (fnative.log)", "Vulkan (fnative.log)",
            "Профилировщик ЦП (отдельные файлы)", "Приложение (отдельные файлы)"};

    // ids of native categories are the FN_LOG names (common/fnlog.h); "prof_*" and "app_*" are not
    static final Item[] ITEMS = {
        new Item(G_COMMON, "core", "Загрузчик", "загрузка игры, перехваты, настройки запуска"),
        new Item(G_COMMON, "game", "Вывод самой игры", "всё, что игра пишет в stdout (много строк)"),
        new Item(G_COMMON, "sdl", "Окно и события SDL", "окно, текстовый ввод, работа в фоне, снимки"),
        new Item(G_COMMON, "audio", "Звук игры", "устройства вывода, громкость при рации"),
        new Item(G_COMMON, "frame", "Кадры раз в секунду", "FPS, среднее и худшее время кадра, UPS, ADPF"),
        new Item(G_COMMON, "tex", "Текстуры и форматы", "BC, ETC2 внутри игры, кэш атласов"),
        new Item(G_COMMON, "upscale", "Масштаб рендера", "апскейл GSR / билинейный, смена на ходу"),
        new Item(G_GL, "gl", "OpenGL ES: контекст и функции", "драйвер, расширения, нет функций, ошибки"),
        new Item(G_GL, "gldebug", "OpenGL ES: сообщения драйвера", "KHR_debug: ошибки и предупреждения драйвера"),
        new Item(G_GL, "gltrace", "OpenGL ES: трасса вызовов", "буферы, копии, отрисовки — очень много строк"),
        new Item(G_GL, "glprof", "OpenGL ES: профиль вызовов", "время драйвера по функциям каждые 300 кадров (замедляет)"),
        new Item(G_VK, "vk", "Vulkan: запуск и ошибки", "устройство, ошибки VkResult, переход на OpenGL ES"),
        new Item(G_VK, "vkdev", "Vulkan: устройство", "свойства, расширения, возможности, лимиты, память, форматы"),
        new Item(G_VK, "vkval", "Vulkan: слой проверки", "VK_LAYER_KHRONOS_validation и сообщения драйвера (замедляет)"),
        new Item(G_VK, "vkswap", "Vulkan: окно и swapchain", "поверхность, swapchain, каждый acquire и present"),
        new Item(G_VK, "vkframe", "Vulkan: кадр раз в секунду", "проходы, отрисовки, дескрипторы, загрузки, ожидания"),
        new Item(G_VK, "vkgpu", "Vulkan: время ГП", "метки времени: мс ГП на кадр и загрузка ГП"),
        new Item(G_VK, "vkmem", "Vulkan: память", "буферы, изображения, пулы дескрипторов"),
        new Item(G_VK, "vkpipe", "Vulkan: конвейеры и шейдеры", "компиляция, кэш SPIR-V и конвейеров, проходы"),
        new Item(G_VK, "vktex", "Vulkan: текстуры", "создание, форматы, чтение с ГП, мип-уровни"),
        new Item(G_VK, "vktrace", "Vulkan: трасса nvk", "один кадр каждые 10 с целиком и все загрузки — много строк"),
        new Item(G_PROF, "prof_threads", "Потоки (threads.log)", "ЦП каждого потока и частоты ядер раз в секунду"),
        new Item(G_PROF, "prof_sample", "Где тратится ЦП (prof.log)", "сэмплы ЦП по функциям каждые 5 с, медленные шаги"),
        new Item(G_PROF, "prof_sys", "Система (sys.log)", "память, подкачка, давление, температуры, батарея, ГП"),
        new Item(G_APP, "app_app", "Жизнь приложения (app.log)", "экран игры, управление, устройства ввода, клавиатура"),
        new Item(G_APP, "app_exits", "Причины выходов (exits.log)", "как завершались прошлые запуски, включая ANR"),
        new Item(G_APP, "app_anr", "Сторож зависаний (anr.log)", "стек UI-потока, если он стоит дольше 2 с"),
        new Item(G_APP, "app_logcat", "Журнал Android (logcat.txt)", "свои строки logcat: драйвер ГП, ART, SDL"),
    };

    private LogSettings() {}

    static boolean on(SharedPreferences p, Item i) {
        return p.getBoolean(i.key(), false);
    }

    // TEMPORARY (frame-time study, 2026-12-16): these logs are always on and the nvk trace always off; remove after
    private static final List<String> FRAME_STUDY = java.util.Arrays.asList("frame", "vkframe", "vkgpu");

    /** FN_LOG for the game: the native categories that are on, "" for none. */
    static String nativeCategories(SharedPreferences p) {
        StringBuilder sb = new StringBuilder();
        for (Item i : ITEMS)
            if (i.group <= G_VK && on(p, i) && !FRAME_STUDY.contains(i.id) && !i.id.equals("vktrace"))
                sb.append(sb.length() > 0 ? "," : "").append(i.id);
        for (String id : FRAME_STUDY) sb.append(sb.length() > 0 ? "," : "").append(id);
        return sb.toString();
    }

    /** "--fn-env" pairs of the CPU profiler (loader/prof.c reads them; FN_PROF_DIR is set by the launcher). */
    static List<String> profilerEnv(SharedPreferences p) {
        List<String> env = new ArrayList<>();
        String[][] map = {{"prof_threads", "FN_PROF_THREADS"}, {"prof_sample", "FN_PROF_SAMPLE"}, {"prof_sys", "FN_PROF_SYS"}};
        for (String[] m : map)  // TEMPORARY (frame-time study, freeze hunt): threads.log and prof.log always on
            env.add(m[1] + "=" + (p.getBoolean("log_" + m[0], false) || m[0].equals("prof_threads") || m[0].equals("prof_sample") ? "1" : "0"));
        return env;
    }

    /** AppLog flags of the app's own logs. */
    static int appFlags(SharedPreferences p) {
        int f = 0;
        if (p.getBoolean("log_app_app", false)) f |= AppLog.APP;
        if (p.getBoolean("log_app_exits", false)) f |= AppLog.EXITS;
        if (p.getBoolean("log_app_anr", false)) f |= AppLog.ANR;
        if (p.getBoolean("log_app_logcat", false)) f |= AppLog.LOGCAT;
        return f;
    }

    static int countOn(SharedPreferences p) {
        int n = 0;
        for (Item i : ITEMS) n += on(p, i) ? 1 : 0;
        return n;
    }
}
