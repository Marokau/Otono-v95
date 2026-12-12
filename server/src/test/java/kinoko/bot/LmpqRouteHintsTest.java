package kinoko.bot;

import kinoko.packet.field.WhisperFlag;
import kinoko.provider.MapProvider;
import kinoko.server.ServerConfig;
import kinoko.server.header.OutHeader;
import kinoko.server.packet.NioBufferInPacket;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static kinoko.script.party.LudibriumMazePQ.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class LmpqRouteHintsTest {
    @BeforeAll static void maps() {
        assumeTrue(Files.isRegularFile(Path.of(ServerConfig.WZ_DIRECTORY, "Map.wz")));
        MapProvider.initialize();
    }

    @Test void roomNineGetsActualPrivateWhisperContainingNativePortalAndDestination() {
        var hints = new LmpqCrewRun.RouteHints();
        var packet = hints.next(FIRST + 8, GOAL, 1, "MazeGuide").orElseThrow();
        var in = new NioBufferInPacket(packet.getData());
        assertEquals(OutHeader.Whisper.getValue(), in.decodeShort());
        assertEquals(WhisperFlag.WhisperReceive.getValue(), in.decodeByte());
        assertEquals("MazeGuide", in.decodeString());
        assertEquals(1, in.decodeByte());
        assertEquals(0, in.decodeByte(), "ordinary whisper, not a GM notice");
        assertEquals("LMPQ: Room 9: take the middle portal to Room 16 (heading to Room 16).", in.decodeString());
    }

    @Test void noTickSpamButNewRoomBacktrackingAndGoalChangeCanSpeak() {
        var hints = new LmpqCrewRun.RouteHints();
        int room9 = FIRST + 8;
        assertTrue(hints.next(room9, GOAL, 1, "MazeGuide").isPresent());
        assertTrue(hints.next(room9, GOAL, 1, "MazeGuide").isEmpty());
        assertTrue(hints.next(FIRST + 1, GOAL, 1, "MazeGuide").isPresent());
        assertTrue(hints.next(room9, GOAL, 1, "MazeGuide").isPresent());
        assertTrue(hints.next(room9, FIRST + 5, 1, "MazeGuide").isPresent());
        assertTrue(hints.next(GOAL, GOAL, 1, "MazeGuide").isEmpty());
        assertTrue(hints.next(LOBBY, GOAL, 1, "MazeGuide").isEmpty());
        hints.reset();
        assertTrue(hints.next(room9, GOAL, 1, "MazeGuide").isPresent());
    }
}
