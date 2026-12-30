package dev.maintenancebot.service;

import dev.maintenancebot.bot.BotLogger;
import dev.maintenancebot.config.MaintenanceState;
import dev.maintenancebot.validation.MaintenanceCommands;
import dev.maintenancebot.validation.Validation;
import dev.maintenancebot.validation.ValidationException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;

/**
 * Serializes all mutating Maintenance action sequences. Commands go through Velocity's command
 * dispatcher and are verified from the Maintenance config/log files (read-only).
 */
public final class MaintenanceService {
  public record Options(
      boolean dryRun,
      long verifyTimeoutMs,
      long pollIntervalMs,
      long dispatchTimeoutMs) {
    public static Options defaults(boolean dryRun) {
      return new Options(dryRun, 3000L, 200L, 5000L);
    }

    public Options {
      if (verifyTimeoutMs < 0 || pollIntervalMs <= 0 || dispatchTimeoutMs <= 0) {
        throw new IllegalArgumentException("Timing options must be non-negative/positive.");
      }
    }
  }

  private record StateRead(boolean ok, MaintenanceState state, String error) {
  }

  private record DispatchOutcome(boolean ok, String message) {
  }

  private final MaintenanceStateReader stateReader;
  private final ProxyStatusProvider statusProvider;
  private final CommandDispatcher dispatcher;
  private final LogSource logSource;
  private final TimerTracker timerTracker;
  private final BotLogger logger;
  private final Options options;
  private final ReentrantLock mutationLock = new ReentrantLock();

  public MaintenanceService(
      MaintenanceStateReader stateReader,
      ProxyStatusProvider statusProvider,
      CommandDispatcher dispatcher,
      LogSource logSource,
      TimerTracker timerTracker,
      BotLogger logger,
      Options options) {
    this.stateReader = stateReader;
    this.statusProvider = statusProvider;
    this.dispatcher = dispatcher;
    this.logSource = logSource;
    this.timerTracker = timerTracker;
    this.logger = logger;
    this.options = options;
  }

  public ServiceStatus status() {
    StateRead stateRead = readStateSafe();
    boolean proxyAvailable = false;
    String proxyError = null;
    Boolean proxyRunning = null;
    Integer onlinePlayers = null;
    try {
      ProxyStatus proxyStatus = statusProvider.getStatus();
      if (proxyStatus != null) {
        proxyAvailable = true;
        proxyRunning = proxyStatus.running();
        onlinePlayers = proxyStatus.onlinePlayers();
      }
    } catch (Exception e) {
      proxyError = shortError(e);
    }
    return new ServiceStatus(
        stateRead.ok(),
        stateRead.error(),
        stateRead.ok() ? stateRead.state().enabled() : null,
        stateRead.ok() ? stateRead.state().activeReason() : null,
        stateRead.ok() ? stateRead.state().activeMode() : null,
        stateRead.ok() ? stateRead.state().endTimerEnd() : null,
        proxyAvailable,
        proxyError,
        proxyRunning,
        onlinePlayers,
        timerTracker.get());
  }

  public MutationResult enable(String reasonOrNull) {
    String normalizedReason = null;
    String setCmd = null;
    if (reasonOrNull != null) {
      try {
        normalizedReason = Validation.normalizeReason(reasonOrNull);
        setCmd = MaintenanceCommands.setReason(normalizedReason);
      } catch (ValidationException e) {
        return MutationResult.failed(e.getMessage());
      }
    }
    String onCmd = MaintenanceCommands.ON_GLOBAL;
    String validatedSetCmd = setCmd;
    String expectedReason = normalizedReason;
    return withLock(() -> enableLocked(expectedReason, validatedSetCmd, onCmd));
  }

  public MutationResult disable() {
    return withLock(this::disableLocked);
  }

  public MutationResult setReason(String reasonOrNull) {
    String normalizedReason;
    String command;
    try {
      normalizedReason = reasonOrNull == null
          ? null
          : Validation.normalizeReason(reasonOrNull);
      command = MaintenanceCommands.setReason(normalizedReason);
    } catch (ValidationException e) {
      return MutationResult.failed(e.getMessage());
    }
    return withLock(() -> setReasonLocked(normalizedReason, command));
  }

  public MutationResult startTimer(String duration) {
    String command;
    try {
      command = MaintenanceCommands.startTimer(duration);
    } catch (ValidationException e) {
      return MutationResult.failed(e.getMessage());
    }
    return withLock(() -> timerLocked(LogVerifier.Action.START_TIMER, duration, command,
        "Maintenance start timer scheduled and confirmed by the Maintenance plugin log."));
  }

