package kinoko.script.party;

import java.time.LocalDate;
import java.util.Objects;

/** Pure Before Chaos training ledger model. The game clock and storage are separate concerns. */
record DojoTrainingLedger(int total, int earnedOnDay, LocalDate day, int claimedBelts) {
    static final int TOTAL_CAP=DojoCatalog.BELTS.getLast().requiredPoints();
    private static final int ALL_BELTS=(1<<DojoCatalog.BELTS.size())-1;
    private static final int BLACK_BELT=1<<(DojoCatalog.BELTS.size()-1);

    DojoTrainingLedger {
        Objects.requireNonNull(day);
        if(total<0||total>TOTAL_CAP||earnedOnDay<0||earnedOnDay>DojoCatalog.DAILY_POINTS_CAP
                ||(claimedBelts&~ALL_BELTS)!=0)
            throw new IllegalArgumentException("Invalid Dojo training ledger");
    }

    static DojoTrainingLedger empty(LocalDate day) {
        return new DojoTrainingLedger(0,0,day,0);
    }

    DojoTrainingLedger credit(int points,LocalDate currentDay) {
        if(points<0||currentDay.isBefore(day))
            throw new IllegalArgumentException("Invalid Dojo training credit or day");
        int dayPoints=currentDay.equals(day)?earnedOnDay:0;
        int allowed=Math.min(points,Math.min(TOTAL_CAP-total,DojoCatalog.DAILY_POINTS_CAP-dayPoints));
        return new DojoTrainingLedger(total+allowed,dayPoints+allowed,currentDay,claimedBelts);
    }

    boolean canClaim(int beltIndex) {
        return beltIndex>=0&&beltIndex<DojoCatalog.BELTS.size()
                &&(claimedBelts&(1<<beltIndex))==0
                &&total>=DojoCatalog.BELTS.get(beltIndex).requiredPoints();
    }

    /** Call only after the proper NPC transaction successfully adds the eligible native item. */
    DojoTrainingLedger claim(int beltIndex) {
        if(!canClaim(beltIndex))throw new IllegalStateException("Belt is not available");
        return new DojoTrainingLedger(total,earnedOnDay,day,claimedBelts|(1<<beltIndex));
    }

    /** An explicit new belt cycle never restores today's earning allowance. */
    DojoTrainingLedger resetAfterBlackBelt() {
        if((claimedBelts&BLACK_BELT)==0)throw new IllegalStateException("Black Belt has not been claimed");
        return new DojoTrainingLedger(0,earnedOnDay,day,0);
    }
}
