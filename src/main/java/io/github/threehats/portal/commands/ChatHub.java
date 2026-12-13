package io.github.threehats.portal.commands;

import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.BotButtonInteraction;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.BotModalInteraction;
import io.github.threehats.portal.interaction.SyntheticInteraction;
import io.github.threehats.portal.menu.LocalAction;
import io.github.threehats.portal.menu.LocalModals;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.Navigator;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.container.ContainerChildComponent;
import net.dv8tion.jda.api.components.label.Label;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import net.dv8tion.jda.api.modals.Modal;

import java.util.ArrayList;
import java.util.List;

/**
 * The {@code /chat} hub.
 *
 * <p>The panel is the landing block of the menu engine. Send, Whisper and History cover what
 * a player does with the Foundry chat, and a GM also gets Announce, Export and Clear. Every
 * chat capability of the overlay is hidden behind one of these buttons, thus the engine
 * draws no "More actions…" select under the block.
 *
 * <p>Export and Clear run their hidden overlay entry through
 * {@link HubNavigation#openCapability}, thus the engine draws the form or the confirm step
 * and the executor checks the access level again.
 *
 * <p>The GM controls are drawn only for a GM, and each one is refused again when the click
 * arrives. A hidden button is not a boundary: Discord sends a component id back from the
 * client, and a user can replay one.
 *
 * <p>{@link #ACTIONS} declares the six controls, and the button ids are those same ids.
 * {@link HubNavigation} reads the declaration, thus {@code /do} and {@code /chat action:}
 * offer them as well. One body runs a control, so a click and a command cannot drift apart.
 * {@link ChatCommands} makes the relay calls for Send, Whisper, History and Announce.
 */
@ApplicationScoped
public class ChatHub implements HubNavigation.HubLanding, HubNavigation.HubLocal {

    /** The capability that the Export button runs. */
    static final String EXPORT_CAPABILITY = "get_chat_export";

    /** The capability that the Clear button runs. It is destructive, so the engine confirms. */
    static final String CLEAR_CAPABILITY = "delete_chat";

    static final String SEND = "chat:send";
    static final String WHISPER = "chat:whisper";
    static final String HISTORY = "chat:history";
    static final String ANNOUNCE = "chat:announce";
    static final String EXPORT = "chat:export";
    static final String CLEAR = "chat:clear";

    /** The fields of the Whisper form that name the reader of the whisper. */
    static final String TO_FIELD = "to";
    static final String TO_NAME_FIELD = "toName";

    /** The answer to a Whisper form with no pick and no name. */
    static final String NO_TARGET = "Choose a player, or type a Foundry username.";

    /** The controls of the panel, in the order that the panel draws them. */
    public static final List<LocalAction> ACTIONS = List.of(
        new LocalAction(SEND, MenuHub.CHAT, "Messages", "Send", AccessLevel.PLAYER,
            "Writes a message into the Foundry chat log as your character."),
        new LocalAction(WHISPER, MenuHub.CHAT, "Messages", "Whisper", AccessLevel.PLAYER,
            "Writes a private message to one Foundry user."),
        new LocalAction(HISTORY, MenuHub.CHAT, "Messages", "History", AccessLevel.PLAYER,
            "Shows the last messages of the Foundry chat log."),
        new LocalAction(ANNOUNCE, MenuHub.CHAT, "Messages", "Announce", AccessLevel.GM,
            "Writes a GM announcement to the whole table."),
        new LocalAction(EXPORT, MenuHub.CHAT, "Messages", "Export", AccessLevel.GM,
            "Sends the Foundry chat log as a text or JSON file."),
        new LocalAction(CLEAR, MenuHub.CHAT, "Messages", "Clear", AccessLevel.GM,
            "Deletes the Foundry chat log. The bot asks for a confirmation first."));

    @Inject HubNavigation hubs;
    @Inject ChatCommands chat;
    @Inject GuildContextService guildCtx;
    @Inject GuildConfigRepository guilds;
    @Inject LinkLookup links;
    @Inject FirstAnswerRead firstAnswer;

    /** Opens the chat panel as a private message. */
    public void showPanel(BotInteraction event) {
        hubs.open(event, MenuHub.CHAT);
    }

    // --------------------------------------------------------------- landing

    @Override
    public MenuHub hub() {
        return MenuHub.CHAT;
    }

    /** The controls, with the GM row only for a GM. */
    @Override
    public Navigator.LandingSource.Lead block(GuildConfig guild, MenuContext ctx) {
        List<ContainerChildComponent> children = new ArrayList<>();
        children.add(TextDisplay.of("### Chat"));
        children.add(TextDisplay.of(ctx.gm()
            ? "Talk to the Foundry table. Announce, Export and Clear are for the GM."
            : "Talk to the Foundry table."));
        children.add(ActionRow.of(
            Button.primary(SEND, "Send"),
            Button.secondary(WHISPER, "Whisper"),
            Button.secondary(HISTORY, "History")));
        if (ctx.gm()) {
            children.add(ActionRow.of(
                Button.secondary(ANNOUNCE, "Announce"),
                Button.secondary(EXPORT, "Export"),
                Button.danger(CLEAR, "Clear")));
        }
        return new Navigator.LandingSource.Lead(children, EmbedFactory.COLOR_NORMAL);
    }

    public void handleButton(BotButtonInteraction event) {
        runLocal(SyntheticInteraction.from(event).ephemeral()
            .acknowledgeWith(event::deferEdit).modalsWith(event::openModal).build(), event.getComponentId());
    }

    // ----------------------------------------------------------- declaration

    @Override
    public List<LocalAction> localActions() {
        return ACTIONS;
    }

