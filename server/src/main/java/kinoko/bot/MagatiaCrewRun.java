package kinoko.bot;

import kinoko.handler.stage.MigrationHandler;
import kinoko.packet.field.ChatGroupType;
import kinoko.packet.field.FieldPacket;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.server.packet.NioBufferInPacket;
import kinoko.server.packet.OutPacket;
import kinoko.script.party.MagatiaPQ;
import kinoko.world.GameConstants;
import kinoko.world.field.Field;
import kinoko.world.field.npc.Npc;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.mob.Mob;
import kinoko.world.field.reactor.Reactor;
import kinoko.world.user.User;
import kinoko.world.user.stat.CharacterTemporaryStat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** Dedicated companions take the ordinary stage actions; the human leader handles dialogue and group transitions. */
final class MagatiaCrewRun {
    private static final int LIQUID=4001132,BEAKER=2618000;
    private static final Set<CharacterTemporaryStat> CURABLE=Set.of(CharacterTemporaryStat.Poison,CharacterTemporaryStat.Seal,
            CharacterTemporaryStat.Darkness,CharacterTemporaryStat.Weakness,CharacterTemporaryStat.Curse,CharacterTemporaryStat.Slow);
    private final User leader;
    private final List<Actor> actors;
    private final MagatiaLabCrew lab;
    private final CrewEncounters encounters=new CrewEncounters();
    private InstanceFieldStorage storage;
    private boolean tunnelWaitingAnnounced, tunnelOrderAnnounced;
    private final Set<Integer> announcedRooms = new java.util.HashSet<>();

    record Member(User user,MagatiaCrewPreparation.Member role) {}
    private static final class Actor {
        final Member member;
        final CrewHandler handler;
        final TunnelMemory tunnel=new TunnelMemory();
        final java.util.EnumMap<CharacterTemporaryStat,Long> ailments=new java.util.EnumMap<>(CharacterTemporaryStat.class);
        final java.util.Set<Integer> unreachableBooks=new java.util.HashSet<>();
        Npc book;
        long bookClaimedAt;
        Drop pendingLiquid;
        long liquidSettlesAt;

        long readyAt;
        Actor(Member member){
            this.member=member;
            // Keep the existing regular-room potion thresholds while moving recovery into the shared tick.
            this.handler=new CrewHandler(member.user(),new CrewRecovery.Policy(60,28,1000,3000));
        }
    }

    MagatiaCrewRun(User leader,List<Member> members) {
        this.leader=leader;
        this.actors=members.stream().map(Actor::new).toList();
        lab=new MagatiaLabCrew(leader,byRole(MagatiaCrewPreparation.Member.SWORD),
                byRole(MagatiaCrewPreparation.Member.THIEF),byRole(MagatiaCrewPreparation.Member.MAGE));
    }
    private User byRole(MagatiaCrewPreparation.Member role){
        return actors.stream().filter(a->a.member.role()==role).findFirst().orElseThrow().member.user();
    }

