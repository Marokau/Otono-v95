package kinoko.bot;

import kinoko.handler.user.AttackHandler;
import kinoko.handler.user.SkillHandler;
import kinoko.provider.ItemProvider;
import kinoko.provider.SkillProvider;
import kinoko.provider.skill.SkillInfo;
import kinoko.provider.skill.SkillStat;
import kinoko.server.header.OutHeader;
import kinoko.server.packet.NioBufferInPacket;
import kinoko.server.packet.OutPacket;
import kinoko.world.field.mob.Mob;
import kinoko.world.field.mob.MobActionType;
import kinoko.world.item.BodyPart;
import kinoko.world.item.ItemConstants;
import kinoko.world.item.WeaponType;
import kinoko.world.job.explorer.Thief;
import kinoko.world.skill.ActionType;
import kinoko.world.skill.Attack;
import kinoko.world.skill.AttackInfo;
import kinoko.world.skill.SkillConstants;
import kinoko.world.user.User;

import java.util.List;

import static kinoko.world.user.stat.CharacterTemporaryStat.*;

/** A claw companion accepts a target from its caller. It never scans, moves or starts a fight. */
final class CrewClawCombat {
    enum Result { IDLE, SHADOW_PARTNER, SHADOW_STARS, SHOT }
    private record Shot(int id, int level, SkillInfo data, short ammo, int hits) {}

    private final User bot;
    private long nextActionAt = Long.MIN_VALUE;

    CrewClawCombat(User bot) {
        this.bot = bot;
    }

    Result tick(long now, Mob target, List<Mob> nearbyTargets) {
        return tick(now, target, nearbyTargets, true);
    }

    Result tick(long now, Mob target, List<Mob> nearbyTargets, boolean allowShadowCast) {
        if (now < nextActionAt || !bot.isAutomated() || bot.hasDialog() || bot.getHp() <= 0
                || bot.getSecondaryStat().hasOption(Stun) || bot.getSecondaryStat().hasOption(Seal)
                || !inReach(target)) return Result.IDLE;
        int job = bot.getJob();
        if (job != 410 && job != 411 && job != 412) return Result.IDLE;
        var weapon = bot.getInventoryManager().getEquipped().getItem(BodyPart.WEAPON.getValue());
        if (weapon == null || WeaponType.getByItemId(weapon.getItemId()) != WeaponType.THROWINGGLOVE) return Result.IDLE;

        boolean left = aimX(target) < bot.getX();
        var cluster = nearbyTargets.stream().filter(mob -> mob != target && inReach(mob)
                && (aimX(mob) < bot.getX()) == left).distinct().toList();
        boolean shadow = bot.getSecondaryStat().hasOption(ShadowPartner);
        boolean spirit = bot.getSecondaryStat().hasOption(SpiritJavelin);
        Shot shot = chooseShot(weapon.getItemId(), !cluster.isEmpty(), shadow, spirit);
        boolean worthwhile = raidPart(target) || target.isBoss() || !cluster.isEmpty();
        if (worthwhile && !spirit && job == 412 && invokeShadowStars(weapon.getItemId(), !cluster.isEmpty(), shadow)) {
            nextActionAt = now + 700;
            return Result.SHADOW_STARS;
        }
        if (shot == null) return Result.IDLE;

        // The caller marks the fight by supplying its approved target(s). Do not spend
        // a summoning item on idle movement or on a single ordinary monster.
        if (allowShadowCast && !shadow && worthwhile
                && chooseShot(weapon.getItemId(), !cluster.isEmpty(), true, spirit) != null) {
            var partner = ready(Thief.SHADOW_PARTNER_NL);
            if (partner != null && CrewActions.buff(bot, Thief.SHADOW_PARTNER_NL)
                    && bot.getSecondaryStat().hasOption(ShadowPartner)) {
                nextActionAt = now + 700;
                return Result.SHADOW_PARTNER;
            }
        }

        var attack = new Attack(OutHeader.UserShootAttack);
        attack.skillId = shot.id();
        attack.slv = shot.level();
        attack.crc = shot.data().getLevelDataCrc(shot.level());
        attack.bulletPosition = shot.ammo();
        if (shadow) attack.flag |= 0x8;
        if (spirit) {
            attack.flag |= 0x40;
            attack.bulletItemId = 2070000 + bot.getSecondaryStat().getOption(SpiritJavelin).nOption - 1;
        }
        var actions = shot.data().getAction();
        // Lucky Seven uses a claw throw, not the generic bow pose. This is one observed v95 native throw.
        boolean luckySeven = shot.id() == Thief.LUCKY_SEVEN;
        boolean tripleThrow = shot.id() == Thief.TRIPLE_THROW;
        // The v95 player capture selects claw poses 33–35 for Triple Throw.
        // WZ's generic shoot1 is the bow pose and can suppress the remote throw.
        var pose = tripleThrow ? tripleThrowPose(bot.getX(), bot.getY(), left) : null;
        int action = pose != null ? pose.action()
                : (actions.isEmpty() ? (luckySeven ? ActionType.SHOOT5 : ActionType.SHOOT1) : actions.getFirst()).getValue();
        attack.actionAndDir = (short) (action | (left ? 0x8000 : 0));
        attack.attackSpeed = (byte) (pose != null ? pose.speed() : luckySeven && weapon.getItemId() == 1472038 ? 4 : 6);
        attack.userX = (short) bot.getX();
        attack.userY = (short) bot.getY();
        attack.ballStartX = (short) (pose != null ? pose.launchX() : attack.userX + (luckySeven ? (left ? 16 : -16) : 0));
        attack.ballStartY = (short) (pose != null ? pose.launchY() : attack.userY - (luckySeven ? 28 : 20));
        addTarget(attack, target);
        if (shot.id() == Thief.AVENGER) {
            int max = Math.clamp(shot.data().getValue(SkillStat.mobCount, shot.level()), 1, 15);
            cluster.stream().limit(max - 1L).forEach(mob -> addTarget(attack, mob));
        }
        attack.mask = (byte) ((attack.getAttackInfo().size() << 4) | shot.hits());
        AttackHandler.handleAutomatedAttack(bot, attack);
        nextActionAt = now + 700;
        return Result.SHOT;
    }

