package io.github.threehats.portal.bot;

import io.github.threehats.portal.commands.CharacterSheetCommands;
import io.github.threehats.portal.commands.ChatHub;
import io.github.threehats.portal.commands.CurrencyGrant;
import io.github.threehats.portal.commands.DoCommand;
import io.github.threehats.portal.commands.EncounterCommands;
import io.github.threehats.portal.commands.HelpCommands;
import io.github.threehats.portal.commands.HubNavigation;
import io.github.threehats.portal.commands.LinkCommand;
import io.github.threehats.portal.commands.PartyHub;
import io.github.threehats.portal.commands.PartyMemberCard;
import io.github.threehats.portal.commands.QuickEdits;
import io.github.threehats.portal.commands.RollCommands;
import io.github.threehats.portal.commands.SceneFromMap;
import io.github.threehats.portal.commands.SettingsHub;
import io.github.threehats.portal.commands.SetupCommands;
import io.github.threehats.portal.commands.SheetHub;
import io.github.threehats.portal.commands.SwitchWorldCommand;
import io.github.threehats.portal.commands.WorldHub;
import io.github.threehats.portal.interaction.BotGuild;
import io.github.threehats.portal.interaction.BotUser;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.RelayText;
import io.github.threehats.portal.menu.CapabilitySearch;
import io.github.threehats.portal.menu.LocalModals;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.MenuIds;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.InteractionWorld;
import io.github.threehats.portal.service.GuildContextService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.inject.Inject;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.BotButtonInteraction;
import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.interaction.BotModalInteraction;
import io.github.threehats.portal.interaction.BotSelectInteraction;
import io.github.threehats.portal.interaction.SyntheticInteraction;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.jboss.logging.Logger;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Sends each interaction to its handler, after the access gate.
 *
 * <p>A member without a verified link can run {@code /switch-world}, {@code /link}
 * and {@code /help}. A server admin can also open {@code /settings} and its controls for the
 * pairing and the bot settings. Every other command, control and autocomplete answers
 * privately, or with an empty list, and makes no relay call. The handlers test the GM level
 * themselves.
 */
@ApplicationScoped
public class SlashCommandRouter {

    private static final Logger log = Logger.getLogger(SlashCommandRouter.class);

    /** The commands that a user with no link can run. */
    private static final Set<String> OPEN_COMMANDS = Set.of("link", "help", "switch-world");

    @Inject InteractionWorld world;
    @Inject SwitchWorldCommand switchWorld;
    @Inject GuildContextService guildCtx;
    @Inject GuildConfigRepository guilds;

    @Inject RollCommands rolls;
    @Inject SetupCommands setup;
    @Inject EncounterCommands encounter;
    @Inject HelpCommands help;
    @Inject CharacterSheetCommands characterSheet;

    @Inject SheetHub sheetHub;
    @Inject PartyHub partyHub;
    @Inject PartyMemberCard partyMemberCard;
    @Inject CurrencyGrant currencyGrant;
    @Inject SceneFromMap sceneFromMap;
    @Inject QuickEdits quickEdits;
    @Inject WorldHub worldHub;
    @Inject ChatHub chatHub;
    @Inject SettingsHub settingsHub;
    @Inject DoCommand doCommand;
    @Inject LinkCommand link;
    @Inject HubNavigation hubs;

    @ActivateRequestContext
    public void route(BotInteraction event) {
        try {
            if ("settings".equals(event.getName())) world.useShared();
            else if (!begin(event.getGuild(), event.getUser(), event::replyPrivately)) return;
            if (admitted(event)) {
                dispatch(event);
            }
        } catch (Exception e) {
            reportError(event, e);
        }
    }

    /** A component from the previous world must never act on an identically named actor here. */
    private boolean begin(BotGuild guild, BotUser user, Consumer<MessageEmbed> refuse) {
        if (guild == null || user == null) {
            world.useShared();
            return true;
        }
        if (!world.begin(guild.getId(), user.getId(), guild.sourceMessageId())) return true;
        refuse.accept(EmbedFactory.error("World changed",
            "This control belongs to an earlier world. Run the command again."));
        return false;
    }

