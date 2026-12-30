package dev.maintenancebot.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.maintenancebot.audit.AuditRecord;
import dev.maintenancebot.audit.AuditService;
import dev.maintenancebot.auth.Authorization;
import dev.maintenancebot.confirmations.ConfirmationIds;
import dev.maintenancebot.confirmations.ConfirmationManager;
import dev.maintenancebot.config.MaintenanceState;
import dev.maintenancebot.service.MaintenanceService;
import dev.maintenancebot.service.ProxyStatus;
import dev.maintenancebot.service.TimerTracker;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class InteractionControllerTest {
  private static final long GUILD = 100L;
  private static final long OWNER_ID = 20L;
  private static final long OTHER_ADMIN_ID = 21L;
  private static final long OUTSIDER_ID = 99L;
  private static final InteractionIdentity OWNER =
      new InteractionIdentity(OWNER_ID, "alice", GUILD, Set.of());
  private static final InteractionIdentity OTHER_ADMIN =
      new InteractionIdentity(OTHER_ADMIN_ID, "carol", GUILD, Set.of());
  private static final InteractionIdentity OUTSIDER =
      new InteractionIdentity(OUTSIDER_ID, "bob", GUILD, Set.of());

  static final class FakeResponder implements DiscordResponder {
    boolean deferredEphemeral;
    boolean deferredEdit;
    final List<BotMessage> replies = new ArrayList<>();
    final List<BotMessage> edits = new ArrayList<>();

    @Override
    public void deferEphemeral() {
      deferredEphemeral = true;
    }

    @Override
    public void replyEphemeral(BotMessage message) {
      replies.add(message);
    }

    @Override
    public void deferEdit() {
      deferredEdit = true;
    }

    @Override
    public void editOriginal(BotMessage message) {
      edits.add(message);
    }

    BotMessage lastReply() {
      return replies.get(replies.size() - 1);
    }

    BotMessage lastEdit() {
      return edits.get(edits.size() - 1);
    }
  }

  final class Fixture implements AutoCloseable {
    final AtomicReference<MaintenanceState> state =
        new AtomicReference<>(new MaintenanceState(false, "", "", null));
    final List<String> dispatched = Collections.synchronizedList(new ArrayList<>());
    final List<String> logLines = Collections.synchronizedList(new ArrayList<>());
    final List<AuditRecord> audits = Collections.synchronizedList(new ArrayList<>());
    final List<String> warnings = Collections.synchronizedList(new ArrayList<>());
    final List<String> errors = Collections.synchronizedList(new ArrayList<>());
    final BotLogger logger = new BotLogger() {
      @Override
      public void info(String message) {
      }

      @Override
      public void warn(String message) {
        warnings.add(message);
      }

      @Override
      public void error(String message) {
        errors.add(message);
      }
    };
    final TimerTracker tracker = new TimerTracker();
    final AtomicLong clock = new AtomicLong(1_000_000L);
    final ConfirmationManager confirmations;
    final InteractionController controller;

    Fixture() {
      this(Duration.ofSeconds(60));
    }

    Fixture(Duration confirmationTtl) {
      confirmations = new ConfirmationManager(confirmationTtl, clock::get, logger);
      MaintenanceService service = new MaintenanceService(
          () -> state.get(),
          () -> new ProxyStatus(true, 3),
          command -> {
            dispatched.add(command);
            applyCommand(command);
            return CompletableFuture.completedFuture(true);
          },
          new dev.maintenancebot.service.LogSource() {
            @Override
            public long currentOffset() {
              return logLines.size();
            }

            @Override
            public List<String> readNewMaintenanceLines(long fromOffset) {
              if (fromOffset < 0 || fromOffset >= logLines.size()) {
                return List.of();
              }
              return List.copyOf(logLines.subList((int) fromOffset, logLines.size()));
            }
          },
          tracker,
          logger,
          new MaintenanceService.Options(false, 50L, 5L, 500L));
      AuditService audit = new AuditService(audits::add, logger);
      controller = new InteractionController(
          new Authorization(GUILD, Set.of(10L), Set.of(OWNER_ID, OTHER_ADMIN_ID)),
          service,
          confirmations,
          audit,
          logger);
    }

    private void applyCommand(String command) {
      MaintenanceState current = state.get();
      if (command.startsWith("maintenance setreason ")) {
        String value = command.substring("maintenance setreason ".length());
        state.set(new MaintenanceState(
            current.enabled(), value.equals("none") ? "" : value, current.activeMode(), null));
      } else if (command.equals("maintenance on global")) {
        state.set(new MaintenanceState(true, current.activeReason(), "global", null));
      } else if (command.equals("maintenance off global")) {
        state.set(new MaintenanceState(false, current.activeReason(), "global", null));
      } else if (command.startsWith("maintenance starttimer ")) {
        logLines.add("[Maintenance] Started timer: 1000ms, maintenance will be activated");
      } else if (command.startsWith("maintenance endtimer ")) {
        logLines.add("[Maintenance] Started timer: 1000ms, maintenance will be deactivated");
      } else if (command.equals("maintenance aborttimer")) {
        logLines.add("[Maintenance] Current timer has been disabled");
      }
    }

    FakeResponder command(String subcommand, Map<String, String> options, InteractionIdentity identity) {
      FakeResponder responder = new FakeResponder();
      controller.handleCommand(new CommandRequest(subcommand, options, identity, responder));
      return responder;
    }

    FakeResponder command(String subcommand, InteractionIdentity identity) {
      return command(subcommand, Map.of(), identity);
    }

    FakeResponder button(String customId, InteractionIdentity identity) {
      FakeResponder responder = new FakeResponder();
      controller.handleButton(new ButtonRequest(customId, identity, responder));
      return responder;
    }

    @Override
    public void close() {
      confirmations.close();
    }
  }

  @AfterEach
  void nothingToClean() {
    // Fixtures close their confirmation manager explicitly via try-with-resources.
  }

  @Test
  void unauthorizedCommandsAndButtonsAreRejected() {
    try (Fixture fixture = new Fixture()) {
      FakeResponder status = fixture.command("status", OUTSIDER);
      assertTrue(status.replies.size() == 1);
      assertTrue(status.deferredEphemeral == false);
      assertTrue(status.lastReply().embeds().get(0).description().contains("not authorized"));
      assertTrue(fixture.dispatched.isEmpty());

      FakeResponder prompt = fixture.command("on", Map.of("reason", "work"), OWNER);
      String confirmId = prompt.lastReply().buttons().get(0).customId();

      FakeResponder outsiderButton = fixture.button(confirmId, OUTSIDER);
      assertTrue(outsiderButton.lastReply().embeds().get(0).description().contains("not authorized"));
      assertFalse(outsiderButton.deferredEdit);
      assertTrue(fixture.dispatched.isEmpty());
    }
  }

  @Test
  void statusShowsConfigProxyAndPlayerStatus() {
    try (Fixture fixture = new Fixture()) {
      fixture.state.set(new MaintenanceState(true, "work", "global", null));

      FakeResponder responder = fixture.command("status", OWNER);

      assertTrue(responder.deferredEphemeral);
      assertEquals(1, responder.edits.size());
      BotEmbed embed = responder.lastEdit().embeds().get(0);
      assertEquals(EmbedFactory.THEME_GOLD, embed.color());
      assertTrue(embed.fields().stream().anyMatch(field -> field.name().equals("Players online")
          && field.value().equals("3")));
      assertTrue(embed.fields().stream().anyMatch(field -> field.name().equals("Global maintenance")
          && field.value().equals("Enabled")));
    }
  }

  @Test
  void enablePromptWarnsAndConfirmExecutesOnceWithAudit() {
    try (Fixture fixture = new Fixture()) {
      FakeResponder prompt = fixture.command("on", Map.of("reason", "Planned work"), OWNER);
      assertFalse(prompt.deferredEphemeral);
      assertEquals(1, prompt.replies.size());
      BotMessage promptMessage = prompt.lastReply();
      BotEmbed promptEmbed = promptMessage.embeds().get(0);
      assertEquals(EmbedFactory.THEME_PURPLE, promptEmbed.color());
      assertTrue(promptEmbed.description().contains("kick online players"));
      assertTrue(promptEmbed.description().contains("3"));
      assertTrue(promptEmbed.fields().stream().anyMatch(field -> field.name().equals("Reason")
          && field.value().equals("Planned work")));
      assertEquals(2, promptMessage.buttons().size());
      assertFalse(promptMessage.buttons().get(0).disabled());
      String confirmId = promptMessage.buttons().get(0).customId();
      String cancelId = promptMessage.buttons().get(1).customId();
      assertEquals(ConfirmationIds.ButtonKind.CONFIRM, ConfirmationIds.parse(confirmId).kind());
      assertEquals(ConfirmationIds.ButtonKind.CANCEL, ConfirmationIds.parse(cancelId).kind());
      assertTrue(fixture.dispatched.isEmpty());
      assertTrue(fixture.audits.isEmpty());

      FakeResponder confirmed = fixture.button(confirmId, OWNER);
      assertTrue(confirmed.deferredEdit);
      assertEquals(1, confirmed.edits.size());
      BotEmbed resultEmbed = confirmed.lastEdit().embeds().get(0);
      assertTrue(resultEmbed.title().contains("Enable maintenance — Confirmed"));
      assertEquals(EmbedFactory.THEME_GOLD, resultEmbed.color());
      assertTrue(confirmed.lastEdit().buttons().stream().allMatch(BotButton::disabled));
      assertEquals(
          List.of("maintenance setreason Planned work", "maintenance on global"),
          fixture.dispatched);
      assertEquals(1, fixture.audits.size());
      AuditRecord audit = fixture.audits.get(0);
      assertEquals(OWNER_ID, audit.actorId());
      assertEquals("alice", audit.actorUsername());
      assertEquals("Enable maintenance", audit.action());
      assertEquals("reason: Planned work", audit.detail());
      assertTrue(audit.outcome().startsWith("confirmed"));
      assertEquals(fixture.dispatched, audit.commands());
      assertNotNull(audit.timestamp());

      FakeResponder doubleClick = fixture.button(confirmId, OWNER);
      assertTrue(doubleClick.lastReply().embeds().get(0).description().contains("already been handled"));
      assertFalse(doubleClick.deferredEdit);
      assertEquals(2, fixture.dispatched.size());
      assertEquals(1, fixture.audits.size());
    }
  }

  @Test
  void cancelButtonAndOtherOwnerChecksWork() {
    try (Fixture fixture = new Fixture()) {
      FakeResponder prompt = fixture.command("off", OWNER);
      BotButton confirm = prompt.lastReply().buttons().get(0);
      BotButton cancel = prompt.lastReply().buttons().get(1);

      FakeResponder otherAdmin = fixture.button(confirm.customId(), OTHER_ADMIN);
      assertTrue(otherAdmin.lastReply().embeds().get(0).description()
          .contains("Only the user who started"));
      assertFalse(otherAdmin.deferredEdit);
      assertTrue(fixture.dispatched.isEmpty());

      FakeResponder cancelled = fixture.button(cancel.customId(), OWNER);
      assertTrue(cancelled.deferredEdit);
      BotEmbed cancelledEmbed = cancelled.lastEdit().embeds().get(0);
      assertTrue(cancelledEmbed.title().contains("Disable maintenance cancelled"));
      assertTrue(cancelled.lastEdit().buttons().stream().allMatch(BotButton::disabled));
      assertTrue(fixture.dispatched.isEmpty());
      assertTrue(fixture.audits.isEmpty());

      FakeResponder reuse = fixture.button(confirm.customId(), OWNER);
      assertTrue(reuse.lastReply().embeds().get(0).description().contains("already been handled"));
    }
  }

  @Test
  void expiredConfirmationIsRejectedAndDisablesOriginalButtons() {
    try (Fixture fixture = new Fixture()) {
      FakeResponder prompt = fixture.command("on", Map.of(), OWNER);
      String confirmId = prompt.lastReply().buttons().get(0).customId();
      fixture.clock.addAndGet(60_000L);

      FakeResponder expired = fixture.button(confirmId, OWNER);
      assertTrue(expired.lastReply().embeds().get(0).description().contains("has expired"));
      assertFalse(expired.deferredEdit);
      assertTrue(fixture.dispatched.isEmpty());

      assertEquals(1, prompt.edits.size());
      BotEmbed expiredEmbed = prompt.lastEdit().embeds().get(0);
      assertTrue(expiredEmbed.title().contains("Confirmation expired"));
      assertTrue(prompt.lastEdit().buttons().stream().allMatch(BotButton::disabled));
    }
  }

  @Test
  void validationErrorsReplyWithoutCreatingConfirmations() {
    try (Fixture fixture = new Fixture()) {
      FakeResponder blankReason = fixture.command("on", Map.of("reason", "   "), OWNER);
      assertTrue(blankReason.lastReply().embeds().get(0).description().contains("Reason cannot be empty"));

      FakeResponder badDuration = fixture.command("start-timer", Map.of("duration", "forever"), OWNER);
      assertTrue(badDuration.lastReply().embeds().get(0).description().contains("Invalid duration"));

      FakeResponder badEnd = fixture.command("end-timer", Map.of("duration", "1h; stop"), OWNER);
      assertTrue(badEnd.lastReply().embeds().get(0).description().contains("Invalid duration"));

      FakeResponder badReason = fixture.command("reason", Map.of("text", "  "), OWNER);
      assertTrue(badReason.lastReply().embeds().get(0).description().contains("Reason cannot be empty"));

      assertTrue(fixture.dispatched.isEmpty());
    }
  }

  @Test
  void directReasonTimersAndUnknownCommandsFollowSpec() {
    try (Fixture fixture = new Fixture()) {
      fixture.state.set(new MaintenanceState(true, "old", "global", null));

      FakeResponder reason = fixture.command("reason", Map.of("text", "New reason"), OWNER);
      assertTrue(reason.deferredEphemeral);
      assertTrue(reason.lastEdit().embeds().get(0).title().contains("Confirmed"));
      assertEquals(List.of("maintenance setreason New reason"), fixture.dispatched);
      assertEquals("New reason", fixture.state.get().activeReason());
      assertEquals(1, fixture.audits.size());

      FakeResponder clear = fixture.command("reason", Map.of("text", "clear"), OWNER);
      assertTrue(clear.lastEdit().embeds().get(0).title().contains("Confirmed"));
      assertEquals("", fixture.state.get().activeReason());
      assertEquals(2, fixture.audits.size());

      FakeResponder startTimer = fixture.command("start-timer", Map.of("duration", "5m"), OWNER);
      assertTrue(startTimer.lastReply().embeds().get(0).fields().stream()
          .anyMatch(field -> field.name().equals("Duration") && field.value().equals("5m")));
      String timerConfirmId = startTimer.lastReply().buttons().get(0).customId();
      FakeResponder timerConfirmed = fixture.button(timerConfirmId, OWNER);
      assertTrue(timerConfirmed.lastEdit().embeds().get(0).title().contains("Start maintenance timer"));
      assertEquals("start", fixture.tracker.get().kind());

      FakeResponder endTimer = fixture.command("end-timer", Map.of("duration", "10m"), OWNER);
      assertTrue(endTimer.deferredEphemeral);
      assertTrue(endTimer.lastEdit().embeds().get(0).title().contains("Confirmed"));
      assertEquals("end", fixture.tracker.get().kind());

      FakeResponder cancelTimer = fixture.command("cancel-timer", OWNER);
      assertTrue(cancelTimer.lastEdit().embeds().get(0).title().contains("Confirmed"));
      assertEquals(null, fixture.tracker.get());

      FakeResponder unknown = fixture.command("console", OWNER);
      assertTrue(unknown.lastReply().embeds().get(0).description().contains("Unknown maintenance subcommand"));
      FakeResponder unknownButton = fixture.button("maint:confirm:not-a-nonce", OWNER);
      assertTrue(unknownButton.lastReply().embeds().get(0).description().contains("Unknown confirmation button"));
    }
  }
}
