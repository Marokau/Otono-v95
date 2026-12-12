package kinoko.script.party;
import kinoko.bot.*;
import kinoko.provider.*;
import kinoko.script.common.*;
import kinoko.server.field.*;
import kinoko.server.node.Client;
import kinoko.world.field.*;
import kinoko.world.field.drop.*;
import kinoko.world.field.mob.Mob;
import kinoko.world.field.reactor.Reactor;
import kinoko.world.item.*;
import kinoko.world.user.*;
import org.junit.jupiter.api.*;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Native content fixture. Positions and damage are fixture inputs, not an autonomous crew clear. */
class OrbisPQTest {
 final List<String> notices=new java.util.concurrent.CopyOnWriteArrayList<>();
 final List<String> fieldEffects=new java.util.concurrent.CopyOnWriteArrayList<>();
 Instance instance;InstanceFieldStorage storage;Field lobby,exit;List<User> party;Map<Integer,Integer> menu=new HashMap<>();boolean accept=true;String warpPortal;
 @BeforeAll static void providers(){MapProvider.initialize();ItemProvider.initialize();MobProvider.initialize();SkillProvider.initialize();NpcProvider.initialize();ReactorProvider.initialize();RewardProvider.initialize();QuestProvider.initialize();EtcProvider.initialize();StringProvider.initialize();}
 @BeforeEach void setup(){
  instance=new Instance(24001,OrbisPQ.EXIT,null,Instant.now().plusSeconds(3600));storage=InstanceFieldStorage.from(instance,OrbisPQ.MAPS.stream().map(id->MapProvider.getMapInfo(id).orElseThrow()).toList());instance.setFieldStorage(storage);
  lobby=new Field(null,MapProvider.getMapInfo(OrbisPQ.LOBBY).orElseThrow());exit=new Field(null,MapProvider.getMapInfo(OrbisPQ.EXIT).orElseThrow());party=new ArrayList<>();
  for(int i=0;i<3;i++){var data=KpqCrewPreparation.create(1,800+i,"OpqTest"+i,KpqCrewPreparation.Role.SWORD);data.getCharacterStat().setLevel((short)50);var c=new Client(null,new CrewChannel(i==0?packet->{String raw=new String(packet.getData(),java.nio.charset.StandardCharsets.ISO_8859_1);if(packet.getHeader()==kinoko.server.header.OutHeader.FieldEffect)fieldEffects.add(raw);if(raw.contains("OPQ: "))notices.add(raw);}:null));var u=new User(c,data);c.setUser(u);u.setPartyInfo(new PartyInfo(83,i,i==0));u.setField(lobby);lobby.getUserPool().addUser(u);party.add(u);}
 }
 @AfterEach void cleanup(){storage.clear();lobby.getFieldEventFuture().cancel(true);exit.getFieldEventFuture().cancel(true);for(var u:party)((CrewChannel)u.getClient().getChannel()).finishAndReleaseAll();}
 Field field(int id){return id==OrbisPQ.LOBBY?lobby:id==OrbisPQ.EXIT?exit:storage.getFieldById(id).orElseThrow();}
 void move(User u,int id){Field target=field(id),from=u.getField();boolean leaving=from.getFieldStorage()!=target.getFieldStorage();if(from.getFieldStorage()==storage&&leaving)instance.clearRestrictedItems(u);from.removeUser(u,leaving);u.setField(target);u.setX(0);u.setY(0);target.getUserPool().addUser(u);if(target.getFieldStorage()==storage)instance.addUser(u);}
 ScriptManager sm(User u){return (ScriptManager)Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),new Class[]{ScriptManager.class},(proxy,m,args)->{
  if(m.isDefault())return InvocationHandler.invokeDefault(proxy,m,args);
  switch(m.getName()){
   case "sayOk","sayNext","sayBoth"->{return null;}
   case "askMenu"->{return menu.getOrDefault(u.getCharacterId(),0);}
   case "askYesNo"->{return accept;}
   case "partyWarpInstance"->{@SuppressWarnings("unchecked")var vars=(Map<String,String>)args[4];vars.forEach(instance::setVariable);for(var member:party)move(member,OrbisPQ.ENTRANCE);return null;}
   case "partyWarp"->{for(var member:party)move(member,(int)args[0]);return null;}
   case "warp"->{warpPortal=args.length==2?(String)args[1]:null;move(u,(int)args[0]);return null;}
  }
  try{return m.invoke(new ScriptManagerImpl(u,u.getField(),u,"party3_play",2013001),args);}catch(InvocationTargetException e){throw e.getCause();}
 });}
 void enter(){OrbisPQ.enter(sm(party.getFirst()));assertEquals(OrbisPQ.ENTRANCE,party.getFirst().getFieldId());int keeper=OrbisPQ.number(instance,"storage_piece_at");assertTrue(keeper>=1&&keeper<=15);instance.setVariable("storage_piece_at","5");}
 void travel(User u,String name){var p=u.getField().getPortalByName(name).orElseThrow();u.setX(p.getX());u.setY(p.getY());var t=OrbisPQ.resolvePortal(u,p);assertNotNull(t);assertTrue(t.allowed(),t.message());for(var member:t.party()?List.copyOf(instance.getUsers()):List.of(u)){move(member,t.field());var dest=member.getField().getPortalByName(t.portal()).orElseThrow();member.setX(dest.getX());member.setY(dest.getY());}}
 void hit(User u,Reactor r){u.setX(r.getX());u.setY(r.getY());assertTrue(r.tryHit(0));r.getField().getReactorPool().hitReactor(u,r,0);}
 void breakBox(User u,Reactor r){int hits=0;while(!r.isLastState()){assertTrue(++hits<15);hit(u,r);}}
 void collect(User u,int id){var drops=new ArrayList<Drop>();u.getField().getDropPool().forEach(d->{if(d.getItem()!=null&&d.getItem().getItemId()==id)drops.add(d);});for(var d:drops)u.getField().getDropPool().pickUpDrop(u,d,DropLeaveType.PICKED_UP_BY_USER,0);}
 Drop dropAt(User u,Reactor r,int item,int quantity){assertTrue(sm(u).removeItem(item,quantity));u.setX(r.getX());u.setY(r.getY());var nativeItem=ItemProvider.getItemInfo(item).orElseThrow().createItem(u.getNextItemSn(),quantity,ItemVariationOption.NORMAL);var drop=Drop.item(DropOwnType.USEROWN,u,nativeItem,u.getCharacterId());u.getField().getDropPool().addDrop(drop,DropEnterType.CREATE,r.getX(),r.getY()-20,0);return drop;}
 void kill(User u,int template){var mobs=new ArrayList<Mob>();u.getField().getMobPool().forEach(m->{if(m.getTemplateId()==template)mobs.add(m);});for(var m:mobs)m.damage(u,m.getHp(),0);}
 void clouds(User leader){var boxes=new ArrayList<Reactor>();leader.getField().getReactorPool().forEach(r->{if(r.getTemplateId()==2002001)boxes.add(r);});assertEquals(20,boxes.size());for(var r:boxes)breakBox(leader,r);collect(leader,OrbisPQ.CLOUD);assertEquals(20,leader.getInventoryManager().getItemCount(OrbisPQ.CLOUD));var eak=leader.getField().getReactorPool().getByTemplateId(2006000).orElseThrow();assertTrue(OrbisPQ.consumeDrop(eak,dropAt(leader,eak,OrbisPQ.CLOUD,20)));for(var u:party)travel(u,"in00");}
 void music(User leader){travel(leader,"in02");var boxes=new ArrayList<Reactor>();leader.getField().getReactorPool().forEach(r->{if(r.getTemplateId()>=2002004&&r.getTemplateId()<=2002010)boxes.add(r);});for(var r:boxes)breakBox(leader,r);int record=OrbisPQ.number(instance,"record_item");collect(leader,record);var player=leader.getField().getReactorPool().getByTemplateId(2008006).orElseThrow();assertTrue(OrbisPQ.consumeDrop(player,dropAt(leader,player,record,1)));OrbisPQ.play(sm(leader));assertEquals(1,leader.getInventoryManager().getItemCount(4001046));travel(leader,"st00");}
 void storage(User leader){storage(leader,5);}
 void storage(User leader,int keeper){
  instance.setVariable("storage_piece_at",String.valueOf(keeper));
  travel(leader,"in01");
  int[] xs={-217,178,-222,-263,-222,140,140,140,-222,-222,140,181,-269,-222,140};
  int[] ys={-523,-2337,-2131,-2925,-2526,-1542,-2731,-733,-1326,-3381,-1928,-1137,-1750,-931,-3116};
  for(int n=0;n<keeper;n++){
   assertEquals(1,leader.getField().getMobPool().getCount());
   var mob=leader.getField().getMobPool().getByTemplateId(9300040).orElseThrow();
   assertEquals(xs[n],mob.getX(),"diagram location "+(n+1));
   assertTrue(Math.abs(ys[n]-mob.getY())<30,"platform height for diagram location "+(n+1));
   mob.damage(leader,mob.getHp(),0);
   if(n+1<keeper){
    assertFalse(OrbisPQ.storageSolved(instance));
    assertTrue(OrbisPQ.consumeStorageToken(instance,mob,n+1),"advance after Cellion "+(n+1));
    assertFalse(OrbisPQ.consumeStorageToken(instance,mob,n+1),"do not advance twice");
   } else assertFalse(OrbisPQ.consumeStorageToken(instance,mob,n+1),"no spawn after the keeper");
  }
  assertEquals(keeper,OrbisPQ.number(instance,"cellions"));
  assertTrue(OrbisPQ.storageSolved(instance));assertTrue(leader.getField().getMobPool().isEmpty());
  OrbisPQ.play(sm(leader));OrbisPQ.play(sm(leader));
  assertEquals(1,leader.getInventoryManager().getItemCount(4001045));travel(leader,"st00");
 }
 @org.junit.jupiter.params.ParameterizedTest
 @org.junit.jupiter.params.provider.ValueSource(ints={1,15})
 void storageStopsAtItsSelectedPieceHolder(int keeper){enter();var leader=party.getFirst();clouds(leader);storage(leader,keeper);}
 void walkway(User leader){travel(leader,"in00");assertEquals(30,leader.getField().getMobPool().getCount());for(int id=9300045;id<=9300047;id++)kill(leader,id);var drops=new ArrayList<Drop>();leader.getField().getDropPool().forEach(d->{if(d.getItem()!=null&&d.getItem().getItemId()==OrbisPQ.FRAGMENT)drops.add(d);});assertEquals(30,drops.size());
  fieldEffects.clear();
  for(int i=0;i<29;i++)leader.getField().getDropPool().pickUpDrop(leader,drops.get(i),DropLeaveType.PICKED_UP_BY_USER,0);
  assertEquals(29,OrbisPQ.number(instance,"fragments"));assertFalse(fieldEffects.stream().anyMatch(raw->raw.contains("quest/party/clear")));
  leader.getField().getDropPool().pickUpDrop(leader,drops.getLast(),DropLeaveType.PICKED_UP_BY_USER,0);
  assertEquals(30,OrbisPQ.number(instance,"fragments"));assertEquals(1,fieldEffects.stream().filter(raw->raw.contains("quest/party/clear")).count());OrbisPQ.play(sm(leader));assertEquals(1,leader.getInventoryManager().getItemCount(4001044));travel(leader,"st00");}
 void ascent(User leader){travel(leader,"in05");String answers=OrbisPQ.value(instance,"ascent");for(int row=1;row<=8;row++)travel(leader,String.format("rp%02d%c",row,answers.charAt(row-1)));assertEquals(8,OrbisPQ.number(instance,"ascent_"+leader.getCharacterId()));int mask=OrbisPQ.number(instance,"levers");for(int n=1;n<=3;n++)if((mask&(1<<(n-1)))!=0){final String name=String.valueOf(n);hit(leader,leader.getField().getReactorPool().getBy(r->name.equals(r.getName())).orElseThrow());}assertTrue(OrbisPQ.flag(instance,"ascent_clear"));OrbisPQ.play(sm(leader));assertEquals(1,leader.getInventoryManager().getItemCount(4001049));travel(leader,"st00");}
 void restorePieces(User leader){for(int item:OrbisPQ.ROOM_PIECES.values()){var r=leader.getField().getReactorPool().getBy(v->ReactorProvider.getReactorTemplate(v.getTemplateId()).orElseThrow().getDropEvent(v.getState(),item,v.getX(),v.getY()).isPresent()).orElseThrow();assertTrue(OrbisPQ.consumeDrop(r,dropAt(leader,r,item,1)));}assertTrue(OrbisPQ.flag(instance,"assembled"));}
 @Test void papaPixieLabStartsWithOnlyTheBossAndCannotFinishTheQuest(){
  enter();assertFalse(OrbisPQ.isBossLab(field(OrbisPQ.GARDEN)));
  OrbisPQ.prepareBossLab(instance);
  var garden=field(OrbisPQ.GARDEN);
  assertTrue(OrbisPQ.isBossLabWaiting(garden));
  assertEquals(1,garden.getMobPool().getCount());
  var pixie=garden.getMobPool().getByTemplateId(OrbisPQ.PAPA_PIXIE).orElseThrow();
  var leader=party.getFirst();move(leader,OrbisPQ.GARDEN);
  assertFalse(OrbisPQ.resolvePortal(leader,garden.getPortalByName("in00").orElseThrow()).allowed());
  instance.setVariable("opq_pixie_lab_go","1");
  assertFalse(OrbisPQ.isBossLabWaiting(garden));
  pixie.damage(leader,pixie.getHp(),0);
  assertEquals(1,pixie.getHp());
  assertFalse(OrbisPQ.flag(instance,"boss_dead"));
  assertTrue(garden.getDropPool().isEmpty());
 }
 @Test void gardenGuidanceFollowsTheCurrentObjective(){
  assertTrue(OrbisPQ.gardenHint(instance).contains("Strange Seeds"));
  instance.setVariable("boss_spawned","1");
  assertEquals("Defeat Papa Pixie.",OrbisPQ.gardenHint(instance));
  instance.setVariable("boss_dead","1");
  assertTrue(OrbisPQ.gardenHint(instance).contains("Even Stranger Seed"));
  instance.setVariable("grass_harvested","1");
  assertTrue(OrbisPQ.gardenHint(instance).contains("Minerva's statue"));
  assertFalse(OrbisPQ.gardenHint(instance).contains("Seed"));
  instance.setVariable("restored","1");
  assertTrue(OrbisPQ.gardenHint(instance).contains("speak to her"));
 }
 @Test void completeNativeRouteThroughGardenGrassMinervaRewardsAndExit(){
  enter();User leader=party.getFirst();clouds(leader);music(leader);storage(leader);walkway(leader);ascent(leader);restorePieces(leader);OrbisPQ.play(sm(leader));assertEquals(OrbisPQ.GARDEN,leader.getFieldId());
  kill(leader,9300048);collect(leader,OrbisPQ.SEED);assertTrue(leader.getInventoryManager().getItemCount(OrbisPQ.SEED)>0);var pot=leader.getField().getReactorPool().getByTemplateId(2001001).orElseThrow();assertTrue(OrbisPQ.consumeDrop(pot,dropAt(leader,pot,OrbisPQ.SEED,1)));
  kill(leader,9300049);var invisible=leader.getField().getDropPool().getBy(d->d.getSource() instanceof Mob m&&m.getTemplateId()==9300049&&d.getItem()!=null&&d.getItem().getItemId()==4001074).orElseThrow();
  var trigger=leader.getField().getReactorPool().getBy(r->r.getTemplateId()==2001016&&OrbisPQ.event(r,invisible).map(e->e.getRect().translate(r.getX(),r.getY()).isInsideRect(invisible.getX(),invisible.getY())).orElse(false)).orElseThrow();assertTrue(OrbisPQ.consumeDrop(trigger,invisible));assertTrue(leader.getField().getMobPool().getByTemplateId(9300039).isPresent());
  kill(leader,9300039);collect(leader,OrbisPQ.STRANGER_SEED);var grass=leader.getField().getReactorPool().getByTemplateId(2002003).orElseThrow();assertTrue(OrbisPQ.consumeDrop(grass,dropAt(leader,grass,OrbisPQ.STRANGER_SEED,1)));breakBox(leader,grass);collect(leader,OrbisPQ.GRASS);assertEquals(1,leader.getInventoryManager().getItemCount(OrbisPQ.GRASS));travel(leader,"in00");
  var statue=leader.getField().getReactorPool().getByTemplateId(2006001).orElseThrow();assertTrue(OrbisPQ.consumeDrop(statue,dropAt(leader,statue,OrbisPQ.GRASS,1)));assertTrue(OrbisPQ.flag(instance,"restored"));assertTrue(leader.getField().getNpcPool().getByTemplateId(2013002).isPresent());assertTrue(leader.getField().getMobPool().getByTemplateId(9300050).isEmpty());
  for(User u:party){if(u.getFieldId()==OrbisPQ.GARDEN)travel(u,"in00");OrbisPQ.minerva(sm(u));assertEquals(OrbisPQ.SUCCESS,u.getFieldId());OrbisPQ.minerva(sm(u));assertEquals(OrbisPQ.EXIT,u.getFieldId());assertEquals(1,u.getInventoryManager().getItemCount(OrbisPQ.FEATHER));assertEquals("1",OrbisPQ.record(u).get("cmp"));OrbisPQ.play(sm(u));assertEquals(OrbisPQ.LOBBY,u.getFieldId());}
  move(leader,OrbisPQ.SUCCESS);OrbisPQ.minerva(sm(leader));assertEquals(1,leader.getInventoryManager().getItemCount(OrbisPQ.FEATHER));assertEquals("1",OrbisPQ.record(leader).get("cmp"));
 }
 @Test void jailDropAcceptsFallBeforeServerMovementWithoutChangingOtherGates(){
  enter();var leader=party.getFirst();move(leader,OrbisPQ.CENTER);
  var portal=leader.getField().getPortalByName("hiden03").orElseThrow();
  leader.setX(-41);leader.setY(-41);
  assertFalse(OrbisPQ.resolvePortal(leader,portal).allowed());
  var trip=OrbisPQ.resolvePortal(leader,portal,-41,244);
  assertTrue(trip.allowed());assertEquals(OrbisPQOptional.HUB,trip.field());
  assertFalse(OrbisPQ.resolvePortal(leader,portal,-41,-41).allowed());
  leader.setY(-600);
  assertFalse(OrbisPQ.resolvePortal(leader,portal,-41,244).allowed());
  var lobby=leader.getField().getPortalByName("in02").orElseThrow();
  assertFalse(OrbisPQ.resolvePortal(leader,lobby,lobby.getX(),lobby.getY()).allowed());
 }
 @Test void entranceClearFiresOnceWhenEakAppears(){
  enter();var leader=party.getFirst();var r=leader.getField().getReactorPool().getByTemplateId(2006000).orElseThrow();
  assertTrue(sm(leader).addItem(OrbisPQ.CLOUD,21));
  fieldEffects.clear();
  assertTrue(OrbisPQ.consumeDrop(r,dropAt(leader,r,OrbisPQ.CLOUD,19)));
  assertFalse(fieldEffects.stream().anyMatch(raw->raw.contains("quest/party/clear")));
  assertTrue(OrbisPQ.consumeDrop(r,dropAt(leader,r,OrbisPQ.CLOUD,1)));
  assertTrue(OrbisPQ.flag(instance,"entrance_clear"));
  assertEquals(1,fieldEffects.stream().filter(raw->raw.contains("quest/party/clear")).count());
  assertEquals(1,fieldEffects.stream().filter(raw->raw.contains("Party1/Clear")).count());
  assertFalse(OrbisPQ.consumeDrop(r,dropAt(leader,r,OrbisPQ.CLOUD,1)));
  assertEquals(1,fieldEffects.stream().filter(raw->raw.contains("quest/party/clear")).count());
 }
 @Test void statueChatNamesEachAcceptedPieceAndHintsOnce(){
  enter();var leader=party.getFirst();clouds(leader);
  OrbisPQ.announceJailAfterEak(instance);OrbisPQ.announceJailAfterEak(instance);
  assertEquals(1,notices.stream().filter(s->s.contains("Bonus: If you want to visit the Room of the Guilty")).count());
  assertFalse(OrbisPQ.flag(instance,"assembled"));
  for(int item:OrbisPQ.ROOM_PIECES.values())assertTrue(sm(leader).addItem(item,1));
  restorePieces(leader);
  for(int item:OrbisPQ.ROOM_PIECES.values()){
   assertEquals(1,notices.stream().filter(s->s.contains("Installed "+StringProvider.getItemName(item)+" (")).count());
  }
  assertEquals(4,notices.stream().filter(s->s.contains("Installed ")).count());
  assertEquals(1,notices.stream().filter(s->s.contains("The statue is assembled.")).count());
 }
 @Test void clearNoticesIdentifyAllFiveRooms(){
  assertTrue(OrbisPQ.roomClearNotice(OrbisPQ.ENTRANCE).startsWith("<Entrance> is clear."));
  assertEquals("<Walkway> is clear. Speak to Chamberlain Eak for its statue piece.",OrbisPQ.roomClearNotice(OrbisPQ.WALKWAY));
  assertEquals("<On the Way Up> is clear. Speak to Chamberlain Eak for its statue piece.",OrbisPQ.roomClearNotice(OrbisPQ.ASCENT));
  assertTrue(OrbisPQ.roomClearNotice(OrbisPQ.MUSIC).startsWith("<Lobby> is clear."));assertTrue(OrbisPQ.roomClearNotice(OrbisPQ.STORAGE).startsWith("<Storage> is clear."));
 }
 @Test void eakOffersEachPlayerTheUpperLandingOnlyAfterTheCloudOffering(){
  enter();User member=party.getLast();OrbisPQ.play(sm(member));assertNull(warpPortal);
  instance.setVariable("entrance_clear","1");accept=false;OrbisPQ.play(sm(member));assertNull(warpPortal);
  accept=true;OrbisPQ.play(sm(member));assertEquals("st00",warpPortal);assertEquals(OrbisPQ.ENTRANCE,member.getFieldId());
 }
 @Test void returningFromMusicDoesNotExposeTheFlyingBoogieSpawn(){
  enter();
  User leader=party.getFirst();
  move(leader,OrbisPQ.MUSIC);
  travel(leader,"st00");
  assertEquals(OrbisPQ.CENTER,leader.getFieldId());
  assertTrue(leader.getField().getMobPool().getByTemplateId(9300050).isEmpty());
 }
 @Test void nativeAscentPortalAnchorsLandOnTheirTinyPlatforms(){
  var f=field(OrbisPQ.ASCENT);for(var p:f.getMapInfo().getPortalInfos())if(p.getPortalName().matches("rp0[1-8][1-4]")){
   int y=OrbisPQ.landingY(f,p);assertTrue(Math.abs(y-p.getY())<=8);
   assertEquals(y,f.getFootholdBelow(p.getX(),y-1).orElseThrow().getYFromX(p.getX()));
  }
 }
 @Test void nativeRequirementsAndWeekdayMusic(){assertEquals(50,OrbisPQ.MIN_LEVEL);assertEquals(3600,OrbisPQ.TIME_LIMIT);assertEquals(4001056,OrbisPQ.recordFor(DayOfWeek.SUNDAY));assertEquals(4001057,OrbisPQ.recordFor(DayOfWeek.MONDAY));assertEquals(4001062,OrbisPQ.recordFor(DayOfWeek.SATURDAY));party.getLast().getCharacterStat().setLevel((short)49);OrbisPQ.enter(sm(party.getFirst()));assertEquals(OrbisPQ.LOBBY,party.getFirst().getFieldId());}
 @Test void cloudGateAndDuplicatePhysicalDropsAreProtected(){enter();var u=party.getFirst();var p=u.getField().getPortalByName("in00").orElseThrow();u.setX(p.getX());u.setY(p.getY());assertFalse(OrbisPQ.resolvePortal(u,p).allowed());var box=u.getField().getReactorPool().getByTemplateId(2002001).orElseThrow();breakBox(u,box);collect(u,OrbisPQ.CLOUD);var eak=u.getField().getReactorPool().getByTemplateId(2006000).orElseThrow();var drop=dropAt(u,eak,OrbisPQ.CLOUD,1);assertTrue(OrbisPQ.consumeDrop(eak,drop));assertFalse(OrbisPQ.consumeDrop(eak,drop));assertEquals(1,OrbisPQ.number(instance,"clouds"));assertFalse(OrbisPQ.flag(instance,"entrance_clear"));}
 @Test void ascentRejectsSkippedRowsAndWrongChoiceUsesCheckpoint(){enter();User u=party.getFirst();move(u,OrbisPQ.ASCENT);var high=u.getField().getPortalByName("rp081").orElseThrow();u.setX(high.getX());u.setY(high.getY());assertFalse(OrbisPQ.resolvePortal(u,high).allowed());int wrong=(OrbisPQ.value(instance,"ascent").charAt(0)-'0')%4+1;var first=u.getField().getPortalByName("rp01"+wrong).orElseThrow();u.setX(first.getX());u.setY(first.getY());assertEquals("r6fail",OrbisPQ.resolvePortal(u,first).portal());}
 @Test void cancellationBeforeGardenDoesNotConsumeEntry(){enter();for(var u:party)move(u,OrbisPQ.CENTER);instance.setVariable("assembled","1");accept=false;OrbisPQ.play(sm(party.getFirst()));assertFalse(OrbisPQ.flag(instance,"garden_started"));accept=true;OrbisPQ.play(sm(party.getFirst()));assertTrue(OrbisPQ.flag(instance,"garden_started"));assertEquals(OrbisPQ.GARDEN,party.getFirst().getFieldId());}
 @Test void fullEquipInventoryDoesNotConsumeFortyFeathers(){User u=party.getFirst();assertTrue(sm(u).addItem(OrbisPQ.FEATHER,40));var bag=u.getInventoryManager().getEquipInventory();var hat=ItemProvider.getItemInfo(1002000).orElseThrow();for(int n=0;n<24;n++)bag.putItem((short)(n+1),hat.createItem(u.getNextItemSn()));menu.put(u.getCharacterId(),2);OrbisPQ.enter(sm(u));assertEquals(40,u.getInventoryManager().getItemCount(OrbisPQ.FEATHER));var slot=bag.getItems().entrySet().iterator().next();bag.removeItem(slot.getKey(),slot.getValue());OrbisPQ.enter(sm(u));assertEquals(0,u.getInventoryManager().getItemCount(OrbisPQ.FEATHER));assertEquals(1,u.getInventoryManager().getItemCount(OrbisPQ.WRISTBAND));OrbisPQ.enter(sm(u));assertEquals(1,u.getInventoryManager().getItemCount(OrbisPQ.WRISTBAND));}
 @Test void fullEtcInventoryPreservesCompletionRewardUntilRetry(){
  enter();User u=party.getFirst();move(u,OrbisPQ.SUCCESS);instance.setVariable("restored","1");var bag=u.getInventoryManager().getEtcInventory();
  for(int id=4000000;bag.getItems().size()<24;id++)if(ItemProvider.getItemInfo(id).isPresent())bag.putItem((short)(bag.getItems().size()+1),ItemProvider.getItemInfo(id).orElseThrow().createItem(u.getNextItemSn()));
  OrbisPQ.minerva(sm(u));assertEquals(OrbisPQ.SUCCESS,u.getFieldId());assertFalse(OrbisPQ.flag(instance,"rewarded_"+u.getCharacterId()));assertFalse(OrbisPQ.record(u).containsKey("cmp"));
  for(var e:new ArrayList<>(bag.getItems().entrySet()).subList(0,2))bag.removeItem(e.getKey(),e.getValue());
  OrbisPQ.minerva(sm(u));assertEquals(OrbisPQ.EXIT,u.getFieldId());assertEquals(1,u.getInventoryManager().getItemCount(OrbisPQ.FEATHER));assertEquals("1",OrbisPQ.record(u).get("cmp"));
 }
 @Test void cloudStackConsumesOnlyTwentyAndReturnsSurplus(){
  enter();User u=party.getFirst();assertTrue(sm(u).addItem(OrbisPQ.CLOUD,25));var r=u.getField().getReactorPool().getByTemplateId(2006000).orElseThrow();assertTrue(OrbisPQ.consumeDrop(r,dropAt(u,r,OrbisPQ.CLOUD,25)));assertEquals(20,OrbisPQ.number(instance,"clouds"));assertTrue(OrbisPQ.flag(instance,"entrance_clear"));collect(u,OrbisPQ.CLOUD);assertEquals(5,u.getInventoryManager().getItemCount(OrbisPQ.CLOUD));
 }
 @Test void grassCannotBeHarvestedBeforeTheRealBossAndUserTokensCannotSummonIt(){
  enter();User u=party.getFirst();move(u,OrbisPQ.GARDEN);assertTrue(sm(u).addItem(OrbisPQ.STRANGER_SEED,1));var grass=u.getField().getReactorPool().getByTemplateId(2002003).orElseThrow();var seed=dropAt(u,grass,OrbisPQ.STRANGER_SEED,1);assertFalse(OrbisPQ.consumeDrop(grass,seed));assertTrue(u.getField().getDropPool().getById(seed.getId()).isPresent());
  assertTrue(sm(u).addItem(4001074,1));var trigger=u.getField().getReactorPool().getByTemplateId(2001016).orElseThrow();var fake=dropAt(u,trigger,4001074,1);instance.setVariable("royal_dead","1");assertFalse(OrbisPQ.consumeDrop(trigger,fake));assertTrue(u.getField().getMobPool().getByTemplateId(9300039).isEmpty());
 }

 @Test void aDroppedRecordStillReactsWhenItsOwnerReturnsToAnotherRoom(){
  enter();User u=party.getFirst();move(u,OrbisPQ.MUSIC);int item=OrbisPQ.number(instance,"record_item");assertTrue(sm(u).addItem(item,1));var player=u.getField().getReactorPool().getByTemplateId(2008006).orElseThrow();var drop=dropAt(u,player,item,1);move(u,OrbisPQ.CENTER);assertTrue(OrbisPQ.consumeDrop(player,drop));assertTrue(OrbisPQ.flag(instance,"music_correct"));assertEquals(OrbisPQ.CENTER,u.getFieldId());
 }

 @Test void optionalJailsRequireRealLuinelDeathsAndTreasureBoxesAreOneUse(){
  enter();User leader=party.getFirst();
  for(int n=0;n<OrbisPQOptional.JAILS.size();n++){
   move(leader,OrbisPQ.CENTER);travel(leader,"hiden00");
   assertEquals(OrbisPQOptional.HUB,leader.getFieldId());travel(leader,"in0"+(n+1));
   int jail=OrbisPQOptional.JAILS.get(n);assertEquals(jail,leader.getFieldId());
   var door=leader.getField().getPortalByName("in00").orElseThrow();leader.setX(door.getX());leader.setY(door.getY());
   assertFalse(OrbisPQ.resolvePortal(leader,door).allowed());
   var lever=leader.getField().getReactorPool().getBy(r->"lever1".equals(r.getName())).orElseThrow();hit(leader,lever);
   assertTrue(OrbisPQ.flag(instance,"jail_active_"+jail));
   var trap=OrbisPQOptional.traps(jail).getFirst();
   assertEquals(1000,trap.damage());
   // Place test monsters inside the native spike rectangle. The real crew run owns live movement.
   leader.getField().getMobPool().forEach(m->{m.setX(trap.area().getCenterX());m.setY(trap.area().getCenterY());});
   for(int tick=0;tick<100 && !leader.getField().getMobPool().isEmpty();tick++)OrbisPQOptional.update(instance);
   assertTrue(leader.getField().getMobPool().isEmpty());travel(leader,"in00");assertEquals(jail+2,leader.getFieldId());
   var boxes=new ArrayList<Reactor>();leader.getField().getReactorPool().forEach(boxes::add);
   for(var box:boxes){breakBox(leader,box);int drops=leader.getField().getDropPool().getCount();
    assertTrue(OrbisPQ.reactorChanged(leader,box));assertEquals(drops,leader.getField().getDropPool().getCount());}
   assertEquals(2,leader.getField().getDropPool().getCount());travel(leader,"out00");assertEquals(jail,leader.getFieldId());
   travel(leader,"out00");travel(leader,"out00");assertEquals(OrbisPQ.CENTER,leader.getFieldId());
  }
 }
 @Test void optionalTrapPausesWhenSwitchOperatorLeavesTheJail(){
  enter();User leader=party.getFirst();move(leader,OrbisPQOptional.JAILS.getFirst());
  var jail=leader.getField();var lever=jail.getReactorPool().getBy(r->"lever1".equals(r.getName())).orElseThrow();hit(leader,lever);
  var mob=jail.getMobPool().getByTemplateId(9300044).orElseThrow();int hp=mob.getHp();move(leader,OrbisPQOptional.HUB);
  OrbisPQOptional.update(instance);assertEquals(hp,mob.getHp());
 }

 @Test void delayedGrassOfferingSpawnsMinervaInTheStatueField(){
  enter();User leader=party.getFirst();move(leader,OrbisPQ.CENTER);instance.setVariable("boss_dead","1");
  var statue=leader.getField().getReactorPool().getByTemplateId(2006001).orElseThrow();statue.setState(6);
  assertTrue(sm(leader).addItem(OrbisPQ.GRASS,1));var grass=dropAt(leader,statue,OrbisPQ.GRASS,1);
  move(leader,OrbisPQ.GARDEN);assertTrue(OrbisPQ.consumeDrop(statue,grass));
  assertTrue(field(OrbisPQ.CENTER).getNpcPool().getByTemplateId(2013002).isPresent());
  assertTrue(field(OrbisPQ.GARDEN).getNpcPool().getByTemplateId(2013002).isEmpty());
 }

 @Test void storageAdvancesWhenTheCellionDiesAwayFromItsSpawnTrigger(){
  enter();User leader=party.getFirst();move(leader,OrbisPQ.STORAGE);
  Mob mob=leader.getField().getMobPool().getByTemplateId(9300040).orElseThrow();
  mob.setX(mob.getX()+100);mob.damage(leader,mob.getHp(),0);
  assertEquals(1,OrbisPQ.number(instance,"cellions"));
  assertTrue(OrbisPQ.consumeStorageToken(instance,mob,1));
  assertEquals(1,leader.getField().getMobPool().getCount());
  assertFalse(OrbisPQ.consumeStorageToken(instance,mob,1));
  assertEquals(1,leader.getField().getMobPool().getCount());
 }

 @Test void delayedCellionTransitionStopsAfterInstanceCleanup(){
  enter();User leader=party.getFirst();move(leader,OrbisPQ.STORAGE);
  Mob mob=leader.getField().getMobPool().getByTemplateId(9300040).orElseThrow();mob.damage(leader,mob.getHp(),0);
  storage.clear();assertFalse(OrbisPQ.consumeStorageToken(instance,mob,1));
 }

 @Test void playerDropsLandAtTheirFeetInsteadOfAnOverheadPlatform(){
  enter();User leader=party.getFirst();move(leader,OrbisPQ.CENTER);leader.setX(-127);leader.setY(-789);
  int floor=leader.getField().getFootholdBelow(leader.getX(),leader.getY()).orElseThrow().getYFromX(leader.getX());
  int overhead=leader.getField().getFootholdBelow(leader.getX(),leader.getY()-kinoko.world.GameConstants.DROP_HEIGHT).orElseThrow().getYFromX(leader.getX());
  assertNotEquals(floor,overhead,"Native statue geometry has a separate overhead platform");
  assertTrue(sm(leader).addItem(4000000,1));assertTrue(CrewActions.drop(leader,4000000,1));
  var drop=leader.getField().getDropPool().getBy(d->d.getSource()==leader&&d.getItem()!=null&&d.getItem().getItemId()==4000000).orElseThrow();
  assertEquals(floor,drop.getY());
 }

 @Test void wonkyBlessesEveryMemberWithOneNativeThirtyMinuteEffect(){
  enter();int[] jobs={110,220,310,420,510};
  for(int n=3;n<5;n++){
   var client=new Client(null,new CrewChannel(null));var user=new User(client,KpqCrewPreparation.create(1,900+n,"Blessing"+n,KpqCrewPreparation.Role.SWORD));
   client.setUser(user);user.setPartyInfo(new PartyInfo(83,n,false));user.setField(party.getFirst().getField());user.getField().getUserPool().addUser(user);instance.addUser(user);party.add(user);
  }
  for(int n=0;n<5;n++)party.get(n).getCharacterStat().setJob((short)jobs[n]);
  OrbisPQ.blessParty(instance,party);int item=OrbisPQ.number(instance,"wonky_blessing");assertTrue(item>=2022090&&item<=2022093);
  var effect=ItemProvider.getItemInfo(item).orElseThrow();
  for(User member:party)for(var spec:effect.getItemSpecs().keySet()){
   var stat=spec.getStat();if(stat==null)continue;var option=member.getSecondaryStat().getOption(stat);
   assertEquals(-item,option.rOption);assertEquals(effect.getSpec(spec),option.nOption);assertEquals(1800000,option.tOption);
  }
  OrbisPQ.blessParty(instance,party);assertEquals(item,OrbisPQ.number(instance,"wonky_blessing"));
 }
 @Test void wonkyDoesNotBlessAnIncompleteJobFamilyParty(){
  enter();OrbisPQ.blessParty(instance,party);assertEquals(0,OrbisPQ.number(instance,"wonky_blessing"));
 }

}
