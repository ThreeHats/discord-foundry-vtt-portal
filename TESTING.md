# Testing

Discord Foundry VTT Portal has three test levels:

| Level | Command | Needs |
|---|---|---|
| Java unit tests | `mvn test` | Nothing. No Discord, no relay and no database |
| Database tests | `mvn test -Pdb-tests` | A PostgreSQL database on `localhost:5433` |
| TypeScript suites | `pnpm test` | Nothing for the type check. A live run needs a bot that runs and a paired relay |

## Java build and unit tests

```bash
mvn compile      # compiles the bot (Quarkus and JDA)
mvn test         # the build gate
```

Both must pass. `mvn test` runs the capability generator, the compiler and the JUnit tests.
It starts no Quarkus application. Thus it does not connect to Discord, and it does not need
the relay or a database. After the first build, add `-o` to stay offline.

`CapabilityDriftTest` is one of these tests. It fails when a relay operation is in neither
`overlay.json` nor `capability-exclusions.json`. See
[docs/OVERLAY-SCHEMA.md](docs/OVERLAY-SCHEMA.md).

## Database tests

The repository and migration tests have the JUnit tag `db`. The normal `mvn test` does not
run them. The `db-tests` Maven profile runs only these tests. They start the bot in test
mode, with no Discord login. Their settings come from
`src/test/java/io/github/threehats/portal/persistence/DbTestProfile.java`: the database
`portal` on `localhost:5433`, with the user and the password `portal`. To use a different
database, add `-Dquarkus.datasource.jdbc.url=jdbc:postgresql://host:port/database` to the
command. The user and the password stay `portal`.

The `db` service of `docker-compose.yml` gives this database when one of these is true:

- Your `.env` sets `BOT_DB_NAME`, `BOT_DB_USER` and `BOT_DB_PASS` to `portal`, and
  `BOT_DB_HOST_PORT` to `5433`.
- Your `.env` has no `BOT_DB_*` values.

Quarkus also reads the `.env` file of this folder, for the tests and for dev mode.
`.env.example` sets `BOT_DB_PASS=change_this_in_production`. If you copied it, change the
password to `portal`, or the tests get an authentication failure.

Postgres makes the database and the user only on a new `db_data` volume. If you made the volume with
other values, it keeps the old role and password. Remove the volume first with
`docker compose down -v`. This command deletes the development data.

Start the service, run the tests, then stop the service:

```bash
docker compose up -d db
mvn test -Pdb-tests
docker compose stop db
```

`docker compose up -d` does not wait for the database. If the first test cannot connect, wait
some seconds and run the tests again. The tests apply every Flyway migration, thus they also
check the migrations on PostgreSQL.

## TypeScript integration tests

The suites under `tests/` operate a bot that **runs**, over HTTP at `BOT_URL`
(default `http://localhost:8090`), through the `/test/interact` endpoint. That bot needs a
**live, paired relay**. CI and a new checkout do not have one, thus the suites are
**opt-in**.

The suites need Node.js 22 and pnpm 10. `package.json` gives the exact pnpm version.

### Type check only (no bot necessary)

```bash
pnpm install
pnpm test          # ts-jest type-checks every file. The suites are skipped
```

If you do not set `RUN_LIVE_TESTS`, every suite uses `describe.skip`. The run passes, and
ts-jest still type-checks all test files.

### Live run

Use a test world, a test Discord server and a test bot database. A live run changes them and
does not put all of it back:

- The chat suite writes a message and a whisper into the Foundry chat log, and the roll suite
  adds rolls.
- The sheet suite heals 1 hit point and then removes 1. A character with full hit points
  has 1 less after the run.
- The encounter suite moves the turn forward and back, thus Foundry runs its turn hooks two times.
- The links that the suites write stay in the bot database (see step 3).

The `/test/interact` endpoint has no access control. A caller who reaches the port can act as
each Discord user, write the relay URL and the key of a guild, and make a verified link.
Dev mode listens only on localhost. Keep it there: do not set `quarkus.http.host=0.0.0.0`
while the endpoint is on.

1. Pair the test guild to a relay one time, in a normal run of the bot. You need a relay
   account and a Foundry world with the module connected to it. The default relay is the
   public relay at `https://foundryrestapi.com`. For a relay on your machine, also set
   `RELAY_URL=http://localhost:3010`. Start the dev database (see "Local database" in the
   README). Then start the bot with the real token and a key:

   ```bash
   export DISCORD_BOT_TOKEN=your_discord_bot_token
   export BOT_CREDENTIALS_ENCRYPTION_KEY=your_64_hex_key   # openssl rand -hex 32
   mvn quarkus:dev
   ```

   In Discord, run `/settings` → **Connect to relay** in the test guild, and approve the key
   request in the relay dashboard (see the README). The bot keeps the relay URL and the
   encrypted key of the guild in its database, and the suites use them from there. Then stop
   the bot.

