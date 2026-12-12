package kinoko.bot;

import kinoko.database.DatabaseManager;
import kinoko.packet.world.WvsContext;
import kinoko.provider.SkillProvider;
import kinoko.script.common.ScriptManagerImpl;
import kinoko.world.item.WeaponType;
import kinoko.world.job.Job;
import kinoko.world.job.explorer.Bowman;
import kinoko.world.job.explorer.Magician;
import kinoko.world.job.explorer.Pirate;
import kinoko.world.job.explorer.Thief;
import kinoko.world.job.explorer.Warrior;
import kinoko.script.party.HerbTownPQ;
import kinoko.server.header.OutHeader;
import kinoko.server.node.Client;
import kinoko.server.node.ServerExecutor;
import kinoko.server.packet.NioBufferInPacket;
import kinoko.server.packet.OutPacket;
import kinoko.server.party.PartyRequest;
import kinoko.server.party.PartyResultType;
import kinoko.world.user.Account;
import kinoko.world.user.CharacterData;
import kinoko.world.user.User;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Dedicated crews only; no ambient training, trading or autonomous world population. */
public final class HerbCrewService {
    private static final Map<Integer,Session> crews=new ConcurrentHashMap<>();
    static final int LEVEL = 75;
    static final List<KpqCrewPreparation.Role> ROLES = List.of(
            KpqCrewPreparation.Role.SWORD, KpqCrewPreparation.Role.ARCHER, KpqCrewPreparation.Role.MAGE,
            KpqCrewPreparation.Role.THIEF, KpqCrewPreparation.Role.PIRATE);
    private HerbCrewService() {}

    public static boolean hasCrew(User leader) { return crews.containsKey(leader.getCharacterId()); }
    public static boolean prepareEntry(User leader) {
        Session session = crews.get(leader.getCharacterId());
        if (session == null || !leader.isPartyBoss() || leader.getPartyId() == 0
                || session.bots.size() != ROLES.size()
                || session.bots.stream().anyMatch(bot -> bot.user.getField() != leader.getField()
                || bot.user.getPartyId() != leader.getPartyId() || !bot.user.getClient().getChannel().isActive())) {
            return false;
        }
        for (Bot bot : session.bots) equip(bot.user, bot.role);
        return true;
    }

    public static String assemble(User leader) {
        if(leader.isAutomated() || leader.getFieldId()!=HerbTownPQ.LOBBY || leader.getHp()<=0) return "Please assemble your crew in the Herb Town lobby while alive.";
        if(hasCrew(leader)) return "Your crew is already assembled. Reuse these members rather than creating another batch.";
        if(leader.hasParty()) return "Please leave your current party before assembling a dedicated crew. Existing parties are left alone.";
        Session session=new Session(leader);
        if(crews.putIfAbsent(leader.getCharacterId(),session)!=null) return "Your crew is already being assembled.";
        try {
            for(var role:ROLES) session.bots.add(spawn(leader,role));
            session.inviteNext();
            session.tick=ServerExecutor.scheduleAtFixedRate(leader.getField(),session::update,250,500,TimeUnit.MILLISECONDS);
            return "Five level-75 companions are joining. Speak to Guon to enter. The leader calls each wave, turns in the marks, and leads through the gates.";
        } catch(Exception e) {
            dismiss(leader);
            throw new IllegalStateException("Could not prepare the dedicated Herb Town crew",e);
        }
    }

