package dev.maintenancebot.bot;

public record BotButton(String customId, String label, BotButtonStyle style, boolean disabled) {
  public BotButton withDisabled(boolean value) {
    return new BotButton(customId, label, style, value);
  }
}
