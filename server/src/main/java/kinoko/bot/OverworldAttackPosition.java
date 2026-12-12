package kinoko.bot;

import kinoko.server.node.ServerExecutor;
import kinoko.world.field.Field;
import kinoko.world.field.mob.Mob;
import kinoko.world.user.User;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;

/** Overworld firing approach; uses real ground routes and leaves the attack to the native handler. */
public final class OverworldAttackPosition {
    private static final int MAX_PLANS = 3;
    private static final Duration MAX_BUDGET = Duration.ofMinutes(2);

    private OverworldAttackPosition() {}

    public enum Status {
        READY, NO_TARGET, NO_REACHABLE_POSITION, MOVEMENT_INTERRUPTED, BUSY,
        INVALID_CONTEXT, TIME_BUDGET_EXHAUSTED
    }

    /** Horizontal dead zone and range belong to the caller's equipped attack, not the class name. */
    public record Range(int minAbsX, int maxAbsX, int maxAbsY) {
        public Range {
            if (minAbsX < 0 || maxAbsX < minAbsX || maxAbsY < 0) {
                throw new IllegalArgumentException("Invalid attack range");
            }
        }

        boolean contains(int fromX, int fromY, int toX, int toY) {
            long dx = Math.abs((long) fromX - toX);
            return dx >= minAbsX && dx <= maxAbsX && Math.abs((long) fromY - toY) <= maxAbsY;
        }
    }

    public record Result(Status status, Optional<Mob> target) {
        public Result {
            Objects.requireNonNull(status);
            Objects.requireNonNull(target);
            if ((status == Status.READY) != target.isPresent()) {
                throw new IllegalArgumentException("Only READY returns a target");
            }
        }
    }

    private record Location(int x, int y, int foothold) {
        static Location of(User user) {
            return new Location(user.getX(), user.getY(), user.getFoothold());
        }
    }

    private record Target(Mob mob, int x, int y) {}

    /**
     * Validate again immediately before attacking; partial movement or an old target snapshot
     * is never sufficient. Caller still uses the normal weapon/skill/attack validation.
     */
    public static boolean canAttack(User user, Mob mob, Range range) {
        Field field = user.getField();
        Location at = Location.of(user);
        return valid(user, field) && live(field, mob) && grounded(field, at)
                && range.contains(at.x(), at.y(), mob.getX(), mob.getY());
    }

