package dev.maintenancebot.confirmations;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ConfirmationIds {
  public enum ButtonKind {
    CONFIRM,
    CANCEL
  }

  public record ParsedButton(ButtonKind kind, String nonce) {
  }

  private static final Pattern ID_PATTERN = Pattern.compile("^maint:(confirm|cancel):([a-f0-9]{32})$");

  private ConfirmationIds() {
  }

  public static String confirm(String nonce) {
    return "maint:confirm:" + nonce;
  }

  public static String cancel(String nonce) {
    return "maint:cancel:" + nonce;
  }

  public static ParsedButton parse(String customId) {
    if (customId == null) {
      return null;
    }
    Matcher matcher = ID_PATTERN.matcher(customId);
    if (!matcher.matches()) {
      return null;
    }
    ButtonKind kind = switch (matcher.group(1)) {
      case "confirm" -> ButtonKind.CONFIRM;
      case "cancel" -> ButtonKind.CANCEL;
      default -> null;
    };
    if (kind == null) {
      return null;
    }
    return new ParsedButton(kind, matcher.group(2));
  }
}
