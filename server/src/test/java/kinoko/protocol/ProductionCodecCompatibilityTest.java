package kinoko.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import kinoko.server.netty.NettyClient;
import kinoko.server.netty.PacketDecoder;
import kinoko.server.netty.PacketEncoder;
import kinoko.server.node.Client;
import kinoko.server.packet.InPacket;
import kinoko.server.packet.OutPacket;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HexFormat;

public final class ProductionCodecCompatibilityTest {
    private static byte[] hex(String value) { return HexFormat.of().parseHex(value.replace(" ", "")); }

    private static NettyClient attachClient(EmbeddedChannel channel) {
        final NettyClient client = new Client(null, channel);
        channel.attr(NettyClient.CLIENT_KEY).set(client);
        return client;
    }

    private static byte[] bytes(ByteBuf buffer) {
        final byte[] result = new byte[buffer.readableBytes()];
        buffer.readBytes(result);
        buffer.release();
        return result;
    }

    @Test
    public void productionEncoderMatchesReferenceAndMaintainsSequence() {
        final byte[] initialIv = hex("11223344");
        final byte[] oracleIv = initialIv.clone();
        final EmbeddedChannel channel = new EmbeddedChannel(new PacketEncoder(initialIv.clone()));
        attachClient(channel);
        final byte[] first = hex("0000 00000000 2A000000 00000000 0000000000000000");
        final byte[] second = hex("0A00 00 054F746F6E6F");
        Assertions.assertTrue(channel.writeOutbound(OutPacket.of(first)));
        Assertions.assertArrayEquals(V95WireReference.encodeServer(first, oracleIv), bytes(channel.readOutbound()));
        Assertions.assertTrue(channel.writeOutbound(OutPacket.of(second)));
        Assertions.assertArrayEquals(V95WireReference.encodeServer(second, oracleIv), bytes(channel.readOutbound()));
        Assertions.assertFalse(channel.finish());
    }

    @Test
    public void productionDecoderAcceptsReferenceFramesAcrossTcpFragments() {
        final byte[] initialIv = hex("4D23C72B");
        final byte[] oracleIv = initialIv.clone();
        final EmbeddedChannel channel = new EmbeddedChannel(new PacketDecoder(initialIv.clone()));
        attachClient(channel);
        final byte[] first = hex("0100 0500 61646D696E 0500 61646D696E 000102030405060708090A0B0C0D0E0F 00000000 020000 00000000");
        final byte[] second = hex("0400");
        final byte[] firstFrame = V95WireReference.encodeClient(first, oracleIv);
        final byte[] secondFrame = V95WireReference.encodeClient(second, oracleIv);

        Assertions.assertFalse(channel.writeInbound(Unpooled.wrappedBuffer(Arrays.copyOfRange(firstFrame, 0, 2))));
        Assertions.assertFalse(channel.writeInbound(Unpooled.wrappedBuffer(Arrays.copyOfRange(firstFrame, 2, firstFrame.length - 1))));
        final byte[] tailAndNext = new byte[1 + secondFrame.length];
        tailAndNext[0] = firstFrame[firstFrame.length - 1];
        System.arraycopy(secondFrame, 0, tailAndNext, 1, secondFrame.length);
        Assertions.assertTrue(channel.writeInbound(Unpooled.wrappedBuffer(tailAndNext)));

        final InPacket decodedFirst = channel.readInbound();
        final InPacket decodedSecond = channel.readInbound();
        Assertions.assertArrayEquals(first, decodedFirst.decodeArray(first.length));
        Assertions.assertArrayEquals(second, decodedSecond.decodeArray(second.length));
        Assertions.assertNull(channel.readInbound());
        Assertions.assertFalse(channel.finish());
    }
}
