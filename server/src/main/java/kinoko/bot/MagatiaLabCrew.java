package kinoko.bot;

import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.field.Field;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.reactor.Reactor;
import kinoko.world.user.User;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Two researchers recover the actual files while a teammate operates the outside Card Key doors. */
final class MagatiaLabCrew {
    static final int CARD=4001133;
    enum Side {
        HASTE(201,2618002,2618003,2612002,4001134,"in00"),
        TELEPORT(202,2618001,2618004,2612001,4001135,"in01");
        final int offset,outer,inner,box,file;
        final String entrance;
        Side(int offset,int outer,int inner,int box,int file,String entrance) {
            this.offset=offset;this.outer=outer;this.inner=inner;this.box=box;this.file=file;this.entrance=entrance;
        }
    }
    private final User leader,opener;
    private final List<Researcher> researchers;
    private final Set<Integer> operatedDrops=new HashSet<>();
    private final Set<Integer> handedOff=new HashSet<>();
    private final Set<Integer> researchDeaths=new HashSet<>();
    private final java.util.Map<Integer,Long> nextPotionAt=new java.util.HashMap<>();
    private long nextRelease;
    private record Researcher(User user,Side side) {}

    MagatiaLabCrew(User leader,User opener,User thief,User mage) {
        this.leader=leader;this.opener=opener;
        this.researchers=List.of(new Researcher(thief,Side.HASTE),new Researcher(mage,Side.TELEPORT));
    }

    void reset() {operatedDrops.clear();handedOff.clear();researchDeaths.clear();nextPotionAt.clear();nextRelease=0;}

    // The laboratory drains HP independently of hits. Do not defer a potion until a long movement path ends.
    boolean maintainResearcherVitals(User bot,long now) {
        if(bot.getHp()<=0||now<nextPotionAt.getOrDefault(bot.getCharacterId(),0L)
                ||(bot.getHp()>=bot.getMaxHp()/2&&bot.getMp()>=bot.getMaxMp()/5))return false;
        nextPotionAt.put(bot.getCharacterId(),now+1000);
        return CrewActions.potion(bot);
    }

    /** Returns actors with specific work this tick; others are free to fight for more keys. */
    Set<User> update(long now) { return update(now, bot->!maintainResearcherVitals(bot,now), true); }

    Set<User> update(long now,java.util.function.Predicate<User> mayAct) { return update(now,mayAct,false); }

