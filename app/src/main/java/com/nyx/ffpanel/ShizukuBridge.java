package com.nyx.ffpanel;

import android.content.pm.PackageManager;

import java.lang.reflect.Method;
import java.util.Locale;

import rikka.shizuku.Shizuku;

public final class ShizukuBridge {

    private ShizukuBridge() {}

    public static boolean available() {
        try {
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isInstalled() {
        try {
            Shizuku.checkSelfPermission();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static String shell(String command) {
        try {
            Method method = Shizuku.class.getDeclaredMethod(
                    "newProcess", String[].class, String[].class, String.class);
            method.setAccessible(true);
            Process process = (Process) method.invoke(
                    null, new String[] { "sh", "-c", command }, null, null);
            if (process == null) return "";
            StringBuilder out = new StringBuilder();
            byte[] buf = new byte[4096];
            int n;
            while ((n = process.getInputStream().read(buf)) > 0) {
                out.append(new String(buf, 0, n, "UTF-8"));
            }
            try { process.waitFor(); } catch (InterruptedException ignored) {}
            process.destroy();
            return out.toString();
        } catch (Throwable e) {
            return "";
        }
    }

    public static int pidOf(String packageName) {
        String out = shell("pidof " + packageName).trim();
        if (out.isEmpty()) return 0;
        String[] parts = out.split("\\s+");
        try {
            return Integer.parseInt(parts[parts.length - 1]);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    public static long moduleBase(int pid, String name) {
        String out = shell("grep -m1 '" + name + "' /proc/" + pid + "/maps");
        int dash = out.indexOf('-');
        if (dash <= 0) return 0;
        try {
            return Long.parseLong(out.substring(0, dash).trim(), 16);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    public static void tap(int x, int y) {
        shell(String.format(Locale.US, "input tap %d %d", x, y));
    }

    public static void swipe(int x1, int y1, int x2, int y2, int durationMs) {
        shell(String.format(Locale.US, "input swipe %d %d %d %d %d",
                x1, y1, x2, y2, durationMs));
    }
}
