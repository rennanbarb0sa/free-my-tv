package io.freemytv;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.KeyEvent;

/** RClean: a 4-digit keypad for the remote (arrows and OK, or the number keys), drawn on a Canvas. */
final class PinPad {
    static final int NONE = 0, CHANGED = 1, DONE = 2, CANCEL = 3;
    private static final String[] KEYS = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "←", "0", "OK"};

    final StringBuilder digits = new StringBuilder();
    private int focus = 4;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG),
            text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    PinPad() {
        stroke.setStyle(Paint.Style.STROKE);
        text.setTextAlign(Paint.Align.CENTER);
    }

    void clear() {
        digits.setLength(0);
        focus = 4;
    }

    String pin() {
        return digits.toString();
    }

    private int type(String key) {
        if (key.equals("←")) {
            if (digits.length() > 0) digits.setLength(digits.length() - 1);
            return CHANGED;
        }
        if (key.equals("OK")) return digits.length() == KidsPin.LENGTH ? DONE : NONE;
        if (digits.length() < KidsPin.LENGTH) digits.append(key);
        return digits.length() == KidsPin.LENGTH ? DONE : CHANGED;
    }

    /** Key down events only. */
    int onKey(KeyEvent e) {
        int k = e.getKeyCode();
        if (k >= KeyEvent.KEYCODE_0 && k <= KeyEvent.KEYCODE_9) return type(String.valueOf(k - KeyEvent.KEYCODE_0));
        if (k >= KeyEvent.KEYCODE_NUMPAD_0 && k <= KeyEvent.KEYCODE_NUMPAD_9) return type(String.valueOf(k - KeyEvent.KEYCODE_NUMPAD_0));
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_UP: if (focus >= 3) focus -= 3; return CHANGED;
            case KeyEvent.KEYCODE_DPAD_DOWN: if (focus < 9) focus += 3; return CHANGED;
            case KeyEvent.KEYCODE_DPAD_LEFT: if (focus % 3 > 0) focus--; return CHANGED;
            case KeyEvent.KEYCODE_DPAD_RIGHT: if (focus % 3 < 2) focus++; return CHANGED;
            case KeyEvent.KEYCODE_DEL: return type("←");
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
                return e.getRepeatCount() == 0 ? type(KEYS[focus]) : NONE;
            case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_BUTTON_B: case KeyEvent.KEYCODE_ESCAPE:
                return e.getRepeatCount() == 0 ? CANCEL : NONE;
            default: return NONE;
        }
    }

    /** Draws title, dots and keypad centred on cx, from top; k is the screen's scale (1 at 1280 wide). */
    void draw(Canvas c, float cx, float top, float k, String title, String note, int noteColor) {
        text.setTypeface(Ui.semibold);
        text.setTextSize(28 * k);
        text.setColor(0xFFFFFFFF);
        c.drawText(title, cx, top + 30 * k, text);
        float dy = top + 80 * k, gap = 36 * k;
        for (int i = 0; i < KidsPin.LENGTH; i++) {
            float x = cx + (i - (KidsPin.LENGTH - 1) / 2f) * gap;
            if (i < digits.length()) {
                fill.setColor(0xFFFFFFFF);
                c.drawCircle(x, dy, 10 * k, fill);
            } else {
                stroke.setColor(0xCCFFFFFF);
                stroke.setStrokeWidth(2.5f * k);
                c.drawCircle(x, dy, 10 * k, stroke);
            }
        }
        float kw = 84 * k, kh = 58 * k, kg = 12 * k, left = cx - (3 * kw + 2 * kg) / 2, kt = dy + 40 * k;
        text.setTypeface(Ui.medium);
        text.setTextSize(24 * k);
        for (int i = 0; i < KEYS.length; i++) {
            float x = left + (i % 3) * (kw + kg), y = kt + (i / 3) * (kh + kg);
            r.set(x, y, x + kw, y + kh);
            boolean on = i == focus;
            fill.setColor(on ? 0xFFFFFFFF : 0x24FFFFFF);
            c.drawRoundRect(r, 14 * k, 14 * k, fill);
            text.setColor(on ? 0xFF111111 : 0xFFFFFFFF);
            c.drawText(KEYS[i], r.centerX(), r.centerY() + 8.5f * k, text);
        }
        if (note != null && !note.isEmpty()) {
            text.setTypeface(Ui.regular);
            text.setTextSize(19 * k);
            text.setColor(noteColor);
            c.drawText(note, cx, kt + 4 * (kh + kg) + 26 * k, text);
        }
    }
}
