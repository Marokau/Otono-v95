package kinoko.bot;

import kinoko.packet.world.MessagePacket;
import kinoko.packet.field.FieldEffectPacket;
import kinoko.world.field.mob.Mob;
import kinoko.script.party.KerningPQ;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.field.Field;
import kinoko.world.user.User;
import java.util.Locale;

public final class KpqBossLab {
    private static final String MODE = "kpq_boss_lab_mode";
    private static final String QUIET = "kpq_boss_lab_quiet";

    public static String botPlayback(Field field) {
        return mode(field).equals("nativeoffer")
                && field.getFieldStorage() instanceof InstanceFieldStorage storage
                ? storage.getInstance().getVariable(QUIET).orElse("visible") : "visible";
    }

    private static final String CREW_HOLD = "kpq_boss_lab_crew_hold";

    static boolean crewOnHold(Field field) {
        return mode(field).equals("nativeoffer")
                && field.getFieldStorage() instanceof InstanceFieldStorage storage
                && storage.getInstance().getVariable(CREW_HOLD).orElse("").equals("1");
    }

    private static final int KING_SLIME = 9300003;

    private static final long ACK_WINDOW_NANOS = java.time.Duration.ofSeconds(8).toNanos();
    private static final java.util.Map<Mob, AckProbe> ACK_PROBES = new java.util.WeakHashMap<>();

    static final class AckProbe {
        final boolean repeats;

        AckProbe() { this(false); }
        AckProbe(boolean repeats) { this.repeats = repeats; }

        private long windowNanos() {
            return repeats ? java.time.Duration.ofSeconds(12).toNanos() : ACK_WINDOW_NANOS;
        }
        private boolean started;
        private boolean finished;
        private long end;

        // 1: start, 2: active, 3: end, 0: no override.
        int step(long now, boolean quake) {
            if (finished) return 0;
            if (!started) {
                if (!quake) return 0;
                started = true;
                end = now + windowNanos();
                return 1;
            }
            if (now - end < 0) return 2;
            if (repeats) {
                started = false;
                return quake ? step(now, true) : 3;
            }
            finished = true;
            return 3;
        }
    }

    public static boolean probeAttackAck(Mob mob, User observer, boolean quake,
                                         boolean normalAck, boolean skillOffered) {
        if (mob.getTemplateId() != KING_SLIME || observer.isAutomated() ||
                mob.getController() != observer || !mode(mob.getField()).equals("nativeoffer")) return normalAck;
        synchronized (ACK_PROBES) {
            final var probe = ACK_PROBES.get(mob);
            if (probe == null) return normalAck;
            final int step = probe.step(System.nanoTime(), quake);
            if (step == 1) mob.traceKingSlime("lab-ack-off-start:duration-ms=" + (probe.repeats ? 12000 : 8000));
            if (step == 3) {
                if (!probe.repeats) ACK_PROBES.remove(mob);
                mob.traceKingSlime("lab-ack-off-end");
            }
            if (step != 1 && step != 2) return normalAck;
            if (step == 1 || quake || skillOffered) {
                mob.traceKingSlime("lab-ack-probe:quake=" + quake + ":normal=" + normalAck
                        + ":sent=" + skillOffered + ":skill-offered=" + skillOffered);
            }
            // Preserve any normal skill offer, including summon. Do not cancel the cast or change movement.
            return skillOffered;
        }
    }

    private KpqBossLab() {}

    public static String mode(Field field) {
        return field.getFieldId() == KerningPQ.STAGE_5 &&
                field.getFieldStorage() instanceof InstanceFieldStorage storage
                ? storage.getInstance().getVariable(MODE).orElse("") : "";
    }

    public static void showHp(Mob boss) {
        if (boss.getTemplateId() != KING_SLIME || mode(boss.getField()).isEmpty()) return;
        // Match the v95 single-phase Alishar gauge: red fill, charcoal background.
        // The installed UI.wz maps King Slime's icon to the same pixels as Mano.
        boss.getField().broadcastPacket(FieldEffectPacket.mobHpTag(KING_SLIME,
                boss.getHp(), boss.getMaxHp(), 1, 5));
    }


    public static boolean usesNativeController(String mode) {
        return mode.equals("native") || mode.equals("nativecrew") || mode.equals("nativeoffer");
    }

