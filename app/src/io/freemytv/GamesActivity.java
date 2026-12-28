package io.freemytv;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.Uri;
import android.Manifest;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.View;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * RClean: the Games screen. A shelf of Super Nintendo and Nintendo 64 games kept in /sdcard/RClean/Jogos/<console>,
 * opened in RetroArch; games come in from a phone or computer (a page this screen serves on the home network while
 * "Adicionar jogos" is open) or from a USB drive, and are sorted by console on the way in. It runs in its own process
 * (:games), so nothing here can take the home screen down. Texts are in Portuguese only (this fork is for Brazil).
 */
public final class GamesActivity extends Activity {
    static final String SNES = "Super Nintendo", N64 = "Nintendo 64", MD = "Mega Drive", GB = "Game Boy",
            GBA = "Game Boy Advance", PS1 = "PlayStation";
    /**
     * Each console: its folder (and tab), its files' extensions, the RetroArch core that runs them and its
     * libretro-thumbnails repositories. Super Nintendo and Nintendo 64 always have a tab, the rest once they hold a
     * game. A .bin is a Mega Drive game, or a PlayStation disc's data (16 MB and up, next to its .cue).
     */
    static final String[][] CONSOLES = {
        {SNES, "sfc smc fig swc", "snes9x_libretro_android.so", "Nintendo_-_Super_Nintendo_Entertainment_System"},
        {N64, "z64 n64 v64", "mupen64plus_next_gles3_libretro_android.so", "Nintendo_-_Nintendo_64"},
        {MD, "md gen smd bin", "genesis_plus_gx_libretro_android.so", "Sega_-_Mega_Drive_-_Genesis"},
        {GB, "gb gbc", "gambatte_libretro_android.so", "Nintendo_-_Game_Boy Nintendo_-_Game_Boy_Color"},
        {GBA, "gba", "mgba_libretro_android.so", "Nintendo_-_Game_Boy_Advance"},
        {PS1, "cue chd pbp m3u", "pcsx_rearmed_libretro_android.so", "Sony_-_PlayStation"},
    };
    private static final long PS1_BIN = 16L << 20;

    static String[] consoleRow(String name) {
        for (String[] c : CONSOLES) if (c[0].equals(name)) return c;
        return null;
    }

    private static String ext(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        int dot = n.lastIndexOf('.');
        return dot < 0 ? "" : n.substring(dot + 1);
    }

    /** Whether a file in a console's folder is one of its games (a PlayStation .bin is a disc's data). */
    static boolean isGame(String console, String name) {
        String[] row = consoleRow(console);
        String e = ext(name);
        if (row == null || e.isEmpty() || console.equals(PS1) && e.equals("bin")) return false;
        return (" " + row[1] + " ").contains(" " + e + " ");
    }
    // Retroarch.com's builds first: the Play Store's (com.retroarch) can't read shared storage, so its games stay black.
    private static final String[] RETROARCH = {"com.retroarch.ra32", "com.retroarch.aarch64", "com.retroarch"};
    private static final long MAX_GAME = 1L << 30;   // a PlayStation disc's .bin is up to 700 MB

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private final ExecutorService covers = Executors.newSingleThreadExecutor();
    private GamesView view;
    private Upload upload;

