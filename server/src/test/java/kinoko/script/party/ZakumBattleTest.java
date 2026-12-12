package kinoko.script.party;

import kinoko.bot.*;
import kinoko.provider.*;
import kinoko.server.field.*;
import kinoko.server.header.OutHeader;
import kinoko.server.packet.OutPacket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import kinoko.server.node.*;
import kinoko.world.field.*;
import kinoko.world.field.drop.*;
import kinoko.world.field.mob.*;
import kinoko.world.item.*;
import kinoko.world.user.*;
import org.junit.jupiter.api.*;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Native fight sequence fixtures. Damage is a fixture input, not an autonomous raid clear. */
class ZakumBattleTest {
 Instance instance; InstanceFieldStorage storage; Field field; User user; CrewChannel channel;
 final List<OutPacket> packets=new java.util.concurrent.CopyOnWriteArrayList<>();
 @BeforeAll static void providers(){MapProvider.initialize();ItemProvider.initialize();MobProvider.initialize();SkillProvider.initialize();NpcProvider.initialize();ReactorProvider.initialize();RewardProvider.initialize();StringProvider.initialize();QuestProvider.initialize();EtcProvider.initialize();}
 @BeforeEach void setup() throws Exception {
  instance=new Instance(26001,ZakumBattle.LOBBY,null,Instant.now().plusSeconds(3600));
  storage=InstanceFieldStorage.from(instance,List.of(MapProvider.getMapInfo(ZakumBattle.ALTAR).orElseThrow()));
  instance.setFieldStorage(storage);instance.setVariable("zakum","1");field=storage.getFieldById(ZakumBattle.ALTAR).orElseThrow();
  channel=new CrewChannel(packets::add);var node=new ChannelServerNode(0,0);
  var central=ChannelServerNode.class.getDeclaredField("centralClientFuture");central.setAccessible(true);central.set(node,new io.netty.channel.DefaultChannelPromise(channel));
  var client=new Client(node,channel);client.setAccount(new Account(1,"zakum_fixture"));
  var data=KpqCrewPreparation.create(1,990,"ZakumTest",KpqCrewPreparation.Role.SWORD);
  user=new User(client,data);client.setUser(user);user.setField(field);field.getUserPool().addUser(user);instance.addUser(user);
  ZakumBattle.initialize(instance);
 }
 @AfterEach void cleanup(){CrewMotion.cancel(user);storage.clear();channel.finishAndReleaseAll();}
 Drop offering(int quantity,int x,int y){
  var item=ItemProvider.getItemInfo(ZakumBattle.EYE).orElseThrow().createItem(user.getNextItemSn(),quantity,ItemVariationOption.NORMAL);
  var drop=Drop.item(DropOwnType.USEROWN,user,item,user.getId());
  field.getDropPool().addDrop(drop,DropEnterType.CREATE,x,y-20,0);return drop;
 }
 private boolean packetFor(OutHeader header,int objectId){
  return packets.stream().filter(p->p.getHeader()==header).anyMatch(p->
   ByteBuffer.wrap(p.getData()).order(ByteOrder.LITTLE_ENDIAN).getInt(2)==objectId);
 }
 @Test void realOfferingStartsEightArmsOnceAndReturnsSurplus(){
  var altar=field.getReactorPool().getByTemplateId(2111001).orElseThrow();
  var drop=offering(3,altar.getX(),altar.getY());
  assertTrue(ZakumBattle.consumeOffering(altar,drop),"altar="+altar.getX()+","+altar.getY()+" drop="+drop.getX()+","+drop.getY()+" event="+ReactorProvider.getReactorTemplate(2111001).orElseThrow().getDropEvent(0,ZakumBattle.EYE,0,0).map(e->e.getRect().toString()));assertFalse(ZakumBattle.consumeOffering(altar,drop));
  assertEquals(8,field.getMobPool().getCount());assertTrue(field.getMobPool().getByTemplateId(8800000).isEmpty());
  int displayId=Integer.parseInt(instance.getVariable("dormant_body").orElseThrow());
  assertTrue(packetFor(OutHeader.MobEnterField,displayId));
  assertTrue(field.getMobPool().getById(displayId).isEmpty());
  assertTrue(packets.stream().noneMatch(p->p.getHeader()==OutHeader.BlowWeather));
  packets.clear();ZakumBattle.showDormantBody(field,user);
  assertTrue(packetFor(OutHeader.MobEnterField,displayId));
  var surplus=field.getDropPool().getBy(d->d.getItem()!=null&&d.getItem().getItemId()==ZakumBattle.EYE).orElseThrow();
  assertEquals(2,surplus.getItem().getQuantity());assertEquals(instance.getExpireTime(),surplus.getExpireTime());
  for(int id=8800003;id<=8800010;id++)assertEquals(MobProvider.getMobTemplate(id).orElseThrow().getMaxHp(),field.getMobPool().getByTemplateId(id).orElseThrow().getHp());
 }
 @Test void rejectsWrongPositionAndMissingOffering(){
  var altar=field.getReactorPool().getByTemplateId(2111001).orElseThrow();
  assertFalse(ZakumBattle.consumeOffering(altar,offering(1,-500,-200)));
  assertTrue(field.getMobPool().isEmpty());assertTrue(instance.getVariable("summoned").isEmpty());
  var real=offering(1,altar.getX(),altar.getY());field.getDropPool().removeDrop(real,DropLeaveType.TIMEOUT,0,0,0);
  assertFalse(ZakumBattle.consumeOffering(altar,real));assertTrue(field.getMobPool().isEmpty());
 }
 @Test void lastArmStartsNormalThreePhaseReviveChainAndCompletion() throws Exception {
  var altar=field.getReactorPool().getByTemplateId(2111001).orElseThrow();
  assertTrue(ZakumBattle.consumeOffering(altar,offering(1,altar.getX(),altar.getY())));
  for(int id=8800003;id<=8800010;id++){var mob=field.getMobPool().getByTemplateId(id).orElseThrow();mob.damage(user,mob.getHp(),0);
   if(id<8800010)assertTrue(field.getMobPool().getByTemplateId(8800000).isEmpty());
  }
  int displayId=Integer.parseInt(instance.getVariable("dormant_body").orElseThrow());
  assertTrue(packetFor(OutHeader.MobLeaveField,displayId));
  var firstBody=field.getMobPool().getByTemplateId(8800000).orElseThrow();
  assertNotEquals(displayId,firstBody.getId());
  assertEquals(altar.getX(),firstBody.getX());
  packets.clear();ZakumBattle.showDormantBody(field,user);
  assertFalse(packetFor(OutHeader.MobEnterField,displayId));
  for(int id=8800000;id<=8800002;id++){
   assertTrue(instance.getVariable("complete").isEmpty());
   long deadline=System.nanoTime()+15_000_000_000L;
   while(field.getMobPool().getByTemplateId(id).isEmpty() && System.nanoTime()<deadline)Thread.sleep(25);
   var body=field.getMobPool().getByTemplateId(id).orElseThrow();assertEquals(MobProvider.getMobTemplate(id).orElseThrow().getMaxHp(),body.getHp());
   body.damage(user,body.getHp(),0);
  }
  assertEquals("1",instance.getVariable("complete").orElseThrow());
  assertTrue(field.getMobPool().isEmpty());
 }
}
