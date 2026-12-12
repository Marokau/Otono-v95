package kinoko.bot;
import kinoko.world.field.life.MoveElem;
import kinoko.world.field.life.MovePath;
import kinoko.world.user.User;
import kinoko.packet.user.UserRemote;
import java.util.List;
final class CrewLifePose {
    static final int DEAD_STANCE = 18;
    static final int STAND_STANCE = 4;

    static void publishLifePose(User user, boolean dead) {
        if (!user.isAutomated() || user.getField() == null || !user.getClient().getChannel().isActive()) return;
        if (!dead && (user.getMoveAction() & ~1) != DEAD_STANCE) return; // Native warp may have set a new pose.
        var stop = new MoveElem((byte) 0);
        stop.setX((short) user.getX());
        stop.setY((short) user.getY());
        stop.setFh((short) user.getFoothold());
        stop.setMoveAction((byte) ((dead ? DEAD_STANCE : STAND_STANCE) | (user.isLeft() ? 1 : 0)));
        stop.setElapse((short) CrewNavigation.FRAME_MS);
        var path = new MovePath(stop.getX(), stop.getY(), (short) 0, (short) 0, List.of(stop));
        path.applyTo(user);
        user.getField().broadcastPacket(UserRemote.move(user, path), user);
    }
}
