package kinoko.bot;

import kinoko.handler.field.FieldHandler;
import kinoko.handler.user.*;
import kinoko.handler.user.item.ItemHandler;
import kinoko.provider.SkillProvider;
import kinoko.script.common.ScriptMessageType;
import kinoko.server.header.OutHeader;
import kinoko.server.node.ServerExecutor;
import kinoko.server.packet.*;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.mob.Mob;
import kinoko.world.item.*;
import kinoko.world.skill.*;
import kinoko.world.user.User;
import kinoko.world.user.stat.CharacterTemporaryStat;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Small client-equivalent requests. No direct stage flags, inventory grants or monster HP changes. */
public final class CrewActions {
    static void sayToParty(User sender, String message) {
        if (sender.getPartyId() <= 0) {
            return;
        }
        for (User member : sender.getField().getUserPool().getPartyMembers(sender.getPartyId())) {
            member.write(partyChatPacket(sender, message));
        }
    }

    // Match Orbis crew chat without marking companions as GMs or granting any privileges.
    static OutPacket partyChatPacket(User sender, String message) {
        return kinoko.packet.user.UserPacket.userChat(
                sender, kinoko.packet.user.ChatType.GROUPPARTY, message, false);
    }

    private static boolean isCompanion(User speaker, User recipient) {
        return recipient.getPartyId() > 0 && speaker.isAutomated() && speaker.getPartyId() == recipient.getPartyId();
    }

    public static void progress(User recipient, String message) {
        var speaker = recipient.getField().getUserPool().getBy(user -> isCompanion(user, recipient) && user.getHp() > 0);
        if (speaker.isPresent()) {
            recipient.write(partyChatPacket(speaker.get(), message));
        } else {
            progressNotice(recipient, message);
        }
    }

    public static void progressNotice(User recipient, String message) {
        recipient.write(kinoko.packet.world.MessagePacket.system(message));
    }

