package io.freemytv;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;

/**
 * Holding Back in a game (RetroArch in front) closes it and comes back to the Games screen. RetroArch is asked to quit
 * the way its own exit key does (Escape, through the TV's ADB), so it writes the game's save and its state first; a
 * short Back still reaches RetroArch, which opens its menu. Only keys from a real remote: injected ones skip the filter.
 */
final class GameExit {
    private GameExit() {}

    private static final long HOLD_MS = 700;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Runnable pending;

    /**
     * True when the key is Back in RetroArch (seen, never consumed). The key filter sees no repeats while a key is
     * held (Android makes them after it), so a timer started on the press tells a hold from a tap.
     */
    static boolean onKey(Context c, KeyEvent e, String front) {
        if (e.getKeyCode() != KeyEvent.KEYCODE_BACK || front == null || !front.startsWith("com.retroarch")) return false;
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            cancel();
            Context app = c.getApplicationContext();
            pending = () -> {
                pending = null;
                AppLog.w("games: Back held in " + front + ": leaving the game");
                new Thread(() -> quit(app), "game-exit").start();
            };
            MAIN.postDelayed(pending, HOLD_MS);
        } else if (e.getAction() == KeyEvent.ACTION_UP) {
            cancel();
        }
        return true;
    }

    private static void cancel() {
        if (pending != null) MAIN.removeCallbacks(pending);
        pending = null;
    }

    private static void quit(Context c) {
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
