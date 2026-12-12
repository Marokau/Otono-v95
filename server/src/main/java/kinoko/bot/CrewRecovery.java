package kinoko.bot;

import kinoko.provider.ItemProvider;
import kinoko.provider.item.ItemSpecType;
import kinoko.provider.map.FieldOption;
import kinoko.world.user.User;
import kinoko.world.user.stat.CharacterTemporaryStat;
import kinoko.world.user.stat.TemporaryStatOption;

import java.util.EnumMap;
import java.util.Map;

/** Per-companion survival decisions, independent of quest stage or encounter.
 * Call from the bot's serialized decision tick, even while it is moving.
 */
final class CrewRecovery {
    enum Outcome {
        INACTIVE, BUSY, READY, POTION, ALL_CURE, NO_POTION, NO_CURE, NEWLY_FALLEN, FALLEN, REVIVED;

        boolean allowsJob() {
            return this == READY || this == NO_POTION || this == NO_CURE || this == REVIVED;
        }
    }

    record Policy(int hpPercent, int mpPercent, long itemIntervalMs, long cureDelayMs, int minMp) {
        Policy(int hpPercent, int mpPercent, long itemIntervalMs, long cureDelayMs) {
            this(hpPercent, mpPercent, itemIntervalMs, cureDelayMs, 0);
        }
        Policy {
            if (hpPercent < 0 || hpPercent > 100 || mpPercent < 0 || mpPercent > 100
                    || itemIntervalMs <= 0 || cureDelayMs < 0 || minMp < 0) {
                throw new IllegalArgumentException("Invalid recovery policy");
            }
        }
    }

    static final Policy DEFAULT = new Policy(50, 25, 1000, 3000);

    private static final Map<CharacterTemporaryStat, ItemSpecType> NATIVE_CURE_STATS = Map.of(
            CharacterTemporaryStat.Poison, ItemSpecType.poison,
            CharacterTemporaryStat.Seal, ItemSpecType.seal,
            CharacterTemporaryStat.Darkness, ItemSpecType.darkness,
            CharacterTemporaryStat.Weakness, ItemSpecType.weakness,
            CharacterTemporaryStat.Curse, ItemSpecType.curse);

    private static final int CRITICAL_HP_PERCENT = 20;

    private record Observed(TemporaryStatOption option, long since) {}

    private final User bot;
    private final Policy policy;
    private final Map<CharacterTemporaryStat, Observed> ailments = new EnumMap<>(CharacterTemporaryStat.class);
    private long lastConsumedAt;
    private boolean consumed;
    private boolean fallen;
    private boolean warnedPotion;
    private boolean warnedCure;

    CrewRecovery(User bot, Policy policy) {
        this.bot = bot;
        this.policy = policy;
    }

    /** Time is monotonic milliseconds from the caller's decision clock. */
    Outcome tick(long now) {
        if (!bot.isAutomated() || bot.getField() == null || !bot.getClient().getChannel().isActive()
                || bot.getClient().getUser() != bot) return Outcome.INACTIVE;
        if (bot.getHp() <= 0) {
            CrewMotion.cancel(bot);
            if (fallen) return Outcome.FALLEN;
            fallen = true;
            CrewLifePose.publishLifePose(bot, true);
            ailments.clear();
            return Outcome.NEWLY_FALLEN;
        }
        if (fallen) {
            fallen = false;
            CrewLifePose.publishLifePose(bot, false);
            return Outcome.REVIVED; // The native revive/respawn already happened; never set HP here.
        }
        boolean cureDue = observeAilments(now);
        if (bot.hasDialog()) return Outcome.BUSY;
        if (consumed && now - lastConsumedAt < policy.itemIntervalMs()) {
            return Outcome.READY;
        }
        boolean low = below(bot.getHp(), bot.getMaxHp(), policy.hpPercent())
                || below(bot.getMp(), bot.getMaxMp(), policy.mpPercent())
                || bot.getMp() < Math.min(bot.getMaxMp(), policy.minMp());
        boolean hasPotion = canUse(KpqCrewPreparation.GINGER_ALE);
        boolean hasCure = canUse(LpqCrewPreparation.ALL_CURE);
        if (hasPotion || !low) warnedPotion = false;
        if (hasCure || ailments.isEmpty()) warnedCure = false;
        boolean critical = below(bot.getHp(), bot.getMaxHp(), Math.min(policy.hpPercent(), CRITICAL_HP_PERCENT));
        if (critical && hasPotion && CrewActions.potion(bot)) return consumed(now, Outcome.POTION);
        if (cureDue && hasCure && CrewActions.allCure(bot)) return consumed(now, Outcome.ALL_CURE);
        if (low && hasPotion && CrewActions.potion(bot)) return consumed(now, Outcome.POTION);
        if (low && !hasPotion && !warnedPotion) {
            warnedPotion = true;
            return Outcome.NO_POTION;
        }
        if (cureDue && !hasCure && !warnedCure) {
            warnedCure = true;
            return Outcome.NO_CURE;
        }
        return Outcome.READY;
    }

    private Outcome consumed(long now, Outcome outcome) {
        lastConsumedAt = now;
        consumed = true;
        return outcome;
    }

    private boolean canUse(int itemId) {
        var field = bot.getField();
        return (!field.hasFieldOption(FieldOption.STATCHANGEITEMCONSUMELIMIT)
                || field.getMapInfo().getAllowedItems().contains(itemId))
                && bot.getInventoryManager().getItemCount(itemId) > 0;
    }

    private boolean observeAilments(long now) {
        var cure = ItemProvider.getItemInfo(LpqCrewPreparation.ALL_CURE).orElse(null);
        long newest = Long.MIN_VALUE;
        for (var entry : NATIVE_CURE_STATS.entrySet()) {
            var stat = entry.getKey();
            var secondary = bot.getSecondaryStat();
            if (cure == null || !cure.getItemSpecs().containsKey(entry.getValue()) || !secondary.hasOption(stat)) {
                ailments.remove(stat);
                continue;
            }
            var option = secondary.getOption(stat);
            var prior = ailments.get(stat);
            if (prior == null || prior.option() != option) {
                prior = new Observed(option, now);
                ailments.put(stat, prior);
            }
            newest = Math.max(newest, prior.since());
        }
        return !ailments.isEmpty() && now - newest >= policy.cureDelayMs();
    }

    private static boolean below(int current, int max, int percent) {
        return max > 0 && current * 100L < max * (long) percent;
    }
}
