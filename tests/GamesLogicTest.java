package io.freemytv;

import java.util.Arrays;
import java.util.List;

/** RClean: the Games screen's plain logic (consoles, covers, two players, RetroArch's setup). */
public final class GamesLogicTest {
    private static int assertions;

    private static void check(boolean condition, String reason) {
        assertions++;
        if (!condition) throw new AssertionError(reason);
    }

    private static void same(Object got, Object want, String what) {
        check(want == null ? got == null : want.equals(got), what + ": got " + got + ", want " + want);
    }

    // A few real names from libretro-thumbnails' Super Nintendo and Nintendo 64 lists
    private static final List<String> SNES = Arrays.asList(
            "Super Mario World (USA)", "Super Mario World (Europe) (Rev 1)", "Super Mario World (Japan)",
            "Super Mario World 2 - Yoshi's Island (USA)", "Super Mario All-Stars + Super Mario World (USA)",
            "Donkey Kong Country (USA)", "Donkey Kong Country (USA) (Rev 2)",
            "Donkey Kong Country 2 - Diddy's Kong Quest (USA) (En,Fr) (Rev 1)",
            "Legend of Zelda, The - A Link to the Past (USA)", "Mega Man X (USA) (Rev 1)", "Super Bomber Man 5 (Japan)");
    private static final List<String> N64 = Arrays.asList(
            "Super Mario 64 (USA)", "Mario Kart 64 (USA)", "GoldenEye 007 (USA)",
            "Legend of Zelda, The - Ocarina of Time (USA) (Rev 2)");

    public static void main(String[] args) {
        // RClean: Perfil infantil's PIN
        String salt = KidsPin.newSalt();
        String stored = KidsPin.hash(salt, "4821");
        check(KidsPin.matches(salt, stored, "4821"), "the right PIN opens");
        check(!KidsPin.matches(salt, stored, "4822") && !KidsPin.matches(salt, stored, "48210"), "a wrong PIN doesn't");
        check(!KidsPin.matches("", stored, "4821") && !KidsPin.valid("12a4") && !KidsPin.valid("123"), "bad input");
        check(!stored.contains("4821") && !KidsPin.hash(KidsPin.newSalt(), "4821").equals(stored), "only a salted hash");
        KidsPin.Guard guard = new KidsPin.Guard();
        for (int i = 0; i < KidsPin.TRIES; i++) guard.record(1000, false);
        check(guard.waitMs(1000) == KidsPin.LOCK_MS && !guard.record(2000, true), "five wrong tries lock it");
        check(guard.waitMs(1000 + KidsPin.LOCK_MS) == 0 && guard.record(1000 + KidsPin.LOCK_MS, true), "then it opens again");
        // Consoles, by extension (a large .bin is a PlayStation disc's data)
        same(Consoles.console("Super Mario World.smc"), Consoles.SNES, "smc");
        same(Consoles.console("Mario Kart 64.Z64"), Consoles.N64, "z64, any case");
        same(Consoles.console("Sonic.bin", 1 << 20), Consoles.MD, "small bin");
        same(Consoles.console("Crash (Track 1).bin", 500L << 20), Consoles.PS1, "large bin");
        same(Consoles.console("Pokemon.gbc"), Consoles.GB, "gbc");
        same(Consoles.console("notes.txt"), null, "not a game");
        check(Consoles.isGame(Consoles.PS1, "Crash.cue") && !Consoles.isGame(Consoles.PS1, "Crash (Track 1).bin"),
                "a PlayStation .bin is the disc's data");
        same(Consoles.cleanName("Super_Mario World (U) [!].smc"), "Super Mario World", "clean name");

        // Covers: exact, No-Intro forms, then the closest title
        same(CoverMatch.bestCover("Super Mario World (U) [!]", SNES), "Super Mario World (USA)", "(U) [!]");
        same(CoverMatch.bestCover("Super Mario World", SNES), "Super Mario World (USA)", "no region");
        same(CoverMatch.bestCover("Mario World", SNES), "Super Mario World (USA)", "words of the title");
        same(CoverMatch.bestCover("DKC2", SNES), "Donkey Kong Country 2 - Diddy's Kong Quest (USA) (En,Fr) (Rev 1)", "initials");
        same(CoverMatch.bestCover("Donkey Kong Country (USA) (Rev 2)", SNES), "Donkey Kong Country (USA) (Rev 2)", "exact");
        same(CoverMatch.bestCover("zelda a link to the past", SNES), "Legend of Zelda, The - A Link to the Past (USA)", "zelda");
        same(CoverMatch.bestCover("Super Mario World (E)", SNES), "Super Mario World (Europe) (Rev 1)", "the file's region wins");
        same(CoverMatch.bestCover("Ocarina of Time", N64), "Legend of Zelda, The - Ocarina of Time (USA) (Rev 2)", "subtitle");
        same(CoverMatch.bestCover("007 GoldenEye", N64), "GoldenEye 007 (USA)", "any order");
        same(CoverMatch.bestCover("Kaizo Mario World", SNES), null, "a hack has none");

        // Two players
        check(CoverMatch.twoPlayers("Contra III - The Alien Wars"), "Contra III");
        check(CoverMatch.twoPlayers("Super Mario All-Stars + Super Mario World"), "All-Stars");
        check(CoverMatch.twoPlayers("Super Bomber Man 5"), "Super Bomber Man 5");
        check(!CoverMatch.twoPlayers("Super Mario World 2 - Yoshi's Island"), "Yoshi's Island is for one");
        check(!CoverMatch.twoPlayers("Aladdin"), "Aladdin is for one");

        // RetroArch's setup: tools/test-games.sh runs this and checks the files
        String setup = RetroSetup.retroSetup(args.length > 0 ? args[0] : "/tmp/rclean-test/retroarch.cfg");
        check(setup.contains("input_quit_gamepad_combo") && setup.endsWith("'"), "setup ends with its check");
        if (args.length > 0) System.out.println(setup);
        else System.out.println("GamesLogicTest: " + assertions + " checks passed");
    }
}
