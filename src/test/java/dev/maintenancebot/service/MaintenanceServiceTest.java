package dev.maintenancebot.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.maintenancebot.bot.BotLogger;
import dev.maintenancebot.config.MaintenanceState;
import dev.maintenancebot.validation.MaintenanceCommands;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class MaintenanceServiceTest {
  private static final long GUILD = 100L;
  private static final MaintenanceState DISABLED = new MaintenanceState(false, "", "", null);

  static final class RecordingLogger implements BotLogger {
    final List<String> infos = Collections.synchronizedList(new ArrayList<>());
    final List<String> warnings = Collections.synchronizedList(new ArrayList<>());
    final List<String> errors = Collections.synchronizedList(new ArrayList<>());

    @Override
    public void info(String message) {
      infos.add(message);
    }

    @Override
    public void warn(String message) {
      warnings.add(message);
    }

    @Override
    public void error(String message) {
      errors.add(message);
    }
  }

  static final class FakeLogSource implements LogSource {
    private final List<String> lines = new ArrayList<>();
    private boolean available = true;

    synchronized void append(String line) {
      lines.add(line);
    }

    synchronized void setAvailable(boolean value) {
      available = value;
    }

    @Override
    public synchronized long currentOffset() {
      return available ? lines.size() : -1L;
    }

    @Override
    public synchronized List<String> readNewMaintenanceLines(long fromOffset) {
      if (!available || fromOffset < 0 || fromOffset >= lines.size()) {
        return List.of();
      }
      return List.copyOf(lines.subList((int) fromOffset, lines.size()));
    }
  }

  static final class Harness {
    final AtomicReference<MaintenanceState> state = new AtomicReference<>(DISABLED);
    final AtomicBoolean stateUnavailable = new AtomicBoolean(false);
    final AtomicBoolean proxyRunning = new AtomicBoolean(true);
    final AtomicInteger onlinePlayers = new AtomicInteger(3);
    final AtomicReference<Exception> proxyError = new AtomicReference<>();
    final List<String> dispatched = Collections.synchronizedList(new ArrayList<>());
    final List<String> logs = Collections.synchronizedList(new ArrayList<>());
    final RecordingLogger logger = new RecordingLogger();
    final FakeLogSource logSource = new FakeLogSource();
    final TimerTracker tracker = new TimerTracker();
    final AtomicReference<Consumer<String>> dispatchHook = new AtomicReference<>(command -> {
    });
    final AtomicReference<java.util.function.Function<String, CompletableFuture<Boolean>>> dispatchOverride =
        new AtomicReference<>(null);
    final MaintenanceService service;

    Harness(boolean dryRun) {
      service = new MaintenanceService(
          () -> {
            if (stateUnavailable.get()) {
              throw new Exception("config missing");
            }
            return state.get();
          },
          () -> {
            if (proxyError.get() != null) {
              throw proxyError.get();
            }
            return new ProxyStatus(proxyRunning.get(), onlinePlayers.get());
          },
          command -> {
            dispatched.add(command);
            logs.add(command);
            var override = dispatchOverride.get();
            if (override != null) {
              return override.apply(command);
            }
            dispatchHook.get().accept(command);
            return CompletableFuture.completedFuture(true);
          },
          logSource,
          tracker,
          logger,
          new MaintenanceService.Options(dryRun, 60L, 5L, 500L));
    }
  }

  @Test
  void dryRunNeverDispatchesAndReportsWouldSendCommands() {
    Harness on = new Harness(true);
    MutationResult enable = on.service.enable(" Planned work ");
    assertEquals(MutationStatus.DRY_RUN, enable.status());
    assertEquals(List.of("maintenance setreason Planned work", MaintenanceCommands.ON_GLOBAL), enable.commands());
    assertTrue(on.dispatched.isEmpty());
    assertTrue(on.logger.infos.stream().anyMatch(line -> line.contains("[DRY_RUN]")
        && line.contains("maintenance setreason Planned work")));
    assertTrue(on.logger.infos.stream().anyMatch(line -> line.contains("maintenance on global")));

    Harness off = new Harness(true);
    off.state.set(new MaintenanceState(true, "x", "global", null));
    MutationResult disable = off.service.disable();
    assertEquals(MutationStatus.DRY_RUN, disable.status());
    assertEquals(List.of(MaintenanceCommands.OFF_GLOBAL), disable.commands());
    assertTrue(off.dispatched.isEmpty());

    Harness other = new Harness(true);
    assertEquals(MutationStatus.DRY_RUN, other.service.setReason("work").status());
    assertEquals(MutationStatus.DRY_RUN, other.service.startTimer("5m").status());
    assertEquals(MutationStatus.DRY_RUN, other.service.endTimer("5m").status());
    assertEquals(MutationStatus.DRY_RUN, other.service.cancelTimer().status());
    assertTrue(other.dispatched.isEmpty());
  }

  @Test
  void refusesMutationsWhenProxyIsStoppedOrStatusUnavailable() {
    Harness stopped = new Harness(false);
    stopped.proxyRunning.set(false);
    assertEquals(MutationStatus.FAILED, stopped.service.enable(null).status());
    assertTrue(stopped.service.enable(null).message().contains("not running"));
    assertTrue(stopped.dispatched.isEmpty());

    Harness broken = new Harness(false);
    broken.state.set(new MaintenanceState(true, "on", "global", null));
    broken.proxyError.set(new Exception("proxy status failure"));
    MutationResult result = broken.service.disable();
    assertEquals(MutationStatus.FAILED, result.status());
    assertTrue(result.message().contains("Could not check proxy status"));
    assertTrue(broken.dispatched.isEmpty());
  }

  @Test
  void refusesMutationsWhenConfigStateIsUnavailable() {
    Harness harness = new Harness(false);
    harness.stateUnavailable.set(true);

    MutationResult enable = harness.service.enable(null);
    assertEquals(MutationStatus.FAILED, enable.status());
    assertTrue(enable.message().contains("config is unavailable"));
    MutationResult disable = harness.service.disable();
    assertEquals(MutationStatus.FAILED, disable.status());
    assertTrue(disable.message().contains("config is unavailable"));
    assertTrue(harness.dispatched.isEmpty());

    ServiceStatus status = harness.service.status();
    assertFalse(status.configAvailable());
    assertTrue(status.configError().contains("config missing"));
  }

  @Test
  void duplicateStateChecksAvoidSendingCommands() {
    Harness harness = new Harness(false);
    harness.state.set(new MaintenanceState(true, "already on", "global", null));
    MutationResult enable = harness.service.enable("new");
    assertEquals(MutationStatus.NO_CHANGE, enable.status());
    assertTrue(enable.commands().isEmpty());
    assertTrue(harness.dispatched.isEmpty());

    harness.state.set(DISABLED);
    MutationResult disable = harness.service.disable();
    assertEquals(MutationStatus.NO_CHANGE, disable.status());
    assertTrue(disable.commands().isEmpty());
    assertTrue(harness.dispatched.isEmpty());
  }

  @Test
  void enableWithReasonSendsExactCommandsAndVerifiesConfig() {
    Harness harness = new Harness(false);
    harness.dispatchHook.set(command -> {
      MaintenanceState current = harness.state.get();
      if (command.startsWith("maintenance setreason ")) {
        harness.state.set(new MaintenanceState(current.enabled(), "Planned work", current.activeMode(), null));
      } else if (command.equals(MaintenanceCommands.ON_GLOBAL)) {
        harness.state.set(new MaintenanceState(true, current.activeReason(), "global", null));
      }
    });

    MutationResult result = harness.service.enable(" Planned work ");

    assertEquals(MutationStatus.CONFIRMED, result.status());
    assertTrue(result.succeeded());
    assertEquals(
        List.of("maintenance setreason Planned work", "maintenance on global"),
        harness.dispatched);
    assertEquals(harness.dispatched, result.commands());
    assertTrue(result.message().contains("config.yml confirms"));
  }

  @Test
  void enableWithoutReasonAndDisableVerifyConfigState() {
    Harness harness = new Harness(false);
    harness.state.set(new MaintenanceState(false, "old", "global", null));
    harness.dispatchHook.set(command -> {
      if (command.equals(MaintenanceCommands.ON_GLOBAL)) {
        harness.state.set(new MaintenanceState(true, "old", "global", null));
      } else if (command.equals(MaintenanceCommands.OFF_GLOBAL)) {
        harness.state.set(new MaintenanceState(false, "old", "global", null));
      }
    });

    MutationResult enabled = harness.service.enable(null);
    assertEquals(MutationStatus.CONFIRMED, enabled.status());
    assertEquals(List.of(MaintenanceCommands.ON_GLOBAL), enabled.commands());

    MutationResult disabled = harness.service.disable();
    assertEquals(MutationStatus.CONFIRMED, disabled.status());
    assertEquals(List.of(MaintenanceCommands.ON_GLOBAL, MaintenanceCommands.OFF_GLOBAL), harness.dispatched);
    assertTrue(disabled.message().contains("maintenance-enabled: false"));
  }

  @Test
  void reasonSetClearAndLogFallbackAreVerified() {
    Harness harness = new Harness(false);
    harness.state.set(new MaintenanceState(true, "old", "global", null));
    harness.dispatchHook.set(command -> {
      if (command.equals("maintenance setreason New reason")) {
        harness.state.set(new MaintenanceState(true, "New reason", "global", null));
      } else if (command.equals("maintenance setreason none")) {
        harness.state.set(new MaintenanceState(true, "", "global", null));
      }
    });

    MutationResult set = harness.service.setReason("New reason");
    assertEquals(MutationStatus.CONFIRMED, set.status());
    MutationResult cleared = harness.service.setReason(null);
    assertEquals(MutationStatus.CONFIRMED, cleared.status());
    assertEquals(
        List.of("maintenance setreason New reason", "maintenance setreason none"),
        harness.dispatched);

    Harness fallback = new Harness(false);
    fallback.state.set(new MaintenanceState(true, "old", "global", null));
    fallback.dispatchHook.set(command -> fallback.logSource.append(
        "[12:00:00 INFO] [Maintenance] Set maintenance reason to Log reason"));
    MutationResult logConfirmed = fallback.service.setReason("Log reason");
    assertEquals(MutationStatus.CONFIRMED, logConfirmed.status());
    assertTrue(logConfirmed.message().contains("plugin log"));
  }

  @Test
  void timersRequireLogConfirmationAndUpdateTracker() {
    Harness harness = new Harness(false);
    harness.dispatchHook.set(command -> {
      if (command.equals("maintenance starttimer global 5m")) {
        harness.logSource.append(
            "[12:00:00 INFO] [Maintenance] Started timer: 300000ms, maintenance will be activated");
      } else if (command.equals("maintenance endtimer global 10m")) {
        harness.logSource.append(
            "[12:00:00 INFO] [Maintenance] Started timer: 600000ms, maintenance will be deactivated");
      } else if (command.equals("maintenance aborttimer")) {
        harness.logSource.append("[12:00:00 INFO] [Maintenance] Current timer has been disabled");
      }
    });

    MutationResult start = harness.service.startTimer("5m");
    assertEquals(MutationStatus.CONFIRMED, start.status());
    assertEquals("start", harness.tracker.get().kind());
    assertEquals("5m", harness.tracker.get().duration());

    MutationResult end = harness.service.endTimer("10m");
    assertEquals(MutationStatus.CONFIRMED, end.status());
    assertEquals("end", harness.tracker.get().kind());
    assertEquals("10m", harness.tracker.get().duration());

    MutationResult cancel = harness.service.cancelTimer();
    assertEquals(MutationStatus.CONFIRMED, cancel.status());
    assertNull(harness.tracker.get());
    assertEquals(
        List.of(
            "maintenance starttimer global 5m",
            "maintenance endtimer global 10m",
            "maintenance aborttimer"),
        harness.dispatched);
  }

  @Test
  void unverifiedFailureAndDispatcherErrorsAreReportedWithoutRetry() {
    Harness unverified = new Harness(false);
    MutationResult timer = unverified.service.startTimer("5m");
    assertEquals(MutationStatus.UNVERIFIED, timer.status());
    assertNull(unverified.tracker.get());
    assertEquals(1, unverified.dispatched.size());

    Harness failedLog = new Harness(false);
    failedLog.dispatchHook.set(command ->
        failedLog.logSource.append("[12:00:00 INFO] [Maintenance] There is no timer running."));
    MutationResult failedTimer = failedLog.service.cancelTimer();
    assertEquals(MutationStatus.FAILED, failedTimer.status());
    assertTrue(failedTimer.message().contains("Maintenance plugin reported"));

    Harness failedOn = new Harness(false);
    failedOn.dispatchHook.set(command ->
        failedOn.logSource.append("[12:00:00 INFO] [Maintenance] Maintenance mode is already enabled"));
    MutationResult on = failedOn.service.enable(null);
    assertEquals(MutationStatus.FAILED, on.status());
    assertEquals(1, failedOn.dispatched.size());

    Harness unverifiedOn = new Harness(false);
    MutationResult onNoFeedback = unverifiedOn.service.enable(null);
    assertEquals(MutationStatus.UNVERIFIED, onNoFeedback.status());
    assertEquals(List.of(MaintenanceCommands.ON_GLOBAL), unverifiedOn.dispatched);

    Harness dispatchFalse = new Harness(false);
    dispatchFalse.state.set(new MaintenanceState(true, "on", "global", null));
    dispatchFalse.dispatchOverride.set(command -> CompletableFuture.completedFuture(false));
    MutationResult falseResult = dispatchFalse.service.disable();
    assertEquals(MutationStatus.FAILED, falseResult.status());
    assertTrue(falseResult.message().contains("did not recognize or execute"));

    Harness dispatchThrows = new Harness(false);
    dispatchThrows.state.set(new MaintenanceState(true, "on", "global", null));
    dispatchThrows.dispatchOverride.set(command -> CompletableFuture.failedFuture(new RuntimeException("boom")));
    MutationResult errorResult = dispatchThrows.service.disable();
    assertEquals(MutationStatus.FAILED, errorResult.status());
    assertTrue(errorResult.message().contains("Velocity command failed"));
    assertEquals(1, dispatchFalse.dispatched.size());
    assertEquals(1, dispatchThrows.dispatched.size());
  }

  @Test
  void statusReportsConfigProxyPlayersAndTimer() {
    Harness harness = new Harness(false);
    harness.state.set(new MaintenanceState(true, "reason", "global", 12345L));
    harness.onlinePlayers.set(12);
    harness.tracker.set("end", "30m");

    ServiceStatus status = harness.service.status();

    assertTrue(status.configAvailable());
    assertEquals(Boolean.TRUE, status.maintenanceEnabled());
    assertEquals("reason", status.activeReason());
    assertEquals("global", status.activeMode());
    assertEquals(12345L, status.endTimerEnd());
    assertTrue(status.proxyAvailable());
    assertEquals(Boolean.TRUE, status.proxyRunning());
    assertEquals(12, status.onlinePlayers());
    assertNotNull(status.knownTimer());
    assertEquals("end", status.knownTimer().kind());
  }

  @Test
  void mutatingActionsAreSerializedByLock() throws Exception {
    Harness harness = new Harness(false);
    CountDownLatch firstStarted = new CountDownLatch(1);
    CountDownLatch allowFirstToFinish = new CountDownLatch(1);
    AtomicInteger concurrentDispatches = new AtomicInteger();
    AtomicInteger maxConcurrent = new AtomicInteger();
    harness.dispatchOverride.set(command -> {
      int active = concurrentDispatches.incrementAndGet();
      maxConcurrent.accumulateAndGet(active, Math::max);
      if (command.equals(MaintenanceCommands.ON_GLOBAL)) {
        firstStarted.countDown();
        try {
          if (!allowFirstToFinish.await(2, TimeUnit.SECONDS)) {
            return CompletableFuture.completedFuture(false);
          }
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          return CompletableFuture.completedFuture(false);
        }
        harness.state.set(new MaintenanceState(true, "", "global", null));
      } else if (command.equals(MaintenanceCommands.OFF_GLOBAL)) {
        harness.state.set(new MaintenanceState(false, "", "global", null));
      }
      concurrentDispatches.decrementAndGet();
      return CompletableFuture.completedFuture(true);
    });

    ExecutorService executor = Executors.newFixedThreadPool(2);
    try {
      Future<MutationResult> first = executor.submit(() -> harness.service.enable(null));
      assertTrue(firstStarted.await(2, TimeUnit.SECONDS));
      Future<MutationResult> second = executor.submit(() -> harness.service.disable());
      Thread.sleep(80L);
      assertFalse(second.isDone());
      assertEquals(1, harness.dispatched.size());

      allowFirstToFinish.countDown();
      assertEquals(MutationStatus.CONFIRMED, first.get(2, TimeUnit.SECONDS).status());
      assertEquals(MutationStatus.CONFIRMED, second.get(2, TimeUnit.SECONDS).status());
      assertEquals(1, maxConcurrent.get());
      assertEquals(
          List.of(MaintenanceCommands.ON_GLOBAL, MaintenanceCommands.OFF_GLOBAL),
          harness.dispatched);
    } finally {
      allowFirstToFinish.countDown();
      executor.shutdownNow();
    }
  }
}
