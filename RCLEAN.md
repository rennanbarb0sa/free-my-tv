# RClean TV: what this fork changes

RClean TV is a fork of Free My TV (simbasjungles/free-my-tv) for one person's Toshiba and his friends. This file
lists every place the fork touches, so an update from Free My TV can be merged file by file. CLAUDE.md is Free My
TV's own guide and still applies.

## Files of RClean's own

| File | What it is |
|---|---|
| `GamesActivity.java` | The Games screen: shelf, panels, upload page, covers, opening RetroArch (process `:games`) |
| `Consoles.java` | The consoles, their files, cores and cover repositories (plain Java) |
| `CoverMatch.java` | Which box art fits a file name; which games are for two players (plain Java) |
| `RetroSetup.java` | What is set in RetroArch before each game, as shell commands (plain Java) |
| `GameExit.java` | Back pressed twice in a game: RetroArch quits and Games comes back; time played |
| `tests/GamesLogicTest.java`, `tools/test-games.sh` | Checks of the three plain-Java files, run by `tools/check.sh` |
| `rclean.properties` | The owner's settings (Macapá, Portuguese, Games on), copied to `config.properties` by CI |
| `rclean.version` | The version people see (1.0, 1.1, …); raise it in the push that should reach the TVs |
| `.github/workflows/apk.yml` | Builds the owner's APK and friends' (`--generic`, no Games), signs both, publishes one release |
| `art/retro_games.py`, `app/res/drawable-nodpi/retro_games.png` | The Retro Games card |

## Changes inside Free My TV's files

| File | Change |
|---|---|
| `build.sh` | App id `io.rclean.tv` (`--rename-manifest-package`, classes stay in `io.freemytv`); `games` and CI's version numbers; crypto off by default |
| `AndroidManifest.xml`, `strings.xml` | The name RClean TV, authorities under `io.rclean.tv`, storage permissions, `GamesActivity` |
| `HomeMode.java` | `PKG`/`CLS` split; Toshiba (HVCL) in `DEBLOAT` and `PROTECTED` |
| `HomeApps.java` | The Games card on the shelf (`GAMES`, owner's build only); brand colours of the shelf apps |
| `HomeView.java` | Top tabs (Continuar assistindo, Em alta, Filmes, Séries); the app's colour behind the clock; Continue Watching asks for its permission again |
| `HomeActivity.java` | Clears the game mark (time played) when the home screen comes back |
| `RemoteKeys.java`, `RemoteKeyService.java`, `Prefs.java`, `SettingsActivity.java` | Toshiba is Hisense (`HVCL`); the colour keys (blue opens Games, not in live TV); the game exit |
| `Updates.java` | This repository's releases, the RClean key's certificate, each build's own asset |
| `Secrets.java`, `PhotoInbox.java`, `Photos.java`, `KeyPage.java`, `WatchArt.java` | `io.rclean.tv` names and paths; larger Continue Watching art |
| `app/assets/i18n/*.json` | "RClean TV" in Portuguese; the colour keys in every language |

## Rules this fork keeps

- Free My TV's safety rules (CLAUDE.md, "Always") are unchanged: Original and the watchdog stay the way back.
- Every release is signed with `rclean.keystore` (the GitHub secrets `RCLEAN_KEYSTORE_B64` and `RCLEAN_KEYSTORE_PASS`);
  TVs refuse an update signed by another key.
- The Games screen's texts are Portuguese only: it is in the owner's build alone. Anything friends see goes through
  `Ui.tr` and every catalogue.

- The numbering started over at 1.0 (the build after 1.38, "v30"). `Updates` compares names, so a TV on 1.38 or older
  doesn't see 1.0 or what follows: it needs one `adb install -r` of 1.0 or newer (the versionCode is higher, nothing is lost).
  From 1.0 on, TVs update by themselves. "v27", "v28" below are the old numbering.

## Fase 4 (v27): Ferramentas

- `ToolsActivity` (new, `:home`): opened from the settings screen's new *Ferramentas* row (index 8, before TV Settings).
- Parear acessório: `HomeMode.requestPair`/`pairNow`, ModeJob `PAIR`. Original, Android's pairing screen
  (`AddAccessoryActivity`, else `BLUETOOTH_SETTINGS`), then Free My TV again once the stock home screen is in front for
  10 s, or after 6 minutes.
- Backup (`Backup`): prefs `settings`, `games`, `home-ui` and the files `remote-keys.txt`, `night.txt`,
  `playtime.properties` as `rclean-backup.json`, copied by the TV's ADB to `/sdcard/RClean/` and every writable
  `/storage/XXXX-XXXX/RClean/`. The staging copy in the app's external folder is deleted at once (it holds the TMDB key).
- Modo noite (`NightMode`): `night.txt`, a layer over `HomeActivity` and `GamesActivity` only.

## Fase 4 (v28): Perfil infantil e página dos amigos

- `Kids` (kids.json: on, salt, PIN hash, apps), `KidsPin` (plain Java, tested), `PinPad`, `KidsView` (over HomeView in
  `HomeActivity` while on; Home resets it; every key goes to it but the volume), `KidsSetupActivity` (from Ferramentas).
  `RemoteKeyService` swallows the remote's app, colour, settings, apps and input keys while it's on (`Kids.blocks`);
  `SettingsActivity` and `ToolsActivity` close on resume while it's on. `HomeApps.kidsCandidates` never lists a
  settings app. kids.json goes in the backup.
- `rclean-site/`: the friends' page; `pages.yml` publishes only it, at rennanbarb0sa.github.io/rclean-tv/ (docs/ is no longer published). The repository was renamed from
  free-my-tv to rclean-tv; `Updates` accepts downloads under either name.

## 1.1

- GitHub keeps the three newest releases (`apk.yml`). A TV can't install an older one over a newer one (Android refuses
  a lower versionCode): going back means publishing the old code with a new number, or backup, Original, uninstall and install.
- Perfil infantil in `GamesActivity` (`setKids`, on every resume): no gear, no *Trocar capa* or *Apagar jogo* in a game's
  menu, and no way to the store when RetroArch is missing.
- Covers: read only when their card is drawn (every one was decoded again on each return from a game), and out of memory
  while Games is behind a game (`onStop`).
