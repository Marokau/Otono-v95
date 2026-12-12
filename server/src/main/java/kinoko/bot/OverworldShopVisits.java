package kinoko.bot;

import kinoko.handler.stage.MigrationHandler;
import kinoko.handler.user.UserHandler;
import kinoko.provider.ItemProvider;
import kinoko.provider.MapProvider;
import kinoko.provider.NpcProvider;
import kinoko.provider.ShopProvider;
import kinoko.provider.map.LifeType;
import kinoko.provider.map.PortalInfo;
import kinoko.provider.map.PortalType;
import kinoko.server.node.ServerExecutor;
import kinoko.server.packet.NioBufferInPacket;
import kinoko.server.packet.OutPacket;
import kinoko.world.field.drop.Drop;
import kinoko.world.item.BodyPart;
import kinoko.world.item.EquipData;
import kinoko.world.item.InventoryType;
import kinoko.world.item.WeaponType;
import kinoko.world.user.User;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Per-bot shop/restock schedule. Shared by all overworld starting classes. */
final class OverworldShopVisits {
    static final Duration DEFAULT_BUDGET = Duration.ofSeconds(85);
    private static final long RETRY = Duration.ofSeconds(35).toNanos();
    private static final Map<Integer, List<Route>> ROUTES = new ConcurrentHashMap<>();
    private static final Map<Integer, CrewNavigation> NAV = new ConcurrentHashMap<>();
    // Ordinary monster trophies from installed v95 reward tables. Not certificates, scrolls,
    // ores, keys, or scripted item classes. Loaded quest requirements still veto each sale.
    private static final Set<Integer> TROPHIES = Set.of(4000000,4000001,4000002,4000003,4000004,4000005,4000006,
            4000009,4000010,4000011,4000012,4000013,4000016,4000017,4000018,4000019,4000020,4000021,
            4000022,4000025,4000026,4000029,4000031,4000032,4000033,4000034,4000035,4000036,4000037,
            4000042,4000043,4000044,4000047,4000051,4000595,4000596,4000597,4000598,4000599,4000600);
    private static final Map<Integer, Integer> RESERVE = TROPHIES.stream().collect(Collectors.toUnmodifiableMap(
            Function.identity(), id -> 10));

    enum Status { READY, SERVICED, RETURN_PENDING }
    record Check(Status status, Optional<OverworldShop.Result> receipt) {}
    private record Hop(int from, int to, PortalInfo portal, boolean scripted) {}
    private record Route(OverworldAmmoSupply.Destination merchant, List<Hop> outbound, List<Hop> inbound) {}
    private final User bot;
    private final Runnable interruptRest;
    private Integer origin;
    private long retryAfter;
    private boolean backoff;

    OverworldShopVisits(User bot) {
        this(bot, () -> {});
    }

    OverworldShopVisits(User bot, Runnable interruptRest) {
        this.bot = Objects.requireNonNull(bot);
        this.interruptRest = Objects.requireNonNull(interruptRest);
    }

    static OverworldAmmoSupply.Profile ammo(User bot) {
        final var weapon = bot.getInventoryManager().getEquipped().getItem(BodyPart.WEAPON.getValue());
        if (weapon == null) return null;
        return switch (WeaponType.getByItemId(weapon.getItemId())) {
            case BOW -> OverworldAmmoSupply.profile(2060000, 30, 150);
            case CROSSBOW -> OverworldAmmoSupply.profile(2061000, 30, 150);
            case THROWINGGLOVE -> OverworldAmmoSupply.profile(2070000, 40, 300);
            case GUN -> OverworldAmmoSupply.profile(2330000, 40, 350);
            default -> null;
        };
    }

    static OverworldShop.Policy policy(User bot, Set<Long> obsoleteGear, Set<Integer> protectedItems) {
        final var saleSerials = new HashSet<>(obsoleteGear);
        final var im = bot.getInventoryManager();
        // The only gear auto-approved without a build planner is an unequipped duplicate
        // of the exact item already worn, and only if it offers nothing better.
        for (var spare : im.getInventoryByType(InventoryType.EQUIP).getItems().values()) {
            if (spare.getItemSn() <= 0 || spare.getEquipData() == null) continue;
            for (var current : im.getEquipped().getItems().values()) {
                if (current.getItemId() == spare.getItemId() && current.getEquipData() != null
                        && strictlyNotBetter(spare.getEquipData(), current.getEquipData())) {
                    saleSerials.add(spare.getItemSn());
                    break;
                }
            }
        }
        return new OverworldShop.Policy(ammo(bot), new OverworldShop.PotionStock(2, 6),
                new OverworldShop.PotionStock(2, 5), RESERVE, saleSerials, protectedItems, 200);
    }

