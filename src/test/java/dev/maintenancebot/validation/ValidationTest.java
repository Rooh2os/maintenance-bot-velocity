package dev.maintenancebot.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ValidationTest {
  @Test
  void parsesValidDurations() throws Exception {
    assertEquals(30_000L, Validation.parseDurationMs("30s"));
    assertEquals(1_800_000L, Validation.parseDurationMs("30m"));
    assertEquals(7_200_000L, Validation.parseDurationMs("2h"));
    assertEquals(86_400_000L, Validation.parseDurationMs("1d"));
    assertEquals(5_400_000L, Validation.parseDurationMs("1h30m"));
    assertEquals(28L * 24 * 60 * 60 * 1000, Validation.parseDurationMs("28d"));
    assertTrue(Validation.isValidDuration("45s"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", " ", "0", "0s", "0m", "1", "m", "1x", "1H", "1h 30m", " 1h", "1h ", "-1h", "+1h", "29d", "999999999999999999999999d"})
  void rejectsInvalidDurations(String input) {
    assertFalse(Validation.isValidDuration(input));
  }

  @Test
  void rejectsNullDuration() {
    assertThrows(ValidationException.class, () -> Validation.parseDurationMs(null));
  }

  @Test
  void normalizesReasonAndStripsControlCharacters() throws Exception {
    assertEquals("Scheduled work", Validation.normalizeReason("  Scheduled\u0000 work\n"));
    assertEquals(200, Validation.normalizeReason("a".repeat(200)).length());
  }

  @Test
  void rejectsEmptyOrTooLongReason() {
    assertThrows(ValidationException.class, () -> Validation.normalizeReason(null));
    assertThrows(ValidationException.class, () -> Validation.normalizeReason("   \n\t"));
    assertThrows(ValidationException.class, () -> Validation.normalizeReason("a".repeat(201)));
  }

  @Test
  void optionalReasonAllowsMissingButNotBlank() throws Exception {
    assertEquals(null, Validation.parseOptionalReason(null));
    assertEquals("upgrade", Validation.parseOptionalReason(" upgrade "));
    assertThrows(ValidationException.class, () -> Validation.parseOptionalReason("  "));
  }

  @Test
  void reasonCommandRecognizesClearKeywordsCaseInsensitively() throws Exception {
    assertTrue(Validation.parseReasonCommand("clear").clear());
    assertTrue(Validation.parseReasonCommand(" NONE ").clear());
    assertTrue(Validation.parseReasonCommand("-").clear());
    Validation.ParsedReason parsed = Validation.parseReasonCommand("Planned work");
    assertFalse(parsed.clear());
    assertEquals("Planned work", parsed.text());
    assertTrue(Validation.isClearKeyword("Clear"));
    assertFalse(Validation.isClearKeyword("clearly"));
  }

  @Test
  void maintenanceCommandsUseOnlyExactValidatedForms() throws Exception {
    assertEquals("maintenance on global", MaintenanceCommands.ON_GLOBAL);
    assertEquals("maintenance off global", MaintenanceCommands.OFF_GLOBAL);
    assertEquals("maintenance aborttimer", MaintenanceCommands.ABORT_TIMER);
    assertEquals("maintenance setreason Scheduled work", MaintenanceCommands.setReason(" Scheduled work "));
    assertEquals("maintenance setreason none", MaintenanceCommands.setReason(null));
    assertEquals("maintenance starttimer global 1h30m", MaintenanceCommands.startTimer("1h30m"));
    assertEquals("maintenance endtimer global 30m", MaintenanceCommands.endTimer("30m"));
  }

  @Test
  void maintenanceCommandsRejectMalformedValues() {
    assertThrows(ValidationException.class, () -> MaintenanceCommands.startTimer("1h; op"));
    assertThrows(ValidationException.class, () -> MaintenanceCommands.endTimer("forever"));
    assertThrows(ValidationException.class, () -> MaintenanceCommands.setReason("  "));
  }
}
