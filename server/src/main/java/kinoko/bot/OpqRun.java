package kinoko.bot;

import kinoko.provider.ReactorProvider;
import kinoko.script.party.OrbisPQ;
import kinoko.script.party.OrbisPQOptional;
import kinoko.server.field.Instance;
import kinoko.util.Rect;
import kinoko.world.field.Field;
import kinoko.world.field.FieldObject;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.mob.Mob;
import kinoko.world.field.reactor.Reactor;
import kinoko.world.user.User;
import kinoko.world.user.stat.CharacterTemporaryStat;

import kinoko.world.job.explorer.Bowman;
import kinoko.world.job.explorer.Magician;
import kinoko.world.job.explorer.Pirate;
import kinoko.world.job.explorer.Thief;
import kinoko.world.job.explorer.Warrior;

import java.time.Instant;
import java.util.*;
import java.util.function.BooleanSupplier;
import static kinoko.script.party.OrbisPQ.*;

/** Human-led OPQ crew using real movement, puzzle feedback, offerings and combat. */
final class OpqRun implements TowerCrewService.Run {
    private final User leader;
    private final List<Actor> actors;
    private final CrewEncounters encounters = new CrewEncounters();
    private static final Map<Integer,String> ROOM_DOORS = Map.of(
            WALKWAY,"in00", STORAGE,"in01", MUSIC,"in02", ASCENT,"in05", GARDEN,"in06");

    private static final class Actor {
        final User user;
        final KpqCrewPreparation.Role role;
        final CrewSupport support;
        Field field;
        FieldObject target;
        long ready, ailmentSince;
        final int[] columns={1,1,1,1,1,1,1,1};
        int attemptedRow=-1,leverTrial;
        final Set<String> announced=new HashSet<>();
        Actor(LpqRun.Member member) { user=member.user(); role=member.role(); support=new CrewSupport(user); }
    }

    OpqRun(User leader,List<LpqRun.Member> members) {
        this.leader=leader;
        actors=members.stream().map(Actor::new).toList();
    }

    public void update() {
        update(System.currentTimeMillis());
    }

