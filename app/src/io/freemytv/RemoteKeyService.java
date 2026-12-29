package io.freemytv;

import android.accessibilityservice.AccessibilityService;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Sees the remote's keys before any app does, so the app buttons work from inside Netflix, Disney and the rest. The
 * system waits for it on every key (up to half a second), so it runs in a process of its own and does next to nothing.
 */
public class RemoteKeyService extends AccessibilityService {
    /** The package of the window in front, from the window changes this service already receives. */
    private volatile String front = "";

    @Override protected boolean onKeyEvent(KeyEvent event) {
        int game = GameExit.onPadKey(this, event, front);
        if (game == GameExit.TAKEN) return true;     // the PS button left the game
        if (game == GameExit.SEEN) return false;     // RetroArch still gets the key
        if (Kids.blocks(this, event)) return true;   // RClean: Perfil infantil
        // The colour keys stay with live TV, where the broadcast's interactive pages (Ginga) use them.
        int k = event.getKeyCode();
        if (k >= KeyEvent.KEYCODE_PROG_RED && k <= KeyEvent.KEYCODE_PROG_BLUE && liveTv(front)) return false;
        return RemoteKeys.onKey(this, event);
    }

    private static boolean liveTv(String pkg) {
        if (pkg.equals("com.vt.tv.tvcenter") || pkg.equals("tv.mopa.ginga")) return true;
        for (String live : HomeApps.LIVE_TV_APPS) if (live.equals(pkg)) return true;
        return false;
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.getPackageName() != null) {
            front = event.getPackageName().toString();
        }
    }

    @Override public void onInterrupt() {}
}
