package kinoko.protocol;

import kinoko.util.crypto.IGCipher;
import kinoko.util.crypto.MapleCrypto;
import kinoko.util.crypto.ShandaCrypto;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class V95WireReference {
    static final int VERSION = 95;
    static final int SEND_VERSION = 0xFFFF - VERSION;

    private V95WireReference() {}

    static byte[] handshake(byte[] clientSendIv, byte[] clientReceiveIv) {
        requireIv(clientSendIv);
        requireIv(clientReceiveIv);
        final byte[] patch = "1".getBytes(StandardCharsets.US_ASCII);
        final ByteBuffer payload = ByteBuffer.allocate(2 + 2 + patch.length + 4 + 4 + 1).order(ByteOrder.LITTLE_ENDIAN);
        payload.putShort((short) VERSION);
        payload.putShort((short) patch.length).put(patch);
        payload.put(clientSendIv).put(clientReceiveIv).put((byte) 8);
        return ByteBuffer.allocate(2 + payload.position()).order(ByteOrder.LITTLE_ENDIAN)
                .putShort((short) payload.position()).put(payload.array(), 0, payload.position()).array();
    }

    static byte[] encodeClient(byte[] plaintext, byte[] iv) {
        return encode(plaintext, iv, VERSION);
    }

    static byte[] encodeServer(byte[] plaintext, byte[] iv) {
        return encode(plaintext, iv, SEND_VERSION);
    }

    static byte[] decodeClient(byte[] frame, byte[] iv) {
        return decode(frame, iv, VERSION);
    }

    static byte[] decodeServer(byte[] frame, byte[] iv) {
        return decode(frame, iv, SEND_VERSION);
    }

    private static byte[] encode(byte[] plaintext, byte[] iv, int version) {
        requireIv(iv);
        if (plaintext.length > 0xFFFF) throw new IllegalArgumentException("Payload exceeds v95 frame length");
        final int rawSeq = ivWord(iv) ^ version;
        final byte[] encrypted = plaintext.clone();
        ShandaCrypto.encrypt(encrypted);
        MapleCrypto.crypt(encrypted, iv);
        IGCipher.innoHash(iv);
        return ByteBuffer.allocate(4 + encrypted.length).order(ByteOrder.LITTLE_ENDIAN)
                .putShort((short) rawSeq).putShort((short) (plaintext.length ^ rawSeq)).put(encrypted).array();
    }

    private static byte[] decode(byte[] frame, byte[] iv, int version) {
        requireIv(iv);
        if (frame.length < 4) throw new IllegalArgumentException("Truncated v95 header");
        final int rawSeq = u16(frame, 0);
        if ((rawSeq ^ ivWord(iv)) != version) throw new IllegalArgumentException("Invalid v95 packet sequence");
        final int length = rawSeq ^ u16(frame, 2);
        if (frame.length != length + 4) throw new IllegalArgumentException("Invalid v95 packet length");
        final byte[] plaintext = Arrays.copyOfRange(frame, 4, frame.length);
        MapleCrypto.crypt(plaintext, iv);
        ShandaCrypto.decrypt(plaintext);
        IGCipher.innoHash(iv);
        return plaintext;
    }

    private static int ivWord(byte[] iv) {
        return (iv[2] & 0xFF) | ((iv[3] & 0xFF) << 8);
    }

    private static int u16(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF) | ((bytes[offset + 1] & 0xFF) << 8);
    }

    private static void requireIv(byte[] iv) {
        if (iv.length != 4) throw new IllegalArgumentException("v95 IV must contain four bytes");
    }

    static final class StreamDecoder {
        private final byte[] iv;
        private final int version;
        private final ByteArrayOutputStream pending = new ByteArrayOutputStream();

        StreamDecoder(byte[] iv, boolean clientToServer) {
            requireIv(iv);
            this.iv = iv.clone();
            this.version = clientToServer ? VERSION : SEND_VERSION;
        }

        byte[] iv() { return iv.clone(); }

        List<byte[]> accept(byte[] bytes) {
            pending.writeBytes(bytes);
            byte[] available = pending.toByteArray();
            int offset = 0;
            final List<byte[]> packets = new ArrayList<>();
            while (available.length - offset >= 4) {
                final int rawSeq = u16(available, offset);
                if ((rawSeq ^ ivWord(iv)) != version) throw new IllegalArgumentException("Invalid v95 packet sequence");
                final int length = rawSeq ^ u16(available, offset + 2);
                if (available.length - offset < length + 4) break;
                packets.add(decode(Arrays.copyOfRange(available, offset, offset + length + 4), iv, version));
                offset += length + 4;
            }
            pending.reset();
            pending.writeBytes(Arrays.copyOfRange(available, offset, available.length));
            return packets;
        }
    }
}
