package kinoko.bot;

import kinoko.provider.ItemProvider;
import kinoko.provider.MapProvider;
import kinoko.provider.SkillProvider;
import kinoko.provider.StringProvider;
import kinoko.server.node.Client;
import kinoko.world.field.Field;
import kinoko.world.job.explorer.Bowman;
import kinoko.world.job.explorer.Magician;
import kinoko.world.job.explorer.Thief;
import kinoko.world.job.explorer.Warrior;
import kinoko.world.skill.SkillRecord;
import kinoko.world.user.PartyInfo;
import kinoko.world.user.User;
import kinoko.world.user.stat.TemporaryStatOption;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static kinoko.bot.CrewSupport.Kind.*;
import static kinoko.world.user.stat.CharacterTemporaryStat.*;
import static org.junit.jupiter.api.Assertions.*;

class CrewSupportTest {
    private Field field;
    private final List<CrewChannel> channels = new ArrayList<>();
    private static final int PARTY = 56;


    @BeforeAll
    static void providers() {
        MapProvider.initialize();
        ItemProvider.initialize();
        SkillProvider.initialize();
        StringProvider.initialize();
    }

    @BeforeEach
    void setup() {
        field = new Field(null, MapProvider.getMapInfo(104000000).orElseThrow());
    }

    @AfterEach
    void cleanup() {
        field.getFieldEventFuture().cancel(true);
        channels.forEach(CrewChannel::finishAndReleaseAll);
    }

    @Test
    void bishopRevivesAHumanOnlyCasualtyButNotAnOutsiderOrOnCooldown() {
        var bishop = member(232, PARTY, 1, true);
        learn(bishop, Magician.RESURRECTION, 5);
        var ally = member(100, PARTY, 2, false);
        var outsider = member(100, PARTY + 1, 3, false);
        ally.setHp(0);
        outsider.setHp(0);
        var support = new CrewSupport(bishop);
        var revived = support.tick(0, Instant.now());
        assertEquals(REVIVE, revived.kind());
        assertSame(ally, revived.target());
        assertEquals(ally.getMaxHp(), ally.getHp());
        assertEquals(0, outsider.getHp());
        assertTrue(bishop.getSkillManager().hasSkillCooltime(Magician.RESURRECTION));
        ally.setHp(0);
        assertEquals(NONE, support.tick(2000, Instant.now()).kind());
        assertEquals(0, ally.getHp());
    }

    @Test
    void outOfRangeDeathOnlySuggestsApproachThenNativeCastWorksInRange() {
        var bishop = member(232, PARTY, 1, true);
        learn(bishop, Magician.RESURRECTION, 5);
        var ally = member(100, PARTY, 2, false);
        ally.setHp(0);
        ally.setX(5000);
        var support = new CrewSupport(bishop);
        int mp = bishop.getMp();
        var approach = support.tick(0, Instant.now());
        assertEquals(APPROACH_FOR_REVIVAL, approach.kind());
        assertSame(ally, approach.target());
        assertFalse(approach.cast());
        assertEquals(0, ally.getHp());
        assertEquals(mp, bishop.getMp());
        assertEquals(0, bishop.getX());
        ally.setX(0);
        assertEquals(REVIVE, support.tick(1000, Instant.now()).kind());
    }

    @Test
    void healAppliesToALivingHumanButDoesNotSpendMpWithNoLegalTarget() {
        var priest = member(231, PARTY, 1, true);
        learn(priest, Magician.HEAL, 15);
        var wounded = member(100, PARTY, 2, false);
        var outsider = member(100, PARTY + 1, 3, false);
        wounded.setHp(1);
        outsider.setHp(1);
        var support = new CrewSupport(priest);
        int mp = priest.getMp();
        assertEquals(HEAL, support.tick(0, Instant.now()).kind());
        assertTrue(wounded.getHp() > 1);
        assertEquals(1, outsider.getHp());
        assertTrue(priest.getMp() < mp);
        mp = priest.getMp();
        wounded.setX(5000);
        wounded.setHp(1);
        assertEquals(NONE, support.tick(2000, Instant.now()).kind());
        assertEquals(mp, priest.getMp());
    }

    @Test
    void soloHealWorksWithoutAnyPartyMaskRecipients() {
        var priest = member(231, 0, 0, true);
        learn(priest, Magician.HEAL, 15);
        priest.setHp(1);
        assertEquals(HEAL, new CrewSupport(priest).tick(0, Instant.now()).kind());
        assertTrue(priest.getHp() > 1);
    }

