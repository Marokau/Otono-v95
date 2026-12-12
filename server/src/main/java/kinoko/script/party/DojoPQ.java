package kinoko.script.party;

import kinoko.packet.field.FieldPacket;
import kinoko.packet.world.WvsContext;
import kinoko.provider.ItemProvider;
import kinoko.provider.item.ItemSpecType;
import kinoko.world.GameConstants;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.drop.DropEnterType;
import kinoko.world.field.drop.DropLeaveType;
import kinoko.world.field.drop.DropOwnType;
import kinoko.world.field.mob.Mob;
import kinoko.world.item.ItemVariationOption;
import kinoko.script.common.Script;
import kinoko.script.common.ScriptHandler;
import kinoko.script.common.ScriptManager;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.field.Field;
import kinoko.world.user.User;

import java.lang.ref.WeakReference;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Source-only normal Dojo route preview. Point/belt persistence and gauge powers are not yet implemented. */
public final class DojoPQ extends ScriptHandler {
    private static final String OWNER="dojo_owner",GROUP="dojo_party",SOLO="dojo_solo",ROSTER="dojo_roster";
    private static final int HARD_LIMIT=75*60;
    private static final Map<Instance,WeakReference<Run>> runs=new WeakHashMap<>();

    public static boolean previewEnabled() {
        return Boolean.getBoolean("otono.preview.dojo");
    }

    @Script("dojang_enter") public static void soGong(ScriptManager sm) {
        if (!previewEnabled()) {
            sm.sayOk("Mu Lung Dojo is not available in this build.");
            return;
        }
        var user=sm.getUser();
        var active=active(sm.getField(),user);
        if(active!=null) {
            boolean rest=active.state.floor().resting();
            int answer=sm.askMenu(rest?"This is a rest floor. Regroup, then start the next round.":"Finish the floor's fight or end your run.",
                    rest?Map.of(0,"Continue",1,"Leave Dojo",2,"Stay here"):Map.of(1,"Leave Dojo",2,"Stay here"));
            if(active(sm.getField(),user)!=active)return;
            if(answer==1)sm.warp(DojoCatalog.EXIT,"sp");
            if(answer==0&&rest)advance(sm);
            return;
        }
        if(sm.getFieldId()!=DojoCatalog.HALL||user.isAutomated())return;
        int answer=sm.askMenu("Mu Lung Dojo route preview: fight through the native 38 floors alone or with a party. " +
                "Training-point prizes and special gauge skills are not available in this draft.",
                Map.of(0,"Enter alone",1,"Enter with party",2,"Not now"));
        if (answer==0||answer==1)enter(sm,answer==0);
    }

    private static void enter(ScriptManager sm,boolean solo) {
        var leader=sm.getUser();var field=sm.getField();
        if(leader.getField()!=field||field.getFieldId()!=DojoCatalog.HALL||leader.getHp()<=0)return;
        var members=solo?List.of(leader):field.getUserPool().getPartyMembers(leader.getPartyId());
        if(!solo&&(!leader.isPartyBoss()||leader.getPartyId()==0||members.stream().noneMatch(u->u==leader))) {
            sm.sayOk("Ask the party leader to register.");return;
        }
        if(members.stream().anyMatch(u->u.getHp()<=0||u.getField()!=field)
                ||!DojoCatalog.eligible(members.stream().map(User::getLevel).toList(),solo)) {
            sm.sayOk(solo?"Come back at level 25 or later.":"Bring three to six living players, all level 25+, with at most 30 levels between them.");return;
        }
        var maps=DojoCatalog.FLOORS.stream().map(f->f.map(solo)).toList();
        var roster=members.stream().map(u->u.getCharacterId()+"").collect(java.util.stream.Collectors.joining(","));
        var vars=Map.of(OWNER,Integer.toString(leader.getCharacterId()),GROUP,Integer.toString(solo?0:leader.getPartyId()),
                SOLO,solo?"1":"0",ROSTER,roster);
        if(solo)sm.warpInstance(maps,"sp",DojoCatalog.EXIT,HARD_LIMIT,vars);
        else sm.partyWarpInstance(maps,"sp",DojoCatalog.EXIT,HARD_LIMIT,vars);
        if(leader.getField().getFieldStorage() instanceof InstanceFieldStorage storage) {
            var run=ensure(storage.getInstance());
            if(run!=null){
                storage.getInstance().setRestrictedItems(List.of(2022430,2022431,2022432,2022433));
                run.state.enter(leader.getField(),Instant.now());
            }
        }
    }

