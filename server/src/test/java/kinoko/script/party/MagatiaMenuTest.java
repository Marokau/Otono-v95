package kinoko.script.party;

import java.lang.reflect.Proxy;
import java.util.*;
import java.util.function.Consumer;
import kinoko.script.common.ScriptManager;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MagatiaMenuTest {
    record Menu(String text, Map<?, ?> choices) {}

    @Test void bothEntrancesKeepBotActionsOutOfNormalDialogue() {
        check(MagatiaPQ.ROMEO_LOBBY, MagatiaPQ::romeo, "Juliet", "her");
        check(MagatiaPQ.JULIET_LOBBY, MagatiaPQ::juliet, "Romeo", "him");
    }

    private static void check(int lobby, Consumer<ScriptManager> start, String beloved, String pronoun) {
        var menus = new ArrayList<Menu>();
        var say = new ArrayList<String>();
        start.accept(fixture(lobby, menus, say, 2, 2));
        assertEquals(2, menus.size());
        assertTrue(menus.getFirst().text().contains(beloved + "... God, keep " + pronoun + " safe!"));
        assertTrue(menus.getFirst().text().contains(beloved + " has been kidnapped"));
        assertEquals(List.of(0, 1, 2), List.copyOf(menus.getFirst().choices().keySet()));
        assertEquals(PqDialogue.BOT_PQ_MENU_OPTION, menus.getFirst().choices().get(2));
        assertFalse(menus.getFirst().choices().values().stream().anyMatch(x -> x.toString().matches("(?i).*(assemble|dismiss).*")));
        assertTrue(menus.getLast().choices().get(0).toString().contains("Assemble"));
        assertTrue(menus.getLast().choices().get(1).toString().contains("Dismiss"));
        assertTrue(say.isEmpty());
        menus.clear();
        start.accept(fixture(lobby, menus, say, 1));
        assertEquals(1, menus.size());
        assertEquals(1, say.size());
        for (String text : List.of(beloved, "Yulete", "exactly four", "71 to 85", "45 minutes"))
            assertTrue(say.getFirst().contains(text), text);
        assertFalse((menus.getFirst().text() + say.getFirst()).contains("PLACEHOLDER"));
    }

    private static ScriptManager fixture(int lobby, List<Menu> menus, List<String> say, Integer... answers) {
        var choices = new ArrayDeque<Integer>(List.of(answers));
        return (ScriptManager) Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),
                new Class<?>[]{ScriptManager.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getFieldId" -> lobby;
                    case "askMenu" -> { menus.add(new Menu((String) args[0], (Map<?, ?>) args[1])); yield choices.remove(); }
                    case "sayOk" -> { say.add((String) args[0]); yield null; }
                    default -> throw new AssertionError("Unexpected action: " + method.getName());
                });
    }

    public static void main(String[] args) {
        new MagatiaMenuTest().bothEntrancesKeepBotActionsOutOfNormalDialogue();
        System.out.println("PASS: Romeo and Juliet lobby tests against the packaged JAR");
    }
}