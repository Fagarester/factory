package com.factorynative;

import android.os.Environment;

import java.io.File;

/** The app's folder in shared storage (BuildConfig.WORK_DIR): config, env.txt, logs, measurements, caches of nvk. */
final class Dirs {
    private Dirs() {}

    static File work() {
        return new File(Environment.getExternalStorageDirectory(), BuildConfig.WORK_DIR);
    }

    static File work(String name) {
        return new File(work(), name);
    }
}
