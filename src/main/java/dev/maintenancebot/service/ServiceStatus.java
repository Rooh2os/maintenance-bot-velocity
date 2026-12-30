package dev.maintenancebot.service;

public record ServiceStatus(
    boolean configAvailable,
    String configError,
    Boolean maintenanceEnabled,
    String activeReason,
    String activeMode,
    Long endTimerEnd,
    boolean proxyAvailable,
    String proxyError,
    Boolean proxyRunning,
    Integer onlinePlayers,
    TimerTracker.KnownTimer knownTimer) {
}
