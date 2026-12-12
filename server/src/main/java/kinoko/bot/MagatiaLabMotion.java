package kinoko.bot;

import kinoko.handler.user.UserHandler;
import kinoko.provider.MapProvider;
import kinoko.provider.SkillProvider;
import kinoko.provider.map.Foothold;
import kinoko.provider.map.MapInfo;
import kinoko.provider.skill.SkillStat;
import kinoko.server.packet.NioBufferInPacket;
import kinoko.server.packet.OutPacket;
import kinoko.world.GameConstants;
import kinoko.world.field.life.MoveElem;
import kinoko.world.field.life.MovePath;
import kinoko.world.user.User;
import kinoko.world.user.stat.CharacterTemporaryStat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/** Movement for the installed Magatia skill rooms. No direct stage state or map warps. */
final class MagatiaLabMotion {
    static final int HASTE = 4101004;
    private static final java.util.concurrent.ConcurrentMap<String,CrewNavigation> hastedGraphs = new java.util.concurrent.ConcurrentHashMap<>();
    static final int CLERIC_TELEPORT = 2301001;
    record Position(int x, int y, int foothold) {}
    enum Direction {
        LEFT(-1,0), RIGHT(1,0), UP(0,-1), DOWN(0,1);
        final int dx, dy;
        Direction(int dx, int dy) { this.dx=dx; this.dy=dy; }
    }
    record Hop(int departureNode, Direction direction, Position landing) {}

    enum Step { ARRIVED, MOVING, CAST, BLOCKED }

    private MagatiaLabMotion() {}

    static boolean isRightRoom(int mapId) {
        return mapId==926100202 || mapId==926110202;
    }

    static boolean isLeftRoom(int mapId) {
        return mapId==926100201 || mapId==926110201;
    }

    static boolean applyHaste(User bot) {
        return bot.isAutomated() && isLeftRoom(bot.getFieldId()) && bot.getSkillLevel(HASTE)>=20
                && (effectiveJump(bot)>=120
                || (CrewActions.buff(bot,HASTE) && effectiveJump(bot)>=120));
    }

    private static int effective(User bot,CharacterTemporaryStat stat,int base,int maximum) {
        // Kinoko's server-side base movement stats omit these client-applied options.
        var option=bot.getSecondaryStat().getOption(stat);
        return Math.min(maximum, base + (option.rOption==HASTE?Math.max(0,option.nOption):0));
    }

    static int effectiveJump(User bot) {
        return effective(bot,CharacterTemporaryStat.Jump,bot.getSecondaryStat().getJump(),GameConstants.JUMP_MAX);
    }

    private static CrewNavigation labGraph(User bot) {
        if(!isLeftRoom(bot.getFieldId())) return KpqRun.navigation(bot);
        int jump=effectiveJump(bot);
        int speed=effective(bot,CharacterTemporaryStat.Speed,bot.getSecondaryStat().getSpeed(),GameConstants.SPEED_MAX);
        var map=bot.getField().getMapInfo();
        return hastedGraphs.computeIfAbsent(map.getMapId()+":"+speed+":"+jump,
                k->new CrewNavigation(map,MapProvider.getPhysicsConstants(),speed,jump));
    }

    static Optional<Position> landing(MapInfo map, Position from, Direction direction, int range) {
        if (!isRightRoom(map.getMapId()) || range<=0 || from.foothold()<=0) return Optional.empty();
        var surfaces=map.getFootholds().stream().filter(f->!f.isWall()&&f.getX1()<f.getX2()).toList();
        if (surfaces.stream().noneMatch(f->f.getSn()==from.foothold() && supports(f,from.x())
                && f.getYFromX(from.x())==from.y())) return Optional.empty();
        if (direction.dx!=0) {
            // Horizontal Teleport crosses thin walls, but must end the full skill distance away on a real floor.
            int x=from.x()+direction.dx*range;
            return surfaces.stream().filter(f->supports(f,x)&&f.getYFromX(x)==from.y())
                    .min(Comparator.comparingInt(Foothold::getSn)).map(f->position(f,x));
        }
        // Up/down uses the nearest real platform in that column. Never manufacture a floor or skip a tier.
        return surfaces.stream().filter(f->supports(f,from.x())).map(f->position(f,from.x()))
                .filter(p->(p.y()-from.y())*direction.dy>0&&Math.abs(p.y()-from.y())<=range)
                .min(Comparator.<Position>comparingInt(p->Math.abs(p.y()-from.y())).thenComparingInt(Position::foothold));
    }

