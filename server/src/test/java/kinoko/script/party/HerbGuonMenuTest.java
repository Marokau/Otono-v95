package kinoko.script.party;

import kinoko.script.common.ScriptManager;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HerbGuonMenuTest {
    private record Menu(String heading, Map<?, ?> options) {}
    private static ScriptManager fixture(int map, List<Menu> menus, List<String> lines, int... answers) {
        var choices = new ArrayDeque<Integer>();
        for (int answer : answers) choices.add(answer);
        return (ScriptManager) Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),
                new Class<?>[]{ScriptManager.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getFieldId" -> map;
                    case "askMenu" -> { menus.add(new Menu((String) args[0], (Map<?, ?>) args[1])); yield choices.remove(); }
                    case "sayOk" -> { lines.add((String) args[0]); yield null; }
                    default -> throw new AssertionError("Unexpected side effect: " + method.getName());
                });
    }
    @Test void botMenuIsLastAndOnlyItExposesCrewActions() {
        var menus = new ArrayList<Menu>();
        var lines = new ArrayList<String>();
        HerbTownPQ.guonEntry(fixture(HerbTownPQ.LOBBY, menus, lines, 2, 2));
        assertEquals(2, menus.size());
        var main = menus.getFirst();
        assertEquals(PqDialogue.BOT_PQ_MENU_OPTION, main.options().get(2));
        assertTrue(main.options().get(0).toString().contains("Enter"));
        assertFalse(main.options().values().stream().anyMatch(v -> v.toString().matches("(?i).*(assemble|dismiss|placeholder).*")));
        var bot = menus.getLast();
        assertTrue(bot.heading().startsWith(PqDialogue.BOT_PQ_MENU_TITLE));
        assertTrue(bot.options().get(0).toString().contains("Assemble"));
        assertTrue(bot.options().get(1).toString().contains("Dismiss"));
        assertTrue(lines.isEmpty());
    }
    @Test void normalDetailsAndOtherMapsDoNotOpenCrewMenu() {
        var menus = new ArrayList<Menu>();
        var lines = new ArrayList<String>();
        HerbTownPQ.guonEntry(fixture(HerbTownPQ.HEAD, menus, lines));
        assertTrue(menus.isEmpty());
        HerbTownPQ.guonEntry(fixture(HerbTownPQ.LOBBY, menus, lines, 1));
        assertEquals(1, menus.size());
        assertEquals(1, lines.size());
        assertTrue(lines.getFirst().contains("levels 55 to 100"));
        assertFalse(lines.getFirst().contains("PLACEHOLDER"));
    }
    public static void main(String[] args) {
        var test = new HerbGuonMenuTest();
        test.botMenuIsLastAndOnlyItExposesCrewActions();
        test.normalDetailsAndOtherMapsDoNotOpenCrewMenu();
        System.out.println("PASS: both Guon menu tests against packaged server");
    }
}