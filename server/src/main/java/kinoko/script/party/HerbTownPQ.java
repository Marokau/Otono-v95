package kinoko.script.party;

import kinoko.bot.HerbCrewService;
import kinoko.packet.field.FieldPacket;
import kinoko.packet.world.WvsContext;
import kinoko.provider.MobProvider;
import kinoko.provider.map.LifeInfo;
import kinoko.provider.map.LifeType;
import kinoko.script.common.Script;
import kinoko.script.common.ScriptHandler;
import kinoko.script.common.ScriptManager;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.GameConstants;
import kinoko.world.field.Field;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.mob.Mob;
import kinoko.world.field.mob.MobLeaveType;
import kinoko.world.user.User;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Lord Pirate main-route draft. Optional rooms and a dedicated crew remain to be verified. */
public final class HerbTownPQ extends ScriptHandler {
    public static final int LOBBY = 251010404;
    public static final int APPROACH = 925100000;
    public static final int HEAD = 925100100;
    public static final int DECK_ONE = 925100200;
    public static final int DECK_TWO = 925100300;
    public static final int KEYS = 925100400;
    public static final int BOSS = 925100500;
    public static final int REWARD = 925100600;
    public static final int OLD_KEY = 4001117;
    static final int FIRST_DOOR = 2519000;
    public static final int DECK_BARREL = 2511001;
    public static final int LORD_PIRATE = 9300119;
    private static final String BOSS_DEFEATED = "herb_boss_defeated";
    static final int[] WAVE_MOBS = {9300114, 9300115, 9300116};
    static final int[] MARKS = {4001120, 4001121, 4001122};
    static final int MARKS_REQUIRED = 20;
    private static final String RUN = "herb_preview";
    private static final String PARTY = "herb_party";
    private static final String INITIALIZED = "herb_initialized";
    private static final String WAVE = "herb_wave";
    private static final String ACTIVE = "herb_wave_active";
    private static final String DEADLINE = "herb_deadline";
    private static final String FAILED = "herb_failed";

    static boolean eligible(int level, int hp) {
        return level >= 55 && level <= 100 && hp > 0;
    }

    @Script("davyJohn_enter")
    public static void guonEntry(ScriptManager sm) {
        if (sm.getFieldId() != LOBBY) return;
        final int choice = sm.askMenu("#e<Party Quest: Lord Pirate>#n\r\n"
                + "Wu Yang is being held aboard the pirate ship. Can your party help bring him back?", Map.of(
                0, "Enter the pirate ship with my party.",
                1, "Tell me about Lord Pirate.",
                2, PqDialogue.BOT_PQ_MENU_OPTION));
        switch (choice) {
            case 0 -> enter(sm);
            case 1 -> sm.sayOk("Gather three to six adventurers, levels 55 to 100, and have your party leader speak to me. "
                    + "Fight your way aboard the ship and rescue Wu Yang from Lord Pirate.");
            case 2 -> guonCrewMenu(sm);
        }
    }

    private static void guonCrewMenu(ScriptManager sm) {
        final int choice = sm.askMenu(PqDialogue.BOT_PQ_MENU_TITLE
                + "\r\nFive companions can join you. You remain the party leader.", Map.of(
                0, "Assemble a Lord Pirate bot party for me.",
                1, "Dismiss my Lord Pirate bot crew.",
                2, "Close"));
        if (choice == 0) {
            final var leader = sm.getUser();
            if (!eligible(leader.getLevel(), leader.getHp())) {
                sm.sayOk("A living level 55 to 100 adventurer must lead this crew.");
                return;
            }
            sm.sayOk(HerbCrewService.assemble(leader));
        } else if (choice == 1) {
            HerbCrewService.dismiss(sm.getUser());
            sm.sayOk("Your Lord Pirate crew has been dismissed.");
        }
    }

    @Script("davy_next00")
    public static void lobbyDoor(ScriptManager sm) {
        if (sm.getFieldId() == LOBBY) sm.message("Have your party leader speak to Guon to begin.");
    }

