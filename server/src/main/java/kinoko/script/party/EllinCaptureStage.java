package kinoko.script.party;

import kinoko.packet.world.WvsContext;
import kinoko.provider.ItemProvider;
import kinoko.provider.reward.Reward;
import kinoko.script.common.Script;
import kinoko.script.common.ScriptHandler;
import kinoko.script.common.ScriptManager;
import kinoko.server.field.Instance;
import kinoko.world.field.mob.Mob;
import kinoko.world.field.mob.MobLeaveType;
import kinoko.world.field.npc.Npc;
import kinoko.world.field.reactor.Reactor;
import kinoko.world.item.InventoryType;
import kinoko.world.item.ItemVariationOption;
import kinoko.world.user.User;

import java.util.List;
import java.util.Map;

import static kinoko.script.party.EllinForestPQ.*;

public final class EllinCaptureStage extends ScriptHandler {
    public static final int PURIFICATION_MARBLE = 2270004;
    public static final int CAPTURED_MARBLE = 4001169;
    public static final int MAGIC_STONE = 4001163;
    public static final int SPRIGHT = 9300175;
    static final int SPRITE_NPC = 2133004;
    public static final int STONE_BOX = 3002001;
    static final int REQUIRED = 20;
    private static final String COMPLETE = "ellin_capture_complete";

    public static boolean weakEnough(int hp, int maxHp) {
        // Low health is supported by the old route; the exact GMS cutoff is not verified.
        return hp > 0 && maxHp > 0 && (long) hp * 5 <= (long) maxHp * 2;
    }

    public static boolean useMarble(User user, int slot, int objectId) {
        if (user.getFieldId() != CAPTURE || slot <= 0) return false;
        final var item = user.getInventoryManager().getInventoryByType(InventoryType.CONSUME).getItem(slot);
        if (item == null || item.getItemId() != PURIFICATION_MARBLE) return false;
        return user.getField().getMobPool().getById(objectId).map(mob -> capture(user, mob, slot)).orElse(false);
    }

    private static boolean capture(User user, Mob mob, int slot) {
        final var field = user.getField();
        final var instance = activeRun(field, user);
        if (instance == null || field.getFieldId() != CAPTURE || mob.getField() != field
                || field.getMobPool().getById(mob.getId()).orElse(null) != mob
                || user.getHp() <= 0 || complete(instance) || mob.getTemplateId() != SPRIGHT
                || !weakEnough(mob.getHp(), mob.getMaxHp())
                || Math.abs(mob.getX() - user.getX()) > 180 || Math.abs(mob.getY() - user.getY()) > 120) return false;
        final var inventory = user.getInventoryManager();
        final var ball = inventory.getInventoryByType(InventoryType.CONSUME).getItem(slot);
        if (ball == null || ball.getItemId() != PURIFICATION_MARBLE
                || !inventory.canAddItem(CAPTURED_MARBLE, 1)) return false;
        final var received = ItemProvider.getItemInfo(CAPTURED_MARBLE).orElseThrow()
                .createItem(user.getNextItemSn(), 1, ItemVariationOption.NORMAL);
        final var spent = inventory.removeItem(slot, ball, 1);
        if (spent.isEmpty()) return false;
        user.write(WvsContext.inventoryOperation(spent.get(), false));
        if (!field.getMobPool().removeMob(mob, MobLeaveType.SWALLOW)) {
            final var restore = ItemProvider.getItemInfo(PURIFICATION_MARBLE).orElseThrow()
                    .createItem(user.getNextItemSn(), 1, ItemVariationOption.NORMAL);
            inventory.addItem(restore).ifPresent(ops -> user.write(WvsContext.inventoryOperation(ops, false)));
            return false;
        }
        final var gained = inventory.addItem(received).orElseThrow();
        user.write(WvsContext.inventoryOperation(gained, false));
        kinoko.bot.CrewActions.progress(user, "Poisoned Spright captured.");
        return true;
    }

    private static boolean complete(Instance instance) {
        return instance.getVariable(COMPLETE).orElse("").equals("1");
    }

    public static boolean receivedMarbles(User member) {
        final var instance = activeRun(member.getField(), member);
        return instance != null && instance.getVariable("ellin_purifiers_" + member.getCharacterId()).isPresent();
    }

    public static int bankedCaptures(User leader) {
        final var instance = activeRun(leader.getField(), leader);
        return instance == null ? 0 : Integer.parseInt(instance.getVariable("ellin_crew_captures").orElse("0"));
    }

