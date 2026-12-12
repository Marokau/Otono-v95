package kinoko.script.party;

import kinoko.bot.MagatiaCrewService;
import kinoko.packet.field.FieldEffectPacket;
import kinoko.packet.field.FieldPacket;
import kinoko.provider.ItemProvider;
import kinoko.provider.MobProvider;
import kinoko.provider.ReactorProvider;
import kinoko.provider.map.LifeType;
import kinoko.provider.reactor.ReactorEventType;
import kinoko.script.common.Script;
import kinoko.script.common.ScriptHandler;
import kinoko.script.common.ScriptManager;
import kinoko.server.ServerConfig;
import kinoko.server.field.Instance;
import kinoko.server.field.InstanceFieldStorage;
import kinoko.world.GameConstants;
import kinoko.world.field.Field;
import kinoko.world.field.drop.Drop;
import kinoko.world.field.drop.DropEnterType;
import kinoko.world.field.drop.DropOwnType;
import kinoko.world.field.mob.Mob;
import kinoko.world.field.npc.Npc;
import kinoko.world.field.reactor.Reactor;
import kinoko.world.item.ItemVariationOption;
import kinoko.world.user.User;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** Both Magatia society routes, with ordinary registration for human parties and dedicated crews. */
public final class MagatiaPQ extends ScriptHandler {
    public static final int ROMEO_LOBBY=261000011;
    public static final int JULIET_LOBBY=261000021;
    static final int TIMER=45*60;
    static final int ROMEO_LETTER=4001130;
    static final int JULIET_LETTER=4001131;
    static final int LIQUID=4001132;
    static final int CARD=4001133;
    static final int BEAKER=2618000;
    static final int LAB_SWITCH=2618005;
    static final int BEAKER_EXIT=2618006;
    static final int HOMUNCULUS=9300147;
    static final int NEO_HUROID=9300148;
    private static final String BASE="magatia_base";
    private static final String PARTY="magatia_party";
    private static final String DARK_COUNT="magatia_dark_count";
    private static final String BEAKERS_DONE="magatia_beakers_done";
    private static final List<Integer> ROOM_OFFSETS=List.of(0,1,100,200,201,202,203,300,301,302,303,304,400,401,500,600);

    static int baseForLobby(int lobby) {
        return switch(lobby) {case ROMEO_LOBBY->926100000;case JULIET_LOBBY->926110000;default->0;};
    }
    static List<Integer> maps(int base) {return ROOM_OFFSETS.stream().map(offset->base+offset).toList();}
    public static boolean eligible(int level,int hp) {return level>=71&&level<=85&&hp>0;}

    public static boolean isLobby(int map) {return baseForLobby(map)!=0;}
    public static boolean isCrewField(User user) {
        if(user.getField()==null)return false;
        int id=user.getFieldId();
        return isLobby(id)||id==926100700||id==926110700||run(user.getField(),user)!=null;
    }

    @Script("romio_start") public static void romeo(ScriptManager sm) {speak(sm,ROMEO_LOBBY);}
    @Script("juliet_start") public static void juliet(ScriptManager sm) {speak(sm,JULIET_LOBBY);}

