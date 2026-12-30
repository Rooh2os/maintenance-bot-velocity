package dev.maintenancebot.service;

import java.util.concurrent.CompletableFuture;

@FunctionalInterface
public interface CommandDispatcher {
  /** Dispatches one already-validated Maintenance command and completes when Velocity handled it. */
  CompletableFuture<Boolean> dispatch(String command);
}
