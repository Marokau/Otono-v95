package kinoko.script.party;

import kinoko.bot.CrewActions;
import kinoko.bot.CrewChannel;
import kinoko.bot.KpqCrewPreparation;
import kinoko.provider.*;
import kinoko.handler.stage.MigrationHandler;
import kinoko.handler.user.item.ItemHandler;
import kinoko.server.packet.NioBufferInPacket;
import kinoko.server.packet.OutPacket;
import kinoko.script.common.ScriptDispatcher;
import kinoko.server.ServerConfig;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.server.node.ChannelServerNode;
import kinoko.server.node.Client;
import kinoko.server.node.ServerExecutor;
import kinoko.world.field.Field;
import kinoko.world.user.Account;
import kinoko.world.user.PartyInfo;
import kinoko.world.user.User;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@EnabledIfSystemProperty(named="pyramid.entry.smoke",matches="true")
class PyramidNpcEntryTest {
    @BeforeAll static void load(){
        assertTrue(PyramidPQ.previewEnabled(),"use -Dotono.preview.pyramid=true with this isolated suite");
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY,"Map.wz")));
        MapProvider.initialize();NpcProvider.initialize();MobProvider.initialize();ReactorProvider.initialize();
        ItemProvider.initialize();SkillProvider.initialize();EtcProvider.initialize();StringProvider.initialize();QuestProvider.initialize();
        ScriptDispatcher.initialize();
    }

    @Test void sahelRoundTripAndDuarteRouteSoloAndPartyWithRealKillAttribution() throws Exception {
        for(boolean party:new boolean[]{false,true}){
            var channels=new ArrayList<CrewChannel>();
            var node=node(channels);
            var sahel=node.getFieldById(PyramidCatalog.SAHEL_3).orElseThrow();
            var lobby=node.getFieldById(PyramidCatalog.LOBBY).orElseThrow();
            var leader=player(node,sahel,channels,31,party?23:0,0,party?7:3);
            var second=party?player(node,lobby,channels,32,23,1,7):null;
            var members=party?List.of(leader,second):List.of(leader);
            Instance instance=null;
            try{
                portal(leader,"piramid00");
                await(()->lobby.getUserPool().getById(31).isPresent(),"native Sahel entrance");
                portal(leader,"out00");
                await(()->sahel.getUserPool().getById(31).isPresent(),"walk-in exit returns to Sahel, not Henesys");
                portal(leader,"piramid00");
                await(()->lobby.getUserPool().getById(31).isPresent(),"native Sahel reentry");
                standAtDuarte(leader);
                assertTrue(CrewActions.talk(leader,PyramidCatalog.DUARTE));
                int map=(party?PyramidCatalog.Family.PARTY:PyramidCatalog.Family.SOLO).base+3100;
                await(()->members.stream().allMatch(u->u.getFieldId()==map&&u.getField().getUserPool().getById(u.getId()).isPresent()),
                        "Duarte warps every rostered character into the correct Hell map");
                var field=leader.getField();
                var storage=assertInstanceOf(InstanceFieldStorage.class,field.getFieldStorage());
                instance=storage.getInstance();
                assertTrue(members.stream().allMatch(u->u.getField().getFieldStorage()==storage));
                var session=PyramidPQ.find(field);
                assertNotNull(session);
                await(()->field.getMobPool().getCount()==50,"all fifty native slots at the shared mouth are usable");
                var striker=party?second:leader;
                ServerExecutor.submit(field,()->{
                    var mob=field.getMobPool().getBy(m->m.getHp()==1).orElseThrow();
                    assertEquals(1,mob.getHp());
                    mob.damage(striker,1,0);
                    assertEquals(1,session.run.score(striker.getCharacterId()).kills());
                    if(party)assertEquals(0,session.run.score(leader.getCharacterId()).kills());
                    assertTrue(field.getMobPool().getById(mob.getId()).isEmpty());
                    var summonTarget=field.getMobPool().getBy(m->m.getHp()==1).orElseThrow();
                    summonTarget.damage(striker,1,0,kinoko.world.field.mob.Mob.DamageSource.SUMMON);
                    assertTrue(field.getMobPool().getById(summonTarget.getId()).isEmpty());
                    assertEquals(1,session.run.score(striker.getCharacterId()).kills(),"summon defeats don't add Pyramid credit");
                }).get(3,TimeUnit.SECONDS);
                await(()->field.getMobPool().getCount()==50,"one genuine defeat frees one timed respawn slot");
                var expectedResult=PyramidCatalog.resultMap(PyramidCatalog.Mode.HELL);
                var runningInstance=instance;
                ServerExecutor.submit(field,()->session.update(runningInstance,Instant.now().plusSeconds(45))).get(3,TimeUnit.SECONDS);
                await(()->members.stream().allMatch(u->u.getFieldId()==expectedResult),"ACT exhaustion goes to the native Hell results map");
                assertEquals(PyramidRun.Status.EXHAUSTED,session.run.status());
                assertEquals(0,field.getMobPool().getCount(),"the departed room stops spawning");
            }finally{
                eject(node,instance,members,lobby);
                for(var f:List.of(lobby,sahel))f.getFieldEventFuture().cancel(true);
                for(var channel:channels)channel.finishAndReleaseAll();
            }
        }
    }

    @Test void fiveShortStagesAndDirectHardBonusWithRealChestPickup() throws Exception {
        clearAndBonus(PyramidCatalog.Mode.HARD,false);
    }

    @Test void fiveShortStagesAndDeferredHellBonusConsumesOneGem() throws Exception {
        clearAndBonus(PyramidCatalog.Mode.HELL,true);
    }

    private void clearAndBonus(PyramidCatalog.Mode mode,boolean defer) throws Exception {
        var channels=new ArrayList<CrewChannel>();
        var node=node(channels);
        var lobby=node.getFieldById(PyramidCatalog.LOBBY).orElseThrow();
        var answer=new AtomicInteger(defer?1:0);
        var user=player(node,lobby,channels,61,0,0,answer::get);
        var family=PyramidCatalog.Family.SOLO;
        var maps=new ArrayList<>(PyramidCatalog.stages(family,mode));
        maps.add(PyramidCatalog.resultMap(mode));
        var instance=node.createInstance(maps,PyramidCatalog.LOBBY,60).orElseThrow();
        var session=new PyramidPQ.Session(family,mode,Set.of(user.getCharacterId()),0,Instant.now(),List.of(10,10,10,10,10));
        session.install(instance);
        Instance bonus=null;
        try{
            Field f=instance.getFieldStorage().getFieldById(maps.getFirst()).orElseThrow();
            user.warp(f,f.getPortalByName("sp").orElseThrow(),false,false);
            session.ready=true;
            for(int i=1;i<maps.size();i++){
                final int targetIndex=i;
                final Field old=instance.getFieldStorage().getFieldById(maps.get(i-1)).orElseThrow();
                await(()->old.getUserPool().getById(user.getId()).isPresent(),"stage "+i+" joined");
                if(i==2){
                    await(()->old.getMobPool().getByTemplateId(PyramidCatalog.PHARAOH_YETI).isPresent(),"Yeti spawns in stage two");
                    ServerExecutor.submit(old,()->{
                        var yeti=old.getMobPool().getByTemplateId(PyramidCatalog.PHARAOH_YETI).orElseThrow();
                        var before=session.run.act();
                        yeti.damage(user,1,0);
                        assertEquals(1,yeti.getHp());
                        assertEquals(before-PyramidCatalog.gauge(family,mode).missSub(),session.run.act());
                        assertEquals(1,session.run.score(user.getCharacterId()).misses());
                        assertEquals(0,session.run.score(user.getCharacterId()).kills());
                        assertFalse(PyramidPQ.tryRage(user,1020),"Rage has to be earned");
                        for(int n=0;n<250;n++)
                            assertTrue(session.run.defeat(old.getFieldId(),user.getCharacterId(),100000+n,true,Instant.now()));
                        assertEquals(1,session.run.score(user.getCharacterId()).availableRage());
                        assertFalse(PyramidPQ.tryRage(user,10001020),"different job family's Rage ID must be rejected");
                        assertTrue(PyramidPQ.tryRage(user,1020));
                        assertTrue(old.getMobPool().getById(yeti.getId()).isEmpty());
                        assertEquals(0,session.run.score(user.getCharacterId()).availableRage());
                        assertFalse(PyramidPQ.tryRage(user,1020));
                    }).get(3,TimeUnit.SECONDS);
                }
                ServerExecutor.submit(old,()->session.update(instance,session.run.deadline())).get(3,TimeUnit.SECONDS);
                await(()->user.getFieldId()==maps.get(targetIndex),"timed warp to route index "+i);
            }
            assertEquals(PyramidRun.Status.CLEARED,session.run.status());
            assertEquals(1,session.run.score(user.getCharacterId()).misses());
            int gem=PyramidCatalog.bonusGem(mode);
            var result=instance.getFieldStorage().getFieldById(PyramidCatalog.resultMap(mode)).orElseThrow();
            await(()->result.getUserPool().getById(user.getId()).isPresent(),"result room joined");
            standAtDuarte(user);
            assertTrue(CrewActions.talk(user,PyramidCatalog.DUARTE));
            if(defer){
                await(()->lobby.getUserPool().getById(user.getId()).isPresent(),"taking a gem returns to Pyramid Dunes");
                assertEquals(1,user.getInventoryManager().getItemCount(gem));
                answer.set(20+mode.ordinal());
                standAtDuarte(user);
                assertTrue(CrewActions.talk(user,PyramidCatalog.DUARTE));
            }
            await(()->user.getFieldId()==PyramidCatalog.bonusArena(mode),"native bonus arena entered");
            var arena=user.getField();
            bonus=assertInstanceOf(InstanceFieldStorage.class,arena.getFieldStorage()).getInstance();
            assertNotEquals(instance.getInstanceId(),bonus.getInstanceId());
            assertEquals(0,user.getInventoryManager().getItemCount(gem));
            await(()->arena.getMobPool().getCount()==PyramidCatalog.bonusCount(mode),"finite group on native footholds");
            assertTrue(bonus.getExpireTime().isAfter(Instant.now().plusSeconds(50)));
            assertTrue(bonus.getExpireTime().isBefore(Instant.now().plusSeconds(61)));
            ServerExecutor.submit(arena,()->{
                var mob=arena.getMobPool().getByTemplateId(PyramidCatalog.bonusYeti(mode)).orElseThrow();
                assertEquals(1,mob.getHp());
                mob.damage(user,1,0);
                int chest=PyramidCatalog.bonusChest(mode);
                var drop=arena.getDropPool().getBy(d->d.getItem()!=null&&d.getItem().getItemId()==chest).orElseThrow();
                assertEquals(mob,drop.getSource());
                user.setX(drop.getX());user.setY(drop.getY());
                assertTrue(CrewActions.pickUp(user,drop));
                assertEquals(1,user.getInventoryManager().getItemCount(chest));
                assertEquals(PyramidCatalog.bonusCount(mode)-1,arena.getMobPool().getCount());
                var rewards=ItemProvider.getItemRewardInfo(chest).orElseThrow().getEntries();
                assertTrue(rewards.stream().anyMatch(e->e.getItemId()==1132012));
                assertEquals(defer,rewards.stream().anyMatch(e->e.getItemId()==1132013));
                var inventory=user.getInventoryManager();
                var before=new java.util.HashMap<Integer,Integer>();
                for(var reward:rewards)before.put(reward.getItemId(),inventory.getItemCount(reward.getItemId()));
                int position=CrewActions.position(user,chest);
                assertTrue(position>0);
                var use=OutPacket.of();
                use.encodeShort(position);
                use.encodeInt(chest);
                ItemHandler.handleUserLotteryItemUseRequest(user,new NioBufferInPacket(use.getData()));
                assertEquals(0,inventory.getItemCount(chest),"normal lottery handler consumes the actual chest");
                assertEquals(1,before.entrySet().stream().filter(e->inventory.getItemCount(e.getKey())>e.getValue()).count());
                assertTrue(rewards.stream().anyMatch(reward->
                        inventory.getItemCount(reward.getItemId())-before.get(reward.getItemId())==reward.getCount()),
                        "the inventory receives one native prize in its native quantity");
            }).get(5,TimeUnit.SECONDS);
            if(defer){
                await(()->lobby.getUserPool().getById(user.getId()).isPresent(),
                        "full minute expires naturally and returns to the lobby",64);
            }else{
                ServerExecutor.submit(arena,()->{
                    var exit=arena.getPortalByName("out00").orElseThrow();
                    user.setX(exit.getX());user.setY(exit.getY());
                    var packet=OutPacket.of();
                    packet.encodeByte(user.getFieldKey());packet.encodeInt(0);packet.encodeString("out00");
                    packet.encodeShort(user.getX());packet.encodeShort(user.getY());
                    packet.encodeByte(0);packet.encodeByte(0);packet.encodeByte(0);
                    MigrationHandler.handleUserTransferFieldRequest(user,new NioBufferInPacket(packet.getData()));
                }).get(3,TimeUnit.SECONDS);
                await(()->lobby.getUserPool().getById(user.getId()).isPresent(),"native bonus exit returns to lobby");
            }
        }finally{
            eject(node,bonus,List.of(user),lobby);
            eject(node,instance,List.of(user),lobby);
            lobby.getFieldEventFuture().cancel(true);
            for(var channel:channels)channel.finishAndReleaseAll();
        }
    }

    private static void eject(ChannelServerNode node,Instance instance,List<User> members,Field lobby) throws Exception {
        if(instance==null)return;
        for(var u:members)if(u.getField().getFieldStorage()==instance.getFieldStorage()){
            var field=u.getField();
            ServerExecutor.submit(field,()->u.warp(lobby,lobby.getPortalByName("sp").orElseThrow(),false,false)).get(3,TimeUnit.SECONDS);
        }
        node.removeInstance(instance);
    }

    private static ChannelServerNode node(List<CrewChannel> channels) throws Exception {
        var central=new CrewChannel(null);channels.add(central);
        var node=new ChannelServerNode(0,0);
        var centralField=ChannelServerNode.class.getDeclaredField("centralClientFuture");centralField.setAccessible(true);
        centralField.set(node,new io.netty.channel.DefaultChannelPromise(central));
        return node;
    }

    private static void await(BooleanSupplier state,String label) throws InterruptedException {
        await(state,label,6);
    }

    private static void await(BooleanSupplier state,String label,int seconds) throws InterruptedException {
        long stop=System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds);
        while(!state.getAsBoolean()&&System.nanoTime()<stop)Thread.sleep(30);
        assertTrue(state.getAsBoolean(),label);
    }

    private static void standAtDuarte(User user){
        var npc=user.getField().getNpcPool().getByTemplateId(PyramidCatalog.DUARTE).orElseThrow();
        user.setX(npc.getX());user.setY(npc.getY());
    }

    private static void portal(User user,String name) throws Exception {
        var f=user.getField();
        ServerExecutor.submit(f,()->{
            var door=f.getPortalByName(name).orElseThrow();
            user.setX(door.getX());user.setY(door.getY());
            assertTrue(CrewActions.portal(user,name));
        }).get(3,TimeUnit.SECONDS);
    }

    private static User player(ChannelServerNode node,Field field,List<CrewChannel> channels,int id,int party,int index,int answer){
        return player(node,field,channels,id,party,index,()->answer);
    }

    private static User player(ChannelServerNode node,Field field,List<CrewChannel> channels,int id,int party,int index,IntSupplier answer){
        var ref=new AtomicReference<User>();
        var channel=new CrewChannel(p->{if(ref.get()!=null)CrewActions.answer(ref.get(),p,answer.getAsInt());});channels.add(channel);
        var client=new Client(node,channel,false);client.setAccount(new Account(id,"pyrfixture"+id));
        var data=KpqCrewPreparation.create(id,id,"PyrP"+id,KpqCrewPreparation.Role.SWORD);
        data.getCharacterStat().setLevel((short)61);
        var user=new User(client,data);ref.set(user);client.setUser(user);user.setField(field);
        if(party>0)user.setPartyInfo(new PartyInfo(party,index,index==0));
        user.validateStat();user.setHp(user.getMaxHp());
        field.getUserPool().addUser(user);
        return user;
    }
}
