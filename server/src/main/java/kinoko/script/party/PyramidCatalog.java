package kinoko.script.party;

import java.util.List;
import java.util.OptionalInt;
import java.util.stream.IntStream;

/** Verified installed Nett's Pyramid map groups and period entry ranges. Not a registered script. */
final class PyramidCatalog {
    static final int SAHEL_3=260020500, LOBBY=926010000, DUARTE=2103013;
    static final int RESULT=926010001, SHADES_LOBBY=926020001, BONUS=926010010, STAGE_COUNT=5;
    static final int PHARAOH_YETI=9700021;
    static final int MOB_CAPACITY=70, RESPAWN_SECONDS=3;
    record Gauge(int capacity,int decrease,int hitAdd,int coolAdd,int missSub) {}
    private static final List<Gauge> SOLO_GAUGES=List.of(
            new Gauge(100,1,1,5,4), new Gauge(100,2,1,6,5),
            new Gauge(100,2,1,7,6), new Gauge(100,3,1,8,7));
    private static final List<Gauge> PARTY_GAUGES=List.of(
            new Gauge(200,3,1,5,10), new Gauge(200,3,1,5,12),
            new Gauge(200,5,1,8,14), new Gauge(200,8,1,7,15));
    static final int MAX_GROUP=4;
    static final int BONUS_SECONDS=60;
    static final int TREASURE_CHEST=2022613, JEWEL_CHEST=2022618;
    static final int BONUS_YETI=9700019, HELL_BONUS_YETI=9700029;
    enum Mode{
        EASY(40,60), NORMAL(46,60), HARD(51,60), HELL(61,200);
        final int minimum,maximum;
        Mode(int minimum,int maximum){this.minimum=minimum;this.maximum=maximum;}
        boolean accepts(int level){return level>=minimum&&level<=maximum;}
    }
    /** Larger pool and faster drain identify the group variant; see the WZ catalog fixtures. */
    enum Family {
        SOLO(926010000), PARTY(926020000);
        final int base;
        Family(int base){this.base=base;}
    }
    private PyramidCatalog(){}
    static List<Integer> stages(Family family,Mode mode){
        return IntStream.rangeClosed(1,STAGE_COUNT).mapToObj(stage->family.base+mode.ordinal()*1000+stage*100).toList();
    }
    static Gauge gauge(Family family,Mode mode){
        return (family==Family.SOLO?SOLO_GAUGES:PARTY_GAUGES).get(mode.ordinal());
    }
    static int resultMap(Mode mode){return RESULT+mode.ordinal();}
    static int bonusLobby(Mode mode){return SHADES_LOBBY+mode.ordinal();}
    static int bonusArena(Mode mode){return BONUS+10*mode.ordinal();}
    static int bonusGem(Mode mode){return 4001322+mode.ordinal();}
    static int bonusChest(Mode mode){return mode==Mode.HELL?JEWEL_CHEST:TREASURE_CHEST;}
    static int bonusYeti(Mode mode){return mode==Mode.HELL?HELL_BONUS_YETI:BONUS_YETI;}
    static int bonusCount(Mode mode){return switch(mode){case EASY -> 30;case NORMAL -> 40;default -> 50;};}
    static boolean isResultMap(int id){return id>=RESULT&&id<RESULT+Mode.values().length;}
    static boolean accepts(Mode mode,List<Integer> levels){
        return !levels.isEmpty()&&levels.size()<=MAX_GROUP&&levels.stream().allMatch(mode::accepts);
    }
    static OptionalInt stageSeconds(int stage){
        return switch(stage) {
            case 1 -> OptionalInt.of(120);
            case 2,3,4 -> OptionalInt.of(180);
            default -> OptionalInt.empty();
        };
    }
}
