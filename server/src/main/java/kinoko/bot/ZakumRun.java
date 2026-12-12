package kinoko.bot;

import kinoko.packet.user.*;
import kinoko.script.party.ZakumBattle;
import kinoko.world.field.mob.Mob;
import kinoko.world.user.User;
import kinoko.world.user.stat.CharacterTemporaryStat;
import kinoko.util.Rect;
import java.time.Instant;
import java.util.*;

/** Dedicated raid actions. The human summons Zakum and owns the victory loot. */
final class ZakumRun implements TowerCrewService.Run {
    static final int TICK_MS=125;
    // Otono's owner-audited v83 tactic: visual arms 5, 7, 4, 6, 8, 3, 1, 2.
    static final List<Integer> ARM_ORDER=List.of(8800007,8800009,8800006,8800008,8800010,8800005,8800003,8800004);
    private final Map<Integer,Boolean> firingLeft=new HashMap<>();
    private final Map<Integer,Long> nextApple=new HashMap<>();
    private final User leader;

    private void stopHurricane(User user){
        if(firingLeft.remove(user.getId())!=null && user.getField()!=null)
            user.getField().broadcastPacket(UserRemote.skillCancel(user,3121004),user);
    }
    private void fireHurricane(User user,Mob target,long now){
        boolean left=CrewEncounters.bounds(target).getCenterX()<user.getX();
        if(!Objects.equals(firingLeft.get(user.getId()),left)){
            stopHurricane(user);
            short action=(short)(kinoko.world.skill.ActionType.SHOOT1.getValue()|(left?0x8000:0));
            user.getField().broadcastPacket(UserRemote.skillPrepare(user,3121004,user.getSkillLevel(3121004),action,(byte)6),user);
            firingLeft.put(user.getId(),left);
            ready.put(user.getId(),now+960);
            return;
        }
        if(!CrewActions.hurricane(user,target)){stopHurricane(user);return;}
        // At most one arrow per raid tick. Never replay accumulated shots after a stall.
        ready.put(user.getId(),now+TICK_MS-5);
    }
    private final List<LpqRun.Member> members;
    private final CrewEncounters encounters=new CrewEncounters();
    private final Map<Integer,Long> ready=new HashMap<>();
    private boolean announced;
    private kinoko.server.field.Instance current;
    private static final CrewRecovery.Policy RECOVERY = new CrewRecovery.Policy(90,30,1000,3000);
    private final Map<Integer,CrewClawCombat> claws=new HashMap<>();
    private final Map<Integer,String> clawState=new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Integer,Integer> clawHits=new java.util.concurrent.ConcurrentHashMap<>();
    private void traceClaw(LpqRun.Member member,String state){
        if(member.role()==KpqCrewPreparation.Role.THIEF)clawState.put(member.user().getId(),state);
    }
    String clawStatus(){
        return members.stream().filter(m->m.role()==KpqCrewPreparation.Role.THIEF).map(m->{
            User u=m.user();
            return u.getCharacterName()+": "+clawState.getOrDefault(u.getId(),"waiting for altar")
                    +", hits="+clawHits.getOrDefault(u.getId(),0)+", Ilbis="
                    +u.getInventoryManager().getItemCount(CrewSupplies.ILBI)+", HP="+u.getHp()
                    +", MP="+u.getMp()+", x="+u.getX()+", y="+u.getY();
        }).reduce((a,b)->a+"\n"+b).orElse("No Night Lords.");
    }
    private final Map<Integer,CrewHandler> handlers=new HashMap<>();

