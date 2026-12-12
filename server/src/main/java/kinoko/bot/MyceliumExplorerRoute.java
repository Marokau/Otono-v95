package kinoko.bot;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import kinoko.provider.*;
import kinoko.server.node.*;
import kinoko.server.packet.*;
import kinoko.server.header.OutHeader;
import kinoko.handler.stage.MigrationHandler;
import kinoko.handler.user.AttackHandler;
import kinoko.world.field.mob.Mob;
import kinoko.world.skill.*;
import kinoko.world.user.User;

/** Maple Island objectives for fresh, transient Explorer actors. Native handlers own all rewards and transitions. */
final class MyceliumExplorerRoute {
 private final java.util.concurrent.Semaphore islandTraining;
 private final User actor;
 private final BooleanSupplier active;
 private final Consumer<String> status;
 private final Map<Integer,CrewNavigation> nav;

 MyceliumExplorerRoute(User actor, BooleanSupplier active, Consumer<String> status, Map<Integer,CrewNavigation> nav, java.util.concurrent.Semaphore islandTraining) {
   this.islandTraining=islandTraining;
   this.actor=actor;this.active=active;this.status=status;this.nav=nav;
 }

 void run() throws Exception {
   User u=actor;
   check(u.getFieldId()==10000&&u.getLevel()==1&&u.getInventoryManager().getMoney()==0,"invalid Explorer start");
   for(int map:new int[]{20000,30000,40000,50000,1000000})portal(u,map);
   say(u,"waiting for the island training rooms");
   islandTraining.acquire();
   try { ensureActive(); earnFare(u); earnChair(u); trainIsland(u); }
   finally { islandTraining.release(); }
 }

 private void ensureActive() throws InterruptedException {
   if(!active.getAsBoolean()||Thread.currentThread().isInterrupted())throw new InterruptedException("Mycelium stopped");
 }
 private void pause(long ms) throws InterruptedException { ensureActive();Thread.sleep(ms);ensureActive(); }
 private void action(User u,Runnable task) throws Exception {
   ensureActive();
   var field=u.getField();
   var done=new java.util.concurrent.CompletableFuture<Void>();
   ServerExecutor.submit(field,()->{
     try {
       if(active.getAsBoolean()&&u.getField()==field&&u.getClient().getUser()==u)task.run();
       done.complete(null);
     } catch(RuntimeException e){done.completeExceptionally(e);}
   });
   done.get(8,TimeUnit.SECONDS);
   ensureActive();
 }

