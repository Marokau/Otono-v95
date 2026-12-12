package kinoko.script.party;

import io.netty.channel.socket.SocketChannel;
import kinoko.script.common.ScriptManager;
import kinoko.server.node.Client;
import kinoko.world.user.CharacterData;
import kinoko.world.user.PartyInfo;
import kinoko.world.user.User;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.*;

class HenesysPQTurnInTest {
    @Test void growlieTakesTenAndLeavesTenForToryInBothModes() {
        for (boolean crew : new boolean[]{false, true}) {
            var run = new Run(crew, 20);
            HenesysPQ.moonrabbit_tiger(run.script);
            assertEquals(10, run.cakes);
            assertEquals("1", run.vars.get("clear"));
            assertEquals(1, run.rewards);
            assertEquals(1, run.exits);
            HenesysPQ.moonrabbit_tiger(run.script);
            assertEquals(1, run.rewards, "an already-cleared run must not pay XP again");
        }
    }

    @Test void growingCakesOrOldBankCreditDoesNotReplacePlayerPickup() {
        for (int held : new int[]{0, 9}) {
            var run = new Run(true, held);
            run.vars.put("hpq_crew_cakes", "10");
            HenesysPQ.moonrabbit_tiger(run.script);
            assertEquals(held, run.cakes);
            assertEquals(0, run.rewards);
            assertEquals(0, run.exits);
            assertFalse(run.vars.containsKey("clear"));
        }
    }

    private static final class Run {
        final HashMap<String, String> vars = new HashMap<>();
        int cakes, rewards, exits;
        final ScriptManager script;

        Run(boolean crew, int cakes) {
            this.cakes = cakes;
            vars.put(HenesysPQ.CREW_INSTANCE_KEY, crew ? "1" : "");
            var socket = (SocketChannel) Proxy.newProxyInstance(SocketChannel.class.getClassLoader(),
                    new Class<?>[]{SocketChannel.class}, (p, m, a) -> { throw new AssertionError(m); });
            var user = new User(new Client(null, socket), new CharacterData(1));
            user.setPartyInfo(new PartyInfo(7, 1, true));
            script = (ScriptManager) Proxy.newProxyInstance(ScriptManager.class.getClassLoader(),
                    new Class<?>[]{ScriptManager.class}, (p, m, a) -> switch (m.getName()) {
                        case "getInstanceVariable" -> vars.getOrDefault((String) a[0], "");
                        case "setInstanceVariable" -> { vars.put((String) a[0], (String) a[1]); yield null; }
                        case "getUser" -> user;
                        case "askMenu" -> 1;
                        case "getItemCount" -> this.cakes;
                        case "removeItem" -> {
                            assertEquals(HenesysPQ.MOON_BUNNYS_RICE_CAKE, a[0]);
                            int n = (int) a[1];
                            if (n > this.cakes) yield false;
                            this.cakes -= n;
                            yield true;
                        }
                        case "addExpAll" -> { rewards++; yield null; }
                        case "partyWarp" -> {
                            assertEquals(910010100, a[0]);
                            assertEquals("st00", a[1]);
                            exits++;
                            yield null;
                        }
                        case "sayNext", "sayBoth", "broadcastScreenEffect", "broadcastSoundEffect" -> null;
                        default -> throw new AssertionError(m);
                    });
        }
    }
}
