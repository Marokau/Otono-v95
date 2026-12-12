package kinoko.bot;

import kinoko.script.party.EllinForestPQ;
import kinoko.world.field.mob.Mob;
import kinoko.world.user.User;
import kinoko.world.user.stat.CharacterTemporaryStat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** First crew slice: real attacks, potion use and pathing for the tree wave and Stone Altar. */
final class EllinCombatRun {
    record Member(User user, KpqCrewPreparation.Role role) {}

    private static final class Actor {
        final Member member;
        long nextAction;
        long nextPotion;
        final CrewSupport support;
        Actor(Member member) { this.member = member; this.support = new CrewSupport(member.user()); }
    }

    private final User leader;
    private final List<Actor> actors;
    private final CrewEncounters encounters = new CrewEncounters();
    private final EllinCrewPuzzles puzzles;
    private kinoko.world.field.Field lastHintField;

    EllinCombatRun(User leader, List<Member> members) {
        this.leader = leader;
        this.actors = members.stream().map(Actor::new).toList();
        this.puzzles = new EllinCrewPuzzles(leader);
    }

    void receiveDialogue(User bot, kinoko.server.packet.OutPacket packet) {
        puzzles.receiveDialogue(bot, packet);
    }

    static boolean isCombatStage(int fieldId) {
        return fieldId == 930000100 || fieldId == 930000600;
    }

    static boolean isTarget(int fieldId, int template) {
        return fieldId == 930000100 ? template == 9300172
                : fieldId == 930000600 && template >= 9300180 && template <= 9300182;
    }

    static boolean attackCombat(User user, Mob mob, KpqCrewPreparation.Role role) {
        int map = user.getFieldId();
        if (!isTarget(map, mob.getTemplateId())) return false;
        int skill = EllinCrewPreparation.attackSkill(role);
        return (skill != 0 && user.getSkillLevel(skill) > 0
                && CrewActions.skillAttack(user, mob, role, skill, target -> isTarget(map, target.getTemplateId())))
                || CrewActions.attack(user, mob, role);
    }

    static String stageHint(int map) {
        return switch (map) {
            case 930000000 -> "EPQ: Entrance. We'll follow you in. Leader, take the east portal.";
            case 930000100 -> "EPQ: Stage One: We'll clear the Poisoned Lord Trees. Leader, take the east portal when we're done.";
            case 930000200 -> "EPQ: Stage Two: Sword will lure Stone Bugs. Archer will deliver four Diluted Poisons to the thornbush. Leader, take the east portal when it opens.";
            case 930000300 -> "EPQ: Stage Three: We'll scout the maze. Leader, reach Ellin in the far southeast room and speak to her.";
            case 930000400 -> "EPQ: Stage Four: We'll use Purification Marbles to catch 20 Sprights. Leader, turn in the captured marbles to Ellin.";
            case 930000500 -> "EPQ: Stage Five: We'll break boxes for the Purple Stone and bring it back. Leader, pick it up and show the Sprite.";
            case 930000600 -> "EPQ: Stone Altar: Leader, drop the Purple Stone at the altar. We'll fight all three Poison Golem forms with you.";
            case 930000800 -> "EPQ: Outer Forest Exit: Use the recovery spring if you need it, then take the east portal.";
            case 930000700 -> "EPQ: Reward: Speak to Ellin to claim your reward and leave the forest.";
            default -> null;
        };
    }

    void update() {
        var field = leader.getField();
        if (!EllinForestPQ.isCrewField(leader)) {
            lastHintField = null;
            return;
        }
        final var squad = actors.stream().map(actor -> actor.member.user())
                .filter(bot -> bot.getField() == field && bot.getPartyId() == leader.getPartyId()
                        && bot.getHp() > 0 && bot.getClient().getUser() == bot
                        && bot.getClient().getChannel().isActive()).toList();
        if (field != lastHintField && !squad.isEmpty()) {
            lastHintField = field;
            var hint = stageHint(field.getFieldId());
            if (hint != null) CrewActions.sayToParty(squad.getFirst(), hint);
        }
        final long now = System.currentTimeMillis();
        if (field.getFieldId() == EllinForestPQ.LOBBY) {
            for (var actor : actors) actor.support.tickLobby(leader,EllinForestPQ.LOBBY,now,java.time.Instant.now());
            return;
        }
        for (Actor actor : actors) {
            var user = actor.member.user();
            if (!squad.contains(user) || now < actor.nextPotion || user.hasDialog()
                    || user.getSecondaryStat().hasOption(CharacterTemporaryStat.Stun)) continue;
            if ((user.getHp() < user.getMaxHp() * 0.65 || user.getMp() < user.getMaxMp() * 0.22)
                    && CrewActions.potion(user)) {
                actor.nextPotion = now + 1000;
                actor.nextAction = now + 1000;
            }
        }
        puzzles.update(field, squad, now);
        if (!isCombatStage(field.getFieldId())) return;
        encounters.tick(field, squad, now);

        final var mobs = new ArrayList<Mob>();
        field.getMobPool().forEach(mob -> {
            if (mob.getHp() > 0 && isTarget(field.getFieldId(), mob.getTemplateId())) mobs.add(mob);
        });
        for (Actor actor : actors) {
            final User user = actor.member.user();
            if (!squad.contains(user) || user.hasDialog() || now < actor.nextAction
                    || CrewMotion.isMoving(user)
                    || user.getSecondaryStat().hasOption(CharacterTemporaryStat.Stun)) continue;
            if (actor.support.tick(now,java.time.Instant.now()).cast()) {
                actor.nextAction = now + 900;
                continue;
            }
            for (Mob mob : mobs.stream().sorted(Comparator
                    .<Mob>comparingInt(target -> Math.abs(target.getX() - user.getX())
                            + 2 * Math.abs(target.getY() - user.getY()))
                    .thenComparingInt(Mob::getId)).toList()) {
                if (mob.getHp() <= 0 || field.getMobPool().getById(mob.getId()).orElse(null) != mob) continue;
                if (attackCombat(user, mob, actor.member.role())) {
                    actor.nextAction = now + 1000;
                    break;
                }
                final var graph = KpqRun.navigation(user);
                final int node = graph.groundNode(mob.getX(), mob.getY()).orElse(-1);
                if (node < 0) continue;
                final var point = graph.points().get(node);
                if (user.getX() == point.x() && user.getY() == point.y()) continue;
                var movement = CrewMotion.moveTo(user, graph, node);
                if (!movement.isDone() || (!movement.isCompletedExceptionally() && movement.getNow(false))) break;
            }
        }
    }
}
