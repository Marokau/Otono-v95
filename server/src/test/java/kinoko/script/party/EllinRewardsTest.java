package kinoko.script.party;

import kinoko.provider.*;
import kinoko.script.common.ScriptManagerImpl;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.field.Field;
import kinoko.world.user.User;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import static kinoko.script.party.EllinRewards.*;
import static org.junit.jupiter.api.Assertions.*;

class EllinRewardsTest {
    @Test void beforeBigBangThresholdsAreInclusiveAndRequireAllThreeMetrics() {
        assertEquals(Rank.S,rank(100,80,15*60));
        assertEquals(Rank.A,rank(100,79,15*60));
        assertEquals(Rank.A,rank(50,35,17*60));
        assertEquals(Rank.B,rank(50,35,17*60+1));
        assertEquals(Rank.B,rank(30,15,20*60));
        assertEquals(Rank.C,rank(29,15,20*60));
        assertEquals(Rank.C,rank(10,3,24*60));
        assertEquals(Rank.D,rank(10,2,30*60));
        assertEquals(Rank.F,rank(10,1,30*60));
        assertEquals(Rank.F,rank(100,100,0));
    }

    @Test void tracksOnlyRealPlayersAndClearsOnceWithBossTime() {
        providers();
        var start=Instant.now().minusSeconds(810);
        var instance = new Instance(58,EllinForestPQ.LOBBY,null,Instant.now().plusSeconds(60));
        instance.setVariable("ellin_preview","1");instance.setVariable("ellin_party","7");
        instance.setVariable(START,Long.toString(start.getEpochSecond()));
        var storage=InstanceFieldStorage.from(instance,List.of(MapProvider.getMapInfo(930000000).orElseThrow()));
        instance.setFieldStorage(storage);
        var field=storage.getFieldById(930000000).orElseThrow();
        try {
            var human=EllinForestPQTest.fixtureUser(field);
            var bot=EllinForestPQTest.fixtureUser(field,2,true);
            save(human,Map.of("unrelated","retain"));
            recordEntry(instance,human);recordEntry(instance,human);recordEntry(instance,bot);
            assertEquals("1",load(human).get("att"));
            assertFalse(load(human).containsKey("cmp"));
            recordClear(instance,human,start.plusSeconds(805));
            recordClear(instance,human,start.plusSeconds(500));
            recordClear(instance,bot,start.plusSeconds(805));
            var record=load(human);
            assertEquals("1",record.get("cmp"));
            assertEquals("13",record.get("min"));assertEquals("25",record.get("sec"));
            assertEquals("retain",record.get("unrelated"));
            assertTrue(load(bot).isEmpty());
        } finally {storage.clear();}
    }

    @Test void exchangesTheNativeItemsAtTheSpecifiedRanksWithoutDuplicateCharges() {
        providers();
        var lobby=new Field(null,MapProvider.getMapInfo(EllinForestPQ.LOBBY).orElseThrow());
        try {
            var p=EllinForestPQTest.fixtureUser(lobby);
            var sm=new ScriptManagerImpl(p,lobby,p,"party6_entry",2133000);
            assertTrue(StringProvider.getItemName(ALTAIR).toLowerCase().contains("altair"));
            assertTrue(StringProvider.getItemName(GLITTERING).toLowerCase().contains("glittering"));
            assertTrue(sm.addItem(EllinBossStage.FRAGMENT,50));
            save(p,Map.of("att","30","cmp","15","min","20","sec","0"));
            assertTrue(redeem(sm, STANDARD).contains("Rank A"));
            assertEquals(50,sm.getItemCount(EllinBossStage.FRAGMENT));
            assertTrue(redeem(sm, UPGRADE).startsWith("Here are"));
            assertEquals(20,sm.getItemCount(EllinBossStage.FRAGMENT));
            assertEquals(1,sm.getItemCount(GLITTERING));
            assertTrue(redeem(sm, UPGRADE).contains("already"));
            assertEquals(20,sm.getItemCount(EllinBossStage.FRAGMENT));

            save(p, Map.of("att","50","cmp","35","min","17","sec","0","have1","1"));
            assertTrue(redeem(sm,STANDARD).startsWith("Here are"));
            assertEquals(1,sm.getItemCount(ALTAIR));
            assertEquals(0,sm.getItemCount(EllinBossStage.FRAGMENT));
            assertEquals("1",load(p).get("have0"));
            assertEquals("1",load(p).get("have1"));

            var other=EllinForestPQTest.fixtureUser(lobby,3,false);
            var os=new ScriptManagerImpl(other,lobby,other,"party6_entry",2133000);
            save(other,Map.of("att","100","cmp","80","min","15","sec","0"));
            assertTrue(redeem(os,TOP).startsWith("Here are"));
            assertEquals(1,os.getItemCount(GLITTERING));
            assertEquals(0,os.getItemCount(EllinBossStage.FRAGMENT));
        } finally {lobby.getFieldEventFuture().cancel(false);}
    }

    @Test void failedDeliveryRefundsAndDoesNotFlagThePrize() {
        providers();
        var lobby=new Field(null,MapProvider.getMapInfo(EllinForestPQ.LOBBY).orElseThrow());
        try {
            var p=EllinForestPQTest.fixtureUser(lobby);
            save(p,Map.of("att","50","cmp","35","min","17","sec","0"));
            int[] count={20};
            var api=kinoko.script.common.ScriptManager.class;
            var sm=(kinoko.script.common.ScriptManager)java.lang.reflect.Proxy.newProxyInstance(
                    api.getClassLoader(),new Class<?>[]{api},(proxy,m,args)->switch(m.getName()){
                        case "getUser" -> p;
                        case "getFieldId" -> EllinForestPQ.LOBBY;
                        case "canAddItem" -> true;
                        case "getItemCount" -> ((Integer)args[0]) == EllinBossStage.FRAGMENT ? count[0] : 0;
                        case "removeItem" -> {count[0]-=(Integer)args[1];yield true;}
                        case "addItem" -> {
                            if ((Integer)args[0] != EllinBossStage.FRAGMENT) yield false;
                            count[0]+=(Integer)args[1];yield true;
                        }
                        default -> throw new AssertionError(m);
                    });
            assertTrue(redeem(sm,STANDARD).contains("No fragments"));
            assertEquals(20,count[0]);
            assertFalse(load(p).containsKey("have0"));
        } finally {lobby.getFieldEventFuture().cancel(false);}
    }

    private static void providers() {
        MapProvider.initialize();NpcProvider.initialize();MobProvider.initialize();ReactorProvider.initialize();
        ItemProvider.initialize();StringProvider.initialize();
    }
}
