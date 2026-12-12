package kinoko.bot;

import kinoko.provider.SkillProvider;
import kinoko.provider.skill.SkillInfo;
import kinoko.provider.skill.SkillStat;
import kinoko.world.job.JobConstants;
import kinoko.world.job.explorer.Bowman;
import kinoko.world.job.explorer.Magician;
import kinoko.world.job.explorer.Pirate;
import kinoko.world.job.explorer.Thief;
import kinoko.world.job.explorer.Warrior;
import kinoko.world.skill.SkillConstants;
import kinoko.world.user.User;
import kinoko.world.user.stat.CharacterTemporaryStat;
import kinoko.world.user.stat.TemporaryStatOption;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.function.ToIntFunction;

import static kinoko.world.user.stat.CharacterTemporaryStat.*;

final class CrewSupport {
    enum Kind { NONE, HEAL, REVIVE, BUFF, APPROACH_FOR_REVIVAL }

    record Decision(Kind kind, int skillId, User target) {
        boolean cast() { return kind == Kind.HEAL || kind == Kind.REVIVE || kind == Kind.BUFF; }
    }

    private record Effect(CharacterTemporaryStat stat, int strength,
                          ToIntFunction<TemporaryStatOption> activeStrength) {}
    private record Cast(int skillId, int level, SkillInfo info) {
        boolean reaches(User caster, User target) {
            var area = info.getRect(level);
            return area == null || area.translate(caster.getX(), caster.getY()).isInsideRect(target.getX(), target.getY());
        }
        int value(SkillStat stat) { return info.getValue(stat, level); }
    }

    private static final Decision NONE = new Decision(Kind.NONE, 0, null);
    private static final int HEAL_THRESHOLD = 65;
    private static final long ACTION_INTERVAL_MS = 900;
    private static final List<Integer> BUFFS = List.of(
            Magician.MAGIC_GUARD, Warrior.IRON_BODY, Bowman.FOCUS, Warrior.HYPER_BODY, Thief.HASTE_NL, Thief.HASTE_SHAD,
            Bowman.SHARP_EYES_BM, Bowman.SHARP_EYES_MM, Magician.HOLY_SYMBOL, Thief.CLAW_BOOSTER, Thief.DAGGER_BOOSTER,
            Warrior.RAGE, Magician.MEDITATION_IL, Magician.MEDITATION_FP, Magician.BLESS, Magician.INVINCIBLE, Warrior.POWER_GUARD_HERO,
            Bowman.SOUL_ARROW_BM, Bowman.SOUL_ARROW_MM, Warrior.WEAPON_BOOSTER_HERO,
            Warrior.POWER_STANCE_HERO, Warrior.POWER_STANCE_DRK, Warrior.WEAPON_BOOSTER_DRK, Warrior.MAPLE_WARRIOR_HERO, Magician.HOLY_SHIELD,
            Bowman.BOW_BOOSTER, Bowman.CROSSBOW_BOOSTER, Pirate.KNUCKLE_BOOSTER, Magician.SPELL_BOOSTER_IL, Magician.SPELL_BOOSTER_FP, Pirate.SPEED_INFUSION, Thief.SHADOW_PARTNER_NL, Warrior.COMBO_ATTACK);

    private final User bot;
    private long lastCastAt;
    private boolean hasCast;

    CrewSupport(User bot) { this.bot = bot; }

    /** Opt in from the assembled crew's own lobby; idle spells are safe without enemies. */
    static boolean inLobby(User leader, User bot, int lobbyId) {
        return leader.getField() != null && leader.getFieldId() == lobbyId && bot.getField() == leader.getField()
                && leader.isPartyBoss() && leader.getPartyId() != 0 && bot.getPartyId() == leader.getPartyId()
                && !CrewMotion.isMoving(bot);
    }

    Decision tickLobby(User leader, int lobbyId, long now, Instant wallTime) {
        if (!inLobby(leader, bot, lobbyId)) return NONE;
        // Do not heal, revive or open any encounter-only rotations in the public lobby.
        return tick(now, wallTime, id -> id != Magician.HEAL && id != Magician.RESURRECTION
                && id != Thief.SHADOW_PARTNER_NL && id != Warrior.COMBO_ATTACK);
    }

    /** A range miss suggests a target only; navigation and safety stay with the caller. */
    Decision tick(long now, Instant wallTime) {
        return tick(now,wallTime,id->true);
    }

