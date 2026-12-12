package kinoko.script.party;

import kinoko.provider.map.MapInfo;
import kinoko.provider.map.PortalInfo;
import kinoko.script.common.Script;
import kinoko.script.common.ScriptHandler;
import kinoko.script.common.ScriptManager;
import kinoko.server.field.Instance;
import kinoko.world.field.npc.Npc;

import java.util.*;

import static kinoko.script.party.EllinForestPQ.MAZE;

/** A playable reconstruction on the native rooms; exact GMS door routing is unverified. */
public final class EllinMazeStage extends ScriptHandler {
    private static final int START = 1;
    private static final int FINISH = 16;
    private static final int LAST_JUNCTION = 15;

    static Set<String> layout(MapInfo map, long seed) {
        final var random = new Random(seed);
        final var seen = new HashSet<Integer>();
        final var doors = new HashSet<String>();
        visit(map, START, random, seen, doors);
        if (seen.contains(LAST_JUNCTION) && map.getPortalByName("015E").isPresent()
                && map.getPortalByName("16st").isPresent()) doors.add("015E");
        return Set.copyOf(doors);
    }

    private static void visit(MapInfo map, int room, Random random, Set<Integer> seen, Set<String> doors) {
        seen.add(room);
        final var order = new ArrayList<>(List.of('N', 'S', 'E', 'W'));
        Collections.shuffle(order, random);
        for (char compass : order) {
            final int next = neighbor(room, compass);
            if (next < START || next >= FINISH || seen.contains(next)
                    || map.getPortalByName(doorName(room, compass)).isEmpty()
                    || map.getPortalByName(doorName(next, opposite(compass))).isEmpty()) continue;
            doors.add(doorName(room, compass));
            doors.add(doorName(next, opposite(compass)));
            visit(map, next, random, seen, doors);
        }
    }

    private static String doorName(int room, char compass) { return "%03d%c".formatted(room, compass); }
    private static String roomKey(int characterId) { return "ellin_maze_room_" + characterId; }

    static int neighbor(int room, char compass) {
        if (room < START || room >= FINISH) return 0;
        return switch (compass) {
            case 'N' -> room > 4 ? room - 4 : 0;
            case 'S' -> room <= 11 ? room + 4 : 0;
            case 'E' -> room % 4 != 0 ? room + 1 : 0;
            case 'W' -> room % 4 != 1 ? room - 1 : 0;
            default -> 0;
        };
    }

    private static char opposite(char compass) {
        return switch (compass) { case 'N' -> 'S'; case 'S' -> 'N'; case 'E' -> 'W'; default -> 'E'; };
    }

    static int destination(int room, String door, Set<String> layout) {
        if (door.length() != 4 || !door.equals(doorName(room, door.charAt(3))) || !layout.contains(door)) return START;
        final int next = neighbor(room, door.charAt(3));
        return next > 0 ? next : START;
    }

    static String roomPortal(int room) { return "%02dst".formatted(room); }

    private static void use(ScriptManager sm, int expectedRoom) {
        final var user = sm.getUser();
        final var field = sm.getField();
        final var instance = EllinForestPQ.activeRun(field, user);
        if (instance == null || field.getFieldId() != MAZE || user.getHp() <= 0
                || room(instance, user.getCharacterId()) != expectedRoom) return;
        // Kinoko passes the player, not the portal, to the script. Use the nearest native door
        // with this room's script alias, and require the player to be at the door.
        final var alias = "party6_stage" + (500 + expectedRoom);
        final PortalInfo portal = field.getMapInfo().getPortalInfos().stream()
                .filter(p -> alias.equals(p.getScript()))
                .filter(p -> Math.abs(p.getX() - user.getX()) <= 80 && Math.abs(p.getY() - user.getY()) <= 90)
                .min(Comparator.comparingInt(p -> Math.abs(p.getX() - user.getX()) + Math.abs(p.getY() - user.getY())))
                .orElse(null);
        if (portal == null) return;
        final int next = destination(expectedRoom, portal.getPortalName(), layout(field.getMapInfo(), seed(instance)));
        sm.warp(MAZE, roomPortal(next));
        instance.setVariable(roomKey(user.getCharacterId()), Integer.toString(next));
        if (next == FINISH && user.isPartyBoss()) {
            EllinForestPQ.announceClear(field, instance, "Stage 3 (Maze)", "Speak to Ellin to take the party onward.");
        }
    }

