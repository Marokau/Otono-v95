package kinoko.bot;

import io.netty.channel.DefaultChannelPromise;
import kinoko.handler.stage.MigrationHandler;
import kinoko.handler.user.AttackHandler;
import kinoko.provider.*;
import kinoko.server.header.OutHeader;
import kinoko.server.node.ChannelServerNode;
import kinoko.server.node.Client;
import kinoko.server.packet.NioBufferInPacket;
import kinoko.server.packet.OutPacket;
import kinoko.world.field.mob.Mob;
import kinoko.world.item.BodyPart;
import kinoko.world.skill.Attack;
import kinoko.world.skill.AttackInfo;
import kinoko.world.user.Account;
import kinoko.world.user.User;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Uses installed v95 data, an isolated one-bot field, and the native shop and attack handlers. */
class OverworldHuntTest {
    private static final int TOWN = 310000000, HUNT = 310030000, CAROL = 2150002;
    private static final int GUN = 1492014, BULLET = 2330000;
    private final HashMap<Integer, CrewNavigation> graphs = new HashMap<>();

    @BeforeAll
    static void providers() {
        MapProvider.initialize(); NpcProvider.initialize(); MobProvider.initialize();
        ReactorProvider.initialize(); ItemProvider.initialize(); SkillProvider.initialize();
        EtcProvider.initialize(); StringProvider.initialize(); QuestProvider.initialize();
        RewardProvider.initialize(); ShopProvider.initialize();
        kinoko.script.common.ScriptDispatcher.initialize();
    }

    @Test
    @Timeout(120)
    void buysAmmoAtCarolAndReturnsThroughPortalToEarnXp() throws Exception {
        runCarolHunt(false);
    }

    @Test
    @Timeout(120)
    void sharedShopVisitReturnsThroughPortalToEarnXp() throws Exception {
        runCarolHunt(true);
    }

    private void runCarolHunt(boolean sharedShop) throws Exception {
        var central = new CrewChannel(null);
        var channel = new CrewChannel(null);
        var node = new ChannelServerNode(0, 0);
        var future = ChannelServerNode.class.getDeclaredField("centralClientFuture");
        future.setAccessible(true);
        future.set(node, new DefaultChannelPromise(central));
        var client = new Client(node, channel, true);
        client.setAccount(new Account(957, "huntregression"));
        var data = KpqCrewPreparation.create(957, 957, "HuntTest",
                KpqCrewPreparation.Role.MAGE, 17, HUNT);
        data.getCharacterStat().setJob((short)3500);
        data.getCharacterStat().setBaseDex((short)93);
        var gun = ItemProvider.getItemInfo(GUN).orElseThrow().createItem(data.getNextItemSn());
        data.getInventoryManager().getEquipped().putItem(BodyPart.WEAPON.getValue(), gun);
        data.getInventoryManager().setMoney(700);
        var bot = new User(client, data);
        client.setUser(bot);
        var field = node.getFieldById(HUNT).orElseThrow();
        var town = node.getFieldById(TOWN).orElseThrow();
        var entry = field.getMapInfo().getPortalInfos().stream()
                .filter(p -> p.getX() == -702).min(java.util.Comparator.comparingInt(p -> Math.abs(p.getY() + 10)))
                .orElseGet(() -> field.getPortalById(0).orElseThrow());
        try {
            bot.warp(field, entry, false, false);
            assertTrue(awaitField(bot, HUNT, Duration.ofSeconds(5)));
            bot.validateStat();
            var profile = OverworldAmmoSupply.profile(BULLET, 5, 100);
            var journey = new Journey();
            var hunt = new OverworldHunt(bot);
            var range = new OverworldAttackPosition.Range(95, 250, 55);
            assertEquals(0, OverworldAmmoSupply.stock(bot, profile));
            assertEquals(OverworldAmmoSupply.Status.CAN_RESTOCK, OverworldAmmoSupply.assess(bot, profile, CAROL));
            boolean gained = false;
            for (int n = 0; n < 24 && !gained; n++) {
                var candidates = List.of(new OverworldAmmoSupply.Destination(TOWN, CAROL, 1));
                var policy = new OverworldShop.Policy(profile, new OverworldShop.PotionStock(0, 1), null,
                        java.util.Map.of(), java.util.Set.of(), java.util.Set.of(), 1);
                var step = sharedShop
                        ? hunt.stepWithShop(policy, candidates, journey, this::navigation, m -> true,
                                range, this::shoot, Duration.ofSeconds(65))
                        : hunt.step(profile, candidates, journey, this::navigation, m -> true,
                                range, this::shoot, Duration.ofSeconds(65));
                if (n == 0) {
                    var bill = step.resupply().orElseThrow(() -> new AssertionError("No shop transaction: " + step));
                    assertTrue(bill.after() > bill.before() && bill.spent() > 0, bill.toString());
                    if (sharedShop) {
                        var receipt = step.shop().orElseThrow();
                        assertTrue(receipt.trades().stream().anyMatch(t ->
                                t.kind() == OverworldShop.Kind.AMMO_BOUGHT && t.itemId() == BULLET));
                        assertEquals(700 + receipt.trades().stream().mapToInt(OverworldShop.Trade::mesoDelta).sum(),
                                bot.getInventoryManager().getMoney());
                    } else {
                        assertEquals(700 - bill.spent(), bot.getInventoryManager().getMoney());
                    }
                    assertFalse(bot.hasDialog());
                }
                assertEquals(HUNT, bot.getFieldId());
                settleArrival(bot);
                gained = step.earnedXp();
                if (!gained) Thread.sleep(700);
            }
            assertTrue(gained, "Native ammo purchase must be followed by a real kill and earned XP");
            assertEquals(1, journey.shopVisits);
            assertEquals(1, journey.returns);
        } finally {
            CrewMotion.cancel(bot);
            field.getFieldEventFuture().cancel(true);
            town.getFieldEventFuture().cancel(true);
            channel.finishAndReleaseAll();
            central.finishAndReleaseAll();
        }
    }

