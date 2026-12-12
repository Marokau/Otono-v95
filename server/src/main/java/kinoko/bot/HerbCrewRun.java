package kinoko.bot;

import kinoko.server.packet.OutPacket;
import kinoko.script.party.HerbTownPQ;
import kinoko.world.GameConstants;
import kinoko.world.field.Field;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.mob.Mob;
import kinoko.world.field.reactor.Reactor;
import kinoko.world.job.explorer.Bowman;
import kinoko.world.job.explorer.Magician;
import kinoko.world.job.explorer.Pirate;
import kinoko.world.job.explorer.Thief;
import kinoko.world.job.explorer.Warrior;
import kinoko.world.skill.SkillConstants;
import kinoko.world.user.User;
import kinoko.world.user.stat.CharacterTemporaryStat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.IntStream;

/** Lord Pirate's headless crew: all counted items come from normal drops. */
final class HerbCrewRun {
    record Member(User user, KpqCrewPreparation.Role role) {}

    private static final class Actor {
        final Member member;
        final CrewClawCombat claw;
        final CrewSupport support;
        long readyAt;
        long healAt;
        Actor(Member member) {
            this.member = member;
            this.support = new CrewSupport(member.user());
            this.claw = member.role() == KpqCrewPreparation.Role.THIEF ? new CrewClawCombat(member.user()) : null;
        }
    }

    private final User leader;
    private final List<Actor> actors;
    private final CrewEncounters encounters = new CrewEncounters();
    private Field current;
    private boolean introductionSent;
    private String lastProgress;
    private int announcedWave;
    private long nextKeyDrop;

    HerbCrewRun(User leader, List<Member> members) {
        this.leader = leader;
        this.actors = members.stream().map(Actor::new).toList();
    }

    static int[] attackOrder(KpqCrewPreparation.Role role, boolean single, boolean charged) {
        return switch (role) {
            case SWORD -> new int[]{Warrior.BRANDISH, Warrior.GROUND_SMASH_HERO};
            case ARCHER -> single
                    ? new int[]{Bowman.STRAFE_BM, Bowman.ARROW_BOMB}
                    : new int[]{Bowman.ARROW_RAIN, Bowman.ARROW_BOMB, Bowman.STRAFE_BM};
            case MAGE -> new int[]{Magician.ICE_STRIKE, Magician.THUNDER_BOLT};
            case PIRATE -> charged ? new int[]{Pirate.ENERGY_BLAST, Pirate.CORKSCREW_BLOW}
                    : new int[]{Pirate.CORKSCREW_BLOW};
            case THIEF -> new int[0]; // Dedicated claw combat handles targets and star costs.
        };
    }

    static CrewSupport.Decision castSupport(CrewSupport support, long now) {
        // Preserve the encounter-specific Combo and Shadow Partner gates below.
        return support.tick(now, Instant.now(), skill -> switch (skill) {
            case Warrior.RAGE, Warrior.WEAPON_BOOSTER_HERO, Bowman.BOW_BOOSTER,
                 Magician.MEDITATION_IL, Magician.SPELL_BOOSTER_IL,
                 Thief.HASTE_NL, Thief.CLAW_BOOSTER, Pirate.KNUCKLE_BOOSTER -> true;
            default -> false;
        });
    }

    static OutPacket crewChat(User speaker, String message) {
        return CrewActions.partyChatPacket(speaker, message);
    }

