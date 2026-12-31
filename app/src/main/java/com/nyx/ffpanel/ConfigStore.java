package com.nyx.ffpanel;

import android.content.Context;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

public final class ConfigStore {

    public static final String TARGET_PACKAGES[] = {
            "com.dts.freefiremax",
            "com.dts.freefireth"
    };

    private ConfigStore() {}

    public static String readAsset(Context context, String name) {
        try (InputStream in = context.getAssets().open(name);
             BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) sb.append(line).append('\n');
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    public static String toNativeConfig(String json) {
        Map<String, Object> root = MiniJson.asObject(MiniJson.parse(json));
        StringBuilder out = new StringBuilder();

        kv(out, "module", MiniJson.asString(root.get("module"), "libil2cpp.so"));

        Map<String, Object> entity = MiniJson.asObject(root.get("entity"));
        kv(out, "entity.list", MiniJson.asString(entity.get("list"), "0"));
        kv(out, "entity.count", MiniJson.asString(entity.get("count"), "0"));
        kv(out, "entity.pointer_array", MiniJson.asString(entity.get("pointer_array"), "1"));
        kv(out, "entity.stride", MiniJson.asString(entity.get("stride"), "0"));
        kv(out, "entity.pos", MiniJson.asString(entity.get("pos"), "0"));
        kv(out, "entity.health", MiniJson.asString(entity.get("health"), "0"));
        kv(out, "entity.team", MiniJson.asString(entity.get("team"), "0"));
        kv(out, "entity.alive", MiniJson.asString(entity.get("alive"), "0"));

        Map<String, Object> view = MiniJson.asObject(root.get("view"));
        kv(out, "view.matrix", MiniJson.asString(view.get("matrix"), "0"));
        kv(out, "local.team", MiniJson.asString(view.get("local_team"), "0"));

        Map<String, Object> patches = MiniJson.asObject(root.get("patches"));
        for (Map.Entry<String, Object> entry : patches.entrySet()) {
            List<Object> specs = MiniJson.asArray(entry.getValue());
            for (int i = 0; i < specs.size(); i++) {
                Map<String, Object> spec = MiniJson.asObject(specs.get(i));
                String rva = MiniJson.asString(spec.get("rva"), "0");
                String bytes = MiniJson.asString(spec.get("bytes"), "");
                if (!bytes.trim().isEmpty()) {
                    kv(out, "patch." + entry.getKey() + "." + i, rva + ":" + bytes);
                }
            }
        }
        return out.toString();
    }

    private static void kv(StringBuilder out, String key, String value) {
        out.append(key).append('=').append(value).append('\n');
    }

    public static String findRunningTarget() {
        boolean root = RootShell.hasRoot();
        boolean shizuku = !root && ShizukuBridge.available();
        for (String pkg : TARGET_PACKAGES) {
            int pid = root ? RootShell.pidOf(pkg)
                    : (shizuku ? ShizukuBridge.pidOf(pkg) : 0);
            if (pid > 0) return pkg;
        }
        return "";
    }
}
