package kinoko.script.party;

import kinoko.bot.TowerCrewService;
import kinoko.packet.field.*;
import kinoko.packet.world.*;
import kinoko.provider.*;
import kinoko.provider.map.PortalInfo;
import kinoko.provider.reactor.ReactorEvent;
import kinoko.script.common.*;
import kinoko.server.field.*;
import kinoko.server.node.ServerExecutor;
import kinoko.util.Tuple;
import kinoko.util.Util;
import kinoko.world.field.Field;
import kinoko.world.field.drop.*;
import kinoko.world.field.mob.*;
import kinoko.world.field.reactor.Reactor;
import kinoko.world.item.ItemVariationOption;
import kinoko.world.quest.*;
import kinoko.world.user.User;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/** Native v95 four-room OPQ. Later guide differences are recorded in docs/OPQ. */
public final class OrbisPQ extends ScriptHandler {
 public static final int LOBBY=200080101,ENTRANCE=920010000,CENTER=920010100,WALKWAY=920010200,STORAGE=920010300,MUSIC=920010400,ASCENT=920010700,GARDEN=920010800,EXIT=920011200,SUCCESS=920011300;
 public static final int CLOUD=4001063,FRAGMENT=4001050,SEED=4001053,STRANGER_SEED=4001054,GRASS=4001055,FEATHER=4001158,WRISTBAND=1082232,RECORD=1203,MIN_LEVEL=50,TIME_LIMIT=3600,CLEAR_EXP=100;
 public static final List<Integer> MAPS=java.util.stream.Stream.concat(java.util.stream.Stream.of(ENTRANCE,CENTER,WALKWAY,STORAGE,MUSIC,ASCENT,GARDEN,SUCCESS), OrbisPQOptional.MAPS.stream()).toList();
 // Native active room portals are 1,2,3,6. Slots 4/5 belong to absent sealed/lounge doors.
 public static final Map<Integer,Integer> ROOM_PIECES=Map.of(WALKWAY,4001044,STORAGE,4001045,MUSIC,4001046,ASCENT,4001049);
 public static final List<Integer> RESTRICTED=java.util.stream.IntStream.concat(java.util.stream.IntStream.rangeClosed(4001044,4001063),java.util.stream.IntStream.of(4001074)).boxed().toList();
 public record Travel(int field,String portal,boolean party,boolean allowed,String message){static Travel deny(String message){return new Travel(0,"",false,false,message);}}
 public static Optional<Instance> instance(User user){return user.getField().getFieldStorage() instanceof InstanceFieldStorage storage&&flag(storage.getInstance(),"opq")?Optional.of(storage.getInstance()):Optional.empty();}
 static String value(Instance i,String key){return i.getVariable(key).orElse("");}
 static int number(Instance i,String key){String s=value(i,key);return s.matches("\\d+")?Integer.parseInt(s):0;}
 static boolean flag(Instance i,String key){return value(i,key).equals("1");}
 static boolean participant(Instance i,User user){return user.getHp()>0&&user.getPartyId()==number(i,"party_id")&&Arrays.asList(value(i,"roster").split(",")).contains(String.valueOf(user.getCharacterId()));}
 static List<User> members(Instance i){return i.getUsers().stream().filter(u->participant(i,u)).toList();}
 static void notice(Instance i,String text){for(User u:members(i))kinoko.bot.CrewActions.progress(u, "OPQ: "+text);}
 static ScriptManager script(User u){return script(u,u.getField());}
 static ScriptManager script(User u,Field f){return new ScriptManagerImpl(u,f,u,"party3_play",2013001);}
 static void setState(Reactor r,int state){r.setState(state);r.getField().broadcastPacket(FieldPacket.reactorChangeState(r,0,0,0));}
 static Field field(Instance i,int id){return i.getFieldStorage().getFieldById(id).orElseThrow();}
 static void clear(Instance i,int id){String key="clear_"+id;if(flag(i,key))return;i.setVariable(key,"1");var f=field(i,id);f.broadcastPacket(FieldEffectPacket.screen("quest/party/clear"));f.broadcastPacket(FieldEffectPacket.sound("Party1/Clear"));notice(i,roomClearNotice(id));}
 static String roomClearNotice(int id){
  if(id==ENTRANCE)return "<Entrance> is clear. Chamberlain Eak has appeared. Speak to him, then enter the tower above.";
  String room=switch(id){case WALKWAY->"Walkway";case ASCENT->"On the Way Up";case MUSIC->"Lobby";case STORAGE->"Storage";default->throw new IllegalArgumentException("No room clear notice for "+id);};
  return "<"+room+"> is clear. Speak to Chamberlain Eak for its statue piece.";}
 static final int PAPA_PIXIE=9300039;
 public static boolean isBossLab(Field f){
  return f.getFieldId()==GARDEN && f.getFieldStorage() instanceof InstanceFieldStorage s && flag(s.getInstance(),"opq_pixie_lab");
 }
 public static boolean isBossLabWaiting(Field f){
  return isBossLab(f) && !flag(((InstanceFieldStorage)f.getFieldStorage()).getInstance(),"opq_pixie_lab_go");
 }
 static void prepareBossLab(Instance i){
  var garden=field(i,GARDEN);
  garden.setMobSpawn(false);
  var mobs=new ArrayList<Mob>();garden.getMobPool().forEach(mobs::add);
  for(var mob:mobs)garden.getMobPool().removeMob(mob,MobLeaveType.ETC);
  i.setVariable("opq_pixie_lab","1");
  i.setVariable("boss_spawned","1");
  spawn(garden,PAPA_PIXIE,-198,516);
 }
 public static void bossLab(User leader,String operation){
  if(leader.isAutomated()||!"RaidFixture".equalsIgnoreCase(leader.getCharacterName()))return;
  var active=instance(leader);
  if(active.isEmpty()||!leader.isPartyBoss()||leader.hasDialog()){
   leader.write(MessagePacket.system("Enter OPQ with your bot crew and close dialogue first."));return;
  }
  var i=active.get();
  var party=i.getUsers().stream().filter(u->u.getPartyId()==leader.getPartyId()).toList();
  if(!party.contains(leader)||party.stream().anyMatch(u->u!=leader&&!u.isAutomated())){
   leader.write(MessagePacket.system("Use only your private OPQ bot crew."));return;
  }
  if(isBossLab(leader.getField())){
   if(operation.equalsIgnoreCase("go")){
    i.setVariable("opq_pixie_lab_go","1");
    leader.write(MessagePacket.system("Papa Pixie lab: bot attacks enabled."));return;
   }
   if(operation.equalsIgnoreCase("stop")){
    var exit=i.getChannelServerNode().getFieldById(EXIT).orElseThrow();
    var point=exit.getRandomStartPoint().orElseThrow();
    i.setVariable("failed","1");
    for(User u:List.copyOf(i.getUsers()))u.warp(exit,point,false,false);
    i.getChannelServerNode().removeInstance(i);return;
   }
  }
  if(!operation.equalsIgnoreCase("start")){
   leader.write(MessagePacket.system("Use @opqbosslab start, go, or stop."));return;
  }
  if(leader.getFieldId()!=ENTRANCE||party.size()<3||party.stream().anyMatch(u->!participant(i,u)||u.getField()!=leader.getField())||flag(i,"failed")||flag(i,"opq_pixie_lab")){
   leader.write(MessagePacket.system("Start the lab in a fresh OPQ Entrance with your full living crew."));return;
  }
  var garden=field(i,GARDEN);var portal=garden.getPortalByName("sp").orElseThrow();
  prepareBossLab(i);
  for(User u:party)u.warp(garden,portal.getX(),landingY(garden,portal),portal.getPortalId(),false,false);
  leader.write(MessagePacket.system("Papa Pixie lab: bots are holding. Use @opqbosslab go to enable attacks or stop to exit. No rewards."));
 }
 @Script("party3_enter") public static void enter(ScriptManager sm){
  if(sm.getFieldId()!=LOBBY){if(instance(sm.getUser()).isPresent()&&sm.askYesNo("Would you like to leave the Tower of Goddess?"))sm.warp(EXIT);return;}
  int option;
  while(true){
   option=sm.askMenu("#eRemnants of the Goddess#n\r\nHelp Chamberlain Eak rescue Minerva.\r\n",Map.of(0,"Enter the party quest",1,"Tell me about the quest",2,"Exchange 40 Feathers of Goddess for a wristband",3,"\r\n#eBotPQ Menu#n"));
   if(option!=3)break;
   int action=sm.askMenu("Dedicated OPQ crew\r\nThe crew gathers clouds, solves the four rooms, offers statue pieces and handles garden planting and combat. You lead room travel and start the garden.\r\n",Map.of(0,"Assemble my crew",1,"Dismiss my crew",2,"Back"));
   if(action==0)sm.sayOk(TowerCrewService.ORBIS.assemble(sm.getUser()));
   else if(action==1){TowerCrewService.ORBIS.dismiss(sm.getUser());sm.sayOk("Your OPQ crew has been dismissed.");}
   else if(action==2)continue;
   return;
  }
  if(option==1){sm.sayOk("Bring 3-6 party members, level 50 or higher. You have 60 minutes. Gather cloud pieces, restore the missing statue parts from the four accessible rooms, defeat Papa Pixie and grow the Grass of Life to rescue Minerva. A party covering Warrior, Magician, Bowman, Thief and Pirate receives Wonky's 30-minute blessing. Physical progression items are protected until the run ends. The leader registers and starts the garden when everyone is ready.");return;}
  if(option==2){exchange(sm);return;}
  User leader=sm.getUser();var party=sm.getField().getUserPool().getPartyMembers(leader.getPartyId());
  if(!leader.isPartyBoss()||party.size()<3||party.size()>6||!sm.checkParty(3,u->u.getHp()>0&&u.getLevel()>=MIN_LEVEL&&u.getLevel()<=200)){sm.sayOk("Ask the leader of a party of 3-6 living level-50-200 members to register here.");return;}
  TowerCrewService.ORBIS.prepareEntry(leader);
  for(User u:party)for(int id:RESTRICTED)new ScriptManagerImpl(u,sm.getField(),u,"party3_enter",2013000).removeItem(id);
  sm.partyWarpInstance(MAPS,"st00",EXIT,TIME_LIMIT,Map.of("opq","1","party_id",String.valueOf(leader.getPartyId()),"roster",party.stream().map(u->String.valueOf(u.getCharacterId())).collect(Collectors.joining(",")),"started",String.valueOf(Instant.now().getEpochSecond()),"storage_piece_at",String.valueOf(java.util.concurrent.ThreadLocalRandom.current().nextInt(1,STORAGE_ROUTE.size()+1))));
  initialize(instance(leader).orElseThrow(),LocalDate.now().getDayOfWeek());
  blessParty(instance(leader).orElseThrow(),party);
 }
 static void blessParty(Instance instance,List<User> party){
  if(number(instance,"wonky_blessing")!=0)return;
  var families=party.stream().map(u->kinoko.world.job.JobConstants.getJobCategory(u.getJob())).collect(Collectors.toSet());
  if(!families.containsAll(Set.of(1,2,3,4,5)))return;
  int item=Util.getRandom(2022090,2022093);
  instance.setVariable("wonky_blessing",String.valueOf(item));
  var effect=ItemProvider.getItemInfo(item).orElseThrow();
  for(User member:party)member.setConsumeItemEffect(effect);
  notice(instance,"Wonky has blessed your party for bringing all five job families.");
 }
 public static int recordFor(DayOfWeek day){return 4001056+day.getValue()%7;}
 public static void initialize(Instance i,DayOfWeek day){
  i.setRestrictedItems(RESTRICTED);i.setVariable("ready_after",String.valueOf(Instant.now().plusSeconds(5).getEpochSecond()));i.setVariable("record_item",String.valueOf(recordFor(day)));i.setVariable("record_day",day.toString());
  for(int id:MAPS){var f=field(i,id);f.setMobSpawn(false);
   // Quest objectives need every native spawn; ambient capacity rounding otherwise leaves 29/30 Pixies.
   var initial=new ArrayList<Mob>();f.getMobPool().forEach(initial::add);for(Mob mob:initial)f.getMobPool().removeMob(mob,MobLeaveType.ETC);
   for(var life:f.getMapInfo().getLifeInfos()){
    if(life.getLifeType()!=kinoko.provider.map.LifeType.MOB)continue;
    // A returning v95 client crashed on this Center Tower mob's spawn packet.
    if(id==CENTER&&life.getTemplateId()==9300050)continue;
    int spawnY=life.getY(),spawnFoothold=life.getFh();
    if(OrbisPQOptional.JAILS.contains(id)){
     var floor=f.getFootholdBelow(life.getX(),life.getY()-5);
     if(floor.isPresent()){spawnY=floor.get().getYFromX(life.getX());spawnFoothold=floor.get().getSn();}
    }
    f.getMobPool().addMob(new Mob(MobProvider.getMobTemplate(life.getTemplateId()).orElseThrow(),null,life.getX(),spawnY,spawnFoothold));
   }
  }
  // Native treasure chests start hidden at state zero and become hittable at state one.
  for(int jail:OrbisPQOptional.JAILS)field(i,jail+2).getReactorPool().getByTemplateId(2002018).ifPresent(r->setState(r,1));
  // Native v95 has no sealed-room/lounge entrance. Those two scars are already installed for this four-room route.
  var center=field(i,CENTER);for(int id:new int[]{2008002,2008004})center.getReactorPool().getByTemplateId(id).ifPresent(r->setState(r,1));center.getReactorPool().getByTemplateId(2006001).ifPresent(r->setState(r,2));
  var discs=new ArrayList<Integer>();for(int id=4001056;id<=4001062;id++)discs.add(id);Collections.shuffle(discs);int n=0;for(var info:field(i,MUSIC).getMapInfo().getReactorInfos())if(info.getTemplateId()>=2002004&&info.getTemplateId()<=2002010)i.setVariable("record_box_"+info.getTemplateId(),String.valueOf(discs.get(n++)));
  StringBuilder ascent=new StringBuilder();for(int row=0;row<8;row++)ascent.append(Util.getRandom(1,4));i.setVariable("ascent",ascent.toString());i.setVariable("levers",String.valueOf(Util.getRandom(1,7)));
  i.setMobDefeatedHandler(m->onDeath(i,m));i.setUpdateHandler(OrbisPQ::update);
 }
 @Script("party3_play") public static void play(ScriptManager sm){
  if(sm.getFieldId()==EXIT){sm.warp(LOBBY,"sp");return;}
  var result=instance(sm.getUser());if(result.isEmpty())return;var i=result.get();if(!participant(i,sm.getUser()))return;
  switch(sm.getFieldId()){
   case ENTRANCE->{if(flag(i,"entrance_clear")){String introduced="eak_intro_"+sm.getUser().getCharacterId();
    String prompt="Shall I take you up to the tower entrance?";
    if(!flag(i,introduced)){
     prompt="Please save Minerva! Papa Pixie, the terror of our tower, sealed her away and scattered the pieces of her statue. We need to recover them all.\r\n\r\nOh, pardon me. I am Chamberlain Eak, Minerva's royal servant. Are you ready to enter the tower?";
    }
    if(sm.askYesNo(prompt)){
     i.setVariable(introduced,"1");
     sm.warp(ENTRANCE,"st00");
    }}else sm.sayOk("Break the clouds and drop 20 Cloud Pieces beside the cloud figure below. Pieces gathered: "+number(i,"clouds")+"/20.");}
   case CENTER->{
    if(flag(i,"restored")){sm.sayOk("Minerva has been restored. Speak to her to receive your reward and leave.");return;}
    if(flag(i,"boss_dead")){sm.sayOk("Plant Papa Pixie's Even Stranger Seed in the special pot and harvest the Grass of Life. Drop the grass at Minerva's statue's body to revive her.");return;}
    if(!flag(i,"assembled")){sm.sayOk("Bring the four missing parts from the Walkway, Storage, Lobby and On the Way Up. Drop each at its matching spot on the statue. The sealed and lounge sections are already in place. Installed missing pieces: "+number(i,"pieces")+"/4.");return;}
    if(!sm.getUser().isPartyBoss()){sm.sayOk("The statue is assembled. Ask your leader to gather everyone here and start the garden.");return;}
    if(members(i).stream().anyMatch(u->u.getField()!=sm.getField())){sm.sayOk("Please wait until everyone is here before starting the garden.");return;}
    if(sm.askYesNo("The statue is assembled. Is your party ready to enter the garden and confront Papa Pixie?")){
     i.setVariable("garden_started","1");sm.partyWarp(GARDEN,"sp");
    }
   }
   case OrbisPQOptional.HUB->sm.sayOk("The three jails lead to treasure rooms. Use the switches near the bottom of each jail to activate its traps. Clear the Luinels before entering the treasure room, then return here to continue restoring Minerva.");
   case MUSIC->{if(flag(i,"music_correct")){clear(i,MUSIC);awardPiece(sm,i,MUSIC);}else sm.sayOk("The Goddess wants today's record: #b#t"+number(i,"record_item")+"##k ("+value(i,"record_day")+"). Find it in a box above, then drop it beside the record player.");}
   case STORAGE->{if(storageSolved(i)){clear(i,STORAGE);awardPiece(sm,i,STORAGE);}else sm.sayOk("Follow the Cellions through Storage until you find the statue piece. Each defeated Cellion reveals the next one. Defeated: "+number(i,"cellions")+".");}
   case WALKWAY->{if(number(i,"fragments")>=30){clear(i,WALKWAY);awardPiece(sm,i,WALKWAY);}else sm.sayOk("Defeat the Pixies and collect 30 small pieces. Their ghost forms do not provide pieces. Collected: "+number(i,"fragments")+"/30. Use the doorways to reach the platforms.");}
   case ASCENT->{if(flag(i,"ascent_clear")){clear(i,ASCENT);awardPiece(sm,i,ASCENT);}else sm.sayOk("Use the platforms to reach the top. There is a checkpoint after every four rows. At the top, try the three levers in different combinations. Return here for the statue piece when the stage clears.");}
   case GARDEN->sm.sayOk(flag(i,"boss_dead")?"Papa Pixie is defeated. Plant his Even Stranger Seed in the special pot, strike the grown plant to collect Grass of Life, then return to Minerva's statue.":"Collect Strange Seeds from Nependeaths and drop them into the pots. Find the Royal Nependeath; defeating it will summon Papa Pixie. Prepare potions and All Cures.");
  }
 }
 static void awardPiece(ScriptManager sm,Instance i,int room){
  int item=ROOM_PIECES.get(room);String key="awarded_"+item;if(flag(i,key)){sm.sayOk("This room's statue piece has already been collected. Take it back to the matching spot on Minerva's statue.");return;}
  if(!sm.canAddItem(item,1)||!sm.addItem(item,1)){sm.sayOk("Make room in your ETC inventory and speak to me again. The piece is still waiting for you.");return;}i.setVariable(key,"1");sm.sayOk("Here is #b#t"+item+"##k. Return to the center tower and place it on Minerva's statue.");
 }
 // Hidden Street order, mapped to v95 reactors. Platform #15 has a foothold but no reactor.
 private static final List<Integer> STORAGE_ROUTE=List.of(2001002,2001011,2001010,2001014,2001012,2001007,2001013,2001003,2001006,2001015,2001009,2001005,2001008,2001004,0);
 private static int storagePieceAt(Instance i){
  int picked=number(i,"storage_piece_at");
  return picked>=1&&picked<=STORAGE_ROUTE.size()?picked:5;
 }
 public static boolean storageSolved(Instance i){return number(i,"cellions")>=storagePieceAt(i);}
 static void onDeath(Instance i,Mob mob){
  if(mob.getField().getFieldId()==STORAGE&&mob.getTemplateId()==9300040){
   int defeated=number(i,"cellions")+1;i.setVariable("cellions",String.valueOf(defeated));
   if(!storageSolved(i))ServerExecutor.schedule(mob.getField(),()->consumeStorageToken(i,mob,defeated),5,TimeUnit.SECONDS);
  }
  if(mob.getField().getFieldId()==GARDEN&&mob.getTemplateId()==9300049)i.setVariable("royal_dead","1");
  if(mob.getField().getFieldId()==GARDEN&&mob.getTemplateId()==9300039){i.setVariable("boss_dead","1");notice(i,"Papa Pixie is defeated. Plant his Even Stranger Seed and harvest the Grass of Life.");}
 }
 static boolean consumeStorageToken(Instance i,Mob mob,int defeated){
  if(defeated<1||storageSolved(i)||number(i,"cellions")!=defeated||flag(i,"failed")||Instant.now().isAfter(i.getExpireTime())||mob.getHp()>0||mob.getField().getFieldId()!=STORAGE||mob.getTemplateId()!=9300040)return false;
  var field=mob.getField();
  if(i.getFieldStorage().getFieldById(STORAGE).orElse(null)!=field)return false;
  var token=field.getDropPool().getBy(d->d.getSource()==mob && d.getItem()!=null && d.getItem().getItemId()==4001074);
  var trigger=field.getReactorPool().getByTemplateId(STORAGE_ROUTE.get(defeated-1));
  if(token.isEmpty()||trigger.isEmpty()||trigger.get().isLastState())return false;
  User user=members(i).stream().findFirst().orElse(null);if(user==null)return false;
  var event=event(trigger.get(),token.get());if(event.isEmpty())return false;
  if(!field.getDropPool().removeDrop(token.get(),DropLeaveType.TIMEOUT,0,0,0))return false;
  setState(trigger.get(),event.get().getNextState());reactorChanged(user,trigger.get());return true;
 }
 static void drop(Reactor r,User user,int id,int quantity){var item=ItemProvider.getItemInfo(id).orElseThrow().createItem(user.getNextItemSn(),quantity,ItemVariationOption.NORMAL);r.getField().getDropPool().addDrop(Drop.item(DropOwnType.PARTYOWN,r,item,user.getPartyId(),0),DropEnterType.CREATE,r.getX(),r.getY()-20,0);}
 static void spawn(Field f,int id,int x,int y){var floor=f.getFootholdBelow(x,y-5).orElseThrow();f.getMobPool().addMob(new Mob(MobProvider.getMobTemplate(id).orElseThrow(),null,x,floor.getYFromX(x),floor.getSn()));}
 /** Intercepts only reactors owned by an OPQ instance, after native hit/drop state advancement. */
 public static boolean reactorChanged(User user,Reactor r){return reactorChanged(user,r,0);}
 private static boolean reactorChanged(User user,Reactor r,int offeredItem){
  if(!(r.getField().getFieldStorage() instanceof InstanceFieldStorage storage)||!flag(storage.getInstance(),"opq"))return false;var i=storage.getInstance();int id=r.getTemplateId(),map=r.getField().getFieldId();
  if(!participant(i,user)||!i.getUsers().contains(user))return true;
  if(OrbisPQOptional.reactorChanged(i,user,r))return true;
  if(map==MUSIC&&id==2008006){if(r.getState()==number(i,"record_item")-4001055){i.setVariable("music_correct","1");notice(i,"The correct music is playing. Speak to Chamberlain Eak.");}return true;}
  if(map==ASCENT&&id==2008007){int mask=0;for(int n=1;n<=3;n++){final String name=String.valueOf(n);var lever=r.getField().getReactorPool().getBy(v->name.equals(v.getName())).orElseThrow();if(lever.getState()==1)mask|=1<<(n-1);}if(mask==number(i,"levers")&&members(i).stream().anyMatch(u->number(i,"ascent_"+u.getCharacterId())==8)){i.setVariable("ascent_clear","1");clear(i,ASCENT);}return true;}
  if(map==CENTER&&id>=2008000&&id<=2008005){int total=0;for(int type=2008000;type<=2008005;type++)if(r.getField().getReactorPool().getByTemplateId(type).orElseThrow().getState()==1)total++;setState(r.getField().getReactorPool().getByTemplateId(2006001).orElseThrow(),total);i.setVariable("pieces",String.valueOf(Math.max(0,total-2)));
   if(r.getState()==1 && ROOM_PIECES.containsValue(offeredItem) && !flag(i,"opq_install_notice_"+offeredItem)){
    i.setVariable("opq_install_notice_"+offeredItem,"1");
    String name=StringProvider.getItemName(offeredItem);
    if(name==null || name.isBlank()){int room=ROOM_PIECES.entrySet().stream().filter(entry->entry.getValue()==offeredItem).findFirst().orElseThrow().getKey();name=switch(room){case WALKWAY->"Walkway statue piece";case STORAGE->"Storage statue piece";case MUSIC->"Lobby statue piece";default->"On the Way Up statue piece";};}
    notice(i,"Installed "+name+" ("+Math.max(0,total-2)+"/4).");
   }
   if(total==6&&!flag(i,"assembled")){i.setVariable("assembled","1");notice(i,"The statue is assembled. Gather at Eak to enter the Garden.");}
   return true;}
  if(map==CENTER&&id==2006001&&r.getState()==7){if(!flag(i,"boss_dead"))return true;i.setVariable("restored","1");var sm=script(user,r.getField());var boogies=new ArrayList<Mob>();r.getField().getMobPool().forEach(m->{if(m.getTemplateId()==9300050)boogies.add(m);});for(Mob mob:boogies)r.getField().getMobPool().removeMob(mob,MobLeaveType.ETC);sm.spawnNpc(2013002,r.getX(),r.getY(),false,true);notice(i,"Minerva has been revived. Speak to her for completion and your reward.");return true;}
  if(!r.isLastState())return true;
  String key="reactor_"+map+"_"+r.getId();if(flag(i,key))return true;i.setVariable(key,"1");
  if(map==ENTRANCE&&id==2002001)drop(r,user,CLOUD,1);
  else if(map==STORAGE&&id>=2001002&&id<=2001015){
   int defeated=number(i,"cellions");
   if(defeated>0&&!storageSolved(i)&&id==STORAGE_ROUTE.get(defeated-1)){
    int nextId=STORAGE_ROUTE.get(defeated);
    if(nextId==0)spawn(r.getField(),9300040,140,-3116);
    else{
     var next=r.getField().getReactorPool().getByTemplateId(nextId).orElseThrow();
     spawn(r.getField(),9300040,next.getX(),next.getY());
    }
   }
  }
  else if(map==MUSIC&&id>=2002004&&id<=2002010)drop(r,user,number(i,"record_box_"+id),1);
  else if(map==GARDEN&&(id==2001000||id==2001001))spawn(r.getField(),id==2001001?9300049:9300048,r.getX(),r.getY());
  else if(map==GARDEN&&id==2001016&&flag(i,"royal_dead")&&!flag(i,"boss_spawned")){i.setVariable("boss_spawned","1");spawn(r.getField(),9300039,-198,516);}
  else if(map==GARDEN&&id==2002003&&flag(i,"boss_dead")){
   drop(r,user,GRASS,1);i.setVariable("grass_harvested","1");
   notice(i,gardenHint(i));
  }
  return true;
 }
 static Optional<ReactorEvent> event(Reactor r,Drop d){
  if(d.getItem()==null)return Optional.empty();int state=r.getTemplateId()==2006000?20:r.getState();return ReactorProvider.getReactorTemplate(r.getTemplateId()).orElseThrow().getDropEvent(state,d.getItem().getItemId(),d.getX(),d.getY());
 }
 public static boolean handleDrop(Reactor r,Drop d){
  if(!(r.getField().getFieldStorage() instanceof InstanceFieldStorage storage)||!flag(storage.getInstance(),"opq"))return false;
  // Invisible Storage tokens belong to their actual defeated Cellion, wherever it walked.
  // Its death callback selects the matching native trigger and performs the delayed consumption.
  if(r.getField().getFieldId()==STORAGE && d.getSource() instanceof Mob source && source.getTemplateId()==9300040)return true;
  var event=event(r,d);if(event.isEmpty()||!event.get().getRect().translate(r.getX(),r.getY()).isInsideRect(d.getX(),d.getY()))return true;
  ServerExecutor.schedule(r.getField(),()->consumeDrop(r,d),5,TimeUnit.SECONDS);return true;
 }
 /** Same validated transition used after the normal drop-reaction delay and in native integration fixtures. */
 static boolean consumeDrop(Reactor r,Drop d){
  var storage=(InstanceFieldStorage)r.getField().getFieldStorage();var i=storage.getInstance();if(flag(i,"failed")||Instant.now().isAfter(i.getExpireTime())||r.getField().getDropPool().getById(d.getId()).isEmpty())return false;var event=event(r,d);if(event.isEmpty()||!event.get().getRect().translate(r.getX(),r.getY()).isInsideRect(d.getX(),d.getY()))return false;
  User user=d.getSource() instanceof User u&&participant(i,u)&&i.getUsers().contains(u)?u:members(i).stream().findFirst().orElse(null);if(user==null)return false;
  int id=r.getTemplateId(),item=d.getItem().getItemId();
  boolean royalDrop=id==2001016&&d.getSource() instanceof Mob mob&&mob.getTemplateId()==9300049&&flag(i,"royal_dead");
  boolean storageDrop=r.getField().getFieldId()==STORAGE&&id>=2001002&&id<=2001015&&d.getSource() instanceof Mob mob&&mob.getTemplateId()==9300040;
  boolean playerDrop=d.getSource() instanceof User u&&Arrays.asList(value(i,"roster").split(",")).contains(String.valueOf(u.getCharacterId()));
  if(!playerDrop&&!royalDrop&&!storageDrop)return false;
  if(r.getField().getFieldId()==STORAGE&&id>=2001002&&id<=2001015&&!storageDrop)return false;
  if(id==2006000&&flag(i,"entrance_clear")||id==2006001&&!flag(i,"boss_dead")||id==2002003&&!flag(i,"boss_dead")||id==2001016&&(!royalDrop||flag(i,"boss_spawned")))return false;
  int consume=id==2006000?Math.min(d.getItem().getQuantity(),20-number(i,"clouds")):1;if(consume<=0)return false;
  if(!r.getField().getDropPool().removeDrop(d,DropLeaveType.TIMEOUT,0,0,0))return false;
  if(id==2006000){int total=number(i,"clouds")+consume;i.setVariable("clouds",String.valueOf(total));setState(r,total==20?21:total);if(total==20){i.setVariable("entrance_clear","1");r.getField().blowWeather(0,"",0);script(user,r.getField()).spawnNpc(2013001,r.getX(),r.getY(),false,true);clear(i,ENTRANCE);}}
  else{setState(r,event.get().getNextState());reactorChanged(user,r,item);}
  int remainder=d.getItem().getQuantity()-consume;if(remainder>0){var surplus=ItemProvider.getItemInfo(item).orElseThrow().createItem(user.getNextItemSn(),remainder,ItemVariationOption.NORMAL);r.getField().getDropPool().addDrop(Drop.item(DropOwnType.USEROWN,user,surplus,user.getCharacterId()),DropEnterType.CREATE,d.getX(),d.getY()-10,0);}
  return true;
 }
 public static boolean pickUpFragment(User user,Drop d,DropLeaveType leave,int pet){
  var result=instance(user);if(result.isEmpty()||user.getFieldId()!=WALKWAY||d.getItem()==null||d.getItem().getItemId()!=FRAGMENT)return false;
  var i=result.get();if(!participant(i,user)||!d.canPickUp(user))return true;if(!(d.getSource() instanceof Mob m)||m.getTemplateId()<9300045||m.getTemplateId()>9300047)return false;
  if(!user.getField().getDropPool().removeDrop(d,leave,user.getCharacterId(),pet,0))return true;int total=Math.min(30,number(i,"fragments")+d.getItem().getQuantity());i.setVariable("fragments",String.valueOf(total));if(total==30){user.getField().blowWeather(0,"",0);clear(i,WALKWAY);}else user.getField().blowWeather(5120019,"Small pieces collected: "+total+"/30.",5);return true;
 }
 public static Travel resolvePortal(User user,PortalInfo p){
  return resolvePortal(user,p,null,null);
 }
 static Travel resolvePortal(User user,PortalInfo p,Integer requestX,Integer requestY){
  var result=instance(user);if(result.isEmpty())return null;var i=result.get();if(!participant(i,user)||flag(i,"failed"))return Travel.deny("You are not an active member of this run.");
  if(isBossLab(user.getField()))return Travel.deny("Use @opqbosslab stop to leave the test.");
  // A collision transfer can arrive before the movement update for the fall.
  // Only accept that timing difference inside Center Tower's lower drop area.
  boolean jailDrop=user.getFieldId()==CENTER && p.getPortalName().matches("hiden0[0-5]")
    && p.getPortalType()==kinoko.provider.map.PortalType.COLLISION
    && p.getDestinationFieldId()==OrbisPQOptional.HUB
    && requestX!=null && requestY!=null
    && Math.abs(requestX-p.getX())<=100 && Math.abs(requestY-p.getY())<=120
    && Math.abs(user.getX()-p.getX())<=100 && user.getY()>=-85 && user.getY()<=p.getY()+120;
  if(!jailDrop&&(Math.abs(user.getX()-p.getX())>100||Math.abs(user.getY()-p.getY())>120))return Travel.deny("Move beside the portal first.");
  int map=user.getFieldId();String name=p.getPortalName();
  if(map==ENTRANCE&&name.equals("in00"))return flag(i,"entrance_clear")?new Travel(CENTER,"st00",false,true,""):Travel.deny("Help Chamberlain Eak appear first.");
  if(map==CENTER){int room=switch(name){case "in00"->WALKWAY;case "in01"->STORAGE;case "in02"->MUSIC;case "in05"->ASCENT;case "in06"->GARDEN;default->0;};if(room!=0)return room==GARDEN&&!flag(i,"garden_started")?Travel.deny("Restore the missing statue pieces and ask Eak to start the garden."):new Travel(room,room==GARDEN?"sp":"st00",false,true,"");if(name.startsWith("hiden"))return new Travel(OrbisPQOptional.HUB,"st00",false,true,"");}
  var optional=OrbisPQOptional.resolvePortal(user,p);if(optional!=null)return optional;
  if((map==WALKWAY||map==STORAGE||map==MUSIC||map==ASCENT)&&p.getScript()!=null&&p.getScript().equals("party3_roomout"))return new Travel(CENTER,"st00",false,true,"");
  if(map==GARDEN&&name.equals("in00"))return new Travel(CENTER,"st01",false,true,"");
  if(map==ASCENT&&name.matches("rp0[1-8][1-4]")){
   int row=name.charAt(3)-'1',column=name.charAt(4)-'0';String key="ascent_"+user.getCharacterId();int progress=number(i,key);if(progress!=row)return Travel.deny("Complete the preceding rows first.");
   if(value(i,"ascent").charAt(row)-'0'!=column){int reset=row<4?0:4;i.setVariable(key,String.valueOf(reset));return new Travel(ASCENT,reset==0?"r6fail":"pt00",false,true,"");}
   i.setVariable(key,String.valueOf(row+1));if(row==7)return new Travel(ASCENT,"pt01",false,true,"");if(row==3)return new Travel(ASCENT,"pt00",false,true,"");return new Travel(ASCENT,"rp0"+(row+2)+"1",false,true,"");
  }
  if(map==ASCENT&&name.startsWith("np"))return Travel.deny("Follow the platform course to the top.");
  if(p.hasDestinationField()&&p.getDestinationFieldId()==map)return new Travel(map,p.getDestinationPortalName(),false,true,"");
  return Travel.deny("That route is unavailable during this quest.");
 }
 static void announceJailAfterEak(Instance i){
  if(flag(i,"opq_jail_hint"))return;
  i.setVariable("opq_jail_hint","1");
  notice(i,"Bonus: If you want to visit the Room of the Guilty, take the hidden drop below Center Tower before starting the Garden and fighting Papa Pixie.");
 }
 public static boolean handlePortal(User user,PortalInfo portal){return handlePortal(user,portal,null,null);}
 public static boolean handlePortal(User user,PortalInfo portal,Integer requestX,Integer requestY){var travel=resolvePortal(user,portal,requestX,requestY);if(travel==null)return false;if(!travel.allowed){kinoko.bot.CrewActions.progress(user, "OPQ: "+travel.message);user.dispose();return true;}var i=instance(user).orElseThrow();var target=field(i,travel.field);var point=target.getPortalByName(travel.portal).orElseThrow();var travelers=new ArrayList<User>();
  travelers.addAll(travel.party?members(i):List.of(user));
  if(user.getFieldId()==ENTRANCE&&travel.field==CENTER&&!user.isAutomated()&&user.isPartyBoss()){
   var entrance=user.getField();
   for(User crew:TowerCrewService.ORBIS.members(user)){
    if(crew.getField()==entrance&&crew.getHp()>0&&participant(i,crew)&&crew.getPartyId()==user.getPartyId())travelers.add(crew);
   }
  }
  boolean firstTowerEntry=user.getFieldId()==ENTRANCE && travel.field==CENTER && !user.isAutomated() && user.isPartyBoss();
  for(User u:travelers)u.warp(target,point.getX(),landingY(target,point),point.getPortalId(),false,false);
  if(firstTowerEntry && user.getFieldId()==CENTER)announceJailAfterEak(i);
  return true;
 }
 static int landingY(Field target,PortalInfo portal){
  // Native OPQ portal anchors can sit a few pixels below their tiny footholds.
  // A graphical client settles onto the platform; headless users need the same standing anchor.
  return target.getFootholdBelow(portal.getX(),portal.getY()-8).map(f->f.getYFromX(portal.getX()))
    .filter(y->Math.abs(y-portal.getY())<=8).orElse(portal.getY());
 }
 static void scriptedPortal(ScriptManager sm,String name){sm.getField().getMapInfo().getPortalInfos().stream().filter(p->name.equals(p.getScript())).min(Comparator.comparingInt(p->Math.abs(p.getX()-sm.getUser().getX())+Math.abs(p.getY()-sm.getUser().getY()))).ifPresent(p->handlePortal(sm.getUser(),p));}
 @Script("party3_jail1")public static void jail1(ScriptManager sm){scriptedPortal(sm,"party3_jail1");}
 @Script("party3_jail2")public static void jail2(ScriptManager sm){scriptedPortal(sm,"party3_jail2");}
 @Script("party3_jail3")public static void jail3(ScriptManager sm){scriptedPortal(sm,"party3_jail3");}
 @Script("party3_jailin")public static void jailTreasure(ScriptManager sm){scriptedPortal(sm,"party3_jailin");}
 @Script("party3_room1")public static void room1(ScriptManager sm){scriptedPortal(sm,"party3_room1");}
 @Script("party3_room2")public static void room2(ScriptManager sm){scriptedPortal(sm,"party3_room2");}
 @Script("party3_room3")public static void room3(ScriptManager sm){scriptedPortal(sm,"party3_room3");}
 @Script("party3_room6")public static void room6(ScriptManager sm){scriptedPortal(sm,"party3_room6");}
 @Script("party3_room8")public static void room8(ScriptManager sm){scriptedPortal(sm,"party3_room8");}
 @Script("party3_roomout")public static void roomout(ScriptManager sm){scriptedPortal(sm,"party3_roomout");}
 @Script("party3_gardenin")public static void gardenout(ScriptManager sm){scriptedPortal(sm,"party3_gardenin");}
 @Script("party3_r6pt")public static void ascentPortal(ScriptManager sm){scriptedPortal(sm,"party3_r6pt");}
 @Script("start_itemTake")public static void entryNotice(ScriptManager sm){var run=instance(sm.getUser());if(sm.getFieldId()==ENTRANCE&&run.isPresent()&&!flag(run.get(),"entrance_clear"))sm.getField().blowWeather(5120019,"Break the clouds and gather 20 Cloud Pieces to help Chamberlain Eak appear.",20);}
 @Script("StageMsg_goddess")public static void stageNotice(ScriptManager sm){if(instance(sm.getUser()).isEmpty())return;String text=switch(sm.getFieldId()){case WALKWAY->"Defeat the Pixies and collect 30 small statue pieces.";case STORAGE->"Follow the Cellions to find the statue piece in Storage.";case ASCENT->"Find the correct platforms and use the levers at the top.";case GARDEN->gardenHint(instance(sm.getUser()).orElseThrow());default->null;};if(text!=null)sm.getField().blowWeather(5120019,text,20);}
 // Otono guidance for the installed v95 route, not original GMS dialogue.
 static String gardenHint(Instance i){
  if(flag(i,"restored"))return "Minerva has been restored. Return to the Center Tower to speak to her.";
  if(flag(i,"grass_harvested"))return "Take the Grass of Life to the Center Tower and drop it in front of Minerva's statue.";
  if(flag(i,"boss_dead"))return "Plant Papa Pixie's Even Stranger Seed, then strike the grown plant to harvest Grass of Life.";
  if(flag(i,"boss_spawned"))return "Defeat Papa Pixie.";
  return "Plant Strange Seeds and find the Royal Nependeath to summon Papa Pixie.";
 }
 @Script("party3_minerva")public static void minerva(ScriptManager sm){
  var result=instance(sm.getUser());if(result.isEmpty()||!participant(result.get(),sm.getUser()))return;var i=result.get();if(!flag(i,"restored")){sm.sayOk("Minerva still needs the Grass of Life.");return;}
  if(sm.getFieldId()==CENTER){if(sm.askYesNo("Thank you for saving me. Shall I show you the way out?"))sm.warp(SUCCESS,"st00");return;}
  if(sm.getFieldId()!=SUCCESS)return;String key="rewarded_"+sm.getUser().getCharacterId();if(!flag(i,key)){
   String diary="diary_"+sm.getUser().getCharacterId();if(value(i,diary).isEmpty())i.setVariable(diary,String.valueOf(Util.getRandom(4001064,4001073)));
   var rewards=List.of(Tuple.of(FEATHER,1),Tuple.of(number(i,diary),1));if(!sm.canAddItems(rewards)||!sm.addItems(rewards)){sm.sayOk("Please make room for one Feather of Goddess and one diary page in your ETC inventory, then speak to me again. Your reward is saved.");return;}
   i.setVariable(key,"1");recordCompletion(sm.getUser(),i);sm.addExp(kinoko.server.ServerConfig.applyPqExpRate(CLEAR_EXP));
  }sm.sayOk("Thank you for rescuing me. Keep the feather and diary page. Return to Wonky when you have 40 feathers for the Goddess Wristband.");sm.warp(EXIT);
 }
 static Map<String,String> record(User user){var map=new LinkedHashMap<String,String>();String text=user.getQuestManager().getQuestRecord(RECORD).map(QuestRecord::getValue).orElse("");if(text!=null)for(String part:text.split(";")){String[] pair=part.split("=",2);if(pair.length==2)map.put(pair[0],pair[1]);}return map;}
 static void save(User user,Map<String,String> map){var qr=new QuestRecord(RECORD);qr.setState(QuestState.PARTYQUEST);qr.setValue(map.entrySet().stream().map(e->e.getKey()+"="+e.getValue()).collect(Collectors.joining(";")));user.getQuestManager().addQuestRecord(qr);user.write(MessagePacket.questRecordEx(RECORD,qr.getValue()));}
 static void recordCompletion(User user,Instance i){var record=record(user);record.put("cmp",String.valueOf(Integer.parseInt(record.getOrDefault("cmp","0"))+1));long seconds=Instant.now().getEpochSecond()-Long.parseLong(value(i,"started"));int previous=Integer.parseInt(record.getOrDefault("min","0"))*60+Integer.parseInt(record.getOrDefault("sec","0"));if(previous==0||seconds<previous){record.put("min",String.valueOf(seconds/60));record.put("sec",String.valueOf(seconds%60));record.put("date",LocalDate.now().toString());}save(user,record);}
 static void exchange(ScriptManager sm){if(sm.getItemCount(FEATHER)<40||!sm.canAddItem(WRISTBAND,1)){sm.sayOk("Bring 40 Feathers of Goddess and make room in EQUIP for the Goddess Wristband.");return;}if(!sm.removeItem(FEATHER,40))return;if(!sm.addItem(WRISTBAND,1)){sm.addItem(FEATHER,40);return;}var record=record(sm.getUser());record.put("have",String.valueOf(Integer.parseInt(record.getOrDefault("have","0"))+1));save(sm.getUser(),record);sm.sayOk("Here is your Goddess Wristband. Thank you for helping Minerva.");}
 static void update(Instance i){OrbisPQOptional.update(i);if(flag(i,"restored")||flag(i,"failed")||Instant.now().getEpochSecond()<Long.parseLong(value(i,"ready_after")))return;if(members(i).size()<3){i.setVariable("failed","1");notice(i,"The quest ended because fewer than three living original party members remain.");var exit=i.getChannelServerNode().getFieldById(EXIT).orElseThrow();for(User u:i.getUsers())u.warp(exit,exit.getRandomStartPoint().orElseThrow(),false,false);i.getChannelServerNode().removeInstance(i);}}
}
