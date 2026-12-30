package dev.maintenancebot;

import com.google.inject.Inject;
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
import dev.maintenancebot.config.BotConfig;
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
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.entities.Activity;
import org.slf4j.Logger;

/** Velocity plugin entry point. Startup and shutdown never mutate the Maintenance state. */
@Plugin(
    id = "maintenancebot",
    name = "Velocity Maintenance Bot",
    version = "1.0.0",
    description = "Lets authorized Discord staff check and control the Velocity Maintenance plugin.",
    authors = {"Velocity Maintenance Bot contributors"})
public final class MaintenanceBotPlugin {
  private static final Duration CONFIRMATION_TTL = Duration.ofSeconds(60);

  private final ProxyServer server;
  private final Logger logger;
  private final Path dataDirectory;
  private final BotLogger botLogger;
  private JDA jda;
  private ConfirmationManager confirmations;
  private ExecutorService interactionExecutor;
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
    synchronized (this) {
      if (jda != null || shuttingDown) {
        return;
      }
    }
    Path serverRoot = determineServerRoot(dataDirectory);
    BotConfig loaded;
    try {
      loaded = BotConfig.loadFromEnvironment(serverRoot);
    } catch (ConfigException e) {
      // Fail closed: do not connect Discord or run any Maintenance action when config is invalid.
      logger.error("Discord maintenance bot is disabled due to configuration error: " + e.getMessage());
      return;
    } catch (RuntimeException e) {
      logger.error("Discord maintenance bot is disabled because configuration could not be loaded: "
          + safeError(e));
      return;
    }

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
      logger.error("Discord maintenance bot failed to start: " + safeError(e));
      return;
    }

    synchronized (this) {
      this.jda = built;
      this.confirmations = confirmationManager;
      this.interactionExecutor = executor;
      jdaReference.set(built);
    }
    logger.info("Velocity Maintenance Bot connected to Discord"
        + (loaded.dryRun() ? " (DRY_RUN=true: mutating commands are logged, not dispatched)." : "."));
  }

  @Subscribe
  public void onProxyShutdown(ProxyShutdownEvent event) {
    JDA currentJda;
    ConfirmationManager currentConfirmations;
    ExecutorService currentExecutor;
    synchronized (this) {
      shuttingDown = true;
      currentJda = jda;
      currentConfirmations = confirmations;
      currentExecutor = interactionExecutor;
      jda = null;
      confirmations = null;
      interactionExecutor = null;
    }
    if (currentConfirmations != null) {
      currentConfirmations.close();
    }
    if (currentExecutor != null) {
      currentExecutor.shutdownNow();
    }
    if (currentJda != null) {
      currentJda.shutdown();
    }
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
}