    private static void speak(ScriptManager sm,int lobby) {
        if(sm.getFieldId()!=lobby) {
            var leader=sm.getUser();
            var active=run(sm.getField(),leader);
            if(active!=null) {
                int offset=sm.getFieldId()-base(active);
                String hint=switch(offset){
                    case 0->"Search the hidden books for the switch.";
                    case 1->"Defeat every monster in the dark tunnel.";
                    case 100->"Collect Suspicious Liquid and fill all three beakers.";
                    case 300->"Take separate research tunnels and work through the ten tiers.";
                    case 400->"Wait for all four teammates before entering the Center Lab.";
                    default->"Continue through the laboratory.";
                };
                if(sm.askMenu(hint,Map.of(0,"Keep exploring",1,"Leave the laboratory"))==1) {
                    sm.warp(base(active)+700,"sp");
                }
            }
            return;
        }
        boolean romeoSide = lobby == ROMEO_LOBBY;
        String beloved = romeoSide ? "Juliet" : "Romeo";
        String greeting = beloved + "... God, keep " + (romeoSide ? "her" : "him") + " safe!";
        var options = new java.util.LinkedHashMap<Integer, String>();
        options.put(0, "I want to participate in the party quest.");
        options.put(1, "I would like to hear more details.");
        options.put(2, PqDialogue.BOT_PQ_MENU_OPTION);
        int option = sm.askMenu("#e#b<Party Quest: Romeo and Juliet>#k#n\r\n"
                + greeting + "\r\n\r\n" + beloved + " has been kidnapped. Our societies may be rivals, "
                + "but I won't let that stand in the way. Please have your party leader speak to me.", options);
        if (sm.getFieldId() != lobby) return;
        if (option == 1) {
            sm.sayOk("Yulete was banished for combining the alchemy of the Alcadno and Zenumist societies. "
                    + "Now he has taken " + beloved + ". Bring exactly four living party members, levels 71 to 85. "
                    + "You have 45 minutes to investigate the lab and rescue " + beloved + ".");
            return;
        }
        if (option == 2) {
            showBotMenu(sm, lobby);
            return;
        }
        if (option != 0) return;
        var leader = sm.getUser();
        var members=sm.getField().getUserPool().getPartyMembers(leader.getPartyId());
        if(!leader.isPartyBoss()||leader.getPartyId()==0||members.size()!=4
                ||!sm.checkParty(4,user->eligible(user.getLevel(),user.getHp()))) {
            sm.sayOk("Ask the leader of four living level 71–85 party members to enter here.");
            return;
        }
        if(MagatiaCrewService.hasCrew(leader) && !MagatiaCrewService.prepareEntry(leader)){
            sm.sayOk("Wait for all three companions to finish joining.");return;
        }
        int base=baseForLobby(lobby);
        sm.partyWarpInstance(maps(base),"sp",base+700,TIMER,Map.of(BASE,Integer.toString(base),PARTY,Integer.toString(leader.getPartyId()),
                "magatia_books_seed",Long.toString(ThreadLocalRandom.current().nextLong())));
        var instance=run(leader.getField(),leader);
        if(instance!=null) {
            instance.requireParty(leader.getPartyId());
            instance.setRestrictedItems(List.of(ROMEO_LETTER,JULIET_LETTER,LIQUID,CARD,4001134,4001135));
            instance.setMobDefeatedHandler(mob->onMobDefeated(instance,mob));
            instance.setUpdateHandler(MagatiaBossLab::update);
        }
    }

    private static void showBotMenu(ScriptManager sm, int lobby) {
        var options = new java.util.LinkedHashMap<Integer, String>();
        options.put(0, "Assemble my BotPQ crew");
        options.put(1, "Dismiss my BotPQ crew");
        options.put(2, "Not now");
        int option = sm.askMenu(PqDialogue.BOT_PQ_MENU_TITLE, options);
        if (sm.getFieldId() != lobby || (option != 0 && option != 1)) return;
        var leader = sm.getUser();
        if (option == 1) {
            if (!MagatiaCrewService.hasCrew(leader)) {
                sm.sayOk("You do not have a Magatia crew to dismiss.");
                return;
            }
            MagatiaCrewService.dismiss(leader);
            return;
        }
        if (!eligible(leader.getLevel(), leader.getHp())) {
            sm.sayOk("To assemble a crew, you must be alive and between levels 71 and 85.");
            return;
        }
        sm.sayOk(MagatiaCrewService.assemble(leader));
    }

    static Instance run(Field field,User user) {
        if(field==null || user==null||user.getField()!=field||user.getPartyId()==0
                ||!(field.getFieldStorage() instanceof InstanceFieldStorage storage)) return null;
        var instance=storage.getInstance();
        int base=base(instance);
        return (base==926100000||base==926110000) && field.getFieldId()>=base&&field.getFieldId()<base+700
                && instance.getVariable(PARTY).orElse("").equals(Integer.toString(user.getPartyId()))
                && Instant.now().isBefore(instance.getExpireTime()) ? instance:null;
    }
    static int base(Instance instance) {return Integer.parseInt(instance.getVariable(BASE).orElse("0"));}

    @Script("rnj_look") public static void romeoBook(ScriptManager sm) {searchBook(sm);}
    @Script("jnr_look") public static void julietBook(ScriptManager sm) {searchBook(sm);}

    record BookRoles(int switchId,int letterId) {}
    static BookRoles bookRoles(List<Npc> sorted,long seed) {
        var rng=new java.util.Random(seed);
        int a=rng.nextInt(sorted.size()),b=rng.nextInt(sorted.size()-1);
        if(b>=a)b++;
        return new BookRoles(sorted.get(a).getId(),sorted.get(b).getId());
    }

