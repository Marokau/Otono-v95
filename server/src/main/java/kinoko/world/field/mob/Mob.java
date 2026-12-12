package kinoko.world.field.mob;

import kinoko.packet.field.FieldEffectPacket;
import kinoko.packet.field.MobPacket;
import kinoko.packet.world.BroadcastPacket;
import kinoko.packet.world.MessagePacket;
import kinoko.provider.*;
import kinoko.provider.item.ItemInfo;
import kinoko.provider.mob.DamagedAttribute;
import kinoko.provider.mob.MobAttack;
import kinoko.provider.mob.MobSkill;
import kinoko.provider.mob.MobTemplate;
import kinoko.provider.quest.QuestInfo;
import kinoko.provider.reward.Reward;
import kinoko.provider.skill.ElementAttribute;
import kinoko.provider.skill.SkillInfo;
import kinoko.provider.skill.SkillStat;
import kinoko.script.party.HenesysPQ;
import kinoko.script.party.PyramidPQ;
import kinoko.server.ServerConfig;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.server.node.ServerExecutor;
import kinoko.server.packet.OutPacket;
import kinoko.util.BitFlag;
import kinoko.util.Encodable;
import kinoko.util.Util;
import kinoko.world.GameConstants;
import kinoko.world.field.ControlledObject;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.drop.DropEnterType;
import kinoko.world.field.drop.DropOwnType;
import kinoko.world.field.life.Life;
import kinoko.world.item.Item;
import kinoko.world.item.ItemVariationOption;
import kinoko.world.job.explorer.Thief;
import kinoko.world.job.resistance.WildHunter;
import kinoko.world.quest.QuestRecord;
import kinoko.world.user.User;
import kinoko.world.user.stat.CharacterTemporaryStat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BiPredicate;

public final class Mob extends Life implements ControlledObject, Encodable {
    private final MobStat mobStat = new MobStat();
    private final Map<MobSkill, Instant> skillCooltimes = new HashMap<>();
    public enum DamageSource { PLAYER, SUMMON, MASSACRE_RAGE }
    private static final boolean KING_SLIME_TRACE = java.nio.file.Files.isRegularFile(
            java.nio.file.Path.of("target", "kpq-king-slime-trace.enabled"));
    private static final org.apache.logging.log4j.Logger kingSlimeTrace =
            org.apache.logging.log4j.LogManager.getLogger("otono.kpq.trace");
    private boolean tracedKingSlimeOffer;
    private int finishingAttackerId;
    private DamageSource finishingDamageSource=DamageSource.PLAYER;
    private final Map<Integer, Integer> damageDone = new HashMap<>();
    private final MobTemplate template;
    private final MobSpawnPoint spawnPoint;
    private final int startFoothold;

    private User controller;
    private int hp;
    private int mp;
    private int summonType;
    private int itemDropCount;
    private boolean slowUsed;
    private int swallowCharacterId;
    private Reward stolenReward;
    private Instant nextSendMobHp;
    private Instant nextSkillUse;
    private Instant nextRecovery;
    private Instant removeAfter;
    private Instant nextDropItem;

    public Mob(MobTemplate template, MobSpawnPoint spawnPoint, int x, int y, int fh) {
        this.template = template;
        this.spawnPoint = spawnPoint;
        this.startFoothold = fh;
        // Life initialization
        setX(x);
        setY(y);
        setFoothold(fh);
        setMoveAction(MobActionType.REGEN.getValue() << 1);
        // Mob initialization
        this.hp = template.getMaxHp();
        this.mp = template.getMaxMp();
        this.summonType = MobAppearType.REGEN.getValue();
        this.nextSendMobHp = Instant.MIN;
        this.nextSkillUse = Instant.MIN;
        this.nextRecovery = Instant.now().plus(GameConstants.MOB_RECOVER_TIME, ChronoUnit.SECONDS);
        this.removeAfter = template.getRemoveAfter() > 0 ? Instant.now().plus(template.getRemoveAfter(), ChronoUnit.SECONDS) : Instant.MAX;
        this.nextDropItem = template.getDropItemPeriod() > 0 ? Instant.now().plus(template.getDropItemPeriod(), ChronoUnit.SECONDS) : Instant.MAX;
    }

    public MobTemplate getTemplate() {
        return template;
    }

    public int getTemplateId() {
        return template.getId();
    }

    public int getLevel() {
        return template.getLevel();
    }

    public int getMaxHp() {
        return template.getMaxHp();
    }

    public int getMaxMp() {
        return template.getMaxMp();
    }

    public int getHpRecovery() {
        return template.getHpRecovery();
    }

    public int getMpRecovery() {
        return template.getMpRecovery();
    }

    public int getFixedDamage() {
        return template.getFixedDamage();
    }

