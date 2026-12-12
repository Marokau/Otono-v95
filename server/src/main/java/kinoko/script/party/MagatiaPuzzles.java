package kinoko.script.party;

import kinoko.provider.NpcProvider;
import kinoko.provider.map.PortalInfo;
import kinoko.script.common.Script;
import kinoko.script.common.ScriptHandler;
import kinoko.script.common.ScriptManager;
import kinoko.server.ServerConfig;
import kinoko.server.field.Instance;
import kinoko.world.field.Field;
import kinoko.world.field.mob.Mob;
import kinoko.world.field.npc.Npc;
import kinoko.world.user.User;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Yulete's office and the four separate, ten-row lab tunnels. */
public final class MagatiaPuzzles extends ScriptHandler {
    static final int OFFICE=203,WAIT=300,FIRST_ROOM=301,LAST_ROOM=304,PRE_BOSS=400;

    static void prepareOffice(Instance instance, Field field) {
        if(instance.getVariable("magatia_office_ready").isPresent())return;
        var template=NpcProvider.getNpcTemplate(MagatiaPQ.base(instance)==926100000?2112000:2112010).orElseThrow();
        int x=270;
        var ground=field.getFootholdBelow(x,180).orElseThrow();
        field.getNpcPool().addNpc(new Npc(template,x,ground.getYFromX(x),x-15,x+15,ground.getSn(),true));
        instance.setVariable("magatia_office_ready","1");
    }

    @Script("rnj6_act") public static void rAlert(ScriptManager sm){alert(sm);}
    @Script("jnr6_act") public static void jAlert(ScriptManager sm){alert(sm);}
    private static void alert(ScriptManager sm) {
        var instance=MagatiaPQ.run(sm.getField(),sm.getUser());
        if(instance==null||sm.getFieldId()!=MagatiaPQ.base(instance)+OFFICE)return;
        officeFight(instance,sm.getField());
    }

    static void officeTalk(ScriptManager sm,Instance instance) {
        var user=sm.getUser();
        var field=sm.getField();
        if(instance.getVariable("magatia_office_started").isPresent())return;
        int option=sm.askMenu("Yulete notices you. What do you say?",Map.of(0,"Confront him",1,"Ask what he is hiding"));
        if(MagatiaPQ.run(field,user)!=instance||instance.getVariable("magatia_office_started").isPresent())return;
        if(option==1 && instance.getVariable("magatia_letter").isPresent() && sm.getSource() instanceof Npc npc
                && user.getX()<=npc.getX() && npc.getX()-user.getX()<=360){
            instance.setVariable("magatia_angry","1");
        }
        officeFight(instance,field);
    }

    static void officeFight(Instance instance,Field field) {
        if(instance.getVariable("magatia_office_started").isPresent())return;
        int count=0;
        for(int i=0;i<18;i++){
            int x=-380+i*39;
            var mob=MagatiaBossLab.spawnAt(field,i%2==0?9300143:9300144,x,150);
            if(mob!=null){instance.setVariable("magatia_office_mob_"+mob.getId(),"1");count++;}
        }
        instance.setVariable("magatia_office_started","1");
        instance.setVariable("magatia_office_alive",Integer.toString(count));
    }

    static void defeated(Instance instance,Mob mob) {
        String key="magatia_office_mob_"+mob.getId();
        if(!instance.getVariable(key).orElse("").equals("1"))return;
        instance.setVariable(key,"0");
        int n=Integer.parseInt(instance.getVariable("magatia_office_alive").orElseThrow());
        instance.setVariable("magatia_office_alive",Integer.toString(n-1));
    }

    static void officeBook(ScriptManager sm,Instance instance,Npc book) {
        var books=new ArrayList<Npc>();
        sm.getField().getNpcPool().forEach(n->{if(n.getTemplateId()==book.getTemplateId())books.add(n);});
        var switchBook=books.stream().max(Comparator.comparingInt(Npc::getX).thenComparingInt(Npc::getId)).orElse(null);
        if(switchBook!=book||!sm.getUser().isPartyBoss()
                ||!instance.getVariable("magatia_office_alive").orElse("-1").equals("0")){
            sm.sayOk("No usable switch here, or the office is not yet cleared.");return;
        }
        if(instance.getVariable("magatia_office_clear").isPresent())return;
        instance.setVariable("magatia_office_clear","1");
        var door=sm.getField().getReactorPool().getByTemplateId(MagatiaPQ.LAB_SWITCH).orElseThrow();
        door.setState(1);
        sm.getField().getReactorPool().hitReactor(sm.getUser(),door,0);
        sm.addExpAll(ServerConfig.applyPqExpRate(20_000));
    }

