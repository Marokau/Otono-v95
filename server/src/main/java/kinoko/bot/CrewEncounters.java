package kinoko.bot;

import kinoko.handler.field.MobHandler;
import kinoko.handler.user.HitHandler;
import kinoko.provider.*;
import kinoko.provider.wz.*;
import kinoko.provider.wz.serialize.*;
import kinoko.server.node.ServerExecutor;
import kinoko.script.party.HenesysPQ;
import kinoko.util.Rect;
import kinoko.world.field.Field;
import kinoko.world.field.life.*;
import kinoko.world.field.mob.*;
import kinoko.world.user.User;
import java.util.*;
import java.util.concurrent.*;

/** Native-data PQ encounter simulation when no graphical controller exists, plus hits for headless participants. */
public final class CrewEncounters {
 private record Pattern(Rect area,int delay){}
 private record Data(int speed,Rect body,Map<Integer,Pattern> attacks,boolean mobile){}
 private static final Map<Integer,Data> data=new ConcurrentHashMap<>();
 private static final Map<Integer,Long> immuneUntil=new ConcurrentHashMap<>();
 private final Map<Integer,Long> nextAction=new HashMap<>();
 private final Map<Integer,Integer> directions=new HashMap<>();
 private final Map<Mob,Long> alisharPrimaryReadyAt = new WeakHashMap<>();
 private static final long ALISHAR_PRIMARY_INTERVAL_MS = 6000;
 private int kingSlimeVx;
 private static final boolean SLIME_CYCLE_TRIAL = java.nio.file.Files.isRegularFile(java.nio.file.Path.of("target", "kpq-king-slime-cycle.enabled"));
 // Full installed v95 WZ sequences; do not interrupt any at the old half-second tick.
 private static final int KING_SLIME_MOVE_MS = 1050, KING_SLIME_ATTACK_MS = 1500, KING_SLIME_SUMMON_MS = 1320;
 private static Data metadata(int id){return data.computeIfAbsent(id,key->{
  try(var wz=WzPackage.from(MobProvider.MOB_WZ)){
   WzProperty root=((WzImage)wz.getItem(String.format("%07d.img",id))).getProperty();
   var info=(WzProperty)root.get("info");
   if(info.get("link")!=null)root=((WzImage)wz.getItem(String.format("%07d.img",WzProvider.getInteger(info.get("link"))))).getProperty();
   int speed=info.get("speed")==null?0:WzProvider.getInteger(info.get("speed"));
   int width=30,height=48;
   if(root.get("stand") instanceof WzProperty stand&&stand.get("0") instanceof WzCanvas canvas&&canvas.getProperty().get("origin") instanceof WzVector origin){width=Math.max(16,origin.getX()*3/4);height=Math.max(24,origin.getY()*4/5);}
   Rect body=new Rect(-width,-height,width,0);
   if(WzProvider.getInteger(info.get("boss"),0)!=0 && root.get("stand") instanceof WzProperty frames && frames.get("0") instanceof WzCanvas canvas && canvas.getProperty().get("lt") instanceof WzVector && canvas.getProperty().get("rb") instanceof WzVector)body=WzProvider.getRect(canvas.getProperty());
   var attacks=new HashMap<Integer,Pattern>();
   for(int index=0;index<10;index++)if(root.get("attack"+(index+1)) instanceof WzProperty attack&&attack.get("info") instanceof WzProperty ai){
    Rect range=null;int delay=900;if(ai.get("range") instanceof WzProperty r && r.get("lt") instanceof WzVector && r.get("rb") instanceof WzVector)range=WzProvider.getRect(r);
    if(ai.get("attackAfter")!=null)delay=WzProvider.getInteger(ai.get("attackAfter"));
    if(range!=null)attacks.put(index,new Pattern(range,delay));
    else if(ai.get("range") instanceof WzProperty r&&r.get("sp") instanceof WzVector center&&r.get("r")!=null){
     int radius=WzProvider.getInteger(r.get("r"));if(radius>0)attacks.put(index+100,new Pattern(new Rect(center.getX()-radius,center.getY()-radius,center.getX()+radius,center.getY()+radius),delay));
    }
   }
   return new Data(speed,body,Map.copyOf(attacks),root.get("move")!=null || root.get("fly")!=null);
  }catch(Exception e){throw new IllegalStateException("Unable to read native encounter data for "+id,e);}
 });}
 public static Rect bounds(Mob mob){return metadata(mob.getTemplateId()).body.translate(mob.getX(),mob.getY());}
 public void tick(Field field,List<User> bots,long now){
  var mobs=new ArrayList<Mob>();field.getMobPool().forEach(mobs::add);
  for(var mob:mobs){
   if(mob.getHp()<=0||isProtectedEscort(mob))continue;
   String slimeLab = mob.getTemplateId() == 9300003 ? KpqBossLab.mode(field) : "";
   if (slimeLab.equals("native")) { kingSlimeVx = 0; continue; }
   if (mob.isKingSlimeServerComparison() && (mob.getController() == null || !mob.getController().isAutomated() || mob.getController().getHp() <= 0)) {
    bots.stream().filter(bot -> bot.getField() == field && bot.getHp() > 0).findFirst()
        .ifPresent(bot -> field.getUserPool().setController(mob, bot));
   }
   if (slimeLab.equals("hits")) { kingSlimeVx = 0; continue; }
   Data values=metadata(mob.getTemplateId());
   if (mob.isKingSlimeServerComparison() && (mob.getController()==null || mob.getController().isAutomated())) {
    if (now >= nextAction.getOrDefault(mob.getId(), 0L)) {
     nextAction.put(mob.getId(), now + advanceKingSlime(mob, slimeLab.equals("motion")));
    }
   } else if (mob.isLpqAlishar()) {
    if (!mob.hasCrewCombatController()) continue;
    if (now >= nextAction.getOrDefault(mob.getId(), 0L)) {
     nextAction.put(mob.getId(), now + advanceAlishar(mob, values, now));
    }
   // Other mobs retain graphical control whenever a graphical controller is present.
   } else if(!KpqBossLab.usesNativeController(slimeLab) && !KpqKingSlime.usesNativeCrew(mob) && (mob.getController()==null||mob.getController().getClient().getChannel() instanceof CrewChannel)&&now>=nextAction.getOrDefault(mob.getId(),0L)){
    final boolean slimeComparison = mob.isKingSlimeServerComparison();
    final boolean slimeMotion = slimeComparison && (SLIME_CYCLE_TRIAL || Boolean.getBoolean("otono.kpq.serverComparison"));
    nextAction.put(mob.getId(),now+500);
    var attack=new MobAttackInfo();attack.multiTargetForBall=List.of();attack.randTimeForAreaAttack=List.of();
    var skill=slimeLab.equals("motion") ? Optional.<kinoko.provider.mob.MobSkill>empty() : mob.getNextSkill();
    boolean usingSkill=skill.isPresent();
    boolean towerQuest=field.getFieldStorage() instanceof kinoko.server.field.InstanceFieldStorage storage&&(storage.getInstance().getVariable("lpq").orElse("").equals("1") || storage.getInstance().getVariable("opq").orElse("").equals("1"));
    boolean attacking=!slimeLab.equals("motion")&&!usingSkill&&!mob.getTemplate().getAttacks().isEmpty()&&(mob.isBoss()||towerQuest&&!values.attacks.isEmpty())&&ThreadLocalRandom.current().nextInt(slimeMotion ? 6 : 12)==0&&mob.getMp()>=2;
    int attackIndex=attacking?mob.getTemplate().getAttacks().keySet().stream().skip(ThreadLocalRandom.current().nextInt(Math.max(1,mob.getTemplate().getAttacks().size()))).findFirst().orElse(0):0;
    attack.actionAndDir=(byte)((usingSkill?MobActionType.SKILL1.getValue():attacking?MobActionType.ATTACK1.getValue()+attackIndex:values.mobile?MobActionType.MOVE.getValue():MobActionType.STAND.getValue())*2);
    if(usingSkill)attack.targetInfo=skill.get().getSkillId()|(skill.get().getSkillLevel()<<8);
    int x=mob.getX(),y=mob.getY();
    int stepMs = slimeMotion ? usingSkill ? KING_SLIME_SUMMON_MS : attacking ? KING_SLIME_ATTACK_MS : KING_SLIME_MOVE_MS : 500;
    int xVelocity = 0, previousVx = 0;
    if(!attacking&&!usingSkill && values.mobile) {
     int dir=directions.computeIfAbsent(mob.getId(),id->ThreadLocalRandom.current().nextBoolean()?1:-1);
     int halfSecondStep = Math.max(5, (100 + values.speed) / 4);
     if (slimeMotion) {
      int distance = halfSecondStep * stepMs / 500;
      // Follow the floor; don't bridge a gap or teleport to a lower platform.
      for (int step = 0; step < distance; step++) {
       int nx = x + dir;
       var below = field.getFootholdBelow(nx, y - 5);
       if (below.isEmpty() || Math.abs(below.get().getYFromX(nx) - y) > (step == 0 ? 20 : 5)) {
        directions.put(mob.getId(), -dir);
        break;
       }
       x = nx;
       y = below.get().getYFromX(nx);
      }
      int traveled = Math.abs(x - mob.getX());
      if (traveled > 0) {
       stepMs = Math.max(1, KING_SLIME_MOVE_MS * traveled / distance);
       xVelocity = dir * halfSecondStep * 2;
       if (kingSlimeVx == xVelocity) {
        previousVx = xVelocity;
        attack.continueMovement = true;
       }
      }
     } else {
      int nx=x+dir*halfSecondStep;
      var below=field.getFootholdBelow(nx,y-5);
      if(below.isEmpty()||Math.abs(below.get().getYFromX(nx)-y)>20){directions.put(mob.getId(),-dir);}else{x=nx;y=below.get().getYFromX(nx);}
     }
     if(dir<0)attack.actionAndDir|=1;
    }
    if (slimeMotion) {
     kingSlimeVx = xVelocity;
     if (xVelocity != 0 || usingSkill || attacking) nextAction.put(mob.getId(), now + stepMs);
    }
    // In the King Slime comparison, a blocked step is idle, not a new movement segment.
    if (!(slimeComparison && !usingSkill && !attacking
        && x == mob.getX() && y == mob.getY())) {
    var move=new MoveElem((byte)0);move.setX((short)x);move.setY((short)y);move.setFh((short)field.getFootholdBelow(x,y).map(f->f.getSn()).orElse(0).intValue());
    move.setMoveAction(attack.actionAndDir);move.setElapse((short)stepMs);
    move.setVx((short)xVelocity);
    var path=new MovePath((short)mob.getX(),(short)mob.getY(),(short)previousVx,(short)0,List.of(move));
    // Do not send a fresh Stand every 500 ms for a stationary Zakum body.
    // The client can return to idle itself; a real cast/attack still uses
    // the same roll, timing, hit observer and packet as before.
    if (sendAutomatedMove(field.getFieldId(),mob.getTemplateId(),values.mobile,usingSkill,attacking))
    {
     if (slimeLab.equals("native")) { kingSlimeVx = 0; continue; }
   if (!slimeLab.isEmpty() && !usingSkill && !attacking) mob.traceKingSlime("lab-move:" + mob.getX() + "," + mob.getY() + ":" + x + "," + y);
     MobHandler.handleAutomatedMove(mob,attack,path);
    }
    }
   }
   for(User bot:bots)if(bot.getField()==field&&bot.getHp()>0&&now>=immuneUntil.getOrDefault(bot.getCharacterId(),0L)){
    if(values.body.translate(mob.getX(),mob.getY()).isInsideRect(bot.getX(),bot.getY()-10)){
     applyHit(bot,mob,-1);
    }
   }
  }
 }
 // King Slime uses measured v95 launch, apex, descent and landing samples.
 private int advanceKingSlime(Mob mob, boolean motionOnly) {
  var field = mob.getField();
  final int x = mob.getX(), y = mob.getY();
  final var command = new MobAttackInfo();
  command.multiTargetForBall = List.of();
  command.randTimeForAreaAttack = List.of();
  final var skill = motionOnly ? Optional.<kinoko.provider.mob.MobSkill>empty() : mob.getNextSkill();
  final boolean quake = !motionOnly && skill.isEmpty() && mob.getAttack(0).isPresent()
      && mob.getMp() >= 2 && ThreadLocalRandom.current().nextInt(4) == 0;
  if (skill.isPresent() || quake) {
   final var facing = mob.isLeft() ? 1 : 0;
   command.actionAndDir = (byte)((quake ? MobActionType.ATTACK1.getValue() : MobActionType.SKILL1.getValue()) * 2 + facing);
   skill.ifPresent(s -> command.targetInfo = s.getSkillId() | (s.getSkillLevel() << 8));
   final int duration = quake ? KING_SLIME_ATTACK_MS : KING_SLIME_SUMMON_MS;
   MobHandler.handleAutomatedMove(mob, command, new MovePath((short)x, (short)y, (short)0, (short)0,
       List.of(slimeFrame(0, 2 + facing, duration, x, y, 0, 0, mob.getFoothold()))));
   return duration;
  }
  int dir = directions.getOrDefault(mob.getId(), mob.isLeft() ? -1 : 1);
  int distance = slimeFloorRun(field, x, y, dir);
  if (distance < 28 && slimeFloorRun(field, x, y, -dir) > distance) {
   dir = -dir;
   distance = slimeFloorRun(field, x, y, dir);
  }
  directions.put(mob.getId(), dir);
  final int dx = dir * distance;
  final int landingX = x + dx;
  final var foothold = field.getFootholdBelow(landingX, y - 5);
  final int landingY = foothold.map(f -> f.getYFromX(landingX)).orElse(y);
  final int landingFh = foothold.map(f -> f.getSn()).orElse(mob.getFoothold());
  final int facing = dir < 0 ? 1 : 0;
  final int vx = dir * Math.min(100, distance * 2);
  final int hop = 6 + facing;
  command.actionAndDir = (byte)255; // Movement-only update; fragments own the animation.
  final var path = new MovePath((short)x, (short)y, (short)0, (short)0, List.of(
    slimeFrame(1, hop, 0, x, y, vx, -555, 0),
    slimeFrame(0, hop, 270, x + dx / 2, y - 77, vx, -15, 0),
    slimeFrame(0, hop, 270, landingX, landingY - 9, vx, 525, 0),
    slimeFrame(0, hop, 15, landingX, landingY, 0, 0, 0),
    slimeFrame(0, 4 + facing, 225, landingX, landingY, 0, 0, landingFh)));
  mob.traceKingSlime("server-hop:" + x + "," + (y - 77) + ":" + landingX + "," + landingY);
  MobHandler.handleAutomatedMove(mob, command, path);
  return path.getDuration();
 }

