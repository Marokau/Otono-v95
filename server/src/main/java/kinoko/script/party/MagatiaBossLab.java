package kinoko.script.party;

import kinoko.packet.field.FieldEffectPacket;
import kinoko.provider.MobProvider;
import kinoko.provider.NpcProvider;
import kinoko.script.common.Script;
import kinoko.script.common.ScriptHandler;
import kinoko.script.common.ScriptManager;
import kinoko.server.ServerConfig;
import kinoko.server.field.Instance;
import kinoko.world.field.Field;
import kinoko.world.field.mob.Mob;
import kinoko.world.field.npc.Npc;

import java.time.Instant;
import java.util.Map;

/** Both native Center Lab versions use the actual escort and boss templates. */
public final class MagatiaBossLab extends ScriptHandler {
    static final int WAIT=400,BOSS=401,RESULT=500,YULETE=600;
    static final int JULIET=9300137,ROMEO=9300138,GUARD=9300150;
    private static final String STARTED="magatia_boss_started", DEFEATED="magatia_boss_defeated", SAVED="magatia_saved";
    private MagatiaBossLab() {}

    @Script("rnj12_in") public static void romeoEnter(ScriptManager sm){enter(sm);}
    @Script("jnr12_in") public static void julietEnter(ScriptManager sm){enter(sm);}
    private static void enter(ScriptManager sm) {
        var user=sm.getUser();
        var instance=MagatiaPQ.run(sm.getField(),user);
        if(instance==null||sm.getFieldId()!=MagatiaPQ.base(instance)+WAIT)return;
        if(!user.isPartyBoss()||!MagatiaPuzzles.tunnelsCleared(instance)
                ||sm.getField().getUserPool().getPartyMembers(user.getPartyId()).size()!=4){
            sm.message("All four members must finish their tunnels and regroup here.");return;
        }
        int base=MagatiaPQ.base(instance);
        var boss=instance.getFieldStorage().getFieldById(base+BOSS).orElseThrow();
        if(instance.getVariable("magatia_center_ready").isEmpty()){
            boss.setMobSpawn(false);
            addNpc(boss,base==926100000?2112000:2112010,-365,90);
            instance.setVariable("magatia_center_ready","1");
        }
        sm.partyWarp(base+BOSS,"sp");
        MagatiaPQ.showStageBannerAfterWarp(instance, base + BOSS);
    }

    static boolean angry(Instance instance) {return instance.getVariable("magatia_angry").isPresent();}
    static int bossTemplate(Instance instance) {
        return MagatiaPQ.base(instance)==926100000?(angry(instance)?9300140:9300139):(angry(instance)?9300152:9300151);
    }
    static int escortTemplate(Instance instance){return MagatiaPQ.base(instance)==926100000?JULIET:ROMEO;}
    static int clearExp(boolean saved,boolean angry){return saved?(angry?140_000:105_000):90_000;}
    static int marble(int base){return base==926100000?4001159:4001160;}

    @Script("yurete_mad") public static void talkRomeoYulete(ScriptManager sm){yulete(sm);}
    @Script("yurete2_mad") public static void talkJulietYulete(ScriptManager sm){yulete(sm);}
    private static void yulete(ScriptManager sm){
        var user=sm.getUser();
        var instance=MagatiaPQ.run(sm.getField(),user);
        if(instance==null)return;
        int offset=sm.getFieldId()-MagatiaPQ.base(instance);
        if(offset==MagatiaPuzzles.OFFICE){MagatiaPuzzles.officeTalk(sm,instance);return;}
        if(offset!=BOSS||!user.isPartyBoss()||instance.getVariable(STARTED).isPresent())return;
        if(!sm.askYesNo("Ready to face Frankenroid? Keep Romeo or Juliet alive."))return;
        if(MagatiaPQ.run(sm.getField(),user)!=instance||instance.getVariable(STARTED).isPresent())return;
        var field=sm.getField();
        var escort=field.getMapInfo().getLifeInfos().stream().filter(l->l.getTemplateId()==escortTemplate(instance))
                .findFirst().orElseThrow();
        var enemy=spawnAt(field,bossTemplate(instance),240,90);
        if(enemy==null){sm.message("The boss could not be loaded.");return;}
        var friend=new Mob(MobProvider.getMobTemplate(escort.getTemplateId()).orElseThrow(),null,escort.getX(),escort.getY(),escort.getFh());
        field.getMobPool().addMob(friend);
        instance.setVariable(STARTED,"1");
        instance.setVariable("magatia_guard_next","0");
        addGuards(instance,field,Instant.now());
    }

    static void update(Instance instance) {
        int base=MagatiaPQ.base(instance);
        if(base==0)return;
        var now=Instant.now();
        for(var user:instance.getUsers()){
            int offset=user.getFieldId()-base;
            if(user.getHp()>0 && (offset==MagatiaSpecialLab.LEFT||offset==MagatiaSpecialLab.RIGHT)){
                String key="magatia_hp_drain_"+user.getCharacterId();
                long cutoff=Long.parseLong(instance.getVariable(key).orElse("0"));
                if(cutoff==0)instance.setVariable(key,Long.toString(now.toEpochMilli()+3000));
                else if(now.toEpochMilli()>=cutoff){user.addHp(-100);instance.setVariable(key,Long.toString(now.toEpochMilli()+3000));}
            }else instance.setVariable("magatia_hp_drain_"+user.getCharacterId(),"0");
        }
        if(instance.getVariable(STARTED).isPresent()&&instance.getVariable(DEFEATED).isEmpty()){
            instance.getFieldStorage().getFieldById(base+BOSS).ifPresent(field->addGuards(instance,field,now));
        }
    }

