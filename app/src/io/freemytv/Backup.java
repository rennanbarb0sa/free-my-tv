package io.freemytv;

import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Process;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * RClean: a copy of the settings in one file, rclean-backup.json, in the TV's RClean folder and on any USB drive.
 * The app can't write there itself (targetSdk 33), so the TV's own ADB copies it between the app's external folder,
 * which the shell can reach, and those places. It holds the TMDB key: the person is told to keep it to themselves.
 */
@SuppressWarnings("deprecation")
final class Backup {
    private Backup() {}

    static final String NAME = "rclean-backup.json";
    private static final String[] PREFS = {"settings", "games", "home-ui"};
    private static final String[] FILES = {"remote-keys.txt", "night.txt", "playtime.properties", "kids.json"};

    static JSONObject collect(Context c) throws Exception {
        JSONObject out = new JSONObject();
        out.put("app", "RClean TV");
        out.put("version", 1);
        out.put("saved", System.currentTimeMillis());
        JSONObject prefs = new JSONObject();
        for (String name : PREFS) {
            JSONObject p = new JSONObject();
            for (Map.Entry<String, ?> e : c.getSharedPreferences(name, Context.MODE_MULTI_PROCESS).getAll().entrySet()) {
                Object v = e.getValue();
                JSONObject typed = new JSONObject();
                if (v instanceof Set) {
                    JSONArray a = new JSONArray();
                    for (Object o : (Set<?>) v) a.put(String.valueOf(o));
                    typed.put("set", a);
                } else if (v instanceof Boolean) typed.put("bool", v);
                else if (v instanceof Integer) typed.put("int", v);
                else if (v instanceof Long) typed.put("long", v);
                else if (v instanceof Float) typed.put("float", ((Float) v).doubleValue());
                else if (v != null) typed.put("str", String.valueOf(v));
                p.put(e.getKey(), typed);
            }
            prefs.put(name, p);
        }
        out.put("prefs", prefs);
        JSONObject files = new JSONObject();
        for (String name : FILES) {
            File f = new File(c.getFilesDir(), name);
            if (f.isFile()) files.put(name, new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        }
        out.put("files", files);
        return out;
    }

    static void apply(Context c, JSONObject in) throws Exception {
        if (!"RClean TV".equals(in.optString("app"))) throw new IOException("not an RClean backup");
        JSONObject prefs = in.getJSONObject("prefs");
        for (String name : PREFS) {
            JSONObject p = prefs.optJSONObject(name);
            if (p == null) continue;
            SharedPreferences.Editor e = c.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear();
            for (java.util.Iterator<String> it = p.keys(); it.hasNext(); ) {
                String key = it.next();
                JSONObject v = p.getJSONObject(key);
                if (v.has("set")) {
                    Set<String> s = new java.util.HashSet<>();
                    JSONArray a = v.getJSONArray("set");
                    for (int i = 0; i < a.length(); i++) s.add(a.getString(i));
                    e.putStringSet(key, s);
                } else if (v.has("bool")) e.putBoolean(key, v.getBoolean("bool"));
                else if (v.has("int")) e.putInt(key, v.getInt("int"));
                else if (v.has("long")) e.putLong(key, v.getLong("long"));
                else if (v.has("float")) e.putFloat(key, (float) v.getDouble("float"));
                else if (v.has("str")) e.putString(key, v.getString("str"));
            }
            e.commit();
        }
        JSONObject files = in.optJSONObject("files");
        if (files != null) {
            for (String name : FILES) {
                if (!files.has(name)) continue;
                try (FileOutputStream o = new FileOutputStream(new File(c.getFilesDir(), name))) {
                    o.write(files.getString(name).getBytes(StandardCharsets.UTF_8));
                }
            }
        }
    }

    private static File staging(Context c) {
        File dir = c.getExternalFilesDir(null);
        if (dir == null) dir = c.getFilesDir();
        return new File(dir, NAME);
    }

    private static String q(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /** USB drives and SD cards mounted now (/storage/XXXX-XXXX). */
    private static String volumesCmd() {
        return "for d in /storage/*-*; do [ -d \"$d\" ] && [ -w \"$d\" ] && echo \"$d\"; done";
    }

    /** Saves the file; returns where it went, one place per line. */
    static String save(Context c) throws Exception {
        File f = staging(c);
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(collect(c).toString(2).getBytes(StandardCharsets.UTF_8));
        }
        StringBuilder where = new StringBuilder();
        try (Adb adb = Adb.connect(c, 10_000, null)) {
            String src = q(f.getAbsolutePath());
            String r = adb.shell("mkdir -p /sdcard/RClean && cp " + src + " /sdcard/RClean/" + NAME + " && echo ok").trim();
            if (r.endsWith("ok")) where.append("Pasta RClean da TV");
            for (String v : adb.shell(volumesCmd()).trim().split("\n")) {
                v = v.trim();
                if (v.isEmpty()) continue;
                String ok = adb.shell("mkdir -p " + q(v + "/RClean") + " && cp " + src + " " + q(v + "/RClean/" + NAME)
                        + " && echo ok").trim();
                if (ok.endsWith("ok")) where.append(where.length() > 0 ? "\n" : "").append("Pen drive (").append(v).append(")");
            }
        } finally {
            if (!f.delete()) AppLog.w("backup: staging copy left");   // it holds the key: never left behind
        }
        if (where.length() == 0) throw new IOException("nothing could be written");
        return where.toString();
    }

    /** Restores from a USB drive's copy if there is one, else the TV's; returns where it came from. */
    static String restore(Context c) throws Exception {
        File f = staging(c);
        String from = null;
        try (Adb adb = Adb.connect(c, 10_000, null)) {
            java.util.List<String[]> places = new java.util.ArrayList<>();
            for (String v : adb.shell(volumesCmd()).trim().split("\n")) {
                if (!v.trim().isEmpty()) places.add(new String[] {v.trim() + "/RClean/" + NAME, "Pen drive"});
            }
            places.add(new String[] {"/sdcard/RClean/" + NAME, "Pasta RClean da TV"});
            for (String[] p : places) {
                String r = adb.shell("[ -f " + q(p[0]) + " ] && cp " + q(p[0]) + " " + q(f.getAbsolutePath())
                        + " && echo ok").trim();
                if (r.endsWith("ok")) { from = p[1]; break; }
            }
        }
        if (from == null) throw new IOException("no backup found");
        try {
            apply(c, new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)));
        } finally {
            if (!f.delete()) AppLog.w("backup: restored copy left");
        }
        return from;
    }

    /** The other processes keep the old values in memory: they end and start again with the restored ones. */
    static void restartOthers(Context c) {
        ActivityManager am = c.getSystemService(ActivityManager.class);
        if (am == null || am.getRunningAppProcesses() == null) return;
        for (ActivityManager.RunningAppProcessInfo p : am.getRunningAppProcesses()) {
            if (p.uid == Process.myUid() && p.pid != Process.myPid()) Process.killProcess(p.pid);
        }
    }
}
