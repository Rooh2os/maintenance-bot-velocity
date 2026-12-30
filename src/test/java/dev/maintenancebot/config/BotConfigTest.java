package dev.maintenancebot.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BotConfigTest {
  @TempDir
  Path serverRoot;

  private Map<String, String> validEnv() {
    Map<String, String> env = new HashMap<>();
    env.put("DISCORD_TOKEN", "test-token-placeholder");
    env.put("DISCORD_GUILD_ID", "100000000000000001");
    env.put("DISCORD_ADMIN_ROLE_IDS", "200000000000000001, 200000000000000002");
    return env;
  }

  @Test
  void loadsRequiredAndOptionalValues() throws Exception {
    Map<String, String> env = validEnv();
    env.put("DISCORD_ADMIN_USER_IDS", "300000000000000001");
    env.put("DISCORD_APPLICATION_ID", "400000000000000001");
    env.put("DISCORD_AUDIT_CHANNEL_ID", "500000000000000001");
    env.put("DRY_RUN", "true");
    env.put("PROXY_MAINTENANCE_CONFIG_PATH", serverRoot.resolve("custom-config.yml").toString());
    env.put("PROXY_LOG_PATH", serverRoot.resolve("custom.log").toString());

    BotConfig config = BotConfig.load(env, serverRoot);

    assertEquals("test-token-placeholder", config.discordToken());
    assertEquals(100000000000000001L, config.discordGuildId());
    assertEquals(Set.of(200000000000000001L, 200000000000000002L), config.adminRoleIds());
    assertEquals(Set.of(300000000000000001L), config.adminUserIds());
    assertEquals(400000000000000001L, config.discordApplicationId());
    assertEquals(500000000000000001L, config.auditChannelId());
    assertTrue(config.dryRun());
    assertEquals(serverRoot.resolve("custom-config.yml").toAbsolutePath().normalize(), config.maintenanceConfigPath());
    assertEquals(serverRoot.resolve("custom.log").toAbsolutePath().normalize(), config.logPath());
  }

  @Test
  void derivesDefaultPathsFromServerRoot() throws Exception {
    BotConfig config = BotConfig.load(validEnv(), serverRoot);

    assertEquals(
        serverRoot.resolve("plugins/maintenance/config.yml").toAbsolutePath().normalize(),
        config.maintenanceConfigPath());
    assertEquals(
        serverRoot.resolve("logs/latest.log").toAbsolutePath().normalize(),
        config.logPath());
    assertFalse(config.dryRun());
    assertNull(config.discordApplicationId());
    assertNull(config.auditChannelId());
  }

  @Test
  void allowsUserAllowlistWithoutRoles() throws Exception {
    Map<String, String> env = validEnv();
    env.remove("DISCORD_ADMIN_ROLE_IDS");
    env.put("DISCORD_ADMIN_USER_IDS", "300000000000000001");

    BotConfig config = BotConfig.load(env, serverRoot);

    assertTrue(config.adminRoleIds().isEmpty());
    assertEquals(Set.of(300000000000000001L), config.adminUserIds());
  }

  @Test
  void failsClosedWithoutTokenOrGuild() {
    Map<String, String> noToken = validEnv();
    noToken.remove("DISCORD_TOKEN");
    assertThrows(ConfigException.class, () -> BotConfig.load(noToken, serverRoot));

    Map<String, String> noGuild = validEnv();
    noGuild.remove("DISCORD_GUILD_ID");
    assertThrows(ConfigException.class, () -> BotConfig.load(noGuild, serverRoot));

    Map<String, String> noAllowlist = validEnv();
    noAllowlist.remove("DISCORD_ADMIN_ROLE_IDS");
    ConfigException error = assertThrows(ConfigException.class, () -> BotConfig.load(noAllowlist, serverRoot));
    assertTrue(error.getMessage().contains("DISCORD_ADMIN_ROLE_IDS"));
  }

  @Test
  void rejectsInvalidValuesAndNeverEchoesToken() {
    Map<String, String> newlineToken = validEnv();
    String syntheticToken = "unit-test-fake-token";
    newlineToken.put("DISCORD_TOKEN", syntheticToken + "\n");
    ConfigException tokenError = assertThrows(ConfigException.class, () -> BotConfig.load(newlineToken, serverRoot));
    assertFalse(tokenError.getMessage().contains(syntheticToken));

    Map<String, String> badGuild = validEnv();
    badGuild.put("DISCORD_GUILD_ID", "not-a-number");
    assertThrows(ConfigException.class, () -> BotConfig.load(badGuild, serverRoot));

    Map<String, String> zeroGuild = validEnv();
    zeroGuild.put("DISCORD_GUILD_ID", "0");
    assertThrows(ConfigException.class, () -> BotConfig.load(zeroGuild, serverRoot));

    Map<String, String> badRole = validEnv();
    badRole.put("DISCORD_ADMIN_ROLE_IDS", "123,abc");
    assertThrows(ConfigException.class, () -> BotConfig.load(badRole, serverRoot));

    Map<String, String> badBoolean = validEnv();
    badBoolean.put("DRY_RUN", "yes");
    assertThrows(ConfigException.class, () -> BotConfig.load(badBoolean, serverRoot));

    assertThrows(ConfigException.class, () -> BotConfig.load(validEnv(), null));
  }
}
