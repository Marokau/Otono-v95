package kinoko.protocol;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public final class V95LoopbackCompatibilityTest {
    private static byte[] hex(String value) { return HexFormat.of().parseHex(value.replace(" ", "")); }

    @Test
    public void handshakePacketExchangeDisconnectAndReconnectUseFreshState() throws Exception {
        try (ServerSocket listener = new ServerSocket(0, 2, InetAddress.getLoopbackAddress())) {
            final CompletableFuture<Void> server = CompletableFuture.runAsync(() -> {
                try {
                    serveOnce(listener, hex("11223344"), hex("55667788"), hex("0100 2A000000"), hex("0000 2A000000"));
                    serveOnce(listener, hex("A1A2A3A4"), hex("B1B2B3B4"), hex("1900 29230000"), hex("0C00 7F000001 8921"));
                } catch (Exception exception) {
                    throw new RuntimeException(exception);
                }
            });

            exchange(listener.getLocalPort(), hex("11223344"), hex("55667788"),
                    hex("0100 2A000000"), hex("0000 2A000000"));
            exchange(listener.getLocalPort(), hex("A1A2A3A4"), hex("B1B2B3B4"),
                    hex("1900 29230000"), hex("0C00 7F000001 8921"));
            server.get(5, TimeUnit.SECONDS);
        }
    }

    private static void serveOnce(ServerSocket listener, byte[] receiveIv, byte[] sendIv,
                                  byte[] expectedRequest, byte[] response) throws Exception {
        try (Socket socket = listener.accept()) {
            socket.setSoTimeout(2000);
            final DataInputStream input = new DataInputStream(socket.getInputStream());
            final DataOutputStream output = new DataOutputStream(socket.getOutputStream());
            output.write(V95WireReference.handshake(receiveIv, sendIv));
            output.flush();

            final byte[] header = input.readNBytes(4);
            Assertions.assertEquals(4, header.length);
            final int length = (header[0] ^ header[2]) & 0xFF | ((header[1] ^ header[3]) & 0xFF) << 8;
            final byte[] payload = input.readNBytes(length);
            Assertions.assertEquals(length, payload.length);
            final byte[] frame = new byte[4 + length];
            System.arraycopy(header, 0, frame, 0, 4);
            System.arraycopy(payload, 0, frame, 4, length);
            Assertions.assertArrayEquals(expectedRequest, V95WireReference.decodeClient(frame, receiveIv));

            output.write(V95WireReference.encodeServer(response, sendIv));
            output.flush();
        }
    }

    private static void exchange(int port, byte[] expectedClientIv, byte[] expectedServerIv,
                                 byte[] request, byte[] expectedResponse) throws Exception {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout(2000);
            final DataInputStream input = new DataInputStream(socket.getInputStream());
            final DataOutputStream output = new DataOutputStream(socket.getOutputStream());
            final byte[] handshake = input.readNBytes(16);
            Assertions.assertArrayEquals(V95WireReference.handshake(expectedClientIv, expectedServerIv), handshake);

            final byte[] frame = V95WireReference.encodeClient(request, expectedClientIv.clone());
            output.write(frame, 0, 2);
            output.flush();
            output.write(frame, 2, frame.length - 2);
            output.flush();

            final byte[] header = input.readNBytes(4);
            Assertions.assertEquals(4, header.length);
            final int length = (header[0] ^ header[2]) & 0xFF | ((header[1] ^ header[3]) & 0xFF) << 8;
            final byte[] payload = input.readNBytes(length);
            final byte[] responseFrame = Arrays.copyOf(header, 4 + length);
            System.arraycopy(payload, 0, responseFrame, 4, payload.length);
            Assertions.assertArrayEquals(expectedResponse,
                    V95WireReference.decodeServer(responseFrame, expectedServerIv.clone()));
        }
    }
}
