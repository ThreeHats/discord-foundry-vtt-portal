# Changelog

All notable changes to this project are in this file. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the project uses
[Semantic Versioning](https://semver.org/).

## [1.0.0] 2026-12-13

The first release. Requires relay 4.0.0 or later and module 4.0.0 or later.

### Added

- Hub commands for a D&D 5e world: `/sheet`, `/encounter`, `/party`, `/world`, `/chat`,
  `/settings` and `/roll`, with select menus, buttons and modals. `/do` finds any action by
  its name, and the `action:` option of each hub command finds the actions of that hub. An
  action that you cannot undo asks for a confirmation first. The commands work only in a
  server.
- `/help` follows the setup state: the relay step, the world step, `/link` first, or the
  command list.
- A capability engine that makes the actions from the relay OpenAPI document and an overlay.
  A menu shows only the actions that your access level, the scopes of the relay key and the
  game system permit. Foundry desktop controls, API-level operations and Foundry user
  administration stay out, each with its reason in `capability-exclusions.json`.
- `/link`: a Discord user proves a Foundry user with a code of 6 characters that the user
  types in Foundry within 10 minutes. The bot accepts the code only from the target Foundry
  user. `/link` with no user shows the link, with a **Remove** button.
- The pairing link: the "Relay connected" message has a **Link your Foundry user** button. If
  no world is online at the approval, the "World connected" message of the first world choice
  has it. The member who paired the relay links one time to a Foundry user with role 3 or 4
  with no code, for 15 minutes after Connect to relay and while the world has no GM link. The
  key request tells the relay owner this. Every other member gets the code from the same button.
- The GM rule: GM access needs a code link or the pairing link to a Foundry user with role 3
  or 4. The Discord Manage Server permission gives only the pairing and the bot settings.
- The GM link: a Foundry GM links a player in Manage players, only to a Foundry user with role
  1 or 2.
- A user with no link can use only `/link` and `/help`, and the bot sends no relay request for
  that user. Every other action runs as the linked Foundry user. A refusal names the first
  step that is missing: the relay, the Foundry world, the link or the character.
- Pairing through a relay key request, with only the scopes that the bot uses. The request
  names the app "Discord Foundry VTT Portal", the Discord member and the server. Each
  completed pairing removes the Foundry links of the server, and the bot says so before the
  approval. After an approval for all worlds, the bot takes the world that is online, if only
  one is. The bot reads its granted scopes
  from the relay and refuses GM actions while they are unknown. The bot refuses a relay key
  that is bound to one Foundry user.
- Encryption of the stored relay keys with AES-256-GCM (`BOT_CREDENTIALS_ENCRYPTION_KEY`).
- The default relay is the public relay at `https://foundryrestapi.com`. `RELAY_URL` sets a
  different relay, for example one that you host.
- Relay URL checks: `https`, or plain `http` to a host on your own network (loopback, private,
  Tailscale, dotless and `.local`-style names) or in `BOT_RELAY_URL_ALLOWLIST`. An address with
  no scheme gets `http://` or `https://` by the same rule. Each refusal tells the admin what to
  change. The bot refuses link-local addresses and does not follow redirects.
- Relay limits: `RELAY_HTTP_CONNECT_TIMEOUT_MS` and `RELAY_HTTP_READ_TIMEOUT_MS` set the wait
  times. The bot reads at most 16 MiB of a JSON answer and 25 MiB of a file from the relay.
- Real-time streams from Foundry to five Discord channels over SSE: rolls, chat, the encounter
  tracker, scene changes and live character sheets. **Streaming** in `/settings` starts and
  stops them. The bot posts only public rolls. A stream that fails connects again, after 5 to
  60 seconds.
- Whisper sync: the bot sends a Foundry whisper as a direct message to each linked member that
  the whisper is for.
- A chat relay from Discord to Foundry for linked members, with one queue for each server. A
  file attached to a message goes as its Discord link. `BOT_CHAT_RELAY_USER_LIMIT`,
  `BOT_CHAT_RELAY_GUILD_LIMIT` and `BOT_CHAT_RELAY_WINDOW_SECONDS` set the limits, and the bot
  adds a reaction to a message that is over a limit.
- Uploads from Discord attachments to `BOT_UPLOAD_FOLDER`: images, and WebM and MP4 videos,
  but not SVG. The limit is the smallest of `BOT_UPLOAD_MAX_MB` and the `maxUploadSizeMB` of
  the relay and of the world. The file goes to the relay as a stream.
- An icon set from game-icons.net. At start-up the bot uploads the missing icons as
  application emojis. `BOT_EMOJI_UPLOAD=false` stops the upload.
- A scene channel that shows the vision of the party, never the GM view.
- An encounter channel with the tracker of the current encounter. It does not show hidden
  combatants or the hit points of monsters, and it pings the linked player whose turn starts.
- A character sheet channel with a live sheet for the active character of each linked player.
- HP alerts: the encounter channel, or the roll channel if the server has no encounter
  channel, gets a message for each hit point change of a player character. The message has
  a "low HP" mark at or below the percentage that you set.
- Foundry text shows as Discord text. Secret blocks that are not revealed stay out, but a GM
  sees them on a journal page.
- `/settings` opens on the status of the server: the relay and its answer time, the world,
  the five channels, Streaming, Whisper sync, the HP alert, the linked members and the relay
  version that the bot is built for. Each setting is a button, and each switch shows its state
  on its button. **Set channels** offers the text channels and the announcement channels, and
  refuses a channel where the bot lacks a permission that the posts need.
- `/chat`: **Send**, **Whisper** and **History** for everyone, and **Announce**, **Export** and
  **Clear** for a GM. Export sends the chat log as a JSON or text file.
- `/roll`: `/roll formula:2d6+3` rolls at once. `/roll` with no formula opens the roll hub,
  with the table draws.
- `/world`: **View the scene** sends the active scene, or the scene that you select, in the
  view of your Foundry user, or as a preview with no tokens if the GM is not on that scene.
  **Rename** and **Set image** are buttons for everyone. **Scene from map**, **Set ownership**
  and **Pause / Resume** are buttons for a GM. **More actions…** opens the other groups, such
  as journals, playlists, macros, files and compendiums.
- `/sheet`: the sections of the sheet, checks and saving throws, rests, **Heal**, **Damage**
  and **Temporary HP**, a **Set portrait or token** button, and a **Send currency** button on
  the Inventory section. Only the user who opens the panel sees it.
- `/encounter`: **Previous turn**, **Next turn**, **Start encounter**, **Start and roll all** and
  **End encounter**, which asks first. A GM **Combatant** select opens a private card with
  **Damage / Heal**, **Set initiative**, **Reroll initiative** and **Remove**. A **Target…**
  select of the scene tokens sets and clears your targets.
- `/party`: the roster shows the character of each player, with the hit point meter and the
  conditions. The Foundry users with the Game Master role stay out. A GM gets **Ask for a
  roll** and **Ask the players** with an answer window, **Show an image to the players** (a
  URL, a Foundry path or an attached file) and **Grant currency**. In a D&D 5e world, a GM
  member select under the roster (also `/do member`) opens a card for one character, with
  **Damage / Heal**, **Award experience** and the conditions.
- A Discord application with one privileged intent, Message Content, and the permission
  integer `117824`.
- Docker Compose with a Postgres container for the database of the bot and the published bot
  image `threehats/discord-foundry-vtt-portal` for `linux/amd64` and `linux/arm64`. An
  installation needs no Java and no build. The bot image runs as a user that
  is not root. The database port is open only on `127.0.0.1`.
- The database of the bot: `BOT_DB_HOST`, `BOT_DB_PORT`, `BOT_DB_NAME`, `BOT_DB_USER` and
  `BOT_DB_PASS`, or `DATABASE_URL` in the form `jdbc:postgresql://host:port/database` with no
  user and no password. The bot makes its tables at start-up.
- A readiness check at `/health/ready` on port 8090 that is up only when the bot is connected
  to Discord. Compose uses it as the health check of the bot container.
