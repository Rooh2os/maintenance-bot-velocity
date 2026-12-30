package dev.maintenancebot.config;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** Loads and validates the plugin's YAML configuration. */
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

  public static final String CONFIG_FILE_NAME = "config.yml";

  private static final String EXAMPLE_TOKEN = "REPLACE_WITH_DISCORD_BOT_TOKEN";

  private static final String DEFAULT_CONFIG_TEMPLATE = """
      # Velocity Maintenance Bot configuration.
      #
      # After editing this file, validate it with:
      #   /maintenancebot test
      # Then apply changes without restarting the proxy with:
      #   /maintenancebot reload
      #
      # The Discord bot token is a secret. Never commit or share this file.

      discord:
        # Required: bot token from the Discord Developer Portal.
        token: "REPLACE_WITH_DISCORD_BOT_TOKEN"

        # Required: numeric ID of the only Discord server (guild) allowed to use the bot.
        guild-id: 0

        # Optional: application ID. Leave 0 to let JDA derive it from the token.
        application-id: 0

        # Required: at least one role ID or user ID must be listed here.
        admin-role-ids: []
        admin-user-ids: []

        # Optional: channel ID for audit embeds. Leave 0 to disable Discord auditing.
        audit-channel-id: 0

      maintenance:
        # When true, mutating actions are logged and reported but no Velocity command is sent.
        dry-run: false

        # Paths are relative to the proxy root unless absolute.
        # Defaults: plugins/maintenance/config.yml and logs/latest.log
        config-path: "plugins/maintenance/config.yml"
        log-path: "logs/latest.log"
      """;

  private static final Set<String> ROOT_KEYS = Set.of("discord", "maintenance");
  private static final Set<String> DISCORD_KEYS = Set.of(
      "token",
      "guild-id",
      "application-id",
      "admin-role-ids",
      "admin-user-ids",
      "audit-channel-id");
  private static final Set<String> MAINTENANCE_KEYS = Set.of("dry-run", "config-path", "log-path");

  public static String defaultConfigTemplate() {
    return DEFAULT_CONFIG_TEMPLATE;
  }

  public static Path configFile(Path dataDirectory) throws ConfigException {
    if (dataDirectory == null) {
      throw new ConfigException("Plugin data directory could not be determined.");
    }
    return dataDirectory.toAbsolutePath().normalize().resolve(CONFIG_FILE_NAME);
  }

  /**
   * Creates a commented default config.yml when it is missing. Returns true when a new file was
   * written. Existing files are never modified.
   */
  public static boolean ensureDefaultConfig(Path dataDirectory) throws ConfigException {
    Path configFile = configFile(dataDirectory);
    if (Files.exists(configFile)) {
      return false;
    }
    try {
      Files.createDirectories(dataDirectory.toAbsolutePath().normalize());
      Files.writeString(
          configFile,
          DEFAULT_CONFIG_TEMPLATE,
          StandardCharsets.UTF_8,
          StandardOpenOption.CREATE_NEW,
          StandardOpenOption.WRITE);
    } catch (FileAlreadyExistsException e) {
      return false;
    } catch (IOException | SecurityException e) {
      throw new ConfigException("Could not write the default configuration file at " + configFile + ".");
    }
    restrictPermissions(configFile);
    return true;
  }

  private static void restrictPermissions(Path configFile) {
    try {
      Files.setPosixFilePermissions(configFile, PosixFilePermissions.fromString("rw-------"));
    } catch (UnsupportedOperationException | IOException | SecurityException ignored) {
      // Best effort only; the file still works on filesystems without POSIX permissions.
    }
  }

  public static BotConfig load(Path configFile, Path serverRoot) throws ConfigException {
    if (serverRoot == null) {
      throw new ConfigException("Proxy server directory could not be determined.");
    }
    if (configFile == null) {
      throw new ConfigException("Configuration file path could not be determined.");
    }
    Path root = serverRoot.toAbsolutePath().normalize();
    Path file = configFile.toAbsolutePath().normalize();

    String raw;
    try {
      raw = Files.readString(file, StandardCharsets.UTF_8);
    } catch (java.nio.file.NoSuchFileException e) {
      throw new ConfigException("Configuration file does not exist: " + file);
    } catch (IOException | SecurityException e) {
      throw new ConfigException("Configuration file could not be read: " + file);
    }

    Object document;
    try {
      LoaderOptions loaderOptions = new LoaderOptions();
      loaderOptions.setAllowDuplicateKeys(false);
      document = new Yaml(new SafeConstructor(loaderOptions)).load(raw);
    } catch (RuntimeException e) {
      // Never include the parser message: malformed input could contain the Discord token.
      throw new ConfigException("Configuration file is not valid YAML.");
    }

    if (document == null) {
      throw new ConfigException("Configuration file is empty.");
    }
    if (!(document instanceof Map<?, ?> rootMap)) {
      throw new ConfigException("Configuration file must contain a YAML mapping with discord and maintenance sections.");
    }
    validateKeys(rootMap, ROOT_KEYS, "");

    Map<?, ?> discord = requiredSection(rootMap, "discord");
    validateKeys(discord, DISCORD_KEYS, "discord");

    String token = parseToken(discord.get("token"));
    long guildId = parseRequiredId("discord.guild-id", discord.get("guild-id"));
    Set<Long> adminRoleIds = parseIdList("discord.admin-role-ids", discord.get("admin-role-ids"));
    Set<Long> adminUserIds = parseIdList("discord.admin-user-ids", discord.get("admin-user-ids"));
    if (adminRoleIds.isEmpty() && adminUserIds.isEmpty()) {
      throw new ConfigException(
          "At least one admin role ID (discord.admin-role-ids) or admin user ID (discord.admin-user-ids) is required.");
    }
    Long applicationId = parseOptionalId("discord.application-id", discord.get("application-id"));
    Long auditChannelId = parseOptionalId("discord.audit-channel-id", discord.get("audit-channel-id"));

    Map<?, ?> maintenance = optionalSection(rootMap, "maintenance");
    boolean dryRun = parseBoolean("maintenance.dry-run", maintenance.get("dry-run"), false);
    Path maintenanceConfigPath = parsePath(
        "maintenance.config-path",
        maintenance.get("config-path"),
        root,
        root.resolve("plugins/maintenance/config.yml"));
    Path logPath = parsePath(
        "maintenance.log-path",
        maintenance.get("log-path"),
        root,
        root.resolve("logs/latest.log"));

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

  private static void validateKeys(Map<?, ?> map, Set<String> allowed, String section) throws ConfigException {
    for (Object key : map.keySet()) {
      if (!(key instanceof String name)) {
        throw new ConfigException("Configuration contains a non-string key"
            + (section.isEmpty() ? "." : " in section " + section + "."));
      }
      if (!allowed.contains(name)) {
        throw new ConfigException("Unknown configuration key: "
            + (section.isEmpty() ? name : section + "." + name) + ".");
      }
    }
  }

  private static Map<?, ?> requiredSection(Map<?, ?> root, String name) throws ConfigException {
    Object value = root.get(name);
    if (value == null) {
      throw new ConfigException("Missing required section: " + name + ".");
    }
    if (!(value instanceof Map<?, ?> map)) {
      throw new ConfigException("Section " + name + " must be a YAML mapping.");
    }
    return map;
  }

  private static Map<?, ?> optionalSection(Map<?, ?> root, String name) throws ConfigException {
    Object value = root.get(name);
    if (value == null) {
      return Map.of();
    }
    if (!(value instanceof Map<?, ?> map)) {
      throw new ConfigException("Section " + name + " must be a YAML mapping.");
    }
    return map;
  }

  private static String parseToken(Object value) throws ConfigException {
    if (value == null) {
      throw new ConfigException("discord.token is required.");
    }
    if (!(value instanceof String raw)) {
      throw new ConfigException("discord.token must be a string.");
    }
    String token = raw.trim();
    if (token.isEmpty()) {
      throw new ConfigException("discord.token is required.");
    }
    if (token.equalsIgnoreCase(EXAMPLE_TOKEN)
        || token.toLowerCase(Locale.ROOT).startsWith("replace-with-")) {
      throw new ConfigException("discord.token still contains the example placeholder.");
    }
    for (int i = 0; i < token.length(); i++) {
      char c = token.charAt(i);
      if (Character.isWhitespace(c) || Character.isISOControl(c)) {
        throw new ConfigException("discord.token must not contain whitespace or control characters.");
      }
    }
    return token;
  }

  private static Long parseOptionalId(String key, Object value) throws ConfigException {
    if (value == null) {
      return null;
    }
    if (value instanceof String text && text.trim().isEmpty()) {
      return null;
    }
    long parsed = parseId(key, value);
    return parsed == 0 ? null : parsed;
  }

  private static long parseRequiredId(String key, Object value) throws ConfigException {
    long parsed = parseId(key, value);
    if (parsed <= 0) {
      throw new ConfigException(key + " must be a positive numeric Discord ID.");
    }
    return parsed;
  }

  private static long parseId(String key, Object value) throws ConfigException {
    if (value == null) {
      throw new ConfigException(key + " is required.");
    }
    String text;
    if (value instanceof String string) {
      text = string.trim();
    } else if (value instanceof Byte
        || value instanceof Short
        || value instanceof Integer
        || value instanceof Long
        || value instanceof BigInteger) {
      text = value.toString();
    } else {
      throw new ConfigException(key + " must be a numeric Discord ID.");
    }
    if (!text.matches("\\d{1,20}")) {
      throw new ConfigException(key + " must be a numeric Discord ID.");
    }
    try {
      long parsed = Long.parseLong(text);
      if (parsed < 0) {
        throw new ConfigException(key + " must be a positive numeric Discord ID.");
      }
      return parsed;
    } catch (NumberFormatException e) {
      throw new ConfigException(key + " must be a numeric Discord ID.");
    }
  }

  private static Set<Long> parseIdList(String key, Object value) throws ConfigException {
    Set<Long> ids = new LinkedHashSet<>();
    if (value == null) {
      return ids;
    }
    if (!(value instanceof List<?> list)) {
      throw new ConfigException(key + " must be a YAML list of Discord IDs.");
    }
    List<Long> parsed = new ArrayList<>();
    for (Object element : list) {
      if (element == null) {
        throw new ConfigException(key + " contains an invalid Discord ID.");
      }
      long id = parseRequiredId(key, element);
      parsed.add(id);
    }
    ids.addAll(parsed);
    return ids;
  }

  private static boolean parseBoolean(String key, Object value, boolean defaultValue) throws ConfigException {
    if (value == null) {
      return defaultValue;
    }
    if (!(value instanceof Boolean bool)) {
      throw new ConfigException(key + " must be true or false.");
    }
    return bool;
  }

  private static Path parsePath(String key, Object value, Path serverRoot, Path defaultPath)
      throws ConfigException {
    if (value == null) {
      return defaultPath.toAbsolutePath().normalize();
    }
    if (!(value instanceof String text)) {
      throw new ConfigException(key + " must be a string path.");
    }
    String trimmed = text.trim();
    if (trimmed.isEmpty()) {
      return defaultPath.toAbsolutePath().normalize();
    }
    try {
      Path parsed = Path.of(trimmed);
      Path resolved = parsed.isAbsolute() ? parsed : serverRoot.resolve(parsed);
      return resolved.toAbsolutePath().normalize();
    } catch (InvalidPathException | NullPointerException e) {
      throw new ConfigException(key + " is not a valid filesystem path.");
    }
  }
}