 private static int slimeFloorRun(Field field, int x, int y, int dir) {
  int distance = 0;
  for (int i = 1; i <= 54; i++) {
   int next = x + i * dir;
   var floor = field.getFootholdBelow(next, y - 5);
   if (floor.isEmpty() || Math.abs(floor.get().getYFromX(next) - y) > 8) break;
   distance = i;
  }
  return distance;
 }

 private static MoveElem slimeFrame(int attr, int action, int ms, int x, int y, int vx, int vy, int fh) {
  var e = new MoveElem((byte)attr);
  e.setMoveAction((byte)action); e.setElapse((short)ms);
  e.setX((short)x); e.setY((short)y); e.setVx((short)vx); e.setVy((short)vy); e.setFh((short)fh);
  return e;
 }

 // Alishar's Mob.wz action spans, including linked stand frames. attack1 hits at 1155 ms.
 private static final int ALISHAR_ATTACK_MS = 2800;
 private static final int ALISHAR_CAST_MS = 900;
 private static final int ALISHAR_CHASE_SPACING = 110;

 private int advanceAlishar(Mob mob, Data values, long now) {
  Field field = mob.getField();
  var target = mob.getNearestObject(field.getUserPool().getPartyMembers(mob.getController().getPartyId())
      .stream().filter(user -> user.getHp() > 0).toList());
  if (target.isEmpty()) return 500;
  User enemy = target.get();
  int x = mob.getX(), y = mob.getY(), fh = mob.getFoothold();
  final int previousAction = mob.getMoveAction();
  boolean left = enemy.getX() < x;
  mob.setLeft(left);
  var skill = mob.getNextSkill().filter(candidate -> {
   var info = SkillProvider.getMobSkillInfoById(candidate.getSkillId()).orElseThrow();
   Rect range = info.getRect(candidate.getSkillLevel());
   return range == null || mob.getRelativeRect(range).isInsideRect(enemy.getX(), enemy.getY());
  });
  var action = MobActionType.STAND;
  int duration = 500, targetInfo = 0, velocityX = 0;
  if (skill.isPresent()) {
   action = MobActionType.SKILL1;
   targetInfo = skill.get().getSkillId() | (skill.get().getSkillLevel() << 8);
   duration = ALISHAR_CAST_MS;
  } else {
   boolean inAttackRange = mob.getRelativeRect(values.attacks.get(0).area)
       .isInsideRect(enemy.getX(), enemy.getY() - 10);
   if (inAttackRange && mob.getMp() >= mob.getAttack(0).orElseThrow().getConMp()
       && now >= alisharPrimaryReadyAt.getOrDefault(mob, Long.MIN_VALUE)) {
    action = MobActionType.ATTACK1;
    duration = ALISHAR_ATTACK_MS;
    alisharPrimaryReadyAt.put(mob, now + ALISHAR_PRIMARY_INTERVAL_MS);
   } else if (!inAttackRange || !kinoko.script.party.LudibriumPQ.isBossLab(field)) {
    // In the lab, try standing once the target is in attack range.
    int spacing = inAttackRange ? ALISHAR_CHASE_SPACING : 0;
    int step = Math.min(Math.max(0, Math.abs(enemy.getX() - x) - spacing),
        Math.max(5, (100 + values.speed) / 4));
    int dir = left ? -1 : 1;
    int startX = x;
    for (int i = 0; i < step; i++) {
     int nx = x + dir;
     var ground = field.getFootholdBelow(nx, y - 5);
     if (ground.isEmpty() || Math.abs(ground.get().getYFromX(nx) - y) > (i == 0 ? 20 : 5)) break;
     x = nx; y = ground.get().getYFromX(nx); fh = ground.get().getSn();
    }
    if (x != startX) {
     action = MobActionType.MOVE;
     velocityX = (x - startX) * 1000 / duration;
    }
   }
  }
  // No new movement or turn: leave the client's existing stand/hit playback alone.
  if (action == MobActionType.STAND && previousAction == (MobActionType.STAND.getValue() * 2 + (left ? 1 : 0))) return duration;
  var attack = new MobAttackInfo();
  attack.multiTargetForBall = List.of();
  attack.randTimeForAreaAttack = List.of();
  attack.actionAndDir = (byte) (action.getValue() * 2 + (left ? 1 : 0));
  attack.targetInfo = targetInfo;
  var move = new MoveElem((byte) 0);
  move.setX((short) x); move.setY((short) y); move.setFh((short) fh);
  // The one-shot casting/attack animation is in actionAndDir. The movement fragment ends at idle.
  var stance = action == MobActionType.MOVE ? MobActionType.MOVE : MobActionType.STAND;
  move.setMoveAction((byte) (stance.getValue() * 2 + (left ? 1 : 0)));
  move.setElapse((short) duration);
  move.setVx((short) velocityX);
  var path = new MovePath((short) mob.getX(), (short) mob.getY(), (short) 0, (short) 0, List.of(move));
  MobHandler.handleAutomatedMove(mob, attack, path);
  return duration;
 }

