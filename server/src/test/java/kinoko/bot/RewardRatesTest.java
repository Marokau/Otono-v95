package kinoko.bot;

import kinoko.provider.*;
import kinoko.provider.quest.act.QuestExpAct;
import kinoko.script.common.ScriptManagerImpl;
import kinoko.server.ServerConfig;
import kinoko.server.node.Client;
import kinoko.world.user.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class RewardRatesTest {
    @BeforeAll static void providers(){ItemProvider.initialize();SkillProvider.initialize();}
    @Test void questAndPqAwardsApplyTheirOwnRateExactlyOnce() {
        var channel=new CrewChannel(null); try {
            var data=KpqCrewPreparation.create(1,999,"RateProbe",KpqCrewPreparation.Role.SWORD,30,103000000);
            data.getCharacterStat().setLevel((short)80);
            var client=new Client(null,channel,true);var user=new User(client,data);client.setUser(user);
            int start=user.getCharacterStat().getExp();
            assertTrue(new QuestExpAct(100).doAct(user,0));
            assertEquals(start+100*ServerConfig.QUEST_EXP_RATE,user.getCharacterStat().getExp());
            new ScriptManagerImpl(user,null,user,"party1_play",9020001).addExp(ServerConfig.applyPqExpRate(100));
            assertEquals(start+100*ServerConfig.QUEST_EXP_RATE+100*ServerConfig.PQ_EXP_RATE,user.getCharacterStat().getExp());
            assertEquals(100*ServerConfig.EXP_RATE,ServerConfig.applyExpRate(100));
        } finally {channel.finishAndReleaseAll();}
    }
}
