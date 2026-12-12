package kinoko.bot;

import kinoko.packet.world.MessagePacket;
import kinoko.provider.EtcProvider;
import kinoko.provider.ItemProvider;
import kinoko.provider.MapProvider;
import kinoko.server.ServerConfig;
import kinoko.server.node.ChannelServerNode;
import kinoko.server.node.Client;
import kinoko.server.node.ServerExecutor;
import kinoko.world.GameConstants;
import kinoko.world.field.Field;
import kinoko.world.item.*;
import kinoko.world.job.Job;
import kinoko.world.quest.QuestManager;
import kinoko.world.skill.SkillManager;
import kinoko.world.user.Account;
import kinoko.world.user.CharacterData;
import kinoko.world.user.User;
import kinoko.world.user.data.*;
import kinoko.world.user.stat.CharacterStat;
import kinoko.world.user.stat.ExtendSp;
import kinoko.world.user.stat.StatConstants;

import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

/**
 * Local inspection mode for the Mycelium starter roster. Actors are ordinary remote avatars in
 * the field, but have no persisted account/character and do not participate in the live economy.
 * A preview patrol reuses the production terrain graph/movement; the isolated race owns progression.
 */
public final class MyceliumPreview {
    // Channel IDs are zero-based; the client labels ID 0 as Channel 1.
    private static final int PREVIEW_CHANNEL_ID = 0;
    private record Lane(String name, Job job, short subJob) {
        Lane(String name, Job job) { this(name, job, (short) 0); }
        boolean explorerRoute() { return job == Job.BEGINNER; }
        int map() { return explorerRoute() ? 10000 : GameConstants.getStartingMap(job, subJob); }
    }

    private static final List<Lane> ROSTER = List.of(
            new Lane("MycWarrior", Job.BEGINNER), new Lane("MycMage", Job.BEGINNER),
            new Lane("MycBowman", Job.BEGINNER), new Lane("MycThief", Job.BEGINNER),
            new Lane("MycPirate", Job.BEGINNER), new Lane("MycDualBlade", Job.BEGINNER, (short) 1),
            new Lane("MycDawn", Job.NOBLESSE), new Lane("MycBlaze", Job.NOBLESSE),
            new Lane("MycWind", Job.NOBLESSE), new Lane("MycNight", Job.NOBLESSE),
            new Lane("MycThunder", Job.NOBLESSE), new Lane("MycAran", Job.ARAN_BEGINNER),
            new Lane("MycEvan", Job.EVAN_BEGINNER), new Lane("MycMechanic", Job.CITIZEN));
    private static final AtomicReference<Session> ACTIVE = new AtomicReference<>();
    private static final AtomicInteger NEXT_ID = new AtomicInteger(1_900_000_000);
    private static final System.Logger LOG = System.getLogger(MyceliumPreview.class.getName());

    private MyceliumPreview() {}

    // The development server's generic command dispatcher does not authenticate GM commands.
    private static boolean connectedFromThisHost(Client client) {
        if (client.isAutomated()) return false;
        if (!(client.getChannel().remoteAddress() instanceof InetSocketAddress peer) ||
                !(client.getChannel().localAddress() instanceof InetSocketAddress local)) return false;
        return peer.getAddress() != null && (peer.getAddress().isLoopbackAddress() ||
                peer.getAddress().equals(local.getAddress()));
    }

    public static void command(User user, String[] args) {
        if (!connectedFromThisHost(user.getClient())) {
            say(user, "Mycelium preview is available only from the server PC.");
            return;
        }
        if (user.getChannelId() != PREVIEW_CHANNEL_ID) {
            say(user, "Run this command in Channel 1.");
            return;
        }
        String mode = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "status";
        switch (mode) {
            case "on", "start" -> say(user, start(user.getConnectedServer()) ?
                    "Mycelium: spawning 14 starter previews in Channel 1. Use @mycelium status." :
                    "Mycelium is already on or still stopping. Use @mycelium status.");
            case "off", "stop" -> say(user, stop(user.getConnectedServer()) ?
                    "Mycelium preview is stopping." : "Mycelium preview is off.");
            case "status" -> status(user);
            default -> say(user, "Usage: @mycelium on | status | off");
        }
    }

    static boolean start(ChannelServerNode server) {
        if (server.getChannelId() != PREVIEW_CHANNEL_ID || server.isShutdown()) return false;
        Session session = new Session(server);
        if (!ACTIVE.compareAndSet(null, session)) return false;
        try {
            session.start();
            return true;
        } catch (RejectedExecutionException e) {
            session.stop();
            if (session.started == null) ACTIVE.compareAndSet(session, null);
            return false;
        }
    }

