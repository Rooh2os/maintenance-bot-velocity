package dev.maintenancebot.service;

import java.util.List;
import java.util.regex.Pattern;

/** Best-effort interpretation of new [Maintenance] proxy log lines. */
public final class LogVerifier {
  public enum Action {
    ON,
    OFF,
    REASON,
    START_TIMER,
    END_TIMER,
    CANCEL_TIMER
  }

  private static final Pattern ANSI = Pattern.compile("\\u001B\\[[0-9;?]*[ -/]*[@-~]");
  private static final Pattern FAILURE = Pattern.compile(
      "already (?:enabled|disabled)|already a timer|no (?:running )?timer|has to be less|too long|invalid|"
          + "do not have the permission|no permission|unknown command|does not exist|error|failed|cannot|"
          + "not (?:enabled|disabled|running)",
      Pattern.CASE_INSENSITIVE);
  private static final Pattern ON_SUCCESS = Pattern.compile(
      "maintenance mode (?:is )?(?:now )?(?:activated|enabled)", Pattern.CASE_INSENSITIVE);
  private static final Pattern OFF_SUCCESS = Pattern.compile(
      "maintenance mode (?:is )?(?:now )?(?:deactivated|disabled)", Pattern.CASE_INSENSITIVE);
  private static final Pattern REASON_SUCCESS =
      Pattern.compile("set maintenance reason", Pattern.CASE_INSENSITIVE);
  private static final Pattern START_TIMER_SUCCESS =
      Pattern.compile("started timer:.*\\b(?:activated|enabled)\\b", Pattern.CASE_INSENSITIVE);
  private static final Pattern END_TIMER_SUCCESS =
      Pattern.compile("started timer:.*\\b(?:deactivated|disabled)\\b", Pattern.CASE_INSENSITIVE);
  private static final Pattern CANCEL_TIMER_SUCCESS =
      Pattern.compile("current timer has been disabled|timer (?:has been )?(?:cancelled|canceled|aborted|disabled)",
          Pattern.CASE_INSENSITIVE);

  private LogVerifier() {
  }

  public static LogVerdict classify(List<String> lines, Action action) {
    if (lines == null || lines.isEmpty()) {
      return LogVerdict.none();
    }
    String firstFailure = null;
    for (String raw : lines) {
      if (raw == null) {
        continue;
      }
      String cleaned = ANSI.matcher(raw).replaceAll("").trim();
      if (!cleaned.contains("[Maintenance]")) {
        continue;
      }
      if (matchesSuccess(cleaned, action)) {
        return LogVerdict.success(cleaned);
      }
      if (firstFailure == null && FAILURE.matcher(cleaned).find()) {
        firstFailure = cleaned;
      }
    }
    return firstFailure == null ? LogVerdict.none() : LogVerdict.failure(firstFailure);
  }

  private static boolean matchesSuccess(String line, Action action) {
    return switch (action) {
      case ON -> ON_SUCCESS.matcher(line).find();
      case OFF -> OFF_SUCCESS.matcher(line).find();
      case REASON -> REASON_SUCCESS.matcher(line).find();
      case START_TIMER -> START_TIMER_SUCCESS.matcher(line).find();
      case END_TIMER -> END_TIMER_SUCCESS.matcher(line).find();
      case CANCEL_TIMER -> CANCEL_TIMER_SUCCESS.matcher(line).find();
    };
  }

  public static String conciseLine(String line) {
    if (line == null) {
      return "";
    }
    String cleaned = ANSI.matcher(line).replaceAll("").replaceAll("\\s+", " ").trim();
    int index = cleaned.indexOf("[Maintenance]");
    if (index >= 0) {
      cleaned = cleaned.substring(index + "[Maintenance]".length()).trim();
    }
    return cleaned.length() <= 300 ? cleaned : cleaned.substring(0, 300) + "…";
  }
}
