package com.nyx.ffpanel;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.InputStreamReader;

public final class RootShell {

    private static final String[] SU_PATHS = new String[] {
            "su",
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/vendor/bin/su",
            "/apex/com.android.runtime/bin/su",
            "magisk"
    };

    private static volatile String suPath = null;
    private static volatile boolean checked = false;

    private RootShell() {}

    public static String suBinary() {
        if (checked) return suPath;
        for (String candidate : SU_PATHS) {
            Result r = exec(candidate, "id");
            if (r.exit == 0 && r.output.contains("uid=0")) {
                suPath = candidate;
                checked = true;
                return suPath;
            }
        }
        checked = true;
        suPath = null;
        return null;
    }

    public static boolean hasRoot() {
        return suBinary() != null;
    }

    public static int pidOf(String packageName) {
        Result r = run("pidof " + packageName);
        if (r.exit != 0 || r.output.trim().isEmpty()) return 0;
        String[] parts = r.output.trim().split("\\s+");
        try {
            return Integer.parseInt(parts[parts.length - 1]);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    public static void tap(int x, int y) {
        run("input tap " + x + " " + y);
    }

    public static void swipe(int x1, int y1, int x2, int y2, int durationMs) {
        run("input swipe " + x1 + " " + y1 + " " + x2 + " " + y2 + " " + durationMs);
    }

    public static Result run(String command) {
        String su = suBinary();
        if (su == null) return new Result(-1, "sem root / su indisponivel");
        return exec(su, command);
    }

    private static Result exec(String su, String command) {
        Process process = null;
        try {
            process = new ProcessBuilder(su, "-c", command)
                    .redirectErrorStream(true)
                    .start();
            DataOutputStream stdin = new DataOutputStream(process.getOutputStream());
            stdin.writeBytes(command + "\nexit\n");
            stdin.flush();
            stdin.close();

            StringBuilder out = new StringBuilder();
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()));
            String line;
            while ((line = reader.readLine()) != null) {
                out.append(line).append('\n');
            }
            reader.close();
            int exit = process.waitFor();
            return new Result(exit, out.toString());
        } catch (Exception e) {
            return new Result(-1, String.valueOf(e.getMessage()));
        } finally {
            if (process != null) process.destroy();
        }
    }

    public static final class Result {
        public final int exit;
        public final String output;

        Result(int exit, String output) {
            this.exit = exit;
            this.output = output;
        }
    }
}
