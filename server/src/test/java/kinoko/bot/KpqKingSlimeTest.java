package kinoko.bot;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class KpqKingSlimeTest {
    @Test
    void gatesRepeatQuakesWithoutBlockingSkillOffersOrOtherFights() {
        final var fight = new KpqKingSlime.Pacing();
        assertTrue(fight.acknowledge(1, false, true, false));
        assertFalse(fight.acknowledge(2, true, true, false));
        assertTrue(fight.acknowledge(3, false, false, true));
        assertFalse(fight.acknowledge(12_000_000_001L, false, true, false));
        assertTrue(fight.acknowledge(12_000_000_002L, false, true, false));
        assertFalse(fight.acknowledge(12_000_000_003L, true, true, false));
        assertFalse(fight.acknowledge(24_000_000_002L, false, true, false));
        assertTrue(fight.acknowledge(24_000_000_003L, false, true, false));
        assertTrue(new KpqKingSlime.Pacing().acknowledge(4, false, true, false));
    }
}