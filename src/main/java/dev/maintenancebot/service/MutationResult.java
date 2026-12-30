package dev.maintenancebot.service;

import java.util.List;

public record MutationResult(MutationStatus status, String message, List<String> commands) {
  public MutationResult {
    commands = commands == null ? List.of() : List.copyOf(commands);
  }

  public static MutationResult confirmed(String message, String... commands) {
    return new MutationResult(MutationStatus.CONFIRMED, message, List.of(commands));
  }

  public static MutationResult unverified(String message, String... commands) {
    return new MutationResult(MutationStatus.UNVERIFIED, message, List.of(commands));
  }

  public static MutationResult failed(String message, String... commands) {
    return new MutationResult(MutationStatus.FAILED, message, List.of(commands));
  }

  public static MutationResult dryRun(String message, String... commands) {
    return new MutationResult(MutationStatus.DRY_RUN, message, List.of(commands));
  }

  public static MutationResult noChange(String message) {
    return new MutationResult(MutationStatus.NO_CHANGE, message, List.of());
  }

  public boolean succeeded() {
    return status == MutationStatus.CONFIRMED;
  }
}
