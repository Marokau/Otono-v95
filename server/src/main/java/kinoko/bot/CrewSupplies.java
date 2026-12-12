package kinoko.bot;

import kinoko.packet.world.WvsContext;
import kinoko.provider.ItemProvider;
import kinoko.provider.SkillProvider;
import kinoko.provider.skill.SkillStat;
import kinoko.world.item.BodyPart;
import kinoko.world.item.InventoryOperation;
import kinoko.world.item.InventoryType;
import kinoko.world.item.ItemConstants;
import kinoko.world.item.WeaponType;
import kinoko.world.user.User;

/** Finite native supply reserves shared by opted-in PQ crews. */
final class CrewSupplies {
    static final int RECOVERY_RESERVE=2000, STAR_RESERVE=3000, ARROW_RESERVE=3000;
    static final int ILBI=2070006, CROSSBOW_ARROW=2061000;

    private CrewSupplies() {}

    /** Used by a dedicated crew's lobby preparation, never by the combat tick. */
    static void provision(User bot) {
        provision(bot,RECOVERY_RESERVE,RECOVERY_RESERVE,STAR_RESERVE,ARROW_RESERVE);
    }

    static void provision(User bot,int potions,int cures,int stars,int arrows) {
        if(!bot.isAutomated()) throw new IllegalArgumentException("Not a crew companion");
        var bag=bot.getInventoryManager().getConsumeInventory();
        // Ordinary stack limits still apply. Only dedicated opted-in bots get this space.
        if(bag.getSize()<96){
            bag.setSize(96);
            bot.write(WvsContext.inventoryGrow(InventoryType.CONSUME,bag.getSize()));
        }
        reserve(bot,KpqCrewPreparation.GINGER_ALE,potions);
        reserve(bot,LpqCrewPreparation.ALL_CURE,cures);
        var weapon=bot.getInventoryManager().getEquipped().getItem(BodyPart.WEAPON.getValue());
        if(weapon==null)return;
        int projectile=projectileFor(WeaponType.getByItemId(weapon.getItemId()));
        if(projectile!=0) reserve(bot,projectile,projectile==ILBI?stars:arrows);
    }

    /** Derive item costs from every learned skill, not just the buffs on the action bar. */
    static void provisionLearnedSkills(User bot,int units) {
        for(var learned:bot.getSkillManager().getSkillRecords()){
            if(learned.getSkillLevel()<=0)continue;
            var info=SkillProvider.getSkillInfoById(learned.getSkillId()).orElse(null);
            if(info==null)continue;
            int id=info.getValue(SkillStat.itemCon,learned.getSkillLevel());
            if(id>0)reserve(bot,id,Math.max(units,info.getValue(SkillStat.itemConNo,learned.getSkillLevel())));
        }
    }

    static int projectileFor(WeaponType weapon){
        return switch(weapon){
            case BOW -> KpqCrewPreparation.BOW_ARROW;
            case CROSSBOW -> CROSSBOW_ARROW;
            case THROWINGGLOVE -> ILBI;
            default -> 0;
        };
    }

    private static void reserve(User bot,int id,int goal) {
        var inventory=bot.getInventoryManager();
        var info=ItemProvider.getItemInfo(id).orElseThrow();
        int cap=info.getSlotMax();
        if(cap<=0) throw new IllegalStateException("No crew supply stack capacity: "+id);
        int missing=Math.max(0,goal-inventory.getItemCount(id));
        if(ItemConstants.isRechargeableItem(id)){
            // Native bundle additions do not merge rechargeable stacks, even empty ones.
            for(var entry:inventory.getConsumeInventory().getItems().entrySet()){
                if(missing==0)break;
                var item=entry.getValue();
                if(item.getItemId()!=id)continue;
                int added=Math.min(missing,Math.max(0,cap-item.getQuantity()));
                if(added==0)continue;
                item.setQuantity((short)(item.getQuantity()+added));
                bot.write(WvsContext.inventoryOperation(InventoryOperation.itemNumber(
                        InventoryType.CONSUME,entry.getKey(),item.getQuantity()),false));
                missing-=added;
            }
        }
        while(missing>0){
            int added=Math.min(missing,cap);
            var operations=inventory.addItem(info.createItem(bot.getNextItemSn(),added))
                    .orElseThrow(()->new IllegalStateException("Crew supply inventory is full"));
            bot.write(WvsContext.inventoryOperation(operations,false));
            missing-=added;
        }
    }
}