    private CrewActions() {}
    private static InPacket input(OutPacket packet){return new NioBufferInPacket(packet.getData());}
    public static int position(User user,int itemId){
        var inventory=user.getInventoryManager().getInventoryByType(InventoryType.getByItemId(itemId));
        return inventory.getItems().entrySet().stream().filter(e->e.getValue().getItemId()==itemId).mapToInt(e->e.getKey()).findFirst().orElse(0);
    }
    public static boolean potion(User user){
        return useConsumable(user,KpqCrewPreparation.GINGER_ALE);
    }
    static boolean useConsumable(User user,int itemId){
        int position=position(user,itemId);if(position==0||user.getHp()<=0)return false;
        var p=OutPacket.of();p.encodeInt(0);p.encodeShort(position);p.encodeInt(itemId);
        ItemHandler.handleUserStatChangeItemUseRequest(user,input(p));return true;
    }
    public static boolean allCure(User user){
        int slot=position(user,LpqCrewPreparation.ALL_CURE);if(slot==0||user.getHp()<=0)return false;
        var p=OutPacket.of();p.encodeInt(0);p.encodeShort(slot);p.encodeInt(LpqCrewPreparation.ALL_CURE);ItemHandler.handleUserStatChangeItemUseRequest(user,input(p));return true;
    }
    public static boolean hitBox(User user,kinoko.world.field.reactor.Reactor box){
        return hitBox(user,box,ActionType.SWINGT1);
    }
    static boolean hitOpqProp(User user,kinoko.world.field.reactor.Reactor prop,KpqCrewPreparation.Role role){
        return hitBox(user,prop,opqPropAction(role),opqPropSpeed(role));
    }
    static ActionType opqPropAction(KpqCrewPreparation.Role role){
        return switch(role){
            case MAGE -> ActionType.SWINGO2;
            case THIEF -> ActionType.STABO1;
            case PIRATE -> ActionType.STABO1;
            case SWORD, ARCHER -> ActionType.SWINGT1;
        };
    }
    // Native v95 normal attacks captured on OPQ clouds with the crew staff and knuckle.
    static int opqPropSpeed(KpqCrewPreparation.Role role){
        return switch(role){case MAGE -> 8; case PIRATE -> 5; default -> 6;};
    }
    private static boolean hitBox(User user,kinoko.world.field.reactor.Reactor box,ActionType action){
        return hitBox(user,box,action,6);
    }
    private static boolean hitBox(User user,kinoko.world.field.reactor.Reactor box,ActionType action,int speed){
        if(user.hasDialog()||user.getHp()<=0||user.getSecondaryStat().hasOption(CharacterTemporaryStat.Stun)||(box.isLastState() && box.getTemplateId()!=2008007)||Math.abs(user.getX()-box.getX())>75||Math.abs(user.getY()-box.getY())>65)return false;
        var attack=new Attack(OutHeader.UserMeleeAttack);attack.attackSpeed=(byte)speed;attack.actionAndDir=(short)(action.getValue()|(box.getX()<user.getX()?0x8000:0));attack.userX=(short)user.getX();attack.userY=(short)user.getY();
        user.getField().broadcastPacket(kinoko.packet.user.UserRemote.attack(user,attack));
        var p=OutPacket.of();p.encodeInt(box.getId());p.encodeInt(0);p.encodeInt(0);p.encodeShort(0);p.encodeInt(0);FieldHandler.handleReactorHit(user,input(p));return true;
    }
    public static boolean pickUp(User user,Drop drop){
        if(Math.abs(user.getX()-drop.getX())>30||Math.abs(user.getY()-drop.getY())>35||!drop.canPickUp(user))return false;
        var p=OutPacket.of();p.encodeByte(user.getFieldKey());p.encodeInt(0);p.encodeShort(user.getX());p.encodeShort(user.getY());p.encodeInt(drop.getId());p.encodeInt(0);
        FieldHandler.handleDropPickUpRequest(user,input(p));return user.getField().getDropPool().getById(drop.getId()).isEmpty();
    }
    public static boolean drop(User user,int itemId,int count){
        int position=position(user,itemId);if(position==0||count<=0||user.getInventoryManager().getItemCount(itemId)<count)return false;
        var p=OutPacket.of();p.encodeInt(0);p.encodeByte(InventoryType.getByItemId(itemId).getValue());p.encodeShort(position);p.encodeShort(0);p.encodeShort(count);
        UserHandler.handleUserChangeSlotPositionRequest(user,input(p));return true;
    }
    public static boolean talk(User user,int template){
        return talkObject(user,user.getField().getNpcPool().getByTemplateId(template).orElse(null));
    }
    static boolean talkObject(User user,kinoko.world.field.npc.Npc npc){
        if(user.hasDialog()||npc==null||user.getField().getNpcPool().getById(npc.getId()).orElse(null)!=npc
                ||Math.abs(user.getX()-npc.getX())>400||Math.abs(user.getY()-npc.getY())>300)return false;
        var p=OutPacket.of();p.encodeInt(npc.getId());p.encodeShort(user.getX());p.encodeShort(user.getY());UserHandler.handleUserSelectNpc(user,input(p));return true;
    }
    public static boolean portal(User user,String name){
        var portal=user.getField().getPortalByName(name).orElse(null);
        if(portal==null||Math.abs(user.getX()-portal.getX())>35||Math.abs(user.getY()-portal.getY())>65)return false;
        if(kinoko.script.party.LudibriumPQ.instance(user).isPresent() || kinoko.script.party.OrbisPQ.instance(user).isPresent()){
            var p=OutPacket.of();p.encodeByte(user.getFieldKey());p.encodeInt(0);p.encodeString(name);p.encodeShort(user.getX());p.encodeShort(user.getY());p.encodeByte(0);p.encodeByte(0);p.encodeByte(0);
            kinoko.handler.stage.MigrationHandler.handleUserTransferFieldRequest(user,input(p));return true;
        }
        var p=OutPacket.of();p.encodeByte(user.getFieldKey());p.encodeString(name);p.encodeShort(user.getX());p.encodeShort(user.getY());UserHandler.handleUserPortalScriptRequest(user,input(p));return true;
    }
    public static void answer(User user,OutPacket outbound,int menu){
        var p=new NioBufferInPacket(outbound.getData());if(p.getRemaining()<8||p.decodeShort()!=OutHeader.ScriptMessage.getValue())return;
        p.decodeByte();p.decodeInt();byte type=p.decodeByte();var dialog=user.getDialog();
        ServerExecutor.schedule(user,()->{
            if(user.getClient().getUser()!=user||!user.hasDialog()||user.getDialog()!=dialog)return;
            var response=OutPacket.of();response.encodeByte(type);response.encodeByte(1);
            if(type==ScriptMessageType.ASKMENU.getValue())response.encodeInt(menu);
            UserHandler.handleUserScriptMessageAnswer(user,input(response));
        },150,TimeUnit.MILLISECONDS);
    }
    public static boolean buff(User user,int skillId){
        return buff(user, skillId, null);
    }