    @Test
    void sharpEyesReachesAReturningHumanWithoutDowngradingOtherRecipients() {
        var bowmaster = member(312, PARTY, 1, true);
        learn(bowmaster, Bowman.SHARP_EYES_BM, 5);
        var returning = member(100, PARTY, 2, false);
        returning.setX(5000);
        var stronger = member(100, PARTY, 3, false);
        int strongerValue = (80 << 8) | 80;
        stronger.setTemporaryStat(SharpEyes, TemporaryStatOption.of(strongerValue, Bowman.SHARP_EYES_MM, 30000));
        var outsider = member(100, PARTY + 1, 4, false);
        var support = new CrewSupport(bowmaster);
        assertEquals(BUFF, support.tick(0, Instant.now()).kind());
        assertTrue(bowmaster.getSecondaryStat().hasOption(SharpEyes));
        assertFalse(returning.getSecondaryStat().hasOption(SharpEyes));
        assertFalse(outsider.getSecondaryStat().hasOption(SharpEyes));
        returning.setX(0);
        assertEquals(NONE, support.tick(500, Instant.now()).kind());
        assertEquals(BUFF, support.tick(1500, Instant.now()).kind());
        assertTrue(returning.getSecondaryStat().hasOption(SharpEyes));
        assertEquals(strongerValue, stronger.getSecondaryStat().getOption(SharpEyes).nOption);
        assertEquals(NONE, support.tick(3000, Instant.now()).kind());
    }

    @Test
    void selfBoosterStaysOnCasterAndSealBlocksSupport() {
        var hermit = member(411, PARTY, 1, true);
        learn(hermit, Thief.CLAW_BOOSTER, 5);
        var ally = member(100, PARTY, 2, false);
        var support = new CrewSupport(hermit);
        int mp = hermit.getMp();
        hermit.setTemporaryStat(Seal, TemporaryStatOption.of(1, 0, 5000));
        assertEquals(NONE, support.tick(0, Instant.now()).kind());
        assertEquals(mp, hermit.getMp());
        hermit.resetTemporaryStat(Set.of(Seal));
        assertEquals(BUFF, support.tick(1000, Instant.now()).kind());
        assertEquals(Thief.CLAW_BOOSTER, hermit.getSecondaryStat().getOption(Booster).rOption);
        assertEquals(0, ally.getSecondaryStat().getOption(Booster).rOption);
    }

    @Test
    void darkKnightUsesBothLearnedSelfBuffsWithoutSharingThem() {
        var knight = member(132, PARTY, 1, true);
        learn(knight, Warrior.POWER_STANCE_DRK, 5);
        learn(knight, Warrior.WEAPON_BOOSTER_DRK, 5);
        var ally = member(100, PARTY, 2, false);
        var support = new CrewSupport(knight);
        assertEquals(Warrior.POWER_STANCE_DRK, support.tick(0, Instant.now()).skillId());
        assertEquals(Warrior.WEAPON_BOOSTER_DRK, support.tick(1000, Instant.now()).skillId());
        assertTrue(knight.getSecondaryStat().hasOption(Stance));
        assertEquals(Warrior.WEAPON_BOOSTER_DRK, knight.getSecondaryStat().getOption(Booster).rOption);
        assertFalse(ally.getSecondaryStat().hasOption(Stance));
        assertEquals(0, ally.getSecondaryStat().getOption(Booster).rOption);
    }

    @Test
    void lobbySupportsOnlyPartymatesAndDoesNotCastBeforeFormation() {
        var leader = member(100, PARTY, 0, false);
        leader.setPartyInfo(new PartyInfo(PARTY, 0, true));
        var bandit = member(420, PARTY + 1, 2, true);
        learn(bandit, Thief.HASTE_SHAD, 10);
        var support = new CrewSupport(bandit);
        assertEquals(NONE, support.tickLobby(leader, field.getFieldId(), 0, Instant.now()).kind());
        bandit.setPartyInfo(new PartyInfo(PARTY, 2, false));
        assertEquals(BUFF, support.tickLobby(leader, field.getFieldId(), 1000, Instant.now()).kind());
        assertTrue(leader.getSecondaryStat().hasOption(Speed));
        leader.resetTemporaryStat(Thief.HASTE_SHAD);
        assertEquals(NONE, support.tickLobby(leader, field.getFieldId(), 1200, Instant.now()).kind());
        assertEquals(BUFF, support.tickLobby(leader, field.getFieldId(), 2000, Instant.now()).kind());
    }

