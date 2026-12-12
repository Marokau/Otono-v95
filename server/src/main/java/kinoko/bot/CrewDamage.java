package kinoko.bot;
import kinoko.provider.SkillProvider;
import kinoko.world.user.stat.CharacterTemporaryStat;
import kinoko.provider.skill.SkillStat;
import kinoko.world.field.mob.*;
import kinoko.world.skill.*;
import kinoko.world.user.User;
import kinoko.world.user.stat.CalcDamage;

/** Client-side damage calculation for the three first-job crew roles, using Kinoko's native base range and accuracy. */
public final class CrewDamage {
 private CrewDamage(){}
 public static void calculate(User user,Mob mob,Attack attack,AttackInfo info){
  double maximum=CalcDamage.calcDamageMax(user),minimum=Math.min(maximum,CalcDamage.calcDamageMin(user));
  int percent=attack.skillId==0?100:SkillProvider.getSkillInfoById(attack.skillId).orElseThrow().getValue(SkillStat.damage,attack.slv);
  if(percent<=0)percent=100;
  int accuracy=CalcDamage.calcAccR(user,mob.getTemplate().getEva(),mob.getLevel());
  int defense=attack.isMagicAttack()?mob.getTemplate().getMdr():mob.getTemplate().getPdr();
  int rate=5+(attack.isShootAttack()?user.getSkillStatValue(3000001,SkillStat.prop):0);
  int map=user.getFieldId();
  boolean magatia=(map>=926100000&&map<=926100700)||(map>=926110000&&map<=926110700);
  if(magatia&&attack.isShootAttack()&&user.getJob()==411) {
   var psd=user.getPassiveSkillData();
   rate=5+user.getSkillStatValue(kinoko.world.job.explorer.Thief.CRITICAL_THROW,SkillStat.prop)
     +user.getSecondaryStat().getItemCriR()+psd.getCr()+psd.getAdditionCr(attack.skillId)
     +(user.getSecondaryStat().getOption(CharacterTemporaryStat.SharpEyes).nOption>>>8);
  }
  boolean raid=kinoko.script.party.ZakumBattle.instance(user).isPresent();
  int sharpEyes=0;
  double raidMultiplier=1;
  if(raid){
   sharpEyes=user.getSecondaryStat().getOption(CharacterTemporaryStat.SharpEyes).nOption;
   rate+=sharpEyes>>>8;
   var psd=user.getPassiveSkillData();
   rate+=psd.getCr()+user.getSecondaryStat().getItemCriR();
   defense=Math.max(0,defense*(100-psd.getImdR())/100);
   int orbs=Math.max(0,user.getSecondaryStat().getOption(CharacterTemporaryStat.ComboCounter).nOption-1);
   int perOrb=Math.max(user.getSkillStatValue(1111002,SkillStat.damR),user.getSkillStatValue(1120003,SkillStat.damR));
   raidMultiplier=(1+orbs*perOrb/100.0)*(1+(attack.isMagicAttack()?psd.getMdamR():psd.getPdamR())/100.0);
  }
  for(int hit=0;hit<attack.getDamagePerMob();hit++){
   if(magatia&&attack.isShadowPartner()&&user.getSecondaryStat().getOption(CharacterTemporaryStat.ShadowPartner).rOption
       ==kinoko.world.job.explorer.Thief.SHADOW_PARTNER_NL&&hit>=attack.getDamagePerMob()/2){
    int source=hit-attack.getDamagePerMob()/2;
    int ratio=user.getSecondaryStat().getOption(CharacterTemporaryStat.ShadowPartner).nOption;
    info.damage[hit]=info.damage[source]==0?0:Math.max(1,info.damage[source]*Math.clamp(ratio,0,100)/100);
    info.critical[hit]=info.critical[source];
    continue;
   }
   long random=info.random[hit%7];
   if(random%100>=accuracy||mob.getMobStat().hasOption(MobTemporaryStat.Disable)){info.damage[hit]=0;continue;}
   if(mob.getMobStat().hasOption(attack.isMagicAttack()?MobTemporaryStat.MImmune:MobTemporaryStat.PImmune)){info.damage[hit]=1;continue;}
   double damage=CalcDamage.getRand(info.random[(hit+1)%7],minimum,maximum)*percent/100.0*(100-Math.clamp(defense,0,100))/100.0;
   damage*=raidMultiplier;
   if(info.random[(hit+2)%7]%100<rate){
    info.critical[hit]=1;
    double bonus=raid?(user.getPassiveSkillData().getCdMin()+(sharpEyes&255))/200.0:0.0;
    damage*=1.35+bonus;
   }
   info.damage[hit]=Math.max(1,(int)damage);
  }
 }
}