    void update(long now) {
        var active=new HashSet<Field>();
        for (Actor a:actors) {
            if (a.field!=a.user.getField()) {
                CrewMotion.cancel(a.user);
                a.field=a.user.getField(); a.target=null; a.ready=0; a.ailmentSince=0;
            }
            if(a.user.getFieldId()==LOBBY && a.field!=null){Arrays.fill(a.columns,1);a.attemptedRow=-1;a.leverTrial=0;a.announced.clear();}
            if (a.user.getHp()>0 && OrbisPQ.instance(a.user).isPresent()) active.add(a.field);
        }
        List<User> bots=actors.stream().map(a->a.user).toList();
        for (Field field:active) encounters.tick(field,bots,now);
        for (Actor a:actors) {
            User u=a.user;
            // Session starts after all native party joins. Lobby casts must never reach another party.
            if (a.field == leader.getField() && u.getFieldId() == LOBBY) {
                if (CrewSupport.inLobby(leader,u,LOBBY)
                        && castSupport(a, now, true)) a.ready = now + 900;
                continue;
            }
            if(u.getFieldId()==EXIT && leader.getFieldId()==LOBBY && !u.hasDialog() && now>=a.ready){talk(a,2013001);continue;}
            if (!active.contains(a.field) || u.getHp()<=0 || u.hasDialog() || now<a.ready) continue;
            if (u.getHp()<u.getMaxHp()*0.65 || u.getMp()<u.getMaxMp()*0.2) CrewActions.potion(u);
            var stat=u.getSecondaryStat();
            boolean sick=List.of(CharacterTemporaryStat.Seal,CharacterTemporaryStat.Darkness,
                    CharacterTemporaryStat.Weakness,CharacterTemporaryStat.Curse,CharacterTemporaryStat.Poison)
                    .stream().anyMatch(stat::hasOption);
            if (!sick) a.ailmentSince=0;
            else if (a.ailmentSince==0) a.ailmentSince=now;
            else if (now-a.ailmentSince>=3000 && CrewActions.allCure(u)) a.ailmentSince=now;
            if (stat.hasOption(CharacterTemporaryStat.Stun) || CrewMotion.isMoving(u)) continue;
            if (a.role==KpqCrewPreparation.Role.MAGE && !stat.hasOption(CharacterTemporaryStat.MagicGuard)
                    && !stat.hasOption(CharacterTemporaryStat.Seal) && CrewActions.buff(u,2001002)) {
                a.ready=now+900;continue;
            }
            a.target=null;
            int map=a.field.getFieldId();
            // Keep puzzle rooms eligible. Do not interrupt movement or the entrance cloud roles.
            if (map != ENTRANCE && map != SUCCESS && castSupport(a, now, false)) {
                a.ready=now+900;
                continue;
            }
            Integer roomPiece=ROOM_PIECES.get(map);
            if(roomPiece!=null && u.getInventoryManager().getItemCount(roomPiece)>0
                    && leader.getField()==a.field && a.announced.add("carrying-"+roomPiece)){
                say(u,"I have the statue piece. Let's return to Center Tower.");
            }
            var instance=OrbisPQ.instance(u).orElseThrow();
            if (map==ENTRANCE) entrance(a,instance);
            else if(map==GARDEN && (done(instance,"restored") || u.getInventoryManager().getItemCount(GRASS)>0))portal(a,"in00");
            else if(map==SUCCESS)talk(a,2013002);
            else if(map==CENTER && (hasStatueOffer(u) || done(instance,"restored")))center(a,instance);
            else if (leader.getField().getFieldStorage()==a.field.getFieldStorage() && map!=leader.getFieldId()) {
                if(finishRoomBeforeFollowing(a,instance,roomPiece))continue;
                String door=map==CENTER?ROOM_DOORS.get(leader.getFieldId()):map==GARDEN?"in00":ROOM_DOORS.containsKey(map)?"st00":null;
                if(map==CENTER && OrbisPQOptional.MAPS.contains(leader.getFieldId()))door="hiden00";
                if(OrbisPQOptional.MAPS.contains(map))door=optionalDoor(map,leader.getFieldId());
                if (door!=null) portal(a,door);
            } else {
                switch(map){
                    case CENTER -> center(a,instance);
                    case MUSIC -> music(a,instance);
                    case ASCENT -> ascent(a,instance);
                    case WALKWAY -> {
                        walkway(a,instance);
                    }
                    case STORAGE -> {
                        if(OrbisPQ.storageSolved(instance))claimPiece(a,instance);
                        else fight(a);
                    }
                    case GARDEN -> garden(a,instance);
                    case SUCCESS -> talk(a,2013002);
                    default -> {
                        if(OrbisPQOptional.JAILS.contains(map))jail(a);
                        else if(OrbisPQOptional.MAPS.contains(map) && map!=OrbisPQOptional.HUB)
                            breakReactors(a,r->r.getTemplateId()==2002017 || r.getTemplateId()==2002018);
                    }
                }
            }
        }
    }

    private static boolean castSupport(Actor actor, long now, boolean lobby) {
        return actor.support.tick(now, Instant.now(), skill -> switch (skill) {
            case Magician.MAGIC_GUARD -> lobby;
            case Thief.HASTE_SHAD, Warrior.RAGE, Magician.MEDITATION_IL, Thief.DAGGER_BOOSTER,
                 Warrior.WEAPON_BOOSTER_HERO, Bowman.BOW_BOOSTER, Bowman.SOUL_ARROW_BM, Pirate.KNUCKLE_BOOSTER -> true;
            default -> false;
        }).cast();
    }

    private boolean finishRoomBeforeFollowing(Actor a,Instance i,Integer roomPiece) {
        int map=a.field.getFieldId();
        if(roomPiece!=null && !done(i,"awarded_"+roomPiece)) {
            switch(map) {
                case MUSIC -> music(a,i);
                case ASCENT -> ascent(a,i);
                case WALKWAY -> walkway(a,i);
                case STORAGE -> {if(OrbisPQ.storageSolved(i))claimPiece(a,i);else fight(a);}
                default -> throw new IllegalStateException("Unknown statue room "+map);
            }
            return true;
        }
        if(map==GARDEN && !i.getUsers().stream().anyMatch(u->u.getInventoryManager().getItemCount(GRASS)>0)) {
            garden(a,i);
            return true;
        }
        if(OrbisPQOptional.JAILS.contains(map) && !a.field.getMobPool().isEmpty()) {
            jail(a);
            return true;
        }
        if(OrbisPQOptional.MAPS.contains(map) && map!=OrbisPQOptional.HUB && !OrbisPQOptional.JAILS.contains(map)) {
            var box=a.field.getReactorPool().getBy(r->!r.isLastState() && (r.getTemplateId()==2002017 || r.getTemplateId()==2002018));
            if(box.isPresent()) {
                breakReactors(a,r->r.getTemplateId()==2002017 || r.getTemplateId()==2002018);
                return true;
            }
        }
        return false;
    }

