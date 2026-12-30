package dev.maintenancebot.bot;

import dev.maintenancebot.audit.AuditService;
import dev.maintenancebot.auth.Authorization;
import dev.maintenancebot.confirmations.ConfirmationAction;
import dev.maintenancebot.confirmations.ConfirmationIds;
import dev.maintenancebot.confirmations.ConfirmationManager;
import dev.maintenancebot.service.MaintenanceService;
import dev.maintenancebot.service.MutationResult;
import dev.maintenancebot.service.ServiceStatus;
import dev.maintenancebot.validation.Validation;
import dev.maintenancebot.validation.ValidationException;
import java.util.Objects;

/** Framework-independent command and button handler for all Maintenance actions. */
public final class InteractionController {
  private final Authorization authorization;
  private final MaintenanceService service;
  private final ConfirmationManager confirmations;
  private final AuditService audit;
  private final BotLogger logger;

  public InteractionController(
      Authorization authorization,
      MaintenanceService service,
      ConfirmationManager confirmations,
      AuditService audit,
      BotLogger logger) {
    this.authorization = Objects.requireNonNull(authorization);
    this.service = Objects.requireNonNull(service);
    this.confirmations = Objects.requireNonNull(confirmations);
    this.audit = Objects.requireNonNull(audit);
    this.logger = Objects.requireNonNull(logger);
  }

  public void handleCommand(CommandRequest request) {
    try {
      if (!authorization.isAuthorized(request.identity())) {
        request.responder().replyEphemeral(EmbedFactory.error("You are not authorized to use this bot."));
        return;
      }
      String subcommand = request.subcommand();
      if (subcommand == null) {
        request.responder().replyEphemeral(EmbedFactory.error("Unknown maintenance subcommand."));
        return;
      }
      switch (subcommand) {
        case "status" -> handleStatus(request);
        case "on" -> handleOn(request);
        case "off" -> handleOff(request);
        case "reason" -> handleReason(request);
        case "end-timer" -> handleEndTimer(request);
        case "start-timer" -> handleStartTimer(request);
        case "cancel-timer" -> handleCancelTimer(request);
        default -> request.responder().replyEphemeral(EmbedFactory.error("Unknown maintenance subcommand."));
      }
    } catch (Exception e) {
      logger.error("Failed to handle a maintenance command: " + safeError(e));
      replyError(request.responder(), "The maintenance action could not be completed.");
    }
  }

  public void handleButton(ButtonRequest request) {
    try {
      ConfirmationIds.ParsedButton parsed = ConfirmationIds.parse(request.customId());
      if (parsed == null) {
        request.responder().replyEphemeral(EmbedFactory.error("Unknown confirmation button."));
        return;
      }
      if (!authorization.isAuthorized(request.identity())) {
        request.responder().replyEphemeral(EmbedFactory.error("You are not authorized to use this bot."));
        return;
      }

      ConfirmationManager.ConsumeResult consumed = confirmations.consume(
          parsed.nonce(), request.identity().userId(), request.identity().guildId());
      switch (consumed.status()) {
        case UNKNOWN -> {
          request.responder().replyEphemeral(
              EmbedFactory.error("This confirmation is no longer valid."));
          return;
        }
        case EXPIRED -> {
          request.responder().replyEphemeral(EmbedFactory.error("This confirmation has expired."));
          return;
        }
        case FORBIDDEN -> {
          request.responder().replyEphemeral(
              EmbedFactory.error("Only the user who started this confirmation can use these buttons."));
          return;
        }
        case USED -> {
          request.responder().replyEphemeral(
              EmbedFactory.error("This confirmation has already been handled."));
          return;
        }
        case CONSUMED -> {
          // Continue below; the pending confirmation is now single-use consumed.
        }
      }

      ConfirmationManager.PendingConfirmation pending = consumed.entry();
      if (parsed.kind() == ConfirmationIds.ButtonKind.CANCEL) {
        request.responder().deferEdit();
        request.responder().editOriginal(
            EmbedFactory.cancelledConfirmation(parsed.nonce(), pending.action()));
        return;
      }

      request.responder().deferEdit();
      MutationResult result = executeConfirmedAction(pending);
      audit.record(
          request.identity(),
          pending.action().label(),
          confirmationDetail(pending.action(), pending.payload()),
          result);
      request.responder().editOriginal(
          EmbedFactory.resultForConfirmation(result, pending.action().label(), parsed.nonce()));
    } catch (Exception e) {
      logger.error("Failed to handle a maintenance button: " + safeError(e));
      replyError(request.responder(), "The maintenance action could not be completed.");
    }
  }

  private void handleStatus(CommandRequest request) {
    request.responder().deferEphemeral();
    ServiceStatus status = service.status();
    request.responder().editOriginal(EmbedFactory.status(status));
  }

