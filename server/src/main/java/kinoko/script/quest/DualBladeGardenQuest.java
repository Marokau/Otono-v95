package kinoko.script.quest;

import kinoko.packet.user.QuestPacket;
import kinoko.packet.user.UserLocal;
import kinoko.packet.user.UserRemote;
import kinoko.packet.world.MessagePacket;
import kinoko.provider.QuestProvider;
import kinoko.provider.reward.Reward;
import kinoko.script.common.Script;
import kinoko.script.common.ScriptError;
import kinoko.script.common.ScriptHandler;
import kinoko.script.common.ScriptManager;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.field.mob.MobAppearType;
import kinoko.world.field.reactor.Reactor;
import kinoko.world.job.Job;
import kinoko.world.user.effect.Effect;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** Secret Garden and level 20/30/55 Dual Blade story, using installed v95 quest acts. */
public final class DualBladeGardenQuest extends ScriptHandler {
    private static final String PLACEHOLDER = "#d[Placeholder dialogue: not yet verified against v95]#k\r\n\r\n";
    private static final int SYL = 1056000, SHIBA = 1057000, DIARY_NPC = 1052126;
    private static final int GARDEN_SECOND_FLOOR = 103050100, GARDEN_BASEMENT = 103050300, SYL_ROOM = 103050101;
    private static final int THIEF_HIDEOUT = 103000003, MARBLE_ROOM = 910350000, DIARY_ROOM = 910350100;
    private static final int MARBLE_REACTOR = 1032001, MARBLE = 2430071, MIRROR = 4032616, DIARY = 4032617;
    private static final int KATARA = 1342000, SUIT = 1052248, SECRET_LETTER = 4032619, GUARDIAN = 9001019;
    private static final int FIRST_AWAKENING = 2363, EYEWITNESS = 2367, SECOND_AWAKENING = 2369,
            AREC_MISSION = 2372, RECOGNITION = 2374;
    private static final String TRIAL = "dual_blade_garden_trial", CLONES_STARTED = "dual_diary_guardians";

    private static boolean dual(ScriptManager sm) {
        return DualBladeQuest.isDualBlade(sm);
    }

    @Script("q2363s")
    public static void awakeningStart(ScriptManager sm) {
        start(sm, FIRST_AWAKENING, SYL, "Break the glass orbs in the Marble Room. Open the marbles until you find the Mirror of Insight.");
    }

    @Script("q2367s")
    public static void eyewitnessStart(ScriptManager sm) {
        start(sm, EYEWITNESS, SHIBA, "Find Mr. Pickall and ask who saw what happened to the former Dark Lord.");
    }

    @Script("q2369s")
    public static void diaryStart(ScriptManager sm) {
        start(sm, SECOND_AWAKENING, SYL, "Recover the former Dark Lord's diary from the secret room inside the Jazz Bar. Return at level 30.");
    }

    @Script("q2372s")
    public static void arecStart(ScriptManager sm) {
        start(sm, AREC_MISSION, SYL, "Find Arec in El Nath and ask him to recognize our order.");
    }

    @Script("dual_ballRoom")
    public static void enterMarbleRoom(ScriptManager sm) {
        if (!dual(sm) || sm.getFieldId() != GARDEN_SECOND_FLOOR || !sm.hasQuestStarted(FIRST_AWAKENING)
                || sm.hasItem(MIRROR)) return;
        sm.warpInstance(List.of(MARBLE_ROOM), "sp", GARDEN_SECOND_FLOOR, 10 * 60,
                Map.of(TRIAL, "marble"));
    }

    @Script("dual_ball00")
    public static void breakMarbleReactor(ScriptManager sm) {
        if (!dual(sm) || sm.getFieldId() != MARBLE_ROOM || !inTrial(sm, "marble")
                || !sm.hasQuestStarted(FIRST_AWAKENING) || sm.hasItem(MIRROR)
                || !(sm.getSource() instanceof Reactor orb) || orb.getTemplateId() != MARBLE_REACTOR
                || !orb.isLastState()) return;
        sm.dropRewards(List.of(Reward.item(MARBLE, 1, 1, 1, FIRST_AWAKENING, MARBLE_ROOM)));
    }

