package kinoko.provider.quest;

import kinoko.world.user.User;

import java.util.Map;

/** WZ story prerequisites and packet NPC identity checks for the Dual Blade branch only. */
public final class DualBladeQuestGate {
    private static final int SENDER = 1057006, RYDEN = 1057001, DARK_LORD = 1052001, NELLA = 1052103,
            JM = 1052002, PICKALL = 9000008, EELS = 1002102, SHIBA = 1057000, YUN = 1057002,
            SYL = 1056000, SURI = 1057003, MANJI = 1022002, AREC = 2020011;

    private record Gate(int startNpc, int endNpc, boolean autoStart, int prerequisite, boolean prerequisiteActive) { }

    private static Map.Entry<Integer, Gate> gate(int id, int start, int end, boolean auto, int prerequisite) {
        return Map.entry(id, new Gate(start, end, auto, prerequisite, false));
    }

    private static Map.Entry<Integer, Gate> active(int id, int start, int end, int prerequisite) {
        return Map.entry(id, new Gate(start, end, false, prerequisite, true));
    }

    private static final Map<Integer, Gate> GATES = Map.ofEntries(
            gate(2350, SENDER, SENDER, true, 0),
            gate(2351, SENDER, RYDEN, true, 2350),
            gate(2352, RYDEN, RYDEN, true, 2351),
            active(2353, DARK_LORD, DARK_LORD, 2352),
            gate(2377, DARK_LORD, DARK_LORD, false, 2353),
            gate(2354, RYDEN, NELLA, true, 2352),
            gate(2381, NELLA, JM, false, 2354),
            gate(2382, JM, PICKALL, false, 2381),
            gate(2383, PICKALL, RYDEN, false, 2382),
            gate(2355, RYDEN, RYDEN, true, 2383),
            active(2356, EELS, RYDEN, 2355),
            gate(2357, RYDEN, EELS, false, 2356),
            gate(2384, RYDEN, RYDEN, false, 2355),
            gate(2385, RYDEN, RYDEN, false, 2384),
            gate(2386, RYDEN, RYDEN, false, 2385),
            gate(2358, RYDEN, RYDEN, true, 2386),
            gate(2359, RYDEN, RYDEN, true, 2358),
            gate(2378, RYDEN, RYDEN, true, 2359),
            gate(2379, RYDEN, RYDEN, true, 2378),
            gate(2380, RYDEN, RYDEN, true, 2379),
            gate(2360, RYDEN, SHIBA, true, 2380),
            gate(2361, SHIBA, YUN, false, 2360),
            gate(2362, YUN, SYL, false, 2361),
            gate(2363, SYL, SYL, true, 2362),
            gate(2364, SYL, SURI, false, 2363),
            gate(2365, SURI, SURI, false, 2364),
            gate(2366, SURI, SURI, false, 2365),
            gate(2367, SHIBA, SYL, true, 2363),
            active(2368, PICKALL, MANJI, 2367),
            gate(2369, SYL, SYL, true, 2367),
            gate(2370, SURI, SURI, false, 2369),
            gate(2371, YUN, YUN, false, 2369),
            gate(2372, SYL, AREC, true, 2369),
            gate(2373, AREC, AREC, false, 2372),
            gate(2374, AREC, SYL, false, 2373));

    private DualBladeQuestGate() { }

    public static boolean canStart(User user, int id) {
        final Gate gate = GATES.get(id);
        if (gate == null) return true;
        final var qm = user.getQuestManager();
        return user.getCharacterStat().getSubJob() == 1 && !qm.hasQuestCompleted(id) &&
                (gate.prerequisite() == 0 || (gate.prerequisiteActive()
                        ? qm.hasQuestStarted(gate.prerequisite()) : qm.hasQuestCompleted(gate.prerequisite())));
    }

    public static boolean canComplete(User user, int id) {
        if (!GATES.containsKey(id)) return true;
        if (!canStart(user, id)) return false;
        final var qm = user.getQuestManager();
        return switch (id) {
            case 2352 -> qm.hasQuestCompleted(2353) && qm.hasQuestCompleted(2377);
            case 2355 -> qm.hasQuestCompleted(2356) && qm.hasQuestCompleted(2357);
            case 2367 -> qm.hasQuestCompleted(2368);
            default -> true;
        };
    }

    public static boolean requiresCompletionScript(int id) {
        return id == 2363 || id == 2369 || id == 2374;
    }

    public static boolean allowsNpc(User user, int id, int suppliedNpc, boolean start) {
        final Gate gate = GATES.get(id);
        if (gate == null) return true;
        final int expected = start ? gate.startNpc() : gate.endNpc();
        // The native lightbulb may pass zero for remote openings and the sender's remote seal completion.
        if ((start && gate.autoStart()) || id == 2350) return suppliedNpc == 0 || suppliedNpc == expected;
        return suppliedNpc == expected && nearNpc(user, expected);
    }

    public static int questSpeaker(int id, int suppliedNpc, boolean start) {
        final Gate gate = GATES.get(id);
        return suppliedNpc != 0 || gate == null ? suppliedNpc : (start ? gate.startNpc() : gate.endNpc());
    }

    public static boolean nearNpc(User user, int npcId) {
        return user.getField().getNpcPool().getByTemplateId(npcId)
                .filter(npc -> Math.abs(npc.getX() - user.getX()) <= 200 &&
                        Math.abs(npc.getY() - user.getY()) <= 200).isPresent();
    }
}

