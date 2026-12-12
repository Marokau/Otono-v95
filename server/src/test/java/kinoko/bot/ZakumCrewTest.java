package kinoko.bot;
import kinoko.provider.*;
import kinoko.script.party.ZakumBattle;
import kinoko.server.field.*;
import kinoko.server.node.*;
import kinoko.world.field.*;
import kinoko.world.field.mob.*;
import kinoko.world.user.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class ZakumCrewTest {
 @BeforeAll static void providers(){MapProvider.initialize();ItemProvider.initialize();SkillProvider.initialize();MobProvider.initialize();ReactorProvider.initialize();NpcProvider.initialize();StringProvider.initialize();QuestProvider.initialize();EtcProvider.initialize();}
 @Test void nativeCanvasPropertiesExposeCollisionVectors() throws Exception {
  try(var wz=kinoko.provider.wz.WzPackage.from(MobProvider.MOB_WZ)){
   var image=(kinoko.provider.wz.WzImage)wz.getItem("8800003.img");
   var frame=(kinoko.provider.wz.serialize.WzCanvas)image.getItem("stand/0");
   assertInstanceOf(kinoko.provider.wz.serialize.WzVector.class,frame.getProperty().get("origin"));
   assertInstanceOf(kinoko.provider.wz.serialize.WzVector.class,frame.getProperty().get("lt"));
   assertInstanceOf(kinoko.provider.wz.serialize.WzVector.class,frame.getProperty().get("rb"));
   assertTrue(kinoko.provider.WzProvider.getRect(frame.getProperty()).getWidth()>0);
  }
 }
 @Test void zakumPillarsUseActionPowerWhileTouchUsesTheBodyPower(){
  var body=MobProvider.getMobTemplate(8800000).orElseThrow();
  assertEquals(7600,body.getPad());
  assertEquals(2500,body.getAttack(2).orElseThrow().basePower(body));
  assertEquals(body.getMad(),body.getAttack(1).orElseThrow().basePower(body));
 }
 @Test void prefersTheAuditedArmOrderWithoutBlockingReachableShots(){
  var order=List.of(8800007,8800009,8800006,8800008,8800010,8800005,8800003,8800004);
  var arms=new ArrayList<Mob>();
  for(int id=8800003;id<=8800010;id++)arms.add(new Mob(MobProvider.getMobTemplate(id).orElseThrow(),null,0,0,0));
  for(var role:List.of(KpqCrewPreparation.Role.SWORD,KpqCrewPreparation.Role.ARCHER,KpqCrewPreparation.Role.MAGE)){
   arms.sort(ZakumRun.targetOrder(role,false,mob->true));
   assertEquals(order,arms.stream().map(Mob::getTemplateId).toList());
   arms.sort(ZakumRun.targetOrder(role,false,mob->mob.getTemplateId()==8800006));
   assertEquals(8800006,arms.getFirst().getTemplateId(),"Take a reachable alternative");
   arms.sort(ZakumRun.targetOrder(role,false,mob->false));
   assertEquals(8800007,arms.getFirst().getTemplateId(),"Seek the preferred arm when none is in reach");
  }
 }
 @Test void bishopPrioritizesSummonsDuringBodyPhases(){
  var body=new Mob(MobProvider.getMobTemplate(8800001).orElseThrow(),null,0,0,0);
  var summon=new Mob(MobProvider.getMobTemplate(6300004).orElseThrow(),null,0,0,0);
  for(var role:List.of(KpqCrewPreparation.Role.SWORD,KpqCrewPreparation.Role.MAGE,KpqCrewPreparation.Role.ARCHER)){
   int bodyPriority=ZakumRun.targetPriority(body,role,true);
   int summonPriority=ZakumRun.targetPriority(summon,role,true);
   assertEquals(role==KpqCrewPreparation.Role.MAGE,summonPriority<bodyPriority);
   assertTrue(ZakumRun.targetPriority(body,role,false)<ZakumRun.targetPriority(summon,role,false));
  }
 }
 @Test void ordinaryLevel150CrewsHaveNativeSkillsAndReachEveryArm() throws Exception {
  var i=new Instance(999,ZakumBattle.LOBBY,null,Instant.now().plusSeconds(3600));
  var storage=InstanceFieldStorage.from(i,List.of(MapProvider.getMapInfo(ZakumBattle.ALTAR).orElseThrow()));i.setFieldStorage(storage);i.setVariable("zakum","1");
  var f=storage.getFieldById(ZakumBattle.ALTAR).orElseThrow();var channels=new ArrayList<CrewChannel>();var members=new ArrayList<LpqRun.Member>();
  try{
   for(var role:List.of(KpqCrewPreparation.Role.SWORD,KpqCrewPreparation.Role.MAGE,KpqCrewPreparation.Role.ARCHER)){
    var channel=new CrewChannel(null);channels.add(channel);
    var node=new ChannelServerNode(0,0);var central=ChannelServerNode.class.getDeclaredField("centralClientFuture");central.setAccessible(true);central.set(node,new io.netty.channel.DefaultChannelPromise(channel));
    var client=new Client(node,channel,true);client.setAccount(new Account(20+role.ordinal(),"raid_fixture"));
    var u=new User(client,KpqCrewPreparation.create(20+role.ordinal(),930+role.ordinal(),"Raid"+role.label,role,30,ZakumBattle.LOBBY));client.setUser(u);u.setField(f);u.setPartyInfo(new PartyInfo(56,role.ordinal(),role.ordinal()==0));f.getUserPool().addUser(u);i.addUser(u);
    ZakumCrewPreparation.equip(u,role);members.add(new LpqRun.Member(u,role));
    assertEquals(150,u.getLevel());assertEquals(ZakumCrewPreparation.job(role).getJobId(),u.getJob());
    assertTrue(u.getSkillLevel(CrewActions.raidSkill(u,role))>0,"Must learn the actual raid attack");
    int spent=u.getSkillManager().getSkillRecords().stream().mapToInt(s->s.getSkillLevel()).sum();
    int budget=spent+u.getCharacterStat().getSp().getNonExtendSp();
    assertTrue(budget<=3*(150-role.advanceLevel)+7,"Do not fabricate raid SP");
    var weapon=u.getInventoryManager().getEquipped().getItem(kinoko.world.item.BodyPart.WEAPON.getValue());
    var gloves=u.getInventoryManager().getEquipped().getItem(kinoko.world.item.BodyPart.GLOVES.getValue());
    assertEquals(0,weapon.getEquipData().getRuc());
    assertEquals(0,gloves.getEquipData().getRuc());
    ZakumCrewPreparation.equip(u,role);
    assertSame(weapon,u.getInventoryManager().getEquipped().getItem(kinoko.world.item.BodyPart.WEAPON.getValue()));
    assertSame(gloves,u.getInventoryManager().getEquipped().getItem(kinoko.world.item.BodyPart.GLOVES.getValue()));
    assertEquals(budget,u.getSkillManager().getSkillRecords().stream().mapToInt(s->s.getSkillLevel()).sum()+u.getCharacterStat().getSp().getNonExtendSp());
    assertEquals(1000,u.getInventoryManager().getItemCount(KpqCrewPreparation.GINGER_ALE));
    for(var gear:u.getInventoryManager().getEquipped().getItems().values())assertTrue(ItemProvider.getItemInfo(gear.getItemId()).orElseThrow().getReqLevel()<=120);
   }
   for(int id=8800003;id<=8800010;id++){
    var mob=new Mob(MobProvider.getMobTemplate(id).orElseThrow(),null,-10,-217,0);f.getMobPool().addMob(mob);
    boolean reachable=false;
    for(var m:members){
     var u=m.user();var graph=KpqRun.navigation(u);
     var torso=CrewEncounters.bounds(new Mob(MobProvider.getMobTemplate(8800000).orElseThrow(),null,-10,-217,0));
     var arm=CrewEncounters.bounds(mob);
     boolean leftArm=arm.getCenterX()<mob.getX();
     assertEquals(id%2==1,leftArm,"Arm flank must match native WZ");
     for(var p:graph.points()){
      if((p.x()<mob.getX())!=leftArm)
       assertFalse(CrewActions.raidReach(u,mob,m.role(),p.x(),p.y()),"Never shoot through the body at "+id);
     }
     for(var p:graph.points())if(p.motion()==CrewNavigation.Motion.WALK && ZakumRoute.clear(torso,p.x()) && CrewActions.raidReach(u,mob,m.role(),p.x(),p.y())){
      reachable=true;u.setX(p.x());u.setY(p.y());u.setFoothold(p.foothold());int before=mob.getHp(),mp=u.getMp();
      assertTrue(CrewActions.raidAttack(u,mob,m.role()));assertTrue(mob.hasCrewCombatController());assertTrue(mob.getHp()<before,"Native attack should damage arm "+id);assertTrue(u.getMp()<mp);break;
     }
    }
    assertTrue(reachable,"At least one crew class must reach native arm "+id);
    f.getMobPool().removeMob(mob,MobLeaveType.ETC);
   }
   var body=new Mob(MobProvider.getMobTemplate(8800000).orElseThrow(),null,-10,-217,0);
   var danger=CrewEncounters.bounds(body);
   for(var member:members){
    assertFalse(CrewActions.raidReach(member.user(),body,member.role(),danger.getCenterX(),danger.getBottom()));
    var graph=KpqRun.navigation(member.user());
    assertTrue(graph.points().stream().anyMatch(p->p.motion()==CrewNavigation.Motion.WALK && CrewActions.raidReach(member.user(),body,member.role(),p.x(),p.y())));
   }
   var bishop=members.get(1).user();
   var hero=members.getFirst().user();
   var archer=members.get(2).user();
   var floor=f.getPortalByName("sp").orElseThrow();
   for(var member:members){
    member.user().setX(floor.getX());member.user().setY(floor.getY());
    member.user().setHp(member.user().getMaxHp());member.user().setMp(member.user().getMaxMp());
   }
   var bowBag=archer.getInventoryManager();
   assertTrue(bowBag.getItemCount(KpqCrewPreparation.BOW_ARROW)<10000,"Arm attacks consumed arrows");
   assertTrue(bowBag.removeItem(KpqCrewPreparation.BOW_ARROW,801).isPresent());
   ZakumCrewPreparation.restock(archer);
   assertEquals(10000,bowBag.getItemCount(KpqCrewPreparation.BOW_ARROW));
   for(var stack:bowBag.getConsumeInventory().getItems().values()){
    assertTrue(stack.getQuantity()<=ItemProvider.getItemInfo(stack.getItemId()).orElseThrow().getSlotMax());
   }
   int doom=kinoko.world.job.explorer.Magician.DOOM;
   var doomInfo=SkillProvider.getSkillInfoById(doom).orElseThrow();
   int rock=doomInfo.getValue(kinoko.provider.skill.SkillStat.itemCon,1);
   assertTrue(rock>0,"Fixture must use a native skill item cost");
   KpqCrewPreparation.learn(bishop.getCharacterData(),doom,1);
   CrewSupplies.provisionLearnedSkills(bishop,200);
   assertEquals(200,bishop.getInventoryManager().getItemCount(rock),
           "Non-buff learned skills must get their native consumable");
   var run=new ZakumRun(hero,members);
   var wall=Instant.now();
   int potions=hero.getInventoryManager().getItemCount(KpqCrewPreparation.GINGER_ALE);
   hero.setHp(1);hero.setMp(1);
   run.updateAt(1000,wall);
   assertTrue(hero.getHp()>1);
   assertEquals(potions-1,hero.getInventoryManager().getItemCount(KpqCrewPreparation.GINGER_ALE));
   var seal=kinoko.world.user.stat.CharacterTemporaryStat.Seal;
   var sharp=kinoko.world.user.stat.CharacterTemporaryStat.SharpEyes;
   hero.setTemporaryStat(seal,kinoko.world.user.stat.TemporaryStatOption.of(1,1,30000));
   int cures=hero.getInventoryManager().getItemCount(LpqCrewPreparation.ALL_CURE);
   run.updateAt(2000,wall);
   run.updateAt(4999,wall);
   assertTrue(hero.getSecondaryStat().hasOption(seal));
   assertEquals(cures,hero.getInventoryManager().getItemCount(LpqCrewPreparation.ALL_CURE));
   run.updateAt(5000,wall);
   assertFalse(hero.getSecondaryStat().hasOption(seal));
   assertEquals(cures-1,hero.getInventoryManager().getItemCount(LpqCrewPreparation.ALL_CURE));
   assertTrue(hero.getSecondaryStat().hasOption(sharp),"Raid tick should deliver Sharp Eyes to a teammate");
   hero.setHp(0);
   run.updateAt(6500,wall);
   assertEquals(hero.getMaxHp(),hero.getHp(),"Raid tick should use native Bishop Resurrection");
   run.updateAt(7500,wall);
   assertNotEquals(CrewLifePose.DEAD_STANCE,hero.getMoveAction() & ~1);
   hero.setHp(0);
   run.updateAt(8500,wall);
   assertEquals(0,hero.getHp(),"Native cooldown blocks a second resurrection");
  }finally{for(var m:members)CrewMotion.cancel(m.user());storage.clear();for(var ch:channels)ch.finishAndReleaseAll();}
 }
}
