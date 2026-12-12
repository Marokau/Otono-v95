package kinoko.bot;

import kinoko.database.DatabaseManager;
import kinoko.packet.world.WvsContext;
import kinoko.script.party.LudibriumPQ;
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
public final class TowerCrewService {
    private final Map<Integer,Session> crews=new ConcurrentHashMap<>();
    public static final TowerCrewService LUDI = new TowerCrewService(false);
    public static final TowerCrewService ORBIS = new TowerCrewService(true);
    public static final TowerCrewService ZAKUM = new TowerCrewService(false,true);
    private final boolean orbis,zakum;
    private final String prefix, key, title, contact;
    private final int lobby, exit, level;
    private TowerCrewService(boolean orbis) {this(orbis,false);}
    private TowerCrewService(boolean orbis,boolean zakum) {
        this.orbis=orbis;this.zakum=zakum;
        prefix=zakum?"Zk":orbis?"OPq":"LPq"; key=zakum?"zakum":orbis?"opq":"lpq"; title=zakum?"Zakum":orbis?"OPQ":"LPQ";
        contact=zakum?"Adobis":orbis?"Wonky":"the Red Sign";
        lobby=zakum?kinoko.script.party.ZakumBattle.LOBBY:orbis?kinoko.script.party.OrbisPQ.LOBBY:LudibriumPQ.LOBBY;
        exit=zakum?lobby:orbis?kinoko.script.party.OrbisPQ.EXIT:LudibriumPQ.EXIT;
        level=zakum?ZakumCrewPreparation.LEVEL:orbis?kinoko.script.party.OrbisPQ.MIN_LEVEL:LpqCrewPreparation.LEVEL;
    }
    record RaidSlot(KpqCrewPreparation.Role role, boolean dk) {}
    static final int FIRST_PARTY_BOTS=5;
    static List<RaidSlot> zakumRoster() {
        var sword=KpqCrewPreparation.Role.SWORD;
        var dk=new RaidSlot(sword,true);
        var hero=new RaidSlot(sword,false);
        var bishop=new RaidSlot(KpqCrewPreparation.Role.MAGE,false);
        var bow=new RaidSlot(KpqCrewPreparation.Role.ARCHER,false);
        var nl=new RaidSlot(KpqCrewPreparation.Role.THIEF,false);
        return List.of(dk,bishop,bow,nl,hero,bishop,dk,bow,nl,nl,hero);
    }
    interface Run { void update(); String status(); }
    private void equip(User user,KpqCrewPreparation.Role role,boolean dk) {
        if(zakum)ZakumCrewPreparation.equip(user,role,dk?kinoko.world.job.Job.DARK_KNIGHT:ZakumCrewPreparation.job(role));
        else if(orbis)OpqCrewPreparation.equip(user,role);
        else LpqCrewPreparation.equip(user,role);
    }

    public boolean hasCrew(User leader) { return crews.containsKey(leader.getCharacterId()); }
    public void prepareEntry(User leader) {
        Session session=crews.get(leader.getCharacterId());if(session==null)return;
        if(zakum && (session.run==null || !session.raidReady())) throw new IllegalStateException("Both raid parties must be assembled");
        for(int index=0;index<session.bots.size();index++) {
            Bot bot=session.bots.get(index);
            int party=zakum && index>=FIRST_PARTY_BOTS?session.second().getPartyId():leader.getPartyId();
            if(bot.user.getField()!=leader.getField() || bot.user.getFieldId()!=lobby || bot.user.getPartyId()!=party)throw new IllegalStateException("Crew is not assembled in the lobby");
            if(zakum){
                ZakumCrewPreparation.restock(bot.user);
                bot.user.setHp(bot.user.getMaxHp());bot.user.setMp(bot.user.getMaxMp());
            }
            else equip(bot.user,bot.role,false);
        }
    }    public String status(User leader) { Session session=crews.get(leader.getCharacterId());return session==null?"No crew":session.run==null?"Assembling":session.run.status(); }
    public String clawAudit(User leader) {
        Session session=crews.get(leader.getCharacterId());
        return session!=null && session.run instanceof ZakumRun run?run.clawStatus():"No active Zakum crew.";
    }
    public List<User> members(User leader) {
        Session session=crews.get(leader.getCharacterId());
        return session==null?List.of():session.bots.stream().map(bot -> bot.user).toList();
    }

