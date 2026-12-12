package kinoko.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SettingsTest {
    @TempDir Path directory;

    @Test
    void yamlSupportsCommentsAndScalarPreferences() throws Exception {
        final Path file = directory.resolve("config.yaml");
        Files.writeString(file, "# preferences\nWORLD_NAME: Otono\nEXP_RATE: 5 # multiplier\nAUTO_CREATE_ACCOUNT: true\n");
        final Map<String, String> values = Settings.read(file);
        assertEquals("5", values.get("EXP_RATE"));
        assertEquals("Otono", values.get("WORLD_NAME"));
        assertEquals("true", values.get("AUTO_CREATE_ACCOUNT"));
    }

    @Test
    void environmentOverridesFileAndMissingPreferencesUseNativeDefault() {
        assertEquals("8", Settings.resolve("EXP_RATE", "1", Map.of("EXP_RATE", "5"), Map.of("EXP_RATE", "8")));
        assertEquals("5", Settings.resolve("EXP_RATE", "1", Map.of("EXP_RATE", "5"), Map.of()));
        assertEquals("1", Settings.resolve("EXP_RATE", "1", Map.of(), Map.of()));
        assertTrue(Settings.read(directory.resolve("missing.yaml")).isEmpty());
    }

    @Test
    void rejectsDuplicateKeysAndNonScalarConfiguration() throws Exception {
        final Path file = directory.resolve("config.yaml");
        Files.writeString(file, "EXP_RATE: 1\nEXP_RATE: 5\n");
        assertThrows(RuntimeException.class, () -> Settings.read(file));
        Files.writeString(file, "EXP_RATE: [1, 5]\n");
        assertThrows(IllegalArgumentException.class, () -> Settings.read(file));
    }

    @Test
    void expScalingPreservesNativeRateAndSaturatesInsteadOfOverflowing() {
        assertEquals(100, ServerConfig.scaleExp(100, 1));
        assertEquals(500, ServerConfig.scaleExp(100, 5));
        assertEquals(0, ServerConfig.scaleExp(0, 5));
        assertEquals(Integer.MAX_VALUE, ServerConfig.scaleExp(Integer.MAX_VALUE, 5));
    }
}
