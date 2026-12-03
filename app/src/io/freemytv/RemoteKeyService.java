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
        if (GameExit.onKey(this, event, front)) return false;   // RetroArch still gets the key
        return RemoteKeys.onKey(this, event);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.getPackageName() != null) {
            front = event.getPackageName().toString();
        }
    }

    @Override public void onInterrupt() {}
}
