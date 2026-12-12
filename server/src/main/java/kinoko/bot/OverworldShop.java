package kinoko.bot;

import kinoko.handler.user.UserHandler;
import kinoko.provider.ItemProvider;
import kinoko.provider.QuestProvider;
import kinoko.provider.ShopProvider;
import kinoko.provider.item.ItemInfo;
import kinoko.provider.item.ItemSpecType;
import kinoko.provider.quest.act.QuestItemAct;
import kinoko.provider.quest.check.QuestItemCheck;
import kinoko.server.dialog.shop.ShopDialog;
import kinoko.server.dialog.shop.ShopItem;
import kinoko.server.dialog.shop.ShopRequestType;
import kinoko.server.node.ServerExecutor;
import kinoko.server.packet.NioBufferInPacket;
import kinoko.server.packet.OutPacket;
import kinoko.world.item.InventoryManager;
import kinoko.world.item.InventoryType;
import kinoko.world.item.Item;
import kinoko.world.user.User;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** One planned, ordinary merchant stop for a server-side overworld bot. Routes and build
 * decisions live with the caller. Unknown items and unreviewed equipment are never sold. */
public final class OverworldShop {
    private static final Logger log = LogManager.getLogger(OverworldShop.class);
    private static final int MAX_SALES = 32;
    private static final int MAX_POTION_BUYS = 4;

    private OverworldShop() {}

    public record PotionStock(int low, int target) {
        public PotionStock {
            if (low < 0 || target <= low || target > Short.MAX_VALUE) {
                throw new IllegalArgumentException("Expected a valid low/target potion count");
            }
        }
    }

    /** ETC allowances map verified vendor-trash IDs to the quantity to keep in inventory.
     * Gear requires the exact item serial, not its item ID. The build/quest planner must
     * positively decide that each listed piece is obsolete, and reserve hand-picked IDs. */
    public record Policy(OverworldAmmoSupply.Profile ammo, PotionStock hp, PotionStock mp,
                         Map<Integer, Integer> sellEtcKeep, Set<Long> obsoleteEquipmentSerials,
                         Set<Integer> protectedIds, int minSalesValue) {
        public Policy {
            sellEtcKeep = Map.copyOf(sellEtcKeep);
            obsoleteEquipmentSerials = Set.copyOf(obsoleteEquipmentSerials);
            protectedIds = Set.copyOf(protectedIds);
            if (minSalesValue < 1 || sellEtcKeep.entrySet().stream().anyMatch(
                    e -> InventoryType.getByItemId(e.getKey()) != InventoryType.ETC || e.getValue() < 0)
                    || obsoleteEquipmentSerials.stream().anyMatch(serial -> serial <= 0)) {
                throw new IllegalArgumentException("Expected approved ETC drops, positive gear serials and sales minimum");
            }
        }
    }

    public enum Kind { SOLD, AMMO_BOUGHT, AMMO_RECHARGED, HP_BOUGHT, MP_BOUGHT }
    public enum Status { COMPLETE, NO_ACTION, NPC_UNAVAILABLE, NATIVE_REJECTED }
    public record Trade(Kind kind, int itemId, int quantity, int mesoDelta) {}
    public record Result(Status status, int walletBefore, int walletAfter, List<Trade> trades,
                         Optional<OverworldAmmoSupply.Result> ammo) {
        public Result {
            trades = List.copyOf(trades);
        }
    }

    private record Sale(InventoryType type, int slot, Item item, int quantity, int price) {}
    private record Buy(int rowIndex, int itemId, int count, int quantity, int price, int points) {}