    public String assemble(User leader) {
        if(leader.isAutomated() || leader.getFieldId()!=lobby || leader.getHp()<=0) return "Please assemble your crew in the "+title+" lobby while alive.";
        if(hasCrew(leader)) return "Your crew is already assembled. Reuse these members rather than creating another batch.";
        if(leader.hasParty()) return "Please leave your current party before assembling a dedicated crew. Existing parties are left alone.";
        Session session=new Session(leader);
        if(crews.putIfAbsent(leader.getCharacterId(),session)!=null) return "Your crew is already being assembled.";
        try {
            if(zakum){
                for(var slot:zakumRoster()) session.bots.add(spawn(leader,slot.role(),slot.dk()));
            } else {
                var roles=orbis?List.of(KpqCrewPreparation.Role.SWORD,KpqCrewPreparation.Role.MAGE,KpqCrewPreparation.Role.ARCHER,KpqCrewPreparation.Role.THIEF,KpqCrewPreparation.Role.PIRATE):List.of(KpqCrewPreparation.Role.SWORD,KpqCrewPreparation.Role.MAGE,KpqCrewPreparation.Role.ARCHER);
                for(var role:roles) session.bots.add(spawn(leader,role,false));
            }
            session.inviteNext();
            session.tick=ServerExecutor.scheduleAtFixedRate(leader.getField(),session::update,250,zakum?ZakumRun.TICK_MS:500,TimeUnit.MILLISECONDS);
            if(zakum)return "Assembling two parties of six, including you. Wait for both parties to be ready, then speak with Adobis.";
            return "I am assembling your "+session.bots.size()+" level-"+level+" party members. You will be party leader. They will wait here with you. " +
                    "Speak with "+contact+" to enter. We will explain each stage and wait for your checks.";
        } catch(Exception e) {
            dismiss(leader);
            throw new IllegalStateException("Could not prepare the dedicated "+title+" crew",e);
        }
    }

