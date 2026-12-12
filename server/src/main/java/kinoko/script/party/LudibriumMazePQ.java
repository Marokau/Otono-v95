package kinoko.script.party;

import kinoko.bot.CrewActions;
import kinoko.bot.LmpqCrewService;
import kinoko.provider.ItemProvider;
import kinoko.provider.MapProvider;
import kinoko.provider.MobProvider;
import kinoko.provider.NpcProvider;
import kinoko.provider.map.PortalInfo;
import kinoko.script.common.Script;
import kinoko.script.common.ScriptHandler;
import kinoko.script.common.ScriptManager;
import kinoko.server.ServerConfig;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.GameConstants;
import kinoko.world.field.Field;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.drop.DropEnterType;
import kinoko.world.field.drop.DropOwnType;
import kinoko.world.field.mob.Mob;
import kinoko.world.field.npc.Npc;
import kinoko.world.field.reactor.Reactor;
import kinoko.world.item.InventoryType;
import kinoko.world.item.ItemVariationOption;
import kinoko.world.user.User;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.IntStream;

/** Ludibrium Maze is independent from the regular Ludibrium party quest. */
public final class LudibriumMazePQ extends ScriptHandler {
    public static final int LOBBY = 220000000;
    public static final String LOBBY_PORTAL = "down00";
    public static final int FIRST = 809050000;
    public static final int GOAL = 809050015;
    public static final int REWARD = 809050016;
    public static final int EXIT = 809050017;
    public static final int TICKET = 4001106;
    public static final int NEEDED = 30;
    static final int ROLLY = 9103001;
    static final int SECONDS = 900;
    private static final String RUN = "lmpq_run";
    private static final String PARTY = "lmpq_party";
    private static final String CLEAR = "lmpq_clear";
    private static final int[][] MONSTERS = {
            {9400504, 5130108}, {5130101, 5130102}, {4230115, 5130105},
            {4230117, 4230118}, {9300062, 7130100}
    };
    private static final int[][] PRIZES = {{2000005,1},{2000004,5},{1302016,1},{2041028,1}};
    private LudibriumMazePQ() {}

    public static void installEntrance(Field field) {
        if (field.getFieldId() != LOBBY || field.getNpcPool().getByTemplateId(ROLLY).isPresent()) return;
        var template = NpcProvider.getNpcTemplate(ROLLY).orElse(null);
        if (template == null) return;
        // The original placement is absent in the installed WZ. Use the native upper tower platform.
        final int x = 1920;
        field.getFootholdBelow(x, -725).ifPresent(floor -> field.getNpcPool().addNpc(
                new Npc(template, x, floor.getYFromX(x), x-25, x+25, floor.getSn(), true)));
    }

    static boolean eligible(int level, int hp) { return level >= 51 && level <= 70 && hp > 0; }

    @Script("party_ludimaze_enter")
    public static void rolly(ScriptManager sm) {
        if (sm.getFieldId() != LOBBY) return;
        final int choice = sm.askMenu("#e<Party Quest: Ludibrium Maze>#n\r\n"
                + "Hey... I am Rolly.\r\nHave you heard about Ludibrium Maze?", Map.of(
                0, "Enter the Ludibrium Maze.",
                1, "What is the Ludibrium Maze?",
                2, PqDialogue.BOT_PQ_MENU_OPTION));
        switch (choice) {
            case 0 -> enterMaze(sm);
            case 1 -> sm.sayOk("Bring a party of three to six adventurers, levels 51 to 70. "
                    + "You have 15 minutes to find your way through the maze. Break the boxes, defeat the monsters, "
                    + "and collect their tickets. When everyone reaches Room 16, have your party leader give "
                    + "at least 30 tickets to Pietri. The more tickets you bring, the more experience you'll earn.");
            case 2 -> rollyCrewMenu(sm);
        }
    }

    private static void rollyCrewMenu(ScriptManager sm) {
        final int choice = sm.askMenu(PqDialogue.BOT_PQ_MENU_TITLE
                + "\r\nFour companions can join you. You remain the party leader.", Map.of(
                0, "Assemble a Ludibrium Maze bot party for me.",
                1, "Dismiss my Ludibrium Maze bot crew.",
                2, "Close"));
        if (choice == 0) {
            final var leader = sm.getUser();
            sm.sayOk(eligible(leader.getLevel(), leader.getHp()) ? LmpqCrewService.assemble(leader)
                    : "A living level 51 to 70 adventurer must lead this crew.");
        } else if (choice == 1) {
            LmpqCrewService.dismiss(sm.getUser());
            sm.sayOk("Your Ludibrium Maze crew has been dismissed.");
        }
    }