    /** Candidates must account for legal outbound and return routes. No travel for cashless
     * purchases unless the bot has known sale proceeds; no synthetic shop or free items. */
    public static Optional<OverworldAmmoSupply.Destination> chooseShop(User bot, Policy policy,
            List<OverworldAmmoSupply.Destination> candidates) {
        final var field = bot.getField();
        if (!bot.isAutomated() || field == null || bot.getHp() <= 0 || bot.hasDialog()) {
            return Optional.empty();
        }
        ServerExecutor.lockExecutor(field);
        try {
            if (bot.getField() != field) return Optional.empty();
            long sales = sales(bot, policy).stream().mapToLong(s -> (long) s.price * s.quantity).sum();
            return candidates.stream().filter(s -> s.travelCost() >= 0)
                    .filter(s -> worthVisiting(bot, policy, s.npcTemplateId(), sales))
                    .min(Comparator.comparingLong(OverworldAmmoSupply.Destination::travelCost)
                            .thenComparingInt(OverworldAmmoSupply.Destination::mapId)
                            .thenComparingInt(OverworldAmmoSupply.Destination::npcTemplateId));
        } finally {
            ServerExecutor.unlockExecutor(field);
        }
    }

    private static boolean worthVisiting(User bot, Policy policy, int npc, long proceeds) {
        final var rows = ShopProvider.getNpcShopItems(npc);
        if (rows.isEmpty()) return false;
        if (proceeds >= policy.minSalesValue) return true;
        if (policy.ammo != null) {
            var now = OverworldAmmoSupply.assess(bot, policy.ammo, npc);
            if (now == OverworldAmmoSupply.Status.CAN_RESTOCK) return true;
            if (now == OverworldAmmoSupply.Status.NO_MONEY && proceeds > 0
                    && OverworldAmmoSupply.canRestockWithFunds(bot, policy.ammo, npc, proceeds)) return true;
        }
        long funds = (long) bot.getInventoryManager().getMoney() + proceeds;
        return low(bot, policy.hp, true) && planPotion(bot, policy.hp, true, rows, funds) != null
                || low(bot, policy.mp, false) && planPotion(bot, policy.mp, false, rows, funds) != null;
    }

    public static Result visit(User bot, Policy policy, int npcTemplateId) {
        Objects.requireNonNull(policy);
        final var field = bot.getField();
        if (!bot.isAutomated() || field == null || bot.getHp() <= 0 || bot.hasDialog()) {
            return result(bot, Status.NPC_UNAVAILABLE);
        }
        ServerExecutor.lockExecutor(field);
        try {
            if (bot.getField() != field || bot.getHp() <= 0 || bot.hasDialog()) {
                return result(bot, Status.NPC_UNAVAILABLE);
            }
            final var rows = ShopProvider.getNpcShopItems(npcTemplateId);
            final var npc = field.getNpcPool().getByTemplateId(npcTemplateId).orElse(null);
            if (rows.isEmpty() || npc == null || npc.hasScript() || npc.isGuildRank() || npc.isTrunk()
                    || Math.abs(bot.getX() - npc.getX()) > 65 || Math.abs(bot.getY() - npc.getY()) > 65
                    || !CrewActions.talkObject(bot, npc) || !(bot.getDialog() instanceof ShopDialog shop)) {
                return result(bot, Status.NPC_UNAVAILABLE);
            }
            final var im = bot.getInventoryManager();
            int before = im.getMoney();
            var trades = new ArrayList<Trade>();
            OverworldAmmoSupply.Result ammo = null;
            boolean rejected = false;
            try {
                // Sell first so a legitimately empty wallet can afford ammunition or medicine.
                for (Sale sale : sales(bot, policy)) {
                    if (!sell(bot, im, sale, npcTemplateId, trades)) {
                        rejected = true;
                        break;
                    }
                }
                if (!rejected && policy.ammo != null) {
                    ammo = OverworldAmmoSupply.restockOpen(bot, policy.ammo, rows, (recharge, itemId, quantity, spent) ->
                            record(bot, npcTemplateId, trades, new Trade(recharge ? Kind.AMMO_RECHARGED :
                                    Kind.AMMO_BOUGHT, itemId, quantity, -spent)));
                    rejected = ammo.status() == OverworldAmmoSupply.Status.NATIVE_REJECTED;
                }
                if (!rejected && low(bot, policy.hp, true)) {
                    rejected = !buyPotions(bot, policy.hp, true, npcTemplateId, rows, trades);
                }
                if (!rejected && low(bot, policy.mp, false)) {
                    rejected = !buyPotions(bot, policy.mp, false, npcTemplateId, rows, trades);
                }
            } finally {
                if (bot.getDialog() == shop) {
                    final var close = OutPacket.of();
                    close.encodeByte(ShopRequestType.Close.getValue());
                    request(bot, close);
                }
            }
            return new Result(rejected ? Status.NATIVE_REJECTED : trades.isEmpty() ? Status.NO_ACTION : Status.COMPLETE,
                    before, im.getMoney(), trades, Optional.ofNullable(ammo));
        } finally {
            ServerExecutor.unlockExecutor(field);
        }
    }

