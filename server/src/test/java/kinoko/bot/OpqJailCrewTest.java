package kinoko.bot;

import kinoko.provider.*;
import kinoko.script.common.ScriptDispatcher;
import kinoko.script.party.OrbisPQ;
import kinoko.script.party.OrbisPQOptional;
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
class OpqJailCrewTest {
 @BeforeAll static void providers(){MapProvider.initialize();ItemProvider.initialize();SkillProvider.initialize();MobProvider.initialize();NpcProvider.initialize();ReactorProvider.initialize();RewardProvider.initialize();QuestProvider.initialize();EtcProvider.initialize();StringProvider.initialize();ScriptDispatcher.initialize();}
 @Test @Timeout(3600) void jailObjectivesThroughNormalActions() throws Exception{
  for(int room:new int[]{920010910,920010920,920010930}){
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
   var entry=f.getPortalByName("out00").orElseThrow();u.setX(entry.getX());u.setY(entry.getY());f.getUserPool().addUser(u);instance.addUser(u);
   var members=new ArrayList<LpqRun.Member>();members.add(new LpqRun.Member(u,KpqCrewPreparation.Role.SWORD));var channels=new ArrayList<CrewChannel>();channels.add(channel);
   for(int id:new int[]{997,998}){
    var role=id==997?KpqCrewPreparation.Role.MAGE:KpqCrewPreparation.Role.ARCHER;
    var companionRef=new AtomicReference<User>();var companionChannel=new CrewChannel(packet->{if(companionRef.get()!=null)CrewActions.answer(companionRef.get(),packet,0);});channels.add(companionChannel);
    var companionClient=new Client(node,companionChannel,true);companionClient.setAccount(new Account(id,"room_party_fixture"));
    var companion=new User(companionClient,KpqCrewPreparation.create(id,id,"RoomMate"+id,role,30,OrbisPQ.LOBBY));companionClient.setUser(companion);companionRef.set(companion);companion.setField(f);
    LpqCrewPreparation.equip(companion,role,50,"party3_enter",2013000);
    companion.setX(entry.getX());companion.setY(entry.getY());companion.setPartyInfo(new PartyInfo(98,id-996,false));f.getUserPool().addUser(companion);instance.addUser(companion);members.add(new LpqRun.Member(companion,role));
   }
   var run=new OpqRun(u,members);
   long start=System.currentTimeMillis(),next=start;
   try{
    while(System.currentTimeMillis()-start<Long.getLong("opq.timeout",180000L)){
     run.update();Thread.sleep(50);
     if(u.getFieldId()==room && u.getField().getMobPool().isEmpty()){
      CrewMotion.cancel(u);var door=u.getField().getPortalByName("in00").orElseThrow();
      u.setX(door.getX());u.setY(door.getY());assertTrue(OrbisPQ.handlePortal(u,door));
     }
     if(u.getFieldId()==room+2 && u.getField().getReactorPool().getBy(r->!r.isLastState()).isEmpty())break;
     if(System.currentTimeMillis()>=next){System.out.println("OPQ JAIL="+room+" elapsed="+(System.currentTimeMillis()-start)/1000+" mobs="+u.getField().getMobPool().getCount()+" active="+instance.getVariable("jail_active_"+room)+" remaining="+remaining(u)+"\n"+run.status());next+=30000;}
    }
    assertEquals(room+2,u.getFieldId(),"Crew must clear the native jail and reach its treasure");
    assertEquals(2,u.getField().getDropPool().getCount(),"Both native treasure boxes must be opened");
   }finally{for(var member:members)CrewMotion.cancel(member.user());storage.clear();for(var ch:channels)ch.finishAndReleaseAll();}
  }
 }
 private static List<String> remaining(User user){
  var mobs=new ArrayList<String>();
  user.getField().getMobPool().forEach(m->mobs.add(m.getTemplateId()+" xy="+m.getX()+","+m.getY()+" hp="+m.getHp()+" body="+CrewEncounters.bounds(m)));
  return mobs;
 }

}