    /** The gate for a slash command. Outside a server, the handler answers. */
    private boolean admitted(BotInteraction event) {
        String name = event.getName();
        if (OPEN_COMMANDS.contains(name) || event.getGuild() == null) {
            return true;
        }
        // The panel makes its own check: a server admin or a Foundry GM. A member who is
        // neither gets "Not allowed" there, not a setup step that they cannot do.
        if ("settings".equals(name)) {
            return true;
        }
        return guildCtx.requireLink(event);
    }

    /** Sends a registered slash command to its handler. */
    private void dispatch(BotInteraction event) {
        String name = event.getName();
        switch (name) {
            // Every hub command carries an optional action option. A user who names an
            // action lands on it, and hubs.jump answers the interaction. A user who names
            // none opens the panel.
            case "sheet"        -> { if (!hubs.jump(event, MenuHub.SHEET)) sheetHub.showSheet(event); }
            case "encounter"    -> { if (!hubs.jump(event, MenuHub.ENCOUNTER)) encounter.showPanel(event); }
            case "party"        -> { if (!hubs.jump(event, MenuHub.PARTY)) partyHub.showPanel(event); }
            case "world"        -> { if (!hubs.jump(event, MenuHub.WORLD)) worldHub.showPanel(event); }
            case "chat"         -> { if (!hubs.jump(event, MenuHub.CHAT)) chatHub.showPanel(event); }
            case "settings"     -> { if (!hubs.jump(event, MenuHub.SETTINGS)) settingsHub.showPanel(event); }

            // One command to any action, with the capability list on autocomplete.
            case "do"           -> doCommand.handle(event);

            // /roll is three ways in. A formula rolls at once. An action lands on one roll
            // action. A bare /roll opens the roll hub.
            case "roll"         -> {
                if (event.getOption("formula") != null) rolls.handleRoll(event);
                else if (!hubs.jump(event, MenuHub.ROLL)) hubs.open(event, MenuHub.ROLL);
            }
            case "help"         -> help.handle(event);
            case "link"         -> link.handle(event);
            case "switch-world" -> switchWorld.show(event);
            default -> event.replyPrivately(EmbedFactory.error("Unknown command",
                "The bot has no `/" + name + "` command."));
        }
    }

    /**
     * Answers an autocomplete request.
     *
     * <p>Discord gives the bot 3 seconds. The answer therefore reads memory, one guild row and
     * one link row, and it waits for no relay call. The one exception is the Foundry user
     * list of {@code /link}, which reads the relay only when its 60-second copy is missing,
     * and waits at most 2 seconds. A failure gives an empty list, which Discord shows as
     * "no options" rather than as an error.
     *
     * <p>A user with no link gets an empty list, except for {@code /link} and, for a server
     * admin, {@code /settings}.
     *
     * @param command     the slash command name
     * @param option      the option that holds the text
     * @param typed       the text so far
     * @param guildId     the Discord server, or null outside a server
     * @param userId      the user who types the text
     * @param serverAdmin true when the user holds the Discord Manage Server permission
     */
    @ActivateRequestContext
    public List<CapabilitySearch.Suggestion> autocomplete(String command, String option,
                                                          String typed, String guildId,
                                                          String userId, boolean serverAdmin) {
        try {
            if ("settings".equals(command)) world.useShared();
            else world.begin(guildId, userId, 0);
            if ("link".equals(command) && LinkCommand.USER_OPTION.equals(option)) {
                return link.suggest(guildId, typed);
            }
            if (!HubNavigation.ACTION_OPTION.equals(option) || guildId == null) {
                return List.of();
            }
            GuildConfig guild = guilds.findByGuildId(guildId).orElse(null);
            boolean linked = guildCtx.callerLink(guild, userId, false).filter(l -> l.valid()).isPresent();
            boolean settingsAdmin = serverAdmin && "settings".equals(command);
            if (!linked && !settingsAdmin) {
                return List.of();
            }
            if ("do".equals(command)) {
                return doCommand.suggest(guildId, userId, serverAdmin, typed);
            }
            // Every other command that carries the option is a hub, and the hub name is the
            // command name. The list is therefore the actions of that hub alone.
            MenuHub hub = MenuHub.byId(command).orElse(null);
            if (hub != null) {
                return hubs.suggest(hub, guildId, userId, serverAdmin, typed);
            }
        } catch (Exception e) {
            log.errorf(e, "Autocomplete failed for /%s %s", command, option);
        }
        return List.of();
    }

