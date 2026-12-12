package kinoko.bot;

/** NPC companion target ordering for the Moon Bunny defense, independent of client dialogue. */
final class HpqDefensePolicy {
    private HpqDefensePolicy() {}

    static boolean canTarget(int templateId, int bunnyTemplateId, int hp, boolean protectedMob) {
        return templateId != bunnyTemplateId && hp > 0 && !protectedMob;
    }

    static int distance(int fromX, int fromY, int toX, int toY) {
        return Math.abs(fromX - toX) + 2 * Math.abs(fromY - toY);
    }
}
