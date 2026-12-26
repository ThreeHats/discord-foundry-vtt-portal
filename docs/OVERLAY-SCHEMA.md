# The capability overlay

The build generates one `Capability` for each relay operation from the relay `openapi.json`.
That document cannot say how a capability shows in Discord, thus an overlay file adds that.
This page defines the overlay format.

## Files

The build input is in `src/generator/resources/relay/`:

- `openapi.json`: the relay OpenAPI document of one relay version.
- `SOURCES.sha256`: the source of that document (a relay tag, or a local relay commit) and
  its SHA-256 hash.

`scripts/fetch-relay-spec.sh <tag>` downloads the `openapi.json` asset of a relay release, for
example `4.0.2`. `scripts/fetch-relay-spec.sh --local <relay tree> <label>` copies it from a local
relay checkout. The script writes both files. The build reads only these files and does not
go on the network. The jar does not contain the document.

The runtime files are in the `capabilities/` folder of the classpath,
`src/main/resources/capabilities/`:

- `overlay.json`: one entry for each capability that the bot shows.
- `capability-exclusions.json`: the ids that the bot does not show, each with a reason.
- `choices.json`: the static choice lists (see [`choices`](#params)). A list that the bot
  reads from the relay is not in this file.

`CapabilityDriftTest` fails when a generated id is in neither `overlay.json` nor
`capability-exclusions.json`. Thus, a new relay operation stops the build and gives its id.
This is the purpose: a capability cannot go missing without a sign.

## `x-required-scope`

Each operation of the relay document has the key `x-required-scope`. Its value is the scope
that the relay key must have for that operation, for example `entity:read`. The generator
copies it into the capability.

- The generator stops the build when an operation has no `x-required-scope`, and it gives
  the id of each operation. The routes that the relay does not gate with a scope are the only
  exception. These are `GET /key`, `DELETE /key`, `GET /audit-log`, `POST /batch` and the
  routes under `/auth/`. The generator holds this list in `NO_SCOPE_ROUTES` and `NO_SCOPE_PREFIXES`.
- At run time, the bot does not show a capability whose scope the relay key of the server
  does not have, and the executor refuses it. The bot reads the scopes of the key with
  `GET /key`.
- `RequiredScopesTest` keeps the scope list that the bot asks for at pairing
  (`KeyRequestPoller.REQUIRED_SCOPES`) equal to the scopes of the capabilities that the bot
  shows, plus the scopes of its own calls. Some body parameters need one more scope, for
  example `addToCombat` needs `encounter:manage`. The relay document does not give these,
  thus the test holds that list.

Do not add a scope to the overlay. The scope comes from the relay document only.

## Entry format

```jsonc
{
  "post_dnd5e_skill_check": {
    "hub":    "sheet",              // sheet | encounter | party | world | chat | settings | roll
    "group":  "Checks",             // second-level menu label inside the hub
    "label":  "Skill check",        // what the user reads
    "access": "player",             // player | gm | destructive
    "system": "dnd5e",              // omit for any system; "dnd5e" hides it on other worlds
    "render": "roll",               // which renderer formats the response
    "params": {
      "actorUuid": { "from": "activeActor" },
      "skill":     { "from": "choice", "choices": "dnd5e.skills" },
      "advantage": { "from": "bool", "optional": true },
      "bonus":     { "from": "text", "optional": true },
      "createChatMessage": { "from": "const", "value": "true" }
    }
  }
}
```

Every key except `hub`, `group`, and `label` is optional.

### `access`

| Value | Meaning |
|---|---|
| `player` | A Discord user with a verified link to a Foundry user can run it. |
| `gm` | Needs a code link or the pairing link to a Foundry user with role 3 (Assistant GM) or role 4 (Game Master). |
| `destructive` | Needs GM **and** a confirm step. Use it for an action that deletes or clears data, as `delete_scene`, `post_kill` and `delete_chat`. |

The GM test is the Foundry role of the linked user, not a Discord permission. The Discord
Manage Server permission gives only the pairing and the bot settings, which run no
capability. An entry with no `access` gets `gm`.

### `system`

Omit for an endpoint that works on any game system. Set `"dnd5e"` for each endpoint under
`/dnd5e`. A world running another system hides those entries, which is how non-5e worlds get
a reduced menu instead of a menu full of failures.

### `params`

One entry per input the capability needs. Names come from `Capability.distinctParams()`.
Anything not listed and not required is left out of the call. A **required** parameter with
no entry fails the drift test, because the form could never be completed.

| `from` | Behavior |
|---|---|
| `activeActor` | The invoking user's active character uuid. |
| `user` | The invoking user's Foundry user id. Applied to `userId` automatically, so it rarely appears here. |
| `text` | A modal text input. |
| `number` | A modal text input parsed as a number, rejected with a clear message when it is not one. |
| `choice` | A modal select. Needs `choices`. |
| `bool` | A modal Yes/No select. |
| `multi` | A modal select that takes one or more values, or the picker when the feed holds more than 25 entries. Needs `source`. The relay gets a JSON array. |
| `pick` | A picker step before the form, for a list the user browses. Needs `source`. For a JSON array in the body, the relay gets an array of one. |
| `const` | A fixed value. Needs `value`. |
| `object` | A JSON object of numbers. Needs `keys`. The form shows one number field for each key. |
| `list` | A JSON array of texts. Needs `count`. The form shows that number of text fields. |
| `suggest` | A modal select of suggested values and a text input. Needs `choices`. The relay gets the chosen value or the typed text. |
| `attachment` | A modal file field. The user attaches one file. The bot downloads it from Discord and uploads it to Foundry itself. |
| `image` | A modal text input for a Foundry path or a URL, and a file field. The user gives one of the two. The bot uploads a file and sends its Foundry path. |

Set `"escapeHtml": true` on a `text` parameter that Foundry shows as HTML, for example the
`content` and the `flavor` of `POST /chat`. The bot then escapes `& < > " '` in the text
before the call, thus the markup of a Discord user shows as text in Foundry. The loader
refuses this key on a parameter that is not `text`.

An `object` parameter lists its keys in form order. Each key has a `key`, and it can have a
`label`, a `min`, a `max` and `"whole": true`:

```jsonc
"currency": {
  "from": "object",
  "label": "Currency",
  "keys": [
    { "key": "pp", "label": "Platinum (pp)", "min": 0, "whole": true },
    { "key": "gp", "label": "Gold (gp)", "min": 0, "whole": true }
  ]
}
```

The form shows one number field for each key, so five keys fill one modal. The bot leaves an
empty field out of the object. When all fields are empty, the bot leaves the object out of the
call. When the relay demands the object, the user must fill at least one field. The bot refuses
a value that is not a number or that is out of the `min` and `max` limits. For a key with
`"whole": true`, the bot also refuses a fraction. The relay must
declare the parameter as a JSON `object` in the body. Else the plan names the parameter as a
gap. A key must not hold a dot, because the form names each field `<parameter>.<key>`.

A `list` parameter collects a short array of texts, for example the options of a player prompt:

```jsonc
"options": { "from": "list", "label": "Option", "count": 3 }
```

The form shows `count` text fields, with the labels "Option 1", "Option 2" and "Option 3".
The bot sends the filled fields as a JSON array, in form order, and it leaves an empty field
out. When all fields are empty, the bot leaves the array out of the call. When the relay
demands the array, the user must fill at least one field. The relay must declare the
parameter as a JSON `array` in the body. Else the plan names the parameter as a gap. The
form names each field `<parameter>.<n>`, from 1. A modal holds five fields, thus keep
`count` small enough for the other fields of the form.

A `suggest` parameter gives the user a list of usual values, and it also accepts a value that
is not in the list:

```jsonc
"formula": { "from": "suggest", "label": "Formula", "choices": "{system}.rollFormulas" }
```

The form shows a select with the values of the list, and "Other" as the last option. A text
input named `<parameter>.other` follows the select. The bot sends the chosen value. When the
user chooses "Other" or no option, the bot sends the typed text. The bot accepts any text that
is not empty. When the relay demands the parameter, the user must choose a value or type one.
The select holds 24 values and "Other", thus the bot cuts a longer list.

In the `choices` name of a `suggest` parameter, `{system}` stands for the game system id of the
world, for example `dnd5e`. When the bot does not know the system, or when no list has that
name, the form shows the text input alone, under the label of the parameter.

A `multi` parameter takes one or more entries of a picker feed, for example the tokens to
add to the encounter:

```jsonc
"uuids": { "from": "multi", "label": "Tokens", "source": "scene.tokens" }
```

The options come from the feed that `source` names. When the feed holds 1 to 25 entries, the
form shows a Discord select that takes from 1 to 25 values. When it holds more, the picker
shows the feed in pages, with search, before the form: the user chooses entries on each page,
and **Done** keeps them. When the feed is empty, the picker says that no entry is available,
and the action cannot run. The bot sends the chosen values as a JSON array of texts. The user
must choose at least one entry, because an empty array asks the relay to do nothing. The
relay must declare the parameter as a JSON `array` in the body.

An `attachment` parameter takes one file, for example the file of `POST /upload`:

```jsonc
"fileData": { "from": "attachment", "label": "Image or video" }
```

The form always asks for the file. The bot does not send a JSON body for this entry.
`AttachmentInput` downloads the file from the Discord CDN and sends it as the raw body of
`POST /upload`, as the linked Foundry user, to `BOT_UPLOAD_FOLDER/<world id>/`. The bot takes
PNG, JPEG, GIF, WebP and AVIF images, and WebM and MP4 videos. The limit is the smaller of
`BOT_UPLOAD_MAX_MB` and the `maxUploadSizeMB` value of the relay.

An `image` parameter takes a Foundry path or a URL, or one file, for example the image of
`POST /players/show-image`:

```jsonc
"src": { "from": "image", "label": "Image path or URL (or attach a file below)" }
```

The form shows a text input with the label of the parameter, and a file field named
`<parameter>.file` with the label "Image file". The user must give one of the two. When the
user attaches a file, `AttachmentInput` uploads it to the world folder first, with the rules
of an `attachment` parameter, and the bot sends the Foundry path of the file. The relay must
declare the parameter as a JSON `string`. Else the plan names the parameter as a gap.

`choices` names a list in `choices.json`, either static (`dnd5e.skills`, `dnd5e.abilities`,
`core.answerWindows`) or fetched from the relay and cached per guild (`effects.statuses` from
`GET /effects/list`).

`source` names a picker feed. `RelayPickerFeeds` serves these, and `PickerWiringTest` fails
the build when an entry names one that does not exist:

| Group | Feeds |
|---|---|
| The invoking user's character | `actor.items`, `actor.spells`, `actor.features`, `actor.abilities` (all four by uuid), `actor.spellNames` (by name), `actor.effects` (by embedded id) |
| The world | `world.actors`, `world.characters` (the same actors, type `character` first), `world.players` (the Foundry users by id, the players before the GM users), `world.documents`, `world.scenes`, `world.macros`, `world.playlists`, `world.journals`, `world.tables`, `world.sounds`, `world.compendiums` |
| The conditions of the world | `world.statuses` (by status id) |
| The moment | `scene.tokenNames` (by name), `scene.tokens` (the tokens of the active scene that the user can see, by token uuid) |

Read the feed before you name it. Some feeds carry a uuid in the option value and some carry
a name, because the relay operation behind them takes one or the other. `actor.spells` and
`actor.spellNames` hold the same list and differ only in that value.

`TextPickers` upgrades a `text` parameter to a picker by parameter name, for an entry that
names no source. The overlay should still name the source. The rule is the fallback, and the
entry is the contract.

### `render`

| Value | Output |
|---|---|
| `roll` | Dice result through `RollFormatter`. |
| `entity` | One document as a card. |
| `list` | A paged list. |
| `status` | A short confirmation line. |
| `image` | An attached image, for a binary endpoint. |
| `roll_request` | The status of a roll request: one line for each actor, with the total when the actor rolled. |
| `prompt` | The answers to a player prompt: one line for each user, with the answer and the user that gave it. |
| `file` | The answer as a file that only the reader sees, for example `chat-export-<world>-<date>.txt` or `.json`. The bot does not cut the text. A file over the upload limit of the server goes out with gzip compression. If it is still too large, the bot asks for a smaller range. |
| `world_info` | The world: its name, game system, Foundry version, active scene and the number of users online. |
| `time` | The world time: the calendar date when a calendar module is active, else the elapsed days and hours. |
| `distance` | A distance on the canvas, in the units of the scene grid. |
| `concentration` | The concentration of a dnd5e actor: the actor, the spell and the save DC. |
| `raw` | A fallback JSON summary. Used when an entry has no `render`. |

### `followUp`

An answer can hold a value that a second capability needs, for example the id of a roll
request. `followUp` adds a button to the answer. The button runs the second capability with
that value:

```jsonc
"post_rolls_request": {
  "followUp": {
    "capability": "get_rolls_request_rollRequestId", // the operationId that the button runs
    "path": "id",                                    // where the value is in the answer
    "param": "rollRequestId",                        // the parameter that gets the value
    "label": "Status"                                // the text of the button
  }
}
```

`capability` and `path` are necessary. `path` gives keys joined with dots, for example
`request.id`, and the value must be a text or a number. `param` defaults to the last key of
`path`. `label` defaults to the label of the second capability.

The button appears only when the answer holds the value and the reader can run the second
capability. A click runs the second capability through the same access and scope checks as
the menu, and the answer comes as a new private message. The second capability must have an
overlay entry with a parameter of that name. Else `CapabilityRegistry.problems()` names the
follow-up, and the answer shows no button.

### `hidden`

A hidden entry runs only from a control of a panel or from a `followUp` button. No menu, quick
button or autocomplete list shows it:

```jsonc
"delete_chat": {
  "hidden": true,
  "hiddenReason": "The Clear button of /chat runs it after a confirm step."
}
```

`hiddenReason` is necessary when `hidden` is true, and it is an error without it. A hidden
entry goes through the same access and scope checks as a menu row.

Do not add an overlay entry for a route that a control of a panel already calls. Exclude the
route instead. `LocalActionCoverageTest` fails when an entry that is not hidden has the route of
a control.

### `quick` and `order`

`"quick": true` gives the entry a button on the landing screen of its hub. The entry also
stays in its group. `order` is a number that sorts the buttons of the hub: a lower number
comes first. An entry with no `order` comes after each entry that has one.

```jsonc
"post_tables_tableId_roll": {
  "quick": true,
  "order": 20
}
```

A landing screen holds ten quick buttons. `QuickActionsTest` fails when a hub marks more
entries. A button obeys the same access, scope and system rules as the menu row of the entry.

## `userId` is automatic

The executor attaches `userId` to every call from the invoking user's link, and refuses a
player-initiated capability when no link exists. Never map `userId` by hand.

This is not a preference. The Foundry module runs in a GM browser, so `userId` is the claim
that **lowers** authority, and the module wraps its permission checks in `if (user) { … }`.
A call without it skips those checks. An unclaimed `search` returns every entity in the
world, and an unclaimed `delete-folder` deletes recursively.

## Exclusions

```jsonc
{
  "post_execute_js": "Runs any JavaScript in the GM browser. Needs a separate opt-in.",
  "post_start_session": "Needs an RSA handshake and a Foundry password. Not a Discord flow."
}
```

A reason is required. An exclusion is a decision, and the next reader should see why.