    @ActivateRequestContext
    public void routeSelect(BotSelectInteraction event) {
        String id = event.getComponentId();
        try {
            if (id.startsWith(SwitchWorldCommand.PICK)) {
                switchWorld.pick(event);
                return;
            }
            if (id.startsWith(LinkCommand.PICK)) {
                world.useShared();
                link.handlePick(event);
                return;
            }
            boolean settings = id.startsWith("settings:") || id.startsWith("world-select:");
            if (settings) world.useShared();
            else if (!begin(event.getGuild(), event.getUser(), event::replyEphemeral)) return;
            if (!settings && !guildCtx.requireLink(SyntheticInteraction.from(event).ephemeral()
                    .acknowledgeWith(event::deferEdit).build())) {
                return;
            }
            if (MenuIds.isMenu(id)) {
                hubs.select(event);
            } else if (id.startsWith("sheet:")) {
                if (id.startsWith("sheet:sec:") || id.startsWith("sheet:actor")) sheetHub.handleSelect(event);
                else characterSheet.handleSelect(event);
            } else if (id.startsWith(EncounterCommands.COMBATANT)) {
                encounter.handleCombatantSelect(event);
            } else if (id.startsWith(EncounterCommands.TARGETS)) {
                encounter.handleTargetSelect(event);
            } else if (id.startsWith("encounter:")) {
                encounter.handleEncounterSelect(event);
            } else if (id.startsWith(PartyMemberCard.PREFIX)) {
                partyMemberCard.handleSelect(event);
            } else if (id.startsWith(CurrencyGrant.PREFIX)) {
                currencyGrant.handleSelect(event);
            } else if (id.startsWith(QuickEdits.PREFIX)) {
                quickEdits.handleSelect(event);
            } else if (id.startsWith("settings:")) {
                settingsHub.handleSelect(event);
            } else if (id.startsWith("world-select:")) {
                setup.handleWorldSelect(event);
            }
        } catch (Exception e) {
            reportComponentError(event.isAcknowledged(), event::replyEphemeral, event.getHook(), id, e);
        }
    }

    @ActivateRequestContext
    public void routeButton(BotButtonInteraction event) {
        String id = event.getComponentId();
        try {
            // The Remove button of /link acts only on the row of the user who clicks. A user
            // whose link is not valid now must still be able to remove it. The pairing button
            // is for a member who has no link yet.
            if (id.startsWith("settings:") || id.startsWith(LinkCommand.PAIR)) world.useShared();
            else if (!begin(event.getGuild(), event.getUser(), event::replyEphemeral)) return;
            if (id.equals(LinkCommand.REMOVE)) {
                link.handleButton(event);
                return;
            }
            if (id.startsWith(LinkCommand.PAIR)) {
                link.handlePair(event);
                return;
            }
            if (!id.startsWith("settings:") && !guildCtx.requireLink(SyntheticInteraction.from(event)
                    .ephemeral().acknowledgeWith(event::deferEdit).build())) {
                return;
            }
            if (MenuIds.isMenu(id)) {
                hubs.button(event);
            } else if (id.startsWith("encounter:")) {
                encounter.handleEncounterButton(id, event);
            } else if (SheetHub.ownsButton(id)) {
                sheetHub.handleButton(event);
            } else if (id.startsWith("sheet:")) {
                characterSheet.handleButton(event);
            } else if (id.startsWith(PartyMemberCard.PREFIX)) {
                partyMemberCard.handleButton(event);
            } else if (id.startsWith(CurrencyGrant.PREFIX)) {
                currencyGrant.handleButton(event);
            } else if (id.startsWith("party:")) {
                partyHub.handleButton(event);
            } else if (id.startsWith("chat:")) {
                chatHub.handleButton(event);
            } else if (id.startsWith("world:")) {
                worldHub.handleButton(event);
            } else if (id.startsWith("settings:")) {
                settingsHub.handleButton(event);
            }
        } catch (Exception e) {
            reportComponentError(event.isAcknowledged(), event::replyEphemeral, event.getHook(), id, e);
        }
    }

