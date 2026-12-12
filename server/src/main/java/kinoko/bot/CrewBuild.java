package kinoko.bot;

import kinoko.provider.ItemProvider;
import kinoko.provider.SkillProvider;
import kinoko.provider.StringProvider;
import kinoko.provider.item.ItemInfo;
import kinoko.provider.item.ItemInfoType;
import kinoko.provider.skill.SkillStat;
import kinoko.world.GameConstants;
import kinoko.world.item.BodyPart;
import kinoko.world.item.Item;
import kinoko.world.item.ItemConstants;
import kinoko.world.item.WeaponType;
import kinoko.world.job.Job;
import kinoko.world.job.JobConstants;
import kinoko.world.job.explorer.Bowman;
import kinoko.world.job.explorer.Magician;
import kinoko.world.job.explorer.Pirate;
import kinoko.world.job.explorer.Thief;
import kinoko.world.job.explorer.Warrior;
import kinoko.world.skill.SkillConstants;
import kinoko.world.skill.SkillRecord;
import kinoko.world.user.User;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Explorer companion builds. Planning is read-only; applying is opt-in and spends only unused points. */
final class CrewBuild {
    private enum Ability {
        STR(ItemInfoType.reqSTR, ItemInfoType.incSTR), DEX(ItemInfoType.reqDEX, ItemInfoType.incDEX),
        INT(ItemInfoType.reqINT, ItemInfoType.incINT), LUK(ItemInfoType.reqLUK, ItemInfoType.incLUK);
        final ItemInfoType requirement, advantage;
        Ability(ItemInfoType requirement, ItemInfoType advantage) {
            this.requirement = requirement;
            this.advantage = advantage;
        }
    }

    private record Goal(int skillId, int level) {}
    private record Tier(int minimumLevel, Job job, List<Goal> goals) {}
    private static final int MAX = Integer.MAX_VALUE;

