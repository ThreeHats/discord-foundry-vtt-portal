package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.AccessLevel;
import io.github.threehats.portal.capability.CallerLink;
import io.github.threehats.portal.capability.CapabilityOverlay;
import io.github.threehats.portal.capability.CapabilityRegistry;
import io.github.threehats.portal.capability.OverlayDocument;
import io.github.threehats.portal.capability.OverlayLoader;
import io.github.threehats.portal.capability.ParamOverlay;
import io.github.threehats.portal.capability.ParamSource;
import io.github.threehats.portal.capability.RenderKind;
import io.github.threehats.portal.interaction.TestBotButtonInteraction;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.interaction.TestBotSelectInteraction;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.MenuIds;
import io.github.threehats.portal.menu.MenuState;
import io.github.threehats.portal.menu.MenuStateCache;
import io.github.threehats.portal.menu.PickerItem;
import io.github.threehats.portal.menu.RegistryCatalog;
import io.github.threehats.portal.menu.feed.ChoiceListSource;
import io.github.threehats.portal.menu.feed.FixedFeeds;
import io.github.threehats.portal.menu.feed.RelayPickerFeeds;
import io.github.threehats.portal.menu.feed.WorldSystems;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.service.GuildContextService;
import net.dv8tion.jda.api.components.label.Label;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.components.textinput.TextInput;
import net.dv8tion.jda.api.modals.Modal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A form that is the first answer to a click waits a short time for its relay lists.
 *
 * <p>A multi select that gets no rows in time opens no form: the click gets its
 * acknowledgement, and the read that waits comes after it. A live choice list that is late
 * becomes a text field.
 */
class FirstFormReadTest {

    private static final String USER = "111111111111111111";
    private static final String GUILD = "900";
    private static final String MULTI = "post_add_to_encounter";
    private static final String CHOICE = "post_roll";
    private static final long WAIT_MILLIS = 150;
    private static final long TOO_LONG_MILLIS = 2000;
    private static final MenuContext GM = new MenuContext(GUILD, USER, "FoundryUser00001", true,
        "dnd5e", Set.of(), false);
    private static final List<PickerItem> TOKENS = List.of(
        PickerItem.of("Scene.s1.Token.a", "Goblin"), PickerItem.of("Scene.s1.Token.b", "Orc"));

    private final GuildConfig guild = new GuildConfig();
    private final CountDownLatch release = new CountDownLatch(1);
    private final List<Boolean> acknowledgedAtRead = new ArrayList<>();
    private BooleanSupplier acknowledged = () -> false;
    private boolean slowRelay;
    private HubNavigation hubs;
    private MenuStateCache cache;
    private RelayPickerFeeds feeds;
    private FoundryRelayClient relay;

    @BeforeEach
    void setUp() throws Exception {
        guild.guildId = GUILD;
        guild.clientId = "world-1";
        feeds = mock(RelayPickerFeeds.class);
        // The read with the time limit: it names the guild, thus it needs no database.
        when(feeds.items(eq(RelayPickerFeeds.SCENE_TOKENS), any(), any())).thenAnswer(call -> {
            waitForTheRelay();
            return TOKENS;
        });
        // The read with no time limit, which a screen makes after the acknowledgement.
        when(feeds.items(eq(RelayPickerFeeds.SCENE_TOKENS), any())).thenAnswer(call -> {
            acknowledgedAtRead.add(acknowledged.getAsBoolean());
            return TOKENS;
        });
        relay = mock(FoundryRelayClient.class);
        when(relay.get(any(), eq("/effects/list"), any())).thenAnswer(call -> {
            waitForTheRelay();
            return new ObjectMapper().readTree("{\"effects\":[{\"id\":\"prone\",\"name\":\"Prone\"}]}");
        });
        cache = new MenuStateCache();
        hubs = new HubNavigation();
        GuildContextService guildCtx = mock(GuildContextService.class);
        when(guildCtx.callerLink(any(), any(), anyBoolean()))
            .thenReturn(Optional.of(new CallerLink("FoundryUser00001", 4, true, true)));
        GuildConfigRepository guilds = mock(GuildConfigRepository.class);
        when(guilds.findByGuildId(GUILD)).thenReturn(Optional.of(guild));
        set("stateCache", cache);
        set("guildCtx", guildCtx);
        set("guilds", guilds);
        set("worldSystems", mock(WorldSystems.class));
        set("firstAnswer", FirstAnswerRead.of(WAIT_MILLIS));
        useTheOverlay();
    }

