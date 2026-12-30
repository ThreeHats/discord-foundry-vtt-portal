# Discord Foundry VTT Portal commands

The bot registers **11 slash commands** including `/switch-world`, `/sheet`, `/encounter`, `/party`, `/world`, `/chat`,
`/settings`, `/roll`, `/link`, `/help` and `/do`. Interactive components reach everything
else. The components are string and entity select menus, buttons and modals. You choose
people, scenes, playlists and more **by name**. You do not type an id or a name where a select
menu can do the work.

`/do` is the shortcut past all of it: one command that finds every action by its name.

See [docs/INTERACTION-DESIGN.md](docs/INTERACTION-DESIGN.md) for the design and the
operations that the relay cannot do yet.

---

## Access

A Discord user with no link to a Foundry user can use `/switch-world`, `/link` and `/help`. A server admin can also use the server sections of `/settings`.

| Level | Who |
|---|---|
| Player | A Discord user with a code link or a GM link to a Foundry user of the world. |
| GM | A Discord user with a code link or the pairing link to a Foundry user with role 3 (Assistant GM) or role 4 (Game Master). |
| Server admin | The server owner, or a member with the Discord **Manage Server** permission. This gives only the pairing and the bot settings in `/settings`. It does not give GM access. |

An action that changes the world and cannot be undone shows a **Confirm and run** button, not
a plain Run button. A hub shows only the actions that you can run. The bot does the access
check again when the click arrives, because a hidden button is not a boundary.

---

## Menu controls

Each hub panel uses the same controls for its actions:

- **Quick buttons**: one button for each frequent action of the hub.
- **More actions…** or **Choose a group…**: a select of the action groups. A group opens its
  action list.
- **Previous**, **Next**, **Search** and **Clear search**: the pages and the filter of a list.
- **Type it instead**: on a list, opens a field for the value.
- **Done**: keeps the entries that you chose in a list that takes more than one.
- **Open form** and **Edit values**: open the form of an action.
- **Run**, or **Confirm and run** for an action that cannot be undone.
- **Options**: on an answer, opens the form with the values of that run.
- **Back** and **Close**.

The sections below give the quick buttons and the groups of each hub. A panel shows only the
actions that you can run, and some actions are only for a dnd5e world.

---

## `/switch-world` selects your active world

1. Run `/switch-world`. The private menu lists the online worlds available through this
   channel's relay key and server list. It marks your current world.
2. Choose a world. Portal checks that it is still online and allowed. If the check fails,
   your previous choice stays in place.
3. Pick one of your characters to open its sheet. If this is your first visit, run `/link`
   to verify your Foundry user for this world, then open `/sheet`.

Repeat the command to return to a previous world and its character. Your selection applies
to your game commands in the current Discord server or configured category. It leaves other
players, shared chat, roll channels and streams unchanged. Reopen older menus after a switch.
Use `/world` for scenes and other actions within the selected world.

---

## `/link`: link your Discord user to your Foundry user

`/link user:<name>` starts a link. Start to type your Foundry user name, and select your user
from the list.

1. The bot shows you a code of 6 characters. Only you see it.
2. Foundry shows a card from Discord in the chat log of your Foundry user and of the GMs. Type
   the code in that card within 10 minutes.
3. The bot makes the link only if the code is correct and your own Foundry user typed it. If a
   GM types the code for you, the bot refuses the link.

`/link` with no user shows your link (the Foundry user, the world and the method) and a
**Remove** button. Remove deletes the link of the current world only. Each Discord user can
start `/link` 3 times in 10 minutes.

The member who paired the relay can link one time with no code, with the **Link your Foundry
user** button of the "Relay connected" message, or of the "World connected" message if no
world was online at the approval. See "The pairing link" in the README.