    @ActivateRequestContext
    public void routeModal(BotModalInteraction event) {
        String id = event.getModalId();
        try {
            if (id.startsWith("settings:")) world.useShared();
            else if (!begin(event.getGuild(), event.getUser(), event::replyEphemeral)) return;
            if (!id.startsWith("settings:") && !guildCtx.requireLink(SyntheticInteraction.from(event)
                    .ephemeral().acknowledgeWith(() -> acknowledgeModal(event)).build())) {
                return;
            }
            if (MenuIds.isMenu(id)) {
                hubs.modal(event);
            } else if (id.startsWith(EncounterCommands.FORM)) {
                encounter.handleCardModal(event);
            } else if (id.startsWith("sheet:")) {
                sheetHub.handleModal(event);
            } else if (id.startsWith(PartyMemberCard.PREFIX)) {
                partyMemberCard.handleModal(event);
            } else if (id.startsWith(CurrencyGrant.PREFIX)) {
                currencyGrant.handleModal(event);
            } else if (id.startsWith(SceneFromMap.PREFIX)) {
                sceneFromMap.handleModal(event);
            } else if (id.startsWith(QuickEdits.PREFIX)) {
                quickEdits.handleModal(event);
            } else if (id.startsWith(WorldHub.SCENE_VIEW)) {
                worldHub.handleModal(event);
            } else if (id.startsWith("chat:")) {
                chatHub.handleModal(event);
            } else if (id.startsWith("settings:")) {
                settingsHub.handleModal(event);
            }
        } catch (Exception e) {
            reportComponentError(event.isAcknowledged(), event::replyEphemeral, event.getHook(), id, e);
        }
    }

    /**
     * Gives a modal the first answer that Discord takes for it, before the refusal of the gate.
     *
     * <p>Discord takes an edit answer only for a modal that a component opened. A modal that
     * a command opened gets a deferred private reply. The id of the modal says which one it is.
     */
    private static void acknowledgeModal(BotModalInteraction event) {
        if (MenuIds.isCommandModal(event.getModalId())) {
            event.deferReply(true);
        } else {
            LocalModals.acknowledge(event);
        }
    }

    /**
     * Tells the user that the command failed. The user sees relay text only when the relay
     * refused with a status, see {@link RelayText}. The card is private, before and after a
     * defer.
     */
    private void reportError(BotInteraction event, Exception e) {
        String errorId = RelayText.newErrorId();
        log.errorf(e, "Unhandled error %s in command /%s", errorId, event.getName());
        try {
            event.replyPrivately(EmbedFactory.error("Command failed", RelayText.forReader(e, errorId)));
        } catch (Exception ignored) {}
    }

    /**
     * Tells the user that a button, a select or a modal failed. The card is private.
     *
     * <p>Discord holds a hook message until the interaction has its first answer, and drops
     * it when none comes. Thus a failure before the first answer gets the card as that
     * answer, and a later failure gets it through the hook.
     *
     * @param acknowledged true when the interaction has its first answer
     * @param firstAnswer  sends the card as the first answer
     */
    private void reportComponentError(boolean acknowledged, Consumer<MessageEmbed> firstAnswer,
                                      BotHook hook, String id, Exception e) {
        String errorId = RelayText.newErrorId();
        log.errorf(e, "Unhandled error %s in component %s", errorId, id);
        try {
            MessageEmbed card = EmbedFactory.error("Action failed", RelayText.forReader(e, errorId));
            if (acknowledged) {
                hook.sendEphemeral(card);
            } else {
                firstAnswer.accept(card);
            }
        } catch (Exception ignored) {}
    }
}