    private static void enter(ScriptManager sm) {
        User leader = sm.getUser();
        if (!leader.isPartyBoss() || leader.getPartyId() == 0) {
            sm.sayOk("Ask your party leader to speak to Guon.");
            return;
        }
        final int members = sm.getField().getUserPool().getPartyMembers(leader.getPartyId()).size();
        if (members < 3 || members > 6 || !sm.checkParty(3, member -> eligible(member.getLevel(), member.getHp()))) {
            sm.sayOk("Bring three to six living party members, levels 55–100, to this map.");
            return;
        }
        if (HerbCrewService.hasCrew(leader) && !HerbCrewService.prepareEntry(leader)) {
            sm.sayOk("Wait for all five companions to join.");
            return;
        }
        final int average = (int) sm.getField().getUserPool().getPartyMembers(leader.getPartyId()).stream()
                .mapToInt(User::getLevel).average().orElse(70);
        sm.partyWarpInstance(List.of(APPROACH, HEAD, DECK_ONE, DECK_TWO, KEYS, BOSS, REWARD), "sp", LOBBY, 36 * 60,
                Map.of(RUN, "1", PARTY, Integer.toString(leader.getPartyId()), "herb_average_level", Integer.toString(average)));
        final Field field = leader.getField();
        final Instance instance = run(field, leader);
        if (instance == null || field.getFieldId() != APPROACH) return;
        instance.requireParty(leader.getPartyId());
        instance.setRestrictedItems(List.of(MARKS[0], MARKS[1], MARKS[2], OLD_KEY));
        initializeApproach(field, instance);
        startTimer(field, instance, 4 * 60);
        instance.setUpdateHandler(HerbTownPQ::tick);
        instance.setMobDefeatedHandler(mob -> onMobDefeated(instance, mob));
        sm.message("Defeat all the Bellflower Roots and Jars, then use the right-hand portal.");
    }

    public static boolean isCrewField(User user) {
        return user.getField() != null && (user.getFieldId() == LOBBY || run(user.getField(), user) != null);
    }

    /** Read the same completion conditions enforced by the normal portals and NPC. */
    public static String crewStageProgress(User leader) {
        var field = leader.getField();
        var instance = run(field, leader);
        if (instance == null) return null;
        return switch (field.getFieldId()) {
            case HEAD -> {
                int phase = wave(instance);
                if (phase >= MARKS.length) yield "PPQ: Ship's Head is clear. Take the right-hand portal.";
                if (phase > 0 && activeMark(leader) == 0) yield "PPQ: Ship's Head: Marks accepted. Talk to Guon to start wave " + (phase + 1) + ".";
                yield null;
            }
            case DECK_ONE -> deckCleared(field, instance) ? "PPQ: Deck I is clear. Take the right-hand portal." : null;
            case DECK_TWO -> deckCleared(field, instance) ? "PPQ: Deck II is clear. Take the right-hand portal." : null;
            case KEYS -> keysCleared(field) ? "PPQ: Key Room is clear. All four doors are sealed. Take the right-hand portal." : null;
            case BOSS -> instance.getVariable(BOSS_DEFEATED).isPresent()
                    ? "PPQ: Captain's Room is clear. Talk to Wu Yang to move to the rewards room." : null;
            default -> null;
        };
    }

    public static int activeMark(User user) {
        final var instance = run(user.getField(), user);
        if (instance == null || user.getFieldId() != HEAD || !"1".equals(instance.getVariable(ACTIVE).orElse(""))) return 0;
        final int phase = wave(instance);
        return phase < MARKS.length ? MARKS[phase] : 0;
    }

    public static int crewMarks(User leader) {
        final var instance = run(leader.getField(), leader);
        return instance == null ? 0 : Integer.parseInt(instance.getVariable("herb_crew_marks_" + wave(instance)).orElse("0"));
    }