    ZakumRun(User leader,List<LpqRun.Member> members){this.leader=leader;this.members=members;}
    public void update(){
        updateAt(System.nanoTime()/1_000_000,Instant.now());
    }
    void updateAt(long now,Instant wallTime){
        var fields=new HashSet<kinoko.world.field.Field>();
        for(var m:members)if(m.user().getField()!=null && ZakumBattle.instance(m.user()).isPresent())fields.add(m.user().getField());
        for(var field:fields)encounters.tick(field,members.stream().map(LpqRun.Member::user).toList(),wallTime.toEpochMilli());
        for(var member:members){
            User u=member.user();
            if(u.getField()==null){stopHurricane(u);continue;}
            var i=ZakumBattle.instance(u).orElse(null);
            if(i==null){stopHurricane(u);continue;}
            if(current!=i){
                current=i;announced=false;handlers.clear();claws.clear();clawState.clear();clawHits.clear();nextApple.clear();ready.clear();
                for(var m:members)stopHurricane(m.user());
            }
            if(i.getVariable("complete").orElse("").equals("1")){
                stopHurricane(u);
                if(!announced){announced=true;u.getField().broadcastPacket(CrewActions.partyChatPacket(u, "Zakum is defeated. All drops are yours. Speak to Amon when you are ready to leave."));}
                if(leader.getFieldId()==ZakumBattle.LOBBY)CrewActions.talk(u,2030010);
                continue;
            }
            boolean actionReady=now>=ready.getOrDefault(u.getId(),Long.MIN_VALUE)
                    && !CrewMotion.isMoving(u);
            var handler=handlers.computeIfAbsent(u.getId(),id->new CrewHandler(u,RECOVERY));
            var step=handler.tick(now,wallTime,actionReady);
            if(!step.allowsJob()){
                traceClaw(member,step.support().map(d->"buff "+d.skillId()).orElse(step.recovery().name()));
                stopHurricane(u);
                if(step.support().filter(CrewSupport.Decision::cast).isPresent())ready.put(u.getId(),now+900);
                continue;
            }
            // Out-of-range revival never overrides the encounter's safe-lane movement.
            if(u.getSecondaryStat().hasOption(CharacterTemporaryStat.Stun)
                    || u.getSecondaryStat().hasOption(CharacterTemporaryStat.Seal) || CrewMotion.isMoving(u)){
                traceClaw(member,CrewMotion.isMoving(u)?"moving":u.getSecondaryStat().hasOption(CharacterTemporaryStat.Stun)?"stunned":"sealed");
                stopHurricane(u);continue;
            }
            if(!actionReady)continue;
            if(now>=nextApple.getOrDefault(u.getId(),Long.MIN_VALUE) && CrewActions.useConsumable(u,ZakumCrewPreparation.ONYX_APPLE)){
                stopHurricane(u);
                long duration=kinoko.provider.ItemProvider.getItemInfo(ZakumCrewPreparation.ONYX_APPLE).orElseThrow()
                        .getSpec(kinoko.provider.item.ItemSpecType.time);
                nextApple.put(u.getId(),now+duration);continue;
            }
            var mobs=new ArrayList<Mob>();u.getField().getMobPool().forEach(m->{if(m.getHp()>0)mobs.add(m);});
            var body=mobs.stream().filter(m->m.getTemplateId()>=8800000 && m.getTemplateId()<=8800002).findFirst();
            Rect bounds=ZakumRoute.hazard(u.getField()).orElse(null);
            var lane=bounds==null?null:ZakumRoute.lane(bounds,u.getX());
            if(body.isPresent() && member.role()!=KpqCrewPreparation.Role.MAGE)mobs.removeIf(m->m!=body.orElseThrow());
            if(bounds!=null && !ZakumRoute.clear(bounds,u.getX())){
                stopHurricane(u);
                var graph=KpqRun.navigation(u);
                for(int n:positions(graph,u,p->lane.test(p)&&ZakumRoute.clear(bounds,p.x()))){
                    if(move(u,graph,n,lane))break;
                }
                traceClaw(member,"retreating from body contact");
                continue;
            }
            mobs.sort(targetOrder(member.role(),body.isPresent(),
                    mob->CrewActions.raidReach(u,mob,member.role(),u.getX(),u.getY())));
            if(mobs.isEmpty())stopHurricane(u);
            traceClaw(member,mobs.isEmpty()?"no targets":"no reachable firing position");
            if(preferPlatformInterior(u,member.role(),mobs,lane)){
                traceClaw(member,"moving away from ledge");continue;
            }
            boolean handled=false;
            for(var mob:mobs){
                if(member.role()==KpqCrewPreparation.Role.ARCHER && u.getSkillLevel(3121004)>0 && CrewActions.raidReach(u,mob,member.role(),u.getX(),u.getY())){
                    fireHurricane(u,mob,now);handled=true;break;
                }
                stopHurricane(u);
                if(member.role()==KpqCrewPreparation.Role.THIEF){
                    if(CrewActions.raidReach(u,mob,member.role(),u.getX(),u.getY())){
                        int before=mob.getHp();
                        var result=claws.computeIfAbsent(u.getId(),id->new CrewClawCombat(u)).tick(now,mob,List.of());
                        if(mob.getHp()<before)clawHits.merge(u.getId(),1,Integer::sum);
                        traceClaw(member,result+" at "+mob.getTemplateId());
                        if(result!=CrewClawCombat.Result.IDLE)ready.put(u.getId(),now+700);
                        handled=true;break;
                    }
                } else if(CrewActions.raidAttack(u,mob,member.role())){ready.put(u.getId(),now+800);handled=true;break;}
                var graph=KpqRun.navigation(u);
                var shots=positions(graph,u,p->(lane==null || lane.test(p))
                        && CrewActions.raidReach(u,mob,member.role(),p.x(),p.y()));
                if(ranged(member.role())){
                    var points=graph.points();
                    shots=shots.stream().sorted(Comparator.comparingInt((Integer n)->stanceScore(u,points.get(n))).reversed()).toList();
                }
                for(int n:shots){
                    if(move(u,graph,n,lane)){handled=true;traceClaw(member,"routing to "+mob.getTemplateId());break;}
                }
                if(handled)break;
            }
            if(!handled && bounds!=null && crossByPortal(u,member.role(),mobs,bounds,lane)){
                traceClaw(member,"using upper portal");
                ready.put(u.getId(),now+125);
            }
        }
    }
    private static boolean ranged(KpqCrewPreparation.Role role){
        return role==KpqCrewPreparation.Role.ARCHER || role==KpqCrewPreparation.Role.THIEF
                || role==KpqCrewPreparation.Role.MAGE;
    }

