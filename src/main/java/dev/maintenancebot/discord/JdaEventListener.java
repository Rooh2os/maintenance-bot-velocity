package dev.maintenancebot.discord;

import dev.maintenancebot.bot.ButtonRequest;
import dev.maintenancebot.bot.BotLogger;
import dev.maintenancebot.bot.CommandDefinitions;
import dev.maintenancebot.bot.CommandRequest;
import dev.maintenancebot.bot.EmbedFactory;
import dev.maintenancebot.bot.InteractionController;
import dev.maintenancebot.bot.InteractionIdentity;
import dev.maintenancebot.config.BotConfig;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.events.interaction.GenericInteractionCreateEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.events.session.ReadyEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.OptionMapping;
import net.dv8tion.jda.api.interactions.commands.OptionType;

/** Bridges JDA gateway events to the framework-independent interaction controller. */
public final class JdaEventListener extends ListenerAdapter {
  private final InteractionController controller;
  private final BotConfig config;
  private final BotLogger logger;
  private final ExecutorService executor;

  public JdaEventListener(
      InteractionController controller,
      BotConfig config,
      BotLogger logger,
      ExecutorService executor) {
    this.controller = controller;
    this.config = config;
    this.logger = logger;
    this.executor = executor;
  }

  @Override
  public void onReady(ReadyEvent event) {
    Guild guild = event.getJDA().getGuildById(config.discordGuildId());
    if (guild == null) {
      logger.error("Configured Discord guild is not available to the bot; commands were not registered.");
      return;
    }
    try {
      guild.updateCommands()
          .addCommands(CommandDefinitions.definitions())
          .queue(
              commands -> logger.info("Registered " + commands.size() + " guild slash command(s)."),
              error -> logger.warn("Failed to register guild slash commands: " + safeError(error)));
    } catch (RuntimeException e) {
      logger.warn("Failed to register guild slash commands: " + safeError(e));
    }
  }

  @Override
  public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
    submit(() -> handleSlashCommand(event));
  }

  @Override
  public void onButtonInteraction(ButtonInteractionEvent event) {
    submit(() -> handleButton(event));
  }

  private void handleSlashCommand(SlashCommandInteractionEvent event) {
    JdaDiscordResponder responder = new JdaDiscordResponder(event);
    try {
      InteractionIdentity identity = resolveIdentity(event);
      if (identity == null) {
        responder.replyEphemeral(EmbedFactory.error("Could not resolve your Discord identity."));
        return;
      }
      Map<String, String> options = new HashMap<>();
      for (OptionMapping option : event.getOptions()) {
        if (option.getType() == OptionType.STRING) {
          options.put(option.getName(), option.getAsString());
        }
      }
      CommandRequest request = new CommandRequest(
          event.getSubcommandName(),
          options,
          identity,
          responder);
      controller.handleCommand(request);
    } catch (Exception e) {
      logger.error("Failed to process a slash command interaction: " + safeError(e));
      try {
        responder.replyEphemeral(EmbedFactory.error("The maintenance action could not be completed."));
      } catch (RuntimeException ignored) {
        // The interaction may already have been acknowledged or expired.
      }
    }
  }

  private void handleButton(ButtonInteractionEvent event) {
    JdaDiscordResponder responder = new JdaDiscordResponder(event);
    try {
      InteractionIdentity identity = resolveIdentity(event);
      if (identity == null) {
        responder.replyEphemeral(EmbedFactory.error("Could not resolve your Discord identity."));
        return;
      }
      controller.handleButton(new ButtonRequest(event.getComponentId(), identity, responder));
    } catch (Exception e) {
      logger.error("Failed to process a button interaction: " + safeError(e));
      try {
        responder.replyEphemeral(EmbedFactory.error("The maintenance action could not be completed."));
      } catch (RuntimeException ignored) {
        // The interaction may already have been acknowledged or expired.
      }
    }
  }

  private InteractionIdentity resolveIdentity(GenericInteractionCreateEvent event) {
    User user = event.getUser();
    if (user == null) {
      return null;
    }
    Guild guild = event.isFromGuild() ? event.getGuild() : null;
    Member member = event.getMember();
    if (member == null && guild != null) {
      try {
        member = guild.retrieveMemberById(user.getIdLong()).complete();
      } catch (RuntimeException ignored) {
        // Authorization will fail closed when the member/roles cannot be resolved.
      }
    }
    Set<Long> roleIds = new HashSet<>();
    if (member != null) {
      for (Role role : member.getRoles()) {
        roleIds.add(role.getIdLong());
      }
    }
    Long guildId = guild == null ? null : guild.getIdLong();
    return new InteractionIdentity(user.getIdLong(), user.getName(), guildId, roleIds);
  }

  private void submit(Runnable task) {
    try {
      executor.execute(() -> {
        try {
          task.run();
        } catch (RuntimeException e) {
          logger.error("Unhandled interaction task error: " + safeError(e));
        }
      });
    } catch (RejectedExecutionException e) {
      logger.warn("Interaction ignored because the bot is shutting down.");
    }
  }

  private static String safeError(Throwable error) {
    if (error == null) {
      return "unknown error";
    }
    String message = error.getMessage();
    if (message == null || message.isBlank()) {
      return error.getClass().getSimpleName();
    }
    String cleaned = message.replaceAll("\\s+", " ").strip();
    return cleaned.length() <= 200 ? cleaned : cleaned.substring(0, 200) + "…";
  }
}
