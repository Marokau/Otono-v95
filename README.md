# Otono v95

Otono is my personal MapleStory v95 server. I started it to explore this era of MapleStory at my own pace and to get as close as I can to how GMS v95 played at the time, early 2011.

Eight Party Quests and the normal Zakum battle are playable with dedicated bot crews. Open `@wherelevel` and choose **Party Quests**, then talk to the entrance NPC. The **BotPQ Menu** is below the regular options. Mycelium overworld bots are experimental.

You can check out [Otono v83](https://github.com/Marokau/Otono-v83) for an example of the finished party quest experience.

## What Otono adds

- **Windows launcher** checks what you need, walks you through first-time setup, and enables **Start Game** once the server is ready.
- **All In One Shop** opens with `@aio` or `@aioshop` and lets you search for equipment and supplies.
- **In-game command guide** opens with `@help`. Select a command to see how to type it and what it does.
- **Adjustable EXP** is available through **Config** in the launcher. Restart the server after editing the settings, then use `@rates` in game to check the monster EXP multiplier.

## Fresh install on Windows

1. From the [latest release](https://github.com/Marokau/Otono-v95/releases/latest), download the **Fresh Install ZIP** and extract it to a new folder. Use the named release asset, not GitHub’s automatic **Source code (zip)**.
2. Open **Otono.cmd**. The launcher shows what you still need before you can play.
3. Install a **Java 21 JDK** and reopen the launcher if it was already open.
4. Install the compatible **GMS v95 game files** into the project's **game** folder. The launcher also recognizes **game/MapleStory** if the installer creates it. (Go to archive.org > search for GMS Setup > Scroll down and download v95.)
5. Click **Initial Setup**. It prepares the server and installs the included Kinoko launcher files. The first setup needs internet access.
6. Click **Start Server**, wait until **Start Game** is available, then click it. SQLite sets itself up when the server starts.
7. At login, pick a username and password. The first attempt registers the account and may show an account-not-registered message. Dismiss it and log in again with the same credentials.

On later visits, open **Otono.cmd** and use **Start Server** and **Start Game**.

## Layout

| Folder | Purpose |
| --- | --- |
| `server/` | Java server source, Maven wrapper, data definitions, generated build output and local SQLite database |
| `client/` | Kinoko launcher/DLL source, pinned native dependencies, and the bundled Kinoko launcher and Otono-patched DLL in bin/ |
| `game/` | Install location for your game files. The folder includes setup instructions, and installed files stay local. |
| `docs/` | Setup provenance and Otono documentation |
| `launcher/` | Small Windows launcher source and locally generated executable (bin is ignored) |

## Development notes

The [development journal](docs/DEVELOPMENT-JOURNAL.md) records gameplay and client fixes and how they were verified.

## Foundation

- [iw2d/Kinoko server](https://github.com/iw2d/kinoko)
- [iw2d/Kinoko client](https://github.com/iw2d/kinoko_client)

Upstream notices and native dependency licenses remain with their source. This repository starts its own Git history at the clean setup checkpoint.


## Monster Book and EXP settings

Use `@monsterbook` to identify nearby monster types, search names or IDs, and inspect sprites, stats and server-configured drops. `QUEST_EXP_RATE` and `PQ_EXP_RATE` independently adjust quest and PQ reward EXP and default to 1. See [the Monster Book guide](docs/MONSTERBOOK.md).


## Updating an existing install

If you have v0.3.1 or later:

1. Close the game and server.
2. Open **Otono.cmd**, click **Check for Updates**, and confirm.
3. Reopen **Otono.cmd** when the update finishes.

The launcher downloads and verifies the update for you. It keeps your saved characters, config, and MapleStory files. If it finds your installed client, it updates the bundled Kinoko files automatically. **Repair Setup** is only for missing client files.

If your launcher cannot update, use the [fresh install steps above](#fresh-install-on-windows) in a separate folder. Keep your old installation if you want to retain its saves. There is no separate launcher patch.