    static boolean stop(ChannelServerNode server) {
        Session session = ACTIVE.get();
        if (session == null || session.server != server) return false;
        session.stop();
        return true;
    }

    private static void status(User user) {
        Session session = ACTIVE.get();
        if (session == null || session.server != user.getConnectedServer()) {
            say(user, "Mycelium preview is off.");
            return;
        }
        long present = session.actors.stream().filter(actor -> actor.user != null).count();
        say(user, "Mycelium preview %s: %d/14 visible. Explorers run Maple Island; other starters patrol. No saved progress.",
                session.running.get() ? "on" : "stopping", present);
        for (int map : session.actors.stream().map(Actor::currentMap).distinct().sorted().toList()) {
            String actors = session.actors.stream().filter(a -> a.currentMap() == map)
                    .map(a -> a.lane.name() + (a.state.equals("visible") ? "" : " (" + a.state + ")"))
                    .reduce((a, b) -> a + ", " + b).orElse("");
            say(user, "%09d: %s", map, actors);
        }
    }

    private static void say(User user, String format, Object... args) {
        user.write(MessagePacket.system(format, args));
    }

    private static final class Session {
        final ChannelServerNode server;
        final AtomicBoolean running = new AtomicBoolean(true);
        final List<Actor> actors;
        final Map<Integer, CompletableFuture<CrewNavigation>> terrain = new ConcurrentHashMap<>();

        final Map<Integer,CrewNavigation> islandTerrain = new ConcurrentHashMap<>();
        final java.util.concurrent.Semaphore islandTraining = new java.util.concurrent.Semaphore(1, true);

        Session(ChannelServerNode server) {
            this.server = server;
            this.actors = ROSTER.stream().map(lane -> new Actor(this, lane)).toList();
        }

        void start() {
            // Starting can load several fields. Keep that work out of the requesting map executor.
            CompletableFuture<Void> startup = ServerExecutor.submitService(() -> actors.forEach(Actor::queueSpawn));
            // Cleanup is serialized after every possible spawn submission, even if off is immediate.
            started = startup;
            startup.whenComplete((ignored, error) -> {
                if (error != null) stop();
                if (!running.get()) cleanUp();
            });
            expiration = ServerExecutor.scheduleService(this::stop, 1, TimeUnit.HOURS);
            if (!running.get()) expiration.cancel(false);
        }

        private volatile CompletableFuture<Void> started;
        private volatile ScheduledFuture<?> expiration;
        private final AtomicBoolean cleaning = new AtomicBoolean();

        void stop() {
            if (!running.getAndSet(false)) return;
            ScheduledFuture<?> timer = expiration;
            if (timer != null) timer.cancel(false);
            CompletableFuture<Void> startup = started;
            if (startup != null) startup.whenComplete((ignored, error) -> cleanUp());
        }

        void cleanUp() {
            if (!cleaning.compareAndSet(false, true)) return;
            CompletableFuture.allOf(actors.stream().map(Actor::queueRemoval)
                    .toArray(CompletableFuture<?>[]::new)).whenComplete((ignored, error) -> ACTIVE.compareAndSet(this, null));
        }

        CompletableFuture<CrewNavigation> graph(Field field) {
            return terrain.computeIfAbsent(field.getFieldId(), unused -> {
                var result = new CompletableFuture<CrewNavigation>();
                ServerExecutor.submitService(() -> {
                    try {
                        result.complete(new CrewNavigation(field.getMapInfo(), MapProvider.getPhysicsConstants(), 100, 100));
                    } catch (RuntimeException e) {
                        result.completeExceptionally(e);
                        LOG.log(System.Logger.Level.WARNING, "Could not build Mycelium terrain for " + field.getFieldId(), e);
                    }
                });
                return result;
            });
        }
    }

    private static final class Actor {
        final Session session;
        final Lane lane;
        volatile Field field;
        volatile User user;
        volatile String state = "starting";
        CrewChannel socket;
        int spawnX;
        int patrolCount;
        volatile Thread routeWorker;

        int currentMap() {
            User actor = user;
            Field here = actor == null ? null : actor.getField();
            return here == null ? lane.map() : here.getFieldId();
        }

        Actor(Session session, Lane lane) {
            this.session = session;
            this.lane = lane;
        }

        void queueSpawn() {
            if (!session.running.get()) return;
            try {
                field = session.server.getFieldById(lane.map()).orElse(null);
                if (field == null) {
                    state = "map missing";
                    return;
                }
                ServerExecutor.submit(field, this::spawn);
            } catch (RuntimeException e) {
                state = "map unavailable";
                LOG.log(System.Logger.Level.WARNING, "Could not resolve map for " + lane.name(), e);
            }
        }