  private void handleOn(CommandRequest request) {
    String reason;
    try {
      reason = Validation.parseOptionalReason(request.option("reason"));
    } catch (ValidationException e) {
      request.responder().replyEphemeral(EmbedFactory.error(e.getMessage()));
      return;
    }
    Integer onlinePlayers = currentOnlinePlayers();
    sendConfirmation(
        request,
        ConfirmationAction.ON,
        reason,
        nonce -> EmbedFactory.confirmationPrompt(ConfirmationAction.ON, reason, onlinePlayers, nonce));
  }

  private void handleOff(CommandRequest request) {
    sendConfirmation(
        request,
        ConfirmationAction.OFF,
        null,
        nonce -> EmbedFactory.confirmationPrompt(ConfirmationAction.OFF, null, null, nonce));
  }

  private void handleStartTimer(CommandRequest request) {
    String duration = request.option("duration");
    try {
      Validation.parseDurationMs(duration);
    } catch (ValidationException e) {
      request.responder().replyEphemeral(EmbedFactory.error(e.getMessage()));
      return;
    }
    Integer onlinePlayers = currentOnlinePlayers();
    sendConfirmation(
        request,
        ConfirmationAction.START_TIMER,
        duration,
        nonce -> EmbedFactory.confirmationPrompt(ConfirmationAction.START_TIMER, duration, onlinePlayers, nonce));
  }

  private void handleReason(CommandRequest request) {
    Validation.ParsedReason parsed;
    try {
      parsed = Validation.parseReasonCommand(request.option("text"));
    } catch (ValidationException e) {
      request.responder().replyEphemeral(EmbedFactory.error(e.getMessage()));
      return;
    }
    request.responder().deferEphemeral();
    MutationResult result = service.setReason(parsed.clear() ? null : parsed.text());
    String actionLabel = parsed.clear() ? "Clear maintenance reason" : "Set maintenance reason";
    String detail = parsed.clear() ? "clear reason" : "reason: " + parsed.text();
    audit.record(request.identity(), actionLabel, detail, result);
    request.responder().editOriginal(EmbedFactory.resultForCommand(result, actionLabel));
  }

  private void handleEndTimer(CommandRequest request) {
    String duration = request.option("duration");
    try {
      Validation.parseDurationMs(duration);
    } catch (ValidationException e) {
      request.responder().replyEphemeral(EmbedFactory.error(e.getMessage()));
      return;
    }
    request.responder().deferEphemeral();
    MutationResult result = service.endTimer(duration);
    audit.record(request.identity(), "Schedule maintenance end timer", "duration: " + duration, result);
    request.responder().editOriginal(
        EmbedFactory.resultForCommand(result, "Schedule maintenance end timer"));
  }

  private void handleCancelTimer(CommandRequest request) {
    request.responder().deferEphemeral();
    MutationResult result = service.cancelTimer();
    audit.record(request.identity(), "Cancel maintenance timer", null, result);
    request.responder().editOriginal(
        EmbedFactory.resultForCommand(result, "Cancel maintenance timer"));
  }

  private MutationResult executeConfirmedAction(ConfirmationManager.PendingConfirmation pending) {
    return switch (pending.action()) {
      case ON -> service.enable(pending.payload());
      case OFF -> service.disable();
      case START_TIMER -> service.startTimer(pending.payload());
    };
  }

  private String confirmationDetail(ConfirmationAction action, String payload) {
    return switch (action) {
      case ON -> payload == null ? null : "reason: " + payload;
      case OFF -> null;
      case START_TIMER -> "duration: " + payload;
    };
  }

  private Integer currentOnlinePlayers() {
    ServiceStatus status = service.status();
    return status.proxyAvailable() ? status.onlinePlayers() : null;
  }

  private void sendConfirmation(
      CommandRequest request,
      ConfirmationAction action,
      String payload,
      PromptBuilder promptBuilder) {
    String nonce = confirmations.create(
        action,
        payload,
        request.identity().userId(),
        request.identity().guildId(),
        expiredNonce -> {
          try {
            request.responder().editOriginal(EmbedFactory.expiredConfirmation(expiredNonce));
          } catch (RuntimeException e) {
            logger.warn("Failed to disable expired confirmation buttons.");
          }
        });
    BotMessage prompt = promptBuilder.build(nonce);
    try {
      request.responder().replyEphemeral(prompt);
    } catch (RuntimeException e) {
      confirmations.discard(nonce);
      throw e;
    }
  }

  @FunctionalInterface
  private interface PromptBuilder {
    BotMessage build(String nonce);
  }

  private void replyError(DiscordResponder responder, String message) {
    BotMessage error = EmbedFactory.error(message);
    try {
      responder.replyEphemeral(error);
    } catch (RuntimeException first) {
      try {
        responder.editOriginal(error);
      } catch (RuntimeException ignored) {
        // Interaction may have expired; nothing else we can do.
      }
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
