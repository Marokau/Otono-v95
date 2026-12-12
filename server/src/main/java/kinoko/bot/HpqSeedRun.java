package kinoko.bot;

import kinoko.provider.ReactorProvider;
import kinoko.provider.reactor.ReactorEvent;
import kinoko.script.party.HenesysPQ;
import kinoko.util.Rect;
import kinoko.world.GameConstants;
import kinoko.world.field.Field;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.reactor.Reactor;
import kinoko.world.user.User;
import kinoko.world.user.stat.CharacterTemporaryStat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** One planter places real seeds; a second bot can break plants ahead of the planter. */
final class HpqSeedRun {
    private static final int NUT = 9102002;
    private static final long ACTION_MS = 700;
    private static final long SETTLE_MS = (GameConstants.REACTOR_DROP_DELAY + 1L) * 1000L;
    private Field field;
    private long nextAction;
    private long nextPlantHit;
    private Reactor pending;
    private int pendingState;

    private record Receptor(Reactor reactor, Rect area) {}
    private record Placement(int node, int distance) {}

    void tick(User planter, User helper, Field expectedField, long now) {
        if (!canAct(planter, expectedField)) return;
        if (field != expectedField) {
            field = expectedField;
            pending = null;
            nextAction = 0;
            nextPlantHit = 0;
        }
        if (field.getReactorPool().getByTemplateId(HenesysPQ.MOON_REACTOR).map(Reactor::isLastState).orElse(true)) {
            return;
        }
        if (pending != null && pending.getState() != pendingState) {
            pending = null;
            nextAction = 0;
        }

        var receptors = new ArrayList<Receptor>();
        field.getReactorPool().forEach(reactor -> {
            if (HenesysPQ.PRIMROSE_REACTORS.contains(reactor.getTemplateId()) && !reactor.isLastState()) {
                ReactorProvider.getReactorTemplate(reactor.getTemplateId())
                        .flatMap(template -> template.getDropEvent(reactor.getState(), HenesysPQ.PRIMROSE_SEED, 0, 0))
                        .map(ReactorEvent::getRect)
                        .ifPresent(rect -> receptors.add(new Receptor(reactor, rect.translate(reactor.getX(), reactor.getY()))));
            }
        });
        if (receptors.isEmpty()) return;
        var seeds = new ArrayList<Drop>();
        field.getDropPool().forEach(drop -> {
            if (drop.getItem() != null && drop.getItem().getItemId() == HenesysPQ.PRIMROSE_SEED) seeds.add(drop);
        });

        final int count = planter.getInventoryManager().getItemCount(HenesysPQ.PRIMROSE_SEED);
        final long available = count + seeds.stream().filter(drop -> isCrewSeed(planter, drop)).count();
        // The helper acts even while the planter is climbing or waiting for a seed to settle.
        final boolean helperWorking = available < receptors.size() && helper != planter
                && canAct(helper, field) && breakPlant(helper, now);
        if (now < nextAction || CrewMotion.isMoving(planter)) return;
        pending = null;
        if (count > 0 && place(planter, now, receptors, seeds, count)) return;

        // Do not gather excess if there are fewer remaining receptors than carried seeds.
        if (count >= receptors.size()) return;
        for (Drop seed : seeds.stream()
                .filter(drop -> drop.canPickUp(planter))
                .filter(drop -> isCrewSeed(planter, drop))
                .filter(drop -> receptors.stream().noneMatch(receptor -> awaitingDrop(receptor, drop, now)))
                .sorted(Comparator.comparingInt(drop -> distance(planter, drop.getX(), drop.getY()))).toList()) {
            if (CrewActions.pickUp(planter, seed)) {
                nextAction = now + ACTION_MS;
                return;
            }
            if (go(planter, seed.getX(), seed.getY())) return;
        }

        if (!helperWorking && available < receptors.size()) breakPlant(planter, now);
    }

    private static boolean canAct(User user, Field field) {
        return user != null && user.getField() == field && user.getHp() > 0 && !user.hasDialog()
                && user.getClient().getUser() == user && user.getClient().getChannel().isActive()
                && !user.getSecondaryStat().hasOption(CharacterTemporaryStat.Stun);
    }

    private static boolean isCrewSeed(User planter, Drop drop) {
        return drop.getSource() == planter
                || drop.getSource() instanceof Reactor reactor && reactor.getTemplateId() == NUT;
    }

