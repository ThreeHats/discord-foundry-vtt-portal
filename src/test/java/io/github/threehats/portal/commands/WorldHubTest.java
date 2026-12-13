package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.capability.CapabilityExecutor;
import io.github.threehats.portal.capability.CapabilityOverlay;
import io.github.threehats.portal.capability.CapabilityRegistry;
import io.github.threehats.portal.capability.CapabilityResult;
import io.github.threehats.portal.capability.OverlayDocument;
import io.github.threehats.portal.capability.RenderKind;
import io.github.threehats.portal.format.Modals;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.MenuStateCache;
import io.github.threehats.portal.menu.Navigator;
import io.github.threehats.portal.menu.PickerItem;
import io.github.threehats.portal.menu.RegistryCatalog;
import io.github.threehats.portal.menu.feed.RelayPickerFeeds;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Proves the landing block of {@link WorldHub}, the scene pick and the Pause / Resume toggle. */
class WorldHubTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String FOUNDRY_USER = "FoundryUser00001";
    private static final MenuContext GM = new MenuContext("900", "111111111111111111", FOUNDRY_USER, true,
        "dnd5e", Set.of(), false);

    private WorldHub hub;
    private GuildConfig guild;
    private TestBotInteraction event;

    @BeforeEach
    void setUp() {
        hub = new WorldHub();
        hub.hubs = mock(HubNavigation.class);
        hub.guildCtx = mock(GuildContextService.class);
        hub.links = mock(LinkLookup.class);
        hub.core = mock(FoundryCoreClient.class);
        hub.feeds = mock(RelayPickerFeeds.class);
        hub.scenes = mock(SceneCommands.class);
        hub.firstAnswer = FirstAnswerRead.of(2000);
        when(hub.hubs.context(any(), any())).thenReturn(GM);
        guild = new GuildConfig();
        guild.guildId = "900";
        event = new TestBotInteraction("world", "111111111111111111", "900", true, Map.of());
        when(hub.guildCtx.requireFoundryGm(any(BotInteraction.class))).thenReturn(true);
        when(hub.guildCtx.resolve(any())).thenReturn(Optional.of(guild));
        when(hub.links.require(eq(guild), any())).thenReturn(Optional.of(FOUNDRY_USER));
    }

    @Test
    @DisplayName("the active scene leads the scene select")
    void activeSceneComesFirst() {
        List<Modals.Choice> choices = WorldHub.sceneChoices(List.of(
            PickerItem.of("s1", "Road"),
            PickerItem.of("s2", "Tavern", RelayPickerFeeds.ACTIVE_SCENE),
            PickerItem.of("s3", "Cave")));

        assertEquals(List.of("s2", "s1", "s3"), choices.stream().map(Modals.Choice::value).toList());
    }

    @Test
    @DisplayName("the scene select holds no more options than Discord takes")
    void sceneSelectStopsAtTheLimit() {
        List<PickerItem> many = new ArrayList<>();
        IntStream.range(0, 40).forEach(i -> many.add(PickerItem.of("s" + i, "Scene " + i)));
        many.add(PickerItem.of("active", "Arena", RelayPickerFeeds.ACTIVE_SCENE));

        List<Modals.Choice> choices = WorldHub.sceneChoices(many);

        assertEquals(Modals.MAX_OPTIONS, choices.size());
        assertEquals("active", choices.get(0).value());
    }

    @Test
    @DisplayName("View the scene opens the form with the scenes of the world")
    void sceneFormHoldsTheScenes() {
        when(hub.feeds.items(RelayPickerFeeds.SCENES, GM, guild)).thenReturn(List.of(PickerItem.of("s1", "Road")));

        hub.runLocal(event, WorldHub.SCENE_VIEW);

        assertEquals("View the scene", event.getCapturedModal().getTitle());
        verify(hub.scenes, never()).showScene(any(), any());
    }

    @Test
    @DisplayName("the name field shows only when the select does not hold each scene")
    void nameFieldOnlyForACutList() {
        when(hub.feeds.items(RelayPickerFeeds.SCENES, GM, guild)).thenReturn(scenes(Modals.MAX_OPTIONS));
        hub.runLocal(event, WorldHub.SCENE_VIEW);
        assertEquals(List.of("Scene"), labels(event));

        TestBotInteraction second = new TestBotInteraction("world", "111111111111111111", "900", true, Map.of());
        when(hub.feeds.items(RelayPickerFeeds.SCENES, GM, guild)).thenReturn(scenes(Modals.MAX_OPTIONS + 1));
        hub.runLocal(second, WorldHub.SCENE_VIEW);
        assertEquals(List.of("Scene (the first 25)", "Or type the scene name"), labels(second));
    }

    private static List<PickerItem> scenes(int count) {
        return IntStream.range(0, count).mapToObj(i -> PickerItem.of("s" + i, "Scene " + i)).toList();
    }

    private static List<String> labels(TestBotInteraction form) {
        return form.getCapturedModal().getComponents().stream()
            .map(c -> ((net.dv8tion.jda.api.components.label.Label) c).getLabel()).toList();
    }

    @Test
    @DisplayName("a scene list that is late does not hold the first answer: the form has the name field alone")
    void lateSceneListOpensTheFormWithTheNameField() {
        hub.firstAnswer = FirstAnswerRead.of(50);
        when(hub.feeds.items(RelayPickerFeeds.SCENES, GM, guild)).thenAnswer(call -> {
            Thread.sleep(1500);
            return List.of(PickerItem.of("s1", "Road"));
        });

        long start = System.nanoTime();
        hub.runLocal(event, WorldHub.SCENE_VIEW);
        long waited = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertTrue(waited < 1200, "the click waited " + waited + " ms");
        assertEquals(List.of("Scene name (empty for the active scene)"), labels(event));
        verify(hub.scenes, never()).showScene(any(), any());
    }

    private io.github.threehats.portal.interaction.TestBotModalInteraction typedScene(String name) {
        hub.firstAnswer = FirstAnswerRead.of(0);
        hub.runLocal(event, WorldHub.SCENE_VIEW);
        return new io.github.threehats.portal.interaction.TestBotModalInteraction(
            event.getCapturedModal().getId(), Map.of(WorldHub.SCENE_NAME_FIELD, name),
            "111111111111111111", "900", true);
    }

    @Test
    @DisplayName("a typed scene name with a scene list that the bot could not read does not get 'No scene matches'")
    void aTypedNameWithNoSceneListSaysThatTheListIsMissing() {
        when(hub.feeds.items(eq(RelayPickerFeeds.SCENES), any())).thenReturn(List.of());
        io.github.threehats.portal.interaction.TestBotModalInteraction form = typedScene("Road");

        hub.handleModal(form);

        assertEquals(1, form.getCapturedEmbeds().size());
        assertEquals("The bot could not read the scene list of the world. Try again in a moment.",
            form.getCapturedEmbeds().get(0).getDescription());
        verify(hub.scenes, never()).showScene(any(), any());
    }

    @Test
    @DisplayName("a typed scene name that no scene of the list has gets 'No scene matches'")
    void aTypedNameThatNoSceneHasSaysSo() {
        when(hub.feeds.items(eq(RelayPickerFeeds.SCENES), any())).thenReturn(List.of(PickerItem.of("s1", "Road")));
        io.github.threehats.portal.interaction.TestBotModalInteraction form = typedScene("Cave");

        hub.handleModal(form);

        assertTrue(form.getCapturedEmbeds().get(0).getDescription().startsWith("No scene matches `Cave`"));
    }

    @Test
    @DisplayName("a world that lists no scene gets the active scene at once")
    void noSceneSendsTheActiveScene() {
        when(hub.feeds.items(RelayPickerFeeds.SCENES, GM, guild)).thenReturn(List.of());

        hub.runLocal(event, WorldHub.SCENE_VIEW);

        assertEquals(null, event.getCapturedModal());
        verify(hub.scenes).showScene(event, null);
    }

    @Test
    @DisplayName("a late scene list on an interaction that takes no modal sends the active scene")
    void lateSceneListWithNoModalSendsTheActiveScene() {
        hub.firstAnswer = FirstAnswerRead.of(50);
        when(hub.feeds.items(RelayPickerFeeds.SCENES, GM, guild)).thenAnswer(call -> {
            Thread.sleep(1500);
            return List.of(PickerItem.of("s1", "Road"));
        });
        TestBotInteraction noModal = new TestBotInteraction("world", "111111111111111111", "900", true, Map.of()) {
            @Override
            public boolean replyModal(net.dv8tion.jda.api.modals.Modal modal) {
                return false;
            }
        };

        hub.runLocal(noModal, WorldHub.SCENE_VIEW);

        verify(hub.scenes).showScene(noModal, null);
    }

    @Test
    @DisplayName("a paused game gets Resume")
    void pausedGameResumes() throws Exception {
        when(hub.core.getWorldInfo(guild, FOUNDRY_USER))
            .thenReturn(MAPPER.readTree("{\"data\":{\"paused\":true}}"));

        hub.runLocal(event, WorldHub.PAUSE);

        verify(hub.hubs).openCapability(any(), eq(guild), any(), eq(WorldHub.RESUME_CAPABILITY));
    }

    @Test
    @DisplayName("a running game gets Pause")
    void runningGamePauses() throws Exception {
        when(hub.core.getWorldInfo(guild, FOUNDRY_USER))
            .thenReturn(MAPPER.readTree("{\"data\":{\"paused\":false}}"));

        hub.runLocal(event, WorldHub.PAUSE);

        verify(hub.hubs).openCapability(any(), eq(guild), any(), eq(WorldHub.PAUSE_CAPABILITY));
    }

    @Test
    @DisplayName("an answer with no paused state runs neither route")
    void unknownStateRunsNothing() throws Exception {
        when(hub.core.getWorldInfo(guild, FOUNDRY_USER)).thenReturn(MAPPER.readTree("{\"data\":{}}"));

        hub.runLocal(event, WorldHub.PAUSE);

        verify(hub.hubs, never()).openCapability(any(), any(), any(), anyString());
    }

    @Test
    @DisplayName("a reader who is not a GM reads no world state")
    void playerIsRefused() {
        when(hub.guildCtx.requireFoundryGm(any(BotInteraction.class))).thenReturn(false);

        hub.runLocal(event, WorldHub.PAUSE);

        assertEquals(Boolean.TRUE, event.getDeferredEphemeral(), "the click is acknowledged before the role read");
        verify(hub.core, never()).getWorldInfo(any(), any());
        verify(hub.hubs, never()).openCapability(any(), any(), any(), anyString());
    }

    @Test
    @DisplayName("a click on Pause / Resume gets the result as a private message, and the panel stays")
    void clickGetsAFollowUp() throws Exception {
        TestBotInteraction click = new TestBotInteraction("world", "111111111111111111", "900", true, Map.of()) {
            @Override
            public boolean fromComponent() { return true; }
        };

        pauseNavigation().openCapability(click, guild, GM, WorldHub.PAUSE_CAPABILITY);

        assertEquals(1, click.getCapturedEmbeds().size());
        assertTrue(click.getCapturedEditedEmbeds().isEmpty(), "an embed edit of the V2 panel fails");
    }

    @Test
    @DisplayName("a command fills its deferred reply with the pause result")
    void commandFillsItsReply() throws Exception {
        pauseNavigation().openCapability(event, guild, GM, WorldHub.PAUSE_CAPABILITY);

        assertEquals(1, event.getCapturedEditedEmbeds().size());
        assertTrue(event.getCapturedEmbeds().isEmpty());
    }

    /** A real menu engine that knows the pause route, with an executor that answers at once. */
    private static HubNavigation pauseNavigation() throws Exception {
        CapabilityRegistry registry = CapabilityRegistry.of(new OverlayDocument(Map.of(
            WorldHub.PAUSE_CAPABILITY, new CapabilityOverlay(WorldHub.PAUSE_CAPABILITY, MenuHub.WORLD, "Game",
                "Pause the game", AccessLevel.GM, null, RenderKind.STATUS, Map.of(), null)), Map.of()));
        CapabilityExecutor executor = mock(CapabilityExecutor.class);
        when(executor.execute(any())).thenReturn(CapabilityResult.ofJson(WorldHub.PAUSE_CAPABILITY,
            RenderKind.STATUS, MAPPER.readTree("{\"paused\":true}")));
        HubNavigation hubs = new HubNavigation();
        set(hubs, "stateCache", new MenuStateCache());
        set(hubs, "registry", registry);
        set(hubs, "catalog", RegistryCatalog.of(registry, null, null));
        set(hubs, "executor", executor);
        set(hubs, "guildCtx", mock(GuildContextService.class));
        return hubs;
    }

    private static void set(HubNavigation hubs, String name, Object value) throws Exception {
        Field field = HubNavigation.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(hubs, value);
    }

    @Test
    @DisplayName("a player gets the scene view and the edits, and a GM also gets the GM row")
    void blockShowsTheControlsOfTheReader() {
        MenuContext player = new MenuContext("900", "1", "f1", false, "dnd5e", Set.of());
        MenuContext gm = new MenuContext("900", "1", "f1", true, "dnd5e", Set.of());

        assertEquals(List.of(List.of("world:sceneview", "world:qe:rename", "world:qe:image")),
            rows(hub.block(guild, player)));
        assertEquals(List.of(List.of("world:sceneview", "world:qe:rename", "world:qe:image"),
                List.of("world:mapscene", "world:qe:owner", "world:pause")),
            rows(hub.block(guild, gm)));
    }

    private static List<List<String>> rows(Navigator.LandingSource.Lead lead) {
        return lead.children().stream().filter(ActionRow.class::isInstance)
            .map(row -> ((ActionRow) row).getButtons().stream().map(Button::getCustomId).toList())
            .toList();
    }
}
