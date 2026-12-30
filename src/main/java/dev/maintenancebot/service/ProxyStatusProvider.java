package dev.maintenancebot.service;

@FunctionalInterface
public interface ProxyStatusProvider {
  ProxyStatus getStatus() throws Exception;
}
