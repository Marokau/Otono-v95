package kinoko.script.party;

import io.netty.channel.Channel;
import io.netty.channel.DefaultChannelPromise;
import io.netty.channel.socket.SocketChannel;
import io.netty.util.concurrent.ImmediateEventExecutor;
import kinoko.provider.ItemProvider;
import kinoko.bot.CrewActions;
import kinoko.provider.MapProvider;
import kinoko.provider.MobProvider;
import kinoko.provider.NpcProvider;
import kinoko.provider.ReactorProvider;
import kinoko.server.ServerConfig;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.server.node.Client;
import kinoko.server.node.ServerExecutor;
import kinoko.world.GameConstants;
import kinoko.world.field.Field;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.drop.DropEnterType;
import kinoko.world.field.drop.DropLeaveType;
import kinoko.world.field.drop.DropOwnType;
import kinoko.world.field.mob.Mob;
import kinoko.world.field.mob.MobLeaveType;
import kinoko.world.item.*;
import kinoko.world.user.*;
import kinoko.world.user.stat.CharacterStat;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static kinoko.script.party.EllinForestPQ.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class EllinForestPQTest {
    @Test void eligibilityKeepsHistoricalLevelAndJobLimits() {
        assertTrue(eligible(44, 110, 1));
        assertTrue(eligible(55, 430, 1));
        assertTrue(eligible(50, 520, 1));
        assertFalse(eligible(43, 110, 1));
        assertFalse(eligible(56, 110, 1));
        assertFalse(eligible(50, 1100, 1));
        assertFalse(eligible(50, 2100, 1));
        assertFalse(eligible(50, 3500, 1));
        assertFalse(eligible(50, 520, 0));
    }

    @Test void nativeTreeConvertsOnlyInItsFootprintAndTheThornbushNeedsFourDrops() {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY, "Map.wz")), "Requires installed v95 WZ");
        MapProvider.initialize();
        NpcProvider.initialize();
        ReactorProvider.initialize();
        var map = MapProvider.getMapInfo(STAGE_TWO).orElseThrow();
        var instance = new Instance(24, LOBBY, null, Instant.now().plusSeconds(TIME_LIMIT));
        var storage = InstanceFieldStorage.from(instance, List.of(map));
        var field = storage.getFieldById(STAGE_TWO).orElseThrow();
        var tree = field.getReactorPool().getByTemplateId(EllinPoisonStage.TREE).orElseThrow();
        var gate = field.getReactorPool().getByTemplateId(EllinPoisonStage.THORNBUSH).orElseThrow();
        var treeTemplate = ReactorProvider.getReactorTemplate(EllinPoisonStage.TREE).orElseThrow();
        assertEquals("pFItem0", treeTemplate.getAction());
        assertTrue(EllinPoisonStage.isTreeLanding(field, tree.getX(), tree.getY()));
        assertFalse(EllinPoisonStage.isTreeLanding(field, tree.getX() + 101, tree.getY()));
        assertFalse(EllinPoisonStage.isTreeLanding(field, tree.getX(), tree.getY() - 52));
        var gateTemplate = ReactorProvider.getReactorTemplate(EllinPoisonStage.THORNBUSH).orElseThrow();
        for (int i = 0; i < 4; i++) {
            assertFalse(EllinPoisonStage.gateOpen(field));
            assertTrue(gateTemplate.getDropEvent(i, EllinPoisonStage.CONCENTRATED, 0, 0).isEmpty());
            var nativeDrop = gateTemplate.getDropEvent(i, EllinPoisonStage.DILUTED, 0, 0).orElseThrow();
            gate.setState(nativeDrop.getNextState());
        }
        assertTrue(EllinPoisonStage.gateOpen(field));
    }

    @Test void actualTreeAndThornbushConsumeOnlyTheirRealDrops() throws Exception {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY, "Map.wz")), "Requires installed v95 WZ");
        ItemProvider.initialize();
        MapProvider.initialize();
        NpcProvider.initialize();
        ReactorProvider.initialize();
        MobProvider.initialize();
        var instance = new Instance(25, LOBBY, null, Instant.now().plusSeconds(TIME_LIMIT));
        protectStageItems(instance);
        instance.setVariable("ellin_preview", "1");
        instance.setVariable("ellin_party", "7");
        var storage = InstanceFieldStorage.from(instance, List.of(MapProvider.getMapInfo(STAGE_TWO).orElseThrow()));
        instance.setFieldStorage(storage);
        var field = storage.getFieldById(STAGE_TWO).orElseThrow();
        var user = fixtureUser(field);
        var tree = field.getReactorPool().getByTemplateId(EllinPoisonStage.TREE).orElseThrow();
        var gate = field.getReactorPool().getByTemplateId(EllinPoisonStage.THORNBUSH).orElseThrow();
        var mob = new Mob(MobProvider.getMobTemplate(EllinPoisonStage.STONE_BUG).orElseThrow(),
                null, tree.getX(), tree.getY(), 1);
        mob.setField(field);
        var drops = field.getDropPool();
        user.setX(tree.getX());
        user.setY(tree.getY());
        ServerExecutor.submit(field, () -> {
            // Match a legitimate kill landing beside the tree; the real drop handler drives the conversion.
            assertTrue(EllinPoisonStage.dropStoneBugPoison(mob, user, 0));
            var poison = drops.getBy(drop -> drop.getItem() != null
                    && drop.getItem().getItemId() == EllinPoisonStage.CONCENTRATED).orElseThrow();
            drops.pickUpDrop(user, poison, DropLeaveType.PICKED_UP_BY_USER, 0);
            assertTrue(drops.getById(poison.getId()).isPresent(), "unpurified poison cannot be picked up");
        }).get(5, TimeUnit.SECONDS);
        await(() -> drops.getBy(drop -> drop.getItem() != null
                && drop.getItem().getItemId() == EllinPoisonStage.DILUTED).isPresent());
        var real = drops.getBy(drop -> drop.getItem() != null
                && drop.getItem().getItemId() == EllinPoisonStage.DILUTED).orElseThrow();
        assertSame(tree, real.getSource());
        assertNull(real.getItem().getDateExpire(), "the dose does not expire in inventory");
        assertEquals(instance.getExpireTime(), real.getExpireTime(), "ground expiry follows the run, not the 120-second loot timer");
        ServerExecutor.submit(field, () -> {
            var ordinary = Drop.money(DropOwnType.NOOWN, user, 1, 0);
            drops.addDrop(ordinary, DropEnterType.CREATE, user.getX(), user.getY(), 0);
            drops.expireDrops(Instant.now().plusSeconds(GameConstants.DROP_REMAIN_ON_GROUND_TIME + 1));
            assertTrue(drops.getById(ordinary.getId()).isEmpty(), "ordinary loot still times out");
            assertTrue(drops.getById(real.getId()).isPresent(), "real diluted poison survives the ordinary cleanup");
        }).get(5, TimeUnit.SECONDS);
        ServerExecutor.submit(field, () -> drops.pickUpDrop(user, real, DropLeaveType.PICKED_UP_BY_USER, 0))
                .get(5, TimeUnit.SECONDS);
        assertEquals(1, user.getInventoryManager().getItemCount(EllinPoisonStage.DILUTED));

        // Use one converted item plus three fixture items, each dropped from feet through the real inventory handler.
        var nav = new kinoko.bot.CrewNavigation(field.getMapInfo(), MapProvider.getPhysicsConstants(), 100, 100);
        var stand = nav.points().stream()
                .filter(point -> point.motion() == kinoko.bot.CrewNavigation.Motion.WALK)
                .filter(point -> Math.abs(point.x() - gate.getX()) < 100)
                .filter(point -> EllinPoisonStage.isGateLanding(field, point.x(), point.y()))
                .findFirst().orElseThrow();
        user.setX(stand.x());
        user.setY(stand.y());
        user.setFoothold(stand.foothold());
        var info = ItemProvider.getItemInfo(EllinPoisonStage.DILUTED).orElseThrow();
        for (int i = 1; i <= 4; i++) {
            assertFalse(EllinPoisonStage.gateOpen(field));
            final int wanted = i;
            ServerExecutor.submit(field, () -> {
                if (wanted > 1) {
                    var item = info.createItem(user.getNextItemSn(), 1, ItemVariationOption.NORMAL);
                    assertTrue(user.getInventoryManager().addItem(item).isPresent());
                }
                assertTrue(CrewActions.drop(user, EllinPoisonStage.DILUTED, 1));
                assertEquals(0, user.getInventoryManager().getItemCount(EllinPoisonStage.DILUTED));
            }).get(5, TimeUnit.SECONDS);
            await(() -> gate.getState() == wanted);
            if (wanted < 4) {
                assertTrue(instance.getVariable("ellin_clear_notice_" + STAGE_TWO).isEmpty());
                await(() -> instance.getVariable("ellin_poison_notice_" + wanted).isPresent());
            }
        }
        assertTrue(EllinPoisonStage.gateOpen(field));
        await(() -> instance.getVariable("ellin_clear_notice_" + STAGE_TWO).isPresent());
    }

    private static void await(BooleanSupplier check) throws InterruptedException {
        var until = Instant.now().plusSeconds(GameConstants.REACTOR_DROP_DELAY + 3L);
        while (!check.getAsBoolean() && Instant.now().isBefore(until)) Thread.sleep(25);
        assertTrue(check.getAsBoolean(), "the native reactor did not consume or convert its drop");
    }

    static User fixtureUser(Field field) {
        return fixtureUser(field, 1, false);
    }

    static User fixtureUser(Field field, int id, boolean automated) {
        var socket = (SocketChannel) Proxy.newProxyInstance(SocketChannel.class.getClassLoader(),
                new Class<?>[]{SocketChannel.class}, (p, m, a) -> {
                    if (m.getName().equals("writeAndFlush")) {
                        return new DefaultChannelPromise((Channel) p, ImmediateEventExecutor.INSTANCE).setSuccess();
                    }
                    throw new AssertionError(m);
                });
        var data = new CharacterData(id);
        var stat = new CharacterStat();
        stat.setId(id);
        stat.setName("EllinFixture" + id);
        stat.setLevel((short) 50);
        stat.setHp(500);
        data.setCharacterStat(stat);
        data.setItemSnCounter(new AtomicInteger(1));
        var inventory = new InventoryManager();
        inventory.setEquipped(new Inventory(100));
        inventory.setEquipInventory(new Inventory(24));
        inventory.setConsumeInventory(new Inventory(24));
        inventory.setInstallInventory(new Inventory(24));
        inventory.setEtcInventory(new Inventory(24));
        inventory.setCashInventory(new Inventory(24));
        data.setCoupleRecord(new kinoko.world.user.data.CoupleRecord());
        data.setSkillManager(new kinoko.world.skill.SkillManager());
        data.setQuestManager(new kinoko.world.quest.QuestManager());
        data.setInventoryManager(inventory);
        var client = new Client(null, socket, automated);
        var user = new User(client, data);
        client.setUser(user);
        user.setPartyInfo(new PartyInfo(7, id - 1, !automated));
        user.setField(field);
        field.getUserPool().addUser(user);
        return user;
    }

    @Test void nativeBindingsAndAllFiftyTreesGateTheFirstExit() {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY, "Map.wz")), "Requires installed v95 WZ");
        MapProvider.initialize();
        MobProvider.initialize();
        NpcProvider.initialize();
        var lobby = MapProvider.getMapInfo(LOBBY).orElseThrow();
        var entrance = MapProvider.getMapInfo(ENTRANCE).orElseThrow();
        var first = MapProvider.getMapInfo(STAGE_ONE).orElseThrow();
        var second = MapProvider.getMapInfo(STAGE_TWO).orElseThrow();
        assertTrue(lobby.getLifeInfos().stream().anyMatch(l -> l.getTemplateId() == 2133000));
        assertEquals("party6_entry", NpcProvider.getNpcTemplate(2133000).orElseThrow().getScript());
        assertEquals("party6_elin", NpcProvider.getNpcTemplate(2133001).orElseThrow().getScript());
        assertEquals("party6_stage", entrance.getPortalByName("east00").orElseThrow().getScript());
        assertEquals("party6_stage", first.getPortalByName("east00").orElseThrow().getScript());
        assertTrue(second.getPortalByName("sp").isPresent());

        var instance = new Instance(23, LOBBY, null, Instant.now().plusSeconds(TIME_LIMIT));
        var storage = InstanceFieldStorage.from(instance, List.of(entrance, first, second));
        instance.setFieldStorage(storage);
        var field = storage.getFieldById(STAGE_ONE).orElseThrow();
        assertFalse(stageOneClear(field, instance), "empty, uninitialized map must not be a clear");
        assertTrue(initializeStageOne(field, instance));
        assertEquals(50, field.getMobPool().getCount());
        assertFalse(stageOneClear(field, instance));
        var mobs = new java.util.ArrayList<kinoko.world.field.mob.Mob>();
        field.getMobPool().forEach(mobs::add);
        for (int i = 0; i < 49; i++) field.getMobPool().removeMob(mobs.get(i), MobLeaveType.ETC);
        assertFalse(stageOneClear(field, instance));
        assertTrue(initializeStageOne(field, instance));
        assertEquals(1, field.getMobPool().getCount(), "repeated request must not respawn the stage");
        instance.mobDefeated(mobs.get(48));
        assertTrue(instance.getVariable("ellin_clear_notice_" + STAGE_ONE).isEmpty());
        field.getMobPool().removeMob(mobs.getLast(), MobLeaveType.ETC);
        instance.mobDefeated(mobs.getLast());
        assertEquals("1", instance.getVariable("ellin_clear_notice_" + STAGE_ONE).orElseThrow());
        assertTrue(stageOneClear(field, instance));
        assertFalse(stageOneClear(storage.getFieldById(STAGE_TWO).orElseThrow(), instance));
    }
}
