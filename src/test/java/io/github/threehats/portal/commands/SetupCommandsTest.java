package io.github.threehats.portal.commands;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.threehats.portal.bot.DiscordBotService;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.format.RelayText;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.CaptureHook;
import io.github.threehats.portal.interaction.TestBotSelectInteraction;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryServers;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.relay.RelayUrlPolicy;
import io.github.threehats.portal.relay.RelayUrlPolicy.Kind;
import io.github.threehats.portal.service.KeyRequestPoller;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.service.LinkVerificationService;
import io.github.threehats.portal.sse.SseSubscriptionManager;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.MessageEmbed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.reflect.Field;
import java.net.ConnectException;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * World select uses the guild of the event. A refused relay URL makes no relay call and gives the
 * text of its kind. The relay gets the URL that the policy completed. A failed key request shows no
 * exception text. A transport failure names the typed URL. A channel or world change keeps the
 * stored stream switch, and only the Streaming control flips it.
 */
class SetupCommandsTest {

    private static final String GUILD = "900";
    private static final String OTHER_GUILD = "999";
    private static final String ADMIN = "111111111111111111";

    private GuildConfigRepository guilds;
    private SseSubscriptionManager sse;
    private FoundryRelayClient relay;
    private RelayUrlPolicy urlPolicy;
    private KeyRequestPoller poller;
    private LinkVerificationService verification;
    private UserMappingRepository links;
    private SetupCommands setup;
    private GuildConfig guild;
    private FoundryCoreClient core;

    /** The JSON that {@code GET /clients} gives, or null for a relay that is offline. */
    private String clients;
    private boolean inTransaction;

    /** Each relay call and each stream call that ran while the transaction was open. */
    private final List<String> outsideWork = new java.util.ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        guilds = mock(GuildConfigRepository.class);
        when(guilds.inTransaction(any())).thenAnswer(call -> {
            inTransaction = true;
            try {
                return ((java.util.function.Supplier<?>) call.getArgument(0)).get();
            } finally {
                inTransaction = false;
            }
        });
        sse = mock(SseSubscriptionManager.class, call -> {
            if (inTransaction) outsideWork.add("stream " + call.getMethod().getName());
            return null;
        });
        relay = mock(FoundryRelayClient.class);
        urlPolicy = mock(RelayUrlPolicy.class);
        when(urlPolicy.check(anyString())).thenAnswer(call -> ok(call.getArgument(0)));
        poller = mock(KeyRequestPoller.class);
        core = mock(FoundryCoreClient.class, call -> {
            if (inTransaction) outsideWork.add("relay " + call.getMethod().getName());
            if (clients == null) throw new IllegalStateException("offline");
            return new ObjectMapper().readTree(clients);
        });
        BotConfig config = mock(BotConfig.class);
        when(config.defaultRelayUrl()).thenReturn("http://relay.local:3010");

        guild = new GuildConfig();
        guild.guildId = GUILD;
        when(guilds.findByGuildId(GUILD)).thenReturn(Optional.of(guild));
        when(guilds.findByGuildId(OTHER_GUILD)).thenReturn(Optional.of(new GuildConfig()));