    private boolean breakPlant(User gatherer, long now) {
        if (now < nextPlantHit || CrewMotion.isMoving(gatherer)) return true;
        var nuts = new ArrayList<Reactor>();
        field.getReactorPool().forEach(reactor -> {
            if (reactor.getTemplateId() == NUT && !reactor.isLastState() && !reactor.isNotHitable()) nuts.add(reactor);
        });
        for (Reactor nut : nuts.stream()
                .sorted(Comparator.comparingInt(reactor -> distance(gatherer, reactor.getX(), reactor.getY()))).toList()) {
            if (CrewActions.hitBox(gatherer, nut)) {
                nextPlantHit = now + ACTION_MS;
                return true;
            }
            if (go(gatherer, nut.getX(), nut.getY())) return true;
        }
        return false;
    }

    private boolean place(User planter, long now, List<Receptor> receptors, List<Drop> seeds, int seedCount) {
        var bounds = field.getMapInfo().getRootBounds();
        int left = bounds.getLeft() + GameConstants.DROP_BOUND_OFFSET;
        int right = bounds.getRight() - GameConstants.DROP_BOUND_OFFSET;
        CrewNavigation graph = null;
        List<CrewNavigation.Point> points = List.of();
        var placements = new ArrayList<Placement>();

        for (Receptor receptor : receptors) {
            if (seeds.stream().anyMatch(drop -> awaitingDrop(receptor, drop, now))) continue;
            if (planter.getFoothold() > 0 && canPlace(receptor, planter.getX(), planter.getY(), left, right)) {
                CrewActions.drop(planter, HenesysPQ.PRIMROSE_SEED, 1);
                if (planter.getInventoryManager().getItemCount(HenesysPQ.PRIMROSE_SEED) >= seedCount) {
                    nextAction = now + ACTION_MS;
                    return true;
                }
                pending = receptor.reactor();
                pendingState = pending.getState();
                nextAction = now + SETTLE_MS;
                return true;
            }
            if (graph == null) {
                graph = KpqRun.navigation(planter);
                points = graph.points();
            }
            for (int i = 0; i < points.size(); i++) {
                var point = points.get(i);
                if (point.motion() != CrewNavigation.Motion.WALK) continue;
                int dropX = HpqSeedPolicy.dropX(point.x(), left, right);
                if (dropX < receptor.area().getLeft() || dropX > receptor.area().getRight()) continue;
                if (canPlace(receptor, point.x(), point.y(), left, right)) {
                    placements.add(new Placement(i, distance(planter, point.x(), point.y())));
                }
            }
        }

        for (Placement candidate : placements.stream().sorted(Comparator.comparingInt(Placement::distance)).toList()) {
            if (move(planter, graph, candidate.node())) return true;
        }
        return false;
    }

    private boolean canPlace(Receptor receptor, int standX, int standY, int left, int right) {
        int x = HpqSeedPolicy.dropX(standX, left, right);
        // Player inventory drops start at the user's feet, unlike reactor and mob loot.
        int landingY = field.getFootholdBelow(x, standY).map(floor -> floor.getYFromX(x)).orElse(standY);
        return HpqSeedPolicy.landsInside(receptor.area(), standX, left, right, landingY);
    }

    private static boolean awaitingDrop(Receptor receptor, Drop drop, long now) {
        return receptor.area().isInsideRect(drop.getX(), drop.getY())
                && drop.getCreateTime().plusMillis(SETTLE_MS).isAfter(Instant.ofEpochMilli(now));
    }

    private static int distance(User planter, int x, int y) {
        return HpqDefensePolicy.distance(planter.getX(), planter.getY(), x, y);
    }

    private static boolean go(User planter, int x, int y) {
        var graph = KpqRun.navigation(planter);
        int node = graph.groundNode(x, y).orElse(-1);
        return node >= 0 && move(planter, graph, node);
    }

    private static boolean move(User planter, CrewNavigation graph, int node) {
        var point = graph.points().get(node);
        if (planter.getX() == point.x() && planter.getY() == point.y()) return false;
        var movement = CrewMotion.moveTo(planter, graph, node);
        return !movement.isDone() || (!movement.isCompletedExceptionally() && movement.getNow(false));
    }
}
