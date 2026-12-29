package io.freemytv;

import android.content.Context;
import android.view.KeyEvent;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * RClean: Perfil infantil. kids.json in the app's files (on, salt, pin hash, apps), written by :home and read by
 * :keys too, which looks at it again at most every 2 s (onKeyEvent must stay light).
 */
final class Kids {
    private Kids() {}

    static final String GAMES = "rclean-games";

    private static JSONObject cached = new JSONObject();
    private static long readAt = -1, stamp = -1;

    private static File file(Context c) {
        return new File(c.getApplicationContext().getFilesDir(), "kids.json");
    }

    static synchronized JSONObject state(Context c) {
        long now = android.os.SystemClock.uptimeMillis();
        if (readAt >= 0 && now - readAt < 2_000) return cached;
        readAt = now;
        File f = file(c);
        long m = f.lastModified();
        if (m == stamp) return cached;
        stamp = m;
        try {
            cached = f.exists() ? new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8))
                    : new JSONObject();
        } catch (Exception e) {
            AppLog.w("kids: " + e);
            cached = new JSONObject();
        }
        return cached;
    }

    private static synchronized void write(Context c, JSONObject s) {
        File f = file(c), tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(s.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            AppLog.w("kids: " + e);
            return;
        }
        if (!tmp.renameTo(f)) AppLog.w("kids: could not replace the file");
        cached = s;
        readAt = android.os.SystemClock.uptimeMillis();
        stamp = f.lastModified();
    }

    static boolean on(Context c) {
        return state(c).optBoolean("on");
    }

    static boolean configured(Context c) {
        return !state(c).optString("pin").isEmpty() && !apps(c).isEmpty();
    }

    static boolean hasPin(Context c) {
        return !state(c).optString("pin").isEmpty();
    }

    static List<String> apps(Context c) {
        List<String> out = new ArrayList<>();
        JSONArray a = state(c).optJSONArray("apps");
        if (a != null) for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
        return out;
    }

    static boolean checkPin(Context c, String pin) {
        JSONObject s = state(c);
        return KidsPin.matches(s.optString("salt"), s.optString("pin"), pin);
    }

    private static JSONObject copy(Context c) {
        try {
            return new JSONObject(state(c).toString());
        } catch (org.json.JSONException e) {
            return new JSONObject();
        }
    }

    static void setPin(Context c, String pin) {
        JSONObject s = copy(c);
        String salt = KidsPin.newSalt();
        try {
            s.put("salt", salt).put("pin", KidsPin.hash(salt, pin));
        } catch (org.json.JSONException ignored) {
        }
        write(c, s);
    }

    static void setApps(Context c, List<String> apps) {
        JSONObject s = copy(c);
        try {
            s.put("apps", new JSONArray(apps));
        } catch (org.json.JSONException ignored) {
        }
        write(c, s);
    }

    static void setOn(Context c, boolean on) {
        JSONObject s = copy(c);
        try {
            s.put("on", on);
        } catch (org.json.JSONException ignored) {
        }
        write(c, s);
        AppLog.w("kids profile " + (on ? "on" : "off"));
    }

    /** With the profile on, the remote's app, colour, settings, apps and input keys do nothing (key service). */
    static boolean blocks(Context c, KeyEvent e) {
        int source = e.getSource();   // a game controller's buttons are left alone
        if ((source & android.view.InputDevice.SOURCE_GAMEPAD) == android.view.InputDevice.SOURCE_GAMEPAD
                || (source & android.view.InputDevice.SOURCE_JOYSTICK) == android.view.InputDevice.SOURCE_JOYSTICK) return false;
        int k = e.getKeyCode();
        boolean special = k == KeyEvent.KEYCODE_SETTINGS || k == KeyEvent.KEYCODE_NOTIFICATION
                || k == KeyEvent.KEYCODE_ALL_APPS || k == KeyEvent.KEYCODE_TV_INPUT
                || (k >= KeyEvent.KEYCODE_PROG_RED && k <= KeyEvent.KEYCODE_PROG_BLUE);
        if (!special) {
            for (int key : Prefs.KEYS) if (key == k) { special = true; break; }
        }
        return special && on(c);
    }
}
