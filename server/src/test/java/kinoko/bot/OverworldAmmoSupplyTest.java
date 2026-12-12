package kinoko.bot;

import kinoko.provider.ItemProvider;
import kinoko.provider.MapProvider;
import kinoko.provider.NpcProvider;
import kinoko.provider.ShopProvider;
import kinoko.provider.SkillProvider;
import kinoko.provider.StringProvider;
import kinoko.provider.map.LifeType;
import kinoko.server.node.Client;
import kinoko.world.field.Field;
import kinoko.world.field.npc.Npc;
import kinoko.world.item.BodyPart;
import kinoko.world.user.User;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Comparator;
import java.util.List;

import static kinoko.bot.OverworldAmmoSupply.Status.*;
import static org.junit.jupiter.api.Assertions.*;

class OverworldAmmoSupplyTest {
    private static final int LITH_HARBOR_SHOP = 1001100;
    private static final int CAROL = 2150002;

    @BeforeAll
    static void providers() {
        MapProvider.initialize();
        NpcProvider.initialize();
        ItemProvider.initialize();
        SkillProvider.initialize();
        StringProvider.initialize();
        ShopProvider.initialize();
    }

    @Test
    void lowBowStockChoosesAnAffordableReachableShopThenBuysNativeArrows() {
        try (var fixture = botAtShop(LITH_HARBOR_SHOP, 1452002, 30)) {
            final var profile = OverworldAmmoSupply.profile(2060000, 5, 12);
            final var bot = fixture.bot();
            final var candidate = new OverworldAmmoSupply.Destination(bot.getFieldId(), LITH_HARBOR_SHOP, 250);
            assertTrue(OverworldAmmoSupply.needsRestock(bot, profile));
            assertEquals(candidate, OverworldAmmoSupply.chooseShop(bot, profile, List.of(
                    new OverworldAmmoSupply.Destination(bot.getFieldId(), LITH_HARBOR_SHOP, -1),
                    new OverworldAmmoSupply.Destination(bot.getFieldId(), 0, 1), candidate)).orElseThrow());

            assertEquals(new OverworldAmmoSupply.Result(RESTOCKED, 0, 12, 12),
                    OverworldAmmoSupply.restock(bot, profile, LITH_HARBOR_SHOP));
            assertFalse(bot.hasDialog());
            assertEquals(2060000, OverworldAmmoSupply.ammoItem(bot, profile).orElseThrow());
            assertEquals(READY, OverworldAmmoSupply.restock(bot, profile, LITH_HARBOR_SHOP).status());
            assertEquals(18, bot.getInventoryManager().getMoney());
        }
    }

    @Test
    void emptyCompatibleStarStackRechargesAndLeavesOtherAmmunitionAlone() {
        try (var fixture = botAtShop(LITH_HARBOR_SHOP, 1472000, 5000)) {
            final int ilbi = 2070006;
            final var bot = fixture.bot();
            final var profile = OverworldAmmoSupply.profile(2070000, 3, 100);
            final var info = ItemProvider.getItemInfo(ilbi).orElseThrow();
            bot.getCharacterStat().setLevel((short) Math.max(bot.getLevel(), info.getReqLevel()));
            final var existing = info.createItem(10, 1);
            existing.setQuantity((short) 0);
            bot.getInventoryManager().getConsumeInventory().putItem(1, existing);
            final var bullet = ItemProvider.getItemInfo(2330000).orElseThrow().createItem(11, 5);
            bot.getInventoryManager().getConsumeInventory().putItem(2, bullet);
            final var row = ShopProvider.getNpcShopItems(LITH_HARBOR_SHOP).stream()
                    .filter(item -> item.getItemId() == ilbi && item.getUnitPrice() > 0)
                    .findFirst().orElseThrow();
            final int charge = (int) Math.ceil(info.getSlotMax() * row.getUnitPrice());

            assertEquals(new OverworldAmmoSupply.Result(RESTOCKED, 0, info.getSlotMax(), charge),
                    OverworldAmmoSupply.restock(bot, profile, LITH_HARBOR_SHOP));
            assertEquals(ilbi, OverworldAmmoSupply.ammoItem(bot, profile).orElseThrow());
            assertSame(existing, bot.getInventoryManager().getConsumeInventory().getItem(1));
            assertEquals(5, bullet.getQuantity());
            assertFalse(bot.hasDialog());
        }
    }

