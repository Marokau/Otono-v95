package kinoko.bot;

import kinoko.provider.SkillProvider;
import kinoko.provider.skill.SkillStat;
import kinoko.world.job.explorer.Magician;
import kinoko.world.job.explorer.Thief;
import kinoko.world.job.explorer.Warrior;
import kinoko.world.user.User;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static kinoko.world.user.stat.CharacterTemporaryStat.*;

/** Magatia-only rotation; the native v95 skill request still applies every effect. */
final class MagatiaCrewBuffs {
    private static final long RETRY_MS = 3_000;
    private final Map<Integer, Long> retryAt = new HashMap<>();

    boolean tick(User bot, MagatiaCrewPreparation.Member role, long now, boolean combat) {
        if (!bot.isAutomated() || bot.getHp() <= 0 || bot.getFoothold() <= 0 || bot.hasDialog()
                || bot.getSecondaryStat().hasOption(Seal) || bot.getSecondaryStat().hasOption(Stun)) return false;
        return switch (role) {
            case THIEF -> cast(bot, Thief.HASTE_NL, now, hasteNeeded(bot))
                    || combat && (cast(bot, Thief.CLAW_BOOSTER, now, needs(bot, Booster, 1))
                    || cast(bot, Thief.SHADOW_PARTNER_NL, now, needs(bot, ShadowPartner, 1)));
            case SWORD -> combat && (cast(bot, Warrior.RAGE, now, rageNeeded(bot))
                    || cast(bot, Warrior.WEAPON_BOOSTER_HERO, now, needs(bot, Booster, 1))
                    || cast(bot, Warrior.POWER_GUARD_HERO, now, needs(bot, PowerGuard, 1))
                    || cast(bot, Warrior.COMBO_ATTACK, now, needs(bot, ComboCounter, 1)));
            case MAGE -> cast(bot, Magician.HOLY_SYMBOL, now, partyInRange(bot, Magician.HOLY_SYMBOL).stream()
                    .anyMatch(member -> needs(member, HolySymbol, 1)))
                    || combat && (cast(bot, Magician.MAGIC_GUARD, now, needs(bot, MagicGuard, 1))
                    || cast(bot, Magician.INVINCIBLE, now, needs(bot, Invincible, 1))
                    || cast(bot, Magician.BLESS, now, blessNeeded(bot)));
        };
    }

    private static boolean hasteNeeded(User bot) {
        int level = bot.getSkillLevel(Thief.HASTE_NL);
        if (level <= 0) return false;
        var skill = SkillProvider.getSkillInfoById(Thief.HASTE_NL).orElseThrow();
        int speed = skill.getValue(SkillStat.speed, level), jump = skill.getValue(SkillStat.jump, level);
        return partyInRange(bot, Thief.HASTE_NL).stream().anyMatch(member ->
                needs(member, Speed, speed) || needs(member, Jump, jump));
    }

    private static boolean rageNeeded(User bot) {
        int level = bot.getSkillLevel(Warrior.RAGE);
        if (level <= 0) return false;
        var skill = SkillProvider.getSkillInfoById(Warrior.RAGE).orElseThrow();
        int attack = skill.getValue(SkillStat.pad, level);
        var targets = partyInRange(bot, Warrior.RAGE);
        return targets.stream().noneMatch(member -> member.getSecondaryStat().getOption(PAD).nOption > attack)
                && targets.stream().anyMatch(member -> needs(member, PAD, attack));
    }

    private static boolean blessNeeded(User bot) {
        int level = bot.getSkillLevel(Magician.BLESS);
        if (level <= 0) return false;
        var skill = SkillProvider.getSkillInfoById(Magician.BLESS).orElseThrow();
        int attack = skill.getValue(SkillStat.pad, level), defense = skill.getValue(SkillStat.pdd, level);
        var targets = partyInRange(bot, Magician.BLESS);
        // Both skills write PAD. Do not replace another member's stronger attack buff with Bless.
        return defense > 0 && targets.stream().noneMatch(member -> member.getSecondaryStat().getOption(PAD).nOption > attack)
                && targets.stream().anyMatch(member -> needs(member, PDD, defense));
    }

    private static List<User> partyInRange(User bot, int skillId) {
        int level = bot.getSkillLevel(skillId);
        if (level <= 0) return List.of();
        var rect = SkillProvider.getSkillInfoById(skillId).orElseThrow().getRect(level);
        var bounds = rect == null ? null : rect.translate(bot.getX(), bot.getY());
        var members = new java.util.ArrayList<User>();
        members.add(bot);
        for (var member : bot.getField().getUserPool().getPartyMembers(bot.getPartyId())) {
            if (member != bot && member.getHp() > 0 && (bounds == null || bounds.isInsideRect(member.getX(), member.getY())))
                members.add(member);
        }
        return members;
    }

    private static boolean needs(User user, kinoko.world.user.stat.CharacterTemporaryStat stat, int value) {
        if (value <= 0) return false;
        var active = user.getSecondaryStat().getOption(stat);
        return active.nOption < value || !active.getExpireTime().isAfter(Instant.now().plusSeconds(2));
    }

    private boolean cast(User bot, int skillId, long now, boolean needed) {
        int level = bot.getSkillLevel(skillId);
        if (!needed || level <= 0 || now < retryAt.getOrDefault(skillId, 0L)) return false;
        var skill = SkillProvider.getSkillInfoById(skillId).orElseThrow();
        int consumed = skill.getValue(SkillStat.itemCon, level);
        if (consumed > 0 && !bot.getInventoryManager().hasItem(consumed, skill.getValue(SkillStat.itemConNo, level)))
            return false;
        if (bot.getHp() <= skill.getHpCon(bot, level, 0)) return false;
        retryAt.put(skillId, now + RETRY_MS);
        return CrewActions.buff(bot, skillId);
    }
}
