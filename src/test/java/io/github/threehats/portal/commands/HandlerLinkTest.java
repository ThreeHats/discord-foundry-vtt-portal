package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.interaction.CaptureHook;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.interaction.TestBotSelectInteraction;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.LinkMethod;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.ActiveActorService;
import io.github.threehats.portal.service.ActorLookupService;
import io.github.threehats.portal.service.FoundryRoleCache;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Proves that the hand-written handlers act only as the verified Foundry user of the caller. */
class HandlerLinkTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String GUILD = "900";
    private static final String WORLD = "client-a";
    private static final String USER = "111111111111111111";
    private static final String FOUNDRY_USER = "FoundryUser00001";

    private FoundryRelayClient relay;
    private UserMappingRepository mappings;
    private GuildConfigRepository guilds;
    private GuildContextService guildCtx;
    private FoundryCoreClient core;
    private LinkLookup links;

    @BeforeEach
    void setUp() throws Exception {
        relay = mock(FoundryRelayClient.class);
        mappings = mock(UserMappingRepository.class);
        guilds = mock(GuildConfigRepository.class);
        GuildConfig guild = new GuildConfig();
        guild.guildId = GUILD;
        guild.clientId = WORLD;
        when(guilds.findByGuildId(GUILD)).thenReturn(Optional.of(guild));
        when(mappings.findVerified(anyString(), anyString(), anyString())).thenReturn(Optional.empty());

        core = new FoundryCoreClient();
        set(core, "client", relay);
        FoundryRoleCache roles = new FoundryRoleCache();
        set(roles, "core", core);
        set(roles, "executor", (Executor) Runnable::run);
        guildCtx = new GuildContextService();
        set(guildCtx, "guildConfigRepo", guilds);
        set(guildCtx, "userMappings", mappings);
        set(guildCtx, "roles", roles);
        links = new LinkLookup();
        set(links, "guildCtx", guildCtx);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private void linkWithRole(int role) throws Exception {
        UserMapping mapping = new UserMapping();
        mapping.guildId = GUILD;
        mapping.clientId = WORLD;
        mapping.discordUserId = USER;
        mapping.foundryUserId = FOUNDRY_USER;
        mapping.foundryRole = (short) role;
        mapping.verifiedAt = LocalDateTime.now();
        when(mappings.findVerified(GUILD, WORLD, USER)).thenReturn(Optional.of(mapping));
        when(relay.get(any(), eq("/user"), any(), any())).thenReturn(
            MAPPER.readTree("{\"data\":{\"_id\":\"" + FOUNDRY_USER + "\",\"role\":" + role + "}}"));
    }

    private ChatCommands chat() throws Exception {
        ChatCommands chat = new ChatCommands();
        set(chat, "guildCtx", guildCtx);
        set(chat, "coreClient", core);
        set(chat, "links", links);
        set(chat, "activeActors", org.mockito.Mockito.mock(io.github.threehats.portal.service.ActiveActorService.class));
        set(chat, "sseManager", org.mockito.Mockito.mock(io.github.threehats.portal.sse.SseSubscriptionManager.class));
        return chat;
    }

    private SheetHub sheet(HubNavigation hubs) throws Exception {
        ActiveActorService activeActors = new ActiveActorService();
        set(activeActors, "userMappingRepo", mappings);
        set(activeActors, "links", links);
        set(activeActors, "coreClient", core);
        ActorLookupService lookup = new ActorLookupService();
        set(lookup, "userMappingRepo", mappings);
        set(lookup, "links", links);
        set(lookup, "activeActors", activeActors);
        SheetHub hub = new SheetHub();
        set(hub, "guildCtx", guildCtx);
        set(hub, "actorLookup", lookup);
        set(hub, "activeActors", activeActors);
        set(hub, "hubs", hubs);
        return hub;
    }

    private ChatHub chatHub() throws Exception {
        ChatHub hub = new ChatHub();
        set(hub, "chat", chat());
        set(hub, "guildCtx", guildCtx);
        set(hub, "links", links);
        return hub;
    }

    @Test
    void historyForAnUnlinkedUserMakesNoRelayCall() throws Exception {
        TestBotInteraction event = new TestBotInteraction("chat", USER, GUILD, true, Map.of());

        chatHub().runLocal(event, ChatHub.HISTORY);

        verifyNoInteractions(relay);
        assertTrue(event.getCapturedEmbeds().stream().map(MessageEmbed::getDescription).anyMatch(m -> m.contains("Run `/link` first")));
    }

    @Test
    void historyFromACommandAcknowledgesOnceAndAnswersPrivately() throws Exception {
        linkWithRole(1);
        when(relay.get(any(), eq("/chat"), any())).thenReturn(MAPPER.readTree(
            "{\"data\":{\"messages\":[{\"content\":\"<p>Hello</p>\",\"speaker\":{\"alias\":\"Mira\"}}]}}"));
        TestBotInteraction event = new TestBotInteraction("do", USER, GUILD, false, Map.of());

        chatHub().runLocal(event, ChatHub.HISTORY);

        assertEquals(Boolean.TRUE, event.getDeferredEphemeral());
        assertTrue(event.getCapturedEmbeds().get(0).getDescription().contains("**Mira**: Hello"));
    }

    @Test
    void sendPostsWithTheUserIdOfTheLinkedUser() throws Exception {
        linkWithRole(1);
        when(relay.post(any(), eq("/chat"), any(), any())).thenReturn(MAPPER.readTree("{}"));
        TestBotInteraction event = new TestBotInteraction("chat", USER, GUILD, false, Map.of());

        chat().send(event, "hello");

        verify(relay).post(any(), eq("/chat"), any(), eq(Map.of("userId", FOUNDRY_USER)));
    }

    @Test
    void sendForAGmLinkToAFoundryGmIsRefused() throws Exception {
        linkWithRole(4);
        UserMapping gmLink = mappings.findVerified(GUILD, WORLD, USER).orElseThrow();
        gmLink.method = LinkMethod.GM;
        gmLink.linkedBy = "222222222222222222";
        TestBotInteraction event = new TestBotInteraction("chat", USER, GUILD, false, Map.of());

        chat().send(event, "hello");

        verify(relay, never()).post(any(), eq("/chat"), any(), any());
        assertTrue(event.getCapturedEmbeds().stream().map(MessageEmbed::getDescription).anyMatch(m -> m.contains("link again")));
    }

    @Test
    void sendForAGmLinkIsRefusedWhenTheRoleReadTimesOut() throws Exception {
        linkWithRole(2);
        UserMapping gmLink = mappings.findVerified(GUILD, WORLD, USER).orElseThrow();
        gmLink.method = LinkMethod.GM;
        gmLink.linkedBy = "222222222222222222";
        when(relay.get(any(), eq("/user"), any(), any())).thenThrow(new RelayException("Request timed out", 504));
        TestBotInteraction event = new TestBotInteraction("chat", USER, GUILD, false, Map.of());

        chat().send(event, "hello");

        verify(relay, never()).post(any(), eq("/chat"), any(), any());
        assertTrue(event.getCapturedEmbeds().stream().map(MessageEmbed::getDescription)
            .anyMatch(m -> m.contains("cannot check your Foundry role now")));
        assertTrue(event.getCapturedEmbeds().stream().map(MessageEmbed::getDescription).noneMatch(m -> m.contains("Run `/link`")));
    }

    @Test
    void sheetRefusesAnActorThatTheUserDoesNotOwn() throws Exception {
        linkWithRole(1);
        when(relay.get(any(), eq("/search"), any())).thenReturn(
            MAPPER.readTree("{\"results\":[{\"uuid\":\"Actor.mine\"}]}"));
        HubNavigation hubs = mock(HubNavigation.class);
        TestBotSelectInteraction select = new TestBotSelectInteraction(
            "sheet:actor", List.of("Actor.other"), USER, GUILD, false);

        sheet(hubs).handleActorSelect(select);

        verify(mappings, never()).setActiveActor(anyString(), anyString(), anyString(), anyString());
        verifyNoInteractions(hubs);
        List<MessageEmbed> embeds = ((CaptureHook) select.getHook()).getCapturedEmbeds();
        assertEquals(1, embeds.size());
        assertEquals("Not your character", embeds.get(0).getTitle());
        assertTrue(embeds.get(0).getDescription().contains("does not own"));
    }

    @Test
    void sheetStoresAnOwnedActorForTheCurrentWorld() throws Exception {
        linkWithRole(1);
        when(relay.get(any(), eq("/search"), any())).thenReturn(
            MAPPER.readTree("{\"results\":[{\"uuid\":\"Actor.mine\"}]}"));
        HubNavigation hubs = mock(HubNavigation.class);
        TestBotSelectInteraction select = new TestBotSelectInteraction(
            "sheet:actor", List.of("Actor.mine"), USER, GUILD, false);

        sheet(hubs).handleActorSelect(select);

        verify(mappings).setActiveActor(GUILD, WORLD, USER, "Actor.mine");
        verify(relay).get(any(), eq("/search"), eq(Map.of(
            "filter", "Actor", "ownedByUserId", FOUNDRY_USER, "excludeCompendiums", "true")));
    }
}
