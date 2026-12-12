package kinoko.bot;

import io.netty.channel.DefaultChannelPromise;
import kinoko.provider.*;
import kinoko.script.party.EllinForestPQ;
import kinoko.server.node.ChannelServerNode;
import kinoko.server.node.Client;
import kinoko.world.field.Field;
import kinoko.world.field.mob.Mob;
import kinoko.world.item.BodyPart;
import kinoko.world.job.explorer.Bowman;
import kinoko.world.job.explorer.Pirate;
import kinoko.world.job.explorer.Warrior;
import kinoko.world.user.Account;
import kinoko.world.user.PartyInfo;
import kinoko.world.user.User;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class EllinCrewPreparationTest {
    @Test void legacyLevelFiftyCrewAdvancesOnceAndUsesLearnedAttacks() throws Exception {
        MapProvider.initialize(); ItemProvider.initialize(); SkillProvider.initialize(); MobProvider.initialize();
        NpcProvider.initialize(); ReactorProvider.initialize(); StringProvider.initialize(); RewardProvider.initialize();
        var lobby = new Field(null, MapProvider.getMapInfo(EllinForestPQ.LOBBY).orElseThrow());
        var bossRoom = new Field(null, MapProvider.getMapInfo(930000600).orElseThrow());
        var wire = new CrewChannel(null);
        var server = new ChannelServerNode(0,0);
        var central = ChannelServerNode.class.getDeclaredField("centralClientFuture");
        central.setAccessible(true); central.set(server, new DefaultChannelPromise(wire));
        int id = 980;
        try {
            for (var role : List.of(KpqCrewPreparation.Role.SWORD,KpqCrewPreparation.Role.ARCHER,KpqCrewPreparation.Role.PIRATE)) {
                var channel = new CrewChannel(null);
                try {
                    var client = new Client(server, channel, true);
                    client.setAccount(new Account(id,"ellin_prep_"+id));
                    var data = KpqCrewPreparation.create(id,id,"EllinPrep"+id,role,50,EllinForestPQ.LOBBY);
                    var user = new User(client,data); client.setUser(user);
                    user.setField(lobby);
                    user.setPartyInfo(new PartyInfo(97,0,true));
                    int beforeSp = user.getCharacterStat().getSp().getNonExtendSp();
                    int beforeLearned = learned(user, role);
                    EllinCrewPreparation.equip(user, role);
                    int afterSp = user.getCharacterStat().getSp().getNonExtendSp();
                    int afterLearned = learned(user,role);
                    assertEquals(EllinCrewPreparation.job(role).getJobId(), user.getJob());
                    assertEquals(50,user.getLevel());
                    assertTrue(EllinCrewPreparation.matchesJob(user.getJob(),role));
                    assertTrue(EllinCrewPreparation.matchesJob(role.job.getJobId(),role));
                    assertTrue(afterSp >= 0);
                    assertEquals(beforeSp + beforeLearned + 1, afterSp + afterLearned);
                    int skill = EllinCrewPreparation.attackSkill(role);
                    assertTrue(user.getSkillLevel(skill) >= 15, () -> role+" attack rank="+user.getSkillLevel(skill));
                    int booster = switch(role) {
                        case SWORD -> Warrior.WEAPON_BOOSTER_HERO;
                        case ARCHER -> Bowman.BOW_BOOSTER;
                        case PIRATE -> Pirate.KNUCKLE_BOOSTER;
                        default -> throw new AssertionError(role);
                    };
                    assertTrue(user.getSkillLevel(booster) >= 6);
                    if (role == KpqCrewPreparation.Role.SWORD) {
                        assertTrue(user.getSkillLevel(Warrior.RAGE) >= 10);
                        assertEquals(0,user.getSkillLevel(Warrior.POWER_GUARD_HERO));
                    }
                    if (role == KpqCrewPreparation.Role.ARCHER) {
                        assertTrue(user.getSkillLevel(Bowman.SOUL_ARROW_BM)>0);
                        assertTrue(user.getInventoryManager().getItemCount(KpqCrewPreparation.BOW_ARROW)>0);
                    }
                    var weapon=user.getInventoryManager().getEquipped().getItem(BodyPart.WEAPON.getValue());
                    assertNotNull(weapon);
                    assertTrue(ItemProvider.getItemInfo(weapon.getItemId()).orElseThrow().getReqLevel()<=50);
                    var maxHp=user.getMaxHp();
                    EllinCrewPreparation.equip(user,role);
                    assertEquals(afterSp,user.getCharacterStat().getSp().getNonExtendSp());
                    assertEquals(afterLearned,learned(user,role));
                    assertEquals(maxHp,user.getMaxHp());
                    assertSame(weapon,user.getInventoryManager().getEquipped().getItem(BodyPart.WEAPON.getValue()));

                    var at=bossRoom.getPortalByName("sp").orElseThrow();
                    var foothold=bossRoom.getFootholdBelow(at.getX(),at.getY()).orElseThrow();
                    int x=at.getX(),y=foothold.getYFromX(x);
                    user.setField(bossRoom);user.setX(x);user.setY(y);user.setFoothold(foothold.getSn());
                    var golem=new Mob(MobProvider.getMobTemplate(9300180).orElseThrow(),null,x+25,y,foothold.getSn());
                    var spright=new Mob(MobProvider.getMobTemplate(9300175).orElseThrow(),null,x+27,y,foothold.getSn());
                    bossRoom.getMobPool().addMob(golem);bossRoom.getMobPool().addMob(spright);
                    int hp=golem.getHp(), protectedHp=spright.getHp(), mp=user.getMp();
                    assertFalse(EllinCombatRun.attackCombat(user,spright,role));
                    assertTrue(EllinCombatRun.attackCombat(user,golem,role));
                    assertTrue(golem.getHp()<hp, ()->role+" should damage the golem");
                    assertEquals(protectedHp,spright.getHp());
                    int expectedCost = SkillProvider.getSkillInfoById(skill).orElseThrow().getMpCon(user,user.getSkillLevel(skill));
                    assertTrue(expectedCost>0);
                    assertEquals(expectedCost,mp-user.getMp(), ()->role+" should pay the new attack's MP cost");
                } finally {channel.finishAndReleaseAll();}
                id++;
            }
        } finally {
            lobby.getFieldEventFuture().cancel(false);
            bossRoom.getFieldEventFuture().cancel(false);
            wire.finishAndReleaseAll();
        }
    }

    private static int learned(User user, KpqCrewPreparation.Role role) {
        return java.util.stream.Stream.concat(
                SkillProvider.getSkillsForJob(role.job).stream(),
                SkillProvider.getSkillsForJob(EllinCrewPreparation.job(role)).stream())
                .mapToInt(info->user.getSkillLevel(info.getSkillId())).sum();
    }
}
