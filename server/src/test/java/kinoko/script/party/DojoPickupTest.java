package kinoko.script.party;

import kinoko.bot.CrewActions;
import kinoko.bot.CrewChannel;
import kinoko.bot.KpqCrewPreparation;
import kinoko.provider.*;
import kinoko.server.ServerConfig;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.server.node.Client;
import kinoko.world.field.Field;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.drop.DropEnterType;
import kinoko.world.field.drop.DropOwnType;
import kinoko.world.item.ItemVariationOption;
import kinoko.world.user.PartyInfo;
import kinoko.world.user.User;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class DojoPickupTest {
    @BeforeAll static void providers() {
        System.setProperty("otono.preview.dojo", "true");
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY,"Map.wz")));
        MapProvider.initialize();NpcProvider.initialize();MobProvider.initialize();ReactorProvider.initialize();
        ItemProvider.initialize();SkillProvider.initialize();EtcProvider.initialize();StringProvider.initialize();
    }

    @org.junit.jupiter.api.AfterAll static void disablePreview() { System.clearProperty("otono.preview.dojo"); }

    @Test void realPickupConsumesOneElixirAndHealsTheRegisteredPartyButNotOthers() {
        var now=Instant.now();
        var instance=new Instance(121,DojoCatalog.EXIT,null,now.plusSeconds(180));
        instance.setVariable("dojo_solo","0");instance.setVariable("dojo_owner","1");
        instance.setVariable("dojo_party","77");instance.setVariable("dojo_roster","1,2,3");
        var fields=InstanceFieldStorage.from(instance,List.of(MapProvider.getMapInfo(DojoCatalog.PARTY_START).orElseThrow()));
        instance.setFieldStorage(fields);
        var floor=fields.getFieldById(DojoCatalog.PARTY_START).orElseThrow();
        var channels=new ArrayList<CrewChannel>();
        try {
            var one=user(floor,channels,1,77,0);
            var two=user(floor,channels,2,77,1);
            var outsider=user(floor,channels,4,77,3);
            var run=DojoPQ.ensure(instance);
            assertTrue(run.state.enter(floor,now));
            var boss=floor.getMobPool().getBy(m->m.getTemplateId()==9300184).orElseThrow();
            var item=ItemProvider.getItemInfo(2022431).orElseThrow()
                    .createItem(one.getNextItemSn(),1,ItemVariationOption.NORMAL);
            var drop=Drop.item(DropOwnType.PARTYOWN,boss,item,77);
            one.setX(boss.getX());one.setY(boss.getY());one.setFoothold(boss.getFoothold());
            floor.getDropPool().addDrop(drop, DropEnterType.CREATE,boss.getX(),boss.getY()-15,0);
            outsider.setX(one.getX());outsider.setY(one.getY());outsider.setFoothold(one.getFoothold());
            assertFalse(CrewActions.pickUp(outsider,drop),"outsider cannot remove the real item even with a matching party ID");
            assertTrue(CrewActions.pickUp(one,drop));
            assertTrue(one.getHp()>1);
            assertTrue(two.getHp()>1,"native party flag applies recovery remotely in the same floor");
            assertEquals(1,outsider.getHp(), "not in the registered roster");
            assertEquals(0,one.getInventoryManager().getItemCount(2022431),"consume-on-pickup does not store an item");
            one.setHp(1);two.setHp(1);
            CrewActions.pickUp(one,drop);
            assertEquals(1,one.getHp(),"a second request for the consumed object cannot heal again");
            assertEquals(1,two.getHp());
            assertTrue(floor.getDropPool().getById(drop.getId()).isEmpty());
        } finally {
            fields.clear();for(var channel:channels)channel.finishAndReleaseAll();
        }
    }

    private static User user(Field floor,List<CrewChannel> channels,int id,int party,int index) {
        var ch=new CrewChannel(null);channels.add(ch);
        var client=new Client(null,ch,true);
        var data=KpqCrewPreparation.create(id,id,"DFloor"+id,KpqCrewPreparation.Role.SWORD);
        var user=new User(client,data);client.setUser(user);user.setField(floor);
        user.setPartyInfo(new PartyInfo(party,index,index==0));
        user.validateStat();user.setHp(1);floor.getUserPool().addUser(user);
        return user;
    }
}
