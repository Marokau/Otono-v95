package kinoko.script.party;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PyramidActTest {
    @Test void oneDefeatRestoresSharedActButOnlyCreditsTheActualAttacker() {
        var gauge=new PyramidAct(Set.of(1,2),100);
        gauge.drain(25);
        assertFalse(gauge.defeated(3,11,true,25));
        assertTrue(gauge.defeated(1,11,true,25));
        assertFalse(gauge.defeated(2,11,true,25),"death is credited only once");
        assertEquals(100,gauge.act());assertEquals(1,gauge.score(1).kills());assertEquals(1,gauge.score(1).coolHits());
        assertEquals(0,gauge.score(2).kills());
        gauge.nextStage();
        assertTrue(gauge.defeated(2,11,false,2),"new maps can reuse object IDs without discarding carryover scores");
        assertEquals(1,gauge.score(1).kills());assertEquals(1,gauge.score(2).kills());
    }

    @Test void repeatedChargesArePersonalAndFailingActFreezesTheRun() {
        var gauge=new PyramidAct(Set.of(1,2),20);
        for(int id=1;id<=249;id++)assertTrue(gauge.defeated(1,id,true,0));
        assertFalse(gauge.spendRage(1));
        assertTrue(gauge.defeated(1,250,true,0));
        assertTrue(gauge.spendRage(1));
        assertFalse(gauge.spendRage(2));assertFalse(gauge.spendRage(1));
        for(int id=251;id<=500;id++)gauge.defeated(1,id,true,0);
        gauge.drain(21);
        assertEquals(PyramidAct.Status.EXHAUSTED,gauge.status());
        assertFalse(gauge.spendRage(1));assertFalse(gauge.defeated(1,501,true,20));
        assertEquals(0,gauge.act());
    }
}
