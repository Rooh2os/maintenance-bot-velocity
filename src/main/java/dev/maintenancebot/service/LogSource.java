package dev.maintenancebot.service;

import java.util.List;

public interface LogSource {
  /** Byte offset used to distinguish newly appended [Maintenance] lines; -1 when unavailable. */
  long currentOffset();

  /** Returns lines containing [Maintenance] appended after fromOffset; empty when unavailable. */
  List<String> readNewMaintenanceLines(long fromOffset);
}
