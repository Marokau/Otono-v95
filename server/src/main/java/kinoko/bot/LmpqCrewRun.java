package kinoko.bot;

import kinoko.handler.stage.MigrationHandler;
import kinoko.packet.field.WhisperPacket;
import kinoko.packet.world.WvsContext;
import kinoko.script.party.LudibriumMazePQ;
import kinoko.server.packet.NioBufferInPacket;
import kinoko.server.packet.OutPacket;
import kinoko.world.field.Field;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.mob.Mob;
import kinoko.world.field.reactor.Reactor;
import kinoko.world.user.User;
import kinoko.world.user.stat.CharacterTemporaryStat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.IntStream;

import static kinoko.script.party.LudibriumMazePQ.*;

/** Dedicated human-led maze crew. Portal hints use installed links; movement uses ordinary requests. */
final class LmpqCrewRun {
    record Member(User user,KpqCrewPreparation.Role role) {}
    private final User leader;
    private final List<Member> members;
    private final CrewEncounters encounters = new CrewEncounters();
    private final Set<Integer> exhausted = new HashSet<>();
    private final RouteHints routeHints = new RouteHints();
    private final java.util.Map<Integer,Long> ready = new java.util.HashMap<>();
    private final java.util.Map<Integer,CrewSupport> support = new java.util.HashMap<>();
    private Field runField;
    private int hunt;
    private boolean delivered;
    private boolean returning;

    LmpqCrewRun(User leader,List<Member> members) {
        this.leader=leader;
        this.members=members;
    }

