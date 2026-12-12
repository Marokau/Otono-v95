package kinoko.bot;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ZakumIdleAnimationTest {
    @Test void suppressesOnlyIdleUpdatesForStationaryLiveZakumBodies() {
        for(int id=8800000;id<=8800002;id++){
            assertFalse(CrewEncounters.sendAutomatedMove(280030000,id,false,false,false));
            assertTrue(CrewEncounters.sendAutomatedMove(280030000,id,false,true,false));
            assertTrue(CrewEncounters.sendAutomatedMove(280030000,id,false,false,true));
            assertTrue(CrewEncounters.sendAutomatedMove(280030000,id,true,false,false));
        }
        assertTrue(CrewEncounters.sendAutomatedMove(280030000,8800003,false,false,false));
        assertTrue(CrewEncounters.sendAutomatedMove(103000800,9300003,false,false,false));
    }
}