    /** Let companions skip previously inspected objects, not inspect either hidden book role. */
    public static boolean bookSearched(Instance instance,int objectId) {
        return instance.getVariable("magatia_book_"+objectId).isPresent();
    }

    static void searchBook(ScriptManager sm) {
        var field=sm.getField();
        var user=sm.getUser();
        var instance=run(field,user);
        if(instance==null||!(sm.getSource() instanceof Npc book)
                ||book.getTemplateId()!=(base(instance)==926100000?2112007:2112013)
                ||Math.abs(user.getX()-book.getX())>72||Math.abs(user.getY()-book.getY())>80) return;
        if(field.getFieldId()==base(instance)+MagatiaPuzzles.OFFICE) {
            MagatiaPuzzles.officeBook(sm,instance,book);return;
        }
        if(field.getFieldId()!=base(instance))return;
        var books=new ArrayList<Npc>();
        field.getNpcPool().forEach(n->{if(n.getTemplateId()==book.getTemplateId())books.add(n);});
        if(books.size()<2)return;
        books.sort(Comparator.comparingInt(Npc::getX).thenComparingInt(Npc::getY).thenComparingInt(Npc::getId));
        var roles=bookRoles(books,Long.parseLong(instance.getVariable("magatia_books_seed").orElse("0")));
        String flag="magatia_book_"+book.getId();
        if(instance.getVariable(flag).isPresent()){sm.sayOk("This book has already been searched.");return;}
        if(book.getId()==roles.letterId()) {
            int letter=base(instance)==926100000?JULIET_LETTER:ROMEO_LETTER;
            if(!sm.addItem(letter,1)){sm.sayOk("Make room to take the letter.");return;}
            instance.setVariable(flag,"1");
            instance.setVariable("magatia_letter_found","1");
            sm.sayOk("You found a letter between the pages.");
            return;
        }
        if(book.getId()==roles.switchId()) {
            if(!sm.askYesNo("You found the lab switch. Press it?"))return;
            if(run(field,user)!=instance||instance.getVariable(flag).isPresent())return;
            var door=field.getReactorPool().getByTemplateId(LAB_SWITCH).orElseThrow();
            door.setState(1);
            field.getReactorPool().hitReactor(user,door,0);
            instance.setVariable(flag,"1");
            field.broadcastPacket(FieldEffectPacket.screen("quest/party/clear"));
            field.broadcastPacket(FieldEffectPacket.sound("Party1/Clear"));
            for(var member:field.getUserPool().getPartyMembers(user.getPartyId())) {
                member.write(kinoko.packet.world.WvsContext.scriptProgressMessage(
                        "The hidden switch is on. The party leader can use the Dark Tunnel entrance."));
            }
            return;
        }
        instance.setVariable(flag,"1");
        if(Math.floorMod(book.getId(),7)==0)sm.addExp(ServerConfig.applyPqExpRate(500));
        sm.sayOk("No switch in this book.");
    }

    /** In the Book Room only, hand off the actual restricted letter to the party leader. */
    public static boolean dropCrewLetter(User bot, User leader) {
        if (!bot.isAutomated() || leader.isAutomated() || !leader.isPartyBoss()) return false;
        var field = leader.getField();
        var instance = run(field, leader);
        if (instance == null || field.getFieldId() != base(instance)
                || run(field, bot) != instance
                || Math.abs(bot.getX() - leader.getX()) > 22 || Math.abs(bot.getY() - leader.getY()) > 22
                || instance.getVariable("magatia_letter_found").isEmpty()) return false;
        int id = base(instance) == 926100000 ? JULIET_LETTER : ROMEO_LETTER;
        synchronized (instance) {
            if (instance.getVariable("magatia_crew_letter_dropped").isPresent()) return false;
            var inv = bot.getInventoryManager();
            for (var entry : inv.getEtcInventory().getItems().entrySet()) {
                var item = entry.getValue();
                if (item.getItemId() != id || item.getQuantity() != 1) continue;
                var removed = inv.removeItem(entry.getKey(), item);
                if (removed.isEmpty()) return false;
                var drop = Drop.item(DropOwnType.USEROWN, bot, item, leader.getCharacterId());
                field.getDropPool().addDrop(drop, DropEnterType.CREATE, bot.getX(), bot.getY(), 0);
                instance.setVariable("magatia_crew_letter_dropped", "1");
                bot.write(kinoko.packet.world.WvsContext.inventoryOperation(removed.get(), true));
                return field.getDropPool().getById(drop.getId()).isPresent();
            }
            return false;
        }
    }

