package kinoko.script.party;

import kinoko.provider.SkillProvider;
import kinoko.script.common.Script;
import kinoko.script.common.ScriptHandler;
import kinoko.script.common.ScriptManager;
import kinoko.server.ServerConfig;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.field.Field;
import kinoko.world.field.npc.Npc;
import kinoko.world.field.reactor.Reactor;
import kinoko.world.user.User;
import kinoko.world.user.stat.CharacterTemporaryStat;

import java.util.Map;

/** The two native skill rooms, their yielding boxes and timed Card Key doors. */
public final class MagatiaSpecialLab extends ScriptHandler {
    static final int MAIN=200,LEFT=201,RIGHT=202,OFFICE=203;
    static final int LEFT_KEY_DOOR=2618002,RIGHT_KEY_DOOR=2618001,LEFT_OUT=2618003,RIGHT_OUT=2618004;
    static final int FILE_GATE=2618007,ALCADNO_FILE=4001134,ZENUMIST_FILE=4001135;
    private MagatiaSpecialLab() {}

    static void talk(ScriptManager sm,Instance instance) {
        var user=sm.getUser();
        int option=sm.askMenu("Collect Card Keys to open the side doors. Bring both Experiment Files back.",
                Map.of(0,"Hand in both Experiment Files",1,"Give the letter",2,"Leave the laboratory"));
        if(MagatiaPQ.run(sm.getField(),user)!=instance)return;
        if(option==2){sm.warp(MagatiaPQ.base(instance)+700,"sp");return;}
        if(option==1){
            int letter=MagatiaPQ.base(instance)==926100000?MagatiaPQ.JULIET_LETTER:MagatiaPQ.ROMEO_LETTER;
            if(instance.getVariable("magatia_letter").isEmpty()&&sm.removeItem(letter,1)){
                instance.setVariable("magatia_letter","1");
                sm.sayOk("Thank you for finding the letter.");
            }else sm.sayOk("A matching letter is needed.");
            return;
        }
        if(option!=0||!user.isPartyBoss())return;
        if(instance.getVariable("magatia_files").isPresent())return;
        if(!user.getInventoryManager().hasItem(ALCADNO_FILE,1)||!user.getInventoryManager().hasItem(ZENUMIST_FILE,1)){
            sm.sayOk("The leader must bring one file from each room.");return;
        }
        if(!sm.removeItem(ALCADNO_FILE,1)||!sm.removeItem(ZENUMIST_FILE,1))return;
        instance.setVariable("magatia_files","1");
        var gate=sm.getField().getReactorPool().getByTemplateId(FILE_GATE).orElseThrow();
        gate.setState(1);
        sm.getField().getReactorPool().hitReactor(user,gate,0);
        sm.addExpAll(ServerConfig.applyPqExpRate(20_000));
    }

    public static void onDoorChange(Field field,User user,Reactor door) {
        if(!(field.getFieldStorage() instanceof InstanceFieldStorage storage))return;
        var instance=storage.getInstance();
        int base=MagatiaPQ.base(instance),id=door.getTemplateId();
        if(base==0||field.getFieldId()!=base+MAIN||door.getState()!=1||(id!=LEFT_KEY_DOOR&&id!=RIGHT_KEY_DOOR))return;
        int side=id==LEFT_KEY_DOOR?LEFT:RIGHT;
        var room=instance.getFieldStorage().getFieldById(base+side).orElseThrow();
        var inner=room.getReactorPool().getByTemplateId(side==LEFT?LEFT_OUT:RIGHT_OUT).orElseThrow();
        inner.setState(1);
        room.getReactorPool().hitReactor(user,inner,0);
    }