    /**
     * Runs one control of the panel.
     *
     * <p>The same body answers a click and an {@code action} choice. A click gives an
     * interaction that carries the {@code deferEdit} and the {@code openModal} of the button,
     * so a modal opens the same way on both paths.
     */
    @Override
    public boolean runLocal(BotInteraction event, String actionId) {
        switch (actionId) {
            case SEND -> LocalModals.askOrButton(event, "Send", Modal.create(LocalModals.id(SEND, event), "Send message")
                .addComponents(Modals.field("message", "Message", TextInputStyle.PARAGRAPH, true))
                .build(), SEND);
            case WHISPER -> LocalModals.askOrButton(event, "Whisper", Modal.create(LocalModals.id(WHISPER, event), "Whisper")
                .addComponents(whisperTarget(event))
                .addComponents(Modals.field("message", "Message", TextInputStyle.PARAGRAPH, true))
                .build(), WHISPER);
            case HISTORY -> {
                GuildConfig guild = guildCtx.resolve(event).orElse(null);
                if (guild == null) return true;
                String foundryUserId = links.require(guild, event).orElse(null);
                if (foundryUserId == null) return true;
                event.deferReply(true).queue();
                chat.history(guild, foundryUserId, event.getHook());
            }
            case ANNOUNCE -> {
                // The panel draws this button for a GM alone. That is not the boundary: a
                // button id comes back from the client, and a user can replay one.
                if (!guildCtx.requireFoundryGm(event, "Announce")) {
                    return true;
                }
                LocalModals.askOrButton(event, "Announce", Modal.create(LocalModals.id(ANNOUNCE, event), "GM announcement")
                    .addComponents(Modals.field("message", "Announcement", TextInputStyle.PARAGRAPH, true))
                    .build(), ANNOUNCE);
            }
            case EXPORT -> runHidden(event, "Export", EXPORT_CAPABILITY);
            case CLEAR -> runHidden(event, "Clear", CLEAR_CAPABILITY);
            default -> {
                return false;
            }
        }
        return true;
    }

    public void handleModal(BotModalInteraction event) {
        String id = LocalModals.actionId(event.getModalId());
        if (!SEND.equals(id) && !ANNOUNCE.equals(id) && !WHISPER.equals(id)) return;
        LocalModals.acknowledge(event);
        BotInteraction as = SyntheticInteraction.from(event).ephemeral().build();
        String message = event.getValue("message");
        switch (id) {
            case SEND -> chat.send(as, message);
            case WHISPER -> {
                String to = event.getValue(TO_FIELD);
                if (to == null || to.isBlank()) to = event.getValue(TO_NAME_FIELD);
                if (to == null || to.isBlank()) {
                    as.getHook().sendEphemeral(EmbedFactory.error("Whisper", NO_TARGET));
                    return;
                }
                chat.whisper(as, to, message);
            }
            default -> {
                // The modal id comes back from the client, thus the submit tests the GM again.
                if (guildCtx.requireFoundryGm(as)) chat.announce(as, message);
            }
        }
    }

    // ---------------------------------------------------------------- whisper

    /**
     * The "To" field of the Whisper modal.
     *
     * <p>The field is a select of the Foundry users, because a whisper travels as a user id
     * and a typed name is a guess. A world that does not answer in
     * {@link FirstAnswerRead#WAIT_MILLIS} gives an empty list, and the field falls back to text
     * that {@link ChatCommands} resolves by name. A select holds {@value Modals#MAX_OPTIONS}
     * users, thus a larger world also gets a name field for the others.
     */
    private List<Label> whisperTarget(BotInteraction event) {
        GuildConfig guild = config(event);
        List<Modals.Choice> targets = guild == null ? List.of()
            : firstAnswer.orElse(guild.guildId, () -> chat.whisperTargets(guild), List.of());
        if (targets.isEmpty()) {
            return List.of(Modals.field(TO_FIELD, "To (Foundry username)", TextInputStyle.SHORT, true));
        }
        if (targets.size() <= Modals.MAX_OPTIONS) {
            return List.of(Modals.select(TO_FIELD, "To", "Choose a player…", targets, true));
        }
        return List.of(
            Modals.select(TO_FIELD, "To (the first " + Modals.MAX_OPTIONS + ")", "Choose a player…",
                targets.subList(0, Modals.MAX_OPTIONS), false),
            Modals.field(TO_NAME_FIELD, "Or type the Foundry username", TextInputStyle.SHORT, false, 100));
    }

    /** The relay settings of the guild, or null. The read does not answer the interaction. */
    private GuildConfig config(BotInteraction event) {
        return event.getGuild() == null ? null : guilds.findByGuildId(event.getGuild().getId()).orElse(null);
    }

    // ------------------------------------------------------- export and clear

    /**
     * Hands a GM button to the menu engine, which runs the hidden overlay entry behind it.
     *
     * <p>The engine opens the form of Export. Clearing the log has no second chance, thus the
     * engine draws a "Confirm and run" control first. The executor tests the access level
     * again in both cases.
     */
    private void runHidden(BotInteraction event, String control, String capabilityId) {
        if (!guildCtx.requireFoundryGm(event, control)) {
            return;
        }
        GuildConfig guild = config(event);
        if (guild == null) {
            event.deferReply(true).queue();
            event.getHook().sendEphemeral(EmbedFactory.error("No relay", Texts.NO_RELAY));
            return;
        }
        // openCapability acknowledges the interaction itself: it opens a modal when the
        // capability needs one, and defers when it draws a screen instead.
        hubs.openCapability(event, guild, hubs.context(event, guild), capabilityId);
    }
}