    void update() {
        var field=leader.getField();
        if (field != null && MagatiaPQ.isLobby(field.getFieldId())) {
            long now=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
            for (var actor : actors) actor.handler.supportLobby(leader,field.getFieldId(),now,java.time.Instant.now());
            return;
        }
        if(field==null||!leader.isPartyBoss()||leader.getPartyId()==0
                ||!(field.getFieldStorage() instanceof InstanceFieldStorage current)) return;
        int base=Integer.parseInt(current.getInstance().getVariable("magatia_base").orElse("0"));
        if(base!=926100000&&base!=926110000) return;
        if(storage!=current){
            storage=current;
            lab.reset();
            for(var actor:actors){
                actor.tunnel.reset();actor.ailments.clear();actor.handler.resetRecovery();actor.readyAt=0;
                actor.book=null;actor.unreachableBooks.clear();actor.pendingLiquid=null;
            }
            tunnelWaitingAnnounced=false;tunnelOrderAnnounced=false;
            announcedRooms.clear();
        }
        int room=field.getFieldId()-base;
        announceStage(room, field, current);
        if(room>=300&&room<=304) announceTunnelOrder(current);
        long now=System.currentTimeMillis();
        long decisionTime=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
        var steps=new java.util.HashMap<User,CrewHandler.Step>();
        for(var actor:actors){
            var bot=actor.member.user();
            if(present(bot,current)) steps.put(bot,actor.handler.tick(decisionTime,java.time.Instant.now(),false));
        }
        var assigned=room==200?lab.update(now,bot->steps.containsKey(bot)&&steps.get(bot).allowsJob()):Set.<User>of();
        var sameRoom=actors.stream().map(a->a.member.user()).filter(u->active(u,current)&&u.getField()==field).toList();
        if(room==1||room==100||room==200||room==203||room==401)encounters.tick(field,sameRoom,now);
        for(var actor:actors) {
            var bot=actor.member.user();
            var step=steps.get(bot);
            if(step==null||!step.allowsJob()||assigned.contains(bot)||CrewMotion.isMoving(bot)||bot.hasDialog()
                    ||now<actor.readyAt || bot.getSecondaryStat().hasOption(CharacterTemporaryStat.Stun)) continue;
            int activeRoom=bot.getFieldId()-base;
            if(room>=300&&room<=400&&activeRoom>=300&&activeRoom<=304) {
                if(activeRoom==300&&actor.handler.supportJob(decisionTime,java.time.Instant.now(),MagatiaCrewRun::travelBuff)){
                    actor.readyAt=now+500;continue;
                }
                runTunnel(actor,now,activeRoom);continue;
            }
            if(bot.getField()!=field) continue;
            if(room==0){
                if(actor.handler.supportJob(decisionTime,java.time.Instant.now(),MagatiaCrewRun::travelBuff)){actor.readyAt=now+500;continue;}
                searchBooks(actor,current,base,now);continue;
            }
            if(room==100 && actor.member.role()==MagatiaCrewPreparation.Member.SWORD
                    && fillBeaker(bot,now,actor)) continue;
            if((room==1||room==100||room==200||room==203||room==300||room==400||room==401)
                    && actor.handler.supportJob(decisionTime,java.time.Instant.now(),
                            id->room!=300&&room!=400||travelBuff(id))){
                actor.readyAt=now+500;continue;
            }
            if(room==500) {
                int npc=base==926100000?2112008:2112009;
                if(CrewActions.talk(bot,npc)) actor.readyAt=now+850;
                continue;
            }
            if(room==1||room==100||room==200||room==203||room==401) attack(actor,step,room,now,decisionTime);
        }
    }

    static boolean timedCureDue(java.util.Map<CharacterTemporaryStat,Long> firstSeen,long now,
                                java.util.function.Predicate<CharacterTemporaryStat> present) {
        for(var stat:CURABLE){
            if(present.test(stat))firstSeen.putIfAbsent(stat,now);
            else firstSeen.remove(stat);
        }
        return firstSeen.values().stream().anyMatch(first->now-first>=3000);
    }

    private boolean active(User user,InstanceFieldStorage current) { return user.getHp()>0&&present(user,current); }

    private boolean present(User user,InstanceFieldStorage current) {
        return user.getField()!=null&&user.getField().getFieldStorage()==current
                && user.getPartyId()==leader.getPartyId()&&user.getClient().getUser()==user
                && user.getClient().getChannel().isActive();
    }