    private static boolean strictlyNotBetter(EquipData spare, EquipData current) {
        return spare.getIncStr() <= current.getIncStr() && spare.getIncDex() <= current.getIncDex()
                && spare.getIncInt() <= current.getIncInt() && spare.getIncLuk() <= current.getIncLuk()
                && spare.getIncMaxHp() <= current.getIncMaxHp() && spare.getIncMaxMp() <= current.getIncMaxMp()
                && spare.getIncPad() <= current.getIncPad() && spare.getIncMad() <= current.getIncMad()
                && spare.getIncPdd() <= current.getIncPdd() && spare.getIncMdd() <= current.getIncMdd()
                && spare.getIncAcc() <= current.getIncAcc() && spare.getIncEva() <= current.getIncEva()
                && spare.getIncCraft() <= current.getIncCraft() && spare.getIncSpeed() <= current.getIncSpeed()
                && spare.getIncJump() <= current.getIncJump() && spare.getRuc() <= current.getRuc()
                && spare.getDurability() <= current.getDurability();
    }

    static boolean lootWorthPicking(Drop drop) {
        if (drop.isMoney() || drop.isQuest()) return true;
        final var item = drop.getItem();
        return item != null && (TROPHIES.contains(item.getItemId()) || item.getItemId() / 10000 == 200
                || item.getItemId() / 10000 == 201 || item.getItemId() / 100000 == 1);
    }

    int healthStock() { return OverworldShop.potionStock(bot, true); }
    int manaStock() { return OverworldShop.potionStock(bot, false); }
    boolean useHealth() { return OverworldShop.usePotion(bot, true); }
    boolean useMana() { return OverworldShop.usePotion(bot, false); }

    Check check(Duration budget) throws InterruptedException {
        return check(budget, Set.of(), Set.of());
    }

    Check check(Duration budget, Set<Long> obsoleteGear, Set<Integer> protectedItems) throws InterruptedException {
        if (budget.isNegative() || budget.isZero() || budget.compareTo(Duration.ofMinutes(3)) > 0) {
            throw new IllegalArgumentException("Shop route budget must be positive and at most three minutes");
        }
        if (!bot.isAutomated() || bot.getField() == null || bot.getHp() <= 0 || bot.hasDialog()) {
            return status(origin == null ? Status.READY : Status.RETURN_PENDING, null);
        }
        long deadline = System.nanoTime() + budget.toNanos();
        if (origin != null && !returnToOrigin(deadline, null)) return status(Status.RETURN_PENDING, null);
        if (backoff && System.nanoTime() - retryAfter < 0) return status(Status.READY, null);
        int field = bot.getFieldId();
        final var policy = policy(bot, obsoleteGear, protectedItems);
        var candidates = new ArrayList<>(ROUTES.computeIfAbsent(field, OverworldShopVisits::retailers));
        while (!candidates.isEmpty() && System.nanoTime() - deadline < 0) {
            var selected = OverworldShop.chooseShop(bot, policy, candidates.stream().map(Route::merchant).toList());
            if (selected.isEmpty()) break;
            var route = candidates.stream().filter(r -> r.merchant.equals(selected.get())).findFirst().orElseThrow();
            candidates.remove(route);
            var wanted = route.merchant;
            origin = field;
            interruptRest.run();
            OverworldShop.Result receipt = null;
            if (travel(route.outbound, deadline) && bot.getFieldId() == wanted.mapId()) {
                var npc = bot.getField().getNpcPool().getByTemplateId(wanted.npcTemplateId()).orElse(null);
                if (npc != null && walk(npc.getX(), npc.getY(), 51, 47, deadline)) {
                    receipt = OverworldShop.visit(bot, policy, wanted.npcTemplateId());
                }
            }
            backoff = true;
            retryAfter = System.nanoTime() + RETRY;
            if (!returnToOrigin(deadline, route)) return status(Status.RETURN_PENDING, receipt);
            if (receipt != null && (!receipt.trades().isEmpty()
                    || receipt.status() == OverworldShop.Status.NATIVE_REJECTED)) {
                return status(Status.SERVICED, receipt);
            }
        }
        backoff = true;
        retryAfter = System.nanoTime() + RETRY;
        return status(Status.READY, null);
    }

    private boolean returnToOrigin(long deadline, Route route) throws InterruptedException {
        if (bot.getFieldId() != origin) {
            List<Hop> returnHops = route != null && bot.getFieldId() == route.merchant.mapId() ?
                    route.inbound : mapRoutes(bot.getFieldId()).get(origin);
            if (returnHops == null || !travel(returnHops, deadline) || bot.getFieldId() != origin) return false;
        }
        origin = null;
        return true;
    }

    private static Check status(Status status, OverworldShop.Result receipt) {
        return new Check(status, Optional.ofNullable(receipt));
    }

    private static List<Route> retailers(int origin) {
        var result = new ArrayList<Route>();
        for (var path : mapRoutes(origin).entrySet()) {
            final int field = path.getKey();
            final var map = MapProvider.getMapInfo(field).orElseThrow();
            final var stores = map.getLifeInfos().stream().filter(l -> l.getLifeType() == LifeType.NPC
                    && ShopProvider.isShop(l.getTemplateId()) && NpcProvider.getNpcTemplate(l.getTemplateId())
                    .filter(npc -> !npc.hasScript() && !npc.isTrunk() && !npc.isGuildRank()).isPresent()).toList();
            if (stores.isEmpty()) continue;
            var back = mapRoutes(field).get(origin);
            if (back == null) continue;
            for (var store : stores) {
                result.add(new Route(new OverworldAmmoSupply.Destination(field, store.getTemplateId(),
                        (long) path.getValue().size() + back.size()), path.getValue(), back));
            }
        }
        return List.copyOf(result);
    }

