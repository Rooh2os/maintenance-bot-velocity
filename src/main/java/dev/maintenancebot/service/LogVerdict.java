package dev.maintenancebot.service;

public record LogVerdict(Kind kind, String line) {
  public enum Kind {
    SUCCESS,
    FAILURE,
    NONE
  }

  public static LogVerdict none() {
    return new LogVerdict(Kind.NONE, null);
  }

  public static LogVerdict success(String line) {
    return new LogVerdict(Kind.SUCCESS, line);
  }

  public static LogVerdict failure(String line) {
    return new LogVerdict(Kind.FAILURE, line);
  }
}