    enum Profile {
        HERO(Ability.STR, Ability.DEX, Set.of(WeaponType.OH_SWORD, WeaponType.TH_SWORD),
                tier(10, Job.WARRIOR, new int[]{Warrior.POWER_STRIKE, Warrior.SLASH_BLAST},
                        new int[]{Warrior.HP_BOOST, Warrior.SLASH_BLAST, Warrior.POWER_STRIKE, Warrior.IRON_BODY}),
                tier(30, Job.FIGHTER, new int[]{Warrior.GROUND_SMASH_HERO, Warrior.RAGE, Warrior.WEAPON_BOOSTER_HERO},
                        new int[]{Warrior.WEAPON_MASTERY_HERO, Warrior.GROUND_SMASH_HERO, Warrior.RAGE, Warrior.WEAPON_BOOSTER_HERO, Warrior.POWER_GUARD_HERO}),
                tier(70, Job.CRUSADER, new int[]{Warrior.BRANDISH, Warrior.COMBO_ATTACK},
                        new int[]{Warrior.BRANDISH, Warrior.COMBO_ATTACK, Warrior.CHANCE_ATTACK, Warrior.MAGIC_CRASH_HERO}),
                tier(120, Job.HERO, new int[]{Warrior.INTREPID_SLASH, Warrior.POWER_STANCE_HERO},
                        new int[]{Warrior.INTREPID_SLASH, Warrior.ADVANCED_COMBO_ATTACK, Warrior.POWER_STANCE_HERO, Warrior.ACHILLES_HERO})),
        BISHOP(Ability.INT, Ability.LUK, Set.of(WeaponType.WAND, WeaponType.STAFF),
                tier(8, Job.MAGICIAN, new int[]{Magician.ENERGY_BOLT, Magician.MAGIC_CLAW, Magician.MAGIC_GUARD},
                        new int[]{Magician.MAGIC_CLAW, Magician.MAGIC_GUARD, Magician.MP_BOOST, Magician.MAGIC_ARMOR}),
                tier(30, Job.CLERIC, new int[]{Magician.HEAL, Magician.TELEPORT_BISH},
                        new int[]{Magician.HEAL, Magician.BLESS, Magician.INVINCIBLE, Magician.TELEPORT_BISH, Magician.HOLY_ARROW}),
                tier(70, Job.PRIEST, new int[]{Magician.SHINING_RAY, Magician.HOLY_SYMBOL},
                        new int[]{Magician.HOLY_SYMBOL, Magician.SHINING_RAY, Magician.DISPEL, Magician.ELEMENTAL_RESISTANCE_BISH}),
                tier(120, Job.BISHOP, new int[]{Magician.RESURRECTION, Magician.ANGEL_RAY},
                        new int[]{Magician.ANGEL_RAY, Magician.RESURRECTION, Magician.HOLY_SHIELD, Magician.MAPLE_WARRIOR_BISH})),
        BOWMASTER(Ability.DEX, Ability.STR, Set.of(WeaponType.BOW),
                tier(10, Job.ARCHER, new int[]{Bowman.DOUBLE_SHOT}, new int[]{Bowman.DOUBLE_SHOT, Bowman.ARROW_BLOW}),
                tier(30, Job.HUNTER, new int[]{Bowman.ARROW_BOMB, Bowman.SOUL_ARROW_BM, Bowman.BOW_BOOSTER},
                        new int[]{Bowman.BOW_MASTERY, Bowman.ARROW_BOMB, Bowman.BOW_BOOSTER, Bowman.SOUL_ARROW_BM}),
                tier(70, Job.RANGER, new int[]{Bowman.STRAFE_BM}, new int[]{Bowman.STRAFE_BM}),
                tier(120, Job.BOWMASTER, new int[]{Bowman.SHARP_EYES_BM, Bowman.HURRICANE},
                        new int[]{Bowman.SHARP_EYES_BM, Bowman.HURRICANE, Bowman.MAPLE_WARRIOR_BM, Bowman.CONCENTRATE})),
        NIGHT_LORD(Ability.LUK, Ability.DEX, Set.of(WeaponType.THROWINGGLOVE),
                orderedTier(10, Job.ROGUE, Thief.LUCKY_SEVEN, 1, Thief.NIMBLE_BODY, 3, Thief.KEEN_EYES, 8,
                        Thief.LUCKY_SEVEN, MAX, Thief.DISORDER, 3, Thief.DARK_SIGHT, MAX, Thief.NIMBLE_BODY, 10),
                orderedTier(30, Job.ASSASSIN, Thief.CLAW_MASTERY, 3, Thief.CRITICAL_THROW, MAX, Thief.CLAW_MASTERY, 5,
                        Thief.CLAW_BOOSTER, 6, Thief.HASTE_NL, MAX, Thief.CLAW_MASTERY, MAX, Thief.CLAW_BOOSTER, MAX,
                        Thief.DRAIN, 1),
                orderedTier(70, Job.HERMIT, Thief.AVENGER, 1, Thief.SHADOW_PARTNER_NL, MAX, Thief.AVENGER, 5,
                        Thief.FLASH_JUMP_NL, MAX, Thief.AVENGER, MAX, Thief.ALCHEMIST, MAX, Thief.SHADOW_WEB, MAX,
                        Thief.MESO_UP, MAX, Thief.SHADOW_MESO, 1),
                orderedTier(120, Job.NIGHT_LORD, Thief.SHADOW_STARS, 1, Thief.TRIPLE_THROW, MAX, Thief.MAPLE_WARRIOR_NL, 10, Thief.SHADOW_SHIFTER_NL, MAX, Thief.SHADOW_STARS, MAX)),
        BUCCANEER(Ability.STR, Ability.DEX, Set.of(WeaponType.KNUCKLE),
                tier(10, Job.PIRATE, new int[]{Pirate.SOMMERSAULT_KICK}, new int[]{Pirate.SOMMERSAULT_KICK, Pirate.FLASH_FIST, Pirate.DASH}),
                tier(30, Job.BRAWLER, new int[]{Pirate.CORKSCREW_BLOW, Pirate.KNUCKLE_BOOSTER},
                        new int[]{Pirate.KNUCKLE_MASTERY, Pirate.CORKSCREW_BLOW, Pirate.KNUCKLE_BOOSTER, Pirate.HP_BOOST}),
                tier(70, Job.MARAUDER, new int[]{Pirate.ENERGY_CHARGE, Pirate.ENERGY_BLAST},
                        new int[]{Pirate.ENERGY_CHARGE, Pirate.ENERGY_BLAST, Pirate.ENERGY_DRAIN}),
                tier(120, Job.BUCCANEER, new int[]{Pirate.BARRAGE, Pirate.SPEED_INFUSION},
                        new int[]{Pirate.BARRAGE, Pirate.DRAGON_STRIKE, Pirate.SPEED_INFUSION, Pirate.TIME_LEAP}));

