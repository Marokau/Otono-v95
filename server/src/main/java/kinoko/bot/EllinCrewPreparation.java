package kinoko.bot;

import kinoko.script.common.ScriptManagerImpl;
import kinoko.script.party.EllinForestPQ;
import kinoko.world.job.Job;
import kinoko.world.job.explorer.Bowman;
import kinoko.world.job.explorer.Pirate;
import kinoko.world.job.explorer.Warrior;
import kinoko.world.user.User;

/** Fixed level-50 Ellin crew. Uses native promotion and shared gear/earned-SP helpers. */
final class EllinCrewPreparation {
    static final int LEVEL = 50;

    private EllinCrewPreparation() {}

    static Job job(KpqCrewPreparation.Role role) {
        return switch (role) {
            case SWORD -> Job.FIGHTER;
            case ARCHER -> Job.HUNTER;
            case PIRATE -> Job.BRAWLER;
            default -> throw new IllegalArgumentException("Unsupported Ellin crew role: " + role);
        };
    }

    static boolean matchesJob(int jobId, KpqCrewPreparation.Role role) {
        return jobId == role.job.getJobId() || jobId == job(role).getJobId();
    }

    static int attackSkill(KpqCrewPreparation.Role role) {
        return switch (role) {
            case SWORD -> Warrior.GROUND_SMASH_HERO;
            case ARCHER -> Bowman.ARROW_BOMB;
            case PIRATE -> Pirate.DOUBLE_UPPERCUT;
            default -> 0;
        };
    }

    static void equip(User user, KpqCrewPreparation.Role role) {
        if (!user.isAutomated() || user.getFieldId() != EllinForestPQ.LOBBY ||
                user.getLevel() != LEVEL || !matchesJob(user.getJob(), role)) {
            throw new IllegalArgumentException("Only the dedicated level-50 Ellin crew may use this build");
        }
        if (user.getJob() == role.job.getJobId()) {
            new ScriptManagerImpl(user, user.getField(), user, "party6_entry", 2133000).setJob(job(role));
        }
        var data = user.getCharacterData();
        switch (role) {
            case SWORD -> {
                KpqCrewPreparation.learn(data, Warrior.WEAPON_MASTERY_HERO, 5);
                KpqCrewPreparation.learn(data, Warrior.WEAPON_BOOSTER_HERO, 6);
                KpqCrewPreparation.learn(data, Warrior.RAGE, 10);
                KpqCrewPreparation.learn(data, Warrior.GROUND_SMASH_HERO, Integer.MAX_VALUE);
                KpqCrewPreparation.learn(data, Warrior.WEAPON_MASTERY_HERO, Integer.MAX_VALUE);
                KpqCrewPreparation.learn(data, Warrior.RAGE, Integer.MAX_VALUE);
                KpqCrewPreparation.learn(data, Warrior.WEAPON_BOOSTER_HERO, Integer.MAX_VALUE);
                // No reflected contact damage while luring or weakening puzzle mobs.
            }
            case ARCHER -> {
                KpqCrewPreparation.learn(data, Bowman.BOW_MASTERY, 5);
                KpqCrewPreparation.learn(data, Bowman.BOW_BOOSTER, 6);
                KpqCrewPreparation.learn(data, Bowman.SOUL_ARROW_BM, 1);
                KpqCrewPreparation.learn(data, Bowman.ARROW_BOMB, Integer.MAX_VALUE);
                KpqCrewPreparation.learn(data, Bowman.BOW_MASTERY, Integer.MAX_VALUE);
                KpqCrewPreparation.learn(data, Bowman.BOW_BOOSTER, Integer.MAX_VALUE);
                KpqCrewPreparation.learn(data, Bowman.SOUL_ARROW_BM, Integer.MAX_VALUE);
            }
            case PIRATE -> {
                KpqCrewPreparation.learn(data, Pirate.KNUCKLE_MASTERY, 5);
                KpqCrewPreparation.learn(data, Pirate.KNUCKLE_BOOSTER, 6);
                KpqCrewPreparation.learn(data, Pirate.DOUBLE_UPPERCUT, Integer.MAX_VALUE);
                KpqCrewPreparation.learn(data, Pirate.KNUCKLE_MASTERY, Integer.MAX_VALUE);
                KpqCrewPreparation.learn(data, Pirate.HP_BOOST, Integer.MAX_VALUE);
                KpqCrewPreparation.learn(data, Pirate.KNUCKLE_BOOSTER, Integer.MAX_VALUE);
            }
            default -> throw new IllegalArgumentException("Unsupported Ellin crew role: " + role);
        }
        KpqCrewPreparation.equip(user, role, LEVEL, true);
    }
}

