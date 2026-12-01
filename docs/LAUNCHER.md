# Otono launcher

Open `Otono.cmd` at the project root. Install a compatible game in `game` or `game/MapleStory`, then use Initial Setup. The launcher checks Java, game assets and bundled client files, builds the server when needed, and waits for login/channel readiness before enabling Start Game. SQLite initializes when the server starts.

## Updating

For the first upgrade from v0.3.0, extract Otono-v95-Launcher-Update.zip into the project root, replacing its two launcher files. Then use Check for Updates. Fresh v0.3.1 installs already have the corrected updater.

Later releases use the same Check for Updates button and one complete release payload. The launcher reads GitHub's latest stable release, verifies GitHub's SHA-256 asset digests, asks for confirmation and installs the payload. Close the game and server before updating. Reopen the launcher when done.

Saves, game archives, config and unrelated folders are excluded. Existing project files are backed up under launcher/bin/backups before replacement. Only historical project-owned obsolete files are removed. An interrupted install is recovered through Check for Updates before playing. A stale/missing JAR can be repaired even when the release marker is current.

Startup adds missing QUEST_EXP_RATE and PQ_EXP_RATE settings at 1 without replacing existing values, comments or encoding. Stop the server and restart after changing configuration.

## Release packaging

After reviewing and tagging a release, run `python launcher/packaging/build-update.py vX.Y.Z <output-folder>` from the repository. This builds the JAR from the reviewed tag and creates Otono-v95-Update.zip, Otono-v95-Update.json and Otono-v95-Launcher-Update.zip. Attach all three before marking the release latest. No per-starting-version patch ZIPs are needed.

Use `--candidate` only for a local working-tree build before publication. `python launcher/packaging/test-universal-update.py <output-folder>` exercises the transition, later updates and preservation on disposable snapshots. Distinguish these controlled transport/UI tests from the actual GitHub online regression in test-online-update.py.
