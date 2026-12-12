package kinoko.script.party;

import kinoko.packet.field.MassacrePacket;
import kinoko.server.packet.NioBufferInPacket;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PyramidPacketTest {
    @Test void packetWritersUseTheExpectedV95OpcodesAndFixedLayouts(){
        var session=new NioBufferInPacket(MassacrePacket.session("skill",3).getData());
        assertEquals(93,session.decodeShort());
        assertEquals("massacre_skill",session.decodeString());
        assertEquals("3",session.decodeString());
        assertEquals(0,session.getRemaining());
        var gauge=new NioBufferInPacket(MassacrePacket.gaugeCorrection(-12).getData());
        assertEquals(173,gauge.decodeShort());
        assertEquals(-12,gauge.decodeInt());
        assertEquals(0,gauge.getRemaining());
        var result=new NioBufferInPacket(MassacrePacket.result(4,0).getData());
        assertEquals(174,result.decodeShort());
        assertEquals(4,result.decodeByte());
        assertEquals(0,result.decodeInt());
        assertEquals(0,result.getRemaining());
        assertThrows(IllegalArgumentException.class,()->MassacrePacket.result(5,0));
    }
}
