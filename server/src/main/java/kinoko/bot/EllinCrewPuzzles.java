package kinoko.bot;

import kinoko.handler.field.MobHandler;
import kinoko.handler.user.AttackHandler;
import kinoko.script.common.ScriptMessageType;
import kinoko.server.header.OutHeader;
import kinoko.server.packet.NioBufferInPacket;
import kinoko.world.skill.Attack;
import kinoko.world.skill.AttackInfo;
import kinoko.world.skill.ActionType;
import kinoko.packet.world.WvsContext;
import kinoko.provider.map.PortalInfo;
import kinoko.script.party.EllinCaptureStage;
import kinoko.script.party.EllinMazeStage;
import kinoko.script.party.EllinPoisonStage;
import kinoko.server.packet.OutPacket;
import kinoko.world.GameConstants;
import kinoko.world.field.Field;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.life.MoveElem;
import kinoko.world.field.life.MovePath;
import kinoko.world.field.mob.Mob;
import kinoko.world.field.mob.MobActionType;
import kinoko.world.field.mob.MobAttackInfo;
import kinoko.world.user.User;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.IntStream;

final class EllinCrewPuzzles {
    private final User leader;
    private final Map<Integer, Integer> requestedDialogue = new ConcurrentHashMap<>();
    private final Map<Integer, Long> lastIssue = new ConcurrentHashMap<>();
    private long nextAction;
    private int fieldId;
    private int handoffDropId;
    private boolean handoffReported;

    EllinCrewPuzzles(User leader) { this.leader = leader; }

    void receiveDialogue(User bot, OutPacket packet) {
        final int id = bot.getCharacterId();
        final Integer menu = requestedDialogue.get(id);
        if (menu == null) return;
        var input = new NioBufferInPacket(packet.getData());
        if (input.getRemaining() < 8 || input.decodeShort() != OutHeader.ScriptMessage.getValue()) return;
        input.decodeByte();
        input.decodeInt();
        final var kind = ScriptMessageType.getByValue(input.decodeByte());
        if (menu == 0 && kind == ScriptMessageType.ASKMENU) {
            if (requestedDialogue.replace(id, 0, -2)) CrewActions.answer(bot, packet, 0);
        } else if ((menu == -2 && kind == ScriptMessageType.SAY)
                || (menu == -1 && kind == ScriptMessageType.ASKYESNO)) {
            if (requestedDialogue.remove(id, menu)) CrewActions.answer(bot, packet, menu);
        }
    }

    void update(Field field, List<User> squad, long now) {
        final int current = field.getFieldId();
        if (fieldId != current) {
            fieldId = current;
            nextAction = 0;
            handoffDropId = 0;
            handoffReported = false;
            requestedDialogue.clear();
            lastIssue.clear();
        }
        if (squad.isEmpty() || now < nextAction) return;
        final List<User> idle = squad.stream().filter(bot -> !bot.hasDialog() && !CrewMotion.isMoving(bot)).toList();
        if (idle.isEmpty()) return;
        final User bot = idle.getFirst();
        nextAction = now + 550;
        switch (current) {
            case 930000200 -> poisonCrew(field, squad, idle, now);
            case 930000300 -> { if (idle.contains(squad.getFirst())) maze(field, squad.getFirst()); }
            case 930000400 -> capture(field, idle, now);
            case 930000500 -> stoneBox(field, squad, idle);
        }
    }

    private void poisonCrew(Field field, List<User> squad, List<User> idle, long now) {
        if (EllinPoisonStage.gateOpen(field)) return;
        final int poison = EllinPoisonStage.DILUTED;
        // Only one actor can work the offering at a time. Deliver held doses before luring another bug.
        var carrier = squad.stream().filter(bot -> CrewActions.position(bot, poison) != 0).findFirst().orElse(null);
        if (carrier != null) {
            if (idle.contains(carrier)) poison(field, carrier, now);
            return;
        }
        var archer = squad.stream().filter(bot -> role(bot) == KpqCrewPreparation.Role.ARCHER).findFirst().orElse(null);
        if (archer != null && !archer.hasDialog()) {
            boolean loose = field.getDropPool().getBy(drop -> drop.getItem() != null
                    && drop.getItem().getItemId() == poison && drop.canPickUp(archer)).isPresent();
            if (loose && (CrewMotion.isMoving(archer) || (idle.contains(archer) && collect(archer, poison)))) return;
        }
        // Keep native luring single-owner; Sword is first in a full crew.
        if (idle.contains(squad.getFirst())) poison(field, squad.getFirst(), now);
    }

