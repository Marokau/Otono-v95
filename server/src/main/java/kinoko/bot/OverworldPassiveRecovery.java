package kinoko.bot;

import kinoko.provider.ItemProvider;
import kinoko.provider.item.ItemInfoType;
import kinoko.server.node.ServerExecutor;
import kinoko.world.field.Field;
import kinoko.world.user.User;

import java.time.Duration;

/** Baseline natural recovery for headless overworld bots; not a player handler. */
final class OverworldPassiveRecovery {
    private static final long PERIOD = Duration.ofSeconds(10).toNanos();
    private static final int BASE_HP = 10;
    private static final int BASE_MP = 3;
    private final User bot;
    private final Clock hp = new Clock();
    private final Clock mp = new Clock();
    private Field previousField;
    private int x, y, foothold, previousHp;

    OverworldPassiveRecovery(User bot) {
        this.bot = bot;
    }

    /** Calls belong to the serialized overworld bot loop, with a monotonic time source. */
    void tick(long now) {
        var field = bot.getField();
        if (!bot.isAutomated() || field == null) {
            reset();
            return;
        }
        ServerExecutor.lockExecutor(field);
        try {
            if (bot.getField() != field || bot.getClient().getUser() != bot
                    || !bot.getClient().getChannel().isActive() || bot.getHp() <= 0) {
                reset();
                return;
            }
            boolean sameField = previousField == field;
            if (!sameField) reset();
            boolean stationary = !sameField || (x == bot.getX() && y == bot.getY()
                    && foothold == bot.getFoothold() && previousHp <= bot.getHp());
            int action = bot.getMoveAction() & ~1;
            boolean hanging = bot.getFoothold() < 0 && (action == 14 || action == 16);
            boolean grounded = bot.getFoothold() > 0 && action != 6;
            boolean eligible = stationary && (grounded || hanging) && !CrewMotion.isMoving(bot)
                    && !field.getMapInfo().isSwim() && !field.getMapInfo().isFly();
            int hpAmount = BASE_HP, mpAmount = BASE_MP;
            int chair = bot.getPortableChairId();
            if (grounded && chair > 0 && bot.getInventoryManager().getItemCount(chair) > 0) {
                var info = ItemProvider.getItemInfo(chair).orElse(null);
                if (info != null) {
                    // Provisional comparison: a displayed chair rate replaces rather than stacks.
                    int seatHp = info.getInfo(ItemInfoType.recoveryHP);
                    int seatMp = info.getInfo(ItemInfoType.recoveryMP);
                    if (seatHp > 0) hpAmount = seatHp;
                    if (seatMp > 0) mpAmount = seatMp;
                }
            }
            if (hp.due(now, eligible && bot.getHp() < bot.getMaxHp())) bot.addHp(hpAmount);
            if (mp.due(now, eligible && bot.getMp() < bot.getMaxMp())) bot.addMp(mpAmount);
            previousField = field;
            x = bot.getX();
            y = bot.getY();
            foothold = bot.getFoothold();
            previousHp = bot.getHp();
        } finally {
            ServerExecutor.unlockExecutor(field);
        }
    }

    /** Explicit interruptions also cover attacks or out-and-back walks between samples. */
    void interrupt() {
        hp.active = false;
        mp.active = false;
    }

    private void reset() {
        previousField = null;
        interrupt();
    }

    private static final class Clock {
        private boolean active;
        private long started;

        boolean due(long now, boolean eligible) {
            if (!eligible) {
                active = false;
                return false;
            }
            if (!active) {
                active = true;
                started = now;
                return false;
            }
            if (now - started < PERIOD) return false;
            started = now; // Never award a burst after an idle or delayed decision loop.
            return true;
        }
    }
}
