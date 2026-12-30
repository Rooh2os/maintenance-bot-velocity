package dev.maintenancebot.confirmations;

public enum ConfirmationAction {
  ON("Enable maintenance"),
  OFF("Disable maintenance"),
  START_TIMER("Start maintenance timer");

  private final String label;

  ConfirmationAction(String label) {
    this.label = label;
  }

  public String label() {
    return label;
  }
}
