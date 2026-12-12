package kinoko.bot;

import kinoko.provider.MapProvider;
import kinoko.provider.ReactorProvider;
import kinoko.provider.map.MapInfo;
import kinoko.server.ServerConfig;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.script.party.EllinPoisonStage;
import kinoko.world.GameConstants;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class EllinCrewPuzzlesTest {
    @Test void installedPoisonGateHasAReachableCrewDepositSpot() {
        providers();
        var map = map(930000200);
        var instance = new Instance(29, 300030100, null, Instant.now().plusSeconds(1800));
        var field = InstanceFieldStorage.from(instance, List.of(map)).getFieldById(map.getMapId()).orElseThrow();
        var gate = field.getReactorPool().getByTemplateId(EllinPoisonStage.THORNBUSH).orElseThrow();
        var graph = graph(map);
        var start = map.getPortalByName("sp").orElseThrow();
        assertTrue(reachable(graph, start.getX(), start.getY(), point ->
                point.motion() == CrewNavigation.Motion.WALK
                && Math.abs(point.x() - gate.getX()) <= 180 && Math.abs(point.y() - gate.getY()) <= 180
                && EllinCrewPuzzles.validGateStand(field, point.x(), point.y())));
    }

    @Test void installedStoneBoxHasAPhysicalPathFromTheJumpStageSpawn() {
        providers();
        var map = map(930000500);
        var graph = graph(map);
        var spawn = map.getPortalByName("sp").orElseThrow();
        var box = map.getReactorInfos().stream().filter(reactor -> reactor.getTemplateId() == 3002001).findFirst().orElseThrow();
        assertTrue(reachable(graph, spawn.getX(), spawn.getY(), point ->
                Math.abs(point.x() - box.getX()) <= 75 && Math.abs(point.y() - box.getY()) <= 65));
    }

    @Test void nativeBugCanWalkFromItsSpawnIntoTheTreeLandingRegion() {
        providers();
        var map = map(930000200);
        var instance = new Instance(30, 300030100, null, Instant.now().plusSeconds(1800));
        var field = InstanceFieldStorage.from(instance, List.of(map)).getFieldById(map.getMapId()).orElseThrow();
        var tree = field.getReactorPool().getByTemplateId(EllinPoisonStage.TREE).orElseThrow();
        final var bugs = map.getLifeInfos().stream().filter(life -> life.getTemplateId() == EllinPoisonStage.STONE_BUG).toList();
        assertTrue(bugs.stream().anyMatch(spawn -> {
            int x = spawn.getX(), y = spawn.getY();
            for (int step = 0; step < 100 && x != tree.getX(); step++) {
                final int atX = x;
                int landing = field.getFootholdBelow(x, y - GameConstants.DROP_HEIGHT).map(fh -> fh.getYFromX(atX)).orElse(y);
                if (EllinPoisonStage.isTreeLanding(field, x, landing)) return true;
                int next = x + Integer.signum(tree.getX() - x) * Math.min(33, Math.abs(tree.getX() - x));
                var floor = field.getFootholdBelow(next, y - 22).orElse(null);
                if (floor == null || Math.abs(floor.getYFromX(next) - y) > 30) return false;
                x = next;
                y = floor.getYFromX(next);
            }
            return false;
        }));
    }

    private static boolean reachable(CrewNavigation graph, int x, int y, Predicate<CrewNavigation.Point> condition) {
        int from = graph.groundNode(x, y).orElseThrow();
        var points = graph.points();
        return IntStream.range(0, points.size()).anyMatch(i ->
                condition.test(points.get(i)) && (from == i || !graph.route(from, i).isEmpty()));
    }

    private static CrewNavigation graph(MapInfo map) {
        return new CrewNavigation(map, MapProvider.getPhysicsConstants(), 100, 100);
    }

    private static MapInfo map(int id) { return MapProvider.getMapInfo(id).orElseThrow(); }

    private static void providers() {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY, "Map.wz")), "Requires installed v95 WZ");
        MapProvider.initialize();
        ReactorProvider.initialize();
    }
}