    private static boolean hasStatueOffer(User user) {
        return user.getInventoryManager().getItemCount(GRASS)>0 ||
                ROOM_PIECES.values().stream().anyMatch(item->user.getInventoryManager().getItemCount(item)>0);
    }

    private void walkway(Actor a,Instance i) {
        if(count(i,"fragments")>=30)claimPiece(a,i);
        else if(!gather(a,FRAGMENT))fight(a);
    }

    private static String optionalDoor(int current,int destination) {
        if(current==OrbisPQOptional.HUB) {
            for(int n=0;n<OrbisPQOptional.JAILS.size();n++) {
                int jail=OrbisPQOptional.JAILS.get(n);
                if(destination>=jail && destination<=jail+2)return "in0"+(n+1);
            }
            return "out00";
        }
        if(OrbisPQOptional.JAILS.contains(current))
            return destination==current+1 || destination==current+2?"in00":"out00";
        return "out00";
    }

    private void jail(Actor actor) {
        if(actor.field.getMobPool().isEmpty())return;
        var instance=OrbisPQ.instance(actor.user).orElseThrow();
        if(done(instance,"jail_active_"+actor.field.getFieldId())){
            fight(actor);
            return;
        }
        if(!scout(actor))return;
        var levers=new ArrayList<Reactor>();
        actor.field.getReactorPool().forEach(r->{if(r.getTemplateId()==2008007)levers.add(r);});
        levers.sort(Comparator.comparingInt(Reactor::getY).reversed());
        int lowest=levers.stream().mapToInt(Reactor::getY).max().orElse(Integer.MIN_VALUE);
        for(Reactor lever:levers){
            if(lever.getY()<lowest-100)continue;
            if(act(actor,lever,box(lever,75,65),()->CrewActions.hitOpqProp(actor.user,lever,actor.role),1000))return;
        }
    }

    private void entrance(Actor a, Instance instance) {
        if (done(instance,"entrance_clear")) {
            if (scout(a) && leader.getField()==a.field && a.announced.add("entrance-ready")) {
                say(a.user,"We're ready. Speak with Eak when you'd like to enter the tower, we will follow.");
            }
            if (leader.getFieldId()!=ENTRANCE && !portal(a,"in00")) {
                var eak=a.field.getNpcPool().getByTemplateId(2013001);
                if (eak.isPresent()) talk(a,2013001);
            }
            return;
        }
        if (gather(a,CLOUD)) return;
        List<Reactor> clouds=new ArrayList<>();
        a.field.getReactorPool().forEach(r->{if(r.getTemplateId()==2002001 && !r.isLastState() && available(a,r)) clouds.add(r);});
        nearest(a,clouds);
        // Start at the high clouds; descending early can leave isolated ledges above the crew.
        clouds.sort(Comparator.comparingInt(Reactor::getY));
        for (Reactor cloud:clouds) {
            if (box(cloud,75,65).isInsideRect(a.user.getX(),a.user.getY())
                    && act(a,cloud,box(cloud,75,65),()->CrewActions.hitOpqProp(a.user,cloud,a.role),850)) return;
        }
        for (Reactor cloud:clouds) {
            if (act(a,cloud,box(cloud,75,65),()->CrewActions.hitOpqProp(a.user,cloud,a.role),850)) return;
        }
        int count=a.user.getInventoryManager().getItemCount(CLOUD);
        if (count==0) return;
        Reactor eak=a.field.getReactorPool().getByTemplateId(2006000).orElseThrow();
        Rect offering=ReactorProvider.getReactorTemplate(2006000).orElseThrow().getDropEvent(20,CLOUD,0,0)
                .orElseThrow().getRect().translate(eak.getX(),eak.getY());
        act(a,eak,offering,()->offering.isInsideRect(a.user.getX(),a.user.getY()) && CrewActions.drop(a.user,CLOUD,count),1000);
    }


