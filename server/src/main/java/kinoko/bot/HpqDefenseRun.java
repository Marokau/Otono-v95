package kinoko.bot;

import kinoko.script.party.HenesysPQ;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.field.Field;
import kinoko.world.field.mob.Mob;
import kinoko.world.user.User;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** HPQ crew performs the field objectives; the leader talks to Growlie. */
final class HpqDefenseRun {
    record Member(User user, KpqCrewPreparation.Role role) {}

    private static final CrewRecovery.Policy RECOVERY = new CrewRecovery.Policy(65, 20, 1000, 3000);

    private static final class Actor {
        final Member member;
        final CrewHandler handler;
        CompletableFuture<Boolean> movement = CompletableFuture.completedFuture(false);
        int targetId;
        long nextAction;

        Actor(Member member) {
            if (member.role() == KpqCrewPreparation.Role.MAGE) {
                throw new IllegalArgumentException("Moon Bunny companions must use single-target attacks");
            }
            this.member = member;
            this.handler = new CrewHandler(member.user(), RECOVERY);
        }
    }

    private final HpqSeedRun seeds = new HpqSeedRun();
    private final User leader;
    private final List<Actor> actors;
    private Instance lastRun;

    HpqDefenseRun(User leader, List<Member> members) {
        this.leader = leader;
        this.actors = members.stream().map(Actor::new).toList();
    }

    void update() {
        var field = leader.getField();
        if (field.getFieldId() == HenesysPQ.PIG_TOWN
                && field.getFieldStorage() instanceof InstanceFieldStorage bonus
                && "1".equals(bonus.getInstance().getVariable(HenesysPQ.PIG_TOWN_CREW).orElse(""))) {
            lastRun = null;
            final var pigs = new ArrayList<Mob>();
            field.getMobPool().forEach(mob -> {
                if (HenesysPQ.PIG_TOWN_MOBS.contains(mob.getTemplateId()) && mob.getHp() > 0) pigs.add(mob);
            });
            long now = System.currentTimeMillis();
            fight(field, available(present(field), now), pigs, null, now);
            return;
        }
        if (field.getFieldId() != HenesysPQ.PRIMROSE_HILL) {
            if (field.getFieldId() == HenesysPQ.CLEAR_SHORTCUT && lastRun != null) {
                actors.stream().map(actor -> actor.member.user()).filter(bot -> inRun(bot, field)).findFirst()
                        .ifPresent(bot -> HpqCakeRun.announceBonus(bot, lastRun));
            } else {
                lastRun = null;
            }
            return;
        }
        if (!(field.getFieldStorage() instanceof InstanceFieldStorage storage)
                || !storage.getInstance().getVariable(HenesysPQ.CREW_INSTANCE_KEY).orElse("").equals("1")) {
            lastRun = null;
            return;
        }
        lastRun = storage.getInstance();
        if ("1".equals(lastRun.getVariable("clear").orElse(""))) return;

        long now = System.currentTimeMillis();
        var present = present(field);
        if (!present.isEmpty()) {
            HpqCakeRun.announceIfReady(leader, present.getFirst().member.user(), storage.getInstance());
        }
        var available = available(present, now);

        var bunny = field.getMobPool()
                .getBy(mob -> mob.getTemplateId() == HenesysPQ.MOON_BUNNY && mob.getHp() > 0).orElse(null);
        if (bunny == null) {
            var living = present.stream().filter(actor -> actor.member.user().getHp() > 0).toList();
            Actor primary = living.stream().filter(actor -> actor.member.role() == KpqCrewPreparation.Role.SWORD)
                    .findFirst().orElse(living.isEmpty() ? null : living.getFirst());
            if (primary == null || !available.contains(primary)) return;
            User planter = primary.member.user();
            User helper = available.stream().map(actor -> actor.member)
                    .filter(member -> member.role() == KpqCrewPreparation.Role.ARCHER)
                    .map(Member::user).filter(user -> user != planter).findFirst().orElse(null);
            if (!field.getReactorPool().getByTemplateId(HenesysPQ.MOON_REACTOR)
                    .map(kinoko.world.field.reactor.Reactor::isLastState).orElse(false)) {
                seeds.tick(planter, helper, field, System.currentTimeMillis());
            }
            return;
        }
        var attackers = new ArrayList<Mob>();
        field.getMobPool().forEach(mob -> {
            if (HpqDefensePolicy.canTarget(mob.getTemplateId(), HenesysPQ.MOON_BUNNY, mob.getHp(), mob.isDamagedByMob())) {
                attackers.add(mob);
            }
        });
        fight(field, available, attackers, bunny, now);
    }

    private List<Actor> present(Field field) {
        return actors.stream().filter(actor -> inRun(actor.member.user(), field)).toList();
    }

    private List<Actor> available(List<Actor> present, long now) {
        // Recovery must also run during movement and seed collection, even at zero HP.
        final Instant wallTime = Instant.ofEpochMilli(now);
        return present.stream().filter(actor ->
                actor.handler.tick(now, wallTime, !CrewMotion.isMoving(actor.member.user())).allowsJob()
                        && !actor.member.user().getSecondaryStat()
                        .hasOption(kinoko.world.user.stat.CharacterTemporaryStat.Stun))
                .toList();
    }

    /** Shared combat with no pickup behavior. In Pig Town simply fight the nearest pig. */
    private void fight(Field field, List<Actor> available, List<Mob> attackers, Mob bunny, long now) {
        for (Actor actor : available) {
            User user = actor.member.user();
            if (now < actor.nextAction) continue;
            if (!actor.movement.isDone()
                    && field.getMobPool().getById(actor.targetId).filter(mob -> mob.getHp() > 0).isEmpty()) {
                CrewMotion.cancel(user);
            }
            if (CrewMotion.isMoving(user)) continue;

            for (Mob mob : attackers.stream()
                    .sorted(Comparator.<Mob>comparingInt(target ->
                            bunny == null ? 0 : HpqDefensePolicy.distance(bunny.getX(), bunny.getY(), target.getX(), target.getY()))
                            .thenComparingInt(target ->
                                    HpqDefensePolicy.distance(user.getX(), user.getY(), target.getX(), target.getY()))
                            .thenComparingInt(Mob::getId)).toList()) {
                if (mob.getHp() <= 0 || field.getMobPool().getById(mob.getId()).orElse(null) != mob) continue;
                if (CrewActions.attack(user, mob, actor.member.role())) {
                    actor.nextAction = now + 1000;
                    break;
                }
                var graph = KpqRun.navigation(user);
                int goal = graph.groundNode(mob.getX(), mob.getY()).orElse(-1);
                if (goal < 0) continue;
                var point = graph.points().get(goal);
                if (user.getX() == point.x() && user.getY() == point.y()) continue;
                actor.movement = CrewMotion.moveTo(user, graph, goal);
                if (!actor.movement.isDone() || actor.movement.getNow(false)) {
                    actor.targetId = mob.getId();
                    break;
                }
            }
        }
    }

    private boolean inRun(User user, Field field) {
        return user.getField() == field && user.getPartyId() == leader.getPartyId()
                && user.getClient().getUser() == user && user.getClient().getChannel().isActive();
    }
}