    static boolean leftQualified(User user) {
        var stats=user.getSecondaryStat();
        return stats.getJump()+Math.max(0,stats.getOption(CharacterTemporaryStat.Jump).nOption)>=120
                ||user.getSkillLevel(4101004)>=20||user.getSkillLevel(4201003)>=20||user.getSkillLevel(14101003)>=20;
    }
    static boolean rightQualified(User user) {
        for(int id:new int[]{2101002,2201002,2301001,22101001}) {
            var skill=SkillProvider.getSkillInfoById(id).orElse(null);
            if(skill!=null && user.getSkillLevel(id)>=skill.getMaxLevel())return true;
        }
        return false;
    }
    @Script("rnj3_in0") public static void rLeft(ScriptManager sm) {enter(sm,LEFT);}
    @Script("jnr3_in0") public static void jLeft(ScriptManager sm) {enter(sm,LEFT);}
    @Script("rnj3_in1") public static void rRight(ScriptManager sm) {enter(sm,RIGHT);}
    @Script("jnr3_in1") public static void jRight(ScriptManager sm) {enter(sm,RIGHT);}
    private static void enter(ScriptManager sm,int side) {
        var user=sm.getUser();
        var field=sm.getField();
        var instance=MagatiaPQ.run(field,user);
        if(instance==null||field.getFieldId()!=MagatiaPQ.base(instance)+MAIN)return;
        if(!field.getReactorPool().getByTemplateId(side==LEFT?LEFT_KEY_DOOR:RIGHT_KEY_DOOR).map(Reactor::isLastState).orElse(false)){
            sm.message("Drop one Card Key in front of this door.");return;
        }
        if(side==LEFT?!leftQualified(user):!rightQualified(user)){
            sm.message(side==LEFT?"The left room needs max Haste or 120% Jump.":"The right room needs max Teleport.");return;
        }
        var room=instance.getFieldStorage().getFieldById(MagatiaPQ.base(instance)+side).orElseThrow();
        if(room.getUserPool().getCount()>0){sm.message("A teammate is already searching this room.");return;}
        sm.warp(room.getFieldId(),"sp");
    }
    @Script("rnj_201_0") public static void rLeftOut(ScriptManager sm) {leave(sm,LEFT);}
    @Script("jnr_201_0") public static void jLeftOut(ScriptManager sm) {leave(sm,LEFT);}
    @Script("rnj_202") public static void rRightOut(ScriptManager sm) {leave(sm,RIGHT);}
    @Script("jnr_202") public static void jRightOut(ScriptManager sm) {leave(sm,RIGHT);}
    private static void leave(ScriptManager sm,int side) {
        var instance=MagatiaPQ.run(sm.getField(),sm.getUser());
        if(instance==null||sm.getFieldId()!=MagatiaPQ.base(instance)+side)return;
        if(!sm.getField().getReactorPool().getByTemplateId(side==LEFT?LEFT_OUT:RIGHT_OUT).map(Reactor::isLastState).orElse(false)){
            sm.message("Ask a teammate to reopen this door with a Card Key.");return;
        }
        sm.warp(MagatiaPQ.base(instance)+MAIN,side==LEFT?"in00":"in01");
    }
    @Script("rnjItem0") public static void rightFile(ScriptManager sm) {box(sm,RIGHT,2612001,ZENUMIST_FILE);}
    @Script("rnjItem1") public static void leftFile(ScriptManager sm) {box(sm,LEFT,2612002,ALCADNO_FILE);}
    @Script("rnjItem2") public static void emptyBox(ScriptManager sm) {}
    private static void box(ScriptManager sm,int side,int template,int item) {
        var user=sm.getUser();
        var instance=MagatiaPQ.run(sm.getField(),user);
        if(instance==null||sm.getFieldId()!=MagatiaPQ.base(instance)+side
                ||!(sm.getSource() instanceof Reactor box)||box.getTemplateId()!=template||!box.isLastState())return;
        String key="magatia_file_drop_"+item;
        if(instance.getVariable(key).isPresent())return;
        instance.setVariable(key,"1");
        MagatiaPQ.dropForParty(sm.getField(),box,user,item);
    }

    @Script("rnj3_out") public static void rOffice(ScriptManager sm){office(sm);}
    @Script("jnr3_out") public static void jOffice(ScriptManager sm){office(sm);}
    private static void office(ScriptManager sm){
        var user=sm.getUser();
        var instance=MagatiaPQ.run(sm.getField(),user);
        if(instance==null||sm.getFieldId()!=MagatiaPQ.base(instance)+MAIN)return;
        if(!user.isPartyBoss()||instance.getVariable("magatia_files").isEmpty()
                ||sm.getField().getUserPool().getPartyMembers(user.getPartyId()).size()!=4){
            sm.message("Return both files and regroup before the leader uses the door.");return;
        }
        int office=MagatiaPQ.base(instance)+OFFICE;
        MagatiaPuzzles.prepareOffice(instance,instance.getFieldStorage().getFieldById(office).orElseThrow());
        sm.partyWarp(office,"sp");
        MagatiaPQ.showStageBannerAfterWarp(instance, office);
    }
}
