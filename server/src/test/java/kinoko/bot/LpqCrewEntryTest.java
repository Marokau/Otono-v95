package kinoko.bot;

import io.netty.channel.DefaultChannelPromise;
import kinoko.provider.*;
import kinoko.script.party.LudibriumPQ;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.server.node.*;
import kinoko.world.field.Field;
import kinoko.world.field.mob.Mob;
import kinoko.world.user.*;
import org.junit.jupiter.api.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import static org.junit.jupiter.api.Assertions.*;

class LpqCrewEntryTest {
    @BeforeAll static void providers() {
        MapProvider.initialize(); ItemProvider.initialize(); SkillProvider.initialize(); MobProvider.initialize();
        NpcProvider.initialize(); ReactorProvider.initialize(); StringProvider.initialize();
    }

    @Test void normalSpawnCrewResumesAfterLobbyBuffs() throws Exception {
        var instance = new Instance(19,LudibriumPQ.EXIT,null,Instant.now().plusSeconds(600));
        var storage = InstanceFieldStorage.from(instance,LudibriumPQ.MAPS.stream()
                .map(id -> MapProvider.getMapInfo(id).orElseThrow()).toList());
        instance.setFieldStorage(storage);
        instance.setVariable("lpq","1");
        instance.setVariable("party_id","14");
        instance.setVariable("roster","901,902,903,904");
        var stage = storage.getFieldById(LudibriumPQ.STAGE_1).orElseThrow();
        var lobby = new Field(null,MapProvider.getMapInfo(LudibriumPQ.LOBBY).orElseThrow());
        var channel = new CrewChannel(packet -> {});
        var node = new ChannelServerNode(0,0);
        var central = ChannelServerNode.class.getDeclaredField("centralClientFuture");
        central.setAccessible(true); central.set(node,new DefaultChannelPromise(channel));
        var roles=List.of(KpqCrewPreparation.Role.SWORD,KpqCrewPreparation.Role.MAGE,KpqCrewPreparation.Role.ARCHER);
        var members = new ArrayList<LpqRun.Member>();
        try {
            var leader = user(node,channel,lobby,roles.getFirst(),901,0,false);
            for (var role : roles) {
                var bot=user(node,channel,lobby,role,902+role.ordinal(),role.ordinal()+1,true);
                LpqCrewPreparation.equip(bot,role);
                members.add(new LpqRun.Member(bot,role));
            }
            var run = new LpqRun(leader,members);
            Thread.sleep(2050);
            for(int n=0;n<5;n++){run.update();Thread.sleep(500);}
            var entrance=stage.getPortalByName("st00").orElseThrow();
            leader.warp(stage,entrance,false,false);
            for(var member:members) member.user().warp(stage,entrance,false,false);
            LudibriumPQ.initialize(instance);
            var mobs = new CopyOnWriteArrayList<Mob>();
            stage.getMobPool().forEach(mobs::add);
            assertFalse(mobs.isEmpty());
            for(int n=0;n<24;n++){
                run.update();
                Thread.sleep(500);
                if(n%4==0)System.out.println(run.status());
                if(mobs.stream().anyMatch(m -> m.getHp()<m.getMaxHp())){
                    System.out.println("FIRST_DAMAGE_AFTER_TICKS="+n);
                    return;
                }
            }
            fail("Crew did not damage any Stage One rats");
        } finally {
            for(var m:members) CrewMotion.cancel(m.user());
            storage.clear(); lobby.getFieldEventFuture().cancel(true); channel.finishAndReleaseAll();
        }
    }
    private User user(ChannelServerNode node,CrewChannel channel,Field field,KpqCrewPreparation.Role role,
                      int id,int slot,boolean bot) {
        var client=new Client(node,channel,bot);
        client.setAccount(new Account(id,"lpq_entry_"+id));
        var data=KpqCrewPreparation.create(id,id,"LpqEntry"+id,role,35,LudibriumPQ.LOBBY);
        var user=new User(client,data);client.setUser(user);
        user.setField(field);user.setPartyInfo(new PartyInfo(14,slot,slot==0));field.getUserPool().addUser(user);
        return user;
    }
}