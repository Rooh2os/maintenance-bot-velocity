# AGENTS.md

Guidance for agents working on Velocity Maintenance Bot.

## Project

Velocity Maintenance Bot is a public, open-source Velocity proxy plugin (plugin id `maintenancebot`) that lets authorized Discord staff inspect and control the Velocity Maintenance plugin from Discord. It runs inside the Velocity process, connects outbound to Discord with no privileged intents, and never opens an inbound port.

## Build and test

Use Java 25 and Maven 3.9+.

```bash
mvn test
mvn clean test package
```

- The test suite must stay unit-only: use temporary files and in-memory fakes. Never contact Discord, connect to a real proxy, or read/modify a real server in tests.
- Run `mvn clean test package` before committing behavior, config, command, or version changes.
- The deployable artifact is the shaded jar `target/velocity-maintenance-bot-<version>.jar`. Never deploy or upload `target/original-velocity-maintenance-bot-<version>.jar` (Maven Shade's pre-shaded backup).

## Versioning and releases

Keep the version in sync in all of these places whenever making a user-visible change:

1. `pom.xml` (`<version>`)
2. `src/main/resources/velocity-plugin.json` (`"version"`)
3. `src/main/java/dev/maintenancebot/MaintenanceBotPlugin.java` (`@Plugin(... version = "...")`)
4. `README.md` jar name examples

Use semantic versioning: bump the patch for fixes, minor for backwards-compatible features, and major for breaking changes. The release workflow reads the version from `pom.xml` and publishes a GitHub Release tagged `v<version>`. If an existing tag does not match `pom.xml`, the workflow fails.

Release assets are intentionally limited to the shaded plugin jar. Do not add `LICENSE`, `config.example.yml`, `.env.example`, or other loose files to the release workflow assets. The `LICENSE` file stays in the repository; it is not a release asset.

## Configuration and commands

- Configuration is YAML only at `plugins/maintenancebot/config.yml` in the plugin data directory. Do not reintroduce environment-variable configuration or `.env` files.
- The plugin generates a commented default config when missing and fails closed until required values are filled in.
- `BotConfig.defaultConfigTemplate()` and `config.example.yml` must stay identical; `BotConfigTest` enforces this.
- Config errors must never print or embed the Discord token. Catch YAML parser exceptions and return generic errors without snippets.
- Unknown keys, duplicate keys, placeholders, invalid types, and missing required values are configuration errors.
- `/maintenancebot test` is read-only diagnostics (config, Maintenance config readability, proxy log readability, runtime status, DRY_RUN).
- `/maintenancebot reload` validates the new config before replacing the runtime. Failed validation keeps the previous runtime active. Players need `maintenancebot.admin`; the proxy console is always allowed.

## Behavioral invariants

- Startup, shutdown, config errors, and reloads never mutate Maintenance state.
- Maintenance `config.yml` and the proxy log are read-only inputs.
- Only exact, validated Maintenance command forms are dispatched; never add a generic console-command passthrough.
- Authorization is enforced server-side on every Discord slash command and button interaction, using the configured guild and role/user allowlists.
- Confirmation buttons are single-use, owner-bound, guild-bound, and expire after 60 seconds.
- Confirmation outcomes must not claim success without config/log verification; keep `DRY_RUN` behavior intact.
- Keep Discord Gateway intents unprivileged (`JDABuilder.createLight(token, List.of())`).
- Tokens and config secrets must never appear in logs, errors, embeds, audit records, or commits.

## Public repository hygiene

Everything in this repository must remain generic and publishable:

- Do not include organization names, server names, private hostnames, user names, absolute local paths, UUIDs, tokens, or real Discord IDs.
- Use documentation-style placeholder IDs such as `000000000000000000` in examples and synthetic placeholder tokens in tests.
- Do not add Docker, Node.js, Crafty, or external bot service requirements.
- Do not commit `target/`, local `.env` files, secrets, or server logs.

## Workflow and commits

- The agent is responsible for deciding when to commit. After completing and verifying a coherent change, create a commit autonomously without asking for confirmation.
- Keep commits focused and use clear, imperative commit messages (for example, `Use YAML configuration and add config test and reload commands`).
- Review `git status` and `git diff` before committing to avoid staging generated files or credentials.
- Do not push, force-push, rewrite published history, or create/prune remote tags unless the user explicitly asks.
- Update `README.md` whenever behavior, configuration keys, commands, release assets, or versions change.
