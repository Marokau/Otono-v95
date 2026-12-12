package kinoko.bot;

import kinoko.script.common.ScriptManagerImpl;
import kinoko.world.job.explorer.Bowman;
import kinoko.world.job.explorer.Magician;
import kinoko.world.job.explorer.Thief;
import kinoko.world.job.explorer.Warrior;
import kinoko.world.user.User;

/** Level-55 Maze combat; the room, reactor, and ticket policies stay in the run. */
final class LmpqCrewPreparation {
    static final int LEVEL = 55;

    private LmpqCrewPreparation() {}

    static boolean acceptsJob(KpqCrewPreparation.Role role, int job) {
        return job == role.job.getJobId() || job == LpqCrewPreparation.job(role).getJobId();
    }

    static int attackSkill(KpqCrewPreparation.Role role) {
        return switch (role) {
            case SWORD -> Warrior.GROUND_SMASH_HERO;
            case ARCHER -> Bowman.ARROW_BOMB;
            case MAGE -> Magician.THUNDER_BOLT;
            case THIEF -> Thief.SAVAGE_BLOW;
            default -> throw new IllegalArgumentException("Unsupported Maze role " + role);
        };
    }

    static void equip(User user, KpqCrewPreparation.Role role) {
        if (!user.isAutomated() || user.getLevel() != LEVEL || !acceptsJob(role, user.getJob())) {
            throw new IllegalStateException("Unexpected Maze companion build");
        }
        // Dedicated legacy Maze companions are already level 55; preserve earned AP and SP on advancement.
        if (user.getJob() == role.job.getJobId()) {
            new ScriptManagerImpl(user, user.getField(), user, "lmpqCrew", 9103002)
                    .setJob(LpqCrewPreparation.job(role));
        }
        if (role == KpqCrewPreparation.Role.THIEF) learn(user, Thief.HASTE_SHAD, 20);
        learn(user, attackSkill(role), role == KpqCrewPreparation.Role.SWORD ? 20 : 30);
        switch (role) {
            case SWORD -> {
                learn(user, Warrior.RAGE, 10);
                learn(user, Warrior.WEAPON_MASTERY_HERO, 20);
                learn(user, Warrior.WEAPON_BOOSTER_HERO, 6);
            }
            case ARCHER -> {
                learn(user, Bowman.BOW_MASTERY, 20);
                learn(user, Bowman.BOW_BOOSTER, 6);
                learn(user, Bowman.SOUL_ARROW_BM, 6);
            }
            case THIEF -> {
                learn(user, Thief.DAGGER_MASTERY, 20);
                learn(user, Thief.DAGGER_BOOSTER, 6);
            }
            default -> { }
        }
        KpqCrewPreparation.equip(user, role, LEVEL);
    }

    private static void learn(User user, int skill, int level) {
        KpqCrewPreparation.learn(user.getCharacterData(), skill, level);
    }
}