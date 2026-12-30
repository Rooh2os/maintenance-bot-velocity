package dev.maintenancebot.bot;

import dev.maintenancebot.confirmations.ConfirmationAction;
import dev.maintenancebot.confirmations.ConfirmationIds;
import dev.maintenancebot.service.MutationResult;
import dev.maintenancebot.service.MutationStatus;
import dev.maintenancebot.service.ServiceStatus;
import dev.maintenancebot.service.TimerTracker;
import dev.maintenancebot.validation.MaintenanceCommands;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Builds themed neutral/gold/purple embeds and button rows without depending on JDA. */
public final class EmbedFactory {
  public static final int THEME_GOLD = 0xF0B010;
  public static final int THEME_PURPLE = 0x502080;
  public static final String CONFIRM_LABEL = "Confirm";
  public static final String CANCEL_LABEL = "Cancel";

  private EmbedFactory() {
  }

  public static BotMessage status(ServiceStatus status) {
    List<BotField> fields = new ArrayList<>();
    boolean configOk = status.configAvailable();
    String enabled = configOk ? (Boolean.TRUE.equals(status.maintenanceEnabled()) ? "Enabled" : "Disabled") : "Unavailable";
    String reason = configOk ? displayValue(status.activeReason(), "(none)") : "Unavailable";
    String mode = configOk ? displayValue(status.activeMode(), "(not set)") : "Unavailable";
    fields.add(new BotField("Global maintenance", enabled, true));
    fields.add(new BotField("Active reason", reason, true));
    fields.add(new BotField("Active mode", mode, true));

    boolean proxyOk = status.proxyAvailable();
    String running = proxyOk
        ? (Boolean.TRUE.equals(status.proxyRunning()) ? "Running" : "Stopped")
        : "Unavailable";
    String players = proxyOk && status.onlinePlayers() != null
        ? String.valueOf(status.onlinePlayers())
        : "Unavailable";
    fields.add(new BotField("Proxy", running, true));
    fields.add(new BotField("Players online", players, true));
    fields.add(new BotField("Timer state", timerState(status), false));

    List<String> notes = new ArrayList<>();
    if (!configOk) {
      notes.add("Maintenance config status is unavailable: " + safe(status.configError()));
    }
    if (!proxyOk) {
      notes.add("Proxy status is unavailable: " + safe(status.proxyError()));
    }
    String description = notes.isEmpty() ? null : String.join("\n", notes);
    BotEmbed embed = new BotEmbed(
        THEME_GOLD,
        "Maintenance status",
        description,
        fields,
        "Source: Maintenance config.yml and Velocity proxy",
        Instant.now());
    return BotMessage.embed(embed);
  }

  private static String timerState(ServiceStatus status) {
    TimerTracker.KnownTimer known = status.knownTimer();
    if (known != null) {
      String kind = "start".equalsIgnoreCase(known.kind()) ? "Start timer" : "End timer";
      return kind + " (" + known.duration() + ") confirmed at " + known.confirmedAt();
    }
    if (status.endTimerEnd() != null) {
      return "End timer persisted in config (end=" + status.endTimerEnd() + ")";
    }
    return "No timer known to this bot since startup";
  }

  public static BotMessage confirmationPrompt(
      ConfirmationAction action,
      String payload,
      Integer onlinePlayers,
      String nonce) {
    String playerText = onlinePlayers == null ? "unavailable" : String.valueOf(onlinePlayers);
    String title;
    String description;
    List<BotField> fields = new ArrayList<>();
    switch (action) {
      case ON -> {
        title = "Confirm enabling maintenance";
        description = "Maintenance is configured to kick online players when enabled. "
            + "Current online players: " + playerText + ".";
        if (payload != null && !payload.isBlank()) {
          fields.add(new BotField("Reason", payload, false));
        }
        String commands = payload == null
            ? MaintenanceCommands.ON_GLOBAL
            : "maintenance setreason " + payload + "\n" + MaintenanceCommands.ON_GLOBAL;
        fields.add(new BotField("Command(s)", commands, false));
      }
      case OFF -> {
        title = "Confirm disabling maintenance";
        description = "This will disable global maintenance.";
        fields.add(new BotField("Command", MaintenanceCommands.OFF_GLOBAL, false));
      }
      case START_TIMER -> {
        title = "Confirm scheduling maintenance";
        description = "Maintenance will be enabled after " + payload
            + " and will kick online players when it triggers. Current online players: " + playerText + ".";
        fields.add(new BotField("Duration", payload, true));
        fields.add(new BotField("Command", "maintenance starttimer global " + payload, false));
      }
      default -> throw new IllegalArgumentException("Unsupported confirmation action.");
    }
    BotEmbed embed = new BotEmbed(
        THEME_PURPLE,
        title,
        description,
        fields,
        "Expires in 60 seconds. Only the invoking user can use these buttons.",
        null);
    return new BotMessage(List.of(embed), activeButtons(nonce));
  }

