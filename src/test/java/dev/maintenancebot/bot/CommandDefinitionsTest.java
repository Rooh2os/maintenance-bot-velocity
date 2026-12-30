package dev.maintenancebot.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.dv8tion.jda.api.interactions.commands.build.CommandData;
import net.dv8tion.jda.api.interactions.commands.build.SlashCommandData;
import net.dv8tion.jda.api.interactions.commands.build.SubcommandData;
import org.junit.jupiter.api.Test;

class CommandDefinitionsTest {
  @Test
  void exposesOnlyMaintenanceSubcommandsAndNoGenericConsoleCommand() {
    List<CommandData> definitions = CommandDefinitions.definitions();

    assertEquals(1, definitions.size());
    CommandData data = definitions.get(0);
    assertTrue(data instanceof SlashCommandData);
    SlashCommandData command = (SlashCommandData) data;
    assertEquals("maintenance", command.getName());

    Set<String> subcommands = command.getSubcommands().stream()
        .map(SubcommandData::getName)
        .collect(Collectors.toSet());
    assertEquals(
        Set.of("status", "on", "off", "reason", "end-timer", "start-timer", "cancel-timer"),
        subcommands);
    assertFalse(subcommands.contains("console"));
    assertFalse(subcommands.contains("command"));
  }
}