        void spawn() {
            if (!session.running.get()) return;
            try {
                var portal = field.getPortalById(0).or(field::getRandomStartPoint).orElseThrow();
                int x = portal.getX();
                var floor = field.getFootholdBelow(x, portal.getY() - 3);
                int id = NEXT_ID.getAndIncrement();
                if (field.getUserPool().getById(id).isPresent() ||
                        field.getUserPool().getByCharacterName(lane.name()).isPresent()) {
                    state = "field identity already in use";
                    return;
                }
                CharacterData data = newborn(lane, id);
                socket = new CrewChannel(packet -> {
                    User actor = user;
                    if (lane.explorerRoute() && session.running.get() && actor != null) CrewActions.answer(actor, packet, 0);
                });
                Client client = new Client(session.server, socket, true, true);
                client.setAccount(new Account(id, lane.name()));
                User actor = new User(client, data);
                client.setUser(actor);
                actor.validateStat();
                spawnX = x;
                actor.setField(field);
                actor.setX(x);
                actor.setY(floor.map(f -> f.getYFromX(x)).orElse(portal.getY()));
                actor.setFoothold(floor.map(f -> f.getSn()).orElse(0));
                actor.setMoveAction(floor.isPresent() ? 4 : 6);
                // Do not use User.warp/Client.close here. Those are for centrally connected characters.
                user = actor;
                field.getUserPool().addUser(actor);
                state = "visible";
                if (lane.explorerRoute()) {
                    routeWorker = Thread.ofVirtual().name(lane.name() + "-island").start(() -> runExplorer(actor));
                } else queueTick();
            } catch (RuntimeException e) {
                state = "spawn failed";
                remove();
                LOG.log(System.Logger.Level.WARNING, "Could not spawn " + lane.name(), e);
            }
        }

        void runExplorer(User actor) {
            try {
                new MyceliumExplorerRoute(actor, session.running::get, s -> state = s,
                        session.islandTerrain, session.islandTraining).run();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                if (session.running.get()) {
                    state = "stalled: " + e.getMessage();
                    LOG.log(System.Logger.Level.WARNING, "Explorer route stalled for " + lane.name(), e);
                }
            }
        }

        void queueTick() {
            if (session.running.get() && user != null) {
                ServerExecutor.schedule(field, this::patrol, 1400 + Math.floorMod(user.getCharacterId(), 900),
                        TimeUnit.MILLISECONDS);
            }
        }

        void patrol() {
            User actor = user;
            if (!session.running.get() || session.server.isShutdown() || actor == null) return;
            try {
                // Only animate when someone is present to watch. Never make the preview a mob controller.
                if (field.getUserPool().getBy(watcher -> !watcher.isAutomated()).isEmpty() ||
                        CrewMotion.isMoving(actor) || actor.getFoothold() == 0) return;
                var pending = session.graph(field);
                if (!pending.isDone() || pending.isCompletedExceptionally()) return;
                var graph = pending.join();
                int from = graph.groundNodeOnFoothold(actor.getX(), actor.getFoothold()).orElse(-1);
                if (from < 0) return;
                int dir = (patrolCount++ + actor.getCharacterId()) % 2 == 0 ? -1 : 1;
                int preferred = Math.abs(actor.getX() - spawnX) > 70 ? Integer.compare(spawnX, actor.getX()) : dir;
                var goal = graph.routeToGroundMatching(from, p -> patrolPoint(actor, p, preferred))
                        .or(() -> graph.routeToGroundMatching(from, p -> patrolPoint(actor, p, -preferred)));
                goal.ifPresent(move -> CrewMotion.moveTo(actor, graph, move.node()));
            } catch (RuntimeException e) {
                state = "patrol stalled";
                LOG.log(System.Logger.Level.WARNING, "Could not patrol " + lane.name(), e);
            } finally {
                if (!state.equals("patrol stalled")) queueTick();
            }
        }

        private boolean patrolPoint(User actor, CrewNavigation.Point p, int dir) {
            int dx = (p.x() - actor.getX()) * dir;
            return dx >= 30 && dx <= 100 && Math.abs(p.x() - spawnX) <= 135 &&
                    Math.abs(p.y() - actor.getY()) <= 70;
        }

        CompletableFuture<Void> queueRemoval() {
            Thread worker = routeWorker;
            if (worker != null) worker.interrupt();
            User actor = user;
            Field target = actor != null && actor.getField() != null ? actor.getField() : field;
            if (target == null) return CompletableFuture.completedFuture(null);
            try {
                return ServerExecutor.submit(target, () -> {
                    User current = user;
                    if (current != null && current.getField() != null && current.getField() != target) return;
                    remove();
                }).thenCompose(ignored -> user == null ? CompletableFuture.completedFuture(null) : queueRemoval());
            } catch (RejectedExecutionException e) {
                // Shutdown may close the queue before cleanup. Retain field serialization.
                ServerExecutor.lockExecutor(target);
                try {
                    remove();
                    return CompletableFuture.completedFuture(null);
                } finally {
                    ServerExecutor.unlockExecutor(target);
                }
            }
        }