    static boolean ownsCrewAccount(String username,KpqCrewPreparation.Role role) {
        String job=role.name().toLowerCase(Locale.ROOT);
        return username.matches("otono_herb_\\d+_"+job) || username.matches("otono_herb_"+job+"_\\d+");
    }
    private static synchronized Account findFreeAccount(User leader,KpqCrewPreparation.Role role) {
        // Reuse the earliest available dedicated character, including the original audit crew.
        // A player's similarly named character is never adopted or modified.
        for(int suffix=1;suffix<10000;suffix++) {
            String name="PPq"+role.label+suffix;
            var character=DatabaseManager.characterAccessor().getCharacterByName(name);
            if(character.isPresent()) {
                var result=DatabaseManager.accountAccessor().getAccountById(character.get().getAccountId());
                if(result.isEmpty() || !ownsCrewAccount(result.get().getUsername(),role) || leader.getConnectedServer().isConnected(result.get()))continue;
                return result.get();
            }
            String username="otono_herb_"+role.name().toLowerCase(Locale.ROOT)+"_"+suffix;
            var result=DatabaseManager.accountAccessor().getAccountByUsername(username);
            if(result.isEmpty()) {
                if(!DatabaseManager.accountAccessor().newAccount(username,UUID.randomUUID().toString()))throw new IllegalStateException("Crew account creation failed");
                result=DatabaseManager.accountAccessor().getAccountByUsername(username);
            }
            if(result.isPresent() && !leader.getConnectedServer().isConnected(result.get()))return result.get();
        }
        throw new IllegalStateException("No available dedicated crew account");
    }
    static boolean supportedCrewJob(KpqCrewPreparation.Role role, int jobId) {
        if (role == KpqCrewPreparation.Role.THIEF) {
            return jobId == Job.ROGUE.getJobId() || jobId == Job.ASSASSIN.getJobId() || jobId == Job.HERMIT.getJobId();
        }
        return jobId == role.job.getJobId() || jobId == LpqCrewPreparation.job(role).getJobId() || jobId == combatJob(role).getJobId();
    }

    static Job combatJob(KpqCrewPreparation.Role role) {
        return switch (role) {
            case SWORD -> Job.CRUSADER;
            case ARCHER -> Job.RANGER;
            case MAGE -> Job.MAGE_IL;
            case THIEF -> Job.HERMIT;
            case PIRATE -> Job.MARAUDER;
        };
    }

    private static void learnAtMost(User user, int skill, int rank) {
        var data = SkillProvider.getSkillInfoById(skill).orElseThrow();
        KpqCrewPreparation.learn(user.getCharacterData(), skill, Math.min(rank, data.getMaxLevel()));
    }

    static void equip(User user, KpqCrewPreparation.Role role) {
        if (role != KpqCrewPreparation.Role.THIEF) {
            LpqCrewPreparation.equip(user, role, LEVEL, "davyJohn_enter", 2094000);
            // Build the second-job fallback before spending points on the third-job rotation.
            if (role == KpqCrewPreparation.Role.SWORD) learnAtMost(user, Warrior.GROUND_SMASH_HERO, 20);
            if (role == KpqCrewPreparation.Role.PIRATE) learnAtMost(user, Pirate.CORKSCREW_BLOW, 20);
            if (user.getJob() == LpqCrewPreparation.job(role).getJobId()) {
                new ScriptManagerImpl(user, user.getField(), user, "davyJohn_enter", 2094000).setJob(combatJob(role));
            }
            switch (role) {
                case SWORD -> {
                    learnAtMost(user, Warrior.COMBO_ATTACK, 6);
                    learnAtMost(user, Warrior.BRANDISH, 10);
                    learnAtMost(user, Warrior.RAGE, 10);
                    learnAtMost(user, Warrior.WEAPON_BOOSTER_HERO, 6);
                }
                case ARCHER -> {
                    learnAtMost(user, Bowman.ARROW_RAIN, 8);
                    learnAtMost(user, Bowman.STRAFE_BM, 3);
                    learnAtMost(user, Bowman.BOW_BOOSTER, 6);
                }
                case MAGE -> {
                    learnAtMost(user, Magician.ICE_STRIKE, 16);
                    learnAtMost(user, Magician.MEDITATION_IL, 12);
                    learnAtMost(user, Magician.SPELL_BOOSTER_IL, 5);
                }
                case PIRATE -> {
                    learnAtMost(user, Pirate.ENERGY_CHARGE, 6);
                    learnAtMost(user, Pirate.ENERGY_BLAST, 10);
                    learnAtMost(user, Pirate.KNUCKLE_BOOSTER, 6);
                }
                default -> {}
            }
            user.updatePassiveSkillData();
            user.validateStat();
            user.setHp(user.getMaxHp());
            user.setMp(user.getMaxMp());
            return;
        }
        while (user.getLevel() < LEVEL) {
            user.getCharacterStat().levelUp(user.getBasicStat().getInt());
            KpqCrewPreparation.allocate(user.getCharacterStat(), role);
            user.validateStat();
        }
        var job = new ScriptManagerImpl(user, user.getField(), user, "davyJohn_enter", 2094000);
        if (user.getJob() == Job.ROGUE.getJobId()) job.setJob(Job.ASSASSIN);
        if (user.getJob() == Job.ASSASSIN.getJobId()) job.setJob(Job.HERMIT);
        for (int skill : new int[]{Thief.LUCKY_SEVEN, Thief.CLAW_MASTERY, Thief.CRITICAL_THROW, Thief.AVENGER}) {
            int max = SkillProvider.getSkillInfoById(skill).orElseThrow().getMaxLevel();
            KpqCrewPreparation.learn(user.getCharacterData(), skill, skill == Thief.AVENGER ? Math.min(10, max) : max);
        }
        learnAtMost(user, Thief.SHADOW_PARTNER_NL, 6);
        learnAtMost(user, Thief.HASTE_NL, 20);
        learnAtMost(user, Thief.CLAW_BOOSTER, 6);
        KpqCrewPreparation.equip(user, role, LEVEL, true, WeaponType.THROWINGGLOVE);
        CrewSupplies.provision(user, 200, 100, 2000, 0);
        CrewSupplies.provisionLearnedSkills(user, 50);
    }

