package kinoko.bot;

import kinoko.provider.*;
import kinoko.script.common.ScriptDispatcher;
import kinoko.script.party.OrbisPQ;
import kinoko.server.field.*;
import kinoko.server.node.*;
import kinoko.world.field.*;
import kinoko.world.user.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import static org.junit.jupiter.api.Assertions.*;

/** Real-time isolated room objectives. Fixture placement happens only before the crew takes control. */
@EnabledIfSystemProperty(named="opq.soak",matches="true")
class OpqRoomCrewTest {
 @BeforeAll static void providers(){MapProvider.initialize();ItemProvider.initialize();SkillProvider.initialize();MobProvider.initialize();NpcProvider.initialize();ReactorProvider.initialize();RewardProvider.initialize();QuestProvider.initialize();EtcProvider.initialize();StringProvider.initialize();ScriptDispatcher.initialize();}
 @Test @Timeout(3600) void roomObjectivesThroughNormalActions() throws Exception{
  for(int room:new int[]{OrbisPQ.MUSIC,OrbisPQ.ASCENT,OrbisPQ.STORAGE,OrbisPQ.WALKWAY,OrbisPQ.GARDEN}){
   if(Integer.getInteger("opq.room",room)!=room)continue;
   var instance=new Instance(20000+room%10000,OrbisPQ.EXIT,null,Instant.now().plusSeconds(3600));
   var storage=InstanceFieldStorage.from(instance,OrbisPQ.MAPS.stream().map(id->MapProvider.getMapInfo(id).orElseThrow()).toList());instance.setFieldStorage(storage);
   instance.setVariable("opq","1");instance.setVariable("party_id","98");instance.setVariable("roster","999,997,998");
   OrbisPQ.initialize(instance,DayOfWeek.WEDNESDAY);
   var ref=new AtomicReference<User>();var channel=new CrewChannel(packet->{if(ref.get()!=null)CrewActions.answer(ref.get(),packet,0);});
   var node=new ChannelServerNode(0,0);var central=ChannelServerNode.class.getDeclaredField("centralClientFuture");central.setAccessible(true);central.set(node,new io.netty.channel.DefaultChannelPromise(channel));
   var client=new Client(node,channel,true);client.setAccount(new Account(99,"room_fixture"));
   var u=new User(client,KpqCrewPreparation.create(99,999,"RoomScout",KpqCrewPreparation.Role.SWORD,30,OrbisPQ.LOBBY));ref.set(u);client.setUser(u);
   var f=storage.getFieldById(room).orElseThrow();u.setField(f);u.setPartyInfo(new PartyInfo(98,0,true));
   LpqCrewPreparation.equip(u,KpqCrewPreparation.Role.SWORD,50,"party3_enter",2013000);
   var entry=f.getPortalByName(room==OrbisPQ.GARDEN?"sp":"st00").orElseThrow();u.setX(entry.getX());u.setY(entry.getY());f.getUserPool().addUser(u);instance.addUser(u);
   var members=new ArrayList<LpqRun.Member>();members.add(new LpqRun.Member(u,KpqCrewPreparation.Role.SWORD));var channels=new ArrayList<CrewChannel>();channels.add(channel);
   for(int id:new int[]{997,998}){
    var role=id==997?KpqCrewPreparation.Role.MAGE:KpqCrewPreparation.Role.ARCHER;
    var companionRef=new AtomicReference<User>();var companionChannel=new CrewChannel(packet->{if(companionRef.get()!=null)CrewActions.answer(companionRef.get(),packet,0);});channels.add(companionChannel);
    var companionClient=new Client(node,companionChannel,true);companionClient.setAccount(new Account(id,"room_party_fixture"));
    var companion=new User(companionClient,KpqCrewPreparation.create(id,id,"RoomMate"+id,role,30,OrbisPQ.LOBBY));companionClient.setUser(companion);companionRef.set(companion);companion.setField(f);
    LpqCrewPreparation.equip(companion,role,50,"party3_enter",2013000);
    companion.setX(entry.getX());companion.setY(entry.getY());companion.setPartyInfo(new PartyInfo(98,id-996,false));f.getUserPool().addUser(companion);instance.addUser(companion);members.add(new LpqRun.Member(companion,role));
   }
   if(room==OrbisPQ.GARDEN){
    instance.setVariable("assembled","1");instance.setVariable("garden_started","1");
    var center=storage.getFieldById(OrbisPQ.CENTER).orElseThrow();
    center.getReactorPool().forEach(r->{if(r.getTemplateId()>=2008000&&r.getTemplateId()<=2008005)r.setState(1);if(r.getTemplateId()==2006001)r.setState(6);});
    if(Boolean.getBoolean("opq.garden.boss")){
     instance.setVariable("royal_dead","1");instance.setVariable("boss_spawned","1");
     var initial=new ArrayList<kinoko.world.field.mob.Mob>();f.getMobPool().forEach(initial::add);
     for(var mob:initial)f.getMobPool().removeMob(mob,kinoko.world.field.mob.MobLeaveType.ETC);
     var floor=f.getFootholdBelow(-198,516).orElseThrow();
     f.getMobPool().addMob(new kinoko.world.field.mob.Mob(MobProvider.getMobTemplate(9300039).orElseThrow(),null,-198,floor.getYFromX(-198),floor.getSn()));
     for(var member:members){member.user().setX(-450);member.user().setY(floor.getYFromX(-450));member.user().setFoothold(floor.getSn());}
    }
    if(Boolean.getBoolean("opq.garden.end")){
     instance.setVariable("boss_dead","1");instance.setVariable("boss_spawned","1");instance.setVariable("royal_dead","1");
     var harvest=f.getReactorPool().getByTemplateId(2002003).orElseThrow();
     harvest.setState(ReactorProvider.getReactorTemplate(2002003).orElseThrow().getLastState());
     assertTrue(OrbisPQ.reactorChanged(u,harvest));
    }
   }
   if(Boolean.getBoolean("opq.early.exit")){
    assertEquals(OrbisPQ.GARDEN,room);
    var exit=f.getPortalByName("in00").orElseThrow();
    u.setX(exit.getX());u.setY(exit.getY());
    assertTrue(OrbisPQ.handlePortal(u,exit));
    assertEquals(OrbisPQ.CENTER,u.getFieldId());
    assertTrue(members.stream().skip(1).allMatch(member->member.user().getFieldId()==OrbisPQ.GARDEN));
   }
   var run=new OpqRun(u,Boolean.getBoolean("opq.early.exit")?members.subList(1,members.size()):members);
   int piece=OrbisPQ.ROOM_PIECES.getOrDefault(room,-1);long start=System.currentTimeMillis(),next=start;
   try{
    while((piece<0?!instance.getVariable("restored").orElse("").equals("1"):u.getInventoryManager().getItemCount(piece)==0) && System.currentTimeMillis()-start<Long.getLong("opq.timeout",600000L)){
     run.update();Thread.sleep(100);
     if(System.currentTimeMillis()>=next){System.out.println("OPQ room="+room+" elapsed="+(System.currentTimeMillis()-start)/1000+" xy="+u.getX()+","+u.getY()+" progress="+instance.getVariable("ascent_999")+" music="+instance.getVariable("music_correct")+" "+run.status());next+=10000;}
    }
    if(piece<0)assertEquals("1",instance.getVariable("restored").orElse(""),"Garden crew must grow and deliver the real Grass of Life");
    else assertEquals(1,u.getInventoryManager().getItemCount(piece),"Room "+room+" must award its real piece");
   }finally{for(var member:members)CrewMotion.cancel(member.user());storage.clear();for(var ch:channels)ch.finishAndReleaseAll();}
  }
 }
}
