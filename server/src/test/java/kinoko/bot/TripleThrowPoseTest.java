package kinoko.bot;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class TripleThrowPoseTest {
    @Test void reproducesCapturedRightFacingV95ClawPose() {
        assertEquals(new CrewClawCombat.RangedPose(35,4,-36,679),
                CrewClawCombat.tripleThrowPose(-60,707,false));
    }
    @Test void mirrorsProjectileOriginWhenFacingLeft() {
        assertEquals(new CrewClawCombat.RangedPose(35,4,-84,679),
                CrewClawCombat.tripleThrowPose(-60,707,true));
    }
}