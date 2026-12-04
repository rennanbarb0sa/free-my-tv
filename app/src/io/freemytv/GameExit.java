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

    /** GamesActivity opened a game (true), or Games or the home screen came back in front (false). */
    static void playing(Context c, boolean on) {
        java.io.File f = marker(c);
        try {
            if (on) f.createNewFile();
            else f.delete();
        } catch (java.io.IOException e) {
            AppLog.w("games: game mark: " + e);
        }
    }

    private static void cancel() {
        if (pending != null) MAIN.removeCallbacks(pending);
        pending = null;
    }

    private static void quit(Context c) {
        playing(c, false);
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
