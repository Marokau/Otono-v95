package kinoko.bot;

import io.netty.channel.DefaultChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import kinoko.packet.CentralPacket;
import kinoko.provider.*;
import kinoko.server.field.Instance;
import kinoko.server.handler.ChannelServerHandler;
import kinoko.server.node.ChannelServerNode;
import kinoko.server.node.Client;
import kinoko.server.packet.NioBufferInPacket;
import kinoko.world.field.Field;
import kinoko.world.item.ItemVariationOption;
import kinoko.world.user.Account;
import kinoko.world.user.PartyInfo;
import kinoko.world.user.User;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.BooleanSupplier;

import static kinoko.script.party.HerbTownPQ.*;
import static org.junit.jupiter.api.Assertions.*;

class HerbPartyExitTest {
    @Test void partyResultsReturnOnlyDepartingPiratesImmediatelyAcrossRooms() throws Exception {
        MapProvider.initialize(); ItemProvider.initialize(); SkillProvider.initialize();
        StringProvider.initialize(); NpcProvider.initialize();
        var node = new ChannelServerNode(0, 0);
        var server = new EmbeddedChannel(new ChannelServerHandler(node));
        var channel = new CrewChannel(null);
        var central = ChannelServerNode.class.getDeclaredField("centralClientFuture");
        central.setAccessible(true);
        central.set(node, new DefaultChannelPromise(channel));
        var instance = node.createInstance(List.of(APPROACH, HEAD), LOBBY, 900).orElseThrow();
        var unrelated = node.createInstance(List.of(APPROACH), LOBBY, 900).orElseThrow();
        instance.requireParty(7);
        instance.setRestrictedItems(List.of(OLD_KEY));
        var exit = node.getFieldById(LOBBY).orElseThrow();
        try {
            var leader = player(node, channel, instance, APPROACH, 1, true);
            var member = player(node, channel, instance, HEAD, 2, false);
            var volunteer = player(node, channel, instance, HEAD, 3, false);
            var other = player(node, channel, unrelated, APPROACH, 4, false);
            var key = ItemProvider.getItemInfo(OLD_KEY).orElseThrow();
            leader.getInventoryManager().addItem(key.createItem(leader.getNextItemSn(), 1, ItemVariationOption.NORMAL));
            assertEquals(1, leader.getInventoryManager().getItemCount(OLD_KEY));
            var exp = leader.getCharacterStat().getExp();

            partyResult(server, leader, new PartyInfo(7, 1, false));
            await(() -> !leader.isPartyBoss());
            assertEquals(APPROACH, leader.getFieldId(), "same party gets no warp");

            partyResult(server, volunteer, null);
            await(() -> volunteer.getField() == exit);
            assertEquals(HEAD, member.getFieldId(), "remaining party stays in the run");
            partyResult(server, other, null);
            await(() -> other.getPartyId() == 0);
            assertSame(unrelated.getFieldStorage(), other.getField().getFieldStorage());

            // Central sends a membership-loss result to each online member on disband.
            partyResult(server, leader, null);
            partyResult(server, member, null);
            await(() -> leader.getField() == exit && member.getField() == exit);
            assertTrue(instance.getUsers().isEmpty());
            assertEquals(0, leader.getInventoryManager().getItemCount(OLD_KEY));
            assertEquals(exp, leader.getCharacterStat().getExp());
        } finally {
            instance.getFieldStorage().clear();
            unrelated.getFieldStorage().clear();
            exit.getFieldEventFuture().cancel(true);
            server.finishAndReleaseAll();
            channel.finishAndReleaseAll();
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "910010000,910010300", "930000000,300030100", "809050000,809050017",
        "926100000,926100700", "926110000,926110700", "280030000,211042400"
    })
    void authoritativeDisbandUsesEachInstanceExitAndKeepsOtherParties(int room, int exitId) throws Exception {
        MapProvider.initialize(); ItemProvider.initialize(); SkillProvider.initialize();
        StringProvider.initialize(); NpcProvider.initialize(); MobProvider.initialize(); ReactorProvider.initialize();
        var node = new ChannelServerNode(0, 0);
        var server = new EmbeddedChannel(new ChannelServerHandler(node));
        var channel = new CrewChannel(null);
        var central = ChannelServerNode.class.getDeclaredField("centralClientFuture");
        central.setAccessible(true);
        central.set(node, new DefaultChannelPromise(channel));
        var instance = node.createInstance(List.of(room),exitId,900).orElseThrow();
        var exit = node.getFieldById(exitId).orElseThrow();
        try {
            instance.requireParty(7);
            var leader = player(node,channel,instance,room,1,true);
            var other = player(node,channel,instance,room,2,true);
            if (room == 280030000) {
                instance.requireParty(8);
                other.setPartyInfo(new PartyInfo(8,0,true));
            }
            int exp = leader.getCharacterStat().getExp();
            partyResult(server, leader, null);
            await(() -> leader.getField() == exit);
            assertEquals(exp,leader.getCharacterStat().getExp());
            assertEquals(room,other.getFieldId(),"Separate membership update does not eject another participant");
            partyResult(server, other, null);
            await(() -> other.getField() == exit);
            assertTrue(instance.getUsers().isEmpty());
        } finally {
            instance.getFieldStorage().clear();
            exit.getFieldEventFuture().cancel(true);
            server.finishAndReleaseAll();
            channel.finishAndReleaseAll();
        }
    }

    private static User player(ChannelServerNode node, CrewChannel channel, Instance instance, int room,
                               int index, boolean leader) {
        int id = 888000 + index;
        var data = KpqCrewPreparation.create(id, id, "Exit" + index, KpqCrewPreparation.Role.SWORD, 75, LOBBY);
        var client = new Client(node, channel);
        client.setAccount(new Account(id, "herb_exit_" + index));
        var user = new User(client, data);
        client.setUser(user);
        Field field = instance.getFieldStorage().getFieldById(room).orElseThrow();
        user.setField(field);
        user.setPartyInfo(new PartyInfo(7, index, leader));
        user.validateStat();
        user.setHp(user.getMaxHp()); user.setMp(user.getMaxMp());
        node.addClient(client);
        field.addUser(user);
        return user;
    }

    private static void partyResult(EmbeddedChannel server, User user, PartyInfo party) {
        server.writeInbound(new NioBufferInPacket(CentralPacket.partyResult(user.getCharacterId(), party, null).getData()));
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long until = System.nanoTime() + 2_000_000_000L;
        while (!condition.getAsBoolean() && System.nanoTime() < until) Thread.sleep(5);
        assertTrue(condition.getAsBoolean(), "party update did not reach the expected state");
    }
}