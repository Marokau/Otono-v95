package kinoko.bot;

import kinoko.provider.ItemProvider;
import kinoko.provider.MapProvider;
import kinoko.provider.SkillProvider;
import kinoko.provider.StringProvider;
import kinoko.server.node.Client;
import kinoko.world.field.Field;
import kinoko.world.user.User;
import org.junit.jupiter.api.*;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class OverworldPassiveRecoveryTest {
    private Field field;
    private CrewChannel channel;
    private User bot;
    private OverworldPassiveRecovery recovery;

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
        bot = user(true);
        recovery = new OverworldPassiveRecovery(bot);
    }

    private User user(boolean automated) {
        var client = new Client(null, channel, automated);
        var user = new User(client,
                KpqCrewPreparation.create(1, 810001, "RecoveryTest", KpqCrewPreparation.Role.MAGE));
        client.setUser(user);
        user.setField(field);
        var point = new CrewNavigation(field.getMapInfo(), MapProvider.getPhysicsConstants(), 100, 100)
                .points().stream().filter(p -> p.foothold() != 0 && p.motion() == CrewNavigation.Motion.WALK)
                .findFirst().orElseThrow();
        user.setX(point.x());
        user.setY(point.y());
        user.setFoothold(point.foothold());
        user.validateStat();
        user.setHp(50);
        user.setMp(0);
        return user;
    }

    @AfterEach
    void tearDown() {
        CrewMotion.cancel(bot);
        field.getFieldEventFuture().cancel(true);
        channel.finishAndReleaseAll();
    }

    @Test
    void sharedHuntIdleRegenNeedsNoClient() {
        var hunt = new OverworldHunt(bot);
        hunt.tickRecovery(0);
        hunt.tickRecovery(TimeUnit.MILLISECONDS.toNanos(9_999));
        stats(50, 0);
        hunt.tickRecovery(TimeUnit.SECONDS.toNanos(10));
        stats(60, 3);
        hunt.tickRecovery(TimeUnit.SECONDS.toNanos(20));
        stats(70, 6);
    }

    @Test
    void walkingAndAirborneInterruptBothClocks() {
        tick(0);
        bot.setX(bot.getX() + 5);
        tick(5);
        int floor = bot.getFoothold();
        bot.setFoothold(0);
        tick(10);
        stats(50, 0);
        bot.setFoothold(floor);
        tick(11);
        tick(12);
        tick(21);
        stats(50, 0);
        tick(22);
        stats(60, 3);
    }

    @Test
    void attackAndDamageInterruptBothClocks() {
        tick(0);
        recovery.interrupt();
        tick(9);
        tick(10);
        stats(50, 0);
        bot.setHp(40);
        tick(17);
        tick(18);
        tick(20);
        stats(40, 0);
        tick(28);
        stats(50, 3);
    }

    @Test
    void swimmingMapDisallowsStandingHpAndMapChangeResetsTimers() {
        var water = new Field(null, MapProvider.getMapInfo(230010000).orElseThrow());
        try {
            assertTrue(water.getMapInfo().isSwim(), "expected swimming field");
            tick(0);
            tick(9);
            bot.setField(water);
            tick(10);
            stats(50, 0);
            tick(20);
            stats(50, 0);
        } finally {
            bot.setField(field);
            water.getFieldEventFuture().cancel(true);
        }
    }

    @Test
    void clampsAtMaxDoesNotReviveAndDoesNotBurst() {
        bot.setHp(bot.getMaxHp() - 2);
        bot.setMp(bot.getMaxMp() - 1);
        tick(0);
        tick(90);
        stats(bot.getMaxHp(), bot.getMaxMp());
        bot.setHp(0);
        bot.setMp(0);
        tick(100);
        tick(110);
        stats(0, 0);
        bot.setHp(50);
        tick(120);
        stats(50, 0);
        tick(130);
        stats(60, 3);
        tick(200);
        stats(70, 6);
    }

    @Test
    void ignoresPlayerCharacters() {
        var human = user(false);
        var timer = new OverworldPassiveRecovery(human);
        timer.tick(0);
        timer.tick(TimeUnit.SECONDS.toNanos(30));
        assertEquals(50, human.getHp());
        assertEquals(0, human.getMp());
    }

    @Test
    void stationaryRopeCanRecoverButClimbingResetsWindow() {
        bot.setFoothold(-1);
        bot.setMoveAction(16);
        tick(0);
        bot.setY(bot.getY() - 1);
        tick(5);
        tick(10);
        stats(50, 0);
        tick(20);
        stats(60, 3);
    }

    @Test
    void mechanicalChairUsesListedRecoveryWithoutDoubleCounting() {
        int chair = 3010154;
        var seat = ItemProvider.getItemInfo(chair).orElseThrow().createItem(bot.getCharacterData().getNextItemSn());
        assertTrue(bot.getInventoryManager().addItem(seat).isPresent());
        bot.setPortableChairId(chair);
        tick(0);
        tick(10);
        stats(85, 10);
    }

    private void tick(long seconds) {
        recovery.tick(TimeUnit.SECONDS.toNanos(seconds));
    }

    private void stats(int hp, int mp) {
        assertEquals(hp, bot.getHp(), "HP");
        assertEquals(mp, bot.getMp(), "MP");
    }
}