    static String stageIntro(int id) {
        return switch (id) {
            case HerbTownPQ.APPROACH -> "PPQ: Jar Room: We'll fight the roots and jars. Help clear them, then take the right-hand portal when CLEAR appears.";
            case HerbTownPQ.HEAD -> "PPQ: Ship's Head: Call wave 1 at Guon. We'll fight and collect marks. Turn in 20 with Guon, then call the next wave.";
            case HerbTownPQ.DECK_ONE -> "PPQ: Deck I: We'll break the barrels and defeat the pirates. Help clear the deck, then take the right-hand portal.";
            case HerbTownPQ.DECK_TWO -> "PPQ: Deck II: We'll clear this deck's barrels and pirates too. Use the right-hand portal when it's clear.";
            case HerbTownPQ.KEYS -> "PPQ: Key Room: We'll collect Old Metal Keys and drop one at each door. Take the right-hand portal after all four seal.";
            case HerbTownPQ.BOSS -> "PPQ: Captain's Room: Help us defeat Lord Pirate, then talk to Wu Yang.";
            case HerbTownPQ.REWARD -> "PPQ: Rewards: Talk to Wu Yang here to claim your EXP and return to the lobby.";
            default -> null;
        };
    }

    void update() {
        final var field = leader.getField();
        if (field == null || !HerbTownPQ.isCrewField(leader)) return;
        final int id = field.getFieldId();
        if (current != field) {
            current = field;
            introductionSent = false;
            lastProgress = null;
            announcedWave = 0;
            nextKeyDrop = 0;
        }
        if (id == HerbTownPQ.LOBBY) {
            final long now = System.currentTimeMillis();
            for (var actor : actors) {
                if (CrewSupport.inLobby(leader, actor.member.user(), HerbTownPQ.LOBBY)) {
                    castSupport(actor.support, now);
                }
            }
            return;
        }
        if (stageIntro(id) == null) return;
        final long now = System.currentTimeMillis();
        final var squad = actors.stream().map(actor -> actor.member.user())
                .filter(bot -> bot.getField() == field && bot.getPartyId() == leader.getPartyId()
                        && bot.getHp() > 0 && bot.getClient().getUser() == bot
                        && bot.getClient().getChannel().isActive()).toList();
        if (!squad.isEmpty()) {
            var guide = squad.getFirst();
            var progress = HerbTownPQ.crewStageProgress(leader);
            if (!introductionSent) {
                introductionSent = true;
                if (progress == null) leader.write(crewChat(guide, stageIntro(id)));
            }
            if (progress != null && !progress.equals(lastProgress)) {
                lastProgress = progress;
                leader.write(crewChat(guide, progress));
            }
        }
        if (id == HerbTownPQ.REWARD) return;
        encounters.tick(field, squad, now);
        // A walking/stunned companion can still submit a normal item-use request.
        for (Actor actor : actors) {
            final User bot = actor.member.user();
            if (squad.contains(bot) && !bot.hasDialog() && now >= actor.healAt
                    && (bot.getHp() < bot.getMaxHp() * 0.70 || bot.getMp() < bot.getMaxMp() * 0.20)
                    && CrewActions.potion(bot)) {
                actor.healAt = now + 1000;
                actor.readyAt = Math.max(actor.readyAt, now + 350);
            }
        }

        final int mark = id == HerbTownPQ.HEAD ? HerbTownPQ.activeMark(leader) : 0;
        if (mark > 0 && HerbTownPQ.crewMarks(leader) + leader.getInventoryManager().getItemCount(mark) >= 20) {
            if (mark != announcedWave) {
                announcedWave = mark;
                if (squad.isEmpty()) {
                    CrewActions.progressNotice(leader, "Herb Town PQ: Twenty marks are ready. Talk to Guon to turn them in.");
                } else {
                    leader.write(crewChat(squad.getFirst(), "PPQ: Ship's Head: We have twenty marks. Talk to Guon to turn them in."));
                }
            }
            return;
        }

        final var mobs = new ArrayList<Mob>();
        field.getMobPool().forEach(mob -> {
            if (mob.getHp() > 0 && legitimateTarget(id, mob.getTemplateId())) mobs.add(mob);
        });
        for (Actor actor : actors) {
            final User bot = actor.member.user();
            if (!squad.contains(bot) || bot.hasDialog() || now < actor.readyAt || CrewMotion.isMoving(bot)
                    || bot.getSecondaryStat().hasOption(CharacterTemporaryStat.Stun)) continue;

            if (castSupport(actor.support, now).cast()) {
                actor.readyAt = now + 900;
                continue;
            }
            final boolean scout = !squad.isEmpty() && bot == squad.getFirst();
            if (mark > 0) {
                if (CrewActions.position(bot, mark) > 0 && HerbTownPQ.bankOneMark(bot, leader)) {
                    actor.readyAt = now + 500;
                    continue;
                }
                if (scout && collect(bot, mark)) continue;
            }
            if (id == HerbTownPQ.KEYS && scout && !HerbTownPQ.keysCleared(field)) {
                if (CrewActions.position(bot, HerbTownPQ.OLD_KEY) > 0) {
                    if (now >= nextKeyDrop && placeKey(bot)) {
                        nextKeyDrop = now + (GameConstants.REACTOR_DROP_DELAY + 1L) * 1000L;
                    }
                    continue;
                }
                if (collect(bot, HerbTownPQ.OLD_KEY)) continue;
            }
            if ((id == HerbTownPQ.DECK_ONE || id == HerbTownPQ.DECK_TWO) && scout && mobs.isEmpty()
                    && openOneBarrel(bot)) {
                actor.readyAt = now + 650;
                continue;
            }
            for (Mob mob : mobs.stream().sorted(Comparator.<Mob>comparingInt(target -> distance(bot, target.getX(), target.getY()))
                    .thenComparingInt(Mob::getId)).toList()) {
                if (field.getMobPool().getById(mob.getId()).orElse(null) != mob || mob.getHp() <= 0) continue;
                final var role = actor.member.role();
                if (role == KpqCrewPreparation.Role.SWORD && bot.getSkillLevel(Warrior.COMBO_ATTACK) > 0
                        && !bot.getSecondaryStat().hasOption(CharacterTemporaryStat.ComboCounter)
                        && CrewActions.skillReach(bot, mob, role, Warrior.BRANDISH, bot.getX(), bot.getY())
                        && CrewActions.buff(bot, Warrior.COMBO_ATTACK)) {
                    actor.readyAt = now + 650;
                    break;
                }
                boolean charged = bot.getSecondaryStat().getOption(CharacterTemporaryStat.EnergyCharged).nOption
                        >= SkillConstants.ENERGY_CHARGE_MAX;
                var choices = attackOrder(role, id == HerbTownPQ.BOSS || mobs.size() == 1, charged);
                boolean attacked = actor.claw != null
                        ? actor.claw.tick(now, mob, mobs, true) != CrewClawCombat.Result.IDLE
                        : IntStream.of(choices).anyMatch(skill -> bot.getSkillLevel(skill) > 0
                                && CrewActions.skillAttack(bot, mob, role, skill,
                                        target -> legitimateTarget(id, target.getTemplateId())));
                if (attacked) {
                    actor.readyAt = now + 950;
                    break;
                }
                if (seek(bot, mob.getX(), mob.getY(), 240, 85,
                        point -> point.motion() == CrewNavigation.Motion.WALK
                                && (actor.claw != null
                                    ? CrewClawCombat.inFiringRange(point.x(), point.y(), mob)
                                    : IntStream.of(choices).anyMatch(skill -> bot.getSkillLevel(skill) > 0
                                        && CrewActions.skillReach(bot, mob, role, skill, point.x(), point.y()))))) break;
                if (seek(bot, mob.getX(), mob.getY(), 80, 60, point -> true)) break;
            }
        }
    }

