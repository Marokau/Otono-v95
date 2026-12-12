package kinoko.script.party;

import kinoko.packet.field.FieldPacket;
import kinoko.packet.field.MassacrePacket;
import kinoko.provider.MobProvider;
import kinoko.provider.map.LifeType;

import kinoko.script.common.Script;
import kinoko.script.common.ScriptHandler;
import kinoko.script.common.ScriptManager;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.field.Field;
import kinoko.world.field.mob.Mob;
import kinoko.world.user.User;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.WeakHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

/** Native entry and server progression preview. Not advertised in the normal launcher. */
public final class PyramidPQ extends ScriptHandler {
    private static final List<Integer> PREVIEW_TIMERS=List.of(120,180,180,180,180); // fifth-stage duration is provisional
    private static final int RETURN_GRACE_SECONDS=120;
    private static final int BONUS_MENU_OFFSET=20;
    private static final Map<Instance,Session> sessions=new WeakHashMap<>();

    private static final boolean PREVIEW_ENABLED=Boolean.getBoolean("otono.preview.pyramid");
    private static final boolean TRY_NATIVE_UI=Boolean.getBoolean("otono.preview.pyramid.nativeUi");

    static boolean previewEnabled(){return PREVIEW_ENABLED;}

    public static boolean isRageSkill(int skillId){
        return switch(skillId){case 1020,10001020,20001020,20011020,30001020 -> true;default -> false;};
    }

    private static boolean isScoringMob(Mob mob){
        int id=mob.getTemplateId();
        return (id>=9700004&&id<=9700018)||(id>=9700024&&id<=9700028);
    }

    public static boolean tryRage(User user,int skillId){
        if(!PREVIEW_ENABLED||!isRageSkill(skillId)||user.getHp()<=0||user.getField()==null)return false;
        int job=user.getJob();
        int expected=job>=3000?30001020:job==2001||job/100==22?20011020:
                job>=2000?20001020:job>=1000?10001020:1020;
        if(skillId!=expected)return false;
        var field=user.getField();
        var session=find(field);
        if(session==null||!session.eligible(user))return false;
        var targets=new ArrayList<Mob>();
        field.getMobPool().forEach(mob->{
            if(mob.getHp()>0&&(isScoringMob(mob)||mob.getTemplateId()==PyramidCatalog.PHARAOH_YETI))
                targets.add(mob);
        });
        if(targets.isEmpty()||!session.run.spendRage(field.getFieldId(),user.getCharacterId(),Instant.now()))return false;
        for(var mob:targets)mob.damage(user,mob.getHp(),0,Mob.DamageSource.MASSACRE_RAGE);
        return true;
    }

    public static boolean protectYeti(Mob mob,User attacker,boolean summon){
        if(!PREVIEW_ENABLED||mob.getTemplateId()!=PyramidCatalog.PHARAOH_YETI)return false;
        var session=find(mob.getField());
        if(session==null)return false;
        if(!summon&&session.eligible(attacker)&&attacker.getField()==mob.getField()&&attacker.getHp()>0)
            session.run.miss(mob.getField().getFieldId(),attacker.getCharacterId(),Instant.now());
        return true;
    }

    @Script("nets_in")
    public static void sahelDoor(ScriptManager sm){
        if(sm.getFieldId()!=PyramidCatalog.SAHEL_3)return;
        sm.playPortalSE();
        sm.warp(PyramidCatalog.LOBBY,"out00");
    }

    @Script("piramid_in00")
    public static void lobbyDoor(ScriptManager sm){
        if(sm.getFieldId()==PyramidCatalog.LOBBY)duarte(sm);
    }

    @Script("piramid_Chat00")
    public static void lobbyNotice(ScriptManager sm){
        if(sm.getFieldId()==PyramidCatalog.LOBBY&&previewEnabled())
            sm.message("Speak to Duarte to choose a Pyramid difficulty.");
    }