  public MutationResult endTimer(String duration) {
    String command;
    try {
      command = MaintenanceCommands.endTimer(duration);
    } catch (ValidationException e) {
      return MutationResult.failed(e.getMessage());
    }
    return withLock(() -> timerLocked(LogVerifier.Action.END_TIMER, duration, command,
        "Maintenance end timer scheduled and confirmed by the Maintenance plugin log."));
  }

  public MutationResult cancelTimer() {
    String command = MaintenanceCommands.ABORT_TIMER;
    return withLock(() -> timerLocked(LogVerifier.Action.CANCEL_TIMER, null, command,
        "Maintenance timer cancelled and confirmed by the Maintenance plugin log."));
  }

  private MutationResult withLock(java.util.function.Supplier<MutationResult> task) {
    mutationLock.lock();
    try {
      return task.get();
    } finally {
      mutationLock.unlock();
    }
  }

  private MutationResult enableLocked(String reason, String setCmd, String onCmd) {
    StateRead current = readStateSafe();
    if (current.ok() && current.state().enabled()) {
      return MutationResult.noChange("Maintenance is already enabled. No command was sent.");
    }
    if (options.dryRun()) {
      if (setCmd != null) {
        logger.info("[DRY_RUN] Would execute Velocity command: " + setCmd);
        logger.info("[DRY_RUN] Would execute Velocity command: " + onCmd);
        return MutationResult.dryRun(
            "DRY_RUN=true — no commands were executed. Would send `" + setCmd + "`, then `" + onCmd + "`.",
            setCmd, onCmd);
      }
      logger.info("[DRY_RUN] Would execute Velocity command: " + onCmd);
      return MutationResult.dryRun(
          "DRY_RUN=true — no command was executed. Would send `" + onCmd + "`.", onCmd);
    }
    if (!current.ok()) {
      return MutationResult.failed(
          "Maintenance config is unavailable, so the current state cannot be checked. Refusing to enable maintenance.");
    }
    MutationResult proxyFailure = checkProxy("enable maintenance");
    if (proxyFailure != null) {
      return proxyFailure;
    }

    long logOffset = captureLogOffset();
    List<String> sent = new ArrayList<>();
    if (setCmd != null) {
      sent.add(setCmd);
      DispatchOutcome setOutcome = dispatch(setCmd);
      if (!setOutcome.ok()) {
        return MutationResult.failed(setOutcome.message(), sent.toArray(String[]::new));
      }
    }
    sent.add(onCmd);
    DispatchOutcome onOutcome = dispatch(onCmd);
    if (!onOutcome.ok()) {
      return MutationResult.failed(onOutcome.message(), sent.toArray(String[]::new));
    }

    Predicate<MaintenanceState> expected = state ->
        state.enabled() && (reason == null || state.activeReason().equals(reason));
    if (pollState(expected) != null) {
      String message = reason == null
          ? "Maintenance enabled; config.yml confirms maintenance-enabled: true."
          : "Maintenance enabled and reason set; config.yml confirms the new state.";
      return MutationResult.confirmed(message, sent.toArray(String[]::new));
    }

    LogVerdict verdict = classifyLogOnce(logOffset, LogVerifier.Action.ON);
    if (verdict.kind() == LogVerdict.Kind.FAILURE) {
      return MutationResult.failed(
          "Maintenance plugin reported: " + LogVerifier.conciseLine(verdict.line()),
          sent.toArray(String[]::new));
    }
    return MutationResult.unverified(
        "Command submitted, but Maintenance config did not confirm the expected state within the verification window.",
        sent.toArray(String[]::new));
  }

