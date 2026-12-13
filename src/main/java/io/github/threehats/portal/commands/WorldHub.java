package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.format.RelayText;
import io.github.threehats.portal.interaction.BotButtonInteraction;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.BotModalInteraction;
import io.github.threehats.portal.interaction.SyntheticInteraction;
import io.github.threehats.portal.menu.LocalAction;
import io.github.threehats.portal.menu.LocalModals;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.Navigator;
import io.github.threehats.portal.menu.PickerItem;
import io.github.threehats.portal.menu.feed.RelayJson;
import io.github.threehats.portal.menu.feed.RelayPickerFeeds;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.container.ContainerChildComponent;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import net.dv8tion.jda.api.modals.Modal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * The {@code /world} hub.
 *
 * <p>The command opens the world landing screen of the menu engine. The groups, the
 * actions, the forms and the pickers all come from the capability registry, so a new relay
 * endpoint reaches this hub through one overlay entry and no code.
 *
 * <p>The landing block draws the controls that the bot runs itself, in two rows above the
 * quick buttons: View the scene and the quick edits that a player can use, then the GM
 * controls. Each button shows only to a reader who can run it, and its id is the id of its
 * local action. {@link QuickEdits} and {@link SceneFromMap} own the edits and Scene from map.
 *
 * <p>The engine pages every list and states the total, so the scene list, the playlist list
 * and the macro list show every entry, not only the first 25.
 *
 * <p>{@link HubNavigation} answers every control of the panel. The component ids carry the
 * {@code menu:} prefix, and {@code SlashCommandRouter} sends them there.
 *
 * <p>{@link #ACTIONS} adds two controls that one relay endpoint cannot stand behind:
 * <ul>
 *   <li>View the scene renders a map through the eyes of the reader, which needs the Foundry
 *       user id of a Discord user, and only the bot holds that link.</li>
 *   <li>Pause / Resume reads whether the game is paused, then runs the hidden
 *       {@code post_pause} or {@code post_resume} entry through the engine.</li>
 * </ul>
 */
@ApplicationScoped
public class WorldHub implements HubNavigation.HubLanding, HubNavigation.HubLocal {

    /** Renders a scene, the active one unless the reader chooses another. */
    public static final String SCENE_VIEW = "world:sceneview";

    /** Pauses the game, or resumes it when it is paused. */
    static final String PAUSE = "world:pause";

    /** The scene select of the View the scene form. */
    static final String SCENE_FIELD = "scene";
    static final String SCENE_NAME_FIELD = "sceneName";

    static final String PAUSE_CAPABILITY = "post_pause";
    static final String RESUME_CAPABILITY = "post_resume";

    private static final LocalAction SCENE_VIEW_ACTION = new LocalAction(SCENE_VIEW, MenuHub.WORLD,
        "Scenes", "View the scene", AccessLevel.PLAYER,
        "Sends the map of the active scene, or of the scene that you choose, as an image.",
        null, "scene:read");

    private static final LocalAction PAUSE_ACTION = new LocalAction(PAUSE, MenuHub.WORLD,
        "World", "Pause / Resume", AccessLevel.GM,
        "Pauses the game, or resumes it when it is paused.",
        null, "world:control", List.of("world:info"));

    public static final List<LocalAction> ACTIONS = List.of(SCENE_VIEW_ACTION, PAUSE_ACTION);

    /** The rows of the landing block. The block draws only the actions that the reader can run. */
    static final List<List<LocalAction>> ROWS = List.of(
        List.of(SCENE_VIEW_ACTION, QuickEdits.Op.RENAME.action, QuickEdits.Op.IMAGE.action),
        List.of(SceneFromMap.ACTION, QuickEdits.Op.OWNER.action, PAUSE_ACTION));

    @Inject HubNavigation hubs;
    @Inject SceneCommands scenes;
    @Inject RelayPickerFeeds feeds;
    @Inject GuildContextService guildCtx;
    @Inject LinkLookup links;
    @Inject FoundryCoreClient core;
    @Inject FirstAnswerRead firstAnswer;

    /** Opens the world panel as a private message. */
    public void showPanel(BotInteraction event) {
        hubs.open(event, MenuHub.WORLD);
    }

    /** Answers a control of the landing block. */
    public void handleButton(BotButtonInteraction event) {
        hubs.runLocal(SyntheticInteraction.from(event).ephemeral()
            .acknowledgeWith(event::deferEdit).modalsWith(event::openModal).build(), event.getComponentId());
    }

    // --------------------------------------------------------------- landing

    @Override
    public MenuHub hub() {
        return MenuHub.WORLD;
    }

    @Override
    public Navigator.LandingSource.Lead block(GuildConfig guild, MenuContext ctx) {
        List<ContainerChildComponent> children = new ArrayList<>();
        children.add(TextDisplay.of("### " + MenuHub.WORLD.title()));
        for (List<LocalAction> row : ROWS) {
            List<Button> buttons = row.stream().filter(action -> action.visibleTo(ctx))
                .map(action -> Button.secondary(action.id(), action.label())).toList();
            if (!buttons.isEmpty()) children.add(ActionRow.of(buttons));
        }
        return new Navigator.LandingSource.Lead(children, EmbedFactory.COLOR_NORMAL);
    }

    // ----------------------------------------------------------- declaration

    @Override
    public List<LocalAction> localActions() {
        return ACTIONS;
    }

    @Override
    public boolean runLocal(BotInteraction event, String actionId) {
        switch (actionId) {
            case SCENE_VIEW -> askScene(event);
            case PAUSE -> togglePause(event);
            default -> {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------ scene view

    /**
     * Opens the form with the optional scene select.
     *
     * <p>An empty select means the active scene. When the world lists no scene, or the
     * interaction cannot open a modal, the bot sends the active scene at once. The form is
     * the first answer, thus it cannot wait for a scene list that is late. It then has the
     * name field alone, and the user can still choose a scene that is not the active one.
     */
    private void askScene(BotInteraction event) {
        Optional<GuildConfig> guild = guildCtx.resolve(event);
        if (guild.isEmpty()) return;
        MenuContext ctx = hubs.context(event, guild.get());
        List<PickerItem> items = firstAnswer.orElse(guild.get().guildId,
            () -> feeds.items(RelayPickerFeeds.SCENES, ctx, guild.get()), null);
        if (items == null) {
            Modal late = Modal.create(LocalModals.id(SCENE_VIEW, event), "View the scene")
                .addComponents(Modals.field(SCENE_NAME_FIELD, "Scene name (empty for the active scene)",
                    TextInputStyle.SHORT, false, 100))
                .build();
            if (event.replyModal(late)) return;
            items = List.of();
        }
        List<Modals.Choice> choices = sceneChoices(items);
        if (!choices.isEmpty()) {
            boolean cut = items.size() > choices.size();
            String label = cut ? "Scene (the first " + Modals.MAX_OPTIONS + ")" : "Scene";
            Modal.Builder form = Modal.create(LocalModals.id(SCENE_VIEW, event), "View the scene")
                .addComponents(Modals.select(SCENE_FIELD, label, "The active scene", choices, false));
            // The select holds 25 scenes. A world with more gets a name field for the others.
            if (cut) {
                form.addComponents(Modals.field(SCENE_NAME_FIELD, "Or type the scene name",
                    TextInputStyle.SHORT, false, 100));
            }
            Modal modal = form.build();
            if (event.replyModal(modal)) return;
        }
        scenes.showScene(event, null);
    }

    /** The scenes as select options, the active scene first, cut at the select limit. */
    static List<Modals.Choice> sceneChoices(List<PickerItem> items) {
        List<PickerItem> ordered = new ArrayList<>(items);
        ordered.sort(Comparator.comparing(item -> !RelayPickerFeeds.ACTIVE_SCENE.equals(item.detail())));
        return ordered.stream().limit(Modals.MAX_OPTIONS)
            .map(item -> Modals.Choice.of(item.id(), item.label(), item.detail()))
            .toList();
    }

    /** Answers the View the scene form. */
    public void handleModal(BotModalInteraction event) {
        if (!SCENE_VIEW.equals(LocalModals.actionId(event.getModalId()))) return;
        LocalModals.acknowledge(event);
        BotInteraction as = SyntheticInteraction.from(event).ephemeral().build();
        String sceneId = event.getValue(SCENE_FIELD);
        String typed = event.getValue(SCENE_NAME_FIELD);
        if ((sceneId == null || sceneId.isBlank()) && typed != null && !typed.isBlank()) {
            Optional<GuildConfig> guild = guildCtx.resolve(as);
            if (guild.isEmpty()) return;
            List<PickerItem> items = feeds.items(RelayPickerFeeds.SCENES, hubs.context(as, guild.get()));
            sceneId = sceneByName(items, typed);
            if (sceneId == null) {
                // A read that fails gives an empty list. The typed name is then possibly correct.
                as.getHook().sendEphemeral(EmbedFactory.error("View the scene", items.isEmpty()
                    ? "The bot could not read the scene list of the world. Try again in a moment."
                    : "No scene matches `" + typed.strip() + "`, or more than one does. Type the full name."));
                return;
            }
        }
        scenes.showScene(as, sceneId);
    }

    /** The id of the scene with this name: an exact match first, else the one scene that contains it. */
    static String sceneByName(List<PickerItem> items, String typed) {
        String want = typed.strip().toLowerCase(java.util.Locale.ROOT);
        List<PickerItem> partial = new ArrayList<>();
        for (PickerItem item : items) {
            String label = item.label() == null ? "" : item.label().toLowerCase(java.util.Locale.ROOT);
            if (label.equals(want)) return item.id();
            if (label.contains(want)) partial.add(item);
        }
        return partial.size() == 1 ? partial.get(0).id() : null;
    }

    // --------------------------------------------------------- pause / resume

    /**
     * Reads whether the game is paused, then hands the opposite route to the menu engine.
     *
     * <p>The engine runs the hidden entry, thus the executor tests the access level and the
     * scope again.
     *
     * <p>The role read and the world read are relay calls, and Discord gives a click 3
     * seconds to answer. The bot therefore acknowledges first, and the copy holds that
     * acknowledgement for the calls below.
     */
    private void togglePause(BotInteraction click) {
        BotInteraction event = SyntheticInteraction.from(click).ephemeral()
            .acknowledgeWith(() -> click.deferReply(true).queue()).build();
        event.deferReply(true).queue();
        if (!guildCtx.requireFoundryGm(event)) return;
        Optional<GuildConfig> guild = guildCtx.resolve(event);
        if (guild.isEmpty()) return;
        Optional<String> user = links.require(guild.get(), event);
        if (user.isEmpty()) return;
        JsonNode paused;
        try {
            paused = RelayJson.object(core.getWorldInfo(guild.get(), user.get())).path("paused");
        } catch (RuntimeException e) {
            fail(event, RelayText.reasonOr(e, "The bot could not read the world."));
            return;
        }
        if (!paused.isBoolean()) {
            fail(event, "The answer from the world does not say if the game is paused.");
            return;
        }
        hubs.openCapability(event, guild.get(), hubs.context(event, guild.get()),
            paused.asBoolean() ? RESUME_CAPABILITY : PAUSE_CAPABILITY);
    }

    private static void fail(BotInteraction event, String message) {
        event.getHook().sendEphemeral(EmbedFactory.error("Pause / Resume", message));
    }
}