    @Script("dooat")
    public static void duarte(ScriptManager sm){
        var user=sm.getUser();
        if(user.isAutomated()||user.getField()!=sm.getField()||user.getHp()<=0)return;
        var session=find(sm.getField());
        if(session!=null){
            visitDuarteInside(sm,session);
            return;
        }
        if(sm.getFieldId()!=PyramidCatalog.LOBBY)return;
        if(!previewEnabled()){
            sm.sayOk("Nett's Pyramid is not available in this build.");
            return;
        }
        var choices=new TreeMap<Integer,String>();
        var modes=PyramidCatalog.Mode.values();
        for(var mode:modes){
            if(!mode.accepts(user.getLevel()))continue;
            var label=title(mode)+" (levels "+mode.minimum+"-"+mode.maximum+")";
            choices.put(mode.ordinal(),label+" - solo");
            if(user.isPartyBoss())choices.put(mode.ordinal()+modes.length,label+" - party");
        }
        for(var mode:modes){
            if(sm.hasItem(PyramidCatalog.bonusGem(mode)))
                choices.put(BONUS_MENU_OFFSET+mode.ordinal(),"Redeem a "+title(mode)+" bonus gem");
        }
        if(choices.isEmpty()){
            sm.sayOk("Duarte accepts solo adventurers and parties of up to four at level 40 or higher.");
            return;
        }
        int choice=sm.askMenu("Nett's Pyramid test run. Survive each timer without running out of ACT. "
                +"Success rank and EXP are not enabled in this preview.",choices);
        if(!choices.containsKey(choice))return;
        if(choice>=BONUS_MENU_OFFSET){
            PyramidBonus.open(sm,modes[choice-BONUS_MENU_OFFSET],true);
            return;
        }
        enter(sm,modes[choice%modes.length],choice>=modes.length);
    }

    private static String title(PyramidCatalog.Mode mode){
        var s=mode.name();
        return s.charAt(0)+s.substring(1).toLowerCase(java.util.Locale.ROOT);
    }

    private static void visitDuarteInside(ScriptManager sm,Session session){
        var user=sm.getUser();
        if(!session.eligible(user))return;
        boolean result=sm.getFieldId()==session.resultMap;
        var text=result?session.resultText(user):"Stage "+session.run.stage()+". ACT "+session.run.act()
                +"/"+session.run.capacity()+".";
        if(result&&session.run.status()==PyramidRun.Status.CLEARED){
            int who=user.getCharacterId();
            var choices=new TreeMap<Integer,String>();
            if(!session.bonusClaimed.contains(who)){
                choices.put(0,"Enter the one-minute solo bonus now");
                choices.put(1,"Take a gem and do the bonus later");
            }
            choices.put(2,"Return to Pyramid Dunes");
            int choice=sm.askMenu(text,choices);
            if(!choices.containsKey(choice)||user.getField()!=sm.getField()||user.getHp()<=0
                    ||!session.eligible(user))return;
            if(choice==2){sm.warp(PyramidCatalog.LOBBY,"sp");return;}
            if(!session.bonusClaimed.add(who))return;
            boolean ok=false;
            try{
                if(choice==0)ok=PyramidBonus.open(sm,session.mode,false);
                else{
                    ok=sm.addItem(PyramidCatalog.bonusGem(session.mode),1);
                    if(ok)sm.warp(PyramidCatalog.LOBBY,"sp");
                    else sm.sayOk("Make room in your Etc inventory before taking the gem.");
                }
            }finally{
                if(!ok)session.bonusClaimed.remove(who);
            }
            return;
        }
        if(sm.askYesNo(text+"\r\nDo you want to return to Pyramid Dunes?")&&user.getField()==sm.getField())
            sm.warp(PyramidCatalog.LOBBY,"sp");
    }

    private static void enter(ScriptManager sm,PyramidCatalog.Mode mode,boolean party){
        var leader=sm.getUser();
        var lobby=sm.getField();
        if(leader.getField()!=lobby||lobby.getFieldId()!=PyramidCatalog.LOBBY||leader.getHp()<=0
                ||lobby.getFieldStorage() instanceof InstanceFieldStorage)return;
        int partyId=party?leader.getPartyId():0;
        if(party&&(!leader.isPartyBoss()||partyId==0)){
            sm.sayOk("Ask the party leader to register.");return;
        }
        var members=party?lobby.getUserPool().getPartyMembers(partyId):List.of(leader);
        if((party&&members.size()<2)||!members.contains(leader)
                ||members.stream().anyMatch(member->member.getField()!=lobby||member.getHp()<=0||member.isAutomated())
                ||!PyramidCatalog.accepts(mode,members.stream().map(User::getLevel).toList())){
            sm.sayOk(party?"Bring two to four living players in the chosen level range to Pyramid Dunes."
                    :"You do not meet this mode's level requirement.");
            return;
        }
        var family=party?PyramidCatalog.Family.PARTY:PyramidCatalog.Family.SOLO;
        var maps=new ArrayList<>(PyramidCatalog.stages(family,mode));
        maps.add(PyramidCatalog.resultMap(mode));
        int time=PREVIEW_TIMERS.stream().mapToInt(Integer::intValue).sum()+RETURN_GRACE_SECONDS;
        var node=leader.getConnectedServer();
        var instance=node.createInstance(maps,PyramidCatalog.LOBBY,time).orElse(null);
        if(instance==null){sm.sayOk("The Pyramid instance could not be opened.");return;}
        var first=instance.getFieldStorage().getFieldById(maps.getFirst()).orElseThrow();
        var entrance=first.getPortalByName("sp").orElseThrow();
        var roster=members.stream().map(User::getCharacterId).collect(Collectors.toUnmodifiableSet());
        var session=new Session(family,mode,roster,partyId,Instant.now(),PREVIEW_TIMERS);
        session.install(instance);
        for(var member:members)member.warp(first,entrance,false,false);
        session.ready=true;
    }

