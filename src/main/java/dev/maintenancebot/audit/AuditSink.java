package dev.maintenancebot.audit;

@FunctionalInterface
public interface AuditSink {
  void send(AuditRecord record) throws Exception;
}
