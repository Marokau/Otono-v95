package kinoko.script.quest;

import kinoko.script.common.Script;
import kinoko.script.common.ScriptError;
import kinoko.script.common.ScriptHandler;
import kinoko.script.common.ScriptManager;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.job.Job;

import java.util.List;
import java.util.Map;

/** Dual Blade-only third-job story. Uses installed v95 maps; dialogue and quiz are provisional. */
public final class DualBladeThirdQuest extends ScriptHandler {
    // Otono-only QuestInfoEx record; the installed third-job NPCs have no matching Dual Blade quest.
    private static final int PROGRESS = 27697, RECOGNITION = 2374;
    private static final int AREC = 2020011, DARK_LORD = 1052001, DOOR = 1061009, EXIT = 1061010, STONE = 2030006;
    private static final int RESIDENCE = 211000001, HIDEOUT = 103000003, ALTAR = 105030500;
    private static final int PASSAGE = 108010400, ARENA = 910540400, HOLY_GROUND = 211040401, CLONE = 9001003;
    private static final int CHARM = 4031059, STRENGTH = 4031057, WISDOM = 4031058, CRYSTAL = 4005004;
    private static final String TRIAL = "otono_dual_third_trial", SEEN_CLONE = "otono_dual_third_clone";
    private static final String PLACEHOLDER = "#d[Placeholder dialogue: not yet verified against v95]#k\r\n\r\n";

    static boolean eligible(ScriptManager sm) {
        return DualBladeQuest.isDualBlade(sm) && sm.getJob() == Job.BLADE_SPECIALIST.getJobId()
                && sm.getLevel() >= 70 && sm.hasQuestCompleted(RECOGNITION);
    }

    @Script("thief3")
    public static void arec(ScriptManager sm) {
        if (!eligible(sm) || sm.getSpeakerId() != AREC || sm.getFieldId() != RESIDENCE) return;
        switch (sm.getQRValue(PROGRESS)) {
            case "" -> {
                if (sm.askYesNo(PLACEHOLDER + "Ready for your third advancement? Visit the Dark Lord in Kerning City.")) {
                    sm.setQRValue(PROGRESS, "referred");
                }
            }
            case "strength" -> {
                if (sm.removeItem(STRENGTH, 1)) {
                    sm.setQRValue(PROGRESS, "quiz");
                    sm.sayOk(PLACEHOLDER + "Take a Dark Crystal to the Holy Stone in Sharp Cliff I.");
                }
            }
            case "wisdom" -> {
                if (sm.removeItem(WISDOM, 1)) {
                    sm.setJob(Job.BLADE_LORD);
                    sm.setQRValue(PROGRESS, "complete");
                    sm.sayOk(PLACEHOLDER + "You passed the test and earned your third advancement.");
                }
            }
            case "quiz" -> sm.sayOk(PLACEHOLDER + "Bring back the Necklace of Wisdom from the Holy Stone.");
            default -> sm.sayOk(PLACEHOLDER + "Finish the Dark Lord's trial and bring me the Necklace of Strength.");
        }
    }

    static void darkLord(ScriptManager sm) {
        if (!eligible(sm) || sm.getSpeakerId() != DARK_LORD || sm.getFieldId() != HIDEOUT) return;
        switch (sm.getQRValue(PROGRESS)) {
            case "referred" -> {
                if (!sm.askYesNo(PLACEHOLDER + "Find the Door of Dimension at the Forbidden Altar. Defeat my clone and bring back its Black Charm.")) return;
                sm.setQRValue(PROGRESS, "challenge");
            }
            case "challenge" -> sm.sayOk(PLACEHOLDER + "Use the Door of Dimension at the Forbidden Altar to face my clone.");
            case "charm" -> {
                if (!sm.canAddItem(STRENGTH, 1)) {
                    sm.sayOk(PLACEHOLDER + "Make room in your Etc inventory first.");
                    return;
                }
                if (!sm.removeItem(CHARM, 1)) return;
                if (!sm.addItem(STRENGTH, 1)) throw new ScriptError("Could not grant the Necklace of Strength");
                sm.setQRValue(PROGRESS, "strength");
                sm.sayOk(PLACEHOLDER + "Take the Necklace of Strength to Arec.");
            }
            default -> sm.sayOk(PLACEHOLDER + "Speak to Arec in El Nath for your next step.");
        }
    }

