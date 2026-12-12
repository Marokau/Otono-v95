package kinoko.script.quest;

import kinoko.packet.user.UserLocal;
import kinoko.provider.QuestProvider;
import kinoko.script.common.Script;
import kinoko.script.common.ScriptHandler;
import kinoko.script.common.ScriptManager;
import kinoko.world.job.Job;

import java.util.List;
import java.util.Map;

import static kinoko.provider.quest.AranSecondJobGate.*;

public final class AranSecondJob extends ScriptHandler {
    // The WZ names these scripts but contains no server effects or historical dialogue.
    @Script("q21200s")
    public static void rightfulOwnerStart(ScriptManager sm) {
        if (!canStart(sm.getUser(), RIGHTFUL_OWNER) || sm.hasQuestStarted(RIGHTFUL_OWNER)) return;
        if (sm.askAccept("Maha may be able to tell you more about the polearm's rightful owner. Will you speak with him in Rien?") &&
                canStart(sm.getUser(), RIGHTFUL_OWNER) && !sm.hasQuestStarted(RIGHTFUL_OWNER)) {
            sm.forceStartQuest(RIGHTFUL_OWNER);
        }
    }

    @Script("q21200e")
    public static void rightfulOwnerEnd(ScriptManager sm) {
        if (!canComplete(sm.getUser(), RIGHTFUL_OWNER) || !allowsNpc(sm.getUser(), RIGHTFUL_OWNER, MAHA, false)) return;
        sm.forceCompleteQuest(RIGHTFUL_OWNER);
        sm.sayOk("The Mirror of Desire holds a memory of your polearm. Ask Lilin where to find it.");
        playMemory(sm, 914090200);
    }

    @Script("rienCaveEnter")
    public static void caveEntrance(ScriptManager sm) {
        if (!atPortal(sm, FOREST, "in00")) return;
        if (!mayEnterCave(sm.getUser())) {
            sm.message("Speak to Lilin about the Mirror of Desire before entering.");
            return;
        }
        sm.playPortalSE();
        sm.warp(MIRROR, "out00");
    }

    @Script("mirrorCave")
    public static void mirrorCave(ScriptManager sm) {
        if (mayEnterCave(sm.getUser()) && !sm.hasQuestCompleted(ULTIMATE_WEAPON)) {
            sm.message("Enter the mirror to revisit the blacksmith.");
        }
    }

    @Script("enterMCave")
    public static void mirrorEntrance(ScriptManager sm) {
        if (!atPortal(sm, MIRROR, "in00") || !mayEnterCave(sm.getUser())) return;
        if (sm.hasQuestCompleted(ULTIMATE_WEAPON)) {
            sm.message("Your trial is complete. Return to Maha in Rien.");
            return;
        }
        sm.playPortalSE();
        // Native pair with one private copy per participant; these WZ variants have the same layout.
        sm.warpInstance(List.of(SHOP, OUTSIDE), "out00", MIRROR, 900, Map.of(TRIAL, "1"));
        // WZ q21202 requires this info record while q21201 remains in progress.
        sm.setQRValue(MIRROR_INFO, "0");
    }

    @Script("moveNext")
    public static void blacksmithToBears(ScriptManager sm) {
        if (!atPortal(sm, SHOP, "west00") || !isTrial(sm.getUser()) ||
                !mayEnterCave(sm.getUser()) || !sm.hasQuestStarted(ULTIMATE_WEAPON)) return;
        sm.playPortalSE();
        sm.warp(OUTSIDE, "east00");
    }

    @Script("moveBefore")
    public static void bearsToBlacksmith(ScriptManager sm) {
        if (!atPortal(sm, OUTSIDE, "east00") || !isTrial(sm.getUser()) || !mayEnterCave(sm.getUser())) return;
        sm.playPortalSE();
        sm.warp(SHOP, "west00");
    }

    @Script("q21202s")
    public static void trialStart(ScriptManager sm) {
        if (!allowsNpc(sm.getUser(), ULTIMATE_WEAPON, BLACKSMITH, true) ||
                !QuestProvider.getQuestInfo(ULTIMATE_WEAPON).orElseThrow().canStartQuest(sm.getUser())) return;
        if (!sm.askAccept("Bring me 30 Signs of Acceptance from the Scarred Bears outside the shop.")) return;
        if (allowsNpc(sm.getUser(), ULTIMATE_WEAPON, BLACKSMITH, true) &&
                QuestProvider.getQuestInfo(ULTIMATE_WEAPON).orElseThrow().canStartQuest(sm.getUser())) {
            sm.forceStartQuest(ULTIMATE_WEAPON);
        }
    }

    @Script("q21202e")
    public static void trialEnd(ScriptManager sm) {
        if (!canComplete(sm.getUser(), ULTIMATE_WEAPON) ||
                !allowsNpc(sm.getUser(), ULTIMATE_WEAPON, BLACKSMITH, false)) return;
        if (!sm.removeItem(SIGN, SIGN_COUNT)) {
            sm.sayOk("You still need 30 Signs of Acceptance.");
            return;
        }
        sm.forceCompleteQuest(ULTIMATE_WEAPON);
        sm.sayOk("You passed the trial. Find Maha in Rien.");
        playMemory(sm, 914090201);
    }

    @Script("q21201e")
    public static void secondJob(ScriptManager sm) {
        if (!canComplete(sm.getUser(), MIRROR_OF_DESIRE) ||
                !allowsNpc(sm.getUser(), MIRROR_OF_DESIRE, MAHA, false)) return;
        // Aran in Memory is the installed level-30, +100 HP/+100 MP medal.
        if (!sm.hasItem(1142130) && !sm.addItem(1142130, 1)) {
            sm.sayOk("Free a slot in your Equip inventory, then speak with me again.");
            return;
        }
        // setJob grants standard second-job SP and loads the visible rank-zero skills
        // from installed v95 data: Triple Swing and Body Pressure. Hidden skills remain quest locked.
        sm.setJob(Job.ARAN_2);
        sm.forceCompleteQuest(MIRROR_OF_DESIRE);
        sm.write(UserLocal.openSkillGuide());
        sm.sayOk("You have regained your second-job abilities. Spend a skill point to learn Triple Swing or Body Pressure.");
    }

    private static void playMemory(ScriptManager sm, int scene) {
        sm.setDirectionMode(true, 0);
        sm.warp(scene);
    }

    private static boolean atPortal(ScriptManager sm, int mapId, String portalName) {
        if (sm.getFieldId() != mapId) return false;
        var user = sm.getUser();
        return sm.getField().getPortalByName(portalName)
                .filter(p -> Math.abs(user.getX() - p.getX()) <= p.getHRange() &&
                        Math.abs(user.getY() - p.getY()) <= p.getVRange()).isPresent();
    }
}