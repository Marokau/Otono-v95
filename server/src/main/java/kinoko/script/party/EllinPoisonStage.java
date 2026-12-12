package kinoko.script.party;

import kinoko.provider.ItemProvider;
import kinoko.provider.ReactorProvider;
import kinoko.server.field.Instance;
import kinoko.util.Rect;
import kinoko.world.GameConstants;
import kinoko.world.field.Field;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.drop.DropEnterType;
import kinoko.world.field.drop.DropOwnType;
import kinoko.world.field.mob.Mob;
import kinoko.world.field.reactor.Reactor;
import kinoko.world.item.ItemVariationOption;
import kinoko.world.user.User;

/** Ellin Stage 2. The tree and thornbush use the installed map's real drop reactors. */
public final class EllinPoisonStage {
    public static final int STONE_BUG = 9300173;
    public static final int TREE = 3002000;
    public static final int THORNBUSH = 3009000;
    static final int CONCENTRATED = 4001161;
    public static final int DILUTED = 4001162;

    private EllinPoisonStage() {}

    public static boolean dropStoneBugPoison(Mob mob, User owner, int delay) {
        final Field field = mob.getField();
        if (mob.getTemplateId() != STONE_BUG || EllinForestPQ.activeRun(field, owner) == null
                || field.getFieldId() != EllinForestPQ.STAGE_TWO) return false;
        final var info = ItemProvider.getItemInfo(CONCENTRATED).orElseThrow();
        final var item = info.createItem(owner.getNextItemSn(), 1, ItemVariationOption.NORMAL);
        final int x = mob.getX();
        final int y = mob.getY() - GameConstants.DROP_HEIGHT;
        final int landedY = field.getFootholdBelow(x, y).map(fh -> fh.getYFromX(x)).orElse(y);
        // Off-tree poison is visual only. At the tree it enters the native reactor path and cannot be looted.
        final var enter = isTreeLanding(field, x, landedY) ? DropEnterType.CREATE : DropEnterType.FADING_OUT;
        field.getDropPool().addDrop(Drop.item(DropOwnType.PARTYOWN, mob, item, owner.getPartyId()), enter, x, y, delay);
        return true;
    }

    public static boolean isTreeLanding(Field field, int x, int y) {
        final var tree = field.getReactorPool().getByTemplateId(TREE).orElse(null);
        final Rect bounds = ReactorProvider.getReactorTemplate(TREE)
                .flatMap(template -> template.getDropEvent(0, CONCENTRATED, 0, 0))
                .map(event -> event.getRect()).orElse(null);
        return tree != null && bounds != null && bounds.translate(tree.getX(), tree.getY()).isInsideRect(x, y);
    }

    public static boolean blocksConcentratedPickup(Field field, Drop drop) {
        return field.getFieldId() == EllinForestPQ.STAGE_TWO
                && drop.getItem() != null && drop.getItem().getItemId() == CONCENTRATED
                && drop.getSource() instanceof Mob mob && mob.getTemplateId() == STONE_BUG;
    }

    public static boolean isGateLanding(Field field, int x, int y) {
        if (field.getFieldId() != EllinForestPQ.STAGE_TWO) return false;
        final var gate = field.getReactorPool().getByTemplateId(THORNBUSH).orElse(null);
        if (gate == null) return false;
        return ReactorProvider.getReactorTemplate(THORNBUSH)
                .flatMap(template -> template.getDropEvent(gate.getState(), DILUTED, 0, 0))
                .map(event -> event.getRect().translate(gate.getX(), gate.getY()).isInsideRect(x, y))
                .orElse(false);
    }

    public static boolean gateOpen(Field field) {
        return field.getFieldId() == EllinForestPQ.STAGE_TWO
                && field.getReactorPool().getByTemplateId(THORNBUSH).map(Reactor::isLastState).orElse(false);
    }

    /** Runs after the native drop reactor consumes the poison. Do not lose the output to an open NPC dialog. */
    public static boolean reactorChanged(User user, Reactor tree) {
        final Field field = tree.getField();
        if (field.getFieldId() != EllinForestPQ.STAGE_TWO) return false;
        if (tree.getTemplateId() == THORNBUSH) {
            final Instance instance = EllinForestPQ.activeRun(field, user);
            if (instance != null && tree.isLastState()) {
                EllinForestPQ.announceClear(field, instance, "Stage 2 (Diluted Poison)", "Thornbush accepted all four doses. Use the east portal.");
            } else if (instance != null && tree.getState() > 0) {
                final int accepted = tree.getState();
                final String key = "ellin_poison_notice_" + accepted;
                if (instance.getVariable(key).isEmpty()) {
                    instance.setVariable(key, "1");
                    field.getUserPool().forEach(member -> {
                        if (!member.isAutomated() && EllinForestPQ.activeRun(field, member) == instance) {
                            kinoko.bot.CrewActions.progress(member, "EPQ: Stage Two thornbush accepted Diluted Poison (" + accepted + "/4).");
                        }
                    });
                }
            }
            // Leave the native reactor script in place.
            return false;
        }
        if (tree.getTemplateId() != TREE) return false;
        final Instance instance = EllinForestPQ.activeRun(field, user);
        if (instance != null && tree.isLastState()) {
            final var info = ItemProvider.getItemInfo(DILUTED).orElseThrow();
            final var item = info.createItem(user.getNextItemSn(), 1, ItemVariationOption.NORMAL);
            field.getDropPool().addDrop(Drop.item(DropOwnType.PARTYOWN, tree, item, user.getPartyId()),
                    DropEnterType.CREATE, tree.getX(), tree.getY() - GameConstants.DROP_HEIGHT, 0);
        }
        return true;
    }
}