    @Script("killing_MapSetting")
    public static void stageEntrance(ScriptManager sm){
        var session=find(sm.getField());
        if(session!=null&&session.eligible(sm.getUser())&&session.run.fieldId()==sm.getFieldId())
            session.showClock(sm.getUser(),Instant.now());
    }

    @Script("Massacre_first")
    public static void intro(ScriptManager sm){
        var session=find(sm.getField());
        if(session!=null&&session.eligible(sm.getUser())&&session.run.fieldId()==sm.getFieldId())
            sm.message("Survive until the clock reaches zero. Defeating monsters restores ACT.");
    }

    @Script("Massacre_result")
    public static void result(ScriptManager sm){
        var session=find(sm.getField());
        if(session!=null&&session.resultMap==sm.getFieldId()&&session.eligible(sm.getUser())){
            sm.getUser().write(FieldPacket.clock(0));
            if(TRY_NATIVE_UI&&session.run.status()==PyramidRun.Status.EXHAUSTED)
                sm.getUser().write(MassacrePacket.result(4,0));
            sm.message(session.resultText(sm.getUser()));
        }
    }

    static synchronized Session find(Field field){
        if(!(field.getFieldStorage() instanceof InstanceFieldStorage storage))return null;
        return sessions.get(storage.getInstance());
    }

    static final class Session {
        final PyramidRun run;
        final PyramidCatalog.Mode mode;
        final int resultMap,partyId;
        final Set<Integer> bonusClaimed=new java.util.HashSet<>();
        final Set<Integer> roster;
        private final Map<Integer,Byte> shownClock=new HashMap<>();
        private record Hud(int stage,int correction,PyramidAct.Score score){}
        private final Map<Integer,Hud> shownHud=new HashMap<>();
        private boolean resultSent, rosterSeen;
        private final Instant started;
        private final List<Integer> stageMaps;
        private int waveMap;
        private Instant nextWave;
        volatile boolean ready;

        Session(PyramidCatalog.Family family,PyramidCatalog.Mode mode,Set<Integer> roster,int partyId,Instant now,
                List<Integer> stageSeconds){
            this.roster=Set.copyOf(roster);this.partyId=partyId;this.mode=mode;resultMap=PyramidCatalog.resultMap(mode);started=now;
            stageMaps=PyramidCatalog.stages(family,mode);
            run=new PyramidRun(family,mode,this.roster,stageSeconds,now);
        }

        void install(Instance instance){
            synchronized(PyramidPQ.class){sessions.put(instance,this);}
            for(int id:stageMaps)instance.getFieldStorage().getFieldById(id).orElseThrow().setMobSpawn(false);
            instance.setMobDefeatedHandler(this::defeated);
            instance.setUpdateHandler(current->update(current,Instant.now()));
        }

        boolean eligible(User user){
            return roster.contains(user.getCharacterId())&&(partyId==0||partyId==user.getPartyId());
        }

        private void defeated(Mob mob){
            if(!isScoringMob(mob)||mob.getFinishingDamageSource()==Mob.DamageSource.SUMMON)return;
            var field=mob.getField();
            // Apply score only for an actual, registered player defeat in this instance and stage.
            field.getUserPool().getById(mob.getFinishingAttackerId()).filter(this::eligible)
                    .ifPresent(user->{
                        int chance=MobProvider.getMassacreCoolChance(mob.getTemplateId());
                        boolean cool=chance>0&&ThreadLocalRandom.current().nextInt(100)<chance;
                        run.defeat(field.getFieldId(),user.getCharacterId(),mob.getId(),cool,Instant.now());
                    });
        }