2. Start the bot in test mode with the `dev-endpoint` profile. Use the shell of step 1, thus
   the bot has the same `BOT_CREDENTIALS_ENCRYPTION_KEY` and the same database. With a
   different key, the bot cannot read the stored relay key of the guild.

   ```bash
   BOT_TEST_MODE=true DISCORD_BOT_TOKEN=test mvn quarkus:dev -Pdev-endpoint
   ```

   The `/test/interact` endpoint is in `src/dev/java`. The interaction doubles that it uses
   are in `src/test/java`. Only the `dev-endpoint` profile adds them to the application, thus
   the production jar does not contain them. A build without the profile removes their
   classes from `target/classes`, thus you do not need `mvn clean` before you package. The
   endpoint also needs `bot.test.mode=true`. When test mode is off, it gives 404.

   In test mode the bot does not connect to Discord. With `BOT_TEST_LIVE_DISCORD=true` and a
   real token, it connects, and the streams post to the real channels.

3. Copy `tests/.env.test.example` to `tests/.env.test`, and set these values:

   ```
   BOT_TEST_DISCORD_GUILD_ID=...    # the guild of step 1
   BOT_TEST_DISCORD_USER_ID=...     # the Discord user that the suites act as
   BOT_TEST_FOUNDRY_USER_ID=...     # the id of a GM user in the world of the guild
   BOT_TEST_FOUNDRY_PLAYER_USER_ID=...   # the id of a player user in the same world
   ```

   The suites need a verified link. Each request sends `BOT_TEST_FOUNDRY_USER_ID`, and the
   endpoint writes a code link from the Discord user to that Foundry user, in the world of the
   guild. This link replaces the link that the Discord user had in that world. Thus, use a
   Discord user id that you keep for tests.

   Each value must be the 16-character id of the Foundry user, not the user name. The GM
   actions of the suites need a Foundry user with role 3 (Assistant GM) or role 4 (Game
   Master). The `gm: true` flag of a suite gives the Discord member only the Manage Server
   permission. It does not give GM access in Foundry.

   The tests of a refusal act as a player. `BOT_TEST_FOUNDRY_PLAYER_USER_ID` must be a
   Foundry user with role 1 (Player) or role 2 (Trusted Player). The suites link the Discord
   user id `live-player` to that Foundry user. No Discord account has this id.

   A new link to a Foundry user removes the link of each other Discord user to that Foundry
   user in the world. Thus, do not use a Foundry user that a real member has a link to.

4. Run the suites:

   ```bash
   RUN_LIVE_TESTS=1 pnpm test
   ```

### What the suites cover

Each suite opens a hub command, examines the components that the bot sends, and operates the
flow as a user does:

- `sheet`: open the panel, then examine the section, check and hit point components. Use a
  section select, an ability check select and the Heal button, then submit the modal.
- `encounter`: open the panel, then use Next turn, Previous turn and Refresh. The suite
  clicks End encounter and then Keep it, thus the encounter continues.
- `party`: the roster panel. It has two lines for the character of each Foundry user, the
  Refresh button, and the group select of the registry actions.
- `world`: the group select, the action list, the paged picker and a read action, all through
  the `menu:` component ids of the menu engine.
- `chat`: Send, Whisper and History for everyone, and Announce and Clear for a GM only. The
  suite also checks the modals, the refusal that a player gets from a replayed GM button, and
  the Clear confirmation. The suite never confirms the Clear.
- `settings`: the status panel and its buttons, the panel of a server with no relay, the
  channel entity selects, the player picker, the Connect modal, and the Streaming and Whisper
  sync switches. Each switch goes back to its first state. The admin and GM gates.
- `do`: `/do` and the `action:` option of the hubs, by operation id and by typed text. Each
  action that it runs reads the world and changes nothing.
- `roll`, `help`: one-shot commands.

The client helpers of the suites are in `tests/helpers/botRequest.ts`:
`openCommand`, `clickButton`, `selectMenu`, `submitModal` and `findComponent`. The
`/test/interact` response holds `components` (the buttons and selects, in one flat list) and
`modalId` (the modal that a click opens). Thus, the suites see the interactive surface
without a real Discord gateway.
