package kinoko.script.quest;

import kinoko.provider.quest.DualBladeQuestGate;
import kinoko.script.common.Script;
import kinoko.script.common.ScriptHandler;
import kinoko.script.common.ScriptManager;
import kinoko.world.field.npc.Npc;

/** Early Dual Blade scripts absent from Kinoko. Custom text is provisional, not a v95 transcript. */
public final class DualBladeEarlyQuest extends ScriptHandler {
    private static final String PLACEHOLDER = "#d[Placeholder dialogue: not yet verified against v95]#k\r\n\r\n";
    private static final int FABRICATION = 2358;
    private static final int RYDEN = 1057001, WALL = 1043002, BAR_PROP = 1043003;
    private static final int KERNING = 103000000, JAZZ_BAR = 103000003, CONSTRUCTION = 103010100,
            SUBWAY_TICKETING = 103020000, GARDEN_ALLEY = 103050000;

    static void rydenCompleteOrEnter(ScriptManager sm) {
        if (!DualBladeQuest.isDualBlade(sm) || sm.getSpeakerId() != RYDEN ||
                sm.getFieldId() != KERNING || !DualBladeQuestGate.nearNpc(sm.getUser(), RYDEN)) return;
        if (canEnterGarden(sm)) {
            if (sm.askYesNo(PLACEHOLDER + "Are you ready to meet Shiba in the Secret Garden?") && canEnterGarden(sm)) {
                sm.warp(GARDEN_ALLEY);
            }
        } else if (sm.hasQuestCompleted(2380) && sm.getLevel() >= 19) {
            sm.sayOk(PLACEHOLDER + "Read the invitation to meet Shiba in the Secret Garden.");
        } else if (sm.hasQuestStarted(FABRICATION)) {
            sm.sayOk(PLACEHOLDER + "Look for marked spots in the construction site, subway ticketing booth, and Jazz Bar.");
        }
    }

    private static boolean canEnterGarden(ScriptManager sm) {
        return DualBladeQuest.isDualBlade(sm) && sm.getLevel() >= 19 && sm.hasQuestCompleted(2380) &&
                (sm.hasQuestStarted(2360) || sm.hasQuestCompleted(2360));
    }

    @Script("Dual_moveGate")
    public static void secretGardenGate(ScriptManager sm) {
        if (sm.getFieldId() != KERNING) return;
        final var portal = sm.getField().getPortalByName("dual00");
        final var user = sm.getUser();
        if (portal.isEmpty() || Math.abs(user.getX() - portal.get().getX()) > 80 ||
                Math.abs(user.getY() - portal.get().getY()) > 80) return;
        if (canEnterGarden(sm)) sm.warp(GARDEN_ALLEY);
        else sm.message("The entrance to the Secret Garden is closed.");
    }

    @Script("dual_wallpaper")
    public static void hangPoster(ScriptManager sm) {
        if (!atSpot(sm, WALL)) return;
        switch (sm.getFieldId()) {
            case CONSTRUCTION -> recordPlacement(sm, 0, '2', "You put up a poster at the construction site.");
            case SUBWAY_TICKETING -> recordPlacement(sm, 1, '1', "You put up a poster in the subway ticketing booth.");
        }
    }

    @Script("dual_blueAlcohol")
    public static void examineJazzBarProp(ScriptManager sm) {
        if (sm.getFieldId() != JAZZ_BAR || !atSpot(sm, BAR_PROP)) return;
        recordPlacement(sm, 2, '1', "You placed the decoy in the Jazz Bar.");
    }

    private static boolean atSpot(ScriptManager sm, int npcId) {
        return sm.getSpeakerId() == npcId && sm.getSource() instanceof Npc npc && npc.getTemplateId() == npcId &&
                DualBladeQuestGate.nearNpc(sm.getUser(), npcId);
    }

    private static void recordPlacement(ScriptManager sm, int offset, char value, String text) {
        if (!DualBladeQuest.isDualBlade(sm) || !sm.hasQuestStarted(FABRICATION)) return;
        final String progress = sm.getQRValue(FABRICATION);
        if (progress == null || !progress.matches("[12][01][01]") || progress.charAt(offset) == value) return;
        if (!sm.askYesNo(PLACEHOLDER + "Use this marked spot for Ryden's mission?")) return;
        // An in-progress record starts at 100 and v95 checks 211. Set only the verified spot's digit.
        final String current = sm.getQRValue(FABRICATION);
        if (!sm.hasQuestStarted(FABRICATION) || current == null || !current.matches("[12][01][01]")) return;
        final char[] updated = current.toCharArray();
        updated[offset] = value;
        sm.setQRValue(FABRICATION, new String(updated));
        sm.sayOk(PLACEHOLDER + text + (new String(updated).equals("211") ? " Return to Ryden." : ""));
    }
}

