package dev.maintenancebot.discord;

import dev.maintenancebot.bot.BotButton;
import dev.maintenancebot.bot.BotButtonStyle;
import dev.maintenancebot.bot.BotEmbed;
import dev.maintenancebot.bot.BotField;
import dev.maintenancebot.bot.BotMessage;
import java.util.ArrayList;
import java.util.List;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.components.MessageTopLevelComponent;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.actionrow.ActionRowChildComponent;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.utils.messages.MessageCreateBuilder;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import net.dv8tion.jda.api.utils.messages.MessageEditBuilder;
import net.dv8tion.jda.api.utils.messages.MessageEditData;

/** Converts framework-independent messages into JDA payloads. */
final class JdaMessageMapper {
  private JdaMessageMapper() {
  }

  static MessageCreateData toCreateData(BotMessage message) {
    return new MessageCreateBuilder()
        .addEmbeds(toEmbeds(message))
        .addComponents(toComponents(message))
        .build();
  }

  static MessageEditData toEditData(BotMessage message) {
    return new MessageEditBuilder()
        .setReplace(true)
        .setEmbeds(toEmbeds(message))
        .setComponents(toComponents(message))
        .build();
  }

  static MessageEmbed toEmbed(BotEmbed embed) {
    EmbedBuilder builder = new EmbedBuilder().setColor(embed.color());
    if (embed.title() != null && !embed.title().isBlank()) {
      builder.setTitle(embed.title());
    }
    if (embed.description() != null && !embed.description().isBlank()) {
      builder.setDescription(embed.description());
    }
    for (BotField field : embed.fields()) {
      builder.addField(field.name(), field.value(), field.inline());
    }
    if (embed.footer() != null && !embed.footer().isBlank()) {
      builder.setFooter(embed.footer());
    }
    if (embed.timestamp() != null) {
      builder.setTimestamp(embed.timestamp());
    }
    return builder.build();
  }

  private static List<MessageEmbed> toEmbeds(BotMessage message) {
    List<MessageEmbed> embeds = new ArrayList<>();
    for (BotEmbed embed : message.embeds()) {
      embeds.add(toEmbed(embed));
    }
    return embeds;
  }

  private static List<MessageTopLevelComponent> toComponents(BotMessage message) {
    if (message.buttons().isEmpty()) {
      return List.of();
    }
    List<ActionRowChildComponent> buttons = new ArrayList<>();
    for (BotButton button : message.buttons()) {
      Button mapped = Button.of(jdaStyle(button.style()), button.customId(), button.label())
          .withDisabled(button.disabled());
      buttons.add(mapped);
    }
    return List.of(ActionRow.of(buttons));
  }

  private static net.dv8tion.jda.api.components.buttons.ButtonStyle jdaStyle(BotButtonStyle style) {
    return switch (style) {
      case PRIMARY -> net.dv8tion.jda.api.components.buttons.ButtonStyle.PRIMARY;
      case SECONDARY -> net.dv8tion.jda.api.components.buttons.ButtonStyle.SECONDARY;
      case SUCCESS -> net.dv8tion.jda.api.components.buttons.ButtonStyle.SUCCESS;
      case DANGER -> net.dv8tion.jda.api.components.buttons.ButtonStyle.DANGER;
    };
  }
}