    public static void command(User leader, String operation) {
        if (leader.isAutomated() || !"RaidFixture".equalsIgnoreCase(leader.getCharacterName())) return;
        final var field = leader.getField();
        if (!(field.getFieldStorage() instanceof InstanceFieldStorage storage)
                || !storage.getInstance().getVariable("kpq").orElse("").equals("1")
                || !leader.isPartyBoss() || leader.hasDialog()) {
            leader.write(MessagePacket.system("Enter bot KPQ as leader and close any dialogue first."));
            return;
        }
        final var instance = storage.getInstance();
        final var members = instance.getUsers().stream()
                .filter(member -> member.getPartyId() == leader.getPartyId()).toList();
        if (!members.contains(leader) || members.size() < 3
                || members.stream().anyMatch(member -> member != leader && !member.isAutomated())) {
            leader.write(MessagePacket.system("Use a private KPQ crew with only you and your bots."));
            return;
        }
        final var op = operation.toLowerCase(Locale.ROOT);
        if (op.equals("ackprobe") || op.equals("cooldown")) {
            final boolean cooldown = op.equals("cooldown");
            final var boss = field.getMobPool().getByTemplateId(KING_SLIME);
            if (!mode(field).equals("nativeoffer") || boss.isEmpty() || boss.get().getController() != leader) {
                leader.write(MessagePacket.system("Start nativeoffer and let the boss move before arming the test."));
                return;
            }
            synchronized (ACK_PROBES) {
                if (ACK_PROBES.containsKey(boss.get())) {
                    leader.write(MessagePacket.system("The attack permission test is already armed or running."));
                    return;
                }
                ACK_PROBES.put(boss.get(), new AckProbe(cooldown));
            }
            if (cooldown) instance.setVariable(QUIET, "split");
            boss.get().traceKingSlime(cooldown ? "lab-cooldown-armed:duration-ms=12000:playback=split" : "lab-ack-probe-armed");
            leader.write(MessagePacket.system(cooldown ? "King Slime lab: 12-second Earthquake cooldown and split bot visuals."
                    : "Attack permission test armed for eight seconds after the next Earthquake."));
            return;
        }
        if (op.equals("quiet") || op.equals("visible") || op.equals("swing") || op.equals("split")) {
            if (!mode(field).equals("nativeoffer")) {
                leader.write(MessagePacket.system("Start a nativeoffer King Slime lab first."));
                return;
            }
            final var boss = field.getMobPool().getByTemplateId(KING_SLIME);
            if (boss.isEmpty() || boss.get().getController() != leader) {
                leader.write(MessagePacket.system("The lab leader must be the current boss controller."));
                return;
            }
            instance.setVariable(QUIET, op);
            boss.get().traceKingSlime("lab-crew-" + op + ":observer=" + leader.getX() + "," + leader.getY()
                    + ":boss=" + boss.get().getX() + "," + boss.get().getY());
            leader.write(MessagePacket.system(switch (op) {
                case "quiet" -> "Bot hit playback hidden on your client; damage unchanged.";
                case "swing" -> "Bot swings only on your client; real damage unchanged.";
                case "split" -> "Bot swings and separate damage numbers on your client.";
                default -> "Normal bot hit playback restored.";
            }));
            return;
        }
        if (op.equals("hold") || op.equals("resume")) {
            if (!mode(field).equals("nativeoffer")) {
                leader.write(MessagePacket.system("Start a nativeoffer King Slime lab first."));
                return;
            }
            final var boss = field.getMobPool().getByTemplateId(KING_SLIME);
            if (boss.isEmpty()) return;
            final boolean hold = op.equals("hold");
            instance.setVariable(CREW_HOLD, hold ? "1" : "0");
            boss.get().traceKingSlime("lab-crew-" + op + ":observer=" + leader.getX() + "," + leader.getY()
                    + ":boss=" + boss.get().getX() + "," + boss.get().getY());
            leader.write(MessagePacket.system(hold ? "Crew attacks paused." : "Crew attacks resumed."));
            return;
        }
        if (op.equals("stop") && !mode(field).isEmpty()) {
            final var exit = instance.getChannelServerNode().getFieldById(KerningPQ.EXIT).orElseThrow();
            final var portal = exit.getRandomStartPoint().orElseThrow();
            instance.setVariable("failed", "1");
            for (var member : members) member.warp(exit, portal, false, false);
            instance.getChannelServerNode().removeInstance(instance);
            return;
        }
        if (!op.equals("motion") && !op.equals("hits") && !op.equals("fight") && !usesNativeController(op)) {
            leader.write(MessagePacket.system("Use @kpqbosslab motion, hits, fight, native, nativecrew, nativeoffer, hold, resume, quiet, swing, split, visible, ackprobe, cooldown, or stop."));
            return;
        }
        final boolean starting = instance.getVariable(MODE).isEmpty();
        if ((starting && (field.getFieldId() != KerningPQ.STAGE_1
                || members.stream().anyMatch(member -> member.getField() != field || member.getHp() <= 0)))
                || (!starting && field.getFieldId() != KerningPQ.STAGE_5)) {
            leader.write(MessagePacket.system("Start the lab with the full crew in KPQ Stage One."));
            return;
        }
        final var target = storage.getFieldById(KerningPQ.STAGE_5).orElseThrow();
        if (starting) target.keepInitialMobsOnly();
        final var boss = target.getMobPool().getByTemplateId(KING_SLIME);
        final var spawn = target.getPortalByName("st00");
        if (boss.isEmpty() || spawn.isEmpty()) {
            leader.write(MessagePacket.system("The test boss is not available in this instance."));
            return;
        }
        instance.setVariable(MODE, op);
        if (starting) {
            for (var member : members) member.warp(target, spawn.get(), false, false);
        }
        if (usesNativeController(op) && !starting) target.getUserPool().setController(boss.get(), leader);
        boss.get().traceKingSlime("lab-" + op);
        showHp(boss.get());
        leader.write(MessagePacket.system(switch (op) {
            case "native" -> "King Slime lab: native client movement. Do not attack; let him hop for 20 seconds.";
            case "nativeoffer" -> "King Slime lab: native movement, crew attacks, and a server combat offer. Watch without attacking.";
            case "nativecrew" -> "King Slime lab: native client movement and crew attacks. Watch without attacking.";
            case "motion" -> "King Slime lab: motion only. Watch him move. Do not attack.";
            case "hits" -> "King Slime lab: bots hit while movement is paused. Watch the hit reaction.";
            default -> "King Slime lab: movement and combat together. Watch the hits and his next step.";
        }));
    }
}