    @AfterEach
    void releaseTheRelay() {
        release.countDown();
    }

    private void waitForTheRelay() throws InterruptedException {
        if (slowRelay) {
            release.await(5, TimeUnit.SECONDS);
        }
    }

    private void set(String name, Object value) throws Exception {
        Field field = HubNavigation.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(hubs, value);
    }

    /** The real overlay, which has a multi select in "Add to the encounter". */
    private void useTheOverlay() throws Exception {
        CapabilityRegistry registry = CapabilityRegistry.of(OverlayLoader.fromClasspath());
        set("registry", registry);
        set("catalog", RegistryCatalog.of(registry, FixedFeeds.noLists(), feeds));
    }

    /** An overlay with one action whose form has a choice list that the relay holds. */
    private void useALiveChoiceList() throws Exception {
        CapabilityRegistry registry = CapabilityRegistry.of(new OverlayDocument(Map.of(
            CHOICE, new CapabilityOverlay(CHOICE, MenuHub.ROLL, "Dice", "Roll dice", AccessLevel.PLAYER, null,
                RenderKind.STATUS, Map.of("formula", new ParamOverlay("formula", ParamSource.CHOICE,
                    "Status", ChoiceListSource.STATUSES, null, null, false, false, List.of(), 0)))),
            Map.of()));
        set("registry", registry);
        set("catalog", RegistryCatalog.of(registry, ChoiceListSource.of(null, relay), feeds));
    }

    private TestBotButtonInteraction click(String componentId) {
        TestBotButtonInteraction click = new TestBotButtonInteraction(componentId, USER, GUILD, true);
        acknowledged = click::isAcknowledged;
        return click;
    }

    private TestBotButtonInteraction quickClick(MenuHub hub, String capabilityId) {
        String token = cache.put(USER, GUILD, MenuState.landing(hub));
        return click(MenuIds.withTail(MenuIds.QUICK, token, capabilityId));
    }

    private static Object firstField(Modal modal) {
        return assertInstanceOf(Label.class, modal.getComponents().get(0)).getChild();
    }