    private void searchBooks(Actor actor,InstanceFieldStorage current,int base,long now) {
        var bot=actor.member.user();
        var field=bot.getField();
        var instance=current.getInstance();
        int letter=base==926100000?4001131:4001130;
        if(bot.getInventoryManager().getItemCount(letter)>0){
            if(!near(bot,leader.getX(),leader.getY(),22,22)){
                MagatiaLabCrew.seek(bot,leader.getX(),leader.getY(),20,20);return;
            }
            if(MagatiaPQ.dropCrewLetter(bot,leader))
                CrewActions.sayToParty(bot,"I found a letter and dropped it next to you.");
            return;
        }
        if(instance.getVariable("magatia_letter_found").isPresent()
                && field.getReactorPool().getByTemplateId(2618005).map(Reactor::isLastState).orElse(false))return;
        if(actor.book!=null&&(MagatiaPQ.bookSearched(instance,actor.book.getId())||now-actor.bookClaimedAt>12_000)){
            if(!MagatiaPQ.bookSearched(instance,actor.book.getId()))actor.unreachableBooks.add(actor.book.getId());
            actor.book=null;
        }
        int template=base==926100000?2112007:2112013;
        var books=new ArrayList<Npc>();
        field.getNpcPool().forEach(n->{
            if(n.getTemplateId()==template&&!MagatiaPQ.bookSearched(instance,n.getId())
                    && !actor.unreachableBooks.contains(n.getId())
                    && actors.stream().noneMatch(other->other!=actor&&other.book==n))books.add(n);
        });
        while(true){
            if(actor.book==null){
                actor.book=books.stream().min(Comparator.comparingInt(n->distance(bot,n.getX(),n.getY()))).orElse(null);
                actor.bookClaimedAt=now;
                if(actor.book==null)return;
            }
            var book=actor.book;
            if(near(bot,book.getX(),book.getY(),66,72)&&CrewActions.talkObject(bot,book)){
                actor.readyAt=now+850;return;
            }
            if(MagatiaLabCrew.seek(bot,book.getX(),book.getY(),60,66))return;
            actor.unreachableBooks.add(book.getId());
            books.remove(book);
            actor.book=null;
        }
    }

    private static boolean fillBeaker(User bot,long now,Actor actor) {
        var field=bot.getField();
        var beakers=new ArrayList<Reactor>();
        field.getReactorPool().forEach(r->{if(r.getTemplateId()==BEAKER&&!r.isLastState())beakers.add(r);});
        if(beakers.isEmpty()) return false;
        // Like v83, finish one flask before moving to the next. Only one tracked,
        // normal-sized inventory drop can be waiting for the native reactor.
        if(actor.pendingLiquid!=null){
            var drop=actor.pendingLiquid;
            if(field.getDropPool().getById(drop.getId()).orElse(null)==drop){
                if(now<actor.liquidSettlesAt)return true;
                // A leak or a misplaced drop can invalidate the queued reactor callback.
                // Recover it instead of letting a stale floor item block the entire crew.
                if(CrewActions.pickUp(bot,drop)){actor.pendingLiquid=null;return true;}
                if(MagatiaLabCrew.seek(bot,drop.getX(),drop.getY(),25,26))return true;
            }
            actor.pendingLiquid=null;
        }
        int count=bot.getInventoryManager().getItemCount(LIQUID);
        // Pick up loot already at our feet when no flask is under way instead of
        // walking back over the same route every seven items.
        if(count>=7&&count<21&&beakers.stream().noneMatch(r->r.getState()>0)){
            var nearby=field.getDropPool().getBy(d->isItem(d,LIQUID)&&!(d.getSource() instanceof User)
                    &&d.canPickUp(bot)&&near(bot,d.getX(),d.getY(),25,29)).orElse(null);
            if(nearby!=null&&CrewActions.pickUp(bot,nearby))return true;
        }
        var targets=beakers.stream().sorted(Comparator.<Reactor>comparingInt(r->-r.getState())
                .thenComparingInt(r->distance(bot,r.getX(),r.getY())).thenComparingInt(Reactor::getId)).toList();
        for(var current:targets) {
            if(!canFeedBeaker(current.getState(),count))continue;
            int x=current.getX();
            var floor=field.getFootholdBelow(x,current.getY()-14).orElse(null);
            if(floor!=null){
                int y=floor.getYFromX(x);
                if(!near(bot,x,y,15,11)||bot.getFoothold()<=0){
                    if(MagatiaLabCrew.seek(bot,x,y,14,10))return true;
                } else {
                    var oldIds=new java.util.HashSet<Integer>();
                    field.getDropPool().forEach(d->{if(d.getSource()==bot&&isItem(d,LIQUID))oldIds.add(d.getId());});
                    if(CrewActions.drop(bot,LIQUID,1)){
                        actor.pendingLiquid=field.getDropPool().getBy(d->d.getSource()==bot
                                &&isItem(d,LIQUID)&&!oldIds.contains(d.getId())).orElse(null);
                        actor.liquidSettlesAt=now+GameConstants.REACTOR_DROP_DELAY*1000L+1_200;
                        actor.readyAt=now+500;
                        if(actor.pendingLiquid!=null)return true;
                    }
                }
            }
        }
        var drops=new ArrayList<Drop>();
        field.getDropPool().forEach(drop->{
            if(isItem(drop,LIQUID)&&!(drop.getSource() instanceof User)&&drop.canPickUp(bot))drops.add(drop);
        });
        for(var drop:drops.stream().sorted(Comparator.comparingInt(d->distance(bot,d.getX(),d.getY()))).toList()) {
            if(CrewActions.pickUp(bot,drop)||MagatiaLabCrew.seek(bot,drop.getX(),drop.getY(),25,26))return true;
        }
        return false;
    }

