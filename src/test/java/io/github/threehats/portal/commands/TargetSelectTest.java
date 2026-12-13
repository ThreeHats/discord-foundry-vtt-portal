package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.interaction.BotInteraction;
import io.github.threehats.portal.interaction.TestBotSelectInteraction;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.PickerItem;
import io.github.threehats.portal.menu.feed.RelayPickerFeeds;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryEncounterClient;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import net.dv8tion.jda.api.components.Component;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.container.Container;
import net.dv8tion.jda.api.components.selections.SelectOption;
import net.dv8tion.jda.api.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The target select of the {@code /encounter} panel. */
class TargetSelectTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String GUILD = "900";
    private static final String USER = "111111111111111111";
    private static final String FOUNDRY_USER = "f1";

    private final GuildConfig guild = new GuildConfig();
    private final MenuContext player = new MenuContext(GUILD, USER, FOUNDRY_USER, false, "dnd5e", Set.of(), false);
    private EncounterCommands panel;
    private FoundryCoreClient core;
    private RelayPickerFeeds feeds;
    private HubNavigation hubs;

    @BeforeEach
    void setUp() throws Exception {
        guild.guildId = GUILD;
        GuildContextService guildCtx = mock(GuildContextService.class);
        when(guildCtx.resolve(any(BotInteraction.class))).thenReturn(Optional.of(guild));
        LinkLookup links = mock(LinkLookup.class);
        when(links.require(eq(guild), any(BotInteraction.class))).thenReturn(Optional.of(FOUNDRY_USER));
        FoundryEncounterClient encounters = mock(FoundryEncounterClient.class);
        when(encounters.listEncounters(eq(guild), any())).thenReturn(MAPPER.readTree("{\"encounters\": []}"));
        core = mock(FoundryCoreClient.class);
        when(core.getTargets(guild, FOUNDRY_USER)).thenReturn(MAPPER.createArrayNode());
        feeds = mock(RelayPickerFeeds.class);
        hubs = mock(HubNavigation.class);

        panel = new EncounterCommands();
        set("guildCtx", guildCtx);
        set("links", links);
        set("encounterClient", encounters);
        set("coreClient", core);
        set("feeds", feeds);
        set("hubs", hubs);
    }

    private void set(String name, Object value) throws Exception {
        Field field = EncounterCommands.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(panel, value);
    }

    private static TestBotSelectInteraction pick(List<String> values) {
        return new TestBotSelectInteraction(EncounterCommands.TARGETS + "enc1", values, USER, GUILD, false);
    }

    @Test
    void aPickSetsTheTargetsOfTheLinkedUser() {
        panel.handleTargetSelect(pick(List.of("Scene.s.Token.a", "Scene.s.Token.b")));

        verify(core).putTargets(guild, List.of("Scene.s.Token.a", "Scene.s.Token.b"), FOUNDRY_USER);
        verify(core, never()).clearTargets(any(), any());
        verify(hubs).refresh(any(), eq(MenuHub.ENCOUNTER));
    }

    @Test
    void anEmptyPickClearsTheTargetsOfTheLinkedUser() {
        panel.handleTargetSelect(pick(List.of()));

        verify(core).clearTargets(guild, FOUNDRY_USER);
        verify(core, never()).putTargets(any(), any(), any());
        verify(hubs).refresh(any(), eq(MenuHub.ENCOUNTER));
    }

    @Test
    void moreTokensOpensThePagedPickerAndSendsNoRelayCall() {
        panel.handleTargetSelect(pick(List.of("Scene.s.Token.a", EncounterCommands.MORE_TOKENS)));

        verify(hubs).openPick(any(), eq(EncounterCommands.PUT_TARGETS), eq("uuids"));
        verifyNoInteractions(core);
    }

    @Test
    void thirtyTokensGiveTwentyFourRowsAndMoreTokens() {
        List<PickerItem> tokens = new ArrayList<>();
        for (int i = 1; i <= 30; i++) tokens.add(PickerItem.of("Scene.s.Token.t" + i, "Token " + i));

        StringSelectMenu select = select(EncounterCommands.targetSection(tokens, Set.of(), "enc1"));

        assertEquals(25, select.getOptions().size());
        assertEquals("Scene.s.Token.t24", select.getOptions().get(23).getValue());
        assertEquals("More tokens…", select.getOptions().get(24).getLabel());
        assertEquals(EncounterCommands.MORE_TOKENS, select.getOptions().get(24).getValue());
        assertEquals(0, select.getMinValues());
        assertEquals(25, select.getMaxValues());
    }

    @Test
    void theLineNamesTheTargetsAndTheSelectShowsThemFirstAndSelected() {
        List<PickerItem> tokens = List.of(
            PickerItem.of("Scene.s.Token.w", "Wolf"),
            PickerItem.of("Scene.s.Token.g1", "Goblin"),
            PickerItem.of("Scene.s.Token.g2", "Goblin"));

        List<Component> view = flatten(EncounterCommands.targetSection(
            tokens, Set.of("Scene.s.Token.g1", "Scene.s.Token.g2"), "enc1"));

        assertEquals(List.of("Targets: Goblin, Goblin (2)"), texts(view));
        StringSelectMenu select = select(view);
        assertEquals(EncounterCommands.TARGETS + "enc1", select.getCustomId());
        assertEquals(List.of("Goblin", "Goblin (2)", "Wolf"),
            select.getOptions().stream().map(SelectOption::getLabel).toList());
        assertEquals(List.of(true, true, false),
            select.getOptions().stream().map(SelectOption::isDefault).toList());
        assertEquals(3, select.getMaxValues());
    }

    @Test
    void aSceneWithNoVisibleTokenShowsTheLineAndNoSelect() {
        when(feeds.items(RelayPickerFeeds.SCENE_TOKENS, player)).thenReturn(List.of());

        List<Component> view = flatten(panel.block(guild, player).children());

        assertTrue(texts(view).contains(EncounterCommands.NO_TOKENS));
        assertTrue(view.stream().noneMatch(StringSelectMenu.class::isInstance));
    }

    @Test
    void thePanelDrawsTheTargetsOfThePlayer() throws Exception {
        when(feeds.items(RelayPickerFeeds.SCENE_TOKENS, player))
            .thenReturn(List.of(PickerItem.of("Scene.s.Token.g1", "Goblin")));
        when(core.getTargets(guild, FOUNDRY_USER))
            .thenReturn(MAPPER.readTree("[{\"tokenUuid\": \"Scene.s.Token.g1\", \"name\": \"Goblin\"}]"));

        List<Component> view = flatten(panel.block(guild, player).children());

        assertTrue(texts(view).contains("Targets: Goblin"));
        assertTrue(select(view).getOptions().get(0).isDefault());
    }

    private static StringSelectMenu select(List<? extends Component> components) {
        return flatten(components).stream().filter(StringSelectMenu.class::isInstance)
            .map(StringSelectMenu.class::cast).findFirst().orElseThrow();
    }

    private static List<Component> flatten(List<? extends Component> components) {
        List<Component> out = new ArrayList<>();
        for (Component component : components) {
            out.add(component);
            if (component instanceof Container container) out.addAll(flatten(container.getComponents()));
            if (component instanceof ActionRow row) out.addAll(flatten(row.getComponents()));
        }
        return out;
    }

    private static List<String> texts(List<Component> components) {
        return components.stream().filter(TextDisplay.class::isInstance)
            .map(c -> ((TextDisplay) c).getContent()).toList();
    }
}