    @Script("dojang_Eff") public static void firstFloorArrival(ScriptManager sm){arrive(sm);}
    @Script("dojang_1st") public static void firstRoundArrival(ScriptManager sm){arrive(sm);}
    private static void arrive(ScriptManager sm) {
        var field=sm.getField();
        if(!(field.getFieldStorage() instanceof InstanceFieldStorage storage))return;
        var run=ensure(storage.getInstance());
        if(run==null||!run.hasMember(sm.getUser()))return;
        if(run.state.enter(field,Instant.now()))run.showClock(sm.getUser());
    }

    @Script("dojang_up") public static void nextBoss(ScriptManager sm){advance(sm);}
    @Script("dojang_next") public static void nextRound(ScriptManager sm){advance(sm);}
    private static void advance(ScriptManager sm) {
        var user=sm.getUser();
        var run=active(sm.getField(),user);
        if(run==null)return;
        if(user.getCharacterId()!=run.owner||user.getHp()<=0||(!run.solo&&!user.isPartyBoss())){
            sm.message("Have the party leader use the doorway.");return;
        }
        var field=sm.getField();
        if(run.state.mapId()!=field.getFieldId())return;
        var next=run.state.advance(field,Instant.now());
        if(next.isEmpty()){sm.message("The floor isn't clear yet.");return;}
        if(next.getAsInt()==DojoCatalog.ROOF)
            sm.message("Mu Lung Dojo cleared. Training-point prizes are not awarded in this route preview.");
        if(run.solo)sm.warp(next.getAsInt(),"sp");
        else sm.partyWarp(next.getAsInt(),"sp");
    }

    @Script("dojang_Msg") public static void board(ScriptManager sm) {
        if(sm.getFieldId()==DojoCatalog.ENTRANCE)sm.message("Speak to So Gong inside the Dojo Hall.");
    }
    @Script("dojang_QcheckSet") public static void exitNotice(ScriptManager sm) {
        // The native exit/rooftop has a quest callback. No persistent ledger is written in this draft.
    }

    static Run active(Field field,User user) {
        if(field==null||user==null||user.getField()!=field||!(field.getFieldStorage() instanceof InstanceFieldStorage storage))return null;
        var run=ensure(storage.getInstance());
        return run!=null&&run.hasMember(user)&&run.state.status()==DojoRunState.Status.ACTIVE?run:null;
    }

    static synchronized Run ensure(Instance instance) {
        if(!previewEnabled()||instance.getVariable(SOLO).isEmpty())return null;
        var known=runs.get(instance);
        var existing=known==null?null:known.get();
        if(existing!=null)return existing;
        var run=new Run(instance);
        runs.put(instance,new WeakReference<>(run));
        instance.setMobDefeatedHandler(mob->{
            if(run.state.defeat(mob,Instant.now())){
                mob.getField().broadcastPacket(WvsContext.scriptProgressMessage("Floor clear. Use the exit to move on."));
                dropRecovery(run,mob);
            }
        });
        instance.setUpdateHandler(run::update);
        return run;
    }

    private static boolean recovery(int id){return id>=2022430&&id<=2022433;}

    /**
     * Kinoko's v95 mob table has no recovery drops for the first 31 Dojo bosses.
     * Until historical weights are established, pick a single documented recovery item on a genuine floor defeat.
     */
    private static void dropRecovery(Run run,Mob mob){
        var field=mob.getField();
        if(run.state.floor().floor()==38)return; // no recovery after the last boss
        var looter=field.getUserPool().getById(mob.getFinishingAttackerId()).orElse(null);
        if(looter==null||!run.hasMember(looter))return;
        int roll=java.util.concurrent.ThreadLocalRandom.current().nextInt(10);
        int itemId=roll<3?2022430:roll<8?2022431:roll==8?2022432:2022433;
        var item=ItemProvider.getItemInfo(itemId).orElseThrow().createItem(looter.getNextItemSn(),1,ItemVariationOption.NORMAL);
        var drop=Drop.item(run.solo?DropOwnType.USEROWN:DropOwnType.PARTYOWN,mob,item,run.solo?looter.getCharacterId():run.party);
        field.getDropPool().addDrop(drop,DropEnterType.CREATE,mob.getX(),mob.getY()-GameConstants.DROP_HEIGHT,0);
    }

