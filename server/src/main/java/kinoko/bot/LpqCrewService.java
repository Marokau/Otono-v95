package kinoko.bot;

import kinoko.world.user.User;
import java.util.List;

/** Public LPQ entry points shared with existing audit tools. */
public final class LpqCrewService {
    private LpqCrewService() {}
    public static boolean hasCrew(User u){return TowerCrewService.LUDI.hasCrew(u);}
    public static boolean stageAutomationReady(){return true;}
    public static void prepareEntry(User u){TowerCrewService.LUDI.prepareEntry(u);}
    public static String status(User u){return TowerCrewService.LUDI.status(u);}
    public static List<User> members(User u){return TowerCrewService.LUDI.members(u);}
    public static String assemble(User u){return TowerCrewService.LUDI.assemble(u);}
    public static void dismiss(User u){TowerCrewService.LUDI.dismiss(u);}
    static boolean ownsCrewAccount(String name,KpqCrewPreparation.Role role){return TowerCrewService.LUDI.ownsCrewAccount(name,role);}
}
