package dev.maintenancebot;

import com.google.inject.Inject;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.maintenancebot.audit.AuditService;
import dev.maintenancebot.audit.AuditSink;
import dev.maintenancebot.auth.Authorization;
import dev.maintenancebot.bot.BotLogger;
import dev.maintenancebot.bot.InteractionController;
import dev.maintenancebot.command.MaintenanceBotCommand;
import dev.maintenancebot.config.BotConfig;
import dev.maintenancebot.config.ConfigDiagnostics;
import dev.maintenancebot.config.ConfigException;
import dev.maintenancebot.config.MaintenanceConfigFile;
import dev.maintenancebot.confirmations.ConfirmationManager;
import dev.maintenancebot.discord.JdaAuditSink;
import dev.maintenancebot.discord.JdaEventListener;
import dev.maintenancebot.service.FileLogSource;
import dev.maintenancebot.service.MaintenanceService;
import dev.maintenancebot.service.ProxyStatus;
import dev.maintenancebot.service.TimerTracker;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.entities.Activity;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.slf4j.Logger;

/** Velocity plugin entry point. Startup, shutdown, and config errors never mutate Maintenance. */
@Plugin(
    id = "maintenancebot",
    name = "Velocity Maintenance Bot",
    version = "1.1.0",
    description = "Lets authorized Discord staff check and control the Velocity Maintenance plugin.",
    authors = {"Velocity Maintenance Bot contributors"})
public final class MaintenanceBotPlugin {
  private static final Duration CONFIRMATION_TTL = Duration.ofSeconds(60);

  private final ProxyServer server;
  private final Logger logger;
  private final Path dataDirectory;
  private final BotLogger botLogger;
  private final Object runtimeLock = new Object();
  private RuntimeHandle runtime;
  private CommandMeta commandMeta;
  private boolean shuttingDown;

  @Inject
  public MaintenanceBotPlugin(ProxyServer server, Logger logger, @DataDirectory Path dataDirectory) {
    this.server = server;
    this.logger = logger;
    this.dataDirectory = dataDirectory;
    this.botLogger = adaptLogger(logger);
  }

  @Subscribe
  public void onProxyInitialize(ProxyInitializeEvent event) {
    registerCommands();
    synchronized (runtimeLock) {
      if (runtime != null || shuttingDown) {
        return;
      }
    }

    Path serverRoot = determineServerRoot(dataDirectory);
    Path configFile;
    try {
      configFile = BotConfig.configFile(dataDirectory);
      boolean created = BotConfig.ensureDefaultConfig(dataDirectory);
      if (created) {
        logger.warn("Created default configuration at " + configFile
            + ". Fill in the required values, then run /maintenancebot test and /maintenancebot reload.");
      }
    } catch (ConfigException e) {
      logger.error("Discord maintenance bot is disabled due to configuration error: " + e.getMessage());
      return;
    }

    BotConfig loaded;
    try {
      loaded = BotConfig.load(configFile, serverRoot);
    } catch (ConfigException e) {
      // Fail closed: do not connect Discord or run any Maintenance action when config is invalid.
      logger.error("Discord maintenance bot is disabled due to configuration error: " + e.getMessage()
          + " Run /maintenancebot test in the proxy console after editing " + configFile + ".");
      return;
    } catch (RuntimeException e) {
      logger.error("Discord maintenance bot is disabled because configuration could not be loaded: "
          + safeError(e));
      return;
    }

    RuntimeHandle started;
    try {
      started = buildRuntime(loaded);
    } catch (RuntimeException e) {
      logger.error("Discord maintenance bot failed to start: " + safeError(e));
      return;
    }

    synchronized (runtimeLock) {
      if (shuttingDown) {
        started.close();
        return;
      }
      runtime = started;
    }
    logger.info("Velocity Maintenance Bot connected to Discord"
        + (loaded.dryRun() ? " (DRY_RUN=true: mutating commands are logged, not dispatched)." : ".")
        + " Configuration: " + configFile);
  }

  @Subscribe
  public void onProxyShutdown(ProxyShutdownEvent event) {
    RuntimeHandle current;
    CommandMeta meta;
    synchronized (runtimeLock) {
      shuttingDown = true;
      current = runtime;
      runtime = null;
      meta = commandMeta;
      commandMeta = null;
    }
    if (meta != null) {
      try {
        server.getCommandManager().unregister(meta);
      } catch (RuntimeException ignored) {
        // Command manager may already be shutting down.
      }
    }
    if (current != null) {
      current.close();
    }
  }

