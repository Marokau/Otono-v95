package kinoko.bot;

import kinoko.script.party.HenesysPQ;
import kinoko.server.field.Instance;
import kinoko.world.user.User;

/** HPQ companions coach the party while leaving all cakes for players. */
final class HpqCakeRun {
    static final String TURN_IN_ANNOUNCED = "hpq_turn_in_announced";
    static final String BONUS_ANNOUNCED = "hpq_bonus_announced";
    private HpqCakeRun() {}

    static boolean announceIfReady(User leader, User speaker, Instance instance) {
        if ("1".equals(instance.getVariable(TURN_IN_ANNOUNCED).orElse(""))) return false;
        if (!"1".equals(instance.getVariable(HenesysPQ.TEN_CAKES_MADE).orElse(""))) return false;
        leader.write(CrewActions.partyChatPacket(speaker,
                "The Bunny made ten cakes! Pick them up and talk to Growlie before time runs out, even if the Bunny leaves. Save ten extra for Tory's hat."));
        instance.setVariable(TURN_IN_ANNOUNCED, "1");
        return true;
    }

    static void announceBonus(User speaker, Instance instance) {
        if (!"1".equals(instance.getVariable("clear").orElse(""))
                || "1".equals(instance.getVariable(BONUS_ANNOUNCED).orElse(""))) return;
        CrewActions.sayToParty(speaker, "Want more loot? Talk to Tommy here to enter the Pig Town bonus stage.");
        instance.setVariable(BONUS_ANNOUNCED, "1");
    }
}