    private Set<User> update(long now,java.util.function.Predicate<User> mayAct,boolean standalone) {
        var main=leader.getField();
        int base=main==null?0:specialLabBase(main.getFieldId());
        if (base==0 || !(main.getFieldStorage() instanceof InstanceFieldStorage storage)
                || storage.getInstance().getVariable("magatia_base").filter(Integer.toString(base)::equals).isEmpty()
                || leader.getPartyId()==0 || !leader.isPartyBoss()) return Set.of();
        var reserved=new HashSet<User>();
        if(!standalone&&!mayAct.test(opener))reserved.add(opener);
        var drops=new ArrayList<Drop>();
        main.getDropPool().forEach(drops::add);
        // Pending consumed keys disappear from this set. A live pending drop must never be picked back up.
        operatedDrops.retainAll(drops.stream().map(Drop::getId).toList());

        for(var researcher:researchers) {
            var bot=researcher.user();var side=researcher.side();
            var inside=storage.getFieldById(base+side.offset).orElse(null);
            if(inside==null) continue;
            if(bot.getField()==inside&&bot.getHp()<=0&&bot.getPartyId()==leader.getPartyId()){
                CrewMotion.cancel(bot);
                if(researchDeaths.add(bot.getCharacterId())){
                    leader.write(kinoko.packet.world.MessagePacket.system(bot.getCharacterName()
                            +" died in the research room. If the file is still missing, leave and restart with a full crew."));
                }
                continue;
            }
            if(!activePartyBot(bot)) continue;
            if(!standalone&&!mayAct.test(bot)){reserved.add(bot);continue;}
            if(bot.getField()==inside) {
                reserved.add(bot);
                if((standalone&&!mayAct.test(bot))||CrewMotion.isMoving(bot)||bot.hasDialog())continue;
                if(count(bot,side.file)>0) {
                    var exit=inside.getPortalByName("out00").orElseThrow();
                    var position=MagatiaLabMotion.advance(bot,exit.getX(),exit.getY(),25,30);
                    if(position!=MagatiaLabMotion.Step.ARRIVED) continue;
                    if(open(inside,side.inner)) CrewActions.portal(bot,"out00");
                    else tryDoor(main,side,now,reserved);
                } else {
                    var file=inside.getDropPool().getBy(d->item(d,side.file)&&d.canPickUp(bot)).orElse(null);
                    if(file!=null) {
                        if(!CrewActions.pickUp(bot,file))MagatiaLabMotion.advance(bot,file.getX(),file.getY(),23,29);
                    } else {
                        var visibleBoxes=new ArrayList<Reactor>();
                        inside.getReactorPool().forEach(r->{
                            if(r.getTemplateId()>=2612001&&r.getTemplateId()<=2612003&&!r.isLastState())visibleBoxes.add(r);
                        });
                        var byDistance=visibleBoxes.stream().sorted(Comparator.comparingInt(r->distance(bot,r.getX(),r.getY()))).toList();
                        for(var box:byDistance) {
                            var step=MagatiaLabMotion.advance(bot,box.getX(),box.getY(),58,36);
                            if(step==MagatiaLabMotion.Step.ARRIVED)CrewActions.hitBox(bot,box);
                            if(step!=MagatiaLabMotion.Step.BLOCKED)break;
                        }
                    }
                }
                continue;
            }
            if(bot.getField()!=main||CrewMotion.isMoving(bot)||bot.hasDialog()) continue;
            if(count(bot,side.file)>0) {
                reserved.add(bot);
                // Use a real floor-level drop next to the leader; the bot must not pick it back up.
                if(closeTo(bot,leader.getX(),leader.getY(),24,30)&&bot.getFoothold()>0) {
                    int before=count(bot,side.file);
                    CrewActions.drop(bot,side.file,1);
                    if(count(bot,side.file)<before) handedOff.add(side.file);
                } else seek(bot,leader.getX(),leader.getY(),24,25);
                continue;
            }
            if(handedOff.contains(side.file)||count(leader,side.file)>0
                    ||drops.stream().anyMatch(d->item(d,side.file))||inside.getUserPool().getCount()>0) continue;
            if(count(opener,CARD)<2 && !open(main,side.outer)) continue;
            var entrance=main.getPortalByName(side.entrance).orElseThrow();
            reserved.add(bot);
            if(!closeTo(bot,entrance.getX(),entrance.getY(),25,40)) {
                seek(bot,entrance.getX(),entrance.getY(),25,40);
                continue;
            }
            if(open(main,side.outer)) CrewActions.portal(bot,side.entrance);
            else tryDoor(main,side,now,reserved);
        }
        // Never take a key pending at one of the door reactors, including keys a player dropped.
        if(activePartyBot(opener)&&opener.getField()==main&&!reserved.contains(opener)&&!CrewMotion.isMoving(opener)
                && !opener.hasDialog()&&count(opener,CARD)<4) {
            for(var drop:drops.stream().filter(d->item(d,CARD)&&d.canPickUp(opener)
                            && !operatedDrops.contains(d.getId())&&!isDoorDeposit(main,d))
                    .sorted(Comparator.comparingInt(d->distance(opener,d.getX(),d.getY()))).toList()) {
                if(CrewActions.pickUp(opener,drop)||seek(opener,drop.getX(),drop.getY(),25,32)) {
                    reserved.add(opener);break;
                }
            }
        }
        return Set.copyOf(reserved);
    }

    private boolean activePartyBot(User bot) {
        return bot.isAutomated() && bot.getPartyId()==leader.getPartyId() && bot.getHp()>0
                && bot.getClient().getUser()==bot && bot.getClient().getChannel().isActive();
    }

