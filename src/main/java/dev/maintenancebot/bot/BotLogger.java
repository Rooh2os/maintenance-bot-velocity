package dev.maintenancebot.bot;

public interface BotLogger {
  void info(String message);

  void warn(String message);

  void error(String message);

  BotLogger NOOP = new BotLogger() {
    @Override
    public void info(String message) {
    }

    @Override
    public void warn(String message) {
    }

    @Override
    public void error(String message) {
    }
  };
}
