package dev.maintenancebot.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.maintenancebot.service.MutationResult;
import dev.maintenancebot.service.ServiceStatus;
import dev.maintenancebot.service.TimerTracker;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class EmbedFactoryTest {
  @Test
  void usesRequiredThemeColors() {
    ServiceStatus status = new ServiceStatus(
        true, null, true, "work", "global", null, true, null, true, 4, null);
    BotMessage statusMessage = EmbedFactory.status(status);
    assertEquals(EmbedFactory.THEME_GOLD, statusMessage.embeds().get(0).color());

    BotMessage prompt = EmbedFactory.confirmationPrompt(
        dev.maintenancebot.confirmations.ConfirmationAction.OFF, null, null, "a".repeat(32));
    assertEquals(EmbedFactory.THEME_PURPLE, prompt.embeds().get(0).color());
    assertEquals("Confirm", prompt.buttons().get(0).label());
    assertEquals("Cancel", prompt.buttons().get(1).label());
    assertFalse(prompt.buttons().get(0).disabled());

    BotMessage failed = EmbedFactory.resultForCommand(MutationResult.failed("bad"), "Test");
    assertEquals(EmbedFactory.THEME_PURPLE, failed.embeds().get(0).color());
  }

  @Test
  void statusHandlesUnavailableSources() {
    ServiceStatus status = new ServiceStatus(
        false, "missing config", null, null, null, null, false, "proxy error", null, null, null);

    BotMessage message = EmbedFactory.status(status);

    BotEmbed embed = message.embeds().get(0);
    assertTrue(embed.description().contains("Maintenance config status is unavailable"));
    assertTrue(embed.description().contains("Proxy status is unavailable"));
    assertTrue(embed.fields().stream().anyMatch(field -> field.name().equals("Global maintenance")
        && field.value().equals("Unavailable")));
  }

  @Test
  void statusDisplaysKnownTimerAndPersistedEndTimer() {
    TimerTracker.KnownTimer known = new TimerTracker.KnownTimer("end", "30m", Instant.parse("2026-01-01T00:00:00Z"));
    ServiceStatus withKnown = new ServiceStatus(
        true, null, true, "", "", null, true, null, true, 0, known);
    assertTrue(EmbedFactory.status(withKnown).embeds().get(0).fields().stream()
        .anyMatch(field -> field.name().equals("Timer state") && field.value().contains("End timer (30m)")));

    ServiceStatus persisted = new ServiceStatus(
        true, null, true, "", "", 999L, true, null, true, 0, null);
    assertTrue(EmbedFactory.status(persisted).embeds().get(0).fields().stream()
        .anyMatch(field -> field.name().equals("Timer state") && field.value().contains("end=999")));
  }

  @Test
  void confirmationPromptsIncludeWarningsAndExactCommands() {
    BotMessage on = EmbedFactory.confirmationPrompt(
        dev.maintenancebot.confirmations.ConfirmationAction.ON, "work", 5, "b".repeat(32));
    BotEmbed onEmbed = on.embeds().get(0);
    assertTrue(onEmbed.description().contains("kick online players"));
    assertTrue(onEmbed.description().contains("Current online players: 5"));
    assertTrue(onEmbed.fields().stream().anyMatch(field -> field.value().contains("maintenance on global")));
    assertEquals(2, on.buttons().size());
    assertTrue(on.buttons().get(0).customId().startsWith("maint:confirm:"));

    BotMessage timer = EmbedFactory.confirmationPrompt(
        dev.maintenancebot.confirmations.ConfirmationAction.START_TIMER, "10m", 2, "c".repeat(32));
    assertTrue(timer.embeds().get(0).fields().stream().anyMatch(field ->
        field.value().equals("maintenance starttimer global 10m")));
  }

  @Test
  void resultStatusesUseExplicitLabels() {
    assertEquals("Test — Confirmed",
        EmbedFactory.resultForCommand(MutationResult.confirmed("ok"), "Test").embeds().get(0).title());
    assertTrue(EmbedFactory.resultForCommand(MutationResult.unverified("maybe"), "Test")
        .embeds().get(0).title().contains("Submitted — unverified"));
    assertTrue(EmbedFactory.resultForCommand(MutationResult.dryRun("dry"), "Test")
        .embeds().get(0).title().contains("DRY_RUN"));
    assertTrue(EmbedFactory.resultForCommand(MutationResult.noChange("same"), "Test")
        .embeds().get(0).title().contains("No change needed"));
    BotMessage expired = EmbedFactory.expiredConfirmation("d".repeat(32));
    assertTrue(expired.buttons().stream().allMatch(BotButton::disabled));
    assertTrue(EmbedFactory.cancelledConfirmation("d".repeat(32),
        dev.maintenancebot.confirmations.ConfirmationAction.OFF).embeds().get(0).title().contains("cancelled"));
  }
}
