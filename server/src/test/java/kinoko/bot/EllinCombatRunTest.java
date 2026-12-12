package kinoko.bot;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EllinCombatRunTest {
    @Test void puzzleRoomHealsSwordAndLetsArcherCollectThePoison() {
        kinoko.provider.MapProvider.initialize();
        kinoko.provider.ItemProvider.initialize();
        kinoko.provider.SkillProvider.initialize();
        kinoko.provider.MobProvider.initialize();
        kinoko.provider.NpcProvider.initialize();
        kinoko.provider.ReactorProvider.initialize();
        var instance = new kinoko.server.field.Instance(170, 300030100, null, java.time.Instant.now().plusSeconds(60));
        instance.setVariable("ellin_preview", "1");
        instance.setVariable("ellin_party", "70");
        var storage = kinoko.server.field.InstanceFieldStorage.from(instance,
                java.util.List.of(kinoko.provider.MapProvider.getMapInfo(930000200).orElseThrow()));
        instance.setFieldStorage(storage);
        var field = storage.getFieldById(930000200).orElseThrow();
        var role = KpqCrewPreparation.Role.SWORD;
        var leader = testUser(700, role, field, true);
        var bot = testUser(701, role, field, false);
        var archerRole = KpqCrewPreparation.Role.ARCHER;
        var archer = testUser(702, archerRole, field, false);
        archer.getCharacterStat().setJob(kinoko.world.job.Job.HUNTER.getJobId());
        try {
            var sp = field.getPortalByName("sp").orElseThrow();
            var y = field.getFootholdBelow(sp.getX(), sp.getY()).orElseThrow().getYFromX(sp.getX());
            archer.setX(sp.getX());
            archer.setY(y);
            var poison = kinoko.script.party.EllinPoisonStage.DILUTED;
            var poisonItem = kinoko.provider.ItemProvider.getItemInfo(poison).orElseThrow()
                    .createItem(archer.getNextItemSn(), 1, kinoko.world.item.ItemVariationOption.NORMAL);
            var drop = kinoko.world.field.drop.Drop.item(kinoko.world.field.drop.DropOwnType.PARTYOWN, archer, poisonItem, archer.getPartyId());
            field.getDropPool().addDrop(drop, kinoko.world.field.drop.DropEnterType.CREATE, archer.getX(), y - 8, 0);
            var potion = kinoko.provider.ItemProvider.getItemInfo(KpqCrewPreparation.GINGER_ALE).orElseThrow()
                    .createItem(bot.getNextItemSn(), 1, kinoko.world.item.ItemVariationOption.NORMAL);
            assertTrue(bot.getInventoryManager().addItem(potion).isPresent());
            bot.setHp(1);
            new EllinCombatRun(leader, java.util.List.of(new EllinCombatRun.Member(bot, role), new EllinCombatRun.Member(archer, archerRole))).update();
            assertEquals(1, archer.getInventoryManager().getItemCount(poison));
            assertEquals(0, bot.getInventoryManager().getItemCount(poison));
            assertTrue(bot.getHp() > 1, () -> "map options=" + field.getMapInfo().getAllowedItems() + ", hp=" + bot.getHp() + ", max=" + bot.getMaxHp() + ", potions=" + bot.getInventoryManager().getItemCount(KpqCrewPreparation.GINGER_ALE));
            assertEquals(0, bot.getInventoryManager().getItemCount(KpqCrewPreparation.GINGER_ALE));
        } finally {
            storage.clear();
            ((CrewChannel) leader.getClient().getChannel()).finishAndReleaseAll();
            ((CrewChannel) bot.getClient().getChannel()).finishAndReleaseAll();
            ((CrewChannel) archer.getClient().getChannel()).finishAndReleaseAll();
        }
    }

    private static kinoko.world.user.User testUser(int id, KpqCrewPreparation.Role role,
                                                  kinoko.world.field.Field field, boolean leader) {
        var channel = new CrewChannel(null);
        var client = new kinoko.server.node.Client(null, channel, !leader);
        var data = KpqCrewPreparation.create(70, id, "EllinHealth" + id, role);
        var user = new kinoko.world.user.User(client, data);
        client.setUser(user);
        user.setPartyInfo(new kinoko.world.user.PartyInfo(70, id - 700, leader));
        user.setField(field);
        user.validateStat();
        field.getUserPool().addUser(user);
        return user;
    }

    @Test void namesAllStagesAndDoesNotAnnounceInTheLobby() {
        assertNull(EllinCombatRun.stageHint(300030100));
        for (int id : new int[]{930000000,930000100,930000200,930000300,930000400,930000500,930000600,930000700,930000800}) {
            assertTrue(EllinCombatRun.stageHint(id).startsWith("EPQ: "));
        }
        assertTrue(EllinCombatRun.stageHint(930000200).contains("four Diluted Poisons"));
        assertTrue(EllinCombatRun.stageHint(930000200).contains("Sword will lure"));
        assertTrue(EllinCombatRun.stageHint(930000200).contains("Archer will deliver"));
        assertTrue(EllinCombatRun.stageHint(930000500).contains("Leader, pick it up"));
        assertTrue(EllinCombatRun.stageHint(930000400).contains("20 Sprights"));
    }

    @Test void onlyDedicatedCombatPhasesCanBeAttackedAutomatically() {
        assertTrue(EllinCombatRun.isTarget(930000100, 9300172));
        assertFalse(EllinCombatRun.isCombatStage(930000200));
        assertFalse(EllinCombatRun.isTarget(930000200, 9300173), "do not kill bugs before luring to the poison tree");
        assertFalse(EllinCombatRun.isTarget(930000400, 9300175), "sprights must not be killed by regular combat");
        for (int form=9300180; form<=9300182; form++) assertTrue(EllinCombatRun.isTarget(930000600, form));
        assertFalse(EllinCombatRun.isTarget(930000600, 9300183));
        assertTrue(EllinCrewService.ownsCrewAccount("otono_ellin_archer_1", KpqCrewPreparation.Role.ARCHER));
        assertFalse(EllinCrewService.ownsCrewAccount("otono_hpq_archer_1", KpqCrewPreparation.Role.ARCHER));
        assertFalse(EllinCrewService.ownsCrewAccount("MyArcher", KpqCrewPreparation.Role.ARCHER));
    }
}