    static int stanceScore(User u,CrewNavigation.Point p){
        return Math.min(ZakumRoute.EDGE_MARGIN,ZakumRoute.edgeClearance(u.getField(),p.x(),p.foothold()));
    }

    private boolean preferPlatformInterior(User u,KpqCrewPreparation.Role role,List<Mob> targets,
                                           java.util.function.Predicate<CrewNavigation.Point> lane){
        if(!ranged(role) || u.getFoothold()<=0)return false;
        int currentClearance=ZakumRoute.edgeClearance(u.getField(),u.getX(),u.getFoothold());
        if(currentClearance>=ZakumRoute.EDGE_MARGIN ||
                targets.stream().noneMatch(m->CrewActions.raidReach(u,m,role,u.getX(),u.getY())))return false;
        var graph=KpqRun.navigation(u);
        var points=graph.points();
        // Look past artificial foothold IDs and nearby ledges. Keep the current
        // shot if there is no reachable improvement rather than abandoning DPS.
        var interior=positions(graph,u,p->(lane==null || lane.test(p))
                && stanceScore(u,p)>currentClearance
                && targets.stream().anyMatch(m->CrewActions.raidReach(u,m,role,p.x(),p.y())));
        for(int n:interior.stream().sorted(Comparator.comparingInt((Integer i)->stanceScore(u,points.get(i))).reversed()).toList()){
            if(move(u,graph,n,lane)){stopHurricane(u);return true;}
        }
        return false;
    }

    private static List<Integer> positions(CrewNavigation graph,User u,java.util.function.Predicate<CrewNavigation.Point> good){
        var points=graph.points();
        return java.util.stream.IntStream.range(0,points.size())
                .filter(n->points.get(n).motion()==CrewNavigation.Motion.WALK && good.test(points.get(n))).boxed()
                .sorted(Comparator.comparingDouble(n->Math.hypot(points.get(n).x()-u.getX(),points.get(n).y()-u.getY())))
                .toList();
    }

    private static boolean move(User u,CrewNavigation graph,int node,java.util.function.Predicate<CrewNavigation.Point> lane){
        var future=CrewMotion.moveTo(u,graph,node,lane,point->ZakumRoute.allowsNextFrame(u,point));
        return !future.isDone() || future.getNow(false);
    }

    private static boolean crossByPortal(User u,KpqCrewPreparation.Role role,List<Mob> targets,Rect bounds,
                                         java.util.function.Predicate<CrewNavigation.Point> lane){
        var field=u.getField();
        var entry=ZakumRoute.entry(field,bounds,u.getX());
        if(entry.isEmpty())return false;
        var exit=ZakumRoute.exit(field,entry.get());
        if(exit.isEmpty())return false;
        var graph=KpqRun.navigation(u);
        var from=ZakumRoute.landingNode(graph,entry.get());
        var to=ZakumRoute.landingNode(graph,exit.get());
        if(from.isEmpty() || to.isEmpty())return false;
        var opposite=ZakumRoute.lane(bounds,graph.points().get(to.getAsInt()).x());
        // Don't oscillate through portals when the other side can't offer a firing position either.
        boolean useful=positions(graph,u,p->opposite.test(p)
                && targets.stream().anyMatch(m->CrewActions.raidReach(u,m,role,p.x(),p.y()))).stream()
                .anyMatch(n->n==to.getAsInt() || !graph.route(to.getAsInt(),n,opposite).isEmpty());
        if(!useful)return false;
        if(ZakumRoute.usePortal(u,graph,bounds,entry.get()))return true;
        return move(u,graph,from.getAsInt(),lane);
    }
    static Comparator<Mob> targetOrder(KpqCrewPreparation.Role role,boolean bodyPhase,
                                       java.util.function.Predicate<Mob> reachable){
        // Pick the preferred arm among valid shots. When no arm is in range, seek
        // the preferred arm first and fall back if the navigator cannot reach it.
        return Comparator.comparingInt((Mob m)->targetPriority(m,role,bodyPhase))
                .thenComparing(m->!reachable.test(m))
                .thenComparingInt(m->armRank(m.getTemplateId()))
                .thenComparingInt(Mob::getTemplateId)
                .thenComparingInt(Mob::getId);
    }

    private static int armRank(int id){
        int rank=ARM_ORDER.indexOf(id);
        return rank<0?Integer.MAX_VALUE:rank;
    }

    static int targetPriority(Mob mob,KpqCrewPreparation.Role role,boolean bodyPhase){
        // Use the encounter IDs: intermediate native parts need not set the boss flag.
        boolean part=mob.getTemplateId()>=8800000 && mob.getTemplateId()<=8800010;
        if(bodyPhase && role==KpqCrewPreparation.Role.MAGE)return part?1:0;
        return part?0:1;
    }

    public String status(){return members.stream().map(m->m.user().getCharacterName()+" hp="+m.user().getHp()+" map="+m.user().getFieldId()).reduce((a,b)->a+"\n"+b).orElse("");}
}
