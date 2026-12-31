# Velocity Maintenance Bot

A small, open-source Velocity proxy plugin that lets authorized Discord staff check and control the Velocity Maintenance plugin from inside Discord. It runs entirely inside the Velocity proxy process: no external bot service and no inbound network port.

The plugin connects to Discord using a Gateway bot with **no privileged intents**, dispatches only a fixed set of validated Maintenance console commands through Velocity, and verifies results by reading the Maintenance `config.yml` and new `[Maintenance]` log lines read-only.

## Features

- Slash commands under `/maintenance`:
  - `/maintenance status` — shows maintenance state, reason, active mode, proxy status, online players, and known timer state.
  - `/maintenance on [reason]` — ask to enable global maintenance, optionally setting a reason first. Requires confirmation.
  - `/maintenance off` — ask to disable global maintenance. Requires confirmation.
  - `/maintenance reason <text>` — set the maintenance reason, or clear it with `clear`, `none`, or `-`.
  - `/maintenance start-timer <duration>` — schedule maintenance to turn on. Requires confirmation.
  - `/maintenance end-timer <duration>` — schedule maintenance to turn off.
  - `/maintenance cancel-timer` — cancel the active timer.
- Proxy config commands: `/maintenancebot test` and `/maintenancebot reload`.
- Ephemeral replies with gold (`#f0b010`) and purple (`#502080`) embeds.
- Confirmation prompts with random nonces and Confirm/Cancel buttons that expire after 60 seconds. Only the invoking user can use the buttons. Expired confirmations disable their buttons and send no command.
- Server-side authorization on every command and button interaction: the interaction must come from the configured Discord server and match an allowlisted role ID or user ID.
- Active mutations are serialized so concurrent actions cannot overlap.
- Duplicate-state checks avoid sending redundant on/off commands.
- Strict validation: only exact Maintenance command forms are ever dispatched; there is no generic console command.
- Result states are explicit: **Confirmed**, **Submitted — unverified**, **Failed**, **DRY_RUN**, or **No change needed**. The bot never claims success without confidence from config/log verification.
- Optional audit channel: one embed per mutating action with actor, action, reason/duration, outcome, commands, and UTC timestamp.
- Standard YAML configuration in `plugins/maintenancebot/config.yml`, with a commented default generated on first start.
- Fail-closed startup and reload: missing or invalid YAML, placeholders, or a missing role/user allowlist prevents the Discord bot from starting or applying the new config.
- Startup, shutdown, and configuration errors never mutate the Maintenance state.
- Optional `maintenance.dry-run` mode for safely testing the full Discord flow without dispatching commands.

## Requirements

- A Velocity proxy running the Velocity Maintenance plugin.
- Java 25 for building and running.
- Maven 3.9+ for building from source.
- A Discord application/bot that you control, installed in your Discord server.

## Discord bot setup

1. Create an application in the Discord Developer Portal and add a bot to it.
2. Copy the bot token into `plugins/maintenancebot/config.yml` after the plugin creates it. Do not commit the token to a repository.
3. On the **Bot** page, leave all **Privileged Gateway Intents** disabled. This plugin only uses the base guild intent and does not request message content, member, or presence intents.
4. In the OAuth2 URL Generator, select **only** these scopes:
   - `bot`
   - `applications.commands`

   Leave all other scopes unchecked, including `identify`, `email`, `guilds`, `guilds.members.read`, and `applications.commands.permissions.update`.
5. Under **Bot Permissions**, select only:
   - View Channels
   - Send Messages
   - Embed Links

   No Administrator, Manage Messages, Read Message History, or other permissions are required. The bot does not need an inbound port or public callback URL; it connects outbound to Discord's Gateway.
6. Copy the generated invite URL and invite the bot to your server. If you want an audit log channel, make sure the bot can view/send messages and embed links in that channel.
7. Enable **Developer Mode** in Discord settings (Advanced) to copy numeric IDs:
   - Server ID → `discord.guild-id`
   - Role IDs and/or user IDs allowed to control maintenance → `discord.admin-role-ids` / `discord.admin-user-ids`
   - Optional audit channel ID → `discord.audit-channel-id`

The bot registers its guild-scoped `/maintenance` command in the configured server when it becomes ready. It may take a moment for Discord to show the command after the first startup.

## Configuration

The plugin uses a standard YAML file in its data directory:

```text
plugins/maintenancebot/config.yml
```

