package kinoko.bot;

import kinoko.provider.*;
import kinoko.script.party.OrbisPQ;
import kinoko.server.field.*;
import kinoko.server.node.*;
import kinoko.world.field.*;
import kinoko.world.user.*;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class OpqCrewTest {
    @BeforeAll static void providers(){
        MapProvider.initialize(); ItemProvider.initialize(); SkillProvider.initialize();
        MobProvider.initialize(); NpcProvider.initialize(); ReactorProvider.initialize(); StringProvider.initialize();
    }

    @Test void missingSkillActionsUseTheCastersWeaponFamily() {
        assertEquals(kinoko.world.skill.ActionType.SWINGT1.getValue(),CrewActions.attackAction(KpqCrewPreparation.Role.SWORD,1001005));
        assertEquals(kinoko.world.skill.ActionType.MAGICATTACK2.getValue(),CrewActions.attackAction(KpqCrewPreparation.Role.MAGE,2201005));
        assertEquals(kinoko.world.skill.ActionType.SHOOT1.getValue(),CrewActions.attackAction(KpqCrewPreparation.Role.ARCHER,3101005));
        for(var entry:java.util.Map.of(KpqCrewPreparation.Role.THIEF,4201005,KpqCrewPreparation.Role.PIRATE,5001002).entrySet()) {
            var nativeAction=SkillProvider.getSkillInfoById(entry.getValue()).orElseThrow().getAction().getFirst();
            assertEquals(nativeAction.getValue(),CrewActions.attackAction(entry.getKey(),entry.getValue()));
        }
    }
    @Test void onlyOrbisAccountsBelongToTheOrbisCrew(){
        var role=KpqCrewPreparation.Role.ARCHER;
        assertTrue(TowerCrewService.ORBIS.ownsCrewAccount("otono_opq_archer_1",role));
        assertFalse(TowerCrewService.LUDI.ownsCrewAccount("otono_opq_archer_1",role));
        assertFalse(TowerCrewService.ORBIS.ownsCrewAccount("otono_lpq_archer_1",role));
    }

        @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(KpqCrewPreparation.Role.class)
    void allRolesBreakAndCollectCloudsThroughRealHandlers(KpqCrewPreparation.Role role) throws Exception {
        var instance=new Instance(19,OrbisPQ.EXIT,null,Instant.now().plusSeconds(3600));
        var storage=InstanceFieldStorage.from(instance,List.of(MapProvider.getMapInfo(OrbisPQ.ENTRANCE).orElseThrow()));
        instance.setFieldStorage(storage);
        instance.setVariable("opq","1");instance.setVariable("party_id","14");instance.setVariable("roster","901");
        var field=storage.getFieldById(OrbisPQ.ENTRANCE).orElseThrow();
                var swings=new java.util.concurrent.CopyOnWriteArrayList<byte[]>();
        var channel=new CrewChannel(packet->{
            if(packet.getHeader()==kinoko.server.header.OutHeader.UserMeleeAttack)swings.add(packet.getData());
        });
        var node=new ChannelServerNode(0,0);
        var future=ChannelServerNode.class.getDeclaredField("centralClientFuture");future.setAccessible(true);
        future.set(node,new io.netty.channel.DefaultChannelPromise(channel));
        var client=new Client(node,channel,true);

        var data=KpqCrewPreparation.create(1,901,"OpqFighter",role,30,OrbisPQ.LOBBY);
        var user=new User(client,data);client.setUser(user);user.setField(field);
        try {
            LpqCrewPreparation.equip(user,role,OrbisPQ.MIN_LEVEL,"party3_enter",2013000);
            assertEquals(50,user.getLevel());
            assertEquals(LpqCrewPreparation.job(role).getJobId(),user.getJob());
            user.setPartyInfo(new PartyInfo(14,0,true));field.getUserPool().addUser(user);instance.addUser(user);
            var cloud=field.getReactorPool().getBy(r->"cloud1".equals(r.getName())).orElseThrow();
            user.setX(cloud.getX());user.setY(cloud.getY());
            var run=new OpqRun(user,List.of(new LpqRun.Member(user,role)));
            long deadline=System.nanoTime()+10_000_000_000L;
            while(!cloud.isLastState() && System.nanoTime()<deadline){run.update();Thread.sleep(100);}
            assertFalse(swings.isEmpty(),"Every role should send a cloud hit animation: "+role);
            int action=Byte.toUnsignedInt(swings.getFirst()[10]) | (Byte.toUnsignedInt(swings.getFirst()[11])<<8);
            var expected=switch(role){
                case MAGE -> kinoko.world.skill.ActionType.SWINGO2;
                case PIRATE -> kinoko.world.skill.ActionType.STABO1;
                case THIEF -> kinoko.world.skill.ActionType.STABO1;
                default -> kinoko.world.skill.ActionType.SWINGT1;
            };
            assertEquals(expected.getValue(),action&0x7fff);
            assertEquals(switch(role){case MAGE -> 8; case PIRATE -> 5; default -> 6;}, Byte.toUnsignedInt(swings.getFirst()[12]));

            assertTrue(cloud.isLastState());
            var drop=field.getDropPool().getBy(d->d.getSource()==cloud).orElseThrow();
            assertEquals(OrbisPQ.CLOUD,drop.getItem().getItemId());
            user.setX(drop.getX());user.setY(drop.getY());
            Thread.sleep(900);run.update();
            assertEquals(1,user.getInventoryManager().getItemCount(OrbisPQ.CLOUD));
        } finally {CrewMotion.cancel(user);storage.clear();channel.finishAndReleaseAll();}
    }
}