    boolean ownsCrewAccount(String username,KpqCrewPreparation.Role role) {
        String job=role.name().toLowerCase(Locale.ROOT);
        return username.matches("otono_"+key+"_\\d+_"+job) || username.matches("otono_"+key+"_"+job+"_\\d+");
    }
    private synchronized Account findFreeAccount(User leader,KpqCrewPreparation.Role role,boolean dk) {
        String label=dk?"Knight":role.label;
        String job=dk?"knight":role.name().toLowerCase(Locale.ROOT);
        // Reuse the earliest available dedicated character, including the original audit crew.
        // A player's similarly named character is never adopted or modified.
        for(int suffix=1;suffix<10000;suffix++) {
            String name=prefix+label+suffix;
            var character=DatabaseManager.characterAccessor().getCharacterByName(name);
            if(character.isPresent()) {
                var result=DatabaseManager.accountAccessor().getAccountById(character.get().getAccountId());
                if(result.isEmpty() || !(dk?result.get().getUsername().equals("otono_zakum_knight_"+suffix):ownsCrewAccount(result.get().getUsername(),role)) || leader.getConnectedServer().isConnected(result.get()))continue;
                return result.get();
            }
            String username="otono_"+key+"_"+job+"_"+suffix;
            var result=DatabaseManager.accountAccessor().getAccountByUsername(username);
            if(result.isEmpty()) {
                if(!DatabaseManager.accountAccessor().newAccount(username,UUID.randomUUID().toString()))throw new IllegalStateException("Crew account creation failed");
                result=DatabaseManager.accountAccessor().getAccountByUsername(username);
            }
            if(result.isPresent() && !leader.getConnectedServer().isConnected(result.get()))return result.get();
        }
        throw new IllegalStateException("No available dedicated crew account");
    }
    private Bot spawn(User leader,KpqCrewPreparation.Role role,boolean dk) {
        Account account=findFreeAccount(leader,role,dk);
        if(leader.getConnectedServer().isConnected(account)) throw new IllegalStateException("This dedicated crew member is already connected");
        var avatars=DatabaseManager.characterAccessor().getAvatarDataByAccountId(account.getId());
        CharacterData data;
        if(!avatars.isEmpty()) {
            if(avatars.size()!=1) throw new IllegalStateException("Unexpected characters in dedicated crew account");
            data=DatabaseManager.characterAccessor().getCharacterById(avatars.getFirst().getCharacterId()).orElseThrow();
            if(data.getCharacterStat().getJob()!=LpqCrewPreparation.job(role).getJobId() && data.getCharacterStat().getJob()!=role.job.getJobId() && (!zakum || data.getCharacterStat().getJob()!=(dk?kinoko.world.job.Job.DARK_KNIGHT:ZakumCrewPreparation.job(role)).getJobId())) throw new IllegalStateException("Unexpected job on dedicated crew member");
        } else {
            String name=null;
            for(int suffix=1;suffix<10000;suffix++) {
                String candidate=prefix+(dk?"Knight":role.label)+suffix;
                if(DatabaseManager.characterAccessor().checkCharacterNameAvailable(candidate)) { name=candidate;break; }
            }
            if(name==null) throw new IllegalStateException("No available crew name");
            int id=DatabaseManager.idAccessor().nextCharacterId().orElseThrow();
            data=KpqCrewPreparation.create(account.getId(),id,name,role,30,lobby);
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
            equip(user,role,dk);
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

    public void dismiss(User leader) {
        Session session=crews.remove(leader.getCharacterId());
        if(session==null) return;
        if(session.tick!=null) session.tick.cancel(false);
        boolean disband=leader.getPartyId()!=0 && (leader.getPartyId()==session.partyId || (session.partyId==0 && leader.isPartyBoss())) && leader.getClient().getUser()!=null && !leader.getConnectedServer().isShutdown();
        int ownerParty=leader.getPartyId();
        for(Bot bot:session.bots) ServerExecutor.submit(bot.user,() -> bot.leave(disband && bot.user.getPartyId()==ownerParty));
        if(disband) {
            leader.getConnectedServer().submitPartyRequest(leader,PartyRequest.withdrawParty());
        }
    }

    private boolean allowedField(User user) {
        if(user.getFieldId()==lobby || user.getFieldId()==exit)return true;
        return user.getField().getFieldStorage() instanceof kinoko.server.field.InstanceFieldStorage storage && storage.getInstance().getVariable(key).orElse("").equals("1");
    }
    private final class Session {
        final User leader;
        final List<Bot> bots=new ArrayList<>();
        final Instant deadline=Instant.now().plusSeconds(zakum?45:15);
        ScheduledFuture<?> tick;
        int partyId;
        int invited;
        Run run;
        Session(User leader) { this.leader=leader; }
        User second(){return bots.get(FIRST_PARTY_BOTS).user;}
        boolean joined(int from,int end,User boss){
            return boss.getPartyId()!=0 && boss.isPartyBoss() &&
                    bots.subList(from,end).stream().allMatch(bot->bot.user.getPartyId()==boss.getPartyId());
        }
        boolean raidReady(){
            return bots.size()==11 && joined(0,FIRST_PARTY_BOTS,leader) &&
                    joined(FIRST_PARTY_BOTS,bots.size(),second()) && leader.getPartyId()!=second().getPartyId();
        }
        boolean readyToInvite(){
            return zakum && invited>FIRST_PARTY_BOTS?joined(FIRST_PARTY_BOTS,invited,second()):joined(0,invited,leader);
        }
        void inviteNext() {
            int index=invited++;
            Bot bot=bots.get(index);
            if(zakum && index==FIRST_PARTY_BOTS){
                bot.user.getConnectedServer().submitPartyRequest(bot.user,PartyRequest.createNewParty());
                return;
            }
            User boss=zakum && index>FIRST_PARTY_BOTS?second():leader;
            bot.inviterId=boss.getCharacterId();
            boss.getConnectedServer().submitPartyRequest(boss,PartyRequest.invite(bot.user.getCharacterName()));
        }
        void update() {
            if(leader.getClient().getUser()!=leader || !leader.getClient().getChannel().isActive() || !allowedField(leader) ||
                    bots.stream().anyMatch(bot -> !bot.user.getClient().getChannel().isActive())) {
                dismiss(leader);return;
            }
            if(partyId==0) {
                // Wait for each native join before issuing the next invite. Concurrent first invites can create separate parties.
                if(invited<bots.size() && readyToInvite()) inviteNext();
                if(zakum?raidReady():joined(0,bots.size(),leader)) {
                    partyId=leader.getPartyId();
                    var members=bots.stream().map(bot -> new LpqRun.Member(bot.user,bot.role)).toList();
                    run=zakum?new ZakumRun(leader,members):orbis?new OpqRun(leader,members):new LpqRun(leader,members);
                    CrewActions.progress(leader, zakum ? "Both Zakum parties are assembled. You lead the raid." : "Your " + title + " crew is assembled. You are party leader.");
                    if(orbis)return;
                    Bot spokesman=bots.getFirst();
                    CrewActions.sayToParty(spokesman.user, "We're ready. Speak with "+contact+" when you'd like to enter "+title+".");
                } else if(Instant.now().isAfter(deadline)) {
                    CrewActions.progressNotice(leader, "The crew could not form its party. It has been dismissed; try assembling again.");
                    dismiss(leader);
                }
            } else if(leader.getPartyId()!=partyId || !leader.isPartyBoss()) dismiss(leader);
            else if(run!=null) ServerExecutor.submit(leader,run::update);
        }
    }

    private static final class Bot {
        final User user;
        final KpqCrewPreparation.Role role;
        volatile int inviterId;
        boolean closing;
        Bot(User user,KpqCrewPreparation.Role role,int ownerId) { this.user=user;this.role=role;this.inviterId=ownerId; }
        void observe(OutPacket outbound) {
            CrewActions.answer(user,outbound,0);
            var packet=new NioBufferInPacket(outbound.getData());
            if(packet.getRemaining()<3 || packet.decodeShort()!=OutHeader.PartyResult.getValue()) return;
            int result=Byte.toUnsignedInt(packet.decodeByte());
            if(result==PartyResultType.InviteParty.getValue() && !closing) {
                int inviter=packet.decodeInt();
                if(inviter==inviterId) ServerExecutor.submit(user,() -> user.getConnectedServer().submitPartyRequest(user,PartyRequest.joinParty(inviter)));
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