On the first start, if the file does not exist, the plugin writes a commented default config with placeholder values and stays disconnected until the required values are filled in. An identical starter file is available as [`config.example.yml`](config.example.yml). The generated file is written with owner-only permissions where POSIX file permissions are supported.

```yaml
discord:
  token: "REPLACE_WITH_DISCORD_BOT_TOKEN"
  guild-id: 0
  application-id: 0
  admin-role-ids: []
  admin-user-ids: []
  audit-channel-id: 0

maintenance:
  dry-run: false
  config-path: "plugins/maintenance/config.yml"
  log-path: "logs/latest.log"
```

| Key | Required | Description |
| --- | --- | --- |
| `discord.token` | Yes | Discord bot token. Never commit or share it. |
| `discord.guild-id` | Yes | Numeric ID of the only Discord server allowed to use the bot. |
| `discord.admin-role-ids` | One of role/user required | YAML list of role IDs allowed to use commands and buttons. |
| `discord.admin-user-ids` | One of role/user required | YAML list of user IDs allowed to use commands and buttons. |
| `discord.application-id` | No | Optional application/bot ID. Leave `0` or omit it so JDA derives it from the token. |
| `discord.audit-channel-id` | No | Channel ID for audit embeds. Leave `0` or omit it to disable Discord auditing. |
| `maintenance.dry-run` | No | `true` or `false` (default `false`). When true, commands are logged as `[DRY_RUN] Would execute Velocity command: ...` and nothing is dispatched. |
| `maintenance.config-path` | No | Path to Maintenance `config.yml`. Defaults to `<proxy-root>/plugins/maintenance/config.yml`. |
| `maintenance.log-path` | No | Path to the proxy log. Defaults to `<proxy-root>/logs/latest.log`. |

Relative paths in `maintenance.config-path` and `maintenance.log-path` are resolved against `<proxy-root>`. Absolute paths are used as-is.

`<proxy-root>` is the proxy directory derived from the plugin data directory (`<proxy-root>/plugins/maintenancebot`). If the plugin data directory is unavailable, the process working directory is used. Unknown keys, duplicate keys, invalid YAML, wrong types, and placeholder values are rejected fail-closed. The token is never printed in console output, errors, embeds, or audit records.

Duration values accept digit+unit combinations with `s`, `m`, `h`, or `d`, for example `30m`, `2h`, or `1h30m`, up to 28 days. Reasons are trimmed, stripped of control characters, and limited to 200 characters.

## Config commands

The plugin registers `/maintenancebot` (aliases `/maintenance-bot` and `/vmb`) for debugging and applying configuration changes. The proxy console can always use it; players need the permission `maintenancebot.admin`.

- `/maintenancebot test` — read-only check of the configuration and environment:
  - validates `plugins/maintenancebot/config.yml` and reports the required/optional settings without printing the token;
  - checks that the configured Maintenance `config.yml` is readable and valid;
  - checks that the configured proxy log path exists and is readable;
  - reports whether the Discord runtime is active, stopped, or connecting, plus DRY_RUN state;
  - ends with `Result: PASS` or `Result: FAIL` with a specific `[FAIL]` line for each problem.

  It never dispatches Maintenance commands, changes files, or reconnects Discord.

- `/maintenancebot reload` — re-reads `plugins/maintenancebot/config.yml`, validates it, then closes the old Discord connection and starts a new one with the new settings. If the config is invalid, the reload fails with an error and any previously active runtime keeps running unchanged. If the Discord bot could not start during a valid reload, it remains stopped and reports the failure; fix the config and run reload again.

Example console workflow:

```text
/maintenancebot test
# edit plugins/maintenancebot/config.yml
/maintenancebot test
/maintenancebot reload
```

## Build and test

The tests are unit tests that use temporary files and in-memory fakes. They do not contact Discord, connect to a proxy, or read/modify a real server.

```bash
mvn test
mvn package
```

The shaded plugin jar is written to:

```text
target/velocity-maintenance-bot-1.1.0.jar
```

Use this shaded jar; it contains the bundled JDA and SnakeYAML dependencies. Maven Shade also creates `target/original-velocity-maintenance-bot-1.1.0.jar` as a pre-shaded backup without those dependencies. Do not deploy the `original-*.jar` file.

## GitHub Releases

The repository includes [`.github/workflows/release.yml`](.github/workflows/release.yml), which runs on every push to `main` (and can also be triggered by `v*` tags or manually from the Actions tab):

