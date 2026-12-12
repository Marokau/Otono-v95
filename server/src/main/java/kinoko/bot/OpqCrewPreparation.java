package kinoko.bot;

import kinoko.script.party.OrbisPQ;
import kinoko.provider.SkillProvider;
import kinoko.world.job.explorer.Bowman;
import kinoko.world.job.explorer.Magician;
import kinoko.world.job.explorer.Pirate;
import kinoko.world.job.explorer.Thief;
import kinoko.world.job.explorer.Warrior;
import kinoko.world.user.User;

/** OPQ-only support picks spend remaining earned points without resetting existing builds. */
final class OpqCrewPreparation {
    private OpqCrewPreparation() {}

    static void equip(User user, KpqCrewPreparation.Role role) {
        if (!user.isAutomated()) throw new IllegalArgumentException("OPQ preparation is for crew only");
        LpqCrewPreparation.equip(user, role, OrbisPQ.MIN_LEVEL, "party3_enter", 2013000);
        switch (role) {
            case SWORD -> {
                KpqCrewPreparation.learn(user.getCharacterData(), Warrior.RAGE, 10);
                int smashCap = SkillProvider.getSkillInfoById(Warrior.GROUND_SMASH_HERO).orElseThrow().getMaxLevel();
                buyWithSpareBooster(user, Warrior.GROUND_SMASH_HERO, smashCap, Warrior.WEAPON_BOOSTER_HERO);
            }
            case ARCHER -> prepareHunter(user);
            case THIEF -> prepareBandit(user);
            case PIRATE -> {
                KpqCrewPreparation.learn(user.getCharacterData(), Pirate.KNUCKLE_BOOSTER, 6);
                KpqCrewPreparation.learn(user.getCharacterData(), Pirate.DOUBLE_UPPERCUT, Integer.MAX_VALUE);
            }
            default -> { }
        }
    }

    static int combatSkill(KpqCrewPreparation.Role role) {
        return switch (role) {
            case SWORD -> Warrior.GROUND_SMASH_HERO;
            case MAGE -> Magician.THUNDER_BOLT;
            case ARCHER -> Bowman.ARROW_BOMB;
            case THIEF -> Thief.SAVAGE_BLOW;
            case PIRATE -> Pirate.DOUBLE_UPPERCUT;
        };
    }

    // Keep six ranks of Booster and all mastery. Only move excess duration if needed.
    private static void buyWithSpareBooster(User user, int skill, int rank, int boosterId) {
        var data = user.getCharacterData();
        var sp = data.getCharacterStat().getSp();
        data.getSkillManager().getSkill(boosterId).ifPresent(booster -> {
            int moved = Math.min(Math.max(0, booster.getSkillLevel() - 6),
                    Math.max(0, rank - user.getSkillLevel(skill) - sp.getNonExtendSp()));
            if (moved > 0) {
                booster.setSkillLevel(booster.getSkillLevel() - moved);
                sp.addNonExtendSp(moved);
            }
        });
        KpqCrewPreparation.learn(data, skill, rank);
    }

    private static void prepareHunter(User user) {
        var data = user.getCharacterData();
        var sp = data.getCharacterStat().getSp();
        int need = Math.max(0, 6 - user.getSkillLevel(Bowman.BOW_BOOSTER))
                + Math.max(0, 1 - user.getSkillLevel(Bowman.SOUL_ARROW_BM));
        data.getSkillManager().getSkill(Bowman.BOW_MASTERY).ifPresent(mastery -> {
            int moved = Math.min(Math.max(0, mastery.getSkillLevel() - 10),
                    Math.max(0, need - sp.getNonExtendSp()));
            if (moved > 0) {
                mastery.setSkillLevel(mastery.getSkillLevel() - moved);
                sp.addNonExtendSp(moved);
            }
        });
        KpqCrewPreparation.learn(data, Bowman.BOW_BOOSTER, 6);
        KpqCrewPreparation.learn(data, Bowman.SOUL_ARROW_BM, 1);
        user.updatePassiveSkillData();
        user.validateStat();
    }

    private static void prepareBandit(User user) {
        var data = user.getCharacterData();
        var sp = data.getCharacterStat().getSp();
        // Legacy OPQ Bandits spent all their SP. Preserve Savage Blow and mastery,
        // and trade some Booster duration for party utility on this dedicated crew only.
        var booster = data.getSkillManager().getSkill(Thief.DAGGER_BOOSTER).orElseThrow();
        int moved = Math.min(Math.max(0, booster.getSkillLevel() - 6),
                Math.max(0, 13 - user.getSkillLevel(Thief.HASTE_SHAD) - sp.getNonExtendSp()));
        if (moved > 0) {
            booster.setSkillLevel(booster.getSkillLevel() - moved);
            sp.addNonExtendSp(moved);
        }
        KpqCrewPreparation.learn(data, Thief.HASTE_SHAD, 13);
    }
}
