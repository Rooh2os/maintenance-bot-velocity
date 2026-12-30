package dev.maintenancebot.service;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Reads newly appended [Maintenance] lines from the proxy's latest.log without modifying it. */
public final class FileLogSource implements LogSource {
  private static final int MAX_BYTES_PER_READ = 10 * 1024 * 1024;
  private final Path path;

  public FileLogSource(Path path) {
    this.path = path;
  }

  @Override
  public long currentOffset() {
    try {
      return Files.exists(path) ? Files.size(path) : -1L;
    } catch (IOException | SecurityException e) {
      return -1L;
    }
  }

  @Override
  public List<String> readNewMaintenanceLines(long fromOffset) {
    if (fromOffset < 0 || !Files.isRegularFile(path)) {
      return List.of();
    }
    try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
      long length = file.length();
      long start = length < fromOffset ? 0L : fromOffset;
      long available = length - start;
      if (available <= 0) {
        return List.of();
      }
      if (available > MAX_BYTES_PER_READ) {
        start = length - MAX_BYTES_PER_READ;
        available = MAX_BYTES_PER_READ;
      }
      byte[] bytes = new byte[(int) available];
      file.seek(start);
      file.readFully(bytes);
      String text = new String(bytes, StandardCharsets.UTF_8);
      List<String> lines = new ArrayList<>();
      for (String line : text.split("\\r?\\n", -1)) {
        if (line.contains("[Maintenance]")) {
          lines.add(line);
        }
      }
      return lines;
    } catch (IOException | SecurityException e) {
      return List.of();
    }
  }
}
