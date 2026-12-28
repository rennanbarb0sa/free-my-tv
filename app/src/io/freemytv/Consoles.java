package io.freemytv;

import java.util.Locale;

/**
 * RClean: the consoles the Games screen knows, which files are theirs and how a file's name reads. Plain Java, no
 * Android, so tools/test-games.sh checks it on a computer.
 */
final class Consoles {
    private Consoles() {}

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

    static String ext(String name) {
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

    static boolean isPicture(String name) {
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
}
