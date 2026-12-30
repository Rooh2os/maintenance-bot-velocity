package dev.maintenancebot.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LogVerifierTest {
  @Test
  void classifiesSuccessAndFailureLinesWithAnsiStripping() {
    LogVerdict on = LogVerifier.classify(
        List.of("\u001B[32m[12:00:00 INFO] [Maintenance] Maintenance mode is now activated\u001B[0m"),
        LogVerifier.Action.ON);
    assertEquals(LogVerdict.Kind.SUCCESS, on.kind());
    assertTrue(on.line().contains("Maintenance mode is now activated"));

    LogVerdict off = LogVerifier.classify(
        List.of("[Maintenance] Maintenance mode is now deactivated"), LogVerifier.Action.OFF);
    assertEquals(LogVerdict.Kind.SUCCESS, off.kind());

    LogVerdict reason = LogVerifier.classify(
        List.of("[Maintenance] Set maintenance reason to work"), LogVerifier.Action.REASON);
    assertEquals(LogVerdict.Kind.SUCCESS, reason.kind());

    LogVerdict start = LogVerifier.classify(
        List.of("[Maintenance] Started timer: 1000ms, maintenance will be activated"),
        LogVerifier.Action.START_TIMER);
    assertEquals(LogVerdict.Kind.SUCCESS, start.kind());

    LogVerdict end = LogVerifier.classify(
        List.of("[Maintenance] Started timer: 1000ms, maintenance will be deactivated"),
        LogVerifier.Action.END_TIMER);
    assertEquals(LogVerdict.Kind.SUCCESS, end.kind());

    LogVerdict cancel = LogVerifier.classify(
        List.of("[Maintenance] Current timer has been disabled"), LogVerifier.Action.CANCEL_TIMER);
    assertEquals(LogVerdict.Kind.SUCCESS, cancel.kind());

    LogVerdict failure = LogVerifier.classify(
        List.of("[Maintenance] You do not have the permission to run this command."),
        LogVerifier.Action.ON);
    assertEquals(LogVerdict.Kind.FAILURE, failure.kind());

    assertEquals(LogVerdict.Kind.NONE, LogVerifier.classify(
        List.of("[Server] unrelated line", "[Maintenance] Starting up"), LogVerifier.Action.ON).kind());
    assertEquals(LogVerdict.Kind.NONE, LogVerifier.classify(null, LogVerifier.Action.ON).kind());
  }

  @Test
  void conciseLineRemovesAnsiAndTruncates() {
    String composed = "\u001B[31m[12:00:00] [Maintenance] Error: something\u001B[0m";
    assertEquals("Error: something", LogVerifier.conciseLine(composed));
    String longLine = "[Maintenance] " + "x".repeat(400);
    assertTrue(LogVerifier.conciseLine(longLine).length() <= 301);
  }

  @Test
  void fileLogSourceReadsOnlyNewMaintenanceLines(@TempDir Path tempDir) throws Exception {
    Path log = tempDir.resolve("latest.log");
    Files.writeString(log, "[Maintenance] old line\n[Other] ignored\n");
    FileLogSource source = new FileLogSource(log);
    long offset = source.currentOffset();
    assertTrue(offset > 0);

    Files.writeString(log, "[Maintenance] old line\n[Other] ignored\n[Maintenance] new line\n[Other] also ignored\n",
        java.nio.file.StandardOpenOption.TRUNCATE_EXISTING);
    List<String> lines = source.readNewMaintenanceLines(offset);
    assertEquals(1, lines.size());
    assertTrue(lines.get(0).contains("[Maintenance] new line"));
    assertFalse(lines.get(0).contains("also ignored"));
  }

  @Test
  void fileLogSourceHandlesMissingOrTruncatedFile(@TempDir Path tempDir) throws Exception {
    Path missing = tempDir.resolve("missing.log");
    FileLogSource missingSource = new FileLogSource(missing);
    assertEquals(-1L, missingSource.currentOffset());
    assertTrue(missingSource.readNewMaintenanceLines(0L).isEmpty());

    Path log = tempDir.resolve("latest.log");
    Files.writeString(log, "[Maintenance] line\n");
    FileLogSource source = new FileLogSource(log);
    Files.writeString(log, "[Maintenance] fresh\n", java.nio.file.StandardOpenOption.TRUNCATE_EXISTING);
    assertEquals(List.of("[Maintenance] fresh"), source.readNewMaintenanceLines(100L));
  }
}
