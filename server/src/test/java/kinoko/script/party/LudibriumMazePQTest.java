package kinoko.script.party;

import kinoko.bot.CrewActions;
import kinoko.provider.*;
import kinoko.script.common.ScriptManager;
import kinoko.server.ServerConfig;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.field.Field;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.mob.Mob;
import kinoko.world.item.ItemVariationOption;
import kinoko.world.user.User;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.lang.reflect.InvocationHandler;

import static kinoko.script.party.LudibriumMazePQ.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class LudibriumMazePQTest {
    @BeforeAll static void providers() {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY,"Map.wz")));
        MapProvider.initialize(); NpcProvider.initialize(); ItemProvider.initialize();
        MobProvider.initialize(); ReactorProvider.initialize(); RewardProvider.initialize();
    }

    @Test void restoredRollyAndAllInstalledRoutesLeadToRoomSixteen() {
        var town=Field.from(null,MapProvider.getMapInfo(LOBBY).orElseThrow());
        try {
            var rolly=town.getNpcPool().getByTemplateId(ROLLY).orElseThrow();
            assertEquals(town.getPortalByName(LOBBY_PORTAL).orElseThrow().getY(),rolly.getY());
            assertEquals("party_ludimaze_enter",NpcProvider.getNpcTemplate(ROLLY).orElseThrow().getScript());
            for(int start=FIRST;start<GOAL;start++) {
                int current=start;
                for(int i=0;current!=GOAL && i<16;i++) {
                    var step=nextStep(current,GOAL).orElseThrow();
                    assertTrue(routes(current).contains(step.portal()));
                    current=step.portal().getDestinationFieldId();
                    assertTrue(MapProvider.getMapInfo(current).orElseThrow()
                            .getPortalByName(step.portal().getDestinationPortalName()).isPresent());
                }
                assertEquals(GOAL,current,"native route from "+start);
            }
            assertFalse(eligible(50,1));assertTrue(eligible(51,1));assertTrue(eligible(70,1));
            assertFalse(eligible(71,1));assertFalse(eligible(55,0));
        } finally { town.getFieldEventFuture().cancel(true); }
    }

    @Test void realTauroBoxUnblocksFourMonstersAndOneKillDropsRealPartyTickets() {
        var instance=instance(FIRST+5);
        var field=instance.getFieldStorage().getFieldById(FIRST+5).orElseThrow();
        var bot=EllinForestPQTest.fixtureUser(field,2,true);
        try {
            var box=field.getReactorPool().getByTemplateId(8091004).orElseThrow();
            var script=sm((proxy,method,args)->switch(method.getName()){
                case "getField"->field;
                case "getUser"->bot;
                case "getSource"->box;
                default->throw new AssertionError(method.getName());
            });
            box4(script);
            assertEquals(0,field.getMobPool().getCount());
            for(int i=0;i<4;i++)assertTrue(box.tryHit(0));
            assertTrue(box.isLastState());
            box4(script);box4(script);
            assertEquals(4,field.getMobPool().getCount(),"a real box cannot spawn twice");
            instance.setMobDefeatedHandler(mob->awardTicket(instance,mob));
            var tauro=field.getMobPool().getByTemplateId(7130100).orElseThrow();
            tauro.damage(bot,tauro.getHp(),0);
            var drop=field.getDropPool().getBy(d->d.getSource()==tauro && d.getItem()!=null
                    && d.getItem().getItemId()==TICKET).orElseThrow();
            assertTrue(List.of(25,50).contains((int)drop.getItem().getQuantity()));
            bot.setX(drop.getX());bot.setY(drop.getY());
            assertTrue(crewCollects(drop,bot));
            assertTrue(CrewActions.pickUp(bot,drop));
            assertTrue(tickets(bot)>=25);
        } finally { instance.getFieldStorage().clear(); }
    }

    @Test void ticketHandoffUsesGroundDropsAndPietriConsumesOnce() {
        var instance=instance(GOAL);
        var field=instance.getFieldStorage().getFieldById(GOAL).orElseThrow();
        var leader=EllinForestPQTest.fixtureUser(field,1,false);
        var bot=EllinForestPQTest.fixtureUser(field,2,true);
        var other=EllinForestPQTest.fixtureUser(field,3,true);
        var info=ItemProvider.getItemInfo(TICKET).orElseThrow();
        var p=field.getPortalByName("sp").orElseThrow();
        var floor=field.getFootholdBelow(p.getX(),p.getY()-15).orElseThrow();
        for(var user:List.of(leader,bot,other)) {
            user.setX(p.getX());user.setY(floor.getYFromX(p.getX()));user.setFoothold(floor.getSn());
            instance.addUser(user);
        }
        var warps=new ArrayList<Integer>();
        var payout=sm((proxy,method,args)->switch(method.getName()){
            case "getFieldId"->GOAL;
            case "getField"->field;
            case "getUser"->leader;
            case "sayOk"->null;
            case "removeItem"->leader.getInventoryManager().removeItem((int)args[0],(int)args[1]).isPresent();
            case "partyWarp"->{warps.add((int)args[0]);yield null;}
            default->throw new AssertionError(method.getName());
        });
        try {
            assertTrue(bot.getInventoryManager().addItem(info.createItem(bot.getNextItemSn(),29,ItemVariationOption.NORMAL)).isPresent());
            assertTrue(deliverStack(bot,leader));
            var drops=new ArrayList<Drop>();
            field.getDropPool().forEach(drops::add);
            assertEquals(1,drops.size());
            assertFalse(crewCollects(drops.getFirst(),bot),"delivered tickets are no longer crew loot");
            assertTrue(CrewActions.pickUp(leader,drops.getFirst()));
            assertEquals(29,tickets(leader));
            pietri(payout);
            assertTrue(warps.isEmpty());
            assertTrue(bot.getInventoryManager().addItem(info.createItem(bot.getNextItemSn(),71,ItemVariationOption.NORMAL)).isPresent());
            assertTrue(deliverStack(bot,leader));
            assertEquals(0,tickets(bot));
            var rest=field.getDropPool().getBy(d->d.getSource()==bot).orElseThrow();
            assertTrue(CrewActions.pickUp(leader,rest));
            assertEquals(100,tickets(leader));
            pietri(payout);pietri(payout);
            assertEquals(List.of(REWARD),warps);
            assertEquals(0,tickets(leader));
        } finally { instance.getFieldStorage().clear(); }
    }

    private static Instance instance(int field) {
        var instance=new Instance(79,EXIT,null,Instant.now().plusSeconds(900));
        instance.setVariable("lmpq_run","1");instance.setVariable("lmpq_party","7");
        instance.setFieldStorage(InstanceFieldStorage.from(instance,List.of(MapProvider.getMapInfo(field).orElseThrow())));
        return instance;
    }

    private static ScriptManager sm(InvocationHandler h) {
        return (ScriptManager)Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),new Class<?>[]{ScriptManager.class},h);
    }
}
