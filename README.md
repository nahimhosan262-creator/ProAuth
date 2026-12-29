# ProAuth

ProAuth is a Paper authentication plugin with UUID-keyed accounts, BCrypt password hashes, asynchronous JDBC access, configurable register/login/spawn points, and persistent gameplay-location restoration.

## Requirements and build

- Paper 26.3 and Java 25 or newer.
- Maven 3.8.7 or newer to build from source. Build plugin versions and the archive timestamp are pinned in `pom.xml`.

The Paper API is resolved from Paper's official Maven releases repository. Paper's Brigadier transitive dependency is resolved from Mojang's official libraries repository. A normal build and test run is:

```sh
mvn -U clean verify
```

The output is `target/ProAuth-1.0.0.jar`. Paper API and PlaceholderAPI are compile-time/server-provided dependencies; HikariCP, SQLite JDBC, MySQL Connector/J, MariaDB Connector/J, and jBCrypt are included in the jar.

Paper 26.3 publishes stable API coordinates as `26.3.build.<number>-stable`. To resolve the exact latest 26.3 API version from Paper's official Maven metadata before building:

```sh
PAPER_METADATA='https://artifactory.papermc.io/artifactory/releases/io/papermc/paper/paper-api/maven-metadata.xml'
curl -fsS "$PAPER_METADATA" -o /tmp/paper-api-maven-metadata.xml
PAPER_VERSION="$(python3 - /tmp/paper-api-maven-metadata.xml <<'PY'
import re
import sys
import xml.etree.ElementTree as ET

root = ET.parse(sys.argv[1]).getroot()
versions = []
for element in root.iter():
    if element.tag.rsplit("}", 1)[-1] == "version" and element.text:
        version = element.text.strip()
        match = re.fullmatch(r"26\.3\.build\.(\d+)-stable", version)
        if match:
            versions.append((int(match.group(1)), version))
if not versions:
    raise SystemExit("Official Paper Maven metadata has no 26.3 stable paper-api version")
print(max(versions)[1])
PY
)"
mvn -U -Dpaper.version="$PAPER_VERSION" clean verify
```

The workflow resolves this version from the same official metadata and passes the exact version to Maven. If the official repository is unreachable or has no 26.3 stable API build, the build fails explicitly; it never substitutes an unofficial artifact. Maven Central does not publish Paper API.

## GitHub Actions

`.github/workflows/build.yml` uses Temurin Java 25 and the versions pinned in `pom.xml`. It runs `mvn clean package`, including the Maven test phase, and uploads `target/ProAuth-1.0.0.jar` as the `ProAuth-1.0.0` workflow artifact after a successful build. Dependency-resolution, compilation, test, or missing-artifact failures fail the job.

## Installation

1. Copy `target/ProAuth-1.0.0.jar` to the server's `plugins` directory and start Paper once.
2. Stop the server and configure `plugins/ProAuth/database.yml`. SQLite is the default and does not use network TLS settings. For MySQL or MariaDB, select `MYSQL` or `MARIADB` and set host, port, database, username, password, `use-ssl`, and pool size. TLS is enabled by default and verifies the server certificate and hostname (`VERIFY_IDENTITY` / `verify-full`). Keep the database hostname aligned with the certificate and install private CA certificates in Java's trust store. Disabling TLS is rejected for non-loopback hosts. Use a database account with access only to the ProAuth schema and protect the configuration file.
3. Start the server and configure where new players wait to register and where they go after registration:

   ```text
   /auth authspawn
   /auth spawnset
   ```

4. Configure titles, timeout, login policy, command allowlist, messages, and password policy in `config.yml`, `security.yml`, and `messages.yml`. Set `language` to `en` or `bn`; missing translations fall back to English. Override Bangla titles/subtitles/action bars under `ui.translations.bn`.
5. MySQL/MariaDB stores the last observed IP for account administration, but IP matches never authenticate players; passwords are always required on join.
6. Configure `welcome.server-name`, `welcome.register-message`, and `welcome.login-message` in `config.yml` for welcome chat messages. `welcome.register-title`/`register-subtitle` and `welcome.login-title`/`login-subtitle` display the welcome on screen after registration/login. Titles support legacy `&` colors and MiniMessage formatting; `{server}` is replaced by the configured server name. Fade timings are configurable in ticks.
7. Floodgate is optional. With Floodgate installed, `bedrock.require-authentication: false` lets identified Bedrock players skip account registration and login; set it to `true` to require authentication. Without Floodgate, Bedrock clients cannot be reliably identified and use the normal authentication flow.

While a player waits to register or log in, a boss bar above the action bar shows the remaining authentication time. The bar shares `AuthService`'s `login.timeout-seconds` deadline (default `60` seconds), drains from full to empty as the deadline approaches, and disappears on successful authentication and on disconnect; a timed-out player is kicked as before. Configure `ui.bossbar.enabled`, `ui.bossbar.color` (`PINK`, `BLUE`, `RED`, `GREEN`, `YELLOW`, `PURPLE`, `WHITE`), and `ui.bossbar.style` (`PROGRESS`, `NOTCHED_6`, `NOTCHED_10`, `NOTCHED_12`, `NOTCHED_20`) in `config.yml`. The bar text comes from `ui.register.bossbar` and `ui.login.bossbar`, where `{seconds}` is replaced by the remaining seconds; Bangla overrides go under `ui.translations.bn.register.bossbar` and `ui.translations.bn.login.bossbar`. Directly below the countdown bar, a second configurable label boss bar displays `Auth Timer` by default; customize it via `ui.bossbar.label.enabled`, `ui.bossbar.label.text` (supports MiniMessage, legacy `&` color codes, and `{seconds}`), `ui.bossbar.label.color`, `ui.bossbar.label.style`, and `ui.bossbar.label.progress` (`0.0` to `1.0`), with optional per-language overrides under `ui.translations.<lang>.bossbar.label`. Existing installations keep working without the new keys: the bar and label are enabled by default, and `/auth reload` updates both boss bar settings and active players' countdown/timeout when `login.timeout-seconds` changes.

