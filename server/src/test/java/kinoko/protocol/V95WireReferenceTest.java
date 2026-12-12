package kinoko.protocol;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

public final class V95WireReferenceTest {
    private static byte[] hex(String value) { return HexFormat.of().parseHex(value.replace(" ", "")); }

    @Test
    public void handshakeIsPlainLengthPrefixedV95Metadata() {
        Assertions.assertArrayEquals(hex("0E00 5F00 0100 31 11223344 55667788 08"),
                V95WireReference.handshake(hex("11223344"), hex("55667788")));
    }

    @Test
    public void fixedClientAndServerVectorsAreStable() {
        final byte[] clientIv = hex("4D23C72B");
        final byte[] serverIv = hex("11223344");
        final byte[] login = hex("0100 0500 616C706861 0400 62657461 000102030405060708090A0B0C0D0E0F 00000000 020000 00000000");
        final byte[] response = hex("0000 00000000 2A000000 00000000 0000000000000000");
        final byte[] clientFrame = V95WireReference.encodeClient(login, clientIv);
        final byte[] serverFrame = V95WireReference.encodeServer(response, serverIv);
        Assertions.assertArrayEquals(hex("982BB22BFC4586900137551D1C02DAC249206F7451F24AD0459424795B3CBF5A073CFFAB8A756E7D42855929E1D6"), clientFrame);
        Assertions.assertArrayEquals(hex("9374B162"), clientIv);
        Assertions.assertArrayEquals(hex("93BB85BBE9316FC5F7FA2EBA007DCFEDBE2FBA3B7BA39DBCB15B"), serverFrame);
        Assertions.assertArrayEquals(hex("E124AE28"), serverIv);
        Assertions.assertArrayEquals(login, V95WireReference.decodeClient(clientFrame, hex("4D23C72B")));
        Assertions.assertArrayEquals(response, V95WireReference.decodeServer(serverFrame, hex("11223344")));
    }

    @Test
    public void everyAesSegmentBoundaryRoundTripsAndAdvancesState() {
        for (int length : new int[]{0, 1, 15, 16, 17, 0x5AF, 0x5B0, 0x5B1, 0xB64, 0xB65}) {
            final byte[] plaintext = new byte[length];
            for (int i = 0; i < length; i++) plaintext[i] = (byte) (i * 37 + 11);
            final byte[] sendIv = hex("01020304");
            final byte[] receiveIv = sendIv.clone();
            final byte[] frame = V95WireReference.encodeClient(plaintext, sendIv);
            Assertions.assertArrayEquals(plaintext, V95WireReference.decodeClient(frame, receiveIv), "length=" + length);
            Assertions.assertArrayEquals(sendIv, receiveIv, "post-packet IV length=" + length);
            Assertions.assertFalse(Arrays.equals(hex("01020304"), sendIv), "IV did not advance length=" + length);
        }
    }

    @Test
    public void fragmentedAndCoalescedTcpInputProducesWholePackets() {
        final byte[] encodeIv = hex("10203040");
        final byte[] first = V95WireReference.encodeClient("first".getBytes(StandardCharsets.US_ASCII), encodeIv);
        final byte[] second = V95WireReference.encodeClient("second packet".getBytes(StandardCharsets.US_ASCII), encodeIv);
        final byte[] both = new byte[first.length + second.length];
        System.arraycopy(first, 0, both, 0, first.length);
        System.arraycopy(second, 0, both, first.length, second.length);
        final V95WireReference.StreamDecoder decoder = new V95WireReference.StreamDecoder(hex("10203040"), true);
        Assertions.assertTrue(decoder.accept(Arrays.copyOfRange(both, 0, 1)).isEmpty());
        Assertions.assertTrue(decoder.accept(Arrays.copyOfRange(both, 1, 4)).isEmpty());
        Assertions.assertTrue(decoder.accept(Arrays.copyOfRange(both, 4, first.length - 1)).isEmpty());
        final List<byte[]> decoded = decoder.accept(Arrays.copyOfRange(both, first.length - 1, both.length));
        Assertions.assertEquals(2, decoded.size());
        Assertions.assertEquals("first", new String(decoded.get(0), StandardCharsets.US_ASCII));
        Assertions.assertEquals("second packet", new String(decoded.get(1), StandardCharsets.US_ASCII));
        Assertions.assertArrayEquals(encodeIv, decoder.iv());
    }

    @Test
    public void invalidSequenceLengthAndReconnectStateAreRejectedOrReset() {
        final byte[] originalIv = hex("A1B2C3D4");
        final byte[] frame = V95WireReference.encodeClient(hex("010203"), originalIv.clone());
        final byte[] wrongSequence = frame.clone();
        wrongSequence[0] ^= 1;
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> V95WireReference.decodeClient(wrongSequence, hex("A1B2C3D4")));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> V95WireReference.decodeClient(Arrays.copyOf(frame, frame.length - 1), hex("A1B2C3D4")));
        final V95WireReference.StreamDecoder fresh = new V95WireReference.StreamDecoder(hex("A1B2C3D4"), true);
        Assertions.assertArrayEquals(hex("010203"), fresh.accept(frame).getFirst());
    }
}
