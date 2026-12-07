# Fishbattery Cape Bridge Mod

Standalone repo scaffold for the launcher cape bridge mod.

## Targets
- Fabric and Quilt (this folder's build)
- NeoForge 1.20.5 and newer, and Forge 1.17.1 to 1.20.1 (the build in `forge/`, from the same
  sources). Which versions get a NeoForge or Forge jar is set by `"neoforge"` and `"forge"` in
  `config/release-matrix.json`; the loader version is the newest for that Minecraft version.
- Minecraft versions: 26.3 down to 1.16 (matrix in `config/release-matrix.json`); the launcher
  installs the bridge on every Fabric or Quilt version it finds a jar for
- Any Fabric or Quilt loader version that runs the Minecraft version (the jar asks for no minimum)

## Build one target
```powershell
./gradlew.bat clean build -Ptarget=mc1211 -Ploader=fabric
./gradlew.bat clean build -Ptarget=mc1211 -Ploader=quilt
```

NeoForge and Forge:
```powershell
./gradlew.bat -p forge clean build -Ptarget=mc12111 -Ploader=neoforge
./gradlew.bat -p forge clean build -Ptarget=mc1201 -Ploader=forge
```
The jar is in `forge/build/dist/`.

## Build all targets (local)
```powershell
./scripts/build-matrix.ps1
```

## Release automation
GitHub Actions workflow: `.github/workflows/release.yml`
- Run it by hand (Actions → Release → Run workflow) after bumping `mod_version` in `gradle.properties`.
- Builds every MC + loader target in `config/release-matrix.json`.
- Publishes **one** release, `v<mod_version>`, with every jar, and marks it as the latest release.
  The launcher reads the latest release and picks the jar for the instance's Minecraft version and
  loader, so all jars have to be in that one release.
- It refuses to publish if a Minecraft 1.20+ jar failed to build (the launcher installs the bridge
  on every version with a jar, and needs 1.20 and newer); older targets that fail are listed in the
  release notes and the launcher skips them.

## Notes
- Source currently uses modern client skin APIs from the existing bridge implementation.
- If specific older targets fail due upstream mapping/runtime API differences, pin/add compatibility source in future commits.

## Shared capes
Other Fishbattery players' launcher capes are shown in-game (on by default; players can turn
sharing of their own cape off in the launcher).

- The launcher passes the API base as `-Dfishbattery.capeApi.base=https://api.fishbattery.app`.
  Without it the mod only shows your own cape, exactly as before.
- Players in the tab list are looked up in batches of up to 100 via the public
  `GET /v1/capes/players?uuids=...` endpoint, on a background thread. Answers are cached
  (10 minutes for a cape, 5 minutes for "no cape", 1 minute after an error) and nothing blocks a
  frame: a player shows their normal cape until the lookup finishes.
- Only Mojang (version 4) UUIDs are looked up, so offline-mode players and NPCs cost nothing.
- Cape images must be HTTPS (plain HTTP is allowed only for `localhost`), at most 1 MB, and are
  downloaded once per cape, not once per player.
- `-Dfishbattery.sharedCapes.enabled=false` turns other players' capes off.

## FPS recording
The launcher's Performance tab and FPS estimates use frame rates recorded by this mod.

- The launcher turns it on with `-Dfishbattery.fps.out=<file>`; without it nothing is recorded.
- A frame counts only while a world is loaded, no menu is open, the game window is in front and
  the player has moved or looked around in the last 20 seconds.
- The summary (average FPS, 1% and 0.1% lows from a 0.1 ms frame-time histogram, peak memory,
  window size, graphics card name) is written to that file every 30 seconds and when the game
  closes. The mod sends nothing anywhere; the launcher decides what to do with the file.
- `-Dfishbattery.pcTest=1` runs the launcher's "Test this PC" instead: once the world has loaded and
  a 15-second warm-up has passed, the view turns a full circle over 60 seconds of counted frames,
  the result is written and the game closes.
- The world for that test is built by `scripts/make-pc-test-world.py` (vanilla 1.21.1 server, fixed
  seed, frozen time and weather, no mob spawning, spawn area pre-generated) and attached to each
  release as `fishbattery-pc-test-world-1.21.1.zip`.
