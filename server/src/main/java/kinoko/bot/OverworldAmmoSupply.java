package kinoko.bot;

import kinoko.handler.user.UserHandler;
import kinoko.provider.ItemProvider;
import kinoko.provider.ShopProvider;
import kinoko.provider.skill.SkillStat;
import kinoko.server.dialog.shop.ShopDialog;
import kinoko.server.dialog.shop.ShopItem;
import kinoko.server.dialog.shop.ShopRequestType;
import kinoko.server.packet.NioBufferInPacket;
import kinoko.server.packet.OutPacket;
import kinoko.world.item.BodyPart;
import kinoko.world.item.ItemConstants;
import kinoko.world.job.cygnus.NightWalker;
import kinoko.world.job.explorer.Pirate;
import kinoko.world.job.explorer.Thief;
import kinoko.world.user.User;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Paid, overworld-only ammunition decisions. Owns no route state: the caller supplies
 * reachable merchants, walks there and returns to the hunt. Uses Kinoko's regular NPC
 * shop handler for every transaction.
 * Behavior reference: Otono v83 BotShopManager (low runway, paid refill, then resume).
 */
public final class OverworldAmmoSupply {
    private static final int MAX_TRANSACTIONS = 4;

    private OverworldAmmoSupply() {}

    public record Profile(int ammoId, int lowStock, int targetStock) {
        public Profile {
            if (family(ammoId) == 0 || lowStock < 0 || targetStock <= lowStock) {
                throw new IllegalArgumentException("Expected compatible ammunition and low/target quantities");
            }
        }

        private boolean matches(int itemId) {
            return family(ammoId) == family(itemId);
        }
    }

    public record Destination(int mapId, int npcTemplateId, long travelCost) {}

    public enum Status {
        READY, CAN_RESTOCK, RESTOCKED, NO_MONEY, NO_STOCK, INVENTORY_FULL,
        INCOMPATIBLE_WEAPON, NPC_UNAVAILABLE, NATIVE_REJECTED
    }

    public record Result(Status status, int before, int after, int spent) {}

    private record Action(ShopRequestType type, int index, int itemId, int count, int unitPrice, int cost) {}
    private record Plan(Status status, Action action) {}

    public static Profile profile(int ammoId, int lowStock, int targetStock) {
        return new Profile(ammoId, lowStock, targetStock);
    }

    public static int stock(User bot, Profile profile) {
        return bot.getInventoryManager().getConsumeInventory().getItems().values().stream()
                .filter(item -> usable(bot, profile, item.getItemId()))
                .mapToInt(item -> Math.max(0, item.getQuantity())).sum();
    }

    /** Prefer the configured ammunition, otherwise pick a usable compatible stack. */
    public static OptionalInt ammoItem(User bot, Profile profile) {
        final var consume = bot.getInventoryManager().getConsumeInventory().getItems().values();
        return consume.stream().filter(item -> item.getQuantity() > 0 && usable(bot, profile, item.getItemId()))
                .map(item -> item.getItemId()).filter(id -> id == profile.ammoId()).findFirst()
                .or(() -> consume.stream().filter(item -> item.getQuantity() > 0 && usable(bot, profile, item.getItemId()))
                        .map(item -> item.getItemId()).findFirst())
                .map(OptionalInt::of).orElseGet(OptionalInt::empty);
    }

    public static boolean needsRestock(User bot, Profile profile) {
        return weaponMatches(bot, profile) && stock(bot, profile) <= profile.lowStock();
    }

    public static Status assess(User bot, Profile profile, int npcTemplateId) {
        if (!weaponMatches(bot, profile)) {
            return Status.INCOMPATIBLE_WEAPON;
        }
        if (!needsRestock(bot, profile)) {
            return Status.READY;
        }
        return plan(bot, profile, ShopProvider.getNpcShopItems(npcTemplateId), bot.getInventoryManager().getMoney()).status();
    }

    /** Negative route cost means unreachable; no expensive trip is started for an unaffordable shop. */
    public static Optional<Destination> chooseShop(User bot, Profile profile, List<Destination> candidates) {
        return candidates.stream().filter(shop -> shop.travelCost() >= 0)
                .filter(shop -> assess(bot, profile, shop.npcTemplateId()) == Status.CAN_RESTOCK)
                .min(Comparator.comparingLong(Destination::travelCost)
                        .thenComparingInt(Destination::mapId).thenComparingInt(Destination::npcTemplateId));
    }