By default (`isolation.enabled: true`), unauthenticated players are isolated inside a dedicated pitch-black void world (`isolation.world-name`, default `proauth_void`) with `BLINDNESS` and `DARKNESS` effects (no particles/icons) and mutual player hiding (`isolation.hide-players: true`) so nothing in the world and no other player is visible while registering or logging in. After authentication completes, the player's original visibility and any pre-existing `BLINDNESS`/`DARKNESS` potion effects are restored, and the void world is never saved as a gameplay location. Set `isolation.use-void-world: false` to keep using `/auth authspawn` with darkness and hidden players.

Changes to `database.yml` require a server restart; `/auth reload` reloads the other YAML configuration and locations but does not recreate the active connection pool.

Register Location and Default Spawn persist in `locations.yml`. Use `/auth authspawn` to set the position where players wait for authentication when they join, including both new players and returning accounts. Use `/auth spawnset` to set the destination after registration and the fallback spawn. After successful registration, new players go to the configured Default Spawn; if it is not configured, ProAuth uses the first loaded world's spawn. Returning accounts are sent back to their exact saved gameplay location after successful login, not either configured auth location. A player's gameplay location is captured on disconnect and on plugin shutdown only while authenticated, then stored in the account row. The Register Location is excluded from gameplay saves and rejected as a restoration destination. If a saved world is absent or stored coordinates are invalid, ProAuth uses the configured Default Spawn, then the first loaded world's spawn as a final fallback.

## Player commands

| Command | Description |
| --- | --- |
| `/register <password> <confirmPassword>` | Create an account and authenticate |
| `/login <password>` | Authenticate an existing account |
| `/logout` | End the current authenticated session |
| `/changepassword <oldPassword> <newPassword>` | Change the current account password |
| `/unregister <password>` | Delete the current account |

Before authentication, movement and world/inventory interactions are blocked. Only roots in `login.allowed-commands` are accepted; the shipped list is `register`, `login`, and `auth`. The `/auth` subcommands still enforce their own permissions.

Tab completion suggests only `/auth` subcommands allowed by the sender's permissions and online player names for permitted player-target admin commands. Password arguments are never suggested.

## Admin commands and permissions

| Command | Permission |
| --- | --- |
| `/auth reload` | `proauth.reload` |
| `/auth info <player>` | `proauth.info` |
| `/auth unregister <player>` | `proauth.unregister` |
| `/auth changepassword <player> <password>` | `proauth.admin` |
| `/auth status` | `proauth.admin` |
| `/auth authspawn`, `/auth spawnset`, `/auth location` | `proauth.setlocation` |
| Authentication bypass | `proauth.bypass` |

`proauth.admin` defaults to operators and inherits the other administrative permissions. `proauth.bypass` defaults to false, including for operators, so server owners and admins must register and log in too. Only grant bypass explicitly to trusted accounts that should skip authentication.

Use an authenticated Minecraft account setup: keep `online-mode=true`, or, when using a proxy, configure Paper's secure Velocity/Bungee forwarding and firewall the backend from direct player connections. In offline mode without secure proxy forwarding, an attacker may impersonate an owner's name before registration; ProAuth cannot verify ownership of unauthenticated offline-mode names.

## Storage and security

`proauth_players` uses UUID as its primary key and stores the current player name, BCrypt hash, registration and last-login epoch timestamps, last IP, and nullable world/X/Y/Z/yaw/pitch columns. `proauth_schema` retains the current version for compatibility; `proauth_schema_migrations` records each applied migration and timestamp. Migrations run in order, record each successful step, and use idempotent DDL so interrupted MySQL/MariaDB migrations can be safely retried. Database work and BCrypt operations run off the server thread; SQL values are always bound with prepared statements. SQLite and MySQL/MariaDB schema initialization is automatic and versioned.

ProAuth never persists plaintext passwords. Any non-empty password is accepted regardless of complexity, including a player's name; BCrypt's 72-byte UTF-8 input limit still applies. Account lockouts apply by UUID and anti-bot join throttling applies by source IP. IP matching is not used as a login credential. Authentication failure, timeout, and database failure do not grant an authenticated state.

PlaceholderAPI is optional and exposes `%proauth_authenticated%` and `%proauth_status%`. MiniMessage is supported in message/title configuration, and legacy `&` color codes can be used in place of MiniMessage. ProAuth uses Bukkit's permission API; it does not provide a separate Vault integration.

## Validation status

The isolated database tests cover TLS URL modes, schema migration/idempotence, legacy upgrades, and exact SQLite gameplay-location persistence across database reopen. A full Maven build and live Paper integration tests require the official Paper and PlaceholderAPI repositories to be reachable; Paper 26.3 runtime compatibility is not verified until those checks can run.