    @Script("rnj1_pt00") public static void romeoDark(ScriptManager sm){enterDark(sm);}
    @Script("jnr1_pt00") public static void julietDark(ScriptManager sm){enterDark(sm);}
    private static void enterDark(ScriptManager sm) {
        var user=sm.getUser();
        var field=sm.getField();
        var instance=run(field,user);
        if(instance==null||field.getFieldId()!=base(instance))return;
        if(!user.isPartyBoss()||!field.getReactorPool().getByTemplateId(LAB_SWITCH).map(Reactor::isLastState).orElse(false)) {
            sm.message("Find the switch, then have the leader use the entrance.");return;
        }
        var dark=instance.getFieldStorage().getFieldById(base(instance)+1).orElseThrow();
        if(!initializeDark(instance,dark)) {sm.message("The dark tunnel could not be loaded.");return;}
        sm.partyWarp(dark.getFieldId(),"sp");
    }

    static boolean initializeDark(Instance instance,Field dark) {
        if(instance.getVariable(DARK_COUNT).isPresent())return true;
        var specs=dark.getMapInfo().getLifeInfos().stream().filter(l->l.getLifeType()==LifeType.MOB
                &&(l.getTemplateId()==9300145||l.getTemplateId()==9300146)).toList();
        if(specs.isEmpty()||specs.stream().anyMatch(l->MobProvider.getMobTemplate(l.getTemplateId()).isEmpty()))return false;
        dark.setMobSpawn(false);
        for(var spec:specs) {
            var mob=new Mob(MobProvider.getMobTemplate(spec.getTemplateId()).orElseThrow(),null,
                    spec.getX(),spec.getY(),spec.getFh());
            dark.getMobPool().addMob(mob);
            instance.setVariable("magatia_dark_"+mob.getId(),"1");
        }
        instance.setVariable(DARK_COUNT,Integer.toString(specs.size()));
        return true;
    }
    static boolean darkClear(Instance instance) {return instance.getVariable(DARK_COUNT).orElse("-1").equals("0");}

    static void onMobDefeated(Instance instance,Mob mob) {
        var field=mob.getField();
        if(mob.getHp()>0)return;
        if(field.getFieldId()==base(instance)+1) {
            String key="magatia_dark_"+mob.getId();
            if(!instance.getVariable(key).orElse("").equals("1"))return;
            instance.setVariable(key,"0");
            int remaining=Integer.parseInt(instance.getVariable(DARK_COUNT).orElseThrow())-1;
            instance.setVariable(DARK_COUNT,Integer.toString(remaining));
            if(remaining==0){
                field.broadcastPacket(FieldEffectPacket.screen("quest/party/clear"));
                field.broadcastPacket(FieldEffectPacket.sound("Party1/Clear"));
                for(var member:field.getUserPool().getPartyMembers(
                        Integer.parseInt(instance.getVariable(PARTY).orElse("0")))){
                    member.write(kinoko.packet.world.MessagePacket.system(
                            "Dark Tunnel cleared. The party leader can use the exit."));
                }
            }
            return;
        }
        if(field.getFieldId()==base(instance)+MagatiaPuzzles.OFFICE){
            MagatiaPuzzles.defeated(instance,mob);return;
        }
        if(field.getFieldId()==base(instance)+MagatiaBossLab.BOSS){
            MagatiaBossLab.defeated(instance,mob);return;
        }
        boolean liquid=field.getFieldId()==base(instance)+100&&mob.getTemplateId()==HOMUNCULUS;
        boolean card=field.getFieldId()==base(instance)+200&&mob.getTemplateId()==NEO_HUROID;
        if(!liquid&&!card)return;
        var owner=field.getUserPool().getById(mob.getFinishingAttackerId()).orElse(null);
        if(owner==null||run(field,owner)!=instance)return;
        // The installed global tables omit these PQ-only drops. Restrict replacements to their own instance/room.
        if(ThreadLocalRandom.current().nextInt(100)>=(liquid?75:55))return;
        dropForParty(field,mob,owner,liquid?LIQUID:CARD);
    }

    static void dropForParty(Field field,kinoko.world.field.FieldObject source,User owner,int itemId) {
        var item=ItemProvider.getItemInfo(itemId).orElseThrow().createItem(owner.getNextItemSn(),1,ItemVariationOption.NORMAL);
        field.getDropPool().addDrop(Drop.item(DropOwnType.PARTYOWN,source,item,owner.getPartyId()),
                DropEnterType.CREATE,source.getX(),source.getY()-GameConstants.DROP_HEIGHT,0);
    }

