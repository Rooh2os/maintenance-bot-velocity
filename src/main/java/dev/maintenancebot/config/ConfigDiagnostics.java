package dev.maintenancebot.config;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Read-only configuration and path diagnostics used by the /maintenancebot test command. */
public final class ConfigDiagnostics {
  private ConfigDiagnostics() {
  }

  public record Check(boolean ok, String label, String detail) {
  }

  public record Report(List<Check> checks, BotConfig config) {
    public boolean passed() {
      return !checks.isEmpty() && checks.stream().allMatch(Check::ok);
    }
  }

  public static Report run(Path configFile, Path serverRoot) {
    List<Check> checks = new ArrayList<>();
    BotConfig config;
    try {
      config = BotConfig.load(configFile, serverRoot);
      checks.add(new Check(
          true,
          "config",
          "valid (guild=" + config.discordGuildId()
              + ", admin-role-ids=" + config.adminRoleIds().size()
              + ", admin-user-ids=" + config.adminUserIds().size()
              + ", audit-channel=" + (config.auditChannelId() == null ? "disabled" : "configured")
              + ", dry-run=" + config.dryRun() + ")"));
    } catch (ConfigException e) {
      checks.add(new Check(false, "config", e.getMessage()));
      return new Report(List.copyOf(checks), null);
    } catch (RuntimeException e) {
      checks.add(new Check(false, "config", "could not be loaded due to an unexpected error."));
      return new Report(List.copyOf(checks), null);
    }

    Path maintenancePath = config.maintenanceConfigPath();
    try {
      MaintenanceState state = MaintenanceConfigFile.read(maintenancePath);
      checks.add(new Check(
          true,
          "maintenance config",
          "readable at " + maintenancePath + " (maintenance-enabled=" + state.enabled() + ")"));
    } catch (MaintenanceConfigException e) {
      checks.add(new Check(false, "maintenance config", e.getMessage() + " Path: " + maintenancePath));
    } catch (RuntimeException e) {
      checks.add(new Check(false, "maintenance config", "could not be checked: " + maintenancePath));
    }

    Path logPath = config.logPath();
    try {
      if (!Files.exists(logPath)) {
        checks.add(new Check(false, "proxy log", "not found at " + logPath));
      } else if (!Files.isRegularFile(logPath)) {
        checks.add(new Check(false, "proxy log", "not a regular file: " + logPath));
      } else if (!Files.isReadable(logPath)) {
        checks.add(new Check(false, "proxy log", "not readable: " + logPath));
      } else {
        checks.add(new Check(true, "proxy log", "readable at " + logPath));
      }
    } catch (SecurityException e) {
      checks.add(new Check(false, "proxy log", "access denied: " + logPath));
    }

    return new Report(List.copyOf(checks), config);
  }
}
