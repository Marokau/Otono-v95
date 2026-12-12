package kinoko.script.party;

import kinoko.bot.EllinCrewService;
import kinoko.provider.MobProvider;
import kinoko.provider.map.LifeType;
import kinoko.script.common.Script;
import kinoko.script.common.ScriptHandler;
import kinoko.script.common.ScriptManager;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.field.Field;
import kinoko.world.field.mob.Mob;
import kinoko.world.user.User;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Ellin Forest party route. Live client and dedicated crew verification are still pending. */
public final class EllinForestPQ extends ScriptHandler {
    public static final int LOBBY = 300030100;
    static final int ENTRANCE = 930000000;
    static final int STAGE_ONE = 930000100;
    static final int STAGE_TWO = 930000200;
    static final int MAZE = 930000300;
    static final int CAPTURE = 930000400;
    static final int JUMP = 930000500;
    static final int BOSS = 930000600;
    static final int REWARD = 930000700;
    static final int RECOVERY = 930000800;
    static final int POISONED_LORD_TREE = 9300172;
    static final int TIME_LIMIT = 30 * 60;

    private static final String RUN = "ellin_preview";
    private static final String PARTY = "ellin_party";
    private static final String INITIALIZED = "ellin_stage_one_initialized";

    static boolean eligible(int level, int job, int hp) {
        return level >= 44 && level <= 55 && job >= 0 && job < 600 && hp > 0;
    }

    @Script("party6_entry")
    public static void party6_entry(ScriptManager sm) {
        if (sm.getFieldId() != LOBBY) return;
        final int answer = sm.askMenu("#e<Party Quest: Forest of Poison Haze>#n\r\n"
                + "There's a dangerous man here! Don't come too close!\r\n"
                + "If your party can help save our forest, have your party leader speak to me.", Map.of(
                0, "I want to participate in the party quest.",
                1, "I would like to hear more details.",
                2, "I would like to see my rank or exchange Altaire Fragments.",
                3, PqDialogue.BOT_PQ_MENU_OPTION));
        if (answer == 1) {
            sm.sayOk("There's a man in a black robe spreading poison through the forest. "
                    + "Gather four to six Adventurers at levels 44 to 55 and help us drive it out. You have 30 minutes.");
            return;
        }
        if (answer == 2) {
            EllinRewards.menu(sm);
            return;
        }
        if (answer == 3) {
            final int botChoice = sm.askMenu(PqDialogue.BOT_PQ_MENU_TITLE
                    + "\r\nThree companions will help you. You remain party leader.", Map.of(
                    0, "Assemble an Ellin bot party for me.",
                    1, "Dismiss my Ellin bot crew.",
                    2, "Close"));
            if (botChoice == 0) {
                var user = sm.getUser();
                if (!eligible(user.getLevel(), user.getJob(), user.getHp())) {
                    sm.sayOk("A living level 44–55 Adventurer must lead this crew.");
                } else {
                    sm.sayOk(EllinCrewService.assemble(user));
                }
            } else if (botChoice == 1) {
                EllinCrewService.dismiss(sm.getUser());
                sm.sayOk("Your Ellin crew has been dismissed.");
            }
            return;
        }
        if (answer != 0) return;
        var user = sm.getUser();
        if (!user.isPartyBoss() || user.getPartyId() == 0) {
            sm.sayOk("Your party leader must speak to me to enter the forest.");
            return;
        }
        var party = sm.getField().getUserPool().getPartyMembers(user.getPartyId());
        if (party.size() < 4 || party.size() > 6
                || !sm.checkParty(4, member -> eligible(member.getLevel(), member.getJob(), member.getHp()))) {
            sm.sayOk("Bring four to six living Adventurers, levels 44 to 55, to this map.");
            return;
        }
        if (EllinCrewService.hasCrew(user) && !EllinCrewService.prepareEntry(user)) {
            sm.sayOk("Wait for all three companions before entering.");
            return;
        }
        sm.partyWarpInstance(List.of(ENTRANCE, STAGE_ONE, STAGE_TWO, MAZE, CAPTURE, JUMP, BOSS, RECOVERY, REWARD), "sp", LOBBY, TIME_LIMIT,
                Map.of(RUN, "1", PARTY, Integer.toString(user.getPartyId()),
                        EllinRewards.START, Long.toString(Instant.now().getEpochSecond())));
        var run = activeRun(user.getField(), user);
        if (run != null) {
            run.requireParty(user.getPartyId());
            run.getUsers().forEach(member -> EllinRewards.recordEntry(run, member));
        }
    }