    public boolean isBoss() {
        return template.isBoss();
    }

    public boolean isDamagedByMob() {
        return template.isDamagedByMob();
    }

    public Map<ElementAttribute, DamagedAttribute> getDamagedElemAttr() {
        return template.getDamagedElemAttr();
    }

    public Optional<MobAttack> getAttack(int attackIndex) {
        return template.getAttack(attackIndex);
    }

    public Optional<MobSkill> getSkill(int skillId, int level) {
        return template.getSkill(skillId, level);
    }

    public MobStat getMobStat() {
        return mobStat;
    }

    public void setNextSkillUse(Instant nextSkillUse) {
        this.nextSkillUse = nextSkillUse;
    }

    public void setSkillOnCooltime(MobSkill mobSkill, Instant nextAvailableTime) {
        skillCooltimes.put(mobSkill, nextAvailableTime);
    }

    public boolean canUseSkill(MobSkill mobSkill) {
        // Normal Zakum keeps its current immunity until it expires; do not offer or accept
        // either cancel while one is already active. Other boss skills retain their native rules.
        if (getTemplateId() >= 8800000 && getTemplateId() <= 8800002 &&
                (mobSkill.getSkillId() == 140 || mobSkill.getSkillId() == 141) &&
                (mobStat.hasOption(MobTemporaryStat.PImmune) || mobStat.hasOption(MobTemporaryStat.MImmune))) {
            return false;
        }
        if (skillCooltimes.getOrDefault(mobSkill, Instant.MIN).isAfter(Instant.now())) {
            return false;
        }
        final SkillInfo si = SkillProvider.getMobSkillInfoById(mobSkill.getSkillId()).orElseThrow();
        final int slv = mobSkill.getSkillLevel();
        final int hp = si.getValue(SkillStat.hp, slv);
        if (hp > 0) {
            if ((long) getHp() * 100 > (long) hp * getMaxHp()) {
                return false;
            }
        }
        return getMp() >= si.getValue(SkillStat.mpCon, slv);
    }

    public Optional<MobSkill> getNextSkill() {
        if (mobStat.hasOption(MobTemporaryStat.Seal)) {
            return Optional.empty();
        }
        if (nextSkillUse.isAfter(Instant.now())) {
            return Optional.empty();
        }
        final List<MobSkill> available = template.getSkills().stream()
                .filter(this::canUseSkill)
                .toList();
        return Util.getRandomFromCollection(available);
    }

    public int getHp() {
        return hp;
    }

    public void setHp(int hp) {
        this.hp = hp;
    }

    public int getMp() {
        return mp;
    }

    public void setMp(int mp) {
        this.mp = mp;
    }

    public int getSummonType() {
        return summonType;
    }

    public void setSummonType(int summonType) {
        this.summonType = summonType;
    }

    public int getExp() {
        if (getMobStat().hasOption(MobTemporaryStat.Showdown)) {
            final double multiplier = (getMobStat().getOption(MobTemporaryStat.Showdown).nOption + 100) / 100.0;
            return (int) (template.getExp() * multiplier);
        }
        return template.getExp();
    }

    public boolean isSlowUsed() {
        return slowUsed;
    }

    public void setSlowUsed(boolean slowUsed) {
        this.slowUsed = slowUsed;
    }

    public int getSwallowCharacterId() {
        return swallowCharacterId;
    }

    public void setSwallowCharacterId(int swallowCharacterId) {
        this.swallowCharacterId = swallowCharacterId;
    }

    public Instant getRemoveAfter() {
        return removeAfter;
    }

    public void setRemoveAfter(Instant removeAfter) {
        this.removeAfter = removeAfter;
    }

    public void resetDropItemPeriod() {
        if (template.getDropItemPeriod() > 0) {
            nextDropItem = Instant.now().plus(template.getDropItemPeriod(), ChronoUnit.SECONDS);
        }
    }


    // HELPER METHODS --------------------------------------------------------------------------------------------------

    private boolean traceKingSlimeEnabled() {
        return KING_SLIME_TRACE && getTemplateId() == 9300003
                && getField().getFieldId() == kinoko.script.party.KerningPQ.STAGE_5;
    }

    public void traceKingSlime(String event) {
        if (!traceKingSlimeEnabled()) return;
        kingSlimeTrace.info("boss={} hp={}/{} controller={} event={}", getId(), getHp(), getMaxHp(),
                controller == null ? "none" : controller.isAutomated() ? "bot" : "client", event);
    }

    public void traceKingSlimeOffer(MobSkill skill) {
        if (!traceKingSlimeEnabled() || tracedKingSlimeOffer || skill == null || skill.getSkillId() != 200) return;
        tracedKingSlimeOffer = true;
        traceKingSlime("summon-offered");
    }