    static boolean canFeedBeaker(int state,int count) {
        return count>0&&(state>0||count>=7);
    }

    static String stageIntro(int room) {
        return switch (room) {
            case 0 -> "Book Room: We'll split up and search the books. Once the switch is on, lead us through the entrance.";
            case 1 -> "Dark Tunnel: We'll clear the monsters with you. Take us through the exit when the room is clear.";
            case 100 -> "Unpleasant Lab: Our Crusader will collect the liquid and fill the beakers. Leave the drops beneath them for us.";
            case 200 -> "Special Lab: Our Hermit and Priest will fetch the files. Pick up what we bring back and give both files to Romeo or Juliet.";
            case 201 -> "Left Research Room: Our Hermit will search the boxes and bring the file back to the lab.";
            case 202 -> "Right Research Room: Our Priest will use Teleport to search the boxes and bring back the file.";
            case 203 -> "Yulete's Office: You start the fight by talking to Yulete. We'll help clear the room so you can find the switch.";
            case 300 -> "Lab Tunnel: Take the far-left tunnel. We'll solve our routes and send your full platform order.";
            case 301, 302, 303, 304 -> "Puzzle Room: We're testing our own portals. You can wait at the bottom for the full order.";
            case 400 -> "Final Approach: Let's regroup before you take us into the Center Lab.";
            case 401 -> "Center Lab: Talk to Yulete when we're together. Our Priest will watch the escort while we help fight Frankenroid.";
            default -> null;
        };
    }

    private void announceStage(int room, Field field, InstanceFieldStorage current) {
        var message = stageIntro(room);
        if (message == null || announcedRooms.contains(room)) return;
        var speaker = actors.stream().map(actor -> actor.member.user())
                .filter(bot -> active(bot, current) && bot.getField() == field && bot.getPartyId() == leader.getPartyId())
                .findFirst();
        if (speaker.isEmpty()) return;
        announcedRooms.add(room);
        leader.write(CrewActions.partyChatPacket(speaker.get(), message));
    }

    private static boolean travelBuff(int skill) {
        return skill==kinoko.world.job.explorer.Thief.HASTE_NL||skill==kinoko.world.job.explorer.Magician.HOLY_SYMBOL;
    }

    private static boolean tryHeal(User bot){
        boolean needed=bot.getField().getUserPool().getPartyMembers(bot.getPartyId()).stream().anyMatch(u->u.getHp()>0
                && u.getHp()<u.getMaxHp()/2 && near(bot,u.getX(),u.getY(),165,105));
        return needed&&CrewActions.buff(bot,kinoko.world.job.explorer.Magician.HEAL);
    }

    private static void attack(Actor actor,CrewHandler.Step step,int room,long now,long decisionTime){
        var bot=actor.member.user();var field=bot.getField();
        var mobs=new ArrayList<Mob>();
        field.getMobPool().forEach(mob->{if(mob.getHp()>0&&isTarget(room,mob.getTemplateId()))mobs.add(mob);});
        var ordered=mobs.stream().sorted(Comparator.<Mob>comparingInt(mob->{
            boolean guard=mob.getTemplateId()==9300150;
            boolean protect=actor.member.role()==MagatiaCrewPreparation.Member.MAGE;
            return room==401&&guard!=protect?1:0;
        }).thenComparingInt(mob->distance(bot,mob.getX(),mob.getY())).thenComparingInt(Mob::getId)).toList();
        if(actor.member.role()==MagatiaCrewPreparation.Member.THIEF){
            // The quest supplies only approved targets; the shared claw handler owns the native cast.
            for(var mob:ordered){
                var result=actor.handler.clawCombat(step,decisionTime,mob,ordered);
                if(result!=CrewClawCombat.Result.IDLE){actor.readyAt=now+750;return;}
            }
            // Find an actual firing position instead of insisting on walking up to a monster.
            for(var mob:ordered){
                if(!isLive(field,mob))continue;
                if(MagatiaLabCrew.seekFiringPosition(bot,mob))return;
            }
            return;
        }
        for(var mob:ordered) {
            if(!isLive(field,mob))continue;
            if(shootAt(actor,field,mob,now)||MagatiaLabCrew.seek(bot,mob.getX(),mob.getY(),75,42))return;
        }
    }

