package dev.maintenancebot.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigDiagnosticsTest {
  @TempDir
  Path serverRoot;

  @TempDir
  Path dataDirectory;

  private Path writeValidConfig() throws Exception {
    Path configFile = dataDirectory.resolve("config.yml");
    Files.writeString(configFile, """
        discord:
          token: "unit-test-fake-token"
          guild-id: 100000000000000001
          admin-role-ids: [200000000000000001]
        maintenance:
          dry-run: true
        """);
    return configFile;
  }

  private void writeMaintenanceConfig() throws Exception {
    Path path = serverRoot.resolve("plugins/maintenance/config.yml");
    Files.createDirectories(path.getParent());
    Files.writeString(path, """
        maintenance-enabled: false
        active-reason: ""
        active-mode: ""
        """);
  }

  private void writeLog() throws Exception {
    Path path = serverRoot.resolve("logs/latest.log");
    Files.createDirectories(path.getParent());
    Files.writeString(path, "[Maintenance] sample log line\n");
  }

  @Test
  void passesWhenConfigMaintenanceFileAndLogAreReadable() throws Exception {
    Path configFile = writeValidConfig();
    writeMaintenanceConfig();
    writeLog();
    String maintenanceBefore = Files.readString(serverRoot.resolve("plugins/maintenance/config.yml"));

    ConfigDiagnostics.Report report = ConfigDiagnostics.run(configFile, serverRoot);

    assertTrue(report.passed());
    assertNotNull(report.config());
    assertEquals(3, report.checks().size());
    assertTrue(report.checks().stream().allMatch(ConfigDiagnostics.Check::ok));
    assertTrue(report.checks().get(0).detail().contains("dry-run=true"));
    assertFalse(report.checks().get(0).detail().contains("unit-test-fake-token"));
    assertEquals(maintenanceBefore, Files.readString(serverRoot.resolve("plugins/maintenance/config.yml")));
  }

  @Test
  void reportsConfigErrorAsSingleFailedCheck() throws Exception {
    Path configFile = dataDirectory.resolve("config.yml");
    Files.writeString(configFile, """
        discord:
          token: "REPLACE_WITH_DISCORD_BOT_TOKEN"
        """);

    ConfigDiagnostics.Report report = ConfigDiagnostics.run(configFile, serverRoot);

    assertFalse(report.passed());
    assertNull(report.config());
    assertEquals(1, report.checks().size());
    assertFalse(report.checks().get(0).ok());
  }

  @Test
  void reportsMissingMaintenanceConfigAndLogSeparately() throws Exception {
    Path configFile = writeValidConfig();
    writeLog();

    ConfigDiagnostics.Report missingMaintenance = ConfigDiagnostics.run(configFile, serverRoot);
    assertFalse(missingMaintenance.passed());
    assertEquals(3, missingMaintenance.checks().size());
    assertTrue(missingMaintenance.checks().get(0).ok());
    assertFalse(missingMaintenance.checks().get(1).ok());
    assertTrue(missingMaintenance.checks().get(2).ok());

    writeMaintenanceConfig();
    Files.delete(serverRoot.resolve("logs/latest.log"));
    ConfigDiagnostics.Report missingLog = ConfigDiagnostics.run(configFile, serverRoot);
    assertFalse(missingLog.passed());
    assertTrue(missingLog.checks().get(0).ok());
    assertTrue(missingLog.checks().get(1).ok());
    assertFalse(missingLog.checks().get(2).ok());
    assertTrue(missingLog.checks().get(2).detail().contains("not found"));
  }

  @Test
  void reportsInvalidMaintenanceConfigContent() throws Exception {
    Path configFile = writeValidConfig();
    writeLog();
    Path maintenance = serverRoot.resolve("plugins/maintenance/config.yml");
    Files.createDirectories(maintenance.getParent());
    Files.writeString(maintenance, "maintenance-enabled: not-a-boolean\n");

    ConfigDiagnostics.Report report = ConfigDiagnostics.run(configFile, serverRoot);

    assertFalse(report.passed());
    List<ConfigDiagnostics.Check> checks = report.checks();
    assertFalse(checks.get(1).ok());
    assertTrue(checks.get(1).detail().contains("maintenance-enabled"));
  }
}
