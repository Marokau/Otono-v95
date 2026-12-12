package kinoko.script.party;

import kinoko.packet.field.FieldPacket;
import kinoko.provider.ItemProvider;
import kinoko.provider.MobProvider;
import kinoko.script.common.Script;
import kinoko.script.common.ScriptHandler;
import kinoko.script.common.ScriptManager;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.drop.DropEnterType;
import kinoko.world.field.drop.DropOwnType;
import kinoko.world.field.mob.Mob;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** Separate solo bonus instance, with a finite first-wave population and native lottery chests. */
public final class PyramidBonus extends ScriptHandler {
    private static final String OWNER="pyramidBonusOwner";

    static boolean open(ScriptManager sm,PyramidCatalog.Mode mode,boolean fromGem){
        var user=sm.getUser();
        if(!PyramidPQ.previewEnabled()||user.isAutomated()||user.getField()!=sm.getField()||user.getHp()<=0)return false;
        if(fromGem&&(sm.getFieldId()!=PyramidCatalog.LOBBY
                ||sm.getField().getFieldStorage() instanceof InstanceFieldStorage))return false;
        var node=user.getConnectedServer();
        int map=PyramidCatalog.bonusArena(mode);
        var instance=node.createInstance(List.of(map),PyramidCatalog.LOBBY,PyramidCatalog.BONUS_SECONDS).orElse(null);
        if(instance==null){sm.sayOk("The Pyramid bonus could not be opened.");return false;}
        var field=instance.getFieldStorage().getFieldById(map).orElseThrow();
        var entrance=field.getPortalByName("sp").orElseThrow();
        var template=MobProvider.getMobTemplate(PyramidCatalog.bonusYeti(mode)).orElseThrow();
        var chest=ItemProvider.getItemInfo(PyramidCatalog.bonusChest(mode)).orElseThrow();
        int who=user.getCharacterId();
        instance.setVariable(OWNER,Integer.toString(who));
        instance.setProtectedDrops(List.of(chest.getItemId()));
        instance.setMobDefeatedHandler(mob->{
            if(mob.getField()!=field||mob.getTemplateId()!=template.getId()||mob.getFinishingAttackerId()!=who
                    ||!Instant.now().isBefore(instance.getExpireTime()))return;
            field.getUserPool().getById(who).filter(owner->owner.getField()==field&&owner.getHp()>0)
                    .ifPresent(owner->field.getDropPool().addDrop(
                            Drop.item(DropOwnType.USEROWN,mob,chest.createItem(owner.getNextItemSn(),1),who),
                            DropEnterType.CREATE,mob.getX(),mob.getY()-12,0));
        });
        if(fromGem&&!sm.removeItem(PyramidCatalog.bonusGem(mode),1)){
            node.removeInstance(instance);
            return false;
        }
        user.warp(field,entrance,false,false);
        return true;
    }

    @Script("killing_BonusSetting")
    public static void bonusSetting(ScriptManager sm){
        var field=sm.getField();
        var user=sm.getUser();
        if(!PyramidPQ.previewEnabled()||!(field.getFieldStorage() instanceof InstanceFieldStorage storage))return;
        var instance=storage.getInstance();
        if(user.getField()!=field||!instance.getVariable(OWNER).orElse("").equals(Integer.toString(user.getCharacterId()))
                ||instance.getVariable("pyramidBonusStarted").isPresent())return;
        for(var mode:PyramidCatalog.Mode.values()){
            if(field.getFieldId()!=PyramidCatalog.bonusArena(mode))continue;
            instance.setVariable("pyramidBonusStarted","1");
            var template=MobProvider.getMobTemplate(PyramidCatalog.bonusYeti(mode)).orElseThrow();
            int count=PyramidCatalog.bonusCount(mode);
            for(int i=0;i<count;i++){
                // This arena has no WZ life slots; spread a single finite group over its native platforms.
                int x=-395+(790*i)/(count-1);
                var floor=field.getFootholdBelow(x,-300).orElseThrow();
                field.getMobPool().addMob(new Mob(template,null,x,floor.getYFromX(x),floor.getSn()));
            }
            long remain=Math.max(0,Duration.between(Instant.now(),instance.getExpireTime()).toMillis());
            user.write(FieldPacket.clock((int)((remain+999)/1000)));
            return;
        }
    }
}
