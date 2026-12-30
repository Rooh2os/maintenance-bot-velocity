package dev.maintenancebot.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.maintenancebot.bot.BotLogger;
import dev.maintenancebot.bot.InteractionIdentity;
import dev.maintenancebot.service.MutationResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AuditServiceTest {
  @Test
  void recordsActorActionDetailOutcomeCommandsAndUtcTimestamp() {
    List<AuditRecord> records = new ArrayList<>();
    AuditService service = new AuditService(records::add, BotLogger.NOOP);
    InteractionIdentity actor = new InteractionIdentity(42L, "alice", 100L, Set.of(10L));

    service.record(
        actor,
        "Enable maintenance",
        "reason: Planned work",
        MutationResult.confirmed("Done", "maintenance on global"));

    assertEquals(1, records.size());
    AuditRecord record = records.get(0);
    assertEquals(42L, record.actorId());
    assertEquals("alice", record.actorUsername());
    assertEquals("Enable maintenance", record.action());
    assertEquals("reason: Planned work", record.detail());
    assertTrue(record.outcome().startsWith("confirmed"));
    assertEquals(List.of("maintenance on global"), record.commands());
    assertNotNull(record.timestamp());
  }

  @Test
  void auditSinkFailureIsLoggedWithoutThrowing() {
    List<String> warnings = new ArrayList<>();
    BotLogger logger = new BotLogger() {
      @Override
      public void info(String message) {
      }

      @Override
      public void warn(String message) {
        warnings.add(message);
      }

      @Override
      public void error(String message) {
      }
    };
    AuditService service = new AuditService(record -> {
      throw new IllegalStateException("channel unavailable");
    }, logger);
    InteractionIdentity actor = new InteractionIdentity(42L, "alice", 100L, Set.of());

    service.record(actor, "Disable maintenance", null, MutationResult.failed("No proxy"));

    assertEquals(1, warnings.size());
    assertTrue(warnings.get(0).contains("audit message"));
  }

  @Test
  void nullSinkDoesNotAudit() {
    AuditService service = new AuditService(null, BotLogger.NOOP);
    service.record(
        new InteractionIdentity(42L, "alice", 100L, Set.of()),
        "Cancel maintenance timer",
        null,
        MutationResult.noChange("No timer"));
  }
}