    private static Bot spawn(User leader,KpqCrewPreparation.Role role) {
        Account account=findFreeAccount(leader,role);
        if(leader.getConnectedServer().isConnected(account)) throw new IllegalStateException("This dedicated crew member is already connected");
        var avatars=DatabaseManager.characterAccessor().getAvatarDataByAccountId(account.getId());
        CharacterData data;
        if(!avatars.isEmpty()) {
            if(avatars.size()!=1) throw new IllegalStateException("Unexpected characters in dedicated crew account");
            data=DatabaseManager.characterAccessor().getCharacterById(avatars.getFirst().getCharacterId()).orElseThrow();
            if(!supportedCrewJob(role, data.getCharacterStat().getJob())) throw new IllegalStateException("Unexpected job on dedicated crew member");
        } else {
            String name=null;
            for(int suffix=1;suffix<10000;suffix++) {
                String candidate="PPq"+role.label+suffix;
                if(DatabaseManager.characterAccessor().checkCharacterNameAvailable(candidate)) { name=candidate;break; }
            }
            if(name==null) throw new IllegalStateException("No available crew name");
            int id=DatabaseManager.idAccessor().nextCharacterId().orElseThrow();
            data=KpqCrewPreparation.create(account.getId(),id,name,role, LEVEL, HerbTownPQ.LOBBY);
            if(!DatabaseManager.characterAccessor().newCharacter(data)) throw new IllegalStateException("Crew character creation failed");
        }
        data.setPartyId(0);
        account.setChannelId(leader.getChannelId());
        var reference=new AtomicReference<Bot>();
        var channel=new CrewChannel(packet -> { Bot bot=reference.get(); if(bot!=null) bot.observe(packet); });
        var client=new Client(leader.getConnectedServer(),channel,true);
        client.setAccount(account);
        var user=new User(client,data);client.setUser(user);
        user.setField(leader.getField());
        var bot=new Bot(user,role,leader.getCharacterId());reference.set(bot);
        try {
            equip(user, role);
            DatabaseManager.characterAccessor().saveCharacter(data);
            leader.getConnectedServer().addClient(client);
            leader.getConnectedServer().notifyUserConnect(user);
            user.warp(leader.getField(),leader.getField().getRandomStartPoint().orElseThrow(),true,false);
            return bot;
        } catch(Exception e) {
            client.close();
            throw e;
        }
    }

    public static void dismiss(User leader) {
        Session session=crews.remove(leader.getCharacterId());
        if(session==null) return;
        if(session.tick!=null) session.tick.cancel(false);
        boolean disband=leader.getPartyId()!=0 && (leader.getPartyId()==session.partyId || (session.partyId==0 && leader.isPartyBoss())) && leader.getClient().getUser()!=null && !leader.getConnectedServer().isShutdown();
        for(Bot bot:session.bots) ServerExecutor.submit(bot.user,() -> bot.leave(disband));
        if(disband) {
            leader.getConnectedServer().submitPartyRequest(leader,PartyRequest.withdrawParty());
        }
    }

