package dev.maintenancebot.auth;

import dev.maintenancebot.bot.InteractionIdentity;
import dev.maintenancebot.config.BotConfig;
import java.util.Set;

/** Server-side authorization boundary for every command and button interaction. */
public final class Authorization {
  private final long guildId;
  private final Set<Long> adminRoleIds;
  private final Set<Long> adminUserIds;

  public Authorization(BotConfig config) {
    this.guildId = config.discordGuildId();
    this.adminRoleIds = config.adminRoleIds();
    this.adminUserIds = config.adminUserIds();
  }

  public Authorization(long guildId, Set<Long> adminRoleIds, Set<Long> adminUserIds) {
    this.guildId = guildId;
    this.adminRoleIds = Set.copyOf(adminRoleIds);
    this.adminUserIds = Set.copyOf(adminUserIds);
  }

  public boolean isAuthorized(InteractionIdentity identity) {
    if (identity == null) {
      return false;
    }
    if (identity.guildId() == null || identity.guildId() != guildId) {
      return false;
    }
    if (adminUserIds.contains(identity.userId())) {
      return true;
    }
    for (Long roleId : identity.roleIds()) {
      if (adminRoleIds.contains(roleId)) {
        return true;
      }
    }
    return false;
  }
}
