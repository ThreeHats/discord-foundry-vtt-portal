package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.format.EncounterEmbeds;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.format.RelayText;
import io.github.threehats.portal.interaction.BotButtonInteraction;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.BotModalInteraction;
import io.github.threehats.portal.interaction.BotSelectInteraction;
import io.github.threehats.portal.interaction.ComponentView;
import io.github.threehats.portal.interaction.SyntheticInteraction;
import io.github.threehats.portal.menu.LocalAction;
import io.github.threehats.portal.menu.LocalModals;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.Navigator;
import io.github.threehats.portal.menu.Picker;
import io.github.threehats.portal.menu.PickerItem;
import io.github.threehats.portal.menu.feed.RelayPickerFeeds;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryEncounterClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.container.Container;
import net.dv8tion.jda.api.components.container.ContainerChildComponent;
import net.dv8tion.jda.api.components.selections.SelectMenu;
import net.dv8tion.jda.api.components.selections.SelectOption;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.components.separator.Separator;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import net.dv8tion.jda.api.modals.Modal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * The {@code /encounter} hub.
 *
 * <p>The panel shows the live encounter view: the roster of
 * {@link EncounterEmbeds}, the turn marker, the one click turn controls, the target select of
 * the user, and the picker for a world that runs more than one encounter. The view is the
 * landing block of the menu engine, so the group list of the registry sits under it in the
 * same message.
 * A player therefore reads the roster and reaches every encounter action of the overlay
 * without a second command.
 *
 * <p>The class owns these component ids:
 * <ul>
 *   <li>{@code encounter:pick}: the encounter picker</li>
 *   <li>{@code encounter:next|back:{id}}: the turn controls</li>
 *   <li>{@code encounter:start|startroll:-}: start an encounter</li>
 *   <li>{@code encounter:refresh:{id}}: draw again</li>
 *   <li>{@code encounter:end:{id}}: ask to end the encounter, and {@code encounter:end:{id}:yes}
 *       to end it</li>
 *   <li>{@code encounter:cb:{id}}: the combatant select. A pick opens the private card of that
 *       combatant</li>
 *   <li>{@code encounter:cb:dmg|init|reroll|rm|card:{id}:{combatant id}}: the buttons of the card.
 *       Remove asks first, and {@code encounter:cb:rm:{id}:{combatant id}:yes} removes</li>
 *   <li>{@code encounter:form:dmg|init:{id}:{combatant id}}: the forms of the card</li>
 *   <li>{@code encounter:targets:{id}}: the target select. Its option {@value #MORE_TOKENS}
 *       opens the paged picker of {@value #PUT_TARGETS}</li>
 * </ul>
 *
 * <p>Every control that changes the world runs the relay call and then asks
 * {@link HubNavigation#refresh} to draw the panel again. The roster therefore always shows
 * the answer of the call, and this class builds the view in one place only.
 *
 * <p>{@link #ACTIONS} declares the same controls for the search. {@code /do} and
 * {@code /encounter action:} therefore reach Next turn and Start encounter, which a button id
 * alone could never offer. A command carries no encounter id, so it acts on the encounter
 * that the user last worked on. The relay picks the active one when there is none, or when it
 * refuses a turn of that encounter.
 */
@ApplicationScoped
public class EncounterCommands implements HubNavigation.HubLanding, HubNavigation.HubLocal {

    /** How many users keep a chosen encounter. The map drops the oldest entry above this. */
    private static final int MAX_FOCUS = 500;

    /** The first part of every component id and every local action id of this hub. */
    private static final String PREFIX = "encounter:";

    /** The last part of the button id that ends the encounter after the confirmation. */
    private static final String CONFIRMED = "yes";

    /** The combatant select. The id carries the encounter id, and the value of an option is a combatant id. */
    public static final String COMBATANT = "encounter:cb:";

    /** The forms of the combatant card. The id carries the form, the encounter id and the combatant id. */
    public static final String FORM = "encounter:form:";

    /** The text for a combatant that left the encounter after the panel was drawn. */
    static final String GONE = "This combatant is not in the encounter now. Click Refresh on the panel.";

    /** The select that sets the targets of the user. The id carries the encounter id. */
    public static final String TARGETS = "encounter:targets:";

    /** The value of the last option of the target select, which opens the paged picker. */
    static final String MORE_TOKENS = "more";

    /** The hidden overlay entry that the paged token picker runs. */
    static final String PUT_TARGETS = "put_targets";

    /** The line that replaces the target select when the feed holds no token. */
    static final String NO_TOKENS = "No token of this scene is visible to you.";

    /** The line that replaces the target select when the relay does not give the targets. */
    static final String NO_TARGET_READ = "The bot could not read your targets. Click Refresh to try again.";

    /**
     * The controls of the panel.
     *
     * <p>The id of a control is the id of its button without the encounter id. A button
     * carries {@code encounter:next:{id}}, and the action is {@code encounter:next}.
     *
     * <p>Only Refresh and the targets are open to a player, which is the rule that the panel
     * draws: a player reads the roster and targets tokens, and the GM drives the encounter.
     */
    public static final List<LocalAction> ACTIONS = List.of(
        control("start", "Start encounter", AccessLevel.GM,
            "Starts an encounter with the tokens of the players."),
        control("startroll", "Start and roll all", AccessLevel.GM,
            "Starts an encounter and rolls the initiative of every combatant."),
        control("back", "Previous turn", AccessLevel.GM,
            "Moves the encounter back one turn."),
        control("next", "Next turn", AccessLevel.GM,
            "Moves the encounter on one turn. After the last combatant, the next round starts."),
        control("refresh", "Refresh", AccessLevel.PLAYER,
            "Reads the encounter again and draws the roster."),
        control("end", "End encounter", AccessLevel.GM,
            "Ends the encounter in the world, after one confirmation."),
        control("combatant", "Combatant", AccessLevel.GM,
            "Opens one combatant of this encounter: Damage / Heal, Set initiative, Reroll initiative, Remove."),
        control("targets", "Target tokens", AccessLevel.PLAYER,
            "Targets tokens of the active scene as your Foundry user, or clears your targets."));

    private static LocalAction control(String action, String label, AccessLevel access, String summary) {
        return new LocalAction(PREFIX + action, MenuHub.ENCOUNTER, "Encounter", label, access, summary);
    }

    @Inject GuildContextService guildCtx;
    @Inject FoundryEncounterClient encounterClient;
    @Inject LinkLookup links;
    @Inject HubNavigation hubs;
    @Inject FoundryCoreClient coreClient;
    @Inject RelayPickerFeeds feeds;

    /**
     * The encounter that a user chose in the picker, keyed by guild and Discord user.
     *
     * <p>The panel draws itself again after every click, thus the choice must outlive the
     * message. The map holds the newest {@value #MAX_FOCUS} entries and drops the rest,
     * because a Discord server has no bound on the number of users.
     */
    private final Map<String, String> focus = Collections.synchronizedMap(
        new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                return size() > MAX_FOCUS;
            }
        });

    /**
     * The users who clicked End encounter and must confirm it, keyed by guild and Discord user.
     *
     * <p>The next draw of the panel reads and removes the entry, thus it holds an entry only
     * for the time of one redraw.
     */
    private final Set<String> confirmEnd = ConcurrentHashMap.newKeySet();

    /** A second start in this time after a start is a double click, and makes no encounter. */
    static final long START_GUARD_MILLIS = 5000;

    /**
     * The last start of a guild.
     *
     * @param at the time of the start
     * @param id the encounter that the start made, or null when the answer names none
     */
    private record Started(long at, String id) {}

    /** The last start of each guild. One start runs at a time in a guild. */
    private final Map<String, Started> lastStart = new ConcurrentHashMap<>();
    private final Map<String, Object> startLocks = new ConcurrentHashMap<>();

    /** Opens the encounter panel as a private message. */
    public void showPanel(BotInteraction event) {
        hubs.open(event, MenuHub.ENCOUNTER);
    }

    // --------------------------------------------------------------- landing

    @Override
    public MenuHub hub() {
        return MenuHub.ENCOUNTER;
    }

    /**
     * The live encounter view.
     *
     * <p>A world with no encounter gets the two start controls of the GM. A world with an encounter
     * gets the roster, the combatant select of the GM, the turn controls, and the picker when
     * a second encounter exists.
     * After a click on End encounter, the controls give their place to the confirmation.
     */
    @Override
    public Navigator.LandingSource.Lead block(GuildConfig guild, MenuContext ctx) {
        boolean confirm = confirmEnd.remove(focusKey(guild, ctx.discordUserId())) && ctx.gm();
        List<JsonNode> encounters = listEncounterNodes(guild, ctx.foundryUserId());
        if (ctx.foundryUserId() == null) {
            // Foundry gives the GM view to a call with no user. A reader with no link gets
            // only what every member of the server can see.
            encounters = encounters.stream().map(EncounterEmbeds::publicView).toList();
        }
        List<ContainerChildComponent> children = new ArrayList<>();
        if (encounters.isEmpty()) {
            children.add(TextDisplay.of("### Encounter"));
            children.add(TextDisplay.of(ctx.gm() ? "No active encounter. Start one below." : "No active encounter."));
            children.addAll(targetRows(guild, ctx, null));
            if (ctx.gm()) {
                children.add(ActionRow.of(
                    Button.success("encounter:start:-", "Start encounter"),
                    Button.secondary("encounter:startroll:-", "Start and roll all")));
            }
            return new Navigator.LandingSource.Lead(children, EmbedFactory.COLOR_NORMAL);
        }

        JsonNode encounter = chosen(guild, ctx.discordUserId(), encounters);
        String encId = encounterId(encounter);
        boolean active = isCurrent(encounter);
        int round = encounter.path("round").asInt(0);

        children.add(TextDisplay.of("### Encounter"
            + (active ? " — Round " + round : " (Inactive)")));
        children.add(TextDisplay.of(roster(encounter)));
        children.add(Separator.createDivider(Separator.Spacing.SMALL));
        if (confirm) {
            children.addAll(endConfirm(encId));
        } else {
            StringSelectMenu combatants = ctx.gm() && encId != null ? combatantSelect(encId, encounter) : null;
            if (combatants != null) children.add(ActionRow.of(combatants));
            children.addAll(targetRows(guild, ctx, encId));
            children.addAll(controlRows(encId, encounters, ctx.gm()));
        }
        return new Navigator.LandingSource.Lead(children, EmbedFactory.COLOR_WARN);
    }

    // -------------------------------------------------------------- controls

    /** Answers a turn, start, refresh or end control of the panel, or a button of a combatant card. */
    public void handleEncounterButton(String componentId, BotButtonInteraction event) {
        if (componentId.startsWith(COMBATANT)) {
            handleCardButton(componentId.substring(COMBATANT.length()), event);
            return;
        }
        String[] parts = componentId.split(":", 4);
        String action = parts.length > 1 ? parts[1] : "";
        String encId = parts.length > 2 ? nullIfDash(parts[2]) : null;
        boolean confirmed = parts.length > 3 && CONFIRMED.equals(parts[3]);
        BotInteraction as = SyntheticInteraction.from(event)
            .acknowledgeWith(event::deferEdit).build();
        run(as, action, encId, confirmed);
    }

    // ----------------------------------------------------------- declaration

    @Override
    public List<LocalAction> localActions() {
        return ACTIONS;
    }

    /**
     * Runs one control from the {@code action} option of a command.
     *
     * <p>A command names no encounter. The run therefore falls back to the encounter that the
     * user last worked on, and to the active encounter of the world when there is none.
     */
    @Override
    public boolean runLocal(BotInteraction event, String actionId) {
        if (actionId == null || !actionId.startsWith(PREFIX)) return false;
        boolean known = false;
        for (LocalAction action : ACTIONS) {
            if (action.id().equals(actionId)) known = true;
        }
        if (!known) return false;
        String action = actionId.substring(PREFIX.length());
        if ("combatant".equals(action)) {
            askCombatant(event);
            return true;
        }
        if ("targets".equals(action)) {
            showPanel(event);
            return true;
        }
        run(event, action, null, false);
        return true;
    }

    /**
     * The one body behind every encounter control.
     *
     * <p>A click and a command both arrive here. The interaction acknowledges itself, thus a
     * click edits the panel and a command fills its own private answer.
     *
     * <p>End encounter runs in two steps. The first draws the panel with the confirmation and
     * sends no relay call. The second, {@code encounter:end:{id}:yes}, ends the encounter.
     *
     * @param encId     the encounter to act on, or null to use the remembered or the active one
     * @param confirmed true when the user confirmed End encounter
     */
    private void run(BotInteraction as, String action, String encId, boolean confirmed) {
        Optional<GuildConfig> guildOpt = guildCtx.resolve(as);
        if (guildOpt.isEmpty()) return;
        GuildConfig guild = guildOpt.get();

        // Anyone can open /encounter and refresh. Only the GM can control the encounter.
        if (!"refresh".equals(action) && !guildCtx.requireFoundryGm(as)) return;
        as.deferReply(true).queue();

        String discordUserId = as.getMember() == null ? null : as.getMember().getId();
        boolean fromMemory = encId == null;
        if (fromMemory) encId = remembered(guild, discordUserId);
        if ("end".equals(action) && !confirmed) {
            if (discordUserId != null) {
                remember(guild, discordUserId, encId);
                confirmEnd.add(focusKey(guild, discordUserId));
            }
            hubs.refresh(as, MenuHub.ENCOUNTER);
            return;
        }
        String foundryUserId = links.find(guild, discordUserId).orElse(null);

        try {
            JsonNode response;
            try {
                response = call(guild, action, encId, foundryUserId);
            } catch (RelayException e) {
                // The remembered encounter can end in Foundry. Foundry picks the active one for a call with no id.
                if (!staleFocus(fromMemory, encId, action, e)) throw e;
                remember(guild, discordUserId, null);
                encId = null;
                response = call(guild, action, null, foundryUserId);
            }
            if ("end".equals(action)) {
                remember(guild, discordUserId, null);
                // A start after the End of the started encounter is a new encounter, not the second
                // click of a double click. The End of a different encounter leaves the guard.
                Started started = lastStart.get(guild.guildId);
                if (started != null && (started.id() == null || encId == null || started.id().equals(encId))) {
                    lastStart.remove(guild.guildId);
                }
            } else {
                // A turn answer carries only {id, round, turn}. Keep that id, so the
                // panel draws the encounter that the click moved, not the first of the list.
                String moved = response == null ? encId : encounterId(response.path("encounter"));
                remember(guild, discordUserId, moved == null ? encId : moved);
            }
        } catch (Exception e) {
            reportAndRedraw(as, e);
            return;
        }
        hubs.refresh(as, MenuHub.ENCOUNTER);
    }

    /** Sends the relay call of one control. The answer is null for a control with no answer to keep. */
    private JsonNode call(GuildConfig guild, String action, String encId, String foundryUserId) {
        return switch (action) {
            case "start"     -> startOnce(guild, false, foundryUserId);
            case "startroll" -> startOnce(guild, true, foundryUserId);
            case "next"      -> encounterClient.nextTurn(guild, encId, foundryUserId);
            case "back"      -> encounterClient.lastTurn(guild, encId, foundryUserId);
            case "end"       -> { encounterClient.endEncounter(guild, encId, foundryUserId); yield null; }
            default          -> null;
        };
    }

    /**
     * True when Foundry said that the encounter id from {@link #focus} is not in the world.
     *
     * <p>The module looks for the encounter before it moves the turn, and the relay sends its
     * refusal as status 400 with the text "Encounter with ID {id} not found". Only that answer
     * proves that the first call moved no turn. A timeout of the relay, a rate limit, a
     * transport error and an answer that the bot cannot read get no second call, because the
     * first call possibly moved the turn.
     */
    private static boolean staleFocus(boolean fromMemory, String encId, String action, RelayException e) {
        return fromMemory && encId != null
            && ("next".equals(action) || "back".equals(action))
            && e.getHttpStatus() == 400 && e.isRelayText()
            && ("Encounter with ID " + encId + " not found").equals(e.getMessage());
    }

    /**
     * Starts an encounter, unless the guild started one in the last {@link #START_GUARD_MILLIS}.
     * Two fast clicks on Start send two calls at the same time, and Foundry would make two
     * encounters. The second call then draws the encounter of the first.
     *
     * @return the start answer, or null when the call made no encounter
     */
    private JsonNode startOnce(GuildConfig guild, boolean rollAll, String foundryUserId) {
        Object lock = startLocks.computeIfAbsent(guild.guildId, k -> new Object());
        synchronized (lock) {
            Started last = lastStart.get(guild.guildId);
            long now = System.currentTimeMillis();
            if (last != null && now - last.at() < START_GUARD_MILLIS) return null;
            JsonNode response = encounterClient.startEncounter(guild, rollAll, true, foundryUserId);
            String made = response == null ? null : encounterId(response.path("encounter"));
            lastStart.put(guild.guildId, new Started(System.currentTimeMillis(), made));
            return response;
        }
    }

    /** Answers the encounter picker of a world that runs more than one encounter. */
    public void handleEncounterSelect(BotSelectInteraction event) {
        BotInteraction as = SyntheticInteraction.from(event)
            .acknowledgeWith(event::deferEdit).build();
        Optional<GuildConfig> guildOpt = guildCtx.resolve(as);
        if (guildOpt.isEmpty()) return;
        GuildConfig guild = guildOpt.get();
        as.deferReply(true).queue();

        String encId = event.getValues().isEmpty() ? null : event.getValues().get(0);
        String discordUserId = event.getMember() == null ? null : event.getMember().getId();
        remember(guild, discordUserId, encId);
        hubs.refresh(as, MenuHub.ENCOUNTER);
    }

    // --------------------------------------------------------------- targets

    /**
     * Answers the target select.
     *
     * <p>The picks replace the targets of the Foundry user of the clicker. An empty pick
     * clears them. Each call carries the {@code userId} of that user, thus the targets of
     * another user stay as they are. The option {@value #MORE_TOKENS} opens the paged picker
     * of {@value #PUT_TARGETS} instead.
     */
    public void handleTargetSelect(BotSelectInteraction event) {
        BotInteraction as = SyntheticInteraction.from(event)
            .acknowledgeWith(event::deferEdit).build();
        List<String> picks = event.getValues();
        if (picks.contains(MORE_TOKENS)) {
            hubs.openPick(as, PUT_TARGETS, "uuids");
            return;
        }
        Optional<GuildConfig> guildOpt = guildCtx.resolve(as);
        if (guildOpt.isEmpty()) return;
        GuildConfig guild = guildOpt.get();
        as.deferReply(true).queue();
        Optional<String> foundryUserId = links.require(guild, as);
        if (foundryUserId.isEmpty()) return;

        String encId = nullIfDash(event.getComponentId().substring(TARGETS.length()));
        try {
            if (picks.isEmpty()) {
                coreClient.clearTargets(guild, foundryUserId.get());
            } else {
                coreClient.putTargets(guild, picks, foundryUserId.get());
            }
        } catch (RuntimeException e) {
            reportAndRedraw(as, e);
            return;
        }
        if (encId != null) remember(guild, GuildContextService.discordUserId(as), encId);
        hubs.refresh(as, MenuHub.ENCOUNTER);
    }

    /**
     * The target line and the target select of the user.
     *
     * <p>A user with no Foundry user has no targets, thus the panel draws nothing for that
     * user.
     */
    private List<ContainerChildComponent> targetRows(GuildConfig guild, MenuContext ctx, String encId) {
        if (ctx.foundryUserId() == null) return List.of();
        List<PickerItem> tokens = feeds.items(RelayPickerFeeds.SCENE_TOKENS, ctx);
        if (tokens.isEmpty()) return List.of(TextDisplay.of(NO_TOKENS));
        Set<String> targeted = new HashSet<>();
        try {
            for (JsonNode target : coreClient.getTargets(guild, ctx.foundryUserId())) {
                String uuid = target.path("tokenUuid").asText("");
                if (!uuid.isBlank()) targeted.add(uuid);
            }
        } catch (RuntimeException e) {
            // A select with no default would clear the targets on the next pick.
            return List.of(TextDisplay.of(NO_TARGET_READ));
        }
        return targetSection(tokens, targeted, encId);
    }

    /**
     * The target line and a select of the tokens, with the targeted tokens selected.
     *
     * <p>The targeted tokens come first, thus a pick in the select never drops a target that
     * the first rows would not show. A select holds 25 options. A longer list shows 24 tokens
     * and a last option that opens the paged picker.
     *
     * @param tokens   the visible tokens of the active scene, never empty
     * @param targeted the token uuids that the user targets now
     * @param encId    the encounter of the panel, or null
     */
    static List<ContainerChildComponent> targetSection(List<PickerItem> tokens, Set<String> targeted,
                                                       String encId) {
        Map<String, String> labels = numberedLabels(tokens);
        List<PickerItem> ordered = new ArrayList<>(tokens.size());
        tokens.stream().filter(t -> targeted.contains(t.id())).forEach(ordered::add);
        tokens.stream().filter(t -> !targeted.contains(t.id())).forEach(ordered::add);

        List<String> names = new ArrayList<>();
        ordered.stream().filter(t -> targeted.contains(t.id())).forEach(t -> names.add(labels.get(t.id())));
        String line = "Targets: " + (names.isEmpty() ? "none" : String.join(", ", names));

        int max = SelectMenu.OPTIONS_MAX_AMOUNT;
        boolean more = ordered.size() > max;
        List<SelectOption> options = new ArrayList<>(max);
        for (PickerItem token : more ? ordered.subList(0, max - 1) : ordered) {
            SelectOption option = SelectOption.of(Picker.trim(labels.get(token.id())), token.id())
                .withDefault(targeted.contains(token.id()));
            options.add(token.detail() == null ? option : option.withDescription(Picker.trim(token.detail())));
        }
        if (more) {
            options.add(SelectOption.of("More tokens…", MORE_TOKENS)
                .withDescription((ordered.size() - (max - 1)) + " more. Opens a list with search."));
        }
        return List.of(TextDisplay.of(line), ActionRow.of(
            StringSelectMenu.create(TARGETS + (encId == null ? "-" : encId))
                .setPlaceholder("Target…").addOptions(options)
                .setMinValues(0).setMaxValues(options.size()).build()));
    }

    /**
     * The label of each token, keyed by uuid. A name that the scene holds more than once
     * gets its position from the second token on: Goblin, Goblin (2).
     */
    private static Map<String, String> numberedLabels(List<PickerItem> tokens) {
        Map<String, Integer> seen = new HashMap<>();
        Map<String, String> out = new HashMap<>();
        for (PickerItem token : tokens) {
            int n = seen.merge(token.label(), 1, Integer::sum);
            out.put(token.id(), n == 1 ? token.label() : token.label() + " (" + n + ")");
        }
        return out;
    }

    // ------------------------------------------------------------ combatants

    /**
     * The select of the combatants of an encounter, or null when no combatant has an id.
     *
     * <p>The list holds the combatants of this encounter alone, in the order of the roster.
     * A select holds 25 options, thus a larger encounter shows its first 25 combatants.
     */
    static StringSelectMenu combatantSelect(String encId, JsonNode encounter) {
        List<SelectOption> options = new ArrayList<>();
        for (JsonNode combatant : encounter.path("combatants")) {
            String id = combatant.path("id").asText("");
            if (id.isBlank()) continue;
            if (options.size() == SelectMenu.OPTIONS_MAX_AMOUNT) break;
            SelectOption option = SelectOption.of(Picker.trim(combatant.path("name").asText("Combatant")), id);
            String hp = hitPoints(combatant.path("hp"));
            options.add(hp == null ? option : option.withDescription(hp));
        }
        if (options.isEmpty()) return null;
        return StringSelectMenu.create(COMBATANT + encId)
            .setPlaceholder("Combatant: Damage / Heal, initiative, remove…").addOptions(options).build();
    }

    /**
     * Sends the combatant select of the remembered or the active encounter as a private
     * message, for the {@code action} option of a command.
     */
    private void askCombatant(BotInteraction event) {
        Optional<GuildConfig> guildOpt = guildCtx.resolve(event);
        if (guildOpt.isEmpty()) return;
        GuildConfig guild = guildOpt.get();
        if (!guildCtx.requireFoundryGm(event)) return;
        event.deferReply(true).queue();

        StringSelectMenu select;
        try {
            String foundryUserId = links.findCaller(guild, event).orElse(null);
            JsonNode encounter = chosen(guild, GuildContextService.discordUserId(event),
                listEncounterNodes(guild, foundryUserId));
            String id = encounterId(encounter);
            select = id == null ? null : combatantSelect(id, encounter);
        } catch (RuntimeException e) {
            reportAndRedraw(event, e);
            return;
        }
        if (select == null) {
            event.getHook().sendEphemeral(EmbedFactory.error("No combatants",
                "No encounter with a combatant is in the world."));
            return;
        }
        event.getHook().sendComponents(ComponentView.of(Container.of(List.of(
            TextDisplay.of("### Combatant\nChoose a combatant."), ActionRow.of(select)))
            .withAccentColor(EmbedFactory.COLOR_WARN))).setEphemeral(true).queue();
    }

    /** Opens the private card of the chosen combatant. */
    public void handleCombatantSelect(BotSelectInteraction event) {
        BotInteraction as = SyntheticInteraction.from(event)
            .acknowledgeWith(event::deferEdit).build();
        Optional<GuildConfig> guildOpt = guildCtx.resolve(as);
        if (guildOpt.isEmpty()) return;
        GuildConfig guild = guildOpt.get();
        if (!guildCtx.requireFoundryGm(as)) return;
        as.deferReply(true).queue();
        if (event.getValues().isEmpty()) return;

        String encId = event.getComponentId().substring(COMBATANT.length());
        try {
            String foundryUserId = links.findCaller(guild, as).orElse(null);
            JsonNode combatant = combatant(guild, encId, event.getValues().get(0), foundryUserId);
            if (combatant == null) {
                as.getHook().sendEphemeral(EmbedFactory.error("Combatant gone", GONE));
                return;
            }
            as.getHook().sendComponents(card(encId, combatant, actorHitPoints(guild, combatant, foundryUserId)))
                .setEphemeral(true).queue();
        } catch (RuntimeException e) {
            as.getHook().sendEphemeral(EmbedFactory.error("Encounter not reachable",
                RelayText.reasonOr(e, "The bot could not reach the encounter.")));
        }
    }

    /**
     * The card of one combatant: the name, the hit points, the initiative and the four buttons.
     *
     * <p>Damage / Heal needs an actor, thus a combatant with no actor does not get it.
     *
     * @param hitPoints the hit points as text, or null when the bot cannot read them
     */
    static ComponentView card(String encId, JsonNode combatant, String hitPoints) {
        String ref = encId + ":" + combatant.path("id").asText();
        StringBuilder text = new StringBuilder("### ").append(combatant.path("name").asText("Combatant"));
        if (hitPoints != null) text.append("\n").append(hitPoints);
        text.append("\nInitiative: ").append(initiative(combatant.path("initiative")));

        List<Button> buttons = new ArrayList<>();
        if (!combatant.path("actorUuid").asText("").isBlank()) {
            buttons.add(Button.primary(COMBATANT + "dmg:" + ref, HitPointChange.TITLE));
        }
        buttons.add(Button.secondary(COMBATANT + "init:" + ref, "Set initiative"));
        buttons.add(Button.secondary(COMBATANT + "reroll:" + ref, "Reroll initiative"));
        buttons.add(Button.danger(COMBATANT + "rm:" + ref, "Remove"));
        return ComponentView.of(Container.of(List.of(TextDisplay.of(text.toString()), ActionRow.of(buttons)))
            .withAccentColor(EmbedFactory.COLOR_WARN));
    }

    /** The question that replaces the card after a click on Remove. */
    static ComponentView removeConfirm(String encId, JsonNode combatant) {
        String ref = encId + ":" + combatant.path("id").asText();
        return ComponentView.of(Container.of(List.of(
            TextDisplay.of("Remove **" + combatant.path("name").asText("Combatant") + "** from the encounter?"),
            ActionRow.of(
                Button.danger(COMBATANT + "rm:" + ref + ":" + CONFIRMED, "Remove"),
                Button.secondary(COMBATANT + "card:" + ref, "Keep it"))))
            .withAccentColor(EmbedFactory.COLOR_WARN));
    }

    /**
     * Answers a button of a combatant card.
     *
     * <p>Damage / Heal and Set initiative open a form. Reroll initiative and the confirmed
     * Remove call the relay with the encounter of the card, and then the card gives its place
     * to the panel, which shows the answer. The first click on Remove sends no change to the
     * world: it draws the question.
     *
     * @param ref the id after {@value #COMBATANT}: the button, the encounter id, the combatant
     *            id, and {@value #CONFIRMED} on a confirmed Remove
     */
    private void handleCardButton(String ref, BotButtonInteraction event) {
        String[] parts = ref.split(":", 4);
        if (parts.length < 3) {
            event.deferEdit();
            return;
        }
        String button = parts[0];
        String encId = parts[1];
        String combatantId = parts[2];
        if ("dmg".equals(button)) {
            event.openModal(damageForm(encId, combatantId));
            return;
        }
        if ("init".equals(button)) {
            event.openModal(initiativeForm(encId, combatantId));
            return;
        }
        boolean confirmed = parts.length > 3 && CONFIRMED.equals(parts[3]);

        BotInteraction as = SyntheticInteraction.from(event)
            .acknowledgeWith(event::deferEdit).build();
        Optional<GuildConfig> guildOpt = guildCtx.resolve(as);
        if (guildOpt.isEmpty()) return;
        GuildConfig guild = guildOpt.get();
        if (!guildCtx.requireFoundryGm(as)) return;
        as.deferReply(true).queue();
        String discordUserId = GuildContextService.discordUserId(as);
        String foundryUserId = links.find(guild, discordUserId).orElse(null);

        try {
            JsonNode combatant = combatant(guild, encId, combatantId, foundryUserId);
            if (combatant == null) {
                as.getHook().sendEphemeral(EmbedFactory.error("Combatant gone", GONE));
                return;
            }
            if ("card".equals(button)) {
                as.getHook().editComponents(card(encId, combatant, actorHitPoints(guild, combatant, foundryUserId)))
                    .queue();
                return;
            }
            if ("rm".equals(button) && !confirmed) {
                as.getHook().editComponents(removeConfirm(encId, combatant)).queue();
                return;
            }
            if ("rm".equals(button)) {
                String refused = remove(guild, encId, combatant, foundryUserId);
                if (refused != null) {
                    as.getHook().sendEphemeral(EmbedFactory.error("Remove", refused));
                    return;
                }
            } else if ("reroll".equals(button)) {
                encounterClient.rerollInitiative(guild, encId, combatantId, foundryUserId);
            } else {
                return;
            }
        } catch (RuntimeException e) {
            as.getHook().sendEphemeral(EmbedFactory.error("Change refused",
                RelayText.reasonOr(e, "The world did not accept the change.")));
            return;
        }
        remember(guild, discordUserId, encId);
        hubs.refresh(as, MenuHub.ENCOUNTER);
    }

    /**
     * Removes one combatant from the encounter of the card.
     *
     * @return null when Foundry removed it, else the text that tells why not
     */
    private String remove(GuildConfig guild, String encId, JsonNode combatant, String foundryUserId) {
        String uuid = combatant.path("tokenUuid").asText("");
        if (uuid.isBlank()) uuid = combatant.path("actorUuid").asText("");
        String name = combatant.path("name").asText("Combatant");
        if (uuid.isBlank()) return "Foundry gives no token or actor for " + name + ".";
        JsonNode answer = encounterClient.removeCombatants(guild, encId, List.of(uuid), foundryUserId);
        JsonNode removed = answer.path("removed");
        if (!removed.isArray() || !removed.isEmpty()) return null;
        String reason = answer.path("failed").path(0).path("reason").asText("");
        return "Foundry did not remove " + name + "." + (reason.isBlank() ? "" : " " + reason);
    }

    static Modal damageForm(String encId, String combatantId) {
        return HitPointChange.form(FORM + "dmg:" + encId + ":" + combatantId);
    }

    static Modal initiativeForm(String encId, String combatantId) {
        return Modal.create(FORM + "init:" + encId + ":" + combatantId, "Set initiative")
            .addComponents(Modals.field("initiative", "Initiative", TextInputStyle.SHORT, true, 8)
                .withDescription("A number. Example: 15"))
            .build();
    }

    /** Applies a form of the combatant card, and then draws the panel in place of the card. */
    public void handleCardModal(BotModalInteraction event) {
        String[] parts = event.getModalId().substring(FORM.length()).split(":", 3);
        BotInteraction as = SyntheticInteraction.from(event).ephemeral().build();
        Optional<GuildConfig> guildOpt = guildCtx.resolve(as);
        LocalModals.acknowledge(event);
        if (parts.length < 3 || guildOpt.isEmpty()) return;
        GuildConfig guild = guildOpt.get();
        if (!guildCtx.requireFoundryGm(as)) return;
        String form = parts[0];
        String encId = parts[1];
        String combatantId = parts[2];
        String discordUserId = GuildContextService.discordUserId(as);
        String foundryUserId = links.find(guild, discordUserId).orElse(null);

        String title = "init".equals(form) ? "Set initiative" : HitPointChange.TITLE;
        try {
            if ("init".equals(form)) {
                Double initiative = number(event.getValue("initiative"));
                if (initiative == null) {
                    as.getHook().sendEphemeral(EmbedFactory.error(title, "The initiative needs a number."));
                    return;
                }
                encounterClient.setInitiative(guild, encId, combatantId, initiative, foundryUserId);
            } else if ("dmg".equals(form)) {
                Integer amount = HitPointChange.wholeNumber(event.getValue(HitPointChange.FIELD));
                if (amount == null) {
                    as.getHook().sendEphemeral(EmbedFactory.error(title, HitPointChange.NOT_WHOLE));
                    return;
                }
                JsonNode combatant = combatant(guild, encId, combatantId, foundryUserId);
                String actorUuid = combatant == null ? "" : combatant.path("actorUuid").asText("");
                if (actorUuid.isBlank()) {
                    as.getHook().sendEphemeral(EmbedFactory.error(title, GONE));
                    return;
                }
                HitPointChange.apply(coreClient, guild, actorUuid, amount, foundryUserId);
            } else {
                return;
            }
        } catch (RuntimeException e) {
            as.getHook().sendEphemeral(EmbedFactory.error(title,
                RelayText.reasonOr(e, "The world did not accept the change.")));
            return;
        }
        remember(guild, discordUserId, encId);
        hubs.refresh(as, MenuHub.ENCOUNTER);
    }

    /** A decimal number with an optional sign: 15, +15, -2 or 14.5. */
    private static final Pattern DECIMAL = Pattern.compile("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)");

    /**
     * The number in a form field, or null when the text is not a decimal number. The Java
     * number syntax also takes an exponent, a hex float and a type suffix, which Foundry does
     * not show as an initiative.
     */
    static Double number(String text) {
        if (text == null || !DECIMAL.matcher(text.strip()).matches()) return null;
        return Double.valueOf(text.strip());
    }

    /** One combatant of one encounter, or null when the encounter does not hold it now. */
    private JsonNode combatant(GuildConfig guild, String encId, String combatantId, String foundryUserId) {
        for (JsonNode encounter : listEncounterNodes(guild, foundryUserId)) {
            if (!encId.equals(encounterId(encounter))) continue;
            for (JsonNode combatant : encounter.path("combatants")) {
                if (combatantId.equals(combatant.path("id").asText())) return combatant;
            }
        }
        return null;
    }

    /**
     * The hit points of a combatant: from the encounter when it gives them, else from the
     * actor. Null when neither gives them, or when the read fails, because the card is of use
     * without them.
     */
    private String actorHitPoints(GuildConfig guild, JsonNode combatant, String foundryUserId) {
        String fromEncounter = hitPoints(combatant.path("hp"));
        if (fromEncounter != null) return fromEncounter;
        String actorUuid = combatant.path("actorUuid").asText("");
        if (actorUuid.isBlank()) return null;
        try {
            JsonNode actor = FoundryRelayClient.unwrap(coreClient.getEntity(guild, actorUuid, foundryUserId));
            return hitPoints(actor.path("system").path("attributes").path("hp"));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** "5/7 HP", or null when the node gives no maximum. */
    private static String hitPoints(JsonNode hp) {
        int max = hp.path("max").asInt(0);
        return max > 0 ? hp.path("value").asInt(0) + "/" + max + " HP" : null;
    }

    /** The initiative as Foundry shows it: 14, 14.5, or "not rolled". */
    static String initiative(JsonNode initiative) {
        if (!initiative.isNumber()) return "not rolled";
        double value = initiative.asDouble();
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    // ----------------------------------------------------------------- view

    /** The rows below the roster. The picker only appears with a second encounter. */
    private List<ActionRow> controlRows(String encId, List<JsonNode> encounters, boolean gm) {
        String ref = encId == null ? "-" : encId;
        List<ActionRow> rows = new ArrayList<>();
        if (encounters.size() > 1) {
            List<SelectOption> opts = new ArrayList<>();
            for (JsonNode e : encounters) {
                String id = encounterId(e);
                if (id == null) continue;
                // A select holds 25 options. A world that keeps its old encounters would
                // otherwise throw here and take the whole roster off the screen with it.
                if (opts.size() == SelectMenu.OPTIONS_MAX_AMOUNT) break;
                opts.add(SelectOption.of(pickerLabel(e), id).withDefault(id.equals(encId)));
            }
            if (!opts.isEmpty()) {
                rows.add(ActionRow.of(StringSelectMenu.create("encounter:pick")
                    .setPlaceholder("Switch encounter…").addOptions(opts).build()));
            }
        }
        // Only a GM drives the encounter. A player reads the roster and refreshes it.
        if (gm) {
            rows.add(ActionRow.of(
                Button.secondary("encounter:back:" + ref, "Previous turn"),
                Button.primary("encounter:next:" + ref, "Next turn")));
            rows.add(ActionRow.of(
                Button.secondary("encounter:refresh:" + ref, "Refresh"),
                Button.danger("encounter:end:" + ref, "End encounter")));
        } else {
            rows.add(ActionRow.of(Button.secondary("encounter:refresh:" + ref, "Refresh")));
        }
        return rows;
    }

    /** The question that replaces the controls after a click on End encounter. */
    private static List<ContainerChildComponent> endConfirm(String encId) {
        String ref = encId == null ? "-" : encId;
        return List.of(
            TextDisplay.of("End this encounter?"),
            ActionRow.of(
                Button.danger("encounter:end:" + ref + ":" + CONFIRMED, "End encounter"),
                Button.secondary("encounter:refresh:" + ref, "Keep it")));
    }

    /** The name of the encounter, or its round and size when Foundry gives no name. */
    private static String pickerLabel(JsonNode encounter) {
        String name = encounter.path("name").asText("").strip();
        if (!name.isEmpty() && !"null".equals(name)) return name;
        int size = encounter.path("combatants").size();
        return "Encounter · round " + encounter.path("round").asInt(0)
            + " · " + size + (size == 1 ? " combatant" : " combatants");
    }

    /**
     * The roster body.
     *
     * <p>{@link EncounterEmbeds#roster} builds the text, as it does for the encounter tracker
     * channel, thus the two views draw a row and the turn marker in the same way.
     */
    private static String roster(JsonNode encounter) {
        String text = EncounterEmbeds.roster(encounter, "Encounter").getDescriptionBuilder().toString();
        return text.isBlank() ? "No combatants." : text;
    }

    /**
     * Draws the panel again so the roster stays on screen, and then tells the user what failed.
     *
     * <p>The panel goes first. Discord puts the first follow-up of a command into the deferred
     * reply, and the panel replaces that reply.
     */
    private void reportAndRedraw(BotInteraction as, Exception e) {
        try {
            hubs.refresh(as, MenuHub.ENCOUNTER);
        } finally {
            as.getHook().sendEphemeral(EmbedFactory.error("Encounter not reachable",
                RelayText.reasonOr(e, "The bot could not reach the encounter.")));
        }
    }

    // ----------------------------------------------------------------- state

    /** Keeps the encounter that a user works on, or drops it when the value is null. */
    private void remember(GuildConfig guild, String discordUserId, String encounterId) {
        if (discordUserId == null) return;
        String key = focusKey(guild, discordUserId);
        if (encounterId == null) {
            focus.remove(key);
        } else {
            focus.put(key, encounterId);
        }
    }

    /** The encounter that a user last worked on, or null. The read costs no relay call. */
    private String remembered(GuildConfig guild, String discordUserId) {
        return discordUserId == null ? null : focus.get(focusKey(guild, discordUserId));
    }

    private static String focusKey(GuildConfig guild, String discordUserId) {
        return guild.guildId + ":" + discordUserId;
    }

    /** The encounter that the user chose, or the active one, or the first of the list. */
    private JsonNode chosen(GuildConfig guild, String discordUserId, List<JsonNode> encounters) {
        String wanted = remembered(guild, discordUserId);
        if (wanted != null) {
            for (JsonNode e : encounters) {
                if (wanted.equals(encounterId(e))) return e;
            }
        }
        return currentOrFirst(encounters);
    }

    /**
     * The encounters as the Foundry user sees them. The relay answers
     * {@code {"encounters": [...]}}. Each entry has id, round, turn, current and combatants.
     */
    private List<JsonNode> listEncounterNodes(GuildConfig guild, String foundryUserId) {
        List<JsonNode> out = new ArrayList<>();
        JsonNode list = FoundryRelayClient.unwrap(encounterClient.listEncounters(guild, foundryUserId));
        if (list.isArray()) list.forEach(out::add);
        return out;
    }

    /** Foundry marks the active combat with {@code current}. An encounter without the flag (a fresh start result) counts as active. */
    static boolean isCurrent(JsonNode encounter) {
        if (encounter.has("current")) return encounter.path("current").asBoolean(false);
        return encounter.path("active").asBoolean(true);
    }

    private static JsonNode currentOrFirst(List<JsonNode> encounters) {
        if (encounters.isEmpty()) return null;
        return encounters.stream().filter(EncounterCommands::isCurrent).findFirst().orElse(encounters.get(0));
    }

    private static String encounterId(JsonNode encounter) {
        if (encounter == null) return null;
        String id = encounter.path("id").asText(encounter.path("_id").asText(null));
        return (id == null || id.isBlank() || "null".equals(id)) ? null : id;
    }

    private static String nullIfDash(String s) {
        return (s == null || s.isEmpty() || "-".equals(s)) ? null : s;
    }
}
