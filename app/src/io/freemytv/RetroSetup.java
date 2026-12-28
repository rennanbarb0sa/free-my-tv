package io.freemytv;

import java.util.Arrays;

/**
 * RClean: what RClean sets in RetroArch before each game, as the shell commands the TV's ADB runs. Plain Java, no
 * Android, so tools/test-games.sh runs the commands on a computer and checks the files they leave.
 */
final class RetroSetup {
    private RetroSetup() {}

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
     * Nintendo 64 (Mupen64Plus-Next) at twice the console's resolution and without the effects that cost the most, with
     * frames repeated when the TV can't keep up: Super Mario 64 runs smoothly on a 32-bit TV CPU that way.
     */
    static final String[][] N64_OPTIONS = {
        {"mupen64plus-cpucore", "dynamic_recompiler"},
        {"mupen64plus-43screensize", "640x480"},   // twice the console's: 60 fps on the Toshiba (960x720 was slow)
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
}