    public static Result restock(User bot, Profile profile, int npcTemplateId) {
        final int before = stock(bot, profile);
        if (!bot.isAutomated() || bot.getHp() <= 0 || bot.getField() == null || bot.hasDialog()) {
            return new Result(Status.NPC_UNAVAILABLE, before, before, 0);
        }
        final var status = assess(bot, profile, npcTemplateId);
        if (status != Status.CAN_RESTOCK) {
            return new Result(status, before, before, 0);
        }

        final var npc = bot.getField().getNpcPool().getByTemplateId(npcTemplateId).orElse(null);
        // Do not treat a scripted NPC (even one with catalog data) as an ordinary shop.
        if (npc == null || npc.hasScript() || npc.isGuildRank() || npc.isTrunk()
                || Math.abs(bot.getX() - npc.getX()) > 65 || Math.abs(bot.getY() - npc.getY()) > 65
                || !CrewActions.talkObject(bot, npc) || !(bot.getDialog() instanceof ShopDialog shop)) {
            return new Result(Status.NPC_UNAVAILABLE, before, before, 0);
        }

        try {
            return restockOpen(bot, profile, ShopProvider.getNpcShopItems(npcTemplateId), (r, id, qty, spent) -> {});
        } finally {
            if (bot.getDialog() == shop) {
                final OutPacket close = OutPacket.of();
                close.encodeByte(ShopRequestType.Close.getValue());
                request(bot, close);
            }
        }
    }

    @FunctionalInterface
    interface PurchaseListener {
        void paid(boolean recharge, int itemId, int quantity, int spent);
    }

    static boolean canRestockWithFunds(User bot, Profile profile, int npcTemplateId, long proceeds) {
        return needsRestock(bot, profile) && plan(bot, profile, ShopProvider.getNpcShopItems(npcTemplateId),
                Math.min(Integer.MAX_VALUE, bot.getInventoryManager().getMoney() + proceeds)).status() == Status.CAN_RESTOCK;
    }

    /** The caller has already opened and owns the native dialog. */
    static Result restockOpen(User bot, Profile profile, List<ShopItem> items, PurchaseListener listener) {
        final int before = stock(bot, profile);
        final var im = bot.getInventoryManager();
        final int wallet = im.getMoney();
        if (!(bot.getDialog() instanceof ShopDialog)) {
            return new Result(Status.NPC_UNAVAILABLE, before, before, 0);
        }
        if (!weaponMatches(bot, profile)) {
            return new Result(Status.INCOMPATIBLE_WEAPON, before, before, 0);
        }
        if (!needsRestock(bot, profile)) {
            return new Result(Status.READY, before, before, 0);
        }

        Status outcome = Status.NATIVE_REJECTED;
        for (int i = 0; i < MAX_TRANSACTIONS && stock(bot, profile) < profile.targetStock(); i++) {
            final Plan next = plan(bot, profile, items, im.getMoney());
            if (next.action() == null) {
                outcome = next.status();
                break;
            }
            final int priorStock = stock(bot, profile);
            final int priorWallet = im.getMoney();
            final Action action = next.action();
            final int priorItem = im.getItemCount(action.itemId());
            final OutPacket packet = OutPacket.of();
            packet.encodeByte(action.type().getValue());
            packet.encodeShort(action.index()); // shop row for buys, inventory slot for recharge
            if (action.type() == ShopRequestType.Buy) {
                packet.encodeInt(action.itemId());
                packet.encodeShort(action.count());
                packet.encodeInt(action.unitPrice());
            }
            request(bot, packet);
            int gained = im.getItemCount(action.itemId()) - priorItem;
            int spent = priorWallet - im.getMoney();
            if (stock(bot, profile) <= priorStock || gained <= 0 || spent != action.cost()) {
                outcome = Status.NATIVE_REJECTED;
                break;
            }
            listener.paid(action.type() == ShopRequestType.Recharge, action.itemId(), gained, spent);
            outcome = Status.RESTOCKED;
        }
        final int after = stock(bot, profile);
        if (after > before && outcome != Status.NATIVE_REJECTED) {
            outcome = Status.RESTOCKED;
        }
        return new Result(outcome, before, after, wallet - im.getMoney());
    }
    private static void request(User bot, OutPacket packet) {
        UserHandler.handleUserShopRequest(bot, new NioBufferInPacket(packet.getData()));
    }

    private static boolean usable(User bot, Profile profile, int itemId) {
        return profile.matches(itemId)
                && ItemProvider.getItemInfo(itemId).filter(info -> info.getReqLevel() <= bot.getLevel()).isPresent();
    }

    private static boolean weaponMatches(User bot, Profile profile) {
        final var weapon = bot.getInventoryManager().getEquipped().getItem(BodyPart.WEAPON.getValue());
        return weapon != null && ItemConstants.isCorrectBulletItem(weapon.getItemId(), profile.ammoId());
    }

    private static int family(int itemId) {
        if (itemId / 1000 == 2060 || itemId / 1000 == 2061) {
            return itemId / 1000;
        }
        if (ItemConstants.isJavelinItem(itemId)) {
            return 207;
        }
        // Blaze/Glaze Capsules are skill consumables, not a substitute for ordinary bullets.
        if (itemId / 1000 == 2330) {
            return 233;
        }
        return 0;
    }

