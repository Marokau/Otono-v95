package kinoko.bot;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static kinoko.bot.KpqCrewPreparation.Role.*;

class ZakumRosterTest {
    @Test void hasAFullSecondPartyAndSupportInBothParties() {
        var bots=TowerCrewService.zakumRoster();
        assertEquals(11,bots.size());
        assertEquals(5,TowerCrewService.FIRST_PARTY_BOTS);
        assertEquals(3,bots.stream().filter(slot->slot.role()==THIEF).count());
        for(var party:java.util.List.of(bots.subList(0,5),bots.subList(5,11))) {
            assertEquals(1,party.stream().filter(TowerCrewService.RaidSlot::dk).count());
            assertEquals(1,party.stream().filter(slot->slot.role()==MAGE).count());
            assertEquals(1,party.stream().filter(slot->slot.role()==ARCHER).count());
            assertEquals(1,party.stream().filter(slot->slot.role()==SWORD && !slot.dk()).count());
        }
        assertEquals(MAGE,bots.get(5).role());
    }
}