        void remove() {
            User actor = user;
            if (actor != null) {
                CrewMotion.cancel(actor);
                Field current = actor.getField();
                if (current != null) current.removeUser(actor);
                actor.getClient().setUser(null);
                actor.getClient().setAccount(null);
                actor.setField(null);
                user = null;
            }
            if (socket != null) {
                socket.finishAndReleaseAll();
                socket = null;
            }
        }
    }

    private static CharacterData newborn(Lane lane, int id) {
        var data = new CharacterData(id);
        data.setItemSnCounter(new AtomicInteger(1));
        data.setCreationTime(Instant.now());

        var stat = new CharacterStat();
        stat.setId(id);
        stat.setName(lane.name());
        stat.setGender((byte) 0);
        stat.setSkin((byte) starting(3, 0, 1, 2, 3, 4, 5, 9, 10, 11, 12));
        stat.setFace(starting(0, 20000, 20001, 20002, 20003, 20004, 20100, 20101));
        stat.setHair(starting(1, 30000, 30020, 30030, 30040, 30050, 30060, 30070, 30080)
                + starting(2, 0, 1, 2, 3, 4, 5, 6, 7));
        stat.setLevel((short) 1);
        stat.setJob(lane.job().getJobId());
        stat.setSubJob(lane.subJob());
        stat.setBaseStr((short) 12);
        stat.setBaseDex((short) 5);
        stat.setBaseInt((short) 4);
        stat.setBaseLuk((short) 4);
        stat.setMaxHp(StatConstants.getMinHp((short) 1, stat.getJob()));
        stat.setHp(stat.getMaxHp());
        stat.setMaxMp(StatConstants.getMinMp((short) 1, stat.getJob()));
        stat.setMp(stat.getMaxMp());
        stat.setSp(ExtendSp.from(Map.of()));
        stat.setPosMap(lane.map());
        data.setCharacterStat(stat);

        var bags = new InventoryManager();
        bags.setEquipped(new Inventory(Short.MAX_VALUE));
        bags.setEquipInventory(new Inventory(ServerConfig.INVENTORY_BASE_SLOTS));
        bags.setConsumeInventory(new Inventory(ServerConfig.INVENTORY_BASE_SLOTS));
        bags.setInstallInventory(new Inventory(ServerConfig.INVENTORY_BASE_SLOTS));
        bags.setEtcInventory(new Inventory(ServerConfig.INVENTORY_BASE_SLOTS));
        bags.setCashInventory(new Inventory(ServerConfig.INVENTORY_CASH_SLOTS));
        bags.setExtSlotExpire(Instant.now());
        data.setInventoryManager(bags);
        equip(data, 4, 1040000, 1041000, BodyPart.CLOTHES);
        equip(data, 5, 1060000, 1061000, BodyPart.PANTS);
        equip(data, 6, 1072000, 1073000, BodyPart.SHOES);
        equip(data, 7, 1302000, 1302000, BodyPart.WEAPON);

        data.setSkillManager(new SkillManager());
        data.setQuestManager(new QuestManager());
        data.setConfigManager(ConfigManager.defaults());
        data.setPopularityRecord(new PopularityRecord());
        data.setMiniGameRecord(new MiniGameRecord());
        data.setCoupleRecord(CoupleRecord.from(bags.getEquipped(), bags.getEquipInventory()));
        data.setMapTransferInfo(new MapTransferInfo());
        data.setWildHunterInfo(new WildHunterInfo());
        data.setFriendMax(ServerConfig.FRIEND_MAX_BASE);
        return data;
    }

    private static int starting(int slot, int... candidates) {
        return IntStream.of(candidates).filter(item -> EtcProvider.isValidStartingItem(slot, item)).findFirst().orElseThrow();
    }

    private static void equip(CharacterData data, int slot, int min, int max, BodyPart part) {
        IntStream.rangeClosed(min, max).filter(id -> EtcProvider.isValidStartingItem(slot, id)
                        && ItemConstants.isCorrectBodyPart(id, part, 0))
                .mapToObj(ItemProvider::getItemInfo).flatMap(java.util.Optional::stream).findFirst()
                .ifPresent(item -> data.getInventoryManager().getEquipped()
                        .putItem(part.getValue(), item.createItem(data.getNextItemSn())));
    }
}

