package com.factorynative;

import java.nio.file.*;

/** Writes a profile file (.icp or .fnp) as FNative's .fnp: tests/pads/to-fnp.sh IN OUT (the bundled profile's maker). */
public class ToFnp {
    public static void main(String[] a) throws Exception {
        PadProfile p = PadProfile.parse(new String(Files.readAllBytes(Paths.get(a[0])), "UTF-8"));
        p.userModified = false;  // a bundled profile: brought up to the app's version until the player saves it
        Files.write(Paths.get(a[1]), PadFormat.write(p).getBytes("UTF-8"));
    }
}
