package kinoko.bot;

import kinoko.util.Rect;

final class HpqSeedPolicy {
    private HpqSeedPolicy() {}

    /**
     * Check the landing point from a normal player inventory drop against the
     * native activation rectangle.
     */
    static boolean landsInside(Rect receiver, int standX, int dropBoundLeft, int dropBoundRight, int landingY) {
        int x = dropX(standX, dropBoundLeft, dropBoundRight);
        return receiver.isInsideRect(x, landingY);
    }

    static int dropX(int standX, int dropBoundLeft, int dropBoundRight) {
        return dropBoundLeft <= dropBoundRight ? Math.clamp(standX, dropBoundLeft, dropBoundRight) : standX;
    }
}
