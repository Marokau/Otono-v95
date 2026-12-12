package kinoko.protocol;

import kinoko.server.migration.MigrationInfo;
import kinoko.server.migration.MigrationStorage;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

public final class MigrationStorageCompatibilityTest {
    private static final int CHANNEL_ID = 1;
    private static final int ACCOUNT_ID = 42;
    private static final int CHARACTER_ID = 9001;
    private static final byte[] MACHINE_ID = sequence(16, 0x10);
    private static final byte[] CLIENT_KEY = sequence(8, 0x50);

    @Test
    public void validTicketIsSingleUse() {
        final MigrationStorage storage = new MigrationStorage();
        final MigrationInfo ticket = ticket(Instant.now().plusSeconds(30));

        Assertions.assertTrue(storage.submitMigrationRequest(ticket));
        Assertions.assertTrue(storage.isMigrating(ACCOUNT_ID));
        Assertions.assertSame(ticket, storage.completeMigrationRequest(
                CHANNEL_ID, ACCOUNT_ID, CHARACTER_ID, MACHINE_ID.clone(), CLIENT_KEY.clone()).orElseThrow());
        Assertions.assertFalse(storage.isMigrating(ACCOUNT_ID));
        Assertions.assertTrue(storage.completeMigrationRequest(
                CHANNEL_ID, ACCOUNT_ID, CHARACTER_ID, MACHINE_ID, CLIENT_KEY).isEmpty(), "ticket replay succeeded");
    }

    @Test
    public void mismatchedIdentityDoesNotConsumeTicket() {
        assertMismatchDoesNotConsume(CHANNEL_ID + 1, ACCOUNT_ID, CHARACTER_ID, MACHINE_ID, CLIENT_KEY);
        assertMismatchDoesNotConsume(CHANNEL_ID, ACCOUNT_ID, CHARACTER_ID + 1, MACHINE_ID, CLIENT_KEY);
        assertMismatchDoesNotConsume(CHANNEL_ID, ACCOUNT_ID, CHARACTER_ID, sequence(16, 0x11), CLIENT_KEY);
        assertMismatchDoesNotConsume(CHANNEL_ID, ACCOUNT_ID, CHARACTER_ID, MACHINE_ID, sequence(8, 0x51));
    }

    @Test
    public void accountLookupIsIsolatedAndDuplicateLiveTicketIsRejected() {
        final MigrationStorage storage = new MigrationStorage();
        final MigrationInfo ticket = ticket(Instant.now().plusSeconds(30));

        Assertions.assertTrue(storage.submitMigrationRequest(ticket));
        Assertions.assertFalse(storage.submitMigrationRequest(ticket(Instant.now().plusSeconds(60))));
        Assertions.assertTrue(storage.completeMigrationRequest(
                CHANNEL_ID, ACCOUNT_ID + 1, CHARACTER_ID, MACHINE_ID, CLIENT_KEY).isEmpty());
        Assertions.assertTrue(storage.isMigrating(ACCOUNT_ID));
    }

    @Test
    public void expiredTicketCannotCompleteAndCanBeReplaced() {
        final MigrationStorage storage = new MigrationStorage();
        Assertions.assertTrue(storage.submitMigrationRequest(ticket(Instant.now().minusSeconds(1))));
        Assertions.assertFalse(storage.isMigrating(ACCOUNT_ID));
        Assertions.assertTrue(storage.completeMigrationRequest(
                CHANNEL_ID, ACCOUNT_ID, CHARACTER_ID, MACHINE_ID, CLIENT_KEY).isEmpty());

        final MigrationInfo replacement = ticket(Instant.now().plusSeconds(30));
        Assertions.assertTrue(storage.submitMigrationRequest(replacement));
        Assertions.assertSame(replacement, storage.completeMigrationRequest(
                CHANNEL_ID, ACCOUNT_ID, CHARACTER_ID, MACHINE_ID, CLIENT_KEY).orElseThrow());
    }

    private static void assertMismatchDoesNotConsume(int channelId, int accountId, int characterId,
                                                     byte[] machineId, byte[] clientKey) {
        final MigrationStorage storage = new MigrationStorage();
        Assertions.assertTrue(storage.submitMigrationRequest(ticket(Instant.now().plusSeconds(30))));
        Assertions.assertTrue(storage.completeMigrationRequest(
                channelId, accountId, characterId, machineId, clientKey).isEmpty());
        Assertions.assertTrue(storage.completeMigrationRequest(
                CHANNEL_ID, ACCOUNT_ID, CHARACTER_ID, MACHINE_ID, CLIENT_KEY).isPresent());
    }

    private static MigrationInfo ticket(Instant expiry) {
        return new MigrationInfo(
                CHANNEL_ID, ACCOUNT_ID, CHARACTER_ID, MACHINE_ID.clone(), CLIENT_KEY.clone(),
                Map.of(), Map.of(), Map.of(), 0, 0, null, expiry);
    }

    private static byte[] sequence(int length, int start) {
        final byte[] bytes = new byte[length];
        for (int i = 0; i < length; i++) bytes[i] = (byte) (start + i);
        return bytes;
    }
}