    public OutPacket lpqAlisharHpTag() {
        return FieldEffectPacket.mobHpTag(9300012, getHp(), getMaxHp(), 1, 5);
    }

    public void updateHp(int hp) {
        if (hp < 0 || hp > getMaxHp() || hp == getHp()) {
            return;
        }
        final int previousHp = getHp();
        setHp(hp);
        if ((long) previousHp * 2 > getMaxHp() && (long) hp * 2 <= getMaxHp()) {
            traceKingSlime("half-hp-crossed");
        }
        if (hp == 0) traceKingSlime("defeated");
        if (isLpqAlishar()) {
            final Instant now = Instant.now();
            if (hp == 0 || now.isAfter(nextSendMobHp)) {
                getField().broadcastPacket(lpqAlisharHpTag());
                nextSendMobHp = now.plus(GameConstants.MOB_HP_TAG_INTERVAL, ChronoUnit.MILLIS);
            }
        } else if (template.getHpTagColor() != 0 && template.getHpTagBgColor() != 0) {
            final Instant now = Instant.now();
            if (now.isAfter(nextSendMobHp)) {
                getField().broadcastPacket(FieldEffectPacket.mobHpTag(getTemplateId(), getHp(), getMaxHp(), template.getHpTagColor(), template.getHpTagBgColor()));
                nextSendMobHp = now.plus(GameConstants.MOB_HP_TAG_INTERVAL, ChronoUnit.MILLIS);
            }
        }
        if (!damageDone.isEmpty()) {
            final double percentage = (double) getHp() / getMaxHp();
            final OutPacket hpIndicatorPacket = MobPacket.mobHpIndicator(this, (int) (percentage * 100));
            for (int attackerId : damageDone.keySet()) {
                final Optional<User> attackerResult = getField().getUserPool().getById(attackerId);
                attackerResult.ifPresent(user -> user.write(hpIndicatorPacket));
            }
        }
    }

    public void heal(int hp) {
        updateHp(Math.min(getHp() + hp, getMaxHp()));
        getField().broadcastPacket(MobPacket.mobDamaged(this, -hp));
    }

    public void recovery(Instant now) {
        if (getHp() < 0 || now.isBefore(nextRecovery)) {
            return;
        }
        if (getHpRecovery() > 0) {
            final int newHp = getHp() + getHpRecovery();
            setHp(Math.min(newHp, getMaxHp()));
        }
        if (getMpRecovery() > 0) {
            final int newMp = getMp() + getMpRecovery();
            setMp(Math.min(newMp, getMaxMp()));
        }
        nextRecovery = now.plus(GameConstants.MOB_RECOVER_TIME, ChronoUnit.SECONDS);
    }

    public void remove(Instant now) {
        if (template.getRemoveAfter() <= 0 || now.isBefore(removeAfter)) {
            return;
        }
        if (getField().getMobPool().removeMob(this, MobLeaveType.ETC)) {
            spawnRevives(0);
        }
        if (spawnPoint != null) {
            spawnPoint.setNextMobRespawn();
        }
    }

    public void dropItem(Instant now) {
        if (template.getDropItemPeriod() <= 0 || now.isBefore(nextDropItem)) {
            return;
        }
        final Optional<User> ownerResult = getField().getUserPool().getNearestUser(this);
        if (ownerResult.isEmpty()) {
            return;
        }
        dropRewards(ownerResult.get(), 0);
        itemDropCount++;
        nextDropItem = now.plus(template.getDropItemPeriod(), ChronoUnit.SECONDS);
        switch (template.getId()) {
            case HenesysPQ.MOON_BUNNY -> {
                if (itemDropCount == HenesysPQ.CAKES_REQUIRED
                        && getField().getFieldStorage() instanceof InstanceFieldStorage storage) {
                    storage.getInstance().setVariable(HenesysPQ.TEN_CAKES_MADE, "1");
                }
                getField().broadcastPacket(BroadcastPacket.noticeWithoutPrefix(String.format("The Moon Bunny made rice cake number %d", itemDropCount)));
            }
        }
    }

    public void setBurnedInfo(BurnedInfo burnedInfo, int delay) {
        setTemporaryStat(Map.of(), burnedInfo, delay);
    }

    public void setTemporaryStat(MobTemporaryStat mts, MobStatOption option, int delay) {
        setTemporaryStat(Map.of(mts, option), delay);
    }

    public void setTemporaryStat(Map<MobTemporaryStat, MobStatOption> setStats, int delay) {
        for (var entry : setStats.entrySet()) {
            getMobStat().getTemporaryStats().put(entry.getKey(), entry.getValue());
        }
        final BitFlag<MobTemporaryStat> flag = BitFlag.from(setStats.keySet(), MobTemporaryStat.FLAG_SIZE);
        if (!flag.isEmpty()) {
            getField().broadcastPacket(MobPacket.mobStatSet(this, getMobStat(), flag, delay));
        }
    }

