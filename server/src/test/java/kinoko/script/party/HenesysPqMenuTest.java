package kinoko.script.party;

import kinoko.script.common.ScriptManager;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class HenesysPqMenuTest {
    @Test
    void toryKeepsTheOriginalChoicesAboveTheSharedBotSubmenu() {
        var screens = new AtomicInteger();
        HenesysPQ.moonrabbit(lobby((proxy, method, args) -> {
            assertEquals("askMenu", method.getName());
            return switch (screens.getAndIncrement()) {
                case 0 -> {
                    assertEquals(Map.of(0, "Go to Primrose Hill", 1, "Learn about Primrose Hill",
                            2, "\r\n#eBotPQ Menu#n"), args[1]);
                    yield 2;
                }
                case 1 -> {
                    assertTrue(((String) args[0]).startsWith("#eBotPQ Menu#n\r\n"));
                    assertEquals(Map.of(0, "Assemble an HPQ bot party for me", 1, "Dismiss my HPQ crew"), args[1]);
                    yield -1; // Close without choosing a crew action in this fixture.
                }
                default -> throw new AssertionError("Unexpected menu");
            };
        }));
        assertEquals(2, screens.get());
    }

    @Test
    void toryStillExplainsPrimroseHillWithoutOpeningTheBotMenu() {
        var dialogs = new AtomicInteger();
        HenesysPQ.moonrabbit(lobby((proxy, method, args) -> {
            dialogs.incrementAndGet();
            return switch (method.getName()) {
                case "askMenu" -> 1;
                case "sayOk" -> {
                    String text = (String) args[0];
                    assertTrue(text.contains("plant Primrose Seeds"));
                    assertTrue(text.contains("10 Rice Cakes"));
                    yield null;
                }
                default -> throw new AssertionError(method);
            };
        }));
        assertEquals(2, dialogs.get());
    }

    private static ScriptManager lobby(InvocationHandler dialogue) {
        return (ScriptManager) Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),
                new Class<?>[]{ScriptManager.class}, (proxy, method, args) ->
                        method.getName().equals("getFieldId") ? HenesysPQ.LOBBY : dialogue.invoke(proxy, method, args));
    }
}