package io.freemytv;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * RClean: Perfil infantil's setup, from Ferramentas. The first time: the apps, then a new PIN twice, then on. Later:
 * the PIN first, then turn it on, change the apps or change the PIN.
 */
public class KidsSetupActivity extends Activity {
    private static final int CHECK = 0, MENU = 1, APPS = 2, NEW_PIN = 3, CONFIRM = 4;
    private static final String[] MENU_ROWS = {"Ligar o Perfil infantil agora", "Escolher os apps liberados", "Trocar o PIN"};

    private SetupView view;
    private int step, focus, scroll;
    private boolean firstTime;
    private String firstPin = "", note = "";
    private int noteColor = 0xCCFFFFFF;
    private final PinPad pad = new PinPad();
    private final KidsPin.Guard guard = new KidsPin.Guard();
    private List<String[]> candidates = new ArrayList<>();
    private final Set<String> picked = new HashSet<>();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.init(this);
        firstTime = !Kids.configured(this);
        picked.addAll(Kids.apps(this));
        if (firstTime) openApps();
        else step = CHECK;
        view = new SetupView(this);
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.addView(view);
        root.addView(new NightMode.Overlay(this));
        setContentView(root);
        view.requestFocus();
    }

    private void openApps() {
        candidates = HomeApps.kidsCandidates(this);
        step = APPS;
        focus = 0;
        scroll = 0;
        note = "";
    }

    private void pinStep(int s, String text, int color) {
        step = s;
        pad.clear();
        note = text;
        noteColor = color;
    }

    private void onPinDone() {
        String pin = pad.pin();
        long now = android.os.SystemClock.uptimeMillis();
        switch (step) {
            case CHECK: {
                if (guard.waitMs(now) > 0) {
                    pinStep(CHECK, "Muitas tentativas. Espere " + ((guard.waitMs(now) + 999) / 1000) + " s.", 0xFFFFB4A8);
                    return;
                }
                boolean right = Kids.checkPin(this, pin);
                guard.record(now, right);
                if (right) {
                    step = MENU;
                    focus = 0;
                    note = "";
                } else pinStep(CHECK, guard.waitMs(now) > 0 ? "Muitas tentativas. Espere 60 s." : "PIN errado.", 0xFFFFB4A8);
                return;
            }
            case NEW_PIN:
                firstPin = pin;
                pinStep(CONFIRM, "", 0xCCFFFFFF);
                return;
            case CONFIRM:
                if (!pin.equals(firstPin)) {
                    pinStep(NEW_PIN, "Os PINs não são iguais. Comece de novo.", 0xFFFFB4A8);
                    return;
                }
                Kids.setPin(this, pin);
                if (firstTime) {
                    firstTime = false;
                    Kids.setOn(this, true);
                    goHome();
                } else {
                    step = MENU;
                    note = "PIN trocado.";
                    noteColor = 0xFFB8E6C1;
                }
                return;
            default:
        }
    }

    private void goHome() {
        startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }

    private void appsDone() {
        if (picked.isEmpty()) {
            note = "Escolha pelo menos um app.";
            noteColor = 0xFFFFB4A8;
            return;
        }
        List<String> keep = new ArrayList<>();   // in the list's order
        for (String[] c : candidates) if (picked.contains(c[0])) keep.add(c[0]);
        Kids.setApps(this, keep);
        if (firstTime || !Kids.hasPin(this)) pinStep(NEW_PIN, "", 0xCCFFFFFF);
        else {
            step = MENU;
            note = "Apps salvos.";
            noteColor = 0xFFB8E6C1;
        }
    }

    private boolean key(KeyEvent e) {
        int code = e.getKeyCode();
        if (step == CHECK || step == NEW_PIN || step == CONFIRM) {
            int r = pad.onKey(e);
            if (r == PinPad.CANCEL) {
                if (step == CHECK || firstTime && step == NEW_PIN) finish();
                else if (step == CONFIRM) pinStep(NEW_PIN, "", 0xCCFFFFFF);
                else step = MENU;
            } else if (r == PinPad.DONE) onPinDone();
            return true;
        }
        boolean back = code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_ESCAPE;
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_BUTTON_A;
        if ((back || ok) && e.getRepeatCount() > 0) return true;
        if (step == MENU) {
            if (back) finish();
            else if (code == KeyEvent.KEYCODE_DPAD_UP) focus = Math.max(0, focus - 1);
            else if (code == KeyEvent.KEYCODE_DPAD_DOWN) focus = Math.min(MENU_ROWS.length - 1, focus + 1);
            else if (ok) {
                note = "";
                if (focus == 0) {
                    Kids.setOn(this, true);
                    goHome();
                } else if (focus == 1) openApps();
                else pinStep(NEW_PIN, "", 0xCCFFFFFF);
            }
            return true;
        }
        // APPS: the candidates, then "Pronto"
        int rows = candidates.size() + 1;
        if (back) {
            if (firstTime) finish(); else step = MENU;
        } else if (code == KeyEvent.KEYCODE_DPAD_UP) focus = Math.max(0, focus - 1);
        else if (code == KeyEvent.KEYCODE_DPAD_DOWN) focus = Math.min(rows - 1, focus + 1);
        else if (ok) {
            if (focus == candidates.size()) appsDone();
            else {
                String pkg = candidates.get(focus)[0];
                if (!picked.remove(pkg)) picked.add(pkg);
                note = "";
            }
        }
        if (focus < scroll) scroll = focus;
        if (focus > scroll + 7) scroll = focus - 7;
        return true;
    }

    final class SetupView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG),
                stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        SetupView(Context c) {
            super(c);
            setFocusable(true);
            setFocusableInTouchMode(true);
            stroke.setStyle(Paint.Style.STROKE);
        }

        @Override public boolean onKeyDown(int code, KeyEvent e) {
            if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
                    || code == KeyEvent.KEYCODE_VOLUME_MUTE) return super.onKeyDown(code, e);
            boolean done = key(e);
            invalidate();
            return done;
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), k = w / 1280f;
            fill.setColor(0xFFFFFFFF);   // opaque: the last row left its see-through colour in the paint
            fill.setShader(new LinearGradient(0, 0, w, h, 0xFF101826, 0xFF05070C, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, fill);
            fill.setShader(null);
            text.setTextAlign(Paint.Align.LEFT);
            text.setTypeface(Ui.semibold);
            text.setColor(Color.WHITE);
            text.setTextSize(40 * k);
            c.drawText("Perfil infantil", 120 * k, 100 * k, text);
            if (step == CHECK || step == NEW_PIN || step == CONFIRM) {
                String title = step == CHECK ? "Digite o PIN do Perfil infantil"
                        : step == NEW_PIN ? "Crie um PIN de 4 números" : "Digite o PIN de novo";
                String hint = !note.isEmpty() ? note : step == NEW_PIN ? "Ele vai ser pedido para sair do perfil."
                        : step == CONFIRM ? "Para conferir." : "";
                pad.draw(c, w / 2, 150 * k, k, title, hint, note.isEmpty() ? 0xCCFFFFFF : noteColor);
                return;
            }
            text.setTypeface(Ui.regular);
            text.setTextSize(19 * k);
            text.setColor(0x99FFFFFF);
            String sub = step == MENU ? "O que você quer fazer?"
                    : "Marque os apps que podem aparecer no perfil (OK marca ou desmarca).";
            c.drawText(sub, 120 * k, 140 * k, text);
            float left = 120 * k, right = 760 * k, rh = 54 * k, top0 = 170 * k, step0 = 62 * k;
            List<String> labels = new ArrayList<>();
            if (step == MENU) for (String s : MENU_ROWS) labels.add(s);
            else {
                for (String[] cnd : candidates) labels.add(cnd[1]);
                labels.add("Pronto");
            }
            int first = step == APPS ? scroll : 0, last = Math.min(labels.size(), first + 8);
            for (int i = first; i < last; i++) {
                float top = top0 + (i - first) * step0;
                r.set(left, top, right, top + rh);
                boolean on = i == focus;
                boolean doneRow = step == APPS && i == candidates.size();
                fill.setColor(on ? Color.WHITE : doneRow ? 0x33FFFFFF : 0x1AFFFFFF);
                c.drawRoundRect(r, 14 * k, 14 * k, fill);
                text.setTypeface(doneRow ? Ui.semibold : Ui.medium);
                text.setTextSize(21 * k);
                text.setColor(on ? 0xFF111111 : Color.WHITE);
                c.drawText(labels.get(i), left + (step == APPS && !doneRow ? 70 : 24) * k, top + 35 * k, text);
                if (step == APPS && !doneRow) {
                    boolean checked = picked.contains(candidates.get(i)[0]);
                    r.set(left + 24 * k, top + 15 * k, left + 48 * k, top + 39 * k);
                    if (checked) {
                        fill.setColor(on ? 0xFF2E7D4F : 0xFF5DCAA5);
                        c.drawRoundRect(r, 6 * k, 6 * k, fill);
                        text.setColor(Color.WHITE);
                        text.setTextAlign(Paint.Align.CENTER);
                        c.drawText("✓", r.centerX(), r.centerY() + 7 * k, text);
                        text.setTextAlign(Paint.Align.LEFT);
                    } else {
                        stroke.setStrokeWidth(2 * k);
                        stroke.setColor(on ? 0xFF555555 : 0x99FFFFFF);
                        c.drawRoundRect(r, 6 * k, 6 * k, stroke);
                    }
                }
            }
            // right side: help or the last result
            text.setTypeface(Ui.regular);
            text.setTextSize(19 * k);
            text.setColor(note.isEmpty() ? 0xCCFFFFFF : noteColor);
            String help = !note.isEmpty() ? note : step == MENU
                    ? "Com o perfil ligado, a tela do RClean mostra só os apps liberados. Para sair, segure OK no relógio e digite o PIN."
                    : picked.size() + (picked.size() == 1 ? " app marcado." : " apps marcados.") + " Desça até Pronto quando terminar.";
            float y = 190 * k, x = 820 * k, max = w - 80 * k - x;
            StringBuilder line = new StringBuilder();
            for (String word : help.split(" ")) {
                String next = line.length() == 0 ? word : line + " " + word;
                if (text.measureText(next) > max && line.length() > 0) {
                    c.drawText(line.toString(), x, y, text);
                    y += 28 * k;
                    line = new StringBuilder(word);
                } else line = new StringBuilder(next);
            }
            c.drawText(line.toString(), x, y, text);
        }
    }
}