    public void setTemporaryStat(Map<MobTemporaryStat, MobStatOption> setStats, BurnedInfo burnedInfo, int delay) {
        setStats = new HashMap<>(setStats);
        setStats.put(MobTemporaryStat.Burned, MobStatOption.of(1, burnedInfo.getSkillId(), 0));
        for (var entry : setStats.entrySet()) {
            getMobStat().getTemporaryStats().put(entry.getKey(), entry.getValue());
        }
        getMobStat().addBurnedInfo(burnedInfo);
        final BitFlag<MobTemporaryStat> flag = BitFlag.from(setStats.keySet(), MobTemporaryStat.FLAG_SIZE);
        if (!flag.isEmpty()) {
            getField().broadcastPacket(MobPacket.mobStatSet(this, getMobStat(), flag, delay));
        }
    }

    public void resetTemporaryStat(int skillId) {
        resetTemporaryStat((mts, option) -> option.rOption == skillId);
    }

    public void resetTemporaryStat(Set<MobTemporaryStat> stats) {
        resetTemporaryStat((mts, option) -> stats.contains(mts));
    }

    public void resetTemporaryStat(BiPredicate<MobTemporaryStat, MobStatOption> predicate) {
        final Set<MobTemporaryStat> resetStats = getMobStat().resetTemporaryStat(predicate);
        final BitFlag<MobTemporaryStat> flag = BitFlag.from(resetStats, MobTemporaryStat.FLAG_SIZE);
        if (!flag.isEmpty()) {
            getField().broadcastPacket(MobPacket.mobStatReset(this, flag, Set.of()));
        }
    }

    public void burn(int attackerId, int burnDamage) {
        // Apply damage and show mob hp indicator
        final int actualDamage = Math.min(getHp() - 1, burnDamage);
        damageDone.put(attackerId, damageDone.getOrDefault(attackerId, 0) + actualDamage);
        updateHp(getHp() - actualDamage);
    }

    public boolean isLpqAlishar() {
        return getTemplateId() == 9300012 && getField().getFieldId() == kinoko.script.party.LudibriumPQ.BOSS
                && getField().getFieldStorage() instanceof InstanceFieldStorage storage
                && storage.getInstance().getVariable("lpq").orElse("").equals("1");
    }

    private User kingSlimeLabEngagedController;
    private boolean kingSlimeLabCrewHit;
    public boolean allowsKingSlimeNativeOffer() {
        return getTemplateId() == 9300003 && kingSlimeLabCrewHit &&
                (kinoko.bot.KpqBossLab.mode(getField()).equals("nativeoffer") || kinoko.bot.KpqKingSlime.usesNativeCrew(this));
    }

    private static final boolean KING_SLIME_SERVER_COMPARISON = java.nio.file.Files.isRegularFile(
            java.nio.file.Path.of("target", "kpq-king-slime-server-comparison.enabled"));

    public boolean isKingSlimeServerComparison() {
        return getTemplateId() == 9300003 && getField().getFieldId() == kinoko.script.party.KerningPQ.STAGE_5
                && getField().getFieldStorage() instanceof InstanceFieldStorage storage
                && storage.getInstance().getVariable("kpq").orElse("").equals("1")
                && !kinoko.bot.KpqBossLab.usesNativeController(kinoko.bot.KpqBossLab.mode(getField()))
                && !kinoko.bot.KpqKingSlime.usesNativeCrew(this)
                && (KING_SLIME_SERVER_COMPARISON || Boolean.getBoolean("otono.kpq.serverComparison")
                    || storage.getInstance().getVariable("kpq_crew_stage_tips").orElse("").equals("1")
                    || !kinoko.bot.KpqBossLab.mode(getField()).isEmpty());
    }

    private boolean isDedicatedCrewBoss() {
        return isBoss() && getField().getFieldStorage() instanceof InstanceFieldStorage storage &&
                (isKingSlimeServerComparison()
                        || storage.getInstance().getVariable("opq").orElse("").equals("1") ||
                        storage.getInstance().getVariable("zakum").orElse("").equals("1"));
    }
    public boolean hasCrewCombatController() {
        return controller != null && controller.isAutomated() && controller.getHp() > 0 &&
                (isLpqAlishar() || isDedicatedCrewBoss());
    }

    public void tracePapaPixie(String event, int action, int fromX, int fromY) {
        if (getTemplateId() != 9300039 || !kinoko.script.party.OrbisPQ.isBossLab(getField())) return;
        org.apache.logging.log4j.LogManager.getLogger("otono.opq.pixie").info(
                "t={} mob={} event={} controller={} action={} from=({}, {}) to=({}, {}) hp={}",
                System.currentTimeMillis(), getId(), event, controller == null ? "none" : controller.isAutomated() ? "crew" : "client",
                action, fromX, fromY, getX(), getY(), getHp());
    }

