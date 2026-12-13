package io.github.threehats.portal.commands;

import io.github.threehats.portal.capability.CallerLink;
import io.github.threehats.portal.capability.CapabilityRegistry;
import io.github.threehats.portal.capability.FieldKind;
import io.github.threehats.portal.capability.OverlayLoader;
import io.github.threehats.portal.interaction.TestBotButtonInteraction;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.interaction.TestBotSelectInteraction;
import io.github.threehats.portal.menu.CapabilityView;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.MenuIds;
import io.github.threehats.portal.menu.MenuState;
import io.github.threehats.portal.menu.MenuStateCache;
import io.github.threehats.portal.menu.RegistryCatalog;
import io.github.threehats.portal.menu.feed.FixedFeeds;
import io.github.threehats.portal.menu.feed.RelayPickerFeeds;
import io.github.threehats.portal.menu.feed.WorldSystems;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.service.GuildContextService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A capability that starts on a picker gets its acknowledgement before the bot reads the list. */
class AcknowledgeOrderTest {

    private static final CapabilityRegistry REGISTRY = CapabilityRegistry.of(OverlayLoader.fromClasspath());
    private static final String USER = "111111111111111111";
    private static final String GUILD = "900";
    private static final MenuContext GM = new MenuContext(GUILD, USER, "FoundryUser00001", true,
        "dnd5e", Set.of(), false);

    private final GuildConfig guild = new GuildConfig();
    private final List<Boolean> acknowledgedAtRead = new ArrayList<>();
    private BooleanSupplier acknowledged = () -> false;
    private HubNavigation hubs;
    private MenuStateCache cache;
    private RegistryCatalog catalog;

    @BeforeEach
    void setUp() throws Exception {
        guild.guildId = GUILD;
        RelayPickerFeeds feeds = mock(RelayPickerFeeds.class);
        when(feeds.items(any(), any())).thenAnswer(call -> {
            acknowledgedAtRead.add(acknowledged.getAsBoolean());
            return List.of();
        });
        cache = new MenuStateCache();
        catalog = RegistryCatalog.of(REGISTRY, FixedFeeds.noLists(), feeds);
        GuildContextService guildCtx = mock(GuildContextService.class);
        when(guildCtx.callerLink(any(), any(), anyBoolean()))
            .thenReturn(Optional.of(new CallerLink("FoundryUser00001", 4, true, true)));
        GuildConfigRepository guilds = mock(GuildConfigRepository.class);
        when(guilds.findByGuildId(GUILD)).thenReturn(Optional.of(guild));
        hubs = new HubNavigation();
        set("stateCache", cache);
        set("registry", REGISTRY);
        set("catalog", catalog);
        set("guildCtx", guildCtx);
        set("guilds", guilds);
        set("worldSystems", mock(WorldSystems.class));
    }

    private void set(String name, Object value) throws Exception {
        Field field = HubNavigation.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(hubs, value);
    }

    /** A capability with a picker step and no confirm step, which thus draws a picker screen first. */
    private CapabilityView withPicker() {
        return catalog.all(GM).stream()
            .filter(view -> !view.access().requiresConfirm())
            .filter(view -> !REGISTRY.find(view.id()).plan().pickers().isEmpty())
            .findFirst().orElseThrow();
    }

    /** A capability that one modal of text inputs fills. */
    private CapabilityView withModalOnly() {
        return catalog.all(GM).stream()
            .filter(catalog::mayStartWithModal)
            .filter(view -> REGISTRY.find(view.id()).plan().fields().stream()
                .allMatch(field -> field.kind() == FieldKind.TEXT))
            .findFirst().orElseThrow();
    }

    /** A click on the quick action button of one capability. The flag records the acknowledgement. */
    private TestBotButtonInteraction quickClick(CapabilityView cap, boolean[] deferred) {
        String token = cache.put(USER, GUILD, MenuState.landing(cap.hub()));
        return new TestBotButtonInteraction(MenuIds.withTail(MenuIds.QUICK, token, cap.id()), USER, GUILD, true) {
            @Override
            public void deferEdit() {
                deferred[0] = true;
            }
        };
    }

    @Test
    @DisplayName("a command acknowledges before the picker of its capability reads the list")
    void commandAcknowledgesBeforeTheListRead() {
        TestBotInteraction event = new TestBotInteraction("do", USER, GUILD, true, Map.of());
        acknowledged = event::isAcknowledged;

        hubs.openCapability(event, guild, GM, withPicker().id());

        assertFalse(acknowledgedAtRead.isEmpty(), "the picker screen must read its list");
        assertFalse(acknowledgedAtRead.contains(false), "a list read came before the acknowledgement");
        assertNull(event.getCapturedModal());
    }

    @Test
    @DisplayName("a command still opens the modal of a capability that one modal fills")
    void commandOpensTheModal() {
        TestBotInteraction event = new TestBotInteraction("do", USER, GUILD, true, Map.of());

        hubs.openCapability(event, guild, GM, withModalOnly().id());

        assertNotNull(event.getCapturedModal());
        assertFalse(event.isAcknowledged(), "a modal must be the first answer");
    }

    @Test
    @DisplayName("a quick action button acknowledges before the picker of its capability reads the list")
    void buttonAcknowledgesBeforeTheListRead() {
        boolean[] deferred = {false};
        TestBotButtonInteraction click = quickClick(withPicker(), deferred);
        acknowledged = () -> deferred[0];

        hubs.button(click);

        assertFalse(acknowledgedAtRead.isEmpty(), "the picker screen must read its list");
        assertFalse(acknowledgedAtRead.contains(false), "a list read came before the acknowledgement");
        assertNull(click.getCapturedModal());
        assertFalse(click.getCapturedV2Components().isEmpty(), "the picker screen replaces the panel");
    }

    @Test
    @DisplayName("a quick action button still opens the modal of a capability that one modal fills")
    void buttonOpensTheModal() {
        boolean[] deferred = {false};
        TestBotButtonInteraction click = quickClick(withModalOnly(), deferred);

        hubs.button(click);

        assertNotNull(click.getCapturedModal());
        assertFalse(deferred[0], "a modal must be the first answer");
        assertTrue(acknowledgedAtRead.isEmpty());
    }

    /** A choice of one capability in the action list of its group. */
    private TestBotSelectInteraction rowOf(CapabilityView cap) {
        String token = cache.put(USER, GUILD, MenuState.landing(cap.hub()).toGroup(cap.group(), null));
        TestBotSelectInteraction pick = new TestBotSelectInteraction(
            MenuIds.of(MenuIds.CAPABILITY, token), List.of(cap.id()), USER, GUILD, true);
        acknowledged = pick::isAcknowledged;
        return pick;
    }

    @Test
    @DisplayName("a row of the action list acknowledges before the picker of its capability reads the list")
    void rowAcknowledgesBeforeTheListRead() {
        TestBotSelectInteraction pick = rowOf(withPicker());

        hubs.select(pick);

        assertEquals("deferEdit", pick.getFirstAnswer());
        assertFalse(acknowledgedAtRead.isEmpty(), "the picker screen must read its list");
        assertFalse(acknowledgedAtRead.contains(false), "a list read came before the acknowledgement");
        assertNull(pick.getCapturedModal());
    }

    @Test
    @DisplayName("a row of the action list still opens the modal of a capability that one modal fills")
    void rowOpensTheModal() {
        TestBotSelectInteraction pick = rowOf(withModalOnly());

        hubs.select(pick);

        assertEquals("modal", pick.getFirstAnswer());
        assertNotNull(pick.getCapturedModal());
    }
}