A Foundry GM can also link a player in `/settings` → **Manage players**. See
[`/settings`](#settings-server-admin-and-gm-ephemeral).

---

## `/sheet`: character panel

Opens your character as one interactive panel:

- **Section select**: Overview, Skills, Saving throws, Status and HP, Inventory, Spellbook,
  Features, Actions, Bonus actions, Reactions, Biography, Traits and senses, Notes, and
  **Switch character…** (choose another character that you own, by name).
- **Roll ability check** and **Roll saving throw** selects.
- **Buttons**: Initiative, Death save, Short rest, Long rest. Initiative uses the "Init" bonus
  of the sheet. When the current encounter holds the character, the roll goes to its combatant.
- **Heal / Damage / Temporary HP**: each opens a number modal.
- **Set portrait or token**: gives your character a new portrait, a new token image, or both.
  The image comes from a URL or from an attached file. You must own the character.

**Token** and **Portrait and token** change the token image for new tokens of the character
only. A token that is on a scene already keeps its image.

The panel reads the whole sheet. Overview shows the race, the background, the initiative and
proficiency bonuses, inspiration and the death save tally. Inventory shows the weight and the
coins, with a **Send currency** button. Skills show the passive scores. Status shows the resource meters. Biography shows the
personality traits, the ideals, the bonds and the flaws. **Traits and senses** shows the
languages, the senses, the damage resistances and every proficiency.

The quick buttons, in a dnd5e world: **Skill check**, **Cast a spell**, **Use an item** and
**Use a feature**.

The groups of **More actions…**, in a dnd5e world:

| Group | Actions |
|---|---|
| Checks | Ability check, Saving throw, Skill check |
| Concentration | Break concentration, Concentration save, Concentration status |
| Currency | Send currency |
| Effects | Active effects, Apply a condition, Remove a condition or an effect |
| Features | Use a feature |
| Items | Add an item, Attune or unattune an item, Change the charges of an item or a feature, Equip or unequip an item, Remove an item, Use an item |
| Resources | Change a named resource |
| Sheet | Character sheet image |
| Spells | Cast a spell, Prepare or unprepare a spell |

Notes on some actions of the hub:

- **Send currency** (Currency, dnd5e): moves coins from your active character to an actor
  that you select. The form has one field for each coin type (pp, gp, ep, sp, cp). The bot leaves out
  an empty field.
- **Concentration status** (Concentration, dnd5e): shows the actor, the spell and the save DC.
- **Cast a spell**, **Use an item** and **Use a feature** (dnd5e): each runs when you select
  the spell, the item or the feature. That run has no target, no advantage, no disadvantage
  and no bonus. To set one of these, click **Options** on the answer, set the values and
  click **Run**. This second run uses the spell, the item or the feature a second time.

---

## `/encounter`: encounter tracker

The panel shows the roster with the round in the heading and a marker on the current turn.
A GM has the **Previous turn**, **Next turn**, **Refresh** and **End encounter** buttons, and a
**Combatant** select under the roster. Next turn after the last combatant starts the next round. A player has
**Refresh** and **Target…** only. When no encounter runs, the panel has **Target…**, and a GM
also has **Start encounter** and **Start and roll all**. An encounter picker, **Switch
encounter…**, shows when more than one encounter exists.

**End encounter** asks first: the panel shows "End this encounter?" with **End encounter** and
**Keep it**.

The **Combatant** select holds the combatants of this encounter, with their hit points. Select
one to open its card, which only you see. The card shows the hit points and the initiative, and
has these buttons:

- **Damage / Heal**: type the amount. A positive number heals, a negative number damages.
  A combatant with no actor does not have this button.
- **Set initiative**: type the initiative.
- **Reroll initiative**: rolls the initiative again.
- **Remove**: asks first, then removes the combatant from the encounter.

The card acts on the encounter of the panel. After a change, the card shows the panel again.

A Discord select holds 25 options. The **Combatant** select shows the first 25 combatants of
the roster, and the bot cannot open a later combatant. The **Target…** select shows the first
24 tokens when the scene has more than 25.

**Target…** is a select of the tokens of the active scene that you can see, for a player and a
GM. Your targets show as selected, and the line above it names them. Select one or more tokens
to target them as your Foundry user. Clear all selections to clear your targets. The targets of
other users do not change. When the scene holds more than 25 tokens, the last option **More
tokens…** opens a list with search. Choose one or more tokens, then click **Done**. The picks
replace your targets.

The **More actions…** select has one group, **Tokens**, with three actions for a GM:

- **Add to the encounter**: select one or more tokens of the active scene. The bot adds them
  to the encounter, and it can roll their initiative.
- **Kill a creature**: asks first.
- **Spawn tokens from an actor**.

---

## `/party`: the roster

The panel is the roster. It shows the character of every Foundry user of the world, online or
offline, with the name of the player, the hit point meter and the condition icons of that
character. A **Refresh** button reads the world again.

The list starts at the Foundry user list and the character that each user has. If a user has
no character, the list uses the character of the Discord link. A user who runs the world is
not a party member, thus a Gamemaster and the creature that the GM controls stay out of it.

The actions of the hub are all for a GM. **Grant currency** is a button. The **More
actions…** select has the groups **Items**, **Prompts** and **Roll requests**:

- **Ask for a roll** (Roll requests): select one or more actors, then choose a formula from
  the list of the game system or type a formula. A label, the visibility of the results and
  the answer window are optional.
  The answer has a **Status** button. Status shows one line for each actor, with the total
  when the actor rolled.
- **Ask the players** (Prompts): select one or more Foundry users, type the question, and
  type up to 3 options. With no options, the players answer with free text. The visibility
  and the answer window are optional. The answer has a **Show answers** button. It shows one
  line for each user, with the answer and the user that gave it.
- **Show an image to the players** (Prompts): type a Foundry path or a URL, or attach an
  image file. The bot uploads the file to the world. A caption and **Show it on the GM
  screen too** are optional.
- **Move an item between actors** (Items).
- **Grant currency** (Rewards, dnd5e): type the coins, then select one or more actors. The
  report shows one line for each actor and one line for each change that failed.

The answer window of a roll request or a prompt is 5 minutes, 1 hour or no limit. The
default is 5 minutes. After the window, the request closes.

A GM in a dnd5e world also gets a member select under the roster. `/do member` and
`/party action:member` send the same select as a private message. A pick opens a private card
for that character, with the hit points, the experience and the conditions and effects:

- **Damage / Heal**: type one number. A positive number heals, a negative number damages.
- **Award experience**: type one number. A negative number takes experience away.
- **Apply a condition**: select a condition of the world.
- **Remove a condition or an effect**: select one of the effects of the character.

Each change runs as the Foundry user of the GM. Then the roster shows in place of the card.

---

## `/world`

The panel has two rows of controls. Everyone gets **View the scene**, **Rename** and **Set
image**. A GM also gets **Scene from map**, **Set ownership** and **Pause / Resume**. The quick
buttons follow: **Search the world**, **Current world time**, **World information**, and for a
GM **Switch the active scene**, **Run a macro** and **Play a playlist**.

The **More actions…** select shows the groups of the capability registry: **Canvas,
Compendiums, Effects, Files, Folders, Journals, Macros, Playlists, Scenes, Search, Time** and
**World**. A group opens its action list, and an action opens a form.

The roll tables are in `/roll`, with the draw.

Every list has pages. The panel shows the page number and the total, and a **Search** button
filters the whole list on the bot. Thus, a world with 113 scenes reaches scene 113.

Actions of the hub:

- **View the scene**: select a scene, or leave the select empty for the active
  scene. The select holds 25 scenes. In a world with more scenes, the form also has a field
  for the scene name. The bot sends the map in the view of your Foundry user, and only you
  see it.
- **World information** (World): the name, the game system, the Foundry version, the active
  scene and the number of users online.
- **Pause / Resume** (GM): pauses the game, or resumes it when it is paused.
- **Current world time** (Time): the calendar date when a calendar module is active, else the
  days and hours since the start.
- **Measure a distance** (Canvas): a distance on the canvas, in the units of the scene grid.
- **Upload a file** (Files, GM): attach a file in the form. The bot uploads it to
  `<BOT_UPLOAD_FOLDER>/<world id>/` in the Foundry data folder.
- **Scene from map** (GM): attach a map image, and type the scene name and the grid
  size. The bot reads the width and the height from the image, uploads it, and makes the
  scene. If the upload fails, the bot makes no scene.
- **Rename** and **Set image**: select the document type and the document,
  then type the new name, or give an image URL or attach a file. The types are Actor, Item,
  Journal entry, Scene, Roll table and Playlist. A journal entry and a playlist have
  no image. A player can edit only a document that the Foundry user of the player owns.
- **Set ownership** (GM): sets the level of one Foundry user on a document:
  none, limited, observer or owner.

An upload runs as your Foundry user. A player needs the Foundry **Upload Files** permission.
By default, Foundry gives it only to role 3 and role 4. If you do not have it, ask the GM for
the permission, or give an image URL. The README gives the file types and the size limit.

---

## `/chat`

**Send / Whisper / History** for everyone, and also **Announce / Export / Clear** for a GM.
Modals take the free text, and Whisper selects its target from a select of the Foundry users.
The select holds 25 users. In a world with more users, the form also has a field for the
Foundry username.
Clear deletes the whole chat log, thus it asks for a confirmation first.

**Export**: in File format, choose JSON or Plain text. A start and an
end (a date or epoch milliseconds) are optional. The bot sends the file to you only, as `chat-export-<world>-<date>.json`
or `.txt`. When the file is larger than the upload limit of the server, the bot sends it
with gzip compression. When it is still too large, the bot asks for a shorter date range.

A player never sees the GM buttons, and the bot refuses each one again when the click arrives.

---

## `/settings`: server admin and GM (ephemeral)

The panel is the status of the server. A server admin reads:

- The relay URL and the world, and the answer time of the relay.
- The channel for each of Rolls, Foundry chat, Encounter tracker, Scene changes and Character
  sheets, or "Not set".
- Streaming, Whisper sync and the HP alert.
- The number of Discord members with a link in the world.
- The relay version that the bot is built for.

The buttons below the status are **Connect to relay, Choose world, Set channels, Streaming,
Whisper sync** and **HP alert**. Streaming and Whisper sync show their state on the button,
as in "Streaming: on", and a click changes it. A change of channel or world does not change
Streaming. You choose channels from the native Discord entity-select menus.

Each channel select takes one channel. You cannot clear a channel after you set it. You can
only select a different channel.

**Whisper sync** sends each Foundry whisper to its recipient as a Discord direct message, if
the recipient has a link. It needs Streaming: while Streaming is off, the button changes its
state, and the bot sends no whisper. The member must also permit direct messages from the
members of the server.

To stop the posts of the Foundry events, turn Streaming off. The relay from the Discord chat
channel to Foundry chat does not depend on Streaming. It runs while the server has a chat
channel.

While Streaming is on, the bot posts a line for each change of the hit points, each new or
removed condition and each failed death save of the character of a linked player. The line
goes to the encounter channel, or to the roll channel if the server has no encounter
channel. Each line but the removed condition pings the player.

**HP alert** sets a percent. At or below it, the hit point line ends with "*(low HP)*".
With the HP alert off, the bot posts the same lines without those words. "What the bot
posts" in the README gives the list.

On a server with no relay, the panel shows only **Connect to relay**.

Every button but Manage players is a bot setting for a server admin. **Manage players**
needs a Foundry GM. A Foundry GM with no Manage Server permission sees only this button:

- **Link**: select a Discord member, then a Foundry user. The list holds only Foundry users
  with role 1 (Player) or role 2 (Trusted Player). Before the save, the bot reads the role
  again and refuses a user with role 0, 3 or 4. Thus, a link to a Foundry GM user always
  needs the code of `/link`.
- **Unlink**: removes the link of the selected member.

To change the hit points, the experience or the conditions of a player character, use the
member select of `/party`.

## `/roll`

`/roll formula:2d6+3` rolls the dice at once, because to type is faster than to click. `/roll`
with no formula opens the roll hub, with the table draws and the other roll actions. If you
give `formula` and `action` together, the bot uses the formula and not the action.

The quick buttons of the roll hub are **Roll dice** and **Roll on a table**. Its groups:

| Group | Actions |
|---|---|
| Dice | Roll dice, Show the last roll, Show the recent rolls |
| Tables | Roll on a table, List the rollable tables, Show a table, Show the entries of a table, and for a GM Create a rollable table, Reset a table, Delete a table |

The roll gives one card in Discord. When Streaming is on and the server has a roll channel,
the stream posts the card there, and you get a private copy. When Streaming is off, the bot
posts the card in the roll channel. With no roll channel, the card is the answer to your
command. The roll selects of `/sheet` and its Initiative and Death save buttons obey the same
rule.

A roll from a menu action gives the card to you only. This applies to the actions of the roll
hub, and to **Skill check**, **Cast a spell**, **Use an item** and **Use a feature** of
`/sheet`. The other players see such a roll in Discord only when Streaming is on and the
server has a roll channel: the stream then posts the public rolls of Foundry there.

## `/do action:<name>`: one command to any action

Type some letters. Discord lists the actions that match, each with the hub and the group that
holds it, for example `Skill check — /sheet · Checks`. The list holds only the actions that
you can run: nothing above your access level, nothing that the relay key has no scope for,
and nothing that your game system does not have.

The list holds two types of row. A relay action comes from the capability registry. A
control of the bot itself, such as **Set channels**, **Next turn** or **Send**, comes from the
hub that shows it, and its value holds the hub name, as in `settings:channels`. Each hub
command has the same `action:` option, and that option lists the actions of that hub only,
by label. A label that two actions of the hub share shows its group after it. Thus,
`/settings action:chan` opens Set channels.

The action that you choose opens with no hub screen and no group screen before it. An
action that you choose from the action list of a group opens the same way:

- An action that needs nothing runs at once.
- An action that a form can fill opens that form as the answer to the command.
- An action that needs an entity opens the picker for it, and your choice runs the action.
  A picker that takes more than one entry keeps your choices from each page until you
  click **Done**.
- An action that cannot be undone shows the values and a **Confirm and run** control first.

## `/help`

What the bot does and how to start. The text follows the setup state:

- A server with no relay: a server admin gets the Connect to relay step. Every other member
  gets the request to ask a server admin.
- A server with no Foundry world: the Choose world step.
- A user with no link: `/link` as the first step, then one line for each command.
- A linked user: one line for each command.

Only you see the answer.