    public int getFinishingAttackerId() { return finishingAttackerId; }
    public DamageSource getFinishingDamageSource() { return finishingDamageSource; }

    public void damage(User attacker, int totalDamage, int delay) {
        damage(attacker, totalDamage, delay, MobLeaveType.ETC);
    }

    public void damage(User attacker, int totalDamage, int delay, MobLeaveType leaveType) {
        damage(attacker,totalDamage,delay,leaveType,DamageSource.PLAYER);
    }

    public void damage(User attacker,int totalDamage,int delay,DamageSource source){
        damage(attacker,totalDamage,delay,MobLeaveType.ETC,source);
    }

    private void damage(User attacker,int totalDamage,int delay,MobLeaveType leaveType,DamageSource source){
        if (source!=DamageSource.MASSACRE_RAGE&&PyramidPQ.protectYeti(this,attacker,source==DamageSource.SUMMON))return;
        // Apply damage and show mob hp indicator
        final boolean slimeLab = getTemplateId() == 9300003
                && !kinoko.bot.KpqBossLab.mode(getField()).isEmpty();
        final boolean pixieLab = getTemplateId() == 9300039 && kinoko.script.party.OrbisPQ.isBossLab(getField());
        final int actualDamage = Math.min((slimeLab || pixieLab) ? Math.max(0, getHp() - 1) : getHp(), totalDamage);
        if (slimeLab && (actualDamage > 0 || !attacker.isAutomated())) traceKingSlime("lab-hit:" + (attacker.isAutomated() ? "bot" : "human") + ":requested=" + totalDamage + ":applied=" + actualDamage + ":at=" + getX() + "," + getY());
        damageDone.put(attacker.getCharacterId(), damageDone.getOrDefault(attacker.getCharacterId(), 0) + actualDamage);
        updateHp(getHp() - actualDamage);
        if (slimeLab && actualDamage > 0) {
            kinoko.bot.KpqBossLab.showHp(this);
            // One engagement hint to the same client; do not hand control to a bot.
            if (attacker.isAutomated() && controller != null && !controller.isAutomated()
                    && controller.getHp() > 0 && controller != kingSlimeLabEngagedController
                    && kinoko.bot.KpqBossLab.mode(getField()).equals("nativecrew")) {
                kingSlimeLabEngagedController = controller;
                controller.write(MobPacket.engageCurrentController(this));
                traceKingSlime("lab-engage-existing-controller");
            }
        }
        if (actualDamage > 0 && kinoko.bot.KpqKingSlime.usesNativeCrew(this)) {
            kinoko.bot.KpqKingSlime.showHp(this);
            traceKingSlime("crew-kpq-hit:" + (attacker.isAutomated() ? "bot" : "human") + ":damage=" + actualDamage);
        }
        if (actualDamage > 0 && attacker.isAutomated() && getTemplateId() == 9300003
                && (kinoko.bot.KpqBossLab.mode(getField()).equals("nativeoffer")
                    || kinoko.bot.KpqKingSlime.usesNativeCrew(this))) kingSlimeLabCrewHit = true;
        if (pixieLab && actualDamage > 0) tracePapaPixie(attacker.isAutomated() ? "bot-hit" : "human-hit", -1, getX(), getY());
        // Dedicated encounters retain combat control when a crew member engages a boss.
        if (actualDamage > 0 && getHp() > 0 && attacker.isAutomated() && (isLpqAlishar() || isDedicatedCrewBoss())
                && (controller == null || !controller.isAutomated() || controller.getHp() <= 0)) {
            getField().getUserPool().setController(this, attacker);
            if (pixieLab) tracePapaPixie("controller-handoff", -1, getX(), getY());
        }
        // Handle death
        if (getHp() <= 0) {
            if (actualDamage > 0) {
                finishingAttackerId = attacker.getCharacterId();
                finishingDamageSource = source;
            }
            if (getController() != null) {
                getController().write(changeControllerPacket(false));
            }
            if (getField().getMobPool().removeMob(this, leaveType)) {
                if (!kinoko.script.party.LudibriumPQ.isBossLab(getField()) && !kinoko.script.party.OrbisPQ.isBossLab(getField())) {
                    distributeExp();
                    dropRewards(attacker, delay);
                }
                spawnRevives(delay);
                if (getField().getFieldStorage() instanceof InstanceFieldStorage storage) {
                    storage.getInstance().mobDefeated(this);
                }
            }
            if (template.getHpTagColor() != 0 && template.getHpTagBgColor() != 0) {
                getField().broadcastPacket(FieldEffectPacket.mobHpTag(getId(), 0, getMaxHp(), template.getHpTagColor(), template.getHpTagBgColor()));
            }
            if (spawnPoint != null) {
                spawnPoint.setNextMobRespawn();
            }
        }
    }

