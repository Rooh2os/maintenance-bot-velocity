package dev.maintenancebot.validation;

import java.math.BigInteger;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Validation {
  private static final Pattern DURATION_PATTERN = Pattern.compile("^(?:\\d+[smhd])+$");
  private static final Pattern DURATION_SEGMENT = Pattern.compile("(\\d+)([smhd])");
  private static final Pattern CONTROL_CHARACTERS = Pattern.compile("[\\u0000-\\u001F\\u007F-\\u009F\\u2028\\u2029]");
  private static final BigInteger MAX_SECONDS = BigInteger.valueOf(28L * 24 * 60 * 60);
  private static final long MILLIS_PER_SECOND = 1000L;
  private static final int MAX_REASON_LENGTH = 200;
  private static final Set<String> CLEAR_KEYWORDS = Set.of("clear", "none", "-");

  private Validation() {
  }

  public static long parseDurationMs(String input) throws ValidationException {
    if (input == null || input.isEmpty() || input.length() > 64 || !DURATION_PATTERN.matcher(input).matches()) {
      throw new ValidationException(
          "Invalid duration. Use only digit+unit combinations with s, m, h, or d (for example 1h30m).");
    }

    BigInteger totalSeconds = BigInteger.ZERO;
    Matcher matcher = DURATION_SEGMENT.matcher(input);
    while (matcher.find()) {
      BigInteger amount = new BigInteger(matcher.group(1));
      long unitSeconds = switch (matcher.group(2)) {
        case "s" -> 1L;
        case "m" -> 60L;
        case "h" -> 3600L;
        case "d" -> 86400L;
        default -> throw new ValidationException("Invalid duration unit.");
      };
      totalSeconds = totalSeconds.add(amount.multiply(BigInteger.valueOf(unitSeconds)));
      if (totalSeconds.compareTo(MAX_SECONDS) > 0) {
        throw new ValidationException("Duration must be no more than 28 days.");
      }
    }

    if (totalSeconds.signum() <= 0) {
      throw new ValidationException("Duration must be greater than zero.");
    }

    return totalSeconds.longValueExact() * MILLIS_PER_SECOND;
  }

  public static boolean isValidDuration(String input) {
    try {
      parseDurationMs(input);
      return true;
    } catch (ValidationException e) {
      return false;
    }
  }

  public static String normalizeReason(String input) throws ValidationException {
    if (input == null) {
      throw new ValidationException("Reason cannot be empty.");
    }
    String cleaned = CONTROL_CHARACTERS.matcher(input).replaceAll("").strip();
    if (cleaned.isEmpty()) {
      throw new ValidationException("Reason cannot be empty.");
    }
    if (cleaned.length() > MAX_REASON_LENGTH) {
      throw new ValidationException("Reason must be " + MAX_REASON_LENGTH + " characters or fewer.");
    }
    return cleaned;
  }

  public static String parseOptionalReason(String input) throws ValidationException {
    if (input == null) {
      return null;
    }
    return normalizeReason(input);
  }

  public static ParsedReason parseReasonCommand(String input) throws ValidationException {
    if (input == null) {
      throw new ValidationException("Reason cannot be empty.");
    }
    String cleaned = CONTROL_CHARACTERS.matcher(input).replaceAll("").strip();
    if (CLEAR_KEYWORDS.contains(cleaned.toLowerCase())) {
      return new ParsedReason(true, null);
    }
    return new ParsedReason(false, normalizeReason(input));
  }

  public static boolean isClearKeyword(String input) {
    if (input == null) {
      return false;
    }
    String cleaned = CONTROL_CHARACTERS.matcher(input).replaceAll("").strip();
    return CLEAR_KEYWORDS.contains(cleaned.toLowerCase());
  }

  public record ParsedReason(boolean clear, String text) {
  }
}
