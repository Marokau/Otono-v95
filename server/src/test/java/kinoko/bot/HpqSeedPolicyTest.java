package kinoko.bot;

import kinoko.util.Rect;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class HpqSeedPolicyTest {
    @Test
    void usesNativeLandingRectangleIncludingItsEdges() {
        // Reactor 9108000 at (4, -690), native relative (-19,-42) to (20,16).
        var receiver = new Rect(-19, -42, 20, 16).translate(4, -690);
        assertTrue(HpqSeedPolicy.landsInside(receiver, -15, -100, 100, -732));
        assertTrue(HpqSeedPolicy.landsInside(receiver, 24, -100, 100, -674));
        assertFalse(HpqSeedPolicy.landsInside(receiver, 25, -100, 100, -700));
        assertFalse(HpqSeedPolicy.landsInside(receiver, 4, -100, 100, -673));
        assertFalse(HpqSeedPolicy.landsInside(receiver, 4, -100, 100, -733));
    }

    @Test
    void appliesDropPoolBoundariesRatherThanAssumingCharacterX() {
        var receiver = new Rect(80, -2, 100, 2);
        assertEquals(100, HpqSeedPolicy.dropX(130, -100, 100));
        assertTrue(HpqSeedPolicy.landsInside(receiver, 130, -100, 100, 0));
        assertFalse(HpqSeedPolicy.landsInside(receiver, 130, 100, -100, 0));
    }
}