 static boolean sendAutomatedMove(int mapId,int mobId,boolean mobile,boolean usingSkill,boolean attacking){
  return mapId!=280030000 || mobId<8800000 || mobId>8800002 || mobile || usingSkill || attacking;
 }

 static void checkMovingContact(User bot) {
  if (!bot.isAutomated() || !(bot.getField().getFieldStorage() instanceof kinoko.server.field.InstanceFieldStorage)) return;
  if (System.currentTimeMillis() < immuneUntil.getOrDefault(bot.getCharacterId(), 0L)) return;
  bot.getField().getMobPool().getBy(mob -> mob.getHp() > 0 && !isProtectedEscort(mob) &&
      metadata(mob.getTemplateId()).body.translate(mob.getX(), mob.getY())
          .isInsideRect(bot.getX(), bot.getY() - 10))
      .ifPresent(mob -> applyHit(bot, mob, -1));
 }

 private static boolean isProtectedEscort(Mob mob) {
  int template=mob.getTemplateId(),map=mob.getField().getFieldId();
  if(template==HenesysPQ.MOON_BUNNY && map==HenesysPQ.PRIMROSE_HILL) return true;
  return (template==9300137||template==9300138)&&(map==926100401||map==926110401)
      &&mob.getField().getFieldStorage() instanceof kinoko.server.field.InstanceFieldStorage storage
      &&storage.getInstance().getVariable("magatia_base").isPresent();
 }

