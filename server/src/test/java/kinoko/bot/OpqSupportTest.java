package kinoko.bot;

import kinoko.provider.*;
import kinoko.script.party.OrbisPQ;
import kinoko.server.field.*;
import kinoko.server.node.*;
import kinoko.world.field.Field;
import kinoko.world.job.explorer.Thief;
import kinoko.world.user.*;
import org.junit.jupiter.api.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static kinoko.bot.KpqCrewPreparation.Role.*;
import static kinoko.world.user.stat.CharacterTemporaryStat.*;
import static org.junit.jupiter.api.Assertions.*;

class OpqSupportTest {
    @BeforeAll static void providers() {
        MapProvider.initialize(); ItemProvider.initialize(); SkillProvider.initialize();
        MobProvider.initialize(); NpcProvider.initialize(); ReactorProvider.initialize(); StringProvider.initialize();
    }

    @Test void existingCrewCastsNativeBuffsAndRecastsHasteForHumanInEmptyRoom() throws Exception {
        var instance = new Instance(19, OrbisPQ.EXIT, null, Instant.now().plusSeconds(3600));
        var storage = InstanceFieldStorage.from(instance, List.of(MapProvider.getMapInfo(OrbisPQ.CENTER).orElseThrow()));
        instance.setFieldStorage(storage);
        instance.setVariable("opq", "1");
        instance.setVariable("party_id", "14");
        instance.setVariable("roster", "901");
        var field = storage.getFieldById(OrbisPQ.CENTER).orElseThrow();
        // The real OPQ initializer removes the native Center Tower mob on entry.
        field.setMobSpawn(false);
        var initial = new ArrayList<kinoko.world.field.mob.Mob>();
        field.getMobPool().forEach(initial::add);
        for (var mob : initial) field.getMobPool().removeMob(mob, kinoko.world.field.mob.MobLeaveType.ETC);
        instance.setVariable("awarded_" + OrbisPQ.ROOM_PIECES.get(OrbisPQ.MUSIC), "1");
        var channels = new ArrayList<CrewChannel>();
        var members = new ArrayList<LpqRun.Member>();
        try {
            var leader = user(field, channels, 901, SWORD, false, 14, 0);
            instance.addUser(leader);
            var outsider = user(field, channels, 910, SWORD, false, 15, 0);
            var roster = List.of(SWORD, MAGE, ARCHER, THIEF, PIRATE);
            for (var role : roster) {
                var bot = user(field, channels, 902 + role.ordinal(), role, true, 14, role.ordinal() + 1);
                // Exercise migration from the actual shipped preparation, then repeat entry.
                LpqCrewPreparation.equip(bot, role, OrbisPQ.MIN_LEVEL, "party3_enter", 2013000);
                int points = totalPoints(bot, role);
                OpqCrewPreparation.equip(bot, role);
                OpqCrewPreparation.equip(bot, role);
                assertEquals(points, totalPoints(bot, role), role.toString());
                int attack = OpqCrewPreparation.combatSkill(role);
                assertTrue(bot.getSkillLevel(attack) >= 10, role + " attack");
                if (role == ARCHER) assertEquals(1, bot.getSkillLevel(kinoko.world.job.explorer.Bowman.SOUL_ARROW_BM));
                if (role == THIEF) {
                    assertEquals(13, bot.getSkillLevel(Thief.HASTE_SHAD));
                    assertTrue(bot.getSkillLevel(Thief.DAGGER_BOOSTER) >= 6);
                    assertEquals(30, bot.getSkillLevel(Thief.SAVAGE_BLOW));
                }
                instance.addUser(bot);
                members.add(new LpqRun.Member(bot, role));
            }
            assertTrue(field.getMobPool().isEmpty());
            var run = new OpqRun(leader, members);
            long now = System.currentTimeMillis();
            for (int tick = 0; tick < 3; tick++) run.update(now + tick * 1000);
            assertTrue(leader.getSecondaryStat().hasOption(Speed), "Haste");
            assertTrue(leader.getSecondaryStat().hasOption(Jump), "Haste jump");
            assertTrue(leader.getSecondaryStat().hasOption(PAD), "Rage");
            assertTrue(leader.getSecondaryStat().hasOption(MAD), "Meditation");
            assertFalse(leader.getSecondaryStat().getOption(Booster).nOption != 0, "Boosters stay on the caster");
            assertFalse(outsider.getSecondaryStat().hasOption(Speed), "Haste stays in the party");
            for (var member : members) {
                assertEquals(member.role() != MAGE, member.user().getSecondaryStat().getOption(Booster).nOption != 0, member.role().toString());
                if (member.role() == ARCHER) assertTrue(member.user().getSecondaryStat().hasOption(SoulArrow));
            }
            leader.resetTemporaryStat(Thief.HASTE_SHAD);
            assertFalse(leader.getSecondaryStat().hasOption(Speed));
            run.update(now + 4000);
            assertTrue(leader.getSecondaryStat().hasOption(Speed), "Haste should return after manual cancellation");
        } finally {
            members.forEach(member -> CrewMotion.cancel(member.user()));
            storage.clear();
            channels.forEach(CrewChannel::finishAndReleaseAll);
        }
    }