    void update() {
        var field=leader.getField();
        if (field==null) return;
        if (leader.getFieldId()==LOBBY) {
            long now=System.currentTimeMillis();
            for (var member : members) {
                var bot=member.user();
                support.computeIfAbsent(bot.getId(), ignored -> new CrewSupport(bot))
                        .tickLobby(leader,LOBBY,now,java.time.Instant.now());
            }
        }
        if (leader.getFieldId()==LOBBY && members.stream().noneMatch(m ->
                m.user().getField()!=null && (m.user().getFieldId()==REWARD || m.user().getFieldId()==EXIT))) {
            runField=null; return;
        }
        if (leader.getFieldId()>=FIRST && leader.getFieldId()<=GOAL
                && (runField==null || runField.getFieldStorage()!=field.getFieldStorage())) {
            runField=field;
            exhausted.clear(); routeHints.reset(); ready.clear(); delivered=false; returning=false;
            hunt=pickHunt(field.getFieldId(),exhausted);
        }
        if (runField==null) return;
        var active=members.stream().filter(m -> m.user().getHp()>0 && m.user().getField()!=null && m.user().getPartyId()==leader.getPartyId()
                && m.user().getClient().getUser()==m.user() && m.user().getClient().getChannel().isActive()).toList();
        int total=tickets(leader)+active.stream().filter(m -> m.user().getField().getFieldStorage() == runField.getFieldStorage())
                .mapToInt(m -> tickets(m.user())).sum();
        if (hunt>=FIRST && hunt<GOAL && total<NEEDED && field.getFieldStorage()==runField.getFieldStorage()) {
            var room=runField.getFieldStorage().getFieldById(hunt).orElse(null);
            if (room!=null && room.getReactorPool().getBy(r -> isMonsterBox(r) && !r.isLastState()).isEmpty()
                    && room.getMobPool().getBy(m->m.getHp()>0).isEmpty()
                    && room.getDropPool().getBy(d->d.getItem()!=null && d.getItem().getItemId()==TICKET && d.getSource() instanceof Mob).isEmpty()) {
                // A script following the fourth hit may still be queued; wait until the room has had an occupant.
                if (room.getUserPool().getCount()>0 && !recentActionIn(active,room)) {
                    exhausted.add(hunt);
                    hunt=pickHunt(field.getFieldId(),exhausted);
                }
            }
        }
        if(total>=NEEDED) returning=true;
        int destination=returning ? GOAL : hunt;
        if (field.getFieldStorage() == runField.getFieldStorage()) {
            var guide = active.stream().map(Member::user)
                    .filter(bot -> bot.getField().getFieldStorage() == runField.getFieldStorage())
                    .findFirst().orElse(null);
            if (guide != null) {
                routeHints.next(field.getFieldId(), destination, guide.getChannelId(), guide.getCharacterName())
                        .ifPresent(leader::write);
            }
        }
        var fields=new HashSet<Field>();
        active.forEach(m -> {var bot=m.user(); if(bot.getFieldId()>=FIRST&&bot.getFieldId()<GOAL
                && bot.getField().getFieldStorage()==runField.getFieldStorage()) fields.add(bot.getField());});
        for(var f:fields) encounters.tick(f,active.stream().map(Member::user).filter(u->u.getField()==f).toList(),System.currentTimeMillis());
        boolean deliverySeen=false;
        for (var actor:active) {
            var bot=actor.user(); int here=bot.getFieldId(); long now=System.currentTimeMillis();
            if (here==GOAL && bot.getField()==leader.getField()
                    && bot.getField().getDropPool().getBy(drop->drop.getSource()==bot && drop.getItem()!=null
                    && drop.getItem().getItemId()==TICKET).isPresent()) deliverySeen=true;
            if (bot.hasDialog() || CrewMotion.isMoving(bot) || now<ready.getOrDefault(bot.getId(),0L)
                    || bot.getSecondaryStat().hasOption(CharacterTemporaryStat.Stun)) continue;
            if (here==REWARD || here==EXIT) {
                int npc=here==REWARD?9103002:9103003;
                var worker=bot.getField().getNpcPool().getByTemplateId(npc).orElse(null);
                if(worker!=null && !CrewActions.talk(bot,npc)) seek(bot,worker.getX(),worker.getY(),115,75,p->true);
                ready.put(bot.getId(),now+750);
                continue;
            }
            if (here < FIRST || here > GOAL || bot.getField().getFieldStorage()!=runField.getFieldStorage()) continue;
            if (here==GOAL && destination==GOAL) {
                if (leader.getField()!=bot.getField() || tickets(bot)==0) continue;
                if (Math.abs(bot.getX()-leader.getX())>24 || Math.abs(bot.getY()-leader.getY())>26) {
                    seek(bot,leader.getX(),leader.getY(),22,22,p->true);
                } else if(bot.getFoothold()>0 && deliverStack(bot,leader)) {
                    deliverySeen=true;
                    ready.put(bot.getId(),now+600);
                }
                continue;
            }
            if (destination < FIRST) continue;
            if (here < GOAL && castSupport(bot, now)) {
                ready.put(bot.getId(), now + 900);
                continue;
            }
            if (here!=destination) {
                nextStep(here,destination).ifPresent(step->{
                    var portal=step.portal();
                    if(!stepThrough(bot,portal.getPortalName(),portal.getX(),portal.getY())) {
                        seek(bot,portal.getX(),portal.getY(),33,56,p->p.motion()==CrewNavigation.Motion.WALK);
                    }
                });
                continue;
            }
            if ((bot.getHp()<bot.getMaxHp()*0.65 || bot.getMp()<bot.getMaxMp()*0.20) && CrewActions.potion(bot)) {
                ready.put(bot.getId(),now+900);continue;
            }
            boolean scout=active.stream().filter(m->m.user().getField()==bot.getField()).findFirst().orElse(null)==actor;
            if (scout && collect(bot)) {ready.put(bot.getId(),now+500);continue;}
            var mobs=new ArrayList<Mob>();
            bot.getField().getMobPool().forEach(mob->{if(mob.getHp()>0)mobs.add(mob);});
            if (mobs.isEmpty() && scout && hitBox(bot)) {ready.put(bot.getId(),now+700);continue;}
            for(Mob target:mobs.stream().sorted(Comparator.comparingInt(m->distance(bot,m.getX(),m.getY()))).toList()) {
                if(CrewActions.skillAttack(bot,target,actor.role(),
                        LmpqCrewPreparation.attackSkill(actor.role()), mob -> true)
                        || CrewActions.attack(bot,target,actor.role())) {ready.put(bot.getId(),now+950);break;}
                if(seek(bot,target.getX(),target.getY(),75,58,p->p.motion()==CrewNavigation.Motion.WALK)) break;
            }
        }
        if (!delivered && deliverySeen && active.stream().noneMatch(m->tickets(m.user())>0)) {
            delivered=true;
            leader.write(WvsContext.scriptProgressMessage("PLACEHOLDER: Pick up the delivered Maze tickets and speak to Pietri."));
        }
    }

    boolean castSupport(User bot, long now) {
        return support.computeIfAbsent(bot.getId(), ignored -> new CrewSupport(bot))
                .tick(now, java.time.Instant.now()).cast();
    }

