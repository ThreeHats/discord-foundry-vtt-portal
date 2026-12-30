# Interaction design

This page gives the interaction design of Discord Foundry VTT Portal: the hub commands, the
component ids, and the reasons for them. [COMMANDS.md](../COMMANDS.md) gives each command and
action.

## Goal

A small set of **hub commands** that open panels (Discord Components V2 containers).
You choose entities **by name** from string and entity select menus that the bot fills live
from the relay. Actions are **buttons**, and free text and numbers come from **modals**.
You never type a raw id or name where a select menu can do the work.

## Hub commands

| Command | Interaction model |
|---|---|
| `/sheet` | Character hub. The **section** select changes the view, and **Switch character…** sets the active character from your characters, by name. The **ability check** and **saving throw** selects roll. **Buttons** run Initiative, Death save, Short rest, and Long rest. Initiative uses the "Init" bonus of the sheet. When the current encounter holds the character, the roll goes to its combatant. The **Heal/Damage/Temporary HP** buttons open number **modals**, and **Set portrait or token** opens its form. The Inventory section has a **Send currency** button. |
| `/encounter` | Encounter hub. The roster has **Previous turn**, **Next turn**, **Refresh** and **End encounter** buttons, and End encounter asks first. A GM **Combatant** select opens a private card with **Damage / Heal**, **Set initiative**, **Reroll initiative** and **Remove**, and Remove asks first. A **Target…** select of the scene tokens sets and clears the targets of the user. When no encounter runs, it has **Start encounter** and **Start and roll all**. An **encounter picker** select shows when more than one encounter exists. |
| `/party` | Party hub. The panel is the roster: two lines for the character of each Foundry user: the name and the player, then the hit point meter and the conditions. Roll requests and prompts are in its group select, and **Grant currency** is a button. A GM **member select** opens a card for one character: **Damage / Heal**, **Award experience**, and selects to apply and remove a condition. |
| `/world` | World hub. **View the scene**, **Rename** and **Set image** buttons, and for a GM **Scene from map**, **Set ownership** and **Pause / Resume**. The quick buttons follow. A **group** select (Scenes, Playlists, Macros, Journals, Folders, Files and more) opens an action list. An action opens a form, and a **picker** lists the scenes, playlists or macros by name, with pages. |
| `/chat` | Chat hub. **Send** and **Whisper** open modals. **History** is a button. **Announce**, **Export** and **Clear** (GM) open a modal, a form and a confirmation. |
| `/settings` | Settings hub (ephemeral). The panel is the status of the server, with the **Connect to relay**, **Choose world**, **Set channels**, **Streaming**, **Whisper sync** and **HP alert** buttons. Set channels has channel **EntitySelectMenu**s (roll/chat/encounter/scene/actor), and Choose world has a **world picker** select. **Manage players** has a **user EntitySelectMenu** for the Discord member, then **Link / Unlink** buttons. |
| `/roll` | `/roll formula:2d6+3` rolls at once, because to type is faster than to click. A bare `/roll` opens the roll hub with the table draws. |
| `/switch-world` | A private select lists allowed online worlds. Portal checks the selection again and shows the member's characters or prompts them to link. |
| `/link` | Links the Discord user to a Foundry user with a code that the user types in Foundry. |
| `/help` | What the bot does and how to start. The text follows the setup state: the relay step, the world step, `/link` first for a user with no link, or the command list. |
| `/do` | One command to every action, by name, through autocomplete. |

## Coverage, and how it stays correct

The bot loses no operation by accident, and the build is the proof.

Each relay operation is in `overlay.json` or in `capability-exclusions.json`, the second
with a reason. A hidden overlay entry runs only from a control or a follow-up button.
`CapabilityDriftTest` stops the build when a new operation is in neither file. Thus, a relay
release stops the build and gives the operation that it added. See
[OVERLAY-SCHEMA.md](OVERLAY-SCHEMA.md).

The hubs also declare **local actions**: the controls of the bot itself, such as Next turn,
Send, Set channels, Grant currency, Scene from map, the quick edits and each section of the
sheet. Each hub makes its panel from that one declaration, thus each control on the panel is
also a control that the search can find. `/do` and the `action:` option of every hub command
read both lists. The drift test cannot see these controls, thus `LocalActionCoverageTest`
guards them. It fails when a declared control does not run, when no panel draws it, when a
listed overlay entry has the relay route of a control, and when one hub lists two actions with
the same label.

