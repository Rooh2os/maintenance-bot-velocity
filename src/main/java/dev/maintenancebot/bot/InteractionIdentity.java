package dev.maintenancebot.bot;

import java.util.Set;

public record InteractionIdentity(long userId, String username, Long guildId, Set<Long> roleIds) {
  public InteractionIdentity {
    roleIds = roleIds == null ? Set.of() : Set.copyOf(roleIds);
  }
}
