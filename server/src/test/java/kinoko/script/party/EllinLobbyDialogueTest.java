package kinoko.script.party;

import kinoko.script.common.ScriptManager;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class EllinLobbyDialogueTest {
    @Test void normalOptionsPrecedeBotMenuAndClosingDoesNotStartAQuest() {
        var trace = visit(3, 2);
        assertEquals(2, trace.size());
        @SuppressWarnings("unchecked")
        var choices = (Map<Integer,String>) trace.get(0).get(1);
        var sorted = choices.keySet().stream().sorted().toList();
        assertEquals(List.of(0, 1, 2, 3), sorted);
        assertEquals("I want to participate in the party quest.", choices.get(sorted.getFirst()));
        assertEquals(PqDialogue.BOT_PQ_MENU_OPTION, choices.get(sorted.getLast()));
        assertTrue(trace.getFirst().getFirst().toString().contains("There's a dangerous man here!"));
        assertTrue(trace.getLast().get(1).toString().contains("Dismiss my Ellin bot crew."));
    }

    @Test void detailsDoesNotUseBotOrEntryActions() {
        var detail = visit(1);
        assertTrue(detail.getLast().getFirst().toString().contains("30 minutes"));
    }

    @Test void normalEntryStillRejectsNonLeaders() {
        kinoko.provider.MapProvider.initialize();
        kinoko.provider.NpcProvider.initialize();
        kinoko.provider.MobProvider.initialize();
        kinoko.provider.ReactorProvider.initialize();
        var field = new kinoko.world.field.Field(null,
                kinoko.provider.MapProvider.getMapInfo(EllinForestPQ.LOBBY).orElseThrow());
        try {
            var trace = visit(field, 0);
            assertTrue(trace.getLast().getFirst().toString().contains("party leader"));
        } finally {
            field.getFieldEventFuture().cancel(false);
        }
    }

    private static List<List<Object>> visit(int... answers) {
        return visit(null, answers);
    }

    private static List<List<Object>> visit(kinoko.world.field.Field field, int... answers) {
        var trace = new ArrayList<List<Object>>();
        int[] i = {0};
        var manager = (ScriptManager)Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),
                new Class<?>[]{ScriptManager.class}, (proxy, method, args) -> switch (method.getName()) {
            case "getFieldId" -> EllinForestPQ.LOBBY;
            case "getUser" -> EllinForestPQTest.fixtureUser(field, 2, true);
            case "askMenu" -> { trace.add(List.of(args[0], args[1])); yield answers[i[0]++]; }
            case "sayOk" -> { trace.add(List.of(args[0])); yield null; }
            default -> throw new AssertionError("Unexpected script action: " + method.getName());
        });
        EllinForestPQ.party6_entry(manager);
        return trace;
    }
}