    @Script("rnj1_out") public static void romeoToBeakers(ScriptManager sm){enterBeakers(sm);}
    @Script("jnr1_out") public static void julietToBeakers(ScriptManager sm){enterBeakers(sm);}
    private static void enterBeakers(ScriptManager sm) {
        var instance=run(sm.getField(),sm.getUser());
        if(instance==null||sm.getFieldId()!=base(instance)+1)return;
        if(!sm.getUser().isPartyBoss()||!darkClear(instance)) {
            sm.message("Defeat the remaining monsters before the leader uses the exit.");return;
        }
        sm.partyWarp(base(instance)+100,"sp");
    }

    /** The WZ's individual timeout states leak one dose. Do not change timeout behavior in other quests. */
    public static boolean leakBeaker(Field field,Reactor reactor) {
        if(!isBeakerField(field)||reactor.getTemplateId()!=BEAKER)return false;
        var event=ReactorProvider.getReactorTemplate(BEAKER).map(t->t.getStates().get(reactor.getState()))
                .stream().flatMap(state->state.getEvents().stream()).filter(e->e.getType()==ReactorEventType.TIME_OUT)
                .findFirst().orElse(null);
        if(event!=null)reactor.setState(event.getNextState());
        return true;
    }

    public static boolean blocksBeakerDeposit(Reactor reactor,Drop drop) {
        return reactor.getTemplateId()==BEAKER && isBeakerField(reactor.getField())
                && drop.getItem()!=null && (reactor.isLastState() || drop.getItem().getItemId()==LIQUID && drop.getItem().getQuantity()!=1);
    }

    public static boolean isBeakerField(Field field) {
        if(!(field.getFieldStorage() instanceof InstanceFieldStorage storage))return false;
        var instance=storage.getInstance();
        return (base(instance)==926100000||base(instance)==926110000)&&field.getFieldId()==base(instance)+100;
    }

    public static void onBeakerChange(Field field,Reactor reactor) {
        if(!isBeakerField(field)||reactor.getTemplateId()!=BEAKER)return;
        var instance=((InstanceFieldStorage)field.getFieldStorage()).getInstance();
        var filled=new ArrayList<Reactor>();
        field.getReactorPool().forEach(r->{if(r.getTemplateId()==BEAKER&&r.isLastState())filled.add(r);});
        if(filled.size()!=3||instance.getVariable(BEAKERS_DONE).isPresent())return;
        var door=field.getReactorPool().getByTemplateId(BEAKER_EXIT).orElseThrow();
        door.setState(3);
        field.broadcastPacket(FieldPacket.reactorChangeState(door,0,0,0));
        instance.setVariable(BEAKERS_DONE,"1");
        field.broadcastPacket(FieldEffectPacket.screen("quest/party/clear"));
    }

    @Script("rnj2_out") public static void romeoSpecialLab(ScriptManager sm){enterSpecialLab(sm);}
    @Script("jnr2_out") public static void julietSpecialLab(ScriptManager sm){enterSpecialLab(sm);}
    private static void enterSpecialLab(ScriptManager sm) {
        var instance=run(sm.getField(),sm.getUser());
        if(instance==null||sm.getFieldId()!=base(instance)+100)return;
        if(!sm.getUser().isPartyBoss()||instance.getVariable(BEAKERS_DONE).isEmpty()) {
            sm.message("Fill all three beakers before the leader uses the door.");return;
        }
        sm.addExpAll(ServerConfig.applyPqExpRate(20_000));
        sm.partyWarp(base(instance)+200,"sp");
    }

    @Script("romio") public static void romeoLab(ScriptManager sm){labPreview(sm);}
    @Script("juliet") public static void julietLab(ScriptManager sm){labPreview(sm);}
    private static void labPreview(ScriptManager sm) {
        var active=run(sm.getField(),sm.getUser());
        if(active==null||sm.getFieldId()!=base(active)+200)return;
        MagatiaSpecialLab.talk(sm,active);
    }

    @Script("StageMsg_romio") public static void romeoStageMessage(ScriptManager sm) {stageMessage(sm);}
    @Script("StageMsg_juliet") public static void julietStageMessage(ScriptManager sm) {stageMessage(sm);}
    private static void stageMessage(ScriptManager sm) {
        var field = sm.getField();
        var instance = run(field, sm.getUser());
        if (instance != null) showStageBanner(instance, field);
    }