    private void poison(Field field, User bot, long now) {
        if (EllinPoisonStage.gateOpen(field)) return;
        final var tree = field.getReactorPool().getByTemplateId(EllinPoisonStage.TREE).orElse(null);
        final var gate = field.getReactorPool().getByTemplateId(EllinPoisonStage.THORNBUSH).orElse(null);
        if (tree == null || gate == null) return;
        final int item = EllinPoisonStage.DILUTED;
        if (CrewActions.position(bot, item) != 0) {
            if (validGateStand(field, bot.getX(), bot.getY())) {
                if (CrewActions.drop(bot, item, 1)) nextAction = now + (GameConstants.REACTOR_DROP_DELAY + 1L) * 1000L;
            } else {
                seek(bot, gate.getX(), gate.getY(), 180, 180,
                        point -> point.motion() == CrewNavigation.Motion.WALK && validGateStand(field, point.x(), point.y()));
            }
            return;
        }
        if (collect(bot, item)) return;
        final var bug = field.getMobPool().getBy(mob -> mob.getTemplateId() == EllinPoisonStage.STONE_BUG && mob.getHp() > 0).orElse(null);
        if (bug == null) return;
        final int landing = land(field, bug.getX(), bug.getY() - GameConstants.DROP_HEIGHT);
        if (EllinPoisonStage.isTreeLanding(field, bug.getX(), landing)) {
            // Let a just-consumed tree animation reset before producing the next poison.
            if (tree.getState() == 0 && !CrewActions.attack(bot, bug, role(bot))) go(bot, bug.getX(), bug.getY());
            return;
        }
        final int dir = Integer.signum(tree.getX() - bug.getX());
        final int bait = bug.getX() + dir * 75;
        if (Math.abs(bot.getX() - bait) > 42 || Math.abs(bot.getY() - bug.getY()) > 78) {
            go(bot, bait, bug.getY());
            return;
        }
        // A headless crew member gives the local Stone Bug an actual moving controller.
        // Walk it toward the nearby bait only across continuous ground; never warp it or alter HP here.
        final int x = bug.getX() + dir * Math.min(33, Math.abs(tree.getX() - bug.getX()));
        final var fh = field.getFootholdBelow(x, bug.getY() - 22).orElse(null);
        if (dir == 0 || fh == null || Math.abs(fh.getYFromX(x) - bug.getY()) > 30) return;
        if (bug.getController() != bot) field.getUserPool().setController(bug, bot);
        final var packet = new MobAttackInfo();
        packet.multiTargetForBall = List.of();
        packet.randTimeForAreaAttack = List.of();
        packet.actionAndDir = (byte) (MobActionType.MOVE.getValue() * 2 + (dir < 0 ? 1 : 0));
        final var step = new MoveElem((byte) 0);
        step.setX((short) x);
        step.setY((short) fh.getYFromX(x));
        step.setFh((short) fh.getSn());
        step.setMoveAction(packet.actionAndDir);
        step.setElapse((short) 500);
        MobHandler.handleAutomatedMove(bug, packet,
                new MovePath((short) bug.getX(), (short) bug.getY(), (short) 0, (short) 0, List.of(step)));
    }

    static boolean validGateStand(Field field, int standX, int standY) {
        final var bounds = field.getMapInfo().getRootBounds();
        final int left = bounds.getLeft() + GameConstants.DROP_BOUND_OFFSET;
        final int right = bounds.getRight() - GameConstants.DROP_BOUND_OFFSET;
        final int dropX = left <= right ? Math.clamp(standX, left, right) : standX;
        // Inventory drops use the character's feet; only the Stone Bug's loot starts higher.
        return EllinPoisonStage.isGateLanding(field, dropX, land(field, dropX, standY));
    }

    private static int land(Field field, int x, int launchY) {
        return field.getFootholdBelow(x, launchY).map(fh -> fh.getYFromX(x)).orElse(launchY);
    }

