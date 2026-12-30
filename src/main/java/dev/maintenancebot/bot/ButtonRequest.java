package dev.maintenancebot.bot;

public record ButtonRequest(
    String customId,
    InteractionIdentity identity,
    DiscordResponder responder) {
}
