#!/usr/bin/env bash
# RClean: the Games screen's plain logic (Consoles, CoverMatch, RetroSetup), then RetroArch's setup commands run on
# this computer against an empty folder and an existing config, and the files they leave.
set -euo pipefail
cd "$(dirname "$0")/.."
out=out/games-tests
rm -rf "$out" && mkdir -p "$out"
"${JAVA_HOME:+$JAVA_HOME/bin/}javac" -encoding UTF-8 -d "$out/classes" app/src/io/freemytv/Consoles.java \
  app/src/io/freemytv/CoverMatch.java app/src/io/freemytv/RetroSetup.java app/src/io/freemytv/KidsPin.java tests/GamesLogicTest.java
java_run() { "${JAVA_HOME:+$JAVA_HOME/bin/}java" -cp "$out/classes" io.freemytv.GamesLogicTest "$@"; }
java_run

ra="$out/Retro Arch/files"   # a space in the path, as RetroArch's own core folders have
mkdir -p "$ra"
printf 'video_driver = "gl"\ninput_quit_gamepad_combo = "0"\nfps_show = "false"\n' > "$ra/retroarch.cfg"
cmd="$(java_run "$PWD/$ra/retroarch.cfg")"
[ "$(sh -c "$cmd")" = "1" ] || { echo "setup didn't report success" >&2; exit 1; }
[ "$(sh -c "$cmd")" = "1" ] || { echo "setup run twice didn't report success" >&2; exit 1; }
cfg="$ra/retroarch.cfg"
grep -qx 'video_driver = "gl"' "$cfg" || { echo "other lines must stay" >&2; exit 1; }
[ "$(grep -c '^input_quit_gamepad_combo = ' "$cfg")" = 1 ] || { echo "a key must appear once" >&2; exit 1; }
grep -qx 'input_quit_gamepad_combo = "4"' "$cfg" || { echo "quit combo not set" >&2; exit 1; }
grep -qx 'fps_show = "true"' "$cfg" || { echo "frame counter not turned on the first time" >&2; exit 1; }
sed -i.bak 's/^fps_show = "true"/fps_show = "false"/' "$cfg" && sh -c "$cmd" >/dev/null
grep -qx 'fps_show = "false"' "$cfg" || { echo "the frame counter, turned off, must stay off" >&2; exit 1; }
grep -qx 'mupen64plus-43screensize = "640x480"' "$ra/rclean-core-options.cfg" || { echo "N64 options missing" >&2; exit 1; }
grep -qx 'input_player1_analog_dpad_mode = "1"' "$ra/remaps/Genesis Plus GX/Genesis Plus GX.rmp" \
  || { echo "stick remap missing" >&2; exit 1; }
echo "RetroSetup: commands checked"
