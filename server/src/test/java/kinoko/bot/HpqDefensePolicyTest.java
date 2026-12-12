package kinoko.bot;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class HpqDefensePolicyTest {
    @Test
    void leavesTheGuardianAndOtherProtectedOrDeadMonstersAlone() {
        int moonBunny = 9300061;
        assertFalse(HpqDefensePolicy.canTarget(moonBunny, moonBunny, 100, false));
        assertFalse(HpqDefensePolicy.canTarget(1, moonBunny, 0, false));
        assertFalse(HpqDefensePolicy.canTarget(2, moonBunny, 100, true));
        assertTrue(HpqDefensePolicy.canTarget(3, moonBunny, 100, false));
    }

    @Test
    void targetOrderingPenalizesDifferentHeightsNearTheGuardian() {
        assertTrue(HpqDefensePolicy.distance(0, 0, 15, 0)
                < HpqDefensePolicy.distance(0, 0, 0, 10));
    }
}