    private long millisOf(Runnable call) {
        long start = System.nanoTime();
        call.run();
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    @Test
    void aMultiSelectWhoseRowsAreLateGetsTheAcknowledgementAndNoWait() {
        slowRelay = true;
        TestBotButtonInteraction click = quickClick(MenuHub.ENCOUNTER, MULTI);

        long took = millisOf(() -> hubs.button(click));

        assertTrue(took < TOO_LONG_MILLIS, "the click waited " + took + " ms");
        assertEquals("deferEdit", click.getFirstAnswer());
        assertNull(click.getCapturedModal());
        assertFalse(acknowledgedAtRead.contains(false), "a read with no time limit came before the acknowledgement");
        assertFalse(click.getCapturedV2Components().isEmpty(), "the form screen has the button that opens the form");
        assertTrue(texts(click).contains(io.github.threehats.portal.format.Texts.FORM_ROWS_LATE),
            "the form screen says why the form did not open");
    }

    private static String texts(TestBotButtonInteraction click) {
        StringBuilder all = new StringBuilder();
        for (Object top : click.getCapturedV2Components()) {
            if (!(top instanceof net.dv8tion.jda.api.components.container.Container container)) continue;
            for (Object child : container.getComponents()) {
                if (child instanceof net.dv8tion.jda.api.components.textdisplay.TextDisplay text) {
                    all.append(text.getContent()).append('\n');
                }
            }
        }
        return all.toString();
    }

    @Test
    void aMultiSelectWhoseRowsAreInTimeOpensTheFormWithTheRows() {
        TestBotButtonInteraction click = quickClick(MenuHub.ENCOUNTER, MULTI);

        hubs.button(click);

        assertEquals("modal", click.getFirstAnswer());
        StringSelectMenu select = assertInstanceOf(StringSelectMenu.class, firstField(click.getCapturedModal()));
        assertEquals(2, select.getOptions().size());
        verify(feeds, never()).items(any(), any());
    }

    @Test
    void theOpenFormButtonFollowsTheSameRule() {
        slowRelay = true;
        String token = cache.put(USER, GUILD, MenuState.landing(MenuHub.ENCOUNTER).toCapability(MULTI, null));
        TestBotButtonInteraction click = click(MenuIds.of(MenuIds.OPEN, token));

        long took = millisOf(() -> hubs.button(click));

        assertTrue(took < TOO_LONG_MILLIS, "the click waited " + took + " ms");
        assertEquals("deferEdit", click.getFirstAnswer());
        assertFalse(acknowledgedAtRead.contains(false), "a read with no time limit came before the acknowledgement");
    }

    @Test
    void theEditValuesButtonFollowsTheSameRule() {
        slowRelay = true;
        String token = cache.put(USER, GUILD, MenuState.landing(MenuHub.ENCOUNTER).toCapability(MULTI, null));
        TestBotButtonInteraction click = click(MenuIds.of(MenuIds.EDIT, token));

        long took = millisOf(() -> hubs.button(click));

        assertTrue(took < TOO_LONG_MILLIS, "the click waited " + took + " ms");
        assertEquals("deferEdit", click.getFirstAnswer());
        assertFalse(acknowledgedAtRead.contains(false), "a read with no time limit came before the acknowledgement");
    }

    @Test
    void aRowOfTheActionListFollowsTheSameRule() {
        slowRelay = true;
        String token = cache.put(USER, GUILD, MenuState.landing(MenuHub.ENCOUNTER).toGroup("Tokens", null));
        TestBotSelectInteraction pick = new TestBotSelectInteraction(
            MenuIds.of(MenuIds.CAPABILITY, token), List.of(MULTI), USER, GUILD, true);
        acknowledged = pick::isAcknowledged;

        long took = millisOf(() -> hubs.select(pick));

        assertTrue(took < TOO_LONG_MILLIS, "the choice waited " + took + " ms");
        assertEquals("deferEdit", pick.getFirstAnswer());
        assertFalse(acknowledgedAtRead.contains(false), "a read with no time limit came before the acknowledgement");
    }

    @Test
    void aCommandFollowsTheSameRule() {
        slowRelay = true;
        TestBotInteraction event = new TestBotInteraction("do", USER, GUILD, true, Map.of());
        acknowledged = event::isAcknowledged;

        long took = millisOf(() -> hubs.openCapability(event, guild, GM, MULTI));

        assertTrue(took < TOO_LONG_MILLIS, "the command waited " + took + " ms");
        assertTrue(event.isAcknowledged());
        assertNull(event.getCapturedModal());
        assertFalse(acknowledgedAtRead.contains(false), "a read with no time limit came before the acknowledgement");
    }

    @Test
    void aLiveChoiceListThatIsLateBecomesATextField() throws Exception {
        useALiveChoiceList();
        slowRelay = true;
        TestBotButtonInteraction click = quickClick(MenuHub.ROLL, CHOICE);

        long took = millisOf(() -> hubs.button(click));

        assertTrue(took < TOO_LONG_MILLIS, "the click waited " + took + " ms");
        assertEquals("modal", click.getFirstAnswer());
        assertInstanceOf(TextInput.class, firstField(click.getCapturedModal()));
        verify(relay, times(1)).get(any(), eq("/effects/list"), any());
    }

    @Test
    void aLiveChoiceListThatIsInTimeIsASelect() throws Exception {
        useALiveChoiceList();
        TestBotButtonInteraction click = quickClick(MenuHub.ROLL, CHOICE);

        hubs.button(click);

        assertEquals("modal", click.getFirstAnswer());
        StringSelectMenu select = assertInstanceOf(StringSelectMenu.class, firstField(click.getCapturedModal()));
        assertNotNull(select.getOptions().get(0));
        assertEquals("prone", select.getOptions().get(0).getValue());
    }
}