    @Test
    void gunWithoutAnyStackBuysOneRealPackAndEmptyWalletNeverStartsTrip() {
        final var profile = OverworldAmmoSupply.profile(2330000, 10, 30);
        try (var fixture = botAtShop(CAROL, 1492014, 500)) {
            final var bot = fixture.bot();
            assertEquals(new OverworldAmmoSupply.Result(RESTOCKED, 0, 500, 500),
                    OverworldAmmoSupply.restock(bot, profile, CAROL));
            assertFalse(bot.hasDialog());
        }
        try (var fixture = botAtShop(CAROL, 1492014, 0)) {
            final var bot = fixture.bot();
            assertEquals(NO_MONEY, OverworldAmmoSupply.assess(bot, profile, CAROL));
            assertTrue(OverworldAmmoSupply.chooseShop(bot, profile, List.of(
                    new OverworldAmmoSupply.Destination(bot.getFieldId(), CAROL, 0))).isEmpty());
            assertEquals(new OverworldAmmoSupply.Result(NO_MONEY, 0, 0, 0),
                    OverworldAmmoSupply.restock(bot, profile, CAROL));
            assertFalse(bot.hasDialog());
        }
    }

    @Test
    void incompatibleWeaponOrShopOutOfReachCannotSpend() {
        try (var fixture = botAtShop(LITH_HARBOR_SHOP, 1452002, 100)) {
            final var bot = fixture.bot();
            assertEquals(INCOMPATIBLE_WEAPON,
                    OverworldAmmoSupply.assess(bot, OverworldAmmoSupply.profile(2061000, 1, 12), LITH_HARBOR_SHOP));
            bot.setX(bot.getX() + 100);
            assertEquals(NPC_UNAVAILABLE, OverworldAmmoSupply.restock(bot,
                    OverworldAmmoSupply.profile(2060000, 1, 12), LITH_HARBOR_SHOP).status());
            assertEquals(100, bot.getInventoryManager().getMoney());
            assertFalse(bot.hasDialog());
        }
    }

    @Test
    void higherLevelAmmoIsKeptButNeverCountsAsUsableStock() {
        try (var fixture = botAtShop(CAROL, 1492014, 5000)) {
            final var bot = fixture.bot();
            final var high = ItemProvider.getItemInfo(2330001).orElseThrow(); // level 30 Split Bullet
            assertTrue(high.getReqLevel() > bot.getLevel());
            var stack = high.createItem(17, 20);
            bot.getInventoryManager().getConsumeInventory().putItem(1, stack);
            var profile = OverworldAmmoSupply.profile(2330000, 5, 12);
            assertEquals(0, OverworldAmmoSupply.stock(bot, profile));
            assertTrue(OverworldAmmoSupply.ammoItem(bot, profile).isEmpty());
            assertTrue(OverworldAmmoSupply.needsRestock(bot, profile));
            assertSame(stack, bot.getInventoryManager().getConsumeInventory().getItem(1));
        }
    }
    private static Fixture botAtShop(int shop, int weapon, int money) {
        final var map = MapProvider.getMapInfos().stream().filter(info -> info.getLifeInfos().stream()
                .anyMatch(life -> life.getLifeType() == LifeType.NPC && life.getTemplateId() == shop))
                .min(Comparator.comparingInt(info -> info.getMapId())).orElseThrow();
        final var life = map.getLifeInfos().stream()
                .filter(loc -> loc.getLifeType() == LifeType.NPC && loc.getTemplateId() == shop)
                .findFirst().orElseThrow();
        final var npc = Npc.from(NpcProvider.getNpcTemplate(shop).orElseThrow(), life);
        final var field = new Field(null, map);
        final var channel = new CrewChannel(null);
        final var client = new Client(null, channel, true);
        final var data = KpqCrewPreparation.create(2, 453331, "AmmoSupply", KpqCrewPreparation.Role.ARCHER);
        final var bot = new User(client, data);
        client.setUser(bot);
        bot.setField(field);
        field.getNpcPool().addNpc(npc);
        bot.setX(npc.getX());
        bot.setY(npc.getY());
        bot.getInventoryManager().getEquipped().putItem(BodyPart.WEAPON.getValue(),
                ItemProvider.getItemInfo(weapon).orElseThrow().createItem(9));
        bot.getInventoryManager().setMoney(money);
        return new Fixture(bot, field, channel);
    }

    private record Fixture(User bot, Field field, CrewChannel channel) implements AutoCloseable {
        @Override
        public void close() {
            field.getFieldEventFuture().cancel(true);
            channel.finishAndReleaseAll();
        }
    }
}
