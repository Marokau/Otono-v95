package kinoko.script.party;

import kinoko.bot.CrewActions;
import kinoko.bot.CrewChannel;
import kinoko.bot.KpqCrewPreparation;
import kinoko.provider.*;
import kinoko.script.common.ScriptDispatcher;
import kinoko.server.ServerConfig;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.server.node.ChannelServerNode;
import kinoko.server.node.Client;
import kinoko.world.field.Field;
import kinoko.world.user.Account;
import kinoko.world.user.PartyInfo;
import kinoko.world.user.User;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@EnabledIfSystemProperty(named="dojo.entry.smoke",matches="true")
class DojoNpcEntryTest {
    @BeforeAll static void load() {
        System.setProperty("otono.preview.dojo", "true");
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY,"Map.wz")));
        MapProvider.initialize();NpcProvider.initialize();MobProvider.initialize();ReactorProvider.initialize();
        ItemProvider.initialize();SkillProvider.initialize();EtcProvider.initialize();StringProvider.initialize();QuestProvider.initialize();
        ScriptDispatcher.initialize();
    }

    @org.junit.jupiter.api.AfterAll static void disablePreview() { System.clearProperty("otono.preview.dojo"); }

    @Test void nativeSoGongSelectsSeparateSoloAndPartyInstances() throws Exception {
        for(boolean solo:new boolean[]{true,false}){
            var channels=new ArrayList<CrewChannel>();
            var central=new CrewChannel(null);channels.add(central);
            var node=new ChannelServerNode(0,0);
            var centralField=ChannelServerNode.class.getDeclaredField("centralClientFuture");centralField.setAccessible(true);
            centralField.set(node,new io.netty.channel.DefaultChannelPromise(central));
            var lobby=node.getFieldById(DojoCatalog.HALL).orElseThrow();
            var leader=player(node,lobby,channels,31,solo?0:23,0,solo?0:1);
            List<User> members=solo?List.of(leader):List.of(leader,player(node,lobby,channels,32,23,1,0),
                    player(node,lobby,channels,33,23,2,0));
            kinoko.server.field.Instance cleanup=null;
            try {
                assertTrue(CrewActions.talk(leader,DojoCatalog.SO_GONG));
                int wanted=solo?DojoCatalog.SOLO_START:DojoCatalog.PARTY_START;
                long stop=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(6);
                while(members.stream().anyMatch(u->u.getFieldId()!=wanted)&&System.nanoTime()<stop)Thread.sleep(40);
                var storage=assertInstanceOf(InstanceFieldStorage.class,leader.getField().getFieldStorage());
                cleanup=storage.getInstance();
                assertTrue(members.stream().allMatch(u->u.getFieldId()==wanted && u.getField().getFieldStorage()==storage));
                var floor=storage.getFieldById(wanted).orElseThrow();
                stop=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(3);
                while(floor.getMobPool().getBy(m->m.getTemplateId()==9300184).isEmpty()&&System.nanoTime()<stop)Thread.sleep(30);
                assertEquals(1,floor.getMobPool().getCount(),"regular registration creates one full-HP Mano");
                assertEquals(2000,floor.getMobPool().getBy(m->m.getTemplateId()==9300184).orElseThrow().getHp());
                var exit=floor.getPortalByName("out00").orElseThrow();
                leader.setX(exit.getX());leader.setY(exit.getY());
                CrewActions.portal(leader,"out00");
                Thread.sleep(150);
                assertEquals(wanted,leader.getFieldId(),"uncleared first-floor door cannot advance");
            } finally {
                if(cleanup!=null)node.removeInstance(cleanup);
                lobby.getFieldEventFuture().cancel(true);
                for(var channel:channels)channel.finishAndReleaseAll();
            }
        }
    }

    private static User player(ChannelServerNode node,Field field,List<CrewChannel> channels,int id,int party,int index,int answer) {
        var ref=new AtomicReference<User>();
        var channel=new CrewChannel(p->{if(ref.get()!=null)CrewActions.answer(ref.get(),p,answer);});channels.add(channel);
        var client=new Client(node,channel,false);client.setAccount(new Account(id,"dojofixture"+id));
        var data=KpqCrewPreparation.create(id,id,"DojoP"+id,KpqCrewPreparation.Role.SWORD);
        var user=new User(client,data);ref.set(user);client.setUser(user);user.setField(field);
        if(party>0)user.setPartyInfo(new PartyInfo(party,index,index==0));
        user.validateStat();user.setHp(user.getMaxHp());
        var npc=field.getNpcPool().getByTemplateId(DojoCatalog.SO_GONG).orElseThrow();
        user.setX(npc.getX());user.setY(npc.getY());
        field.getUserPool().addUser(user);
        return user;
    }
}