 private void earnChair(User u)throws Exception {
   final int q=1020, npcId=10000;
   var pio=u.getField().getNpcPool().getByTemplateId(npcId).orElseThrow();
   var info=QuestProvider.getQuestInfo(q).orElseThrow();
   walk(u,pio.getX(),pio.getY(),35,60);
   if(info.canStartQuest(u))quest(u,q,1,npcId);
   if(info.canCompleteQuest(u))quest(u,q,2,npcId);
   check(u.getQuestManager().hasQuestCompleted(q)&&u.getInventoryManager().getItemCount(3010000)==1,"Pio did not award the Relaxer");
   say(u,"earned Pio's Relaxer");
 }
 private static void check(boolean pass,String reason){if(!pass)throw new IllegalStateException(reason);}
 private void say(User u,String step){status.accept(step);}
 private void ready(User u,int map) throws Exception {
  long end=System.nanoTime()+4_000_000_000L;
  while((u.getFieldId()!=map||u.getField().getUserPool().getById(u.getCharacterId()).isEmpty()) && System.nanoTime()<end)pause(30);
  check(u.getFieldId()==map&&u.getField().getUserPool().getById(u.getCharacterId()).isPresent(),"arrival "+map);
 }
 private void transfer(User u,int target,String portal) throws Exception {
  var p=OutPacket.of();p.encodeByte(u.getFieldKey());p.encodeInt(target);p.encodeString(portal);
  if(!portal.isEmpty()){p.encodeShort(u.getX());p.encodeShort(u.getY());}
  p.encodeByte(0);p.encodeByte(0);p.encodeByte(0);
  action(u,()->MigrationHandler.handleUserTransferFieldRequest(u,new NioBufferInPacket(p.getData())));
 }
 private CrewNavigation graph(User u){return nav.computeIfAbsent(u.getFieldId(),id->new CrewNavigation(u.getField().getMapInfo(),MapProvider.getPhysicsConstants(),100,100));}
 private int pose(User u,int x,int y,int radius,int vertical){
  var g=graph(u);var nodes=g.points();int p=g.groundNodeOnFoothold(u.getX(),u.getFoothold()).orElseGet(()->g.groundNode(u.getX(),u.getY()).orElse(-1));
  if(p<0)return -1;
  return java.util.stream.IntStream.range(0,nodes.size()).filter(i->{
   var n=nodes.get(i);return n.motion()==CrewNavigation.Motion.WALK&&Math.abs(n.x()-x)<=radius&&Math.abs(n.y()-y)<=vertical;
  }).boxed().sorted(Comparator.comparingInt(i->Math.abs(nodes.get(i).x()-x)+Math.abs(nodes.get(i).y()-y)))
  .filter(i->i==p||!g.route(p,i).isEmpty()).findFirst().orElse(-1);
 }
 private void walk(User u,int x,int y,int radius)throws Exception{walk(u,x,y,radius,45);}
 private void walk(User u,int x,int y,int radius,int vertical) throws Exception{
  if(false && u.getFieldId()==130030005 && u.getFoothold()==0 && u.getField().getFootholdBelow(u.getX(),u.getY()).isEmpty()){ var near=u.getField().getFootholdBelow(u.getX(),u.getY()-12).orElse(null); if(near!=null && Math.abs(near.getYFromX(u.getX())-u.getY())<=12){u.setY(near.getYFromX(u.getX()));u.setFoothold(near.getSn());say(u,"headless tutorial portal aligned to nearby foothold");} } ensureActive(); var g=graph(u);int p=g.groundNodeOnFoothold(u.getX(),u.getFoothold()).orElseGet(()->g.groundNode(u.getX(),u.getY()).orElse(-1));
  int target=pose(u,x,y,radius,vertical);
  check(p>=0&&target>=0,"no grounded route map="+u.getFieldId()+" to="+x+","+y);
  long budget=g.route(p,target).stream().mapToLong(CrewNavigation.Edge::duration).sum()+12000;
  check(CrewMotion.moveTo(u,g,target).get(Math.max(35000,budget),TimeUnit.MILLISECONDS),"movement interrupted in "+u.getFieldId()+" at "+u.getX()+","+u.getY()+" foothold="+u.getFoothold());
  check(Math.abs(x-u.getX())<=radius&&Math.abs(y-u.getY())<=vertical,"not in reach in "+u.getFieldId());
 }
 private void portal(User u,int wanted) throws Exception {
  var p=u.getField().getMapInfo().getPortalInfos().stream().filter(x->x.getDestinationFieldId()==wanted && (x.getScript()==null||x.getScript().isEmpty())).findFirst().orElseThrow(()->new IllegalStateException("missing portal "+u.getFieldId()+" -> "+wanted));
  walk(u,p.getX(),p.getY(),27);
  transfer(u,0,p.getPortalName());ready(u,wanted);say(u,"portal "+p.getPortalName());
 }
 private void attack(User u,Mob m) throws Exception {
  var a=new Attack(OutHeader.UserMeleeAttack);a.mask=0x11;a.attackSpeed=6;a.actionAndDir=(short)(ActionType.SWINGT1.getValue()|(m.getX()<u.getX()?0x8000:0));a.userX=(short)u.getX();a.userY=(short)u.getY();
  var t=new AttackInfo();t.mob=m;t.mobId=m.getId();t.hitX=(short)m.getX();t.hitY=(short)m.getY();a.getAttackInfo().add(t);action(u,()->AttackHandler.handleAutomatedAttack(u,a));
 }
 private void earnFare(User u) throws Exception {
   var pio=u.getField().getNpcPool().getBy(n->"Pio".equals(StringProvider.getNpcName(n.getTemplateId()))).orElseThrow();
   var q=QuestProvider.getQuestInfo(1008).orElseThrow();
   var items=new LinkedHashMap<Integer,Integer>();
   for(var check:q.getCompleteChecks())if(check instanceof kinoko.provider.quest.check.QuestItemCheck itemCheck)
     for(var item:itemCheck.getItems())if(item.getCount()>0)items.put(item.getItemId(),item.getCount());
   check(!items.isEmpty(),"Pio must require actual items");
   
   walk(u,pio.getX(),pio.getY(),30);
   quest(u,1008,1,pio.getTemplateId());
   check(u.getCharacterData().getQuestManager().getQuestRecord(1008).map(qr->qr.getState()==kinoko.world.quest.QuestState.PERFORM).orElse(false),"Pio quest did not start");
   int attempts=0;
   long cratesDeadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(2);
   while(attempts<10 && !q.canCompleteQuest(u) && System.nanoTime()<cratesDeadline){
    var pool=u.getField().getReactorPool();
    var crates=new ArrayList<kinoko.world.field.reactor.Reactor>();
    pool.forEach(r->{if(!r.isLastState() && r.getAction()!=null && r.getAction().startsWith("mBoxItem"))crates.add(r);});
    if(crates.isEmpty()){pause(500);continue;}
    crates.sort(Comparator.comparingDouble(r->Math.hypot(u.getX()-r.getX(),u.getY()-r.getY())));
    var box=crates.getFirst();attempts++;
    walk(u,box.getX(),box.getY(),45);
    int hits=0;
    while(!box.isLastState() && pool.getById(box.getId()).isPresent() && hits<6) {
      action(u,()->{if(!box.isLastState() && pool.getById(box.getId()).orElse(null)==box) CrewActions.hitBox(u,box);});
      hits++;pause(750);
    }
    pause(1000);
    
    var drops=new ArrayList<kinoko.world.field.drop.Drop>();
    u.getField().getDropPool().forEach(d->{if(d.getItem()!=null&&items.containsKey(d.getItem().getItemId())&&d.canPickUp(u))drops.add(d);});
    for(var drop:drops){walk(u,drop.getX(),drop.getY(),20);action(u,()->CrewActions.pickUp(u,drop));}
    
   }
   check(q.canCompleteQuest(u),"Pio materials still missing after "+attempts+" attempted crates");
   walk(u,pio.getX(),pio.getY(),30);quest(u,1008,2,pio.getTemplateId());
   check(u.getInventoryManager().getMoney()>=200,"native Pio reward not received");say(u,"earned Pio fare");
 }
 private void quest(User u,int id,int action,int npc) throws Exception {
   var p=OutPacket.of();p.encodeByte(action);p.encodeShort(id);p.encodeInt(npc);p.encodeInt(0);p.encodeShort(u.getX());p.encodeShort(u.getY());if(action==2)p.encodeInt(-1);
   action(u,()->kinoko.handler.user.UserHandler.handleUserQuestRequest(u,new NioBufferInPacket(p.getData())));
 }


