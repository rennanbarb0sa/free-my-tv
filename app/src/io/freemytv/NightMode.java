package io.freemytv;

import android.content.Context;
import android.graphics.Canvas;
import android.view.View;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.TimeZone;

/**
 * RClean: Modo noite. Between two times the home screen and Games are darker and warmer. The setting is a file
 * (night.txt: on, start minute, end minute, strength) read by every process, at most every 30 s.
 */
final class NightMode {
    private NightMode() {}

    static final String[] LEVELS = {"Leve", "Média", "Forte"};
    private static final int[] ALPHA = {0x40, 0x6B, 0x96};

    private static long readAt;
    private static int[] cached = {0, 22 * 60, 6 * 60, 1};

    private static File file(Context c) {
        return new File(c.getFilesDir(), "night.txt");
    }

    /** on (0 or 1), start and end (minutes of the day), strength (0 to 2). */
    static synchronized int[] settings(Context c) {
        long now = System.currentTimeMillis();
        if (now - readAt < 30_000) return cached;
        readAt = now;
        File f = file(c);
        if (f.exists()) {
            try {
                String[] p = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim().split(",");
                cached = new int[] {Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]),
                        Math.max(0, Math.min(2, Integer.parseInt(p[3])))};
            } catch (IOException | RuntimeException e) {
                AppLog.w("night: " + e);
            }
        }
        return cached;
    }

    static synchronized void save(Context c, int[] s) {
        try (FileOutputStream o = new FileOutputStream(file(c))) {
            o.write((s[0] + "," + s[1] + "," + s[2] + "," + s[3]).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            AppLog.w("night: " + e);
        }
        cached = s.clone();
        readAt = System.currentTimeMillis();
    }

    /** Whether this minute of the day is in the window (which may run past midnight). */
    static boolean inWindow(int minute, int start, int end) {
        return start == end ? false : start < end ? minute >= start && minute < end : minute >= start || minute < end;
    }

    /** The colour laid over the screen now, or 0. */
    static int overlay(Context c) {
        int[] s = settings(c);
        if (s[0] == 0) return 0;
        long now = System.currentTimeMillis();
        int minute = (int) (((now + TimeZone.getDefault().getOffset(now)) / 60_000L) % (24 * 60));
        if (!inWindow(minute, s[1], s[2])) return 0;
        return ALPHA[s[3]] << 24 | 0x1A0C00;   // dark, a little warm
    }

    static String time(int minute) {
        return String.format(java.util.Locale.ROOT, "%02d:%02d", minute / 60, minute % 60);
    }

    /** The layer over a screen: draws the colour when it's night there, and looks again every minute. */
    static final class Overlay extends View {
        Overlay(Context c) {
            super(c);
            setFocusable(false);
            setClickable(false);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas c) {
            int color = overlay(getContext());
            if (color != 0) c.drawColor(color);
            postInvalidateDelayed(60_000);
        }
    }
}
