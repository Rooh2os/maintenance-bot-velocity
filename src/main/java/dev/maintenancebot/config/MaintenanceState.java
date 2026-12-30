package dev.maintenancebot.config;

public record MaintenanceState(
    boolean enabled,
    String activeReason,
    String activeMode,
    Long endTimerEnd) {
}
