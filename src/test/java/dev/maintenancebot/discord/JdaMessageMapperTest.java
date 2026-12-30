package dev.maintenancebot.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.maintenancebot.bot.BotButton;
import dev.maintenancebot.bot.BotButtonStyle;
import dev.maintenancebot.bot.BotEmbed;
import dev.maintenancebot.bot.BotField;
import dev.maintenancebot.bot.BotMessage;
import java.time.Instant;
import java.util.List;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import net.dv8tion.jda.api.utils.messages.MessageEditData;
import org.junit.jupiter.api.Test;

class JdaMessageMapperTest {
  @Test
  void mapsEmbedsAndDisabledButtons() {
    BotEmbed embed = new BotEmbed(
        0xF0B010,
        "Title",
        "Description",
        List.of(new BotField("Field", "Value", true)),
        "Footer",
        Instant.parse("2026-01-02T03:04:05Z"));
    BotMessage message = new BotMessage(
        List.of(embed),
        List.of(new BotButton("maint:confirm:" + "a".repeat(32), "Confirm", BotButtonStyle.PRIMARY, true)));

    MessageCreateData createData = JdaMessageMapper.toCreateData(message);
    MessageEditData editData = JdaMessageMapper.toEditData(message);

    assertEquals(1, createData.getEmbeds().size());
    MessageEmbed mapped = createData.getEmbeds().get(0);
    assertEquals("Title", mapped.getTitle());
    assertEquals("Description", mapped.getDescription());
    assertEquals(0xF0B010, mapped.getColorRaw());
    assertEquals("Footer", mapped.getFooter().getText());
    assertEquals("Field", mapped.getFields().get(0).getName());
    assertEquals(1, createData.getComponents().size());
    assertTrue(createData.getComponents().get(0) instanceof ActionRow);
    ActionRow row = (ActionRow) createData.getComponents().get(0);
    Button button = row.getButtons().get(0);
    assertEquals("Confirm", button.getLabel());
    assertTrue(button.isDisabled());
    assertEquals(1, editData.getEmbeds().size());
    assertTrue(editData.getComponents().get(0) instanceof ActionRow);
    assertTrue(((ActionRow) editData.getComponents().get(0)).getButtons().get(0).isDisabled());
    assertFalse(button.isEnabled());
  }
}
