package kinoko.bot;

import kinoko.provider.MobProvider;
import kinoko.provider.item.ItemInfo;
import kinoko.provider.item.ItemInfoType;
import kinoko.world.item.BodyPart;
import kinoko.world.user.User;
import kinoko.world.user.stat.CalcDamage;
import kinoko.world.user.stat.EquipStat;

import java.util.Arrays;
import java.util.Comparator;
import java.util.Optional;

/** Persistent accuracy only: do not spend permanent AP based on a temporary buff. */
final class CrewAccuracy {
    // Ordinary monsters spanning the supported levels. Missing or boss entries are ignored.
    private static final int[] REFERENCE_MOBS = {
            100100, 1210102, 2110200, 5150001, 3210200, 5120001, 3230400, 5140000, 5100003,
            9400012, 9400201, 9409017, 3230306, 4230115, 9409016, 9409015, 5110301, 5110302,
            6110301, 8140600, 6130208, 8140110, 8140111, 8190003, 8200001, 8200003, 8200005,
            8200007, 8200009, 8200011
    };

    record Target(int level, int avoidability, int mobId) {
        Target(int level, int avoidability) { this(level, avoidability, 0); }
        Target {
            if (level <= 0 || avoidability < 0 || mobId < 0) throw new IllegalArgumentException("Invalid accuracy target");
        }
    }

    static Optional<Target> monster(int mobId) {
        return MobProvider.getMobTemplate(mobId).filter(mob -> mob.getLevel() > 0)
                .map(mob -> new Target(mob.getLevel(), mob.getEva(), mobId));
    }

    record Estimate(Target target, int accuracy, int hitRate, int goalHitRate, int dexSpentForAccuracy) {
        boolean meetsGoal() { return hitRate >= goalHitRate; }
    }

    record Gear(int dex, int luk, int accuracy) {}
    private CrewAccuracy() {}

    static Optional<Target> reference(int botLevel) {
        return Arrays.stream(REFERENCE_MOBS).mapToObj(MobProvider::getMobTemplate).flatMap(Optional::stream)
                .filter(mob -> !mob.isBoss() && mob.getLevel() > 0 && mob.getLevel() <= botLevel + 3)
                .map(mob -> new Target(mob.getLevel(), mob.getEva(), mob.getId()))
                .min(Comparator.comparingInt((Target target) -> Math.abs(target.level() - botLevel))
                        .thenComparingInt(target -> target.level() > botLevel ? 1 : 0)
                        .thenComparingInt(target -> -target.avoidability()));
    }

    static Gear wornNonWeapon(User bot) {
        int dex = 0, luk = 0, acc = 0;
        for (var entry : EquipStat.getRealEquip(bot).entrySet()) {
            if (entry.getKey() == BodyPart.WEAPON.getValue()) continue;
            var gear = entry.getValue().getEquipData();
            dex += gear.getIncDex();
            luk += gear.getIncLuk();
            acc += gear.getIncAcc();
        }
        return new Gear(dex, luk, acc);
    }

    static Estimate project(int level, CrewBuild.Stats base, Gear gear, ItemInfo sword, int masteryAccuracy,
                            Target target, int dexSpentForAccuracy) {
        int dex = base.dex() + gear.dex() + (sword == null ? 0 : sword.getInfo(ItemInfoType.incDEX));
        int luk = base.luk() + gear.luk() + (sword == null ? 0 : sword.getInfo(ItemInfoType.incLUK));
        int flat = gear.accuracy() + (sword == null ? 0 : sword.getInfo(ItemInfoType.incACC));
        int accuracy = CalcDamage.accuracyFromStats(dex, luk, flat + masteryAccuracy, 0);
        int hit = CalcDamage.calcAccR(accuracy, 0, level, target.avoidability(), target.level());
        // Higher level mobs have a separate cap in the v95 formula; AP cannot overcome it.
        int goal = Math.max(0, 100 - 5 * Math.max(0, target.level() - level));
        return new Estimate(target, accuracy, hit, goal, dexSpentForAccuracy);
    }
}
