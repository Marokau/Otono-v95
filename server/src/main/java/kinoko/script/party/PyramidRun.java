package kinoko.script.party;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/** Per-instance Pyramid progression. Called on the instance game executor. */
final class PyramidRun {
    enum Status { RUNNING, CLEARED, EXHAUSTED, ABANDONED }
    private final List<Integer> stages;
    private final List<Integer> stageSeconds;
    private final PyramidCatalog.Gauge rules;
    private final PyramidAct act;
    private int stageIndex;
    private Instant deadline;
    private Instant nextDrain;
    private Status status=Status.RUNNING;

    PyramidRun(PyramidCatalog.Family family,PyramidCatalog.Mode mode,Set<Integer> roster,
               List<Integer> stageSeconds,Instant started){
        if(stageSeconds.size()!=PyramidCatalog.STAGE_COUNT||stageSeconds.stream().anyMatch(x->x<1))
            throw new IllegalArgumentException("Each Pyramid stage needs a positive duration");
        stages=PyramidCatalog.stages(family,mode);
        this.stageSeconds=List.copyOf(stageSeconds);
        rules=PyramidCatalog.gauge(family,mode);
        act=new PyramidAct(roster,rules.capacity());
        setClock(started);
    }

    private void setClock(Instant now){
        deadline=now.plusSeconds(stageSeconds.get(stageIndex));
        nextDrain=now.plusSeconds(1);
    }

    int stage(){return stageIndex+1;}
    int fieldId(){return stages.get(stageIndex);}
    Instant deadline(){return deadline;}
    Status status(){return status;}
    int act(){return act.act();}
    int gaugeCorrection(){return act.gaugeCorrection();}
    int capacity(){return rules.capacity();}
    PyramidAct.Score score(int who){return act.score(who);}

    boolean tick(Instant now){
        if(status!=Status.RUNNING)return false;
        while(!nextDrain.isAfter(now)&&nextDrain.isBefore(deadline)){
            act.drain(rules.decrease());
            nextDrain=nextDrain.plusSeconds(1);
            if(act.status()==PyramidAct.Status.EXHAUSTED){
                status=Status.EXHAUSTED;
                return true;
            }
        }
        if(now.isBefore(deadline))return false;
        if(stage()==stages.size()){
            status=Status.CLEARED;
        }else{
            stageIndex++;
            act.nextStage();
            setClock(now);
        }
        return true;
    }

    void abandon(){
        if(status==Status.RUNNING)status=Status.ABANDONED;
    }

    boolean defeat(int mapId,int who,int objectId,boolean cool,Instant now){
        return acceptsAction(mapId,who,now)&&act.defeated(who,objectId,cool,cool?rules.coolAdd():rules.hitAdd());
    }

    boolean miss(int mapId,int who,Instant now){
        if(!acceptsAction(mapId,who,now))return false;
        act.missed(who,rules.missSub());
        if(act.status()==PyramidAct.Status.EXHAUSTED)status=Status.EXHAUSTED;
        return true;
    }

    boolean spendRage(int mapId,int who,Instant now){
        return acceptsAction(mapId,who,now)&&act.spendRage(who);
    }

    private boolean acceptsAction(int mapId,int who,Instant now){
        return status==Status.RUNNING&&mapId==fieldId()&&act.score(who)!=null&&now.isBefore(deadline);
    }
}