    private static void enterMaze(ScriptManager sm) {
        final var leader = sm.getUser();
        int size = sm.getField().getUserPool().getPartyMembers(leader.getPartyId()).size();
        if (!leader.isPartyBoss() || leader.getPartyId() == 0 || size < 3 || size > 6
                || !sm.checkParty(3, member -> eligible(member.getLevel(), member.getHp()))) {
            sm.sayOk("The leader must bring three to six living party members, levels 51 to 70.");
            return;
        }
        if (LmpqCrewService.hasCrew(leader) && !LmpqCrewService.prepareEntry(leader)) {
            sm.sayOk("Wait for all four companions.");
            return;
        }
        int start = FIRST + ThreadLocalRandom.current().nextInt(GOAL - FIRST);
        var maps = new ArrayList<Integer>();
        maps.add(start);
        IntStream.rangeClosed(FIRST, REWARD).filter(id -> id != start).forEach(maps::add);
        int party = leader.getPartyId();
        sm.getField().getUserPool().forEachPartyMember(leader, LudibriumMazePQ::removeOldTickets);
        removeOldTickets(leader);
        sm.partyWarpInstance(maps, "sp", EXIT, SECONDS, Map.of(RUN,"1",PARTY,Integer.toString(party)));
        var instance = run(leader);
        if (instance == null) return;
        instance.requireParty(party);
        instance.setRestrictedItems(List.of(TICKET));
        instance.setMobDefeatedHandler(mob -> awardTicket(instance, mob));
        sm.message("Break the monster boxes, collect tickets, and meet in Room 16.");
    }

    private static void removeOldTickets(User member) {
        int count = member.getInventoryManager().getItemCount(TICKET);
        if (count > 0) member.getInventoryManager().removeItem(TICKET, count).ifPresent(ops ->
                member.write(kinoko.packet.world.WvsContext.inventoryOperation(ops, false)));
    }

    static Instance run(User user) {
        if (user.getField() == null || user.getPartyId() == 0
                || !(user.getField().getFieldStorage() instanceof InstanceFieldStorage storage)) return null;
        var instance = storage.getInstance();
        return instance.getVariable(RUN).orElse("").equals("1")
                && instance.getVariable(PARTY).orElse("").equals(Integer.toString(user.getPartyId()))
                && Instant.now().isBefore(instance.getExpireTime()) ? instance : null;
    }

    public static boolean isCrewField(User user) {
        return user.getField() != null && (user.getFieldId() == LOBBY || user.getFieldId() == EXIT || run(user) != null);
    }

    public static boolean isMonsterBox(Reactor box) {
        return box.getTemplateId() >= 8091000 && box.getTemplateId() <= 8091004;
    }

    @Script("JPludiMob0") public static void box0(ScriptManager sm) { openBox(sm); }
    @Script("JPludiMob1") public static void box1(ScriptManager sm) { openBox(sm); }
    @Script("JPludiMob2") public static void box2(ScriptManager sm) { openBox(sm); }
    @Script("JPludiMob3") public static void box3(ScriptManager sm) { openBox(sm); }
    @Script("JPludiMob4") public static void box4(ScriptManager sm) { openBox(sm); }

    static void openBox(ScriptManager sm) {
        var field = sm.getField();
        var instance = run(sm.getUser());
        if (instance == null || sm.getUser().getField() != field || field.getFieldId() < FIRST || field.getFieldId() >= GOAL
                || !(sm.getSource() instanceof Reactor box) || !isMonsterBox(box) || !box.isLastState()) return;
        String flag = "maze_box_" + field.getFieldId() + "_" + box.getId();
        if (instance.getVariable(flag).isPresent()) return;
        instance.setVariable(flag, "1");
        int[] types = MONSTERS[box.getTemplateId() - 8091000];
        for (int i=0;i<4;i++) {
            var template = MobProvider.getMobTemplate(types[i%types.length]).orElseThrow();
            int x = box.getX() + (i-1)*23;
            var floor = field.getFootholdBelow(x, box.getY() - 30)
                    .or(() -> field.getFootholdBelow(box.getX(), box.getY()-30)).orElse(null);
            if (floor == null) continue;
            x = Math.clamp(x, floor.getX1(), floor.getX2());
            var mob = new Mob(template, null, x, floor.getYFromX(x), floor.getSn());
            field.getMobPool().addMob(mob);
            instance.setVariable("maze_mob_"+field.getFieldId()+"_"+mob.getId(), "1");
        }
    }

    static void awardTicket(Instance instance, Mob mob) {
        var field = mob.getField();
        if (field.getFieldId() < FIRST || field.getFieldId() >= GOAL || mob.getHp() > 0) return;
        String flag = "maze_mob_"+field.getFieldId()+"_"+mob.getId();
        if (!instance.getVariable(flag).orElse("").equals("1")) return;
        var owner = field.getUserPool().getById(mob.getFinishingAttackerId()).orElse(null);
        if (owner == null || run(owner) != instance) return;
        instance.setVariable(flag, "0");
        var template = ItemProvider.getItemInfo(TICKET).orElseThrow();
        var random = ThreadLocalRandom.current();
        int amount = mob.getTemplateId() == 7130100 ? (random.nextInt(4)==0?25:50) : random.nextInt(3,6);
        var item = template.createItem(owner.getNextItemSn(), amount, ItemVariationOption.NORMAL);
        field.getDropPool().addDrop(Drop.item(DropOwnType.PARTYOWN, mob, item, owner.getPartyId()),
                DropEnterType.CREATE, mob.getX(), mob.getY()-GameConstants.DROP_HEIGHT, 0);
    }

