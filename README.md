# BuildFFA

BuildFFA Skript and the **SkriptSync** Paper plugin for syncing scripts directly from GitHub.

## Contents

- `scripts/buildffa.sk` — BuildFFA gamemode Skript:
  - Designed for a flat world (`Y = -60`) with a build height cap at `Y > 0`
  - `/setffaspawn` and `/setspawnarea <x> <y> <z>` (defaults to `5x5x5`, centered on X/Z, Y from `-1` to `<y>`)
  - Spawn area protection against PvP, placing, and breaking
  - `/kit` to refresh kit while at spawn
  - Automatic kit on join and respawn: unbreakable iron armor, unbreakable iron sword, unbreakable shears (Efficiency II), and an infinite stack of 64 random-colour wool (auto-refills on place in main hand or offhand)
  - Only wool can be broken (drops cancelled), death drops cleared, attacker healed on kill, no item dropping, no hunger loss
- `plugin/` — **SkriptSync** Paper plugin (Java 21, `api-version: '1.21'`, compatible with Paper 26.3):
  - `/syncffa` (op) — Asynchronously downloads configured files from `raw.githubusercontent.com` (with cache-busting) and runs `post-sync-commands` on the main thread
  - `/syncffa reload` (op) — Reloads `config.yml`

## Installation

1. Download `SkriptSync.jar` from the [Releases](https://github.com/InsanityStudio/buildffa/releases) page and place it in your server's `plugins/` folder.
2. Start or restart your Paper server to generate `plugins/SkriptSync/config.yml`.
3. Run `/syncffa` in-game or from console to pull `scripts/buildffa.sk` and run `sk reload buildffa`.

## Building SkriptSync from Source

```bash
cd plugin
mvn clean package
```

The compiled JAR is output to `plugin/target/SkriptSync.jar`.
