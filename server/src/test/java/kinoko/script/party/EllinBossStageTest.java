package kinoko.script.party;

import kinoko.provider.ItemProvider;
import kinoko.provider.MapProvider;
import kinoko.provider.MobProvider;
import kinoko.provider.NpcProvider;
import kinoko.provider.ReactorProvider;
import kinoko.server.ServerConfig;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.drop.DropOwnType;
import kinoko.world.field.mob.Mob;
import kinoko.world.item.ItemVariationOption;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static kinoko.script.party.EllinBossStage.*;
import static kinoko.script.party.EllinForestPQ.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class EllinBossStageTest {
    @Test void outerForestExitEscapesReloadedMapAndPreservesActiveRewardRoute() {
        MapProvider.initialize();
        MobProvider.initialize();
        NpcProvider.initialize();
        ReactorProvider.initialize();
        var map = MapProvider.getMapInfo(RECOVERY).orElseThrow();
        assertEquals("party6_stage800", map.getPortalByName("east00").orElseThrow().getScript());
        var orphan = new kinoko.world.field.Field(null, map);
        var orphanUser = EllinForestPQTest.fixtureUser(orphan);
        var instance = new Instance(133, LOBBY, null, Instant.now().plusSeconds(TIME_LIMIT));
        instance.setVariable("ellin_preview", "1");
        instance.setVariable("ellin_party", "7");
        var storage = InstanceFieldStorage.from(instance, List.of(map));
        instance.setFieldStorage(storage);
        var active = storage.getFieldById(RECOVERY).orElseThrow();
        var activeUser = EllinForestPQTest.fixtureUser(active);
        var destination = new java.util.ArrayList<Integer>();
        try {
            recoveryExit(exitScript(orphan, orphanUser, destination));
            assertEquals(List.of(LOBBY), destination);
            recoveryExit(exitScript(active, activeUser, destination));
            assertEquals(List.of(LOBBY), destination, "uncleared active run must not reach the reward room");
            instance.setVariable("ellin_golem_cleared", "1");
            recoveryExit(exitScript(active, activeUser, destination));
            assertEquals(List.of(LOBBY, REWARD), destination);
        } finally {
            storage.clear();
            orphan.getFieldEventFuture().cancel(true);
        }
    }

    private static kinoko.script.common.ScriptManager exitScript(kinoko.world.field.Field field,
            kinoko.world.user.User user, List<Integer> destination) {
        return (kinoko.script.common.ScriptManager) java.lang.reflect.Proxy.newProxyInstance(
                kinoko.script.common.ScriptManager.class.getClassLoader(),
                new Class<?>[]{kinoko.script.common.ScriptManager.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getFieldId" -> field.getFieldId();
                    case "getField" -> field;
                    case "getUser" -> user;
                    case "warp" -> { assertEquals("sp", args[1]); destination.add((int) args[0]); yield null; }
                    case "message" -> null;
                    default -> throw new AssertionError(method);
                });
    }

    @Test void installedAltarSummonsOnceAndOnlyTheThirdRealFormCanClear() {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY, "Map.wz")), "Requires installed v95 WZ");
        ItemProvider.initialize();
        MapProvider.initialize();
        MobProvider.initialize();
        NpcProvider.initialize();
        ReactorProvider.initialize();
        var bossMap = MapProvider.getMapInfo(BOSS).orElseThrow();
        var recoveryMap = MapProvider.getMapInfo(RECOVERY).orElseThrow();
        var instance = new Instance(27, LOBBY, null, Instant.now().plusSeconds(TIME_LIMIT));
        instance.setVariable("ellin_preview", "1");
        instance.setVariable("ellin_party", "7");
        var storage = InstanceFieldStorage.from(instance, List.of(bossMap, recoveryMap));
        instance.setFieldStorage(storage);
        var field = storage.getFieldById(BOSS).orElseThrow();
        var leader = EllinForestPQTest.fixtureUser(field);
        var altar = field.getReactorPool().getByTemplateId(ALTAR).orElseThrow();
        assertEquals("party6_out", bossMap.getPortalByName("out00").orElseThrow().getScript());
        assertEquals("party6_stage800", recoveryMap.getPortalByName("east00").orElseThrow().getScript());
        var magic = ItemProvider.getItemInfo(EllinCaptureStage.MAGIC_STONE).orElseThrow()
                .createItem(leader.getNextItemSn(), 1, ItemVariationOption.NORMAL);
        assertFalse(blocksAltarDrop(altar, Drop.item(DropOwnType.NOOWN, leader, magic, leader.getCharacterId())));
        assertTrue(reactorChanged(leader, altar));
        assertEquals(0, field.getMobPool().getCount());
        altar.setState(1);
        assertTrue(reactorChanged(leader, altar));
        assertTrue(reactorChanged(leader, altar));
        var first = field.getMobPool().getBy(mob -> mob.getTemplateId() == GOLEM).orElseThrow();
        assertEquals(1, field.getMobPool().getCount());
        assertFalse(cleared(instance));
        assertFalse(finalGolemLoot(first, leader, 0));
        assertEquals(List.of(9300181), List.copyOf(first.getTemplate().getRevives()));
        assertEquals(List.of(9300182), List.copyOf(MobProvider.getMobTemplate(9300181).orElseThrow().getRevives()));
        var third = new Mob(MobProvider.getMobTemplate(FINAL_GOLEM).orElseThrow(), null, first.getX(), first.getY(), 1);
        third.setField(field);
        assertFalse(finalGolemLoot(third, leader, 0));
        third.setHp(0);
        assertTrue(finalGolemLoot(third, leader, 0));
        assertTrue(finalGolemLoot(third, leader, 0));
        assertTrue(cleared(instance));
        assertTrue(skipTerminalRevive(third));
        assertEquals(1, field.getDropPool().getCount());
        assertTrue(field.getDropPool().getBy(drop -> drop.getItem().getItemId() == HEAL_STONE).isPresent());
        assertTrue(ItemProvider.getItemInfo(FRAGMENT).isPresent());

        var grants = new java.util.ArrayList<Integer>();
        var xp = new java.util.ArrayList<Integer>();
        var exits = new java.util.ArrayList<Integer>();
        var script = (kinoko.script.common.ScriptManager) java.lang.reflect.Proxy.newProxyInstance(
                kinoko.script.common.ScriptManager.class.getClassLoader(),
                new Class<?>[] {kinoko.script.common.ScriptManager.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getFieldId" -> REWARD;
                    case "getUser" -> leader;
                    case "canAddItem" -> true;
                    case "addItem" -> { assertEquals(1, args[1]); grants.add((int) args[0]); yield true; }
                    case "addExp" -> { xp.add((int) args[0]); yield null; }
                    case "sayNext" -> null;
                    case "warp" -> { exits.add((int) args[0]); yield null; }
                    default -> throw new AssertionError(method);
                });
        reward(script, instance);
        reward(script, instance);
        assertEquals(List.of(FRAGMENT), grants);
        assertEquals(List.of(ServerConfig.applyPqExpRate(52_000)), xp);
        assertEquals(List.of(LOBBY, LOBBY), exits);
    }
}
