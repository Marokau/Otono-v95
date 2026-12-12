package kinoko.bot;

import kinoko.provider.ItemProvider;
import kinoko.provider.MapProvider;
import kinoko.provider.NpcProvider;
import kinoko.provider.QuestProvider;
import kinoko.provider.ShopProvider;
import kinoko.provider.SkillProvider;
import kinoko.provider.StringProvider;
import kinoko.provider.item.ItemInfo;
import kinoko.provider.map.LifeType;
import kinoko.provider.quest.act.QuestItemAct;
import kinoko.provider.quest.check.QuestItemCheck;
import kinoko.server.node.Client;
import kinoko.world.field.Field;
import kinoko.world.field.npc.Npc;
import kinoko.world.item.BodyPart;
import kinoko.world.item.InventoryType;
import kinoko.world.item.Item;
import kinoko.world.user.User;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class OverworldShopTest {
    private static final int CAROL = 2150002, KIRIWING = 1100002;
    private static final int BULLET = 2330000, GUN = 1492014;
    private static final int SUBI = 2070000, CLAW = 1472000;
    private static Set<Integer> questIds;
    private static List<ItemInfo> spare;

    @BeforeAll
    static void providers() {
        MapProvider.initialize(); NpcProvider.initialize(); ItemProvider.initialize();
        SkillProvider.initialize(); StringProvider.initialize();
        QuestProvider.initialize(); ShopProvider.initialize();
        questIds = new HashSet<>();
        for (var quest : QuestProvider.getQuestInfos()) {
            for (var checks : List.of(quest.getStartChecks(), quest.getCompleteChecks())) {
                for (var check : checks) if (check instanceof QuestItemCheck itemCheck) {
                    for (var need : itemCheck.getItems()) if (need.getCount() > 0) questIds.add(need.getItemId());
                }
            }
            for (var acts : List.of(quest.getStartActs(), quest.getCompleteActs())) {
                for (var act : acts) if (act instanceof QuestItemAct itemAct) {
                    for (var row : itemAct.getItems()) if (row.getCount() < 0) questIds.add(row.getItemId());
                    for (var row : itemAct.getChoices()) if (row.getCount() < 0) questIds.add(row.getItemId());
                }
            }
        }
        spare = ItemProvider.getItemInfos().stream().filter(OverworldShopTest::ordinaryEtc)
                .filter(item -> !questIds.contains(item.getItemId()) && item.getPrice() <= 250).sorted(Comparator.comparingInt(ItemInfo::getItemId))
                .limit(3).toList();
    }

    private static boolean ordinaryEtc(ItemInfo info) {
        return InventoryType.getByItemId(info.getItemId()) == InventoryType.ETC
                && info.getSlotMax() >= 5 && info.getPrice() >= 5 && !info.isQuest() && !info.isCash()
                && !info.isTradeBlock(info.createItem(1, 5));
    }

    @Test
    void carolSellsKnownSurplusFundsNativeAmmoAndBothPotionsAndKeepsProtectedInventory() {
        try (var f = botAtShop(CAROL, GUN, 1000)) {
            var bot = f.bot;
            var im = bot.getInventoryManager();
            var known = spare.getFirst();
            var reserved = spare.get(1);
            var unknown = spare.get(2);
            var quest = ItemProvider.getItemInfos().stream().filter(OverworldShopTest::ordinaryEtc)
                    .filter(i -> questIds.contains(i.getItemId())).findFirst().orElseThrow();
            put(bot, known, 1, 28, 5);
            put(bot, known, 2, 29, 4);
            put(bot, quest, 3, 30, 5);
            put(bot, reserved, 4, 31, 5);
            put(bot, unknown, 5, 32, 5);
            var alternate = ItemProvider.getItemInfo(1302000).orElseThrow();
            Item old = put(bot, alternate, 1, 33, 1);
            Item possibleUpgrade = put(bot, alternate, 2, 34, 1);
            Item scrolled = put(bot, alternate, 3, 35, 1);
            scrolled.getEquipData().setCuc((byte) 1);
            var mpFood = ItemProvider.getItemInfo(2000003).orElseThrow();
            put(bot, mpFood, 2, 36, 1);

            var policy = new OverworldShop.Policy(OverworldAmmoSupply.profile(BULLET, 3, 50),
                    new OverworldShop.PotionStock(0, 2), new OverworldShop.PotionStock(1, 2),
                    Map.of(known.getItemId(), 3, quest.getItemId(), 0, reserved.getItemId(), 0),
                    Set.of(old.getItemSn(), scrolled.getItemSn(),
                            im.getEquipped().getItem(BodyPart.WEAPON.getValue()).getItemSn()),
                    Set.of(reserved.getItemId()), 1);
            var r = OverworldShop.visit(bot, policy, CAROL);
            assertEquals(OverworldShop.Status.COMPLETE, r.status(), r.toString());
            assertTrue(r.trades().stream().anyMatch(t -> t.kind() == OverworldShop.Kind.HP_BOUGHT), r.toString());
            assertTrue(r.trades().stream().anyMatch(t -> t.kind() == OverworldShop.Kind.MP_BOUGHT), r.toString());
            assertTrue(r.trades().contains(new OverworldShop.Trade(OverworldShop.Kind.AMMO_BOUGHT, BULLET, 500, -500)), r.toString());
            assertNull(im.getInventoryByType(InventoryType.EQUIP).getItem(1));
            assertSame(possibleUpgrade, im.getInventoryByType(InventoryType.EQUIP).getItem(2));
            assertSame(scrolled, im.getInventoryByType(InventoryType.EQUIP).getItem(3));
            assertNotNull(im.getEquipped().getItem(BodyPart.WEAPON.getValue()));
            assertEquals(3, im.getItemCount(known.getItemId()));
            assertEquals(5, im.getItemCount(quest.getItemId()));
            assertEquals(5, im.getItemCount(reserved.getItemId()));
            assertEquals(5, im.getItemCount(unknown.getItemId()));
            assertTrue(im.getItemCount(mpFood.getItemId()) >= 1);
            assertEquals(6 * known.getPrice() + alternate.getPrice(), r.trades().stream()
                    .filter(t -> t.kind() == OverworldShop.Kind.SOLD).mapToInt(OverworldShop.Trade::mesoDelta).sum());
            assertEquals(r.walletBefore() + r.trades().stream().mapToInt(OverworldShop.Trade::mesoDelta).sum(), r.walletAfter());
            assertEquals(r.walletAfter(), im.getMoney());
            assertFalse(bot.hasDialog());
        }
    }

    @Test
    void cashlessBowmanFundingArrowsFromSameVisitUsesOnlyNativeProceeds() {
        try (var f = botAtShop(CAROL, 1452002, 0)) {
            var info = spare.getFirst();
            put(f.bot, info, 1, 28, 5);
            var profile = OverworldAmmoSupply.profile(2060000, 0, 2);
            var policy = new OverworldShop.Policy(profile, null, null, Map.of(info.getItemId(), 4),
                    Set.of(), Set.of(), Integer.MAX_VALUE);
            var candidate = new OverworldAmmoSupply.Destination(f.bot.getFieldId(), CAROL, 1);
            assertEquals(candidate, OverworldShop.chooseShop(f.bot, policy, List.of(candidate)).orElseThrow());
            var r = OverworldShop.visit(f.bot, policy, CAROL);
            assertEquals(2, r.trades().size());
            assertEquals(info.getPrice() - 2, r.walletAfter());
            assertEquals(4, f.bot.getInventoryManager().getItemCount(info.getItemId()));
            assertEquals(2, OverworldAmmoSupply.stock(f.bot, profile));
        }
    }

    @Test
    void noWalletNoStockAndNoRoomNeverTriggerTravelOrSpending() {
        try (var f = botAtShop(CAROL, GUN, 0)) {
            var bot = f.bot;
            var ammo = OverworldAmmoSupply.profile(BULLET, 0, 50);
            var policy = new OverworldShop.Policy(ammo, new OverworldShop.PotionStock(0, 2), null,
                    Map.of(), Set.of(), Set.of(), 1);
            var shop = new OverworldAmmoSupply.Destination(bot.getFieldId(), CAROL, 1);
            assertTrue(OverworldShop.chooseShop(bot, policy, List.of(shop)).isEmpty());
            assertEquals(OverworldShop.Status.NO_ACTION, OverworldShop.visit(bot, policy, CAROL).status());
            bot.getInventoryManager().setMoney(700);
            bot.getInventoryManager().getConsumeInventory().setSize(0);
            assertTrue(OverworldShop.chooseShop(bot, policy, List.of(shop)).isEmpty());
            assertEquals(OverworldShop.Status.NO_ACTION, OverworldShop.visit(bot, policy, CAROL).status());
            assertEquals(700, bot.getInventoryManager().getMoney());
            bot.getInventoryManager().getConsumeInventory().setSize(24);
            assertEquals(OverworldShop.Status.NPC_UNAVAILABLE, OverworldShop.visit(bot, policy, 0).status());
            bot.setX(bot.getX() + 100);
            assertEquals(OverworldShop.Status.NPC_UNAVAILABLE, OverworldShop.visit(bot, policy, CAROL).status());
            assertFalse(bot.hasDialog());
        }
    }

    @Test
    void kiriwingRechargesExistingStackAndRecordsRealQuantityAndSpend() {
        try (var f = botAtShop(KIRIWING, CLAW, 1000)) {
            var stack = put(f.bot, ItemProvider.getItemInfo(SUBI).orElseThrow(), 1, 28, 1);
            stack.setQuantity((short) 0);
            var policy = new OverworldShop.Policy(OverworldAmmoSupply.profile(SUBI, 0, 100),
                    null, null, Map.of(), Set.of(), Set.of(), 1);
            var r = OverworldShop.visit(f.bot, policy, KIRIWING);
            assertEquals(List.of(new OverworldShop.Trade(OverworldShop.Kind.AMMO_RECHARGED, SUBI, 500, -150)),
                    r.trades(), r.toString());
            assertSame(stack, f.bot.getInventoryManager().getConsumeInventory().getItem(1));
            assertEquals(850, r.walletAfter());
            assertFalse(f.bot.hasDialog());
        }
    }

    @Test
    void sharedVisitPolicyRetainsPossibleUpgradeAndUsesNativeFood() {
        try (var f = botAtShop(CAROL, GUN, 5000)) {
            var bot = f.bot;
            var im = bot.getInventoryManager();
            var info = ItemProvider.getItemInfo(GUN).orElseThrow();
            var duplicate = put(bot, info, 1, 61, 1);
            var better = put(bot, info, 2, 62, 1);
            better.getEquipData().setIncPad((short) (duplicate.getEquipData().getIncPad() + 1));
            var policy = OverworldShopVisits.policy(bot, Set.of(), Set.of());
            assertTrue(policy.obsoleteEquipmentSerials().contains(duplicate.getItemSn()));
            assertFalse(policy.obsoleteEquipmentSerials().contains(better.getItemSn()));
            assertEquals(BULLET, policy.ammo().ammoId());
            var receipt = OverworldShop.visit(bot, policy, CAROL);
            assertEquals(OverworldShop.Status.COMPLETE, receipt.status());
            assertTrue(receipt.trades().stream().anyMatch(t -> t.kind() == OverworldShop.Kind.HP_BOUGHT
                    && t.itemId() == 2010000));
            bot.setHp(50);
            bot.setMp(5);
            assertTrue(new OverworldShopVisits(bot).useHealth());
            assertTrue(bot.getHp() > 50);
            assertTrue(new OverworldShopVisits(bot).useMana());
            assertTrue(bot.getMp() > 5);
            assertSame(better, im.getInventoryByType(InventoryType.EQUIP).getItem(2));
        }
    }
    private static Item put(User bot, ItemInfo info, int slot, long serial, int quantity) {
        final var item = info.createItem(serial, quantity);
        bot.getInventoryManager().getInventoryByItemId(info.getItemId()).putItem(slot, item);
        return item;
    }

    private static Fixture botAtShop(int shop, int weapon, int money) {
        var map = MapProvider.getMapInfos().stream().filter(info -> info.getLifeInfos().stream()
                .anyMatch(life -> life.getLifeType() == LifeType.NPC && life.getTemplateId() == shop))
                .min(Comparator.comparingInt(info -> info.getMapId())).orElseThrow();
        var life = map.getLifeInfos().stream()
                .filter(loc -> loc.getLifeType() == LifeType.NPC && loc.getTemplateId() == shop)
                .findFirst().orElseThrow();
        var npc = Npc.from(NpcProvider.getNpcTemplate(shop).orElseThrow(), life);
        var field = new Field(null, map);
        var channel = new CrewChannel(null);
        var client = new Client(null, channel, true);
        var data = KpqCrewPreparation.create(2, 453332, "SharedShop", KpqCrewPreparation.Role.ARCHER, 24, map.getMapId());
        var bot = new User(client, data);
        client.setUser(bot);
        bot.setField(field);
        field.getNpcPool().addNpc(npc);
        bot.setX(npc.getX()); bot.setY(npc.getY());
        bot.getInventoryManager().getEquipped().putItem(BodyPart.WEAPON.getValue(),
                ItemProvider.getItemInfo(weapon).orElseThrow().createItem(9));
        bot.getInventoryManager().getConsumeInventory().getItems().clear();
        bot.validateStat();
        assertTrue(bot.getMaxHp() > 0 && bot.getMaxMp() > 0, "Fixture must initialize real vitals");
        bot.getInventoryManager().setMoney(money);
        return new Fixture(bot, field, channel);
    }

    private record Fixture(User bot, Field field, CrewChannel channel) implements AutoCloseable {
        @Override public void close() {
            field.getFieldEventFuture().cancel(true);
            channel.finishAndReleaseAll();
        }
    }
}