    public void steal(User attacker) {
        if (stolenReward != null || kinoko.script.party.LudibriumPQ.isBossLab(getField())) {
            return;
        }
        final List<Reward> possibleRewards = RewardProvider.getMobRewards(getTemplateId());
        final Optional<Reward> stealResult = Util.getRandomFromCollection(possibleRewards, Reward::getProb);
        if (stealResult.isEmpty()) {
            return;
        }
        final Reward reward = stealResult.get();
        final Optional<Drop> dropResult = createDrop(attacker, reward);
        if (dropResult.isPresent()) {
            getField().getDropPool().addDrop(dropResult.get(), DropEnterType.CREATE, getX(), getY() - GameConstants.DROP_HEIGHT, 0);
            stolenReward = reward;
        }
    }


    // PRIVATE METHODS -------------------------------------------------------------------------------------------------

    /**
     * Distribute exp by damage dealt, share exp with party if:
     * <pre>
     * 1) dealt damage,
     * 2) within 5 levels of mob, or
     * 3) within 5 levels of a member satisfying either (1) or (2)
     *
     * Exp for highest damage : (0.6 + 0.4 * level / totalPartyLevel) + partyBonus
     * Exp for other members : (0.4 * level / totalPartyLevel) + partyBonus
     * </pre>
     */
    private void distributeExp() {
        // Calculate exp split based on damage dealt
        final int totalExp = getExp();
        final Map<User, Integer> expSplit = new HashMap<>(); // user -> exp
        final Map<Integer, Set<User>> partyMembers = new HashMap<>(); // party id -> members
        for (var entry : damageDone.entrySet()) {
            final int characterId = entry.getKey();
            final Optional<User> userResult = getField().getUserPool().getById(characterId);
            if (userResult.isEmpty()) {
                continue;
            }
            final User user = userResult.get();
            final int splitExp = (int) ((double) entry.getValue() / getMaxHp() * totalExp);
            expSplit.put(user, splitExp);
            // Gather party members satisfying (1) and (2)
            final int partyId = user.getPartyId();
            if (partyId != 0) {
                partyMembers.computeIfAbsent(partyId, (id) -> new HashSet<>()).add(user);
                getField().getUserPool().forEachPartyMember(user, (member) -> {
                    if (damageDone.containsKey(member.getCharacterId()) || member.getLevel() + 5 >= getLevel()) {
                        partyMembers.get(partyId).add(member);
                    }
                });
            }
        }
        // Gather party members satisfying (3)
        for (Set<User> members : partyMembers.values()) {
            final Set<User> leechers = new HashSet<>();
            for (User member : members) {
                getField().getUserPool().forEachPartyMember(member, (leecher) -> {
                    if (leecher.getLevel() + 5 >= member.getLevel()) {
                        leechers.add(leecher);
                    }
                });
            }
            members.addAll(leechers);
        }
        // Calculate final exp split
        final Map<User, Integer> finalExpSplit = new HashMap<>();
        for (var entry : expSplit.entrySet()) {
            final User user = entry.getKey();
            final int exp = entry.getValue();
            final Set<User> members = partyMembers.get(user.getPartyId());
            if (members != null) {
                final int totalPartyLevel = members.stream().mapToInt(User::getLevel).sum();
                for (User member : members) {
                    finalExpSplit.put(member, finalExpSplit.getOrDefault(member, 0) +
                            (int) (user == member ? 0.6 * exp : 0.0) +
                            (int) (0.4 * exp * member.getLevel() / totalPartyLevel)
                    );
                }
            } else {
                finalExpSplit.put(user, finalExpSplit.getOrDefault(user, 0) + exp);
            }
        }
        final User highestDamageDone = finalExpSplit.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElseThrow();
        for (var entry : finalExpSplit.entrySet()) {
            final User user = entry.getKey();
            final int exp = entry.getValue();
            final int memberCount = partyMembers.getOrDefault(user.getPartyId(), Set.of()).size();
            final int partyBonus = GameConstants.getPartyBonusExp(exp, memberCount);
            // Distribute exp
            if (user.getField() != getField()) {
                return;
            }
            int finalExp = exp;
            int finalPartyBonus = partyBonus;
            if (user.getSecondaryStat().hasOption(CharacterTemporaryStat.HolySymbol)) {
                final int bonus = GameConstants.getHolySymbolBonus(user.getSecondaryStat().getOption(CharacterTemporaryStat.HolySymbol).nOption, memberCount);
                final double multiplier = (bonus + 100) / 100.0;
                finalExp = (int) (finalExp * multiplier);
                finalPartyBonus = (int) (finalPartyBonus * multiplier);
            }
            if (user.getSecondaryStat().hasOption(CharacterTemporaryStat.ExpBuffRate)) {
                final double multiplier = user.getSecondaryStat().getOption(CharacterTemporaryStat.ExpBuffRate).nOption / 100.0;
                finalExp = (int) (finalExp * multiplier);
                finalPartyBonus = (int) (finalPartyBonus * multiplier);
            }
            if (user.getSecondaryStat().hasOption(CharacterTemporaryStat.Dice)) {
                final int expR = user.getSecondaryStat().getOption(CharacterTemporaryStat.Dice).getDiceInfo().getInfoArray()[17];
                if (expR > 0) {
                    final double multiplier = (expR + 100) / 100.0;
                    finalExp = (int) (finalExp * multiplier);
                    finalPartyBonus = (int) (finalPartyBonus * multiplier);
                }
            }
            finalExp = ServerConfig.applyExpRate(finalExp);
            finalPartyBonus = ServerConfig.applyExpRate(finalPartyBonus);
            if ((long) finalExp + finalPartyBonus > Integer.MAX_VALUE) {
                finalPartyBonus = Integer.MAX_VALUE - finalExp;
            }
            if (finalExp + finalPartyBonus > 0) {
                user.addExp(finalExp + finalPartyBonus);
                user.write(MessagePacket.incExp(finalExp, finalPartyBonus, user == highestDamageDone, false));
            }
            // Process mob kill for quest
            for (QuestRecord qr : user.getQuestManager().getStartedQuests()) {
                final Optional<QuestInfo> questInfoResult = QuestProvider.getQuestInfo(qr.getQuestId());
                if (questInfoResult.isEmpty()) {
                    continue;
                }
                final Optional<QuestRecord> questProgressResult = questInfoResult.get().progressQuest(qr, getTemplateId());
                if (questProgressResult.isEmpty()) {
                    continue;
                }
                user.write(MessagePacket.questRecord(questProgressResult.get()));
                user.validateStat();
            }
        }
    }

