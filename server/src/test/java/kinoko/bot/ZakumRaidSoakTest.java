package kinoko.bot;

import io.netty.channel.DefaultChannelPromise;
import kinoko.provider.*;
import kinoko.script.party.ZakumBattle;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.server.node.ChannelServerNode;
import kinoko.server.node.Client;
import kinoko.server.node.ServerExecutor;
import kinoko.world.field.drop.*;
import kinoko.world.item.ItemVariationOption;
import kinoko.world.user.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Opt-in real-time raid. The observer supplies the Eye and never attacks. */
@EnabledIfSystemProperty(named = "zakum.soak", matches = "true")
class ZakumRaidSoakTest {
    @Test
    void ordinaryCrewClearsBeforeAltarExpires() throws Exception {
        MapProvider.initialize();
        ItemProvider.initialize();
        SkillProvider.initialize();
        MobProvider.initialize();
        ReactorProvider.initialize();
        RewardProvider.initialize();
        NpcProvider.initialize();
        QuestProvider.initialize();
        EtcProvider.initialize();
        StringProvider.initialize();
        var instance = new Instance(27001, ZakumBattle.LOBBY, null, Instant.now().plusSeconds(ZakumBattle.TIME_LIMIT));
        var storage = InstanceFieldStorage.from(instance, List.of(MapProvider.getMapInfo(ZakumBattle.ALTAR).orElseThrow()));
        instance.setFieldStorage(storage);
        instance.setVariable("zakum", "1");
        var field = storage.getFieldById(ZakumBattle.ALTAR).orElseThrow();
        var entry = field.getPortalByName("sp").orElseThrow();
        var members = new ArrayList<LpqRun.Member>();
        var channels = new ArrayList<CrewChannel>();
        var roster = List.of(KpqCrewPreparation.Role.SWORD, KpqCrewPreparation.Role.SWORD, KpqCrewPreparation.Role.MAGE,
                KpqCrewPreparation.Role.ARCHER, KpqCrewPreparation.Role.SWORD, KpqCrewPreparation.Role.ARCHER);
        var dead = new HashSet<Integer>();
        var observed = new TreeSet<Integer>();
        var node = new ChannelServerNode(0, 0);
        User leader = null;
        try {
            for (int index = 0; index < roster.size(); index++) {
                var role = roster.get(index);
                var channel = new CrewChannel(null);
                channels.add(channel);
                if (index == 0) {
                    var central = ChannelServerNode.class.getDeclaredField("centralClientFuture");
                    central.setAccessible(true);
                    central.set(node, new DefaultChannelPromise(channel));
                }
                var client = new Client(node, channel, index != 0);
                int id = 9100 + index;
                client.setAccount(new Account(id, "raid_fixture" + index));
                var user = new User(client, KpqCrewPreparation.create(id, id, "Raider" + index, role, 30, ZakumBattle.LOBBY));
                client.setUser(user);
                user.setField(field);
                user.setX(entry.getX());
                var floor = field.getFootholdBelow(entry.getX(), entry.getY() - 8).orElseThrow();
                user.setY(floor.getYFromX(entry.getX()));
                user.setFoothold(floor.getSn());
                user.setPartyInfo(new PartyInfo(99, index+1, index == 0));
                if (index == 0) leader = user;
                else {
                    ZakumCrewPreparation.equip(user, role);
                    members.add(new LpqRun.Member(user, role));
                }
                field.getUserPool().addUser(user);
                instance.addUser(user);
            }
            ZakumBattle.initialize(instance);
            var altar = field.getReactorPool().getByTemplateId(2111001).orElseThrow();
            var eye = ItemProvider.getItemInfo(ZakumBattle.EYE).orElseThrow().createItem(leader.getNextItemSn(), 1, ItemVariationOption.NORMAL);
            var drop = Drop.item(DropOwnType.USEROWN, leader, eye, leader.getId());
            int probe = Integer.getInteger("zakum.probeBody", 0);
            if (probe == 0) {
                field.getDropPool().addDrop(drop, DropEnterType.CREATE, altar.getX(), altar.getY() - 20, 0);
                assertTrue(ZakumBattle.consumeOffering(altar, drop));
            } else {
                assertTrue(probe >= 8800000 && probe <= 8800010);
                if (probe > 8800002) {
                    for (int arm = 8800003; arm <= 8800010; arm++)
                        if (arm != probe) instance.setVariable("arm_" + arm, "1");
                }
                var floor = field.getFootholdBelow(altar.getX(), altar.getY() - 80).orElseThrow();
                field.getMobPool().addMob(new kinoko.world.field.mob.Mob(MobProvider.getMobTemplate(probe).orElseThrow(), null,
                        altar.getX(), floor.getYFromX(altar.getX()), floor.getSn()));
            }
            var run = new ZakumRun(leader, members);
            final User leaderForLoot = leader;
            long start = System.nanoTime(), nextReport = 0;
            var armOrder=new ArrayList<Integer>();
            while (Instant.now().isBefore(instance.getExpireTime())) {
                ServerExecutor.lockExecutor(field);
                try {
                    run.update();
                    var hp = new TreeMap<Integer, Integer>();
                    field.getMobPool().forEach(m -> hp.merge(m.getTemplateId(), m.getHp(), Integer::sum));
                    observed.addAll(hp.keySet());
                    for(int arm:ZakumRun.ARM_ORDER){
                        if(instance.getVariable("arm_"+arm).isPresent() && !armOrder.contains(arm)){
                            armOrder.add(arm);
                            System.out.printf("ZAKUM ARM DOWN arm=%d elapsed=%ds kills=%s%n",arm,
                                    TimeUnit.NANOSECONDS.toSeconds(System.nanoTime()-start),armOrder);
                        }
                    }
                    members.stream().filter(m -> m.user().getHp() == 0).forEach(m -> dead.add(m.user().getId()));
                    long elapsed = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start);
                    boolean clear = instance.getVariable("complete").filter("1"::equals).isPresent();
                    if (elapsed >= nextReport || clear) {
                        System.out.printf("RAID %ds hp=%s deaths=%s clear=%s %s%n", elapsed, hp, dead, clear, members.stream().map(m -> String.format("%d:%d/%d@%d,%d", m.user().getId(), m.user().getHp(), m.user().getMaxHp(), m.user().getX(), m.user().getY())).toList());
                        nextReport = elapsed + 30;
                    }
                    if (probe != 0 && elapsed >= Integer.getInteger("zakum.probeSeconds", 120)) {
                        assertTrue(dead.isEmpty(), "Isolated phase deaths: " + dead);
                        assertTrue(hp.getOrDefault(probe, 0) < MobProvider.getMobTemplate(probe).orElseThrow().getMaxHp());
                        return;
                    }
                    if (clear && probe == 0) {
                        for (int id = 8800000; id <= 8800010; id++) assertTrue(observed.contains(id), "Missing phase " + id);
                        var drops=new ArrayList<Drop>();
                        field.getDropPool().forEach(d->{
                            if(d.getSource() instanceof kinoko.world.field.mob.Mob origin && origin.getTemplateId()==8800002
                                    && d.getItem()!=null) drops.add(d);
                        });
                        var configured=RewardProvider.getMobRewards(8800002).stream().map(kinoko.provider.reward.Reward::getItemId).toList();
                        assertFalse(drops.isEmpty(),"Final body did not roll item loot");
                        assertTrue(drops.stream().allMatch(d->configured.contains(d.getItem().getItemId()) && d.canPickUp(leaderForLoot)));
                        var helmet=drops.stream().filter(d->d.getItem().getItemId()==1002357).findFirst().orElseThrow();
                        int pre=leader.getInventoryManager().getItemCount(1002357);
                        leader.setX(helmet.getX());leader.setY(helmet.getY());
                        assertTrue(CrewActions.pickUp(leader,helmet),"Observer could not pick up ordinary helmet drop");
                        assertEquals(pre+1,leader.getInventoryManager().getItemCount(1002357));
                        System.out.printf("ZAKUM VERIFIED clearSeconds=%d loot=%s helmetPickedUp=true%n",elapsed,
                                drops.stream().map(d->d.getItem().getItemId()).toList());
                        return;
                    }
                    assertTrue(members.stream().anyMatch(m -> m.user().getHp() > 0), "All five attackers died");
                } finally {
                    ServerExecutor.unlockExecutor(field);
                }
                Thread.sleep(ZakumRun.TICK_MS);
            }
            fail("Altar timer expired. Observed " + observed + ", deaths " + dead);
        } finally {
            for (var member : members) CrewMotion.cancel(member.user());
            storage.clear();
            for (var channel : channels) channel.finishAndReleaseAll();
        }
    }
}
