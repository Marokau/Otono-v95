package kinoko.script.party;

import kinoko.bot.TowerCrewService;
import kinoko.packet.field.FieldEffectPacket;
import kinoko.packet.field.MobPacket;
import kinoko.packet.world.WvsContext;
import kinoko.provider.MobProvider;
import kinoko.provider.ReactorProvider;
import kinoko.script.common.*;
import kinoko.server.field.*;
import kinoko.server.node.ServerExecutor;
import kinoko.world.field.Field;
import kinoko.world.field.drop.*;
import kinoko.world.field.mob.*;
import kinoko.world.field.reactor.Reactor;
import kinoko.world.user.User;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Normal Zakum fight. The separate prequest/trials are still unfinished. */
public final class ZakumBattle extends ScriptHandler {
    public static final int LOBBY=211042400, ALTAR=280030000, EYE=4001017;
    public static final int MIN_LEVEL=50,TIME_LIMIT=3600;
    public static Optional<Instance> instance(User user){
        return user.getField().getFieldStorage() instanceof InstanceFieldStorage s &&
                s.getInstance().getVariable("zakum").orElse("").equals("1")?Optional.of(s.getInstance()):Optional.empty();
    }
    private static boolean flag(Instance i,String key){return i.getVariable(key).orElse("").equals("1");}
    @Script("zakum_accept")
    public static void enter(ScriptManager sm){
        if(sm.getFieldId()!=LOBBY)return;
        var options = new LinkedHashMap<Integer, String>();
        options.put(0, "Enter with my party");
        options.put(1, "I would like to hear more details.");
        options.put(2, PqDialogue.BOT_PQ_MENU_OPTION);
        int option=sm.askMenu("#eZakum's Altar#n\r\nTo challenge Zakum, you'll need to form a Zakum Squad.\r\n"
                + "Talk to me if you are willing to form a Zakum Squad.", options);
        if(sm.getFieldId()!=LOBBY)return;
        if(option==1){
            sm.sayOk("Members must be level 50 or above. Bring one Eye of Fire. The battle lasts up to 60 minutes. "
                    + "The separate Zakum trials are not available here.");
            return;
        }
        if(option==2){
            showBotMenu(sm);return;
        }
        if(option!=0)return;
        User leader=sm.getUser();
        if(!leader.isPartyBoss() || !sm.checkParty(1,u->u.getHp()>0&&u.getLevel()>=MIN_LEVEL)){
            sm.sayOk("Your party leader must register all living level-50-or-higher members here.");return;
        }
        if(sm.getItemCount(EYE)<1){sm.sayOk("Bring your own Eye of Fire to summon Zakum.");return;}
        try {
            TowerCrewService.ZAKUM.prepareEntry(leader);
        } catch(IllegalStateException e) {
            sm.sayOk("Your Zakum crew could not be resupplied. Make sure the whole crew is in the lobby, then try again.");
            return;
        }
        sm.partyWarpInstance(List.of(ALTAR),"sp",LOBBY,TIME_LIMIT,
                Map.of("zakum","1","leader",String.valueOf(leader.getCharacterId()),
                        "party",String.valueOf(leader.getPartyId())));
        Instance raid=instance(leader).orElseThrow();
        raid.requireParty(leader.getPartyId());
        Field altar=raid.getFieldStorage().getFieldById(ALTAR).orElseThrow();
        var portal=altar.getPortalByName("sp").orElseThrow();
        for(User bot:TowerCrewService.ZAKUM.members(leader)){
            if(bot.getPartyId()!=leader.getPartyId()) {
                raid.requireParty(bot.getPartyId());
                bot.warp(altar,portal,false,false);
            }
        }
        initialize(raid);
        sm.sayOk("Gather your party and prepare your buffs. Drop one Eye of Fire on the altar to summon Zakum. Your crew leaves monster drops for you.");
    }
    static void showBotMenu(ScriptManager sm) {
        var options = new LinkedHashMap<Integer, String>();
        options.put(0,"Assemble a 12-member level-150 battle crew");
        options.put(1,"Dismiss my battle crew");
        int option=sm.askMenu(PqDialogue.BOT_PQ_MENU_TITLE,options);
        if(sm.getFieldId()!=LOBBY)return;
        if(option==0)sm.sayOk(TowerCrewService.ZAKUM.assemble(sm.getUser()));
        if(option==1){
            TowerCrewService.ZAKUM.dismiss(sm.getUser());
            sm.sayOk("Your Zakum crew has been dismissed.");
        }
    }

