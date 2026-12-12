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

## v0.4.0: What the party-quest audits taught us

This release began as a quest-by-quest sign-off and turned into a check of the systems the quests share. A crew could clear a room and still feel wrong: a hit had no swing, a buff was learned but never cast, or a room finished without telling the player what happened. Finishing a run became the baseline, not the only test.

### First, make the early quests reliable

- **Henesys (HPQ):** Verified the Moon Bunny defense, ten-cake handoff, and bonus Pig Town map. Objective drops must survive the run instead of using ordinary loot cleanup. Normal NPC dialogue stays first, with BotPQ at the bottom. The level-20 crew does not need invented party buffs just to match higher-level quests.
- **Kerning (KPQ):** Early traces swung between no Earthquake and the boss chasing the player to spam it. The standalone boss test separated native movement and attack selection from the rest of the quest. The accepted run used Earthquake with spacing after the player joined combat. Also checked normal reward choice and King Slime loot. Keep a boss-only test for diagnosis, then rerun the real quest without it before calling the fix done.
- **Ludibrium (LPQ):** The crew once stood at the entrance even though it could still announce the Ratz objective. The full retest checked that it actually started moving and worked through the stages, used its available buffs, and exited when the party disbanded. Reward announcements should only claim the item the player actually received. Alishar's short-distance walk still looks awkward at times; do not confuse that known visual issue with a stalled fight.

### Then, make the crew feel like a party

- **Shared builds and buffs:** High-level bots could be assigned plausible gear but spend the run using first-job attacks. Build from the actual level, advancement, learned skills, and legal equipment; then verify which attacks and buffs the bot chooses. Check self-boosters and party buffs in the lobby where appropriate, and cancel a party buff once to test that it returns when eligible. The PPQ retest confirmed reapplication. Preserve encounter-specific timing, such as the Zakum crew buffing in the altar. A shared exit path should send the player out immediately on disband; test it in an actual quest, not just in the lobby.
- **Ellin Forest (EPQ):** Added stage feedback, restored the lobby flow, addressed the Outer Forest exit, and checked the diluted-poison objective and the Poison Golem run. The crew's level-appropriate builds and buffs were confirmed in play. Use native v95 assets where available, then period references for behavior and v83 for design intent. The accepted banners fit the available v95 assets; they are not proof of exact period artwork. The interim earring reward follows the pre-Big Bang reference rather than a claim about every v95 detail.
- **Orbis (OPQ):** Corrected guidance so the player can identify the room and the statue piece in chat. A crew should finish the objective it started, including collecting a legitimate piece or the Grass of Life, before following a player who leaves early. It must never receive the objective for skipping the room. Hint at the optional jail before the Garden, while there is still time to visit; keep it optional. Lobby buffs and the Wonky blessing were exercised. Lobby traps still do not affect bots, and Papa Pixie can stutter when hit.
- **Orbis visual debugging:** Mage and Pirate hits broke clouds and jail boxes but did not reliably show a swing. Recreate the action with a spare human character on the same client, using the same weapon and target. Match the normal attack to the target reaction, compare the decoded action and speed, and change only what the bot sends for that visual. The observed staff and knuckle swings gave a working reference. Verify the observer sees the swing and the object still behaves correctly. A server log or a broken box alone cannot prove that an animation rendered.

### Carry the same checks into the longer quests

- **Herb Town Pirate PQ (PPQ):** The level-75 crew needed appropriate attack choices and area damage, stage plans, clear feedback, and usable self and party buffs. Wave transitions left untargetable sprites visibly walking. Preserve already-initialized monsters and their identities rather than clearing and repopulating them during a transition. The in-game retest confirmed the old-wave sprites no longer stuck around. Separately verify the player's reward and the old sprites, rather than treating the appearance of the next wave as proof both worked.
- **Ludibrium Maze (LMPQ):** Restored Rolly's presentation with the BotPQ menu separated from the normal dialogue. The crew uses a Tauros rush with portal directions and ticket turn-in, not a sweep of every room. The observed 32 tickets gave 1,600 EXP at 1x. Do not treat private-server coupon counts as official rules.
- **Magatia (MPQ):** Gave both Romeo and Juliet routes clearer NPC menus, banners, and bot guidance. In Lab Unit 101 the bot shares the route after reaching the top. A missed jump must not lock earlier correct portals; test falling back to the bottom, not just going straight up. For audio, distinguish a muted recording from silence in the game, and a silent mob variant from a missing remote skill sound. Human casts gave a comparison for Avenger and Shining Ray. A stock client can still miss some cues, and the Dark Tunnel mask does not fully cover widescreen.
- **Zakum:** The actual-client audit covered the arms, knockback, poison, curse, dispel, crew survival, and loot. The final check confirmed Weapon Cancel and Magic Cancel no longer overlap on the normal bodies. Test that rule across all body forms, not just the first. The final loot table includes the period reference items plus retained progression drops; historical drop rates were not established. Bots can be stunned without drawing the stars, and summon audio was not fully verified.

### What to keep for the next encounter

Write the expected encounter and stage transitions from the v95 data first. Use the v83 script and journal to recover the intended behavior, and period references to resolve disagreements; do not transplant an older implementation just because it worked. Record the smallest failing case, keep separate server and human-client evidence, and finish with one normal run. A short gameplay replay paired with a server trace can save a full rerun, but the capture tools, logs, and local configs stay out of the release.

The PvE audit does not certify the whole project. Mycelium's Maple Island routes, training, shopping, and recovery are experimental; bots can still stall. Other changed areas include early class progression and Dojo/Pyramid groundwork, not newly signed-off activities. The packaged Zakum and isolated Ellin checks passed; a broader test run reported an Ellin SP discrepancy and did not finish. The launcher was tested separately: a disposable v0.3.1 install received the exact new DLL through Check for Updates without Repair Setup, preserving saves, config and game data.