    private static boolean openOneBarrel(User bot) {
        var barrels = new ArrayList<Reactor>();
        bot.getField().getReactorPool().forEach(barrel -> {
            if (barrel.getTemplateId() == HerbTownPQ.DECK_BARREL && !barrel.isLastState()) barrels.add(barrel);
        });
        for (var barrel : barrels.stream().sorted(Comparator.comparingInt(r -> distance(bot, r.getX(), r.getY()))).toList()) {
            if (CrewActions.hitBox(bot, barrel) || seek(bot, barrel.getX(), barrel.getY(), 75, 65, point -> true)) return true;
        }
        return false;
    }

    private static boolean placeKey(User bot) {
        final Field field = bot.getField();
        for (var door : HerbTownPQ.keyDoors(field).stream().filter(reactor -> !reactor.isLastState())
                .sorted(Comparator.comparingInt(reactor -> distance(bot, reactor.getX(), reactor.getY()))).toList()) {
            final var now = Instant.now();
            if (field.getDropPool().getBy(drop -> HerbTownPQ.awaitingKeyDeposit(door, drop, now)).isPresent()) continue;
            if (bot.getFoothold() > 0 && HerbTownPQ.validKeyStand(field, door, bot.getX(), bot.getY())) {
                final var inventory = bot.getInventoryManager();
                final int before = inventory.getItemCount(HerbTownPQ.OLD_KEY);
                CrewActions.drop(bot, HerbTownPQ.OLD_KEY, 1);
                return inventory.getItemCount(HerbTownPQ.OLD_KEY) < before;
            }
            if (seek(bot, door.getX(), door.getY(), 90, 90, point -> point.motion() == CrewNavigation.Motion.WALK
                    && HerbTownPQ.validKeyStand(field, door, point.x(), point.y()))) return false;
        }
        return false;
    }

