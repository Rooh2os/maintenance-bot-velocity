package dev.maintenancebot.bot;

import java.util.List;

public record BotMessage(List<BotEmbed> embeds, List<BotButton> buttons) {
  public BotMessage {
    embeds = embeds == null ? List.of() : List.copyOf(embeds);
    buttons = buttons == null ? List.of() : List.copyOf(buttons);
  }

  public static BotMessage embed(BotEmbed embed) {
    return new BotMessage(List.of(embed), List.of());
  }

  public BotMessage withDisabledButtons() {
    return new BotMessage(embeds, buttons.stream().map(button -> button.withDisabled(true)).toList());
  }
}