    @Test
    void tooLittleMpBlocksResurrectionAndDoesNotRequestAnApproach() {
        var bishop = member(232, PARTY, 1, true);
        learn(bishop, Magician.RESURRECTION, 5);
        var ally = member(100, PARTY, 2, false);
        ally.setHp(0);
        ally.setX(5000);
        bishop.setMp(0);
        assertEquals(NONE, new CrewSupport(bishop).tick(0, Instant.now()).kind());
        assertEquals(0, ally.getHp());
    }

    @Test
    void hasteDoesNotOverwriteAnAllysStrongerSpeedToFillTheirMissingJump() {
        var hermit = member(411, PARTY, 1, true);
        learn(hermit, Thief.HASTE_NL, 10);
        var protectedAlly = member(100, PARTY, 2, false);
        protectedAlly.setTemporaryStat(Speed, TemporaryStatOption.of(60, 0, 30000));
        var ally = member(100, PARTY, 3, false);
        var support = new CrewSupport(hermit);
        assertEquals(BUFF, support.tick(0, Instant.now()).kind());
        assertTrue(ally.getSecondaryStat().hasOption(Speed));
        assertTrue(ally.getSecondaryStat().hasOption(Jump));
        assertEquals(60, protectedAlly.getSecondaryStat().getOption(Speed).nOption);
        assertFalse(protectedAlly.getSecondaryStat().hasOption(Jump));
    }

    @Test
    void holySymbolRefreshesWhenALatePartyMemberLacksIt() {
        var priest = member(231, PARTY, 1, true);
        learn(priest, Magician.HOLY_SYMBOL, 10);
        var support = new CrewSupport(priest);
        assertEquals(BUFF, support.tick(0, Instant.now()).kind());
        var original = priest.getSecondaryStat().getOption(HolySymbol);
        var late = member(100, PARTY, 2, false);
        assertEquals(BUFF, support.tick(1000, Instant.now()).kind());
        assertEquals(original.nOption, late.getSecondaryStat().getOption(HolySymbol).nOption);
        assertEquals(NONE, support.tick(2000, Instant.now()).kind());
    }

    @Test
    void sharedTickUsesRecoveryBeforeSupportAndNeverCastsWhenFallen() {
        var bishop = member(232, PARTY, 1, true);
        learn(bishop, Magician.RESURRECTION, 5);
        KpqCrewPreparation.supply(bishop, KpqCrewPreparation.GINGER_ALE, 5);
        var ally = member(100, PARTY, 2, false);
        ally.setHp(0);
        bishop.setHp(bishop.getMaxHp() / 2 - 1);
        var handler = new CrewHandler(bishop, CrewRecovery.DEFAULT);
        var first = handler.tick(0, Instant.now());
        assertEquals(CrewRecovery.Outcome.POTION, first.recovery());
        assertTrue(first.support().isEmpty());
        assertFalse(first.allowsJob());
        assertEquals(0, ally.getHp());
        assertTrue(bishop.getHp() >= bishop.getMaxHp() / 2);
        var second = handler.tick(1000, Instant.now());
        assertEquals(CrewRecovery.Outcome.READY, second.recovery());
        assertEquals(REVIVE, second.support().orElseThrow().kind());
        assertTrue(ally.getHp() > 0);
        bishop.setHp(0);
        var last = handler.tick(2000, Instant.now());
        assertEquals(CrewRecovery.Outcome.NEWLY_FALLEN, last.recovery());
        assertTrue(last.support().isEmpty());
        assertFalse(last.allowsJob());
    }

    private User member(int job, int party, int index, boolean automated) {
        int id = 745_000 + channels.size();
        var channel = new CrewChannel(null);
        channels.add(channel);
        var client = new Client(null, channel, automated);
        var role = KpqCrewPreparation.Role.SWORD;
        var data = KpqCrewPreparation.create(id, id, "Support" + id, role);
        data.getCharacterStat().setJob((short) job);
        data.getCharacterStat().setLevel((short) 150);
        data.getCharacterStat().setMaxHp(2000);
        data.getCharacterStat().setMaxMp(2000);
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

    private static void learn(User user, int skill, int level) {
        var record = new SkillRecord(skill);
        record.setSkillLevel(level);
        user.getSkillManager().addSkill(record);
    }
}
