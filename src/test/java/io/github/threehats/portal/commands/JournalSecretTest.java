package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.capability.CallerLink;
import io.github.threehats.portal.capability.CapabilityExecutor;
import io.github.threehats.portal.capability.CapabilityRegistry;
import io.github.threehats.portal.capability.CapabilityResult;
import io.github.threehats.portal.capability.OverlayLoader;
import io.github.threehats.portal.capability.RenderKind;
import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.menu.MenuContext;
import io.github.threehats.portal.menu.MenuHub;
import io.github.threehats.portal.menu.MenuState;
import io.github.threehats.portal.menu.MenuStateCache;
import io.github.threehats.portal.menu.Navigator;
import io.github.threehats.portal.menu.RegistryCatalog;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.service.GuildContextService;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Proves that "Read a journal page" shows a secret block only to a caller whose fresh link
 * is a verified link to a Foundry GM user.
 */
class JournalSecretTest {

    private static final String USER = "100";
    private static final String PAGE_READ = "get_journals_uuid_pages_pageId";
    private static final CapabilityRegistry REGISTRY = CapabilityRegistry.of(OverlayLoader.fromClasspath());
    private static final String ANSWER = """
        {"uuid": "JournalEntry.x", "page": {"name": "Blackwood Manor", "content":
        "<p>Open</p><section class='secret' id='secret-1'><p>The butler is the murderer</p></section>"}}""";

    private final GuildConfig guild = new GuildConfig();
    private HubNavigation hubs;
    private GuildContextService guildCtx;
    private BotHook hook;

    @BeforeEach
    void setUp() throws Exception {
        hubs = new HubNavigation();
        guildCtx = mock(GuildContextService.class);
        hook = mock(BotHook.class, RETURNS_DEEP_STUBS);
        CapabilityExecutor executor = mock(CapabilityExecutor.class);
        when(executor.execute(any())).thenReturn(
            CapabilityResult.ofJson(PAGE_READ, RenderKind.ENTITY, new ObjectMapper().readTree(ANSWER)));
        set("stateCache", new MenuStateCache());
        set("registry", REGISTRY);
        set("catalog", RegistryCatalog.of(REGISTRY, null, null));
        set("executor", executor);
        set("guildCtx", guildCtx);
    }

    private void set(String name, Object value) throws Exception {
        Field field = HubNavigation.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(hubs, value);
    }

    /** Runs the page read with the given fresh link, and gives the text of the card. */
    private String read(MenuContext ctx, CallerLink link) throws Exception {
        when(guildCtx.callerLink(guild, USER, true)).thenReturn(Optional.ofNullable(link));
        MenuState state = MenuState.landing(MenuHub.WORLD).toCapability(PAGE_READ, null)
            .withParams(Map.of("uuid", "JournalEntry.x", "pageId", "p1"));
        Method run = HubNavigation.class.getDeclaredMethod("run", Navigator.Panel.class, BotHook.class,
            MenuContext.class, GuildConfig.class, boolean.class);
        run.setAccessible(true);
        run.invoke(hubs, new Navigator.Panel(Navigator.Kind.RUN, null, null, state, "token"),
            hook, ctx, guild, true);

        ArgumentCaptor<MessageEmbed> embed = ArgumentCaptor.forClass(MessageEmbed.class);
        verify(hook).editOriginal(anyList(), embed.capture());
        return embed.getValue().getDescription();
    }

    private static MenuContext context(boolean gm) {
        return new MenuContext("1", USER, "foundry-user", gm, null, Set.of(), false);
    }

    @Test
    void aPlayerDoesNotReadTheSecretBlock() throws Exception {
        assertEquals("Open", read(context(false), CallerLink.code("foundry-user", 1)));
    }

    @Test
    void aGmReadsTheSecretBlock() throws Exception {
        assertEquals("Open\n\nThe butler is the murderer",
            read(context(true), CallerLink.code("foundry-user", 4)));
    }

    @Test
    void anAssistantGmReadsTheSecretBlock() throws Exception {
        assertEquals("Open\n\nThe butler is the murderer",
            read(context(true), CallerLink.code("foundry-user", 3)));
    }

    @Test
    void aGmRoleThatTheWorldTookAwayDoesNotReadTheSecretBlock() throws Exception {
        // The menu context still holds the old role copy. The fresh link decides.
        assertEquals("Open", read(context(true), CallerLink.code("foundry-user", 2)));
    }

    @Test
    void aGmLinkWithNoCodeDoesNotReadTheSecretBlock() throws Exception {
        assertEquals("Open", read(context(true), CallerLink.byGm("foundry-user", 4)));
    }
}