    private static boolean isLive(Field field,Mob mob) {
        return field.getMobPool().getById(mob.getId()).orElse(null)==mob&&mob.getHp()>0;
    }

    private static boolean shootAt(Actor actor,Field field,Mob mob,long now) {
        if(!isLive(field,mob)||!CrewActions.magatiaAttack(actor.member.user(),mob,actor.member.role()))return false;
        actor.readyAt=now+900;
        return true;
    }
    static boolean isTarget(int offset,int template) {
        return switch(offset) {
            case 1 -> template==9300145||template==9300146;
            case 100 -> template==9300147;
            case 200 -> template==9300148;
            case 203 -> template==9300143||template==9300144;
            case 401 -> template==9300139||template==9300140||template==9300151||template==9300152||template==9300150;
            default -> false;
        };
    }

    private void announceTunnelOrder(InstanceFieldStorage current) {
        if (tunnelOrderAnnounced) return;
        var speaker = actors.stream().map(a -> a.member.user())
                .filter(bot -> active(bot,current) && bot.getPartyId()==leader.getPartyId()).findFirst();
        if (speaker.isEmpty()) return;
        var order = platformOrder(actors.stream().map(a -> a.tunnel).toList());
        if (order != null) {
            tunnelOrderAnnounced = true;
            leader.write(FieldPacket.groupMessage(ChatGroupType.Party,speaker.get().getCharacterName(),
                    "Lab Tunnel order, bottom to top: "+order+". Platforms are numbered left to right."));
        } else if (!tunnelWaitingAnnounced) {
            tunnelWaitingAnnounced = true;
            leader.write(FieldPacket.groupMessage(ChatGroupType.Party,speaker.get().getCharacterName(),
                    "Lab Tunnel: Try the far-left door. You can wait for us to confirm all 10 platforms."));
        }
    }

    /** Each row uses four distinct correct platforms. Infer the leader's from observed bot routes only. */
    static String platformOrder(List<TunnelMemory> crew) {
        if (crew.size()!=3) return null;
        var order=new StringBuilder();
        for(int row=0;row<10;row++){
            int mask=0;
            for(var memory:crew){
                int column=memory.known[row];
                if(column<0||column>3)return null;
                mask|=1<<column;
            }
            if(Integer.bitCount(mask)!=3)return null;
            if(row>0 && row%3==0)order.append('-');
            order.append(1+Integer.numberOfTrailingZeros((~mask)&15));
        }
        return order.toString();
    }

    private int knownColumns(int row,Actor except) {
        int mask=0;
        for(var a:actors)if(a!=except&&a.tunnel.known[row]>=0)mask|=1<<a.tunnel.known[row];
        return mask;
    }