    Decision tick(long now, Instant wallTime, java.util.function.IntPredicate allowed) {
        if (!bot.isAutomated() || bot.getClient().getUser() != bot || !bot.getClient().getChannel().isActive()
                || bot.getField() == null || bot.hasDialog() || bot.getHp() <= 0
                || bot.getSecondaryStat().hasOption(Stun) || bot.getSecondaryStat().hasOption(Seal)
                || (hasCast && now - lastCastAt < ACTION_INTERVAL_MS)) return NONE;

        List<User> party = bot.getField().getUserPool().getPartyMembers(bot.getPartyId()).stream()
                .filter(user -> user != bot && user.getField() == bot.getField()
                        && user.getClient().getUser() == user && user.getClient().getChannel().isActive()
                        && user.getPartyMemberIndex() >= 0 && user.getPartyMemberIndex() <= 6)
                .toList();
        User approach = null;
        var resurrection = allowed.test(Magician.RESURRECTION)?ready(Magician.RESURRECTION):null;
        if (resurrection != null) {
            var fallen = party.stream().filter(user -> user.getHp() == 0).toList();
            var nearest = Comparator.comparingLong((User user) -> distanceSquared(bot, user))
                    .thenComparingInt(User::getCharacterId);
            var reachable = fallen.stream().filter(user -> resurrection.reaches(bot, user)).min(nearest).orElse(null);
            if (reachable != null && CrewSupportCast.buff(bot, resurrection.skillId(), user -> user == reachable)) {
                return cast(now, Kind.REVIVE, resurrection.skillId(), reachable);
            }
            approach = fallen.stream().filter(user -> !resurrection.reaches(bot, user)).min(nearest).orElse(null);
        }

        var heal = allowed.test(Magician.HEAL)?ready(Magician.HEAL):null;
        if (heal != null) {
            List<User> wounded = party.stream().filter(CrewSupport::wounded)
                    .filter(user -> heal.reaches(bot, user)).toList();
            if ((wounded(bot) || !wounded.isEmpty()) && CrewSupportCast.buff(bot, heal.skillId(), wounded::contains)) {
                return cast(now, Kind.HEAL, heal.skillId(), wounded.isEmpty() ? bot : wounded.getFirst());
            }
        }
        if (approach != null) return new Decision(Kind.APPROACH_FOR_REVIVAL, Magician.RESURRECTION, approach);

        for (int skillId : BUFFS) {
            if(!allowed.test(skillId))continue;
            var selected = ready(skillId);
            if (selected == null) continue;
            var effects = effects(selected);
            if (effects.isEmpty() || wouldDowngrade(bot, effects, wallTime)) continue;
            List<User> recipients = SkillConstants.isPartySkill(skillId)
                    ? party.stream().filter(user -> user.getHp() > 0 && selected.reaches(bot, user))
                        .filter(user -> needs(user, effects, wallTime)).toList()
                    : List.of();
            if ((needs(bot, effects, wallTime) || !recipients.isEmpty())
                    && CrewSupportCast.buff(bot, skillId, recipients::contains)) {
                return cast(now, Kind.BUFF, skillId, recipients.isEmpty() ? bot : recipients.getFirst());
            }
        }
        return NONE;
    }

    private Decision cast(long now, Kind kind, int skillId, User target) {
        hasCast = true;
        lastCastAt = now;
        return new Decision(kind, skillId, target);
    }

    private Cast ready(int skillId) {
        int level = bot.getSkillLevel(skillId);
        if (level <= 0 || !JobConstants.isCorrectJobForSkillRoot(bot.getJob(), SkillConstants.getSkillRoot(skillId))
                || bot.getSkillManager().hasSkillCooltime(skillId)) return null;
        var info = SkillProvider.getSkillInfoById(skillId).orElse(null);
        if (info == null || bot.getMp() < info.getMpCon(bot, level) || bot.getHp() <= info.getHpCon(bot, level, 0)) return null;
        int item = info.getValue(SkillStat.itemCon, level);
        if (item > 0 && !bot.getInventoryManager().hasItem(item, info.getValue(SkillStat.itemConNo, level))) return null;
        return new Cast(skillId, level, info);
    }

