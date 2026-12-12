package kinoko.script.party;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** The installed v95 Dojo route. This manifest does not register gameplay or advertise an unfinished entry. */
final class DojoCatalog {
    static final int ENTRANCE=925020000,HALL=925020001,EXIT=925020002,ROOF=925020003;
    static final int SOLO_START=925020100,PARTY_START=925030100,SO_GONG=2091005;
    static final int DAILY_POINTS_CAP=1500;
    static final int MAX_PARTY_LEVEL_GAP=30;
    static final int MIN_PARTY=3,MAX_PARTY=6;
    private static final int FIRST_BOSS=9300184;
    private static final int[] SECOND_LIMITS={300,360,420,480,540,600,900};
    static final List<Floor> FLOORS=build();
    static final List<Belt> BELTS=List.of(new Belt(1132000,200),new Belt(1132001,1800),
            new Belt(1132002,4000),new Belt(1132003,9200),new Belt(1132004,17000));

    record Belt(int itemId,int requiredPoints) {}

    record Floor(int floor,int round,int bossTemplate,boolean resting) {
        int map(boolean solo) {return (solo?SOLO_START:PARTY_START)+100*(floor-1);}
        int points(boolean solo) {
            // Period player notes specify that the final Mu Gong exit gives no training points.
            return resting||floor==38?0:round+(solo?1:0);
        }
        Duration roundLimit() {return Duration.ofSeconds(SECOND_LIMITS[round-1]);}
    }
    private DojoCatalog() {}

    private static List<Floor> build() {
        var route=new ArrayList<Floor>();
        for(int floor=1;floor<=38;floor++){
            int round=(floor-1)/6+1;
            boolean resting=floor%6==0;
            int boss=resting?0:FIRST_BOSS+floor-1-(floor-1)/6;
            route.add(new Floor(floor,round,boss,resting));
        }
        return List.copyOf(route);
    }

    static boolean eligible(List<Integer> levels,boolean solo) {
        if(solo?levels.size()!=1:levels.size()<MIN_PARTY||levels.size()>MAX_PARTY)return false;
        if(levels.stream().anyMatch(level->level<25))return false;
        var stats=levels.stream().mapToInt(Integer::intValue).summaryStatistics();
        return stats.getMax()-stats.getMin()<=MAX_PARTY_LEVEL_GAP;
    }
}
