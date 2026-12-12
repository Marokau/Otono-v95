package kinoko.bot;

import kinoko.provider.ItemProvider;
import kinoko.provider.MapProvider;
import kinoko.provider.SkillProvider;
import kinoko.provider.StringProvider;
import kinoko.provider.skill.SkillStat;
import kinoko.server.ServerConfig;
import kinoko.server.node.Client;
import kinoko.world.field.Field;
import kinoko.world.job.Job;
import kinoko.world.user.User;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class MagatiaLabMotionTest {
    @BeforeAll static void load() {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY,"Map.wz")));
        MapProvider.initialize();SkillProvider.initialize();StringProvider.initialize();ItemProvider.initialize();
    }

    @Test void bothTeleportRoomsRequireActualDirectionalSkillHopsToReachTheFileAndReturn() {
        var skill=SkillProvider.getSkillInfoById(MagatiaLabMotion.CLERIC_TELEPORT).orElseThrow();
        int range=skill.getValue(SkillStat.range,skill.getMaxLevel());
        assertEquals(150,range);
        for(int id:new int[]{926100202,926110202}) {
            var map=MapProvider.getMapInfo(id).orElseThrow();
            var graph=new CrewNavigation(map,MapProvider.getPhysicsConstants(),100,100);
            var start=graph.groundNode(-1094,118).orElseThrow();
            var file=map.getReactorInfos().stream().filter(r->r.getTemplateId()==2612001).findFirst().orElseThrow();
            java.util.function.Predicate<CrewNavigation.Point> box=p->Math.abs(p.x()-file.getX())<=65&&Math.abs(p.y()-file.getY())<=45;
            assertTrue(MagatiaLabMotion.walkingTargets(graph,start,box).isEmpty());
            var casts=MagatiaLabMotion.plan(map,graph,start,range,box);
            assertFalse(casts.isEmpty(),"Teleport must find a native route in "+id);
            assertTrue(casts.stream().anyMatch(h->h.direction()==MagatiaLabMotion.Direction.UP));
            assertTrue(casts.stream().anyMatch(h->h.direction()==MagatiaLabMotion.Direction.RIGHT));
            var last=casts.getLast().landing();
            var high=graph.groundNodeOnFoothold(last.x(),last.foothold()).orElseThrow();
            assertFalse(MagatiaLabMotion.plan(map,graph,high,range,p->Math.abs(p.x()+1092)<=25&&Math.abs(p.y()-144)<=35).isEmpty());
        }
    }

    @Test void aRealClericCastSpendsMpAndLandsOnTheNextNativeFloor() {
        var field=new Field(null,MapProvider.getMapInfo(926100202).orElseThrow());
        var channel=new CrewChannel(null);
        try {
            var data=KpqCrewPreparation.create(1,441,"LabMage",KpqCrewPreparation.Role.MAGE,71,926100202);
            data.getCharacterStat().setJob(Job.PRIEST.getJobId());
            var client=new Client(null,channel,true);
            var bot=new User(client,data);client.setUser(bot);bot.setField(field);
            int x=-862,y=155;
            bot.setX(x);bot.setY(y);
            bot.setFoothold(field.getFootholdBelow(x,y).orElseThrow().getSn());
            bot.updatePassiveSkillData();bot.validateStat();bot.setMp(bot.getMaxMp());
            assertTrue(bot.getHp()>0);assertTrue(bot.getMp()>0);
            assertFalse(MagatiaLabMotion.cast(bot,MagatiaLabMotion.Direction.UP),"no unlearned casts");
            KpqCrewPreparation.learn(data,MagatiaLabMotion.CLERIC_TELEPORT,20);
            assertEquals(20,bot.getSkillLevel(MagatiaLabMotion.CLERIC_TELEPORT));
            int before=bot.getMp();
            assertFalse(MagatiaLabMotion.cast(bot,MagatiaLabMotion.Direction.DOWN),"no floor below");
            assertEquals(before,bot.getMp());
            assertTrue(MagatiaLabMotion.cast(bot,MagatiaLabMotion.Direction.UP),
                    ()->"cast from "+bot.getX()+","+bot.getY()+" fh="+bot.getFoothold()+" mp="+bot.getMp()+"/"+before);
            assertEquals(x,bot.getX());assertEquals(12,bot.getY());assertTrue(bot.getMp()<before);
        } finally {
            field.getFieldEventFuture().cancel(true);
            channel.finishAndReleaseAll();
        }
    }

    @Test void leftRoomsUsePhysicalPlatformsAndHasteDoesNotChangeTheMap() {
        for(int id:new int[]{926100201,926110201}) {
            var map=MapProvider.getMapInfo(id).orElseThrow();
            var normal=new CrewNavigation(map,MapProvider.getPhysicsConstants(),100,100);
            var hasted=new CrewNavigation(map,MapProvider.getPhysicsConstants(),140,123);
            var file=map.getReactorInfos().stream().filter(r->r.getTemplateId()==2612002).findFirst().orElseThrow();
            java.util.function.Predicate<CrewNavigation.Point> box=p->Math.abs(p.x()-file.getX())<=58&&Math.abs(p.y()-file.getY())<=36;
            var at=hasted.groundNode(1260,70).orElseThrow();
            assertFalse(MagatiaLabMotion.walkingTargets(hasted,at,box).isEmpty(),"Haste can reach the actual file in "+id);
            assertTrue(MagatiaLabMotion.walkingTargets(normal,normal.groundNode(1260,70).orElseThrow(),box).isEmpty());
        }
    }
    @Test void actualBotActionsReachBothFilePlatformsAndReturn() throws Exception {
        traverse(926100201,KpqCrewPreparation.Role.THIEF,Job.HERMIT,MagatiaLabMotion.HASTE,2612002);
        traverse(926110202,KpqCrewPreparation.Role.MAGE,Job.PRIEST,MagatiaLabMotion.CLERIC_TELEPORT,2612001);
    }

    private static void traverse(int id,KpqCrewPreparation.Role role,Job job,int skill,int boxId) throws Exception {
        var field=new Field(null,MapProvider.getMapInfo(id).orElseThrow());
        var channel=new CrewChannel(null);
        var data=KpqCrewPreparation.create(1,id,"NativeRoute",role,71,id);
        data.getCharacterStat().setJob(job.getJobId());
        KpqCrewPreparation.learn(data,skill,20);
        var client=new Client(null,channel,true);
        var bot=new User(client,data);client.setUser(bot);bot.setField(field);
        bot.updatePassiveSkillData();bot.validateStat();bot.setMp(bot.getMaxMp());
        var start=field.getMapInfo().getPortalInfos().stream().filter(p->p.getPortalName().equals("sp")).findFirst().orElseThrow();
        var floor=field.getFootholdBelow(start.getX(),start.getY()).orElseThrow();
        bot.setX(start.getX());bot.setY(floor.getYFromX(start.getX()));bot.setFoothold(floor.getSn());
        try {
            var file=field.getMapInfo().getReactorInfos().stream().filter(r->r.getTemplateId()==boxId).findFirst().orElseThrow();
            if(MagatiaLabMotion.isLeftRoom(id)){
                assertTrue(MagatiaLabMotion.applyHaste(bot),()->"Haste did not apply: "+bot.getSkillLevel(skill)+", speed="+bot.getSecondaryStat().getSpeed()+", jump="+bot.getSecondaryStat().getJump());
                assertTrue(MagatiaLabMotion.effectiveJump(bot)>=120);
            }
            int outbound=follow(bot,file.getX(),file.getY(),58,36);
            var exit=field.getMapInfo().getPortalInfos().stream().filter(p->p.getPortalName().equals("out00")).findFirst().orElseThrow();
            int inbound=follow(bot,exit.getX(),exit.getY(),25,30);
            if(MagatiaLabMotion.isRightRoom(id)){
                assertTrue(outbound>=5 && inbound>=1,"right route contains real casts in both directions");
            }else{
                assertEquals(0,outbound+inbound);assertTrue(MagatiaLabMotion.effectiveJump(bot)>=120);
            }
        } finally {
            CrewMotion.cancel(bot);
            field.getFieldEventFuture().cancel(true);channel.finishAndReleaseAll();
        }
    }

    private static int follow(User bot,int x,int y,int rx,int ry) throws InterruptedException {
        int casts=0;
        long expires=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(27);
        while(System.nanoTime()<expires){
            var step=MagatiaLabMotion.advance(bot,x,y,rx,ry);
            if(step==MagatiaLabMotion.Step.ARRIVED)return casts;
            if(step==MagatiaLabMotion.Step.CAST)casts++;
            assertNotEquals(MagatiaLabMotion.Step.BLOCKED,step,()->"route blocked at "+bot.getX()+","+bot.getY()+" to "+x+","+y);
            Thread.sleep(step==MagatiaLabMotion.Step.CAST?180:45);
        }
        return fail("Movement timed out in "+bot.getFieldId()+" at "+bot.getX()+","+bot.getY());
    }
}
