package kinoko.bot;

import kinoko.world.user.User;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.time.Instant;
import java.util.Optional;
import java.util.function.Consumer;

/** One companion's shared decision tick. The caller still owns the job and route. */
final class CrewHandler {
    record Step(CrewRecovery.Outcome recovery, Optional<CrewSupport.Decision> support) {
        boolean allowsJob() {
            // An approach suggestion does not own the route. The caller may keep its job
            // if it cannot safely reach the target; only an actual cast consumes the step.
            return recovery.allowsJob() && support.filter(CrewSupport.Decision::cast).isEmpty();
        }
    }

    enum Recipient { NONE, SELF, CREW, PLAYER }

    record Audit(int mapId, int job, CrewRecovery.Outcome recovery, CrewSupport.Kind support,
                 int skillId, Recipient recipient) {}

    private static final Logger LOG = LogManager.getLogger(CrewHandler.class);
    private final User bot;
    private final CrewRecovery.Policy policy;
    private CrewRecovery recovery;
    private final CrewSupport support;
    private final CrewClawCombat clawCombat;
    private final Consumer<Audit> trace;
    private Audit lastTrace;

    CrewHandler(User user, CrewRecovery.Policy policy) {
        this(user, policy, Boolean.getBoolean("otono.crewTrace")
                ? event -> LOG.info("Crew decision: map={} job={} recovery={} support={} skill={} target={}",
                    event.mapId(), event.job(), event.recovery(), event.support(), event.skillId(), event.recipient())
                : null);
    }

    CrewHandler(User user, CrewRecovery.Policy policy, Consumer<Audit> trace) {
        bot = user;
        this.policy = policy;
        recovery = new CrewRecovery(user, policy);
        support = new CrewSupport(user);
        clawCombat = new CrewClawCombat(user);
        this.trace = trace;
    }

    Step tick(long now, Instant wallTime) { return tick(now, wallTime, true); }

    Step tick(long now, Instant wallTime, boolean allowSupport) {
        var outcome = recovery.tick(now);
        var decision = allowSupport && outcome.allowsJob() ? support.tick(now, wallTime) : null;
        if (decision != null && decision.kind() == CrewSupport.Kind.NONE) decision = null;
        if (trace != null) trace(outcome, decision);
        return new Step(outcome, Optional.ofNullable(decision));
    }

    boolean supportJob(long now, Instant wallTime, java.util.function.IntPredicate allowed) {
        var decision=support.tick(now,wallTime,allowed);
        if(decision.cast() && trace!=null) trace(CrewRecovery.Outcome.READY,decision);
        return decision.cast();
    }

    boolean supportLobby(User leader, int lobbyId, long now, Instant wallTime) {
        return support.tickLobby(leader, lobbyId, now, wallTime).cast();
    }

    void resetRecovery() { recovery = new CrewRecovery(bot, policy); }

    CrewClawCombat.Result clawCombat(Step step, long now, kinoko.world.field.mob.Mob target,
                                    java.util.List<kinoko.world.field.mob.Mob> nearbyTargets) {
        return step.allowsJob() ? clawCombat.tick(now, target, nearbyTargets) : CrewClawCombat.Result.IDLE;
    }

    CrewClawCombat.Result clawComparison(Step step, long now, kinoko.world.field.mob.Mob target,
                                        java.util.List<kinoko.world.field.mob.Mob> nearbyTargets) {
        return step.allowsJob() ? clawCombat.tick(now, target, nearbyTargets, false) : CrewClawCombat.Result.IDLE;
    }

    private void trace(CrewRecovery.Outcome outcome, CrewSupport.Decision decision) {
        // Idle and repeated down ticks are not useful log traffic. Leaving a condition
        // resets the deduper so a later episode remains visible.
        if (decision == null && (outcome == CrewRecovery.Outcome.READY || outcome == CrewRecovery.Outcome.FALLEN)) {
            if (outcome == CrewRecovery.Outcome.READY) lastTrace = null;
            return;
        }
        var target = decision == null ? null : decision.target();
        var recipient = target == null ? Recipient.NONE
                : target == bot ? Recipient.SELF : target.isAutomated() ? Recipient.CREW : Recipient.PLAYER;
        var event = new Audit(bot.getField() == null ? 0 : bot.getFieldId(), bot.getJob(), outcome,
                decision == null ? CrewSupport.Kind.NONE : decision.kind(), decision == null ? 0 : decision.skillId(), recipient);
        boolean repeatingAction = outcome == CrewRecovery.Outcome.POTION || outcome == CrewRecovery.Outcome.ALL_CURE
                || (decision != null && decision.cast());
        if (repeatingAction || !event.equals(lastTrace)) trace.accept(event);
        lastTrace = event;
    }
}
