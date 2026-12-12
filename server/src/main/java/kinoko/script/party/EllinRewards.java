package kinoko.script.party;

import kinoko.packet.world.MessagePacket;
import kinoko.script.common.ScriptManager;
import kinoko.server.field.Instance;
import kinoko.world.quest.QuestRecord;
import kinoko.world.quest.QuestState;
import kinoko.world.user.User;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/** Interim BeforeBigBang rank and earring rules for the Otono Ellin lobby. */
final class EllinRewards {
    static final int RECORD = 1206, ALTAIR = 1032060, GLITTERING = 1032061;
    static final String START = "ellin_reward_started";
    private static final String ENTERED = "ellin_rank_entry_";
    private static final String WON = "ellin_rank_win_";
    private EllinRewards() {}

    enum Rank {
        S(15, 100, 80), A(17, 50, 70), B(20, 30, 50), C(24, 10, 30), D(30, 1, 20), F(0, 0, 0);
        final int minutes, attempts, winPercent;
        Rank(int minutes, int attempts, int winPercent) {
            this.minutes = minutes; this.attempts = attempts; this.winPercent = winPercent;
        }
    }

    static Rank rank(int attempts, int wins, int bestSeconds) {
        if (bestSeconds <= 0) return Rank.F;
        for (var rank : Rank.values()) {
            if (rank != Rank.F && attempts >= rank.attempts && bestSeconds <= rank.minutes * 60
                    && (long) wins * 100 >= (long) attempts * rank.winPercent) return rank;
        }
        return Rank.F;
    }

    record Prize(int item, int cost, Rank minimum, String key) {}
    static final Prize STANDARD = new Prize(ALTAIR, 20, Rank.A, "have0");
    static final Prize UPGRADE = new Prize(GLITTERING, 30, Rank.B, "have1");
    static final Prize TOP = new Prize(GLITTERING, 0, Rank.S, "have1");

    static void recordEntry(Instance instance, User user) {
        if (user.isAutomated() || EllinForestPQ.activeRun(user.getField(), user) != instance) return;
        synchronized (instance) {
            var key = ENTERED + user.getCharacterId();
            if (instance.getVariable(key).isPresent()) return;
            var values = load(user);
            bump(values, "att");
            save(user, values);
            instance.setVariable(key, "1");
        }
    }

    static void recordClear(Instance instance, User user, Instant now) {
        if (user.isAutomated() || EllinForestPQ.activeRun(user.getField(), user) != instance) return;
        long started;
        try { started = Long.parseLong(instance.getVariable(START).orElse("0")); }
        catch (NumberFormatException e) { return; }
        if (started <= 0) return; // Existing instances cannot produce partial rank records.
        synchronized (instance) {
            var key = WON + user.getCharacterId();
            if (instance.getVariable(ENTERED + user.getCharacterId()).isEmpty()
                    || instance.getVariable(key).isPresent()) return;
            var values = load(user);
            bump(values, "cmp");
            int elapsed = (int)Math.max(1, Math.min(EllinForestPQ.TIME_LIMIT, now.getEpochSecond() - started));
            int best = bestSeconds(values);
            if (best == 0 || elapsed < best) {
                values.put("min", String.valueOf(elapsed / 60));
                values.put("sec", String.valueOf(elapsed % 60));
                values.put("date", LocalDate.now().toString());
            }
            save(user, values);
            instance.setVariable(key, "1");
        }
    }

    private static void bump(Map<String,String> values, String key) {
        values.put(key, String.valueOf(Math.min(Integer.MAX_VALUE, (long)number(values, key) + 1)));
    }

    private static int bestSeconds(Map<String,String> values) {
        return (int)Math.min(Integer.MAX_VALUE, (long)number(values, "min") * 60 + number(values, "sec"));
    }

    private static int number(Map<String,String> values, String key) {
        try { return Math.max(0, Integer.parseInt(values.getOrDefault(key, "0"))); }
        catch (NumberFormatException e) { return 0; }
    }

    static Map<String,String> load(User user) {
        var values = new LinkedHashMap<String,String>();
        var stored = user.getQuestManager().getQuestRecord(RECORD).map(QuestRecord::getValue).orElse("");
        for (String token : stored.split(";")) {
            var pair = token.split("=", 2);
            if (pair.length == 2) values.put(pair[0], pair[1]);
        }
        return values;
    }

    static void save(User user, Map<String,String> values) {
        var qr = new QuestRecord(RECORD);
        qr.setState(QuestState.PARTYQUEST);
        qr.setValue(values.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining(";")));
        user.getQuestManager().addQuestRecord(qr);
        user.write(MessagePacket.questRecordEx(RECORD, qr.getValue()));
    }

    static void menu(ScriptManager sm) {
        if (sm.getFieldId() != EllinForestPQ.LOBBY || sm.getUser().isAutomated()) return;
        var values = load(sm.getUser());
        int attempts = number(values, "att"), wins = number(values, "cmp"), best = bestSeconds(values);
        var current = rank(attempts, wins, best);
        var selected = sm.askMenu("On a clear, I give you an Altaire Fragment. You can trade your fragments here.\r\n"
                + "Rank: #b" + current + "#k | Attempts: " + attempts + " | Clears: " + wins
                + " | Best: " + (best == 0 ? "none" : "%d:%02d".formatted(best / 60, best % 60)), Map.of(
                0, "Altair Earrings: 20 fragments, Rank A or better.",
                1, "Glittering Altaire Earrings: 30 fragments, Rank B or better.",
                2, "Claim Glittering Altaire Earrings at Rank S without spending fragments.",
                3, "Return"));
        var prize = switch (selected) { case 0 -> STANDARD; case 1 -> UPGRADE; case 2 -> TOP; default -> null; };
        if (prize == null) return;
        sm.sayOk(redeem(sm, prize));
    }

    static String redeem(ScriptManager sm, Prize prize) {
        var user = sm.getUser();
        if (sm.getFieldId() != EllinForestPQ.LOBBY || user.isAutomated()) return "You can only claim this reward from Ellin in the lobby.";
        var values = load(user);
        var current = rank(number(values,"att"), number(values,"cmp"), bestSeconds(values));
        if (current.ordinal() > prize.minimum.ordinal()) return "You need Rank " + prize.minimum + " or better.";
        if (number(values, prize.key) > 0 || sm.getItemCount(prize.item) > 0
                || user.getInventoryManager().getEquipped().getItems().values().stream().anyMatch(i -> i.getItemId() == prize.item)) {
            return "You already received this pair of earrings.";
        }
        if (sm.getItemCount(EllinBossStage.FRAGMENT) < prize.cost) return "Bring " + prize.cost + " Altaire Fragments.";
        if (!sm.canAddItem(prize.item, 1)) return "Please make room in your Equip inventory.";
        if (prize.cost > 0 && !sm.removeItem(EllinBossStage.FRAGMENT, prize.cost)) return "I couldn't take the fragments. Please try again.";
        if (!sm.addItem(prize.item, 1)) {
            if (prize.cost > 0 && !sm.addItem(EllinBossStage.FRAGMENT, prize.cost)) {
                throw new IllegalStateException("Failed to restore fragments after an Ellin prize delivery failure");
            }
            return "I couldn't deliver the earrings. No fragments were spent.";
        }
        values.put(prize.key, "1");
        save(user, values);
        return "Here are your earrings. Thank you for helping our forest!";
    }
}

