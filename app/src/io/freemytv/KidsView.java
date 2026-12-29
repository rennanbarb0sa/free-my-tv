package io.freemytv;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** RClean: the home screen while the Perfil infantil is on, over HomeView: the allowed apps only, big. */
final class KidsView extends View {
    interface Exit { void exited(); }

    private static final class Card {
        String pkg, label;
        Bitmap art;
        BitmapShader shader;
        int color = 0xFF3A4A66;
    }

    private final Activity activity;
    private final Exit exit;
    private final List<Card> cards = new ArrayList<>();
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG),
            art = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF r = new RectF(), icon = new RectF();
    private final Matrix m = new Matrix();
    private final PinPad pad = new PinPad();
    private final KidsPin.Guard guard = new KidsPin.Guard();
    private Shader sky;
    private float k = 1;
    private int focus, scrollRow;
    private boolean pinOpen;
    private String note = "";
    private int noteColor = 0xCCFFFFFF;

    KidsView(Activity a, Exit exit) {
        super(a);
        activity = a;
        this.exit = exit;
        setFocusable(true);
        setFocusableInTouchMode(true);
        load();
    }

    void load() {
        work.execute(() -> {
            PackageManager pm = activity.getPackageManager();
            List<Card> out = new ArrayList<>();
            for (String pkg : Kids.apps(activity)) {
                Card c = new Card();
                c.pkg = pkg;
                if (Kids.GAMES.equals(pkg)) {
                    if (!Config.GAMES) continue;
                    c.label = "Jogos";
                    c.art = android.graphics.BitmapFactory.decodeResource(activity.getResources(), R.drawable.retro_games);
                } else {
                    if (HomeApps.launchIntent(pm, pkg) == null) continue;   // uninstalled since
                    try {
                        c.label = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
                        Drawable d = pm.getApplicationBanner(pkg);
                        if (d == null) d = pm.getApplicationIcon(pkg);
                        c.art = toBitmap(d, d.getIntrinsicWidth() > d.getIntrinsicHeight() * 1.3f);
                    } catch (Exception e) {
                        AppLog.w("kids: " + pkg + " " + e);
                        if (c.label == null) c.label = pkg;
                    }
                }
                if (c.art != null) {
                    c.shader = new BitmapShader(c.art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                    int col = HomeApps.colorOf(c.art);
                    if (col != 0) c.color = col;
                }
                out.add(c);
            }
            post(() -> {
                cards.clear();
                cards.addAll(out);
                focus = Math.min(focus, Math.max(0, cards.size() - 1));
                invalidate();
            });
        });
    }

    private static Bitmap toBitmap(Drawable d, boolean banner) {
        int w = banner ? 320 : 180, h = banner ? 180 : 180;
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        d.setBounds(0, 0, w, h);
        d.draw(c);
        return b;
    }

    void destroy() {
        work.shutdownNow();
    }

    /** Home pressed: back to the first app, keypad closed. */
    void reset() {
        pinOpen = false;
        pad.clear();
        note = "";
        focus = cards.isEmpty() ? -1 : 0;
        scrollRow = 0;
        invalidate();
    }

    private int cols() {
        return cards.size() <= 3 ? Math.max(1, cards.size()) : 4;
    }

    boolean onKey(KeyEvent e) {
        int code = e.getKeyCode();
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN
                || code == KeyEvent.KEYCODE_VOLUME_MUTE || code == KeyEvent.KEYCODE_POWER) return false;
        if (e.getAction() != KeyEvent.ACTION_DOWN) return true;
        if (pinOpen) {
            int r = pad.onKey(e);
            if (r == PinPad.CANCEL) {
                pinOpen = false;
                pad.clear();
                note = "";
            } else if (r == PinPad.DONE) check();
            invalidate();
            return true;
        }
        int cols = cols();
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP:
                if (focus >= cols) focus -= cols; else focus = -1;
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (focus < 0) focus = cards.isEmpty() ? -1 : 0;
                else if (focus + cols < cards.size()) focus += cols;
                else if (focus / cols < (cards.size() - 1) / cols) focus = cards.size() - 1;
                break;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (focus > 0) focus--;
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (focus >= 0 && focus < cards.size() - 1) focus++;
                break;
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_BUTTON_A:
                if (focus < 0) {
                    if (e.getRepeatCount() >= 15) {   // held about a second and a half
                        pinOpen = true;
                        pad.clear();
                        note = "";
                    }
                } else if (e.getRepeatCount() == 0 && focus < cards.size()) open(cards.get(focus));
                break;
            default:
                return true;   // everything else does nothing here
        }
        if (focus >= 0) {
            int row = focus / cols;
            if (row < scrollRow) scrollRow = row;
            if (row > scrollRow + 1) scrollRow = row - 1;
        }
        invalidate();
        return true;
    }

    private void check() {
        long now = SystemClock.uptimeMillis();
        long wait = guard.waitMs(now);
        if (wait > 0) {
            note = "Muitas tentativas. Espere " + ((wait + 999) / 1000) + " s.";
            noteColor = 0xFFFFB4A8;
            pad.clear();
            return;
        }
        boolean right = Kids.checkPin(activity, pad.pin());
        guard.record(now, right);
        pad.clear();
        if (right) {
            Kids.setOn(activity, false);
            pinOpen = false;
            exit.exited();
            return;
        }
        long locked = guard.waitMs(now);
        note = locked > 0 ? "Muitas tentativas. Espere 60 s." : "PIN errado. Tente de novo.";
        noteColor = 0xFFFFB4A8;
    }

    private void open(Card c) {
        try {
            Intent intent = Kids.GAMES.equals(c.pkg)
                    ? new Intent().setComponent(new ComponentName(activity, GamesActivity.class))
                    : HomeApps.launchIntent(activity.getPackageManager(), c.pkg);
            if (intent == null) return;
            activity.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (android.content.ActivityNotFoundException | SecurityException e) {
            AppLog.w("kids: can't open " + c.pkg);
        }
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        k = w / 1280f;
        sky = new LinearGradient(0, 0, 0, h, 0xFF2B5F9E, 0xFF14263F, Shader.TileMode.CLAMP);
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        fill.setColor(0xFFFFFFFF);   // opaque: the last card left its colour in the paint
        fill.setShader(sky);
        c.drawRect(0, 0, w, h, fill);
        fill.setShader(null);

        // clock (focus -1: held OK opens the keypad)
        String time = new SimpleDateFormat(android.text.format.DateFormat.is24HourFormat(activity) ? "HH:mm" : "h:mm",
                Ui.locale()).format(new Date());
        text.setTextAlign(Paint.Align.LEFT);
        text.setTypeface(Ui.semibold);
        text.setTextSize(64 * k);
        float tw = text.measureText(time);
        if (focus < 0 && !pinOpen) {
            r.set(48 * k, 40 * k, 80 * k + tw, 128 * k);
            fill.setColor(0x33FFFFFF);
            c.drawRoundRect(r, 20 * k, 20 * k, fill);
        }
        text.setColor(Color.WHITE);
        c.drawText(time, 64 * k, 108 * k, text);
        if (focus < 0 && !pinOpen) {
            text.setTypeface(Ui.regular);
            text.setTextSize(18 * k);
            text.setColor(0xCCFFFFFF);
            c.drawText("Segure OK para sair do Perfil infantil", 64 * k, 160 * k, text);
        }
        // badge
        text.setTypeface(Ui.medium);
        text.setTextSize(17 * k);
        String badge = "Perfil infantil";
        float bw = text.measureText(badge) + 32 * k;
        r.set(w - 64 * k - bw, 58 * k, w - 64 * k, 92 * k);
        fill.setColor(0xFFFAEEDA);
        c.drawRoundRect(r, 17 * k, 17 * k, fill);
        text.setColor(0xFF633806);
        text.setTextAlign(Paint.Align.CENTER);
        c.drawText(badge, r.centerX(), r.centerY() + 6 * k, text);

        // cards
        int cols = cols();
        float cw = (cards.size() <= 3 ? 320 : 250) * k, ch = cw * 9 / 16, gap = 40 * k, rowH = ch + 70 * k;
        float left = (w - (cols * cw + (cols - 1) * gap)) / 2, top = cards.size() > cols ? 220 * k : (h - ch) / 2 + 20 * k;
        if (cards.isEmpty()) {
            text.setTypeface(Ui.regular);
            text.setTextSize(22 * k);
            text.setColor(0xCCFFFFFF);
            c.drawText("Nenhum app liberado. Peça para um adulto.", w / 2, h / 2, text);
        }
        for (int i = 0; i < cards.size(); i++) {
            int row = i / cols - scrollRow;
            if (row < 0 || row > 1) continue;
            Card card = cards.get(i);
            float x = left + (i % cols) * (cw + gap), y = top + row * rowH;
            boolean on = i == focus && !pinOpen;
            float grow = on ? 1.08f : 1f;
            float gw = cw * grow, gh = ch * grow;
            r.set(x + (cw - gw) / 2, y + (ch - gh) / 2, x + (cw + gw) / 2, y + (ch + gh) / 2);
            if (on) {
                fill.setColor(Color.WHITE);
                c.drawRoundRect(r.left - 5 * k, r.top - 5 * k, r.right + 5 * k, r.bottom + 5 * k, 24 * k, 24 * k, fill);
            }
            fill.setColor(card.color);
            c.drawRoundRect(r, 20 * k, 20 * k, fill);
            if (card.art != null && card.art.getWidth() > card.art.getHeight() * 1.3f) {   // a TV banner fills the card
                float s = Math.max(r.width() / card.art.getWidth(), r.height() / card.art.getHeight());
                m.setScale(s, s);
                m.postTranslate(r.centerX() - card.art.getWidth() * s / 2, r.centerY() - card.art.getHeight() * s / 2);
                card.shader.setLocalMatrix(m);
                art.setShader(card.shader);
                c.drawRoundRect(r, 20 * k, 20 * k, art);
                art.setShader(null);
            } else if (card.art != null) {   // a phone icon, in the middle
                float side = r.height() * 0.62f;
                icon.set(r.centerX() - side / 2, r.centerY() - side / 2, r.centerX() + side / 2, r.centerY() + side / 2);
                c.drawBitmap(card.art, null, icon, art);
            }
            text.setTypeface(on ? Ui.semibold : Ui.medium);
            text.setTextSize(22 * k);
            text.setColor(on ? Color.WHITE : 0xCCFFFFFF);
            c.drawText(card.label, x + cw / 2, y + ch + 44 * k, text);
        }

        if (pinOpen) {
            fill.setColor(0xD90A0E16);
            c.drawRect(0, 0, w, h, fill);
            text.setTextAlign(Paint.Align.CENTER);
            pad.draw(c, w / 2, 120 * k, k, "Digite o PIN para sair do Perfil infantil", note, noteColor);
        }
        text.setTextAlign(Paint.Align.LEFT);
        postInvalidateDelayed(15_000);   // the clock
    }
}
