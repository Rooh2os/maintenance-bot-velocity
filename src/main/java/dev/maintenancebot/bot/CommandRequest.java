package dev.maintenancebot.bot;

import java.util.Map;

public record CommandRequest(
    String subcommand,
    Map<String, String> options,
    InteractionIdentity identity,
    DiscordResponder responder) {
  public CommandRequest {
    options = options == null ? Map.of() : Map.copyOf(options);
  }

  public String option(String name) {
    return options.get(name);
  }
}