    private static boolean supports(Foothold f, int x) { return x>=f.getX1()&&x<=f.getX2(); }
    private static Position position(Foothold f,int x) { return new Position(x,f.getYFromX(x),f.getSn()); }

    static List<Integer> walkingTargets(CrewNavigation graph, int origin, Predicate<CrewNavigation.Point> goal) {
        return matchingNodes(graph.points(), goal).stream()
                .filter(node->node==origin || !graph.route(origin,node).isEmpty()).toList();
    }

    static List<Integer> matchingNodes(List<CrewNavigation.Point> nodes, Predicate<CrewNavigation.Point> test) {
        var matches=new ArrayList<Integer>();
        for (int i=0;i<nodes.size();i++) if(nodes.get(i).foothold()>0 && test.test(nodes.get(i))) matches.add(i);
        return matches;
    }

    /**
     * Native Magatia's right-room data places its first column directly above the first interior floor.
     * Find the minimum number of casts by exploring normal movement to cast points and real directional landings.
     */
    static List<Hop> plan(MapInfo map, CrewNavigation graph, int origin, int range,
                          Predicate<CrewNavigation.Point> goal) {
        if(!isRightRoom(map.getMapId())||range<=0) return List.of();
        var points=graph.points();
        var targets=matchingNodes(points,goal);
        record State(int at,List<Hop> hops) {}
        var queue=new java.util.ArrayDeque<State>();
        var seen=new java.util.HashSet<Integer>();
        queue.add(new State(origin,List.of()));seen.add(origin);
        while(!queue.isEmpty()) {
            var state=queue.remove();
            // Mark the full normally reachable component once per state (not a path search per node).
            var travel=new java.util.ArrayDeque<Integer>();
            var reachable=new java.util.LinkedHashSet<Integer>();
            travel.add(state.at());reachable.add(state.at());
            while(!travel.isEmpty()) {
                int node=travel.remove();
                for(var edge:graph.edgesFrom(node)) if(reachable.add(edge.to())) travel.add(edge.to());
            }
            if(targets.stream().anyMatch(reachable::contains)) return state.hops();
            for(int node:reachable) {
                var point=points.get(node);
                if(point.foothold()<=0) continue;
                var from=new Position(point.x(),point.y(),point.foothold());
                for(var direction:Direction.values()) {
                    var landing=landing(map,from,direction,range).orElse(null);
                    if(landing==null) continue;
                    var to=graph.groundNodeOnFoothold(landing.x(),landing.foothold());
                    if(to.isEmpty()||!seen.add(to.getAsInt())) continue;
                    var next=new ArrayList<>(state.hops());next.add(new Hop(node,direction,landing));
                    queue.add(new State(to.getAsInt(),List.copyOf(next)));
                }
            }
        }
        return List.of();
    }

