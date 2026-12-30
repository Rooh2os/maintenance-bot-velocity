package dev.maintenancebot.bot;

/**
 * Adapter boundary between the bot controller and Discord. All mutating methods acknowledge or
 * edit the interaction; errors are handled by the caller.
 */
public interface DiscordResponder {
  void deferEphemeral();

  void replyEphemeral(BotMessage message);

  void deferEdit();

  void editOriginal(BotMessage message);
}