        GuildContextService guildCtx = new GuildContextService();
        set(guildCtx, "guildConfigRepo", guilds);
        setup = new SetupCommands();
        set(setup, "guildCtx", guildCtx);
        set(setup, "guildConfigRepo", guilds);
        set(setup, "sseManager", sse);
        set(setup, "botService", mock(DiscordBotService.class));
        set(setup, "relayClient", relay);
        set(setup, "coreClient", core);
        set(setup, "botConfig", config);
        set(setup, "relayUrlPolicy", urlPolicy);
        set(setup, "keyRequestPoller", poller);
        verification = mock(LinkVerificationService.class);
        set(setup, "verification", verification);
        links = mock(UserMappingRepository.class);
        set(setup, "userMappingRepo", links);
    }

    private static RelayUrlPolicy.Result ok(String url) {
        return new RelayUrlPolicy.Result(Optional.of(url), Kind.OK, null);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void worldSelectUsesTheEventGuildNotTheComponentId() {
        guild.sseEnabled = true;
        TestBotSelectInteraction select = new TestBotSelectInteraction(
            "world-select:" + OTHER_GUILD, List.of("client-b"), ADMIN, GUILD, true);

        setup.handleWorldSelect(select);

        assertEquals("client-b", guild.clientId);
        verify(guilds, never()).findByGuildId(OTHER_GUILD);
        verify(sse).subscribe(guild);
    }

    @Test
    void aStaleWorldMenuCannotChooseAFilteredClient() throws Exception {
        setup.servers = new FoundryServers(List.of("foundry01"));
        clients = """
            [{"customName":"foundry01","clientId":"a","isOnline":true}]
            """;
        TestBotSelectInteraction select = new TestBotSelectInteraction(
            "world-select:" + GUILD, List.of("b"), ADMIN, GUILD, true);
        setup.handleWorldSelect(select);
        assertTrue(select.getCapturedEditedEmbeds().getFirst().getTitle().endsWith("Server unavailable"));
        assertEquals(null, guild.clientId);
        verifyNoInteractions(sse);
    }

    @Test
    void worldSelectNeedsManageServer() {
        guild.clientId = "client-a";
        guild.sseEnabled = true;
        TestBotSelectInteraction select = new TestBotSelectInteraction(
            "world-select:" + GUILD, List.of("client-b"), ADMIN, GUILD, false);

        setup.handleWorldSelect(select);

        assertEquals("client-a", guild.clientId);
        verifyNoInteractions(sse, verification);
        assertEquals(1, select.getCapturedEmbeds().size());
        assertTrue(select.getCapturedEmbeds().get(0).getDescription().contains("Manage Server"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "NO_SCHEME_UNKNOWN_HOST | Relay URL not complete | Type the full address with `http://` or `https://`. Example: `https://relay.example.com`.",
        "PLAIN_HTTP_PUBLIC      | Relay URL needs https  | This address is on the public internet, so the bot needs `https://`. For a relay on your own network, `http://` works with no setting.",
        "HOST_NOT_FOUND         | Relay not found        | The bot cannot find this host. Check the spelling of the address.",
        "BLOCKED                | Relay URL not allowed  | The bot cannot use this relay URL.",
    })
    void refusedRelayUrlGivesTheTextOfItsKindAndNoRelayCall(Kind kind, String title, String text) {
        when(urlPolicy.check(anyString())).thenReturn(
            new RelayUrlPolicy.Result(Optional.empty(), kind, "host 169.254.169.254 resolves to the blocked address"));
        CaptureHook event = new CaptureHook();

        setup.connect(GUILD, ADMIN, "alice", "http://169.254.169.254/", event);

        verify(relay, never()).requestKey(anyString(), any());
        List<MessageEmbed> embeds = event.getCapturedEmbeds();
        assertEquals(1, embeds.size());
        assertTrue(embeds.get(0).getTitle().endsWith(title), embeds.get(0).getTitle());
        assertEquals(text, embeds.get(0).getDescription());
    }

    @Test
    void theRelayGetsTheUrlThatThePolicyCompleted() {
        when(urlPolicy.check("localhost:3010")).thenReturn(ok("http://localhost:3010"));
        ObjectNode answer = new ObjectMapper().createObjectNode()
            .put("code", "ABC").put("approvalUrl", "http://localhost:3010/approve").put("expiresAt", "");
        when(relay.requestKey(anyString(), any())).thenReturn(answer);
        CaptureHook event = new CaptureHook();

        setup.connect(GUILD, ADMIN, "alice", "localhost:3010", event);

        verify(relay).requestKey(eq("http://localhost:3010"), any());
        verify(poller).startPolling(eq(GUILD), eq("http://localhost:3010"), eq("ABC"), eq(ADMIN), any(), any(), any());
    }

    @Test
    void aTransportFailureNamesTheTypedUrlAndHasNoErrorId() {
        when(relay.requestKey(anyString(), any())).thenThrow(new RelayException(
            "Failed to connect to relay: Connection refused: internal.host/10.0.0.5:8443",
            new ConnectException("Connection refused")));
        CaptureHook event = new CaptureHook();

        setup.connect(GUILD, ADMIN, "alice", "https://internal.host:8443", event);

        List<MessageEmbed> embeds = event.getCapturedEmbeds();
        assertEquals(1, embeds.size());
        assertEquals("The bot could not connect to `https://internal.host:8443`. "
            + "Check the address, and check that the relay runs.", embeds.get(0).getDescription());
    }

    @Test
    void theRequestMessageHasTheApprovalLinkAndNoScopeList() {
        ObjectNode answer = new ObjectMapper().createObjectNode()
            .put("code", "ABC").put("approvalUrl", "http://relay.local:3010/approve/ABC").put("expiresAt", "");
        when(relay.requestKey(anyString(), any())).thenReturn(answer);
        CaptureHook event = new CaptureHook();

        setup.connect(GUILD, ADMIN, "alice", null, event);

        String text = event.getCapturedEmbeds().get(0).getDescription();
        assertEquals("Approve the request in the relay dashboard: **[Approve](http://relay.local:3010/approve/ABC)**. "
            + "The bot sees the approval and finishes the setup here. "
            + "The approval link expires in 10 minutes. Only you see these messages.", text);
    }

    @Test
    void theRequestMessageOfAServerWithLinksSaysThatTheApprovalRemovesThem() {
        ObjectNode answer = new ObjectMapper().createObjectNode()
            .put("code", "ABC").put("approvalUrl", "http://relay.local:3010/approve/ABC").put("expiresAt", "");
        when(relay.requestKey(anyString(), any())).thenReturn(answer);
        when(links.count("guildId", GUILD)).thenReturn(2L);
        CaptureHook event = new CaptureHook();

        setup.connect(GUILD, ADMIN, "alice", null, event);

        String text = event.getCapturedEmbeds().get(0).getDescription();
        assertTrue(text.endsWith("Only you see these messages.\n\nWhen you approve, the bot removes every "
            + "Foundry link of this server, and each member must link again."), text);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "ABC | next week",
        "''  | ''",
        "' ' | 2026-12-01T10:10:00Z",
    })
    void anAnswerWithNoCodeOrABadTimeStartsNoPoll(String code, String expiresAt) {
        ObjectNode answer = new ObjectMapper().createObjectNode()
            .put("code", code).put("approvalUrl", "http://relay.local:3010/approve").put("expiresAt", expiresAt);
        when(relay.requestKey(anyString(), any())).thenReturn(answer);
        CaptureHook event = new CaptureHook();

        setup.connect(GUILD, ADMIN, "alice", "https://internal.host:8443", event);

        verifyNoInteractions(poller);
        assertEquals(1, event.getCapturedEmbeds().size());
        assertTrue(event.getCapturedEmbeds().get(0).getTitle().endsWith("Connection failed"));
        assertEquals("The bot cannot read the answer of `https://internal.host:8443` to the key request. "
            + "Check that the address is the address of a Foundry REST API relay.",
            event.getCapturedEmbeds().get(0).getDescription());
    }

    @Test
    @SuppressWarnings("unchecked")
    void theKeyRequestNamesTheMemberAndTheServer() throws Exception {
        net.dv8tion.jda.api.JDA jda = mock(net.dv8tion.jda.api.JDA.class);
        net.dv8tion.jda.api.entities.Guild server = mock(net.dv8tion.jda.api.entities.Guild.class);
        when(server.getName()).thenReturn("The \"Dragon\"\nTable");
        when(jda.getGuildById(GUILD)).thenReturn(server);
        DiscordBotService bot = mock(DiscordBotService.class);
        when(bot.getJda()).thenReturn(jda);
        set(setup, "botService", bot);
        ObjectNode answer = new ObjectMapper().createObjectNode()
            .put("code", "ABC").put("approvalUrl", "http://relay.local:3010/approve/ABC").put("expiresAt", "");
        when(relay.requestKey(anyString(), any())).thenReturn(answer);
        org.mockito.ArgumentCaptor<java.util.Map<String, Object>> body =
            org.mockito.ArgumentCaptor.forClass(java.util.Map.class);

        setup.connect(GUILD, ADMIN, "alice", null, new CaptureHook());

        verify(relay).requestKey(anyString(), body.capture());
        assertEquals("Discord bot for a Foundry world. The Discord member @alice (id " + ADMIN + ") started "
            + "this request in the Discord server \"The  Dragon  Table\" (id " + GUILD + "). "
            + "This member gets GM access in Discord.", body.getValue().get("appDescription"));
    }

    @Test
    void aLongNameIsCutAndAMissingNameLeavesTheIds() {
        String text = SetupCommands.appDescription("a".repeat(40), ADMIN, null, GUILD);

        assertEquals("Discord bot for a Foundry world. The Discord member @" + "a".repeat(32) + "… (id " + ADMIN
            + ") started this request in the Discord server (id " + GUILD + "). "
            + "This member gets GM access in Discord.", text);
        assertTrue(SetupCommands.appDescription(null, ADMIN, "s".repeat(300), GUILD).length() < 400);
        assertTrue(SetupCommands.appDescription(null, ADMIN, null, GUILD)
            .contains("The Discord member (id " + ADMIN + ") started"));
    }

    @Test
    void theRequestMessageGivesTheTimeOfTheRelay() {
        ObjectNode answer = new ObjectMapper().createObjectNode()
            .put("code", "ABC").put("approvalUrl", "http://relay.local:3010/approve/ABC")
            .put("expiresAt", java.time.Instant.now().plusSeconds(290).toString());
        when(relay.requestKey(anyString(), any())).thenReturn(answer);
        CaptureHook event = new CaptureHook();

        setup.connect(GUILD, ADMIN, "alice", null, event);

        assertTrue(event.getCapturedEmbeds().get(0).getDescription()
            .contains("The approval link expires in 5 minutes."), event.getCapturedEmbeds().get(0).getDescription());
    }

    @Test
    void aTimeOfTheRelayInTheFarFutureGivesThePollLimit() {
        ObjectNode answer = new ObjectMapper().createObjectNode()
            .put("code", "ABC").put("approvalUrl", "http://relay.local:3010/approve/ABC")
            .put("expiresAt", "9999-12-31T23:59:59Z");
        when(relay.requestKey(anyString(), any())).thenReturn(answer);
        CaptureHook event = new CaptureHook();
        org.mockito.ArgumentCaptor<java.time.Instant> end = org.mockito.ArgumentCaptor.forClass(java.time.Instant.class);

        setup.connect(GUILD, ADMIN, "alice", null, event);

        verify(poller).startPolling(eq(GUILD), anyString(), eq("ABC"), eq(ADMIN), any(), end.capture(), any());
        assertTrue(end.getValue().isBefore(java.time.Instant.now().plusSeconds(15 * 60 + 1)), end.getValue().toString());
        assertTrue(event.getCapturedEmbeds().get(0).getDescription()
            .contains("The approval link expires in 15 minutes."), event.getCapturedEmbeds().get(0).getDescription());
    }

    @Test
    void aRelayThatRefusesAScopeOfTheRequestIsTooOld() {
        when(relay.requestKey(anyString(), any()))
            .thenThrow(new RelayException("Invalid scope: world:control", 400, true));
        CaptureHook event = new CaptureHook();

        setup.connect(GUILD, ADMIN, "alice", "https://internal.host:8443", event);

        MessageEmbed embed = event.getCapturedEmbeds().get(0);
        assertEquals("Relay too old", embed.getTitle());
        assertEquals("The relay at `https://internal.host:8443` does not know the scope `world:control` that the "
            + "bot needs, thus the relay is older than 4.0.0. Update the relay to 4.0.0 or later, then use "
            + "`/settings` → Connect to relay again.", embed.getDescription());
        verifyNoInteractions(poller);
    }

    @Test
    void aDifferentRefusalOfTheKeyRequestKeepsTheTextOfTheRelay() {
        when(relay.requestKey(anyString(), any()))
            .thenThrow(new RelayException("appName is too long", 400, true));
        CaptureHook event = new CaptureHook();

        setup.connect(GUILD, ADMIN, "alice", "https://internal.host:8443", event);

        assertEquals("The relay at `https://internal.host:8443` did not accept the key request. appName is too long",
            event.getCapturedEmbeds().get(0).getDescription());
    }

    @Test
    void plainTextStatusBodyGivesTheGenericTextWithAnErrorId() {
        when(relay.requestKey(anyString(), any())).thenThrow(new RelayException("nginx Not Found", 404));
        CaptureHook event = new CaptureHook();

        setup.connect(GUILD, ADMIN, "alice", "https://internal.host:8443", event);

        List<MessageEmbed> embeds = event.getCapturedEmbeds();
        assertEquals(1, embeds.size());
        String text = embeds.get(0).getDescription();
        assertTrue(text.startsWith("The relay at `https://internal.host:8443` did not accept the key request. "
            + RelayText.GENERIC + " Error ID: `"), text);
        assertFalse(text.contains("nginx"), text);
    }

    @ParameterizedTest
    @EnumSource(ChannelKind.class)
    void aChannelChangeStoresTheChannelAndOpensTheStreamsAgain(ChannelKind kind) {
        guild.sseEnabled = true;

        MessageEmbed answer = setup.setChannel(GUILD, kind, "700");

        assertEquals("700", kind.channelId(guild));
        assertTrue(answer.getDescription().contains("<#700>"), answer.getDescription());
        var order = inOrder(sse);
        order.verify(sse).unsubscribe(GUILD);
        order.verify(sse).subscribe(guild);
    }

    /** The permissions that channel 700 and channel 702 remove from the bot. */
    private final java.util.Set<Permission> missing = new java.util.HashSet<>();

    private static final Class<net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel> STANDARD =
        net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel.class;

    /**
     * Gives the bot a Discord connection in which guild 900 has the text channel 700 and the
     * announcement channel 702.
     */
    private net.dv8tion.jda.api.entities.channel.concrete.TextChannel discordWithChannel700() throws Exception {
        net.dv8tion.jda.api.JDA jda = mock(net.dv8tion.jda.api.JDA.class);
        net.dv8tion.jda.api.entities.Guild server = mock(net.dv8tion.jda.api.entities.Guild.class);
        net.dv8tion.jda.api.entities.channel.concrete.TextChannel channel =
            mock(net.dv8tion.jda.api.entities.channel.concrete.TextChannel.class);
        net.dv8tion.jda.api.entities.channel.concrete.NewsChannel news =
            mock(net.dv8tion.jda.api.entities.channel.concrete.NewsChannel.class);
        when(jda.getGuildById(GUILD)).thenReturn(server);
        when(server.getChannelById(STANDARD, "700")).thenReturn(channel);
        when(server.getChannelById(STANDARD, "702")).thenReturn(news);
        when(news.canTalk()).thenReturn(true);
        when(channel.canTalk()).thenReturn(true);
        net.dv8tion.jda.api.entities.SelfMember self = mock(net.dv8tion.jda.api.entities.SelfMember.class);
        when(server.getSelfMember()).thenReturn(self);
        when(self.hasPermission(any(net.dv8tion.jda.api.entities.channel.middleman.GuildChannel.class),
            any(Permission[].class))).thenAnswer(call -> !missing.contains(call.<Permission>getArgument(1)));
        DiscordBotService bot = mock(DiscordBotService.class);
        when(bot.getJda()).thenReturn(jda);
        set(setup, "botService", bot);
        return channel;
    }

    @Test
    void aCategoryCannotUseTheDefaultWorldChannel() throws Exception {
        discordWithChannel700();
        MessageEmbed answer = setup.setChannel(GUILD + "/101", ChannelKind.ROLL, "700");
        assertEquals("Channel not set", answer.getTitle());
        assertTrue(answer.getDescription().contains("another world"));
        verify(guilds, never()).findByGuildId(GUILD + "/101");
    }

    @Test
    void aTextChannelOfTheServerWhereTheBotCanWriteIsStored() throws Exception {
        discordWithChannel700();

        MessageEmbed answer = setup.setChannel(GUILD, ChannelKind.ROLL, "700");

        assertEquals("700", guild.rollChannelId);
        assertEquals("Rolls channel set", answer.getTitle());
    }

    @Test
    void anAnnouncementChannelOfTheServerWhereTheBotCanWriteIsStored() throws Exception {
        discordWithChannel700();

        MessageEmbed answer = setup.setChannel(GUILD, ChannelKind.ROLL, "702");

        assertEquals("702", guild.rollChannelId);
        assertEquals("Rolls channel set", answer.getTitle());
    }

    @Test
    void aChannelThatIsNotATextChannelOfTheServerIsNotStored() throws Exception {
        discordWithChannel700();

        MessageEmbed answer = setup.setChannel(GUILD, ChannelKind.ROLL, "701");

        assertEquals(null, guild.rollChannelId);
        assertEquals("Choose a text channel or an announcement channel of this server.", answer.getDescription());
        verify(guilds, never()).changed(any());
        verifyNoInteractions(sse);
    }

    @Test
    void aChannelWhereTheBotCannotWriteIsNotStored() throws Exception {
        when(discordWithChannel700().canTalk()).thenReturn(false);
        guild.sseEnabled = true;

        MessageEmbed answer = setup.setChannel(GUILD, ChannelKind.SCENE, "700");

        assertEquals(null, guild.sceneChannelId);
        assertEquals("The bot cannot write in <#700>. Give the bot the View Channel and Send Messages "
            + "permissions there, then choose the channel again.", answer.getDescription());
        verifyNoInteractions(sse);
    }

    @ParameterizedTest
    @CsvSource({
        "ROLL, MESSAGE_EMBED_LINKS, Embed Links, Rolls",
        "CHAT, MESSAGE_EMBED_LINKS, Embed Links, Foundry chat",
        "ENCOUNTER, MESSAGE_EMBED_LINKS, Embed Links, Encounter tracker",
        "ACTOR, MESSAGE_EMBED_LINKS, Embed Links, Character sheets",
        "SCENE, MESSAGE_ATTACH_FILES, Attach Files, Scene changes",
    })
    void aChannelThatRemovesThePermissionOfThePostIsNotStored(ChannelKind kind, Permission removed, String name,
                                                              String label) throws Exception {
        discordWithChannel700();
        missing.add(removed);
        guild.sseEnabled = true;

        MessageEmbed answer = setup.setChannel(GUILD, kind, "700");

        assertEquals(null, kind.channelId(guild));
        assertEquals("The bot does not have the " + name + " permission in <#700>, and the " + label
            + " channel needs it. Give the bot this permission there, then choose the channel again.",
            answer.getDescription());
        verifyNoInteractions(sse);
    }

    @ParameterizedTest
    @CsvSource({
        "ROLL, MESSAGE_ATTACH_FILES",
        "CHAT, MESSAGE_ATTACH_FILES",
        "ENCOUNTER, MESSAGE_ATTACH_FILES",
        "ACTOR, MESSAGE_ATTACH_FILES",
        "SCENE, MESSAGE_EMBED_LINKS",
    })
    void aChannelThatRemovesAPermissionThatThePostDoesNotNeedIsStored(ChannelKind kind, Permission removed)
            throws Exception {
        discordWithChannel700();
        missing.add(removed);

        setup.setChannel(GUILD, kind, "700");

        assertEquals("700", kind.channelId(guild));
    }

    @Test
    void noRelayCallAndNoStreamCallRunsInsideATransaction() {
        clients = "[{\"clientId\":\"client-a\",\"isOnline\":true,\"worldTitle\":\"Alpha\"}]";
        guild.sceneChannelId = "700";

        assertTrue(setup.flipStreaming(GUILD).isEmpty());
        assertEquals("client-a", guild.clientId, "the one world that is online");
        assertTrue(guild.sseEnabled);
        setup.setChannel(GUILD, ChannelKind.ROLL, "701");
        setup.setHpAlert(GUILD, 25);
        setup.flipWhisperSync(GUILD);
        setup.handleWorldSelect(new TestBotSelectInteraction(
            "world-select:" + GUILD, List.of("client-a"), ADMIN, GUILD, true));
        setup.chooseWorld(GUILD, ADMIN, new CaptureHook());
        assertTrue(setup.flipStreaming(GUILD).isEmpty());

        assertFalse(guild.sseEnabled);
        verify(guilds, times(7)).inTransaction(any());
        verify(sse, times(6)).subscribe(guild);
        verify(core, org.mockito.Mockito.atLeast(3)).getClients(any());
        assertEquals(List.of(), outsideWork);
    }

    @Test
    void aChangeThatTheDatabaseRefusesOpensNoStream() {
        guild.sseEnabled = true;
        org.mockito.Mockito.doThrow(new IllegalStateException("no commit")).when(guilds).inTransaction(any());

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> setup.setHpAlert(GUILD, 25));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
            () -> setup.setChannel(GUILD, ChannelKind.ROLL, "700"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> setup.flipStreaming(GUILD));

        verifyNoInteractions(sse);
    }

    @Test
    void aChannelChangeTakesTheOneWorldThatIsOnline() {
        clients = "[{\"clientId\":\"client-a\",\"isOnline\":true},{\"clientId\":\"client-z\",\"isOnline\":false}]";

        setup.setChannel(GUILD, ChannelKind.ROLL, "700");

        assertEquals("client-a", guild.clientId);
        assertEquals("700", guild.rollChannelId);
        verify(guilds).changed(GUILD);
    }

    @Test
    void anHpAlertChangeOpensTheStreamsAgain() {
        guild.sseEnabled = true;

        setup.setHpAlert(GUILD, 40);

        assertEquals(40, guild.hpAlertPercent);
        var order = inOrder(sse);
        order.verify(sse).unsubscribe(GUILD);
        order.verify(sse).subscribe(guild);
    }

    @Test
    void theHpAlertAnswerReadsLikeTheSettingsPanel() {
        MessageEmbed on = setup.setHpAlert(GUILD, 30);
        MessageEmbed off = setup.setHpAlert(GUILD, 0);

        assertEquals("HP alert set", on.getTitle());
        assertEquals("HP alert: 30%.", on.getDescription());
        assertEquals("HP alert: off.", off.getDescription());
    }

    @Test
    void aFailedWorldListGivesTheSentenceOfTheBot() {
        CaptureHook hook = new CaptureHook();

        setup.chooseWorld(GUILD, ADMIN, hook);

        assertEquals("The bot could not reach the relay.", hook.getCapturedEmbeds().get(0).getDescription());
    }

    @ParameterizedTest
    @EnumSource(ChannelKind.class)
    void aChannelChangeKeepsStreamingOff(ChannelKind kind) {
        guild.sseEnabled = false;
        guild.clientId = "client-a";

        setup.setChannel(GUILD, kind, "700");

        assertFalse(guild.sseEnabled);
        verifyNoInteractions(sse);
    }

    @Test
    void worldConnectedCarriesThePairButtonWhileThePairingLinkIsOpen() {
        when(verification.pairingLinkOpen(guild, ADMIN)).thenReturn(true);
        TestBotSelectInteraction select = new TestBotSelectInteraction(
            "world-select:" + GUILD, List.of("client-b"), ADMIN, GUILD, true);

        setup.handleWorldSelect(select);

        var order = inOrder(verification);
        order.verify(verification).bindPairingWorld(guild);
        order.verify(verification).pairingLinkOpen(guild, ADMIN);
        assertEquals(List.of(LinkCommand.pairButton(GUILD)),
            select.getCapturedComponents().get(0).getComponents());
    }

    @Test
    void worldConnectedHasNoPairButtonWhenThePairingLinkIsClosed() {
        TestBotSelectInteraction select = new TestBotSelectInteraction(
            "world-select:" + GUILD, List.of("client-b"), ADMIN, GUILD, true);

        setup.handleWorldSelect(select);

        assertTrue(select.getCapturedComponents().isEmpty());
    }

    @Test
    void worldSelectKeepsStreamingOff() {
        guild.sseEnabled = false;

        setup.handleWorldSelect(new TestBotSelectInteraction(
            "world-select:" + GUILD, List.of("client-b"), ADMIN, GUILD, true));

        assertEquals("client-b", guild.clientId);
        assertFalse(guild.sseEnabled);
        verifyNoInteractions(sse);
    }

    @Test
    void streamingTurnsOnWithAChannelAndAWorld() {
        guild.clientId = "client-a";
        guild.sceneChannelId = "700";

        assertTrue(setup.flipStreaming(GUILD).isEmpty());

        assertTrue(guild.sseEnabled);
        verify(sse).subscribe(guild);
    }

    @Test
    void streamingTurnsOff() {
        guild.sseEnabled = true;

        assertTrue(setup.flipStreaming(GUILD).isEmpty());

        assertFalse(guild.sseEnabled);
        verify(sse).unsubscribe(GUILD);
        verify(sse, never()).subscribe(any());
    }

    @Test
    void streamingWithNoChannelNamesAllFiveChannels() {
        guild.clientId = "client-a";

        MessageEmbed refusal = setup.flipStreaming(GUILD).orElseThrow();

        assertEquals("Set a channel for Rolls, Foundry chat, Encounter tracker, Scene changes or "
            + "Character sheets first. Use `/settings` → Set channels.", refusal.getDescription());
        assertFalse(guild.sseEnabled);
        verifyNoInteractions(sse);
    }

    @Test
    void streamingWithNoWorldNamesTheWorldStep() {
        guild.rollChannelId = "700";

        MessageEmbed refusal = setup.flipStreaming(GUILD).orElseThrow();

        assertEquals(Texts.NO_WORLD, refusal.getDescription());
        assertFalse(guild.sseEnabled);
    }

    @Test
    void whisperSyncFlipsAndKeepsAQuietStreamQuiet() {
        assertTrue(setup.flipWhisperSync(GUILD).isEmpty());
        assertTrue(guild.whisperSync);
        assertTrue(setup.flipWhisperSync(GUILD).isEmpty());
        assertFalse(guild.whisperSync);
        verifyNoInteractions(sse);
    }

    @Test
    void findClientReturnsTheCurrentWorldOnly() throws Exception {
        FoundryCoreClient core = mock(FoundryCoreClient.class);
        when(core.getClients(any())).thenReturn(new ObjectMapper().readTree(
            "[{\"clientId\":\"client-a\",\"worldTitle\":\"Alpha\"},"
                + "{\"clientId\":\"client-b\",\"customName\":\"Bravo\",\"worldTitle\":\"B\"}]"));

        guild.clientId = "client-b";
        assertEquals("Bravo", SetupCommands.findClient(core, guild).map(SetupCommands::worldName).orElseThrow());
        guild.clientId = "client-c";
        assertTrue(SetupCommands.findClient(core, guild).isEmpty());
        guild.clientId = " ";
        assertTrue(SetupCommands.findClient(core, guild).isEmpty());
        verify(core, times(2)).getClients(guild);
    }

    @Test
    void findClientMatchesTheClientIdOnly() throws Exception {
        FoundryCoreClient core = mock(FoundryCoreClient.class);
        when(core.getClients(any())).thenReturn(new ObjectMapper().readTree(
            "[{\"id\":\"client-a\",\"worldTitle\":\"Alpha\"}]"));
        guild.clientId = "client-a";

        assertTrue(SetupCommands.findClient(core, guild).isEmpty());
    }

    @Test
    void findClientIsEmptyWhenTheListReadFails() {
        FoundryCoreClient core = mock(FoundryCoreClient.class);
        when(core.getClients(any())).thenThrow(new RelayException("offline"));
        guild.clientId = "client-a";

        assertTrue(SetupCommands.findClient(core, guild).isEmpty());
    }
}