    @Script("consume_2430071")
    public static void openMarble(ScriptManager sm) {
        if (!dual(sm) || !sm.hasQuestStarted(FIRST_AWAKENING) || !sm.hasItem(MARBLE) || sm.hasItem(MIRROR)) return;
        if (!sm.canAddItem(MIRROR, 1)) {
            sm.sayOk(PLACEHOLDER + "Make room in your Etc inventory first.");
            return;
        }
        // Use a bounded provisional roll; the installed data names the action but stores no roll table.
        int opened = 0;
        try { opened = Integer.parseInt(sm.getQRValue(FIRST_AWAKENING)); } catch (NumberFormatException ignored) {}
        boolean found = opened >= 5 || ThreadLocalRandom.current().nextInt(3) == 0;
        if (!sm.removeItem(MARBLE, 1)) return;
        if (found) {
            if (!sm.addItem(MIRROR, 1)) throw new ScriptError("Could not give Mirror of Insight");
            sm.sayOk(PLACEHOLDER + "The Mirror of Insight is inside.");
        } else {
            sm.setQRValue(FIRST_AWAKENING, Integer.toString(opened + 1));
            sm.sayOk(PLACEHOLDER + "The marble was empty.");
        }
    }

    @Script("dual_lv20")
    public static void training20(ScriptManager sm) {
        training(sm, 2365, 20, 103050310);
    }

    @Script("dual_lv25")
    public static void training25(ScriptManager sm) {
        training(sm, 2366, 25, 103050340);
    }

    @Script("dual_lv30")
    public static void training30(ScriptManager sm) {
        training(sm, 2370, 30, 103050370);
    }

    private static void training(ScriptManager sm, int quest, int level, int map) {
        if (!dual(sm) || sm.getFieldId() != GARDEN_BASEMENT || sm.getLevel() < level
                || (!sm.hasQuestStarted(quest) && !sm.hasQuestCompleted(quest))) return;
        sm.warp(map, "sp");
    }

    @Script("dual_secret")
    public static void enterDiaryRoom(ScriptManager sm) {
        if (!dual(sm) || sm.getFieldId() != THIEF_HIDEOUT || !sm.hasQuestStarted(SECOND_AWAKENING)
                || sm.hasItem(DIARY)) return;
        sm.warpInstance(List.of(DIARY_ROOM), "sp", THIEF_HIDEOUT, 10 * 60, Map.of(TRIAL, "diary"));
    }

    @Script("dual_Diary")
    public static void inspectDiary(ScriptManager sm) {
        if (!dual(sm) || sm.getSpeakerId() != DIARY_NPC || sm.getFieldId() != DIARY_ROOM
                || !inTrial(sm, "diary") || !sm.hasQuestStarted(SECOND_AWAKENING) || sm.hasItem(DIARY)) return;
        var field = sm.getUser().getField();
        var instance = ((InstanceFieldStorage) field.getFieldStorage()).getInstance();
        if (instance.getVariable(CLONES_STARTED).isEmpty()) {
            instance.setVariable(CLONES_STARTED, "1");
            for (int i = 0; i < 20; i++) {
                int x = 35 + i * 6;
                int y = field.getFootholdBelow(x, 95).map(f -> f.getYFromX(x)).orElse(148);
                sm.spawnMob(GUARDIAN, MobAppearType.NORMAL, x, y, i >= 10);
            }
            sm.sayOk(PLACEHOLDER + "The guardians are awake. Defeat them before taking the diary.");
            return;
        }
        if (field.getMobPool().getBy(m -> m.getTemplateId() == GUARDIAN && m.getHp() > 0).isPresent()) {
            sm.sayOk(PLACEHOLDER + "There are guardians left in the room.");
            return;
        }
        if (!sm.addItem(DIARY, 1)) {
            sm.sayOk(PLACEHOLDER + "Make room in your Etc inventory first.");
            return;
        }
        sm.sayOk(PLACEHOLDER + "Take the diary back to Lady Syl.");
    }

