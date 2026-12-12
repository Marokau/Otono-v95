package kinoko.bot;
import kinoko.provider.*;
import kinoko.server.node.*;
import kinoko.world.field.Field;
import kinoko.world.field.mob.Mob;
import kinoko.world.item.BodyPart;
import kinoko.world.job.explorer.*;
import kinoko.world.user.*;
import kinoko.world.user.stat.CharacterTemporaryStat;
import java.time.Instant;
import java.util.*;
class MagatiaFoundationTest {
 static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
 @org.junit.jupiter.api.Test void legalBuildsBuffTheLeaderAndShootForAnExtendedFight() throws Exception {
  org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.isRegularFile(java.nio.file.Path.of(kinoko.server.ServerConfig.WZ_DIRECTORY,"Map.wz")));
  MapProvider.initialize();NpcProvider.initialize();ItemProvider.initialize();MobProvider.initialize();
  ReactorProvider.initialize();RewardProvider.initialize();SkillProvider.initialize();EtcProvider.initialize();StringProvider.initialize();
  var field=new Field(null,MapProvider.getMapInfo(926100001).orElseThrow());
  var channels=new ArrayList<CrewChannel>();
  var node=new ChannelServerNode(0,0);
  var central=ChannelServerNode.class.getDeclaredField("centralClientFuture");central.setAccessible(true);
  var sentinel=new CrewChannel(null);channels.add(sentinel);
  central.set(node,new io.netty.channel.DefaultChannelPromise(sentinel));
  var players=new ArrayList<User>();
  try{
   int i=0;
   int[] required={Warrior.BRANDISH,Thief.LUCKY_SEVEN,Magician.SHINING_RAY};
   for(var role:MagatiaCrewPreparation.Member.values()){
    var bot=fixture(node,channels,field,801+i,"MPqF"+role.label+"1",role,true);
    players.add(bot);
    MagatiaCrewPreparation.equip(bot,role);
    int skill=required[i++];
    var weapon=bot.getInventoryManager().getEquipped().getItem(BodyPart.WEAPON.getValue());
    System.out.printf("%s L%d job=%d weapon=%d attack=%d:%d AP=%d SP=%d%n",role,bot.getLevel(),bot.getJob(),weapon.getItemId(),skill,bot.getSkillLevel(skill),bot.getCharacterStat().getAp(),bot.getCharacterStat().getSp().getNonExtendSp());
    check(bot.getSkillLevel(skill)>0,"missing core attack "+role);
    check(bot.getHp()==bot.getMaxHp(),"actor not healed: "+role);
    check(bot.getInventoryManager().getItemCount(KpqCrewPreparation.GINGER_ALE)==2000,"Ginger Ale reserve");
    check(bot.getInventoryManager().getItemCount(LpqCrewPreparation.ALL_CURE)==2000,"All Cure reserve");
    check(bot.getInventoryManager().getConsumeInventory().getItems().values().stream().allMatch(item->
            item.getQuantity()<=ItemProvider.getItemInfo(item.getItemId()).orElseThrow().getSlotMax()),"items exceed native stack limits");
    var cs=bot.getCharacterStat();
    System.out.println("  "+bot.getSkillManager().getSkillRecords().stream().map(s->s.getSkillId()+":"+s.getSkillLevel()).toList());
    var record=bot.getSkillManager().getSkillRecords().stream().mapToInt(s->s.getSkillLevel()).sum();
    int earned=3*(71-role.initial.advanceLevel)+3;
    check(record+cs.getSp().getNonExtendSp()==earned,"SP not conserved "+role+" earned "+earned+" spent "+record+" free "+cs.getSp().getNonExtendSp());
    var third=bot.getSkillManager().getSkillRecords().stream().filter(s->kinoko.world.skill.SkillConstants.getSkillRoot(s.getSkillId())==role.third.getJobId()).mapToInt(s->s.getSkillLevel()).sum();
    check(third<=4,"overfunded third-job skills "+role);
    int ap=cs.getAp(),sp=cs.getSp().getNonExtendSp();
    MagatiaCrewPreparation.equip(bot,role);
    check(ap==cs.getAp()&&sp==cs.getSp().getNonExtendSp(),"re-entry altered AP/SP "+role);
   }
   for(var type:List.of(kinoko.world.item.WeaponType.BOW,kinoko.world.item.WeaponType.CROSSBOW)) {
    var archer=fixture(node,channels,field,880+type.getValue(),"SupplyFixture",MagatiaCrewPreparation.Member.SWORD,true);
    players.add(archer);
    int ammo=CrewSupplies.projectileFor(type);
    int weaponId=type==kinoko.world.item.WeaponType.BOW?1452002:1462001;
    check(kinoko.world.item.ItemConstants.isCorrectBulletItem(weaponId,ammo),"wrong arrow type");
    archer.getInventoryManager().getEquipped().putItem(BodyPart.WEAPON.getValue(),
            ItemProvider.getItemInfo(weaponId).orElseThrow().createItem(archer.getNextItemSn()));
    CrewSupplies.provision(archer);
    check(archer.getInventoryManager().getItemCount(ammo)==3000,"archer reserve");
    check(archer.getInventoryManager().getConsumeInventory().getItems().size()>3,"expected ordinary supply stacks");
   }
   var thief=players.get(1);
   var priest=players.get(2);
   check(thief.getSkillLevel(Thief.HASTE_NL)==20,"Haste too low for Stage 4");
   check(thief.getSkillLevel(Thief.CRITICAL_THROW)==30,"Critical Throw missing");
   check(priest.getSkillLevel(Magician.TELEPORT_BISH)==20,"Teleport too low for Stage 4");
   var human=fixture(node,channels,field,920,"MainTester",MagatiaCrewPreparation.Member.SWORD,false);
   players.add(human);
   var support=new CrewSupport(thief);
   var haste=support.tick(10,Instant.now(),id->id==Thief.HASTE_NL);
   check(haste.skillId()==Thief.HASTE_NL && human.getSecondaryStat().hasOption(CharacterTemporaryStat.Speed),"shared Haste did not reach player");
   var booster=support.tick(1000,Instant.now(),id->id==Thief.CLAW_BOOSTER);
   check(booster.skillId()==Thief.CLAW_BOOSTER,"shared Booster did not cast");
   check(!support.tick(2500,Instant.now(),id->id==Thief.CLAW_BOOSTER).cast(),"active Booster recast");
   var foe=new Mob(MobProvider.getMobTemplate(9300145).orElseThrow(),null,thief.getX()+60,thief.getY(),thief.getFoothold());
   field.getMobPool().addMob(foe);
   int hp=foe.getHp();
   check(new CrewClawCombat(thief).tick(10000,foe,List.of())==CrewClawCombat.Result.SHOT,"no shared Hermit shot");
   check(foe.getHp()<hp,"no damage dealt");
   var stage3=new Field(null,MapProvider.getMapInfo(926100100).orElseThrow());
   try{
    thief.setField(stage3);
    var floor=stage3.getFootholdBelow(-435,0).orElseThrow();
    thief.setX(-435);thief.setY(floor.getYFromX(-435));thief.setFoothold(floor.getSn());
    var claw=new CrewClawCombat(thief);
    var template=MobProvider.getMobTemplate(9300147).orElseThrow();
    for(int n=0;n<60;n++) {
     thief.setMp(thief.getMaxMp()); // This check isolates attack and ammunition, not potion timing.
     var mob=new Mob(template,null,thief.getX()+45,thief.getY(),thief.getFoothold());
     stage3.getMobPool().addMob(mob);
     int before=mob.getHp();
     check(claw.tick(1000L*n,mob,List.of())==CrewClawCombat.Result.SHOT,"sustained attack stopped at "+n);
     check(mob.getHp()<before,"Stage 3 hit did not damage at "+n);
     mob.setHp(0);
    }
    check(thief.getInventoryManager().getItemCount(CrewSupplies.ILBI)>0,"ran out of stars");
    // A Hermit with a valid target and full MP really does stop firing when the last stack runs dry.
    var stacks=thief.getInventoryManager().getConsumeInventory().getItems().values().stream()
            .filter(item->item.getItemId()==CrewSupplies.ILBI).toList();
    check(stacks.size()>1,"expected multiple legal stacks");
    check(thief.getInventoryManager().getItemCount(CrewSupplies.ILBI)
            < CrewSupplies.STAR_RESERVE,"native attacks did not spend stars");
    for(var stack:stacks)stack.setQuantity((short)0);
    var mob=new Mob(template,null,thief.getX()+45,thief.getY(),thief.getFoothold());
    stage3.getMobPool().addMob(mob);
    thief.setMp(thief.getMaxMp());
    int before=mob.getHp();
    check(claw.tick(61000,mob,List.of())==CrewClawCombat.Result.IDLE && mob.getHp()==before,
            "out-of-ammo Hermit should not throw");
    // Exercise ordinary preparation again in the lobby, not during the quest.
    thief.setField(field);
    MagatiaCrewPreparation.equip(thief,MagatiaCrewPreparation.Member.THIEF);
    var reloaded=thief.getInventoryManager().getConsumeInventory().getItems().values().stream()
            .filter(item->item.getItemId()==CrewSupplies.ILBI).toList();
    check(reloaded.equals(stacks),"repeated preparation consumed new slots instead of filling empty stacks");
    check(thief.getInventoryManager().getItemCount(CrewSupplies.ILBI)
            == CrewSupplies.STAR_RESERVE,"re-entry did not restore the reserve");
    thief.setField(stage3);
    check(claw.tick(62000,mob,List.of())==CrewClawCombat.Result.SHOT && mob.getHp()<before,
            "Hermit did not resume shooting with supplies restored");
   }finally{stage3.getFieldEventFuture().cancel(true);}
   System.out.println("PASS: builds, shared Haste and Booster, native claw damage and 60 Stage 3 attacks.");
  }finally{
   for(var u:players)CrewMotion.cancel(u);
   field.getFieldEventFuture().cancel(true);
   for(var c:channels)c.finishAndReleaseAll();
  }
 }
 static User fixture(ChannelServerNode node,List<CrewChannel> channels,Field field,int id,String name,MagatiaCrewPreparation.Member role,boolean bot) {
  var channel=new CrewChannel(null);channels.add(channel);
  var client=new Client(node,channel,bot);client.setAccount(new Account(id,"fixture"+id));
  var data=bot?MagatiaCrewPreparation.createFoundation(id,id,name,role,field.getFieldId()):MagatiaCrewPreparation.create(id,id,name,role,field.getFieldId());
  var user=new User(client,data);client.setUser(user);user.setField(field);user.setPartyInfo(new PartyInfo(35,id==920?1:id-799,id==920));
  int x=-985;var floor=field.getFootholdBelow(x,100).orElseThrow();
  user.setX(x);user.setY(floor.getYFromX(x));user.setFoothold(floor.getSn());
  user.updatePassiveSkillData();user.validateStat();field.getUserPool().addUser(user);
  return user;
 }
}
