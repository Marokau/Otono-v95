package kinoko.bot;

import kinoko.server.node.ServerExecutor;
import kinoko.world.field.mob.Mob;
import kinoko.world.user.User;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * One isolated, off-tick overworld hunt step. The caller supplies its encounter profile, reachable
 * shop plans and native route executor. Party-quest crews deliberately do not use town resupply.
 */
final class OverworldHunt {
    enum Status {
        ATTACKED, NO_ATTACK_POSITION, ATTACK_REJECTED, RESUPPLY_UNAVAILABLE,
        RETURN_PENDING, BUDGET_EXPIRED, INVALID_CONTEXT
    }

    record Step(Status status, Optional<OverworldAmmoSupply.Result> resupply,
                boolean earnedXp, Optional<OverworldShop.Result> shop) {}

    interface Travel {
        // Reach the actual NPC, not just the shop's map. Use native walking/portal actions.
        boolean toShop(User user, OverworldAmmoSupply.Destination shop, Duration budget)
                throws InterruptedException;
        boolean toMap(User user, int mapId, Duration budget) throws InterruptedException;
    }

    @FunctionalInterface
    interface Attack {
        // Choose a legal attack using the equipped weapon and available inventory.
        boolean execute(User user, Mob target);
    }

    private static final Duration SHOP_BACKOFF = Duration.ofSeconds(30);
    private final User bot;
    private final OverworldPassiveRecovery recovery;
    private Integer returnMap;
    private long retryAfter;
    private boolean inBackoff;

    OverworldHunt(User bot) {
        this.bot = Objects.requireNonNull(bot);
        this.recovery = new OverworldPassiveRecovery(bot);
    }

    /** Call from the same bot loop during idle/rest decisions even when no hunt is attempted. */
    void tickRecovery(long nowNanos) {
        recovery.tick(nowNanos);
    }

    Step step(OverworldAmmoSupply.Profile ammo,
              List<OverworldAmmoSupply.Destination> shops, Travel travel,
              Function<User, CrewNavigation> navigation, Predicate<Mob> eligible,
              OverworldAttackPosition.Range range, Attack attack, Duration budget)
            throws InterruptedException {
        return step(ammo, null, shops, travel, navigation, eligible, range, attack, budget);
    }

    Step stepWithShop(OverworldShop.Policy policy,
                      List<OverworldAmmoSupply.Destination> shops, Travel travel,
                      Function<User, CrewNavigation> navigation, Predicate<Mob> eligible,
                      OverworldAttackPosition.Range range, Attack attack, Duration budget)
            throws InterruptedException {
        Objects.requireNonNull(policy);
        return step(policy.ammo(), policy, shops, travel, navigation, eligible, range, attack, budget);
    }