Two limits have a test, because they fail without a sign:

- A landing screen holds ten quick buttons. The overlay key `quick` marks an entry for a
  button (see [OVERLAY-SCHEMA.md](OVERLAY-SCHEMA.md)). An eleventh mark shows nothing, and the drift
  test cannot see it, because the entry is still in the overlay. `QuickActionsTest` fails.
- A picker source must name a feed that the bot has, and each feed must have a user.
  `PickerWiringTest` tests both directions.

## Not available yet, and why

| Capability | Reason |
|---|---|
| A critical hit, a ritual cast, a spell at a higher level | The relay `use-*` operations have no flag for these three. |
| Remove all the conditions at one time | `remove-effect` takes one effect or one status. A bulk clear needs a composite action. |
| Set the maximum hit points, the quantity of an item, a note, or the spell slots | `PUT /update` takes a full `data` object. The quick edits make only a name, an image or an ownership level. The named writers add to a value or subtract from it. They cannot set it. |
| Use or restore a spell slot as a player | Only the GM attribute writers reach `system.spells`. |
| Give an item to another player character | The module needs write permission on the two characters, thus a player that gives to another player always fails. |

Each row is a relay limit, not a menu decision. To close one, change the relay first.

## customId scheme

The parts are separated by colons. The id has a maximum of 100 characters (the Discord
limit):

```
<hub>:<action>[:<arg>]*
```

- `hub`: one of `sheet encounter party world chat settings`. The menu engine uses `menu`,
  `/link` uses `link`, and the shared world select of `/settings` uses `world-select`.
  The personal world picker uses `switch-world:<scope>:<member>`. The handler checks both
  values against the interaction before it reads the relay.
- `action`: a short verb (`sec`, `roll`, `heal`, `pick`, `next`, `link`, ...).
- `arg`: a short entity reference: an actor UUID (`Actor.xxxxxxxxxxxxxxxx`, approximately 22
  characters), an ability or section key, an encounter id, and so on. Short references go
  in the id.

Free text and long references (compendium item names, scene, playlist and macro names,
Foundry user names) do **not** go in the customId. The menu keeps them in `MenuStateCache`,
an in-memory map with a time limit. A menu id is `menu:<action>:<token>`. The token has the
prefix `~`, one character for the hub, one for the step and 10 random characters. The
customId of a modal names the control that opened it. Thus, the modal submit knows what to
act on. A modal that a slash command opened has the suffix `!cmd`. The forms of a combatant
card use the prefix `encounter:form:`, and the buttons of the card use `encounter:cb:`.

### Expiry and timeout

- A reference in the id does not expire. The buttons work for the life of the message.
- A kept reference expires after the time limit of `MenuStateCache` (30 minutes). A click
  after that time, or after a restart, opens the landing screen of the same hub, with the
  line *"That panel expired. This is the top of `/world`."* Only a token that the bot
  cannot read gets the ephemeral answer *"Panel expired. The bot no longer holds this
  panel. Open the panel again with `/world`."* A click on a token of another user opens
  a fresh landing screen for that user.
  The bot does not disable the components, because Discord keeps them available.

## Ephemeral or visible in the channel

- The views for one player (`/sheet`, `/party`, the reads of `/world`) are **ephemeral**.
  They are personal, and they must not fill the channel.
- The roll card of `/roll formula:`, of the two roll selects of `/sheet`, and of the
  Initiative and Death save buttons goes to the roll channel of the server. If the server
  has no roll channel, the card is the answer in the current channel, thus the table still
  sees it.
- A roll from a menu action is private: only the user sees the card. The menu actions are
  the quick buttons, the actions of a group select and the actions of `/do`, for example
  Skill check, Cast a spell and Roll on a table. The table sees such a roll in Discord only
  when Streaming is on and the server has a roll channel, because the stream posts the
  public rolls of Foundry there.
- All GM controls (`/settings`, the changes of `/encounter`, the GM announce of `/chat`) are
  **ephemeral by default**. The table sees the changes of the world (the encounter tracker, the
  scene channel) in the channel embeds that the event stream updates.