        final Ability primary, secondary;
        final Set<WeaponType> weapons;
        final List<Tier> tiers;
        Profile(Ability primary, Ability secondary, Set<WeaponType> weapons, Tier... tiers) {
            this.primary = primary;
            this.secondary = secondary;
            this.weapons = weapons;
            this.tiers = List.of(tiers);
        }
    }

    record Stats(int str, int dex, int intelligence, int luk) {
        int get(Ability stat) {
            return switch (stat) { case STR -> str; case DEX -> dex; case INT -> intelligence; case LUK -> luk; };
        }
        Stats plus(Ability stat, int points) {
            return new Stats(str + (stat == Ability.STR ? points : 0), dex + (stat == Ability.DEX ? points : 0),
                    intelligence + (stat == Ability.INT ? points : 0), luk + (stat == Ability.LUK ? points : 0));
        }
        int total() { return str + dex + intelligence + luk; }
    }

    record Build(Stats stats, int apRemaining, Map<Integer, Integer> skillIncreases, int spRemaining,
                 int weaponGoal, Map<BodyPart, Integer> ownedGearSuggestions, Optional<CrewAccuracy.Estimate> accuracy) {}
    private record WeaponGoal(ItemInfo item, int secondaryPoints, CrewAccuracy.Estimate accuracy) {}
    private static final List<BodyPart> ARMOR = List.of(BodyPart.CAP, BodyPart.CLOTHES, BodyPart.PANTS,
            BodyPart.SHOES, BodyPart.GLOVES);

    private CrewBuild() {}

    static Optional<Profile> profile(User bot) {
        return java.util.Arrays.stream(Profile.values()).filter(profile -> tierIndex(bot, profile) >= 0).findFirst();
    }

    private static int tierIndex(User bot, Profile profile) {
        for (int i = 0; i < profile.tiers.size(); i++) {
            var tier = profile.tiers.get(i);
            if (tier.job().getJobId() == bot.getJob() && bot.getLevel() >= tier.minimumLevel()) return i;
        }
        return -1;
    }

    static Optional<Build> preview(User bot) {
        return preview(bot, null);
    }

    static Optional<Build> preview(User bot, CrewAccuracy.Target target) {
        if (!bot.isAutomated()) return Optional.empty();
        return profile(bot).map(profile -> plan(bot, profile, target));
    }

    /** Explicitly opt a bot into spending points. Never resets a build or replaces inventory. */
    static Optional<Build> spendUnallocated(User bot) {
        return spendUnallocated(bot, null);
    }

    static Optional<Build> spendUnallocated(User bot, CrewAccuracy.Target target) {
        return preview(bot, target).map(plan -> {
            var cs = bot.getCharacterStat();
            cs.setBaseStr((short) plan.stats().str());
            cs.setBaseDex((short) plan.stats().dex());
            cs.setBaseInt((short) plan.stats().intelligence());
            cs.setBaseLuk((short) plan.stats().luk());
            cs.setAp((short) plan.apRemaining());
            for (var increase : plan.skillIncreases().entrySet()) {
                int skillId = increase.getKey();
                var record = bot.getSkillManager().getSkill(skillId).orElseGet(() -> {
                    var created = new SkillRecord(skillId);
                    created.setMasterLevel(SkillProvider.getSkillInfoById(skillId).orElseThrow().getMasterLevel());
                    bot.getSkillManager().addSkill(created);
                    return created;
                });
                record.setSkillLevel(record.getSkillLevel() + increase.getValue());
            }
            cs.getSp().setNonExtendSp(plan.spRemaining());
            bot.updatePassiveSkillData();
            bot.validateStat();
            return plan;
        });
    }

