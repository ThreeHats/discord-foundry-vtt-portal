package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.bot.MessageRelayService;
import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.interaction.TestBotInteraction;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.service.FoundryRoleCache;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkLookup;
import io.github.threehats.portal.sse.SseSubscriptionManager;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Proves that each path from Discord text to a Foundry chat message escapes the HTML, and that a
 * failed send gives a full sentence. The history reads the {@code data.messages} list of
 * {@code GET /chat}.
 */
class ChatEscapeTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String GUILD = "900";
    private static final String WORLD = "client-a";
    private static final String CHANNEL = "700";
    private static final String USER = "111111111111111111";
    private static final String FOUNDRY_USER = "FoundryUser00001";
    private static final String ATTACK = "<img src=x onerror=alert(1)>";
    private static final String ESCAPED = "&lt;img src=x onerror=alert(1)&gt;";

    private FoundryRelayClient relay;
    private UserMappingRepository mappings;
    private GuildConfig guild;
    private GuildConfigRepository guilds;
    private FoundryCoreClient core;
    private LinkLookup links;
    private GuildContextService guildCtx;

    @BeforeEach
    void setUp() throws Exception {
        relay = mock(FoundryRelayClient.class);
        mappings = mock(UserMappingRepository.class);
        guilds = mock(GuildConfigRepository.class);
        guild = new GuildConfig();
        guild.guildId = GUILD;
        guild.clientId = WORLD;
        guild.chatChannelId = CHANNEL;
        when(guilds.findByGuildId(GUILD)).thenReturn(Optional.of(guild));
        when(mappings.findVerified(anyString(), anyString(), anyString())).thenReturn(Optional.empty());
        when(mappings.findActiveActorUuid(anyString(), anyString(), anyString())).thenReturn(Optional.empty());
        when(relay.post(any(), eq("/chat"), any(), any())).thenReturn(MAPPER.readTree("{}"));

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

    @SuppressWarnings("unchecked")
    private Object postedContent() {
        ArgumentCaptor<Map<String, Object>> body = ArgumentCaptor.forClass(Map.class);
        verify(relay).post(any(), eq("/chat"), body.capture(), any());
        return body.getValue().get("content");
    }

    @Test
    void sendEscapesTheMessage() throws Exception {
        linkWithRole(1);

        chat().send(new TestBotInteraction("chat", USER, GUILD, false, Map.of()), ATTACK);

        assertEquals(ESCAPED, postedContent());
    }

    @Test
    void whisperEscapesTheMessage() throws Exception {
        linkWithRole(1);
        when(relay.get(any(), eq("/users"), any())).thenReturn(
            MAPPER.readTree("{\"data\":[{\"id\":\"TargetUser000001\",\"name\":\"Bob\"}]}"));

        chat().whisper(new TestBotInteraction("chat", USER, GUILD, false, Map.of()), "Bob", ATTACK);

        assertEquals(ESCAPED, postedContent());
    }

    @Test
    void aLongWhisperNameIsCutInTheNoSuchPlayerCard() throws Exception {
        linkWithRole(1);
        when(relay.get(any(), eq("/users"), any())).thenReturn(
            MAPPER.readTree("{\"data\":[{\"id\":\"TargetUser000001\",\"name\":\"Bob\"}]}"));
        TestBotInteraction event = new TestBotInteraction("chat", USER, GUILD, false, Map.of());

        chat().whisper(event, "n".repeat(5000), "Hello");

        assertEquals("This world has no user named **" + "n".repeat(79) + "…**. The users are: Bob.",
            event.getCapturedEmbeds().get(0).getDescription());
    }

    @Test
    void announceEscapesTheMessageInsideTheBoldTag() throws Exception {
        linkWithRole(4);

        chat().announce(new TestBotInteraction("chat", USER, GUILD, false, Map.of()), ATTACK);

        assertEquals("<strong>" + ESCAPED + "</strong>", postedContent());
    }

    @Test
    void aFailedSendGivesTheSentenceOfTheBot() throws Exception {
        linkWithRole(4);
        when(relay.post(any(), eq("/chat"), any(), any())).thenThrow(new IllegalStateException("offline"));
        TestBotInteraction send = new TestBotInteraction("chat", USER, GUILD, false, Map.of());
        TestBotInteraction announce = new TestBotInteraction("chat", USER, GUILD, false, Map.of());

        chat().send(send, "hello");
        chat().announce(announce, "hello");

        assertEquals("The bot could not send the message.", send.getCapturedEmbeds().get(0).getDescription());
        assertEquals("The bot could not send the announcement.",
            announce.getCapturedEmbeds().get(0).getDescription());
    }

    @Test
    void channelRelayEscapesTheMessageAndSuppressesItsEcho() throws Exception {
        linkWithRole(1);
        when(guilds.findShared(GUILD)).thenReturn(Optional.of(guild));
        // A personal command can point at a different world in the very same channel.
        GuildConfig personal = new GuildConfig();
        personal.guildId = GUILD;
        personal.clientId = "client-b";
        personal.personalUserId = USER;
        when(guilds.findByGuildId(GUILD)).thenReturn(Optional.of(personal));
        SseSubscriptionManager sse = mock(SseSubscriptionManager.class);
        MessageRelayService service = new MessageRelayService();
        set(service, "guildConfigRepo", guilds);
        set(service, "userMappingRepo", mappings);
        set(service, "guildCtx", guildCtx);
        set(service, "coreClient", core);
        set(service, "sseManager", sse);
        set(service, "activeActors", org.mockito.Mockito.mock(io.github.threehats.portal.service.ActiveActorService.class));

        service.relayMessageToFoundry(GUILD, CHANNEL, USER, ATTACK);

        assertEquals(ESCAPED, postedContent());
        verify(sse).suppressNextEcho(GUILD, ESCAPED);
    }

    private String historyText(String answer) throws Exception {
        when(relay.get(any(), eq("/chat"), any())).thenReturn(MAPPER.readTree(answer));
        BotHook hook = mock(BotHook.class);
        chat().history(guild, FOUNDRY_USER, hook);
        ArgumentCaptor<MessageEmbed> embed = ArgumentCaptor.forClass(MessageEmbed.class);
        verify(hook).sendEphemeral(embed.capture());
        return embed.getValue().getDescription();
    }

    @Test
    void historyListsTheMessagesOfTheAnswer() throws Exception {
        String text = historyText("""
            {"data":{"messages":[{"speaker":{"alias":"Gandalf"},"content":"<p>You shall not pass</p>"}]}}
            """);

        assertEquals("**Gandalf**: You shall not pass\n", text);
    }

    @Test
    void historyReadsNoMessagesFromABareArray() throws Exception {
        String text = historyText("""
            {"data":[{"speaker":{"alias":"Gandalf"},"content":"You shall not pass"}]}
            """);

        assertEquals("No recent messages.", text);
    }
}