  private MutationResult disableLocked() {
    StateRead current = readStateSafe();
    if (current.ok() && !current.state().enabled()) {
      return MutationResult.noChange("Maintenance is already disabled. No command was sent.");
    }
    String offCmd = MaintenanceCommands.OFF_GLOBAL;
    if (options.dryRun()) {
      logger.info("[DRY_RUN] Would execute Velocity command: " + offCmd);
      return MutationResult.dryRun(
          "DRY_RUN=true — no command was executed. Would send `" + offCmd + "`.", offCmd);
    }
    if (!current.ok()) {
      return MutationResult.failed(
          "Maintenance config is unavailable, so the current state cannot be checked. Refusing to disable maintenance.");
    }
    MutationResult proxyFailure = checkProxy("disable maintenance");
    if (proxyFailure != null) {
      return proxyFailure;
    }

    long logOffset = captureLogOffset();
    DispatchOutcome outcome = dispatch(offCmd);
    if (!outcome.ok()) {
      return MutationResult.failed(outcome.message(), offCmd);
    }
    if (pollState(state -> !state.enabled()) != null) {
      return MutationResult.confirmed(
          "Maintenance disabled; config.yml confirms maintenance-enabled: false.", offCmd);
    }

    LogVerdict verdict = classifyLogOnce(logOffset, LogVerifier.Action.OFF);
    if (verdict.kind() == LogVerdict.Kind.FAILURE) {
      return MutationResult.failed(
          "Maintenance plugin reported: " + LogVerifier.conciseLine(verdict.line()), offCmd);
    }
    return MutationResult.unverified(
        "Command submitted, but Maintenance config did not confirm maintenance-enabled: false within the verification window.",
        offCmd);
  }

  private MutationResult setReasonLocked(String reasonOrNull, String command) {
    if (options.dryRun()) {
      logger.info("[DRY_RUN] Would execute Velocity command: " + command);
      return MutationResult.dryRun(
          "DRY_RUN=true — no command was executed. Would send `" + command + "`.", command);
    }
    MutationResult proxyFailure = checkProxy("change the maintenance reason");
    if (proxyFailure != null) {
      return proxyFailure;
    }

    long logOffset = captureLogOffset();
    DispatchOutcome outcome = dispatch(command);
    if (!outcome.ok()) {
      return MutationResult.failed(outcome.message(), command);
    }

    Predicate<MaintenanceState> expected = reasonOrNull == null
        ? state -> isReasonCleared(state.activeReason())
        : state -> state.activeReason().equals(reasonOrNull);
    if (pollState(expected) != null) {
      String message = reasonOrNull == null
          ? "Maintenance reason cleared; config.yml confirms it is empty."
          : "Maintenance reason set; config.yml confirms the new reason.";
      return MutationResult.confirmed(message, command);
    }

    LogVerdict verdict = classifyLogOnce(logOffset, LogVerifier.Action.REASON);
    if (verdict.kind() == LogVerdict.Kind.SUCCESS) {
      String message = reasonOrNull == null
          ? "Maintenance reason cleared; confirmed by the Maintenance plugin log."
          : "Maintenance reason set; confirmed by the Maintenance plugin log.";
      return MutationResult.confirmed(message, command);
    }
    if (verdict.kind() == LogVerdict.Kind.FAILURE) {
      return MutationResult.failed(
          "Maintenance plugin reported: " + LogVerifier.conciseLine(verdict.line()), command);
    }
    return MutationResult.unverified(
        "Command submitted, but neither config.yml nor the Maintenance plugin log confirmed the reason change.",
        command);
  }

  private MutationResult timerLocked(
      LogVerifier.Action action,
      String duration,
      String command,
      String confirmedMessage) {
    if (options.dryRun()) {
      logger.info("[DRY_RUN] Would execute Velocity command: " + command);
      return MutationResult.dryRun(
          "DRY_RUN=true — no command was executed. Would send `" + command + "`.", command);
    }
    MutationResult proxyFailure = checkProxy("change the maintenance timer");
    if (proxyFailure != null) {
      return proxyFailure;
    }

    long logOffset = captureLogOffset();
    DispatchOutcome outcome = dispatch(command);
    if (!outcome.ok()) {
      return MutationResult.failed(outcome.message(), command);
    }

    LogVerdict verdict = pollLog(action, logOffset);
    if (verdict.kind() == LogVerdict.Kind.SUCCESS) {
      switch (action) {
        case START_TIMER -> timerTracker.set("start", duration);
        case END_TIMER -> timerTracker.set("end", duration);
        case CANCEL_TIMER -> timerTracker.clear();
        default -> {
        }
      }
      return MutationResult.confirmed(confirmedMessage, command);
    }
    if (verdict.kind() == LogVerdict.Kind.FAILURE) {
      return MutationResult.failed(
          "Maintenance plugin reported: " + LogVerifier.conciseLine(verdict.line()), command);
    }
    return MutationResult.unverified(
        "Command submitted, but no confirming [Maintenance] log line appeared within the verification window.",
        command);
  }

