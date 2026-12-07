#!/usr/bin/env python3
"""Generate the world the launcher's "Test this PC" runs in.

Runs the vanilla dedicated server for one Minecraft version with a fixed seed, pre-generates the
chunks around spawn, freezes time, weather and mob spawning so every run sees the same scene, and
zips the world as dist/fishbattery-pc-test-world-<version>.zip. Meant for CI (it downloads and runs
the server jar); needs Java on PATH.

Usage: make-pc-test-world.py [minecraft-version]   (default 1.21.1)
"""
import json
import os
import shutil
import subprocess
import sys
import threading
import time
import urllib.request
import zipfile
from pathlib import Path

VERSION = sys.argv[1] if len(sys.argv) > 1 else "1.21.1"
SEED = "fishbattery-pc-test"
WORLD_FOLDER = "Fishbattery PC test"
# Chunks generated around spawn. The test runs at render distance 12, so the whole view is
# generated in advance and the test measures rendering, not world generation.
RADIUS = 13

work = Path("build/pc-test-world")
dist = Path("dist")


def fetch_json(url):
    with urllib.request.urlopen(url, timeout=60) as r:
        return json.load(r)


def download_server(dest):
    manifest = fetch_json("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json")
    entry = next(v for v in manifest["versions"] if v["id"] == VERSION)
    meta = fetch_json(entry["url"])
    url = meta["downloads"]["server"]["url"]
    print(f"Downloading server {VERSION}: {url}", flush=True)
    urllib.request.urlretrieve(url, dest)


def main():
    if work.exists():
        shutil.rmtree(work)
    work.mkdir(parents=True)
    dist.mkdir(exist_ok=True)
    download_server(work / "server.jar")
    (work / "eula.txt").write_text("eula=true\n")
    (work / "server.properties").write_text(
        "\n".join(
            [
                f"level-seed={SEED}",
                "level-name=world",
                "level-type=minecraft\\:normal",
                "generate-structures=true",
                "online-mode=false",
                "difficulty=peaceful",
                "spawn-monsters=false",
                "spawn-protection=0",
                "view-distance=12",
                "simulation-distance=8",
                "max-players=1",
                "server-port=25599",
                "enable-query=false",
                "enable-rcon=false",
            ]
        )
        + "\n"
    )

    proc = subprocess.Popen(
        ["java", "-Xmx3G", "-jar", "server.jar", "nogui"],
        cwd=work,
        stdin=subprocess.PIPE,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        bufsize=1,
    )
    lines = []
    ready = threading.Event()

    def pump():
        for line in proc.stdout:
            sys.stdout.write(line)
            lines.append(line)
            if "Done (" in line and "For help" in line:
                ready.set()

    threading.Thread(target=pump, daemon=True).start()

    def send(cmd):
        print(f"> {cmd}", flush=True)
        proc.stdin.write(cmd + "\n")
        proc.stdin.flush()

    if not ready.wait(600):
        proc.kill()
        sys.exit("Server did not start")

    for cmd in [
        "gamerule doDaylightCycle false",
        "time set 6000",
        "gamerule doWeatherCycle false",
        "weather clear",
        "gamerule doMobSpawning false",
        "gamerule doFireTick false",
        "gamerule randomTickSpeed 0",
        "gamerule spawnRadius 0",
        f"gamerule spawnChunkRadius {RADIUS}",
    ]:
        send(cmd)
        time.sleep(0.5)

    # Wait for the spawn area to generate: the server log goes quiet and chunk files stop growing.
    region = work / "world" / "region"
    last_size, stable = -1, 0
    deadline = time.time() + 900
    while time.time() < deadline:
        time.sleep(10)
        size = sum(f.stat().st_size for f in region.glob("*.mca")) if region.exists() else 0
        print(f"region files: {size // 1024} KB", flush=True)
        stable = stable + 1 if size == last_size and size > 0 else 0
        last_size = size
        if stable >= 3:
            break
    else:
        proc.kill()
        sys.exit("Spawn area did not finish generating")

    # Back to the default so a laptop running the test doesn't keep 700 chunks ticking.
    send("gamerule spawnChunkRadius 2")
    send("save-all flush")
    time.sleep(5)
    send("stop")
    proc.wait(timeout=300)

    world = work / "world"
    out = dist / f"fishbattery-pc-test-world-{VERSION}.zip"
    skip = {"session.lock"}
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        for f in sorted(world.rglob("*")):
            if f.is_file() and f.name not in skip and "playerdata" not in f.parts:
                z.write(f, Path(WORLD_FOLDER) / f.relative_to(world))
    print(f"Wrote {out} ({out.stat().st_size // 1024} KB)")


if __name__ == "__main__":
    main()
