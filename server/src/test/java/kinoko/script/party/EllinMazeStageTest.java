package kinoko.script.party;

import kinoko.provider.MapProvider;
import kinoko.server.ServerConfig;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class EllinMazeStageTest {
    @Test void everySeedHasOneReachableFinishUsingTheInstalledPortalTopology() {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY, "Map.wz")), "Requires installed v95 WZ");
        MapProvider.initialize();
        final var map = MapProvider.getMapInfo(EllinForestPQ.MAZE).orElseThrow();
        for (int seed = 0; seed < 30; seed++) {
            var layout = EllinMazeStage.layout(map, seed);
            assertEquals(29, layout.size(), "14 bidirectional links plus the final exit");
            assertTrue(layout.contains("015E"));
            assertEquals(1, EllinMazeStage.destination(1, "015E", layout), "a different room cannot use the exit");
            var seen = new HashSet<Integer>();
            var queue = new ArrayDeque<Integer>();
            queue.add(1);
            while (!queue.isEmpty()) {
                int room = queue.remove();
                if (!seen.add(room)) continue;
                for (char direction : List.of('N', 'S', 'E', 'W')) {
                    var door = "%03d%c".formatted(room, direction);
                    int next = EllinMazeStage.destination(room, door, layout);
                    if (layout.contains(door)) {
                        assertTrue(map.getPortalByName(door).isPresent());
                        assertTrue(map.getPortalByName(EllinMazeStage.roomPortal(next)).isPresent());
                    }
                    if (!seen.contains(next)) queue.add(next);
                }
            }
            assertEquals(16, seen.size());
        }
    }

    @Test void crewRouteCanReachTheActualDoorsAndEllinOnInstalledGeometry() {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY, "Map.wz")), "Requires installed v95 WZ");
        MapProvider.initialize();
        final var map = MapProvider.getMapInfo(EllinForestPQ.MAZE).orElseThrow();
        final var graph = new kinoko.bot.CrewNavigation(map, MapProvider.getPhysicsConstants(), 100, 100);
        final var points = graph.points();
        final var visitedDoors = new HashSet<String>();
        for (int seed = 0; seed < 12; seed++) {
            var layout = EllinMazeStage.layout(map, seed);
            int current = 1;
            for (int hop = 0; hop < 15 && current != 16; hop++) {
                var name = EllinMazeStage.firstDoor(current, layout).orElseThrow();
                if (visitedDoors.add(name)) {
                    var source = map.getPortalByName(EllinMazeStage.roomPortal(current)).orElseThrow();
                    var door = map.getPortalByName(name).orElseThrow();
                    assertTrue(reachable(graph, points, source.getX(), source.getY(), door.getX(), door.getY(), 34, 63), "unreachable door " + name);
                    if (current == 1) {
                        var start = map.getPortalByName("sp").orElseThrow();
                        assertTrue(reachable(graph, points, start.getX(), start.getY(), door.getX(), door.getY(), 34, 63), "unreachable start door " + name);
                    }
                }
                current = EllinMazeStage.destination(current, name, layout);
            }
            assertEquals(16, current);
        }
        var finish = map.getPortalByName("16st").orElseThrow();
        var ellin = map.getLifeInfos().stream().filter(life -> life.getTemplateId() == 2133001).findFirst().orElseThrow();
        assertTrue(reachable(graph, points, finish.getX(), finish.getY(), ellin.getX(), ellin.getY(), 100, 100), "crew cannot reach Ellin from the final door");
    }

    private static boolean reachable(kinoko.bot.CrewNavigation graph, java.util.List<kinoko.bot.CrewNavigation.Point> points,
                                     int sx, int sy, int x, int y, int rx, int ry) {
        final var start = graph.groundNode(sx, sy);
        if (start.isEmpty()) return false;
        final int from = start.getAsInt();
        return java.util.stream.IntStream.range(0, points.size()).anyMatch(i ->
                Math.abs(points.get(i).x() - x) <= rx && Math.abs(points.get(i).y() - y) <= ry
                && (i == from || !graph.route(from, i).isEmpty()));
    }
}