    private static Result result(User bot, Status status) {
        int wallet = bot.getInventoryManager().getMoney();
        return new Result(status, wallet, wallet, List.of(), Optional.empty());
    }

    private static List<Sale> sales(User bot, Policy policy) {
        if (policy.sellEtcKeep.isEmpty() && policy.obsoleteEquipmentSerials.isEmpty()) return List.of();
        Set<Integer> questItems = QuestProtection.items();
        if (questItems.isEmpty()) return List.of(); // Quest data unavailable: retain everything.
        final var im = bot.getInventoryManager();
        final var reserved = new java.util.HashMap<Integer, Integer>();
        policy.sellEtcKeep.forEach(reserved::put);
        final var result = new ArrayList<Sale>();
        for (var type : List.of(InventoryType.ETC, InventoryType.EQUIP)) {
            for (var slot : im.getInventoryByType(type).getItems().entrySet()) {
                if (result.size() >= MAX_SALES) return result;
                var item = slot.getValue();
                int id = item.getItemId();
                int count = item.getQuantity();
                if (slot.getKey() <= 0 || slot.getKey() > Short.MAX_VALUE || count <= 0
                        || questItems.contains(id) || policy.protectedIds.contains(id)) continue;
                if (type == InventoryType.ETC) {
                    Integer reserve = reserved.get(id);
                    if (reserve == null) continue;
                    int keep = Math.min(reserve, count);
                    reserved.put(id, reserve - keep);
                    count -= keep;
                } else if (!policy.obsoleteEquipmentSerials.contains(item.getItemSn())
                        || item.getRingData() != null || item.getEquipData() == null
                        || item.getEquipData().getCuc() != 0 || item.getEquipData().getChuc() != 0
                        || item.getEquipData().getGrade() != 0 || item.getEquipData().getExp() != 0
                        || item.getEquipData().getOption1() != 0 || item.getEquipData().getOption2() != 0
                        || item.getEquipData().getOption3() != 0 || item.getEquipData().getSocket1() != 0
                        || item.getEquipData().getSocket2() != 0) {
                    continue;
                }
                var info = ItemProvider.getItemInfo(id).orElse(null);
                if (count > 0 && info != null && info.getPrice() > 0 && !item.isCash()
                        && !info.isCash() && !info.isQuest() && !info.isTradeBlock(item)
                        && item.getAttribute() == 0 && item.getTitle().isBlank() && item.getDateExpire() == null) {
                    result.add(new Sale(type, slot.getKey(), item, count, info.getPrice()));
                }
            }
        }
        return result;
    }

    private static boolean sell(User bot, InventoryManager im, Sale sale, int npc, List<Trade> trades) {
        var inventory = im.getInventoryByType(sale.type);
        if (inventory.getItem(sale.slot) != sale.item) return false;
        long proceeds = (long) sale.price * sale.quantity;
        if (proceeds > Integer.MAX_VALUE || !im.canAddMoney((int) proceeds)) return true;
        int funds = im.getMoney();
        int count = sale.item.getQuantity();
        final var packet = OutPacket.of();
        packet.encodeByte(ShopRequestType.Sell.getValue());
        packet.encodeShort(sale.slot);
        packet.encodeInt(sale.item.getItemId());
        packet.encodeShort(sale.quantity);
        request(bot, packet);
        var remaining = inventory.getItem(sale.slot);
        if ((remaining == null ? 0 : remaining.getQuantity()) != count - sale.quantity
                || im.getMoney() - funds != proceeds) return false;
        record(bot, npc, trades, new Trade(Kind.SOLD, sale.item.getItemId(), sale.quantity, (int) proceeds));
        return true;
    }