    public static int tickets(User user) { return user.getInventoryManager().getItemCount(TICKET); }

    /** A delivered player drop is for the leader; crew only collect fresh monster loot. */
    public static boolean crewCollects(Drop drop, User bot) {
        return drop.getItem()!=null && drop.getItem().getItemId()==TICKET
                && drop.getSource() instanceof Mob && drop.canPickUp(bot);
    }

    public static boolean deliverStack(User bot,User leader) {
        var instance=run(bot);
        if(instance==null || instance!=run(leader) || !bot.isAutomated() || !leader.isPartyBoss()
                || bot.getField()!=leader.getField() || bot.getFieldId()!=GOAL || bot.getFoothold()<=0
                || Math.abs(bot.getX()-leader.getX())>24 || Math.abs(bot.getY()-leader.getY())>26) return false;
        int slot=CrewActions.position(bot,TICKET);
        if(slot==0) return false;
        var item=bot.getInventoryManager().getInventoryByType(InventoryType.ETC).getItem(slot);
        if(item==null) return false;
        int before=tickets(bot);
        CrewActions.drop(bot,TICKET,item.getQuantity());
        return tickets(bot)<before;
    }

    @Script("party_ludimaze_goal")
    public static void pietri(ScriptManager sm) {
        var leader = sm.getUser();
        var instance = run(leader);
        if (instance == null || sm.getFieldId() != GOAL || instance.getVariable(CLEAR).isPresent()) return;
        if (!leader.isPartyBoss() || sm.getField().getUserPool().getPartyMembers(leader.getPartyId()).size() < 3
                || !instance.getUsers().stream().allMatch(member -> member.getField() == leader.getField())) {
            sm.sayOk("Have the leader bring the whole party to this room.");
            return;
        }
        int count = tickets(leader);
        if (count < NEEDED || !sm.removeItem(TICKET,count)) {
            sm.sayOk("The leader needs at least thirty tickets.");
            return;
        }
        instance.setVariable(CLEAR,Integer.toString(count));
        sm.partyWarp(REWARD,"sp");
    }

    @Script("party_ludimaze_success")
    public static void reward(ScriptManager sm) {
        var user = sm.getUser();
        var instance = run(user);
        if (instance == null || sm.getFieldId() != REWARD || instance.getVariable(CLEAR).isEmpty()) return;
        String key = "lmpq_paid_" + user.getCharacterId();
        if (instance.getVariable(key).isEmpty()) {
            int choice = ThreadLocalRandom.current().nextInt(PRIZES.length);
            int[] prize = PRIZES[choice];
            if (!sm.addItem(prize[0], prize[1])) {
                sm.sayOk("Make room in your inventory before claiming the Maze reward.");
                return;
            }
            instance.setVariable(key,"1");
            sm.addExp(ServerConfig.applyPqExpRate(50 * Integer.parseInt(instance.getVariable(CLEAR).orElseThrow())));
        }
        sm.warp(EXIT,"sp");
    }

    @Script("party_ludimaze_fail")
    public static void exit(ScriptManager sm) {
        if (sm.getFieldId() == EXIT) sm.warp(LOBBY,LOBBY_PORTAL);
    }

    public static List<PortalInfo> routes(int room) {
        return MapProvider.getMapInfo(room).stream().flatMap(m -> m.getPortalInfos().stream())
                .filter(p -> p.getDestinationFieldId() >= FIRST && p.getDestinationFieldId() <= GOAL)
                .sorted(Comparator.comparingInt(PortalInfo::getX)).toList();
    }

    public record Step(PortalInfo portal,int distance) {}

    public static Optional<Step> nextStep(int from,int goal) {
        if (from == goal) return Optional.empty();
        record Visit(int room,PortalInfo initial,int hops) {}
        var seen = new HashSet<Integer>();
        var queue = new ArrayDeque<Visit>();
        seen.add(from);
        queue.add(new Visit(from,null,0));
        while (!queue.isEmpty()) {
            var current = queue.removeFirst();
            for (var portal : routes(current.room())) {
                int destination = portal.getDestinationFieldId();
                if (!seen.add(destination)) continue;
                var first = current.initial() == null ? portal : current.initial();
                if (destination == goal) return Optional.of(new Step(first,current.hops()+1));
                queue.addLast(new Visit(destination,first,current.hops()+1));
            }
        }
        return Optional.empty();
    }
}
