package dev.maintenancebot.validation;

/**
 * The only place that constructs Maintenance console commands. Every value is validated first so
 * arbitrary console/text input can never be submitted to Velocity.
 */
public final class MaintenanceCommands {
  public static final String ON_GLOBAL = "maintenance on global";
  public static final String OFF_GLOBAL = "maintenance off global";
  public static final String ABORT_TIMER = "maintenance aborttimer";

  private MaintenanceCommands() {
  }

  public static String setReason(String reasonOrNull) throws ValidationException {
    if (reasonOrNull == null) {
      return "maintenance setreason none";
    }
    return "maintenance setreason " + Validation.normalizeReason(reasonOrNull);
  }

  public static String endTimer(String duration) throws ValidationException {
    Validation.parseDurationMs(duration);
    return "maintenance endtimer global " + duration;
  }

  public static String startTimer(String duration) throws ValidationException {
    Validation.parseDurationMs(duration);
    return "maintenance starttimer global " + duration;
  }
}
