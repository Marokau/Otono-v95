# Included Kinoko launcher binaries

The bundled Kinoko.exe launcher comes from iw2d/kinoko_client v95.1.7. Kinoko.dll is built from the local client source with the cumulative Otono changes listed below. SHA256SUMS.txt records both bundled files.

Initial Setup and Repair Setup install these files beside MapleStory.exe. Install the compatible game files separately.

## Otono client DLL change log

Dates below record human verification in the GMS v95 development client. Each build bundles the earlier entries. The [checksum manifest](SHA256SUMS.txt) identifies the bundled binaries.

| Verified | Change | Client evidence |
| --- | --- | --- |
| 2026-11-23 | NPC dialogue readability. Regular and bold body text use black (`#000000`) in place of gray (`#555555`). The color is part of the DLL build. | Before-and-after screenshots of Lakelis show darker paragraphs and bold labels, with the red King Slime text and blue reward hint still visible. See `DarkenDialogText` in the [client helper](../src/helper.cpp). |
| 2026-11-19 | Remote Magic Claw playback. The skill can display both hits when the caster stands close to the target. | The KPQ human audit confirmed visible casts at point-blank and normal casting distance. See `FixRemoteMagicClawPlayback` in the [client helper](../src/helper.cpp) and the [development journal](../../docs/DEVELOPMENT-JOURNAL.md#remote-magic-claw-playback). |