    public static boolean bankOneMark(User bot, User leader) {
        final var instance = run(bot.getField(), bot);
        final int item = activeMark(bot);
        if (instance == null || instance != run(leader.getField(), leader)
                || !bot.isAutomated() || bot.getField() != leader.getField() || item == 0) return false;
        final int banked = crewMarks(leader);
        if (banked >= MARKS_REQUIRED) return false;
        final var removed = bot.getInventoryManager().removeItem(item, 1);
        if (removed.isEmpty()) return false;
        bot.write(WvsContext.inventoryOperation(removed.get(), false));
        instance.setVariable("herb_crew_marks_" + wave(instance), Integer.toString(banked + 1));
        return true;
    }

    static Instance run(Field field, User user) {
        if (field == null || user == null || user.getField() != field || user.getPartyId() == 0
                || !(field.getFieldStorage() instanceof InstanceFieldStorage storage)) return null;
        var instance = storage.getInstance();
        return "1".equals(instance.getVariable(RUN).orElse(""))
                && !instance.getVariable(FAILED).isPresent()
                && Integer.toString(user.getPartyId()).equals(instance.getVariable(PARTY).orElse(""))
                && instance.getExpireTime().isAfter(Instant.now()) ? instance : null;
    }

    static boolean recoverSavedRoom(ScriptManager sm) {
        var field = sm.getField();
        boolean pirateRoom = switch (field.getFieldId()) {
            case APPROACH, HEAD, DECK_ONE, DECK_TWO, KEYS, BOSS, REWARD,
                 925100201, 925100202, 925100301, 925100302, 925100700 -> true;
            default -> false;
        };
        if (!pirateRoom || field.getFieldStorage() instanceof InstanceFieldStorage) return false;
        sm.warp(LOBBY, "sp");
        return true;
    }

    static void initializeApproach(Field field, Instance instance) {
        if (field.getFieldId() != APPROACH || instance.getVariable(INITIALIZED).isPresent()) return;
        field.setMobSpawn(false);
        var initial = field.getMapInfo().getLifeInfos().stream()
                .filter(life -> life.getLifeType() == LifeType.MOB && isApproachMob(life.getTemplateId()))
                .toList();
        if (initial.isEmpty()) return;
        for (var spawn : initial) spawn(field, spawn);
        instance.setVariable(INITIALIZED, "1");
    }

    static boolean isApproachMob(int id) {
        return id >= 9300108 && id <= 9300111;
    }

    static boolean approachClear(Field field, Instance instance) {
        return field.getFieldId() == APPROACH && instance.getVariable(INITIALIZED).isPresent()
                && field.getMobPool().getBy(mob -> isApproachMob(mob.getTemplateId())).isEmpty();
    }

    static boolean announceApproachClear(Field field, Instance instance) {
        final String announced = "herb_approach_clear_announced";
        if (instance.getVariable(announced).isPresent() || !approachClear(field, instance)) return false;
        instance.setVariable(announced, "1");
        field.broadcastPacket(kinoko.packet.field.FieldEffectPacket.screen("quest/party/clear"));
        field.broadcastPacket(kinoko.packet.world.MessagePacket.system(
                "PPQ: The jar room is clear. Take the right-hand portal."));
        return true;
    }

    @Script("davy_next0")
    public static void approachDoor(ScriptManager sm) {
        final Instance instance = run(sm.getField(), sm.getUser());
        if (instance == null) { recoverSavedRoom(sm); return; }
        if (sm.getFieldId() != APPROACH) return;
        if (!sm.getUser().isPartyBoss() || !approachClear(sm.getField(), instance)) {
            sm.message("Defeat the remaining roots and jars, then have the leader use the portal.");
            return;
        }
        announceApproachClear(sm.getField(), instance);
        final Field next = instance.getFieldStorage().getFieldById(HEAD).orElseThrow();
        next.setMobSpawn(false);
        sm.partyWarp(HEAD, "sp");
        startTimer(next, instance, 6 * 60);
        sm.message("Speak to Guon to call the first pirate wave.");
    }

