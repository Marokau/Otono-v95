package kinoko.script.party;

import kinoko.provider.ItemProvider;
import kinoko.provider.MapProvider;
import kinoko.provider.MobProvider;
import kinoko.provider.NpcProvider;
import kinoko.server.ServerConfig;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.field.mob.Mob;
import kinoko.world.item.InventoryType;
import kinoko.world.item.ItemVariationOption;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static kinoko.script.party.EllinCaptureStage.*;
import static kinoko.script.party.EllinForestPQ.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class EllinCaptureStageTest {
    @Test void oneWeakNearbyLiveSprightConsumesOneRealMarbleAndCannotBeCaughtTwice() {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY, "Map.wz")), "Requires installed v95 WZ");
        ItemProvider.initialize();
        MapProvider.initialize();
        MobProvider.initialize();
        NpcProvider.initialize();
        var map = MapProvider.getMapInfo(CAPTURE).orElseThrow();
        assertEquals(20, map.getLifeInfos().stream().filter(life -> life.getTemplateId() == SPRIGHT).count());
        assertEquals("party6_spra", NpcProvider.getNpcTemplate(SPRITE_NPC).orElseThrow().getScript());
        var instance = new Instance(26, LOBBY, null, Instant.now().plusSeconds(TIME_LIMIT));
        instance.setVariable("ellin_preview", "1");
        instance.setVariable("ellin_party", "7");
        var storage = InstanceFieldStorage.from(instance, List.of(map));
        instance.setFieldStorage(storage);
        var field = storage.getFieldById(CAPTURE).orElseThrow();
        var leader = EllinForestPQTest.fixtureUser(field);
        var user = EllinForestPQTest.fixtureUser(field, 2, true);
        var inv = user.getInventoryManager();
        inv.addItem(ItemProvider.getItemInfo(PURIFICATION_MARBLE).orElseThrow()
                .createItem(user.getNextItemSn(), 2, ItemVariationOption.NORMAL)).orElseThrow();
        int slot = inv.getInventoryByType(InventoryType.CONSUME).getItems().keySet().iterator().next();
        var mob = new Mob(MobProvider.getMobTemplate(SPRIGHT).orElseThrow(), null, 20, 0, 1);
        field.getMobPool().addMob(mob);
        assertFalse(useMarble(user, slot, mob.getId()));
        mob.setHp(mob.getMaxHp() / 3);
        user.setX(1000);
        assertFalse(useMarble(user, slot, mob.getId()));
        user.setX(0);
        assertFalse(useMarble(user, slot + 1, mob.getId()));
        assertEquals(2, inv.getItemCount(PURIFICATION_MARBLE));
        assertTrue(useMarble(user, slot, mob.getId()));
        assertTrue(field.getMobPool().getById(mob.getId()).isEmpty());
        assertEquals(1, inv.getItemCount(PURIFICATION_MARBLE));
        assertEquals(1, inv.getItemCount(CAPTURED_MARBLE));
        assertFalse(useMarble(user, slot, mob.getId()));
        assertEquals(1, inv.getItemCount(CAPTURED_MARBLE));
        assertFalse(bankRealCapture(leader, leader));
        assertTrue(bankRealCapture(user, leader));
        assertEquals(0, inv.getItemCount(CAPTURED_MARBLE));
        assertEquals(1, bankedCaptures(leader));
        assertFalse(bankRealCapture(user, leader));
        assertEquals(1, bankedCaptures(leader));
    }
    @Test void captureMenuOffersOnlyMarblesTurnInAndExit() {
        MapProvider.initialize();
        NpcProvider.initialize();
        MobProvider.initialize();
        kinoko.provider.ReactorProvider.initialize();
        var instance = new Instance(27, LOBBY, null, Instant.now().plusSeconds(TIME_LIMIT));
        instance.setVariable("ellin_preview", "1");
        instance.setVariable("ellin_party", "7");
        var storage = InstanceFieldStorage.from(instance, List.of(MapProvider.getMapInfo(CAPTURE).orElseThrow()));
        instance.setFieldStorage(storage);
        var field = storage.getFieldById(CAPTURE).orElseThrow();
        var user = EllinForestPQTest.fixtureUser(field);
        var smClass = kinoko.script.common.ScriptManager.class;
        var sm = (kinoko.script.common.ScriptManager) java.lang.reflect.Proxy.newProxyInstance(
                smClass.getClassLoader(), new Class<?>[]{smClass}, (proxy, method, args) -> switch (method.getName()) {
                    case "getUser" -> user;
                    case "getField" -> field;
                    case "askMenu" -> {
                        @SuppressWarnings("unchecked")
                        var options = (java.util.Map<Integer,String>) args[1];
                        assertEquals(java.util.Map.of(0, "Get ten Purification Marbles.",
                                2, "Turn in twenty Monster Marbles.", 3, "Leave Ellin Forest."), options);
                        yield 3;
                    }
                    case "warp" -> { assertEquals(LOBBY, args[0]); yield null; }
                    default -> throw new AssertionError(method);
                });
        try { ellinMenu(sm, instance); }
        finally { storage.clear(); }
    }
}