    static Step advance(User bot, int x, int y, int radiusX, int radiusY) {
        if (!bot.isAutomated() || bot.getField()==null || bot.getHp()<=0) return Step.BLOCKED;
        int id=bot.getFieldId();
        if (!isRightRoom(id) && !isLeftRoom(id)) return Step.BLOCKED;
        if (CrewMotion.isMoving(bot)) return Step.MOVING;
        if (isLeftRoom(id) && !applyHaste(bot)) return Step.BLOCKED;
        var graph=labGraph(bot);
        Predicate<CrewNavigation.Point> goal=p->Math.abs(p.x()-x)<=radiusX&&Math.abs(p.y()-y)<=radiusY;
        if (bot.getFoothold()>0 && goal.test(new CrewNavigation.Point(bot.getX(),bot.getY(),bot.getFoothold(),CrewNavigation.Motion.WALK))) return Step.ARRIVED;
        int from=graph.groundNode(bot.getX(),bot.getY()).orElse(-1);
        if (from<0) return Step.BLOCKED;
        var walk=walkingTargets(graph,from,goal);
        if(!walk.isEmpty()) {
            var points=graph.points();
            int target=walk.stream().min(Comparator.comparingInt(n->Math.abs(points.get(n).x()-x)+Math.abs(points.get(n).y()-y))).orElseThrow();
            return walkTo(bot,graph,target);
        }
        if(!isRightRoom(id)) return Step.BLOCKED;
        var skill=SkillProvider.getSkillInfoById(CLERIC_TELEPORT).orElseThrow();
        int level=bot.getSkillLevel(CLERIC_TELEPORT);
        if(level!=skill.getMaxLevel()) return Step.BLOCKED;
        var plan=plan(bot.getField().getMapInfo(),graph,from,skill.getValue(SkillStat.range,level),goal);
        if(plan.isEmpty()) return Step.BLOCKED;
        var hop=plan.getFirst();
        var depart=graph.points().get(hop.departureNode());
        if(bot.getX()!=depart.x()||bot.getY()!=depart.y()||bot.getFoothold()!=depart.foothold()) {
            return walkTo(bot,graph,hop.departureNode());
        }
        return cast(bot,hop.direction())?Step.CAST:Step.BLOCKED;
    }

    private static Step walkTo(User bot,CrewNavigation graph,int node) {
        var result=CrewMotion.moveTo(bot,graph,node);
        return !result.isDone() || (!result.isCompletedExceptionally() && result.getNow(false)) ? Step.MOVING : Step.BLOCKED;
    }

    static boolean cast(User bot, Direction direction) {
        if(!bot.isAutomated() || bot.getField()==null || !isRightRoom(bot.getFieldId())
                || bot.hasDialog() || CrewMotion.isMoving(bot)) return false;
        var skill=SkillProvider.getSkillInfoById(CLERIC_TELEPORT).orElseThrow();
        int level=bot.getSkillLevel(CLERIC_TELEPORT);
        if(level!=skill.getMaxLevel()) return false;
        var field=bot.getField();
        var from=new Position(bot.getX(),bot.getY(),bot.getFoothold());
        var landing=landing(field.getMapInfo(),from,direction,skill.getValue(SkillStat.range,level)).orElse(null);
        if(landing==null) return false;
        int mp=bot.getMp(), required=skill.getMpCon(bot,level);
        if(required<=0 || !CrewActions.buff(bot,CLERIC_TELEPORT) || bot.getMp()!=mp-required) return false;
        var elem=new MoveElem((byte)3);
        elem.setX((short)landing.x());elem.setY((short)landing.y());elem.setFh((short)landing.foothold());
        elem.setMoveAction((byte)(4 | ((direction==Direction.LEFT || (direction.dx==0 && bot.isLeft()))?1:0)));
        elem.setElapse((short)0);
        var path=new MovePath((short)from.x(),(short)from.y(),(short)0,(short)0,List.of(elem));
        var packet=OutPacket.of();
        packet.encodeInt(0);packet.encodeInt(0);packet.encodeByte(bot.getFieldKey());
        packet.encodeInt(0);packet.encodeInt(0);packet.encodeInt(field.getFieldCrc());
        packet.encodeInt(0);packet.encodeInt(0);
        path.encode(packet);
        UserHandler.handleUserMove(bot,new NioBufferInPacket(packet.getData()));
        return bot.getX()==landing.x() && bot.getY()==landing.y() && bot.getFoothold()==landing.foothold();
    }
}