    @Script("davyJohn_play")
    public static void guonInRun(ScriptManager sm) {
        final Instance instance = run(sm.getField(), sm.getUser());
        if (instance == null) { recoverSavedRoom(sm); return; }
        if (sm.getFieldId() != HEAD || !sm.getUser().isPartyBoss()) {
            if (sm.askYesNo("Ask the leader to handle the stage objective. Would you like to leave?")) sm.warp(LOBBY, "sp");
            return;
        }
        if (wave(instance) >= MARKS.length) {
            sm.sayOk("All three sets of marks are collected. The right-hand door is open.");
            return;
        }
        final int answer = sm.askMenu("Each pirate wave requires twenty of its own marks.", Map.of(
                0, "Call the current pirate wave",
                1, "Turn in twenty pirate marks",
                2, "Leave Lord Pirate"));
        if (run(sm.getField(), sm.getUser()) != instance) return;
        final int wave = wave(instance);
        if (wave >= MARKS.length) return;
        if (answer == 0) {
            if (!"1".equals(instance.getVariable(ACTIVE).orElse(""))) {
                instance.setVariable(ACTIVE, "1");
                refillWave(sm.getField(), instance);
            }
            sm.sayOk("Collect twenty #t" + MARKS[wave] + "# from this wave.");
        } else if (answer == 1) {
            final int needed = MARKS_REQUIRED - crewMarks(sm.getUser());
            if (instance.getVariable(ACTIVE).orElse("").equals("1") && (needed == 0 || sm.removeItem(MARKS[wave], needed))) {
                instance.setVariable(ACTIVE, "0");
                instance.setVariable(WAVE, Integer.toString(wave + 1));
                var field = sm.getField();
                // HEAD already has ambient spawning disabled. Do not bulk-clear with REMAINHP.
                var outgoing = new ArrayList<Mob>();
                field.getMobPool().forEach(mob -> {
                    if (mob.getTemplateId() == WAVE_MOBS[wave]) outgoing.add(mob);
                });
                // Standard removal informs the client without kills, rewards, or drops.
                outgoing.forEach(mob -> field.getMobPool().removeMob(mob, MobLeaveType.ETC));
                sm.sayOk(wave + 1 == MARKS.length
                        ? "All marks turned in. Take the right-hand portal."
                        : "Marks accepted. Speak with me to call the next wave.");
            } else {
                sm.sayOk("Bring twenty marks from the active wave.");
            }
        } else if (answer == 2) {
            sm.warp(LOBBY, "sp");
        }
    }

    @Script("davy_next1")
    public static void headDoor(ScriptManager sm) {
        final Instance instance = run(sm.getField(), sm.getUser());
        if (instance == null) { recoverSavedRoom(sm); return; }
        if (sm.getFieldId() != HEAD) return;
        if (!sm.getUser().isPartyBoss() || wave(instance) < MARKS.length) {
            sm.message("The leader must turn in all three sets of marks before using this portal.");
            return;
        }
        sm.partyWarp(DECK_ONE, "sp");
        startTimer(instance.getFieldStorage().getFieldById(DECK_ONE).orElseThrow(), instance, 6 * 60);
        sm.message("Open the pirate barrels and defeat the pirates on this deck.");
    }

    @Script("davyMob1")
    public static void deckBarrel(ScriptManager sm) {
        final Field field = sm.getField();
        final var instance = run(field, sm.getUser());
        if (instance == null || (field.getFieldId() != DECK_ONE && field.getFieldId() != DECK_TWO)
                || !(sm.getSource() instanceof kinoko.world.field.reactor.Reactor barrel)
                || barrel.getTemplateId() != DECK_BARREL || !barrel.isLastState()) return;
        final String key = "herb_barrel_" + field.getFieldId() + "_" + barrel.getId();
        if (instance.getVariable(key).isPresent()) return;
        instance.setVariable(key, "1");
        for (int offset : new int[] {-48, -24, 0, 24, 48, 72}) {
            final int template = field.getFieldId() == DECK_TWO && offset == -48 ? 9300123
                    : offset % 48 == 0 ? 9300124 : 9300125;
            spawnAt(field, template, barrel.getX() + offset, barrel.getY() - 25);
        }
    }

