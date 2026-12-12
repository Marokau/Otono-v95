package kinoko.bot;

import kinoko.packet.user.ChatType;
import kinoko.server.header.OutHeader;
import kinoko.server.packet.NioBufferInPacket;
import kinoko.world.user.CharacterData;
import kinoko.world.user.User;
import kinoko.world.user.stat.CharacterStat;
import kinoko.world.user.stat.CharacterTemporaryStat;
import kinoko.world.user.PartyInfo;
import kinoko.world.job.explorer.*;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static kinoko.script.party.HerbTownPQ.*;

class HerbCrewChatTest {
    @Test void dedicatedRosterFillsSixSlotsAndAllowsTheIntendedJobUpgrade() {
        assertEquals(75, HerbCrewService.LEVEL);
        assertEquals(6, 1 + HerbCrewService.ROLES.size());
        assertTrue(HerbCrewService.supportedCrewJob(KpqCrewPreparation.Role.THIEF, kinoko.world.job.Job.HERMIT.getJobId()));
        assertEquals(5, new java.util.HashSet<>(HerbCrewService.ROLES).size());
        var mage = KpqCrewPreparation.Role.MAGE;
        assertTrue(HerbCrewService.supportedCrewJob(mage, kinoko.world.job.Job.MAGICIAN.getJobId()));
        assertTrue(HerbCrewService.supportedCrewJob(mage, kinoko.world.job.Job.WIZARD_IL.getJobId()));
        assertTrue(!HerbCrewService.supportedCrewJob(mage, kinoko.world.job.Job.WIZARD_FP.getJobId()));
    }