    private Step step(OverworldAmmoSupply.Profile ammo, OverworldShop.Policy policy,
                      List<OverworldAmmoSupply.Destination> shops, Travel travel,
                      Function<User, CrewNavigation> navigation, Predicate<Mob> eligible,
                      OverworldAttackPosition.Range range, Attack attack, Duration budget)
            throws InterruptedException {
        Objects.requireNonNull(shops);
        Objects.requireNonNull(travel);
        Objects.requireNonNull(navigation);
        Objects.requireNonNull(eligible);
        Objects.requireNonNull(range);
        Objects.requireNonNull(attack);
        if (budget.isNegative() || budget.isZero() || budget.compareTo(Duration.ofMinutes(3)) > 0) {
            throw new IllegalArgumentException("Hunt step budget must be positive and at most three minutes");
        }
        tickRecovery(System.nanoTime());
        if (!bot.isAutomated() || bot.getField() == null || bot.getHp() <= 0) {
            return result(Status.INVALID_CONTEXT, null, false, null);
        }
        long end = System.nanoTime() + budget.toNanos();
        OverworldAmmoSupply.Result bought = null;
        OverworldShop.Result shopVisit = null;

        if (!returnToHunt(travel, end)) {
            return result(Status.RETURN_PENDING, null, false, null);
        }
        if ((policy != null || ammo != null && OverworldAmmoSupply.needsRestock(bot, ammo))
                && (!inBackoff || System.nanoTime() - retryAfter >= 0)) {
            int huntingMap = bot.getFieldId();
            var candidates = new ArrayList<>(shops);
            while (!remaining(end).isZero()) {
                var choice = policy == null ? OverworldAmmoSupply.chooseShop(bot, ammo, candidates)
                        : OverworldShop.chooseShop(bot, policy, candidates);
                if (choice.isEmpty()) break;
                var shop = choice.orElseThrow();
                candidates.remove(shop);
                // Set before travel so a partial or interrupted trip still knows its way back.
                returnMap = huntingMap;
                recovery.interrupt();
                if (!travel.toShop(bot, shop, remaining(end)) || bot.getFieldId() != shop.mapId()) {
                    if (!returnToHunt(travel, end)) return result(Status.RETURN_PENDING, bought, false, shopVisit);
                    continue;
                }
                if (remaining(end).isZero()) return result(Status.RETURN_PENDING, bought, false, shopVisit);
                if (policy == null) {
                    bought = OverworldAmmoSupply.restock(bot, ammo, shop.npcTemplateId());
                } else {
                    shopVisit = OverworldShop.visit(bot, policy, shop.npcTemplateId());
                    bought = shopVisit.ammo().orElse(null);
                }
                if (!returnToHunt(travel, end)) return result(Status.RETURN_PENDING, bought, false, shopVisit);
                if (shopVisit != null && (!shopVisit.trades().isEmpty() || shopVisit.status() == OverworldShop.Status.NATIVE_REJECTED)
                        || bought != null && bought.after() > bought.before()) break;
            }
            inBackoff = policy != null || OverworldAmmoSupply.needsRestock(bot, ammo);
            if (inBackoff) retryAfter = System.nanoTime() + SHOP_BACKOFF.toNanos();
        }
        if (ammo != null && OverworldAmmoSupply.stock(bot, ammo) == 0) {
            return result(Status.RESUPPLY_UNAVAILABLE, bought, false, shopVisit);
        }

        var time = remaining(end);
        if (time.isZero()) return result(Status.BUDGET_EXPIRED, bought, false, shopVisit);
        var movementBudget = time.compareTo(Duration.ofMinutes(2)) > 0 ? Duration.ofMinutes(2) : time;
        var startX = bot.getX();
        var startY = bot.getY();
        var startFoothold = bot.getFoothold();
        var target = OverworldAttackPosition.approach(bot, navigation.apply(bot), eligible, range, movementBudget).target();
        if (startX != bot.getX() || startY != bot.getY() || startFoothold != bot.getFoothold()) recovery.interrupt();
        if (target.isEmpty()) return result(Status.NO_ATTACK_POSITION, bought, false, shopVisit);
        var field = bot.getField();
        if (field == null) return result(Status.NO_ATTACK_POSITION, bought, false, shopVisit);
        ServerExecutor.lockExecutor(field);
        try {
            var mob = target.orElseThrow();
            if (bot.getField() != field || !eligible.test(mob)
                    || !OverworldAttackPosition.canAttack(bot, mob, range)) {
                return result(Status.NO_ATTACK_POSITION, bought, false, shopVisit);
            }
            if (remaining(end).isZero()) return result(Status.BUDGET_EXPIRED, bought, false, shopVisit);
            int lv = bot.getLevel();
            int xp = bot.getCharacterStat().getExp();
            recovery.interrupt();
            if (!attack.execute(bot, mob)) return result(Status.ATTACK_REJECTED, bought, false, shopVisit);
            return result(Status.ATTACKED, bought, bot.getLevel() > lv || bot.getCharacterStat().getExp() > xp, shopVisit);
        } finally {
            ServerExecutor.unlockExecutor(field);
        }
    }

    private boolean returnToHunt(Travel travel, long end) throws InterruptedException {
        if (returnMap == null) return true;
        int map = returnMap;
        var time = remaining(end);
        if (bot.getFieldId() != map) recovery.interrupt();
        if (bot.getFieldId() != map && (time.isZero()
                || !travel.toMap(bot, map, time) || bot.getFieldId() != map)) return false;
        returnMap = null;
        return true;
    }

    private static Duration remaining(long end) {
        return Duration.ofNanos(Math.max(0, end - System.nanoTime()));
    }

    private static Step result(Status status, OverworldAmmoSupply.Result supply, boolean earnedXp,
                               OverworldShop.Result shop) {
        return new Step(status, Optional.ofNullable(supply), earnedXp, Optional.ofNullable(shop));
    }
}