    private static final class QuestProtection {
        private static volatile Set<Integer> known = Set.of();

        static Set<Integer> items() {
            if (!known.isEmpty()) return known;
            final var ids = new HashSet<Integer>();
            for (var quest : QuestProvider.getQuestInfos()) {
                for (var checks : List.of(quest.getStartChecks(), quest.getCompleteChecks())) {
                    for (var check : checks) if (check instanceof QuestItemCheck itemCheck) {
                        for (var need : itemCheck.getItems()) if (need.getCount() > 0) ids.add(need.getItemId());
                    }
                }
                for (var acts : List.of(quest.getStartActs(), quest.getCompleteActs())) {
                    for (var act : acts) if (act instanceof QuestItemAct itemAct) {
                        for (var consumed : itemAct.getItems()) if (consumed.getCount() < 0) ids.add(consumed.getItemId());
                        for (var consumed : itemAct.getChoices()) if (consumed.getCount() < 0) ids.add(consumed.getItemId());
                    }
                }
            }
            if (!ids.isEmpty()) known = Set.copyOf(ids);
            return known;
        }
    }

    /** Use a real recovery item, including the food that a merchant actually supplied. */
    static boolean usePotion(User bot, boolean hp) {
        final var field = bot.getField();
        if (!bot.isAutomated() || field == null || bot.getHp() <= 0 || bot.hasDialog()) return false;
        ServerExecutor.lockExecutor(field);
        try {
            if (bot.getField() != field || bot.getHp() <= 0 || bot.hasDialog()) return false;
            int missing = hp ? bot.getMaxHp() - bot.getHp() : bot.getMaxMp() - bot.getMp();
            if (missing <= 0) return false;
            final var im = bot.getInventoryManager();
            var chosen = im.getConsumeInventory().getItems().values().stream()
                    .filter(item -> item.getQuantity() > 0 && ItemProvider.getItemInfo(item.getItemId())
                            .filter(info -> !info.isQuest() && healing(bot, info, hp) > 0).isPresent())
                    .min(Comparator.comparingInt((Item item) -> {
                                var info = ItemProvider.getItemInfo(item.getItemId()).orElseThrow();
                                return -Math.min(missing, healing(bot, info, hp));
                            }).thenComparingInt(item -> healing(bot,
                                    ItemProvider.getItemInfo(item.getItemId()).orElseThrow(), hp))
                            .thenComparingInt(Item::getItemId)).orElse(null);
            if (chosen == null) return false;
            int item = chosen.getItemId();
            int count = im.getItemCount(item);
            return CrewActions.useConsumable(bot, item) && im.getItemCount(item) < count;
        } finally {
            ServerExecutor.unlockExecutor(field);
        }
    }
    private static boolean low(User bot, PotionStock policy, boolean hp) {
        return policy != null && potionStock(bot, hp) <= policy.low;
    }

    static int potionStock(User bot, boolean hp) {
        return bot.getInventoryManager().getConsumeInventory().getItems().values().stream()
                .filter(item -> healing(bot, ItemProvider.getItemInfo(item.getItemId()).orElse(null), hp) > 0)
                .mapToInt(Item::getQuantity).sum();
    }

    /** Only ordinary food/potions with an actual WZ healing effect. Exclude combo potions
     * from automatic purchasing: don't let one stack implicitly satisfy both budgets. */
    private static int healing(User bot, ItemInfo item, boolean hp) {
        if (item == null || item.isCash() || item.isQuest() || item.getReqLevel() > bot.getLevel()
                || (item.getItemId() / 10000 != 200 && item.getItemId() / 10000 != 201)
                || !item.getScript().isEmpty()) return 0;
        int max = hp ? bot.getMaxHp() : bot.getMaxMp();
        long restored = (long) item.getSpec(hp ? ItemSpecType.hp : ItemSpecType.mp)
                + (long) max * item.getSpec(hp ? ItemSpecType.hpR : ItemSpecType.mpR) / 100;
        return (int) Math.max(0, Math.min(max, restored));
    }