    private static Build plan(User bot, Profile profile, CrewAccuracy.Target target) {
        var cs = bot.getCharacterStat();
        var base = new Stats(cs.getBaseStr(), cs.getBaseDex(), cs.getBaseInt(), cs.getBaseLuk());
        int ap = Math.max(0, cs.getAp());

        var planner = new SkillPlanner(bot);
        if (profile == Profile.NIGHT_LORD || bot.getCharacterName().startsWith("MPqF")) planClawSkills(bot, profile, planner);
        else {
            for (int i = tierIndex(bot, profile); i >= 0; i--) {
                for (var goal : profile.tiers.get(i).goals()) planner.raise(goal.skillId(), goal.level(), new HashSet<>());
            }
            // After hand-picked combat/support goals, consider other visible class skills.
            // Unspendable points stay banked when all remaining skills are capped or book-locked.
            for (int i = tierIndex(bot, profile); i >= 0 && planner.remaining > 0; i--) {
                var nativeJob = profile.tiers.get(i).job();
                SkillProvider.getSkillsForJob(nativeJob).stream()
                        .mapToInt(info -> info.getSkillId()).sorted()
                        .forEach(id -> planner.raise(id, MAX, new HashSet<>()));
            }
        }
        var reference = profile == Profile.HERO
                ? Optional.ofNullable(target).or(() -> CrewAccuracy.reference(bot.getLevel())).orElse(null) : null;
        var gear = reference == null ? null : CrewAccuracy.wornNonWeapon(bot);
        int mastery = reference == null ? 0 : SkillProvider.getSkillInfoById(Warrior.WEAPON_MASTERY_HERO)
                .map(info -> info.getValue(SkillStat.x, planner.level(Warrior.WEAPON_MASTERY_HERO))).orElse(0);
        var weapon = weaponGoal(bot, profile, base, ap, reference, gear, mastery);
        if (weapon == null) weapon = makeGoal(bot, profile, base, ap, null, reference, gear, 0);
        var stats = allocations(profile, base, ap, weapon.secondaryPoints());
        return new Build(stats, ap - (stats.total() - base.total()), Map.copyOf(planner.additions), planner.remaining,
                weapon.item() == null ? 0 : weapon.item().getItemId(), ownedGearSuggestions(bot, profile, stats),
                Optional.ofNullable(weapon.accuracy()));
    }

    private static Stats allocations(Profile profile, Stats base, int ap, int secondary) {
        int primary = Math.min(ap - secondary, GameConstants.STAT_MAX - base.get(profile.primary));
        return base.plus(profile.secondary, secondary).plus(profile.primary, primary);
    }

    private static WeaponGoal weaponGoal(User bot, Profile profile, Stats base, int ap,
                                         CrewAccuracy.Target target, CrewAccuracy.Gear gear, int mastery) {
        var damage = profile.primary == Ability.INT ? ItemInfoType.incMAD : ItemInfoType.incPAD;
        return ItemProvider.getItemInfos().stream()
                .filter(info -> profile.weapons.contains(WeaponType.getByItemId(info.getItemId()))
                        && info.getReqLevel() <= bot.getLevel() && ordinary(info))
                .map(info -> makeGoal(bot, profile, base, ap, info, target, gear, mastery))
                .filter(goal -> goal.secondaryPoints() <= ap
                        && goal.secondaryPoints() + base.get(profile.secondary) <= GameConstants.STAT_MAX
                        && legal(bot, goal.item(), allocations(profile, base, ap, goal.secondaryPoints()), -1))
                .max(Comparator.<WeaponGoal>comparingInt(goal -> goal.accuracy() == null ? 0 : goal.accuracy().hitRate())
                        .thenComparingInt(goal -> goal.item().getInfo(damage))
                        .thenComparingInt(goal -> -goal.secondaryPoints())
                        .thenComparingInt(goal -> goal.item().getInfo(profile.primary.advantage))
                        .thenComparingInt(goal -> -goal.item().getItemId())).orElse(null);
    }