    private static boolean allowedField(User user) {
        return HerbTownPQ.isCrewField(user);
    }

    private static final class Session {
        final User leader;
        final List<Bot> bots=new ArrayList<>();
        final Instant deadline=Instant.now().plusSeconds(15);
        ScheduledFuture<?> tick;
        int partyId;
        int invited;
        HerbCrewRun run;
        Session(User leader) { this.leader=leader; }
        void inviteNext() {
            Bot bot=bots.get(invited++);
            leader.getConnectedServer().submitPartyRequest(leader,PartyRequest.invite(bot.user.getCharacterName()));
        }
        void update() {
            if(leader.getClient().getUser()!=leader || !leader.getClient().getChannel().isActive() || !allowedField(leader) ||
                    bots.stream().anyMatch(bot -> !bot.user.getClient().getChannel().isActive())) {
                dismiss(leader);return;
            }
            if(partyId==0) {
                // Wait for each native join before issuing the next invite. Concurrent first invites can create separate parties.
                if(invited<bots.size() && leader.isPartyBoss() && leader.getPartyId()!=0 &&
                        bots.subList(0,invited).stream().allMatch(bot -> bot.user.getPartyId()==leader.getPartyId())) inviteNext();
                if(leader.isPartyBoss() && bots.stream().allMatch(bot -> bot.user.getPartyId()==leader.getPartyId())) {
                    partyId=leader.getPartyId();
                    run=new HerbCrewRun(leader,bots.stream().map(bot -> new HerbCrewRun.Member(bot.user,bot.role)).toList());
                    Bot spokesman=bots.getFirst();
                    for (User member : spokesman.user.getField().getUserPool().getPartyMembers(partyId)) {
                        member.write(HerbCrewRun.crewChat(spokesman.user, "Crew's ready. Speak with Guon to board the Pirate Ship."));
                    }
                } else if(Instant.now().isAfter(deadline)) {
                    leader.write(WvsContext.scriptProgressMessage("The crew could not form its party. It has been dismissed; try assembling again."));
                    dismiss(leader);
                }
            } else if(leader.getPartyId()!=partyId || !leader.isPartyBoss()
                    || (leader.getFieldId()==HerbTownPQ.LOBBY && bots.stream().anyMatch(bot -> bot.user.getField()!=leader.getField()))) dismiss(leader);
            else if(run!=null) ServerExecutor.submit(leader,run::update);
        }
    }

    private static final class Bot {
        final User user;
        final KpqCrewPreparation.Role role;
        final int ownerId;
        boolean closing;
        Bot(User user,KpqCrewPreparation.Role role,int ownerId) { this.user=user;this.role=role;this.ownerId=ownerId; }
        void observe(OutPacket outbound) {
            var packet=new NioBufferInPacket(outbound.getData());
            if(packet.getRemaining()<3 || packet.decodeShort()!=OutHeader.PartyResult.getValue()) return;
            int result=Byte.toUnsignedInt(packet.decodeByte());
            if(result==PartyResultType.InviteParty.getValue() && !closing) {
                int inviter=packet.decodeInt();
                if(inviter==ownerId) ServerExecutor.submit(user,() -> user.getConnectedServer().submitPartyRequest(user,PartyRequest.joinParty(inviter)));
            } else if(result==PartyResultType.WithdrawParty_Done.getValue() && closing && !user.hasParty()) {
                ServerExecutor.submit(user,() -> user.getClient().close());
            }
        }
        void leave(boolean disbandRequested) {
            if(closing) return;
            closing=true;
            CrewMotion.cancel(user);
            if(user.hasParty() && !user.getConnectedServer().isShutdown()) {
                if(!disbandRequested) user.getConnectedServer().submitPartyRequest(user,PartyRequest.withdrawParty());
                ServerExecutor.schedule(user,() -> user.getClient().close(),2,TimeUnit.SECONDS);
            } else user.getClient().close();
        }
    }
}
