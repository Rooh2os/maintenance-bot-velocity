package dev.maintenancebot.config;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public record BotConfig(
    String discordToken,
    long discordGuildId,
    Long discordApplicationId,
    Set<Long> adminRoleIds,
    Set<Long> adminUserIds,
    Long auditChannelId,
    boolean dryRun,
    Path maintenanceConfigPath,
    Path logPath) {

  public static BotConfig loadFromEnvironment(Path serverRoot) throws ConfigException {
    return load(System.getenv(), serverRoot);
  }

  public static BotConfig load(Map<String, String> env, Path serverRoot) throws ConfigException {
    if (serverRoot == null) {
      throw new ConfigException("Proxy server directory could not be determined.");
    }
    Path root = serverRoot.toAbsolutePath().normalize();

    String rawToken = env.get("DISCORD_TOKEN");
    if (rawToken != null
        && (rawToken.indexOf('\r') >= 0 || rawToken.indexOf('\n') >= 0 || rawToken.indexOf('\0') >= 0)) {
      throw new ConfigException("DISCORD_TOKEN must not contain line breaks or control characters.");
    }
    String token = required(env, "DISCORD_TOKEN");

    long guildId = requiredLong(env, "DISCORD_GUILD_ID");

    Set<Long> adminRoleIds = parseIdList(env, "DISCORD_ADMIN_ROLE_IDS");
    Set<Long> adminUserIds = parseIdList(env, "DISCORD_ADMIN_USER_IDS");
    if (adminRoleIds.isEmpty() && adminUserIds.isEmpty()) {
      throw new ConfigException(
          "At least one admin role ID (DISCORD_ADMIN_ROLE_IDS) or admin user ID (DISCORD_ADMIN_USER_IDS) is required.");
    }

    Long applicationId = optionalLong(env, "DISCORD_APPLICATION_ID");
    Long auditChannelId = optionalLong(env, "DISCORD_AUDIT_CHANNEL_ID");
    boolean dryRun = parseBoolean(env, "DRY_RUN", false);

    Path maintenanceConfigPath = parsePath(
        env,
        "PROXY_MAINTENANCE_CONFIG_PATH",
        root.resolve("plugins/maintenance/config.yml"));
    Path logPath = parsePath(env, "PROXY_LOG_PATH", root.resolve("logs/latest.log"));

    return new BotConfig(
        token,
        guildId,
        applicationId,
        Set.copyOf(adminRoleIds),
        Set.copyOf(adminUserIds),
        auditChannelId,
        dryRun,
        maintenanceConfigPath,
        logPath);
  }

  private static String raw(Map<String, String> env, String key) {
    String value = env.get(key);
    if (value == null) {
      return null;
    }
    String trimmed = value.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }

  private static String required(Map<String, String> env, String key) throws ConfigException {
    String value = raw(env, key);
    if (value == null) {
      throw new ConfigException(key + " is required.");
    }
    return value;
  }

  private static Long parseLongValue(String key, String value) throws ConfigException {
    if (!value.matches("\\d{1,20}")) {
      throw new ConfigException(key + " must be a numeric Discord ID.");
    }
    try {
      long parsed = Long.parseLong(value);
      if (parsed <= 0) {
        throw new ConfigException(key + " must be a positive numeric Discord ID.");
      }
      return parsed;
    } catch (NumberFormatException e) {
      throw new ConfigException(key + " must be a numeric Discord ID.");
    }
  }

  private static long requiredLong(Map<String, String> env, String key) throws ConfigException {
    Long value = parseLongValue(key, required(env, key));
    assert value != null;
    return value;
  }

  private static Long optionalLong(Map<String, String> env, String key) throws ConfigException {
    String value = raw(env, key);
    if (value == null) {
      return null;
    }
    return parseLongValue(key, value);
  }

  private static Set<Long> parseIdList(Map<String, String> env, String key) throws ConfigException {
    String value = raw(env, key);
    Set<Long> ids = new LinkedHashSet<>();
    if (value == null) {
      return ids;
    }
    for (String token : Arrays.stream(value.split(",", -1)).map(String::trim).toList()) {
      if (token.isEmpty()) {
        continue;
      }
      Long id = parseLongValue(key, token);
      assert id != null;
      ids.add(id);
    }
    return ids;
  }

  private static boolean parseBoolean(Map<String, String> env, String key, boolean defaultValue) throws ConfigException {
    String value = raw(env, key);
    if (value == null) {
      return defaultValue;
    }
    if (value.equalsIgnoreCase("true")) {
      return true;
    }
    if (value.equalsIgnoreCase("false")) {
      return false;
    }
    throw new ConfigException(key + " must be either true or false.");
  }

  private static Path parsePath(Map<String, String> env, String key, Path defaultPath) throws ConfigException {
    String value = raw(env, key);
    if (value == null) {
      return defaultPath;
    }
    try {
      return Path.of(value).toAbsolutePath().normalize();
    } catch (InvalidPathException e) {
      throw new ConfigException(key + " is not a valid filesystem path.");
    }
  }
}