    public static void initialize(Instance i){
        Field field=i.getFieldStorage().getFieldById(ALTAR).orElseThrow();
        field.setMobSpawn(false);
        i.setMobDefeatedHandler(mob->defeated(i,mob));
        i.setUpdateHandler(run->{
            if(!flag(run,"complete") && run.getUsers().stream().noneMatch(u->u.getHp()>0))
                run.setVariable("failed","1");
        });
    }
    public static boolean handleDrop(Reactor reactor,Drop drop){
        if(!(reactor.getField().getFieldStorage() instanceof InstanceFieldStorage storage) ||
                !flag(storage.getInstance(),"zakum"))return false;
        if(reactor.getTemplateId()!=2111001 || drop.getItem()==null || drop.getItem().getItemId()!=EYE)return true;
        var event=ReactorProvider.getReactorTemplate(2111001).orElseThrow()
                .getDropEvent(0,EYE,drop.getX(),drop.getY());
        if(event.isPresent() && offeringInside(reactor,drop,event.get().getRect()))
            ServerExecutor.schedule(reactor.getField(),()->consumeOffering(reactor,drop),5,TimeUnit.SECONDS);
        return true;
    }
    // The native altar rectangle ends two pixels above this map's landing foothold.
    // Allow the four-pixel item-anchor offset without widening the horizontal offering zone.
    private static boolean offeringInside(Reactor reactor,Drop drop,kinoko.util.Rect rect){
        return rect.translate(reactor.getX(),reactor.getY()).isInsideRect(drop.getX(),drop.getY()-4);
    }
    public static boolean consumeOffering(Reactor reactor,Drop drop){
        if(!(reactor.getField().getFieldStorage() instanceof InstanceFieldStorage storage))return false;
        Instance i=storage.getInstance();
        if(!flag(i,"zakum") || flag(i,"summoned") || flag(i,"failed") || Instant.now().isAfter(i.getExpireTime()) ||
                !(drop.getSource() instanceof User owner) || !i.getUsers().contains(owner) || owner.getHp()<=0 ||
                drop.getItem()==null || drop.getItem().getItemId()!=EYE || drop.getItem().getQuantity()<1)return false;
        var event=ReactorProvider.getReactorTemplate(2111001).orElseThrow().getDropEvent(0,EYE,drop.getX(),drop.getY());
        if(event.isEmpty() || !offeringInside(reactor,drop,event.get().getRect()))return false;
        Field field=reactor.getField();
        if(!field.getDropPool().removeDrop(drop,DropLeaveType.TIMEOUT,0,0,0))return false;
        i.setVariable("summoned","1");
        reactor.setState(event.get().getNextState());
        if(drop.getItem().getQuantity()>1){
            var rest=new kinoko.world.item.Item(drop.getItem());rest.setQuantity((short)(drop.getItem().getQuantity()-1));
            field.getDropPool().addDrop(Drop.item(DropOwnType.USEROWN,owner,rest,owner.getCharacterId()),DropEnterType.CREATE,drop.getX(),drop.getY()-10,0);
        }
        field.broadcastPacket(FieldEffectPacket.changeBgm("Bgm06/FinalFight"));
        int displayId=field.getNewObjectId();
        i.setVariable("dormant_body",String.valueOf(displayId));
        field.broadcastPacket(MobPacket.mobEnterField(dormantBody(field,reactor,displayId)));
        for(int id=8800003;id<=8800010;id++)spawn(field,id,reactor.getX(),reactor.getY());
        return true;
    }
    // Send a suspended sprite only. It must not enter the combat pool or receive a controller.
    private static Mob dormantBody(Field field,Reactor altar,int id){
        int x=altar.getX();
        var floor=field.getFootholdBelow(x,altar.getY()-80).orElseThrow();
        var body=new Mob(MobProvider.getMobTemplate(8800000).orElseThrow(),null,x,floor.getYFromX(x),floor.getSn());
        body.setId(id);
        body.setSummonType(MobAppearType.SUSPENDED.getValue());
        body.setMoveAction(MobActionType.STAND.getValue()<<1);
        return body;
    }

