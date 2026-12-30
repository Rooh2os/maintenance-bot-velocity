package dev.maintenancebot.service;

import dev.maintenancebot.config.MaintenanceState;

@FunctionalInterface
public interface MaintenanceStateReader {
  MaintenanceState read() throws Exception;
}
