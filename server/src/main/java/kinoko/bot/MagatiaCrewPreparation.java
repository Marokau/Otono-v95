package kinoko.bot;

import kinoko.provider.ItemProvider;
import kinoko.provider.SkillProvider;
import kinoko.provider.item.ItemInfo;
import kinoko.provider.item.ItemInfoType;
import kinoko.script.common.ScriptManagerImpl;
import kinoko.world.item.BodyPart;
import kinoko.world.item.WeaponType;
import kinoko.world.job.Job;
import kinoko.world.job.explorer.Magician;
import kinoko.world.job.explorer.Thief;
import kinoko.world.job.explorer.Warrior;
import kinoko.world.user.CharacterData;
import kinoko.world.user.User;

import java.util.Comparator;

/** Normal third-job class roster for Magatia's dedicated crew. */
final class MagatiaCrewPreparation {
    static final int LEVEL=71, THROWING_STARS=CrewSupplies.ILBI;
    enum Member {
        SWORD("Sword",KpqCrewPreparation.Role.SWORD,Job.FIGHTER,Job.CRUSADER,
                Warrior.POWER_STRIKE,Warrior.SLASH_BLAST,Warrior.COMBO_ATTACK,Warrior.BRANDISH,
                Warrior.RAGE,Warrior.WEAPON_BOOSTER_HERO,Warrior.POWER_GUARD_HERO),
        THIEF("Thief",KpqCrewPreparation.Role.THIEF,Job.ASSASSIN,Job.HERMIT,
                Thief.HASTE_NL,Thief.LUCKY_SEVEN,Thief.CLAW_MASTERY,Thief.CRITICAL_THROW,
                Thief.CLAW_BOOSTER,Thief.SHADOW_PARTNER_NL),
        MAGE("Mage",KpqCrewPreparation.Role.MAGE,Job.CLERIC,Job.PRIEST,
                Magician.TELEPORT_BISH,Magician.HEAL,Magician.SHINING_RAY,Magician.HOLY_SYMBOL,
                Magician.MAGIC_GUARD,Magician.INVINCIBLE,Magician.BLESS,Magician.DISPEL);

        final String label;
        final KpqCrewPreparation.Role initial;
        final Job second,third;
        final int[] skills;
        Member(String label,KpqCrewPreparation.Role initial,Job second,Job third,int... skills) {
            this.label=label;this.initial=initial;this.second=second;this.third=third;this.skills=skills;
        }
    }
    private MagatiaCrewPreparation() {}

    static CharacterData create(int account,int id,String name,Member member,int lobby) {
        return KpqCrewPreparation.create(account,id,name,member.initial,LEVEL,lobby);
    }

    static CharacterData createFoundation(int account,int id,String name,Member member,int lobby) {
        var data=create(account,id,name,member,lobby);
        data.setSkillManager(new kinoko.world.skill.SkillManager());
        var cs=data.getCharacterStat();
        // Replay the first-job earned points; native second and third job change add their grants.
        cs.getSp().setNonExtendSp(1+3*(LEVEL-member.initial.advanceLevel));
        return data;
    }

    static boolean accepts(User bot,Member member) {
        return bot.getLevel()>=LEVEL && bot.getLevel()<=85
                && (bot.getJob()==member.initial.job.getJobId() || bot.getJob()==member.second.getJobId()
                || bot.getJob()==member.third.getJobId());
    }