    private static boolean collect(User bot, int item) {
        var drops = new ArrayList<Drop>();
        final var field = bot.getField();
        final var doors = item == HerbTownPQ.OLD_KEY ? HerbTownPQ.keyDoors(field)
                : List.<Reactor>of();
        final var now = Instant.now();
        field.getDropPool().forEach(drop -> {
            if (drop.getItem() != null && drop.getItem().getItemId() == item && drop.canPickUp(bot)
                    && doors.stream().noneMatch(door -> HerbTownPQ.awaitingKeyDeposit(door, drop, now))) drops.add(drop);
        });
        for (var drop : drops.stream().sorted(Comparator.comparingInt(d -> distance(bot, d.getX(), d.getY()))).toList()) {
            if (CrewActions.pickUp(bot, drop) || seek(bot, drop.getX(), drop.getY(), 30, 35, point -> true)) return true;
        }
        return false;
    }

    static boolean legitimateTarget(int map, int template) {
        return switch (map) {
            case HerbTownPQ.APPROACH -> template >= 9300108 && template <= 9300111;
            case HerbTownPQ.HEAD -> template >= 9300114 && template <= 9300116;
            case HerbTownPQ.DECK_ONE, HerbTownPQ.DECK_TWO -> template >= 9300123 && template <= 9300125;
            case HerbTownPQ.KEYS -> template >= 9300120 && template <= 9300122 || template == 9300126;
            case HerbTownPQ.BOSS -> template == HerbTownPQ.LORD_PIRATE;
            default -> false;
        };
    }

    private static boolean seek(User bot, int x, int y, int rx, int ry, Predicate<CrewNavigation.Point> allowed) {
        var graph = KpqRun.navigation(bot);
        var points = graph.points();
        for (int node : IntStream.range(0, points.size()).boxed()
                .filter(i -> Math.abs(x - points.get(i).x()) <= rx && Math.abs(y - points.get(i).y()) <= ry
                        && allowed.test(points.get(i)))
                .sorted(Comparator.comparingInt(i -> Math.abs(x - points.get(i).x()) + Math.abs(y - points.get(i).y())))
                .limit(14).toList()) {
            var point = points.get(node);
            if (bot.getX() == point.x() && bot.getY() == point.y()) continue;
            var move = CrewMotion.moveTo(bot, graph, node);
            if (!move.isDone() || (!move.isCompletedExceptionally() && move.getNow(false))) return true;
        }
        return false;
    }
    private static int distance(User user, int x, int y) {
        return Math.abs(user.getX() - x) + 2 * Math.abs(user.getY() - y);
    }
}