    private void dropRewards(User lastAttacker, int delay) {
        if (kinoko.script.party.EllinPoisonStage.dropStoneBugPoison(this, lastAttacker, delay)) return;
        if (kinoko.script.party.EllinBossStage.finalGolemLoot(this, lastAttacker, delay)) return;
        // Sort damageDone by highest damage, assign owner to the highest damage attacker present in the field
        User owner = lastAttacker;
        final var iter = damageDone.entrySet().stream()
                .sorted(Map.Entry.comparingByValue(Comparator.reverseOrder()))
                .iterator();
        while (iter.hasNext()) {
            final Optional<User> userResult = getField().getUserPool().getById(iter.next().getKey());
            if (userResult.isPresent()) {
                owner = userResult.get();
                break;
            }
        }
        // Create drops from possible rewards
        final List<Drop> drops = new ArrayList<>();
        for (Reward reward : RewardProvider.getMobRewards(getTemplateId())) {
            if (stolenReward == reward) {
                continue;
            }
            final Optional<Drop> dropResult = createDrop(owner, reward);
            dropResult.ifPresent(drops::add);
        }
        // Add drops to field if any
        if (!drops.isEmpty()) {
            getField().getDropPool().addDrops(drops, DropEnterType.CREATE, getX(), getY() - GameConstants.DROP_HEIGHT, delay, 0);
        }
    }

