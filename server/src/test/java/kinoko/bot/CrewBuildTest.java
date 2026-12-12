package kinoko.bot;

import kinoko.provider.ItemProvider;
import kinoko.provider.MobProvider;
import kinoko.provider.MapProvider;
import kinoko.provider.SkillProvider;
import kinoko.provider.StringProvider;
import kinoko.server.node.Client;
import kinoko.world.field.Field;
import kinoko.world.item.BodyPart;
import kinoko.world.item.ItemVariationOption;
import kinoko.world.item.WeaponType;
import kinoko.world.job.Job;
import kinoko.world.job.JobConstants;
import kinoko.world.job.explorer.Bowman;
import kinoko.world.job.explorer.Magician;
import kinoko.world.job.explorer.Thief;
import kinoko.world.job.explorer.Warrior;
import kinoko.world.skill.SkillConstants;
import kinoko.world.skill.SkillManager;
import kinoko.world.skill.SkillRecord;
import kinoko.world.user.User;
import kinoko.world.user.stat.StatConstants;
import kinoko.world.user.stat.CalcDamage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CrewBuildTest {
    private final List<CrewChannel> channels = new ArrayList<>();
    private Field field;

    @BeforeAll
    static void providers() {
        MapProvider.initialize();
        MobProvider.initialize();
        ItemProvider.initialize();
        SkillProvider.initialize();
        StringProvider.initialize();
    }

    @BeforeEach
    void field() {
        field = new Field(null, MapProvider.getMapInfo(104000000).orElseThrow());
    }

    @AfterEach
    void cleanup() {
        field.getFieldEventFuture().cancel(true);
        channels.forEach(CrewChannel::finishAndReleaseAll);
    }

    @Test
    void startingMagicianGetsNativeFirstJobSkillsOnly() {
        var bot = bot(Job.MAGICIAN, 8, true);
        var result = CrewBuild.spendUnallocated(bot).orElseThrow();
        assertEquals(1, bot.getSkillLevel(Magician.ENERGY_BOLT));
        assertEquals(0, bot.getSkillLevel(Magician.MAGIC_CLAW));
        assertEquals(0, bot.getSkillLevel(Magician.HEAL));
        assertEquals(0, result.spRemaining());
        assertEquals(8, bot.getLevel());
    }

    @Test
    void allFiveProfilesSpendOnlyEarnedPointsAndPickLegalWeapons() {
        for (var entry : List.of(
                new Example(Job.CRUSADER, 71, Warrior.BRANDISH, WeaponType.OH_SWORD, WeaponType.TH_SWORD),
                new Example(Job.PRIEST, 71, Magician.HOLY_SYMBOL, WeaponType.WAND, WeaponType.STAFF),
                new Example(Job.HERMIT, 71, Thief.SHADOW_PARTNER_NL, WeaponType.THROWINGGLOVE, WeaponType.THROWINGGLOVE),
                new Example(Job.BOWMASTER, 150, Bowman.SHARP_EYES_BM, WeaponType.BOW, WeaponType.BOW),
                new Example(Job.BISHOP, 150, Magician.RESURRECTION, WeaponType.WAND, WeaponType.STAFF),
                new Example(Job.MARAUDER, 71, 5111002, WeaponType.KNUCKLE, WeaponType.KNUCKLE))) {
            var bot = bot(entry.job(), entry.level(), true);
            int totalAp = baseTotal(bot) + bot.getCharacterStat().getAp(), totalSp = sp(bot);
            var plan = CrewBuild.preview(bot).orElseThrow();
            assertEquals(totalAp, plan.stats().total() + plan.apRemaining());
            assertEquals(totalAp, baseTotal(bot) + bot.getCharacterStat().getAp(), "Preview is read-only");
            assertEquals(totalSp, bot.getCharacterStat().getSp().getNonExtendSp(), "Preview cannot spend SP");
            assertEquals(totalSp, plan.skillIncreases().values().stream().mapToInt(Integer::intValue).sum() + plan.spRemaining());
            assertTrue(plan.weaponGoal() > 0, () -> "No WZ weapon for " + entry.job());
            var item = ItemProvider.getItemInfo(plan.weaponGoal()).orElseThrow();
            var weapon = WeaponType.getByItemId(item.getItemId());
            assertTrue(weapon == entry.weaponA() || weapon == entry.weaponB());
            assertTrue(item.isAbleToEquip(bot.getGender(), bot.getLevel(), bot.getJob(), 0, plan.stats().str(),
                    plan.stats().dex(), plan.stats().intelligence(), plan.stats().luk(), 0, -1, 0, 0));
            assertEquals(plan, CrewBuild.spendUnallocated(bot).orElseThrow());
            assertEquals(totalAp, baseTotal(bot) + bot.getCharacterStat().getAp());
            assertEquals(totalSp, sp(bot));
            assertTrue(bot.getSkillLevel(entry.keySkill()) > 0, () -> "Missing priority skill for " + entry.job());
            for (var record : bot.getSkillManager().getSkillRecords()) {
                if (record.getSkillLevel() == 0) continue;
                assertTrue(JobConstants.isCorrectJobForSkillRoot(bot.getJob(), SkillConstants.getSkillRoot(record.getSkillId())));
                var info = SkillProvider.getSkillInfoById(record.getSkillId()).orElseThrow();
                var cap = SkillConstants.isSkillNeedMasterLevel(record.getSkillId())
                        ? Math.min(info.getMaxLevel(), record.getMasterLevel()) : info.getMaxLevel();
                assertTrue(record.getSkillLevel() <= cap);
                for (var req : info.getReqSkills().entrySet()) assertTrue(bot.getSkillLevel(req.getKey()) >= req.getValue());
            }
            System.out.printf("CREW-BUILD | %s | %d | %d/%d/%d/%d | %d | %d | %s (%d) | %d%n",
                    entry.job(), entry.level(), plan.stats().str(), plan.stats().dex(), plan.stats().intelligence(),
                    plan.stats().luk(), plan.apRemaining(), plan.spRemaining(), StringProvider.getItemName(item.getItemId()),
                    item.getItemId(), bot.getSkillLevel(entry.keySkill()));
            plan.accuracy().ifPresent(accuracy -> {
                System.out.printf("CREW-ACCURACY | level %d EVA %d | accuracy %d | hit %d/%d | extra DEX %d%n",
                        accuracy.target().level(), accuracy.target().avoidability(), accuracy.accuracy(),
                        accuracy.hitRate(), accuracy.goalHitRate(), accuracy.dexSpentForAccuracy());
            });
        }
    }

    @Test
    void spentSkillsAndBookCapsArePreservedAcrossRefreshes() {
        var bot = bot(Job.BOWMASTER, 150, true);
        var record = new SkillRecord(Bowman.SHARP_EYES_BM);
        record.setMasterLevel(5);
        record.setSkillLevel(2);
        bot.getSkillManager().addSkill(record);
        var sp = bot.getCharacterStat().getSp();
        assertTrue(sp.removeNonExtendSp(2));
        int before = sp(bot);
        CrewBuild.spendUnallocated(bot).orElseThrow();
        assertEquals(5, record.getSkillLevel());
        assertEquals(5, record.getMasterLevel());
        assertEquals(before, sp(bot));
        var repeat = CrewBuild.spendUnallocated(bot).orElseThrow();
        assertTrue(repeat.skillIncreases().isEmpty());
        assertEquals(5, record.getSkillLevel());
        assertEquals(before, sp(bot));
    }

    @Test
    void zeroMasteryDoesNotLearnABookGatedSkill() {
        var bot = bot(Job.BISHOP, 150, true);
        var locked = new SkillRecord(Magician.RESURRECTION);
        bot.getSkillManager().addSkill(locked);
        CrewBuild.spendUnallocated(bot).orElseThrow();
        assertEquals(0, locked.getMasterLevel());
        assertEquals(0, locked.getSkillLevel());
        assertTrue(bot.getSkillLevel(Magician.HEAL) > 0);
    }

    @Test
    void upgradeSuggestionsNeverReplaceExistingGearOrGrantItems() {
        var bot = bot(Job.BOWMASTER, 150, true);
        var inventory = bot.getInventoryManager();
        var weak = ItemProvider.getItemInfo(1452002).orElseThrow().createItem(bot.getNextItemSn());
        inventory.getEquipped().putItem(BodyPart.WEAPON.getValue(), weak);
        int target = CrewBuild.preview(bot).orElseThrow().weaponGoal();
        var strong = ItemProvider.getItemInfo(target).orElseThrow().createItem(bot.getNextItemSn());
        assertNotEquals(weak.getItemId(), strong.getItemId());
        assertTrue(inventory.addItem(strong).isPresent());
        var plan = CrewBuild.spendUnallocated(bot).orElseThrow();
        assertEquals(target, plan.ownedGearSuggestions().get(BodyPart.WEAPON));
        assertSame(weak, inventory.getEquipped().getItem(BodyPart.WEAPON.getValue()));
        assertEquals(1, inventory.getEquipInventory().getItems().size());
        weak.getEquipData().setIncPad((short) 500);
        assertFalse(CrewBuild.preview(bot).orElseThrow().ownedGearSuggestions().containsKey(BodyPart.WEAPON));
    }

    @Test
    void preservesExistingStatsAndRejectsHumanOrWrongTier() {
        var bot = bot(Job.HERMIT, 71, true);
        bot.getCharacterStat().setBaseDex((short) 180);
        bot.getCharacterStat().setAp((short) 1);
        var result = CrewBuild.spendUnallocated(bot).orElseThrow();
        assertEquals(180, result.stats().dex());
        assertEquals(5, result.stats().luk());
        var human = bot(Job.BISHOP, 150, false);
        assertTrue(CrewBuild.spendUnallocated(human).isEmpty());
        assertEquals(4, human.getCharacterStat().getBaseInt());
        assertTrue(CrewBuild.preview(bot(Job.BOWMASTER, 71, true)).isEmpty());
    }

    @Test
    void spendingAsTheBotLevelsPreservesPriorChoicesAndWaitsForActualPromotion() {
        var bot = bot(Job.MAGICIAN, 8, true);
        CrewBuild.spendUnallocated(bot).orElseThrow();
        while (bot.getLevel() < 30) {
            int points = sp(bot);
            bot.getCharacterStat().levelUp(bot.getBasicStat().getInt());
            assertEquals(points + 3, sp(bot));
            CrewBuild.spendUnallocated(bot).orElseThrow();
            assertEquals(points + 3, sp(bot));
        }
        assertTrue(bot.getSkillLevel(Magician.MAGIC_CLAW) > 0);
        assertEquals(0, bot.getSkillLevel(Magician.HEAL), "Level 30 alone is not Cleric");
        int claw = bot.getSkillLevel(Magician.MAGIC_CLAW);
        bot.getCharacterStat().setJob(Job.CLERIC.getJobId());
        bot.getCharacterStat().getSp().addNonExtendSp(1);
        CrewBuild.spendUnallocated(bot).orElseThrow();
        assertTrue(bot.getSkillLevel(Magician.HEAL) > 0);
        assertTrue(bot.getSkillLevel(Magician.MAGIC_CLAW) >= claw);
        assertEquals(0, bot.getSkillLevel(Magician.HOLY_SYMBOL));
    }

    @Test
    void increasedDexUsesNativeHitMathAndOnlySpendsWhatClosesTheGap() {
        var bot = bot(Job.CRUSADER, 71, true);
        var target = new CrewAccuracy.Target(71, 100);
        var before = baseTotal(bot) + bot.getCharacterStat().getAp();
        var plan = CrewBuild.spendUnallocated(bot, target).orElseThrow();
        var estimated = plan.accuracy().orElseThrow();
        assertTrue(estimated.dexSpentForAccuracy() > 0);
        assertTrue(estimated.meetsGoal());
        assertEquals(100, estimated.hitRate());
        assertEquals(before, baseTotal(bot) + bot.getCharacterStat().getAp());
        var weapon = ItemProvider.getItemInfo(plan.weaponGoal()).orElseThrow();
        bot.getInventoryManager().getEquipped().putItem(BodyPart.WEAPON.getValue(),
                weapon.createItem(bot.getNextItemSn(), 1, ItemVariationOption.NONE));
        bot.updatePassiveSkillData();
        bot.validateStat();
        assertEquals(estimated.accuracy(), CalcDamage.getAcc(bot));
        assertEquals(estimated.hitRate(), CalcDamage.calcAccR(bot, target.avoidability(), target.level()));
        bot.getCharacterStat().setBaseDex((short) (plan.stats().dex() - 1));
        bot.updatePassiveSkillData();
        bot.validateStat();
        assertTrue(CalcDamage.calcAccR(bot, target.avoidability(), target.level()) < estimated.hitRate());
        System.out.printf("CREW-STRESS | %s | DEX %d | accuracy %d | hit %d%%%n",
                StringProvider.getItemName(weapon.getItemId()), plan.stats().dex(), estimated.accuracy(), estimated.hitRate());
    }

    @Test
    void equippedAccuracyReplacesTheNeedForPermanentDexButTemporaryBuffsDoNot() {
        var bot = bot(Job.CRUSADER, 71, true);
        var target = new CrewAccuracy.Target(71, 100);
        var baseline = CrewBuild.preview(bot, target).orElseThrow();
        var buff = kinoko.world.user.stat.CharacterTemporaryStat.ACC;
        bot.setTemporaryStat(buff, kinoko.world.user.stat.TemporaryStatOption.of(100, 0, 10000));
        assertEquals(baseline, CrewBuild.preview(bot, target).orElseThrow());
        var glove = ItemProvider.getItemInfo(1082002).orElseThrow().createItem(bot.getNextItemSn());
        glove.getEquipData().setIncAcc((short) 100);
        bot.getInventoryManager().getEquipped().putItem(BodyPart.GLOVES.getValue(), glove);
        var equipped = CrewBuild.preview(bot, target).orElseThrow();
        assertTrue(equipped.stats().dex() < baseline.stats().dex());
        assertEquals(0, equipped.accuracy().orElseThrow().dexSpentForAccuracy());
    }

    @Test
    void higherLevelPenaltyAndOutlierAvoidabilityNeverSpendBeyondTheAccuracyCap() {
        var bot = bot(Job.CRUSADER, 71, true);
        var target = new CrewAccuracy.Target(76, 100);
        var plan = CrewBuild.preview(bot, target).orElseThrow();
        assertEquals(75, plan.accuracy().orElseThrow().hitRate());
        assertEquals(75, plan.accuracy().orElseThrow().goalHitRate());
        var outlier = CrewBuild.preview(bot, new CrewAccuracy.Target(71, 900)).orElseThrow();
        assertFalse(outlier.accuracy().orElseThrow().meetsGoal());
        assertTrue(outlier.stats().dex() <= 71);
        var impossible = CrewBuild.preview(bot, new CrewAccuracy.Target(100, 100)).orElseThrow();
        assertEquals(0, impossible.accuracy().orElseThrow().hitRate());
        assertEquals(0, impossible.accuracy().orElseThrow().dexSpentForAccuracy());
    }

    @Test
    void realFieldMonsterCanOverrideTheOrdinaryLevelBenchmark() {
        var bot = bot(Job.CRUSADER, 71, true);
        var everyday = CrewBuild.preview(bot).orElseThrow();
        var target = CrewAccuracy.monster(9420535).orElseThrow(); // Jester Scarlion.
        assertTrue(target.avoidability() > everyday.accuracy().orElseThrow().target().avoidability());
        var specialized = CrewBuild.preview(bot, target).orElseThrow();
        assertTrue(specialized.stats().dex() > everyday.stats().dex());
        assertFalse(specialized.accuracy().orElseThrow().meetsGoal());
        var baseline = everyday.accuracy().orElseThrow();
        var hard = specialized.accuracy().orElseThrow();
        System.out.printf("CREW-FIELD | %s (Lv %d, EVA %d) %d%% at DEX %d | %s (Lv %d, EVA %d) %d%% at DEX %d%n",
                StringProvider.getMobName(baseline.target().mobId()), baseline.target().level(), baseline.target().avoidability(),
                baseline.hitRate(), everyday.stats().dex(), StringProvider.getMobName(hard.target().mobId()),
                hard.target().level(), hard.target().avoidability(), hard.hitRate(), specialized.stats().dex());
    }

    private record Example(Job job, int level, int keySkill, WeaponType weaponA, WeaponType weaponB) {}
    private static int sp(User user) {
        return user.getCharacterStat().getSp().getNonExtendSp()
                + user.getSkillManager().getSkillRecords().stream().mapToInt(SkillRecord::getSkillLevel).sum();
    }
    private static int baseTotal(User user) {
        var cs = user.getCharacterStat();
        return cs.getBaseStr() + cs.getBaseDex() + cs.getBaseInt() + cs.getBaseLuk();
    }

    private User bot(Job job, int level, boolean automated) {
        int id = 746000 + channels.size();
        var channel = new CrewChannel(null);
        channels.add(channel);
        var client = new Client(null, channel, automated);
        var data = KpqCrewPreparation.create(id, id, "Build" + id, KpqCrewPreparation.Role.SWORD, 10, 104000000);
        var cs = data.getCharacterStat();
        cs.setJob(job.getJobId());
        cs.setLevel((short) level);
        cs.setBaseStr((short) 4);
        cs.setBaseDex((short) 4);
        cs.setBaseInt((short) 4);
        cs.setBaseLuk((short) 4);
        cs.setAp((short) (StatConstants.getSumAp(level, job.getJobId(), cs.getSubJob()) - 16));
        int tier = JobConstants.getJobLevel(job.getJobId());
        int first = job.getJobId() / 100 == 2 ? 8 : 10;
        cs.getSp().setNonExtendSp(3 * (level - first) + 1 + Math.min(2, Math.max(0, tier - 1)) + (tier == 4 ? 3 : 0));
        data.setSkillManager(new SkillManager());
        var bot = new User(client, data);
        client.setUser(bot);
        bot.setField(field);
        bot.updatePassiveSkillData();
        bot.validateStat();
        return bot;
    }
}