  private RuntimeHandle buildRuntime(BotConfig loaded) {
    TimerTracker timerTracker = new TimerTracker();
    MaintenanceService service = new MaintenanceService(
        () -> MaintenanceConfigFile.read(loaded.maintenanceConfigPath()),
        this::readProxyStatus,
        command -> server.getCommandManager().executeAsync(server.getConsoleCommandSource(), command),
        new FileLogSource(loaded.logPath()),
        timerTracker,
        botLogger,
        MaintenanceService.Options.defaults(loaded.dryRun()));

    AtomicReference<JDA> jdaReference = new AtomicReference<>();
    AuditSink auditSink = loaded.auditChannelId() == null
        ? null
        : new JdaAuditSink(jdaReference::get, loaded.auditChannelId());
    AuditService audit = new AuditService(auditSink, botLogger);
    ConfirmationManager confirmationManager =
        new ConfirmationManager(CONFIRMATION_TTL, System::currentTimeMillis, botLogger);
    InteractionController controller = new InteractionController(
        new Authorization(loaded),
        service,
        confirmationManager,
        audit,
        botLogger);
    ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    JdaEventListener listener = new JdaEventListener(controller, loaded, botLogger, executor);

    JDA built;
    try {
      // JDA 6 always includes the base GUILDS intent; an empty optional intent list requests no
      // privileged or unneeded gateway intents.
      built = JDABuilder.createLight(loaded.discordToken(), List.of())
          .setActivity(Activity.playing("Maintenance"))
          .addEventListeners(listener)
          .build();
    } catch (RuntimeException e) {
      confirmationManager.close();
      executor.shutdownNow();
      throw e;
    }
    jdaReference.set(built);
    return new RuntimeHandle(built, confirmationManager, executor, loaded);
  }

  private void registerCommands() {
    try {
      CommandMeta meta = server.getCommandManager()
          .metaBuilder("maintenancebot")
          .aliases("maintenance-bot", "vmb")
          .plugin(this)
          .build();
      server.getCommandManager().register(meta, new MaintenanceBotCommand(new ConfigCommandHandler()));
      synchronized (runtimeLock) {
        commandMeta = meta;
      }
    } catch (RuntimeException e) {
      logger.warn("Failed to register /maintenancebot command: " + safeError(e));
    }
  }

  private List<Component> handleReload() {
    synchronized (runtimeLock) {
      if (shuttingDown) {
        return List.of(error("Configuration cannot be reloaded while the proxy is shutting down."));
      }
      Path serverRoot = determineServerRoot(dataDirectory);
      Path configFile;
      try {
        configFile = BotConfig.configFile(dataDirectory);
        BotConfig.ensureDefaultConfig(dataDirectory);
      } catch (ConfigException e) {
        return reloadFailure("Configuration reload failed: " + e.getMessage(), runtime != null);
      }

      BotConfig loaded;
      try {
        loaded = BotConfig.load(configFile, serverRoot);
      } catch (ConfigException e) {
        return reloadFailure("Configuration reload failed: " + e.getMessage(), runtime != null);
      } catch (RuntimeException e) {
        return reloadFailure("Configuration reload failed: " + safeError(e), runtime != null);
      }

      RuntimeHandle old = runtime;
      runtime = null;
      if (old != null) {
        old.close();
      }
      RuntimeHandle next;
      try {
        next = buildRuntime(loaded);
      } catch (RuntimeException e) {
        return List.of(
            error("Configuration reload failed: Discord bot could not start: " + safeError(e)),
            gray("The Discord bot is stopped. Fix " + configFile + " and run /maintenancebot reload."));
      }
      runtime = next;
      return List.of(
          success("Configuration reloaded from " + configFile + "."),
          success("Discord bot connected"
              + (loaded.dryRun()
                  ? " (DRY_RUN=true: mutating commands are logged, not dispatched)."
                  : ".")));
    }
  }

  private List<Component> reloadFailure(String message, boolean previousRuntimeActive) {
    List<Component> lines = new ArrayList<>();
    lines.add(error(message));
    lines.add(gray(previousRuntimeActive
        ? "The previous Discord bot configuration remains active."
        : "The Discord bot is not running."));
    lines.add(gray("Run /maintenancebot test to diagnose the configuration."));
    return List.copyOf(lines);
  }

