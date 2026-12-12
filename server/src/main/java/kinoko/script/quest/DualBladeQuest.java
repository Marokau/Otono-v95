package kinoko.script.quest;

import kinoko.packet.user.QuestPacket;
import kinoko.packet.user.UserLocal;
import kinoko.packet.user.UserRemote;
import kinoko.packet.world.MessagePacket;
import kinoko.provider.QuestProvider;
import kinoko.script.common.Script;
import kinoko.script.common.ScriptHandler;
import kinoko.script.common.ScriptManager;
import kinoko.world.job.Job;
import kinoko.world.user.effect.Effect;

/** First-job Dual Blade story. Dialogue is provisional; rewards come from Quest.wz. */
public final class DualBladeQuest extends ScriptHandler {
    private static final String PLACEHOLDER = "#d[Placeholder dialogue: not yet verified against v95]#k\r\n\r\n";
    private static final int SEAL = 2350, MISSION = 2351, INFILTRATION = 7635;
    private static final int SENDER = 1057006, RYDEN = 1057001;
    private static final int BEGINNER = Job.BEGINNER.getJobId(), ROGUE = Job.ROGUE.getJobId();

    static boolean isDualBlade(ScriptManager sm) {
        return sm.getUser().getCharacterStat().getSubJob() == 1;
    }

    @Script("q2350s")
    public static void sealStart(ScriptManager sm) {
        if (!isDualBlade(sm) || sm.getSpeakerId() != SENDER) return;
        start(sm, SEAL, "An owl brought you a letter. Will you read it?");
    }

    @Script("q2350e")
    public static void sealEnd(ScriptManager sm) {
        if (!isDualBlade(sm) || sm.getSpeakerId() != SENDER) return;
        complete(sm, SEAL, "The sender says they will contact you again at level 9.");
    }

    @Script("q2351s")
    public static void missionStart(ScriptManager sm) {
        if (!isDualBlade(sm) || sm.getSpeakerId() != SENDER || !sm.hasQuestCompleted(SEAL)) return;
        start(sm, MISSION, "Will you infiltrate the Dark Lord's organization? Speak to him in Kerning City once you're level 10.");
    }

    static void darkLord(ScriptManager sm) {
        if (DualBladeThirdQuest.eligible(sm)) { DualBladeThirdQuest.darkLord(sm); return; }
        if (!isDualBlade(sm) || (sm.getJob() != BEGINNER && sm.getJob() != ROGUE)) return;
        if (!sm.hasQuestStarted(MISSION)) {
            sm.sayOk(PLACEHOLDER + (sm.hasQuestCompleted(MISSION)
                    ? "You have already made your first advancement."
                    : "Read the letter about your first mission before you return."));
            return;
        }
        if (sm.getLevel() < 10) {
            sm.sayOk(PLACEHOLDER + "Come back at level 10.");
            return;
        }
        if (sm.getJob() == BEGINNER) {
            if (!sm.askYesNo(PLACEHOLDER + "Would you like to become a Rogue?")) return;
            if (!isDualBlade(sm) || sm.getJob() != BEGINNER || sm.getLevel() < 10 || !sm.hasQuestStarted(MISSION)) return;
            sm.setJob(Job.ROGUE);
        }
        if (sm.getJob() != ROGUE || !sm.hasQuestStarted(MISSION)) return;
        sm.setQRValue(INFILTRATION, "1");
        sm.sayOk(PLACEHOLDER + "Your first advancement is complete. Speak to Ryden in Kerning City.");
    }

    @Script("hong-a")
    public static void ryden(ScriptManager sm) {
        if (sm.getSpeakerId() != RYDEN) return;
        if (isDualBlade(sm) && sm.hasQuestCompleted(MISSION)) {
            DualBladeEarlyQuest.rydenCompleteOrEnter(sm);
            return;
        }
        if (!isDualBlade(sm) || sm.getJob() != ROGUE || sm.getLevel() < 10 ||
                !sm.hasQuestStarted(MISSION) || !sm.hasQRValue(INFILTRATION, "1")) {
            sm.sayOk(PLACEHOLDER + "I have nothing for you right now.");
            return;
        }
        complete(sm, MISSION, "So you've earned the Dark Lord's trust. That's your first mission complete.");
    }

    @Script("q2351e")
    public static void missionEnd(ScriptManager sm) {
        if (sm.getSpeakerId() != RYDEN) return;
        final var user = sm.getUser();
        final var npc = user.getField().getNpcPool().getByTemplateId(RYDEN);
        if (npc.isEmpty() || Math.abs(npc.get().getX() - user.getX()) > 200 ||
                Math.abs(npc.get().getY() - user.getY()) > 200) return;
        ryden(sm);
    }

    private static void start(ScriptManager sm, int id, String dialog) {
        final var user = sm.getUser();
        final var quest = QuestProvider.getQuestInfo(id).orElseThrow();
        if (sm.hasQuestCompleted(id) || !quest.canStartQuest(user) || !sm.askYesNo(PLACEHOLDER + dialog)) return;
        if (!isDualBlade(sm) || sm.hasQuestCompleted(id)) return;
        final var result = quest.startQuest(user);
        if (result.isEmpty()) {
            sm.sayOk(PLACEHOLDER + "Make sure you have inventory space and try again.");
            return;
        }
        user.write(MessagePacket.questRecord(result.get()));
        user.write(QuestPacket.success(id, SENDER, 0));
        user.validateStat();
    }

    private static void complete(ScriptManager sm, int id, String dialog) {
        final var user = sm.getUser();
        final var quest = QuestProvider.getQuestInfo(id).orElseThrow();
        if (!quest.canCompleteQuest(user) || !sm.askYesNo(PLACEHOLDER + dialog)) return;
        if (!isDualBlade(sm)) return;
        final var result = quest.completeQuest(user, -1);
        if (result.isEmpty()) {
            sm.sayOk(PLACEHOLDER + "Make sure you have inventory space and try again.");
            return;
        }
        user.write(MessagePacket.questRecord(result.get().getLeft()));
        user.write(QuestPacket.success(id, sm.getSpeakerId(), result.get().getRight()));
        user.validateStat();
        user.write(UserLocal.effect(Effect.questComplete()));
        user.getField().broadcastPacket(UserRemote.effect(user, Effect.questComplete()), user);
    }
}
