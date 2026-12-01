# Otono v95 development journal

This journal records fixes that changed gameplay or client behavior and how they were verified. Individual activity notes include implementation details.

## v0.3.0 · Ludibrium Party Quest

**Alishar combat.** A human observer could retain control of the passive boss while crew members attacked him. A surviving Alishar now engages on crew damage, faces a party member, and uses his native magic attack, Seal and Darkness. Preserving distinct levels of the same summon skill restores the three summon thresholds at 75%, 50% and 25% HP. Focused tests cover observer packets, damage to the crew and all three summons. The final in-game LPQ audit confirmed damage and summons.

**Stage guidance.** The box-route hint now uses the numbers painted on the boxes, read from the bottom up: `133 221 333 123 111`. The boss-room banner and Violet Balloon direct the party to defeat Alishar, who is already present on entry.

**Rewards.** Alishar’s defeat opens the six-box selection. The observed Sniper Potion is included. The full historical prize pool, quantities and weights are still provisional.

## v0.2.0 · Kerning City Party Quest

### Magic Claw at point-blank range

**Bug.** The crew mage dealt damage at close range, but the observing client showed neither damage numbers nor the monster flinch. Ranged casts displayed correctly.

**Cause.** The attack packet already carried both hits. The client checked a point 50 units in front of the caster against the near edge of the monster. At close range the check skipped hit playback.

**Fix.** The Otono client DLL exempts Magic Claw from that near-edge check for valid target rectangles, so both hits follow the native playback path.

**Verified.** The in-game audit confirmed point-blank and ranged visuals. Initial Setup and Repair Setup both installed the audited DLL. A separate in-game test from the publication folder also confirmed point-blank Magic Claw displays correctly.

**Debugging lesson.** Compare the outgoing packets from working and failing casts first. If both carry the expected hits, follow the client playback path before changing server combat.

### Extra Curse Eyes and duplicate King Slime

**Bug.** Stage Four showed extra Curse Eyes, and the final stage showed a second King Slime that players could see but could not hit.

**Fix.** Preserve monsters already spawned when players enter a stage. Populate the stage only when needed.

**Verified.** The in-game retest showed no ghost Curse Eyes and one King Slime.

### Reward box selection

**Bug.** Clicking a different reward box still selected the bottom-left box.

**Fix.** Decode the chosen box from the client response and keep the first accepted choice for that player.

**Verified.** The final in-game audit confirmed reward box selection works.

### Crew movement, knockback, and coupon pickup

- **Stage One movement stall.** The bot and map lookup could disagree about which foothold owned a shared endpoint. Routing now starts from the bot's current foothold when valid.
- **Knockback through platforms.** Landing now checks for the first foothold crossed during descent. A client retest found knockback improved and bots stayed on the platform in the observed cases.
- **Coupon chase and pickup.** The crew cancels its route when the coupon disappears and avoids sending more than one bot after the same drop. The final in-game audit confirmed KPQ completion. Each movement case was not individually rechecked in that run.

See [KPQ implementation notes](KPQ.md) for activity-specific details.

## v0.2.1 · Launcher and interim progression

The launcher gained an inline guide, clearer status text, and a more compact layout. Its helper scripts moved under launcher while Otono.cmd remains the entry point.

The GM level command could leave EXP from the old level displayed on the bar. Changing the level now resets EXP and sends the new level and EXP together.

The interim advancement guide uses the native stat-grant routine for missing paths. Client checks covered first-job Thief and early Dual Blade, including 62 unspent SP at level 30 under current rules when leveled through the normal routine. Later advancement awards and quest-dependent skill unlocks still need auditing.


## v0.3.1 · Monster Book, reward rates and launcher updates

Added the read-only Monster Book with current-map IDs, name/ID search, linked native sprites, stats and one scrollable configured-drop list with item icons, the fixed meso coin and quest/map requirements. Human review accepted its presentation. The lists are server data, not a claim of official drop-table accuracy.

Added independent default-1 quest and PQ reward multipliers. Monster-kill EXP remains separate. The publication Java suite passed 88 tests; separate 7x/4x/3x monster/quest/PQ checks passed. Configuration migration preserves existing values, comments, quoted keys and encoding, and adds missing keys once.

The updater now uses one complete, checksum-verified release payload for every supported installation. It preserves saves, game archives, config and unrelated folders, backs up replaced managed files, journals file changes for recovery and installs the version marker last. It checks the actual JAR hash before reporting an installation current, allowing stale-build repair. The original online confirmation used an ambiguous PowerShell variable immediately followed by a question mark; explicit variable delimiters fix that error. The v0.3.0 transition therefore requires one launcher-file replacement, while later upgrades use the normal Check for Updates button.

Updater verification uses disposable release snapshots with real SQLite files, customized configuration and edited documentation. GitHub transport and UI are replaced for reproducible future-version tests; real path validation, manifests, hashes, installation and backups remain active. Client gameplay remains unchanged by the updater work.
