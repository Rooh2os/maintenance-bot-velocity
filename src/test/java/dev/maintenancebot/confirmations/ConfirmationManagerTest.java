package dev.maintenancebot.confirmations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ConfirmationManagerTest {
  @Test
  void generatesRandomNonceAndConsumesOnlyOnceForOwnerAndGuild() {
    AtomicLong now = new AtomicLong(1000L);
    try (ConfirmationManager manager = new ConfirmationManager(Duration.ofSeconds(60), now::get, nullOrNoop())) {
      String nonce = manager.create(ConfirmationAction.ON, "reason", 42L, 7L, ignored -> {
      });
      assertTrue(nonce.matches("[a-f0-9]{32}"));
      assertEquals(ConfirmationIds.confirm(nonce), ConfirmationIds.confirm(nonce));
      assertNotNull(ConfirmationIds.parse(ConfirmationIds.confirm(nonce)));
      assertEquals(ConfirmationIds.ButtonKind.CANCEL, ConfirmationIds.parse(ConfirmationIds.cancel(nonce)).kind());

      ConfirmationManager.ConsumeResult wrongUser = manager.consume(nonce, 43L, 7L);
      assertEquals(ConfirmationManager.ConsumeStatus.FORBIDDEN, wrongUser.status());
      assertEquals(ConfirmationManager.ConsumeStatus.FORBIDDEN, manager.consume(nonce, 42L, 8L).status());

      ConfirmationManager.ConsumeResult consumed = manager.consume(nonce, 42L, 7L);
      assertEquals(ConfirmationManager.ConsumeStatus.CONSUMED, consumed.status());
      assertEquals(ConfirmationAction.ON, consumed.entry().action());
      assertEquals("reason", consumed.entry().payload());

      assertEquals(ConfirmationManager.ConsumeStatus.USED, manager.consume(nonce, 42L, 7L).status());
      assertEquals(ConfirmationManager.ConsumeStatus.UNKNOWN, manager.consume("0".repeat(32), 42L, 7L).status());
    }
  }

  @Test
  void expiredNonceIsRejectedAndInvokesExpiryCallbackOnce() {
    AtomicLong now = new AtomicLong(1000L);
    AtomicReference<String> expiredNonce = new AtomicReference<>();
    try (ConfirmationManager manager = new ConfirmationManager(Duration.ofSeconds(60), now::get, nullOrNoop())) {
      String nonce = manager.create(ConfirmationAction.OFF, null, 42L, 7L, expiredNonce::set);
      now.set(1000L + 60_000L);

      assertEquals(ConfirmationManager.ConsumeStatus.EXPIRED, manager.consume(nonce, 42L, 7L).status());
      assertEquals(nonce, expiredNonce.get());
      assertEquals(ConfirmationManager.ConsumeStatus.EXPIRED, manager.consume(nonce, 42L, 7L).status());
    }
  }

  @Test
  void schedulerDisablesPromptAfterShortTtl() throws Exception {
    CountDownLatch latch = new CountDownLatch(1);
    AtomicReference<String> callbackNonce = new AtomicReference<>();
    try (ConfirmationManager manager = new ConfirmationManager(Duration.ofMillis(40), System::currentTimeMillis, nullOrNoop())) {
      String nonce = manager.create(ConfirmationAction.START_TIMER, "5m", 42L, 7L, value -> {
        callbackNonce.set(value);
        latch.countDown();
      });
      assertTrue(latch.await(2, TimeUnit.SECONDS));
      assertEquals(nonce, callbackNonce.get());
      assertEquals(ConfirmationManager.ConsumeStatus.EXPIRED, manager.consume(nonce, 42L, 7L).status());
    }
  }

  @Test
  void rejectInvalidTtlAndMalformedButtonIds() {
    assertThrows(IllegalArgumentException.class,
        () -> new ConfirmationManager(Duration.ZERO, System::currentTimeMillis, nullOrNoop()));
    assertNull(ConfirmationIds.parse(null));
    assertNull(ConfirmationIds.parse("maint:confirm:123"));
    assertNull(ConfirmationIds.parse("maint:other:" + "a".repeat(32)));
  }

  private static dev.maintenancebot.bot.BotLogger nullOrNoop() {
    return dev.maintenancebot.bot.BotLogger.NOOP;
  }
}
