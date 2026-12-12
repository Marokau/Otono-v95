package kinoko.bot;

import io.netty.channel.DefaultChannelPromise;
import kinoko.provider.*;
import kinoko.server.node.ChannelServerNode;
import kinoko.server.node.Client;
import kinoko.world.field.Field;
import kinoko.world.job.explorer.Thief;
import kinoko.world.user.PartyInfo;
import kinoko.world.user.User;
import org.junit.jupiter.api.*;
import java.util.ArrayList;
import java.util.List;

import static kinoko.bot.KpqCrewPreparation.Role.*;
import static kinoko.world.user.stat.CharacterTemporaryStat.*;
import static org.junit.jupiter.api.Assertions.*;

class LmpqCrewBuildTest {
    final List<CrewChannel> channels = new ArrayList<>();
    Field field;
    ChannelServerNode node;
    int id;

    @BeforeAll static void providers() {
        ItemProvider.initialize(); SkillProvider.initialize(); MapProvider.initialize(); StringProvider.initialize();
    }

    @BeforeEach void setup() throws Exception {
        field = new Field(null, MapProvider.getMapInfo(104000000).orElseThrow());
        node = new ChannelServerNode(0, 0);
        var channel = new CrewChannel(null);
        channels.add(channel);
        var central = ChannelServerNode.class.getDeclaredField("centralClientFuture");
        central.setAccessible(true);
        central.set(node, new DefaultChannelPromise(channel));
    }

    @AfterEach void cleanup() {
        field.getFieldEventFuture().cancel(true);
        channels.forEach(CrewChannel::finishAndReleaseAll);
    }

    @Test void upgradesLegacyCrewWithinEarnedSpAndDoesNotGrantSpAgain() {
        for (var role : List.of(SWORD, ARCHER, MAGE, THIEF)) {
            var bot = member(role, 7, 2, true);
            var stats = bot.getCharacterStat();
            int before = budget(bot);
            LmpqCrewPreparation.equip(bot, role);
            assertEquals(55, bot.getLevel());
            assertEquals(LpqCrewPreparation.job(role).getJobId(), bot.getJob());
            assertTrue(bot.getSkillLevel(LmpqCrewPreparation.attackSkill(role)) > 0, role.toString());
            assertEquals(before + 1, budget(bot));
            int remaining = stats.getSp().getNonExtendSp();
            LmpqCrewPreparation.equip(bot, role);
            assertEquals(before + 1, budget(bot));
            assertEquals(remaining, stats.getSp().getNonExtendSp());
        }
    }

    @Test void nativeMazeSupportBuffsNearbyPartyOnlyWithoutSpamming() {
        var bot = member(THIEF, 7, 2, true);
        var leader = member(SWORD, 7, 1, false);
        var far = member(SWORD, 7, 3, false);
        far.setX(5000);
        var outsider = member(SWORD, 8, 1, false);
        LmpqCrewPreparation.equip(bot, THIEF);
        assertTrue(bot.getSkillLevel(Thief.HASTE_SHAD) > 0);
        assertTrue(bot.getSkillLevel(Thief.DAGGER_BOOSTER) > 0);
        var run = new LmpqCrewRun(leader, List.of(new LmpqCrewRun.Member(bot, THIEF)));
        assertTrue(run.castSupport(bot, 1000));
        assertTrue(leader.getSecondaryStat().hasOption(Speed));
        assertTrue(leader.getSecondaryStat().hasOption(Jump));
        assertFalse(far.getSecondaryStat().hasOption(Speed));
        assertFalse(outsider.getSecondaryStat().hasOption(Speed));
        assertFalse(run.castSupport(bot, 1200));
        assertTrue(run.castSupport(bot, 2000));
        assertEquals(Thief.DAGGER_BOOSTER, bot.getSecondaryStat().getOption(Booster).rOption);
        assertEquals(0, leader.getSecondaryStat().getOption(Booster).rOption);
        assertFalse(run.castSupport(bot, 3000));
        far.setX(0);
        assertTrue(run.castSupport(bot, 4000));
        assertTrue(far.getSecondaryStat().hasOption(Speed));
    }

    private static int budget(User bot) {
        return bot.getSkillManager().getSkillRecords().stream().mapToInt(s -> s.getSkillLevel()).sum()
                + bot.getCharacterStat().getSp().getNonExtendSp();
    }

    private User member(KpqCrewPreparation.Role role, int party, int index, boolean automated) {
        var channel = new CrewChannel(null);
        channels.add(channel);
        var client = new Client(node, channel, automated);
        int character = 754000 + ++id;
        var data = KpqCrewPreparation.create(character, character, "Maze" + character, role, 55, 221023300);
        var user = new User(client, data);
        client.setUser(user);
        user.setField(field);
        user.setPartyInfo(new PartyInfo(party, index, index == 1));
        user.updatePassiveSkillData();
        user.validateStat();
        user.setHp(user.getMaxHp());
        user.setMp(user.getMaxMp());
        field.getUserPool().addUser(user);
        return user;
    }
}