    private static WeaponGoal makeGoal(User bot, Profile profile, Stats base, int ap, ItemInfo item,
                                       CrewAccuracy.Target target, CrewAccuracy.Gear gear, int mastery) {
        int forGear = item == null ? 0 : Math.max(0, item.getInfo(profile.secondary.requirement) - base.get(profile.secondary));
        if (target == null || forGear > ap) return new WeaponGoal(item, forGear, null);
        int level = bot.getLevel();
        // Do not chase exceptional evasive targets by burning an entire build's AP.
        // Gear requirements can exceed this cap, but the accuracy rule alone cannot.
        int limit = Math.min(ap, Math.max(forGear, level - base.dex()));
        var initial = CrewAccuracy.project(level, base.plus(Ability.DEX, forGear), gear, item, mastery, target, 0);
        var best = initial;
        int chosen = forGear;
        for (int points = forGear + 1; points <= limit && !best.meetsGoal(); points++) {
            var estimate = CrewAccuracy.project(level, base.plus(Ability.DEX, points), gear, item, mastery, target, points - forGear);
            if (estimate.hitRate() > best.hitRate()) {
                best = estimate;
                chosen = points;
            }
        }
        return new WeaponGoal(item, chosen, best);
    }

    private static boolean ordinary(ItemInfo info) {
        var name = StringProvider.getItemName(info.getItemId());
        return !info.isCash() && !info.isQuest() && info.getInfo(ItemInfoType.reqPOP) == 0
                && name != null && name.matches("[ -~]+")
                && !name.matches("(?i).*(valentine|christmas|halloween|snowboard|timeless|reverse|maple |wolf|raven|GM |VIP |elemental|heaven.s gate).*");
    }

    private static Map<BodyPart, Integer> ownedGearSuggestions(User bot, Profile profile, Stats projected) {
        var inventory = bot.getInventoryManager();
        var suggestions = new LinkedHashMap<BodyPart, Integer>();
        var parts = new ArrayList<>(ARMOR);
        parts.add(BodyPart.WEAPON);
        for (var part : parts) {
            var worn = inventory.getEquipped().getItem(part.getValue());
            var clothes = inventory.getEquipped().getItem(BodyPart.CLOTHES.getValue());
            int clothesId = suggestions.getOrDefault(BodyPart.CLOTHES, clothes == null ? 0 : clothes.getItemId());
            if (part == BodyPart.PANTS && clothesId / 10000 == 105) continue;
            inventory.getEquipInventory().getItems().values().stream()
                    .filter(item -> ItemConstants.isCorrectBodyPart(item.getItemId(), part, bot.getGender())
                            && (part != BodyPart.WEAPON || profile.weapons.contains(WeaponType.getByItemId(item.getItemId()))))
                    .filter(item -> ItemProvider.getItemInfo(item.getItemId())
                            .filter(info -> !info.isCash() && legal(bot, info, projected, item.getEquipData().getDurability())).isPresent())
                    .filter(item -> worn == null || gearScore(item, profile, part) > gearScore(worn, profile, part))
                    .max(Comparator.<Item>comparingInt(item -> gearScore(item, profile, part)).thenComparingInt(item -> -item.getItemId()))
                    .ifPresent(item -> suggestions.put(part, item.getItemId()));
        }
        return Map.copyOf(suggestions);
    }

    private static int gearScore(Item item, Profile profile, BodyPart part) {
        var equipment = item.getEquipData();
        boolean magic = profile.primary == Ability.INT;
        int attack = magic ? equipment.getIncMad() : equipment.getIncPad();
        int main = switch (profile.primary) {
            case STR -> equipment.getIncStr(); case DEX -> equipment.getIncDex();
            case INT -> equipment.getIncInt(); case LUK -> equipment.getIncLuk();
        };
        return attack * (part == BodyPart.WEAPON ? 12 : 8) + main * 3
                + (equipment.getIncPdd() + equipment.getIncMdd()) / 8
                + equipment.getIncMaxHp() / 20;
    }

    private static boolean legal(User bot, ItemInfo info, Stats stats, int durability) {
        return info.isAbleToEquip(bot.getGender(), bot.getLevel(), bot.getJob(), bot.getCharacterStat().getSubJob(),
                stats.str(), stats.dex(), stats.intelligence(), stats.luk(), bot.getCharacterStat().getPop(), durability, 0, 0);
    }

