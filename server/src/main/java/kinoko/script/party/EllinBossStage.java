package kinoko.script.party;

import kinoko.packet.field.FieldEffectPacket;
import kinoko.provider.ItemProvider;
import kinoko.provider.MobProvider;
import kinoko.provider.ReactorProvider;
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
import kinoko.world.field.reactor.Reactor;
import kinoko.world.item.ItemVariationOption;
import kinoko.world.user.User;

import static kinoko.script.party.EllinForestPQ.*;

public final class EllinBossStage extends ScriptHandler {
    static final int ALTAR = 3001000;
    static final int SPRING = 3008000;
    static final int GOLEM = 9300180;
    static final int FINAL_GOLEM = 9300182;
    static final int HEAL_STONE = 4001164;
    static final int FRAGMENT = 4001198;
    static final int BASE_EXP = 52_000;
    private static final String SUMMONED = "ellin_golem_summoned";
    private static final String CLEARED = "ellin_golem_cleared";

    static boolean cleared(Instance instance) {
        return "1".equals(instance.getVariable(CLEARED).orElse(""));
    }

    public static boolean blocksAltarDrop(Reactor reactor, Drop drop) {
        final var field = reactor.getField();
        if (field.getFieldId() != BOSS || reactor.getTemplateId() != ALTAR
                || drop.getItem() == null || drop.getItem().getItemId() != EllinCaptureStage.MAGIC_STONE) return false;
        return !(drop.getSource() instanceof User leader && leader.isPartyBoss() && activeRun(field, leader) != null);
    }

    /** Native reactor consumed a valid stone; use its state change even if a nearby player has an open dialog. */
    public static boolean reactorChanged(User user, Reactor reactor) {
        final var field = reactor.getField();
        if (field.getFieldId() == BOSS && reactor.getTemplateId() == ALTAR) {
            final var instance = activeRun(field, user);
            if (instance == null || !reactor.isLastState() || instance.getVariable(SUMMONED).isPresent()) return true;
            final var template = MobProvider.getMobTemplate(GOLEM).orElseThrow();
            final var activation = ReactorProvider.getReactorTemplate(ALTAR).orElseThrow()
                    .getDropEvent(0, EllinCaptureStage.MAGIC_STONE, 0, 0).orElseThrow().getRect();
            final int x = reactor.getX();
            final int startY = reactor.getY() + activation.getCenterY() - GameConstants.DROP_HEIGHT;
            final var ground = field.getFootholdBelow(x, startY);
            final var boss = new Mob(template, null, x, ground.map(fh -> fh.getYFromX(x)).orElse(startY),
                    ground.map(fh -> fh.getSn()).orElse(0));
            instance.setVariable(SUMMONED, "1");
            field.getMobPool().addMob(boss);
            return true;
        }
        if (field.getFieldId() == RECOVERY && reactor.getTemplateId() == SPRING) {
            final var instance = activeRun(field, user);
            if (instance != null && cleared(instance) && reactor.getState() == 1
                    && instance.getVariable("ellin_recovered").isEmpty()) {
                instance.setVariable("ellin_recovered", "1");
                for (User member : field.getUserPool().getPartyMembers(user.getPartyId())) {
                    if (member.getHp() > 0) {
                        member.setHp(member.getMaxHp());
                        member.setMp(member.getMaxMp());
                    }
                }
            }
            return true;
        }
        return false;
    }

    public static boolean finalGolemLoot(Mob mob, User owner, int delay) {
        final var field = mob.getField();
        if (mob.getTemplateId() != FINAL_GOLEM || field.getFieldId() != BOSS) return false;
        final var instance = activeRun(field, owner);
        if (instance == null || instance.getVariable(SUMMONED).isEmpty() || mob.getHp() > 0) return false;
        if (!cleared(instance)) {
            instance.setVariable(CLEARED, "1");
            var clearedAt = java.time.Instant.now();
            instance.getUsers().forEach(member -> EllinRewards.recordClear(instance, member, clearedAt));
            var item = ItemProvider.getItemInfo(HEAL_STONE).orElseThrow()
                    .createItem(owner.getNextItemSn(), 1, ItemVariationOption.NORMAL);
            field.getDropPool().addDrop(Drop.item(DropOwnType.PARTYOWN, mob, item, owner.getPartyId()),
                    DropEnterType.CREATE, mob.getX(), mob.getY() - GameConstants.DROP_HEIGHT, delay);
            field.broadcastPacket(FieldEffectPacket.screen("quest/party/clear"));
            field.broadcastPacket(FieldEffectPacket.sound("Party1/Clear"));
            EllinForestPQ.announceClear(field, instance, "Stone Altar (Poison Golem)", "Pick up the recovery stone and use the east portal.");
        }
        return true;
    }

    public static boolean skipTerminalRevive(Mob mob) {
        final Field field = mob.getField();
        return mob.getTemplateId() == FINAL_GOLEM && field.getFieldId() == BOSS
                && field.getFieldStorage() instanceof InstanceFieldStorage storage && cleared(storage.getInstance());
    }

    @Script("party6_out")
    public static void altarExit(ScriptManager sm) {
        var instance = activeRun(sm.getField(), sm.getUser());
        if (instance == null || sm.getFieldId() != BOSS) return;
        if (cleared(instance) && sm.getUser().isPartyBoss()) sm.partyWarp(RECOVERY, "sp");
        else sm.message("Defeat all three forms of the Poison Golem, then have your leader use the east portal.");
    }

    @Script("party6_stage800")
    public static void recoveryExit(ScriptManager sm) {
        if (sm.getFieldId() != RECOVERY) return;
        var instance = activeRun(sm.getField(), sm.getUser());
        if (instance == null) {
            // Relogging can reload the saved recovery map without the old PQ instance.
            sm.warp(LOBBY, "sp");
        } else if (cleared(instance)) {
            sm.warp(REWARD, "sp");
        } else {
            sm.message("Defeat the Poison Golem before claiming the Ellin Forest reward.");
        }
    }

    static void reward(ScriptManager sm, Instance instance) {
        if (!cleared(instance) || sm.getFieldId() != REWARD) return;
        final String claim = "ellin_reward_" + sm.getUser().getCharacterId();
        if (instance.getVariable(claim).isPresent()) {
            sm.warp(LOBBY, "sp");
            return;
        }
        if (!sm.canAddItem(FRAGMENT, 1) || !sm.addItem(FRAGMENT, 1)) {
            sm.sayOk("Please make room in your Etc inventory for an Altaire Fragment.");
            return;
        }
        instance.setVariable(claim, "1");
        sm.addExp(ServerConfig.applyPqExpRate(BASE_EXP));
        sm.sayNext("Our forest is safe again. Thank you for helping us! Please take this as a reward.");
        sm.warp(LOBBY, "sp");
    }
}
