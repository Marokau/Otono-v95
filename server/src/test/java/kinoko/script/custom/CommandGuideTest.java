package kinoko.script.custom;

import kinoko.script.common.ScriptManager;
import kinoko.server.command.AdminCommands;
import kinoko.server.command.Command;
import kinoko.server.command.CommandProcessor;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CommandGuideTest {
    @BeforeAll
    static void registerCommands() {
        CommandProcessor.initialize();
    }

    @Test
    void guideIncludesEveryCommandOnceAndListsAllAliases() {
        final List<Method> registered = CommandProcessor.getCommands();
        final long expected = Arrays.stream(AdminCommands.class.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(Command.class)).count();
        assertEquals(expected, registered.size());
        assertEquals(registered.size(), new HashSet<>(registered).size());
        for (Method method : registered) {
            for (String alias : method.getAnnotation(Command.class).value()) {
                assertEquals(method, CommandProcessor.getCommand(alias).orElseThrow());
            }
        }
        assertEquals(CommandProcessor.getCommand("aio"), CommandProcessor.getCommand("aioshop"));
        assertTrue(CommandProcessor.getCommand("commands").isPresent());
        assertTrue(CommandProcessor.getHelpString(CommandProcessor.getCommand("help").orElseThrow()).startsWith("@help"));
    }

    @Test
    void selectingACommandShowsSyntaxWithoutExecutingItAndReturnsToMenu() {
        final List<String> shown = new ArrayList<>();
        final AtomicInteger menus = new AtomicInteger();
        final ScriptManager sm = (ScriptManager) Proxy.newProxyInstance(
                ScriptManager.class.getClassLoader(), new Class[]{ ScriptManager.class }, (proxy, method, args) -> {
                    if (method.getName().equals("askMenu")) {
                        final Map<?, ?> options = (Map<?, ?>) args[1];
                        assertTrue(options.values().stream().anyMatch(value->value.toString().contains("All Other Commands")));
                        assertFalse(options.values().stream().anyMatch(value->value.toString().equals("Close")));
                        if(menus.getAndIncrement()>0)throw kinoko.script.common.ScriptTermination.getInstance();
                        return options.entrySet().stream().filter(entry->entry.getValue().toString().equals("@help")).map(entry->entry.getKey()).findFirst().orElseThrow();
                    }
                    if (method.getName().equals("sayNext")) {
                        shown.add((String) args[0]);
                        return null;
                    }
                    throw new AssertionError("Reference guide unexpectedly attempted: " + method.getName());
                });
        assertThrows(kinoko.script.common.ScriptTermination.class,()->CommandGuide.commandGuide(sm));
        assertEquals(2, menus.get());
        assertEquals(1, shown.size());
        assertTrue(shown.get(0).contains(CommandProcessor.getHelpString(CommandProcessor.getCommand("help").orElseThrow()).strip()));
    }
}