    // The native client stores one Explorer SP balance. Replay advancement windows
    // so saved older points do not rush a newly unlocked skill when a v83 skill has
    // a smaller cap or no longer exists. Use remaining older points only in that tier.
    private static void planClawSkills(User bot, Profile profile, SkillPlanner planner) {
        int current = tierIndex(bot, profile);
        for (int i = 0; i <= current; i++) {
            var tier = profile.tiers.get(i);
            int root = tier.job().getJobId();
            int through = i < current ? profile.tiers.get(i + 1).minimumLevel() : bot.getLevel();
            int earned = 3 * (through - tier.minimumLevel()) + (i == 3 ? 3 : 1);
            int spent = bot.getSkillManager().getSkillRecords().stream()
                    .filter(record -> SkillConstants.getSkillRoot(record.getSkillId()) == root)
                    .mapToInt(SkillRecord::getSkillLevel).sum();
            int banked = planner.remaining;
            int window = Math.min(banked, Math.max(0, earned - spent));
            planner.remaining = window;
            for (var goal : tier.goals()) planner.raise(goal.skillId(), goal.level(), new HashSet<>());
            if (i < current && planner.remaining > 0) {
                SkillProvider.getSkillsForJob(tier.job()).stream().mapToInt(info -> info.getSkillId()).sorted()
                        .forEach(id -> planner.raise(id, MAX, new HashSet<>()));
            }
            planner.remaining = banked - (window - planner.remaining);
        }
    }

    private static Tier orderedTier(int level, Job job, int... steps) {
        var goals = new ArrayList<Goal>();
        for (int i = 0; i < steps.length; i += 2) goals.add(new Goal(steps[i], steps[i + 1]));
        return new Tier(level, job, List.copyOf(goals));
    }

    private static Tier tier(int level, Job job, int[] starters, int[] priorities) {
        var goals = new ArrayList<Goal>();
        for (int id : starters) goals.add(new Goal(id, 1));
        for (int id : priorities) goals.add(new Goal(id, MAX));
        return new Tier(level, job, List.copyOf(goals));
    }

    private static final class SkillPlanner {
        private final User bot;
        private final Map<Integer, Integer> additions = new HashMap<>();
        private int remaining;
        SkillPlanner(User bot) {
            this.bot = bot;
            remaining = bot.getCharacterStat().getSp().getNonExtendSp();
        }

        private int level(int id) {
            return bot.getSkillManager().getSkill(id).map(SkillRecord::getSkillLevel).orElse(0)
                    + additions.getOrDefault(id, 0);
        }

        void raise(int id, int target, Set<Integer> visiting) {
            if (remaining <= 0 || level(id) >= target || !visiting.add(id)) return;
            try {
                int root = SkillConstants.getSkillRoot(id);
                if (JobConstants.isBeginnerJob(root) || !JobConstants.isCorrectJobForSkillRoot(bot.getJob(), root)
                        || bot.getLevel() < (root % 10 == 2 ? 120 : root % 10 == 1 ? 70 : root % 100 != 0 ? 30 : root == 200 ? 8 : 10)) return;
                var info = SkillProvider.getSkillInfoById(id).orElse(null);
                if (info == null || info.isInvisible()) return;
                int cap = info.getMaxLevel();
                if (SkillConstants.isSkillNeedMasterLevel(id)) {
                    int mastery = bot.getSkillManager().getSkill(id).map(SkillRecord::getMasterLevel).orElse(info.getMasterLevel());
                    cap = Math.min(cap, mastery);
                }
                if (level(id) >= Math.min(cap, target)) return;
                for (var req : info.getReqSkills().entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
                    raise(req.getKey(), req.getValue(), visiting);
                    if (level(req.getKey()) < req.getValue()) return;
                }
                int delta = Math.min(remaining, Math.min(cap, target) - level(id));
                if (delta > 0) {
                    additions.merge(id, delta, Integer::sum);
                    remaining -= delta;
                }
            } finally {
                visiting.remove(id);
            }
        }
    }
}
