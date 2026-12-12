package kinoko.script.party;

import kinoko.bot.CrewActions;
import kinoko.bot.CrewNavigation;
import kinoko.provider.ItemProvider;
import kinoko.provider.MapProvider;
import kinoko.provider.MobProvider;
import kinoko.provider.NpcProvider;
import kinoko.provider.ReactorProvider;
import kinoko.provider.RewardProvider;
import kinoko.script.common.ScriptManager;
import kinoko.server.ServerConfig;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.GameConstants;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.mob.Mob;
import kinoko.world.item.ItemVariationOption;
import kinoko.world.user.User;
import kinoko.world.field.mob.MobLeaveType;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static kinoko.script.party.HerbTownPQ.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class HerbTownPQTest {
    @Test void strandedPublicRoomExitsToGuonButAnActiveInstanceDoesNotEscapeOrPay() {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY, "Map.wz")));
        MapProvider.initialize();
        var approach = MapProvider.getMapInfo(APPROACH).orElseThrow();
        var reward = MapProvider.getMapInfo(REWARD).orElseThrow();
        var publicApproach = kinoko.world.field.Field.from(null, approach);
        var publicReward = kinoko.world.field.Field.from(null, reward);
        var publicFailure = kinoko.world.field.Field.from(null, MapProvider.getMapInfo(925100700).orElseThrow());
        var instance = new Instance(74, LOBBY, null, Instant.now().plusSeconds(900));
        var storage = InstanceFieldStorage.from(instance, List.of(approach, reward));
        instance.setFieldStorage(storage);
        var destinations = new ArrayList<Integer>();
        try {
            approachDoor(exitFixture(publicApproach, destinations));
            wuYang(exitFixture(publicReward, destinations));
            guonInRun(exitFixture(publicFailure, destinations));
            approachDoor(exitFixture(storage.getFieldById(APPROACH).orElseThrow(), destinations));
            wuYang(exitFixture(storage.getFieldById(REWARD).orElseThrow(), destinations));
            assertEquals(List.of(LOBBY, LOBBY, LOBBY), destinations);
        } finally {
            publicApproach.getFieldEventFuture().cancel(true);
            publicReward.getFieldEventFuture().cancel(true);
            publicFailure.getFieldEventFuture().cancel(true);
            storage.clear();
        }
    }

    private static ScriptManager exitFixture(kinoko.world.field.Field field, List<Integer> destinations) {
        var player = EllinForestPQTest.fixtureUser(field, 1, false);
        return (ScriptManager) Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),
                new Class<?>[]{ScriptManager.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getField" -> field;
                    case "getUser" -> player;
                    case "warp" -> { destinations.add((int) args[0]); yield null; }
                    default -> throw new AssertionError(method.getName());
                });
    }

    @Test void eligibilityAndDocumentedExperienceTiersAreBounded() {
        assertFalse(eligible(54, 10));
        assertTrue(eligible(55, 1));
        assertTrue(eligible(100, 1));
        assertFalse(eligible(101, 100));
        assertFalse(eligible(80, 0));
        assertEquals(42_000, baseExp(59));
        assertEquals(35_000, baseExp(60));
        assertEquals(35_000, baseExp(69));
        assertEquals(28_000, baseExp(70)); // Before Chaos repeats the label; >=70 is a documented inference.
    }

    @Test void installedInitialWaveMustClearAndMarkAndDoorIdsMatchRealData() {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY, "Map.wz")), "Requires installed v95 WZ");
        MapProvider.initialize(); MobProvider.initialize(); NpcProvider.initialize();
        ReactorProvider.initialize(); RewardProvider.initialize();
        var approach = MapProvider.getMapInfo(APPROACH).orElseThrow();
        var keyMap = MapProvider.getMapInfo(KEYS).orElseThrow();
        assertEquals("davyJohn_enter", NpcProvider.getNpcTemplate(2094000).orElseThrow().getScript());
        assertEquals("davy_clear", NpcProvider.getNpcTemplate(2094001).orElseThrow().getScript());
        assertEquals("davy_next0", approach.getPortalByName("next00").orElseThrow().getScript());
        assertTrue(MobProvider.getMobTemplate(LORD_PIRATE).isPresent());
        var instance = new Instance(71, LOBBY, null, Instant.now().plusSeconds(2160));
        var storage = InstanceFieldStorage.from(instance, List.of(approach, keyMap));
        instance.setFieldStorage(storage);
        var first = storage.getFieldById(APPROACH).orElseThrow();
        assertFalse(approachClear(first, instance));
        assertFalse(announceApproachClear(first, instance));
        initializeApproach(first, instance);
        var mobs = new ArrayList<Mob>();
        first.getMobPool().forEach(mobs::add);
        assertEquals(26, mobs.size());
        for (int i = 0; i < 25; i++) first.getMobPool().removeMob(mobs.get(i), MobLeaveType.ETC);
        assertFalse(approachClear(first, instance));
        assertFalse(announceApproachClear(first, instance));
        first.getMobPool().removeMob(mobs.getLast(), MobLeaveType.ETC);
        assertTrue(approachClear(first, instance));
        assertTrue(announceApproachClear(first, instance));
        assertFalse(announceApproachClear(first, instance), "clear is announced only once");
        for (int i = 0; i < 3; i++) {
            final int itemId = MARKS[i];
            assertTrue(RewardProvider.getMobRewards(WAVE_MOBS[i]).stream().anyMatch(reward -> reward.getItemId() == itemId));
        }
        var keys = storage.getFieldById(KEYS).orElseThrow();
        assertEquals(4, keyDoors(keys).size());
        assertFalse(keysCleared(keys));
        storage.clear();
    }

    @Test void nativeDoorsConsumeFourInventoryDropsAndRejectDuplicates() throws InterruptedException {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY, "Map.wz")), "Requires installed v95 WZ");
        ItemProvider.initialize(); MapProvider.initialize(); NpcProvider.initialize(); ReactorProvider.initialize();
        var map = MapProvider.getMapInfo(KEYS).orElseThrow();
        var instance = new Instance(72, LOBBY, null, Instant.now().plusSeconds(2160));
        var storage = InstanceFieldStorage.from(instance, List.of(map));
        instance.setFieldStorage(storage);
        var field = storage.getFieldById(KEYS).orElseThrow();
        var bot = EllinForestPQTest.fixtureUser(field, 2, true);
        var doors = keyDoors(field);
        assertEquals(4, doors.size());
        var graph = new CrewNavigation(map, MapProvider.getPhysicsConstants(), 100, 100);
        var points = graph.points();
        var spawn = map.getPortalByName("sp").orElseThrow();
        int source = graph.groundNode(spawn.getX(), spawn.getY()).orElseThrow();
        var pending = new ArrayList<Drop>();
        try {
            var wrong = points.stream().filter(point -> point.motion() == CrewNavigation.Motion.WALK)
                    .filter(point -> doors.stream().noneMatch(door -> validKeyStand(field, door, point.x(), point.y())))
                    .findFirst().orElseThrow();
            setPosition(bot, wrong);
            var misplaced = dropKey(bot);
            for (var door : doors) assertFalse(awaitingKeyDeposit(door, misplaced, Instant.now()));
            assertFalse(keysCleared(field));
            assertTrue(CrewActions.pickUp(bot, misplaced));

            CrewNavigation.Point last = null;
            for (var door : doors) {
                var stand = java.util.stream.IntStream.range(0, points.size())
                        .filter(i -> points.get(i).motion() == CrewNavigation.Motion.WALK)
                        .filter(i -> validKeyStand(field, door, points.get(i).x(), points.get(i).y()))
                        .filter(i -> source == i || !graph.route(source, i).isEmpty())
                        .mapToObj(points::get).findFirst().orElseThrow();
                setPosition(bot, stand);
                var dropped = dropKey(bot);
                assertTrue(awaitingKeyDeposit(door, dropped, Instant.now()), "crew will not pick up this pending key");
                pending.add(dropped);
                last = stand;
            }
            var until = Instant.now().plusSeconds(GameConstants.REACTOR_DROP_DELAY + 3);
            while (!keysCleared(field) && Instant.now().isBefore(until)) Thread.sleep(25);
            assertTrue(keysCleared(field));
            assertEquals(0, bot.getInventoryManager().getItemCount(OLD_KEY));
            for (var consumed : pending) assertTrue(field.getDropPool().getById(consumed.getId()).isEmpty());

            setPosition(bot, last);
            var duplicate = dropKey(bot);
            for (var door : doors) assertFalse(awaitingKeyDeposit(door, duplicate, Instant.now()));
            assertTrue(CrewActions.pickUp(bot, duplicate), "a key after the door closes is not silently burned");
            assertTrue(keysCleared(field), "the completed gate cannot advance a second time");
        } finally {
            storage.clear();
        }
    }

    @Test void guonConsumesOnlyTheActiveWavesMarksAndCombinesPartyCounts() {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY, "Map.wz")), "Requires installed v95 WZ");
        ItemProvider.initialize(); MapProvider.initialize(); MobProvider.initialize();
        var map = MapProvider.getMapInfo(HEAD).orElseThrow();
        var instance = new Instance(73, LOBBY, null, Instant.now().plusSeconds(2160));
        instance.setVariable("herb_preview", "1");
        instance.setVariable("herb_party", "7");
        var storage = InstanceFieldStorage.from(instance, List.of(map));
        instance.setFieldStorage(storage);
        var field = storage.getFieldById(HEAD).orElseThrow();
        var leader = EllinForestPQTest.fixtureUser(field, 1, false);
        var bot = EllinForestPQTest.fixtureUser(field, 2, true);
        var sm = (ScriptManager) Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),
                new Class<?>[]{ScriptManager.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getField" -> field;
                    case "getFieldId" -> HEAD;
                    case "getUser" -> leader;
                    case "askMenu" -> 1;
                    case "sayOk" -> null;
                    case "removeItem" -> leader.getInventoryManager().removeItem((int)args[0], (int)args[1]).isPresent();
                    default -> throw new AssertionError(method.getName());
                });
        try {
            for (int i=0; i<MARKS.length; i++) {
                instance.setVariable("herb_wave_active", "1");
                refillWave(field, instance);
                int outgoingTemplate = WAVE_MOBS[i];
                assertTrue(field.getMobPool().getBy(mob -> mob.getTemplateId() == outgoingTemplate).isPresent(),
                        "the real wave has some live pirates left");
                var info=ItemProvider.getItemInfo(MARKS[i]).orElseThrow();
                var wrong=ItemProvider.getItemInfo(MARKS[(i+1)%MARKS.length]).orElseThrow();
                assertTrue(leader.getInventoryManager().addItem(wrong.createItem(leader.getNextItemSn(), 1, ItemVariationOption.NORMAL)).isPresent());
                assertTrue(leader.getInventoryManager().addItem(info.createItem(leader.getNextItemSn(), 18, ItemVariationOption.NORMAL)).isPresent());
                assertTrue(bot.getInventoryManager().addItem(info.createItem(bot.getNextItemSn(), 1, ItemVariationOption.NORMAL)).isPresent());
                assertTrue(bankOneMark(bot, leader));
                assertEquals(0, bot.getInventoryManager().getItemCount(MARKS[i]));
                HerbTownPQ.guonInRun(sm);
                assertEquals(i, wave(instance), "nineteen active marks and one wrong mark cannot advance the wave");
                assertEquals(18, leader.getInventoryManager().getItemCount(MARKS[i]));
                assertTrue(field.getMobPool().getBy(mob -> mob.getTemplateId() == outgoingTemplate).isPresent(),
                        "a rejected hand-in must not remove pirates");
                assertTrue(leader.getInventoryManager().addItem(info.createItem(leader.getNextItemSn(), 1, ItemVariationOption.NORMAL)).isPresent());
                var unrelated = new Mob(MobProvider.getMobTemplate(WAVE_MOBS[(i+1)%MARKS.length]).orElseThrow(), null, 0, 0, 0);
                field.getMobPool().addMob(unrelated);
                HerbTownPQ.guonInRun(sm);
                assertEquals(i+1, wave(instance));
                assertSame(unrelated, field.getMobPool().getBy(mob -> mob.getId() == unrelated.getId()).orElse(null),
                        "mark hand-in must not bulk-clear other field objects");
                field.getMobPool().removeMob(unrelated, MobLeaveType.ETC);
                assertTrue(field.getMobPool().getBy(mob -> mob.getTemplateId() == outgoingTemplate).isEmpty(),
                        "accepted hand-in despawns remaining pirates from the outgoing wave");
                assertTrue(field.getDropPool().getBy(drop -> true).isEmpty(), "despawn grants no drops");
                assertEquals(0, leader.getInventoryManager().getItemCount(MARKS[i]));
                assertEquals(1, leader.getInventoryManager().getItemCount(MARKS[(i+1)%MARKS.length]), "wrong marks are never consumed");
                assertTrue(leader.getInventoryManager().removeItem(MARKS[(i+1)%MARKS.length], 1).isPresent());
            }
        } finally {
            storage.clear();
        }
    }

    private static void setPosition(User bot, CrewNavigation.Point stand) {
        bot.setX(stand.x());
        bot.setY(stand.y());
        bot.setFoothold(stand.foothold());
    }

    private static Drop dropKey(User bot) {
        var inventory = bot.getInventoryManager();
        if (inventory.getItemCount(OLD_KEY) == 0) {
            var item = ItemProvider.getItemInfo(OLD_KEY).orElseThrow().createItem(bot.getNextItemSn(), 1, ItemVariationOption.NORMAL);
            assertTrue(inventory.addItem(item).isPresent());
        }
        var pool = bot.getField().getDropPool();
        var before = new java.util.HashSet<Integer>();
        pool.forEach(drop -> before.add(drop.getId()));
        assertTrue(CrewActions.drop(bot, OLD_KEY, 1));
        assertEquals(0, inventory.getItemCount(OLD_KEY));
        return pool.getBy(drop -> drop.getSource() == bot && !before.contains(drop.getId())).orElseThrow();
    }
}