    // Banner IDs are the native Romeo and Juliet pairing used by older server scripts.
    static int stageBannerPortrait(int routeBase) {
        return switch (routeBase) {
            case 926100000 -> 5120021;
            case 926110000 -> 5120022;
            default -> 0;
        };
    }

    static String stageBannerText(int routeBase, int fieldId) {
        if (stageBannerPortrait(routeBase) == 0) return null;
        return switch (fieldId - routeBase) {
            case 0 -> "Search the books and find the hidden switch to open the next room.";
            case 1 -> "Defeat all the monsters in the dark tunnel to open the way.";
            case 100 -> "Collect Suspicious Liquid. Each of the three beakers needs seven doses.";
            case 200 -> "Use Card Keys to open the research rooms. Bring back both Experiment Files.";
            case 203 -> "Find Yulete, defeat the monsters, and search for the exit switch.";
            case 300 -> "Split up. Each party member must take a different research tunnel.";
            case 301, 302, 303, 304 -> "Find the correct portal on each tier and regroup at the top.";
            case 400 -> "Wait for all four party members before entering the Center Lab.";
            case 401 -> "Have your leader speak to Yulete. Defeat Frankenroid and protect "
                    + (routeBase == 926100000 ? "Juliet!" : "Romeo!");
            default -> null;
        };
    }

    static void showStageBanner(Instance instance, Field field) {
        int routeBase = base(instance);
        String text = stageBannerText(routeBase, field.getFieldId());
        if (text == null) return;
        String key = "magatia_banner_" + field.getFieldId();
        synchronized (instance) {
            if (instance.getVariable(key).isPresent()) return;
            instance.setVariable(key, "1");
        }
        field.blowWeather(stageBannerPortrait(routeBase), text, 15);
    }

    // These destination maps have no StageMsg hook in the v95 map data.
    static void showStageBannerAfterWarp(Instance instance, int destination) {
        instance.getFieldStorage().getFieldById(destination)
                .ifPresent(field -> showStageBanner(instance, field));
    }

    @Script("rnj_exit") public static void exitLab(ScriptManager sm) {
        if(sm.getFieldId()==926100700)sm.warp(ROMEO_LOBBY,"sp");
        if(sm.getFieldId()==926110700)sm.warp(JULIET_LOBBY,"sp");
    }
    // Local opt-in only: requires the paired Field.img sound assets, not a gameplay change.
    private static final boolean CREW_CAST_AUDIO_TEST =
            (Boolean.getBoolean("otono.magatia.castAudio") || kinoko.server.Settings.get("MAGATIA_CAST_AUDIO",false))
            && hasCrewCastSounds(java.nio.file.Path.of(ServerConfig.WZ_DIRECTORY, "Sound.wz"));
    static boolean hasCrewCastSounds(java.nio.file.Path path) {
        if(!java.nio.file.Files.isRegularFile(path))return false;
        try(var archive=kinoko.provider.wz.WzPackage.from(path)){
            return archive.getItem("Field.img/OtonoMPRay") instanceof kinoko.provider.wz.serialize.WzSound
                && archive.getItem("Field.img/OtonoMPAvenger") instanceof kinoko.provider.wz.serialize.WzSound;
        }catch(java.io.IOException | RuntimeException | kinoko.provider.wz.WzReaderError ignored){return false;}
    }
    static boolean crewCastAudioEnabled() {return CREW_CAST_AUDIO_TEST;}
    static String crewCastSoundKey(int skillId) {
        return switch (skillId) {
            case kinoko.world.job.explorer.Magician.SHINING_RAY -> "OtonoMPRay";
            case kinoko.world.job.explorer.Thief.AVENGER -> "OtonoMPAvenger";
            default -> null;
        };
    }

    public static void playCrewCastSound(User bot, int skillId) {
        if (!CREW_CAST_AUDIO_TEST || !bot.isAutomated()) return;
        var cue = crewCastSoundKey(skillId);
        if (cue == null) return;
        var field = bot.getField();
        if (run(field, bot) == null) return;
        for (var leader : field.getUserPool().getPartyMembers(bot.getPartyId())) {
            if (!leader.isPartyBoss() || leader.isAutomated() || leader.getHp() <= 0) continue;
            if (Math.abs(leader.getX() - bot.getX()) <= 650
                    && Math.abs(leader.getY() - bot.getY()) <= 460) {
                leader.write(FieldEffectPacket.sound(cue));
            }
        }
    }

    // The ordinary society-to-town exits are owned by UnityPortal so the Mirror return is preserved.
}