    private static List<Effect> effects(Cast skill) {
        return switch (skill.skillId()) {
            case Warrior.IRON_BODY -> List.of(positive(PDD, skill.value(SkillStat.pdd)));
            case Bowman.FOCUS -> List.of(positive(ACC, skill.value(SkillStat.acc)), positive(EVA, skill.value(SkillStat.eva)));
            case Warrior.HYPER_BODY -> List.of(positive(MaxHP, skill.value(SkillStat.x)),positive(MaxMP, skill.value(SkillStat.x)));
            case Warrior.POWER_STANCE_HERO, Warrior.POWER_STANCE_DRK -> List.of(positive(Stance, skill.value(SkillStat.prop)));
            case Warrior.MAPLE_WARRIOR_HERO -> List.of(positive(BasicStatUp, skill.value(SkillStat.x)));
            case Magician.HOLY_SHIELD -> List.of(positive(Holyshield, 1));
            case Magician.MAGIC_GUARD -> List.of(positive(MagicGuard, skill.value(SkillStat.x)));
            case Magician.HOLY_SYMBOL -> List.of(positive(HolySymbol, skill.value(SkillStat.x)));
            case Warrior.RAGE -> List.of(positive(PAD, skill.value(SkillStat.pad)));
            case Magician.MEDITATION_IL, Magician.MEDITATION_FP -> List.of(positive(MAD, skill.value(SkillStat.mad)));
            case Magician.BLESS -> List.of(positive(PAD, skill.value(SkillStat.pad)),
                    positive(MAD, skill.value(SkillStat.mad)), positive(PDD, skill.value(SkillStat.pdd)),
                    positive(MDD, skill.value(SkillStat.mdd)), positive(ACC, skill.value(SkillStat.acc)),
                    positive(EVA, skill.value(SkillStat.eva)));
            case Thief.SHADOW_PARTNER_NL -> List.of(positive(ShadowPartner, 1));
            case Warrior.COMBO_ATTACK -> List.of(new Effect(ComboCounter,1,option->option.nOption>0?1:0));
            case Magician.INVINCIBLE -> List.of(positive(Invincible, skill.value(SkillStat.x)));
            case Warrior.POWER_GUARD_HERO -> List.of(positive(PowerGuard, skill.value(SkillStat.x)));
            case Thief.HASTE_NL, Thief.HASTE_SHAD ->
                    List.of(positive(Speed, skill.value(SkillStat.speed)), positive(Jump, skill.value(SkillStat.jump)));
            case Thief.CLAW_BOOSTER, Thief.DAGGER_BOOSTER, Warrior.WEAPON_BOOSTER_HERO, Warrior.WEAPON_BOOSTER_DRK, Bowman.BOW_BOOSTER,
                 Bowman.CROSSBOW_BOOSTER, Pirate.KNUCKLE_BOOSTER, Magician.SPELL_BOOSTER_IL, Magician.SPELL_BOOSTER_FP -> List.of(absolute(Booster, skill.value(SkillStat.x)));
            case Pirate.SPEED_INFUSION -> List.of(absolute(PartyBooster, skill.value(SkillStat.x)));
            case Bowman.SOUL_ARROW_BM, Bowman.SOUL_ARROW_MM -> List.of(positive(SoulArrow, 1));
            case Bowman.SHARP_EYES_BM, Bowman.SHARP_EYES_MM ->
                    List.of(new Effect(SharpEyes, skill.value(SkillStat.x), option -> option.nOption >>> 8),
                            new Effect(SharpEyes, skill.value(SkillStat.criticaldamageMax), option -> option.nOption & 0xff));
            default -> List.of();
        };
    }

    private static Effect absolute(CharacterTemporaryStat stat, int strength) {
        return new Effect(stat, Math.abs(strength), option -> Math.abs(option.nOption));
    }

    private static Effect positive(CharacterTemporaryStat stat, int strength) {
        return new Effect(stat, strength, option -> option.nOption);
    }

    private static boolean wouldDowngrade(User user, List<Effect> effects, Instant now) {
        for (var effect : effects) {
            var option = user.getSecondaryStat().getOption(effect.stat());
            if (option != TemporaryStatOption.EMPTY && option.expireTime.isAfter(now)
                    && effect.activeStrength().applyAsInt(option) > effect.strength()) return true;
        }
        return false;
    }

    private static boolean needs(User user, List<Effect> effects, Instant now) {
        if (wouldDowngrade(user, effects, now)) return false;
        for (var effect : effects) {
            if (effect.strength() <= 0) continue;
            var option = user.getSecondaryStat().getOption(effect.stat());
            if (option == TemporaryStatOption.EMPTY || effect.activeStrength().applyAsInt(option) < effect.strength()
                    || !option.expireTime.isAfter(now.plusSeconds(2))) return true;
        }
        return false;
    }

    private static boolean wounded(User user) {
        return user.getHp() > 0 && user.getHp() * 100L < user.getMaxHp() * (long) HEAL_THRESHOLD;
    }

    private static long distanceSquared(User from, User to) {
        long x = (long) from.getX() - to.getX(), y = (long) from.getY() - to.getY();
        return x * x + y * y;
    }
}
