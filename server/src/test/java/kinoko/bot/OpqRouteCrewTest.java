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

/** Continuous native objectives with a simulated leader selecting rooms; no objective completion shortcuts. */
@EnabledIfSystemProperty(named="opq.soak",matches="true")
class OpqRouteCrewTest {
 @BeforeAll static void providers(){MapProvider.initialize();ItemProvider.initialize();SkillProvider.initialize();MobProvider.initialize();NpcProvider.initialize();ReactorProvider.initialize();RewardProvider.initialize();QuestProvider.initialize();EtcProvider.initialize();StringProvider.initialize();ScriptDispatcher.initialize();}
 @Test @Timeout(3600) void continuousMainRouteThroughNormalCrewActions() throws Exception{
  for(int room:new int[]{OrbisPQ.ENTRANCE}){
   var instance=new Instance(20000+room%10000,OrbisPQ.EXIT,null,Instant.now().plusSeconds(3600));
   var storage=InstanceFieldStorage.from(instance,OrbisPQ.MAPS.stream().map(id->MapProvider.getMapInfo(id).orElseThrow()).toList());instance.setFieldStorage(storage);
   instance.setVariable("opq","1");instance.setVariable("party_id","98");instance.setVariable("roster","999,997,998,995,996");
   instance.setVariable("started",String.valueOf(Instant.now().getEpochSecond()));
   OrbisPQ.initialize(instance,DayOfWeek.WEDNESDAY);
   var ref=new AtomicReference<User>();var channel=new CrewChannel(packet->{if(ref.get()!=null)CrewActions.answer(ref.get(),packet,0);});
   var node=new ChannelServerNode(0,0);var central=ChannelServerNode.class.getDeclaredField("centralClientFuture");central.setAccessible(true);central.set(node,new io.netty.channel.DefaultChannelPromise(channel));
   var client=new Client(node,channel,true);client.setAccount(new Account(99,"room_fixture"));
   var u=new User(client,KpqCrewPreparation.create(99,999,"RoomScout",KpqCrewPreparation.Role.SWORD,30,OrbisPQ.LOBBY));ref.set(u);client.setUser(u);
   var f=storage.getFieldById(room).orElseThrow();u.setField(f);u.setPartyInfo(new PartyInfo(98,0,true));
   LpqCrewPreparation.equip(u,KpqCrewPreparation.Role.SWORD,50,"party3_enter",2013000);
   var entry=f.getPortalByName("st00").orElseThrow();u.setX(entry.getX());u.setY(entry.getY());f.getUserPool().addUser(u);instance.addUser(u);
   var members=new ArrayList<LpqRun.Member>();members.add(new LpqRun.Member(u,KpqCrewPreparation.Role.SWORD));var channels=new ArrayList<CrewChannel>();channels.add(channel);
   for(int id:new int[]{997,998,995,996}){
    var role=id==997?KpqCrewPreparation.Role.MAGE:id==995?KpqCrewPreparation.Role.THIEF:id==996?KpqCrewPreparation.Role.PIRATE:KpqCrewPreparation.Role.ARCHER;
    var companionRef=new AtomicReference<User>();var companionChannel=new CrewChannel(packet->{if(companionRef.get()!=null)CrewActions.answer(companionRef.get(),packet,0);});channels.add(companionChannel);
    var companionClient=new Client(node,companionChannel,true);companionClient.setAccount(new Account(id,"room_party_fixture"));
    var companion=new User(companionClient,KpqCrewPreparation.create(id,id,"RoomMate"+id,role,30,OrbisPQ.LOBBY));companionClient.setUser(companion);companionRef.set(companion);companion.setField(f);
    LpqCrewPreparation.equip(companion,role,50,"party3_enter",2013000);
    companion.setX(entry.getX());companion.setY(entry.getY());companion.setPartyInfo(new PartyInfo(98,members.size(),false));f.getUserPool().addUser(companion);instance.addUser(companion);members.add(new LpqRun.Member(companion,role));
   }
   if(Boolean.getBoolean("opq.ending")){
    var center=storage.getFieldById(OrbisPQ.CENTER).orElseThrow();
    instance.setVariable("assembled","1");instance.setVariable("garden_started","1");instance.setVariable("boss_dead","1");instance.setVariable("restored","1");
    new kinoko.script.common.ScriptManagerImpl(u,center,u,"party3_play",2013001).spawnNpc(2013002,-48,-916,false,true);
    var garden=storage.getFieldById(OrbisPQ.GARDEN).orElseThrow();var point=garden.getPortalByName("sp").orElseThrow();
    for(var member:members){var actor=member.user();actor.getField().removeUser(actor,false);actor.setField(garden);actor.setX(point.getX());actor.setY(point.getY());garden.getUserPool().addUser(actor);}
   }
   var run=new OpqRun(u,members);
   long start=System.currentTimeMillis(),next=start;
   int[] rooms={OrbisPQ.MUSIC,OrbisPQ.STORAGE,OrbisPQ.WALKWAY,OrbisPQ.ASCENT};
   String[] doors={"in02","in01","in00","in05"};
   int stage=Boolean.getBoolean("opq.ending")?rooms.length+1:0;
   try{
    while(members.stream().anyMatch(m->m.user().getFieldId()!=OrbisPQ.LOBBY) && System.currentTimeMillis()-start<Long.getLong("opq.timeout",2700000L)){
     run.update();Thread.sleep(50);
     // Simulate only the leader's ordinary room-selection inputs between objectives.
     // All objective items, damage, crew travel and puzzle actions use the real crew.
     if(!u.hasDialog()){
      if(u.getFieldId()==OrbisPQ.EXIT)CrewActions.talk(u,2013001);
      if(u.getFieldId()==OrbisPQ.ENTRANCE && instance.getVariable("entrance_clear").orElse("").equals("1"))travel(u,"in00");
      else if(stage<rooms.length && u.getFieldId()==OrbisPQ.CENTER &&
              members.stream().allMatch(m->m.user().getFieldId()==OrbisPQ.CENTER))travel(u,doors[stage]);
      else if(stage<rooms.length && u.getFieldId()==rooms[stage] &&
              instance.getVariable("awarded_"+OrbisPQ.ROOM_PIECES.get(rooms[stage])).orElse("").equals("1")){
       travel(u,"st00");stage++;
      }else if(stage==rooms.length && u.getFieldId()==OrbisPQ.CENTER &&
              instance.getVariable("assembled").orElse("").equals("1") &&
              members.stream().allMatch(m->m.user().getFieldId()==OrbisPQ.CENTER)){
       var npc=u.getField().getNpcPool().getByTemplateId(2013001).orElseThrow();
       CrewMotion.cancel(u);u.setX(npc.getX());u.setY(npc.getY());CrewActions.talk(u,2013001);stage++;
      }
     }
     if(System.currentTimeMillis()>=next){System.out.println("OPQ ROUTE elapsed="+(System.currentTimeMillis()-start)/1000+" stage="+stage+" restored="+instance.getVariable("restored")+"\n"+run.status());next+=30000;}
    }
    assertEquals("1",instance.getVariable("restored").orElse(""),"Crew must complete the continuous main route and restore Minerva");
    assertEquals(rooms.length+1,stage);
    for(var member:members){
     assertEquals(OrbisPQ.LOBBY,member.user().getFieldId());
     assertEquals(1,member.user().getInventoryManager().getItemCount(OrbisPQ.FEATHER));
     assertTrue(member.user().getQuestManager().getQuestRecord(OrbisPQ.RECORD).orElseThrow().getValue().contains("cmp=1"));
    }
   }finally{for(var member:members)CrewMotion.cancel(member.user());storage.clear();for(var ch:channels)ch.finishAndReleaseAll();}
  }
 }
 private static void travel(User leader,String name){
  CrewMotion.cancel(leader);
  var p=leader.getField().getPortalByName(name).orElseThrow();
  leader.setX(p.getX());leader.setY(p.getY());
  assertTrue(OrbisPQ.handlePortal(leader,p));
 }

}