    public static boolean isCrewField(User user) {
        final var field = user.getField();
        return field != null && (field.getFieldId() == LOBBY || activeRun(field, user) != null);
    }

    private static Instance preview(ScriptManager sm) {
        return activeRun(sm.getField(), sm.getUser());
    }

    static Instance activeRun(Field field, User member) {
        if (field == null || member == null || member.getField() != field || member.getPartyId() == 0
                || !(field.getFieldStorage() instanceof InstanceFieldStorage storage)) return null;
        var instance = storage.getInstance();
        return instance.getVariable(RUN).orElse("").equals("1")
                && instance.getVariable(PARTY).orElse("").equals(Integer.toString(member.getPartyId()))
                && instance.getExpireTime().isAfter(Instant.now()) ? instance : null;
    }

    static final int FAIRY_WEATHER = 5120023;

    static String stageBanner(int fieldId) {
        // Native stage-message maps; wording adapted to the current v95 route.
        return switch (fieldId) {
            case ENTRANCE, 930000010 -> "Welcome to the Forest of Poison Haze. Use the east portal to begin.";
            case STAGE_ONE -> "Poisoned Lord Trees have taken over the forest. Defeat them all!";
            case STAGE_TWO -> "Defeat the Stone Bugs by the puddle. Drop four doses of Diluted Poison on the thornbush.";
            case MAZE -> "Find me by taking the portals through the maze!";
            case CAPTURE -> "Weaken the Poisoned Sprights, then capture them. Have your leader bring me 20 Monster Marbles.";
            case JUMP -> "Climb up and break the boxes to find the Purple Stone of Magic.";
            case BOSS -> "Have your party leader place the Purple Stone on the altar. Defeat the Poison Golem!";
            default -> null;
        };
    }

    @Script("party6weatherMsg")
    public static void stageWeather(ScriptManager sm) {
        if (preview(sm) == null) return;
        var text = stageBanner(sm.getFieldId());
        if (text != null) sm.getField().blowWeather(FAIRY_WEATHER, text, 12);
    }

    static boolean hasScreenClear(int fieldId) {
        return fieldId == STAGE_ONE || fieldId == STAGE_TWO || fieldId == MAZE || fieldId == CAPTURE;
    }

    static void announceClear(Field field, Instance instance, String stage, String next) {
        final String key = "ellin_clear_notice_" + field.getFieldId();
        synchronized (instance) {
            if (instance.getVariable(key).isPresent()) return;
            instance.setVariable(key, "1");
        }
        if (hasScreenClear(field.getFieldId())) {
            field.broadcastPacket(kinoko.packet.field.FieldEffectPacket.screen("quest/party/clear"));
            field.broadcastPacket(kinoko.packet.field.FieldEffectPacket.sound("Party1/Clear"));
        }
        field.getUserPool().forEach(user -> {
            if (!user.isAutomated() && activeRun(field, user) == instance) {
                kinoko.bot.CrewActions.progress(user, "EPQ: " + stage + " is clear. " + next);
            }
        });
    }

    static void announceTreeClear(Field field, Instance instance) {
        if (stageOneClear(field, instance)) {
            announceClear(field, instance, "Stage 1 (Poisoned Lord Trees)", "Use the east portal.");
        }
    }

    public static void onItemPickedUp(User user, Field field, int itemId) {
        if (field.getFieldId() != JUMP || itemId != EllinCaptureStage.MAGIC_STONE || !user.isPartyBoss()) return;
        var instance = activeRun(field, user);
        if (instance != null) announceClear(field, instance, "Stage 5 (Jump Puzzle)", "Show the Purple Stone to the Sprite.");
    }

    @Script("party6_stage")
    public static void party6_stage(ScriptManager sm) {
        var instance = preview(sm);
        if (instance == null) return;
        if (!sm.getUser().isPartyBoss()) {
            sm.message("Have your party leader use this portal.");
            return;
        }
        switch (sm.getFieldId()) {
            case ENTRANCE -> {
                final Field stage = sm.getField().getFieldStorage().getFieldById(STAGE_ONE).orElseThrow();
                if (!initializeStageOne(stage, instance)) {
                    sm.message("The first stage is not ready. Try the portal again.");
                    return;
                }
                sm.partyWarp(STAGE_ONE, "sp");
            }
            case STAGE_ONE -> {
                if (stageOneClear(sm.getField(), instance)) {
                    protectStageItems(instance);
                    sm.partyWarp(STAGE_TWO, "sp");
                    sm.message("Lure the Stone Bugs to the tree to dilute their poison. Drop four doses on the thornbush, one at a time.");
                } else {
                    sm.message("Some Poisoned Lord Trees are still here. Defeat them before proceeding.");
                }
            }
            case STAGE_TWO -> {
                if (EllinPoisonStage.gateOpen(sm.getField())) {
                    sm.partyWarp(MAZE, "sp");
                    sm.message("Find Ellin in the room at the southeast end of the maze.");
                } else {
                    sm.message("The thornbush still blocks the way. Dilute the Stone Bugs' poison by the green tree, then drop four doses on the thorns, one at a time.");
                }
            }
        }
    }