    private static void addGuards(Instance instance,Field field,Instant now) {
        if(field.getMobPool().getBy(m->m.getTemplateId()==escortTemplate(instance)&&m.getHp()>0).isEmpty())return;
        if(now.toEpochMilli()<Long.parseLong(instance.getVariable("magatia_guard_next").orElse("0")))return;
        var spawns=field.getMapInfo().getLifeInfos().stream().filter(l->l.getTemplateId()==GUARD).toList();
        var guards=new java.util.ArrayList<Mob>();
        field.getMobPool().forEach(m->{if(m.getTemplateId()==GUARD&&m.getHp()>0)guards.add(m);});
        var template=MobProvider.getMobTemplate(GUARD).orElseThrow();
        for(int i=guards.size();i<Math.min(2,spawns.size());i++){
            var spawn=spawns.get(i);
            field.getMobPool().addMob(new Mob(template,null,spawn.getX(),spawn.getY(),spawn.getFh()));
        }
        instance.setVariable("magatia_guard_next",Long.toString(now.toEpochMilli()+3000));
    }

    static void defeated(Instance instance,Mob boss) {
        var field=boss.getField();
        if(instance.getVariable(STARTED).isEmpty()||instance.getVariable(DEFEATED).isPresent()
                ||boss.getTemplateId()!=bossTemplate(instance))return;
        boolean saved=field.getMobPool().getBy(m->m.getTemplateId()==escortTemplate(instance)&&m.getHp()>0).isPresent();
        instance.setVariable(DEFEATED,"1");
        instance.setVariable(SAVED,saved?"1":"0");
        var exits=field.getFieldStorage().getFieldById(MagatiaPQ.base(instance)+RESULT).orElseThrow();
        boolean romeoSide=MagatiaPQ.base(instance)==926100000;
        addNpc(exits,romeoSide?2112008:2112009,-315,90);
        var rehab=field.getFieldStorage().getFieldById(MagatiaPQ.base(instance)+YULETE).orElseThrow();
        if(saved)addNpc(rehab,romeoSide?2112002:2112012,60,-80);
        addNpc(field,romeoSide?2112008:2112009,-230,85);
        field.broadcastPacket(FieldEffectPacket.screen("quest/party/clear"));
    }

    @Script("juliet_dead") public static void julietResult(ScriptManager sm){result(sm);}
    @Script("romio_dead") public static void romeoResult(ScriptManager sm){result(sm);}
    private static void result(ScriptManager sm){
        var user=sm.getUser();
        var instance=MagatiaPQ.run(sm.getField(),user);
        if(instance==null||instance.getVariable(DEFEATED).isEmpty())return;
        int base=MagatiaPQ.base(instance),offset=sm.getFieldId()-base;
        boolean saved=instance.getVariable(SAVED).orElse("").equals("1");
        if(offset==BOSS) {
            if(user.isPartyBoss())sm.partyWarp(base+(saved?YULETE:RESULT),"sp");
            else sm.sayOk("Have the leader speak to me.");
            return;
        }
        if(offset!=RESULT)return;
        var key="magatia_paid_"+user.getCharacterId();
        if(instance.getVariable(key).isEmpty()){
            if(saved&&!sm.addItem(marble(base),1)){
                sm.sayOk("Make room for the society marble.");return;
            }
            instance.setVariable(key,"1");
            sm.addExp(ServerConfig.applyPqExpRate(clearExp(saved,angry(instance))));
        }
        sm.warp(base+700,"sp");
    }

    @Script("yurete_wise") public static void romeoRehab(ScriptManager sm){rehab(sm);}
    @Script("yurete2_wise") public static void julietRehab(ScriptManager sm){rehab(sm);}
    private static void rehab(ScriptManager sm) {
        var user=sm.getUser();
        var instance=MagatiaPQ.run(sm.getField(),user);
        if(instance==null||sm.getFieldId()!=MagatiaPQ.base(instance)+YULETE||instance.getVariable(DEFEATED).isEmpty())return;
        if(!user.isPartyBoss()){sm.sayOk("The party leader should speak with me.");return;}
        if(sm.askYesNo("Leave the traces of Yulete and claim your reward?")) {
            sm.partyWarp(MagatiaPQ.base(instance)+RESULT,"sp");
        }
    }

    static Mob spawnAt(Field field,int id,int x,int y) {
        var template=MobProvider.getMobTemplate(id).orElse(null);
        var floor=field.getFootholdBelow(x,y).orElse(null);
        if(template==null||floor==null)return null;
        var mob=new Mob(template,null,x,floor.getYFromX(x),floor.getSn());
        field.getMobPool().addMob(mob);
        return mob;
    }

    static void addNpc(Field field,int id,int x,int y) {
        var template=NpcProvider.getNpcTemplate(id).orElseThrow();
        var floor=field.getFootholdBelow(x,y).orElse(null);
        field.getNpcPool().addNpc(new Npc(template,x,floor==null?y:floor.getYFromX(x),x-15,x+15,
                floor==null?0:floor.getSn(),true));
    }
}