    record RangedPose(int action, int speed, int launchX, int launchY) {}
    static RangedPose tripleThrowPose(int x, int y, boolean left) {
        return new RangedPose(ActionType.SHOOT5.getValue(), 4, x + (left ? -24 : 24), y - 28);
    }

    private Shot chooseShot(int weaponId, boolean cluster, boolean shadow, boolean spirit) {
        Shot shot = cluster ? shot(Thief.AVENGER, weaponId, shadow, spirit) : null;
        if (shot == null) shot = shot(Thief.TRIPLE_THROW, weaponId, shadow, spirit);
        return shot != null ? shot : shot(Thief.LUCKY_SEVEN, weaponId, shadow, spirit);
    }

    private Shot shot(int id, int weaponId, boolean shadow, boolean spirit) {
        var info = ready(id);
        if (info == null) return null;
        int level = bot.getSkillLevel(id);
        int hits = Math.max(1, Math.max(info.getValue(SkillStat.attackCount, level), info.getValue(SkillStat.bulletCount, level)));
        short ammo = spirit ? 0 : findAmmo(weaponId, Math.max(1, info.getBulletCon(level)) * (shadow ? 2 : 1));
        if (!spirit && ammo == 0) return null;
        return new Shot(id, level, info, ammo, Math.min(hits * (shadow ? 2 : 1), 14));
    }

    private SkillInfo ready(int id) {
        int level = bot.getSkillLevel(id);
        if (level <= 0 || bot.getSkillManager().hasSkillCooltime(id)) return null;
        var info = SkillProvider.getSkillInfoById(id).orElse(null);
        if (info == null || bot.getMp() < info.getMpCon(bot, level)
                || bot.getHp() <= info.getHpCon(bot, level, 0)) return null;
        int item = info.getValue(SkillStat.itemCon, level);
        return item == 0 || bot.getInventoryManager().hasItem(item, info.getValue(SkillStat.itemConNo, level)) ? info : null;
    }