    private void runTunnel(Actor actor,long now,int room) {
        var bot=actor.member.user();
        if(room==300) {
            int assignment=actor.member.role().ordinal()+1;
            int leaderRoom=leader.getFieldId()%1000;
            if(leaderRoom==301+assignment)assignment=0;
            if(scriptPortal(bot,"pt0"+assignment,25,55))actor.readyAt=now+350;
            return;
        }
        var map=bot.getField();
        var success=map.getPortalByName("success").orElseThrow();
        if(Math.abs(bot.getY()-success.getY())<=90){
            actor.tunnel.observe(10,bot.getFieldKey());
            if(nearPortal(bot,"out00",25,55)){
                var p=OutPacket.of();
                p.encodeByte(bot.getFieldKey());p.encodeInt(0);p.encodeString("out00");
                p.encodeShort(bot.getX());p.encodeShort(bot.getY());p.encodeByte(0);p.encodeByte(0);p.encodeByte(0);
                MigrationHandler.handleUserTransferFieldRequest(bot,new NioBufferInPacket(p.getData()));
            }
            return;
        }
        int row=observedRow(bot);
        if(row<0)return;
        actor.tunnel.observe(row,bot.getFieldKey());
        if(actor.tunnel.awaiting(now))return;
        int column=actor.tunnel.choose(row,knownColumns(row,actor));
        if(column<0)return;
        String name="pt"+row+column;
        var portal=map.getPortalByName(name).orElseThrow();
        int top=portal.getY()-137,bottom=row==0?134:portal.getY()+80;
        if(!near(bot,portal.getX(),portal.getY(),22,24)||bot.getFoothold()<=0){
            MagatiaLabCrew.seek(bot,portal.getX(),portal.getY(),22,22,p->p.y()>=top&&p.y()<=bottom);
            return;
        }
        byte before=bot.getFieldKey();
        if(CrewActions.portal(bot,name)){
            actor.tunnel.attempt(row,column,before,now);
            actor.readyAt=now+350;
        }
    }

    private static int observedRow(User bot) {
        var portals=bot.getField().getMapInfo().getPortalInfos();
        var fail=bot.getField().getPortalByName("fail").orElseThrow();
        if(Math.abs(fail.getY()-bot.getY())<=90)return 0;
        return portals.stream().filter(p->p.getPortalName().matches("pt[0-9][0-3]")&&Math.abs(p.getY()-bot.getY())<=100)
                .min(Comparator.comparingInt(p->Math.abs(p.getY()-bot.getY()))).map(p->p.getPortalName().charAt(2)-'0').orElse(-1);
    }

    private static boolean scriptPortal(User bot,String name,int dx,int dy) {
        return nearPortal(bot,name,dx,dy)&&CrewActions.portal(bot,name);
    }
    private static boolean nearPortal(User bot,String name,int dx,int dy) {
        var p=bot.getField().getPortalByName(name).orElseThrow();
        if(near(bot,p.getX(),p.getY(),dx,dy))return true;
        MagatiaLabCrew.seek(bot,p.getX(),p.getY(),dx,Math.min(65,dy));return false;
    }

    /** Learns by observing the visible destination after attempting a portal; never reads the hidden table. */
    static final class TunnelMemory {
        final int[] rejected=new int[10], known=new int[10];
        int triedRow=-1,triedCol=-1;
        byte fieldKey;
        long deadline;
        TunnelMemory(){reset();}
        void reset(){
            java.util.Arrays.fill(rejected,0);java.util.Arrays.fill(known,-1);
            triedRow=-1;triedCol=-1;deadline=0;
        }
        int choose(int row,int knownTeammateColumns) {
            if(known[row]>=0)return known[row];
            int excluded=rejected[row]|knownTeammateColumns;
            for(int c=0;c<4;c++)if((excluded&(1<<c))==0)return c;
            return -1;
        }
        void attempt(int row,int col,byte before,long now){
            triedRow=row;triedCol=col;fieldKey=before;deadline=now+1500;
        }
        boolean awaiting(long now) {
            if(triedRow<0)return false;
            if(now<deadline)return true;
            triedRow=-1;
            return false;
        }
        void observe(int row,byte actualKey) {
            if(triedRow<0||actualKey==fieldKey)return;
            if(row==triedRow+1)known[triedRow]=triedCol;
            else if(row==0)rejected[triedRow]|=1<<triedCol;
            triedRow=-1;
        }
    }

    private static boolean isItem(Drop drop,int id){return drop.getItem()!=null&&drop.getItem().getItemId()==id;}
    private static boolean near(User user,int x,int y,int dx,int dy){return near(user.getX(),user.getY(),x,y,dx,dy);}
    private static boolean near(int a,int b,int x,int y,int dx,int dy){return Math.abs(a-x)<=dx&&Math.abs(b-y)<=dy;}
    private static int distance(User bot,int x,int y){return Math.abs(bot.getX()-x)+2*Math.abs(bot.getY()-y);}
}