    static boolean deckCleared(Field field, Instance instance) {
        var barrels = new java.util.ArrayList<kinoko.world.field.reactor.Reactor>();
        field.getReactorPool().forEach(barrel -> {
            if (barrel.getTemplateId() == DECK_BARREL) barrels.add(barrel);
        });
        return !barrels.isEmpty() && barrels.stream().allMatch(barrel ->
                instance.getVariable("herb_barrel_" + field.getFieldId() + "_" + barrel.getId()).isPresent())
                && field.getMobPool().getBy(mob -> mob.getTemplateId() >= 9300123 && mob.getTemplateId() <= 9300125).isEmpty();
    }

    @Script("davy_next2")
    public static void firstDeckExit(ScriptManager sm) {
        deckExit(sm, DECK_ONE, DECK_TWO);
    }

    @Script("davy_next3")
    public static void secondDeckExit(ScriptManager sm) {
        deckExit(sm, DECK_TWO, KEYS);
    }

    private static void deckExit(ScriptManager sm, int current, int next) {
        var instance = run(sm.getField(), sm.getUser());
        if (instance == null) { recoverSavedRoom(sm); return; }
        if (sm.getFieldId() != current) return;
        if (!sm.getUser().isPartyBoss() || !deckCleared(sm.getField(), instance)) {
            sm.message("Open the pirate barrels and defeat every pirate before leaving this deck.");
            return;
        }
        final var nextField = instance.getFieldStorage().getFieldById(next).orElseThrow();
        nextField.setMobSpawn(false);
        if (next == KEYS) initializeKeys(nextField);
        sm.partyWarp(next, "sp");
        startTimer(nextField, instance, 6 * 60);
        if (next == KEYS) sm.message("Loot Old Metal Keys and drop one at each of the four doors.");
    }

    private static void initializeKeys(Field field) {
        for (var life : field.getMapInfo().getLifeInfos()) {
            if (life.getLifeType() == LifeType.MOB && life.getMobTime() < 0) spawn(field, life);
        }
        refillKeys(field);
    }

    public static java.util.List<kinoko.world.field.reactor.Reactor> keyDoors(Field field) {
        var doors = new java.util.ArrayList<kinoko.world.field.reactor.Reactor>();
        field.getReactorPool().forEach(door -> {
            if (door.getTemplateId() >= FIRST_DOOR && door.getTemplateId() < FIRST_DOOR + 4) doors.add(door);
        });
        return doors;
    }

    public static boolean acceptsKeyAt(kinoko.world.field.reactor.Reactor door, int x, int y) {
        return !door.isLastState()
                && kinoko.provider.ReactorProvider.getReactorTemplate(door.getTemplateId())
                    .flatMap(template -> template.getDropEvent(door.getState(), OLD_KEY, 0, 0))
                    .map(event -> event.getRect().translate(door.getX(), door.getY()).isInsideRect(x, y))
                    .orElse(false);
    }

    public static boolean validKeyStand(Field field, kinoko.world.field.reactor.Reactor door, int x, int y) {
        final var bounds = field.getMapInfo().getRootBounds();
        final int left = bounds.getLeft() + GameConstants.DROP_BOUND_OFFSET;
        final int right = bounds.getRight() - GameConstants.DROP_BOUND_OFFSET;
        final int dropX = left <= right ? Math.clamp(x, left, right) : x;
        final int dropY = field.getFootholdBelow(dropX, y).map(fh -> fh.getYFromX(dropX)).orElse(y);
        return acceptsKeyAt(door, dropX, dropY);
    }

    /** Leave a freshly placed key alone while the native reactor consumes it. */
    public static boolean awaitingKeyDeposit(kinoko.world.field.reactor.Reactor door, Drop drop, Instant now) {
        return drop.getItem() != null && drop.getItem().getItemId() == OLD_KEY
                && drop.getCreateTime().plusSeconds(GameConstants.REACTOR_DROP_DELAY + 1).isAfter(now)
                && acceptsKeyAt(door, drop.getX(), drop.getY());
    }

