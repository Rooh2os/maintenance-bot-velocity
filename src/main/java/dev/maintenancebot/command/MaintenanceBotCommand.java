package dev.maintenancebot.command;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;

/** Velocity proxy command for debugging and reloading the plugin configuration. */
public final class MaintenanceBotCommand implements SimpleCommand {
  public static final String PERMISSION = "maintenancebot.admin";
  private static final List<String> SUBCOMMANDS = List.of("reload", "test");

  public interface Handler {
    List<Component> reload();

    List<Component> test();
  }

  private final Handler handler;

  public MaintenanceBotCommand(Handler handler) {
    this.handler = handler;
  }

  @Override
  public void execute(Invocation invocation) {
    CommandSource source = invocation.source();
    String[] args = invocation.arguments();
    if (args.length != 1) {
      sendUsage(source);
      return;
    }
    switch (args[0].toLowerCase(Locale.ROOT)) {
      case "reload" -> handler.reload().forEach(source::sendMessage);
      case "test" -> handler.test().forEach(source::sendMessage);
      default -> sendUsage(source);
    }
  }

  @Override
  public List<String> suggest(Invocation invocation) {
    String[] args = invocation.arguments();
    if (args.length > 1) {
      return List.of();
    }
    if (args.length == 1) {
      String prefix = args[0].toLowerCase(Locale.ROOT);
      return SUBCOMMANDS.stream().filter(name -> name.startsWith(prefix)).toList();
    }
    return SUBCOMMANDS;
  }

  @Override
  public boolean hasPermission(Invocation invocation) {
    CommandSource source = invocation.source();
    return !(source instanceof Player) || source.hasPermission(PERMISSION);
  }

  private static void sendUsage(CommandSource source) {
    source.sendMessage(Component.text("Usage: /maintenancebot <reload|test>"));
    source.sendMessage(Component.text("  reload - reload config.yml and reconnect the Discord bot"));
    source.sendMessage(Component.text("  test   - validate config.yml, paths, and log without applying changes"));
  }
}