    private static long seed(Instance instance) {
        return ((long) instance.getInstanceId() << 32) ^ instance.getExpireTime().toEpochMilli();
    }

    public static boolean reachedFinalRoom(kinoko.world.user.User user) {
        final var instance = EllinForestPQ.activeRun(user.getField(), user);
        return instance != null && user.getFieldId() == MAZE && room(instance, user.getCharacterId()) == FINISH;
    }

    public static Optional<PortalInfo> nextCrewDoor(kinoko.world.user.User user) {
        final var instance = EllinForestPQ.activeRun(user.getField(), user);
        if (instance == null || user.getFieldId() != MAZE) return Optional.empty();
        final var map = user.getField().getMapInfo();
        return firstDoor(room(instance, user.getCharacterId()), layout(map, seed(instance))).flatMap(map::getPortalByName);
    }

    static Optional<String> firstDoor(int room, Set<String> layout) {
        record Next(int room, String first) {}
        final var seen = new HashSet<Integer>();
        final var queue = new ArrayDeque<Next>();
        queue.add(new Next(room, null));
        while (!queue.isEmpty()) {
            final var node = queue.remove();
            if (!seen.add(node.room())) continue;
            if (node.room() == FINISH) return Optional.ofNullable(node.first());
            for (char dir : new char[]{'N', 'S', 'E', 'W'}) {
                final String door = doorName(node.room(), dir);
                if (!layout.contains(door)) continue;
                final int target = destination(node.room(), door, layout);
                if (!seen.contains(target)) queue.add(new Next(target, node.first() == null ? door : node.first()));
            }
        }
        return Optional.empty();
    }

    private static int room(Instance instance, int userId) {
        return Integer.parseInt(instance.getVariable(roomKey(userId)).orElse("1"));
    }

    static boolean reachedEllin(ScriptManager sm, Instance instance) {
        final var user = sm.getUser();
        return room(instance, user.getCharacterId()) == FINISH && user.getHp() > 0
                && sm.getSource() instanceof Npc npc && npc.getTemplateId() == 2133001
                && Math.abs(npc.getX() - user.getX()) <= 130 && Math.abs(npc.getY() - user.getY()) <= 150;
    }

    @Script("party6_stage501") public static void portal1(ScriptManager sm) { use(sm, 1); }
    @Script("party6_stage502") public static void portal2(ScriptManager sm) { use(sm, 2); }
    @Script("party6_stage503") public static void portal3(ScriptManager sm) { use(sm, 3); }
    @Script("party6_stage504") public static void portal4(ScriptManager sm) { use(sm, 4); }
    @Script("party6_stage505") public static void portal5(ScriptManager sm) { use(sm, 5); }
    @Script("party6_stage506") public static void portal6(ScriptManager sm) { use(sm, 6); }
    @Script("party6_stage507") public static void portal7(ScriptManager sm) { use(sm, 7); }
    @Script("party6_stage508") public static void portal8(ScriptManager sm) { use(sm, 8); }
    @Script("party6_stage509") public static void portal9(ScriptManager sm) { use(sm, 9); }
    @Script("party6_stage510") public static void portal10(ScriptManager sm) { use(sm, 10); }
    @Script("party6_stage511") public static void portal11(ScriptManager sm) { use(sm, 11); }
    @Script("party6_stage512") public static void portal12(ScriptManager sm) { use(sm, 12); }
    @Script("party6_stage513") public static void portal13(ScriptManager sm) { use(sm, 13); }
    @Script("party6_stage514") public static void portal14(ScriptManager sm) { use(sm, 14); }
    @Script("party6_stage515") public static void portal15(ScriptManager sm) { use(sm, 15); }
}