  public static BotMessage expiredConfirmation(String nonce) {
    BotEmbed embed = new BotEmbed(
        THEME_PURPLE,
        "Confirmation expired",
        "This confirmation expired after 60 seconds. No command was sent.",
        List.of(),
        null,
        null);
    return new BotMessage(List.of(embed), disabledButtons(nonce));
  }

  public static BotMessage cancelledConfirmation(String nonce, ConfirmationAction action) {
    BotEmbed embed = new BotEmbed(
        THEME_PURPLE,
        action.label() + " cancelled",
        "Cancelled. No command was sent.",
        List.of(),
        null,
        null);
    return new BotMessage(List.of(embed), disabledButtons(nonce));
  }

  public static BotMessage resultForCommand(MutationResult result, String actionLabel) {
    return BotMessage.embed(resultEmbed(result, actionLabel));
  }

  public static BotMessage resultForConfirmation(
      MutationResult result,
      String actionLabel,
      String nonce) {
    return new BotMessage(List.of(resultEmbed(result, actionLabel)), disabledButtons(nonce));
  }

  private static BotEmbed resultEmbed(MutationResult result, String actionLabel) {
    MutationStatus status = result.status();
    String statusLabel;
    int color;
    switch (status) {
      case CONFIRMED -> {
        statusLabel = "Confirmed";
        color = THEME_GOLD;
      }
      case UNVERIFIED -> {
        statusLabel = "Submitted — unverified";
        color = THEME_PURPLE;
      }
      case DRY_RUN -> {
        statusLabel = "DRY_RUN — command not sent";
        color = THEME_PURPLE;
      }
      case NO_CHANGE -> {
        statusLabel = "No change needed";
        color = THEME_PURPLE;
      }
      case FAILED -> {
        statusLabel = "Failed";
        color = THEME_PURPLE;
      }
      default -> {
        statusLabel = status.name();
        color = THEME_PURPLE;
      }
    }
    List<BotField> fields = new ArrayList<>();
    if (!result.commands().isEmpty()) {
      fields.add(new BotField("Command(s)", String.join("\n", result.commands()), false));
    }
    BotEmbed embed = new BotEmbed(
        color,
        actionLabel + " — " + statusLabel,
        result.message(),
        fields,
        null,
        null);
    return embed;
  }

  public static BotMessage error(String message) {
    BotEmbed embed = new BotEmbed(
        THEME_PURPLE,
        "Maintenance bot error",
        message,
        List.of(),
        null,
        null);
    return BotMessage.embed(embed);
  }

  private static List<BotButton> activeButtons(String nonce) {
    return List.of(
        new BotButton(ConfirmationIds.confirm(nonce), CONFIRM_LABEL, BotButtonStyle.PRIMARY, false),
        new BotButton(ConfirmationIds.cancel(nonce), CANCEL_LABEL, BotButtonStyle.SECONDARY, false));
  }

  private static List<BotButton> disabledButtons(String nonce) {
    return activeButtons(nonce).stream().map(button -> button.withDisabled(true)).toList();
  }

  private static String displayValue(String value, String fallback) {
    if (value == null || value.isBlank()) {
      return fallback;
    }
    return value;
  }

  private static String safe(String value) {
    if (value == null || value.isBlank()) {
      return "unknown error";
    }
    return value;
  }
}
