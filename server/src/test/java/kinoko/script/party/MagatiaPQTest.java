package kinoko.script.party;

import kinoko.bot.CrewActions;
import kinoko.provider.*;
import kinoko.script.common.ScriptManager;
import kinoko.server.ServerConfig;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.field.mob.Mob;
import kinoko.world.field.npc.Npc;
import kinoko.world.field.reactor.Reactor;
import kinoko.world.item.ItemVariationOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static kinoko.script.party.MagatiaPQ.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class MagatiaPQTest {
    @BeforeAll static void providers() {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY,"Map.wz")));
        MapProvider.initialize();NpcProvider.initialize();ItemProvider.initialize();
        MobProvider.initialize();ReactorProvider.initialize();RewardProvider.initialize();
    }

    @Test void bothSocietyEntrancesUseTheirInstalledRoutesAndFourPersonLevelRules() {
        assertFalse(eligible(70,1));assertTrue(eligible(71,1));assertTrue(eligible(85,1));assertFalse(eligible(86,1));
        assertFalse(eligible(80,0));
        for(int lobby:new int[]{ROMEO_LOBBY,JULIET_LOBBY}) {
            int base=baseForLobby(lobby);
            var map=MapProvider.getMapInfo(lobby).orElseThrow();
            int npc=lobby==ROMEO_LOBBY?2112004:2112003;
            assertTrue(map.getLifeInfos().stream().anyMatch(l->l.getTemplateId()==npc));
            assertEquals(lobby==ROMEO_LOBBY?"romio_start":"juliet_start",NpcProvider.getNpcTemplate(npc).orElseThrow().getScript());
            assertEquals(base,maps(base).getFirst());
            for(int room:maps(base))assertTrue(MapProvider.getMapInfo(room).isPresent());
        }
    }

    @Test void actualBookChoiceSwitchAndNativeDarkEncounterAreNotAutoCleared() {
        int base=baseForLobby(ROMEO_LOBBY);
        var instance=fixture(base,base,base+1);
        try {
            var field=instance.getFieldStorage().getFieldById(base).orElseThrow();
            var books=new ArrayList<Npc>();
            field.getNpcPool().forEach(n->{if(n.getTemplateId()==2112007)books.add(n);});
            books.sort(Comparator.comparingInt(Npc::getX).thenComparingInt(Npc::getY).thenComparingInt(Npc::getId));
            assertEquals(26,books.size());
            var roles=bookRoles(books,0L);
            assertNotEquals(roles.letterId(),roles.switchId());
            var book=field.getNpcPool().getById(roles.switchId()).orElseThrow();
            var player=EllinForestPQTest.fixtureUser(field);
            player.setX(book.getX());player.setY(book.getY());
            var script=(ScriptManager)Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),new Class<?>[]{ScriptManager.class},
                    (proxy,method,args)->switch(method.getName()){
                        case "getField"->field;case "getUser"->player;case "getSource"->book;case "askYesNo"->true;
                        default->throw new AssertionError(method.getName());
                    });
            assertFalse(field.getReactorPool().getByTemplateId(LAB_SWITCH).orElseThrow().isLastState());
            searchBook(script);
            assertTrue(field.getReactorPool().getByTemplateId(LAB_SWITCH).orElseThrow().isLastState());
            var dark=instance.getFieldStorage().getFieldById(base+1).orElseThrow();
            assertTrue(initializeDark(instance,dark));assertTrue(initializeDark(instance,dark));
            assertEquals(42,dark.getMobPool().getCount());
            var monsters=new ArrayList<Mob>();
            dark.getMobPool().forEach(monsters::add);
            for(int i=0;i<monsters.size()-1;i++){var m=monsters.get(i);m.setHp(0);onMobDefeated(instance,m);}
            onMobDefeated(instance,monsters.getFirst());
            assertFalse(darkClear(instance),"removed or reported mobs cannot double-count");
            var last=monsters.getLast();last.setHp(0);onMobDefeated(instance,last);
            assertTrue(darkClear(instance));
        } finally {instance.getFieldStorage().clear();}
    }

    @Test void realLiquidInventoryDropAddsExactlyOneDoseAndNativeTimeoutLeaksOne() throws InterruptedException {
        int base=baseForLobby(JULIET_LOBBY);
        var instance=fixture(base,base+100);
        try {
            var field=instance.getFieldStorage().getFieldById(base+100).orElseThrow();
            var bot=EllinForestPQTest.fixtureUser(field,2,true);
            var beaker=field.getReactorPool().getBy(r->r.getTemplateId()==BEAKER).orElseThrow();
            int x=beaker.getX();
            var floor=field.getFootholdBelow(x,beaker.getY()-14).orElseThrow();
            bot.setX(x);bot.setY(floor.getYFromX(x));bot.setFoothold(floor.getSn());
            var item=ItemProvider.getItemInfo(LIQUID).orElseThrow();
            assertTrue(bot.getInventoryManager().addItem(item.createItem(bot.getNextItemSn(),2,ItemVariationOption.NORMAL)).isPresent());
            assertTrue(CrewActions.drop(bot,LIQUID,1));
            var deposited=field.getDropPool().getBy(d->d.getSource()==bot).orElseThrow();
            await(()->beaker.getState()==1);
            assertTrue(field.getDropPool().getById(deposited.getId()).isEmpty());
            assertEquals(1,bot.getInventoryManager().getItemCount(LIQUID));
            assertTrue(CrewActions.drop(bot,LIQUID,1));
            await(()->beaker.getState()==2);
            assertTrue(leakBeaker(field,beaker));
            assertEquals(1,beaker.getState(),"installed v95 timeout removes just one dose");
            field.getReactorPool().forEach(r->{if(r.getTemplateId()==BEAKER)r.setState(7);});
            onBeakerChange(field,beaker);
            assertTrue(field.getReactorPool().getByTemplateId(BEAKER_EXIT).orElseThrow().isLastState());
        } finally {instance.getFieldStorage().clear();}
    }

    @Test void nativeCardKeyBrieflyOpensBothSidesOfTheSpecialLabDoor() throws InterruptedException {
        int base=baseForLobby(ROMEO_LOBBY);
        var instance=fixture(base,base+200,base+201);
        try {
            var field=instance.getFieldStorage().getFieldById(base+200).orElseThrow();
            var left=instance.getFieldStorage().getFieldById(base+201).orElseThrow();
            var outer=field.getReactorPool().getByTemplateId(MagatiaSpecialLab.LEFT_KEY_DOOR).orElseThrow();
            var inner=left.getReactorPool().getByTemplateId(MagatiaSpecialLab.LEFT_OUT).orElseThrow();
            var member=EllinForestPQTest.fixtureUser(field);
            int x=outer.getX();
            var floor=field.getFootholdBelow(x,outer.getY()-15).orElseThrow();
            member.setX(x);member.setY(floor.getYFromX(x));member.setFoothold(floor.getSn());
            var key=ItemProvider.getItemInfo(CARD).orElseThrow().createItem(member.getNextItemSn(),1,ItemVariationOption.NORMAL);
            assertTrue(member.getInventoryManager().addItem(key).isPresent());
            assertTrue(CrewActions.drop(member,CARD,1));
            var dropped=field.getDropPool().getBy(d->d.getSource()==member).orElseThrow();
            await(()->outer.getState()==1&&inner.getState()==1);
            assertTrue(field.getDropPool().getById(dropped.getId()).isEmpty());
            await(()->outer.getState()==0&&inner.getState()==0);
        } finally {instance.getFieldStorage().clear();}
    }

    @Test void eachTunnelRowUsesEveryColumnOnceAndRequiresAllFourCompletions() {
        for(int row=0;row<10;row++) {
            var columns=new java.util.HashSet<Integer>();
            for(int room=0;room<4;room++)columns.add(MagatiaPuzzles.column(137,row,room));
            assertEquals(java.util.Set.of(0,1,2,3),columns);
        }
        var instance=fixture(baseForLobby(ROMEO_LOBBY),baseForLobby(ROMEO_LOBBY)+300);
        try {
            for(int room=0;room<3;room++)instance.setVariable("magatia_row_"+room,"10");
            assertFalse(MagatiaPuzzles.tunnelsCleared(instance));
            instance.setVariable("magatia_row_3","10");
            assertTrue(MagatiaPuzzles.tunnelsCleared(instance));
        } finally {instance.getFieldStorage().clear();}
    }

    @Test void eachNativeBossVersionUsesTheRealEscortAndOnlyRewardsOnce() {
        for(int lobby:new int[]{ROMEO_LOBBY,JULIET_LOBBY}){
            int base=baseForLobby(lobby);
            boolean saved=lobby==ROMEO_LOBBY;
            var instance=fixture(base,base+401,base+500,base+600);
            try {
                var battle=instance.getFieldStorage().getFieldById(base+401).orElseThrow();
                battle.setMobSpawn(false);
                var leader=EllinForestPQTest.fixtureUser(battle);
                if(saved)instance.setVariable("magatia_angry","1");
                var script=(ScriptManager)Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),new Class<?>[]{ScriptManager.class},
                        (proxy,method,args)->switch(method.getName()){
                            case "getField"->battle;case "getFieldId"->base+401;case "getUser"->leader;case "askYesNo"->true;
                            default->throw new AssertionError(method.getName());
                        });
                if(saved)MagatiaBossLab.talkRomeoYulete(script);else MagatiaBossLab.talkJulietYulete(script);
                var guardian=battle.getMobPool().getByTemplateId(MagatiaBossLab.escortTemplate(instance)).orElseThrow();
                assertTrue(guardian.isDamagedByMob());
                if(!saved)guardian.setHp(0);
                var boss=battle.getMobPool().getByTemplateId(MagatiaBossLab.bossTemplate(instance)).orElseThrow();
                instance.setMobDefeatedHandler(mob->onMobDefeated(instance,mob));
                boss.damage(leader,boss.getHp(),0);
                assertEquals(saved?"1":"0",instance.getVariable("magatia_saved").orElseThrow());
                var result=instance.getFieldStorage().getFieldById(base+500).orElseThrow();
                var claimant=EllinForestPQTest.fixtureUser(result);
                var awarded=new ArrayList<Integer>();
                var paid=(ScriptManager)Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),new Class<?>[]{ScriptManager.class},
                        (proxy,method,args)->switch(method.getName()){
                            case "getField"->result;case "getFieldId"->base+500;case "getUser"->claimant;
                            case "addExp"->{awarded.add((int)args[0]);yield null;}
                            case "addItem"->{
                                var info=ItemProvider.getItemInfo((int)args[0]).orElseThrow();
                                yield claimant.getInventoryManager().addItem(info.createItem(claimant.getNextItemSn(),(int)args[1],ItemVariationOption.NORMAL)).isPresent();
                            }
                            case "warp"->null;
                            default->throw new AssertionError(method.getName());
                        });
                if(saved){MagatiaBossLab.julietResult(paid);MagatiaBossLab.julietResult(paid);}
                else {MagatiaBossLab.romeoResult(paid);MagatiaBossLab.romeoResult(paid);}
                assertEquals(List.of(ServerConfig.applyPqExpRate(saved?140_000:90_000)),awarded);
                assertEquals(saved?1:0,claimant.getInventoryManager().getItemCount(MagatiaBossLab.marble(base)));
            } finally {instance.getFieldStorage().clear();}
        }
    }

    @Test void allThreeBeakersOpenTheGateOnlyAfterTwentyOneRealSingleDoses() throws InterruptedException {
        int base=baseForLobby(ROMEO_LOBBY);
        var instance=fixture(base,base+100);
        try {
            var field=instance.getFieldStorage().getFieldById(base+100).orElseThrow();
            var beakers=new ArrayList<Reactor>();
            field.getReactorPool().forEach(r->{if(r.getTemplateId()==BEAKER)beakers.add(r);});
            assertEquals(3,beakers.size());
            var bots=new ArrayList<kinoko.world.user.User>();
            for(int index=0;index<3;index++){
                var beaker=beakers.get(index);
                var bot=EllinForestPQTest.fixtureUser(field,index+2,true);
                int x=beaker.getX();
                var floor=field.getFootholdBelow(x,beaker.getY()-14).orElseThrow();
                bot.setX(x);bot.setY(floor.getYFromX(x));bot.setFoothold(floor.getSn());
                var stock=ItemProvider.getItemInfo(LIQUID).orElseThrow().createItem(bot.getNextItemSn(),7,ItemVariationOption.NORMAL);
                assertTrue(bot.getInventoryManager().addItem(stock).isPresent());
                bots.add(bot);
            }
            var door=field.getReactorPool().getByTemplateId(BEAKER_EXIT).orElseThrow();
            for(int expected=1;expected<=7;expected++){
                assertFalse(door.isLastState());
                for(var bot:bots)assertTrue(CrewActions.drop(bot,LIQUID,1));
                int target=expected;
                await(()->beakers.stream().allMatch(r->r.getState()==target));
                assertEquals(0,field.getDropPool().getCount(),"all three doses were consumed");
                for(var bot:bots)assertEquals(7-expected,bot.getInventoryManager().getItemCount(LIQUID));
            }
            await(door::isLastState);
        } finally {instance.getFieldStorage().clear();}
    }

    private static void await(java.util.function.BooleanSupplier check) throws InterruptedException {
        var limit=Instant.now().plusSeconds(7);
        while(!check.getAsBoolean()&&Instant.now().isBefore(limit))Thread.sleep(25);
        assertTrue(check.getAsBoolean(),"native reactor did not advance");
    }

    private static Instance fixture(int base,int... ids) {
        var i=new Instance(81,base+700,null,Instant.now().plusSeconds(TIMER));
        i.setVariable("magatia_base",Integer.toString(base));i.setVariable("magatia_party","7");
        var maps=java.util.Arrays.stream(ids).mapToObj(id->MapProvider.getMapInfo(id).orElseThrow()).toList();
        i.setFieldStorage(InstanceFieldStorage.from(i,maps));
        return i;
    }
}