  private List<Component> handleTest() {
    Path serverRoot = determineServerRoot(dataDirectory);
    Path configFile;
    try {
      configFile = BotConfig.configFile(dataDirectory);
    } catch (ConfigException e) {
      return List.of(error("Configuration test failed: " + e.getMessage()));
    }
    ConfigDiagnostics.Report report = ConfigDiagnostics.run(configFile, serverRoot);
    List<Component> lines = new ArrayList<>();
    lines.add(Component.text("Velocity Maintenance Bot configuration test", NamedTextColor.GOLD));
    lines.add(gray("Config file: " + configFile));
    for (ConfigDiagnostics.Check check : report.checks()) {
      String prefix = check.ok() ? "[PASS] " : "[FAIL] ";
      lines.add(Component.text(
          prefix + check.label() + ": " + check.detail(),
          check.ok() ? NamedTextColor.GREEN : NamedTextColor.RED));
    }
    RuntimeStatus status = runtimeStatus();
    lines.add(Component.text(
        "Discord runtime: " + status.summary(),
        status.active() ? NamedTextColor.GREEN : NamedTextColor.YELLOW));
    lines.add(Component.text(
        "Result: " + (report.passed() ? "PASS" : "FAIL"),
        report.passed() ? NamedTextColor.GREEN : NamedTextColor.RED));
    return List.copyOf(lines);
  }

  private RuntimeStatus runtimeStatus() {
    RuntimeHandle current;
    synchronized (runtimeLock) {
      current = runtime;
    }
    if (current == null) {
      return new RuntimeStatus(false, "not running");
    }
    String jdaStatus;
    try {
      jdaStatus = current.jda.getStatus().name();
    } catch (RuntimeException e) {
      jdaStatus = "unknown";
    }
    return new RuntimeStatus(
        true,
        "active (JDA=" + jdaStatus + ", dry-run=" + current.config.dryRun() + ")");
  }

  private ProxyStatus readProxyStatus() {
    return new ProxyStatus(!server.isShuttingDown(), server.getPlayerCount());
  }

  private static Path determineServerRoot(Path dataDirectory) {
    Path fallback = Path.of("").toAbsolutePath().normalize();
    if (dataDirectory == null) {
      return fallback;
    }
    Path absolute = dataDirectory.toAbsolutePath().normalize();
    Path pluginsDirectory = absolute.getParent();
    Path serverRoot = pluginsDirectory == null ? null : pluginsDirectory.getParent();
    return serverRoot == null ? fallback : serverRoot;
  }

  private static BotLogger adaptLogger(Logger logger) {
    return new BotLogger() {
      @Override
      public void info(String message) {
        logger.info(message);
      }

      @Override
      public void warn(String message) {
        logger.warn(message);
      }

      @Override
      public void error(String message) {
        logger.error(message);
      }
    };
  }

  private static String safeError(Throwable error) {
    if (error == null) {
      return "unknown error";
    }
    String message = error.getMessage();
    if (message == null || message.isBlank()) {
      return error.getClass().getSimpleName();
    }
    String cleaned = message.replaceAll("\\s+", " ").strip();
    return cleaned.length() <= 200 ? cleaned : cleaned.substring(0, 200) + "…";
  }

  private static Component success(String text) {
    return Component.text(text, NamedTextColor.GREEN);
  }

  private static Component error(String text) {
    return Component.text(text, NamedTextColor.RED);
  }

  private static Component gray(String text) {
    return Component.text(text, NamedTextColor.GRAY);
  }

  private record RuntimeStatus(boolean active, String summary) {
  }

  private final class ConfigCommandHandler implements MaintenanceBotCommand.Handler {
    @Override
    public List<Component> reload() {
      return handleReload();
    }

    @Override
    public List<Component> test() {
      return handleTest();
    }
  }

  private static final class RuntimeHandle {
    private final JDA jda;
    private final ConfirmationManager confirmations;
    private final ExecutorService executor;
    private final BotConfig config;

    private RuntimeHandle(
        JDA jda,
        ConfirmationManager confirmations,
        ExecutorService executor,
        BotConfig config) {
      this.jda = jda;
      this.confirmations = confirmations;
      this.executor = executor;
      this.config = config;
    }

    private void close() {
      try {
        confirmations.close();
      } catch (RuntimeException ignored) {
        // Best effort cleanup.
      }
      try {
        executor.shutdownNow();
      } catch (RuntimeException ignored) {
        // Best effort cleanup.
      }
      try {
        jda.shutdown();
      } catch (RuntimeException ignored) {
        // Best effort cleanup.
      }
    }
  }
}