    @Test void allFiveBotsEquipUsableLevel75WeaponsAndNativeAttacks() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.isRegularFile(
                java.nio.file.Path.of(kinoko.server.ServerConfig.WZ_DIRECTORY, "Map.wz")));
        kinoko.provider.MapProvider.initialize();
        kinoko.provider.ItemProvider.initialize();
        kinoko.provider.StringProvider.initialize();
        kinoko.provider.SkillProvider.initialize();
        kinoko.provider.NpcProvider.initialize();
        kinoko.provider.MobProvider.initialize();
        kinoko.provider.RewardProvider.initialize();
        var field = new kinoko.world.field.Field(null, kinoko.provider.MapProvider.getMapInfo(HEAD).orElseThrow());
        try {
            for (var role : HerbCrewService.ROLES) {
                var channel = new CrewChannel(null);
                try {
                    var node = new kinoko.server.node.ChannelServerNode(0, 0);
                    var central = node.getClass().getDeclaredField("centralClientFuture");
                    central.setAccessible(true);
                    central.set(node, new io.netty.channel.DefaultChannelPromise(channel));
                    var client = new kinoko.server.node.Client(node, channel, true);
                    int id = 600 + role.ordinal();
                    client.setAccount(new kinoko.world.user.Account(id, "herb_gear_test"));
                    var data = KpqCrewPreparation.create(id, id, "Herb" + role.label, role, 58, LOBBY);
                    var bot = new User(client, data);
                    client.setUser(bot);
                    bot.setField(field);
                    HerbCrewService.equip(bot, role);
                    assertEquals(75, bot.getLevel());
                    var weapon = bot.getInventoryManager().getEquipped().getItem(kinoko.world.item.BodyPart.WEAPON.getValue());
                    assertNotNull(weapon, role.name());
                    var info = kinoko.provider.ItemProvider.getItemInfo(weapon.getItemId()).orElseThrow();
                    assertTrue(info.getReqLevel() <= 75);
                    assertTrue(bot.getInventoryManager().getItemCount(KpqCrewPreparation.GINGER_ALE) > 0);
                    if (role == KpqCrewPreparation.Role.THIEF) {
                        assertEquals(kinoko.world.job.Job.HERMIT.getJobId(), bot.getJob());
                        assertEquals(kinoko.world.item.WeaponType.THROWINGGLOVE,
                                kinoko.world.item.WeaponType.getByItemId(weapon.getItemId()));
                        assertTrue(bot.getInventoryManager().getItemCount(CrewSupplies.ILBI) > 0);
                        assertTrue(bot.getSkillLevel(kinoko.world.job.explorer.Thief.AVENGER) > 0);
                        assertTrue(bot.getSkillLevel(kinoko.world.job.explorer.Thief.SHADOW_PARTNER_NL) > 0);
                    } else {
                        assertEquals(HerbCrewService.combatJob(role).getJobId(), bot.getJob());
                    }
                    for (int skill : HerbCrewRun.attackOrder(role, false, true)) {
                        assertTrue(bot.getSkillLevel(skill) > 0, role + " missing crowd skill " + skill);
                    }
                    for (int skill : HerbCrewRun.attackOrder(role, true, false)) {
                        assertTrue(bot.getSkillLevel(skill) > 0, role + " missing boss skill " + skill);
                    }
                    if (role == KpqCrewPreparation.Role.MAGE) {
                        assertTrue(bot.getSkillLevel(kinoko.world.job.explorer.Magician.THUNDER_BOLT) > 0);
                    }
                    var spawn = field.getMapInfo().getLifeInfos().stream()
                            .filter(life -> life.getTemplateId() == 9300114).findFirst().orElseThrow();
                    var floor = field.getFootholdBelow(spawn.getX(), spawn.getY() - 20).orElseThrow();
                    int x = spawn.getX(), y = floor.getYFromX(x);
                    bot.setX(x); bot.setY(y); bot.setFoothold(floor.getSn());
                    field.getUserPool().addUser(bot);
                    verifySupport(role, bot, node, field);
                    int direction = x + 55 < floor.getX2() ? 1 : -1;
                    var template = kinoko.provider.MobProvider.getMobTemplate(9300114).orElseThrow();
                    var mob = new kinoko.world.field.mob.Mob(template, null, x + 45 * direction, y, floor.getSn());
                    var second = new kinoko.world.field.mob.Mob(template, null, x + 52 * direction, y, floor.getSn());
                    field.getMobPool().addMob(mob); field.getMobPool().addMob(second);
                    int before = mob.getHp();
                    if (role == KpqCrewPreparation.Role.THIEF) {
                        var claw = new CrewClawCombat(bot);
                        long now = System.currentTimeMillis();
                        assertEquals(CrewClawCombat.Result.SHADOW_PARTNER, claw.tick(now, mob, java.util.List.of(mob, second)));
                        assertEquals(CrewClawCombat.Result.SHOT, claw.tick(now + 1000, mob, java.util.List.of(mob, second)));
                    } else {
                        int chosen = HerbCrewRun.attackOrder(role, false, false)[0];
                        assertTrue(CrewActions.skillAttack(bot, mob, role, chosen,
                                target -> HerbCrewRun.legitimateTarget(HEAD, target.getTemplateId())),
                                role + " could not use " + chosen + " against a nearby pirate");
                    }
                    long end = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
                    while (mob.getHp() == before && System.nanoTime() < end) Thread.sleep(10);
                    assertTrue(mob.getHp() < before, role + " did not damage the pirate");
                    if (mob.getHp() > 0) field.getMobPool().removeMob(mob, kinoko.world.field.mob.MobLeaveType.ETC);
                    if (second.getHp() > 0) field.getMobPool().removeMob(second, kinoko.world.field.mob.MobLeaveType.ETC);
                    field.getUserPool().removeUser(bot);
                } finally { channel.finishAndReleaseAll(); }
            }
        } finally { field.getFieldEventFuture().cancel(true); }
    }

    private static void verifySupport(KpqCrewPreparation.Role role, User bot,
                                      kinoko.server.node.ChannelServerNode node,
                                      kinoko.world.field.Field field) {
        int partySkill = switch(role) {
            case SWORD -> Warrior.RAGE;
            case MAGE -> Magician.MEDITATION_IL;
            case THIEF -> Thief.HASTE_NL;
            default -> 0;
        };
        int booster = switch(role) {
            case SWORD -> Warrior.WEAPON_BOOSTER_HERO;
            case MAGE -> Magician.SPELL_BOOSTER_IL;
            case THIEF -> Thief.CLAW_BOOSTER;
            case ARCHER -> Bowman.BOW_BOOSTER;
            case PIRATE -> Pirate.KNUCKLE_BOOSTER;
        };
        var stat = switch(role) {
            case SWORD -> CharacterTemporaryStat.PAD;
            case MAGE -> CharacterTemporaryStat.MAD;
            case THIEF -> CharacterTemporaryStat.Speed;
            default -> null;
        };
        var channel = new CrewChannel(null);
        var client = new kinoko.server.node.Client(node, channel, false);
        client.setAccount(new kinoko.world.user.Account(650, "herb_leader_test"));
        var data = KpqCrewPreparation.create(650, 650, "HerbLeader", KpqCrewPreparation.Role.SWORD, 75, LOBBY);
        var human = new User(client, data);
        client.setUser(human);
        human.setField(field);
        human.setX(bot.getX()); human.setY(bot.getY());
        human.setPartyInfo(new PartyInfo(7, 1, true));
        human.validateStat(); human.setHp(human.getMaxHp());
        bot.setPartyInfo(new PartyInfo(7, 2, false));
        field.getUserPool().addUser(human);
        try {
            var support = new CrewSupport(bot);
            if (partySkill != 0) {
                assertTrue(bot.getSkillLevel(partySkill) > 0, role + " lacks party buff");
                assertEquals(partySkill, HerbCrewRun.castSupport(support, 1000).skillId());
                assertEquals(partySkill, human.getSecondaryStat().getOption(stat).rOption);
                assertFalse(HerbCrewRun.castSupport(support, 1250).cast());
            }
            assertTrue(bot.getSkillLevel(booster) > 0, role + " lacks booster");
            assertEquals(booster, HerbCrewRun.castSupport(support, 2000).skillId());
            assertEquals(booster, bot.getSecondaryStat().getOption(CharacterTemporaryStat.Booster).rOption);
            assertEquals(0, human.getSecondaryStat().getOption(CharacterTemporaryStat.Booster).rOption);
            assertFalse(HerbCrewRun.castSupport(support, 3000).cast());
            bot.setMp(bot.getMaxMp());
        } finally {
            field.getUserPool().removeUser(human);
            channel.finishAndReleaseAll();
        }
    }

    @Test void allSixStagesAndRewardRoomHaveDistinctNamedGuidance() {
        var rooms = new int[]{APPROACH, HEAD, DECK_ONE, DECK_TWO, KEYS, BOSS, REWARD};
        var labels = new String[]{"Jar Room:", "Ship's Head:", "Deck I:", "Deck II:", "Key Room:", "Captain's Room:", "Rewards:"};
        for (int i = 0; i < rooms.length; i++) {
            assertTrue(HerbCrewRun.stageIntro(rooms[i]).startsWith("PPQ: " + labels[i]));
        }
        assertNull(HerbCrewRun.stageIntro(LOBBY));
    }

    @Test void guidanceUsesTheSameNamedCompanionChatPacketAsKerning() {
        var data = new CharacterData(7);
        var stat = new CharacterStat();
        stat.setId(42);
        stat.setName("HerbGuide");
        data.setCharacterStat(stat);
        var guide = new User(null, data);
        var packet = HerbCrewRun.crewChat(guide, "Talk to Guon.");
        assertArrayEquals(CrewActions.partyChatPacket(guide, "Talk to Guon.").getData(), packet.getData());
        var in = new NioBufferInPacket(packet.getData());
        assertEquals(OutHeader.UserChat.getValue(), in.decodeShort());
        assertEquals(42, in.decodeInt());
        assertEquals(ChatType.GROUPPARTY.getValue(), in.decodeByte());
        assertEquals("Talk to Guon.", in.decodeString());
        assertEquals(0, in.decodeByte(), "show in chat, not balloon only");
    }
}
