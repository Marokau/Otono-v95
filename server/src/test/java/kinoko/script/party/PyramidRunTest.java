package kinoko.script.party;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PyramidRunTest {
    private static final Instant START=Instant.parse("2026-12-04T03:00:00Z");

    @Test void timersAdvanceWithoutKillQuotasAndKeepPersonalScores(){
        var family=PyramidCatalog.Family.PARTY;
        var mode=PyramidCatalog.Mode.NORMAL;
        var run=new PyramidRun(family,mode,Set.of(7,8),List.of(3,4,5,6,7),START);
        var maps=PyramidCatalog.stages(family,mode);
        assertFalse(run.tick(START.plusSeconds(1)));
        assertEquals(197,run.act());
        assertTrue(run.defeat(maps.getFirst(),8,120,false,START.plusSeconds(2)));
        assertEquals(198,run.act());
        assertFalse(run.defeat(maps.getFirst(),7,121,false,START.plusSeconds(3)),"cutoff is independent of update scheduling");
        assertTrue(run.tick(START.plusSeconds(3)));
        assertEquals(2,run.stage());
        assertEquals(200,run.act());
        assertFalse(run.defeat(maps.getFirst(),8,122,false,START.plusSeconds(4)));
        assertTrue(run.defeat(maps.get(1),7,120,true,START.plusSeconds(4)));
        assertEquals(1,run.score(7).coolHits());
        for(int second:new int[]{7,12,18,25})assertTrue(run.tick(START.plusSeconds(second)));
        assertEquals(PyramidRun.Status.CLEARED,run.status());
        assertEquals(1,run.score(7).kills());
        assertEquals(1,run.score(8).kills());
    }

    @Test void elapsedDrainAndMissesUseDifferentNativeSoloAndPartyRates(){
        var mode=PyramidCatalog.Mode.HELL;
        var solo=new PyramidRun(PyramidCatalog.Family.SOLO,mode,Set.of(7),List.of(120,180,180,180,180),START);
        var party=new PyramidRun(PyramidCatalog.Family.PARTY,mode,Set.of(7,8),List.of(120,180,180,180,180),START);
        assertFalse(solo.tick(START.plusSeconds(6)));
        assertFalse(party.tick(START.plusSeconds(6)));
        assertEquals(82,solo.act());
        assertEquals(152,party.act());
        assertTrue(solo.miss(solo.fieldId(),7,START.plusSeconds(6)));
        assertTrue(party.miss(party.fieldId(),7,START.plusSeconds(6)));
        assertEquals(75,solo.act());
        assertEquals(137,party.act());
        assertTrue(party.tick(START.plusSeconds(24)));
        assertEquals(PyramidRun.Status.EXHAUSTED,party.status());
        assertEquals(1,party.stage());
        assertFalse(party.defeat(party.fieldId(),7,120,false,START.plusSeconds(25)));
        assertEquals(PyramidRun.Status.RUNNING,solo.status());
    }
}