    public static boolean keysCleared(Field field) {
        var doors = keyDoors(field);
        return field.getFieldId() == KEYS && doors.size() == 4
                && doors.stream().allMatch(kinoko.world.field.reactor.Reactor::isLastState);
    }

    private static void refillKeys(Field field) {
        var doors = keyDoors(field);
        if (doors.size() != 4 || keysCleared(field)) return;
        for (var life : field.getMapInfo().getLifeInfos()) {
            if (life.getLifeType() != LifeType.MOB || life.getMobTime() != 0) continue;
            final var nearest = doors.stream().min(java.util.Comparator.comparingInt(door ->
                    Math.abs(door.getX() - life.getX()) + 2 * Math.abs(door.getY() - life.getY()))).orElseThrow();
            if (nearest.isLastState()) continue;
            if (field.getMobPool().getBy(mob -> Math.abs(mob.getX() - life.getX()) < 55
                    && Math.abs(mob.getY() - life.getY()) < 45).isEmpty() && field.getMobPool().getCount() < 40) {
                spawn(field, life);
            }
        }
    }

    @Script("davyScript0") public static void doorOne(ScriptManager sm) { reportDoor(sm); }
    @Script("davyScript1") public static void doorTwo(ScriptManager sm) { reportDoor(sm); }
    @Script("davyScript2") public static void doorThree(ScriptManager sm) { reportDoor(sm); }
    @Script("davyScript3") public static void doorFour(ScriptManager sm) { reportDoor(sm); }

    private static void reportDoor(ScriptManager sm) {
        if (run(sm.getField(), sm.getUser()) != null && sm.getFieldId() == KEYS && keysCleared(sm.getField()))
            sm.message("All four doors are sealed. Use the right-hand portal.");
    }

    @Script("davy_next4")
    public static void captainDoor(ScriptManager sm) {
        final var instance = run(sm.getField(), sm.getUser());
        if (instance == null) { recoverSavedRoom(sm); return; }
        if (sm.getFieldId() != KEYS) return;
        if (!sm.getUser().isPartyBoss() || !keysCleared(sm.getField())) {
            sm.message("Seal all four doors before entering the captain's room.");
            return;
        }
        final var boss = instance.getFieldStorage().getFieldById(BOSS).orElseThrow();
        if (!spawnAt(boss, LORD_PIRATE, 777, 140)) {
            sm.message("The captain encounter could not load.");
            return;
        }
        sm.partyWarp(BOSS, "sp");
        startTimer(boss, instance, 8 * 60);
        sm.message("Defeat Lord Pirate, then speak to Wu Yang.");
    }

    private static boolean spawnAt(Field field, int id, int x, int y) {
        final var template = MobProvider.getMobTemplate(id).orElse(null);
        if (template == null) return false;
        final var foothold = field.getFootholdBelow(x, y);
        field.getMobPool().addMob(new Mob(template, null, x, foothold.map(fh -> fh.getYFromX(x)).orElse(y),
                foothold.map(fh -> fh.getSn()).orElse(0)));
        return true;
    }

    private static void onMobDefeated(Instance instance, Mob mob) {
        final var field = mob.getField();
        if (field.getFieldId() != BOSS || mob.getTemplateId() != LORD_PIRATE || instance.getVariable(BOSS_DEFEATED).isPresent()) return;
        final var wu = kinoko.provider.NpcProvider.getNpcTemplate(2094001).orElse(null);
        if (wu == null) return;
        final int x = 411;
        final var floor = field.getFootholdBelow(x, 180);
        final int y = floor.map(fh -> fh.getYFromX(x)).orElse(238);
        field.getNpcPool().addNpc(new kinoko.world.field.npc.Npc(wu, x, y, x - 30, x + 30,
                floor.map(fh -> fh.getSn()).orElse(0), false));
        instance.setVariable(BOSS_DEFEATED, "1");
        instance.setVariable(DEADLINE, "0");
        field.broadcastPacket(kinoko.packet.field.FieldEffectPacket.screen("quest/party/clear"));
    }