    /**
     * Plan to a live target or a reachable legal firing position, and re-plan a bounded number of
     * times after displacement, cancellation, or target movement. An unavailable target is a
     * normal outcome; the outer hunt may wait or rotate maps.
     *
     * Call from the overworld driver off the field executor, with a graph for the current field.
     * Do not call while holding the field executor lock: native movement waits on that executor.
     */
    public static Result approach(User user, CrewNavigation graph, Predicate<Mob> eligible,
                                  Range range, Duration budget) throws InterruptedException {
        Objects.requireNonNull(graph);
        Objects.requireNonNull(eligible);
        Objects.requireNonNull(range);
        Objects.requireNonNull(budget);
        if (budget.isNegative() || budget.isZero() || budget.compareTo(MAX_BUDGET) > 0) {
            throw new IllegalArgumentException("Movement budget must be positive and at most two minutes");
        }
        Field field = user.getField();
        if (!valid(user, field)) return result(Status.INVALID_CONTEXT);

        long deadline = System.nanoTime() + budget.toNanos();
        Set<CrewNavigation.Point> tried = new HashSet<>();
        List<CrewNavigation.Point> points = graph.points();
        for (int plan = 0; plan < MAX_PLANS; plan++) {
            if (deadline - System.nanoTime() <= 0) return result(Status.TIME_BUDGET_EXHAUSTED);
            if (!valid(user, field)) return result(Status.INVALID_CONTEXT);
            if (CrewMotion.hasPendingMove(user)) return result(Status.BUSY);

            CrewMotion.settlePortalSupport(user);
            Location origin = Location.of(user);
            List<Target> targets = snapshot(field, eligible);
            if (targets.isEmpty()) return result(Status.NO_TARGET);
            Optional<Mob> inRange = targetAt(user, targets, range);
            if (inRange.isPresent()) return new Result(Status.READY, inRange);

            int from = fromNode(field, origin, graph, points);
            if (from < 0) return result(Status.NO_REACHABLE_POSITION);
            var approach = graph.routeToGroundMatching(from, point -> !tried.contains(point)
                    && targets.stream().anyMatch(target -> range.contains(point.x(), point.y(), target.x(), target.y())));
            if (approach.isEmpty()) {
                return result(tried.isEmpty() ? Status.NO_REACHABLE_POSITION : Status.MOVEMENT_INTERRUPTED);
            }
            CrewNavigation.Point goal = points.get(approach.get().node());
            var anchor = targets.stream()
                    .filter(target -> range.contains(goal.x(), goal.y(), target.x(), target.y()))
                    .min(Comparator.comparingLong((Target target) -> Math.abs((long) goal.x() - target.x()))
                            .thenComparingInt(target -> target.mob().getId())).orElseThrow().mob();
            CompletableFuture<Boolean> move;
            ServerExecutor.lockExecutor(field);
            try {
                if (!valid(user, field)) return result(Status.INVALID_CONTEXT);
                if (CrewMotion.hasPendingMove(user)) return result(Status.BUSY);
                if (!origin.equals(Location.of(user))) continue;
                if (!liveInRange(field, eligible, anchor, range, goal)) continue;
                if (deadline - System.nanoTime() <= 0) return result(Status.TIME_BUDGET_EXHAUSTED);
                // A native route may become stale while it is being streamed. Stop that route,
                // not the hunt, and use the newly-authoritative position on the next iteration.
                move = CrewMotion.moveTo(user, graph, approach.get().node(), null,
                        ignored -> liveInRange(field, eligible, anchor, range, goal));
            } finally {
                ServerExecutor.unlockExecutor(field);
            }
            tried.add(goal);
            try {
                move.get(Math.max(1L, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            } catch (TimeoutException e) {
                cancelOwnedMove(user, field, move);
                return result(Status.TIME_BUDGET_EXHAUSTED);
            } catch (InterruptedException e) {
                cancelOwnedMove(user, field, move);
                throw e;
            } catch (CancellationException e) {
                continue;
            } catch (ExecutionException e) {
                throw new IllegalStateException("Native overworld movement failed", e.getCause());
            }

            if (!valid(user, field)) return result(Status.INVALID_CONTEXT);
            if (!CrewMotion.hasPendingMove(user)) {
                var arrived = targetAt(user, snapshot(field, eligible), range);
                if (arrived.isPresent()) return new Result(Status.READY, arrived);
            }
        }
        return result(Status.MOVEMENT_INTERRUPTED);
    }

    private static boolean liveInRange(Field field, Predicate<Mob> eligible, Mob mob, Range range,
                                       CrewNavigation.Point goal) {
        return live(field, mob) && eligible.test(mob)
                && range.contains(goal.x(), goal.y(), mob.getX(), mob.getY());
    }

    private static boolean valid(User user, Field field) {
        return field != null && user.getField() == field && user.getHp() > 0
                && user.getClient().getUser() == user && user.getClient().getChannel().isActive()
                && (user.isAutomated() || user.getClient().getChannel() instanceof CrewChannel);
    }

    private static boolean live(Field field, Mob mob) {
        return mob.getHp() > 0 && field.getMobPool().getById(mob.getId()).orElse(null) == mob;
    }

    private static List<Target> snapshot(Field field, Predicate<Mob> eligible) {
        List<Target> result = new ArrayList<>();
        field.getMobPool().forEach(mob -> {
            if (mob.getHp() > 0 && eligible.test(mob)) result.add(new Target(mob, mob.getX(), mob.getY()));
        });
        return result;
    }

    private static Optional<Mob> targetAt(User user, List<Target> targets, Range range) {
        int x = user.getX();
        return targets.stream().map(Target::mob).filter(mob -> canAttack(user, mob, range))
                .min(Comparator.comparingLong((Mob mob) -> Math.abs((long) x - mob.getX()))
                        .thenComparingInt(Mob::getId));
    }

    private static int fromNode(Field field, Location origin, CrewNavigation graph,
                                List<CrewNavigation.Point> points) {
        if (origin.foothold() <= 0) {
            for (int i = 0; i < points.size(); i++) {
                var p = points.get(i);
                if ((p.motion() == CrewNavigation.Motion.LADDER || p.motion() == CrewNavigation.Motion.ROPE)
                        && p.x() == origin.x() && Math.abs(p.y() - origin.y()) <= 1) return i;
            }
        }
        if (grounded(field, origin)) {
            return graph.groundNodeOnFoothold(origin.x(), origin.foothold()).orElse(-1);
        }
        return field.getFootholdBelow(origin.x(), origin.y())
                .map(fh -> graph.groundNodeOnFoothold(origin.x(), fh.getSn()).orElse(-1)).orElse(-1);
    }

    private static boolean grounded(Field field, Location at) {
        if (at.foothold() <= 0) return false;
        return field.getMapInfo().getFootholds().stream().anyMatch(fh -> fh.getSn() == at.foothold()
                && !fh.isWall() && at.x() >= fh.getX1() && at.x() <= fh.getX2()
                && fh.getYFromX(at.x()) == at.y());
    }

    private static void cancelOwnedMove(User user, Field field, CompletableFuture<Boolean> move) {
        ServerExecutor.lockExecutor(field);
        try {
            CrewMotion.cancel(user, move);
        } finally {
            ServerExecutor.unlockExecutor(field);
        }
    }

    private static Result result(Status status) {
        return new Result(status, Optional.empty());
    }
}