    @Test void lobbyBuffsWaitForMembershipAndReapplyBeforeEntry() throws Exception {
        var lobby = new Field(null, MapProvider.getMapInfo(OrbisPQ.LOBBY).orElseThrow());
        var channels = new ArrayList<CrewChannel>();
        try {
            var leader = user(lobby, channels, 901, SWORD, false, 14, 0);
            var bandit = user(lobby, channels, 902, THIEF, true, 15, 1);
            var mage = user(lobby, channels, 903, MAGE, true, 14, 2);
            var outsider = user(lobby, channels, 910, SWORD, false, 15, 0);
            OpqCrewPreparation.equip(bandit, THIEF);
            OpqCrewPreparation.equip(mage, MAGE);
            var run = new OpqRun(leader, List.of(new LpqRun.Member(bandit, THIEF), new LpqRun.Member(mage, MAGE)));
            long now = System.currentTimeMillis();
            run.update(now);
            assertFalse(leader.getSecondaryStat().hasOption(Speed));
            assertFalse(bandit.getSecondaryStat().hasOption(Speed));
            assertFalse(outsider.getSecondaryStat().hasOption(Speed));
            assertTrue(mage.getSecondaryStat().hasOption(MagicGuard));
            bandit.setPartyInfo(new PartyInfo(14, 1, false));
            leader.setX(5000);
            run.update(now + 1000);
            assertTrue(bandit.getSecondaryStat().hasOption(Speed));
            assertFalse(leader.getSecondaryStat().hasOption(Speed), "Must be in range");
            leader.setX(0);
            run.update(now + 2000);
            assertTrue(leader.getSecondaryStat().hasOption(Speed));
            leader.resetTemporaryStat(Thief.HASTE_SHAD);
            assertFalse(leader.getSecondaryStat().hasOption(Speed));
            run.update(now + 3000);
            assertTrue(leader.getSecondaryStat().hasOption(Speed));
            assertTrue(leader.getSecondaryStat().hasOption(MAD));
            assertFalse(outsider.getSecondaryStat().hasOption(Speed));
        } finally {
            lobby.getFieldEventFuture().cancel(true);
            channels.forEach(CrewChannel::finishAndReleaseAll);
        }
    }

    @Test void fighterAndBrawlerUseSecondJobAttacksAgainstMonsters() throws Exception {
        var field = new Field(null, MapProvider.getMapInfo(OrbisPQ.GARDEN).orElseThrow());
        var channels = new ArrayList<CrewChannel>();
        try {
            int id=950;
            for (var role : List.of(SWORD,PIRATE)) {
                var bot=user(field,channels,id++,role,true,14,0);
                bot.getClient().setAccount(new Account(id,"opq_build_"+id));
                OpqCrewPreparation.equip(bot,role);
                int skill=role==SWORD?kinoko.world.job.explorer.Warrior.GROUND_SMASH_HERO
                        :kinoko.world.job.explorer.Pirate.DOUBLE_UPPERCUT;
                assertEquals(skill, OpqCrewPreparation.combatSkill(role));
                var point=field.getPortalByName("sp").orElseThrow();
                var floor=field.getFootholdBelow(point.getX(),point.getY()-8).orElseThrow();
                int x=point.getX(),y=floor.getYFromX(x);
                bot.setX(x);bot.setY(y);bot.setFoothold(floor.getSn());
                var mob=new kinoko.world.field.mob.Mob(MobProvider.getMobTemplate(9300180).orElseThrow(),null,x+24,y,floor.getSn());
                field.getMobPool().addMob(mob);
                int mp=bot.getMp(),hp=mob.getHp();
                int cost=SkillProvider.getSkillInfoById(skill).orElseThrow().getMpCon(bot,bot.getSkillLevel(skill));
                assertTrue(cost>0);
                assertTrue(CrewActions.opqAttack(bot,mob,role),role.toString());
                assertTrue(mob.getHp()<hp);
                assertEquals(cost,mp-bot.getMp());
            }
        } finally {
            field.getFieldEventFuture().cancel(false);
            channels.forEach(CrewChannel::finishAndReleaseAll);
        }
    }

    private static int totalPoints(User bot, KpqCrewPreparation.Role role) {
        return bot.getCharacterStat().getSp().getNonExtendSp() + bot.getSkillManager().getSkillRecords().stream()
                .filter(record -> record.getSkillId() / 10000 >= role.job.getJobId())
                .mapToInt(record -> record.getSkillLevel()).sum();
    }

    private static User user(Field field, List<CrewChannel> channels, int id,
                             KpqCrewPreparation.Role role, boolean bot, int party, int slot) throws Exception {
        var channel = new CrewChannel(packet -> {});
        channels.add(channel);
        var node = new ChannelServerNode(0, 0);
        var future = ChannelServerNode.class.getDeclaredField("centralClientFuture");
        future.setAccessible(true);
        future.set(node, new io.netty.channel.DefaultChannelPromise(channel));
        var client = new Client(node, channel, bot);
        var data = KpqCrewPreparation.create(1, id, "Opq" + id, role, 30, OrbisPQ.LOBBY);
        var user = new User(client, data);
        client.setUser(user);
        user.setField(field);
        user.setPartyInfo(new PartyInfo(party, slot, slot == 0));
        field.getUserPool().addUser(user);
        return user;
    }
}
