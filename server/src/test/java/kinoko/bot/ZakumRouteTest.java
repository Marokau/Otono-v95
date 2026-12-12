package kinoko.bot;

import kinoko.provider.ItemProvider;
import kinoko.provider.MapProvider;
import kinoko.provider.MobProvider;
import kinoko.script.party.ZakumBattle;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.server.node.ChannelServerNode;
import kinoko.server.node.Client;
import kinoko.server.node.ServerExecutor;
import kinoko.world.field.mob.Mob;
import kinoko.world.user.Account;
import kinoko.world.user.User;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class ZakumRouteTest {
    @BeforeAll static void providers() {
        MapProvider.initialize(); MobProvider.initialize(); ItemProvider.initialize(); kinoko.provider.ReactorProvider.initialize();
    }

    private static InstanceFieldStorage altar(int id) {
        var instance = new Instance(id, ZakumBattle.LOBBY, null, Instant.now().plusSeconds(60));
        var storage = InstanceFieldStorage.from(instance, List.of(MapProvider.getMapInfo(ZakumBattle.ALTAR).orElseThrow()));
        instance.setFieldStorage(storage);
        instance.setVariable("zakum", "1");
        return storage;
    }

    private static Mob body(int id) {
        return new Mob(MobProvider.getMobTemplate(id).orElseThrow(), null, -10, -217, 0);
    }

    @Test void liveBodyStopsQueuedCrossingAndLeavesAnEscapeIfDisplaced() throws Exception {
        var field = altar(27101).getFieldById(ZakumBattle.ALTAR).orElseThrow();
        var graph = new CrewNavigation(field.getMapInfo(), MapProvider.getPhysicsConstants(), 100, 100);
        var boss = body(8800000);
        var bounds = CrewEncounters.bounds(boss);
        var entry = field.getPortalByName("sp").orElseThrow();
        var from = graph.groundNode(entry.getX(), -213).orElseThrow();
        var right = graph.groundNode(400, -213).orElseThrow();
        assertFalse(graph.route(from, right).isEmpty(), "Arm-phase route really crosses the map");
        var p = graph.points().get(from);
        try (var ignored = new Fixture(field, 27101)) {
            User bot = ignored.bot;
            place(bot, p);
            java.util.concurrent.CompletableFuture<Boolean> move;
            ServerExecutor.lockExecutor(field);
            try {
                move = CrewMotion.moveTo(bot, graph, right, null, point -> ZakumRoute.allowsNextFrame(bot, point));
                assertFalse(move.isDone());
                field.getMobPool().addMob(boss);
            } finally { ServerExecutor.unlockExecutor(field); }
            assertFalse(move.get(12, TimeUnit.SECONDS), "The active route must stop when the body appears");
            assertTrue(ZakumRoute.clear(bounds, bot.getX()));
            assertTrue(bot.getX() < bounds.getCenterX());
            assertFalse(CrewMotion.isMoving(bot));
            int x = bounds.getLeft() + 10;
            assertTrue(ZakumRoute.allowedX(bounds, x, x-1));
            assertFalse(ZakumRoute.allowedX(bounds, x, x+1));
        }
    }

    @Test void nativeUpperPortalIsReachableOnEachFlankAndOnlyWorksFromItsPlatform() throws Exception {
        var field = altar(27102).getFieldById(ZakumBattle.ALTAR).orElseThrow();
        for (int[] speedJump : List.of(new int[]{100,100}, new int[]{140,123})) {
            var graph = new CrewNavigation(field.getMapInfo(), MapProvider.getPhysicsConstants(), speedJump[0], speedJump[1]);
            try (var f = new Fixture(field, 27102)) {
                for (var floorX : List.of(-400, 500)) {
                    for (int phase=8800000; phase<=8800002; phase++) {
                        var bounds = CrewEncounters.bounds(body(phase));
                        var entry = ZakumRoute.entry(field, bounds, floorX).orElseThrow();
                        var exit = ZakumRoute.exit(field, entry).orElseThrow();
                        int start = graph.groundNode(floorX, -220).orElseThrow();
                        int approach = ZakumRoute.landingNode(graph, entry).orElseThrow();
                        int landing = ZakumRoute.landingNode(graph, exit).orElseThrow();
                        var route = graph.route(start, approach, ZakumRoute.lane(bounds, floorX));
                        assertFalse(route.isEmpty(), "There must be a physical approach: " + entry + " from " + graph.points().get(start));
                        place(f.bot, graph.points().get(start));
                        assertFalse(ZakumRoute.usePortal(f.bot, graph, bounds, entry), "Not from below the portal");
                        place(f.bot, graph.points().get(approach));
                        assertTrue(ZakumRoute.usePortal(f.bot, graph, bounds, entry));
                        var arrival = graph.points().get(landing);
                        assertEquals(arrival.x(), f.bot.getX());
                        assertEquals(arrival.y(), f.bot.getY());
                        assertEquals(arrival.foothold(), f.bot.getFoothold());
                        assertTrue(ZakumRoute.clear(bounds, arrival.x()));
                        assertSame(field, f.bot.getField());
                    }
                }
            }
        }
    }


    @Test void anArmPhaseTorsoBlocksTheFloorShortcutBeforeAnyActiveBodyExists() throws Exception {
        var storage = altar(27103);
        var field = storage.getFieldById(ZakumBattle.ALTAR).orElseThrow();
        var altar = field.getReactorPool().getByTemplateId(2111001).orElseThrow();
        var graph = new CrewNavigation(field.getMapInfo(), MapProvider.getPhysicsConstants(), 100, 100);
        int left = graph.groundNode(-400, -220).orElseThrow();
        int right = graph.groundNode(500, -220).orElseThrow();
        assertTrue(ZakumRoute.hazard(field).isEmpty(), "The empty altar is not restricted");
        try (var f = new Fixture(field, 27103)) {
            place(f.bot, graph.points().get(left));
            storage.getInstance().setVariable("dormant_body", "912");
            var bounds = ZakumRoute.hazard(field).orElseThrow();
            assertEquals(altar.getX(), ZakumBattle.routingTorso(field).orElseThrow().getX());
            assertTrue(ZakumRoute.livingBody(field).isEmpty());
            assertFalse(ZakumRoute.allowsNextFrame(f.bot, graph.points().get(right)));
            assertTrue(graph.route(left, right, ZakumRoute.lane(bounds,f.bot.getX())).isEmpty());
            var portal = ZakumRoute.entry(field, bounds, f.bot.getX()).orElseThrow();
            int approach = ZakumRoute.landingNode(graph, portal).orElseThrow();
            assertFalse(graph.route(left, approach, ZakumRoute.lane(bounds,f.bot.getX())).isEmpty());
            place(f.bot, graph.points().get(approach));
            assertTrue(ZakumRoute.usePortal(f.bot, graph, bounds, portal));
            assertTrue(f.bot.getX() > bounds.getCenterX());
        }
    }

    @Test void nativeUpperPlatformHasAnInwardPositionBeyondItsLedge() {
        var field = altar(27104).getFieldById(ZakumBattle.ALTAR).orElseThrow();
        var graph = new CrewNavigation(field.getMapInfo(), MapProvider.getPhysicsConstants(), 100, 100);
        var portal = field.getPortalByName("h000").orElseThrow();
        int platform = graph.points().get(ZakumRoute.landingNode(graph,portal).orElseThrow()).foothold();
        var positions = graph.points().stream().filter(p -> p.foothold()==platform)
                .mapToInt(p->ZakumRoute.edgeClearance(field,p.x(),p.foothold())).toArray();
        assertTrue(java.util.Arrays.stream(positions).anyMatch(n->n<ZakumRoute.EDGE_MARGIN));
        assertTrue(java.util.Arrays.stream(positions).anyMatch(n->n>=ZakumRoute.EDGE_MARGIN));
    }
    private static void place(User user, CrewNavigation.Point point) {
        user.setX(point.x()); user.setY(point.y()); user.setFoothold(point.foothold());
    }

    private static final class Fixture implements AutoCloseable {
        final CrewChannel channel = new CrewChannel(null);
        final User bot;
        Fixture(kinoko.world.field.Field field, int id) {
            var client = new Client(new ChannelServerNode(0, 0), channel, true);
            client.setAccount(new Account(id, "route_fixture"));
            bot = new User(client, KpqCrewPreparation.create(id, id, "RouteBot", KpqCrewPreparation.Role.SWORD, 30, ZakumBattle.LOBBY));
            client.setUser(bot);
            bot.setField(field);
        }
        @Override public void close() {
            CrewMotion.cancel(bot);
            channel.finishAndReleaseAll();
        }
    }
}