    private static boolean done(Instance i,String key) { return i.getVariable(key).orElse("").equals("1"); }
    private static int count(Instance i,String key) {
        try { return Integer.parseInt(i.getVariable(key).orElse("0")); }
        catch(NumberFormatException ignored) { return 0; }
    }
    private boolean scout(Actor a) {
        return actors.stream().filter(s->s.user.getField()==a.field && s.user.getHp()>0).findFirst().orElse(null)==a;
    }
    private boolean talk(Actor a,int id) {
        var npc=a.field.getNpcPool().getByTemplateId(id).orElse(null);
        return npc!=null && act(a,npc,box(npc,350,250),()->CrewActions.talk(a.user,id),1200);
    }
    private boolean offer(Actor a,int item,int quantity) {
        if(a.user.getInventoryManager().getItemCount(item)<quantity)return false;
        var reactors=new ArrayList<Reactor>();
        a.field.getReactorPool().forEach(reactors::add);
        for(var r:nearest(a,reactors)){
            var event=ReactorProvider.getReactorTemplate(r.getTemplateId()).orElseThrow()
                    .getDropEvent(r.getState(),item,r.getX(),r.getY());
            if(event.isEmpty())continue;
            var area=event.get().getRect().translate(r.getX(),r.getY());
            if(act(a,r,area,()->area.isInsideRect(a.user.getX(),a.user.getY()) &&
                    CrewActions.drop(a.user,item,quantity),6000))return true;
        }
        return false;
    }
    private boolean breakReactors(Actor a,java.util.function.Predicate<Reactor> filter) {
        var boxes=new ArrayList<Reactor>();
        a.field.getReactorPool().forEach(r->{if(!r.isLastState() && filter.test(r) && available(a,r))boxes.add(r);});
        for(var r:nearest(a,boxes))
            if(act(a,r,box(r,75,65),()->CrewActions.hitOpqProp(a.user,r,a.role),850))return true;
        return false;
    }
    private void music(Actor a,Instance i) {
        if (scout(a) && a.announced.add("music-ready")) {
            say(a.user,"Lobby: We'll split up to find today's record and play it. Stay nearby; we'll speak with Eak for the statue piece.");
        }
        if(done(i,"music_correct")){claimPiece(a,i);return;}
        int record=count(i,"record_item");
        if(offer(a,record,1) || gather(a,record))return;
        if(actors.stream().anyMatch(other -> other.field==a.field
                && other.user.getInventoryManager().getItemCount(record)>0))return;
        breakReactors(a,r->r.getTemplateId()>=2002004 && r.getTemplateId()<=2002010);
    }
    private void claimPiece(Actor a,Instance i) {
        Integer piece=ROOM_PIECES.get(a.field.getFieldId());
        if(piece!=null && !done(i,"awarded_"+piece) && scout(a))talk(a,2013001);
    }
    private void center(Actor a,Instance i) {
        if(done(i,"restored")){talk(a,2013002);return;}
        for(int item:ROOM_PIECES.values())if(offer(a,item,1) || gather(a,item))return;
        if(offer(a,GRASS,1) || gather(a,GRASS))return;
        if(!done(i,"awarded_"+ROOM_PIECES.get(MUSIC))){
            if(scout(a) && a.announced.add("lobby-door")){
                say(a.user,"We'll head to the first room, the Lobby. We'll wait at the bottom-left portal until you enter.");
            }
            a.field.getPortalByName(ROOM_DOORS.get(MUSIC)).ifPresent(door ->
                    approach(a,new Rect(door.getX()-35,door.getY()-25,door.getX()+35,door.getY()+35)));
            return;
        }
    }
    private void garden(Actor a,Instance i) {
        if(OrbisPQ.isBossLabWaiting(a.field))return;
        if(done(i,"boss_dead")){
            if(offer(a,GRASS,1) || gather(a,GRASS))return;
            if(a.user.getInventoryManager().getItemCount(GRASS)>0){portal(a,"in00");return;}
            if(gather(a,GRASS) || offer(a,STRANGER_SEED,1) || gather(a,STRANGER_SEED))return;
            breakReactors(a,r->r.getTemplateId()==2002003);
            return;
        }
        if(done(i,"boss_spawned")){fight(a);return;}
        if(scout(a) && (gather(a,SEED) || offer(a,SEED,1)))return;
        fight(a);
    }
    private void ascent(Actor a,Instance i) {
        if(done(i,"ascent_clear")){claimPiece(a,i);return;}
        if(!scout(a))return;
        int progress=count(i,"ascent_"+a.user.getCharacterId());
        if(a.attemptedRow>=0){
            if(progress<=a.attemptedRow)a.columns[a.attemptedRow]=a.columns[a.attemptedRow]%4+1;
            a.attemptedRow=-1;
        }
        if(progress<8){
            String name=String.format("rp%02d%d",progress+1,a.columns[progress]);
            var p=a.field.getPortalByName(name).orElseThrow();
            if(CrewActions.portal(a.user,name)){
                a.attemptedRow=progress;a.ready=System.currentTimeMillis()+800;
            }else approach(a,new Rect(p.getX()-30,p.getY()-50,p.getX()+30,p.getY()+50));
            return;
        }
        // Try lever combinations through actual hits and the normal clear response.
        int candidate=a.leverTrial^(a.leverTrial>>1);
        for(int bit=0;bit<3;bit++){
            final String name=String.valueOf(bit+1);
            var lever=a.field.getReactorPool().getBy(r->name.equals(r.getName())).orElseThrow();
            int wanted=(candidate>>bit)&1;
            if(lever.getState()!=wanted){
                act(a,lever,box(lever,75,65),()->CrewActions.hitOpqProp(a.user,lever,a.role),1000);
                return;
            }
        }
        a.leverTrial=(a.leverTrial+1)%8;
    }
    private static void say(User user,String text) {
        CrewActions.sayToParty(user, text);
    }

