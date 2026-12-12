package kinoko.provider.quest;

import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.job.Job;
import kinoko.world.user.User;

/** Eligibility and native NPC checks for Aran's level-30 quest chain only. */
public final class AranSecondJobGate {
    public static final int RIGHTFUL_OWNER = 21200;
    public static final int MIRROR_OF_DESIRE = 21201;
    public static final int ULTIMATE_WEAPON = 21202;
    public static final int MIRROR_INFO = 21203;
    public static final int LILIN = 1201000, MAHA = 1201002, BLACKSMITH = 1203000;
    public static final int RIEN = 140000000, FOREST = 140010200, MIRROR = 140030000;
    public static final int SHOP = 914021000, OUTSIDE = 914021010;
    public static final int SIGN = 4032311, SIGN_COUNT = 30;
    public static final String TRIAL = "aranMirrorTrial";

    private AranSecondJobGate() {}

    public static boolean applies(int questId) {
        return questId >= RIGHTFUL_OWNER && questId <= ULTIMATE_WEAPON;
    }

    public static boolean isFirstJobAtGate(User user) {
        return user.getLevel() >= 30 && user.getJob() == Job.ARAN_1.getJobId();
    }

    public static boolean mayEnterCave(User user) {
        var qm = user.getQuestManager();
        return isFirstJobAtGate(user) && qm.hasQuestCompleted(RIGHTFUL_OWNER) && qm.hasQuestStarted(MIRROR_OF_DESIRE);
    }

    public static boolean isTrial(User user) {
        return user.getField().getFieldStorage() instanceof InstanceFieldStorage storage &&
                storage.getInstance().getVariable(TRIAL).filter("1"::equals).isPresent();
    }

    public static boolean canStart(User user, int id) {
        if (!applies(id)) return true;
        var qm = user.getQuestManager();
        if (!isFirstJobAtGate(user) || qm.hasQuestCompleted(id)) return false;
        return switch (id) {
            case MIRROR_OF_DESIRE -> qm.hasQuestCompleted(RIGHTFUL_OWNER);
            case ULTIMATE_WEAPON -> mayEnterCave(user);
            default -> true;
        };
    }

    public static boolean canComplete(User user, int id) {
        if (!applies(id)) return true;
        var qm = user.getQuestManager();
        if (!canStart(user, id) || !qm.hasQuestStarted(id)) return false;
        return id != MIRROR_OF_DESIRE || qm.hasQuestCompleted(ULTIMATE_WEAPON);
    }

    public static boolean allowsNpc(User user, int id, int supplied, boolean start) {
        if (!applies(id)) return true;
        int expected = id == ULTIMATE_WEAPON ? BLACKSMITH : start ? LILIN : MAHA;
        // WZ marks the first quest as a remote lightbulb start.
        if (start && id == RIGHTFUL_OWNER && supplied == 0) return true;
        int map = id == ULTIMATE_WEAPON ? SHOP : RIEN;
        if (supplied != expected || user.getFieldId() != map || (map == SHOP && !isTrial(user))) {
            return false;
        }
        return user.getField().getNpcPool().getByTemplateId(expected)
                .filter(npc -> Math.abs(npc.getX() - user.getX()) <= 200 &&
                        Math.abs(npc.getY() - user.getY()) <= 200).isPresent();
    }

    public static int questSpeaker(int id, int supplied, boolean start) {
        return start && id == RIGHTFUL_OWNER && supplied == 0 ? LILIN : supplied;
    }

    public static boolean usesOpeningScript(int id) {
        return id == RIGHTFUL_OWNER || id == ULTIMATE_WEAPON;
    }
}