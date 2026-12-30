# Discord Foundry VTT Portal

A Discord bot for a Foundry VTT D&D 5e world. Players use their characters from Discord,
play-by-post style, and the bot sends Foundry rolls and chat to your Discord server in real
time. It talks to the world through the
[Foundry VTT REST API Relay](https://github.com/ThreeHats/foundryvtt-rest-api-relay) and the
[Foundry VTT REST API module](https://github.com/ThreeHats/foundryvtt-rest-api), and needs
version 4.0.0 or later of both.

By default each Discord server connects to one world. You can also connect
[several worlds in one server](#several-worlds-in-one-server). Each Discord user links to one Foundry user per world,
and everything they do runs as that Foundry user, so Foundry's permissions apply. A Foundry GM
can change a player's HP, items, conditions and XP, and control most aspects of Foundry from Discord.

The eleven commands are `/switch-world`, `/sheet`, `/encounter`, `/party`, `/world`, `/chat`,
`/settings`, `/roll`, `/link`, `/help` and `/do`. Most of them open a panel with select menus, buttons and
modals, and `/do` finds any action by name. [COMMANDS.md](COMMANDS.md) covers the panels and
[docs/INTERACTION-DESIGN.md](docs/INTERACTION-DESIGN.md) covers the design.

## What you need

- Docker with Docker Compose.
- A Foundry VTT D&D 5e world where you can install a module.
- A Discord server where you have the **Manage Server** permission.

## Install with Docker Compose

### 1. Get the files

```bash
mkdir discord-foundry-vtt-portal && cd discord-foundry-vtt-portal
curl -O https://raw.githubusercontent.com/ThreeHats/discord-foundry-vtt-portal/main/docker-compose.yml
curl -o .env https://raw.githubusercontent.com/ThreeHats/discord-foundry-vtt-portal/main/.env.example
```

Run the `docker compose` commands below from this folder.

### 2. Make the Discord application

1. Open the [Discord Developer Portal](https://discord.com/developers/applications).
2. Click **New Application** and give it a name.
3. Go to **Bot**.
4. Under **Token**, click **Reset Token** and copy the token. This is your `DISCORD_BOT_TOKEN`.
5. Under **Privileged Gateway Intents**, enable the **Message Content Intent**.

### 3. Invite the bot to your server

Go to **OAuth2**.

1. Under **Scopes**, select `bot` and `applications.commands`. The **Bot Permissions** list
   only appears once `bot` is selected.
2. Under **Bot Permissions**, select the six permissions in the table below.
3. Leave **Integration Type** on **Guild Install**.
4. Copy the **Generated URL** at the bottom of the section. It should contain
   `permissions=117824`.
5. Open the URL in a browser, pick your server and click **Authorize**.

| Permission | Why the bot needs it |
|---|---|
| View Channels | To read and post in the channels you pick |
| Send Messages | To post |
| Embed Links | Its posts are embeds |
| Attach Files | The scene channel posts the scene as an image |
| Add Reactions | The chat relay reacts to a message that is over the limit |
| Read Message History | Needed to add a reaction to a message |

### 4. Fill in `.env`

| Variable | Value |
|---|---|
| `DISCORD_BOT_TOKEN` | The token from step 2 |
| `BOT_CREDENTIALS_ENCRYPTION_KEY` | The output of `openssl rand -hex 32` |
| `BOT_DB_PASS` | A password, in place of `change_this_in_production` |

Keep `BOT_CREDENTIALS_ENCRYPTION_KEY` somewhere safe. If it changes, every server has to pair
again.

The database is published on `127.0.0.1:5433` on the host. If 5433 is taken, change
`BOT_DB_HOST_PORT`. Every variable is listed under [Configuration](#configuration).

### 5. Start the bot

```bash
docker compose up -d
```

`docker compose ps` shows the `portal` container as `healthy` once the bot is connected to
Discord. If it isn't `healthy` after a minute, check `docker compose logs portal`:

- A wrong token, or a Message Content Intent that isn't enabled, shows as `unhealthy`. Fix it,
  then run `docker compose up -d --force-recreate portal`.
- With a missing or empty `DISCORD_BOT_TOKEN`, the container keeps restarting until you set
  the token.

## Prepare the relay and the world

The bot needs a relay account and a world paired to it. By default it uses the public relay
at `https://foundryrestapi.com`. Follow
[Use the hosted relay](https://foundryrestapi.com/docs/hosted-relay) until the dashboard shows
your world as connected. You don't need to make an API key, because the bot asks for its own.
The public relay's free plan allows 20,000 requests a month.

To host your own relay, follow
[Host your own relay](https://foundryrestapi.com/docs/installation) and set `RELAY_URL` in
`.env` to an address that both the bot container and your browser can open, such as
`http://192.168.1.10:3010`.

A GM has to keep the world open while people use the bot.

## Set up the server in Discord

A server admin runs `/settings`. That means the server owner or anyone with the Discord
**Manage Server** permission.

1. **Connect to relay**: the field is filled in with the relay's address. Submit it, open
   the approval link the bot sends, and approve the key request in the relay dashboard. The
   bot confirms the pairing in Discord with a **Link your Foundry user** button. Click it and
   select your Foundry GM user. If no world is online, the button is on the "World connected"
   message from step 2 instead. See [The pairing link](#the-pairing-link).
   Pairing again removes the links for that connection. Each member has to link again there.
2. **Choose world**: only needed if the relay account has more than one connected world.
3. **Set channels**: pick the channels for rolls, Foundry chat, the encounter tracker, scene
   announcements and live character sheets.
4. **Streaming: off**: click it to turn streaming on. The bot then sends Foundry events to
   those channels. See [What the bot posts](#what-the-bot-posts).
5. **Link the other GMs**: each GM runs `/link`, selects their Foundry GM user and types the
   code in their Foundry browser (see [Link your Foundry user](#link-your-foundry-user)).

After that, the Foundry GM links the players in `/settings` → **Manage players**, or each
player runs `/link`.

### Choose your own world

Run `/switch-world` in a channel with a paired relay. Pick an active world from the private
menu. Portal shows the characters you own there. If you have no verified link in that
world, run `/link` and then `/sheet`. Each world remembers your last character.

Your choice applies to your game commands in this Discord server or configured category.
It survives a bot restart. Other members, shared channels and streams keep their settings.
An admin still uses `/settings` to choose the shared world. Pairing the relay again clears
personal choices for that connection.

The menu shows online worlds visible to the paired key, subject to `BOT_FOUNDRY_SERVERS`.
All members who can invoke the command can see these names before linking. Choose a relay
key and server list appropriate for that audience. A personal choice stays on the selected
world. Use `/switch-world` again if the world stops or you want a different one.

### Several worlds in one server

Use one bot token and one Discord category per world. For example, create categories for
Foundry01, Foundry02 and Foundry03, each with its own text channels.

1. With Discord developer mode on, copy the ID of each **category**. Put the IDs in `.env`
   and restart the bot with the updated environment.
   ```dotenv
   BOT_WORLD_CATEGORIES=111111111111111111,222222222222222222,333333333333333333
   ```
2. In a text channel of each category, run `/settings`. Connect the relay, choose the world,
   pick channels in that category and turn on streaming. Each category has its own relay key.
3. Run `/link` separately in each category where you play. Threads use their parent channel's
   category. Moving a channel to another world stops posts from the previous world.

Other channels keep the original server settings. Removing an ID and restarting the bot
returns those channels to the server settings. Portal keeps the category's saved settings
and links for when you add the ID again.

### Follow the active world on selected Foundry servers

In Portal's `.env`, pair a server name with a Foundry world ID or title using
`server:world`. The relay supplies both fields. You can leave **Custom Client Name**
empty in Foundry. Repeat the server name to follow different worlds on the same server.

```dotenv
BOT_FOUNDRY_SERVERS=foundry01:campaign-a,foundry01:campaign-b,foundry02:other-world
```

For a single world you can also use its full title, for example
`BOT_FOUNDRY_SERVERS="foundry01:The Lost City"`. Prefer the ID from `world.json`
when the title might change or contains a comma. Matching ignores case and surrounding
spaces. Use unique IDs or titles across the worlds your key can see. Portal skips ambiguous
matches. The server name is a local label. The relay cannot verify which physical server
hosts a world from its ID or title alone.

A bare name such as `BOT_FOUNDRY_SERVERS=foundry01,foundry02` still uses **Custom Client
Name** in the REST API module. For a server with explicit world entries, only those
entries apply. Restrict the relay key as well when you need access control.

Restart Portal with the updated environment. Use **Choose world** in `/settings` to
select the server by its active world. For simultaneous servers, do this in each
configured Discord category. A single server needs no Discord categories.

Portal checks once a minute per paired Discord configuration, even with streaming off.
Each check uses a relay request. When the server selected in `/settings` starts a different world,
Portal switches its streams and uses that world's own user links. If the server is offline
or two online worlds share its name, Portal waits for one match. It never falls back to
another server. A previously selected server outside the list stays inactive until
you choose an allowed server. Leave the variable empty to keep manual world selection
without polling.

## Link your Foundry user

Each Discord user links to one Foundry user per world. Before linking you can use
`/switch-world`, `/link` and `/help`. If an admin selects a different world in `/settings`, the links from the old
world don't carry over.

### Link with a code (`/link`)

1. Run `/link` and start typing your Foundry user name. Select your user from the list.
2. The bot shows you a 6-character code. Only you can see it.
3. Foundry shows a card from Discord in your chat log, and in the GMs'. Type the code into
   that card within 10 minutes.
4. Your own Foundry user has to type the code. If a GM types it for you, the bot refuses.

You can start `/link` 3 times in 10 minutes. Run `/link` with no user to see your link or
remove it.

### The pairing link

The Discord member who started the pairing can link once without a code. Before the approval,
the key request tells the relay owner which Discord member started it, in which Discord
server, and that this member gets GM access in Discord.

- The **Link your Foundry user** button on the "Relay connected" message lists the Foundry
  users with role 3 or 4. If no world was online at the approval, open the world and use
  `/settings` → **Choose world**. The "World connected" message then has the button, and the
  pairing link is for that world.
- The link skips the code only for the member who started the pairing, for 15 minutes after
  they clicked **Connect to relay**, and only while the world has no link to a Foundry user
  with role 3 or 4.
- For anyone else, or after that time, the button sends a code like `/link` does.

### The GM rule

- GM access needs a code link or the pairing link to a Foundry user with role 3
  (Assistant GM) or role 4 (Game Master). The bot re-reads the Foundry role at most every
  5 minutes.
- The Discord **Manage Server** permission only covers the pairing and the bot settings in
  `/settings`. It doesn't give GM access in Foundry.

### The GM link

A Foundry GM can link a player in `/settings` → **Manage players** by selecting a Discord
member and a Foundry user. The list only has Foundry users with role 1 (Player) or role 2
(Trusted Player). Before saving, the bot reads the role again and refuses a user with role 0,
3 or 4, so a link to a Foundry GM user always needs the code.

If the Foundry user of a GM link is later given role 3 or 4, the link stops working and the
member has to link again with the code.

## What the bot posts

While Streaming is on, the bot sends Foundry events to the channels from **Set channels**:
public rolls, chat, the encounter tracker, the active scene and the live character sheets.
When a combatant's turn starts, the encounter post pings that combatant's linked player.

The bot also posts a line for each of the changes below to a linked player's character. The
lines go to the encounter channel, or to the roll channel if the server has no encounter
channel. With neither, nothing is posted.

| Change | Line | Pings the player |
|---|---|---|
| The hit points change | The name and the hit points | Yes |
| The hit points change while the character concentrates | A concentration save may be needed | Yes |
| The character gets a condition or an effect | The name of the condition | Yes |
| The character loses a condition or an effect | The name of the condition | No |
| The character fails a death save | The number of failures | Yes |

The **HP alert** setting is a percentage. When the hit points are at or below that share of
the maximum, the hit point line ends with "*(low HP)*".

While Streaming is off, the bot posts no Foundry events. Two things work either way:

- The card from `/roll formula:` and from the roll controls in `/sheet` goes to the roll
  channel.
- The chat relay sends linked members' messages from the chat channel to Foundry chat. It
  starts as soon as a server admin picks a chat channel.

### Scene channel

When a scene becomes active, the bot posts it in the scene channel. Players can read that
channel, so the image never shows the GM view.

- The image shows what the party sees: the tokens on the scene whose actor is owned by a
  Foundry user with role 1 or 2.
- If no player token is on the scene, the bot posts only the scene name.
- If the server's relay key is bound to one Foundry user, the bot also posts only the scene
  name, because the relay would render that user's view.

**View the scene** in `/world` shows the active scene, or one you select, as your own Foundry
user sees it. Only you see the image.

## Chat relay limits

A file attached to a message in the chat channel goes to Foundry as its Discord link. Two
limits stop a flood:

| Variable | Default | Description |
|---|---|---|
| `BOT_CHAT_RELAY_USER_LIMIT` | `5` | Messages from one Discord user per window |
| `BOT_CHAT_RELAY_GUILD_LIMIT` | `20` | Messages from one server per window |
| `BOT_CHAT_RELAY_WINDOW_SECONDS` | `10` | The length of the window in seconds |

Set a limit to `0` to turn it off. A message over a limit gets a reaction and isn't sent.

## Uploads from Discord

Some forms have a file field, for a character image or a scene map for example. The bot
uploads the file to the Foundry data folder, under `<BOT_UPLOAD_FOLDER>/<world id>/`.

- The file has to come from the Discord CDN and be an image (PNG, JPEG, GIF, WebP or AVIF) or
  a WebM or MP4 video. SVG is refused.
- The size limit is the smaller of `BOT_UPLOAD_MAX_MB` (default 500) and the relay's own
  upload limit. A proxy in front of Foundry can have a lower limit of its own.
- The upload runs as the linked Foundry user, so a player needs Foundry's **Upload Files**
  permission. By default Foundry only gives that to roles 3 and 4. A player without it is told
  to ask the GM for the permission or to give an image URL instead.

## Relay scopes

At pairing, the bot asks the relay for the scopes it uses and nothing else:

| Area | Scopes |
|---|---|
| Worlds and users | `clients:read`, `user:read`, `world:info`, `world:control` |
| Documents, search and folders | `entity:read`, `entity:write`, `search`, `structure:write` |
| Character sheets and D&D 5e | `sheet:read`, `dnd5e:read`, `dnd5e:write` |
| Conditions and effects | `effects:read`, `effects:write` |
| Dice | `roll:read`, `roll:execute` |
| Chat | `chat:read`, `chat:write` |
| Encounter | `encounter:read`, `encounter:manage` |
| Scenes, canvas and tokens | `scene:read`, `scene:write`, `canvas:read`, `canvas:write` |
| Audio and macros | `playlist:control`, `macro:list`, `macro:execute` |
| Files | `file:read`, `file:write` |
| Prompts and handouts | `player:interact` |
| Real-time events | `events:subscribe` |

The bot reads its key's scopes from the relay at start-up, every 6 hours, and after the relay
refuses a call for a missing scope. If a new bot version needs a new scope, pair the server again.

## Configuration

Configuration is all environment variables. With Docker Compose, put them in `.env`.

| Variable | Required | Default | Description |
|---|---|---|---|
| `DISCORD_BOT_TOKEN` | **Yes** | None | Discord bot token from the Developer Portal |
| `BOT_CREDENTIALS_ENCRYPTION_KEY` | **Yes** | None | 64 hex characters (`openssl rand -hex 32`). AES-256-GCM key that encrypts the stored relay keys. The bot does not start without it. If you change it, each server must pair again |
| `RELAY_URL` | No | `https://foundryrestapi.com` | Relay URL that fills the field of `/settings` → Connect to relay. The default is the public relay. Set it only for a relay that you host |
| `BOT_FOUNDRY_SERVERS` | No | Empty | Comma-separated [server names or server:world mappings](#follow-the-active-world-on-selected-foundry-servers) |
| `BOT_WORLD_CATEGORIES` | No | Empty | Comma-separated Discord category IDs for [separate worlds](#several-worlds-in-one-server) |
| `BOT_RELAY_URL_ALLOWLIST` | No | The host of `RELAY_URL`, if `RELAY_URL` uses plain `http` | Public hosts that the bot may reach over plain `http` (comma list). Plain `http` always works for loopback, private and Tailscale addresses, IPv6 ULA, dotless names and names that end in `.local`, `.lan`, `.internal` or `.home.arpa`. Every other relay URL must use `https`. The bot always refuses link-local addresses |
| `BOT_UPLOAD_FOLDER` | No | `discord-uploads` | Foundry folder for files from Discord. The bot adds the world id, thus a file goes to `discord-uploads/<world id>/` |
| `BOT_UPLOAD_MAX_MB` | No | `500` | Largest file in MB that the bot uploads. The relay limit can make it smaller |
| `RELAY_HTTP_CONNECT_TIMEOUT_MS` | No | `10000` | Time in milliseconds that the bot waits for a connection to the relay |
| `RELAY_HTTP_READ_TIMEOUT_MS` | No | `30000` | Time in milliseconds that the bot waits for data from the relay on an open connection |
| `BOT_EMOJI_UPLOAD` | No | `true` | At start-up, upload the missing icons as application emojis. With `false`, the bot does not change the emojis of the application, and a missing icon does not show |
| `DATABASE_URL` | No | None | JDBC URL (`jdbc:postgresql://host:port/db`). It replaces `BOT_DB_HOST`, `BOT_DB_PORT` and `BOT_DB_NAME`. The user and the password always come from `BOT_DB_USER` and `BOT_DB_PASS`. |
| `BOT_DB_HOST` | No | `localhost` | PostgreSQL host. Not used with Docker Compose: set `DATABASE_URL` there |
| `BOT_DB_PORT` | No | `5432` | PostgreSQL port. Not used with Docker Compose: set `DATABASE_URL` there |
| `BOT_DB_HOST_PORT` | No | `5433` | PostgreSQL port on `127.0.0.1` of the Docker host. Compose publishes the database there, and dev mode connects to it |
| `BOT_DB_NAME` | No | `portal` | Database name |
| `BOT_DB_USER` | No | `portal` | Database user |
| `BOT_DB_PASS` | No | `portal` | Database password. Postgres sets it only on the first start of the database |

The chat relay has three more, listed under [Chat relay limits](#chat-relay-limits).

Portal stores the relay URL, encrypted API key, client ID and channels separately for
the server and each configured category. The database key `guild_id` is the server ID
for the default world and `serverId/categoryId` for a configured category.

## Update

The `image:` line of the `portal` service in `docker-compose.yml` sets the bot version. To
update, replace `docker-compose.yml` with the one from the new version, or just change the tag
on that line. Then:

```bash
docker compose pull portal
docker compose up -d
```

The bot migrates its database tables at start-up. Read [CHANGELOG.md](CHANGELOG.md) before
you update.

## Architecture

```
Discord User
    │
    │  Slash command
    ▼
Discord Bot (Java/Quarkus/JDA)
    │
    │  HTTP  (x-api-key + userId query parameter)
    ▼
Foundry VTT REST API Relay (Go/Chi)
    │
    │  WebSocket
    ▼
Foundry Module (TypeScript, runs in the browser)
    │
    │  Foundry VTT API
    ▼
Foundry VTT Game Data
```

Real-time events flow the other way:

```
Foundry VTT (event)
    │
    │  SSE  GET /rolls/subscribe, /chat/subscribe, /encounters/subscribe,
    │           /scene/subscribe or /actor/subscribe
    ▼
Discord Bot (Vert.x SSE client, one connection per stream per world)
    │
    │  Discord message
    ▼
Roll, chat, encounter, scene or sheet channel
```

A server only gets a stream for a channel it has set. Whisper sync uses one more stream,
`/chat/subscribe?whisperOnly=true`, and sends each whisper as a direct message.

If the world goes offline or the relay has a problem, the stream reconnects. The wait starts
at 5 seconds and doubles up to 60. If the relay refuses the key (401 or 403), the stream stops
and the log tells a server admin to connect the relay again.

Flyway creates the database schema at start-up. The bot has three
tables:

| Table | Contents |
|---|---|
| `guild_config` | The relay connection and the channels of each server: `guild_id` (key), `relay_url`, `api_key` (encrypted), `client_id`, `granted_scopes`, `sse_enabled`, the ids of the roll, chat, encounter, scene and actor channels, `hp_alert_percent`, `whisper_sync` and more |
| `user_mapping` | The links from Discord users to Foundry users, one for each server and world: `guild_id`, `client_id`, `discord_user_id`, `foundry_user_id`, `foundry_user_name`, `foundry_role`, `verified_at`, `linked_by` and more |
| `actor_discord_message` | The Discord messages of the live character sheets: `guild_id`, `actor_uuid` and `message_id` |

The Java packages are under `src/main/java/io/github/threehats/portal`:

| Package | Purpose |
|---|---|
| `bot/` | JDA start-up, slash command registration, event routing, chat relay |
| `interaction/` | The interaction types that the handlers read (`BotInteraction` and the button, select and modal types), with a JDA implementation |
| `config/` | `BotConfig`: the `bot.*` and `relay.*` settings |
| `capability/` | The capability engine: the relay operations that the bot can run, and their access checks |
| `menu/` | Hub panels, pickers and forms |
| `commands/` | Hub panels (`*Hub`) and the handlers that they use |
| `relay/` | OkHttp clients for the relay (`FoundryRelayClient`, `FoundryCoreClient`, `FoundryDnd5eClient` and others) |
| `service/` | Logic that commands share (links, roles, key encryption, pairing, scene channel) |
| `sse/` | Vert.x SSE subscription manager, which connects again with exponential backoff |
| `format/` | Discord embed builders (`EmbedFactory`, `RollFormatter`) |
| `persistence/` | Panache ORM entities and repositories (`GuildConfig`, `UserMapping`) |
| `codegen` | `CapabilityGenerator` in `src/generator/java`. The build runs it to make `GeneratedCapabilities` from the pinned relay OpenAPI document |

## Development

You need Java 21 or later, Maven 3.9 or later and PostgreSQL 13 or later.

```bash
git clone https://github.com/ThreeHats/discord-foundry-vtt-portal.git
cd discord-foundry-vtt-portal
```

The bot uses the public relay unless you set `RELAY_URL`. To run a relay on your machine, see
[Host your own relay](https://foundryrestapi.com/docs/installation).

### Local database

```bash
docker run -d --name portal-db \
  -e POSTGRES_DB=portal \
  -e POSTGRES_USER=portal \
  -e POSTGRES_PASSWORD=portal \
  -p 127.0.0.1:5433:5432 \
  postgres:16-alpine
```

Dev mode connects to `localhost:5433`, with `portal` as the user, the password and the
database name. Set `BOT_DB_HOST_PORT` for a different host port, or `BOT_DB_HOST`,
`BOT_DB_NAME`, `BOT_DB_USER` and `BOT_DB_PASS` for the rest. `DATABASE_URL` also takes a JDBC
URL (`jdbc:postgresql://host:port/db`), but the user and the password always come from
`BOT_DB_USER` and `BOT_DB_PASS`.

### Dev mode

```bash
export DISCORD_BOT_TOKEN=your_discord_bot_token
export BOT_CREDENTIALS_ENCRYPTION_KEY=your_64_hex_key   # openssl rand -hex 32
export RELAY_URL=http://localhost:3010   # only for a relay on your machine
mvn quarkus:dev
```

Dev mode also reads a `.env` file in this folder, so if you have one, its values override the
dev defaults.

### Build the image

```bash
mvn package -DskipTests
docker build -t portal-dev .
```

`mvn package` writes the application to `target/quarkus-app/`, and the `Dockerfile` copies
that folder. To run your build in the compose stack, set `image: portal-dev` on the `portal`
service.

### Tests

`mvn test` runs the unit tests. It doesn't need Discord, a relay or a database.
[TESTING.md](TESTING.md) covers the database tests and the TypeScript suites.

### Release

Pushing a git tag like `1.2.3` starts `.github/workflows/release.yml`. It builds the bot,
pushes the image for `linux/amd64` and `linux/arm64` to Docker Hub, and creates the GitHub
release from that version's section in `CHANGELOG.md`. It stops if the tag doesn't match the
version in `pom.xml`, `package.json`, a `CHANGELOG.md` heading and the image tag in
`docker-compose.yml`.

## License and credits

MIT, see [LICENSE](LICENSE). The icons are from [game-icons.net](https://game-icons.net), and
[ATTRIBUTION.md](ATTRIBUTION.md) credits each one.