    private static Map<Integer, List<Hop>> mapRoutes(int origin) {
        var routes = new LinkedHashMap<Integer, List<Hop>>();
        var queue = new ArrayDeque<Integer>();
        routes.put(origin, List.of());
        queue.add(origin);
        while (!queue.isEmpty() && routes.size() < 40) {
            final int from = queue.remove();
            var map = MapProvider.getMapInfo(from).orElse(null);
            var path = routes.get(from);
            if (map == null || path.size() >= 7) continue;
            for (var portal : map.getPortalInfos()) {
                boolean script = from == 130000200 && "west00".equals(portal.getPortalName())
                        && "enterDisguise0".equals(portal.getScript());
                if (portal.isOnlyOnce() || !Objects.toString(portal.getReactor(), "").isBlank()
                        || !script && (!Objects.toString(portal.getScript(), "").isBlank()
                        || portal.getPortalType() != PortalType.VISIBLE && portal.getPortalType() != PortalType.INVISIBLE)) continue;
                int to = script ? 130010000 : portal.getDestinationFieldId();
                String entry = script ? "east00" : portal.getDestinationPortalName();
                if (routes.containsKey(to) || MapProvider.getMapInfo(to).flatMap(m -> m.getPortalByName(entry)).isEmpty()) continue;
                var next = new ArrayList<>(path);
                next.add(new Hop(from, to, portal, script));
                routes.put(to, List.copyOf(next));
                queue.add(to);
            }
        }
        return routes;
    }

    private boolean travel(List<Hop> hops, long deadline) throws InterruptedException {
        for (var hop : hops) {
            var p = hop.portal;
            if (bot.getFieldId() != hop.from || !walk(p.getX(), p.getY(), 24, 34, deadline)) return false;
            var field = bot.getField();
            ServerExecutor.lockExecutor(field);
            try {
                if (bot.getField() != field || bot.hasDialog() || bot.getHp() <= 0 || deadline - System.nanoTime() <= 0) return false;
                var out = OutPacket.of();
                out.encodeByte(bot.getFieldKey());
                if (!hop.scripted) out.encodeInt(0);
                out.encodeString(p.getPortalName());
                out.encodeShort(bot.getX());
                out.encodeShort(bot.getY());
                if (hop.scripted) {
                    UserHandler.handleUserPortalScriptRequest(bot, new NioBufferInPacket(out.getData()));
                } else {
                    out.encodeByte(0); out.encodeByte(0); out.encodeByte(0);
                    MigrationHandler.handleUserTransferFieldRequest(bot, new NioBufferInPacket(out.getData()));
                }
            } finally {
                ServerExecutor.unlockExecutor(field);
            }
            long wait = Math.min(deadline, System.nanoTime() + Duration.ofSeconds(5).toNanos());
            while (System.nanoTime() - wait < 0 && (bot.getFieldId() != hop.to
                    || bot.getField().getUserPool().getById(bot.getCharacterId()).isEmpty())) Thread.sleep(35);
            if (bot.getFieldId() != hop.to || bot.getField().getUserPool().getById(bot.getCharacterId()).isEmpty()) return false;
            CrewMotion.settlePortalSupport(bot);
        }
        return true;
    }

    private boolean walk(int x, int y, int dx, int dy, long deadline) throws InterruptedException {
        if (bot.getHp() <= 0 || deadline - System.nanoTime() <= 0) return false;
        CrewMotion.settlePortalSupport(bot);
        if (Math.abs(bot.getX() - x) <= dx && Math.abs(bot.getY() - y) <= dy && bot.getFoothold() != 0) return true;
        final var g = NAV.computeIfAbsent(bot.getFieldId(), k -> new CrewNavigation(bot.getField().getMapInfo(),
                MapProvider.getPhysicsConstants(), 100,100));
        int from = g.groundNodeOnFoothold(bot.getX(), bot.getFoothold())
                .orElseGet(() -> g.groundNode(bot.getX(), bot.getY()).orElse(-1));
        if (from < 0) return false;
        var choice = g.routeToGroundMatching(from, q -> Math.abs(q.x() - x) <= dx && Math.abs(q.y() - y) <= dy);
        if (choice.isEmpty()) return false;
        try {
            return CrewMotion.moveTo(bot, g, choice.orElseThrow().node())
                    .get(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)
                    && Math.abs(bot.getX() - x) <= dx && Math.abs(bot.getY() - y) <= dy;
        } catch (ExecutionException | TimeoutException e) {
            CrewMotion.cancel(bot);
            return false;
        }
    }
}