    private boolean gather(Actor a,int item) {
        List<Drop> drops=new ArrayList<>();
        a.field.getDropPool().forEach(d->{
            if (d.getItem()!=null && d.getItem().getItemId()==item
                    && (!(d.getSource() instanceof User) || d.getSource()==a.user &&
                        d.getCreateTime().plusSeconds(6).isBefore(java.time.Instant.now()))
                    && d.canPickUp(a.user) && available(a,d)) drops.add(d);
        });
        for (Drop d:nearest(a,drops)) {
            if (act(a,d,box(d,30,35),()->CrewActions.pickUp(a.user,d),350)) return true;
        }
        return false;
    }

    private void fight(Actor a) {
        List<Mob> mobs=new ArrayList<>();
        a.field.getMobPool().forEach(m->{if(m.getHp()>0)mobs.add(m);});
        for (Mob m:nearest(a,mobs)) {
            int reach=(a.role==KpqCrewPreparation.Role.SWORD||a.role==KpqCrewPreparation.Role.THIEF||a.role==KpqCrewPreparation.Role.PIRATE)?80:175;
            if (act(a,m,box(m,reach,35),()->CrewActions.opqAttack(a.user,m,a.role),1000)) return;
        }
    }

    private boolean portal(Actor a,String name) {
        if (CrewActions.portal(a.user,name)) { a.ready=System.currentTimeMillis()+750;return true; }
        return a.field.getPortalByName(name).map(p->approach(a,new Rect(p.getX()-35,p.getY()-65,p.getX()+35,p.getY()+65))).orElse(false);
    }

