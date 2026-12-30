package dev.maintenancebot.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BotConfigTest {
  @TempDir
  Path serverRoot;

  @TempDir
  Path dataDirectory;

  private Path writeConfig(String content) throws Exception {
    Path configFile = dataDirectory.resolve("config.yml");
    Files.writeString(configFile, content);
    return configFile;
  }

  private Path validMinimalConfig() throws Exception {
    return writeConfig("""
        discord:
          token: "unit-test-fake-token"
          guild-id: 100000000000000001
          admin-role-ids:
            - 200000000000000001
            - 200000000000000002
        """);
  }

  @Test
  void loadsRequiredAndOptionalValues() throws Exception {
    Path configFile = writeConfig("""
        discord:
          token: "unit-test-fake-token"
          guild-id: 100000000000000001
          admin-role-ids:
            - 200000000000000001
            - "200000000000000002"
          admin-user-ids:
            - 300000000000000001
          application-id: 400000000000000001
          audit-channel-id: 500000000000000001
        maintenance:
          dry-run: true
          config-path: "custom-config.yml"
          log-path: "logs/custom.log"
        """);

    BotConfig config = BotConfig.load(configFile, serverRoot);

    assertEquals("unit-test-fake-token", config.discordToken());
    assertEquals(100000000000000001L, config.discordGuildId());
    assertEquals(Set.of(200000000000000001L, 200000000000000002L), config.adminRoleIds());
    assertEquals(Set.of(300000000000000001L), config.adminUserIds());
    assertEquals(400000000000000001L, config.discordApplicationId());
    assertEquals(500000000000000001L, config.auditChannelId());
    assertTrue(config.dryRun());
    assertEquals(
        serverRoot.resolve("custom-config.yml").toAbsolutePath().normalize(),
        config.maintenanceConfigPath());
    assertEquals(
        serverRoot.resolve("logs/custom.log").toAbsolutePath().normalize(),
        config.logPath());
  }

  @Test
  void keepsAbsolutePathsAndDerivesDefaults() throws Exception {
    Path absoluteConfig = serverRoot.resolve("elsewhere/config.yml").toAbsolutePath();
    Path absoluteLog = serverRoot.resolve("elsewhere/latest.log").toAbsolutePath();
    Path configFile = writeConfig("""
        discord:
          token: "unit-test-fake-token"
          guild-id: 100000000000000001
          admin-role-ids: [200000000000000001]
        maintenance:
          config-path: "%s"
          log-path: "%s"
        """.formatted(absoluteConfig.toString().replace("\\", "\\\\"),
            absoluteLog.toString().replace("\\", "\\\\")));

    BotConfig config = BotConfig.load(configFile, serverRoot);
    assertEquals(absoluteConfig.normalize(), config.maintenanceConfigPath());
    assertEquals(absoluteLog.normalize(), config.logPath());

    Path defaultsFile = validMinimalConfig();
    BotConfig defaults = BotConfig.load(defaultsFile, serverRoot);
    assertEquals(
        serverRoot.resolve("plugins/maintenance/config.yml").toAbsolutePath().normalize(),
        defaults.maintenanceConfigPath());
    assertEquals(
        serverRoot.resolve("logs/latest.log").toAbsolutePath().normalize(),
        defaults.logPath());
    assertFalse(defaults.dryRun());
    assertNull(defaults.discordApplicationId());
    assertNull(defaults.auditChannelId());
  }

  @Test
  void allowsUserAllowlistWithoutRolesAndTreatsZeroOptionalIdsAsDisabled() throws Exception {
    Path configFile = writeConfig("""
        discord:
          token: "unit-test-fake-token"
          guild-id: "100000000000000001"
          admin-user-ids:
            - 300000000000000001
          application-id: 0
          audit-channel-id: 0
        """);

    BotConfig config = BotConfig.load(configFile, serverRoot);

    assertTrue(config.adminRoleIds().isEmpty());
    assertEquals(Set.of(300000000000000001L), config.adminUserIds());
    assertNull(config.discordApplicationId());
    assertNull(config.auditChannelId());
  }

  @Test
  void generatesDefaultConfigOnceAndFailsClosedUntilConfigured() throws Exception {
    assertTrue(BotConfig.ensureDefaultConfig(dataDirectory));
    Path configFile = BotConfig.configFile(dataDirectory);
    assertTrue(Files.exists(configFile));
    String generated = Files.readString(configFile);
    assertTrue(generated.contains("admin-role-ids"));

    ConfigException placeholderError = assertThrows(
        ConfigException.class, () -> BotConfig.load(configFile, serverRoot));
    assertTrue(placeholderError.getMessage().contains("placeholder"));

    assertFalse(BotConfig.ensureDefaultConfig(dataDirectory));
    assertEquals(generated, Files.readString(configFile));

    Files.writeString(configFile, """
        discord:
          token: "unit-test-fake-token"
          guild-id: 100000000000000001
          admin-role-ids: [200000000000000001]
        """);
    assertFalse(BotConfig.ensureDefaultConfig(dataDirectory));
    assertTrue(Files.readString(configFile).contains("unit-test-fake-token"));

    BotConfig loaded = BotConfig.load(configFile, serverRoot);
    assertEquals(100000000000000001L, loaded.discordGuildId());
  }

  @Test
  void exampleConfigMatchesGeneratedTemplate() throws Exception {
    Path example = Path.of("config.example.yml");
    assertTrue(Files.exists(example));
    assertEquals(BotConfig.defaultConfigTemplate(), Files.readString(example));
  }

  @Test
  void failsClosedWithoutRequiredValues() throws Exception {
    Path noToken = writeConfig("""
        discord:
          guild-id: 100000000000000001
          admin-role-ids: [200000000000000001]
        """);
    ConfigException tokenError = assertThrows(
        ConfigException.class, () -> BotConfig.load(noToken, serverRoot));
    assertTrue(tokenError.getMessage().contains("discord.token"));

    Path blankToken = writeConfig("""
        discord:
          token: "   "
          guild-id: 100000000000000001
          admin-role-ids: [200000000000000001]
        """);
    assertThrows(ConfigException.class, () -> BotConfig.load(blankToken, serverRoot));

    Path noGuild = writeConfig("""
        discord:
          token: "unit-test-fake-token"
          admin-role-ids: [200000000000000001]
        """);
    assertThrows(ConfigException.class, () -> BotConfig.load(noGuild, serverRoot));

    Path noAllowlist = writeConfig("""
        discord:
          token: "unit-test-fake-token"
          guild-id: 100000000000000001
        """);
    ConfigException allowlistError = assertThrows(
        ConfigException.class, () -> BotConfig.load(noAllowlist, serverRoot));
    assertTrue(allowlistError.getMessage().contains("discord.admin-role-ids"));

    Path missingFile = dataDirectory.resolve("missing.yml");
    assertThrows(ConfigException.class, () -> BotConfig.load(missingFile, serverRoot));

    Path valid = validMinimalConfig();
    assertThrows(ConfigException.class, () -> BotConfig.load(valid, null));
  }

  @Test
  void rejectsInvalidValuesAndNeverEchoesToken() throws Exception {
    String syntheticToken = "unit-test-fake-token-extra";
    Path spacedToken = writeConfig("""
        discord:
          token: "%s extra"
          guild-id: 100000000000000001
          admin-role-ids: [200000000000000001]
        """.formatted(syntheticToken));
    ConfigException tokenError = assertThrows(
        ConfigException.class, () -> BotConfig.load(spacedToken, serverRoot));
    assertFalse(tokenError.getMessage().contains(syntheticToken));

    Path malformed = writeConfig("""
        discord:
          token: "%s
          guild-id: 100000000000000001
        """.formatted(syntheticToken));
    ConfigException yamlError = assertThrows(
        ConfigException.class, () -> BotConfig.load(malformed, serverRoot));
    assertFalse(yamlError.getMessage().contains(syntheticToken));
    assertTrue(yamlError.getMessage().contains("not valid YAML"));

    Path badGuild = writeConfig("""
        discord:
          token: "unit-test-fake-token"
          guild-id: "not-a-number"
          admin-role-ids: [200000000000000001]
        """);
    assertThrows(ConfigException.class, () -> BotConfig.load(badGuild, serverRoot));

    Path zeroGuild = writeConfig("""
        discord:
          token: "unit-test-fake-token"
          guild-id: 0
          admin-role-ids: [200000000000000001]
        """);
    assertThrows(ConfigException.class, () -> BotConfig.load(zeroGuild, serverRoot));

    Path badRole = writeConfig("""
        discord:
          token: "unit-test-fake-token"
          guild-id: 100000000000000001
          admin-role-ids:
            - 123
            - "abc"
        """);
    assertThrows(ConfigException.class, () -> BotConfig.load(badRole, serverRoot));

    Path scalarRoleList = writeConfig("""
        discord:
          token: "unit-test-fake-token"
          guild-id: 100000000000000001
          admin-role-ids: "123,456"
        """);
    assertThrows(ConfigException.class, () -> BotConfig.load(scalarRoleList, serverRoot));

    Path badBoolean = writeConfig("""
        discord:
          token: "unit-test-fake-token"
          guild-id: 100000000000000001
          admin-role-ids: [200000000000000001]
        maintenance:
          dry-run: "yes"
        """);
    assertThrows(ConfigException.class, () -> BotConfig.load(badBoolean, serverRoot));

    Path unknownKey = writeConfig("""
        discord:
          token: "unit-test-fake-token"
          guild-id: 100000000000000001
          admin-role-ids: [200000000000000001]
          typo-key: true
        """);
    ConfigException unknownError = assertThrows(
        ConfigException.class, () -> BotConfig.load(unknownKey, serverRoot));
    assertTrue(unknownError.getMessage().contains("discord.typo-key"));

    Path duplicateKey = writeConfig("""
        discord:
          token: "unit-test-fake-token"
          token: "other-token"
          guild-id: 100000000000000001
          admin-role-ids: [200000000000000001]
        """);
    assertThrows(ConfigException.class, () -> BotConfig.load(duplicateKey, serverRoot));

    Path empty = writeConfig("");
    assertThrows(ConfigException.class, () -> BotConfig.load(empty, serverRoot));

    Path listRoot = writeConfig("- not\n- a\n- mapping\n");
    assertThrows(ConfigException.class, () -> BotConfig.load(listRoot, serverRoot));

    Path missingSection = writeConfig("""
        maintenance:
          dry-run: false
        """);
    assertThrows(ConfigException.class, () -> BotConfig.load(missingSection, serverRoot));
  }
}