  private MutationResult checkProxy(String actionDescription) {
    ProxyStatus proxyStatus;
    try {
      proxyStatus = statusProvider.getStatus();
    } catch (Exception e) {
      return MutationResult.failed("Could not check proxy status: " + shortError(e));
    }
    if (proxyStatus == null || !proxyStatus.running()) {
      return MutationResult.failed(
          "Velocity proxy is not running; refusing to " + actionDescription + ".");
    }
    return null;
  }

  private StateRead readStateSafe() {
    try {
      MaintenanceState state = stateReader.read();
      if (state == null) {
        return new StateRead(false, null, "Maintenance config returned no state.");
      }
      return new StateRead(true, state, null);
    } catch (Exception e) {
      return new StateRead(false, null, shortError(e));
    }
  }

  private MaintenanceState pollState(Predicate<MaintenanceState> predicate) {
    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(options.verifyTimeoutMs());
    while (true) {
      try {
        MaintenanceState state = stateReader.read();
        if (state != null && predicate.test(state)) {
          return state;
        }
      } catch (Exception ignored) {
        // Keep polling until the verification deadline; status is reported as unverified if absent.
      }
      long remaining = deadline - System.nanoTime();
      if (remaining <= 0L || Thread.currentThread().isInterrupted()) {
        return null;
      }
      long interval = TimeUnit.MILLISECONDS.toNanos(options.pollIntervalMs());
      sleepNanos(Math.min(interval, remaining));
    }
  }

  private LogVerdict pollLog(LogVerifier.Action action, long fromOffset) {
    if (fromOffset < 0L) {
      return LogVerdict.none();
    }
    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(options.verifyTimeoutMs());
    while (true) {
      List<String> lines = readLogSafe(fromOffset);
      LogVerdict verdict = LogVerifier.classify(lines, action);
      if (verdict.kind() != LogVerdict.Kind.NONE) {
        return verdict;
      }
      long remaining = deadline - System.nanoTime();
      if (remaining <= 0L || Thread.currentThread().isInterrupted()) {
        return LogVerdict.none();
      }
      long interval = TimeUnit.MILLISECONDS.toNanos(options.pollIntervalMs());
      sleepNanos(Math.min(interval, remaining));
    }
  }

  private LogVerdict classifyLogOnce(long fromOffset, LogVerifier.Action action) {
    if (fromOffset < 0L) {
      return LogVerdict.none();
    }
    return LogVerifier.classify(readLogSafe(fromOffset), action);
  }

  private long captureLogOffset() {
    try {
      return logSource.currentOffset();
    } catch (RuntimeException e) {
      return -1L;
    }
  }

  private List<String> readLogSafe(long fromOffset) {
    try {
      List<String> lines = logSource.readNewMaintenanceLines(fromOffset);
      return lines == null ? List.of() : lines;
    } catch (RuntimeException e) {
      return List.of();
    }
  }

  private DispatchOutcome dispatch(String command) {
    try {
      CompletableFuture<Boolean> future = dispatcher.dispatch(command);
      if (future == null) {
        return new DispatchOutcome(false, "Velocity command dispatcher returned no result.");
      }
      Boolean result = future.get(options.dispatchTimeoutMs(), TimeUnit.MILLISECONDS);
      if (Boolean.TRUE.equals(result)) {
        return new DispatchOutcome(true, null);
      }
      return new DispatchOutcome(false, "Velocity did not recognize or execute the Maintenance command.");
    } catch (TimeoutException e) {
      return new DispatchOutcome(
          false,
          String.format(
              Locale.ROOT,
              "Velocity command dispatch timed out after %d ms; the command may or may not have been applied.",
              options.dispatchTimeoutMs()));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return new DispatchOutcome(false, "Interrupted while waiting for Velocity command dispatch.");
    } catch (ExecutionException e) {
      return new DispatchOutcome(false, "Velocity command failed: " + shortError(e.getCause()));
    } catch (RuntimeException e) {
      return new DispatchOutcome(false, "Velocity command failed: " + shortError(e));
    }
  }

  private static void sleepNanos(long nanos) {
    try {
      TimeUnit.NANOSECONDS.sleep(nanos);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static boolean isReasonCleared(String reason) {
    if (reason == null) {
      return true;
    }
    String cleaned = reason.strip().toLowerCase(Locale.ROOT);
    return cleaned.isEmpty() || cleaned.equals("none") || cleaned.equals("-");
  }

  private static String shortError(Throwable error) {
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