    private static void equipFoundation(User bot,Member member) {
        var build=CrewBuild.spendUnallocated(bot).orElseThrow();
        var worn=bot.getInventoryManager().getEquipped();
        for(var part:java.util.List.of(BodyPart.CAP,BodyPart.CLOTHES,BodyPart.PANTS,BodyPart.SHOES,BodyPart.GLOVES,BodyPart.WEAPON)){
            var current=worn.getItem(part.getValue());
            if(current!=null)continue;
            var clothes=worn.getItem(BodyPart.CLOTHES.getValue());
            if(part==BodyPart.PANTS&&clothes!=null&&clothes.getItemId()/10000==105)continue;
            var stats=bot.getBasicStat();
            if(part==BodyPart.WEAPON&&build.weaponGoal()>0){
                var weapon=ItemProvider.getItemInfo(build.weaponGoal()).orElseThrow();
                worn.putItem(part.getValue(),weapon.createItem(bot.getNextItemSn()));
            } else if(part!=BodyPart.WEAPON) {
                ItemProvider.getItemInfos().stream().filter(ii->!ii.isCash()&&ii.getReqLevel()<=bot.getLevel()
                        &&kinoko.world.item.ItemConstants.isCorrectBodyPart(ii.getItemId(),part,bot.getGender())
                        &&ii.isAbleToEquip(bot.getGender(),bot.getLevel(),bot.getJob(),0,stats.getStr(),stats.getDex(),
                            stats.getInt(),stats.getLuk(),0,-1,0,0))
                        .max(Comparator.comparingInt(ItemInfo::getReqLevel).thenComparingInt(ii->-ii.getItemId()))
                        .ifPresent(ii->worn.putItem(part.getValue(),ii.createItem(bot.getNextItemSn())));
            }
            bot.updatePassiveSkillData();bot.validateStat();
        }
        if(worn.getItem(BodyPart.WEAPON.getValue())==null) throw new IllegalStateException("No legal Magatia weapon");
        bot.setHp(bot.getMaxHp());bot.setMp(bot.getMaxMp());
        if(member==Member.THIEF){
            int item=bot.getSkillStatValue(Thief.SHADOW_PARTNER_NL,kinoko.provider.skill.SkillStat.itemCon);
            if(item>0)KpqCrewPreparation.supply(bot,item,100);
        }
        CrewSupplies.provision(bot);
    }

    static void equip(User bot,Member member) {
        if(!bot.isAutomated()||!accepts(bot,member)) throw new IllegalArgumentException("Not a Magatia crew character");
        var manager=new ScriptManagerImpl(bot,bot.getField(),bot,"magatia crew",0);
        if (bot.getJob()==member.initial.job.getJobId()) manager.setJob(member.second);
        if (bot.getJob()==member.second.getJobId()) manager.setJob(member.third);
        if(bot.getCharacterName().startsWith("MPqF")){
            equipFoundation(bot,member);
            return;
        }
        KpqCrewPreparation.equip(bot,member.initial,LEVEL,true);
        for (int skill:member.skills) {
            var nativeSkill=SkillProvider.getSkillInfoById(skill).orElseThrow();
            KpqCrewPreparation.learn(bot.getCharacterData(),skill,nativeSkill.getMaxLevel());
        }
        if(member==Member.THIEF) {
            var stats=bot.getBasicStat();
            var claw=ItemProvider.getItemInfos().stream()
                    .filter(ii->!ii.isCash()&&ii.getReqLevel()<=LEVEL
                            && WeaponType.getByItemId(ii.getItemId())==WeaponType.THROWINGGLOVE
                            && ii.isAbleToEquip(bot.getGender(),bot.getLevel(),bot.getJob(),0,stats.getStr(),stats.getDex(),
                            stats.getInt(),stats.getLuk(),0,-1,0,0))
                    .max(Comparator.comparingInt(ItemInfo::getReqLevel)
                            .thenComparingInt(ii->ii.getInfo(ItemInfoType.incPAD)).thenComparingInt(ii->-ii.getItemId())).orElseThrow();
            bot.getInventoryManager().getEquipped().putItem(BodyPart.WEAPON.getValue(),claw.createItem(bot.getNextItemSn()));
            var shadow=SkillProvider.getSkillInfoById(Thief.SHADOW_PARTNER_NL).orElseThrow();
            int required=shadow.getValue(kinoko.provider.skill.SkillStat.itemCon,bot.getSkillLevel(Thief.SHADOW_PARTNER_NL));
            if(required>0)KpqCrewPreparation.supply(bot,required,100);
        }
        CrewSupplies.provision(bot);
        bot.updatePassiveSkillData();bot.validateStat();
        bot.setHp(bot.getMaxHp());bot.setMp(bot.getMaxMp());
    }
}
