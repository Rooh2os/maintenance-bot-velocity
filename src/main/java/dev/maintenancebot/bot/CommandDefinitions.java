package dev.maintenancebot.bot;

import java.util.List;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.CommandData;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;
import net.dv8tion.jda.api.interactions.commands.build.SubcommandData;

/** Guild-scoped slash command schema; intentionally exposes no generic console command. */
public final class CommandDefinitions {
  private CommandDefinitions() {
  }

  public static List<CommandData> definitions() {
    SubcommandData on = new SubcommandData("on", "Enable global maintenance (requires confirmation)")
        .addOptions(new OptionData(OptionType.STRING, "reason", "Optional maintenance reason", false)
            .setMaxLength(200));
    SubcommandData reason = new SubcommandData("reason", "Set or clear the maintenance reason")
        .addOptions(new OptionData(OptionType.STRING, "text", "Reason text, or clear / none / -", true)
            .setMaxLength(200));
    SubcommandData endTimer = new SubcommandData("end-timer", "Schedule maintenance to turn off")
        .addOptions(new OptionData(OptionType.STRING, "duration", "Duration such as 30m, 2h, or 1h30m", true)
            .setMaxLength(32));
    SubcommandData startTimer = new SubcommandData("start-timer", "Schedule maintenance to turn on (requires confirmation)")
        .addOptions(new OptionData(OptionType.STRING, "duration", "Duration such as 30m, 2h, or 1h30m", true)
            .setMaxLength(32));

    return List.of(Commands.slash("maintenance", "Check and control Velocity maintenance mode")
        .addSubcommands(
            new SubcommandData("status", "Show maintenance, proxy, player, and timer status"),
            on,
            new SubcommandData("off", "Disable global maintenance (requires confirmation)"),
            reason,
            endTimer,
            startTimer,
            new SubcommandData("cancel-timer", "Cancel the current maintenance timer")));
  }
}
