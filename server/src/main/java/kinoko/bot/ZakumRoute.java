package kinoko.bot;

import kinoko.packet.user.UserRemote;
import kinoko.provider.map.PortalInfo;
import kinoko.provider.map.PortalType;
import kinoko.script.party.ZakumBattle;
import kinoko.util.Rect;
import kinoko.world.field.Field;
import kinoko.world.field.life.MoveElem;
import kinoko.world.field.life.MovePath;
import kinoko.world.field.mob.Mob;
import kinoko.world.user.User;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Predicate;

/** Zakum flank safety for planned movement; forced displacement remains native. */
final class ZakumRoute {
    private static final int CLEARANCE = 45;

    private ZakumRoute() {}

    static Optional<Mob> livingBody(Field field) {
        return field.getMobPool().getBy(m -> m.getHp() > 0 && m.getTemplateId() >= 8800000
                && m.getTemplateId() <= 8800002);
    }

    static Optional<Rect> hazard(Field field) {
        return livingBody(field).or(() -> ZakumBattle.routingTorso(field)).map(CrewEncounters::bounds);
    }

    // 250 px/sec vertical launch and 2,000 px/sec^2 gravity return to level
    // ground after 0.25 s, or about 38 px at 150 px/sec horizontal recoil.
    static final int EDGE_MARGIN = 56;

    static boolean sameArmFlank(User user, Mob target, int x) {
        int id = target.getTemplateId();
        if (user.getFieldId() != ZakumBattle.ALTAR || id < 8800003 || id > 8800010) return true;
        // WZ keeps every arm's origin at the altar; the rendered arm is offset.
        int axis = target.getX();
        return x != axis && (x < axis) == (CrewEncounters.bounds(target).getCenterX() < axis);
    }

    static int edgeClearance(Field field, int x, int foothold) {
        var floors = field.getMapInfo().getFootholds();
        var current = floors.stream().filter(f -> f.getSn() == foothold && !f.isWall()).findFirst().orElse(null);
        if (current == null) return 0;
        int left = current.getX1(), right = current.getX2();
        // A native foothold join is not a ledge. Trace through connected segments.
        var first = current;
        var last = current;
        for (int n = 0; n < floors.size() && first.getPrev() > 0; n++) {
            var previous = first;
            var join = floors.stream().filter(f -> f.getSn() == previous.getPrev() && !f.isWall()
                    && f.getX2() == previous.getX1() && f.getY2() == previous.getY1()
                    && f.getX1() < previous.getX1()).findFirst().orElse(null);
            if (join == null) break;
            left = join.getX1();
            first = join;
        }
        for (int n = 0; n < floors.size() && last.getNext() > 0; n++) {
            var previous = last;
            var join = floors.stream().filter(f -> f.getSn() == previous.getNext() && !f.isWall()
                    && f.getX1() == previous.getX2() && f.getY1() == previous.getY2()
                    && f.getX2() > previous.getX2()).findFirst().orElse(null);
            if (join == null) break;
            right = join.getX2();
            last = join;
        }
        return Math.min(x - left, right - x);
    }

    static boolean clear(Rect body, int x) {
        return x <= body.getLeft() - CLEARANCE || x >= body.getRight() + CLEARANCE;
    }

    static boolean allowedX(Rect body, int fromX, int toX) {
        // A displaced bot may climb in place or retreat, but may not step further inward.
        if (fromX < body.getCenterX()) return toX <= Math.max(fromX, body.getLeft() - CLEARANCE);
        return toX >= Math.min(fromX, body.getRight() + CLEARANCE);
    }

    static Predicate<CrewNavigation.Point> lane(Rect body, int fromX) {
        return p -> allowedX(body, fromX, p.x());
    }

    static boolean allowsNextFrame(User user, CrewNavigation.Point point) {
        return hazard(user.getField()).map(body -> allowedX(body, user.getX(), point.x()))
                .orElse(true);
    }

    static Optional<PortalInfo> entry(Field field, Rect body, int fromX) {
        if (field.getFieldId() != ZakumBattle.ALTAR) return Optional.empty();
        boolean left = fromX < body.getCenterX();
        return field.getPortalByName(left ? "h000" : "h001")
                .filter(p -> p.getPortalType() == PortalType.INVISIBLE && p.getDestinationFieldId() == field.getFieldId())
                .filter(p -> clear(body, p.getX()) && (p.getX() < body.getCenterX()) == left);
    }

    static Optional<PortalInfo> exit(Field field, PortalInfo entry) {
        return field.getPortalByName(entry.getDestinationPortalName())
                .filter(p -> p.getPortalType() == PortalType.INVISIBLE && p.getDestinationFieldId() == field.getFieldId())
                .filter(p -> p.getDestinationPortalName().equals(entry.getPortalName()));
    }

    static OptionalInt landingNode(CrewNavigation graph, PortalInfo portal) {
        var points = graph.points();
        return java.util.stream.IntStream.range(0, points.size())
                .filter(n -> points.get(n).motion() == CrewNavigation.Motion.WALK)
                .filter(n -> near(portal, points.get(n).x(), points.get(n).y()))
                .boxed().min(Comparator.comparingInt(n ->
                        Math.abs(points.get(n).x() - portal.getX()) + Math.abs(points.get(n).y() - portal.getY())))
                .map(OptionalInt::of).orElseGet(OptionalInt::empty);
    }

    private static boolean near(PortalInfo portal, int x, int y) {
        return Math.abs(x - portal.getX()) <= 22 && Math.abs(y - portal.getY()) <= 40;
    }

    static boolean usePortal(User user, CrewNavigation graph, Rect body, PortalInfo entry) {
        var field = user.getField();
        if (!user.isAutomated() || user.getHp() <= 0 || user.getFoothold() <= 0 || CrewMotion.isMoving(user)
                || entry(field, body, user.getX()).orElse(null) != entry || !near(entry, user.getX(), user.getY())) return false;
        var exit = exit(field, entry);
        if (exit.isEmpty()) return false;
        var node = landingNode(graph, exit.get());
        if (node.isEmpty()) return false;
        var p = graph.points().get(node.getAsInt());
        if (!clear(body, p.x()) || (p.x() < body.getCenterX()) == (user.getX() < body.getCenterX())) return false;
        // Native remote teleport movement, not a field reload or a walk through the body.
        var jump = new MoveElem((byte) 3);
        jump.setX((short) p.x()); jump.setY((short) p.y()); jump.setFh((short) p.foothold());
        jump.setMoveAction((byte) (4 | (user.isLeft() ? 1 : 0)));
        var path = new MovePath((short) user.getX(), (short) user.getY(), (short) 0, (short) 0, List.of(jump));
        path.applyTo(user);
        field.broadcastPacket(UserRemote.move(user, path), user);
        return true;
    }
}