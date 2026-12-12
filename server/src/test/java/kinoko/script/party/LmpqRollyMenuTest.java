package kinoko.script.party;

import kinoko.script.common.ScriptManager;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class LmpqRollyMenuTest {
    record Menu(String title, Map<?, ?> options) {}
    private static ScriptManager scripted(int field, List<Menu> menus, List<String> say, int... choices) {
        var answers = new ArrayDeque<Integer>();
        for (int x : choices) answers.add(x);
        return (ScriptManager) Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),
                new Class<?>[]{ScriptManager.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getFieldId" -> field;
                    case "askMenu" -> { menus.add(new Menu((String) args[0], (Map<?, ?>) args[1])); yield answers.remove(); }
                    case "sayOk" -> { say.add((String) args[0]); yield null; }
                    default -> throw new AssertionError("Unexpected action: " + method.getName());
                });
    }
    @Test void usesNativeGreetingAndKeepsBotActionsInsideSubmenu() {
        var menus = new ArrayList<Menu>();
        var say = new ArrayList<String>();
        LudibriumMazePQ.rolly(scripted(LudibriumMazePQ.LOBBY, menus, say, 2, 2));
        assertEquals(2, menus.size());
        assertTrue(menus.getFirst().title().contains("Hey... I am Rolly."));
        assertEquals(PqDialogue.BOT_PQ_MENU_OPTION, menus.getFirst().options().get(2));
        assertTrue(menus.getFirst().options().get(0).toString().contains("Enter"));
        assertTrue(menus.getFirst().options().get(1).toString().contains("What is"));
        assertFalse(menus.getFirst().options().values().stream().anyMatch(v -> v.toString().matches("(?i).*(assemble|dismiss|placeholder).*")));
        assertTrue(menus.getLast().options().get(0).toString().contains("Assemble"));
        assertTrue(menus.getLast().options().get(1).toString().contains("Dismiss"));
        assertTrue(say.isEmpty());
    }
    @Test void detailsUseExistingMazeRulesAndLobbyOnly() {
        var menus = new ArrayList<Menu>();
        var say = new ArrayList<String>();
        LudibriumMazePQ.rolly(scripted(LudibriumMazePQ.EXIT, menus, say));
        assertTrue(menus.isEmpty());
        LudibriumMazePQ.rolly(scripted(LudibriumMazePQ.LOBBY, menus, say, 1));
        assertEquals(1, menus.size());
        for (var rule : List.of("51 to 70", "15 minutes", "Room 16", "at least 30 tickets"))
            assertTrue(say.getFirst().contains(rule), rule);
        assertFalse(say.getFirst().contains("PLACEHOLDER"));
    }
    public static void main(String[] args) {
        var test = new LmpqRollyMenuTest();
        test.usesNativeGreetingAndKeepsBotActionsInsideSubmenu();
        test.detailsUseExistingMazeRulesAndLobbyOnly();
        System.out.println("PASS: two Rolly menu tests against packaged server");
    }
}