    @Script("davy_clear")
    public static void wuYang(ScriptManager sm) {
        final var instance = run(sm.getField(), sm.getUser());
        if (instance == null) { recoverSavedRoom(sm); return; }
        if (instance.getVariable(BOSS_DEFEATED).isEmpty()) return;
        if (sm.getFieldId() == BOSS) {
            if (!sm.getUser().isPartyBoss()) {
                sm.sayOk("Have the leader speak to Wu Yang first.");
                return;
            }
            sm.partyWarp(REWARD, "sp");
            return;
        }
        if (sm.getFieldId() != REWARD) return;
        final String awarded = "herb_award_" + sm.getUser().getCharacterId();
        if (instance.getVariable(awarded).isEmpty()) {
            final int startAverage = Integer.parseInt(instance.getVariable("herb_average_level").orElse("70"));
            sm.addExp(kinoko.server.ServerConfig.applyPqExpRate(baseExp(startAverage)));
            instance.setVariable(awarded, "1");
            sm.sayNext("Lord Pirate is defeated. Here is your experience reward.");
        }
        sm.warp(LOBBY, "sp");
    }

    static int baseExp(int average) {
        return average < 60 ? 42_000 : average < 70 ? 35_000 : 28_000;
    }


    static int wave(Instance instance) {
        return Integer.parseInt(instance.getVariable(WAVE).orElse("0"));
    }

    static void refillWave(Field field, Instance instance) {
        final int index = wave(instance);
        if (field.getFieldId() != HEAD || index >= WAVE_MOBS.length
                || !"1".equals(instance.getVariable(ACTIVE).orElse(""))) return;
        final int template = WAVE_MOBS[index];
        final int cap = 20;
        int remaining = cap - field.getMobPool().getCount();
        if (remaining <= 0) return;
        for (var life : field.getMapInfo().getLifeInfos()) {
            if (life.getLifeType() != LifeType.MOB || life.getTemplateId() != template) continue;
            if (field.getMobPool().getBy(mob -> Math.abs(mob.getX() - life.getX()) <= 45
                    && Math.abs(mob.getY() - life.getY()) <= 45).isPresent()) continue;
            if (spawn(field, life) && --remaining == 0) break;
        }
    }

    private static boolean spawn(Field field, LifeInfo spawn) {
        var template = MobProvider.getMobTemplate(spawn.getTemplateId()).orElse(null);
        if (template == null) return false;
        field.getMobPool().addMob(new Mob(template, null, spawn.getX(), spawn.getY(), spawn.getFh()));
        return true;
    }

    private static void startTimer(Field field, Instance instance, int seconds) {
        instance.setVariable(DEADLINE, Long.toString(Instant.now().plusSeconds(seconds).getEpochSecond()));
        field.broadcastPacket(FieldPacket.clock(seconds));
    }

    private static void tick(Instance instance) {
        final long deadline = Long.parseLong(instance.getVariable(DEADLINE).orElse("0"));
        if (deadline > 0 && Instant.now().getEpochSecond() >= deadline) {
            if (instance.getVariable(FAILED).isPresent()) return;
            instance.setVariable(FAILED, "1");
            for (User user : instance.getUsers()) {
                user.write(WvsContext.scriptProgressMessage("Time is up. Returning to Guon."));
                user.getConnectedServer().getFieldById(LOBBY).ifPresent(field ->
                        field.getPortalByName("sp").ifPresent(portal -> user.warp(field, portal, false, false)));
            }
            return;
        }
        final Field approach = instance.getFieldStorage().getFieldById(APPROACH).orElse(null);
        if (approach != null && approach.getUserPool().getCount() > 0) announceApproachClear(approach, instance);
        final Field head = instance.getFieldStorage().getFieldById(HEAD).orElse(null);
        if (head != null && head.getUserPool().getCount() > 0) refillWave(head, instance);
        final Field keys = instance.getFieldStorage().getFieldById(KEYS).orElse(null);
        if (keys != null && keys.getUserPool().getCount() > 0) refillKeys(keys);
    }
}
