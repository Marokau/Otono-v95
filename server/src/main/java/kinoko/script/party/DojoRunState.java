package kinoko.script.party;

import kinoko.provider.MobProvider;
import kinoko.server.field.Instance;
import kinoko.world.field.Field;
import kinoko.world.field.mob.Mob;

import java.time.Instant;
import java.util.OptionalInt;

/** Native Dojo stage state. Reward persistence and NPC publication are intentionally separate. */
final class DojoRunState {
    enum Status { ACTIVE, TIMED_OUT, COMPLETE }
    private final Instance instance;
    private final boolean solo;
    private int index;
    private Mob activeBoss;
    private Field currentField;
    private Instant deadline;
    private boolean cleared;
    private Status status=Status.ACTIVE;
    private int routeScore;

    DojoRunState(Instance instance,boolean solo,Instant now) {
        this.instance=instance;this.solo=solo;
        deadline=now.plus(DojoCatalog.FLOORS.getFirst().roundLimit());
    }

    DojoCatalog.Floor floor(){return DojoCatalog.FLOORS.get(index);}
    int mapId(){return floor().map(solo);}
    int routeScore(){return routeScore;}
    Instant deadline(){return deadline;}
    Status status(){return status;}
    boolean cleared(){return cleared;}

    boolean enter(Field field,Instant now) {
        if(!live(now)||field.getFieldId()!=mapId()||field.getFieldStorage()!=instance.getFieldStorage())return false;
        if(field==currentField)return true;
        currentField=field;
        if(floor().resting()){cleared=true;return true;}
        var portal=field.getPortalByName("out00").orElseThrow();
        int x=Math.clamp(portal.getX()-225,field.getMapInfo().getRootBounds().getLeft()+15,
                field.getMapInfo().getRootBounds().getRight()-15);
        var ground=field.getFootholdBelow(x,portal.getY()-45).orElse(null);
        var template=MobProvider.getMobTemplate(floor().bossTemplate()).orElse(null);
        if(ground==null||template==null){currentField=null;return false;}
        // Every floor runs exactly one native boss object. Empty rest rooms must not spawn a boss.
        field.setMobSpawn(false);
        activeBoss=new Mob(template,null,x,ground.getYFromX(x),ground.getSn());
        field.getMobPool().addMob(activeBoss);
        return true;
    }

    boolean defeat(Mob mob,Instant now) {
        if(!live(now)||mob!=activeBoss||mob.getField()!=currentField||mob.getHp()>0||cleared)return false;
        cleared=true;
        return true;
    }

    OptionalInt advance(Field field,Instant now) {
        if(!live(now)||field!=currentField||!cleared) return OptionalInt.empty();
        // Credit the validated forward portal, not the kill. Still diagnostic, not a saved balance.
        routeScore+=floor().points(solo);
        if(index==DojoCatalog.FLOORS.size()-1){
            status=Status.COMPLETE;
            return OptionalInt.of(DojoCatalog.ROOF);
        }
        boolean leavingRest=floor().resting();
        index++;
        currentField=null;activeBoss=null;cleared=false;
        if(leavingRest)deadline=now.plus(floor().roundLimit());
        else if(floor().resting())deadline=now.plusSeconds(120);
        return OptionalInt.of(mapId());
    }

    boolean live(Instant now) {
        if(status!=Status.ACTIVE)return false;
        if(!now.isBefore(deadline)||!now.isBefore(instance.getExpireTime())){status=Status.TIMED_OUT;return false;}
        return true;
    }
}
