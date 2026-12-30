package dev.maintenancebot.audit;

import java.time.Instant;
import java.util.List;

public record AuditRecord(
    long actorId,
    String actorUsername,
    String action,
    String detail,
    String outcome,
    List<String> commands,
    Instant timestamp) {
  public AuditRecord {
    commands = commands == null ? List.of() : List.copyOf(commands);
  }
}
