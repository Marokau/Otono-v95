# Monster Book and reward EXP settings

## Monster lookup

Run `@monsterbook`, or select it in `@help`.

- **Monsters in this map** lists the distinct living monster template IDs currently present, with names and levels. It is a snapshot when the list opens; return to the main menu and reopen it to refresh.
- **Search** accepts a partial name, case-insensitively, or an exact numeric monster template ID. Same-name variants remain separate entries. Lists have eight entries per page.
- **Details** show a static sprite when a stand/move/fly frame is available, the template ID, level, boss flag, HP/MP, attack, accuracy/avoidability and base/current-rate EXP. The EXP figure is a reference before party, level and other combat adjustments.
- **Server-configured drops** uses one scrollable page with item icons, quantities, base chances, required active quest IDs/names and map restrictions. This is not a verified official drop list. Rate multipliers and runtime eligibility checks are not included in the displayed base probability.
- Previews follow native linked monster artwork with a cycle limit. A missing sprite does not prevent reading stats or drops. No WZ archives, saved characters or reward tables are modified by this menu.

This is an NPC dialogue catalogue, not a restoration of the original Monster Book collection/card UI. Native client layout, sprite placement and scrolling require an in-game audit.

## Independent EXP settings

All multipliers default to `1` and require a server restart after configuration changes.

| Setting | Applies to |
| --- | --- |
| `EXP_RATE` | Monster-kill EXP, including monsters defeated inside PQs; existing party calculations still apply. |
| `QUEST_EXP_RATE` | WZ quest action EXP and existing explicit quest/tutorial script EXP awards. |
| `PQ_EXP_RATE` | Implemented HPQ/KPQ/LPQ scripted stage and completion EXP, including KPQ reward-screen EXP. |

Multipliers do not stack across these categories. Each scales the existing base award once, with saturation instead of integer overflow. They do not invent missing rewards, validate historical base EXP, change item/meso rewards or complete unfinished quests. `@rates` reports all three EXP multipliers. Existing quest dialogue may still describe the base reward, while the actual EXP award notification uses the scaled amount.

For future scripts, wrap their raw quest or PQ EXP with the corresponding `ServerConfig.applyQuestExpRate` or `applyPqExpRate` helper at the award source. `ScriptManager.addExp` remains a raw award method: do not scale an already-scaled value again. Generic WZ quest actions apply the quest multiplier themselves.

## Verification

Native-data tests cover ID/name search, linked sprite paths, quest/map drop restrictions, and main/search/detail/drop/back navigation without write operations. A real user fixture verifies quest and scripted reward grants; a separate test process with monster/quest/PQ multipliers 7/4/3 verifies independent settings. Publication build and updater checks are recorded in the development journal.

Human audit: open the current-map list, inspect a monster sprite and ID, search for a same-name variant, scroll through its drops and return through each menu. Optional rate testing should use a known small quest/PQ award and restore multipliers to 1 afterward.