 private static void applyHit(User bot,Mob mob,int attack){
  Field field = mob.getField();
  if (bot.getField() != field || mob.getHp() <= 0 || isProtectedEscort(mob) ||
      field.getMobPool().getById(mob.getId()).orElse(null) != mob) return;
  long now=System.currentTimeMillis();if(now<immuneUntil.getOrDefault(bot.getCharacterId(),0L))return;immuneUntil.put(bot.getCharacterId(),now+1500);
  int raw=attack<0?mob.getTemplate().getPad():mob.getAttack(attack).orElseThrow().basePower(mob.getTemplate());int damage=Math.max(1,(int)(raw*ThreadLocalRandom.current().nextDouble(0.85,1.01)));
  int previousHp=bot.getHp(),previousMp=bot.getMp();
  int stance=bot.getSecondaryStat().getOption(kinoko.world.user.stat.CharacterTemporaryStat.Stance).nOption;
  boolean recoil=stance<=0 || ThreadLocalRandom.current().nextInt(100)>=stance;
  HitHandler.handleAutomatedHit(bot,mob,attack,damage,recoil);
  if(Boolean.getBoolean("zakum.traceArms") && field.getFieldId()==280030000
      && mob.getTemplateId()>=8800003 && mob.getTemplateId()<=8800010 && attack>=0
      && (previousHp>bot.getHp() || previousMp>bot.getMp()))
   System.out.printf("ZAKUM ARM DAMAGE arm=%d companion=%d hpLoss=%d mpLoss=%d%n",
       mob.getTemplateId(),bot.getCharacterId(),previousHp-bot.getHp(),previousMp-bot.getMp());
  if(bot.getHp()==0 && Boolean.getBoolean("zakum.traceHits"))
   System.out.printf("RAID HIT %d from %d attack=%d raw=%d hpBefore=%d bot=(%d,%d) mob=(%d,%d) body=%s%n",
       bot.getId(),mob.getTemplateId(),attack,damage,previousHp,bot.getX(),bot.getY(),mob.getX(),mob.getY(),bounds(mob));
  if(recoil)CrewMotion.knockback(bot,bot.getX()<mob.getX()?-1:1);
 }
 public static void observeAttack(Mob mob,MobAttackInfo attack){
  if(!attack.isAttack)return;
  boolean towerQuest=mob.getField().getFieldStorage() instanceof kinoko.server.field.InstanceFieldStorage storage&&(storage.getInstance().getVariable("lpq").orElse("").equals("1") || storage.getInstance().getVariable("opq").orElse("").equals("1") || storage.getInstance().getVariable("zakum").orElse("").equals("1"));
  if(mob.getTemplateId()!=9300003&&!towerQuest)return;
  Data values=metadata(mob.getTemplateId());int index=(attack.actionAndDir>>1)-MobActionType.ATTACK1.getValue();var pattern=values.attacks.getOrDefault(index,values.attacks.get(index+100));if(pattern==null)return;
  boolean left=(attack.actionAndDir&1)!=0;int x=mob.getX(),y=mob.getY();
  var area=(left?pattern.area:pattern.area.flipX()).translate(x,y);
  ServerExecutor.schedule(mob.getField(),()->mob.getField().getUserPool().forEach(user->{
   boolean inside=area.isInsideRect(user.getX(),user.getY()-10);
   if(!metadata(mob.getTemplateId()).attacks.containsKey(index)){long dx=user.getX()-area.getCenterX(),dy=user.getY()-10-area.getCenterY(),radius=(area.getRight()-area.getLeft())/2;inside=dx*dx+dy*dy<=radius*radius;}
   if(user.isAutomated()&&user.getHp()>0&&inside)applyHit(user,mob,index);
  }),pattern.delay,TimeUnit.MILLISECONDS);
 }
}