    private static int masteryBonus(User bot, int itemId) {
        if (ItemConstants.isJavelinItem(itemId)) {
            if (bot.getSkillLevel(Thief.CLAW_MASTERY) > 0) {
                return bot.getSkillStatValue(Thief.CLAW_MASTERY, SkillStat.y);
            }
            if (bot.getSkillLevel(NightWalker.CLAW_MASTERY) > 0) {
                return bot.getSkillStatValue(NightWalker.CLAW_MASTERY, SkillStat.y);
            }
        } else if (ItemConstants.isPelletItem(itemId) && bot.getSkillLevel(Pirate.GUN_MASTERY) > 0) {
            return bot.getSkillStatValue(Pirate.GUN_MASTERY, SkillStat.y);
        }
        return 0;
    }

    private static Plan plan(User bot, Profile profile, List<ShopItem> items, long funds) {
        final var im = bot.getInventoryManager();
        final int wallet = (int) Math.min(Integer.MAX_VALUE, funds);
        final int needed = profile.targetStock() - stock(bot, profile);
        if (needed <= 0) {
            return new Plan(Status.READY, null);
        }
        boolean stocked = false;
        boolean affordable = false;
        Action recharge = null;
        for (var slot : im.getConsumeInventory().getItems().entrySet()) {
            final var current = slot.getValue();
            if (!usable(bot, profile, current.getItemId()) || !ItemConstants.isRechargeableItem(current.getItemId())) {
                continue;
            }
            final var shopItem = items.stream()
                    .filter(row -> row.getItemId() == current.getItemId() && row.getUnitPrice() > 0.0)
                    .findFirst().orElse(null);
            if (shopItem == null) {
                continue;
            }
            final int max = ItemProvider.getItemInfo(current.getItemId()).orElseThrow().getSlotMax()
                    + masteryBonus(bot, current.getItemId());
            final int delta = max - current.getQuantity();
            if (delta <= 0 || max > Short.MAX_VALUE) {
                continue;
            }
            stocked = true;
            final long cost = (long) Math.ceil(delta * shopItem.getUnitPrice());
            if (cost > 0 && cost <= wallet
                    && (recharge == null || cost < recharge.cost())) {
                recharge = new Action(ShopRequestType.Recharge, slot.getKey(), current.getItemId(), 1, 0, (int) cost);
            }
        }
        if (recharge != null) {
            return new Plan(Status.CAN_RESTOCK, recharge);
        }
        Action purchase = null;
        for (int index = 0; index < items.size() && index <= Short.MAX_VALUE; index++) {
            final var row = items.get(index);
            if (!usable(bot, profile, row.getItemId()) || row.getPrice() <= 0 || row.getQuantity() <= 0
                    || row.getQuantity() > Short.MAX_VALUE || row.getMaxPerSlot() <= 0
                    || row.getTokenPrice() != 0 || row.getTokenItemId() != 0) {
                continue; // Recharge-only catalog entries aren't actually for sale.
            }
            stocked = true;
            if (wallet < row.getPrice()) {
                continue;
            }
            affordable = true;
            int count = Math.min(Math.min(row.getMaxPerSlot(), wallet / row.getPrice()),
                    Math.min(Short.MAX_VALUE / row.getQuantity(),
                            1 + (needed - 1) / row.getQuantity()));
            if (ItemConstants.isRechargeableItem(row.getItemId())) {
                count = 1;
            }
            // Native capacity check; buy a smaller quantity if that's all that fits.
            int lo = 0;
            int hi = count;
            while (lo < hi) {
                final int mid = (lo + hi + 1) / 2;
                if (im.canAddItem(row.getItemId(), mid * row.getQuantity())) {
                    lo = mid;
                } else {
                    hi = mid - 1;
                }
            }
            if (lo > 0 && (purchase == null || betterBuy(row, items.get(purchase.index())))) {
                purchase = new Action(ShopRequestType.Buy, index, row.getItemId(), lo, row.getPrice(), lo * row.getPrice());
            }
        }
        if (purchase != null) {
            return new Plan(Status.CAN_RESTOCK, purchase);
        }
        return new Plan(!stocked ? Status.NO_STOCK : affordable ? Status.INVENTORY_FULL : Status.NO_MONEY, null);
    }

    private static boolean betterBuy(ShopItem candidate, ShopItem incumbent) {
        final long left = (long) candidate.getPrice() * incumbent.getQuantity();
        final long right = (long) incumbent.getPrice() * candidate.getQuantity();
        return left < right || left == right && candidate.getPrice() < incumbent.getPrice();
    }
}