    @Script("crack")
    public static void door(ScriptManager sm) {
        if (!eligible(sm) || sm.getSpeakerId() != DOOR || sm.getFieldId() != ALTAR
                || !sm.getQRValue(PROGRESS).equals("challenge")) return;
        if (!sm.askYesNo(PLACEHOLDER + "Enter the Dark Lord's trial?")) return;
        sm.warpInstance(List.of(PASSAGE, ARENA), "st00", ALTAR, 10 * 60, Map.of(TRIAL, "1"));
    }

    @Script("third4_portal")
    public static void passage(ScriptManager sm) {
        if (!eligible(sm) || sm.getFieldId() != PASSAGE || !sm.getQRValue(PROGRESS).equals("challenge")
                || !(sm.getField().getFieldStorage() instanceof InstanceFieldStorage storage)
                || storage.getInstance().getVariable(TRIAL).isEmpty()) return;
        var arena = storage.getFieldById(ARENA).orElseThrow();
        if (arena.getMobPool().getBy(m -> m.getTemplateId() == CLONE && m.getHp() > 0).isEmpty()) {
            throw new ScriptError("The Dark Lord's Clone did not spawn");
        }
        storage.getInstance().setVariable(SEEN_CLONE, "1");
        sm.warp(ARENA, "st00");
    }

    @Script("3jobExit")
    public static void exit(ScriptManager sm) {
        if (!eligible(sm) || sm.getSpeakerId() != EXIT || sm.getFieldId() != ARENA
                || !(sm.getField().getFieldStorage() instanceof InstanceFieldStorage storage)
                || storage.getInstance().getVariable(SEEN_CLONE).isEmpty()) return;
        if (sm.getField().getMobPool().getBy(m -> m.getTemplateId() == CLONE && m.getHp() > 0).isPresent()) {
            sm.sayOk(PLACEHOLDER + "The clone is still alive.");
            return;
        }
        if (!sm.hasItem(CHARM)) {
            sm.sayOk(PLACEHOLDER + "Pick up the Black Charm before leaving.");
            return;
        }
        sm.setQRValue(PROGRESS, "charm");
        sm.warp(ALTAR);
    }

    @Script("holyStone")
    public static void holyStone(ScriptManager sm) {
        if (!eligible(sm) || sm.getSpeakerId() != STONE || sm.getFieldId() != HOLY_GROUND
                || !sm.getQRValue(PROGRESS).equals("quiz")) return;
        if (!sm.canAddItem(WISDOM, 1)) {
            sm.sayOk(PLACEHOLDER + "Make room in your Etc inventory first.");
            return;
        }
        if (!sm.hasItem(CRYSTAL)) {
            sm.sayOk(PLACEHOLDER + "Bring one refined Dark Crystal for each attempt.");
            return;
        }
        if (!sm.askYesNo(PLACEHOLDER + "Offer one Dark Crystal to attempt five questions?") || !sm.removeItem(CRYSTAL, 1)) return;
        if (!correct(sm, "Where did you meet Arec?", "Kerning City", "El Nath", "Ludibrium", 1)
                || !correct(sm, "Where did you enter the clone's trial?", "Forbidden Altar", "Henesys Park", "Orbis Tower", 0)
                || !correct(sm, "What did the clone drop?", "Dark Crystal", "Mirror of Insight", "Black Charm", 2)
                || !correct(sm, "Who sent you to find the clone?", "Ryden", "Dark Lord", "Lady Syl", 1)
                || !correct(sm, "What did you give Arec after the clone trial?", "Necklace of Strength", "Katara", "Necklace of Wisdom", 0)) {
            sm.sayOk(PLACEHOLDER + "The answer was incorrect. Bring another Dark Crystal to retry.");
            return;
        }
        if (!sm.addItem(WISDOM, 1)) throw new ScriptError("Could not grant the Necklace of Wisdom");
        sm.setQRValue(PROGRESS, "wisdom");
        sm.sayOk(PLACEHOLDER + "Take the Necklace of Wisdom back to Arec.");
    }

    private static boolean correct(ScriptManager sm, String question, String a, String b, String c, int answer) {
        return sm.askMenu(PLACEHOLDER + question, Map.of(0, a, 1, b, 2, c)) == answer;
    }
}