    /** All-files access (Android 11 and newer) or, before, the storage permission. */
    boolean storageOk() {
        return Build.VERSION.SDK_INT >= 30 ? Environment.isExternalStorageManager()
                : checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    static File root() {
        return new File(Environment.getExternalStorageDirectory(), "RClean/Jogos");
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.init(this);
        view = new GamesView(this);
        setContentView(view);
        view.requestFocus();
        work.execute(this::prepare);
    }

    @Override protected void onResume() {
        super.onResume();
        GameExit.playing(this, null);
        work.execute(this::scan);
    }

    @Override protected void onPause() {
        super.onPause();
        stopUpload();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        stopUpload();
        work.shutdownNow();
        covers.shutdownNow();
    }

    // MARK: - Storage permission and the library

    /**
     * Games live in shared storage, which both this app and RetroArch must read: all-files access for both, granted
     * through the TV's own ADB (as the rest of the app's changes), once.
     */
    private void prepare() {
        if (!storageOk() || retroArch() != null && !retroArchGranted(retroArch())) {
            try (Adb adb = Adb.connect(getApplicationContext(), 10_000, null)) {
                adb.shell("appops set " + getPackageName() + " MANAGE_EXTERNAL_STORAGE allow; pm grant " + getPackageName()
                        + " android.permission.READ_EXTERNAL_STORAGE; pm grant " + getPackageName()
                        + " android.permission.WRITE_EXTERNAL_STORAGE");
                for (String pkg : RETROARCH) {
                    if (!installed(pkg)) continue;
                    adb.shell("appops set " + pkg + " MANAGE_EXTERNAL_STORAGE allow; pm grant " + pkg
                            + " android.permission.READ_EXTERNAL_STORAGE; pm grant " + pkg
                            + " android.permission.WRITE_EXTERNAL_STORAGE");
                }
                SharedPreferences.Editor e = getSharedPreferences("games", MODE_PRIVATE).edit();
                for (String pkg : RETROARCH) if (installed(pkg)) e.putBoolean("ra_granted_" + pkg, true);
                e.apply();
            } catch (IOException | RuntimeException e) {
                AppLog.w("games: storage access: " + e);
            }
        }
        for (String[] c : CONSOLES) new File(root(), c[0]).mkdirs();
        scan();
    }

    private boolean retroArchGranted(String pkg) {
        return getSharedPreferences("games", MODE_PRIVATE).getBoolean("ra_granted_" + pkg, false);
    }

    private boolean installed(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    String retroArch() {
        for (String pkg : RETROARCH) if (installed(pkg)) return pkg;
        return null;
    }

    static final class Game {
        String console, name;
        File file;
    }

    /** Reads the two console folders and any USB drive's games (off the UI thread). */
    private void scan() {
        final List<Game> games = new ArrayList<>();
        boolean readable = storageOk();
        if (readable) {
            for (String[] row : CONSOLES) {
                String c = row[0];
                File[] files = new File(root(), c).listFiles();
                if (files == null) continue;
                for (File f : files) {
                    if (!f.isFile() || f.getName().startsWith(".") || !isGame(c, f.getName())) continue;
                    Game g = new Game();
                    g.console = c;
                    g.file = f;
                    g.name = cleanName(f.getName());
                    games.add(g);
                }
            }
            Collections.sort(games, (a, b) -> a.name.compareToIgnoreCase(b.name));
        }
        final List<File> usb = readable ? usbGames() : new ArrayList<>();
        final java.util.Properties times = GameExit.playtime(this);
        ui.post(() -> view.setGames(games, usb, readable, times));
        for (Game g : games) covers.execute(() -> cover(g));
    }

    /** Games on USB drives that aren't in the library yet (by name). */
    private List<File> usbGames() {
        List<File> out = new ArrayList<>();
        File[] vols = new File("/storage").listFiles();
        if (vols == null) return out;
        for (File v : vols) {
            if (v.getName().equals("emulated") || v.getName().equals("self")) continue;
            walk(v, 0, out);
        }
        List<File> fresh = new ArrayList<>();
        for (File f : out) {
            String c = console(f.getName(), f.length());
            if (c != null && new File(new File(root(), c), f.getName()).exists()) continue;
            fresh.add(f);
        }
        return fresh;
    }

    private static void walk(File dir, int depth, List<File> out) {
        File[] files = dir.listFiles();
        if (files == null || depth > 4 || out.size() > 500) return;
        for (File f : files) {
            if (f.isDirectory()) {
                if (!f.getName().startsWith(".")) walk(f, depth + 1, out);
            } else {
                String n = f.getName().toLowerCase(Locale.ROOT);
                if (console(n) != null || n.endsWith(".zip")) out.add(f);
            }
        }
    }

    /** The console a file belongs to, by its extension; null if it's not a game (or a .zip, read inside). */
    static String console(String name) {
        return console(name, -1);
    }

    /** The same, knowing its size (-1 when it isn't known): a large .bin is a PlayStation disc's data. */
    static String console(String name, long size) {
        String e = ext(name);
        if (e.isEmpty()) return null;
        if (e.equals("bin")) return size >= PS1_BIN ? PS1 : MD;
        for (String[] c : CONSOLES) if ((" " + c[1] + " ").contains(" " + e + " ")) return c[0];
        return null;
    }

    private static boolean isPicture(String name) {
        String e = ext(name);
        return e.equals("png") || e.equals("jpg") || e.equals("jpeg");
    }

    /** "Super_Mario World (USA) [!].sfc" → "Super Mario World". */
    static String cleanName(String file) {
        String n = file;
        int dot = n.lastIndexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        n = n.replaceAll("\\([^)]*\\)|\\[[^]]*\\]", "").replace('_', ' ').replaceAll("\\s+", " ").trim();
        return n.isEmpty() ? file : n;
    }

    /** Where a game file coming in goes; returns what happened, for the page and the screen. */
    String organize(String name, InputStream in, long size) throws IOException {
        if (!storageOk()) return "Sem acesso ao armazenamento";
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".zip")) {
            String result = "Sem jogo dentro do .zip";
            try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(in))) {
                ZipEntry e;
                while ((e = zip.getNextEntry()) != null) {
                    String inner = new File(e.getName()).getName();
                    if (e.isDirectory() || console(inner) == null) continue;
                    result = place(inner, zip, -1);
                    break;
                }
            }
            return result;
        }
        if (isPicture(name)) return placeCover(name, in, size);
        if (console(name, size) == null) {
            drain(in, size);
            return "Não é jogo: recusado";
        }
        return place(name, in, size);
    }

    /** A picture named as a game (its file name without the extension): that game's own cover, kept beside it. */
    private String placeCover(String name, InputStream in, long size) throws IOException {
        String base = name.substring(0, name.lastIndexOf('.'));
        for (String[] row : CONSOLES) {
            File[] files = new File(root(), row[0]).listFiles();
            if (files == null) continue;
            for (File f : files) {
                String fn = f.getName();
                int dot = fn.lastIndexOf('.');
                if (dot <= 0 || !fn.substring(0, dot).equals(base) || !isGame(row[0], fn)) continue;
                if (size < 0 || size > 8L << 20) {
                    drain(in, size);
                    return "Imagem grande demais (até 8 MB)";
                }
                for (String e : new String[] {"png", "jpg", "jpeg"}) new File(f.getParentFile(), base + "." + e).delete();
                File out = new File(f.getParentFile(), base + "." + ext(name));
                try (OutputStream o = new FileOutputStream(out)) {
                    byte[] buf = new byte[64 * 1024];
                    long n = 0;
                    int r;
                    while (n < size && (r = in.read(buf, 0, (int) Math.min(buf.length, size - n))) > 0) {
                        o.write(buf, 0, r);
                        n += r;
                    }
                }
                coverCache.remove(f.getPath());
                work.execute(this::scan);
                return "Capa de " + cleanName(fn);
            }
        }
        drain(in, size);
        return "Imagem sem jogo com o mesmo nome";
    }

    private String place(String name, InputStream in, long size) throws IOException {
        String c = console(name, size);
        File dir = new File(root(), c);
        dir.mkdirs();
        File out = new File(dir, new File(name).getName());
        if (out.exists()) {
            drain(in, size);
            return "Repetido: ignorado";
        }
        File part = new File(dir, "." + out.getName() + ".part");
        long n = 0;
        try (OutputStream o = new FileOutputStream(part)) {
            byte[] buf = new byte[64 * 1024];
            int r;
            while ((size < 0 || n < size) && (r = in.read(buf, 0, (int) (size < 0 ? buf.length : Math.min(buf.length, size - n)))) > 0) {
                o.write(buf, 0, r);
                n += r;
                if (n > MAX_GAME) throw new IOException("arquivo grande demais");
            }
        } catch (IOException e) {
            part.delete();
            throw e;
        }
        if (size >= 0 && n < size || !part.renameTo(out)) {
            part.delete();
            return "Erro ao salvar";
        }
        work.execute(this::scan);
        return c;
    }

    private static void drain(InputStream in, long size) throws IOException {
        byte[] buf = new byte[64 * 1024];
        long n = 0;
        int r;
        while ((size < 0 || n < size) && (r = in.read(buf)) > 0) n += r;
    }

    void copyFromUsb(List<File> files) {
        work.execute(() -> {
            int ok = 0;
            for (File f : files) {
                try (InputStream in = new FileInputStream(f)) {
                    String r = organize(f.getName(), in, f.length());
                    if (consoleRow(r) != null) ok++;
                } catch (IOException | RuntimeException e) {
                    AppLog.w("games: usb copy " + f.getName() + ": " + e);
                }
            }
            final int copied = ok;
            ui.post(() -> view.message(copied + (copied == 1 ? " jogo copiado do pendrive." : " jogos copiados do pendrive.")));
            scan();
        });
    }

    // MARK: - Covers (libretro-thumbnails, by the file's No-Intro name)

    private final Map<String, Bitmap> coverCache = Collections.synchronizedMap(new HashMap<>());

    Bitmap coverOf(Game g) {
        return coverCache.get(g.file.getPath());
    }

    private void cover(Game g) {
        File dir = new File(getCacheDir(), "covers/" + g.console);
        dir.mkdirs();
        String base = g.file.getName();
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        // A picture of the person's own beside the game, named as it, wins (sent from the page or copied there)
        for (String e : new String[] {"png", "jpg", "jpeg"}) {
            File own = new File(g.file.getParentFile(), base + "." + e);
            if (!own.exists()) continue;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = own.length() > 1_500_000 ? 4 : 2;
            Bitmap b = BitmapFactory.decodeFile(own.getPath(), o);
            if (b != null) {
                coverCache.put(g.file.getPath(), b);
                ui.post(view::invalidate);
                return;
            }
        }
        File cached = new File(dir, base + ".png");
        File missing = new File(dir, base + ".nomatch");
        if (!cached.exists() && !missing.exists()) {
            try {
                String repo = null, name = null, chosen = prefs().getString("cover:" + g.file.getPath(), null);
                for (String r : consoleRow(g.console)[3].split(" ")) {
                    List<String> names = boxarts(r);
                    name = chosen != null && names.contains(chosen) ? chosen : bestCover(base, names);
                    if (name != null) {
                        repo = r;
                        break;
                    }
                }
                if (name == null) {
                    missing.createNewFile();
                } else {
                    byte[] data = boxart(repo, name + ".png");
                    // Revisions ("(Rev 1)") are symbolic links in the repository: raw.githubusercontent.com sends the
                    // link's text, the name of the picture it stands for, so that one is fetched instead.
                    if (data != null && !isImage(data) && data.length < 512) {
                        String target = new String(data, StandardCharsets.UTF_8).trim();
                        if (target.endsWith(".png") && !target.contains("/")) data = boxart(repo, target);
                    }
                    if (data != null && isImage(data)) {
                        try (OutputStream o = new FileOutputStream(cached)) {
                            o.write(data);
                        }
                    } else {
                        AppLog.w("games: cover " + name + ": not a picture");
                    }
                }
            } catch (IOException | RuntimeException e) {
                AppLog.w("games: cover " + base + ": " + e);
            }
        }
        if (cached.exists()) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 2;
            Bitmap b = BitmapFactory.decodeFile(cached.getPath(), o);
            if (b == null) cached.delete();   // a link's text kept by an earlier version: fetched again next time
            if (b != null) {
                coverCache.put(g.file.getPath(), b);
                ui.post(view::invalidate);
            }
        }
    }

    /**
     * Games for two players (or more) at once or taking turns, by title (as key() writes it, the part before " - "):
     * the badge on their cards.
     */
    private static final Set<String> TWO_PLAYERS = new HashSet<>(Arrays.asList(
        // Super Nintendo
        "contra iii", "donkey kong country", "donkey kong country 2", "donkey kong country 3", "goof troop",
        "super mario all stars super mario world", "super mario all stars", "super mario world", "super mario kart",
        "street fighter ii", "street fighter ii turbo", "super street fighter ii", "mortal kombat", "mortal kombat ii",
        "mortal kombat 3", "ultimate mortal kombat 3", "killer instinct", "nba jam", "nba jam tournament edition",
        "teenage mutant ninja turtles iv", "final fight 2", "final fight 3", "secret of mana", "super bomberman",
        "super bomberman 2", "super bomberman 3", "super bomberman 4", "super bomberman 5", "international superstar soccer",
        "international superstar soccer deluxe", "top gear", "top gear 2", "top gear 3000", "sunset riders",
        "zombies ate my neighbors", "kirby super star", "lost vikings", "battletoads double dragon", "knights of the round",
        "king of dragons", "pocky rocky", "pocky rocky 2", "super double dragon", "rock n roll racing", "uniracers",
        "tetris attack", "great circus mystery starring mickey minnie", "disneys magical quest 3 starring mickey donald",
        "legend of the mystical ninja", "tiny toon adventures buster busts loose", "biker mice from mars",
        "fifa soccer 96", "fifa 97", "fifa 98 road to world cup", "super tennis", "nhl 94", "power rangers",
        // Nintendo 64
        "mario kart 64", "super smash bros", "goldeneye 007", "perfect dark", "mario party", "mario party 2",
        "mario party 3", "diddy kong racing", "star fox 64", "wave race 64", "1080 snowboarding", "f zero x",
        "bomberman 64", "pokemon stadium", "pokemon stadium 2", "mario tennis", "mario golf", "wcw nwo revenge",
        "wwf no mercy", "banjo tooie", "conkers bad fur day", "mortal kombat trilogy", "mortal kombat 4",
        "international superstar soccer 64", "international superstar soccer 98", "nba jam 99", "rush 2",
        "san francisco rush", "cruisn usa", "cruisn world", "star wars episode i racer", "beetle adventure racing",
        "tony hawks pro skater", "tony hawks pro skater 2", "excitebike 64", "snowboard kids", "snowboard kids 2",
        "turok 2", "quake ii", "rakuga kids", "smash bros", "super bomber man", "super bomber man 2",
        "super bomber man 3", "super bomber man 4", "super bomber man 5"));

    private static final Map<String, Boolean> twoPlayersOf = new HashMap<>();

    static boolean twoPlayers(String name) {
        Boolean known = twoPlayersOf.get(name);
        if (known == null) twoPlayersOf.put(name, known = isTwoPlayers(name));
        return known;
    }

    private static boolean isTwoPlayers(String name) {
        int dash = name.indexOf(" - ");
        String main = key(dash > 0 ? name.substring(0, dash) : name);
        return TWO_PLAYERS.contains(main) || TWO_PLAYERS.contains(main.replaceFirst("^the ", ""))
                || TWO_PLAYERS.contains(key(name));
    }

    /** One file of the console's Named_Boxarts folder, or null when it isn't there. */
    private static byte[] boxart(String repo, String file) throws IOException {
        URL url = new URL("https://raw.githubusercontent.com/libretro-thumbnails/" + repo
                + "/master/Named_Boxarts/" + enc(file));
        HttpURLConnection http = (HttpURLConnection) url.openConnection();
        http.setConnectTimeout(8000);
        http.setReadTimeout(10000);
        http.setInstanceFollowRedirects(false);
        try {
            if (http.getResponseCode() != 200) return null;
            return NetPicture.readAll(http.getInputStream(), 4 << 20, System.currentTimeMillis() + 15_000);
        } finally {
            http.disconnect();
        }
    }

    private static boolean isImage(byte[] d) {
        return d.length > 8 && (d[0] == (byte) 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G'
                || d[0] == (byte) 0xFF && d[1] == (byte) 0xD8);
    }

    private final Map<String, List<String>> boxartLists = new HashMap<>();

    /**
     * Every box art name of a libretro-thumbnails repository (without ".png"; thumbnails.libretro.com answers 404 for
     * every cover), from its Named_Boxarts folder: two small GitHub calls, kept on disk for 30 days. Only the covers
     * thread calls this.
     */
    private List<String> boxarts(String repo) throws IOException {
        List<String> names = boxartLists.get(repo);
        if (names != null) return names;
        File file = new File(getCacheDir(), "covers/" + repo + ".list");
        boolean fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < 30L * 86_400_000L;
        if (!fresh) {
            try {
                String api = "https://api.github.com/repos/libretro-thumbnails/" + repo + "/git/trees/";
                org.json.JSONArray root = new org.json.JSONObject(getText(api + "master")).getJSONArray("tree");
                String sha = null;
                for (int i = 0; i < root.length(); i++) {
                    org.json.JSONObject e = root.getJSONObject(i);
                    if ("Named_Boxarts".equals(e.optString("path"))) sha = e.optString("sha");
                }
                if (sha == null) throw new IOException("no Named_Boxarts");
                org.json.JSONArray tree = new org.json.JSONObject(getText(api + sha)).getJSONArray("tree");
                StringBuilder out = new StringBuilder();
                for (int i = 0; i < tree.length(); i++) {
                    String p = tree.getJSONObject(i).optString("path");
                    if (p.endsWith(".png")) out.append(p, 0, p.length() - 4).append('\n');
                }
                file.getParentFile().mkdirs();
                try (OutputStream o = new FileOutputStream(file)) {
                    o.write(out.toString().getBytes(StandardCharsets.UTF_8));
                }
            } catch (IOException | org.json.JSONException | RuntimeException e) {
                AppLog.w("games: cover list " + repo + ": " + e);
                if (!file.exists()) throw new IOException("no cover list", e);
            }
        }
        byte[] data;
        try (InputStream in = new java.io.FileInputStream(file)) {
            data = NetPicture.readAll(in, 8 << 20, System.currentTimeMillis() + 10_000);
        }
        names = new ArrayList<>();
        for (String line : new String(data, StandardCharsets.UTF_8).split("\n")) if (!line.isEmpty()) names.add(line);
        boxartLists.put(repo, names);
        return names;
    }

    private static String getText(String address) throws IOException {
        HttpURLConnection http = (HttpURLConnection) new URL(address).openConnection();
        http.setConnectTimeout(8000);
        http.setReadTimeout(15000);
        http.setInstanceFollowRedirects(false);
        http.setRequestProperty("Accept", "application/vnd.github+json");
        try {
            if (http.getResponseCode() != 200) throw new IOException("HTTP " + http.getResponseCode());
            return new String(NetPicture.readAll(http.getInputStream(), 8 << 20, System.currentTimeMillis() + 30_000),
                    StandardCharsets.UTF_8);
        } finally {
            http.disconnect();
        }
    }

    /**
     * The box art for a file name: the exact name, its No-Intro form ((U) [!] → (USA)), then the closest title. A
     * close title has every word of the file's (in any order), or the file is its initials ("DKC2"); the region the
     * file names wins, then USA. Null when nothing is close (hacks and translations).
     */
    static String bestCover(String base, List<String> names) {
        Set<String> all = new HashSet<>(names);
        for (String n : coverNames(base)) if (all.contains(n)) return n;
        String region = regionOf(base);
        List<String> want = words(key(base));
        if (want.isEmpty()) return null;
        String fileKey = String.join("", want);
        String best = null;
        double bestScore = 0;
        int bestRank = Integer.MAX_VALUE;
        for (String n : names) {
            String title = key(n);
            List<String> has = words(title);
            int dash = n.indexOf(" - ");
            List<String> main = words(key(dash > 0 ? n.substring(0, dash) : n));
            double score;
            if (title.replace(" ", "").equals(fileKey)) {
                score = 1;
            } else if (has.containsAll(want)) {
                Set<String> union = new HashSet<>(has);
                union.addAll(want);
                score = 0.9 * want.size() / union.size();
                if (score < 0.4) continue;
            } else if (fileKey.length() >= 2 && fileKey.equals(initials(main))) {
                score = 0.8;
            } else {
                continue;
            }
            int rank = regionRank(n, region) * 100 + n.length() / 4;
            if (score > bestScore + 1e-9 || Math.abs(score - bestScore) < 1e-9 && rank < bestRank) {
                best = n;
                bestScore = score;
                bestRank = rank;
            }
        }
        return best;
    }

    /** The title alone, for comparing: lower case, no (…) or […], "&" as "and", only letters and digits. */
    static String key(String s) {
        String t = s.toLowerCase(Locale.ROOT).replaceAll("\\([^)]*\\)|\\[[^]]*\\]", " ").replace("&", " and ")
                .replace("'", "");
        t = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return t.replaceAll("[^a-z0-9]+", " ").trim();
    }

    private static List<String> words(String key) {
        List<String> out = new ArrayList<>();
        for (String w : key.split(" ")) if (!w.isEmpty()) out.add(w);
        return out;
    }

    /** "donkey kong country 2" → "dkc2". */
    private static String initials(List<String> words) {
        StringBuilder b = new StringBuilder();
        for (String w : words) {
            if (w.equals("the") || w.equals("of") || w.equals("and")) continue;
            b.append(Character.isDigit(w.charAt(0)) ? w : w.substring(0, 1));
        }
        return b.toString();
    }

    /** Lower is better: the file's own region, then USA, World, Europe, Brazil, Japan; extras (Rev, Beta) last. */
    private static int regionRank(String name, String region) {
        int open = name.indexOf('('), close = open < 0 ? -1 : name.indexOf(')', open);
        String r = close > open ? name.substring(open + 1, close) : "";
        int rank;
        if (region != null && r.equals(region)) rank = 0;
        else if (r.equals("USA")) rank = 1;
        else if (r.equals("World")) rank = 2;
        else if (r.startsWith("USA")) rank = 3;
        else if (r.startsWith("Europe")) rank = 4;
        else if (r.equals("Brazil")) rank = 5;
        else if (r.startsWith("Japan")) rank = 6;
        else rank = 7;
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.contains("(beta") || lower.contains("(proto") || lower.contains("(demo") || lower.contains("(sample")
                || lower.contains("(pirate") || lower.contains("(unl")) rank += 20;
        return rank * 10 + Math.max(0, name.split("\\(").length - 2);
    }

    /** The region a file's name gives, in No-Intro's words, or null. */
    static String regionOf(String base) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\(([^)]*)\\)").matcher(base);
        while (m.find()) {
            switch (m.group(1).trim().toUpperCase(Locale.ROOT)) {
                case "U": case "US": case "USA": return "USA";
                case "E": case "EU": case "EUR": case "EUROPE": return "Europe";
                case "J": case "JP": case "JAP": case "JPN": case "JAPAN": return "Japan";
                case "UE": case "JU": case "JUE": case "USA, EUROPE": return "USA, Europe";
                case "W": case "WORLD": return "World";
                case "B": case "BR": case "BRAZIL": return "Brazil";
                default: break;
            }
        }
        return null;
    }

    /**
     * The names libretro-thumbnails may use for a file: as it is, then in No-Intro's form ("Super Mario World (U) [!]"
     * is "Super Mario World (USA)" there), then the bare title with the usual regions.
     */
    static List<String> coverNames(String base) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        names.add(base);
        String region = regionOf(base);
        String title = cleanName(base + ".x");
        if (region != null) names.add(title + " (" + region + ")");
        for (String r : new String[] {"USA", "World", "USA, Europe", "Europe", "Japan"}) names.add(title + " (" + r + ")");
        return new ArrayList<>(names);
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (java.io.UnsupportedEncodingException e) {
            return s;
        }
    }

    // MARK: - Playing

    /**
     * What RClean sets in RetroArch's config before each game (RetroArch is stopped then, so it can't write over it):
     * the game's own save every 10 s, the exact point kept on leaving and picked up again, Create + Options (Select +
     * Start, combo 4) to quit, L3 + R3 (combo 2) for the menu, Escape as the exit key GameExit presses, and fewer notices.
     */
    static final String[][] RETRO_CONFIG = {
        {"autosave_interval", "10"},
        {"savestate_auto_save", "true"},
        {"savestate_auto_load", "true"},
        {"input_quit_gamepad_combo", "4"},
        {"input_menu_toggle_gamepad_combo", "2"},
        {"quit_press_twice", "false"},
        {"input_exit_emulator", "escape"},
        // No "controller not configured" notices (the TV's remote and Android's virtual one always have none) and no
        // card with the game's name and core when it opens; "state loaded" still shows.
        {"notification_show_autoconfig", "false"},
        {"menu_show_load_content_animation", "false"},
        // Video work on its own thread (the TV's 32-bit CPU), core options in one file of RClean's, remaps beside it
        {"video_threaded", "true"},
        {"global_core_options", "true"},
        {"auto_remaps_enable", "true"},
    };

    /**
     * Nintendo 64 (Mupen64Plus-Next) at three times the console's resolution and without the effects that cost the most, with
     * frames repeated when the TV can't keep up: Super Mario 64 runs smoothly on a 32-bit TV CPU that way.
     */
    static final String[][] N64_OPTIONS = {
        {"mupen64plus-cpucore", "dynamic_recompiler"},
        {"mupen64plus-43screensize", "960x720"},   // three times the console's: 60 fps on the Toshiba at 640x480
        {"mupen64plus-aspect", "4:3"},
        {"mupen64plus-EnableFBEmulation", "False"},
        {"mupen64plus-EnableCopyColorToRDRAM", "Off"},
        {"mupen64plus-EnableCopyDepthToRDRAM", "Off"},
        {"mupen64plus-EnableLODEmulation", "False"},
        {"mupen64plus-EnableHWLighting", "False"},
        {"mupen64plus-MultiSampling", "0"},
        {"mupen64plus-txFilterMode", "None"},
        {"mupen64plus-ThreadedRenderer", "True"},
        {"mupen64plus-FrameDuping", "True"},
    };

    static final String[][] LOOK_ONCE = {
        {"video_smooth", "true"},
        {"menu_widget_scale_auto", "false"},
        {"menu_widget_scale_factor", "0.500000"},
        {"video_font_size", "16.000000"},
    };

    /** The left stick moves like the cross on consoles that had none (both players); RetroArch's core names. */
    static final String[] DPAD_CORES = {"Snes9x", "Genesis Plus GX", "Gambatte", "mGBA"};
    static final String[][] DPAD_REMAP = {
        {"input_player1_analog_dpad_mode", "1"},
        {"input_player2_analog_dpad_mode", "1"},
    };

    /** The shell commands that set all of it, under RetroArch's files folder (cfg is its retroarch.cfg). */
    static String retroSetup(String cfg) {
        String dir = cfg.substring(0, cfg.lastIndexOf('/'));
        String options = dir + "/rclean-core-options.cfg", remaps = dir + "/remaps";
        String[][] main = Arrays.copyOf(RETRO_CONFIG, RETRO_CONFIG.length + 2);
        main[RETRO_CONFIG.length] = new String[] {"core_options_path", options};
        main[RETRO_CONFIG.length + 1] = new String[] {"input_remapping_directory", remaps};
        StringBuilder all = new StringBuilder(writeConfig(cfg, main)).append(" && ").append(writeConfig(options, N64_OPTIONS));
        for (String core : DPAD_CORES) all.append(" && ").append(writeConfig(remaps + "/" + core + "/" + core + ".rmp", DPAD_REMAP));
        // The frame counter goes on once (its own mark file), so turning it off in RetroArch's menu stays off
        String once = dir + "/rclean-fps-once";
        all.append(" && { [ -f '").append(once).append("' ] || { ").append(writeConfig(cfg, new String[][] {{"fps_show", "true"}}))
                .append(" && touch '").append(once).append("'; }; }");
        // Smoothed picture (bilinear) and notices at half size (a 4K TV makes them large), set once too
        String look = dir + "/rclean-look-once";
        all.append(" && { [ -f '").append(look).append("' ] || { ").append(writeConfig(cfg, LOOK_ONCE))
                .append(" && touch '").append(look).append("'; }; }");
        // The answer says whether it took: RetroArch's own file holds the quit combo afterwards
        return all.append(" && grep -c '^input_quit_gamepad_combo = \"4\"' '").append(cfg).append("'").toString();
    }

    /** Sets these keys in a RetroArch config file (made if missing), keeping every other line. */
    static String writeConfig(String cfg, String[][] keys) {
        StringBuilder del = new StringBuilder(), add = new StringBuilder();
        for (String[] kv : keys) {
            del.append(del.length() == 0 ? "" : ";").append("/^").append(kv[0]).append(" = /d");
            add.append(kv[0]).append(" = \\\"").append(kv[1]).append("\\\"\\n");
        }
        String q = "'" + cfg + "'";
        return "mkdir -p \"$(dirname " + q + ")\" && touch " + q + " && sed -i '" + del + "' " + q
                + " && printf \"" + add + "\" >> " + q;
    }

    void play(Game g) {
        String pkg = retroArch();
        if (pkg == null) {
            view.showRetroArchMissing();
            return;
        }
        String cfg = Environment.getExternalStorageDirectory() + "/Android/data/" + pkg + "/files/retroarch.cfg";
        String core = consoleRow(g.console)[2];
        Intent i = new Intent(Intent.ACTION_MAIN)
                .setComponent(new ComponentName(pkg, "com.retroarch.browser.retroactivity.RetroActivityFuture"))
                .putExtra("ROM", g.file.getAbsolutePath())
                .putExtra("LIBRETRO", "/data/data/" + pkg + "/cores/" + core)
                .putExtra("CONFIGFILE", cfg)
                .putExtra("QUITFOCUS", "")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        // RetroArch can't take a new game while it's still running from an earlier one (a black screen), so it's
        // closed first through the TV's ADB; if that can't be reached, it opens anyway.
        work.execute(() -> {
            String problem = null;
            try (Adb adb = Adb.connect(getApplicationContext(), 5_000, null)) {
                adb.shell("am force-stop " + pkg);
                if (!adb.shell(retroSetup(cfg)).trim().equals("1")) problem = "o arquivo de ajustes não aceitou as mudanças";
            } catch (IOException | RuntimeException e) {
                AppLog.w("games: setting up " + pkg + ": " + e);
                problem = "sem acesso ao ADB da TV";
            }
            // Said before the game covers the screen: without the setup, the quit shortcuts, saves every 10 s and the
            // N64 settings aren't there.
            final String warn = problem;
            if (warn != null) {
                ui.post(() -> view.message("Aviso: não consegui ajustar o RetroArch (" + warn + "). Os atalhos e o save automático podem não funcionar."));
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException e) {
                    return;
                }
            }
            ui.post(() -> {
                try {
                    startActivity(i);
                    GameExit.playing(this, g.file.getPath());
                    noteRecent(g);
                } catch (ActivityNotFoundException | SecurityException e) {
                    view.message("Não consegui abrir o RetroArch: " + e.getMessage());
                }
            });
        });
    }

    void openStore() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.retroarch")));
        } catch (ActivityNotFoundException e) {
            view.message("Abra a Play Store na TV e procure por RetroArch.");
        }
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("games", MODE_PRIVATE);
    }

    List<String> recents() {
        String s = prefs().getString("recent", "");
        List<String> out = new ArrayList<>();
        for (String p : s.split("\n")) if (!p.isEmpty()) out.add(p);
        return out;
    }

    private void noteRecent(Game g) {
        List<String> r = recents();
        r.remove(g.file.getPath());
        r.add(0, g.file.getPath());
        while (r.size() > 30) r.remove(r.size() - 1);
        prefs().edit().putString("recent", TextUtils.join("\n", r)).apply();
    }

    Set<String> favorites() {
        return new HashSet<>(prefs().getStringSet("fav", Collections.emptySet()));
    }

    void toggleFavorite(Game g) {
        Set<String> f = favorites();
        if (!f.remove(g.file.getPath())) f.add(g.file.getPath());
        prefs().edit().putStringSet("fav", f).apply();
    }

    /**
     * Deletes a game's file (a .cue's discs with it), its own cover, the cover kept for it and its place in the lists.
     * RetroArch's saves stay.
     */
    void deleteGame(Game g) {
        work.execute(() -> {
            File f = g.file;
            List<File> gone = new ArrayList<>();
            gone.add(f);
            String name = f.getName(), base = name.substring(0, Math.max(0, name.lastIndexOf('.')));
            if (ext(name).equals("cue")) {
                try {
                    for (String line : new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).split("\n")) {
                        int q = line.indexOf('"'), q2 = line.lastIndexOf('"');
                        if (line.trim().startsWith("FILE") && q >= 0 && q2 > q) gone.add(new File(f.getParentFile(), line.substring(q + 1, q2)));
                    }
                } catch (IOException e) {
                    AppLog.w("games: reading " + name + ": " + e);
                }
            }
            for (String e : new String[] {"png", "jpg", "jpeg"}) gone.add(new File(f.getParentFile(), base + "." + e));
            gone.add(new File(new File(getCacheDir(), "covers/" + g.console), base + ".png"));
            gone.add(new File(new File(getCacheDir(), "covers/" + g.console), base + ".nomatch"));
            for (File x : gone) if (x.exists() && !x.delete()) AppLog.w("games: couldn't delete " + x.getName());
            List<String> r = recents();
            r.remove(f.getPath());
            Set<String> fav = favorites();
            fav.remove(f.getPath());
            prefs().edit().putString("recent", TextUtils.join("\n", r)).putStringSet("fav", fav).remove("cover:" + f.getPath()).apply();
            coverCache.remove(f.getPath());
            ui.post(() -> view.message(g.name + " apagado."));
            scan();
        });
    }

    /**
     * The next box art of the same title (its other regions and revisions) for a game, kept as its choice; a picture
     * of the person's own beside the game still wins.
     */
    void nextCover(Game g) {
        covers.execute(() -> {
            try {
                String base = g.file.getName().substring(0, Math.max(0, g.file.getName().lastIndexOf('.')));
                for (String repo : consoleRow(g.console)[3].split(" ")) {
                    List<String> names = boxarts(repo);
                    String current = prefs().getString("cover:" + g.file.getPath(), null);
                    if (current == null || !names.contains(current)) current = bestCover(base, names);
                    if (current == null) continue;
                    String title = key(current);
                    List<String> same = new ArrayList<>();
                    for (String n : names) if (key(n).equals(title)) same.add(n);
                    if (same.size() < 2) {
                        ui.post(() -> view.message("Não há outra capa para " + g.name + ". Envie uma imagem com o mesmo nome do jogo."));
                        return;
                    }
                    String next = same.get((same.indexOf(current) + 1) % same.size());
                    prefs().edit().putString("cover:" + g.file.getPath(), next).apply();
                    File dir = new File(getCacheDir(), "covers/" + g.console);
                    new File(dir, base + ".png").delete();
                    new File(dir, base + ".nomatch").delete();
                    coverCache.remove(g.file.getPath());
                    cover(g);
                    ui.post(() -> view.message("Capa: " + next));
                    return;
                }
                ui.post(() -> view.message("Não achei capas para " + g.name + "."));
            } catch (IOException | RuntimeException e) {
                AppLog.w("games: next cover: " + e);
                ui.post(() -> view.message("Sem internet para buscar outra capa."));
            }
        });
    }

    // MARK: - Adding games from a phone or computer

    /** The address of the upload page, or null if there's no home network. */
    String startUpload() {
        stopUpload();
        InetAddress ip = KeyPage.lanAddress(this);
        if (ip == null) return null;
        try {
            upload = new Upload(ip);
            return "http://" + ip.getHostAddress() + ":" + upload.server.getLocalPort() + "/" + upload.token;
        } catch (IOException e) {
            AppLog.w("games: upload server: " + e);
            return null;
        }
    }

    void stopUpload() {
        if (upload != null) upload.close();
        upload = null;
    }

    /** One small page and one PUT per file, on the TV's home-network address, only while the panel is open. */
    private final class Upload implements Runnable {
        final ServerSocket server;
        final String token;
        volatile boolean open = true;

        Upload(InetAddress ip) throws IOException {
            server = new ServerSocket(0, 8, ip);
            // No 0/o, 1/l/i: easy to type from what the TV shows.
            String chars = "abcdefghjkmnpqrstuvwxyz23456789";
            SecureRandom r = new SecureRandom();
            StringBuilder t = new StringBuilder();
            for (int i = 0; i < 8; i++) t.append(chars.charAt(r.nextInt(chars.length())));
            token = t.toString();
            new Thread(this, "games-upload").start();
        }

        void close() {
            open = false;
            try { server.close(); } catch (IOException ignored) { }
        }

        @Override public void run() {
            while (open) {
                try {
                    final Socket s = server.accept();
                    new Thread(() -> serve(s), "games-upload-client").start();
                } catch (IOException | RuntimeException e) {
                    if (open) AppLog.w("games: accept: " + e);
                    return;
                }
            }
        }

        private void serve(Socket s) {
            try (Socket socket = s) {
                socket.setSoTimeout(60_000);
                InputStream in = new BufferedInputStream(socket.getInputStream());
                String head = readHead(in);
                String[] line = head.split("\r\n", 2)[0].split(" ");
                if (line.length < 2) return;
                String method = line[0], path = line[1];
                OutputStream out = socket.getOutputStream();
                if (method.equals("GET") && path.equals("/" + token)) {
                    reply(out, 200, "text/html; charset=utf-8", page());
                } else if (method.equals("PUT") && path.startsWith("/" + token + "/f?n=")) {
                    String name = new File(URLDecoder.decode(path.substring(path.indexOf("?n=") + 3), "UTF-8")).getName();
                    long size = contentLength(head);
                    if (size < 0 || size > MAX_GAME) {
                        reply(out, 413, "text/plain; charset=utf-8", "Arquivo grande demais");
                        return;
                    }
                    String result = organize(name, in, size);
                    ui.post(() -> view.arrived(name, result));
                    reply(out, 200, "text/plain; charset=utf-8", result);
                } else {
                    reply(out, 404, "text/plain; charset=utf-8", "Página expirada: abra Adicionar jogos de novo na TV.");
                }
            } catch (IOException | RuntimeException e) {
                AppLog.w("games: upload: " + e);
            }
        }
    }

    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c, match = 0;
        byte[] end = {'\r', '\n', '\r', '\n'};
        while ((c = in.read()) >= 0) {
            b.write(c);
            match = c == end[match] ? match + 1 : (c == '\r' ? 1 : 0);
            if (match == 4 || b.size() > 16 * 1024) break;
        }
        return new String(b.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static long contentLength(String head) {
        for (String l : head.split("\r\n")) {
            int colon = l.indexOf(':');
            if (colon > 0 && l.substring(0, colon).trim().equalsIgnoreCase("content-length")) {
                try {
                    return Long.parseLong(l.substring(colon + 1).trim());
                } catch (NumberFormatException e) {
                    return -1;
                }
            }
        }
        return -1;
    }

    private static void reply(OutputStream out, int code, String type, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        String status = code == 200 ? "OK" : code == 404 ? "Not Found" : "Error";
        out.write(("HTTP/1.1 " + code + " " + status + "\r\nContent-Type: " + type + "\r\nContent-Length: " + b.length
                + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
        out.write(b);
        out.flush();
    }

    private static String page() {
        return "<!doctype html><html lang=pt-BR><meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<title>RClean TV · Jogos</title><style>body{font-family:system-ui,sans-serif;background:#0F1115;color:#eee;"
                + "max-width:560px;margin:auto;padding:24px}h1{font-weight:600}label{display:block;border:2px dashed #5DCAA5;"
                + "border-radius:14px;padding:36px;text-align:center;cursor:pointer;color:#9FE1CB}input{display:none}"
                + "li{margin:6px 0;list-style:none}small{color:#aaa}</style><h1>Enviar jogos para a TV</h1>"
                + "<p><small>Super Nintendo (.sfc .smc), Nintendo 64 (.z64 .n64 .v64), Mega Drive (.md .gen .bin), "
                + "Game Boy (.gb .gbc), Game Boy Advance (.gba) e PlayStation (.cue com os seus .bin, .chd, .pbp), ou .zip "
                + "com um jogo dentro. O console é reconhecido sozinho. Uma imagem .png ou .jpg com o mesmo nome de um jogo "
                + "vira a capa dele.</small></p><label>Escolher arquivos<input id=f type=file multiple></label>"
                + "<ul id=l></ul><script>var l=document.getElementById('l');document.getElementById('f').onchange="
                + "async function(e){for(const file of e.target.files){var li=document.createElement('li');"
                + "li.textContent=file.name+': enviando…';l.appendChild(li);try{var r=await fetch(location.pathname+"
                + "'/f?n='+encodeURIComponent(file.name),{method:'PUT',body:file});li.textContent=file.name+': '+"
                + "await r.text();}catch(x){li.textContent=file.name+': erro ('+x+')';}}};</script>";
    }

    // MARK: - The screen

    static final class GamesView extends View {
        private static final int Z_TOP = 0, Z_GRID = 1;
        private static final String CONTINUE = "Continuar jogando", FAV = "Favoritos";
        // The tabs: "Continuar jogando" once a game was played, the consoles (the last four once they hold a game)
        // and the favourites.
        private List<String> tabs = new ArrayList<>(Arrays.asList(SNES, N64, FAV));
        private static final String[] BUTTONS = {"Ordenar", "Exibição", "Adicionar jogos", "Controle"};
        private static final String[] SORTS = {"A a Z", "Mais jogados", "Adicionados por último"};
        private int sort;
        private java.util.Properties times = new java.util.Properties();
        private boolean opened;
        // "Continuar jogando": the last game large, four more beside it (cells of a 4-column grid), and where each
        // arrow goes from each card (left, right, up, down; -2 is the tabs).
        private static final int CONTINUE_MAX = 5;
        private static final int[][] CONTINUE_NAV = {{-1, 1, -2, -1}, {0, 2, -2, 3}, {1, -1, -2, 4}, {0, 4, 1, -1}, {3, -1, 2, -1}};
        // "Exibição": games per row, from small to extra large (cards in the box art's shape: most are landscape)
        private static final int[] SIZES = {8, 6, 4, 3};
        private static final float COVER = 1.38f;
        private int cols = 4;
        private static final int P_NONE = 0, P_ADD = 1, P_PAD = 2, P_RETRO = 3, P_MENU = 4, P_DELETE = 5;
        private int menuIndex;

        private final GamesActivity a;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint title = new TextPaint(Paint.ANTI_ALIAS_FLAG), text = new TextPaint(Paint.ANTI_ALIAS_FLAG),
                small = new TextPaint(Paint.ANTI_ALIAS_FLAG), big = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint image = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private List<Game> all = new ArrayList<>();
        private List<Game> shown = new ArrayList<>();
        private List<File> usb = new ArrayList<>();
        private boolean readable = true, scanned;
        private int zone = Z_GRID, tab, top, index, scrollRow, panel;
        private String note, address;
        private final List<String> arrivals = new ArrayList<>();
        private final Set<Integer> pressed = new HashSet<>(), tested = new HashSet<>();
        private float k = 1;

        GamesView(GamesActivity a) {
            super(a);
            this.a = a;
            setFocusable(true);
            setFocusableInTouchMode(true);
            title.setTypeface(Ui.semibold);
            text.setTypeface(Ui.medium);
            small.setTypeface(Ui.regular);
            big.setTypeface(Ui.semibold);
            stroke.setStyle(Paint.Style.STROKE);
            cols = a.getSharedPreferences("games", Context.MODE_PRIVATE).getInt("cols", 4);
            sort = a.getSharedPreferences("games", Context.MODE_PRIVATE).getInt("sort", 0);
        }

        private String tabName() {
            return tabs.get(Math.min(tab, tabs.size() - 1));
        }

        private boolean continueTab() {
            return tabName().equals(CONTINUE);
        }

        private void nextSort() {
            sort = (sort + 1) % SORTS.length;
            a.getSharedPreferences("games", Context.MODE_PRIVATE).edit().putInt("sort", sort).apply();
            message("Ordem: " + SORTS[sort]);
            index = 0;
            scrollRow = 0;
            refilter();
        }

        long played(Game g) {
            return Long.parseLong(times.getProperty("t:" + g.file.getPath(), "0"));
        }

        private long lastPlayed(Game g) {
            return Long.parseLong(times.getProperty("l:" + g.file.getPath(), "0"));
        }

        static String duration(long ms) {
            long min = ms / 60_000;
            if (min < 1) return "menos de 1 min";
            if (min < 60) return min + " min";
            return min / 60 + " h" + (min % 60 == 0 ? "" : " " + min % 60 + " min");
        }

        /** The line under a card: when it was played (Continuar jogando) or for how long. */
        private String meta(Game g) {
            long t = played(g);
            if (!continueTab()) return t > 0 ? duration(t) + " jogados" : "Nunca jogado";
            long last = lastPlayed(g);
            String when;
            if (last == 0) {
                when = "Jogado recentemente";
            } else {
                java.util.Calendar today = java.util.Calendar.getInstance(), then = java.util.Calendar.getInstance();
                then.setTimeInMillis(last);
                int days = (int) ((startOfDay(today) - startOfDay(then)) / 86_400_000L);
                when = days <= 0 ? "Jogado hoje" : days == 1 ? "Ontem" : "Há " + days + " dias";
            }
            return t > 0 ? when + "  ·  " + duration(t) : when;
        }

        private static long startOfDay(java.util.Calendar c) {
            java.util.Calendar d = (java.util.Calendar) c.clone();
            d.set(java.util.Calendar.HOUR_OF_DAY, 0);
            d.set(java.util.Calendar.MINUTE, 0);
            d.set(java.util.Calendar.SECOND, 0);
            d.set(java.util.Calendar.MILLISECOND, 0);
            return d.getTimeInMillis();
        }

        /** The next size of "Exibição", kept for next time; the focused game stays in view. */
        private void nextSize() {
            int i = 0;
            while (i < SIZES.length && SIZES[i] != cols) i++;
            cols = SIZES[(i + 1) % SIZES.length];
            scrollRow = 0;
            a.getSharedPreferences("games", Context.MODE_PRIVATE).edit().putInt("cols", cols).apply();
            invalidate();
        }

        void setGames(List<Game> games, List<File> usb, boolean readable, java.util.Properties times) {
            this.all = games;
            this.usb = usb;
            this.readable = readable;
            this.times = times;
            scanned = true;
            String was = tabName();
            List<String> next = new ArrayList<>();
            if (!recentGames().isEmpty()) next.add(CONTINUE);
            for (String[] row : CONSOLES) {
                boolean has = row[0].equals(SNES) || row[0].equals(N64);
                for (Game g : games) has |= g.console.equals(row[0]);
                if (has) next.add(row[0]);
            }
            next.add(FAV);
            tabs = next;
            // The screen opens on "Continuar jogando" when there is a game to go on with, else on the first console
            int keep = opened ? tabs.indexOf(was) : tabs.indexOf(CONTINUE);
            if (keep < 0) keep = tabs.indexOf(SNES);
            if (keep != tab) {
                tab = keep;
                index = 0;
                scrollRow = 0;
            }
            if (!opened && zone == Z_TOP) zone = Z_GRID;
            opened = true;
            top = Math.min(top, tabs.size() + BUTTONS.length - 1);
            refilter();
        }

        private List<Game> recentGames() {
            List<Game> out = new ArrayList<>();
            for (String p : a.recents()) for (Game g : all) if (g.file.getPath().equals(p)) out.add(g);
            return out;
        }

        private void refilter() {
            List<Game> out = new ArrayList<>();
            String t = tabName();
            if (t.equals(CONTINUE)) {
                out = recentGames();
                while (out.size() > CONTINUE_MAX) out.remove(out.size() - 1);
            } else {
                Set<String> f = a.favorites();
                for (Game g : all) if (t.equals(FAV) ? f.contains(g.file.getPath()) : g.console.equals(t)) out.add(g);
                if (sort == 1) Collections.sort(out, (x, y) -> Long.compare(played(y), played(x)));
                else if (sort == 2) Collections.sort(out, (x, y) -> Long.compare(y.file.lastModified(), x.file.lastModified()));
            }
            shown = out;
            index = Math.min(index, Math.max(0, shown.size() - 1));
            if (shown.isEmpty() && zone == Z_GRID && opened) {
                zone = Z_TOP;
                top = tab;
            }
            invalidate();
        }

        void message(String m) {
            note = m;
            invalidate();
            postDelayed(() -> {
                if (m.equals(note)) {
                    note = null;
                    invalidate();
                }
            }, 5000);
        }

        void arrived(String name, String result) {
            arrivals.add(0, name + "  ·  " + result);
            while (arrivals.size() > 6) arrivals.remove(arrivals.size() - 1);
            invalidate();
        }

        void showRetroArchMissing() {
            panel = P_RETRO;
            invalidate();
        }

        // Keys

        @Override public boolean onKeyDown(int code, KeyEvent e) {
            if (panel == P_PAD && KeyEvent.isGamepadButton(code) || panel == P_PAD && isDpad(code) && fromPad(e)) {
                pressed.add(code);
                tested.add(code);
                invalidate();
                return true;
            }
            boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_BUTTON_A;
            if (ok) {
                e.startTracking();
                return true;
            }
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_BUTTON_B) {
                if (panel != P_NONE) {
                    closePanel();
                    return true;
                }
                a.finish();
                return true;
            }
            // The game's menu: Menu on the remote, Triangle (Y) on a controller
            if ((code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_BUTTON_Y) && panel == P_NONE && zone == Z_GRID
                    && index < shown.size()) {
                menuIndex = 0;
                panel = P_MENU;
                invalidate();
                return true;
            }
            if (panel == P_MENU && (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN)) {
                menuIndex = Math.max(0, Math.min(MENU.length - 1, menuIndex + (code == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1)));
                invalidate();
                return true;
            }
            if (panel != P_NONE) return true;
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_LEFT: move(-1, 0); return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT: move(1, 0); return true;
                case KeyEvent.KEYCODE_DPAD_UP: move(0, -1); return true;
                case KeyEvent.KEYCODE_DPAD_DOWN: move(0, 1); return true;
                default: return super.onKeyDown(code, e);
            }
        }

        @Override public boolean onKeyLongPress(int code, KeyEvent e) {
            if (panel == P_NONE && zone == Z_GRID && index < shown.size()) {
                Game g = shown.get(index);
                a.toggleFavorite(g);
                message(a.favorites().contains(g.file.getPath()) ? "Adicionado aos favoritos" : "Removido dos favoritos");
                if (tabName().equals(FAV)) refilter();
                return true;
            }
            return false;
        }

        @Override public boolean onKeyUp(int code, KeyEvent e) {
            if (panel == P_PAD && pressed.remove(code)) {
                invalidate();
                return true;
            }
            boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_BUTTON_A;
            if (ok && !e.isCanceled() && (e.getFlags() & KeyEvent.FLAG_CANCELED_LONG_PRESS) == 0) {
                activate();
                return true;
            }
            return super.onKeyUp(code, e);
        }

        private static boolean isDpad(int code) {
            return code >= KeyEvent.KEYCODE_DPAD_UP && code <= KeyEvent.KEYCODE_DPAD_RIGHT;
        }

        private static boolean fromPad(KeyEvent e) {
            InputDevice d = e.getDevice();
            return d != null && (d.getSources() & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD;
        }

        private void move(int dx, int dy) {
            if (zone == Z_TOP) {
                if (dy > 0) {
                    if (!shown.isEmpty()) zone = Z_GRID;
                } else if (dx != 0) {
                    // The focus only moves: a tab is chosen with OK, so the list stays put on the way to the buttons
                    int n = tabs.size() + BUTTONS.length;
                    top = Math.max(0, Math.min(n - 1, top + dx));
                }
            } else if (continueTab()) {
                int dir = dx < 0 ? 0 : dx > 0 ? 1 : dy < 0 ? 2 : 3;
                int next = CONTINUE_NAV[Math.min(index, CONTINUE_NAV.length - 1)][dir];
                if (next == -2) {
                    zone = Z_TOP;
                    top = tab;
                } else if (next >= 0 && next < shown.size()) {
                    index = next;
                }
            } else {
                if (dy < 0 && index < cols) {
                    zone = Z_TOP;
                    top = tab;
                } else {
                    int next = index + dx + dy * cols;
                    if (next >= 0 && next < shown.size() && (dx == 0 || next / cols == index / cols)) index = next;
                }
            }
            invalidate();
        }

        private void activate() {
            if (panel == P_RETRO) {
                closePanel();
                a.openStore();
                return;
            }
            if (panel == P_ADD) {
                if (!usb.isEmpty()) {
                    a.copyFromUsb(new ArrayList<>(usb));
                    message("Copiando " + usb.size() + (usb.size() == 1 ? " jogo do pendrive…" : " jogos do pendrive…"));
                    usb = new ArrayList<>();
                    invalidate();
                }
                return;
            }
            if (panel == P_MENU) {
                menuAction();
                return;
            }
            if (panel == P_DELETE) {
                Game g = index < shown.size() ? shown.get(index) : null;
                panel = P_NONE;
                if (g != null) a.deleteGame(g);
                invalidate();
                return;
            }
            if (panel != P_NONE) return;
            int n = tabs.size();
            if (zone == Z_TOP) {
                if (top == n) {
                    nextSort();
                    return;
                } else if (top == n + 1) {
                    nextSize();
                    return;
                } else if (top == n + 2) {
                    address = a.startUpload();
                    arrivals.clear();
                    panel = P_ADD;
                } else if (top == n + 3) {
                    tested.clear();
                    pressed.clear();
                    panel = P_PAD;
                } else if (top != tab) {
                    tab = top;
                    index = 0;
                    scrollRow = 0;
                    refilter();
                } else if (!shown.isEmpty()) {
                    zone = Z_GRID;
                }
                invalidate();
                return;
            }
            if (index < shown.size()) a.play(shown.get(index));
        }

        private static final String[] MENU = {"Jogar", "Favoritar", "Trocar capa", "Apagar jogo"};

        private String menuLabel(int i) {
            if (i == 1 && index < shown.size() && a.favorites().contains(shown.get(index).file.getPath())) {
                return "Tirar dos favoritos";
            }
            return MENU[i];
        }

        private void menuAction() {
            Game g = index < shown.size() ? shown.get(index) : null;
            panel = P_NONE;
            if (g == null) return;
            switch (menuIndex) {
                case 0: a.play(g); break;
                case 1:
                    a.toggleFavorite(g);
                    message(a.favorites().contains(g.file.getPath()) ? "Adicionado aos favoritos" : "Removido dos favoritos");
                    if (tabName().equals(FAV)) refilter();
                    break;
                case 2:
                    a.nextCover(g);
                    message("Procurando outra capa… Para usar a sua, envie uma imagem com o mesmo nome do jogo.");
                    break;
                default:
                    panel = P_DELETE;
                    break;
            }
            invalidate();
        }

        private void closePanel() {
            if (panel == P_ADD) a.stopUpload();
            panel = P_NONE;
            invalidate();
        }

        // Drawing

        // The focused game's cover behind everything, blurred (a tiny copy drawn large) and darkened; it fades in.
        private String bgFor;
        private Bitmap bg, bgOld;
        private long bgAt;

        private void drawBackdrop(Canvas c) {
            Game g = index < shown.size() ? shown.get(index) : null;
            Bitmap cover = g == null ? null : a.coverOf(g);
            String key = cover == null ? null : g.file.getPath();
            if (key != null && !key.equals(bgFor)) {
                bgOld = bg;
                bg = Bitmap.createScaledBitmap(cover, 24, Math.max(1, 24 * cover.getHeight() / cover.getWidth()), true);
                bgFor = key;
                bgAt = android.os.SystemClock.uptimeMillis();
            }
            float t = Math.min(1f, (android.os.SystemClock.uptimeMillis() - bgAt) / 300f);
            if (bgOld != null && t < 1) drawBlur(c, bgOld, 1 - t);
            if (bg != null) drawBlur(c, bg, t);
            if (t < 1) postInvalidateOnAnimation();
            fill.setColor(0xB30F1115);
            c.drawRect(0, 0, getWidth(), getHeight(), fill);
        }

        private void drawBlur(Canvas c, Bitmap b, float alpha) {
            float sc = Math.max(getWidth() / (float) b.getWidth(), getHeight() / (float) b.getHeight()) * 1.15f;
            float w = b.getWidth() * sc, h = b.getHeight() * sc;
            r.set((getWidth() - w) / 2, (getHeight() - h) / 2, (getWidth() + w) / 2, (getHeight() + h) / 2);
            image.setAlpha((int) (255 * alpha));
            c.drawBitmap(b, null, r, image);
            image.setAlpha(255);
        }

        @Override protected void onDraw(Canvas c) {
            k = getWidth() / 1920f;
            c.drawColor(0xFF0F1115);
            drawBackdrop(c);
            title.setTextSize(56 * k);
            text.setTextSize(26 * k);
            small.setTextSize(22 * k);
            big.setTextSize(34 * k);
            float m = 80 * k;

            title.setColor(0xFFF1EFE8);
            c.drawText("Jogos", m, 120 * k, title);
            // Tabs and buttons, smaller when many consoles' tabs wouldn't fit in one line
            float need = 0;
            for (String t : tabs) need += text.measureText(t) + 62 * k;
            need += buttonsWidth() + 40 * k;
            if (need > getWidth() - 2 * m) text.setTextSize(26 * k * (getWidth() - 2 * m) / need);
            float x = m;
            int nt = tabs.size();
            for (int i = 0; i < nt + BUTTONS.length; i++) {
                boolean isTab = i < nt;
                String label = isTab ? tabs.get(i) : BUTTONS[i - nt];
                if (i == nt) x = getWidth() - m - buttonsWidth();
                float w = text.measureText(label) + 44 * k;
                r.set(x, 160 * k, x + w, 212 * k);
                boolean focused = zone == Z_TOP && top == i && panel == P_NONE;
                boolean selected = isTab && tab == i;
                if (focused) {
                    fill.setColor(0xFFF1EFE8);
                    c.drawRoundRect(r, r.height() / 2, r.height() / 2, fill);
                } else if (selected || !isTab) {
                    fill.setColor(0x26FFFFFF);
                    c.drawRoundRect(r, r.height() / 2, r.height() / 2, fill);
                }
                text.setColor(focused ? 0xFF1A1A19 : selected || !isTab ? 0xFFF1EFE8 : 0xFF9A9993);
                c.drawText(label, x + 22 * k, 195 * k, text);
                x += w + 18 * k;
            }
            text.setTextSize(26 * k);
            if (continueTab()) drawContinue(c, m);
            else drawGrid(c, m);
            if (note != null) {
                small.setColor(0xFF9FE1CB);
                c.drawText(note, m, getHeight() - 50 * k, small);
            }
            if (panel == P_ADD) drawAdd(c);
            else if (panel == P_PAD) drawPad(c);
            else if (panel == P_RETRO) drawRetro(c);
            else if (panel == P_MENU) drawMenu(c);
            else if (panel == P_DELETE) drawDelete(c);
        }

        private void drawMenu(Canvas c) {
            Game g = index < shown.size() ? shown.get(index) : null;
            if (g == null) return;
            panelBox(c, 640 * k, (150 + 78 * MENU.length) * k);
            float x = r.left + 50 * k, y = r.top + 80 * k, w = r.width() - 100 * k;
            big.setColor(0xFFF1EFE8);
            c.drawText(TextUtils.ellipsize(g.name, big, w, TextUtils.TruncateAt.END).toString(), x, y, big);
            for (int i = 0; i < MENU.length; i++) {
                float top = y + 40 * k + 78 * i * k;
                RectF row = new RectF(x - 16 * k, top, x + w + 16 * k, top + 64 * k);
                if (i == menuIndex) {
                    fill.setColor(0xFFF1EFE8);
                    c.drawRoundRect(row, 14 * k, 14 * k, fill);
                }
                text.setColor(i == menuIndex ? 0xFF1A1A19 : i == 3 ? 0xFFF09595 : 0xFFF1EFE8);
                c.drawText(menuLabel(i), x + 8 * k, top + 42 * k, text);
            }
        }

        private void drawDelete(Canvas c) {
            Game g = index < shown.size() ? shown.get(index) : null;
            if (g == null) return;
            panelBox(c, 1100 * k, 330 * k);
            float x = r.left + 60 * k, y = r.top + 90 * k;
            big.setColor(0xFFF1EFE8);
            c.drawText(TextUtils.ellipsize("Apagar " + g.name + "?", big, r.width() - 120 * k, TextUtils.TruncateAt.END)
                    .toString(), x, y, big);
            small.setColor(0xFFB4B2A9);
            c.drawText("O arquivo do jogo sai da TV e não volta. O progresso salvo no RetroArch fica.", x, y + 70 * k, small);
            text.setColor(0xFFF09595);
            c.drawText("OK apaga  ·  Voltar cancela", x, y + 150 * k, text);
        }

        private float buttonsWidth() {
            float w = 0;
            for (String b : BUTTONS) w += text.measureText(b) + 44 * k + 18 * k;
            return w - 18 * k;
        }

        private void drawGrid(Canvas c, float m) {
            boolean names = cols <= 6;
            float gap = (cols >= 8 ? 22 : 32) * k, cw = (getWidth() - 2 * m - (cols - 1) * gap) / cols, ch = cw / COVER;
            float rowH = ch + (names ? 112 : 30) * k;
            float top0 = 260 * k;
            int rows = Math.max(1, (int) ((getHeight() - top0 - 90 * k) / rowH));
            int row = index / cols;
            if (row < scrollRow) scrollRow = row;
            if (row >= scrollRow + rows) scrollRow = row - rows + 1;
            if (shown.isEmpty()) {
                text.setColor(0xFFB4B2A9);
                String msg = !readable ? "Preparando o acesso aos jogos… se não mudar, abra de novo."
                        : !scanned ? "Procurando jogos…"
                        : tabName().equals(FAV) ? "Segure OK num jogo para favoritar."
                        : "Nenhum jogo de " + tabName() + " ainda. Vá em Adicionar jogos.";
                c.drawText(msg, m, top0 + 60 * k, text);
                if (!usb.isEmpty()) {
                    small.setColor(0xFF9FE1CB);
                    c.drawText("Pendrive com " + usb.size() + " jogo(s) novo(s): abra Adicionar jogos para copiar.", m, top0 + 110 * k, small);
                }
                return;
            }
            Set<String> fav = a.favorites();
            for (int i = scrollRow * cols; i < shown.size() && i < (scrollRow + rows) * cols; i++) {
                Game g = shown.get(i);
                int col = i % cols, rr = i / cols - scrollRow;
                float x = m + col * (cw + gap), y = top0 + rr * rowH;
                boolean focused = zone == Z_GRID && i == index && panel == P_NONE;
                drawCard(c, g, x, y, cw, ch, focused, fav);
                if (names) drawLabel(c, g, x, y + ch, cw, focused);
            }
            if (zone == Z_GRID && index < shown.size() && note == null) {
                Game g = shown.get(index);
                small.setColor(0xFF9A9993);
                c.drawText((names ? "" : g.name + "  ·  " + meta(g) + "  ·  ") + g.console
                        + "  ·  OK para jogar  ·  Menu: opções  ·  segure OK para favoritar", m, getHeight() - 50 * k, small);
            }
        }

        /** A game's card: its cover (whole, on its own colours where the shapes differ), 2P and the favourite's dot. */
        private void drawCard(Canvas c, Game g, float x, float y, float cw, float ch, boolean focused, Set<String> fav) {
            float grow = focused ? 10 * k : 0;
            r.set(x - grow, y - grow, x + cw + grow, y + ch + grow);
            Bitmap b = a.coverOf(g);
            if (b != null) {
                c.save();
                android.graphics.Path clip = new android.graphics.Path();
                clip.addRoundRect(r, 14 * k, 14 * k, android.graphics.Path.Direction.CW);
                c.clipPath(clip);
                // The whole cover; where its shape differs from the card's, the cover itself, larger and dimmed
                float sc = Math.max(r.width() / b.getWidth(), r.height() / b.getHeight());
                float dw = b.getWidth() * sc, dh = b.getHeight() * sc;
                RectF dst = new RectF(r.centerX() - dw / 2, r.centerY() - dh / 2, r.centerX() + dw / 2, r.centerY() + dh / 2);
                float fit = Math.min(r.width() / b.getWidth(), r.height() / b.getHeight());
                if (dw - b.getWidth() * fit > 2 || dh - b.getHeight() * fit > 2) {
                    image.setAlpha(110);
                    c.drawBitmap(b, null, dst, image);
                    image.setAlpha(255);
                    fill.setColor(0x80000000);
                    c.drawRect(r, fill);
                    dw = b.getWidth() * fit;
                    dh = b.getHeight() * fit;
                    dst.set(r.centerX() - dw / 2, r.centerY() - dh / 2, r.centerX() + dw / 2, r.centerY() + dh / 2);
                }
                c.drawBitmap(b, null, dst, image);
                c.restore();
            } else {
                fill.setColor(g.console.equals(SNES) ? 0xFF3C3489 : 0xFF085041);
                c.drawRoundRect(r, 14 * k, 14 * k, fill);
                small.setColor(0xFFF1EFE8);
                String t = TextUtils.ellipsize(g.name, small, r.width() - 24 * k, TextUtils.TruncateAt.END).toString();
                c.drawText(t, r.left + 12 * k, r.bottom - 18 * k, small);
            }
            if (focused) {
                stroke.setColor(0xFFF1EFE8);
                stroke.setStrokeWidth(4 * k);
                c.drawRoundRect(r, 14 * k, 14 * k, stroke);
            }
            if (twoPlayers(g.name)) {
                float bh = 30 * k, bw = 58 * k;
                RectF badge = new RectF(r.left + 10 * k, r.top + 10 * k, r.left + 10 * k + bw, r.top + 10 * k + bh);
                fill.setColor(0xB8000000);
                c.drawRoundRect(badge, 8 * k, 8 * k, fill);
                small.setColor(0xFFFFFFFF);
                c.drawText("2P", badge.left + 12 * k, badge.bottom - 8 * k, small);
            }
            if (fav.contains(g.file.getPath())) {
                fill.setColor(0xFFEF9F27);
                c.drawCircle(r.right - 22 * k, r.top + 22 * k, 9 * k, fill);
            }
        }

        private void drawLabel(Canvas c, Game g, float x, float bottom, float cw, boolean focused) {
            text.setColor(focused ? 0xFFF1EFE8 : 0xFFB4B2A9);
            c.drawText(TextUtils.ellipsize(g.name, text, cw, TextUtils.TruncateAt.END).toString(), x, bottom + 44 * k, text);
            small.setColor(0xFF8A8A90);
            c.drawText(TextUtils.ellipsize(meta(g), small, cw, TextUtils.TruncateAt.END).toString(), x, bottom + 80 * k, small);
        }

        /** "Continuar jogando": the last game large on the left, up to four more on the right. */
        private void drawContinue(Canvas c, float m) {
            float top0 = 260 * k, gap = 32 * k, cw = (getWidth() - 2 * m - 3 * gap) / 4, ch = cw / COVER;
            float rowH = ch + 112 * k;
            Set<String> fav = a.favorites();
            for (int i = 0; i < shown.size() && i < CONTINUE_MAX; i++) {
                Game g = shown.get(i);
                boolean focused = zone == Z_GRID && i == index && panel == P_NONE;
                if (i == 0) {
                    float w = 2 * cw + gap, h = w / COVER;
                    drawCard(c, g, m, top0, w, h, focused, fav);
                    big.setColor(focused ? 0xFFF1EFE8 : 0xFFD3D1C7);
                    c.drawText(TextUtils.ellipsize(g.name, big, w, TextUtils.TruncateAt.END).toString(), m, top0 + h + 50 * k, big);
                    small.setColor(0xFF8A8A90);
                    c.drawText(meta(g), m, top0 + h + 90 * k, small);
                } else {
                    int col = 2 + (i - 1) % 2, row = (i - 1) / 2;
                    float x = m + col * (cw + gap), y = top0 + row * rowH;
                    drawCard(c, g, x, y, cw, ch, focused, fav);
                    drawLabel(c, g, x, y + ch, cw, focused);
                }
            }
            if (zone == Z_GRID && index < shown.size() && note == null) {
                small.setColor(0xFF9A9993);
                c.drawText(shown.get(index).console + "  ·  OK continua de onde parou  ·  Menu: opções", m, getHeight() - 50 * k, small);
            }
        }

        private void panelBox(Canvas c, float w, float h) {
            fill.setColor(0xB3000000);
            c.drawRect(0, 0, getWidth(), getHeight(), fill);
            r.set((getWidth() - w) / 2, (getHeight() - h) / 2, (getWidth() + w) / 2, (getHeight() + h) / 2);
            fill.setColor(0xFF1B1E24);
            c.drawRoundRect(r, 24 * k, 24 * k, fill);
            stroke.setColor(0x33FFFFFF);
            stroke.setStrokeWidth(2 * k);
            c.drawRoundRect(r, 24 * k, 24 * k, stroke);
        }

        private void drawAdd(Canvas c) {
            panelBox(c, 1300 * k, 760 * k);
            float x = r.left + 60 * k, y = r.top + 90 * k, qrRight = r.right - 60 * k;
            big.setColor(0xFFF1EFE8);
            c.drawText("Adicionar jogos", x, y, big);
            text.setColor(0xFFD3D1C7);
            if (address == null) {
                c.drawText("A TV não está numa rede Wi-Fi ou cabo: conecte e abra de novo.", x, y + 70 * k, text);
            } else {
                c.drawText("No celular ou PC, na mesma rede, abra:", x, y + 70 * k, text);
                big.setColor(0xFF9FE1CB);
                c.drawText(address, x, y + 130 * k, big);
                small.setColor(0xFF9A9993);
                c.drawText("Ou aponte a câmera para o código. Funciona enquanto esta tela estiver aberta.", x, y + 180 * k, small);
                drawQr(c, address, qrRight - 300 * k, r.top + 60 * k, 300 * k);
            }
            float ly = y + 260 * k;
            if (!usb.isEmpty()) {
                fill.setColor(0xFFF1EFE8);
                RectF b = new RectF(x, ly - 40 * k, x + 760 * k, ly + 20 * k);
                c.drawRoundRect(b, 30 * k, 30 * k, fill);
                text.setColor(0xFF1A1A19);
                c.drawText("Pendrive: " + usb.size() + " jogo(s) novo(s) · OK para copiar", x + 24 * k, ly, text);
                ly += 70 * k;
            }
            small.setColor(0xFFB4B2A9);
            if (arrivals.isEmpty()) {
                c.drawText("Os jogos que chegarem aparecem aqui, já separados por console.", x, ly + 20 * k, small);
            }
            for (String s : arrivals) {
                ly += 44 * k;
                c.drawText(s, x, ly, small);
            }
        }

        private void drawQr(Canvas c, String s, float left, float top, float size) {
            boolean[][] q = Qr.encode(s);
            if (q == null) return;
            int n = q.length;
            float cell = size / (n + 2);
            fill.setColor(0xFFFFFFFF);
            c.drawRoundRect(left, top, left + size, top + size, 12 * k, 12 * k, fill);
            fill.setColor(0xFF000000);
            for (int y = 0; y < n; y++) {
                for (int x = 0; x < n; x++) {
                    if (q[y][x]) c.drawRect(left + (x + 1) * cell, top + (y + 1) * cell, left + (x + 2) * cell, top + (y + 2) * cell, fill);
                }
            }
        }

        private static final int[][] PAD_KEYS = {
                {KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT},
                {KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y},
                {KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2},
                {KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR}};
        private static final String[][] PAD_NAMES = {
                {"Cima", "Baixo", "Esquerda", "Direita"},
                {"Xis", "Bola", "Quadrado", "Triângulo"},
                {"L1", "R1", "L2", "R2"},
                {"Options", "Create", "L3", "R3"}};

        private void drawPad(Canvas c) {
            panelBox(c, 1400 * k, 820 * k);
            float x = r.left + 60 * k, y = r.top + 90 * k;
            big.setColor(0xFFF1EFE8);
            c.drawText("Configurar controle", x, y, big);
            small.setColor(0xFFB4B2A9);
            String[] guide = {
                    "1. Na TV: Configurações > Controles remotos e acessórios > Adicionar acessório.",
                    "2. No controle de PS5: segure Create + PS até a luz piscar rápido.",
                    "3. Escolha \"Wireless Controller\" na lista.",
                    "4. Aqui: aperte cada botão do controle. Ele fica verde quando funciona.",
                    "Se algum botão vier trocado: RetroArch > Configurações > Entrada > Controles."};
            for (int i = 0; i < guide.length; i++) c.drawText(guide[i], x, y + (60 + 42 * i) * k, small);
            String pad = null;
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice d = InputDevice.getDevice(id);
                if (d != null && (d.getSources() & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD) {
                    pad = d.getName();
                    break;
                }
            }
            text.setColor(pad != null ? 0xFF9FE1CB : 0xFFF09595);
            c.drawText(pad != null ? "Conectado: " + pad : "Nenhum controle conectado ainda", x, y + 300 * k, text);
            float gy = y + 360 * k, bw = 280 * k, bh = 56 * k, gap = 20 * k;
            int done = 0;
            for (int row = 0; row < PAD_KEYS.length; row++) {
                for (int col = 0; col < 4; col++) {
                    int code = PAD_KEYS[row][col];
                    boolean down = pressed.contains(code), ok = tested.contains(code);
                    if (ok) done++;
                    RectF b = new RectF(x + col * (bw + gap), gy + row * (bh + gap), x + col * (bw + gap) + bw, gy + row * (bh + gap) + bh);
                    fill.setColor(down ? 0xFF5DCAA5 : ok ? 0xFF1D9E75 : 0x26FFFFFF);
                    c.drawRoundRect(b, bh / 2, bh / 2, fill);
                    text.setColor(ok || down ? 0xFF04342C : 0xFFD3D1C7);
                    c.drawText(PAD_NAMES[row][col], b.left + 24 * k, b.centerY() + 9 * k, text);
                }
            }
            small.setColor(done == 16 ? 0xFF9FE1CB : 0xFF9A9993);
            c.drawText(done == 16 ? "Tudo certo: o controle está pronto para jogar." : done + " de 16 testados  ·  Voltar no controle remoto fecha",
                    x, r.bottom - 40 * k, small);
        }

        private void drawRetro(Canvas c) {
            panelBox(c, 1200 * k, 520 * k);
            float x = r.left + 60 * k, y = r.top + 90 * k;
            big.setColor(0xFFF1EFE8);
            c.drawText("Falta o RetroArch", x, y, big);
            small.setColor(0xFFB4B2A9);
            String[] lines = {
                    "Os jogos abrem no RetroArch, um emulador grátis e de código aberto.",
                    "1. OK abre a Play Store: instale o RetroArch.",
                    "2. Abra o RetroArch uma vez: Atualizador online > Baixar núcleos.",
                    "3. Baixe Snes9x (Super Nintendo), Mupen64Plus-Next (Nintendo 64), Genesis Plus GX (Mega Drive),",
                    "   Gambatte (Game Boy), mGBA (Game Boy Advance) e PCSX ReARMed (PlayStation).",
                    "4. Volte aqui e abra de novo esta tela."};
            for (int i = 0; i < lines.length; i++) c.drawText(lines[i], x, y + (70 + 48 * i) * k, small);
        }
    }
}