    private void tryDoor(Field main,Side side,long now,Set<User> reserved) {
        if(now<nextRelease||!activePartyBot(opener)||opener.getField()!=main||count(opener,CARD)==0
                ||reserved.contains(opener)) return;
        reserved.add(opener);
        if(CrewMotion.isMoving(opener)||opener.hasDialog()) return;
        var door=main.getReactorPool().getByTemplateId(side.outer).orElseThrow();
        if(door.isLastState()||main.getDropPool().getBy(d->item(d,CARD)&&atDoor(door,d.getX(),d.getY())).isPresent()) return;
        int x=door.getX();
        var foothold=main.getFootholdBelow(x,door.getY()-15).orElse(null);
        if(foothold==null) return;
        int y=foothold.getYFromX(x);
        if(!closeTo(opener,x,y,15,11)||opener.getFoothold()<=0) {
            seek(opener,x,y,14,10);return;
        }
        int before=count(opener,CARD);
        CrewActions.drop(opener,CARD,1);
        if(count(opener,CARD)>=before) return;
        main.getDropPool().getBy(d->d.getSource()==opener && item(d,CARD)&&atDoor(door,d.getX(),d.getY()))
                .ifPresent(d->operatedDrops.add(d.getId()));
        nextRelease=now+3500;
    }

    static int specialLabBase(int map) {
        return switch(map){case 926100200->926100000;case 926110200->926110000;default->0;};
    }
    static boolean atDoor(Reactor door,int x,int y) {
        return Math.abs(x-door.getX())<=35 && Math.abs(y-door.getY())<=35;
    }
    static boolean isDoorDeposit(Field field,Drop drop) {
        if(!item(drop,CARD)) return false;
        // A key dropped normally by a player is a Player-source object. Keep valid ground deposits untouched.
        return drop.getSource() instanceof User && java.util.Arrays.stream(Side.values()).anyMatch(side->
                field.getReactorPool().getByTemplateId(side.outer).filter(r->atDoor(r,drop.getX(),drop.getY())).isPresent());
    }
    private static boolean item(Drop drop,int id) {return drop.getItem()!=null&&drop.getItem().getItemId()==id;}
    private static int count(User bot,int item) {return bot.getInventoryManager().getItemCount(item);}
    private static boolean open(Field field,int template) {return field.getReactorPool().getByTemplateId(template).map(Reactor::isLastState).orElse(false);}
    private static int distance(User bot,int x,int y) {return Math.abs(bot.getX()-x)+2*Math.abs(bot.getY()-y);}
    private static boolean closeTo(User user,int x,int y,int rx,int ry) {
        return Math.abs(user.getX()-x)<=rx && Math.abs(user.getY()-y)<=ry;
    }

    static boolean seek(User bot,int x,int y,int rx,int ry) {
        return seek(bot,x,y,rx,ry,null);
    }

    static boolean seek(User bot,int x,int y,int rx,int ry,java.util.function.Predicate<CrewNavigation.Point> pathLimit) {
        return seek(bot,x,y,rx,ry,pathLimit,p->true);
    }

    static boolean seekFiringPosition(User bot, kinoko.world.field.mob.Mob mob) {
        // Only the destination must be within throwing range. A route may start outside it.
        return seek(bot,bot.getX(),bot.getY(),Integer.MAX_VALUE,Integer.MAX_VALUE,null,
                p->CrewClawCombat.inFiringRange(p.x(),p.y(),mob));
    }

    private static boolean seek(User bot,int x,int y,int rx,int ry,
                                java.util.function.Predicate<CrewNavigation.Point> pathLimit,
                                java.util.function.Predicate<CrewNavigation.Point> destination) {
        var graph=KpqRun.navigation(bot);
        var points=graph.points();
        for(int target:MagatiaLabMotion.matchingNodes(points,p->Math.abs(p.x()-x)<=rx&&Math.abs(p.y()-y)<=ry&&destination.test(p))
                .stream().sorted(Comparator.comparingInt(n->Math.abs(x-points.get(n).x())+2*Math.abs(y-points.get(n).y())))
                .limit(16).toList()) {
            var point=points.get(target);
            if(bot.getX()==point.x()&&bot.getY()==point.y()&&bot.getFoothold()==point.foothold()) continue;
            var move=CrewMotion.moveTo(bot,graph,target,pathLimit);
            if(!move.isDone()||(!move.isCompletedExceptionally()&&move.getNow(false))) return true;
        }
        return false;
    }
}
