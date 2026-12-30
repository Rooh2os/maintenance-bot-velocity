package dev.maintenancebot.audit;

import dev.maintenancebot.bot.BotLogger;
import dev.maintenancebot.bot.InteractionIdentity;
import dev.maintenancebot.service.MutationResult;
import java.time.Instant;
import java.util.Locale;

/** Posts one audit record for every attempted mutating Maintenance action when a channel is set. */
public final class AuditService {
  private final AuditSink sink;
  private final BotLogger logger;

  public AuditService(AuditSink sink, BotLogger logger) {
    this.sink = sink;
    this.logger = logger;
  }

  public void record(InteractionIdentity actor, String action, String detail, MutationResult result) {
    if (sink == null) {
      return;
    }
    String outcome = result.status().name().toLowerCase(Locale.ROOT) + " — " + result.message();
    if (outcome.length() > 1000) {
      outcome = outcome.substring(0, 1000) + "…";
    }
    AuditRecord record = new AuditRecord(
        actor.userId(),
        actor.username(),
        action,
        detail,
        outcome,
        result.commands(),
        Instant.now());
    try {
      sink.send(record);
    } catch (Exception e) {
      logger.warn("Failed to post an audit message to the configured audit channel.");
    }
  }
}