    /** Track the last room and objective, rather than silencing every previously visited room. */
    static final class RouteHints {
        private int room = -1;
        private int goal = -1;

        void reset() {
            room = goal = -1;
        }

        Optional<OutPacket> next(int here, int destination, int channel, String guide) {
            if (here == room && destination == goal) return Optional.empty();
            room = here;
            goal = destination;
            if (here < FIRST || here > GOAL || destination < FIRST || destination > GOAL) {
                return Optional.empty();
            }
            return nextStep(here, destination).map(step -> {
                var doors = routes(here);
                int i = doors.indexOf(step.portal());
                String side = doors.size() == 1 ? "only" : i == 0 ? "left" : i == doors.size() - 1 ? "right" : "middle";
                int nextRoom = step.portal().getDestinationFieldId() - FIRST + 1;
                return WhisperPacket.whisperReceive(channel, guide,
                        "LMPQ: Room " + (here - FIRST + 1) + ": take the " + side
                                + " portal to Room " + nextRoom + " (heading to Room " + (destination - FIRST + 1) + ").");
            });
        }
    }

    private boolean recentActionIn(List<Member> members,Field room) {
        long now=System.currentTimeMillis();
        return members.stream().anyMatch(m->m.user().getField()==room && ready.getOrDefault(m.user().getId(),0L)>now);
    }

    static int pickHunt(int from,Set<Integer> exhausted) {
        return IntStream.range(FIRST,GOAL).boxed().filter(id->!exhausted.contains(id))
                .filter(id->from==id||nextStep(from,id).isPresent())
                .min(Comparator.<Integer>comparingInt(id->id==FIRST+5||id==FIRST+6?0:1)
                        .thenComparingInt(id->from==id?0:nextStep(from,id).orElseThrow().distance())).orElse(-1);
    }

    private static boolean collect(User bot) {
        var drops=new ArrayList<Drop>();
        bot.getField().getDropPool().forEach(d->{if(crewCollects(d,bot))drops.add(d);});
        return drops.stream().sorted(Comparator.comparingInt(d->distance(bot,d.getX(),d.getY())))
                .anyMatch(d->CrewActions.pickUp(bot,d)||seek(bot,d.getX(),d.getY(),25,30,p->p.motion()==CrewNavigation.Motion.WALK));
    }

    private static boolean hitBox(User bot) {
        var boxes=new ArrayList<Reactor>();
        bot.getField().getReactorPool().forEach(r->{if(isMonsterBox(r)&&!r.isLastState())boxes.add(r);});
        return boxes.stream().sorted(Comparator.comparingInt(r->distance(bot,r.getX(),r.getY())))
                .anyMatch(r->CrewActions.hitBox(bot,r)||seek(bot,r.getX(),r.getY(),70,60,p->p.motion()==CrewNavigation.Motion.WALK));
    }

    private static boolean stepThrough(User bot,String name,int x,int y) {
        if(Math.abs(bot.getX()-x)>35 || Math.abs(bot.getY()-y)>65) return false;
        var p=OutPacket.of();p.encodeByte(bot.getFieldKey());p.encodeInt(0);p.encodeString(name);
        p.encodeShort(bot.getX());p.encodeShort(bot.getY());p.encodeByte(0);p.encodeByte(0);p.encodeByte(0);
        MigrationHandler.handleUserTransferFieldRequest(bot,new NioBufferInPacket(p.getData()));
        return true;
    }

    private static int distance(User bot,int x,int y) {return Math.abs(bot.getX()-x)+2*Math.abs(bot.getY()-y);}

    private static boolean seek(User bot,int x,int y,int rx,int ry,Predicate<CrewNavigation.Point> allowed) {
        var graph=KpqRun.navigation(bot);var points=graph.points();
        for(int i:IntStream.range(0,points.size()).boxed()
                .filter(n->Math.abs(points.get(n).x()-x)<=rx && Math.abs(points.get(n).y()-y)<=ry && allowed.test(points.get(n)))
                .sorted(Comparator.comparingInt(n->Math.abs(points.get(n).x()-x)+Math.abs(points.get(n).y()-y))).toList()) {
            var p=points.get(i);
            if(p.x()==bot.getX()&&p.y()==bot.getY())continue;
            var f=CrewMotion.moveTo(bot,graph,i);
            if(!f.isDone()||(!f.isCompletedExceptionally()&&f.getNow(false)))return true;
        }
        return false;
    }
}
