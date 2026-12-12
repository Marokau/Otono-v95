package kinoko.bot;

import io.netty.channel.Channel;
import io.netty.channel.DefaultChannelPromise;
import io.netty.channel.socket.SocketChannel;
import io.netty.util.concurrent.ImmediateEventExecutor;
import kinoko.provider.*;
import kinoko.script.party.HenesysPQ;
import kinoko.script.common.ScriptManager;
import kinoko.server.ServerConfig;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.server.node.Client;
import kinoko.world.GameConstants;
import kinoko.world.field.Field;
import kinoko.world.field.reactor.Reactor;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.mob.Mob;
import kinoko.world.item.*;
import kinoko.world.user.*;
import kinoko.world.user.stat.CharacterStat;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static kinoko.script.party.HenesysPQ.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Installed-v95 fixture: real data, timers and pickup, with controlled positions and no server or saves. */
class HpqNativeTest {
    @BeforeAll static void providers() {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY, "Map.wz")), "Requires installed v95 WZ");
        ItemProvider.initialize();
        MapProvider.initialize();
        MobProvider.initialize();
        ReactorProvider.initialize();
        RewardProvider.initialize();
        SkillProvider.initialize();
        StringProvider.initialize();
    }

    @Test void primroseSeedCanBeDroppedAndMatchesAllSixNativeReceptors() {
        var seed = ItemProvider.getItemInfo(PRIMROSE_SEED).orElseThrow();
        assertFalse(seed.isTradeBlock(seed.createItem(1, 1, ItemVariationOption.NORMAL)));
        assertFalse(seed.isAccountSharable());
        for (int reactor : PRIMROSE_REACTORS) {
            assertTrue(ReactorProvider.getReactorTemplate(reactor).orElseThrow()
                    .getDropEvent(0, PRIMROSE_SEED, 0, 0).isPresent(), "Reactor " + reactor);
        }
    }

    @Test void planterDropsFromFootLevelAndNativeReactorsConsumeAllSixSeeds() throws InterruptedException {
        var map = MapProvider.getMapInfo(PRIMROSE_HILL).orElseThrow();
        var fields = new ArrayList<Field>();
        var flowers = new ArrayList<Reactor>();
        var moons = new ArrayList<Reactor>();
        record Position(int x, int y, int foothold) {}
        int affectedByOverheadFloor = 0;
        try {
            for (var info : map.getReactorInfos()) {
                if (!PRIMROSE_REACTORS.contains(info.getTemplateId())) continue;
                var field = new Field(null, map);
                fields.add(field);
                var sword = user(field, 10 + fields.size(), false);
                var template = ReactorProvider.getReactorTemplate(info.getTemplateId()).orElseThrow();
                var flower = Reactor.from(template, info);
                var moonInfo = map.getReactorInfos().stream().filter(r -> r.getTemplateId() == MOON_REACTOR)
                        .findFirst().orElseThrow();
                var moon = Reactor.from(ReactorProvider.getReactorTemplate(MOON_REACTOR).orElseThrow(), moonInfo);
                field.getReactorPool().addReactor(flower);
                field.getReactorPool().addReactor(moon);
                flowers.add(flower);
                moons.add(moon);
                var area = template.getDropEvent(0, PRIMROSE_SEED, 0, 0).orElseThrow().getRect()
                        .translate(info.getX(), info.getY());
                Position stand = null;
                boolean oldPredictionMissed = false;
                for (var floor : map.getFootholds()) {
                    if (floor.isWall()) continue;
                    for (int x = Math.max(area.getLeft(), floor.getX1()); x <= Math.min(area.getRight(), floor.getX2()); x++) {
                        int y = floor.getYFromX(x);
                        if (!area.isInsideRect(x, y)) continue;
                        var oldFloor = map.getFootholdBelow(x, y - GameConstants.DROP_HEIGHT);
                        int oldY = oldFloor.isPresent() ? oldFloor.get().getYFromX(x) : y - GameConstants.DROP_HEIGHT;
                        if (stand == null || !area.isInsideRect(x, oldY)) stand = new Position(x, y, floor.getSn());
                        if (!area.isInsideRect(x, oldY)) { oldPredictionMissed = true; break; }
                    }
                    if (oldPredictionMissed) break;
                }
                assertNotNull(stand, "flower has a reachable drop surface: " + info.getTemplateId());
                if (oldPredictionMissed) affectedByOverheadFloor++;
                sword.setX(stand.x());
                sword.setY(stand.y());
                sword.setFoothold(stand.foothold());
                var seed = ItemProvider.getItemInfo(PRIMROSE_SEED).orElseThrow().createItem(1, 1, ItemVariationOption.NORMAL);
                assertTrue(sword.getInventoryManager().addItem(seed).isPresent());
                new HpqSeedRun().tick(sword, null, field, System.currentTimeMillis());
                assertEquals(0, sword.getInventoryManager().getItemCount(PRIMROSE_SEED),
                        "crew planted from foot level at flower " + info.getTemplateId());
                var dropped = field.getDropPool().getBy(d -> d.getSource() == sword).orElseThrow();
                assertTrue(area.isInsideRect(dropped.getX(), dropped.getY()), "real inventory drop reached the flower");
            }
            assertEquals(6, flowers.size());
            assertTrue(affectedByOverheadFloor > 0, "fixture exercises a placement the previous height predicted incorrectly");
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(GameConstants.REACTOR_DROP_DELAY + 3);
            while (moons.stream().anyMatch(moon -> moon.getState() != 1) && System.nanoTime() < deadline) Thread.sleep(25);
            for (int i = 0; i < flowers.size(); i++) {
                assertTrue(flowers.get(i).isLastState(), "flower accepted its seed: " + flowers.get(i).getTemplateId());
                assertEquals(1, moons.get(i).getState());
                assertTrue(fields.get(i).getDropPool().getBy(d -> d.getItem().getItemId() == PRIMROSE_SEED).isEmpty());
            }
        } finally {
            for (var field : fields) field.getFieldEventFuture().cancel(true);
        }
    }

    @Test void helperHitsNativePlantWhilePlanterIsOutOfReach() {
        var map = MapProvider.getMapInfo(PRIMROSE_HILL).orElseThrow();
        var instance = new Instance(1, 910010300, null, Instant.now().plusSeconds(600));
        instance.setVariable(CREW_INSTANCE_KEY, "1");
        var field = new Field(InstanceFieldStorage.from(instance, List.of()), map);
        try {
            for (int id : new int[]{MOON_REACTOR, 9108000, 9102002}) {
                var info = map.getReactorInfos().stream().filter(r -> r.getTemplateId() == id).findFirst().orElseThrow();
                field.getReactorPool().addReactor(Reactor.from(ReactorProvider.getReactorTemplate(id).orElseThrow(), info));
            }
            var plant = field.getReactorPool().getByTemplateId(9102002).orElseThrow();
            var sword = user(field, 20, false);
            var archer = user(field, 21, false);
            sword.setX(plant.getX() + 200);
            sword.setY(plant.getY());
            archer.setX(plant.getX() + 10);
            archer.setY(plant.getY());
            var run = new HpqSeedRun();
            long now = System.currentTimeMillis();
            run.tick(sword, archer, field, now);
            assertEquals(1, plant.getState(), "only the archer was in plant-hit range");
            run.tick(sword, archer, field, now + 1);
            assertEquals(1, plant.getState(), "both bots share the plant-hit cooldown");

            // Run the native plant's reward callback as the archer and pick up as the other teammate.
            var sm = (ScriptManager) Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),
                    new Class<?>[]{ScriptManager.class}, (p, m, a) -> switch (m.getName()) {
                        case "getUser" -> archer;
                        case "getSource" -> plant;
                        default -> throw new AssertionError(m.getName());
                    });
            HenesysPQ.moonItem0(sm);
            var seed = field.getDropPool().getBy(d -> d.getSource() == plant).orElseThrow();
            assertTrue(seed.canPickUp(sword), "the archer's seed is immediately shared with the planter");
            assertFalse(seed.canPickUp(user(field, 22, true, 8)), "unrelated parties cannot take the seed immediately");
            sword.setX(seed.getX());
            sword.setY(seed.getY());
            assertTrue(CrewActions.pickUp(sword, seed));
            assertEquals(1, sword.getInventoryManager().getItemCount(PRIMROSE_SEED));
        } finally {
            field.getFieldEventFuture().cancel(true);
        }
    }

    @Test void moonBunnyDoesNotDealContactDamageOrKnockBackItsCrew() {
        var map = MapProvider.getMapInfo(PRIMROSE_HILL).orElseThrow();
        var instance = new Instance(1, PRIMROSE_HILL, null, Instant.now().plusSeconds(600));
        var field = new Field(InstanceFieldStorage.from(instance, List.of()), map);
        try {
            user(field, 51, true);
            var sword = user(field, 52, false);
            var bunny = new Mob(MobProvider.getMobTemplate(MOON_BUNNY).orElseThrow(), null, -180, -196, 1);
            field.getMobPool().addMob(bunny);
            sword.setX(bunny.getX());
            sword.setY(bunny.getY());
            assertTrue(CrewEncounters.bounds(bunny).isInsideRect(sword.getX(), sword.getY() - 10));
            CrewEncounters.checkMovingContact(sword);
            new CrewEncounters().tick(field, List.of(sword), System.currentTimeMillis());
            assertEquals(500, sword.getHp());
            assertFalse(CrewMotion.isMoving(sword));
        } finally {
            field.getFieldEventFuture().cancel(true);
        }
    }

    @Test void lethalMonsterHitRemovesMoonBunnyAndStopsCakeProduction() {
        var map = MapProvider.getMapInfo(PRIMROSE_HILL).orElseThrow();
        var instance = new Instance(1, PRIMROSE_HILL, null, Instant.now().plusSeconds(600));
        var field = new Field(InstanceFieldStorage.from(instance, List.of()), map);
        try {
            var leader = user(field, 54, true);
            for (int attack : new int[]{0, 100}) {
                // Zero attack produces the 1 HP minimum hit; 100 always overkills 1 HP.
                var template = new kinoko.provider.mob.MobTemplate(100100, 1, 0, 100, 0, attack,
                        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                        false, false, false, false, false, false,
                        java.util.Map.of(), List.of(), java.util.Map.of(), java.util.Set.of(), List.of(), 0);
                var attacker = new Mob(template, null, -180, -196, 1);
                var bunny = new Mob(MobProvider.getMobTemplate(MOON_BUNNY).orElseThrow(), null, -180, -196, 1);
                field.getMobPool().addMob(attacker);
                field.getMobPool().addMob(bunny);
                bunny.setHp(1);
                var packet = kinoko.server.packet.OutPacket.of();
                packet.encodeInt(attacker.getId());
                packet.encodeInt(leader.getCharacterId());
                packet.encodeInt(bunny.getId());
                kinoko.handler.field.MobHandler.handleMobHitByMob(leader,
                        new kinoko.server.packet.NioBufferInPacket(packet.getData()));
                assertEquals(0, bunny.getHp(), "lethal hit: attack=" + attack);
                assertTrue(field.getMobPool().getById(bunny.getId()).isEmpty(), "Bunny left the field");
                field.getMobPool().updateMobs(Instant.now().plusSeconds(30));
                assertTrue(field.getDropPool().getBy(d -> d.getItem() != null
                        && d.getItem().getItemId() == MOON_BUNNYS_RICE_CAKE).isEmpty(), "no new cakes");
            }
        } finally {
            field.getFieldEventFuture().cancel(true);
        }
    }

    @Test void hpqFinishesLongClimbWithoutJumpsFromTheMiddle() {
        var map = MapProvider.getMapInfo(PRIMROSE_HILL).orElseThrow();
        var instance = new Instance(1, PRIMROSE_HILL, null, Instant.now().plusSeconds(600));
        var field = new Field(InstanceFieldStorage.from(instance, List.of()), map);
        try {
            var bot = user(field, 53, false);
            bot.validateStat();
            var nav = KpqRun.navigation(bot);
            var points = nav.points();
            int start = java.util.stream.IntStream.range(0, points.size())
                    .filter(i -> points.get(i).x() == 88 && points.get(i).y() == -568 && points.get(i).foothold() == 0)
                    .findFirst().orElseThrow();
            int end = nav.groundNode(88, -642).orElseThrow();
            var route = nav.route(start, end);
            assertFalse(route.isEmpty());
            assertTrue(route.stream().flatMap(edge -> edge.frames().stream())
                    .noneMatch(frame -> frame.point().motion() == CrewNavigation.Motion.AIR));
            assertTrue(route.stream().flatMap(edge -> edge.frames().stream())
                    .anyMatch(frame -> frame.point().x() == 88 && frame.point().y() == -640));
            int releases = 0;
            for (int i = 0; i < points.size(); i++) {
                var origin = points.get(i);
                if (origin.motion() == CrewNavigation.Motion.WALK) continue;
                for (var edge : nav.edgesFrom(i)) {
                    var first = edge.frames().getFirst();
                    if (first.point().motion() != CrewNavigation.Motion.AIR) continue;
                    releases++;
                    assertNotEquals(origin.x(), first.point().x(), "A release must move sideways");
                    assertTrue(first.point().y() >= origin.y(), "No upward ladder launch");
                }
            }
            assertTrue(releases > 0, "Lateral drops remain possible where a ladder has no bottom exit");

            var entry = map.getPortalInfos().stream().filter(portal -> portal.getPortalName().equals("sp"))
                    .findFirst().orElseThrow();
            int spawn = nav.groundNode(entry.getX(), entry.getY()).orElseThrow();
            int bunny = nav.groundNode(-180, -196).orElseThrow();
            int receptors = 0;
            for (var info : map.getReactorInfos()) {
                if (!PRIMROSE_REACTORS.contains(info.getTemplateId())) continue;
                var area = ReactorProvider.getReactorTemplate(info.getTemplateId()).orElseThrow()
                        .getDropEvent(0, PRIMROSE_SEED, 0, 0).orElseThrow().getRect()
                        .translate(info.getX(), info.getY());
                boolean reachable = false;
                for (int i = 0; i < points.size(); i++) {
                    var spot = points.get(i);
                    if (spot.motion() != CrewNavigation.Motion.WALK || !area.isInsideRect(spot.x(), spot.y())) continue;
                    if ((i == spawn || !nav.route(spawn, i).isEmpty()) &&
                            (i == bunny || !nav.route(i, bunny).isEmpty())) {
                        reachable = true;
                        break;
                    }
                }
                assertTrue(reachable, "Climb-and-drop must reach flower " + info.getTemplateId() + " and the Bunny");
                receptors++;
            }
            assertEquals(6, receptors);
        } finally {
            field.getFieldEventFuture().cancel(true);
        }
    }

    @Test void sharedHandlerPinsFallenSeedCrewUntilAnExternalRevive() {
        var map = MapProvider.getMapInfo(PRIMROSE_HILL).orElseThrow();
        var instance = new Instance(1, PRIMROSE_HILL, null, Instant.now().plusSeconds(600));
        instance.setVariable(CREW_INSTANCE_KEY, "1");
        var field = new Field(InstanceFieldStorage.from(instance, List.of()), map);
        try {
            var leader = user(field, 1, true);
            var sword = user(field, 2, false);
            var run = new HpqDefenseRun(leader, List.of(new HpqDefenseRun.Member(sword, KpqCrewPreparation.Role.SWORD)));
            sword.getCharacterStat().setHp(0);
            run.update();
            assertEquals(CrewLifePose.DEAD_STANCE, sword.getMoveAction() & ~1);
            run.update();
            assertEquals(0, sword.getHp(), "HPQ must not auto-revive a fallen companion");
            sword.getCharacterStat().setHp(10); // Simulate a native external revive.
            run.update();
            assertEquals(CrewLifePose.STAND_STANCE, sword.getMoveAction() & ~1);
        } finally {
            field.getFieldEventFuture().cancel(true);
        }
    }

    @Test void cakesAndSeedsOutliveOrdinaryLootForBothPartyTypes() {
        var map = MapProvider.getMapInfo(PRIMROSE_HILL).orElseThrow();
        for (boolean isCrew : new boolean[]{false, true}) {
            var deadline = Instant.now().plusSeconds(600);
            var instance = new Instance(1, 910010300, null, deadline);
            if (isCrew) instance.setVariable(CREW_INSTANCE_KEY, "1");
            var field = new Field(InstanceFieldStorage.from(instance, List.of()), map);
            try {
                var leader = user(field, 1, true);
                var script = (ScriptManager) Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),
                        new Class<?>[]{ScriptManager.class}, (p, m, a) -> {
                            if (m.getName().equals("getField")) return field;
                            throw new AssertionError(m);
                        });
                HenesysPQ.moonrabbit_mapEnter(script);
                var bunny = new Mob(MobProvider.getMobTemplate(MOON_BUNNY).orElseThrow(), null, -180, -196, 1);
                field.getMobPool().addMob(bunny);
                bunny.dropItem(Instant.now().plusSeconds(30));
                var cake = field.getDropPool().getBy(d -> d.getSource() == bunny
                        && d.getItem() != null && d.getItem().getItemId() == MOON_BUNNYS_RICE_CAKE).orElseThrow();
                var seed = Drop.item(kinoko.world.field.drop.DropOwnType.USEROWN, leader,
                        ItemProvider.getItemInfo(PRIMROSE_SEED).orElseThrow().createItem(1, 1), leader.getCharacterId());
                var loot = Drop.item(kinoko.world.field.drop.DropOwnType.USEROWN, leader,
                        ItemProvider.getItemInfo(4000000).orElseThrow().createItem(2, 1), leader.getCharacterId());
                for (var drop : List.of(seed, loot)) {
                    field.getDropPool().addDrop(drop, kinoko.world.field.drop.DropEnterType.CREATE, -180, -196, 0);
                }
                assertEquals(deadline, seed.getExpireTime());
                assertEquals(deadline, cake.getExpireTime());
                field.getMobPool().removeMob(bunny, kinoko.world.field.mob.MobLeaveType.ETC);
                field.getDropPool().expireDrops(loot.getExpireTime().plusSeconds(1));
                assertTrue(field.getDropPool().getById(loot.getId()).isEmpty());
                assertTrue(field.getDropPool().getById(seed.getId()).isPresent());
                assertTrue(field.getDropPool().getById(cake.getId()).isPresent());
                leader.setX(cake.getX());
                leader.setY(cake.getY());
                assertTrue(CrewActions.pickUp(leader, cake), "an older cake still works after Bunny leaves");
                instance.clearRestrictedItems(leader);
                assertEquals(1, leader.getInventoryManager().getItemCount(MOON_BUNNYS_RICE_CAKE),
                        "spare cakes stay in the bag when warping to Tory");
                field.getDropPool().expireDrops(deadline);
                assertTrue(field.getDropPool().getById(seed.getId()).isEmpty());
            } finally {
                field.getFieldEventFuture().cancel(true);
            }
        }
    }

    @Test void crewLeavesBunnyDropsForLeaderAndGivesOneShortcutTip() {
        var instance = new Instance(1, 910010300, null, Instant.now().plusSeconds(600));
        instance.setVariable(CREW_INSTANCE_KEY, "1");
        var field = new Field(InstanceFieldStorage.from(instance, List.of()), MapProvider.getMapInfo(PRIMROSE_HILL).orElseThrow());
        var shortcut = new Field(null, MapProvider.getMapInfo(CLEAR_SHORTCUT).orElseThrow());
        try {
            var leader = user(field, 1, true);
            var sword = user(field, 2, false);
            sword.validateStat();
            var bunny = new Mob(MobProvider.getMobTemplate(MOON_BUNNY).orElseThrow(), null, -180, -196, 1);
            field.getMobPool().addMob(bunny);
            var run = new HpqDefenseRun(leader, List.of(new HpqDefenseRun.Member(sword, KpqCrewPreparation.Role.SWORD)));
            for (int i = 1; i <= CAKES_REQUIRED; i++) {
                bunny.dropItem(Instant.now().plusSeconds(i * 15L));
                var drop = field.getDropPool().getBy(d -> d.getSource() == bunny).orElseThrow();
                sword.setX(drop.getX());
                sword.setY(drop.getY());
                run.update();
                assertTrue(field.getDropPool().getById(drop.getId()).isPresent(), "crew leaves cake on ground");
                assertEquals(0, sword.getInventoryManager().getItemCount(MOON_BUNNYS_RICE_CAKE));
                assertEquals(i == CAKES_REQUIRED, instance.getVariable(HpqCakeRun.TURN_IN_ANNOUNCED).isPresent(),
                        "the tenth cake produced triggers the cue regardless of pickup");
            }
            assertEquals(0, leader.getInventoryManager().getItemCount(MOON_BUNNYS_RICE_CAKE));
            assertEquals("1", instance.getVariable(HpqCakeRun.TURN_IN_ANNOUNCED).orElseThrow());
            field.getMobPool().removeMob(bunny, kinoko.world.field.mob.MobLeaveType.ETC);
            var cakes = new ArrayList<Drop>();
            field.getDropPool().forEach(drop -> {
                if (drop.getSource() == bunny && drop.getItem() != null
                        && drop.getItem().getItemId() == MOON_BUNNYS_RICE_CAKE) cakes.add(drop);
            });
            assertEquals(CAKES_REQUIRED, cakes.size(), "all ten cakes were left for the player");
            for (var cake : cakes) {
                leader.setX(cake.getX());
                leader.setY(cake.getY());
                assertTrue(CrewActions.pickUp(leader, cake), "the cakes can be collected after the Bunny leaves");
            }
            assertEquals(CAKES_REQUIRED, leader.getInventoryManager().getItemCount(MOON_BUNNYS_RICE_CAKE));
            assertFalse(HpqCakeRun.announceIfReady(leader, sword, instance), "only one ready cue");
            assertTrue(instance.getVariable(HpqCakeRun.BONUS_ANNOUNCED).isEmpty());
            instance.setVariable("clear", "1");
            leader.setField(shortcut);
            shortcut.getUserPool().addUser(leader);
            run.update();
            assertTrue(instance.getVariable(HpqCakeRun.BONUS_ANNOUNCED).isEmpty(), "wait for a speaker");
            sword.setField(shortcut);
            shortcut.getUserPool().addUser(sword);
            run.update();
            assertEquals("1", instance.getVariable(HpqCakeRun.BONUS_ANNOUNCED).orElseThrow());
        } finally {
            field.getFieldEventFuture().cancel(true);
            shortcut.getFieldEventFuture().cancel(true);
        }
    }

    @Test void pigTownCrewFightsOnlyInTheBonusAndLeavesLootForThePlayer() {
        var map = MapProvider.getMapInfo(PIG_TOWN).orElseThrow();
        var nativePigs = map.getLifeInfos().stream()
                .filter(info -> info.getLifeType() == kinoko.provider.map.LifeType.MOB)
                .map(kinoko.provider.map.LifeInfo::getTemplateId)
                .collect(java.util.stream.Collectors.toSet());
        assertEquals(PIG_TOWN_MOBS, nativePigs);
        for (int id : nativePigs) {
            var gear = RewardProvider.getMobRewards(id).stream().filter(reward ->
                    reward.getItemId() >= 1000000 && reward.getItemId() < 2000000).toList();
            assertFalse(gear.isEmpty());
            assertEquals(1, gear.stream().map(kinoko.provider.reward.Reward::getProb).distinct().count(),
                    "gear has equal weight for each monster type");
        }
        var instance = new Instance(1, CLEAR_SHORTCUT, null, Instant.now().plusSeconds(300));
        var field = new Field(InstanceFieldStorage.from(instance, List.of()), map);
        try {
            var leader = user(field, 81, true);
            var role = KpqCrewPreparation.Role.SWORD;
            var data = KpqCrewPreparation.create(82, 82, "PigTownTestSword", role, 20, LOBBY);
            var client = new Client(null, new CrewChannel(packet -> {}), true);
            var sword = new User(client, data);
            client.setUser(sword);
            sword.setPartyInfo(new PartyInfo(leader.getPartyId(), 1, false));
            sword.setField(field);
            field.getUserPool().addUser(sword);
            KpqCrewPreparation.equip(sword, role, 20);
            var pigInfo = map.getLifeInfos().stream().filter(info -> info.getTemplateId() == 9300058).findFirst().orElseThrow();
            var pig = new Mob(MobProvider.getMobTemplate(9300058).orElseThrow(), null,
                    pigInfo.getX(), pigInfo.getY(), pigInfo.getFh());
            field.getMobPool().addMob(pig);
            sword.setX(pig.getX());
            sword.setY(pig.getY());
            sword.setFoothold(pig.getFoothold());
            var loot = Drop.item(kinoko.world.field.drop.DropOwnType.PARTYOWN, pig,
                    ItemProvider.getItemInfo(1002013).orElseThrow().createItem(1, 1), leader.getPartyId());
            field.getDropPool().addDrop(loot, kinoko.world.field.drop.DropEnterType.CREATE, sword.getX(), sword.getY(), 0);
            var run = new HpqDefenseRun(leader, List.of(new HpqDefenseRun.Member(sword, KpqCrewPreparation.Role.SWORD)));
            pig.setHp(1);
            run.update();
            assertEquals(1, pig.getHp(), "no crew combat in an unmarked instance");
            instance.setVariable(PIG_TOWN_CREW, "1");
            run.update();
            assertEquals(0, pig.getHp(), "the crew attacks and can finish a Pig");
            assertTrue(field.getDropPool().getById(loot.getId()).isPresent(), "loot stays on the floor");
            assertEquals(0, sword.getInventoryManager().getItemCount(1002013));
            leader.setX(loot.getX());
            leader.setY(loot.getY());
            assertTrue(CrewActions.pickUp(leader, loot), "the player can pick up the crew's loot");
        } finally {
            field.getFieldEventFuture().cancel(true);
        }
    }

    @Test void crewCalloutUsesTheSamePartyChatPacketAsOrbis() {
        var field = new Field(null, MapProvider.getMapInfo(PRIMROSE_HILL).orElseThrow());
        try {
            var speaker = user(field, 2, false);
            var packet = CrewActions.partyChatPacket(speaker, "Speak to Growlie.");
            var wire = new kinoko.server.packet.NioBufferInPacket(packet.getData());
            assertEquals(kinoko.server.header.OutHeader.UserChat.getValue(), wire.decodeShort() & 0xffff);
            assertEquals(speaker.getCharacterId(), wire.decodeInt());
            assertEquals(kinoko.packet.user.ChatType.GROUPPARTY.getValue(), wire.decodeByte());
            assertEquals("Speak to Growlie.", wire.decodeString());
            assertEquals(0, wire.decodeByte(), "not balloon-only");
        } finally {
            field.getFieldEventFuture().cancel(true);
        }
    }

    private static User user(Field field, int id, boolean leader) {
        return user(field, id, leader, 7);
    }

    private static User user(Field field, int id, boolean leader, int partyId) {
        var socket = (SocketChannel) Proxy.newProxyInstance(SocketChannel.class.getClassLoader(),
                new Class<?>[]{SocketChannel.class}, (p, m, a) -> {
                    if (m.getName().equals("isActive")) return true;
                    if (m.getName().equals("writeAndFlush")) {
                        return new DefaultChannelPromise((Channel) p, ImmediateEventExecutor.INSTANCE).setSuccess();
                    }
                    throw new AssertionError(m);
                });
        var data = new CharacterData(id);
        var stat = new CharacterStat();
        stat.setId(id);
        stat.setName("HPqTest" + id);
        stat.setLevel((short) 20);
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
        data.setInventoryManager(inventory);
        data.setCoupleRecord(new kinoko.world.user.data.CoupleRecord());
        data.setSkillManager(new kinoko.world.skill.SkillManager());
        data.setQuestManager(new kinoko.world.quest.QuestManager());
        var client = new Client(null, socket, !leader);
        var user = new User(client, data);
        client.setUser(user);
        user.setPartyInfo(new PartyInfo(partyId, 1, leader));
        user.setField(field);
        field.getUserPool().addUser(user);
        return user;
    }
}
