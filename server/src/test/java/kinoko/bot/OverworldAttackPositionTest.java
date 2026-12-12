package kinoko.bot;

import kinoko.provider.ItemProvider;
import kinoko.provider.MapProvider;
import kinoko.provider.MobProvider;
import kinoko.provider.SkillProvider;
import kinoko.provider.StringProvider;
import kinoko.script.party.KerningPQ;
import kinoko.server.node.Client;
import kinoko.server.node.ServerExecutor;
import kinoko.world.field.Field;
import kinoko.world.field.mob.Mob;
import kinoko.world.user.User;
import kinoko.world.user.stat.CharacterTemporaryStat;
import kinoko.world.user.stat.TemporaryStatOption;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static kinoko.bot.OverworldAttackPosition.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class OverworldAttackPositionTest {
    private static final OverworldAttackPosition.Range RANGED =
            new OverworldAttackPosition.Range(95, 250, 55);
    private static final OverworldAttackPosition.Range MELEE =
            new OverworldAttackPosition.Range(0, 65, 20);
    private User user;
    private Field field;
    private CrewNavigation graph;

    @BeforeAll static void providers() {
        MapProvider.initialize();
        ItemProvider.initialize();
        SkillProvider.initialize();
        StringProvider.initialize();
        MobProvider.initialize();
    }

    @BeforeEach void create() {
        var data = KpqCrewPreparation.create(481, 481, "PositionTest", KpqCrewPreparation.Role.ARCHER);
        var client = new Client(null, new CrewChannel(null), true);
        user = new User(client, data);
        client.setUser(user);
        var map = MapProvider.getMapInfo(KerningPQ.LOBBY).orElseThrow();
        field = new Field(null, map);
        user.setField(field);
        graph = new CrewNavigation(map, MapProvider.getPhysicsConstants(), 100, 100);
        place(-174, 165);
    }

    @AfterEach void cleanup() {
        CrewMotion.cancel(user);
        field.getFieldEventFuture().cancel(true);
        ((CrewChannel) user.getClient().getChannel()).finishAndReleaseAll();
    }

    @Test void retreatsFromAProjectileDeadZoneAndUsesAnActualGroundedPose() throws Exception {
        Mob target = mob(-174, 165);
        assertFalse(OverworldAttackPosition.canAttack(user, target, RANGED));
        var result = OverworldAttackPosition.approach(user, graph, m -> true, RANGED, Duration.ofSeconds(7));
        assertEquals(READY, result.status());
        assertSame(target, result.target().orElseThrow());
        assertTrue(OverworldAttackPosition.canAttack(user, target, RANGED));
        assertSame(field, user.getField());
        assertTrue(Math.abs(user.getX() - target.getX()) >= 95);
        KpqCrewPreparation.equip(user, KpqCrewPreparation.Role.ARCHER);
        int arrows = user.getInventoryManager().getItemCount(KpqCrewPreparation.BOW_ARROW), hp = target.getHp();
        assertTrue(CrewActions.attack(user, target, KpqCrewPreparation.Role.ARCHER));
        assertEquals(arrows - 2, user.getInventoryManager().getItemCount(KpqCrewPreparation.BOW_ARROW));
        assertTrue(target.getHp() < hp, "The native attack handler must accept the resulting position");
    }

    @Test void selectsReachableTargetInsteadOfACloserWrongHeightOne() throws Exception {
        var impossible = mob(-174, 165);
        impossible.setY(5000);
        var reachable = mob(-174, -105);
        var result = OverworldAttackPosition.approach(user, graph, m -> true, MELEE, Duration.ofSeconds(10));
        assertEquals(READY, result.status());
        assertSame(reachable, result.target().orElseThrow());
        assertEquals(-105, user.getY());
        assertFalse(OverworldAttackPosition.canAttack(user, impossible, MELEE));
    }

    @Test void reroutesWhenFirstTargetMovesDuringNativeTravel() throws Exception {
        var original = mob(-5, 165);
        var alternate = mob(-174, -105);
        var moved = new CountDownLatch(1);
        Thread watcher = Thread.startVirtualThread(() -> {
            try {
                long until = System.nanoTime() + Duration.ofSeconds(8).toNanos();
                while (!CrewMotion.isMoving(user) && until - System.nanoTime() > 0) Thread.sleep(5);
                if (CrewMotion.isMoving(user)) {
                    ServerExecutor.lockExecutor(field);
                    try {
                        original.setY(5000);
                        moved.countDown();
                    } finally {
                        ServerExecutor.unlockExecutor(field);
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            var result = OverworldAttackPosition.approach(user, graph, m -> true, MELEE, Duration.ofSeconds(12));
            assertTrue(moved.await(1, TimeUnit.SECONDS));
            assertEquals(READY, result.status());
            assertSame(alternate, result.target().orElseThrow());
            assertFalse(OverworldAttackPosition.canAttack(user, original, MELEE));
        } finally {
            watcher.interrupt();
            watcher.join();
        }
    }

    @Test void impossibleAndEmptyTargetsAreDifferentAndDoNotStartMovement() throws Exception {
        assertEquals(NO_TARGET, OverworldAttackPosition.approach(user, graph, m -> true, MELEE,
                Duration.ofSeconds(5)).status());
        var mob = mob(-174, 165);
        mob.setY(5000);
        assertEquals(NO_REACHABLE_POSITION, OverworldAttackPosition.approach(user, graph, m -> true,
                MELEE, Duration.ofSeconds(5)).status());
        assertFalse(CrewMotion.isMoving(user));
    }

    @Test void boundedBudgetCancelsAnOwnedStunnedRoute() throws Exception {
        mob(-174, -105);
        user.setTemporaryStat(CharacterTemporaryStat.Stun, TemporaryStatOption.of(1, 0, 10000));
        var result = OverworldAttackPosition.approach(user, graph, m -> true, MELEE, Duration.ofMillis(500));
        assertEquals(TIME_BUDGET_EXHAUSTED, result.status());
        assertFalse(CrewMotion.isMoving(user));
        assertEquals(165, user.getY());
    }

    @Test void approachesFromMechanicZonePortalUsingTheNativeMap() throws Exception {
        field.getFieldEventFuture().cancel(true);
        var map = MapProvider.getMapInfo(310030100).orElseThrow();
        field = new Field(null, map);
        user.setField(field);
        graph = new CrewNavigation(map, MapProvider.getPhysicsConstants(), 100, 100);
        var portal = map.getPortalInfos().stream().filter(p -> p.getX() == -1977 && p.getY() == -12).findFirst().orElseThrow();
        user.getCharacterStat().setPosMap(map.getMapId());
        user.getCharacterStat().setPortal((byte) portal.getPortalId());
        user.setX(-1977);
        user.setY(-12);
        user.setFoothold(field.getFootholdBelow(user.getX(), user.getY()).map(fh -> fh.getSn()).orElse(0));
        assertEquals(0, user.getFoothold());
        user.getCharacterStat().setPortal((byte) 254);
        assertFalse(CrewMotion.settlePortalSupport(user), "No correction without matching native portal provenance");
        assertEquals(-12, user.getY());
        user.getCharacterStat().setPortal((byte) portal.getPortalId());
        for (var life : map.getLifeInfos()) {
            if (life.getLifeType() != kinoko.provider.map.LifeType.MOB || life.getTemplateId() != 1150001) continue;
            var enemy = new Mob(MobProvider.getMobTemplate(life.getTemplateId()).orElseThrow(),
                    null, life.getX(), life.getCy(), life.getFh());
            field.getMobPool().addMob(enemy);
        }
        assertFalse(field.getMobPool().isEmpty());
        var result = OverworldAttackPosition.approach(user, graph, enemy -> enemy.getTemplateId() == 1150001,
                RANGED, Duration.ofSeconds(10));
        assertEquals(READY, result.status(), "Native portal arrival must lead to a legal firing position; current foothold="
                + user.getFoothold() + ", position=" + user.getX() + "," + user.getY()
                + ", near support=" + field.getFootholdBelow(-1977, -24).map(fh -> fh.getYFromX(-1977)));
        assertTrue(OverworldAttackPosition.canAttack(user, result.target().orElseThrow(), RANGED));
        assertSame(field, user.getField());
    }

    private void place(int x, int y) {
        var floor = field.getFootholdBelow(x, y - 1).orElseThrow();
        user.setX(x);
        user.setY(floor.getYFromX(x));
        user.setFoothold(floor.getSn());
    }

    private Mob mob(int x, int y) {
        var floor = field.getFootholdBelow(x, y - 1).orElseThrow();
        var mob = new Mob(MobProvider.getMobTemplate(9300003).orElseThrow(), null, x, y, floor.getSn());
        field.getMobPool().addMob(mob);
        return mob;
    }
}
