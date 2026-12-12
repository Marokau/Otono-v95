package kinoko.bot;

import kinoko.provider.ItemProvider;
import kinoko.provider.MapProvider;
import kinoko.provider.SkillProvider;
import kinoko.provider.StringProvider;
import kinoko.server.node.Client;
import kinoko.world.field.Field;
import kinoko.world.user.User;
import kinoko.world.user.stat.CharacterTemporaryStat;
import kinoko.world.user.stat.TemporaryStatOption;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static kinoko.bot.CrewRecovery.Outcome.*;
import static org.junit.jupiter.api.Assertions.*;

class CrewRecoveryTest {
    private static final int POTION_ITEM = KpqCrewPreparation.GINGER_ALE;
    private static final int CURE = LpqCrewPreparation.ALL_CURE;
    private CrewChannel channel;
    private Field field;
    private User bot;
    private CrewRecovery recovery;

    @BeforeAll
    static void providers() {
        MapProvider.initialize();
        ItemProvider.initialize();
        SkillProvider.initialize();
        StringProvider.initialize();
    }

    @BeforeEach
    void setup() {
        field = new Field(null, MapProvider.getMapInfo(104000000).orElseThrow());
        channel = new CrewChannel(null);
        var client = new Client(null, channel, true);
        var role = KpqCrewPreparation.Role.MAGE;
        bot = new User(client, KpqCrewPreparation.create(1, 876541, "RecoveryTest", role));
        client.setUser(bot);
        bot.setField(field);
        KpqCrewPreparation.equip(bot, role);
        KpqCrewPreparation.supply(bot, CURE, 5);
        recovery = new CrewRecovery(bot, CrewRecovery.DEFAULT);
    }

    @AfterEach
    void cleanup() {
        CrewMotion.cancel(bot);
        field.getFieldEventFuture().cancel(true);
        channel.finishAndReleaseAll();
    }

    @Test
    void hpDrainDuringMovementConsumesRealStockWithoutCancellingTheRoute() {
        CrewMotion.knockback(bot, 1);
        assertTrue(CrewMotion.isMoving(bot));
        int stock = count(POTION_ITEM);
        bot.setHp(1);  // No hit event: exercise ordinary HP loss.
        assertEquals(CrewRecovery.Outcome.POTION, recovery.tick(1000));
        assertTrue(bot.getHp() > 1);
        assertEquals(stock - 1, count(POTION_ITEM));
        assertTrue(CrewMotion.isMoving(bot));
        bot.setHp(1);
        assertEquals(READY, recovery.tick(1999));
        assertEquals(stock - 1, count(POTION_ITEM));
        assertEquals(CrewRecovery.Outcome.POTION, recovery.tick(2000));
        assertEquals(stock - 2, count(POTION_ITEM));
    }

    @Test
    void lowMpAloneUsesCarriedPotionAndEmptyStockOnlySignalsOnce() {
        int stock = count(POTION_ITEM);
        bot.setHp(bot.getMaxHp());
        bot.setMp(0);
        assertEquals(CrewRecovery.Outcome.POTION, recovery.tick(0));
        assertTrue(bot.getMp() > 0);
        assertEquals(stock - 1, count(POTION_ITEM));
        assertTrue(bot.getInventoryManager().removeItem(POTION_ITEM, count(POTION_ITEM)).isPresent());
        bot.setMp(0);
        assertEquals(NO_POTION, recovery.tick(1000));
        assertEquals(READY, recovery.tick(2000));
        assertEquals(0, bot.getMp());
    }

    @Test
    void newlyAppliedAndReappliedAilmentsResetTheCureDelay() {
        int stock = count(CURE);
        ailment(CharacterTemporaryStat.Seal);
        assertEquals(READY, recovery.tick(0));
        ailment(CharacterTemporaryStat.Darkness);
        assertEquals(READY, recovery.tick(2000));
        assertEquals(READY, recovery.tick(3000));
        ailment(CharacterTemporaryStat.Darkness);
        assertEquals(READY, recovery.tick(3500));
        assertEquals(READY, recovery.tick(6499));
        assertEquals(ALL_CURE, recovery.tick(6500));
        assertEquals(stock - 1, count(CURE));
        assertFalse(bot.getSecondaryStat().hasOption(CharacterTemporaryStat.Seal));
        assertFalse(bot.getSecondaryStat().hasOption(CharacterTemporaryStat.Darkness));
    }

    @Test
    void nativeAllCureDoesNotWasteStockOnStunOrSlow() {
        int stock = count(CURE);
        ailment(CharacterTemporaryStat.Stun);
        ailment(CharacterTemporaryStat.Slow);
        assertEquals(READY, recovery.tick(0));
        assertEquals(READY, recovery.tick(10000));
        assertEquals(stock, count(CURE));
    }

    @Test
    void fallingCancelsMovementAndOnlyAnExternalReviveRestartsTheJob() {
        CrewMotion.knockback(bot, 1);
        assertTrue(CrewMotion.isMoving(bot));
        int stock = count(POTION_ITEM);
        bot.setHp(0);
        assertEquals(NEWLY_FALLEN, recovery.tick(1000));
        assertFalse(CrewMotion.isMoving(bot));
        assertEquals(FALLEN, recovery.tick(3000));
        assertEquals(0, bot.getHp());
        assertEquals(stock, count(POTION_ITEM));
        bot.setHp(bot.getMaxHp());  // Simulates HP restored by a separate native revive action.
        assertEquals(REVIVED, recovery.tick(4000));
        assertEquals(READY, recovery.tick(4100));
    }

    @Test
    void criticalHpWinsButRoutineRecoveryDoesNotStarveADueCure() {
        ailment(CharacterTemporaryStat.Poison);
        assertEquals(READY, recovery.tick(0));
        bot.setHp(1);
        assertEquals(CrewRecovery.Outcome.POTION, recovery.tick(3000));
        assertTrue(bot.getSecondaryStat().hasOption(CharacterTemporaryStat.Poison));
        assertEquals(READY, recovery.tick(3999));
        bot.setHp(bot.getMaxHp() * 2 / 5);
        assertEquals(ALL_CURE, recovery.tick(4000));
        assertFalse(bot.getSecondaryStat().hasOption(CharacterTemporaryStat.Poison));
    }

    @Test
    void exhaustedCuresNeverRemoveTheAilmentOrSuspendTheJob() {
        assertTrue(bot.getInventoryManager().removeItem(CURE, count(CURE)).isPresent());
        ailment(CharacterTemporaryStat.Weakness);
        assertEquals(READY, recovery.tick(0));
        var result = recovery.tick(3000);
        assertEquals(NO_CURE, result);
        assertTrue(result.allowsJob());
        assertEquals(READY, recovery.tick(4000));
        assertTrue(bot.getSecondaryStat().hasOption(CharacterTemporaryStat.Weakness));
    }

    private int count(int itemId) {
        return bot.getInventoryManager().getItemCount(itemId);
    }

    private void ailment(CharacterTemporaryStat stat) {
        bot.setTemporaryStat(stat, TemporaryStatOption.of(1, 1, 30000));
    }
}
