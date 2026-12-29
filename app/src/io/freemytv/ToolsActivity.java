package io.freemytv;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** RClean: Ferramentas — pairing, backup and night mode, apart from Free My TV's settings screen. */
public class ToolsActivity extends Activity {
    private static final int PAIR = 0, SAVE = 1, RESTORE = 2, KIDS = 3, NIGHT = 4, START = 5, END = 6, LEVEL = 7,
            ROWS = 8;
    private static final String[] LABELS = {"Parear acessório", "Salvar backup", "Restaurar backup", "Perfil infantil",
            "Modo noite", "Começa às", "Termina às", "Intensidade"};

    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private ToolsView view;
    private int[] night;
    private int focus, armed = -1;
    private boolean busy;
    private String note = "";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.init(this);
        night = NightMode.settings(this).clone();
        view = new ToolsView(this);
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.addView(view);
        root.addView(new NightMode.Overlay(this));
        setContentView(root);
        view.requestFocus();
    }

    @Override protected void onResume() {
        super.onResume();
        if (Kids.on(this)) {   // Perfil infantil: never reachable from the recent apps
            finish();
            return;
        }
        view.invalidate();
    }

    @Override protected void onDestroy() {
        work.shutdown();
        super.onDestroy();
    }

    private boolean nightRow(int row) {
        return row >= START;
    }

    private void moveFocus(int d) {
        int next = Math.max(0, Math.min(ROWS - 1, focus + d));
        if (nightRow(next) && night[0] == 0) return;   // the times wait for Modo noite on
        focus = next;
        armed = -1;
        if (!busy) note = "";
    }

    private void change(int d) {
        if (focus == NIGHT) night[0] = night[0] == 1 ? 0 : 1;
        else if (focus == START || focus == END) {
            int i = focus == START ? 1 : 2;
            night[i] = ((night[i] + d * 30) % 1440 + 1440) % 1440;
        } else if (focus == LEVEL) night[3] = (night[3] + d + 3) % 3;
        else return;
        NightMode.save(this, night);
        note = night[0] == 1 && NightMode.overlay(this) == 0 ? "Liga sozinho às " + NightMode.time(night[1]) + "." : "";
    }

    private void ok() {
        if (busy) return;
        switch (focus) {
            case PAIR:
                if (armed != PAIR) {
                    armed = PAIR;
                    note = "A TV vai para a tela original (a tela pisca), abre o pareamento e volta para o RClean "
                            + "quando você apertar Início. Aperte OK de novo para começar.";
                    return;
                }
                armed = -1;
                note = "Começando… aguarde, a tela vai piscar.";
                HomeMode.requestPair(this);
                main.postDelayed(this::finish, 1500);
                return;
            case SAVE:
                run("Salvando…", () -> "Backup salvo em:\n" + Backup.save(this)
                        + "\nGuarde esse arquivo com você: ele tem a sua chave do TMDB.");
                return;
            case RESTORE:
                if (armed != RESTORE) {
                    armed = RESTORE;
                    note = "Isso troca os ajustes atuais pelos do backup. Aperte OK de novo para restaurar.";
                    return;
                }
                armed = -1;
                run("Restaurando…", () -> {
                    String from = Backup.restore(this);
                    main.postDelayed(() -> {
                        Backup.restartOthers(this);
                        finish();
                        android.os.Process.killProcess(android.os.Process.myPid());
                    }, 2500);
                    return "Restaurado (" + from + "). O RClean vai reabrir.";
                });
                return;
            case KIDS:
                startActivity(new android.content.Intent(this, KidsSetupActivity.class));
                return;
            default:
                change(1);
        }
    }

    private interface Job { String run() throws Exception; }

    private void run(String doing, Job job) {
        busy = true;
        note = doing;
        view.invalidate();
        work.execute(() -> {
            String done;
            try {
                done = job.run();
            } catch (Exception e) {
                AppLog.w("tools: " + e);
                String m = String.valueOf(e.getMessage());
                done = m.contains("no backup") ? "Nenhum backup encontrado (nem na TV, nem em pen drive)."
                        : "Não deu certo: " + m;
            }
            final String text = done;
            main.post(() -> {
                busy = false;
                note = text;
                view.invalidate();
            });
        });
    }

    private String value(int row) {
        switch (row) {
            case PAIR: return "Abrir";
            case SAVE: return "Pasta RClean / pen drive";
            case RESTORE: return "Do pen drive ou da TV";
            case KIDS: return Kids.configured(this) ? "Configurar / ligar" : "Criar";
            case NIGHT: return night[0] == 1 ? "Ligado" : "Desligado";
            case START: return "◀ " + NightMode.time(night[1]) + " ▶";
            case END: return "◀ " + NightMode.time(night[2]) + " ▶";
            default: return "◀ " + NightMode.LEVELS[night[3]] + " ▶";
        }
    }

    final class ToolsView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private float k, focusY = -1;
        private long lastDraw;

        ToolsView(Context c) {
            super(c);
            setFocusable(true);
            setFocusableInTouchMode(true);
        }

        @Override public boolean onKeyDown(int code, KeyEvent e) {
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_UP: moveFocus(-1); break;
                case KeyEvent.KEYCODE_DPAD_DOWN: moveFocus(1); break;
                case KeyEvent.KEYCODE_DPAD_LEFT: change(-1); break;
                case KeyEvent.KEYCODE_DPAD_RIGHT: change(1); break;
                case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_BUTTON_A:
                    if (e.getRepeatCount() == 0) ok();
                    break;
                case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_BUTTON_B: case KeyEvent.KEYCODE_ESCAPE:
                case KeyEvent.KEYCODE_BUTTON_MODE:
                    if (e.getRepeatCount() == 0) finish();
                    return true;
                default: return super.onKeyDown(code, e);
            }
            invalidate();
            return true;
        }

        private float rowTop(int i) {
            return (140 + i * 58 + (i >= SAVE ? 28 : 0) + (i >= KIDS ? 28 : 0) + (i >= NIGHT ? 28 : 0)) * k;
        }

        @Override protected void onDraw(Canvas c) {
            k = getWidth() / 1280f;
            float w = getWidth(), h = getHeight();
            fill.setColor(0xFFFFFFFF);   // opaque: the last row left its see-through colour in the paint
            fill.setShader(new LinearGradient(0, 0, w, h, 0xFF101826, 0xFF05070C, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, fill);
            fill.setShader(null);
            text.setTypeface(Ui.semibold);
            text.setColor(Color.WHITE);
            text.setTextSize(40 * k);
            c.drawText("Ferramentas", 120 * k, 100 * k, text);
            text.setTypeface(Ui.regular);
            text.setTextSize(17 * k);
            text.setColor(0x99FFFFFF);
            c.drawText("Acessórios", 120 * k, rowTop(PAIR) - 10 * k, text);
            c.drawText("Backup", 120 * k, rowTop(SAVE) - 10 * k, text);
            c.drawText("Crianças", 120 * k, rowTop(KIDS) - 10 * k, text);
            c.drawText("Modo noite (só na tela do RClean e nos Jogos)", 120 * k, rowTop(NIGHT) - 10 * k, text);

            long now = SystemClock.uptimeMillis();
            float target = rowTop(focus);
            if (focusY < 0) focusY = target;
            float dt = lastDraw == 0 ? 16 : Math.min(50, now - lastDraw);
            lastDraw = now;
            focusY += (target - focusY) * Math.min(1f, dt / 70f);
            if (Math.abs(target - focusY) > 0.5f) postInvalidateOnAnimation(); else { focusY = target; lastDraw = 0; }

            float left = 120 * k, right = 760 * k, rh = 50 * k;
            box.set(left - 6 * k, focusY - 4 * k, right + 6 * k, focusY + rh + 4 * k);
            fill.setColor(0xFFFFFFFF);
            c.drawRoundRect(box, 16 * k, 16 * k, fill);
            for (int i = 0; i < ROWS; i++) {
                float top = rowTop(i);
                boolean on = i == focus, dim = nightRow(i) && night[0] == 0;
                if (!on) {
                    box.set(left, top, right, top + rh);
                    fill.setColor(0x1AFFFFFF);
                    c.drawRoundRect(box, 14 * k, 14 * k, fill);
                }
                int color = on ? 0xFF111111 : dim ? 0x55FFFFFF : 0xFFFFFFFF;
                text.setTypeface(Ui.medium);
                text.setTextSize(22 * k);
                text.setColor(color);
                text.setTextAlign(Paint.Align.LEFT);
                c.drawText(LABELS[i], left + 24 * k, top + 33 * k, text);
                text.setTypeface(Ui.regular);
                text.setColor(on ? 0xFF444444 : dim ? 0x44FFFFFF : 0xAAFFFFFF);
                text.setTextAlign(Paint.Align.RIGHT);
                c.drawText(value(i), right - 24 * k, top + 33 * k, text);
            }
            text.setTextAlign(Paint.Align.LEFT);
            // the note, beside the list
            float x = 820 * k, y = 170 * k;
            text.setTypeface(Ui.regular);
            text.setTextSize(19 * k);
            text.setColor(0xCCFFFFFF);
            String help = note.isEmpty() ? help(focus) : note;
            for (String para : help.split("\n")) {
                y = wrap(c, para, x, y, w - 80 * k - x) + 10 * k;
            }
        }

        private float wrap(Canvas c, String s, float x, float y, float max) {
            StringBuilder line = new StringBuilder();
            for (String word : s.split(" ")) {
                String next = line.length() == 0 ? word : line + " " + word;
                if (text.measureText(next) > max && line.length() > 0) {
                    c.drawText(line.toString(), x, y, text);
                    y += 28 * k;
                    line = new StringBuilder(word);
                } else line = new StringBuilder(next);
            }
            c.drawText(line.toString(), x, y, text);
            return y + 28 * k;
        }
    }

    private static String help(int row) {
        switch (row) {
            case PAIR: return "Para parear controle remoto, controle de PS5 ou fone Bluetooth. A TV volta sozinha para "
                    + "o RClean quando você terminar.";
            case SAVE: return "Guarda seus ajustes, botões do controle, favoritos, ordem dos apps e o tempo de jogo num "
                    + "arquivo, na pasta RClean da TV e no pen drive, se tiver um ligado.";
            case RESTORE: return "Traz de volta um backup salvo antes (o do pen drive primeiro).";
            case KIDS: return "A tela do RClean mostra só os apps que você liberar, sem Ajustes nem Todos os apps. "
                    + "Para sair, segure OK no relógio e digite o PIN.";
            case NIGHT: return "Deixa a tela mais escura e mais quente à noite.";
            case START: case END: return "◀ ▶ muda de meia em meia hora.";
            default: return "◀ ▶ muda a intensidade.";
        }
    }
}
