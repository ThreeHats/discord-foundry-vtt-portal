package io.github.threehats.portal.commands;

import io.github.threehats.portal.capability.CapabilityException;
import io.github.threehats.portal.capability.CapabilityExecutor;
import io.github.threehats.portal.capability.CapabilityRegistry;
import io.github.threehats.portal.capability.CapabilityRequest;
import io.github.threehats.portal.capability.OverlayLoader;
import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.MenuIds;
import io.github.threehats.portal.menu.MenuState;
import io.github.threehats.portal.menu.MenuStateCache;
import io.github.threehats.portal.menu.RegistryCatalog;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.service.GuildContextService;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The next-page control of a list answer runs only a stored, visible read. */
class ResultPageTest {

    private static final String USER = "100";
    private static final CapabilityRegistry REGISTRY = CapabilityRegistry.of(OverlayLoader.fromClasspath());

    private final GuildConfig guild = new GuildConfig();
    private final MenuContext ctx = new MenuContext("1", USER, "foundry-user", false, null, Set.of(), false);
    private HubNavigation hubs;
    private MenuStateCache cache;
    private CapabilityExecutor executor;
    private BotHook hook;

    @BeforeEach
    void setUp() throws Exception {
        hubs = new HubNavigation();
        cache = new MenuStateCache();
        executor = mock(CapabilityExecutor.class);
        hook = mock(BotHook.class, RETURNS_DEEP_STUBS);
        set("stateCache", cache);
        set("registry", REGISTRY);
        set("catalog", RegistryCatalog.of(REGISTRY, null, null));
        set("executor", executor);
        set("guildCtx", mock(GuildContextService.class));
    }

    private void set(String name, Object value) throws Exception {
        Field field = HubNavigation.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(hubs, value);
    }

    private String pageId(MenuHub hub, String capabilityId, String page) {
        String token = cache.put(USER, "1", MenuState.landing(hub).toCapability(capabilityId, null));
        return MenuIds.of(MenuIds.RESULT_PAGE, token + ":" + page);
    }

    @Test
    @DisplayName("a list from a POST does not run again")
    void aPostListDoesNotRunAgain() {
        hubs.resultPage(pageId(MenuHub.WORLD, "post_filter", "1"), hook, ctx, guild);

        verify(executor, never()).execute(any());
        verify(hook).editOriginal(anyList(), any(MessageEmbed.class));
    }

    @Test
    @DisplayName("a page value that is not a number gets a private answer")
    void aBadPageValueGetsAnAnswer() {
        hubs.resultPage(pageId(MenuHub.ROLL, "get_rolls", "x"), hook, ctx, guild);

        verify(executor, never()).execute(any());
        ArgumentCaptor<MessageEmbed> embed = ArgumentCaptor.forClass(MessageEmbed.class);
        verify(hook).sendEphemeral(embed.capture());
        assertEquals("Page not available", embed.getValue().getTitle());
    }

    @Test
    @DisplayName("a token that the cache rebuilt runs nothing")
    void aRebuiltStateRunsNothing() {
        String token = cache.put(USER, "1", MenuState.landing(MenuHub.ROLL).toCapability("get_rolls", null));
        String other = MenuIds.of(MenuIds.RESULT_PAGE, token.substring(0, token.length() - 1)
                + (token.endsWith("A") ? "B" : "A") + ":1");

        hubs.resultPage(other, hook, ctx, guild);

        verify(executor, never()).execute(any());
    }

    @Test
    @DisplayName("a GET list that the user can see runs again at the wanted page")
    void aVisibleGetRunsAgain() {
        when(executor.execute(any())).thenThrow(
                new CapabilityException(CapabilityException.Kind.RELAY_ERROR, "stop"));

        hubs.resultPage(pageId(MenuHub.ROLL, "get_rolls", "2"), hook, ctx, guild);

        ArgumentCaptor<CapabilityRequest> request = ArgumentCaptor.forClass(CapabilityRequest.class);
        verify(executor).execute(request.capture());
        assertEquals("get_rolls", request.getValue().capability().id());
    }

    @Test
    @DisplayName("a list token of one guild runs nothing in a different guild")
    void aTokenOfADifferentGuildRunsNothing() {
        MenuContext elsewhere = new MenuContext("2", USER, "foundry-user", false, null, Set.of(), false);

        hubs.resultPage(pageId(MenuHub.ROLL, "get_rolls", "2"), hook, elsewhere, guild);

        verify(executor, never()).execute(any());
    }

    @Test
    @DisplayName("the state of the new page belongs to the guild of the caller")
    void theNewPageBelongsToTheGuildOfTheCaller() throws Exception {
        MenuStateCache seen = spy(cache);
        set("stateCache", seen);
        when(executor.execute(any())).thenThrow(
                new CapabilityException(CapabilityException.Kind.RELAY_ERROR, "stop"));

        hubs.resultPage(pageId(MenuHub.ROLL, "get_rolls", "2"), hook, ctx, guild);

        verify(seen).put(eq(USER), eq("1"), any());
    }
}
