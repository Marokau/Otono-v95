package kinoko.script.party;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Internal Pyramid accounting. Drain/boost values are supplied by the future verified mode rules. */
final class PyramidAct {
    static final int RAGE_INTERVAL=500,MAX_RAGE=4;
    enum Status { RUNNING, EXHAUSTED }
    record Score(int kills,int coolHits,int misses,int spentRage) {
        int availableRage(){return Math.min(MAX_RAGE,(kills+coolHits)/RAGE_INTERVAL)-spentRage;}
    }
    private final int capacity;
    private int act;
    private int gaugeCorrection;
    private Status status=Status.RUNNING;
    private final Map<Integer,Score> personal=new HashMap<>();
    private final Set<Integer> seenKills=new HashSet<>();
    PyramidAct(Set<Integer> participants,int gaugeCapacity) {
        if(participants.isEmpty()||participants.size()>PyramidCatalog.MAX_GROUP||gaugeCapacity<=0)
            throw new IllegalArgumentException("The Pyramid needs a valid roster and ACT capacity");
        this.capacity=gaugeCapacity;this.act=gaugeCapacity;
        participants.forEach(id->personal.put(id,new Score(0,0,0,0)));
    }
    int act(){return act;}
    int gaugeCorrection(){return gaugeCorrection;}
    Status status(){return status;}
    Score score(int who){return personal.get(who);}

    void drain(int points){
        if(points<0)throw new IllegalArgumentException("Drain cannot be negative");
        if(status!=Status.RUNNING)return;
        act=Math.max(0,act-points);
        if(act==0)status=Status.EXHAUSTED;
    }
    boolean defeated(int who,int objectId,boolean coolHit,int actBoost){
        var before=personal.get(who);
        if(actBoost<0 || status!=Status.RUNNING||before==null||objectId<=0||!seenKills.add(objectId))return false;
        personal.put(who,new Score(before.kills()+1,before.coolHits()+(coolHit?1:0),before.misses(),before.spentRage()));
        int previous=act;
        act=(int)Math.min(capacity,(long)act+actBoost);
        gaugeCorrection+=act-previous;
        return true;
    }
    void missed(int who,int actPenalty){
        var before=personal.get(who);
        if(status!=Status.RUNNING||before==null)return;
        personal.put(who,new Score(before.kills(),before.coolHits(),before.misses()+1,before.spentRage()));
        gaugeCorrection-=Math.min(act,actPenalty);
        drain(actPenalty);
    }

    boolean spendRage(int who){
        var before=personal.get(who);
        if(status!=Status.RUNNING||before==null||before.availableRage()<=0)return false;
        personal.put(who,new Score(before.kills(),before.coolHits(),before.misses(),before.spentRage()+1));
        return true;
    }
    void nextStage(){
        if(status!=Status.RUNNING)return;
        seenKills.clear();
        act=capacity;
        gaugeCorrection=0;
    }
}