    static void protectStageItems(Instance instance) {
        // As with KPQ passes, keep drops until the instance ends and clear inventory on exit.
        instance.setRestrictedItems(List.of(EllinPoisonStage.CONCENTRATED, EllinPoisonStage.DILUTED,
                EllinCaptureStage.PURIFICATION_MARBLE, EllinCaptureStage.CAPTURED_MARBLE,
                EllinCaptureStage.MAGIC_STONE, EllinBossStage.HEAL_STONE));
    }

    static boolean initializeStageOne(Field stage, Instance instance) {
        if (stage.getFieldId() != STAGE_ONE) return false;
        if (instance.getVariable(INITIALIZED).orElse("").equals("1")) return true;
        var template = MobProvider.getMobTemplate(POISONED_LORD_TREE).orElse(null);
        var positions = stage.getMapInfo().getLifeInfos().stream()
                .filter(life -> life.getLifeType() == LifeType.MOB && life.getTemplateId() == POISONED_LORD_TREE).toList();
        if (template == null || positions.isEmpty()) return false;
        // Stage 1 is a one-wave encounter. The normal world spawn cap must not discard native placements.
        stage.setMobSpawn(false);
        for (var life : positions) {
            stage.getMobPool().addMob(new Mob(template, null, life.getX(), life.getY(), life.getFh()));
        }
        instance.setVariable(INITIALIZED, "1");
        instance.setMobDefeatedHandler(mob -> {
            if (mob.getField() == stage && mob.getTemplateId() == POISONED_LORD_TREE) announceTreeClear(stage, instance);
        });
        return true;
    }

    static boolean stageOneClear(Field stage, Instance instance) {
        return stage.getFieldId() == STAGE_ONE && instance.getVariable(INITIALIZED).orElse("").equals("1")
                && stage.getMobPool().getBy(mob -> mob.getTemplateId() == POISONED_LORD_TREE).isEmpty();
    }

    @Script("party6_giveUp")
    public static void party6_giveUp(ScriptManager sm) {
        if (preview(sm) != null && sm.askYesNo("Would you like to leave the forest and return to Deep Fairy Forest?")) {
            sm.warp(LOBBY, "sp");
        }
    }

    @Script("party6_elin")
    public static void party6_elin(ScriptManager sm) {
        var instance = preview(sm);
        if (instance == null) return;
        if (sm.getFieldId() == MAZE && EllinMazeStage.reachedEllin(sm, instance)) {
            if (sm.askYesNo("You found me! Shall we take your party deeper into the forest?")) {
                sm.partyWarp(CAPTURE, "sp");
                sm.message("Ask Ellin for Purification Marbles, then capture twenty weakened Sprights.");
            }
            return;
        }
        if (sm.getFieldId() == CAPTURE) {
            EllinCaptureStage.ellinMenu(sm, instance);
            return;
        }
        if (sm.getFieldId() == REWARD) {
            EllinBossStage.reward(sm, instance);
            return;
        }
        String hint = switch (sm.getFieldId()) {
            case ENTRANCE -> "Use the east portal to enter the first stage as a party.";
            case STAGE_ONE -> "Defeat all the Poisoned Lord Trees, then take the east portal.";
            case STAGE_TWO -> "Defeat the Stone Bugs beside the tree, then drop four Diluted Poisons on the thornbush.";
            case MAZE -> "Use the maze doors to reach Ellin in the southeast room.";
            case BOSS -> "Have the party leader drop the Purple Stone at the altar and defeat all three Golem forms.";
            default -> "Ask your party leader what to do next.";
        };
        if (sm.askYesNo(hint + "\r\n\r\nWould you like to leave the forest?")) {
            sm.warp(LOBBY, "sp");
        }
    }
}