    public static boolean bankRealCapture(User bot, User leader) {
        final var instance = activeRun(bot.getField(), bot);
        if (instance == null || instance != activeRun(leader.getField(), leader)
                || !bot.isAutomated() || bot.getField() != leader.getField() || bot.getFieldId() != CAPTURE
                || complete(instance)) return false;
        final int banked = bankedCaptures(leader);
        if (banked >= REQUIRED) return false;
        final var removed = bot.getInventoryManager().removeItem(CAPTURED_MARBLE, 1);
        if (removed.isEmpty()) return false;
        bot.write(WvsContext.inventoryOperation(removed.get(), false));
        instance.setVariable("ellin_crew_captures", Integer.toString(banked + 1));
        return true;
    }

    static void ellinMenu(ScriptManager sm, Instance instance) {
        final var user = sm.getUser();
        final int answer = sm.askMenu("The Sprights have been poisoned. Weaken them, then use a Purification Marble to capture each one. Have your party leader bring me twenty Monster Marbles.", Map.of(
                0, "Get ten Purification Marbles.",
                2, "Turn in twenty Monster Marbles.",
                3, "Leave Ellin Forest."));
        if (activeRun(sm.getField(), user) != instance) return;
        if (answer == 3) {
            sm.warp(LOBBY, "sp");
            return;
        }
        if (complete(instance)) {
            sm.sayOk("You've gathered all the marbles. Speak to the Sprite beside me to continue.");
            return;
        }
        if (answer == 0) {
            final String key = "ellin_purifiers_" + user.getCharacterId();
            if (instance.getVariable(key).isPresent()) {
                sm.sayOk("I've already given you ten Purification Marbles.");
            } else if (sm.canAddItem(PURIFICATION_MARBLE, 10) && sm.addItem(PURIFICATION_MARBLE, 10)) {
                instance.setVariable(key, "1");
                sm.sayOk("Here are ten Purification Marbles. Weaken the Sprights before you use them.");
            } else {
                sm.sayOk("Please make room in your Use inventory for the marbles.");
            }
        } else if (answer == 2) {
            final int needed = REQUIRED - bankedCaptures(user);
            if (!user.isPartyBoss() || !(sm.getSource() instanceof Npc ellin)
                    || (needed > 0 && !sm.removeItem(CAPTURED_MARBLE, needed))) {
                sm.sayOk("Have your party leader bring me twenty Monster Marbles.");
                return;
            }
            sm.spawnNpc(SPRITE_NPC, ellin.getX() + 55, ellin.getY(), false, true);
            instance.setVariable(COMPLETE, "1");
            instance.setVariable("ellin_crew_captures", "0");
            EllinForestPQ.announceClear(sm.getField(), instance, "Stage 4 (Spright Capture)", "Speak to the Sprite beside Ellin.");
            sm.sayOk("You've gathered all the marbles. Speak to the Sprite beside me to continue.");
        }
    }

    @Script("party6_spra")
    public static void sprite(ScriptManager sm) {
        var user = sm.getUser();
        final var instance = activeRun(sm.getField(), user);
        if (instance == null || !complete(instance) || !user.isPartyBoss()) {
            sm.sayOk("Ask your party leader to speak to the Sprite.");
            return;
        }
        if (sm.getFieldId() == CAPTURE) {
            if (sm.askYesNo("Please save our polluted forest! Are you ready to go look for the Purple Stone?")) sm.partyWarp(JUMP, "sp");
        } else if (sm.getFieldId() == JUMP) {
            if (!sm.hasItem(MAGIC_STONE)) {
                sm.sayOk("Have your party leader show me the Purple Stone of Magic from the boxes above.");
            } else if (sm.askYesNo("You found the Purple Stone of Magic! Shall I show your party the way to the Stone Altar?")) {
                sm.partyWarp(BOSS, "sp");
                sm.message("Have your party leader place the Purple Stone at the Stone Altar.");
            }
        }
    }

    @Script("pFItem1")
    public static void stoneBox(ScriptManager sm) {
        if (sm.getFieldId() == JUMP && activeRun(sm.getField(), sm.getUser()) != null
                && sm.getSource() instanceof Reactor box && box.getTemplateId() == STONE_BOX && box.isLastState()) {
            sm.dropRewards(List.of(Reward.item(MAGIC_STONE, 1, 1, 1.0)));
        }
    }
}
