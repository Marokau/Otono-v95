package kinoko.provider.quest;

import kinoko.world.job.Job;
import kinoko.world.quest.QuestManager;
import kinoko.world.user.CharacterData;
import kinoko.world.user.User;
import kinoko.world.user.stat.CharacterStat;
import org.junit.jupiter.api.Test;

import static kinoko.provider.quest.AranSecondJobGate.*;
import static org.junit.jupiter.api.Assertions.*;

class AranSecondJobGateTest {
    @Test
    void onlyEligibleFirstJobCanStartAndQuestOrderIsEnforced() {
        User user = character(Job.ARAN_1, 29);
        assertFalse(canStart(user, RIGHTFUL_OWNER));
        user.getCharacterStat().setLevel((short) 30);
        assertTrue(canStart(user, RIGHTFUL_OWNER));
        assertFalse(canStart(user, MIRROR_OF_DESIRE));
        assertFalse(canStart(user, ULTIMATE_WEAPON));
        assertFalse(mayEnterCave(user));

        user.getQuestManager().forceStartQuest(RIGHTFUL_OWNER);
        assertTrue(canComplete(user, RIGHTFUL_OWNER));
        user.getQuestManager().forceCompleteQuest(RIGHTFUL_OWNER);
        assertFalse(canStart(user, RIGHTFUL_OWNER));
        assertTrue(canStart(user, MIRROR_OF_DESIRE));
        assertFalse(mayEnterCave(user));

        user.getQuestManager().forceStartQuest(MIRROR_OF_DESIRE);
        assertTrue(mayEnterCave(user));
        assertTrue(canStart(user, ULTIMATE_WEAPON));
        assertFalse(canComplete(user, MIRROR_OF_DESIRE));
        user.getQuestManager().forceStartQuest(ULTIMATE_WEAPON);
        assertTrue(canComplete(user, ULTIMATE_WEAPON));
        user.getQuestManager().forceCompleteQuest(ULTIMATE_WEAPON);
        assertTrue(canComplete(user, MIRROR_OF_DESIRE));

        user.getQuestManager().forceCompleteQuest(MIRROR_OF_DESIRE);
        user.getCharacterStat().setJob(Job.ARAN_2.getJobId());
        assertFalse(canComplete(user, MIRROR_OF_DESIRE));
        assertFalse(mayEnterCave(user));
    }

    @Test
    void differentJobsAreIneligibleAndUnrelatedQuestsAreUnaffected() {
        User user = character(Job.WARRIOR, 30);
        assertFalse(canStart(user, RIGHTFUL_OWNER));
        assertFalse(canStart(user, ULTIMATE_WEAPON));
        assertTrue(canStart(user, 21704));
        assertTrue(canComplete(user, 21704));
    }

    private static User character(Job job, int level) {
        var data = new CharacterData(1);
        var cs = new CharacterStat();
        cs.setJob(job.getJobId());
        cs.setLevel((short) level);
        data.setCharacterStat(cs);
        data.setQuestManager(new QuestManager());
        return new User(null, data);
    }
}