    private boolean available(Actor actor,FieldObject object) {
        return actors.stream().noneMatch(a->a!=actor && a.target==object);
    }
    private static <T extends FieldObject> List<T> nearest(Actor a,List<T> candidates) {
        candidates.sort(Comparator.comparingDouble(obj->Math.hypot(a.user.getX()-obj.getX(),a.user.getY()-obj.getY())));
        return candidates;
    }
    private static Rect box(FieldObject obj,int dx,int dy) {
        return new Rect(obj.getX()-dx,obj.getY()-dy,obj.getX()+dx,obj.getY()+dy);
    }
    private boolean act(Actor a,FieldObject obj,Rect area,BooleanSupplier use,int delay) {
        if (use.getAsBoolean()) {
            a.ready=System.currentTimeMillis()+delay;
        } else if (!approach(a,area)) return false;
        a.target=obj;return true;
    }
    private static boolean approach(Actor a,Rect area) {
        var graph=KpqRun.navigation(a.user);
        var points=graph.points();
        var candidates=new ArrayList<Integer>();
        for(int i=0;i<points.size();i++) {
            var p=points.get(i);
            if(p.motion()==CrewNavigation.Motion.WALK && area.isInsideRect(p.x(),p.y())) candidates.add(i);
        }
        candidates.sort(Comparator.comparingDouble(i->Math.hypot(a.user.getX()-points.get(i).x(),a.user.getY()-points.get(i).y())));
        for(int i:candidates) {
            var p=points.get(i);
            if(a.user.getX()==p.x() && a.user.getY()==p.y()) continue;
            var motion=CrewMotion.moveTo(a.user,graph,i);
            if(!motion.isDone() || motion.getNow(false)) return true;
        }
        // Some native rooms connect otherwise isolated platforms with same-map doors.
        // Use those portal definitions through the transfer handler, never coordinate warps.
        var start=graph.groundNode(a.user.getX(),a.user.getY());
        if(start.isPresent()){
            record Door(kinoko.provider.map.PortalInfo portal,int source,int destination){}
            var doors=new ArrayList<Door>();
            for(var p:a.field.getMapInfo().getPortalInfos()){
                if(!p.hasDestinationField() || p.getDestinationFieldId()!=a.field.getFieldId())continue;
                var destination=a.field.getPortalByName(p.getDestinationPortalName()).orElse(null);
                if(destination==null)continue;
                var from=graph.groundNode(p.getX(),p.getY()-8);
                var to=graph.groundNode(destination.getX(),destination.getY()-8);
                if(from.isPresent() && to.isPresent()) {
                    var source=points.get(from.getAsInt());
                    // A foothold far below a portal is not a place from which Up can activate it.
                    if(Math.abs(source.x()-p.getX())<=35 && Math.abs(source.y()-p.getY())<=65)
                        doors.add(new Door(p,from.getAsInt(),to.getAsInt()));
                }
            }
            record Visit(int node,int cost,Door first){}
            var queue=new PriorityQueue<Visit>(Comparator.comparingInt(Visit::cost));
            var costs=new HashMap<Integer,Integer>();costs.put(start.getAsInt(),0);
            queue.add(new Visit(start.getAsInt(),0,null));Door best=null;int bestCost=Integer.MAX_VALUE;
            while(!queue.isEmpty()){
                var visit=queue.remove();if(visit.cost()!=costs.get(visit.node()) || visit.cost()>=bestCost)continue;
                for(int target:candidates){
                    int distance=routeCost(graph,visit.node(),target);
                    if(distance<Integer.MAX_VALUE && visit.cost()+distance<bestCost){best=visit.first();bestCost=visit.cost()+distance;}
                }
                for(var door:doors){
                    int distance=routeCost(graph,visit.node(),door.source());
                    if(distance==Integer.MAX_VALUE)continue;
                    int cost=visit.cost()+distance+750;
                    if(cost<costs.getOrDefault(door.destination(),Integer.MAX_VALUE)){
                        costs.put(door.destination(),cost);
                        queue.add(new Visit(door.destination(),cost,visit.first()==null?door:visit.first()));
                    }
                }
            }
            if(best!=null){
                if(CrewActions.portal(a.user,best.portal().getPortalName())){a.ready=System.currentTimeMillis()+750;return true;}
                var move=CrewMotion.moveTo(a.user,graph,best.source());
                return !move.isDone() || move.getNow(false);
            }
        }
        return false;
    }
    private static int routeCost(CrewNavigation graph,int from,int to){
        if(from==to)return 0;var route=graph.route(from,to);
        return route.isEmpty()?Integer.MAX_VALUE:route.stream().mapToInt(CrewNavigation.Edge::duration).sum();
    }
    public String status() {return actors.stream().map(a->a.user.getCharacterName()+" map="+a.user.getFieldId()+" xy="+a.user.getX()+","+a.user.getY()+" hp="+a.user.getHp()+" dialog="+a.user.hasDialog()+" moving="+CrewMotion.isMoving(a.user)+" attempted="+a.attemptedRow+" columns="+Arrays.toString(a.columns)+" ready="+Math.max(0,a.ready-System.currentTimeMillis())).collect(java.util.stream.Collectors.joining("\n")); }
}