    @Script("rnj6_out") public static void rOfficeExit(ScriptManager sm){officeExit(sm);}
    @Script("jnr6_out") public static void jOfficeExit(ScriptManager sm){officeExit(sm);}
    private static void officeExit(ScriptManager sm) {
        var instance=MagatiaPQ.run(sm.getField(),sm.getUser());
        if(instance==null||sm.getFieldId()!=MagatiaPQ.base(instance)+OFFICE)return;
        if(!sm.getUser().isPartyBoss()||instance.getVariable("magatia_office_clear").isEmpty()){
            sm.message("Clear the office and find its exit switch.");return;
        }
        sm.partyWarp(MagatiaPQ.base(instance)+WAIT,"sp");
    }

    @Script("rnj4_r1") public static void r1(ScriptManager sm) {room(sm,0);}
    @Script("rnj4_r2") public static void r2(ScriptManager sm) {room(sm,1);}
    @Script("rnj4_r3") public static void r3(ScriptManager sm) {room(sm,2);}
    @Script("rnj4_r4") public static void r4(ScriptManager sm) {room(sm,3);}
    @Script("jnr4_r1") public static void j1(ScriptManager sm) {room(sm,0);}
    @Script("jnr4_r2") public static void j2(ScriptManager sm) {room(sm,1);}
    @Script("jnr4_r3") public static void j3(ScriptManager sm) {room(sm,2);}
    @Script("jnr4_r4") public static void j4(ScriptManager sm) {room(sm,3);}

    static void room(ScriptManager sm,int index) {
        var user=sm.getUser();
        var instance=MagatiaPQ.run(sm.getField(),user);
        if(instance==null||sm.getFieldId()!=MagatiaPQ.base(instance)+WAIT
                ||instance.getVariable("magatia_office_clear").isEmpty())return;
        String player="magatia_room_for_"+user.getCharacterId(),slot="magatia_room_"+index;
        if(instance.getVariable(player).filter(value->!value.equals(Integer.toString(index))).isPresent()
                ||instance.getVariable(slot).filter(value->!value.equals(Integer.toString(user.getCharacterId()))).isPresent()){
            sm.message("Each person must take a different tunnel.");return;
        }
        instance.setVariable(player,Integer.toString(index));
        instance.setVariable(slot,Integer.toString(user.getCharacterId()));
        sm.warp(MagatiaPQ.base(instance)+FIRST_ROOM+index,"sp");
    }

    static int column(long seed,int row,int room) {
        var four=new ArrayList<>(List.of(0,1,2,3));
        Collections.shuffle(four,new Random(seed^((row+1)*0x9e3779b97f4a7c15L)));
        return four.get(room);
    }

    @Script("rnj5_rp") public static void rPuzzle(ScriptManager sm){puzzle(sm);}
    @Script("jnr5_rp") public static void jPuzzle(ScriptManager sm){puzzle(sm);}
    static void puzzle(ScriptManager sm) {
        var field=sm.getField();
        var user=sm.getUser();
        var instance=MagatiaPQ.run(field,user);
        if(instance==null)return;
        int room=field.getFieldId()-MagatiaPQ.base(instance)-FIRST_ROOM;
        if(room<0||room>3||!instance.getVariable("magatia_room_"+room).orElse("").equals(Integer.toString(user.getCharacterId())))return;
        String step="magatia_row_"+room;
        int row=Integer.parseInt(instance.getVariable(step).orElse("0"));
        if(row>=10)return;
        var p=field.getMapInfo().getPortalInfos().stream().filter(n->n.getPortalName().matches("pt[0-9][0-3]"))
                .filter(n->Math.abs(n.getX()-user.getX())<=64&&Math.abs(n.getY()-user.getY())<=92)
                .min(Comparator.comparingInt(n->Math.abs(n.getX()-user.getX())+2*Math.abs(n.getY()-user.getY()))).orElse(null);
        if(p==null)return;
        int portalRow=p.getPortalName().charAt(2)-'0';
        // A fall can return a player to an already cleared row without triggering a portal warp.
        // Let them retry what they can physically reach, but never skip ahead.
        if(portalRow>row)return;
        long seed=Long.parseLong(instance.getVariable("magatia_books_seed").orElse("0"));
        if(p.getPortalName().charAt(3)-'0'!=column(seed,portalRow,room)) {
            instance.setVariable(step,"0");
            sm.warp(field.getFieldId(),"fail");
            return;
        }
        int next=portalRow+1;
        instance.setVariable(step,Integer.toString(next));
        sm.warp(field.getFieldId(),next==10?"success":"pt"+next+"0");
    }

    static boolean tunnelsCleared(Instance instance) {
        for(int i=0;i<4;i++)if(!instance.getVariable("magatia_row_"+i).orElse("").equals("10"))return false;
        return true;
    }
}