    @Script("q2363e")
    public static void awakening20(ScriptManager sm) {
        advance(sm, FIRST_AWAKENING, 20, Job.ROGUE, Job.BLADE_RECRUIT, MIRROR, KATARA, 0);
    }

    @Script("q2369e")
    public static void awakening30(ScriptManager sm) {
        advance(sm, SECOND_AWAKENING, 30, Job.BLADE_RECRUIT, Job.BLADE_ACOLYTE, DIARY, SUIT, 0);
    }

    @Script("q2374e")
    public static void recognition55(ScriptManager sm) {
        advance(sm, RECOGNITION, 55, Job.BLADE_ACOLYTE, Job.BLADE_SPECIALIST, SECRET_LETTER, 0, 40000);
    }

    private static void start(ScriptManager sm, int id, int speaker, String text) {
        final var user = sm.getUser();
        if (!dual(sm) || sm.getSpeakerId() != speaker || sm.hasQuestCompleted(id)) return;
        final var quest = QuestProvider.getQuestInfo(id).orElseThrow();
        if (!quest.canStartQuest(user) || !sm.askYesNo(PLACEHOLDER + text) || sm.hasQuestCompleted(id)) return;
        quest.startQuest(user).ifPresent(record -> {
            user.write(MessagePacket.questRecord(record));
            user.write(QuestPacket.success(id, speaker, 0));
            user.validateStat();
        });
    }

    private static void advance(ScriptManager sm, int id, int minimum, Job current, Job next,
                                int item, int reward, int scriptedXp) {
        final var quest = QuestProvider.getQuestInfo(id).orElseThrow();
        final var user = sm.getUser();
        if (!canAdvance(sm, id, minimum, current, item) || !quest.canCompleteQuest(user)) return;
        if (!sm.askYesNo(PLACEHOLDER + "You have brought what I asked for. Are you ready to advance?")) return;
        if (!canAdvance(sm, id, minimum, current, item) || !quest.canCompleteQuest(user)) return;
        if (reward != 0 && !sm.canAddItem(reward, 1)) {
            sm.sayOk(PLACEHOLDER + "Make room in your Equip inventory first.");
            return;
        }
        final var completed = quest.completeQuest(user, -1);
        if (completed.isEmpty()) return;
        sm.setJob(next);
        if (reward != 0 && !sm.addItem(reward, 1)) throw new ScriptError("Could not grant the advancement reward");
        if (scriptedXp > 0) sm.addExp(scriptedXp);
        user.write(MessagePacket.questRecord(completed.get().getLeft()));
        user.write(QuestPacket.success(id, SYL, completed.get().getRight()));
        user.validateStat();
        user.write(UserLocal.effect(Effect.questComplete()));
        user.getField().broadcastPacket(UserRemote.effect(user, Effect.questComplete()), user);
        sm.sayOk(PLACEHOLDER + "Your advancement is complete.");
    }

    private static boolean canAdvance(ScriptManager sm, int id, int minimum, Job current, int item) {
        return dual(sm) && sm.getSpeakerId() == SYL && sm.getFieldId() == SYL_ROOM
                && sm.getJob() == current.getJobId() && sm.getLevel() >= minimum
                && sm.hasQuestStarted(id) && sm.hasItem(item);
    }

    private static boolean inTrial(ScriptManager sm, String value) {
        return sm.getUser().getField().getFieldStorage() instanceof InstanceFieldStorage storage
                && storage.getInstance().getVariable(TRIAL).orElse("").equals(value);
    }
}
