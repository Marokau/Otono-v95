package kinoko.protocol;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.HexFormat;

/** Test-only cross-language oracle. Never used by a production server node. */
public final class V95ReferenceServer {
    private static byte[] hex(String value) { return HexFormat.of().parseHex(value.replace(" ", "")); }

    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("loopback port required");
        final int port = Integer.parseInt(args[0]);
        final byte[] receiveIv = hex("4D23C72B");
        final byte[] sendIv = hex("11223344");
        try (ServerSocket listener = new ServerSocket(port, 1, InetAddress.getLoopbackAddress())) {
            System.out.println("READY " + listener.getLocalPort());
            System.out.flush();
            try (Socket socket = listener.accept()) {
                socket.setSoTimeout(5000);
                final DataInputStream input = new DataInputStream(socket.getInputStream());
                final DataOutputStream output = new DataOutputStream(socket.getOutputStream());
                output.write(V95WireReference.handshake(receiveIv, sendIv));
                output.flush();

                final byte[] header = input.readNBytes(4);
                if (header.length != 4) throw new IllegalStateException("truncated C++ header");
                final int length = (header[0] ^ header[2]) & 0xFF | ((header[1] ^ header[3]) & 0xFF) << 8;
                final byte[] payload = input.readNBytes(length);
                if (payload.length != length) throw new IllegalStateException("truncated C++ payload");
                final byte[] frame = Arrays.copyOf(header, 4 + length);
                System.arraycopy(payload, 0, frame, 4, length);
                final byte[] request = V95WireReference.decodeClient(frame, receiveIv);
                if (!Arrays.equals(request, hex("0100 2A000000"))) {
                    throw new IllegalStateException("unexpected C++ plaintext: " + HexFormat.of().formatHex(request));
                }

                final byte[] response = V95WireReference.encodeServer(hex("0000 2A000000"), sendIv);
                output.write(response, 0, 3);
                output.flush();
                output.write(response, 3, response.length - 3);
                output.flush();
                System.out.println("PASS clientPostIv=" + HexFormat.of().withUpperCase().formatHex(receiveIv)
                        + " serverPostIv=" + HexFormat.of().withUpperCase().formatHex(sendIv));
            }
        }
    }
}