    private static Buy planPotion(User bot, PotionStock policy, boolean hp, List<ShopItem> rows, long funds) {
        int desired = policy.target - potionStock(bot, hp);
        if (desired <= 0) return null;
        final var im = bot.getInventoryManager();
        Buy best = null;
        for (int i = 0; i < rows.size() && i <= Short.MAX_VALUE; i++) {
            final var row = rows.get(i);
            int id = row.getItemId();
            int price = row.getPrice();
            int size = row.getQuantity();
            if (price <= 0 || price > funds || size <= 0 || size > Short.MAX_VALUE || row.getMaxPerSlot() <= 0
                    || row.getTokenPrice() != 0 || row.getTokenItemId() != 0) continue;
            var item = ItemProvider.getItemInfo(id).orElse(null);
            int points = healing(bot, item, hp);
            if (points == 0 || healing(bot, item, !hp) > 0) continue;
            int count = (int) Math.min(Math.min(funds / price, Integer.MAX_VALUE / price),
                    Math.min(row.getMaxPerSlot(), Math.min(Short.MAX_VALUE / size, 1 + (desired - 1) / size)));
            int lo = 0;
            int hi = count;
            while (lo < hi) {
                int mid = (lo + hi + 1) / 2;
                if (im.canAddItem(id, mid * size)) lo = mid; else hi = mid - 1;
            }
            if (lo == 0) continue;
            Buy candidate = new Buy(i, id, lo, lo * size, price, points);
            if (best == null || better(candidate, size, best, rows.get(best.rowIndex).getQuantity())) best = candidate;
        }
        return best;
    }

    private static boolean better(Buy c, int size, Buy best, int bestSize) {
        long left = (long) c.points * size * best.price;
        long right = (long) best.points * bestSize * c.price;
        return left > right || left == right && (c.price < best.price
                || c.price == best.price && c.itemId < best.itemId);
    }

    private static boolean buyPotions(User bot, PotionStock policy, boolean hp, int npc, List<ShopItem> rows,
                                      List<Trade> trades) {
        var im = bot.getInventoryManager();
        for (int i = 0; i < MAX_POTION_BUYS; i++) {
            int wallet = im.getMoney();
            final Buy buy = planPotion(bot, policy, hp, rows, wallet);
            if (buy == null) return true;
            int stock = im.getItemCount(buy.itemId);
            final var packet = OutPacket.of();
            packet.encodeByte(ShopRequestType.Buy.getValue());
            packet.encodeShort(buy.rowIndex);
            packet.encodeInt(buy.itemId);
            packet.encodeShort(buy.count);
            packet.encodeInt(buy.price);
            request(bot, packet);
            int spent = wallet - im.getMoney();
            int gained = im.getItemCount(buy.itemId) - stock;
            if (spent != buy.count * buy.price || gained != buy.quantity) return false;
            record(bot, npc, trades, new Trade(hp ? Kind.HP_BOUGHT : Kind.MP_BOUGHT, buy.itemId, gained, -spent));
        }
        return true;
    }

    private static void request(User bot, OutPacket packet) {
        UserHandler.handleUserShopRequest(bot, new NioBufferInPacket(packet.getData()));
    }

    private static void record(User bot, int npc, List<Trade> trades, Trade event) {
        trades.add(event);
        log.info("OverworldShop bot={} map={} npc={} action={} item={} quantity={} mesosDelta={} balance={}",
                bot.getCharacterId(), bot.getFieldId(), npc, event.kind, event.itemId, event.quantity, event.mesoDelta,
                bot.getInventoryManager().getMoney());
    }
}
