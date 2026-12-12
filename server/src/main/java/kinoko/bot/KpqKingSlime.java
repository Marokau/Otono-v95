package kinoko.bot;

import kinoko.packet.field.FieldEffectPacket;
import kinoko.script.party.KerningPQ;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.field.Field;
import kinoko.world.field.mob.Mob;
import kinoko.world.user.User;

import java.time.Duration;
import java.util.WeakHashMap;

public final class KpqKingSlime {
    public static final int TEMPLATE = 9300003;
    private static final long COOLDOWN = Duration.ofSeconds(12).toNanos();
    private static final WeakHashMap<Mob, Pacing> FIGHTS = new WeakHashMap<>();

    private KpqKingSlime() {}

    public static boolean usesNativeCrew(Field field) {
        return field.getFieldId() == KerningPQ.STAGE_5
                && field.getFieldStorage() instanceof InstanceFieldStorage storage
                && storage.getInstance().getVariable("kpq").orElse("").equals("1")
                && storage.getInstance().getVariable("kpq_crew_stage_tips").orElse("").equals("1")
                && KpqBossLab.mode(field).isEmpty()
                && storage.getInstance().getUsers().stream()
                    .anyMatch(user -> !user.isAutomated() && user.getField() == field);
    }

    public static boolean usesNativeCrew(Mob mob) {
        return mob.getTemplateId() == TEMPLATE && usesNativeCrew(mob.getField());
    }

    public static void showHp(Mob mob) {
        mob.getField().broadcastPacket(FieldEffectPacket.mobHpTag(TEMPLATE, mob.getHp(), mob.getMaxHp(), 1, 5));
    }

    public static boolean attackAck(Mob mob, User user, boolean quake, boolean normalAck, boolean skillOffered) {
        if (user.isAutomated() || mob.getController() != user || !usesNativeCrew(mob)) return normalAck;
        synchronized (FIGHTS) {
            final var pacing = FIGHTS.computeIfAbsent(mob, key -> new Pacing());
            return pacing.acknowledge(System.nanoTime(), quake, normalAck, skillOffered);
        }
    }

    static final class Pacing {
        private boolean cast;
        private long readyAt;

        boolean acknowledge(long now, boolean quake, boolean normalAck, boolean skillOffered) {
            if (quake) {
                cast = true;
                readyAt = now + COOLDOWN;
            }
            // Keep native skill offers, including slime summons, available during the attack cooldown.
            return cast && now - readyAt < 0 ? skillOffered : normalAck;
        }
    }
}