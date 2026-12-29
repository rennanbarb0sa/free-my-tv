package io.freemytv;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;

/**
 * Pressing Back twice quickly (or holding it, where the remote says so) in a game closes it and comes back to Games. RetroArch is asked to quit
 * the way its own exit key does (Escape, through the TV's ADB), so it writes the game's save and its state first; a
 * short Back still reaches RetroArch, which opens its menu. Only keys from a real remote: injected ones skip the filter.
 */
final class GameExit {
    private GameExit() {}

    private static final long HOLD_MS = 700, DOUBLE_MS = 500;
    private static long lastDown;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Runnable pending;

    /**
     * True when the key is Back in RetroArch (seen, never consumed). The key filter sees no repeats while a key is
     * held (Android makes them after it), so a timer started on the press tells a hold from a tap.
     */
    /** What onKey did with a key: not RetroArch's business, seen (it still gets the key) or taken (it doesn't). */
    static final int PASS = 0, SEEN = 1, TAKEN = 2;

    /**
     * The PS button (BUTTON_MODE) in a game leaves it, the way Back pressed twice does, and RetroArch never sees it
     * (it would open its menu). Back is handled by onKey.
     */
    static int onPadKey(Context c, KeyEvent e, String front) {
        if (e.getKeyCode() != KeyEvent.KEYCODE_BUTTON_MODE) return onKey(c, e, front) ? SEEN : PASS;
        boolean retro = front != null && front.startsWith("com.retroarch");
        if (!retro && !marker(c).exists()) return PASS;
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            cancel();
            leave(c.getApplicationContext(), front, "PS button");
        }
        return TAKEN;
    }

    static boolean onKey(Context c, KeyEvent e, String front) {
        if (e.getKeyCode() != KeyEvent.KEYCODE_BACK) return false;
        // RetroArch's window changes don't always reach this service (seen on a Toshiba): the mark GamesActivity
        // leaves when it opens a game, gone once Games or the home screen is back in front, says it too.
        boolean retro = front != null && front.startsWith("com.retroarch");
        boolean marked = marker(c).exists();
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            AppLog.w("games: Back down, front " + front + (marked ? ", a game was opened" : ""));
        }
        if (!retro && !marked) return false;
        long now = e.getEventTime();
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            cancel();
            Context app = c.getApplicationContext();
            // Two quick presses leave the game. Some remotes (Toshiba's and Hisense's SmartRC) send Back's release
            // with its press however long it's held, so a hold can't be told from a tap there.
            if (now - lastDown < DOUBLE_MS) {
                lastDown = 0;
                leave(app, front, "Back pressed twice");
                return true;
            }
            lastDown = now;
            pending = () -> {
                pending = null;
                leave(app, front, "Back held");
            };
            MAIN.postDelayed(pending, HOLD_MS);
        } else if (e.getAction() == KeyEvent.ACTION_UP) {
            AppLog.w("games: Back up after " + (now - e.getDownTime()) + " ms");
            cancel();
        }
        return true;
    }

    private static void leave(Context app, String front, String why) {
        AppLog.w("games: " + why + " in " + front + ": leaving the game");
        new Thread(() -> quit(app), "game-exit").start();
    }

    private static java.io.File marker(Context c) {
        return new java.io.File(c.getFilesDir(), "game-playing");
    }

    /**
     * GamesActivity opened a game (its path), or Games or the home screen came back in front (null): the mark holds
     * the game and when it started, and its end adds the time played (at most 12 h, for a game left running) to
     * playtime.properties ("t:" + path, ms in all; "l:" + path, when it last ended).
     */
    static synchronized void playing(Context c, String path) {
        java.io.File f = marker(c);
        try {
            if (path != null) {
                try (java.io.OutputStream o = new java.io.FileOutputStream(f)) {
                    o.write((System.currentTimeMillis() + "\n" + path).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                return;
            }
            if (!f.exists()) return;
            String[] mark = new String(java.nio.file.Files.readAllBytes(f.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8).split("\n", 2);
            f.delete();
            if (mark.length < 2) return;
            long now = System.currentTimeMillis(), played = Math.min(12 * 3_600_000L, Math.max(0, now - Long.parseLong(mark[0])));
            java.util.Properties p = playtime(c);
            long total = Long.parseLong(p.getProperty("t:" + mark[1], "0")) + played;
            p.setProperty("t:" + mark[1], Long.toString(total));
            p.setProperty("l:" + mark[1], Long.toString(now));
            try (java.io.OutputStream o = new java.io.FileOutputStream(new java.io.File(c.getFilesDir(), "playtime.properties"))) {
                p.store(o, null);
            }
        } catch (java.io.IOException | RuntimeException e) {
            AppLog.w("games: game mark: " + e);
        }
    }

    /** The time played per game (see playing). */
    static java.util.Properties playtime(Context c) {
        java.util.Properties p = new java.util.Properties();
        java.io.File f = new java.io.File(c.getFilesDir(), "playtime.properties");
        if (f.exists()) {
            try (java.io.InputStream in = new java.io.FileInputStream(f)) {
                p.load(in);
            } catch (java.io.IOException | RuntimeException e) {
                AppLog.w("games: playtime: " + e);
            }
        }
        return p;
    }

    private static void cancel() {
        if (pending != null) MAIN.removeCallbacks(pending);
        pending = null;
    }

    private static void quit(Context c) {
        playing(c, null);
        try (Adb adb = Adb.connect(c, 5_000, null)) {
            adb.shell("input keyevent 111");   // KEYCODE_ESCAPE: RetroArch's exit key (GamesActivity.RETRO_CONFIG)
            Thread.sleep(1500);
        } catch (Exception e) {
            AppLog.w("games: leaving RetroArch: " + e);
        }
        try {
            c.startActivity(new Intent().setComponent(new ComponentName(c, GamesActivity.class))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        } catch (RuntimeException e) {
            AppLog.w("games: back to Games: " + e);
        }
    }
}
