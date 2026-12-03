# Fishbattery Cape Bridge Mod

Standalone repo scaffold for the launcher cape bridge mod.

## Targets
- Fabric and Quilt
- Minecraft versions: 1.21.11 down to 1.16 (matrix in `config/release-matrix.json`)

## Build one target
```powershell
./gradlew.bat clean build -Ptarget=mc1211 -Ploader=fabric
./gradlew.bat clean build -Ptarget=mc1211 -Ploader=quilt
```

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
  on 1.20 and newer); older targets that fail are listed in the release notes.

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
