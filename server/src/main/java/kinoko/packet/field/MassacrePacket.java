package kinoko.packet.field;

import kinoko.server.header.OutHeader;
import kinoko.server.packet.OutPacket;

/** v95 Massacre opcodes; field-client display is separately verified in a preview. */
public final class MassacrePacket {
    private MassacrePacket(){}

    public static OutPacket session(String key,int value){
        var out=OutPacket.of(OutHeader.SessionValue);
        out.encodeString("massacre_"+key);
        out.encodeString(Integer.toString(value));
        return out;
    }

    public static OutPacket gaugeCorrection(int value){
        var out=OutPacket.of(OutHeader.MassacreIncGauge);
        out.encodeInt(value);
        return out;
    }

    public static OutPacket result(int rank,int awardedExp){
        if(rank<0||rank>4||awardedExp<0)throw new IllegalArgumentException("Invalid Massacre result");
        var out=OutPacket.of(OutHeader.MassacreResult);
        out.encodeByte(rank);
        out.encodeInt(awardedExp);
        return out;
    }
}