    private void maze(Field field, User bot) {
        if (EllinMazeStage.reachedFinalRoom(bot)) {
            var npc = field.getNpcPool().getByTemplateId(2133001).orElse(null);
            if (npc == null) return;
            if (Math.abs(npc.getX() - bot.getX()) <= 115 && Math.abs(npc.getY() - bot.getY()) <= 120) {
                talk(bot, 2133001, -1);
            } else {
                seek(bot, npc.getX(), npc.getY(), 100, 100, point -> true);
            }
            return;
        }
        final PortalInfo door = EllinMazeStage.nextCrewDoor(bot).orElse(null);
        if (door != null && !CrewActions.portal(bot, door.getPortalName())) {
            seek(bot, door.getX(), door.getY(), 34, 63, point -> true);
        }
    }

    private void capture(Field field, List<User> idle, long now) {
        if (EllinCaptureStage.bankedCaptures(leader) + leader.getInventoryManager().getItemCount(EllinCaptureStage.CAPTURED_MARBLE) >= 20) return;
        final var bot = idle.stream().filter(user -> CrewActions.position(user, EllinCaptureStage.PURIFICATION_MARBLE) != 0).findFirst().orElse(null);
        if (bot == null) {
            var npc = field.getNpcPool().getByTemplateId(2133001).orElse(null);
            if (npc == null) return;
            for (User candidate : idle) {
                if (now < lastIssue.getOrDefault(candidate.getCharacterId(), 0L)
                        || EllinCaptureStage.receivedMarbles(candidate)) continue;
                if (talk(candidate, 2133001, 0)) lastIssue.put(candidate.getCharacterId(), now + 4000);
                else go(candidate, npc.getX(), npc.getY());
            }
            return;
        }
        final int slot = CrewActions.position(bot, EllinCaptureStage.PURIFICATION_MARBLE);
        var targets = new ArrayList<Mob>();
        field.getMobPool().forEach(mob -> {
            if (mob.getTemplateId() == EllinCaptureStage.SPRIGHT && mob.getHp() > 0) targets.add(mob);
        });
        for (Mob target : targets.stream().sorted(Comparator
                .<Mob>comparingInt(mob -> EllinCaptureStage.weakEnough(mob.getHp(), mob.getMaxHp()) ? 0 : 1)
                .thenComparingInt(mob -> distance(bot, mob.getX(), mob.getY()))).toList()) {
            if (EllinCaptureStage.weakEnough(target.getHp(), target.getMaxHp())) {
                if (EllinCaptureStage.useMarble(bot, slot, target.getId())) {
                    if (EllinCaptureStage.bankRealCapture(bot, leader)) {
                        int count = EllinCaptureStage.bankedCaptures(leader);
                        if (count + leader.getInventoryManager().getItemCount(EllinCaptureStage.CAPTURED_MARBLE) >= 20) {
                            CrewActions.progress(leader, "Twenty Sprights are captured. Speak to Ellin to turn in the marbles.");
                        }
                    }
                    return;
                }
            } else if (weaken(bot, target)) {
                nextAction = now + 1000;
                return;
            }
            if (go(bot, target.getX(), target.getY())) return;
        }
    }

    private void stoneBox(Field field, List<User> squad, List<User> idle) {
        final int stone = EllinCaptureStage.MAGIC_STONE;
        if (CrewActions.position(leader, stone) > 0) return;
        if (handoffDropId != 0) {
            if (field.getDropPool().getById(handoffDropId).isPresent()) return;
            handoffDropId = 0;
        }
        final var holder = squad.stream().filter(bot -> CrewActions.position(bot, stone) != 0).findFirst().orElse(null);
        if (holder != null) {
            if (!idle.contains(holder)) return;
            if (distance(holder, leader.getX(), leader.getY()) > 60) {
                go(holder, leader.getX(), leader.getY());
            } else if (CrewActions.drop(holder, stone, 1)) {
                handoffDropId = field.getDropPool().getBy(drop -> drop.getSource() == holder
                        && drop.getItem() != null && drop.getItem().getItemId() == stone).map(Drop::getId).orElse(0);
                if (!handoffReported) {
                    CrewActions.progress(leader, "Pick up the Purple Stone beside you and speak to the Sprite.");
                    handoffReported = true;
                }
            }
            return;
        }
        final var bot = idle.getFirst();
        if (collect(bot, stone)) return;
        final var box = field.getReactorPool().getByTemplateId(EllinCaptureStage.STONE_BOX).orElse(null);
        if (box != null && !box.isLastState() && !CrewActions.hitBox(bot, box)) {
            seek(bot, box.getX(), box.getY(), 75, 65, point -> true);
        }
    }