        void showClock(User user,Instant now){
            long millis=Math.max(0,Duration.between(now,run.deadline()).toMillis());
            user.write(FieldPacket.clock((int)((millis+999)/1000)));
            shownClock.put(user.getCharacterId(),user.getFieldKey());
            shownHud.remove(user.getCharacterId());
        }

        void update(Instance instance,Instant now){
            if(!ready||resultSent)return;
            var field=instance.getFieldStorage().getFieldById(run.fieldId()).orElseThrow();
            var users=instance.getUsers().stream().filter(u->u.getField()==field).toList();
            var living=users.stream().filter(this::eligible).filter(u->u.getHp()>0).toList();
            rosterSeen|=!living.isEmpty();
            if(living.isEmpty()&&(rosterSeen||!now.isBefore(started.plusSeconds(5))))run.abandon();
            boolean changed=run.tick(now);
            if(run.status()!=PyramidRun.Status.RUNNING){
                field.setMobSpawn(false);
                resultSent=true;
                var result=instance.getFieldStorage().getFieldById(resultMap).orElseThrow();
                var entrance=result.getPortalByName("sp").orElseThrow();
                for(var user:users)if(eligible(user)&&user.getHp()>0)user.warp(result,entrance,false,false);
                return;
            }
            if(changed){
                field.setMobSpawn(false);
                var next=instance.getFieldStorage().getFieldById(run.fieldId()).orElseThrow();
                var entrance=next.getPortalByName("sp").orElseThrow();
                for(var user:living)user.warp(next,entrance,false,false);
                shownClock.clear();
                return;
            }
            if(!living.isEmpty())spawnWave(field,now);
            for(var user:living){
                var previous=shownClock.get(user.getCharacterId());
                if(previous==null||previous!=user.getFieldKey())showClock(user,now);
                if(TRY_NATIVE_UI)showNativeHud(user);
            }
        }

        private void showNativeHud(User user){
            int who=user.getCharacterId();
            var hud=new Hud(run.stage(),run.gaugeCorrection(),run.score(who));
            var previous=shownHud.put(who,hud);
            if(hud.equals(previous))return;
            if(previous==null||previous.stage()!=hud.stage()){
                user.write(MassacrePacket.session("party",partyId==0?0:1));
                user.write(MassacrePacket.session("laststage",hud.stage()-1));
            }
            if(previous==null||previous.score().kills()!=hud.score().kills())
                user.write(MassacrePacket.session("hit",hud.score().kills()));
            if(previous==null||previous.score().coolHits()!=hud.score().coolHits())
                user.write(MassacrePacket.session("cool",hud.score().coolHits()));
            if(previous==null||previous.score().misses()!=hud.score().misses())
                user.write(MassacrePacket.session("miss",hud.score().misses()));
            if(previous==null||previous.score().availableRage()!=hud.score().availableRage())
                user.write(MassacrePacket.session("skill",hud.score().availableRage()));
            if(previous==null||previous.correction()!=hud.correction())
                user.write(MassacrePacket.gaugeCorrection(hud.correction()));
        }

        private void spawnWave(Field field,Instant now){
            if(waveMap!=field.getFieldId()){
                waveMap=field.getFieldId();
                nextWave=now;
                if(run.stage()>=2){
                    // The installed stage slots lack this obstacle. Preview uses one Yeti at the first native mouth.
                    var mouth=field.getMapInfo().getLifeInfos().stream()
                            .filter(info->info.getLifeType()==LifeType.MOB).findFirst().orElseThrow();
                    var template=MobProvider.getMobTemplate(PyramidCatalog.PHARAOH_YETI).orElseThrow();
                    field.getMobPool().addMob(new Mob(template,null,mouth.getX(),mouth.getY(),mouth.getFh()));
                }
            }
            if(now.isBefore(nextWave))return;
            field.getMobPool().respawnMassacreWave(now,PyramidCatalog.MOB_CAPACITY);
            nextWave=now.plusSeconds(PyramidCatalog.RESPAWN_SECONDS);
        }

        String resultText(User user){
            String outcome=switch(run.status()){
                case CLEARED -> "You survived all five stages.";
                case EXHAUSTED -> "You ran out of ACT.";
                case ABANDONED -> "The run ended when no eligible players remained.";
                case RUNNING -> "The run is still active.";
            };
            var score=run.score(user.getCharacterId());
            return outcome+" Kills: "+score.kills()+", Cool hits: "+score.coolHits()+", misses: "+score.misses()+". Rank and clear EXP are not enabled in this preview.";
        }
    }
}
