package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.capability.CallerLink;
import io.github.threehats.portal.capability.CapabilityEntry;
import io.github.threehats.portal.capability.CapabilityException;
import io.github.threehats.portal.capability.CapabilityExecutor;
import io.github.threehats.portal.capability.CapabilityOverlay;
import io.github.threehats.portal.capability.CapabilityRegistry;
import io.github.threehats.portal.capability.CapabilityRequest;
import io.github.threehats.portal.capability.CapabilityResult;
import io.github.threehats.portal.capability.GrantedScopes;
import io.github.threehats.portal.capability.ParamPlan;
import io.github.threehats.portal.capability.ParamSource;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.BotButtonInteraction;
import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.interaction.BotHookAction;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.BotModalInteraction;
import io.github.threehats.portal.interaction.BotSelectInteraction;
import io.github.threehats.portal.interaction.BotOption;
import io.github.threehats.portal.interaction.SyntheticInteraction;
import io.github.threehats.portal.menu.CapabilitySearch;
import io.github.threehats.portal.menu.CapabilityView;
import io.github.threehats.portal.menu.LocalAction;
import io.github.threehats.portal.menu.MenuAction;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.MenuIds;
import io.github.threehats.portal.menu.MenuState;
import io.github.threehats.portal.menu.ParamField;
import io.github.threehats.portal.menu.PickerItem;
import io.github.threehats.portal.menu.MenuStateCache;
import io.github.threehats.portal.menu.Navigator;
import io.github.threehats.portal.menu.RegistryCatalog;
import io.github.threehats.portal.menu.feed.RelayPickerFeeds;
import io.github.threehats.portal.menu.feed.WorldSystems;
import io.github.threehats.portal.menu.render.RenderInput;
import io.github.threehats.portal.menu.render.RenderResult;
import io.github.threehats.portal.menu.render.Renderers;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.ActiveActorService;
import io.github.threehats.portal.service.ActorLookupService;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.capability.ParamOverlay;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.container.ContainerChildComponent;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.jboss.logging.Logger;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The one path from a hub panel to a relay call.
 *
 * <p>A hub command opens a landing screen with {@link #open}. Every control of that panel
 * carries a {@code menu:} component id, and the three handlers below answer those ids. The
 * {@link Navigator} decides what the next screen is, and this class only sends the answer
 * and runs the call.
 *
 * <p>The handlers read the hub out of the state token, so one set of handlers serves every
 * hub. A second hub therefore needs one line in its command class, and no new routing.
 *
 * <p>A hub keeps a panel of its own with {@link HubLanding}. The engine draws that block
 * inside the ONE landing container, above a separator and the way into the other actions.
 * The block carries the heading, so the landing screen never shows a second one. The engine
 * asks for the block on every draw of the landing screen, thus a live view such as the
 * encounter roster stays on the screen and a Back control from a deeper screen brings it back
 * with fresh data.
 *
 * <p>Two rules hold for every call. The bot never trusts the panel: the executor tests the
 * access level again, because a component id comes back from the client and a user can
 * replay one. The bot never shows relay text: a failure arrives as a
 * {@link CapabilityException} with a message written for a player.
 */
@ApplicationScoped
public class HubNavigation {

    private static final Logger log = Logger.getLogger(HubNavigation.class);

    @Inject GuildContextService guildCtx;
    @Inject GuildConfigRepository guilds;
    @Inject ActiveActorService activeActors;
    @Inject ActorLookupService actorLookup;
    @Inject CapabilityRegistry registry;
    @Inject CapabilityExecutor executor;
    @Inject MenuStateCache stateCache;
    @Inject RegistryCatalog catalog;
    @Inject WorldSystems worldSystems;
    @Inject Instance<HubLanding> landings;
    @Inject Instance<HubLocal> locals;
    @Inject FirstAnswerRead firstAnswer;

    /**
     * The live block that one hub draws at the top of its landing screen.
     *
     * <p>A hub with controls of its own supplies them here. The engine draws them first,
     * then a separator, then one select that reaches every other action of the hub. All of
     * it sits in ONE container with ONE heading.
     *
     * <p>The engine calls the method on every draw of the landing screen, thus the block
     * always holds live data. The components carry the component ids of the hub, not
     * {@code menu:} ids, and {@code SlashCommandRouter} sends them to the hub.
     *
     * <p>A failure inside the block does not stop the panel. The engine writes a short line
     * in place of the block and draws the actions as normal.
     */
    public interface HubLanding {

        /** The hub that this block belongs to. */
        MenuHub hub();

        /**
         * The children of the landing container, and the accent color of that container.
         *
         * <p>The block gives components, not a container. The landing screen is one
         * container, and the engine puts these children at the top of it. The block
         * therefore carries the heading of the panel.
         *
         * <p>Give {@link Navigator.LandingSource.Lead#none()} to draw no block. The engine
         * then writes the hub title as the heading.
         */
        Navigator.LandingSource.Lead block(GuildConfig guild, MenuContext ctx);
    }

    /**
     * The controls that one hub runs itself.
     *
     * <p>A hub draws buttons and select rows that no relay endpoint stands behind: Set
     * channels, Connect to relay, Next turn, Send. The capability registry cannot hold them,
     * because it comes from the OpenAPI document of the relay. The hub declares them here,
     * and it builds its own panel from the same declaration. One list therefore feeds the
     * panel, {@code /do} and the {@code action} option of the hub command.
     *
     * <p>Without this list a search reads the registry alone. A control that lives only as a
     * select option of its hub is then invisible to every search, which is the failure this
     * interface removes.
     *
     * <p>The engine filters the list with {@link LocalAction#visibleTo} before it offers a
     * row. That filter is not the boundary. {@link #runLocal} tests the access level again,
     * because an id comes back from the client and a user can replay one.
     */
    public interface HubLocal {

        /** The hub that these controls belong to. */
        MenuHub hub();

        /** Every control of the hub, in menu order. The list does not change at run time. */
        List<LocalAction> localActions();

        /**
         * Runs one control.
         *
         * <p>The interaction is the one that the user started. A click gives a
         * {@code SyntheticInteraction} that carries the {@code deferEdit} and the
         * {@code openModal} of the component, thus one body serves a click and a command
         * alike. See {@code SyntheticInteraction.Builder.acknowledgeWith}.
         *
         * <p>The method acknowledges the interaction itself, because only it knows whether
         * the control opens a modal or writes a message.
         *
         * @return true when this hub owns the id and answered, false when it does not know it
         */
        boolean runLocal(BotInteraction event, String actionId);
    }

    // ------------------------------------------------------------- action jump

    /**
     * The optional option that every hub command carries. It holds an autocomplete list of
     * the actions of that hub.
     */
    public static final String ACTION_OPTION = DoCommand.OPTION;

    /**
     * Opens the action that the {@code action} option names, with no hub screen in the way.
     *
     * <p>{@code /world action:switch} therefore lands on Switch scene, and a bare
     * {@code /world} still opens the panel. The hub scopes the list, and the list itself is
     * the one that the menu draws, so the option can never reach an action that the menu
     * hides from this user.
     *
     * @return true when the option held text and this method answered the interaction, false
     *         when the user typed no action and the caller opens the panel instead
     */
    public boolean jump(BotInteraction event, MenuHub hub) {
        BotOption option = event.getOption(ACTION_OPTION);
        String typed = option == null ? null : option.getAsString();
        if (typed == null || typed.isBlank()) {
            return false;
        }
        Optional<GuildConfig> found = guildCtx.resolve(event);
        if (found.isEmpty()) {
            return true;
        }
        GuildConfig guild = found.get();
        MenuContext ctx = context(event, guild);
        List<MenuAction> inHub = CapabilitySearch.inHub(actions(ctx), hub);
        MenuAction chosen = CapabilitySearch.best(inHub, typed);
        if (chosen == null) {
            event.deferReply(true).queue();
            MenuAction gmOnly = gmOnlyMatch(ctx, hub, typed);
            event.getHook().editOriginal(List.of(), gmOnly != null
                ? EmbedFactory.error("Not a GM", Texts.notGm(gmOnly.label()))
                : noMatch(inHub, hub, typed)).queue();
            return true;
        }
        run(event, guild, ctx, chosen);
        return true;
    }

    /**
     * The GM action that the text names, when a linked player typed it. The list of a player
     * hides the GM actions, so without this check the player reads "No action matches" for
     * an action that exists.
     *
     * @param hub the hub of the command, or null for every hub
     * @return the GM action, or null when the user is a GM or the text names no GM action
     */
    public MenuAction gmOnlyMatch(MenuContext ctx, MenuHub hub, String typed) {
        if (ctx.gm() || ctx.foundryUserId() == null || typed == null || typed.isBlank()) {
            return null;
        }
        MenuContext asGm = new MenuContext(ctx.guildId(), ctx.discordUserId(), ctx.foundryUserId(),
                true, ctx.system(), ctx.scopes(), ctx.serverAdmin());
        List<MenuAction> pool = actions(asGm);
        if (hub != null) pool = CapabilitySearch.inHub(pool, hub);
        MenuAction match = CapabilitySearch.best(pool, typed);
        boolean gmOnly = match != null
                && (match.access() == AccessLevel.GM || match.access() == AccessLevel.DESTRUCTIVE);
        return gmOnly ? match : null;
    }

    /**
     * Runs one chosen row, whichever kind it is.
     *
     * <p>A capability opens through the menu engine. A control of the bot runs through the
     * hub that declares it, exactly as a click on its button does.
     */
    public void run(BotInteraction event, GuildConfig guild, MenuContext ctx, MenuAction chosen) {
        if (!chosen.local()) {
            openCapability(event, guild, ctx, chosen.id());
            return;
        }
        if (runLocal(event, chosen.id())) {
            return;
        }
        // The row named a control that no hub owns any more. Say so, rather than open a
        // capability screen for an id that the registry does not hold.
        event.deferReply(true).queue();
        event.getHook().editOriginal(List.of(), EmbedFactory.error(chosen.label(),
                "The bot no longer offers that control. Open `" + chosen.hub().command()
                        + "` and use the panel.")).queue();
    }

    // ---------------------------------------------------------- local actions

    /**
     * Everything that this reader can ask for: the relay capabilities and the bot controls.
     *
     * <p>{@code /do} and every {@code action} option read this one list. The capabilities
     * come filtered from the registry, and {@link CapabilitySearch#merge} filters the
     * declared controls with the same rule.
     */
    public List<MenuAction> actions(MenuContext ctx) {
        return CapabilitySearch.merge(catalog.all(ctx), declared(), ctx);
    }

    /**
     * Hands one control to the hub that declares it.
     *
     * @return true when a hub owned the id and answered the interaction
     */
    public boolean runLocal(BotInteraction event, String actionId) {
        if (actionId == null) {
            return false;
        }
        for (HubLocal local : locals) {
            for (LocalAction action : local.localActions()) {
                if (action.id().equals(actionId)) {
                    return local.runLocal(event, actionId);
                }
            }
        }
        return false;
    }

    /** Every control that the hubs declare, unfiltered, in hub order. */
    private List<LocalAction> declared() {
        List<LocalAction> out = new ArrayList<>();
        for (HubLocal local : locals) {
            out.addAll(local.localActions());
        }
        return out;
    }

    /**
     * The autocomplete list of one hub, for what the user typed so far.
     *
     * <p>Discord closes the request after 3 seconds. The method therefore reads the registry,
     * one guild row and the stored world system id, and it sends no relay request. An empty
     * answer is correct and normal: a server with no relay has no action to offer yet.
     *
     * @param hub           the hub whose command carries the option
     * @param guildId       the Discord server, or null outside a server
     * @param discordUserId the user who types the text
     * @param serverAdmin   true when the user holds the Discord Manage Server permission
     * @param typed         the text so far, which can be empty
     */
    public List<CapabilitySearch.Suggestion> suggest(MenuHub hub, String guildId,
                                                     String discordUserId, boolean serverAdmin,
                                                     String typed) {
        if (hub == null || guildId == null) {
            return List.of();
        }
        Optional<GuildConfig> guild = guilds.findByGuildId(guildId);
        if (guild.isEmpty()) {
            return List.of();
        }
        MenuContext ctx = quickContext(guild.get(), discordUserId, serverAdmin);
        return CapabilitySearch.rank(CapabilitySearch.inHub(actions(ctx), hub), typed,
                CapabilitySearch.MAX_CHOICES, CapabilitySearch.Place.LABEL);
    }

    /** The longest typed text that a card repeats. An embed title holds 256 characters. */
    static final int MAX_ECHO = 80;

    /** The typed text as a card repeats it: with no backtick, and cut at {@value #MAX_ECHO} characters. */
    static String echo(String typed) {
        String text = typed == null ? "" : typed.strip().replace("`", "");
        return text.length() > MAX_ECHO ? text.substring(0, MAX_ECHO - 1) + "…" : text;
    }

    static MessageEmbed noMatch(List<MenuAction> inHub, MenuHub hub, String typed) {
        return noMatch("No action of " + hub.command() + " matches `" + echo(typed) + "`",
                "Open `" + hub.command() + "` with no action to see the whole panel, or "
                        + "choose a row of the list that Discord shows while you type.",
                CapabilitySearch.rank(inHub, typed, 5, CapabilitySearch.Place.LABEL));
    }

    /**
     * Names a few near matches, so a wrong word does not end the attempt.
     *
     * @param title the title of the answer
     * @param none  the text when nothing is near
     * @param near  the near matches, best first
     */
    static MessageEmbed noMatch(String title, String none, List<CapabilitySearch.Suggestion> near) {
        if (near.isEmpty()) {
            return EmbedFactory.error(title, none);
        }
        StringBuilder body = new StringBuilder("Choose a row of the list that Discord shows while "
                + "you type. These are close:\n");
        for (CapabilitySearch.Suggestion suggestion : near) {
            body.append("- ").append(suggestion.name()).append('\n');
        }
        return EmbedFactory.error(title, body.toString().stripTrailing());
    }

    // ------------------------------------------------------------------- open

    /** Opens one hub at its landing screen, as a private message. */
    public void open(BotInteraction event, MenuHub hub) {
        Optional<GuildConfig> guild = guildCtx.resolve(event);
        if (guild.isEmpty()) {
            return;
        }
        event.deferReply(true).queue();
        MenuContext ctx = context(event, guild.get());
        Navigator.Panel panel = navigator(guild.get()).open(hub, ctx);
        event.getHook().sendComponents(panel.view()).setEphemeral(true).queue();
    }

    /**
     * Opens one capability directly, with no hub screen and no group screen.
     *
     * <p>{@code /do} calls this. The shortest screen wins: a capability that needs nothing
     * runs at once, a capability that a form can fill opens that form as the direct answer
     * to the command, and only a picker or a confirmation draws a panel first.
     *
     * <p>A command gets the result in its deferred reply. A control on a panel gets it as a
     * private follow-up, and the panel stays. Discord refuses an edit that turns a
     * Components V2 panel into an embed.
     *
     * @param capabilityId the {@code operationId} that the user chose
     */
    public void openCapability(BotInteraction event, GuildConfig guild, MenuContext ctx,
                               String capabilityId) {
        Navigator navigator = navigator(guild);
        // A capability that starts on a panel reads its lists from the relay, and Discord
        // gives an interaction three seconds. Thus the acknowledgement goes first.
        boolean mayOpenModal = navigator.mayStartWithModal(capabilityId, ctx);
        boolean lateRows = false;
        if (mayOpenModal) {
            Navigator first = forFirstForm(navigator, catalog.find(capabilityId, ctx), ctx, guild);
            mayOpenModal = first != null;
            lateRows = first == null;
            navigator = mayOpenModal ? first : navigator;
        }
        if (!mayOpenModal) {
            event.deferReply(true).queue();
        }
        Navigator.Panel panel = navigator.start(capabilityId, ctx);
        if (panel.isModal() && mayOpenModal && event.replyModal(panel.modal())) {
            return;
        }
        if (panel.isModal()) {
            // The interaction cannot open a modal. Draw the form screen, which has a button
            // that opens the same modal.
            panel = navigator.render(panel.state(), ctx, lateRows ? Texts.FORM_ROWS_LATE : null);
        }
        if (mayOpenModal) {
            event.deferReply(true).queue();
        }
        apply(panel, event.getHook(), ctx, guild, !event.fromComponent());
    }

    /**
     * Opens the paged picker of one parameter of a capability, with search.
     *
     * <p>A hub control whose select holds 25 rows calls this for the rest of the list. A
     * click edits the panel, and Back on the picker goes to the landing screen of the hub.
     *
     * @param capabilityId the {@code operationId} that the pick runs
     * @param parameter    the wire name of the parameter that the picker fills
     */
    public void openPick(BotInteraction event, String capabilityId, String parameter) {
        Optional<GuildConfig> guild = guildCtx.resolve(event);
        if (guild.isEmpty()) {
            return;
        }
        event.deferReply(true).queue();
        MenuContext ctx = context(event, guild.get());
        apply(navigator(guild.get()).pick(capabilityId, parameter, ctx), event.getHook(), ctx,
                guild.get(), true);
    }

    /**
     * Draws the landing screen of one hub again, in the message that the user clicked.
     *
     * <p>A hub control that changes the world calls this after the change. The block then
     * reads the world a second time, thus the panel shows the result of the click.
     *
     * @param event the interaction of the click, already acknowledged with a deferred edit
     */
    public void refresh(BotInteraction event, MenuHub hub) {
        GuildConfig guild = config(event);
        if (guild == null) {
            send(event.getHook(), notConnected());
            return;
        }
        MenuContext ctx = context(event, guild);
        Navigator.Panel panel = navigator(guild).open(hub, ctx);
        event.getHook().editComponents(panel.view()).queue();
    }

    // --------------------------------------------------------------- controls

    /**
     * Answers a button of a hub panel.
     *
     * <p>A control that cannot answer with a modal acknowledges first. The screen behind it
     * reads lists from the relay, and Discord gives an interaction three seconds. See
     * {@link Navigator#mayOpenModal}.
     */
    public void button(BotButtonInteraction event) {
        BotInteraction as = SyntheticInteraction.from(event).build();
        GuildConfig guild = config(as);
        if (guild == null) {
            event.deferEdit();
            send(event.getHook(), notConnected());
            return;
        }
        boolean modalControl = MenuIds.mayOpenModal(event.getComponentId());
        if (!modalControl) {
            event.deferEdit();
        }
        MenuContext ctx = context(as, guild);
        Navigator navigator = navigator(guild);
        boolean mayOpenModal = modalControl
                && navigator.mayOpenModal(event.getComponentId(), List.of(), ctx);
        boolean lateRows = false;
        if (mayOpenModal) {
            Navigator first = forFirstForm(navigator,
                    navigator.formOf(event.getComponentId(), List.of(), ctx), ctx, guild);
            mayOpenModal = first != null;
            lateRows = first == null;
            navigator = mayOpenModal ? first : navigator;
        }
        if (modalControl && !mayOpenModal) {
            event.deferEdit();
        }
        if (MenuIds.RESULT_PAGE.equals(MenuIds.action(event.getComponentId()))) {
            resultPage(event.getComponentId(), event.getHook(), ctx, guild);
            return;
        }
        if (MenuIds.FOLLOW_UP.equals(MenuIds.action(event.getComponentId()))) {
            followUp(event.getComponentId(), event.getHook(), ctx, guild);
            return;
        }
        Navigator.Panel panel = navigator.handle(event.getComponentId(), List.of(), ctx);
        if (panel.isModal() && mayOpenModal) {
            event.openModal(panel.modal());
            return;
        }
        if (panel.isModal()) {
            // The click already has its acknowledgement. Draw the form screen, which has a
            // button that opens the same modal.
            panel = navigator.render(panel.state(), ctx, lateRows ? Texts.FORM_ROWS_LATE : null);
        }
        if (mayOpenModal) {
            event.deferEdit();
        }
        apply(panel, event.getHook(), ctx, guild, false);
    }

    /** Answers a select menu of a hub panel. See {@link #button} for the acknowledgement rule. */
    public void select(BotSelectInteraction event) {
        BotInteraction as = SyntheticInteraction.from(event).build();
        GuildConfig guild = config(as);
        if (guild == null) {
            event.deferEdit();
            send(event.getHook(), notConnected());
            return;
        }
        boolean modalControl = MenuIds.mayOpenModal(event.getComponentId());
        if (!modalControl) {
            event.deferEdit();
        }
        MenuContext ctx = context(as, guild);
        Navigator navigator = navigator(guild);
        boolean mayOpenModal = modalControl
                && navigator.mayOpenModal(event.getComponentId(), event.getValues(), ctx);
        boolean lateRows = false;
        if (mayOpenModal) {
            Navigator first = forFirstForm(navigator,
                    navigator.formOf(event.getComponentId(), event.getValues(), ctx), ctx, guild);
            mayOpenModal = first != null;
            lateRows = first == null;
            navigator = mayOpenModal ? first : navigator;
        }
        if (modalControl && !mayOpenModal) {
            event.deferEdit();
        }
        Navigator.Panel panel = navigator.handle(event.getComponentId(), event.getValues(), ctx);
        if (panel.isModal() && mayOpenModal) {
            event.openModal(panel.modal());
            return;
        }
        if (panel.isModal()) {
            panel = navigator.render(panel.state(), ctx, lateRows ? Texts.FORM_ROWS_LATE : null);
        }
        if (mayOpenModal) {
            event.deferEdit();
        }
        apply(panel, event.getHook(), ctx, guild, false);
    }

    /**
     * Answers a modal that a hub panel or a command opened.
     *
     * <p>Discord takes an edit answer only for a modal that a component opened. A modal that
     * {@code /do} opened carries {@link io.github.threehats.portal.menu.MenuIds#COMMAND_FORM_MODAL},
     * and its answer is a new private message instead.
     */
    public void modal(BotModalInteraction event) {
        boolean fromCommand = MenuIds.isCommandModal(event.getModalId());
        BotInteraction as = SyntheticInteraction.from(event).build();
        GuildConfig guild = config(as);
        if (fromCommand) {
            event.deferReply(true);
        } else {
            event.deferEdit();
        }
        if (guild == null) {
            send(event.getHook(), notConnected(), fromCommand);
            return;
        }
        MenuContext ctx = context(as, guild);
        apply(navigator(guild).submit(event, ctx), event.getHook(), ctx, guild, fromCommand);
    }

    /**
     * The navigator for a click whose first answer can be a form.
     *
     * <p>A form is the first answer to its click, and Discord gives that answer three
     * seconds. A form with a multi select or a live choice list fills it from the relay.
     * The read therefore waits for {@link FirstAnswerRead#WAIT_MILLIS} at most. A choice list
     * that is late becomes a text field, because its option is a word. The rows of a multi
     * select are ids, thus a click whose rows are late gets no form: the caller acknowledges,
     * and the screen that follows has a button that opens the form. The late read continues
     * and fills the store for that button.
     *
     * @param form the capability of the form, or an empty result when the click opens none
     * @return the navigator to answer with, or null when the caller must acknowledge first
     */
    private Navigator forFirstForm(Navigator navigator, Optional<CapabilityView> form,
                                   MenuContext ctx, GuildConfig guild) {
        if (form.isEmpty() || !catalog.formReadsRelay(form.get(), ctx)) {
            return navigator;
        }
        CapabilityView capability = form.get();
        RegistryCatalog.FormLists lists =
                firstAnswer.orElse(guild.guildId, () -> catalog.formLists(capability, ctx, guild), null);
        if (lists == null && catalog.hasMultiSelect(capability)) {
            return null;
        }
        return navigator.withLists(lists == null ? RegistryCatalog.FormLists.NONE : lists);
    }

    // ----------------------------------------------------------------- answer

    /**
     * Sends the answer of one screen.
     *
     * @param edit true when the caller already deferred a reply of its own, so the answer
     *             replaces that reply instead of arriving as a follow-up message
     */
    private void apply(Navigator.Panel panel, BotHook hook, MenuContext ctx, GuildConfig guild,
                       boolean edit) {
        switch (panel.kind()) {
            case PANEL, CLOSED -> hook.editComponents(panel.view()).queue();
            case EXPIRED -> {
                if (edit) {
                    hook.editComponents(panel.view()).queue();
                } else {
                    hook.sendComponents(panel.view()).setEphemeral(true).queue();
                }
            }
            case RUN -> run(panel, hook, ctx, guild, edit);
            case MODAL -> log.debug("A modal panel reached apply, which only the caller opens");
        }
    }

    /**
     * Runs the capability that the panel collected.
     *
     * <p>In follow-up mode the result goes out as a private message and the panel stays on
     * the screen, so the user can change a value and run the action a second time. In edit
     * mode the result fills the reply that the command already deferred.
     */
    private void run(Navigator.Panel panel, BotHook hook, MenuContext ctx, GuildConfig guild,
                     boolean edit) {
        String id = panel.state() == null ? null : panel.state().capabilityId();
        CapabilityEntry entry = registry.find(id);
        if (entry == null) {
            send(hook, EmbedFactory.error("Action not available",
                    "The bot no longer offers that action. Open the panel again."), edit);
            return;
        }
        Map<String, String> values;
        try {
            values = withContext(entry, guild, ctx, panel.state().params());
        } catch (CapabilityException e) {
            send(hook, EmbedFactory.error(entry.label(), e.getMessage()), edit);
            return;
        }
        // The menu drew from a role copy that can be old. The run reads the role again, and the
        // executor decides with that link.
        CallerLink link = guildCtx.callerLink(guild, ctx.discordUserId(), true).orElse(null);
        CapabilityRequest request = CapabilityRequest.of(entry, guild, link, scopes(ctx), values);
        try {
            CapabilityResult result = executor.execute(request);
            // The fresh link decides, as it does for the executor. The role copy of the menu
            // can still name a user as a GM after the world took that role away. A link has
            // the GM level only with a code, thus valid() is a second guard: it holds the
            // rule if the access level gets a different source.
            boolean gm = link != null && link.valid() && link.access() == AccessLevel.GM;
            show(hook, entry, result, edit, subject(entry, ctx, panel.state(), values),
                    panel.token(), panel.state() == null ? 0 : panel.state().page(), ctx, gm);
        } catch (CapabilityException e) {
            log.debugf("Capability %s refused: %s", entry.id(), e.getKind());
            send(hook, EmbedFactory.error(entry.label(), e.getMessage()), edit);
        } catch (RuntimeException e) {
            log.errorf(e, "Capability %s failed", entry.id());
            send(hook, EmbedFactory.error(entry.label(),
                    "The bot could not finish that action. Try again, and tell the GM if the "
                            + "failure repeats."), edit);
        }
    }

    /** How many action rows one message holds. */
    private static final int MAX_ACTION_ROWS = 5;

    /**
     * Adds the control that opens the optional inputs of an action that already ran.
     *
     * <p>The menu runs a capability as soon as it holds every required value, thus a spell
     * casts on the pick of the spell. Advantage and a bonus are optional, and a player still
     * needs them. This control opens the same form with every value in it, thus the player
     * changes one value and runs the action again.
     *
     * <p>The control appears only where it does something: the action must have an optional
     * input, and the panel must still hold the state behind the run.
     */
    private void addOptions(List<ActionRow> rows, CapabilityEntry entry, String token) {
        if (token == null || rows.size() >= MAX_ACTION_ROWS) {
            return;
        }
        boolean optional = false;
        for (ParamOverlay param : entry.overlay().params().values()) {
            // A form field alone. A const carries a fixed value, and a picker runs before
            // the form, thus neither one is a value that this control could change.
            if (param.optional() && param.from() != ParamSource.CONST
                    && param.from() != ParamSource.PICK) {
                optional = true;
                break;
            }
        }
        if (!optional) {
            return;
        }
        rows.add(ActionRow.of(Button.secondary(MenuIds.of(MenuIds.EDIT, token), "Options")));
    }

    /**
     * Draws another page of a list answer.
     *
     * <p>The rows are not stored. The state holds the capability and every value it ran
     * with, thus the bot runs the same read again and renders the answer at the wanted page.
     * Only a GET runs again. A list can also come from a POST, and a second POST is a
     * second action. The state must be the stored state. A landing state that the cache
     * rebuilt after a miss names no read. The component id comes back from the client,
     * thus the catalog filter of this user applies again.
     */
    void resultPage(String customId, BotHook hook, MenuContext ctx, GuildConfig guild) {
        String token = MenuIds.token(customId);
        String tail = MenuIds.tail(customId);
        MenuStateCache.Recovery recovery = stateCache.recover(token, ctx.discordUserId(), ctx.guildId());
        if (token == null || tail == null || !recovery.exact() || recovery.state() == null) {
            send(hook, EmbedFactory.error("Page not available",
                    "That list is no longer open. Run the action again."), true);
            return;
        }
        int page;
        try {
            page = Math.max(0, Integer.parseInt(tail));
        } catch (NumberFormatException e) {
            // The list is open and its state is good, thus this answer does not replace the list.
            send(hook, EmbedFactory.error("Page not available",
                    "That page number is not valid. Use the page controls of the list."), false);
            return;
        }
        CapabilityEntry entry = registry.find(recovery.state().capabilityId());
        if (entry == null || !"GET".equals(entry.capability().method())
                || catalog.find(entry.id(), ctx).isEmpty()) {
            send(hook, EmbedFactory.error("Page not available",
                    "The bot cannot show another page of that list. Run the action again."), true);
            return;
        }
        MenuState state = recovery.state().withPage(page);
        run(new Navigator.Panel(Navigator.Kind.RUN, null, null, state,
                stateCache.put(ctx.discordUserId(), ctx.guildId(), state)), hook, ctx, guild, true);
    }

    /**
     * The button that runs the follow-up of an answer, when the overlay names one.
     *
     * <p>The button appears only when the answer holds the value and the reader may run the
     * second capability. The state goes into the cache, thus the value never travels in the
     * component id.
     */
    Optional<ActionRow> followUpRow(CapabilityEntry entry, JsonNode answer, MenuContext ctx) {
        CapabilityOverlay.FollowUp followUp = entry.overlay().followUp();
        if (followUp == null || answer == null) {
            return Optional.empty();
        }
        String value = followUp.valueIn(answer);
        CapabilityEntry target = registry.find(followUp.capability());
        if (value == null || target == null || catalog.find(target.id(), ctx).isEmpty()) {
            return Optional.empty();
        }
        MenuState state = MenuState.landing(MenuHub.valueOf(target.overlay().hub().name()))
                .toCapability(target.id(), null)
                .withParams(Map.of(followUp.param(), value))
                .asFollowUp();
        String token = stateCache.put(ctx.discordUserId(), ctx.guildId(), state);
        String label = followUp.label() != null ? followUp.label() : target.label();
        return Optional.of(Renderers.followUp(token, label));
    }

    /**
     * Runs the follow-up capability that a button on an answer names.
     *
     * <p>The answer goes out as a new private message, thus the first answer and its button
     * stay, and the user can click the button again. The state must be the stored state of a
     * follow-up button. A token of another screen does not run, because that state did not
     * go through its form and its confirm step. The catalog filter of this user applies
     * again, because the component id comes back from the client. The executor then tests
     * the access and the scope as for every call.
     */
    void followUp(String customId, BotHook hook, MenuContext ctx, GuildConfig guild) {
        String token = MenuIds.token(customId);
        MenuStateCache.Recovery recovery = stateCache.recover(token, ctx.discordUserId(), ctx.guildId());
        if (token == null || !recovery.exact() || recovery.state() == null
                || !recovery.state().followUp()) {
            send(hook, EmbedFactory.error("Action not available",
                    "That answer is no longer open. Run the action again."), false);
            return;
        }
        CapabilityEntry entry = registry.find(recovery.state().capabilityId());
        if (entry == null || catalog.find(entry.id(), ctx).isEmpty()) {
            send(hook, EmbedFactory.error("Action not available",
                    "You cannot run that action here. Open the panel to see what you can run."), false);
            return;
        }
        run(new Navigator.Panel(Navigator.Kind.RUN, null, null, recovery.state(), token),
                hook, ctx, guild, false);
    }

    /**
     * Formats one answer with the renderer that the overlay names.
     *
     * <p>An edit carries no attachment, so a binary answer fills the deferred reply with the
     * text part and the file follows in a second private message.
     */
    private void show(BotHook hook, CapabilityEntry entry, CapabilityResult result, boolean edit,
                      String subject, String token, int page, MenuContext ctx, boolean gm) {
        RenderInput input = result.isBinary()
                ? RenderInput.binary(result.bytes(), filename(entry)).withTitle(entry.label())
                : RenderInput.of(result.json()).withTitle(entry.label());
        RenderResult rendered = Renderers.render(result.render(),
                input.withSubject(subject).withToken(token).withPage(page)
                        .withUploadLimit(hook.maxFileSize()).withGm(gm));
        List<ActionRow> withOptions = new ArrayList<>(rendered.rows());
        addOptions(withOptions, entry, token);
        if (!result.isBinary() && withOptions.size() < MAX_ACTION_ROWS) {
            followUpRow(entry, result.json(), ctx).ifPresent(withOptions::add);
        }
        ActionRow[] rows = withOptions.toArray(new ActionRow[0]);
        if (edit) {
            hook.editOriginal(withOptions, allEmbeds(rendered)).queue();
            if (!rendered.files().isEmpty()) {
                hook.sendFiles(rendered.fileArray()).setEphemeral(true).queue();
            }
            return;
        }
        BotHookAction action = rendered.files().isEmpty()
                ? hook.sendMessageEmbeds(first(rendered), rest(rendered))
                : hook.sendFiles(rendered.fileArray()).addEmbeds(rendered.embedArray());
        action.addComponents(rows).setEphemeral(true).queue();
    }

    /**
     * What the user chose from a list, as a name.
     *
     * <p>The state holds the id that goes on the wire, and an id says nothing to a reader. A
     * table draw that names {@code ZpXwBfEuJIusbcxA} is the number 26 with extra steps. The
     * card therefore gets the label of the picked row, which the feed already holds and
     * which the user just read on the picker screen.
     *
     * <p>The lookup reads the same cached feed that drew the picker, so it costs no relay
     * call in the normal case. A failure gives null, and the card falls back to the label of
     * the capability.
     *
     * <p>When the user picked nothing, the card names the character that the call acts on.
     * No screen asks for that value, so the name comes from the world actor feed.
     */
    private String subject(CapabilityEntry entry, MenuContext ctx, MenuState state,
                           Map<String, String> values) {
        try {
            String picked = pickedLabel(entry, ctx, state);
            return picked != null ? picked : actorName(entry, ctx, values);
        } catch (RuntimeException e) {
            log.debugf("Could not name the subject of %s: %s", entry.id(), e.getMessage());
            return null;
        }
    }

    private String pickedLabel(CapabilityEntry entry, MenuContext ctx, MenuState state) {
        if (state == null || state.params().isEmpty()) {
            return null;
        }
        Optional<CapabilityView> view = catalog.find(entry.id(), ctx);
        if (view.isEmpty()) {
            return null;
        }
        for (ParamField field : catalog.plan(view.get(), ctx).pickFields()) {
            String label = label(field.source(), state.param(field.name()), ctx);
            if (label != null) {
                return label;
            }
        }
        return null;
    }

    private String actorName(CapabilityEntry entry, MenuContext ctx, Map<String, String> values) {
        for (ParamPlan.ContextParam param : entry.plan().context()) {
            if (param.from() == ParamSource.ACTIVE_ACTOR) {
                String label = label(RelayPickerFeeds.ACTORS, values.get(param.name()), ctx);
                if (label != null) {
                    return label;
                }
            }
        }
        return null;
    }

    private String label(String source, String value, MenuContext ctx) {
        if (value == null) {
            return null;
        }
        for (PickerItem item : catalog.items(source, ctx)) {
            if (item.id().equals(value)) {
                return item.label();
            }
        }
        return null;
    }

    /**
     * The values of one call: what the bot knows, and then what the user answered.
     *
     * <p>A plan sorts every input into three groups. A form field and a picker step reach
     * the state through the panel. A context parameter never does, because no screen asks
     * for it. This method fills that third group. Without it every capability that names
     * {@code activeActor} or {@code user} reaches the relay with the value missing.
     *
     * <p>A collected value never replaces a context value. No screen asks for a context
     * parameter, thus a stored state that names one did not come from a form, and the method
     * drops that value. A fixed overlay value stays the strongest of all: the executor reads
     * it from the overlay again, which stops a caller from replacing a safety default.
     *
     * @throws CapabilityException when a required context value cannot be found
     */
    private Map<String, String> withContext(CapabilityEntry entry, GuildConfig guild,
                                            MenuContext ctx, Map<String, String> collected) {
        Map<String, String> values = new LinkedHashMap<>();
        for (ParamPlan.ContextParam param : entry.plan().context()) {
            String value = switch (param.from()) {
                case ACTIVE_ACTOR -> activeActor(guild, ctx);
                case USER -> ctx.foundryUserId();
                case CONST -> param.value();
                default -> null;
            };
            if (value != null && !value.isBlank()) {
                values.put(param.name(), value);
            } else if (param.required()) {
                throw missing(param, entry, guild, ctx);
            }
        }
        if (collected != null) {
            Set<String> fromContext = new HashSet<>();
            entry.plan().context().forEach(param -> fromContext.add(param.name()));
            collected.forEach((name, value) -> {
                if (!fromContext.contains(name)) {
                    values.put(name, value);
                }
            });
        }
        return values;
    }

    /**
     * The active character of the invoking user, which {@code /sheet} shows too.
     *
     * @throws CapabilityException when the bot cannot reach Foundry, which is not "no character"
     */
    private String activeActor(GuildConfig guild, MenuContext ctx) {
        try {
            return activeActors.uuid(guild, ctx.discordUserId());
        } catch (RelayException e) {
            log.infof("Could not resolve the character of Discord user %s: %s",
                    ctx.discordUserId(), e.getMessage());
            throw new CapabilityException(CapabilityException.Kind.UNREACHABLE,
                    Texts.FOUNDRY_UNREACHABLE, e);
        }
    }

    /** Says what the user must do, rather than reporting a value that never arrived. */
    private CapabilityException missing(ParamPlan.ContextParam param, CapabilityEntry entry,
                                        GuildConfig guild, MenuContext ctx) {
        if (param.from() == ParamSource.ACTIVE_ACTOR) {
            return new CapabilityException(CapabilityException.Kind.MISSING_VALUE,
                    actorLookup.noCharacter(guild, ctx.discordUserId()).getDescription());
        }
        if (param.from() == ParamSource.USER) {
            return new CapabilityException(CapabilityException.Kind.NOT_LINKED, Texts.NO_LINK);
        }
        return new CapabilityException(CapabilityException.Kind.MISSING_VALUE,
                "**" + entry.label() + "** needs a value for `" + param.name()
                        + "` that the bot could not supply.");
    }

    // ---------------------------------------------------------------- landing

    /**
     * A navigator that knows the block of every hub.
     *
     * <p>The navigator is a small value with four fields, so one per call costs nothing and
     * the guild row travels with it. The block therefore needs no second database read.
     */
    private Navigator navigator(GuildConfig guild) {
        return new Navigator(stateCache, catalog, (hub, ctx) -> lead(hub, guild, ctx));
    }

    /**
     * The block of one hub, or an empty block.
     *
     * <p>The block reads the world, thus it can fail. A failure gives one short line, and
     * the actions below it stay on the screen, because they do not need the block to work.
     */
    private Navigator.LandingSource.Lead lead(MenuHub hub, GuildConfig guild, MenuContext ctx) {
        for (HubLanding landing : landings) {
            if (landing.hub() != hub) {
                continue;
            }
            try {
                Navigator.LandingSource.Lead block = landing.block(guild, ctx);
                return block == null ? Navigator.LandingSource.Lead.none() : block;
            } catch (RuntimeException e) {
                log.errorf(e, "The landing block of hub %s failed", hub);
                return new Navigator.LandingSource.Lead(List.<ContainerChildComponent>of(
                        TextDisplay.of("### " + hub.title()),
                        TextDisplay.of("The bot could not read the live view. The actions below "
                                + "still work.")),
                        EmbedFactory.COLOR_DANGER);
            }
        }
        return Navigator.LandingSource.Lead.none();
    }

    // ---------------------------------------------------------------- context

    /**
     * What the menu knows about the user who clicked.
     *
     * <p>The scope set comes from the guild row, where the bot writes the list that the
     * relay approved and that {@code GET /key} reads. An empty set means "not known", not
     * "nothing granted": a guild with no list yet keeps the whole menu, because
     * {@code RegistryCatalog} maps an empty set to {@code GrantedScopes.unknown()} and
     * skips the check. Only a list that the bot really holds hides an entry.
     */
    public MenuContext context(BotInteraction event, GuildConfig guild) {
        String discordUserId = GuildContextService.discordUserId(event);
        // Never a wait for the relay here. See WorldSystems.systemIdNow: an interaction has
        // three seconds, and this method runs before the acknowledgement of every click.
        CallerLink link = guildCtx.callerLink(guild, discordUserId, false)
                .filter(CallerLink::valid).orElse(null);
        String foundryUserId = link == null ? null : link.foundryUserId();
        String system = worldSystems.systemIdNow(guild, foundryUserId);
        return new MenuContext(guild.guildId, discordUserId, foundryUserId,
                link != null && link.access() == AccessLevel.GM, system, guild.grantedScopeSet(),
                guildCtx.isServerAdmin(event));
    }

    /**
     * What the menu knows about the user, for an autocomplete answer.
     *
     * <p>The world system id comes from the store, and the role from its copy, thus the
     * method waits for no relay call. A user with no link gets a context that shows no
     * capability.
     */
    public MenuContext quickContext(GuildConfig guild, String discordUserId, boolean serverAdmin) {
        CallerLink link = guildCtx.callerLink(guild, discordUserId, false)
                .filter(CallerLink::valid).orElse(null);
        return new MenuContext(guild.guildId, discordUserId,
                link == null ? null : link.foundryUserId(),
                link != null && link.access() == AccessLevel.GM,
                worldSystems.cachedSystemId(guild), guild.grantedScopeSet(), serverAdmin);
    }

    /**
     * The relay settings that the guild holds, or null.
     *
     * <p>This read has no side effect. {@code GuildContextService.resolve} answers the
     * interaction itself, and a component handler must acknowledge the click first.
     */
    private GuildConfig config(BotInteraction event) {
        if (event.getGuild() == null) {
            return null;
        }
        return guilds.findByGuildId(event.getGuild().getId()).orElse(null);
    }

    /**
     * The scope list for the executor.
     *
     * <p>An empty set is not a key that grants nothing. It means that the bot has not read
     * the list yet. The executor then runs player capabilities and refuses GM and
     * destructive ones.
     */
    private static GrantedScopes scopes(MenuContext ctx) {
        Set<String> granted = ctx.scopes();
        return granted == null || granted.isEmpty() ? GrantedScopes.unknown() : GrantedScopes.of(granted);
    }

    private static MessageEmbed notConnected() {
        return EmbedFactory.error("No relay", Texts.NO_RELAY);
    }

    private static void send(BotHook hook, MessageEmbed embed) {
        send(hook, embed, false);
    }

    /** Writes one message. An edit fills the reply that the caller already deferred. */
    private static void send(BotHook hook, MessageEmbed embed, boolean edit) {
        if (edit) {
            hook.editOriginal(List.of(), embed).queue();
        } else {
            hook.sendEphemeral(embed);
        }
    }

    private static MessageEmbed first(RenderResult rendered) {
        return rendered.embeds().isEmpty()
                ? EmbedFactory.error("Nothing to show", "The relay sent no answer to render.")
                : rendered.embeds().get(0);
    }

    /** Every embed of one answer, with a stand-in when the renderer gave none. */
    private static MessageEmbed[] allEmbeds(RenderResult rendered) {
        return rendered.embeds().isEmpty()
                ? new MessageEmbed[] { first(rendered) }
                : rendered.embedArray();
    }

    private static MessageEmbed[] rest(RenderResult rendered) {
        List<MessageEmbed> embeds = rendered.embeds();
        return embeds.size() <= 1
                ? new MessageEmbed[0]
                : embeds.subList(1, embeds.size()).toArray(new MessageEmbed[0]);
    }

    /** The attachment name of a binary answer. */
    private static String filename(CapabilityEntry entry) {
        return entry.id().replace('_', '-') + ".png";
    }
}
