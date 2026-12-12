package kinoko.script.party;

import org.junit.jupiter.api.Test;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class DojoTrainingLedgerTest {
    private static final LocalDate DAY=LocalDate.of(2010,9,1);

    @Test void dailyCapClipsAnAwardAndNextDayDoesNotLoseTotal() {
        var initial=DojoTrainingLedger.empty(DAY).credit(1498,DAY);
        var capped=initial.credit(8,DAY);
        assertEquals(1500,capped.total());
        assertEquals(1500,capped.earnedOnDay());
        assertEquals(capped,capped.credit(2,DAY));
        var reset=capped.credit(3,DAY.plusDays(1));
        assertEquals(1503,reset.total());
        assertEquals(3,reset.earnedOnDay());
        assertThrows(IllegalArgumentException.class,()->reset.credit(2,DAY));
        assertThrows(IllegalArgumentException.class,()->reset.credit(-1,DAY.plusDays(1)));
    }

    @Test void beltThresholdsDoNotSpendPointsAndCannotBeClaimedTwice() {
        var ready=new DojoTrainingLedger(1800,50,DAY,0);
        assertFalse(ready.canClaim(-1));
        assertFalse(ready.canClaim(2));
        assertTrue(ready.canClaim(0));
        var both=ready.claim(0).claim(1);
        assertEquals(1800,both.total());
        assertEquals(50,both.earnedOnDay());
        assertThrows(IllegalStateException.class,()->both.claim(0));
        assertThrows(IllegalStateException.class,both::resetAfterBlackBelt);
    }

    @Test void blackBeltResetStartsNewCycleWithoutBypassingTheDailyCap() {
        var capped=new DojoTrainingLedger(16998,1490,DAY,0).credit(Integer.MAX_VALUE,DAY);
        assertEquals(17000,capped.total());
        assertEquals(1492,capped.earnedOnDay());
        var reset=capped.claim(4).resetAfterBlackBelt();
        assertEquals(0,reset.total());
        assertEquals(0,reset.claimedBelts());
        assertEquals(1492,reset.earnedOnDay());
        assertEquals(8,reset.credit(200,DAY).total());
        assertFalse(reset.canClaim(4));
    }
}
