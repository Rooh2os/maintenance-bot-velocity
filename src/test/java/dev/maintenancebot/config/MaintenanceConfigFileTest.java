package dev.maintenancebot.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MaintenanceConfigFileTest {
  @TempDir
  Path tempDir;

  @Test
  void parsesMaintenanceConfigReadOnly() throws Exception {
    Path file = tempDir.resolve("config.yml");
    Files.writeString(file, """
        maintenance-enabled: true
        active-reason: "Upgrading database"
        active-mode: global
        continue-endtimer-after-restart:
          end: 1900000000000
        """);
    String before = Files.readString(file);

    MaintenanceState state = MaintenanceConfigFile.read(file);

    assertTrue(state.enabled());
    assertEquals("Upgrading database", state.activeReason());
    assertEquals("global", state.activeMode());
    assertEquals(1900000000000L, state.endTimerEnd());
    assertEquals(before, Files.readString(file));
  }

  @Test
  void defaultsMissingOptionalFields() throws Exception {
    Path file = tempDir.resolve("config.yml");
    Files.writeString(file, "maintenance-enabled: false\n");

    MaintenanceState state = MaintenanceConfigFile.read(file);

    assertFalse(state.enabled());
    assertEquals("", state.activeReason());
    assertEquals("", state.activeMode());
    assertNull(state.endTimerEnd());
  }

  @Test
  void rejectsUnreadableMalformedOrInvalidConfig() throws Exception {
    assertThrows(
        MaintenanceConfigException.class,
        () -> MaintenanceConfigFile.read(tempDir.resolve("missing.yml")));

    Path malformed = tempDir.resolve("bad.yml");
    Files.writeString(malformed, "maintenance-enabled: [unclosed");
    assertThrows(MaintenanceConfigException.class, () -> MaintenanceConfigFile.read(malformed));

    Path notMap = tempDir.resolve("list.yml");
    Files.writeString(notMap, "- one\n- two\n");
    assertThrows(MaintenanceConfigException.class, () -> MaintenanceConfigFile.read(notMap));

    Path missingEnabled = tempDir.resolve("missing-enabled.yml");
    Files.writeString(missingEnabled, "active-reason: test\n");
    assertThrows(MaintenanceConfigException.class, () -> MaintenanceConfigFile.read(missingEnabled));

    Path badEnabled = tempDir.resolve("bad-enabled.yml");
    Files.writeString(badEnabled, "maintenance-enabled: \"true\"\n");
    assertThrows(MaintenanceConfigException.class, () -> MaintenanceConfigFile.read(badEnabled));

    Path badReason = tempDir.resolve("bad-reason.yml");
    Files.writeString(badReason, "maintenance-enabled: true\nactive-reason: 42\n");
    assertThrows(MaintenanceConfigException.class, () -> MaintenanceConfigFile.read(badReason));

    Path badMode = tempDir.resolve("bad-mode.yml");
    Files.writeString(badMode, "maintenance-enabled: true\nactive-mode: 42\n");
    assertThrows(MaintenanceConfigException.class, () -> MaintenanceConfigFile.read(badMode));

    Path duplicate = tempDir.resolve("duplicate.yml");
    Files.writeString(duplicate, "maintenance-enabled: true\nmaintenance-enabled: false\n");
    assertThrows(MaintenanceConfigException.class, () -> MaintenanceConfigFile.read(duplicate));
  }

  @Test
  void ignoresNonPositiveOrMalformedEndTimerValue() throws Exception {
    Path file = tempDir.resolve("config.yml");
    Files.writeString(file, """
        maintenance-enabled: true
        continue-endtimer-after-restart:
          end: -5
        """);
    assertNull(MaintenanceConfigFile.read(file).endTimerEnd());
  }
}