 private void trainIsland(User u) throws Exception{
   var lucas=u.getField().getNpcPool().getByTemplateId(12000).orElseThrow();
   var chief=QuestProvider.getQuestInfo(1040).orElseThrow();
   walk(u,lucas.getX(),lucas.getY(),30); 
   check(chief.canStartQuest(u),"Chief's Introduction not yet eligible");
   quest(u,1040,1,12000);
   portal(u,1010000);
   for(int i=0;i<4;i++){
     int id=1041+i;var q=QuestProvider.getQuestInfo(id).orElseThrow();
     var mai=u.getField().getNpcPool().getByTemplateId(12100).orElseThrow();
     walk(u,mai.getX(),mai.getY(),30);
     check(q.canStartQuest(u),"Mai's training "+id+" not yet eligible");
     quest(u,id,1,12100);
     check(u.getQuestManager().hasQuestStarted(id),"Mai quest did not start "+id);
     var p=u.getField().getPortalByName("in00").orElseThrow();walk(u,p.getX(),p.getY(),25);
     var packet=OutPacket.of();packet.encodeByte(u.getFieldKey());packet.encodeString(p.getPortalName());packet.encodeShort(u.getX());packet.encodeShort(u.getY());
     action(u,()->kinoko.handler.user.UserHandler.handleUserPortalScriptRequest(u,new NioBufferInPacket(packet.getData())));
     ready(u,1010100+i*100);say(u,"Mai room "+id);
     var check=q.getCompleteChecks().stream().filter(c->c instanceof kinoko.provider.quest.check.QuestMobCheck).findFirst().orElseThrow();
     var mobIds=((kinoko.provider.quest.check.QuestMobCheck)check).getMobs().stream().map(m->m.getMobId()).collect(java.util.stream.Collectors.toSet());
     var itemIds=new HashSet<Integer>();
     for(var ch:q.getCompleteChecks())if(ch instanceof kinoko.provider.quest.check.QuestItemCheck ii)ii.getItems().forEach(it->{if(it.getCount()>0)itemIds.add(it.getItemId());});
     for(int count=0; count<24&&!q.canCompleteQuest(u);count++) killOne(u,mobIds,itemIds);
     check(q.canCompleteQuest(u),"Mai requirements remain incomplete: "+id);
     portal(u,1010000);
     mai=u.getField().getNpcPool().getByTemplateId(12100).orElseThrow();walk(u,mai.getX(),mai.getY(),30);
     quest(u,id,2,12100);
     check(u.getQuestManager().hasQuestCompleted(id),"Mai turn-in failed "+id);say(u,"completed Mai "+id);
   }
   portal(u,1000000);lucas=u.getField().getNpcPool().getByTemplateId(12000).orElseThrow();walk(u,lucas.getX(),lucas.getY(),30);
   check(chief.canCompleteQuest(u),"Chief's Introduction not ready after Mai");quest(u,1040,2,12000);say(u,"Lucas turn-in");
   check(u.getLevel()>=8,"level 8 not yet earned after the chosen quests");
   portal(u,1010000);portal(u,1020000);portal(u,2000000);
   var shanks=u.getField().getNpcPool().getByTemplateId(22000).orElseThrow();walk(u,shanks.getX(),shanks.getY(),30);
   action(u,()->check(CrewActions.talk(u,22000),"Shanks dialogue did not submit"));ready(u,2010000);say(u,"Shanks boarded");
   pause(5200);transfer(u,104000000,"");ready(u,104000000);say(u,"arrived Lith Harbor");
 }
 private void killOne(User u,Set<Integer> ids,Set<Integer> items) throws Exception {

   Mob m=null;long end=System.nanoTime()+32_000_000_000L;
   while(m==null&&System.nanoTime()<end){
    var mobs=new ArrayList<Mob>();u.getField().getMobPool().forEach(v->{if(v.getHp()>0&&ids.contains(v.getTemplateId()))mobs.add(v);});
    m=mobs.stream().filter(v->pose(u,v.getX(),v.getY(),75,55)>=0).min(Comparator.comparingDouble(v->Math.hypot(u.getX()-v.getX(),u.getY()-v.getY()))).orElse(null);
    if(m==null)pause(250);
   }
   check(m!=null,"no natural spawn "+ids+" in "+u.getFieldId());
   walk(u,m.getX(),m.getY(),75,55);int swings=0;
   while(m.getHp()>0&&swings<35&&u.getHp()>0){
     if(Math.abs(m.getX()-u.getX())>85||Math.abs(m.getY()-u.getY())>55)walk(u,m.getX(),m.getY(),75,55);
     attack(u,m);swings++;pause(680);
   }
   check(m.getHp()==0,"starter attack stopped progressing against "+m.getTemplateId());
   var drops=new ArrayList<kinoko.world.field.drop.Drop>();int mobX=m.getX(),mobY=m.getY();
   u.getField().getDropPool().forEach(d->{if(d.getItem()!=null&&items.contains(d.getItem().getItemId())&&d.canPickUp(u)&&Math.abs(d.getX()-mobX)<110&&Math.abs(d.getY()-mobY)<55)drops.add(d);});
   for(var d:drops)if(pose(u,d.getX(),d.getY(),25,32)>=0){walk(u,d.getX(),d.getY(),25,32);action(u,()->CrewActions.pickUp(u,d));}
 }

}
