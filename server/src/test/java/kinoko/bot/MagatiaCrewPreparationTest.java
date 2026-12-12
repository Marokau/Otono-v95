package kinoko.bot;

import kinoko.provider.*;
import kinoko.server.ServerConfig;
import kinoko.server.node.ChannelServerNode;
import kinoko.server.node.Client;
import kinoko.world.field.Field;
import kinoko.world.field.mob.Mob;
import kinoko.world.item.BodyPart;
import kinoko.world.item.WeaponType;
import kinoko.world.user.Account;
import kinoko.world.user.User;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class MagatiaCrewPreparationTest {
    @BeforeAll static void load() {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY,"Map.wz")));
        MapProvider.initialize();NpcProvider.initialize();ItemProvider.initialize();MobProvider.initialize();
        ReactorProvider.initialize();RewardProvider.initialize();SkillProvider.initialize();EtcProvider.initialize();StringProvider.initialize();
    }

    @Test void eachDedicatedThirdJobDealsActualDamageWithItsNormalEquippedSkill() throws Exception {
        int id=926100001;
        for(var role:MagatiaCrewPreparation.Member.values()){
            var field=new Field(null,MapProvider.getMapInfo(id).orElseThrow());
            var channel=new CrewChannel(null);
            var node=new ChannelServerNode(0,0);
            var central=ChannelServerNode.class.getDeclaredField("centralClientFuture");central.setAccessible(true);
            central.set(node,new io.netty.channel.DefaultChannelPromise(channel));
            var client=new Client(node,channel,true);
            client.setAccount(new Account(301,"magatia_test_roles"));
            var data=MagatiaCrewPreparation.create(301,301,"MRole"+role.label,role,261000011);
            var bot=new User(client,data);client.setUser(bot);bot.setField(field);
            try{
                MagatiaCrewPreparation.equip(bot,role);
                assertEquals(role.third.getJobId(),bot.getJob());
                int x=-985;
                var floor=field.getFootholdBelow(x,100).orElseThrow();
                int y=floor.getYFromX(x);
                bot.setX(x);bot.setY(y);bot.setFoothold(floor.getSn());
                field.getUserPool().addUser(bot);
                if(role==MagatiaCrewPreparation.Member.THIEF) {
                    assertEquals(20,bot.getSkillLevel(MagatiaLabMotion.HASTE));
                    assertEquals(WeaponType.THROWINGGLOVE,WeaponType.getByItemId(bot.getInventoryManager().getEquipped()
                            .getItem(BodyPart.WEAPON.getValue()).getItemId()));
                }
                if(role==MagatiaCrewPreparation.Member.MAGE)assertEquals(20,bot.getSkillLevel(MagatiaLabMotion.CLERIC_TELEPORT));
                var foe=new Mob(MobProvider.getMobTemplate(9300145).orElseThrow(),null,x+47,y,floor.getSn());
                field.getMobPool().addMob(foe);
                int hp=foe.getHp();
                assertTrue(CrewActions.magatiaAttack(bot,foe,role),()->"unable to attack with "+role);
                long expires=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
                while(foe.getHp()==hp && System.nanoTime()<expires)Thread.sleep(15);
                assertTrue(foe.getHp()<hp,()->"no real damage from "+role+" against native "+foe.getTemplateId());
            }finally{
                field.getFieldEventFuture().cancel(true);
                channel.finishAndReleaseAll();
            }
        }
    }

    @Test void hermitBuffsTheNearbyLeaderAndKeepsClawBoosterForItself() throws Exception {
        var field=new Field(null,MapProvider.getMapInfo(926100001).orElseThrow());
        var channel=new CrewChannel(null);
        var node=new ChannelServerNode(0,0);
        var central=ChannelServerNode.class.getDeclaredField("centralClientFuture");central.setAccessible(true);
        central.set(node,new io.netty.channel.DefaultChannelPromise(channel));
        var role=MagatiaCrewPreparation.Member.THIEF;
        var bot=buffFixture(field,node,channel,801,2,-985,true);
        var player=buffFixture(field,node,channel,802,1,-980,false);
        var late=buffFixture(field,node,channel,803,3,-1480,false);
        try {
            MagatiaCrewPreparation.equip(bot,role);
            var buffs=new MagatiaCrewBuffs();
            var haste=kinoko.world.job.explorer.Thief.HASTE_NL;
            var booster=kinoko.world.job.explorer.Thief.CLAW_BOOSTER;
            var speed=kinoko.world.user.stat.CharacterTemporaryStat.Speed;
            var jump=kinoko.world.user.stat.CharacterTemporaryStat.Jump;
            var boosterStat=kinoko.world.user.stat.CharacterTemporaryStat.Booster;
            long now=System.currentTimeMillis();
            var range=SkillProvider.getSkillInfoById(haste).orElseThrow().getRect(bot.getSkillLevel(haste));
            assertEquals(3,field.getUserPool().getPartyMembers(35).size());
            if(range!=null){
                player.setX(bot.getX()+range.getCenterX());player.setY(bot.getY()+range.getCenterY());
                late.setX(bot.getX()+range.getRight()+100);
            }
            int before=bot.getMp();
            assertTrue(buffs.tick(bot,role,now,true));
            assertTrue(bot.getMp()<before,"Haste uses normal skill MP");
            assertEquals(haste,bot.getSecondaryStat().getOption(speed).rOption,"caster did not register Haste; WZ range "+range);
            assertEquals(haste,player.getSecondaryStat().getOption(speed).rOption,"leader did not register Haste; WZ range "+range);
            assertEquals(haste,player.getSecondaryStat().getOption(jump).rOption);
            assertFalse(late.getSecondaryStat().hasOption(speed),"out-of-range fixture; WZ range "+range);
            assertTrue(buffs.tick(bot,role,now+500,true));
            assertEquals(booster,bot.getSecondaryStat().getOption(boosterStat).rOption);
            assertFalse(player.getSecondaryStat().hasOption(boosterStat));
            late.setX(player.getX());late.setY(player.getY());late.setFoothold(player.getFoothold());
            assertTrue(buffs.tick(bot,role,now+3100,true));
            assertTrue(late.getSecondaryStat().hasOption(speed),"buff a newly nearby teammate");
            var applied=late.getSecondaryStat().getOption(speed).getExpireTime();
            buffs.tick(bot,role,now+6200,true);
            assertEquals(applied,late.getSecondaryStat().getOption(speed).getExpireTime(),"do not renew active Haste early");
        } finally {
            field.getFieldEventFuture().cancel(true);
            channel.finishAndReleaseAll();
        }
    }

    private static User buffFixture(Field field, ChannelServerNode node, CrewChannel channel,
                                    int id,int slot,int x,boolean automated){
        var client=new Client(node,channel,automated);client.setAccount(new Account(id,"buff_fixture_"+id));
        var user=new User(client,MagatiaCrewPreparation.create(id,id,"BuffTest"+id,
                MagatiaCrewPreparation.Member.THIEF,261000011));
        client.setUser(user);user.setField(field);
        user.setPartyInfo(new kinoko.world.user.PartyInfo(35,slot,slot==1));
        var floor=field.getFootholdBelow(x,100).orElseGet(()->field.getFootholdBelow(-985,100).orElseThrow());
        user.setX(x);user.setY(floor.getYFromX(-985));user.setFoothold(floor.getSn());
        user.updatePassiveSkillData();user.validateStat();user.setHp(user.getMaxHp());user.setMp(user.getMaxMp());
        field.getUserPool().addUser(user);return user;
    }

    @Test void thisQuestNeverSelectsAnEscortAsAnAttackTarget() {
        assertTrue(MagatiaCrewRun.isTarget(401,9300150));
        assertTrue(MagatiaCrewRun.isTarget(401,9300139));
        assertFalse(MagatiaCrewRun.isTarget(401,9300137));
        assertFalse(MagatiaCrewRun.isTarget(401,9300138));
        assertFalse(MagatiaCrewRun.isTarget(200,9300139));
        assertFalse(MagatiaCrewService.ownsCrewAccount("otono_herb_mage_1",MagatiaCrewPreparation.Member.MAGE));
        assertTrue(MagatiaCrewService.ownsCrewAccount("otono_magatia_mage_1",MagatiaCrewPreparation.Member.MAGE));
    }
    @Test void mazeMemoryUsesOnlyActualPortalLandingsAndTeammateFindings() {
        var memory=new MagatiaCrewRun.TunnelMemory();
        assertEquals(0,memory.choose(0,0));
        memory.attempt(0,0,(byte)1,0);
        memory.observe(1,(byte)1);
        assertTrue(memory.awaiting(250),"walking into a position is not a portal success");
        memory.observe(0,(byte)2);
        assertEquals(2,memory.choose(0,1<<1),"failed portal and teammate's result both remove candidates");
        memory.attempt(0,2,(byte)2,300);
        memory.observe(1,(byte)3);
        assertEquals(2,memory.known[0]);
        assertEquals(2,memory.choose(0,0));
    }
    @Test void cautionsShowForThreeSecondsAndStunNeverTriggersAllCure() {
        var seen=new java.util.EnumMap<kinoko.world.user.stat.CharacterTemporaryStat,Long>(
                kinoko.world.user.stat.CharacterTemporaryStat.class);
        var seal=kinoko.world.user.stat.CharacterTemporaryStat.Seal;
        var stun=kinoko.world.user.stat.CharacterTemporaryStat.Stun;
        assertFalse(MagatiaCrewRun.timedCureDue(seen,1000,stat->stat==seal||stat==stun));
        assertFalse(MagatiaCrewRun.timedCureDue(seen,3999,stat->stat==seal||stat==stun));
        assertTrue(MagatiaCrewRun.timedCureDue(seen,4000,stat->stat==seal||stat==stun));
        assertFalse(MagatiaCrewRun.timedCureDue(seen,7000,stat->stat==stun));
    }
}
