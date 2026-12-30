package dev.maintenancebot.auth;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.maintenancebot.bot.InteractionIdentity;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AuthorizationTest {
  private static final long GUILD = 100L;
  private final Authorization authorization = new Authorization(GUILD, Set.of(10L), Set.of(20L));

  @Test
  void authorizesAllowlistedUserInConfiguredGuild() {
    assertTrue(authorization.isAuthorized(new InteractionIdentity(20L, "user", GUILD, Set.of())));
  }

  @Test
  void authorizesMemberWithAllowlistedRoleInConfiguredGuild() {
    assertTrue(authorization.isAuthorized(new InteractionIdentity(99L, "user", GUILD, Set.of(5L, 10L))));
  }

  @Test
  void rejectsWrongGuildUnknownUserUnknownRoleAndDirectMessages() {
    assertFalse(authorization.isAuthorized(new InteractionIdentity(20L, "user", GUILD + 1, Set.of(10L))));
    assertFalse(authorization.isAuthorized(new InteractionIdentity(21L, "user", GUILD, Set.of(11L))));
    assertFalse(authorization.isAuthorized(new InteractionIdentity(20L, "user", null, Set.of(10L))));
    assertFalse(authorization.isAuthorized(null));
  }
}
