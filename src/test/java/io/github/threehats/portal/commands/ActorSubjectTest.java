package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.CapabilityExecutor;
import io.github.threehats.portal.capability.CapabilityRegistry;
import io.github.threehats.portal.capability.CapabilityRequest;
import io.github.threehats.portal.capability.CapabilityResult;
import io.github.threehats.portal.capability.OverlayLoader;
import io.github.threehats.portal.capability.ParamSource;
import io.github.threehats.portal.capability.RenderKind;
import io.github.threehats.portal.format.EmbedFactory;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.MenuIds;
import io.github.threehats.portal.menu.MenuState;
import io.github.threehats.portal.menu.MenuStateCache;
import io.github.threehats.portal.menu.PickerItem;
import io.github.threehats.portal.menu.RegistryCatalog;

import io.github.threehats.portal.menu.feed.FixedFeeds;
import io.github.threehats.portal.menu.feed.RelayPickerFeeds;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.ActiveActorService;
import io.github.threehats.portal.service.ActorLookupService;
import io.github.threehats.portal.service.GuildContextService;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A card of a call on the active character names that character. */
class ActorSubjectTest {

    private static final String USER = "100";
    private static final String ACTOR = "Actor.mira01";
    private static final CapabilityRegistry REGISTRY = CapabilityRegistry.of(OverlayLoader.fromClasspath());

    private final GuildConfig guild = new GuildConfig();
    private final MenuContext ctx = new MenuContext("1", USER, "foundry-user", false, "dnd5e", Set.of(), false);
    private HubNavigation hubs;
    private MenuStateCache cache;
    private CapabilityExecutor executor;
    private BotHook hook;
    private ActiveActorService activeActors;

    @BeforeEach
    void setUp() throws Exception {
        guild.guildId = "1";
        hubs = new HubNavigation();
        cache = new MenuStateCache();
        executor = mock(CapabilityExecutor.class);
        hook = mock(BotHook.class, RETURNS_DEEP_STUBS);
        activeActors = mock(ActiveActorService.class);
        when(activeActors.uuid(any(), any())).thenReturn(ACTOR);
        RelayPickerFeeds feeds = FixedFeeds.serving(RelayPickerFeeds.ACTORS,
                List.of(new PickerItem("Actor.other", "Bram", null), new PickerItem(ACTOR, "Mira", null)));
        set("stateCache", cache);
        set("registry", REGISTRY);
        set("catalog", RegistryCatalog.of(REGISTRY, null, feeds));
        set("executor", executor);
        set("guildCtx", mock(GuildContextService.class));
        set("activeActors", activeActors);
        ActorLookupService actorLookup = mock(ActorLookupService.class);
        when(actorLookup.noCharacter(any(), any())).thenReturn(EmbedFactory.noCharacter("Gamemaster"));
        set("actorLookup", actorLookup);
    }

    private void set(String name, Object value) throws Exception {
        Field field = HubNavigation.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(hubs, value);
    }

    @Test
    @DisplayName("the concentration card shows the name of the active character")
    void concentrationNamesTheActor() throws Exception {
        when(executor.execute(any())).thenReturn(CapabilityResult.ofJson("get_dnd5e_concentration",
                RenderKind.CONCENTRATION, new ObjectMapper().readTree(
                        "{\"actorUuid\":\"" + ACTOR + "\",\"isConcentrating\":false}")));
        String token = cache.put(USER, "1", MenuState.landing(MenuHub.SHEET)
                .toCapability("get_dnd5e_concentration", null));

        hubs.resultPage(MenuIds.of(MenuIds.RESULT_PAGE, token + ":0"), hook, ctx, guild);

        ArgumentCaptor<MessageEmbed> embed = ArgumentCaptor.forClass(MessageEmbed.class);
        verify(hook).editOriginal(anyList(), embed.capture());
        assertEquals("Mira", embed.getValue().getFields().stream()
                .filter(f -> "Actor".equals(f.getName())).map(MessageEmbed.Field::getValue)
                .findFirst().orElse(null));
    }

    @Test
    @DisplayName("a call on the character of a user with no character gives the no-character text")
    void noCharacter() throws Exception {
        when(activeActors.uuid(any(), any())).thenReturn(null);

        assertEquals(Texts.noCharacter("Gamemaster"), refusal());
    }

    @Test
    @DisplayName("a relay failure on the character lookup says that Foundry is unreachable")
    void unreachable() throws Exception {
        when(activeActors.uuid(any(), any())).thenThrow(new RelayException("timeout"));

        assertEquals(Texts.FOUNDRY_UNREACHABLE, refusal());
    }

    /** Runs a call that needs the character and returns the text of the refusal. */
    private String refusal() throws Exception {
        String token = cache.put(USER, "1", MenuState.landing(MenuHub.SHEET)
                .toCapability("get_effects", null));

        hubs.resultPage(MenuIds.of(MenuIds.RESULT_PAGE, token + ":0"), hook, ctx, guild);

        verify(executor, never()).execute(any());
        ArgumentCaptor<MessageEmbed> embed = ArgumentCaptor.forClass(MessageEmbed.class);
        verify(hook).editOriginal(anyList(), embed.capture());
        return embed.getValue().getDescription();
    }

    @Test
    @DisplayName("a stored value cannot replace the character of the user")
    void aStoredValueDoesNotReplaceTheCharacter() throws Exception {
        String parameter = REGISTRY.find("get_effects").plan().context().stream()
                .filter(param -> param.from() == ParamSource.ACTIVE_ACTOR)
                .findFirst().orElseThrow().name();
        when(executor.execute(any())).thenReturn(CapabilityResult.ofJson("get_effects",
                RenderKind.RAW, new ObjectMapper().readTree("{}")));
        String token = cache.put(USER, "1", MenuState.landing(MenuHub.SHEET)
                .toCapability("get_effects", null).withParam(parameter, "Actor.other"));

        hubs.resultPage(MenuIds.of(MenuIds.RESULT_PAGE, token + ":0"), hook, ctx, guild);

        ArgumentCaptor<CapabilityRequest> request = ArgumentCaptor.forClass(CapabilityRequest.class);
        verify(executor).execute(request.capture());
        assertEquals(ACTOR, request.getValue().values().get(parameter));
    }
}
