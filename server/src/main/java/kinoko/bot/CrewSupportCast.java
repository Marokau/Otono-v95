package kinoko.bot;
import kinoko.handler.user.SkillHandler;
import kinoko.provider.SkillProvider;
import kinoko.server.packet.OutPacket;
import kinoko.server.packet.NioBufferInPacket;
import kinoko.world.skill.SkillConstants;
import kinoko.world.user.User;
import kinoko.world.user.stat.CharacterTemporaryStat;
final class CrewSupportCast {
    static boolean buff(User user, int skillId, java.util.function.Predicate<User> eligible){
        int level=user.getSkillLevel(skillId);if(level==0 || user.getHp()<=0 || user.getSecondaryStat().hasOption(CharacterTemporaryStat.Seal) || user.getSecondaryStat().hasOption(CharacterTemporaryStat.Stun))return false;
        var info=SkillProvider.getSkillInfoById(skillId).orElseThrow();
        if(user.getSkillManager().hasSkillCooltime(skillId) || user.getMp()<info.getMpCon(user,level))return false;
        var p=OutPacket.of();p.encodeInt(0);p.encodeInt(skillId);p.encodeByte(level);
        // v95 reads the caster's position before the recipient mask on these buffs.
        if(SkillConstants.isAntiRepeatBuffSkill(skillId)){
            p.encodeShort(user.getX());p.encodeShort(user.getY());
        }
        if(SkillConstants.isPartySkill(skillId)){
            int mask=0;var area=info.getRect(level);
            for(var member:user.getField().getUserPool().getPartyMembers(user.getPartyId())){
                if(eligible != null && (member == user || !eligible.test(member))) continue;
                if((skillId==2321006?member.getHp()==0:member.getHp()>0) && (area==null || area.translate(user.getX(),user.getY()).isInsideRect(member.getX(),member.getY())))mask|=1<<(6-member.getPartyMemberIndex());
            }
            if(skillId==2321006 && mask==0)return false;
            if (eligible != null && skillId == 2301002) {
                // Native Heal divides by the number of participants, including the caster.
                int index = user.getPartyMemberIndex();
                mask = mask == 0 ? Byte.MIN_VALUE : mask | (1 << (6 - index));
            }
            p.encodeByte(mask);if(skillId==2311001)p.encodeShort(0);
            p.encodeByte(0);
        }
        p.encodeShort(0);
        SkillHandler.handleUserSkillUseRequest(user,new NioBufferInPacket(p.getData()));return true;
    }
}