    public static boolean consumePickup(User user,Drop drop,DropLeaveType leaveType,int petIndex) {
        if(!previewEnabled()||drop.getItem()==null||!recovery(drop.getItem().getItemId()))return false;
        var field=user.getField();
        if(field==null||!(field.getFieldStorage() instanceof InstanceFieldStorage storage)
                ||storage.getInstance().getVariable(SOLO).isEmpty())return false;
        var run=active(field,user);
        if(run==null)return true; // no ordinary inventory pickup for outsiders in a Dojo run
        if(drop.getField()!=field||!drop.canPickUp(user)||user.getHp()<=0||run.state.mapId()!=field.getFieldId()
                ||!(drop.getSource() instanceof Mob mob)||mob.getTemplateId()!=run.state.floor().bossTemplate()
                ||Math.abs(user.getX()-drop.getX())>65||Math.abs(user.getY()-drop.getY())>65)return true;
        var info=ItemProvider.getItemInfo(drop.getItem().getItemId()).orElseThrow();
        if(info.getSpec(ItemSpecType.consumeOnPickup)!=1 || !field.getDropPool().removeDrop(drop,leaveType,user.getCharacterId(),petIndex,0))
            return true;
        if(run.solo||info.getSpec(ItemSpecType.party)!=1)user.setConsumeItemEffect(info);
        else field.getUserPool().getPartyMembers(run.party).stream().filter(u->u.getHp()>0&&run.hasMember(u))
                .forEach(u->u.setConsumeItemEffect(info));
        return true;
    }

    static final class Run {
        final DojoRunState state;
        final boolean solo;
        final int owner,party;
        final List<Integer> roster;
        final Map<Integer,Byte> lastClock=new HashMap<>();
        final Instant started=Instant.now();
        boolean exitSent,ownerSeen;

        Run(Instance instance) {
            solo=instance.getVariable(SOLO).orElse("").equals("1");
            owner=Integer.parseInt(instance.getVariable(OWNER).orElseThrow());
            party=Integer.parseInt(instance.getVariable(GROUP).orElseThrow());
            roster=java.util.Arrays.stream(instance.getVariable(ROSTER).orElseThrow().split(",")).map(Integer::parseInt).toList();
            state=new DojoRunState(instance,solo,Instant.now());
        }
        boolean hasMember(User user){return roster.contains(user.getCharacterId())&&(solo||user.getPartyId()==party);}

        void showClock(User user) {
            int left=(int)Math.max(0,Duration.between(Instant.now(),state.deadline()).toSeconds());
            user.write(FieldPacket.clock(left));
            lastClock.put(user.getCharacterId(),user.getFieldKey());
        }

        void update(Instance instance) {
            if(exitSent||state.status()==DojoRunState.Status.COMPLETE)return;
            var clock=Instant.now();
            var users=instance.getUsers();
            boolean hasOwner=users.stream().anyMatch(u->u.getCharacterId()==owner&&hasMember(u)&&u.getClient().getUser()==u&&
                    u.getClient().getChannel().isActive());
            ownerSeen|=hasOwner;
            if(!state.live(clock)||(!users.isEmpty()&&!hasOwner&&(ownerSeen||clock.isAfter(started.plusSeconds(3))))) {
                var node=instance.getChannelServerNode();
                if(node==null)return;
                var safe=node.getFieldById(DojoCatalog.EXIT).orElse(null);
                if(safe==null)return;
                var portal=safe.getPortalByName("sp").orElseThrow();
                exitSent=true;
                for(var user:new ArrayList<>(users)){
                    user.write(WvsContext.scriptProgressMessage("The Dojo run has ended."));
                    user.warp(safe,portal,false,false);
                }
                return;
            }
            for(var user:users){
                var field=user.getField();
                if(field==null||field.getFieldId()!=state.mapId())continue;
                state.enter(field,clock);
                var prior=lastClock.get(user.getCharacterId());
                if(prior==null||prior!=user.getFieldKey())showClock(user);
            }
        }
    }
}
