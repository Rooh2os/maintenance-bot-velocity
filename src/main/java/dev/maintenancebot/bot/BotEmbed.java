package dev.maintenancebot.bot;

import java.time.Instant;
import java.util.List;

public record BotEmbed(
    int color,
    String title,
    String description,
    List<BotField> fields,
    String footer,
    Instant timestamp) {

  public BotEmbed {
    fields = fields == null ? List.of() : List.copyOf(fields);
  }
}
