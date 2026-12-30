package dev.maintenancebot.service;

import java.time.Instant;

public final class TimerTracker {
  public record KnownTimer(String kind, String duration, Instant confirmedAt) {
  }

  private KnownTimer knownTimer;

  public synchronized KnownTimer get() {
    return knownTimer;
  }

  public synchronized void set(String kind, String duration) {
    knownTimer = new KnownTimer(kind, duration, Instant.now());
  }

  public synchronized void clear() {
    knownTimer = null;
  }
}