    private static boolean awaitField(User bot, int wanted, Duration budget) throws InterruptedException {
        long deadline = System.nanoTime() + budget.toNanos();
        do {
            if (bot.getFieldId() == wanted && bot.getField().getUserPool().getById(bot.getCharacterId()).isPresent()) return true;
            Thread.sleep(35);
        } while (System.nanoTime() - deadline < 0);
        return false;
    }

    // The headless client has no gravity frames after a native portal arrival.
    // Reconcile an arrival no more than 12 pixels from a real surface, never relocate along X.
    private static void settleArrival(User user) {
        if (user.getFoothold() != 0) return;
        user.getField().getFootholdBelow(user.getX(), user.getY()-12).ifPresent(floor -> {
            int y = floor.getYFromX(user.getX());
            if (Math.abs(y-user.getY()) <= 12) {
                user.setY(y);
                user.setFoothold(floor.getSn());
            }
        });
    }

    private CrewNavigation navigation(User user) {
        return graphs.computeIfAbsent(user.getFieldId(), id -> new CrewNavigation(
                user.getField().getMapInfo(), MapProvider.getPhysicsConstants(), 100, 100));
    }

    private boolean walk(User user, int x, int y, Duration budget) throws InterruptedException {
        settleArrival(user);
        var g = navigation(user);
        int local = g.groundNodeOnFoothold(user.getX(), user.getFoothold())
                .orElseGet(() -> g.groundNode(user.getX(), user.getY()).orElse(-1));
        if (local < 0) throw new AssertionError("No ground on field " + user.getFieldId() + " at " + user.getX() + "," + user.getY());
        var p = g.routeToGroundMatching(local, q -> Math.abs(q.x()-x)<=25 && Math.abs(q.y()-y)<=33);
        if (p.isEmpty()) throw new AssertionError("No path on field " + user.getFieldId() + " from " + user.getX() + "," + user.getY() + " to " + x + "," + y);
        try {
            return CrewMotion.moveTo(user, g, p.orElseThrow().node())
                    .get(Math.max(1, budget.toMillis()), TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException | java.util.concurrent.ExecutionException e) {
            return false;
        }
    }

    private boolean portal(User user, String name, int destination, Duration budget) throws InterruptedException {
        long deadline = System.nanoTime() + budget.toNanos();
        var p = user.getField().getPortalByName(name).orElseThrow();
        if (!walk(user, p.getX(), p.getY(), budget)) return false;
        var out = OutPacket.of();
        out.encodeByte(user.getFieldKey()); out.encodeInt(0); out.encodeString(name);
        out.encodeShort(user.getX()); out.encodeShort(user.getY());
        out.encodeByte(0); out.encodeByte(0); out.encodeByte(0);
        MigrationHandler.handleUserTransferFieldRequest(user, new NioBufferInPacket(out.getData()));
        boolean arrived = awaitField(user, destination, Duration.ofNanos(Math.max(0L,deadline-System.nanoTime())));
        if (arrived) settleArrival(user);
        return arrived;
    }

    private final class Journey implements OverworldHunt.Travel {
        int shopVisits, returns;
        @Override public boolean toShop(User user, OverworldAmmoSupply.Destination shop, Duration budget)
                throws InterruptedException {
            long deadline = System.nanoTime() + budget.toNanos();
            if (!portal(user, "west00", shop.mapId(), budget)) return false;
            var npc = user.getField().getNpcPool().getByTemplateId(shop.npcTemplateId()).orElseThrow();
            boolean reached = walk(user,npc.getX(),npc.getY(),Duration.ofNanos(Math.max(0L,deadline-System.nanoTime())));
            if (reached) shopVisits++;
            return reached;
        }

        @Override public boolean toMap(User user, int mapId, Duration budget) throws InterruptedException {
            boolean returned = portal(user, "east00", mapId, budget);
            if (returned) returns++;
            return returned;
        }
    }

    private boolean shoot(User user, Mob mob) {
        int slot = user.getInventoryManager().getConsumeInventory().getItems().entrySet().stream()
                .filter(e -> e.getValue().getItemId() == BULLET && e.getValue().getQuantity() > 0)
                .mapToInt(java.util.Map.Entry::getKey).min().orElse(0);
        if (slot == 0) return false;
        var attack = new Attack(OutHeader.UserShootAttack);
        attack.mask=0x11; attack.attackSpeed=6; attack.bulletPosition=(short)slot;
        attack.actionAndDir=(short)(0x64|(mob.getX()<user.getX()?0x8000:0));
        attack.userX=(short)user.getX(); attack.userY=(short)user.getY();
        var hit = new AttackInfo();
        hit.mob=mob; hit.mobId=mob.getId(); hit.hitX=(short)mob.getX(); hit.hitY=(short)mob.getY();
        attack.getAttackInfo().add(hit);
        AttackHandler.handleAutomatedAttack(user,attack);
        return true;
    }
}