    private boolean invokeShadowStars(int weaponId, boolean cluster, boolean shadow) {
        var stars = ready(Thief.SHADOW_STARS);
        if (stars == null) return false;
        int rank = bot.getSkillLevel(Thief.SHADOW_STARS);
        int cost = stars.getBulletCon(rank);
        var nextShot = chooseShot(weaponId, cluster, shadow, true);
        if (cost <= 0 || nextShot == null
                || bot.getMp() < stars.getMpCon(bot, rank) + nextShot.data().getMpCon(bot, nextShot.level())) return false;
        var inventory = bot.getInventoryManager();
        var ammo = inventory.getConsumeInventory().getItems().values().stream()
                .filter(item -> ItemConstants.isCorrectBulletItem(weaponId, item.getItemId())
                        && ItemProvider.getItemInfo(item.getItemId()).filter(info -> info.getReqLevel() <= bot.getLevel()).isPresent()
                        && inventory.getItemCount(item.getItemId()) >= cost)
                .findFirst().orElse(null);
        if (ammo == null) return false;
        var packet = OutPacket.of();
        packet.encodeInt(0);
        packet.encodeInt(Thief.SHADOW_STARS);
        packet.encodeByte(rank);
        if (SkillConstants.isEncodePositionSkill(Thief.SHADOW_STARS)) {
            packet.encodeShort(bot.getX());
            packet.encodeShort(bot.getY());
        }
        packet.encodeInt(ammo.getItemId());
        packet.encodeShort(0);
        SkillHandler.handleUserSkillUseRequest(bot, new NioBufferInPacket(packet.getData()));
        return bot.getSecondaryStat().hasOption(SpiritJavelin);
    }

    private short findAmmo(int weaponId, int count) {
        for (var entry : bot.getInventoryManager().getConsumeInventory().getItems().entrySet()) {
            var item = entry.getValue();
            if (item.getQuantity() >= count && ItemConstants.isCorrectBulletItem(weaponId, item.getItemId())
                    && ItemProvider.getItemInfo(item.getItemId()).filter(info -> info.getReqLevel() <= bot.getLevel()).isPresent()) {
                return entry.getKey().shortValue();
            }
        }
        return 0;
    }

    private boolean inReach(Mob mob) {
        var field = bot.getField();
        return mob != null && field != null && mob.getField() == field && mob.getHp() > 0
                && field.getMobPool().getById(mob.getId()).orElse(null) == mob
                && inFiringRange(bot.getX(), bot.getY(), mob);
    }

    private static boolean raidPart(Mob mob) {
        return mob.getField().getFieldId()==280030000 && mob.getTemplateId()>=8800000 && mob.getTemplateId()<=8800010;
    }
    private static int aimX(Mob mob) {
        return raidPart(mob)?CrewEncounters.bounds(mob).getCenterX():mob.getX();
    }
    static boolean inFiringRange(int x, int y, Mob mob) {
        if (raidPart(mob)) {
            var b=CrewEncounters.bounds(mob);
            boolean left=aimX(mob)<x;
            return (left?x-300:x)<=b.getRight() && (left?x:x+300)>=b.getLeft()
                   && y-65<=b.getBottom() && y+35>=b.getTop();
        }
        return Math.abs(x - mob.getX()) <= 300 && Math.abs(y - mob.getY()) <= 65;
    }

    private static void addTarget(Attack attack, Mob mob) {
        var hit = new AttackInfo();
        hit.mob = mob;
        hit.mobId = mob.getId();
        hit.hitX = (short) mob.getX();
        hit.hitY = (short) mob.getY();
        int action = (mob.getMoveAction() >>> 1) & 0x7f;
        if (action == MobActionType.REGEN.getValue()
                || (mob.getFoothold() > 0 && action == MobActionType.JUMP.getValue())) {
            action = MobActionType.STAND.getValue();
        }
        // ForeAction/facing accompanies each victim on the native remote shoot packet.
        hit.actionAndDir = (byte) (action | (mob.isLeft() ? 0x80 : 0));
        hit.delay = 100;
        attack.getAttackInfo().add(hit);
    }
}