1. Runs the unit tests.
2. Builds the shaded plugin jar.
3. Creates or updates a GitHub Release named `v<version>` using the `<version>` from `pom.xml`, and uploads only the shaded plugin jar as a release asset.

To publish a new version:

1. Bump the version in `pom.xml`, `src/main/resources/velocity-plugin.json`, the `@Plugin` annotation in `MaintenanceBotPlugin.java`, and any README jar examples.
2. Commit and push to `main`.

The workflow creates the matching tag/release automatically. The release asset to download and install is `velocity-maintenance-bot-<version>.jar`; the `original-*.jar` is never uploaded.

## Install and run

1. Build the jar with `mvn package`.
2. Copy the shaded `target/velocity-maintenance-bot-1.1.0.jar` into your proxy's `plugins/` directory. Do not copy `original-velocity-maintenance-bot-1.1.0.jar`.
3. Start Velocity once. The plugin creates `plugins/maintenancebot/config.yml` with placeholders and stays disconnected.
4. Edit `plugins/maintenancebot/config.yml` and set at least `discord.token`, `discord.guild-id`, and one of `discord.admin-role-ids` / `discord.admin-user-ids`.
5. Run `/maintenancebot test` in the proxy console and fix any `[FAIL]` line.
6. Run `/maintenancebot reload`, or restart Velocity, to connect the Discord bot.
7. In the configured Discord server, run `/maintenance status` from an authorized role/user.

On shutdown the plugin closes its confirmation scheduler, interaction executor, and Discord connection. It does not send a Maintenance command on startup or shutdown.

## Verification and DRY_RUN

Before enabling commands on a live proxy, verify the setup with `maintenance.dry-run: true` in `config.yml`:

1. Set `maintenance.dry-run: true` and apply it with `/maintenancebot reload` (or restart Velocity).
2. Run `/maintenancebot test` to confirm the config, Maintenance config, and log paths pass.
3. Run `/maintenance status` in Discord and confirm the bot shows the expected Maintenance config and proxy/player state.
4. Run `/maintenance on`, `/maintenance off`, `/maintenance reason ...`, and the timer commands. Confirm the prompts and result embeds appear.
5. Check the Velocity console/log for lines such as:

   ```text
   [DRY_RUN] Would execute Velocity command: maintenance on global
   ```

6. Confirm that no Velocity Maintenance command ran, `config.yml` did not change, and the result embed says `DRY_RUN — command not sent`.
7. Set `maintenance.dry-run: false` and run `/maintenancebot reload` when ready for real mutations.

When `maintenance.dry-run` is `false`:

- `on` and `off` are verified by polling Maintenance `config.yml` for up to about 3 seconds. If config does not confirm the state, the bot reports **Submitted — unverified** (or **Failed** if the Maintenance log reports an error). It does not claim success from a command dispatch alone.
- Timer actions are verified best-effort from new `[Maintenance]` lines in the configured proxy log after the command is dispatched. If no confirming line appears within the verification window, the bot reports **Submitted — unverified**.
- Reason changes are verified from `config.yml`, with a best-effort fallback to new `[Maintenance]` log lines.
- If the proxy is shutting down or proxy status cannot be read, mutations are refused.
- If the Maintenance config cannot be read for an on/off action, the action is refused.

## Audit log

When `discord.audit-channel-id` is set, every mutating maintenance action attempted through the bot posts an embed containing:

- actor username and Discord user ID
- action
- reason or duration detail when applicable
- outcome (`confirmed`, `unverified`, `failed`, `dry_run`, or `no_change`) and concise message
- exact Maintenance command(s) attempted or sent
- UTC timestamp

Tokens and configuration secrets are never included in audit embeds or logs.

## Security notes

- Keep `discord.token` out of source control and logs. Prefer restrictive file permissions on `plugins/maintenancebot/config.yml`. The plugin only asks JDA to connect outbound; it opens no listening port.
- Use role-based allowlists where possible (`discord.admin-role-ids`) instead of individual user IDs.
- Only users with server-side permission `maintenancebot.admin` (or the proxy console) can run `/maintenancebot reload` and `/maintenancebot test`.
- The bot has no generic console command. Only validated commands built by the plugin are dispatched to Velocity's console command source.
- Maintenance `config.yml` and the proxy log are opened read-only and are never modified by this plugin.
- Discord command visibility is not security: authorization is checked server-side on every slash command and every button interaction.
- Confirmations are single-use, owner-bound, server-bound, and expire after 60 seconds.

## License

MIT — see [LICENSE](LICENSE).
