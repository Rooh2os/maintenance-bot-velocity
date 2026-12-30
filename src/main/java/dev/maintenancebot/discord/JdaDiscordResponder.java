package dev.maintenancebot.discord;

import dev.maintenancebot.bot.BotMessage;
import dev.maintenancebot.bot.DiscordResponder;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.interactions.InteractionHook;
import net.dv8tion.jda.api.interactions.callbacks.IMessageEditCallback;
import net.dv8tion.jda.api.interactions.callbacks.IReplyCallback;

/** JDA adapter for ephemeral slash-command replies and component edits. */
final class JdaDiscordResponder implements DiscordResponder {
  private final IReplyCallback replyCallback;
  private final IMessageEditCallback editCallback;
  private final InteractionHook hook;

  JdaDiscordResponder(SlashCommandInteractionEvent event) {
    this.replyCallback = event;
    this.editCallback = null;
    this.hook = event.getHook();
  }

  JdaDiscordResponder(ButtonInteractionEvent event) {
    this.replyCallback = event;
    this.editCallback = event;
    this.hook = event.getHook();
  }

  @Override
  public void deferEphemeral() {
    replyCallback.deferReply(true).complete();
  }

  @Override
  public void replyEphemeral(BotMessage message) {
    replyCallback.reply(JdaMessageMapper.toCreateData(message)).setEphemeral(true).complete();
  }

  @Override
  public void deferEdit() {
    if (editCallback == null) {
      throw new IllegalStateException("This interaction cannot edit an original message.");
    }
    editCallback.deferEdit().complete();
  }

  @Override
  public void editOriginal(BotMessage message) {
    hook.editOriginal(JdaMessageMapper.toEditData(message)).complete();
  }
}