    private boolean talk(User bot, int npc, int menu) {
        requestedDialogue.put(bot.getCharacterId(), menu);
        if (CrewActions.talk(bot, npc)) return true;
        requestedDialogue.remove(bot.getCharacterId());
        return false;
    }

    private static boolean weaken(User user, Mob target) {
        if (role(user) == KpqCrewPreparation.Role.ARCHER) return CrewActions.attack(user, target, role(user));
        if (Math.abs(user.getX() - target.getX()) > 90 || Math.abs(user.getY() - target.getY()) > 60
                || user.getSecondaryStat().hasOption(kinoko.world.user.stat.CharacterTemporaryStat.Stun)) return false;
        final var attack = new Attack(OutHeader.UserMeleeAttack);
        attack.attackSpeed = 6;
        attack.mask = 0x11;
        attack.actionAndDir = (short) ((role(user) == KpqCrewPreparation.Role.PIRATE
                ? ActionType.STRAIGHT.getValue() : ActionType.SWINGT1.getValue()) | (target.getX() < user.getX() ? 0x8000 : 0));
        attack.userX = (short) user.getX();
        attack.userY = (short) user.getY();
        final var hit = new AttackInfo();
        hit.mob = target;
        hit.mobId = target.getId();
        hit.hitX = (short) target.getX();
        hit.hitY = (short) target.getY();
        hit.delay = 100;
        attack.getAttackInfo().add(hit);
        AttackHandler.handleAutomatedAttack(user, attack);
        return true;
    }

    private static KpqCrewPreparation.Role role(User user) {
        return switch (user.getJob()) {
            case 300, 310 -> KpqCrewPreparation.Role.ARCHER;
            case 500, 510 -> KpqCrewPreparation.Role.PIRATE;
            default -> KpqCrewPreparation.Role.SWORD;
        };
    }

    private static boolean collect(User bot, int itemId) {
        var drops = new ArrayList<Drop>();
        bot.getField().getDropPool().forEach(drop -> {
            if (drop.getItem() != null && drop.getItem().getItemId() == itemId && drop.canPickUp(bot)) drops.add(drop);
        });
        for (Drop drop : drops.stream().sorted(Comparator.comparingInt(d -> distance(bot, d.getX(), d.getY()))).toList()) {
            if (CrewActions.pickUp(bot, drop) || seek(bot, drop.getX(), drop.getY(), 30, 35, point -> true)) return true;
        }
        return false;
    }

    private static boolean go(User bot, int x, int y) {
        final var graph = KpqRun.navigation(bot);
        return graph.groundNode(x, y).isPresent() && step(bot, graph, graph.groundNode(x, y).orElseThrow());
    }

    private static boolean seek(User bot, int x, int y, int rx, int ry, Predicate<CrewNavigation.Point> allowed) {
        final var graph = KpqRun.navigation(bot);
        final var points = graph.points();
        final var candidates = IntStream.range(0, points.size()).boxed()
                .filter(i -> Math.abs(points.get(i).x() - x) <= rx && Math.abs(points.get(i).y() - y) <= ry
                        && allowed.test(points.get(i)))
                .sorted(Comparator.comparingInt(i -> Math.abs(points.get(i).x() - x) + Math.abs(points.get(i).y() - y)))
                .limit(16).toList();
        for (int node : candidates) if (step(bot, graph, node)) return true;
        return false;
    }

    private static boolean step(User bot, CrewNavigation graph, int node) {
        var point = graph.points().get(node);
        if (bot.getX() == point.x() && bot.getY() == point.y()) return false;
        var movement = CrewMotion.moveTo(bot, graph, node);
        return !movement.isDone() || (!movement.isCompletedExceptionally() && movement.getNow(false));
    }

    private static int distance(User user, int x, int y) {
        return Math.abs(user.getX() - x) + 2 * Math.abs(user.getY() - y);
    }
}