    // The suspended sprite is not an AI-controlled target, but companions must route around it.
    public static java.util.Optional<Mob> routingTorso(Field field){
        if(field.getFieldId()!=ALTAR || !(field.getFieldStorage() instanceof InstanceFieldStorage storage))
            return java.util.Optional.empty();
        Instance i=storage.getInstance();
        if(!flag(i,"zakum") || flag(i,"complete") || flag(i,"failed"))return java.util.Optional.empty();
        return i.getVariable("dormant_body").flatMap(id->field.getReactorPool().getByTemplateId(2111001)
                .map(altar->dormantBody(field,altar,Integer.parseInt(id))));
    }

    public static void showDormantBody(Field field,User user){
        if(field.getFieldId()!=ALTAR || !(field.getFieldStorage() instanceof InstanceFieldStorage storage))return;
        Instance i=storage.getInstance();
        if(!flag(i,"zakum") || flag(i,"body_started"))return;
        i.getVariable("dormant_body").ifPresent(id -> field.getReactorPool().getByTemplateId(2111001)
                .ifPresent(altar -> user.write(MobPacket.mobEnterField(dormantBody(field,altar,Integer.parseInt(id))))));
    }

    private static void spawn(Field field,int template,int x,int y){
        var floor=field.getFootholdBelow(x,y-80).orElseThrow();
        field.getMobPool().addMob(new Mob(MobProvider.getMobTemplate(template).orElseThrow(),null,x,floor.getYFromX(x),floor.getSn()));
    }
    private static void defeated(Instance i,Mob mob){
        int id=mob.getTemplateId();
        if(id>=8800003 && id<=8800010){
            if(i.getVariable("arm_"+id).isPresent())return;
            i.setVariable("arm_"+id,"1");
            long killed=java.util.stream.IntStream.rangeClosed(8800003,8800010).filter(n->i.getVariable("arm_"+n).isPresent()).count();
            if(killed==8 && !flag(i,"body_started")){
                Field field=mob.getField();
                i.setVariable("body_started","1");
                var altar=field.getReactorPool().getByTemplateId(2111001).orElseThrow();
                i.getVariable("dormant_body").ifPresent(displayId -> field.broadcastPacket(MobPacket.mobLeaveField(
                        dormantBody(field,altar,Integer.parseInt(displayId)),MobLeaveType.REMAINHP)));
                spawn(field,8800000,altar.getX(),altar.getY());
            }
        }else if(id==8800002 && !flag(i,"complete")){
            i.setVariable("complete","1");
            mob.getField().broadcastPacket(FieldEffectPacket.screen("quest/party/clear"));
            for(User user:i.getUsers())kinoko.bot.CrewActions.progress(user, "Zakum is defeated. Collect your drops, then speak to Amon to leave.");
        }
    }
    @Script("Zakum06")
    public static void leave(ScriptManager sm){
        if(instance(sm.getUser()).isPresent() && sm.askYesNo("Leave Zakum's Altar? Collect your drops before leaving."))sm.warp(LOBBY,"sp");
    }
    @Script("Zakum05")
    public static void entrancePortal(ScriptManager sm){sm.warp(LOBBY,"west00");}
}