    private Optional<Drop> createDrop(User owner, Reward reward) {
        if (kinoko.script.party.LudibriumPQ.suppressRatPass(this, reward.getItemId())) return Optional.empty();
        // Field requirement
        if (reward.isFieldRequirement() && reward.getFieldId() != getField().getFieldId()) {
            return Optional.empty();
        }
        // Drop probability
        double probability = reward.getProb();
        if (!reward.isMoney() && reward.getQuestId() == 0) {
            probability *= isBoss() ? kinoko.server.ServerConfig.BOSS_DROP_RATE : kinoko.server.ServerConfig.DROP_RATE;
        }
        if (owner.getSecondaryStat().hasOption(CharacterTemporaryStat.ItemUpByItem)) {
            final double multiplier = (owner.getSecondaryStat().getOption(CharacterTemporaryStat.ItemUpByItem).nOption + 100) / 100.0;
            probability = probability * multiplier;
        }
        if (getMobStat().hasOption(MobTemporaryStat.Showdown) && getMobStat().getOption(MobTemporaryStat.Showdown).rOption != WildHunter.STINK_BOMB_SHOT) {
            final double multiplier = (getMobStat().getOption(MobTemporaryStat.Showdown).nOption + 100) / 100.0;
            probability = probability * multiplier;
        }
        if (!Util.succeedDouble(probability)) {
            return Optional.empty();
        }
        // Create drop
        if (reward.isMoney()) {
            int money = Util.getRandom(reward.getMin(), reward.getMax());
            if (money <= 0) {
                return Optional.empty();
            }
            if (owner.getSkillLevel(Thief.MESO_MASTERY) > 0) {
                final double multiplier = (owner.getSkillStatValue(Thief.MESO_MASTERY, SkillStat.mesoR) + 100) / 100.0;
                money = (int) (money * multiplier);
            }
            if (owner.getSecondaryStat().hasOption(CharacterTemporaryStat.MesoUp)) {
                final double multiplier = owner.getSecondaryStat().getOption(CharacterTemporaryStat.MesoUp).nOption / 100.0;
                money = (int) (money * multiplier);
            }
            if (owner.getSecondaryStat().hasOption(CharacterTemporaryStat.MesoUpByItem)) {
                final double multiplier = (owner.getSecondaryStat().getOption(CharacterTemporaryStat.MesoUpByItem).nOption + 100) / 100.0;
                money = (int) (money * multiplier);
            }
            money = (int) Math.min((long) money * kinoko.server.ServerConfig.MESO_RATE, Integer.MAX_VALUE);
            return Optional.of(owner.hasParty() ?
                    Drop.money(DropOwnType.PARTYOWN, this, money, owner.getPartyId()) :
                    Drop.money(DropOwnType.USEROWN, this, money, owner.getCharacterId())
            );
        } else {
            final Optional<ItemInfo> itemInfoResult = ItemProvider.getItemInfo(reward.getItemId());
            if (itemInfoResult.isEmpty()) {
                return Optional.empty();
            }
            final int quantity = Util.getRandom(reward.getMin(), reward.getMax());
            final Item item = itemInfoResult.get().createItem(owner.getNextItemSn(), quantity, ItemVariationOption.NORMAL);
            return Optional.of(owner.hasParty() ?
                    Drop.item(DropOwnType.PARTYOWN, this, item, owner.getPartyId(), reward.getQuestId()) :
                    Drop.item(DropOwnType.USEROWN, this, item, owner.getCharacterId(), reward.getQuestId())
            );
        }
    }

    private void spawnRevives(int delay) {
        if (kinoko.script.party.EllinBossStage.skipTerminalRevive(this)) return;
        if (template.getRevives().isEmpty()) {
            return;
        }
        ServerExecutor.schedule(getField(), () -> {
            for (int reviveId : template.getRevives()) {
                final Optional<MobTemplate> mobTemplateResult = MobProvider.getMobTemplate(reviveId);
                if (mobTemplateResult.isEmpty()) {
                    // Should not happen
                    continue;
                }
                final Mob reviveMob = new Mob(
                        mobTemplateResult.get(),
                        null,
                        getX(),
                        getY(),
                        getFoothold()
                );
                reviveMob.setLeft(isLeft());
                reviveMob.setSummonType(MobAppearType.REVIVED.getValue());
                getField().getMobPool().addMob(reviveMob);
            }
        }, template.getReviveDelay() + delay, TimeUnit.MILLISECONDS);
    }


    // OVERRIDES -------------------------------------------------------------------------------------------------------

    @Override
    public boolean isLeft() {
        if (template.isNoFlip()) {
            return true;
        }
        return super.isLeft();
    }

    @Override
    public User getController() {
        return controller;
    }

    @Override
    public void setController(User controller) {
        this.controller = controller;
    }

    @Override
    public OutPacket changeControllerPacket(boolean forController) {
        return MobPacket.mobChangeController(this, forController);
    }

    @Override
    public String toString() {
        return String.format("Mob { %d, oid : %d, hp : %d, mp : %d, controller : %s }", getTemplateId(), getId(), getHp(), getMp(), getController() != null ? getController().getCharacterName() : "null");
    }

    @Override
    public void encode(OutPacket outPacket) {
        // CMob::Init
        outPacket.encodeShort(getX()); // ptPosPrev.x
        outPacket.encodeShort(getY()); // ptPosPrev.y
        outPacket.encodeByte(getMoveAction()); // nMoveAction
        outPacket.encodeShort(getFoothold()); // pvcMobActiveObj (current foothold)
        outPacket.encodeShort(startFoothold); // Foothold (start foothold)
        outPacket.encodeByte(summonType); // nAppearType
        if (summonType == MobAppearType.REVIVED.getValue() || summonType >= 0) {
            outPacket.encodeInt(0); // dwOption
        }
        outPacket.encodeByte(0); // nTeamForMCarnival
        outPacket.encodeInt(0); // nEffectItemID
        outPacket.encodeInt(0); // nPhase
    }
}
