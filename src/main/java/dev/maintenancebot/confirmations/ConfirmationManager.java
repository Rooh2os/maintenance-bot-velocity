package dev.maintenancebot.confirmations;

import dev.maintenancebot.bot.BotLogger;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Tracks ephemeral confirmation prompts. Nonces are random, single-use, owner-bound, guild-bound,
 * and expire after a fixed TTL. Callbacks disable the original message's buttons on expiry.
 */
public final class ConfirmationManager implements AutoCloseable {
  public enum ConsumeStatus {
    CONSUMED,
    UNKNOWN,
    FORBIDDEN,
    USED,
    EXPIRED
  }

  public record PendingConfirmation(
      String nonce,
      ConfirmationAction action,
      String payload,
      long userId,
      Long guildId,
      long createdAt,
      long expiresAt) {
  }

  public record ConsumeResult(ConsumeStatus status, PendingConfirmation entry) {
  }

  private enum State {
    ACTIVE,
    CONSUMED,
    EXPIRED
  }

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final long RETENTION_MILLIS = 5 * 60 * 1000L;

  private final Duration ttl;
  private final LongSupplier clock;
  private final ScheduledExecutorService scheduler;
  private final boolean ownsScheduler;
  private final BotLogger logger;
  private final Map<String, Entry> entries = new HashMap<>();

  private static final class Entry {
    final PendingConfirmation snapshot;
    final Consumer<String> onExpire;
    State state = State.ACTIVE;
    ScheduledFuture<?> expiryFuture;
    ScheduledFuture<?> cleanupFuture;

    Entry(PendingConfirmation snapshot, Consumer<String> onExpire) {
      this.snapshot = snapshot;
      this.onExpire = onExpire;
    }
  }

  public ConfirmationManager() {
    this(Duration.ofSeconds(60), System::currentTimeMillis, BotLogger.NOOP);
  }

  public ConfirmationManager(Duration ttl, LongSupplier clock, BotLogger logger) {
    this.ttl = Objects.requireNonNull(ttl);
    if (ttl.isNegative() || ttl.isZero()) {
      throw new IllegalArgumentException("Confirmation TTL must be positive.");
    }
    this.clock = Objects.requireNonNull(clock);
    this.logger = Objects.requireNonNull(logger);
    this.scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
      Thread thread = new Thread(runnable, "maintenance-confirmation-expiry");
      thread.setDaemon(true);
      return thread;
    });
    this.ownsScheduler = true;
  }

  public Duration ttl() {
    return ttl;
  }

  public String create(
      ConfirmationAction action,
      String payload,
      long userId,
      Long guildId,
      Consumer<String> onExpire) {
    Objects.requireNonNull(action);
    long now = clock.getAsLong();
    String nonce;
    Entry entry;
    synchronized (this) {
      do {
        nonce = randomNonce();
      } while (entries.containsKey(nonce));
      PendingConfirmation snapshot = new PendingConfirmation(
          nonce, action, payload, userId, guildId, now, now + ttl.toMillis());
      entry = new Entry(snapshot, onExpire);
      entries.put(nonce, entry);
      String scheduledNonce = nonce;
      entry.expiryFuture = scheduler.schedule(
          () -> expire(scheduledNonce), Math.max(1L, ttl.toMillis()), TimeUnit.MILLISECONDS);
    }
    return nonce;
  }

  public ConsumeResult consume(String nonce, long userId, Long guildId) {
    Consumer<String> expiryCallback = null;
    ConsumeResult result;
    synchronized (this) {
      Entry entry = entries.get(nonce);
      if (entry == null) {
        return new ConsumeResult(ConsumeStatus.UNKNOWN, null);
      }
      PendingConfirmation pending = entry.snapshot;
      if (pending.userId() != userId || !Objects.equals(pending.guildId(), guildId)) {
        return new ConsumeResult(ConsumeStatus.FORBIDDEN, null);
      }
      if (entry.state == State.CONSUMED) {
        return new ConsumeResult(ConsumeStatus.USED, null);
      }
      if (entry.state == State.EXPIRED) {
        return new ConsumeResult(ConsumeStatus.EXPIRED, null);
      }
      if (clock.getAsLong() >= pending.expiresAt()) {
        markExpiredLocked(entry);
        expiryCallback = entry.onExpire;
        result = new ConsumeResult(ConsumeStatus.EXPIRED, null);
      } else {
        entry.state = State.CONSUMED;
        if (entry.expiryFuture != null) {
          entry.expiryFuture.cancel(false);
          entry.expiryFuture = null;
        }
        scheduleCleanupLocked(nonce, entry);
        result = new ConsumeResult(ConsumeStatus.CONSUMED, pending);
      }
    }
    if (expiryCallback != null) {
      invokeCallback(expiryCallback, nonce);
    }
    return result;
  }

  public synchronized void discard(String nonce) {
    Entry entry = entries.remove(nonce);
    if (entry != null) {
      cancelFutures(entry);
    }
  }

  public synchronized void close() {
    for (Entry entry : entries.values()) {
      cancelFutures(entry);
    }
    entries.clear();
    if (ownsScheduler) {
      scheduler.shutdownNow();
    }
  }

  private void expire(String nonce) {
    Consumer<String> callback;
    synchronized (this) {
      Entry entry = entries.get(nonce);
      if (entry == null || entry.state != State.ACTIVE) {
        return;
      }
      markExpiredLocked(entry);
      callback = entry.onExpire;
    }
    invokeCallback(callback, nonce);
  }

  private void markExpiredLocked(Entry entry) {
    entry.state = State.EXPIRED;
    if (entry.expiryFuture != null) {
      entry.expiryFuture.cancel(false);
      entry.expiryFuture = null;
    }
    scheduleCleanupLocked(entry.snapshot.nonce(), entry);
  }

  private void scheduleCleanupLocked(String nonce, Entry entry) {
    if (entry.cleanupFuture != null) {
      return;
    }
    entry.cleanupFuture = scheduler.schedule(() -> {
      synchronized (ConfirmationManager.this) {
        entries.remove(nonce);
      }
    }, RETENTION_MILLIS, TimeUnit.MILLISECONDS);
  }

  private static void cancelFutures(Entry entry) {
    if (entry.expiryFuture != null) {
      entry.expiryFuture.cancel(false);
      entry.expiryFuture = null;
    }
    if (entry.cleanupFuture != null) {
      entry.cleanupFuture.cancel(false);
      entry.cleanupFuture = null;
    }
  }

  private void invokeCallback(Consumer<String> callback, String nonce) {
    if (callback == null) {
      return;
    }
    try {
      callback.accept(nonce);
    } catch (RuntimeException e) {
      logger.warn("Failed to update an expired confirmation message.");
    }
  }

  private static String randomNonce() {
    byte[] bytes = new byte[16];
    RANDOM.nextBytes(bytes);
    StringBuilder builder = new StringBuilder(32);
    for (byte value : bytes) {
      builder.append(String.format("%02x", value));
    }
    return builder.toString();
  }
}
