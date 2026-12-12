package kinoko.bot;

import kinoko.provider.*;
import kinoko.script.common.ScriptDispatcher;
import kinoko.server.ServerConfig;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.server.node.ChannelServerNode;
import kinoko.server.node.Client;
import kinoko.server.node.ServerExecutor;
import kinoko.world.field.Field;
import kinoko.world.item.ItemVariationOption;
import kinoko.world.user.Account;
import kinoko.world.user.User;
import kinoko.world.user.PartyInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** No live server or persistent save is touched. The four starting Card Keys stand in for prior combat. */
@EnabledIfSystemProperty(named="magatia.lab.soak",matches="true")
class MagatiaCrewLabRunTest {
    @BeforeAll static void load(){
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY,"Map.wz")));
        MapProvider.initialize();NpcProvider.initialize();ItemProvider.initialize();MobProvider.initialize();
        ReactorProvider.initialize();RewardProvider.initialize();SkillProvider.initialize();QuestProvider.initialize();
        EtcProvider.initialize();StringProvider.initialize();ScriptDispatcher.initialize();
    }

    @Test @Timeout(220) void bothFilesTravelThroughFourRealKeyDoorOpeningsIntoLeaderInventory() throws Exception {
        int base=926100000;
        var channels=new ArrayList<CrewChannel>();
        var node=new ChannelServerNode(0,0);
        var central=ChannelServerNode.class.getDeclaredField("centralClientFuture");central.setAccessible(true);
        var outbound=new CrewChannel(null);channels.add(outbound);
        central.set(node,new io.netty.channel.DefaultChannelPromise(outbound));
        var instance=new Instance(820,base+700,node,Instant.now().plusSeconds(220));
        var fields=InstanceFieldStorage.from(instance,List.of(base+200,base+201,base+202).stream()
                .map(id->MapProvider.getMapInfo(id).orElseThrow()).toList());
        instance.setFieldStorage(fields);instance.setVariable("magatia_base",Integer.toString(base));instance.setVariable("magatia_party","77");
        instance.setRestrictedItems(List.of(4001133,4001134,4001135));
        var main=fields.getFieldById(base+200).orElseThrow();main.setMobSpawn(false);
        var leader=create(node,channels,main,0,MagatiaCrewPreparation.Member.SWORD,false);
        var carrier=create(node,channels,main,1,MagatiaCrewPreparation.Member.SWORD,true);
        var thief=create(node,channels,main,2,MagatiaCrewPreparation.Member.THIEF,true);
        var mage=create(node,channels,main,3,MagatiaCrewPreparation.Member.MAGE,true);
        assertTrue(carrier.getInventoryManager().addItem(ItemProvider.getItemInfo(4001133).orElseThrow()
                .createItem(carrier.getNextItemSn(),4,ItemVariationOption.NORMAL)).isPresent());
        assertEquals(20,thief.getSkillLevel(MagatiaLabMotion.HASTE));
        assertEquals(20,mage.getSkillLevel(MagatiaLabMotion.CLERIC_TELEPORT));
        var lab=new MagatiaLabCrew(leader,carrier,thief,mage);
        long started=System.nanoTime();
        int reported=-1;
        boolean recoveredWhileMoving=false;
        try {
            while(System.nanoTime()-started<java.util.concurrent.TimeUnit.SECONDS.toNanos(190)){
                ServerExecutor.lockExecutor(main);
                try {
                    if(!recoveredWhileMoving&&mage.getFieldId()==base+202&&CrewMotion.isMoving(mage)){
                        // Use the same direct HP loss as the room rather than simulating a monster hit.
                        int low=mage.getMaxHp()/3;
                        mage.addHp(low-mage.getHp());
                        int potions=mage.getInventoryManager().getItemCount(KpqCrewPreparation.GINGER_ALE);
                        lab.update(System.currentTimeMillis());
                        assertTrue(mage.getHp()>low,"environmental HP loss should trigger a potion while the Priest is moving");
                        assertEquals(potions-1,mage.getInventoryManager().getItemCount(KpqCrewPreparation.GINGER_ALE));
                        recoveredWhileMoving=true;
                    } else lab.update(System.currentTimeMillis());
                    var drops=new ArrayList<kinoko.world.field.drop.Drop>();
                    main.getDropPool().forEach(d->{
                        if(d.getItem()!=null && (d.getItem().getItemId()==4001134 || d.getItem().getItemId()==4001135))drops.add(d);
                    });
                    for(var drop:drops)CrewActions.pickUp(leader,drop);
                } finally {ServerExecutor.unlockExecutor(main);}
                if(leader.getInventoryManager().hasItem(4001134,1)&&leader.getInventoryManager().hasItem(4001135,1))break;
                int elapsed=(int)java.util.concurrent.TimeUnit.NANOSECONDS.toSeconds(System.nanoTime()-started);
                if(elapsed/5!=reported){
                    reported=elapsed/5;
                    System.out.println("MAGATIA LAB t="+elapsed+"s "+List.of(leader,carrier,thief,mage).stream().map(MagatiaCrewLabRunTest::status).toList());
                }
                Thread.sleep(95);
            }
            assertTrue(recoveredWhileMoving,"the test must exercise a real moving Priest, not a stationary potion check");
            assertTrue(leader.getInventoryManager().hasItem(4001134,1),()->"left file missing "+status(thief));
            assertTrue(leader.getInventoryManager().hasItem(4001135,1),()->"right file missing "+status(mage));
            assertEquals(0,carrier.getInventoryManager().getItemCount(4001133));
            assertEquals(main,thief.getField());assertEquals(main,mage.getField());
        } finally {
            for(var member:List.of(leader,carrier,thief,mage))CrewMotion.cancel(member);
            fields.clear();
            for(var ch:channels)ch.finishAndReleaseAll();
        }
    }

    @Test @Timeout(355) void threeCrewMembersLearnAndFinishTheirOwnTenRowTunnels() throws Exception {
        int base=926110000;
        var channels=new ArrayList<CrewChannel>();
        var node=new ChannelServerNode(0,0);
        var central=ChannelServerNode.class.getDeclaredField("centralClientFuture");central.setAccessible(true);
        var outbound=new CrewChannel(null);channels.add(outbound);
        central.set(node,new io.netty.channel.DefaultChannelPromise(outbound));
        var instance=new Instance(821,base+700,node,Instant.now().plusSeconds(355));
        var fields=InstanceFieldStorage.from(instance,List.of(base+300,base+301,base+302,base+303,base+304,base+400).stream()
                .map(id->MapProvider.getMapInfo(id).orElseThrow()).toList());
        instance.setFieldStorage(fields);instance.setVariable("magatia_base",Integer.toString(base));instance.setVariable("magatia_party","77");
        instance.setVariable("magatia_office_clear","1");instance.setVariable("magatia_books_seed","20261203");
        var waiting=fields.getFieldById(base+300).orElseThrow();
        var leader=create(node,channels,waiting,0,MagatiaCrewPreparation.Member.SWORD,false);
        var sword=create(node,channels,waiting,1,MagatiaCrewPreparation.Member.SWORD,true);
        var thief=create(node,channels,waiting,2,MagatiaCrewPreparation.Member.THIEF,true);
        var mage=create(node,channels,waiting,3,MagatiaCrewPreparation.Member.MAGE,true);
        var crew=List.of(sword,thief,mage);
        var run=new MagatiaCrewRun(leader,List.of(new MagatiaCrewRun.Member(sword,MagatiaCrewPreparation.Member.SWORD),
                new MagatiaCrewRun.Member(thief,MagatiaCrewPreparation.Member.THIEF),
                new MagatiaCrewRun.Member(mage,MagatiaCrewPreparation.Member.MAGE)));
        long started=System.nanoTime();
        int reported=-1;
        boolean recoveredWhileMoving=false;
        try {
            while(System.nanoTime()-started<java.util.concurrent.TimeUnit.SECONDS.toNanos(325)){
                ServerExecutor.lockExecutor(waiting);
                try {run.update();} finally {ServerExecutor.unlockExecutor(waiting);}
                if(crew.stream().allMatch(m->m.getFieldId()==base+400))break;
                int elapsed=(int)java.util.concurrent.TimeUnit.NANOSECONDS.toSeconds(System.nanoTime()-started);
                if(elapsed/15!=reported){
                    reported=elapsed/15;
                    System.out.println("MAGATIA TUNNEL t="+elapsed+"s "+crew.stream().map(MagatiaCrewLabRunTest::status).toList()+
                            " rows="+java.util.stream.IntStream.rangeClosed(1,3).mapToObj(n->instance.getVariable("magatia_row_"+n)).toList());
                }
                Thread.sleep(85);
            }
            for(int n=1;n<=3;n++) {
                assertEquals("10",instance.getVariable("magatia_row_"+n).orElse("0"));
                assertEquals(base+400,crew.get(n-1).getFieldId());
            }
            assertTrue(instance.getVariable("magatia_row_0").isEmpty(),"fixture does not clear the human's tunnel");
        } finally {
            for(var member:List.of(leader,sword,thief,mage))CrewMotion.cancel(member);
            fields.clear();
            for(var ch:channels)ch.finishAndReleaseAll();
        }
    }

    @Test @Timeout(150) void crewCollectsLiquidFromEmptyBagAndRecoversAStaleDropAfterLeak() throws Exception {
        int base=926100000;
        var channels=new ArrayList<CrewChannel>();
        var node=new ChannelServerNode(0,0);
        var central=ChannelServerNode.class.getDeclaredField("centralClientFuture");central.setAccessible(true);
        var outbound=new CrewChannel(null);channels.add(outbound);
        central.set(node,new io.netty.channel.DefaultChannelPromise(outbound));
        var instance=new Instance(822,base+700,node,Instant.now().plusSeconds(145));
        var fields=InstanceFieldStorage.from(instance,List.of(MapProvider.getMapInfo(base+100).orElseThrow()));
        instance.setFieldStorage(fields);instance.setVariable("magatia_base",Integer.toString(base));instance.setVariable("magatia_party","77");
        instance.setRestrictedItems(List.of(4001132));
        var beakers=fields.getFieldById(base+100).orElseThrow();beakers.setMobSpawn(false);
        var leader=create(node,channels,beakers,0,MagatiaCrewPreparation.Member.SWORD,false);
        var sword=create(node,channels,beakers,1,MagatiaCrewPreparation.Member.SWORD,true);
        var thief=create(node,channels,beakers,2,MagatiaCrewPreparation.Member.THIEF,true);
        var mage=create(node,channels,beakers,3,MagatiaCrewPreparation.Member.MAGE,true);
        assertEquals(0,sword.getInventoryManager().getItemCount(4001132));
        assertFalse(MagatiaCrewRun.canFeedBeaker(0,6));
        assertTrue(MagatiaCrewRun.canFeedBeaker(0,7));
        assertTrue(MagatiaCrewRun.canFeedBeaker(1,1));
        var loot=new kinoko.world.field.mob.Mob(MobProvider.getMobTemplate(9300147).orElseThrow(),
                null,sword.getX(),sword.getY(),sword.getFoothold());
        var liquid=ItemProvider.getItemInfo(4001132).orElseThrow();
        for(int n=0;n<22;n++){
            var dose=liquid.createItem(sword.getNextItemSn(),1,ItemVariationOption.NORMAL);
            var drop=kinoko.world.field.drop.Drop.item(kinoko.world.field.drop.DropOwnType.PARTYOWN,loot,dose,77);
            beakers.getDropPool().addDrop(drop,kinoko.world.field.drop.DropEnterType.CREATE,sword.getX(),sword.getY()-12,0);
        }
        var first=new ArrayList<kinoko.world.field.reactor.Reactor>();
        beakers.getReactorPool().forEach(r->{if(r.getTemplateId()==2618000)first.add(r);});
        var flask=first.stream().min(java.util.Comparator.comparingInt(r->r.getX())).orElseThrow();
        var run=new MagatiaCrewRun(leader,List.of(new MagatiaCrewRun.Member(sword,MagatiaCrewPreparation.Member.SWORD),
                new MagatiaCrewRun.Member(thief,MagatiaCrewPreparation.Member.THIEF),
                new MagatiaCrewRun.Member(mage,MagatiaCrewPreparation.Member.MAGE)));
        long stop=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(130);
        int last=-1;
        boolean leaked=false;
        boolean pickedUpStaleDose=false;
        int afterLeakCount=-1;
        kinoko.world.field.drop.Drop stale=null;
        try {
            while(System.nanoTime()<stop&&instance.getVariable("magatia_beakers_done").isEmpty()){
                ServerExecutor.lockExecutor(beakers);
                try {
                    run.update();
                    if(!leaked&&flask.getState()==1){
                        stale=beakers.getDropPool().getBy(d->d.getSource()==sword).orElse(null);
                        if(stale!=null){
                            beakers.getReactorPool().expireReactors(Instant.now().plusSeconds(20));
                            assertEquals(0,flask.getState());
                            afterLeakCount=sword.getInventoryManager().getItemCount(4001132);
                            leaked=true;
                        }
                    } else if(leaked && !pickedUpStaleDose && beakers.getDropPool().getById(stale.getId()).isEmpty()){
                        pickedUpStaleDose=sword.getInventoryManager().getItemCount(4001132)>afterLeakCount;
                    }
                } finally {ServerExecutor.unlockExecutor(beakers);}
                int remaining=sword.getInventoryManager().getItemCount(4001132);
                if(remaining!=last && remaining%7==0){
                    last=remaining;System.out.println("MAGATIA BEAKER remaining="+remaining+" "+status(sword));
                }
                Thread.sleep(500);
            }
            assertTrue(leaked,"test must interrupt an actual pending dose with native timeout logic");
            assertTrue(pickedUpStaleDose,"collector must recover the stalled dose instead of waiting forever");
            assertEquals("1",instance.getVariable("magatia_beakers_done").orElse("0"),
                    ()->status(sword)+" held="+sword.getInventoryManager().getItemCount(4001132)+" drops="+
                            beakers.getDropPool().getCount()+" flasks="+first);
            assertEquals(0,sword.getInventoryManager().getItemCount(4001132));
            assertEquals(0,beakers.getDropPool().getCount());
        } finally {
            for(var member:List.of(leader,sword,thief,mage))CrewMotion.cancel(member);
            fields.clear();
            for(var ch:channels)ch.finishAndReleaseAll();
        }
    }

    @Test @Timeout(70) void companionsSearchVisibleBooksUsingNormalNpcDialogue() throws Exception {
        int base=926100000;
        var channels=new ArrayList<CrewChannel>();
        var node=new ChannelServerNode(0,0);
        var central=ChannelServerNode.class.getDeclaredField("centralClientFuture");
        central.setAccessible(true);
        var outbound=new CrewChannel(null);channels.add(outbound);
        central.set(node,new io.netty.channel.DefaultChannelPromise(outbound));
        var instance=new Instance(823,base+700,node,Instant.now().plusSeconds(65));
        var fields=InstanceFieldStorage.from(instance,List.of(MapProvider.getMapInfo(base).orElseThrow()));
        instance.setFieldStorage(fields);instance.setVariable("magatia_base",Integer.toString(base));
        instance.setVariable("magatia_party","77");instance.setVariable("magatia_books_seed","0");
        var field=fields.getFieldById(base).orElseThrow();
        var leader=create(node,channels,field,0,MagatiaCrewPreparation.Member.SWORD,false);
        var sword=create(node,channels,field,1,MagatiaCrewPreparation.Member.SWORD,true);
        var thief=create(node,channels,field,2,MagatiaCrewPreparation.Member.THIEF,true);
        var mage=create(node,channels,field,3,MagatiaCrewPreparation.Member.MAGE,true);
        var books=new ArrayList<kinoko.world.field.npc.Npc>();
        field.getNpcPool().forEach(n->{if(n.getTemplateId()==2112007)books.add(n);});
        books.sort(java.util.Comparator.comparingInt(kinoko.world.field.npc.Npc::getX)
                .thenComparingInt(kinoko.world.field.npc.Npc::getY).thenComparingInt(kinoko.world.field.npc.Npc::getId));
        var rng=new java.util.Random(0);
        int a=rng.nextInt(books.size()),b=rng.nextInt(books.size()-1);
        if(b>=a)b++;
        var targets=List.of(books.get(a),books.get(b));
        var placed=List.of(sword,thief);
        for(int i=0;i<2;i++){
            var npc=targets.get(i);var bot=placed.get(i);
            // Start two companions on different platforms; they still have to choose/look via NPC packets.
            var floor=field.getFootholdBelow(npc.getX(),npc.getY()-12).orElseThrow();
            bot.setX(npc.getX());bot.setY(floor.getYFromX(npc.getX()));bot.setFoothold(floor.getSn());
        }
        var run=new MagatiaCrewRun(leader,List.of(new MagatiaCrewRun.Member(sword,MagatiaCrewPreparation.Member.SWORD),
                new MagatiaCrewRun.Member(thief,MagatiaCrewPreparation.Member.THIEF),
                new MagatiaCrewRun.Member(mage,MagatiaCrewPreparation.Member.MAGE)));
        var switchReactor=field.getReactorPool().getByTemplateId(2618005).orElseThrow();
        try {
            long until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(46);
            while(System.nanoTime()<until&&(!switchReactor.isLastState()||instance.getVariable("magatia_letter_found").isEmpty())){
                ServerExecutor.lockExecutor(field);
                try{run.update();} finally {ServerExecutor.unlockExecutor(field);}
                Thread.sleep(150);
            }
            assertTrue(switchReactor.isLastState(),"bots may press the actual switch but not warp the leader");
            assertTrue(instance.getVariable("magatia_letter_found").isPresent());
            assertEquals(base,leader.getFieldId());
        } finally {
            for(var member:List.of(leader,sword,thief,mage))CrewMotion.cancel(member);
            fields.clear();
            for(var ch:channels)ch.finishAndReleaseAll();
        }
    }

    @Test @Timeout(30) void hermitShootsReachableDarkTunnelAndUnpleasantLabMobsBeforeChasingAnotherLedge() throws Exception {
        reachableTarget(1,9300145);
        reachableTarget(100,9300147);
    }

    private static void reachableTarget(int room,int mobId) throws Exception {
        int base=926100000;
        var channels=new ArrayList<CrewChannel>();
        var node=new ChannelServerNode(0,0);
        var central=ChannelServerNode.class.getDeclaredField("centralClientFuture");
        central.setAccessible(true);
        var outbound=new CrewChannel(null);channels.add(outbound);
        central.set(node,new io.netty.channel.DefaultChannelPromise(outbound));
        var instance=new Instance(824,base+700,node,Instant.now().plusSeconds(30));
        var fields=InstanceFieldStorage.from(instance,List.of(MapProvider.getMapInfo(base+room).orElseThrow()));
        instance.setFieldStorage(fields);instance.setVariable("magatia_base",Integer.toString(base));
        instance.setVariable("magatia_party","77");
        var field=fields.getFieldById(base+room).orElseThrow();field.setMobSpawn(false);
        var leader=create(node,channels,field,0,MagatiaCrewPreparation.Member.SWORD,false);
        var sword=create(node,channels,field,1,MagatiaCrewPreparation.Member.SWORD,true);
        var thief=create(node,channels,field,2,MagatiaCrewPreparation.Member.THIEF,true);
        var mage=create(node,channels,field,3,MagatiaCrewPreparation.Member.MAGE,true);
        try {
            sword.setHp(0);mage.setHp(0);
            int x=room==1?-985:-435;
            var floor=field.getFootholdBelow(x,room==1?100:0).orElseThrow();
            int y=floor.getYFromX(x);
            thief.setX(x);thief.setY(y);thief.setFoothold(floor.getSn());
            var template=MobProvider.getMobTemplate(mobId).orElseThrow();
            var high=new kinoko.world.field.mob.Mob(template,null,x+4,y-96,floor.getSn());
            var lane=new kinoko.world.field.mob.Mob(template,null,x+225,y,floor.getSn());
            field.getMobPool().addMob(high);field.getMobPool().addMob(lane);
            high.setController(leader);lane.setController(leader);
            assertFalse(CrewActions.magatiaReach(thief,high,MagatiaCrewPreparation.Member.THIEF,x,y));
            assertTrue(CrewActions.magatiaReach(thief,lane,MagatiaCrewPreparation.Member.THIEF,x,y));
            var run=new MagatiaCrewRun(leader,List.of(new MagatiaCrewRun.Member(sword,MagatiaCrewPreparation.Member.SWORD),
                    new MagatiaCrewRun.Member(thief,MagatiaCrewPreparation.Member.THIEF),
                    new MagatiaCrewRun.Member(mage,MagatiaCrewPreparation.Member.MAGE)));
            int hp=lane.getHp();
            var end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(8);
            while(lane.getHp()==hp&&System.nanoTime()<end){
                ServerExecutor.lockExecutor(field);
                try{run.update();}finally{ServerExecutor.unlockExecutor(field);}
                Thread.sleep(500);
            }
            assertTrue(lane.getHp()<hp,"the same-platform mob should take real Lucky Seven damage");
            assertEquals(x,thief.getX(),"he should shoot before chasing the upper platform");
        } finally {
            for(var member:List.of(leader,sword,thief,mage))CrewMotion.cancel(member);
            fields.clear();
            for(var channel:channels)channel.finishAndReleaseAll();
        }
    }

    private static User create(ChannelServerNode node,List<CrewChannel> channels,Field field,int index,MagatiaCrewPreparation.Member role,boolean bot) {
        int id=850+index;
        var current=new java.util.concurrent.atomic.AtomicReference<User>();
        var channel=new CrewChannel(packet->{
            if(bot&&field.getFieldId()%1000==0&&current.get()!=null)
                CrewActions.answer(current.get(),packet,0);
        });channels.add(channel);
        var client=new Client(node,channel,bot);client.setAccount(new Account(id,"magatia_fixture_"+id));
        var user=new User(client,MagatiaCrewPreparation.create(id,id,"LabF"+id,role,261000011));
        current.set(user);client.setUser(user);user.setField(field);user.setPartyInfo(new PartyInfo(77,index,index==0));
        user.updatePassiveSkillData();user.validateStat();
        if(bot)MagatiaCrewPreparation.equip(user,role);
        // Ordinary path section starts from the foyer's normal entry floor.
        var portal=field.getPortalByName((field.getFieldId()%1000==0||field.getFieldId()%1000==1
                ||field.getFieldId()%1000==300||field.getFieldId()%1000==100)?"sp":"pt00").orElseThrow();
        int x=portal.getX()+34;
        var floor=field.getFootholdBelow(x,portal.getY()-6).orElseThrow();
        user.setX(x);user.setY(floor.getYFromX(x));user.setFoothold(floor.getSn());
        field.getUserPool().addUser(user);
        ((InstanceFieldStorage)field.getFieldStorage()).getInstance().addUser(user);
        return user;
    }

    private static String status(User u) {
        return u.getCharacterName()+":"+u.getFieldId()+"("+u.getX()+","+u.getY()+")"
                +" hp="+u.getHp()+" keys="+u.getInventoryManager().getItemCount(4001133)
                +" files="+u.getInventoryManager().getItemCount(4001134)+"/"+u.getInventoryManager().getItemCount(4001135);
    }
}
