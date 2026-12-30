package dev.maintenancebot.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Map;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** Read-only parser for the Maintenance plugin's config.yml. */
public final class MaintenanceConfigFile {
  private MaintenanceConfigFile() {
  }

  public static MaintenanceState read(Path path) throws MaintenanceConfigException {
    String raw;
    try {
      raw = Files.readString(path, StandardCharsets.UTF_8);
    } catch (NoSuchFileException e) {
      throw new MaintenanceConfigException("Maintenance config file does not exist.");
    } catch (IOException | SecurityException e) {
      throw new MaintenanceConfigException("Maintenance config file could not be read.");
    }

    Object document;
    try {
      LoaderOptions loaderOptions = new LoaderOptions();
      loaderOptions.setAllowDuplicateKeys(false);
      document = new Yaml(new SafeConstructor(loaderOptions)).load(raw);
    } catch (RuntimeException e) {
      throw new MaintenanceConfigException("Maintenance config file is not valid YAML.");
    }

    if (!(document instanceof Map<?, ?> map)) {
      throw new MaintenanceConfigException("Maintenance config file has an unexpected structure.");
    }

    Object enabledValue = map.get("maintenance-enabled");
    if (!(enabledValue instanceof Boolean enabled)) {
      throw new MaintenanceConfigException("Maintenance config is missing a valid maintenance-enabled value.");
    }

    Object reasonValue = map.get("active-reason");
    String activeReason;
    if (reasonValue == null) {
      activeReason = "";
    } else if (reasonValue instanceof String reason) {
      activeReason = reason;
    } else {
      throw new MaintenanceConfigException("Maintenance config has an invalid active-reason value.");
    }

    Object modeValue = map.get("active-mode");
    String activeMode;
    if (modeValue == null) {
      activeMode = "";
    } else if (modeValue instanceof String mode) {
      activeMode = mode;
    } else {
      throw new MaintenanceConfigException("Maintenance config has an invalid active-mode value.");
    }

    Long endTimerEnd = null;
    Object continuation = map.get("continue-endtimer-after-restart");
    if (continuation instanceof Map<?, ?> continuationMap) {
      Object endValue = continuationMap.get("end");
      if (endValue instanceof Number number) {
        double asDouble = number.doubleValue();
        if (Double.isFinite(asDouble) && asDouble > 0) {
          endTimerEnd = number.longValue();
        }
      }
    }

    return new MaintenanceState(enabled, activeReason, activeMode, endTimerEnd);
  }
}
