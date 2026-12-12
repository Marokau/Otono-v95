package kinoko.bot;

import kinoko.provider.SkillProvider;
import kinoko.handler.user.item.UpgradeItemHandler;
import kinoko.world.item.BodyPart;
import kinoko.server.packet.NioBufferInPacket;
import kinoko.server.packet.OutPacket;
import kinoko.script.common.ScriptManagerImpl;
import kinoko.script.party.ZakumBattle;
import kinoko.world.job.Job;
import kinoko.world.user.User;

/** Level-150 development raid fixtures with ordinary class equipment and consumables. */
final class ZakumCrewPreparation {
    static final int LEVEL=150;
    static final int ONYX_APPLE=2022179;
    private static void scroll(User user,BodyPart part,int scrollId) {
        var item=user.getInventoryManager().getEquipped().getItem(part.getValue());
        if(item==null)return;
        var gear=item.getEquipData();
        int slots=gear.getRuc();
        if(slots<=0)return;
        KpqCrewPreparation.supply(user,scrollId,slots);
        for(int i=0;i<slots;i++){
            var request=OutPacket.of();
            request.encodeInt(0);
            request.encodeShort(CrewActions.position(user,scrollId));
            request.encodeShort(-part.getValue());
            request.encodeShort(0);
            request.encodeByte(false);
            UpgradeItemHandler.handleUserUpgradeItemUseRequest(user,new NioBufferInPacket(request.getData()));
            if(gear.getRuc()!=slots-i-1)throw new IllegalStateException("Upgrade did not consume a slot on "+item.getItemId());
        }
    }
    static Job job(KpqCrewPreparation.Role role){
        return switch(role){case SWORD->Job.HERO;case MAGE->Job.BISHOP;case ARCHER->Job.BOWMASTER;case THIEF->Job.NIGHT_LORD;default->throw new IllegalArgumentException("Unsupported Zakum crew role "+role);};
    }
    static void equip(User user,KpqCrewPreparation.Role role){
        equip(user,role,job(role));
    }
    static void equip(User user,KpqCrewPreparation.Role role,Job job){
        boolean dk=job==Job.DARK_KNIGHT;
        if(user.getJob()!=job.getJobId())new ScriptManagerImpl(user,user.getField(),user,"zakum_accept",2030013).setJob(job);
        while(user.getLevel()<LEVEL){
            user.getCharacterStat().levelUp(user.getBasicStat().getInt());
            KpqCrewPreparation.allocate(user.getCharacterStat(),role);user.validateStat();
        }
        KpqCrewPreparation.equip(user,role,120,true,dk?kinoko.world.item.WeaponType.SPEAR:role==KpqCrewPreparation.Role.THIEF?kinoko.world.item.WeaponType.THROWINGGLOVE:role.weapon);
        scroll(user,BodyPart.WEAPON,switch(role){case SWORD->dk?2044301:2044001;case THIEF->2044701;case MAGE->2043801;case ARCHER->2044501;default->throw new IllegalArgumentException("Unsupported Zakum crew role "+role);});
        scroll(user,BodyPart.GLOVES,role==KpqCrewPreparation.Role.MAGE?2040817:2040804);
        int[] skills=switch(role){
            case SWORD->dk?new int[]{1301007,1311001,1300000,1301004,1321002,1320006}:new int[]{1100000,1101004,1101006,1101007,1111002,1121008,1120003,1121000,1120004,1121002};
            case MAGE->new int[]{2321007,2301004,2301002,2301003,2311001,2321006,2321005};
            case THIEF->new int[]{4121007,4111002,4121006,4100001,4001344,4101003,4101004,4100000};case ARCHER->new int[]{3100000,3101002,3101004,3111006,3121002,3120005,3121004,3120011};
            default->throw new IllegalArgumentException("Unsupported Zakum crew role "+role);
        };
        for(int id:skills)SkillProvider.getSkillInfoById(id).ifPresent(info->
                KpqCrewPreparation.learn(user.getCharacterData(),id,info.getMaxLevel()));
        restock(user);
        user.updatePassiveSkillData();user.validateStat();user.setHp(user.getMaxHp());user.setMp(user.getMaxMp());
    }
    static void restock(User user){
        CrewSupplies.provision(user,1000,200,12000,10000);
        CrewSupplies.provisionLearnedSkills(user,200);
        KpqCrewPreparation.supply(user,ONYX_APPLE,7);
    }
}
