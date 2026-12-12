package kinoko.script.party;

import kinoko.provider.*;
import kinoko.server.ServerConfig;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.field.mob.Mob;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class DojoRunStateTest {
    @BeforeAll static void providers() {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY,"Map.wz")));
        MapProvider.initialize();NpcProvider.initialize();MobProvider.initialize();ReactorProvider.initialize();
    }

    @Test void actualBossesAndRestStopsGateEveryFloorBeforeTheRoof() {
        for(boolean solo:new boolean[]{true,false}) {
            Instant start=Instant.now(),now=start;
            var instance=fixture(solo,now);
            anEntireRoute(solo,now,instance);
        }
    }

    private static void anEntireRoute(boolean solo, Instant now, Instance instance) {
        var state=new DojoRunState(instance,solo,now);
        var storage=instance.getFieldStorage();
        try {
            for(var floor:DojoCatalog.FLOORS){
                var field=storage.getFieldById(floor.map(solo)).orElseThrow();
                assertEquals(floor,state.floor());
                if(floor.floor()<38) {
                    var wrong=storage.getFieldById(floor.map(solo)+100).orElseThrow();
                    assertFalse(state.enter(wrong,now),"cannot enter next floor through a missing transition");
                }
                assertTrue(state.enter(field,now));
                assertTrue(state.enter(field,now),"re-entrant entry is idempotent");
                if(!floor.resting()) {
                    var boss=field.getMobPool().getBy(m->m.getTemplateId()==floor.bossTemplate()).orElseThrow();
                    assertEquals(1,field.getMobPool().getCount());
                    assertFalse(state.defeat(boss,now),"only a real defeated boss can clear the floor");
                    assertTrue(state.advance(field,now).isEmpty());
                    var different=new Mob(boss.getTemplate(),null,boss.getX(),boss.getY(),boss.getFoothold());
                    different.setHp(0);
                    assertFalse(state.defeat(different,now),"a different object is not the floor boss");
                    // Inject lethal fixture damage only to test every native gate and both boss chains.
                    boss.setHp(0);assertTrue(state.defeat(boss,now));
                    assertFalse(state.defeat(boss,now),"a repeated result cannot credit twice");
                } else assertEquals(0,field.getMobPool().getCount(),"native rest rooms have no boss");
                int before=state.routeScore();
                var expected=floor.floor()==38?DojoCatalog.ROOF:floor.map(solo)+100;
                assertEquals(expected,state.advance(field,now).orElseThrow());
                assertEquals(before+floor.points(solo),state.routeScore());
                assertTrue(state.advance(field,now).isEmpty(),"a stale portal cannot skip a floor");
                assertEquals(before+floor.points(solo),state.routeScore(),"a stale portal cannot pay twice");
                now=now.plusSeconds(3);
            }
            assertEquals(DojoRunState.Status.COMPLETE,state.status());
            assertEquals(solo?143:112,state.routeScore());
        } finally {storage.clear();}
    }

    @Test void firstRoundSharesItsBudgetAndCannotRewardLateKills() {
        Instant start=Instant.now();
        var instance=fixture(true,start);
        var storage=instance.getFieldStorage();
        try {
            var state=new DojoRunState(instance,true,start);
            var first=storage.getFieldById(DojoCatalog.SOLO_START).orElseThrow();
            assertTrue(state.enter(first,start));
            var boss=first.getMobPool().getBy(m->m.getTemplateId()==9300184).orElseThrow();
            boss.setHp(0);
            assertTrue(state.defeat(boss,start.plusSeconds(250)));
            assertEquals(0,state.routeScore(),"a kill without an exit does not award anything");
            assertEquals(first.getFieldId()+100,state.advance(first,start.plusSeconds(251)).orElseThrow());
            var second=storage.getFieldById(first.getFieldId()+100).orElseThrow();
            assertTrue(state.enter(second,start.plusSeconds(252)));
            assertEquals(start.plusSeconds(300),state.deadline());
            assertEquals(2,state.routeScore());
            var stumpy=second.getMobPool().getBy(m->m.getTemplateId()==9300185).orElseThrow();
            stumpy.setHp(0);
            assertFalse(state.defeat(stumpy,start.plusSeconds(301)));
            assertEquals(DojoRunState.Status.TIMED_OUT,state.status());
            assertEquals(2,state.routeScore());
            assertTrue(state.advance(second,start.plusSeconds(302)).isEmpty());
        } finally {storage.clear();}
    }

    private static Instance fixture(boolean solo,Instant start) {
        var instance=new Instance(solo?903:904,DojoCatalog.EXIT,null,start.plusSeconds(3600));
        var maps=DojoCatalog.FLOORS.stream().map(f->MapProvider.getMapInfo(f.map(solo)).orElseThrow()).toList();
        instance.setFieldStorage(InstanceFieldStorage.from(instance,maps));
        return instance;
    }
}