    // The legacy overload keeps its broad recipient mask. Shared support may narrow it.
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
        SkillHandler.handleUserSkillUseRequest(user,input(p));return true;
    }
    public static boolean attack(User user,Mob target,KpqCrewPreparation.Role role){
        if(!user.isAutomated()||user.hasDialog()||user.getHp()<=0||user.getSecondaryStat().hasOption(CharacterTemporaryStat.Stun))return false;
        int skill=switch(role){case SWORD->1001004;case MAGE->2001005;case ARCHER->3001005;case THIEF->4001334;case PIRATE->5001001;};
        if(user.getSecondaryStat().hasOption(CharacterTemporaryStat.Seal))skill=0;
        int horizontal=(role==KpqCrewPreparation.Role.SWORD||role==KpqCrewPreparation.Role.THIEF||role==KpqCrewPreparation.Role.PIRATE)?90:230;
        if (skill != 2001005 && (Math.abs(user.getX()-target.getX())>horizontal||Math.abs(user.getY()-target.getY())>65)) return false;
        if (skill == 2001005 && !canCastMagicClaw(user, target, user.getX(), user.getY())) return false;
        boolean left=target.getX()<user.getX();
        var header=switch(role){case SWORD,THIEF,PIRATE->OutHeader.UserMeleeAttack;case MAGE->skill==0?OutHeader.UserMeleeAttack:OutHeader.UserMagicAttack;case ARCHER->OutHeader.UserShootAttack;};
        var attack=new Attack(header);attack.skillId=skill;attack.slv=user.getSkillLevel(skill);attack.attackSpeed=6;
        int hits=skill==2001005||skill==3001005||skill==4001334?2:1;attack.mask=(byte)(0x10|hits);
        int action=switch(role){case SWORD->ActionType.SWINGT1.getValue();case MAGE->skill==0?ActionType.SWINGT1.getValue():ActionType.MAGICATTACK2.getValue();case ARCHER->ActionType.SHOOT1.getValue();case THIEF->ActionType.STABO1.getValue();case PIRATE->ActionType.STRAIGHT.getValue();};
        attack.actionAndDir=(short)(action|(left?0x8000:0));attack.userX=(short)user.getX();attack.userY=(short)user.getY();
        attack.ballStartX=(short)user.getX();attack.ballStartY=(short)(user.getY()-20);
        if(skill!=0)attack.crc=SkillProvider.getSkillInfoById(skill).orElseThrow().getLevelDataCrc(attack.slv);
        if(role==KpqCrewPreparation.Role.ARCHER){attack.bulletPosition=(short)position(user,KpqCrewPreparation.BOW_ARROW);if(attack.bulletPosition==0)return false;}
        addAttackTarget(attack, target);
        if (skill == 2001005) {
            var second = new ArrayList<Mob>();
            user.getField().getMobPool().forEach(mob -> {
                if (mob != target && mob.getHp() > 0 && (mob.getX() < user.getX()) == left &&
                        canCastMagicClaw(user, mob, user.getX(), user.getY())) second.add(mob);
            });
            second.stream().min(Comparator.comparingDouble(mob ->
                    Math.hypot(mob.getX() - user.getX(), mob.getY() - user.getY())))
                    .ifPresent(mob -> addAttackTarget(attack, mob));
        }
        attack.mask = (byte)((attack.getAttackInfo().size() << 4) | hits);
        AttackHandler.handleAutomatedAttack(user, attack);
        return true;
    }


    static int raidSkill(User user,KpqCrewPreparation.Role role) {
        int preferred=switch(role){case SWORD->user.getJob()==kinoko.world.job.Job.DARK_KNIGHT.getJobId()?1311001:1121008;case MAGE->2321007;case ARCHER->3111006;case THIEF,PIRATE->0;};
        return user.getSkillLevel(preferred)>0?preferred:0;
    }
    static boolean raidReach(User user,Mob target,KpqCrewPreparation.Role role,int x,int y) {
        if(!ZakumRoute.sameArmFlank(user,target,x))return false;
        if(target.getTemplateId()>=8800000 && target.getTemplateId()<=8800002){
            var body=CrewEncounters.bounds(target);
            int margin=role==KpqCrewPreparation.Role.SWORD?82:140;
            if(x>=body.getLeft()-margin && x<=body.getRight()+margin)return false;
        }
        return role==KpqCrewPreparation.Role.THIEF ? CrewClawCombat.inFiringRange(x,y,target) : skillReach(user,target,role,raidSkill(user,role),x,y);
    }
    static boolean skillReach(User user,Mob target,KpqCrewPreparation.Role role,int skill,int x,int y) {
        if(skill==0)return false;
        var si=SkillProvider.getSkillInfoById(skill).orElseThrow();
        var range=si.getRect(user.getSkillLevel(skill));
        if(skill==2321007 || range==null)range=(role==KpqCrewPreparation.Role.THIEF||role==KpqCrewPreparation.Role.PIRATE)?new kinoko.util.Rect(-90,-65,0,35):new kinoko.util.Rect(-350,-85,0,40);
        if (skill==kinoko.world.job.explorer.Thief.LUCKY_SEVEN && si.getRect(user.getSkillLevel(skill))==null)
            range=new kinoko.util.Rect(-260,-65,0,35);
        if(!aimLeft(target,x))range=range.flipX();
        var attackArea=range.translate(x,y);
        var body=CrewEncounters.bounds(target);
        return attackArea.getLeft()<=body.getRight() && attackArea.getRight()>=body.getLeft() &&
                attackArea.getTop()<=body.getBottom() && attackArea.getBottom()>=body.getTop();
    }
    private static boolean aimLeft(Mob mob,int x){
        return (mob.getTemplateId()>=8800000 && mob.getTemplateId()<=8800010?CrewEncounters.bounds(mob).getCenterX():mob.getX())<x;
    }
    static boolean opqAttack(User user,Mob target,KpqCrewPreparation.Role role) {
        int skill=OpqCrewPreparation.combatSkill(role);
        if(user.getSkillLevel(skill)==0)return attack(user,target,role);
        return skillAttack(user,target,role,skill);
    }
    private static int magatiaAttackSkill(MagatiaCrewPreparation.Member member) {
        return switch(member) {
            case SWORD -> kinoko.world.job.explorer.Warrior.BRANDISH;
            case THIEF -> kinoko.world.job.explorer.Thief.LUCKY_SEVEN;
            case MAGE -> kinoko.world.job.explorer.Magician.SHINING_RAY;
        };
    }

    static boolean magatiaAttack(User user,Mob target,MagatiaCrewPreparation.Member member) {
        int skill=magatiaAttackSkill(member), room=user.getFieldId()%1000;
        return user.getSkillLevel(skill)>0 && skillAttack(user,target,member.initial,skill,
                mob->MagatiaCrewRun.isTarget(room,mob.getTemplateId()));
    }

    static boolean magatiaReach(User user,Mob target,MagatiaCrewPreparation.Member member,int x,int y) {
        int skill=magatiaAttackSkill(member);
        return user.getSkillLevel(skill)>0 && skillReach(user,target,member.initial,skill,x,y);
    }
    static boolean hurricane(User user,Mob target) {
        return user.getSkillLevel(3121004)>0 && skillAttack(user,target,KpqCrewPreparation.Role.ARCHER,3121004,
                mob->ZakumRoute.sameArmFlank(user,mob,user.getX()));
    }
    static boolean raidAttack(User user,Mob target,KpqCrewPreparation.Role role) {
        return raidReach(user,target,role,user.getX(),user.getY()) && skillAttack(user,target,role,raidSkill(user,role),
                mob->ZakumRoute.sameArmFlank(user,mob,user.getX()));
    }
    static int attackAction(KpqCrewPreparation.Role role,int skill) {
        if(skill==3121004)return ActionType.SHOOT1.getValue();
        var actions=SkillProvider.getSkillInfoById(skill).orElseThrow().getAction();
        if(!actions.isEmpty())return actions.getFirst().getValue();
        return switch(role) {
            case SWORD -> ActionType.SWINGT1.getValue();
            case MAGE -> ActionType.MAGICATTACK2.getValue();
            case ARCHER -> ActionType.SHOOT1.getValue();
            case THIEF -> ActionType.STABO1.getValue();
            case PIRATE -> ActionType.STRAIGHT.getValue();
        };
    }
    private static boolean skillAttack(User user,Mob target,KpqCrewPreparation.Role role,int skill) {
        return skillAttack(user,target,role,skill,mob->true);
    }
    static boolean skillAttack(User user,Mob target,KpqCrewPreparation.Role role,int skill,java.util.function.Predicate<Mob> allowed) {
        if(!allowed.test(target)||!user.isAutomated()||user.hasDialog()||user.getHp()<=0||target.getHp()<=0 ||
                user.getSecondaryStat().hasOption(CharacterTemporaryStat.Stun) ||
                user.getSecondaryStat().hasOption(CharacterTemporaryStat.Seal) || !skillReach(user,target,role,skill,user.getX(),user.getY()))return false;
        int level=user.getSkillLevel(skill);
        var si=SkillProvider.getSkillInfoById(skill).orElseThrow();
        if(user.getSkillManager().hasSkillCooltime(skill)||user.getMp()<si.getMpCon(user,level))return false;
        boolean luckySeven=skill==kinoko.world.job.explorer.Thief.LUCKY_SEVEN;
        var attack=new Attack(role==KpqCrewPreparation.Role.MAGE?OutHeader.UserMagicAttack:
                (role==KpqCrewPreparation.Role.ARCHER||luckySeven)?OutHeader.UserShootAttack:OutHeader.UserMeleeAttack);
        attack.skillId=skill;attack.slv=level;attack.attackSpeed=6;
        int hits=Math.max(1,si.getValue(kinoko.provider.skill.SkillStat.attackCount,level));
        int action=attackAction(role,skill);
        attack.actionAndDir=(short)(action|(aimLeft(target,user.getX())?0x8000:0));
        attack.userX=(short)user.getX();attack.userY=(short)user.getY();
        attack.ballStartX=attack.userX;attack.ballStartY=(short)(user.getY()-20);
        attack.crc=si.getLevelDataCrc(level);
        if(role==KpqCrewPreparation.Role.ARCHER) {
            if(user.getSecondaryStat().hasOption(CharacterTemporaryStat.SoulArrow)){
                attack.flag|=2;
            }else{
                attack.bulletPosition=(short)position(user,KpqCrewPreparation.BOW_ARROW);
                if(attack.bulletPosition==0)return false;
            }
        }
        if(luckySeven) {
            attack.bulletPosition=(short)position(user,MagatiaCrewPreparation.THROWING_STARS);
            if(attack.bulletPosition==0)return false;
        }
        addAttackTarget(attack,target);
        int targets=Math.max(1,si.getValue(kinoko.provider.skill.SkillStat.mobCount,level));
        user.getField().getMobPool().forEach(mob->{
            if(mob!=target && mob.getHp()>0 && allowed.test(mob) && attack.getAttackInfo().size()<targets &&
                    (skill==2201005 || aimLeft(mob,user.getX())==aimLeft(target,user.getX())) &&
                    skillReach(user,mob,role,skill,user.getX(),user.getY()))addAttackTarget(attack,mob);
        });
        attack.mask=(byte)(attack.getAttackInfo().size()*16+hits);
        AttackHandler.handleAutomatedAttack(user,attack);
        return true;
    }

    private static void addAttackTarget(Attack attack, Mob target) {
        var info = new AttackInfo();
        info.mobId = target.getId();
        info.mob = target;
        info.hitX = (short)target.getX();
        info.hitY = (short)target.getY();
        info.delay = 100;
        if (attack.skillId == 2001005) {
            int targetAction = (target.getMoveAction() >>> 1) & 0x7f;
            // The native cast trace reports walk or stand for ground targets.
            // Avoid replaying a transient airborne pose for a grounded target.
            if (target.getFoothold() > 0 && targetAction == kinoko.world.field.mob.MobActionType.JUMP.getValue()) {
                targetAction = kinoko.world.field.mob.MobActionType.STAND.getValue();
            }
            info.actionAndDir = (byte)(targetAction | (target.isLeft() ? 0x80 : 0));
            info.delay = 450 + 50 * attack.getAttackInfo().size();
        }
        attack.getAttackInfo().add(info);
    }
    static boolean canCastMagicClaw(User user, Mob target, int x, int y) {
        int level = user.getSkillLevel(2001005);
        var range = SkillProvider.getSkillInfoById(2001005).map(skill -> skill.getRect(level)).orElse(null);
        if (range == null) {
            return Math.abs(x - target.getX()) <= 230 && Math.abs(y - target.getY()) <= 35;
        }
        var facingRange = target.getX() < x ? range : range.flipX();
        return facingRange.translate(x, y).isInsideRect(target.getX(), target.getY());
    }
}
