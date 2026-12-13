package io.github.threehats.portal.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.format.Texts;
import io.github.threehats.portal.interaction.BotHook;
import io.github.threehats.portal.interaction.BotHookAction;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.BoundKeys;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.sse.SseSubscriptionManager;
import io.vertx.core.Future;
import io.vertx.core.Handler;
import io.vertx.core.Vertx;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.channel.concrete.PrivateChannel;
import net.dv8tion.jda.api.requests.RestAction;
import net.dv8tion.jda.api.requests.restaction.CacheRestAction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The "Relay connected" text names the world step when no world is online. A pairing outcome
 * that the hook cannot carry goes to the admin as a direct message. An expiry by the bot clock
 * and an expiry by the relay status give the same message. Each pairing deletes the links
 * of the guild and says so.
 */
class KeyRequestPollerTest {

    private static final String ADMIN = "111111111111111111";

    /** A hook whose send fails on the callback, as an expired JDA hook does. */
    private static final class FailingHook implements BotHook {
        private BotHookAction failing() {
            return new BotHookAction() {
                @Override public BotHookAction addEmbeds(MessageEmbed... embeds) { return this; }
                @Override public void queue() {}
                @Override public void queue(Runnable onSuccess, Consumer<Throwable> onFailure) {
                    onFailure.accept(new IllegalStateException("Unknown Webhook"));
                }
            };
        }
        @Override public BotHookAction sendMessageEmbeds(MessageEmbed first, MessageEmbed... rest) { return failing(); }
        @Override public BotHookAction sendMessage(String message) { return failing(); }
        @Override public BotHookAction sendFiles(net.dv8tion.jda.api.utils.FileUpload... files) { return failing(); }
        @Override public BotHookAction editOriginalEmbeds(MessageEmbed... embeds) { return failing(); }
    }

    /** A hook that keeps each embed that it sends. */
    private static final class RecordingHook implements BotHook {
        final List<MessageEmbed> sent = new ArrayList<>();
        private BotHookAction action() {
            return new BotHookAction() {
                @Override public BotHookAction addEmbeds(MessageEmbed... embeds) { return this; }
                @Override public void queue() {}
            };
        }
        @Override public BotHookAction sendMessageEmbeds(MessageEmbed first, MessageEmbed... rest) {
            sent.add(first);
            return action();
        }
        @Override public BotHookAction sendMessage(String message) { return action(); }
        @Override public BotHookAction sendFiles(net.dv8tion.jda.api.utils.FileUpload... files) { return action(); }
        @Override public BotHookAction editOriginalEmbeds(MessageEmbed... embeds) { return action(); }
    }

    private KeyRequestPoller poller;
    private AtomicReference<Handler<Long>> tick;
    private JDA jda;
    private FoundryRelayClient relay;
    private GuildConfigRepository guilds;
    private UserMappingRepository links;
    private BoundKeys boundKeys;
    private LinkVerificationService linkVerification;
    private FoundryCoreClient core;
    private SseSubscriptionManager sse;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        Vertx vertx = mock(Vertx.class);
        tick = new AtomicReference<>();
        when(vertx.setPeriodic(anyLong(), any(Handler.class))).thenAnswer(call -> {
            tick.set(call.getArgument(1));
            return 1L;
        });
        when(vertx.executeBlocking(any(Callable.class))).thenAnswer(call -> {
            try {
                return Future.succeededFuture(((Callable<?>) call.getArgument(0)).call());
            } catch (RuntimeException e) {
                return Future.failedFuture(e);
            }
        });
        relay = mock(FoundryRelayClient.class);
        poller = new KeyRequestPoller();
        inject("vertx", vertx);
        inject("relayClient", relay);
        guilds = mock(GuildConfigRepository.class);
        links = mock(UserMappingRepository.class);
        linkVerification = mock(LinkVerificationService.class);
        inject("guildConfigRepo", guilds);
        inject("userMappingRepo", links);
        inject("linkVerification", linkVerification);
        inject("keyCipher", mock(KeyCipher.class));
        sse = mock(SseSubscriptionManager.class);
        inject("sseManager", sse);
        inject("scopeRefresher", mock(ScopeRefresher.class));
        core = mock(FoundryCoreClient.class);
        inject("coreClient", core);
        boundKeys = new BoundKeys(null);
        inject("boundKeys", boundKeys);

        jda = mock(JDA.class);
    }

    private void inject(String name, Object value) throws Exception {
        Field field = KeyRequestPoller.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(poller, value);
    }

    /** Runs one tick of a request that ends at {@code expiresAt}, and gives the embed sent. */
    private MessageEmbed outcome(Instant expiresAt) {
        RecordingHook hook = new RecordingHook();
        poller.startPolling("900", "https://relay.example", "PAIR-CODE", ADMIN, hook, expiresAt, jda);
        tick.get().handle(1L);
        assertEquals(1, hook.sent.size());
        return hook.sent.get(0);
    }

    /** Starts a request that expired, thus the first tick sends the expiry message. */
    private void expireWithFailingHook(String discordUserId) {
        poller.startPolling("900", "https://relay.example", "PAIR-CODE", discordUserId, new FailingHook(),
            Instant.now().minusSeconds(1), jda);
        tick.get().handle(1L);
    }

    @Test
    void withNoWorldTheFirstNextStepIsChooseWorld() {
        String text = KeyRequestPoller.connectedText(null, false, List.of(), false, false);

        String steps = text.substring(text.indexOf("Next steps:\n") + "Next steps:\n".length());
        assertTrue(steps.startsWith("- No Foundry world is online now. Open your world with the REST API "
            + "module active, then use `/settings` → Choose world.\n"), text);
        assertFalse(text.contains("Client ID"), text);
        assertTrue(text.contains("- After you choose the world, click **Link your Foundry user** on the "
            + "World connected message and choose your Foundry user\n"), text);
    }

    @Test
    void withAWorldTheNextStepsStartWithTheChannels() {
        String text = KeyRequestPoller.connectedText("client-a", true, List.of(), false, false);

        assertTrue(text.contains("Client ID: `client-a`"), text);
        assertTrue(text.contains("Next steps:\n- `/settings` → Set channels, then turn on Streaming\n"
            + "- Click **Link your Foundry user** below and choose your Foundry user\n"), text);
        assertFalse(text.contains("Choose world"), text);
    }

    @Test
    void aWorldWithAGmLinkGetsNoLinkStep() {
        String text = KeyRequestPoller.connectedText("client-a", false, List.of(), false, false);

        assertFalse(text.contains("Link your Foundry user"), text);
        assertTrue(text.contains("- Each player runs `/link`"), text);
    }

    @Test
    void anAnswerWithNoScopeListMissesEveryRequiredScope() throws Exception {
        assertEquals(KeyRequestPoller.REQUIRED_SCOPES,
            KeyRequestPoller.missingScopes(new ObjectMapper().readTree("{}").path("scopes")));
        assertEquals(List.of(), KeyRequestPoller.missingScopes(
            new ObjectMapper().valueToTree(KeyRequestPoller.REQUIRED_SCOPES)));
    }

    @Test
    void aMissingScopeNamesTheScopeAndTheRepairStep() {
        String text = KeyRequestPoller.connectedText("client-a", true, List.of("chat:write"), false, false);

        assertTrue(text.contains("`chat:write`. " + Texts.REPAIR_RELAY), text);
    }

    @Test
    void theClockAndTheRelayStatusGiveTheSameExpiryMessage() throws Exception {
        when(relay.pollKeyStatus("https://relay.example", "PAIR-CODE"))
            .thenReturn(new ObjectMapper().readTree("{\"status\":\"expired\"}"));

        MessageEmbed byClock = outcome(Instant.now().minusSeconds(1));
        MessageEmbed byRelay = outcome(Instant.now().plusSeconds(600));

        assertEquals("Connection expired", byClock.getTitle());
        assertEquals(byClock.getTitle(), byRelay.getTitle());
        assertEquals(byClock.getDescription(), byRelay.getDescription());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aFailedHookSendGoesToTheAdminAsADirectMessage() {
        CacheRestAction<PrivateChannel> open = mock(CacheRestAction.class);
        RestAction<Object> send = mock(RestAction.class);
        when(jda.openPrivateChannelById(ADMIN)).thenReturn(open);
        when(open.flatMap(any())).thenReturn((RestAction) send);

        expireWithFailingHook(ADMIN);

        verify(send).queue(any(), any());
    }

    @Test
    void withNoAdminIdAFailedHookSendOpensNoDirectMessage() {
        expireWithFailingHook(null);

        assertEquals(0, org.mockito.Mockito.mockingDetails(jda).getInvocations().stream()
            .filter(i -> i.getMethod().getName().equals("openPrivateChannelById")).count());
    }

    /**
     * Approves a pairing of guild 900 with {@code newUrl}, and gives the "Relay connected" embed.
     * A null {@code storedUrl} is a first pairing.
     */
    private MessageEmbed approve(String storedUrl, String newUrl) throws Exception {
        if (storedUrl != null) {
            GuildConfig stored = new GuildConfig();
            stored.guildId = "900";
            stored.relayUrl = storedUrl;
            when(guilds.findById("900", jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)).thenReturn(stored);
        }
        when(relay.pollKeyStatus(newUrl, "PAIR-CODE")).thenReturn(new ObjectMapper().readTree(
            "{\"status\":\"approved\",\"apiKey\":\"KEY\",\"clientIds\":[\"fvtt_aaaa\"],\"scopes\":[\"chat:read\"]}"));
        RecordingHook hook = new RecordingHook();
        poller.startPolling("900", newUrl, "PAIR-CODE", ADMIN, hook, Instant.now().plusSeconds(600), jda);
        tick.get().handle(1L);
        assertEquals(1, hook.sent.size());
        assertEquals("Relay connected", hook.sent.get(0).getTitle());
        return hook.sent.get(0);
    }

    /**
     * Approves a pairing with a key for all worlds, which names no world, while the relay lists
     * {@code clients}. Gives the "Relay connected" text.
     */
    private String approveAllWorlds(String clients) throws Exception {
        AtomicReference<GuildConfig> row = new AtomicReference<>();
        org.mockito.Mockito.doAnswer(call -> {
            row.set(call.getArgument(0));
            return null;
        }).when(guilds).upsert(any());
        when(guilds.findByGuildId("900")).thenAnswer(call -> java.util.Optional.ofNullable(row.get()));
        when(guilds.inTransaction(any())).thenAnswer(
            call -> ((java.util.function.Supplier<?>) call.getArgument(0)).get());
        when(core.getClients(any())).thenReturn(new ObjectMapper().readTree(clients));
        when(linkVerification.pairingLinkOpen(any(), org.mockito.ArgumentMatchers.eq(ADMIN)))
            .thenAnswer(call -> ((GuildConfig) call.getArgument(0)).clientId != null);
        when(relay.pollKeyStatus("https://relay.example", "PAIR-CODE")).thenReturn(new ObjectMapper().readTree(
            "{\"status\":\"approved\",\"apiKey\":\"KEY\",\"clientIds\":[],\"scopes\":[\"chat:read\"]}"));
        RecordingHook hook = new RecordingHook();
        poller.startPolling("900", "https://relay.example", "PAIR-CODE", ADMIN, hook,
            Instant.now().plusSeconds(600), jda);
        tick.get().handle(1L);
        assertEquals("Relay connected", hook.sent.get(0).getTitle());
        return hook.sent.get(0).getDescription();
    }

    @Test
    void aKeyForAllWorldsTakesTheOneWorldThatIsOnline() throws Exception {
        String text = approveAllWorlds("[{\"clientId\":\"fvtt_off\",\"isOnline\":false},"
            + "{\"clientId\":\"fvtt_on\",\"isOnline\":true}]");

        assertEquals("fvtt_on", guilds.findByGuildId("900").orElseThrow().clientId);
        assertTrue(text.contains("Client ID: `fvtt_on`"), text);
        assertTrue(text.contains("- Click **Link your Foundry user** below"), text);
        assertFalse(text.contains("No Foundry world is online"), text);
        org.mockito.ArgumentCaptor<GuildConfig> granted = org.mockito.ArgumentCaptor.forClass(GuildConfig.class);
        verify(linkVerification).allowPairingLink(granted.capture(), org.mockito.ArgumentMatchers.eq(ADMIN), any());
        assertEquals("fvtt_on", granted.getValue().clientId, "the grant is for the chosen world");
    }

    @Test
    void aKeyForAllWorldsWithTwoWorldsOnlineSendsTheAdminToChooseWorld() throws Exception {
        String text = approveAllWorlds("[{\"clientId\":\"fvtt_a\",\"isOnline\":true},"
            + "{\"clientId\":\"fvtt_b\",\"isOnline\":true}]");

        assertEquals(null, guilds.findByGuildId("900").orElseThrow().clientId);
        assertTrue(text.contains("- More than one Foundry world is online. Use `/settings` → Choose world to "
            + "select the world.\n"), text);
        assertFalse(text.contains("No Foundry world is online"), text);
    }

    @Test
    void aKeyForAllWorldsWithNoWorldOnlineSaysSo() throws Exception {
        String text = approveAllWorlds("[{\"clientId\":\"fvtt_off\",\"isOnline\":false}]");

        assertEquals(null, guilds.findByGuildId("900").orElseThrow().clientId);
        assertTrue(text.contains("- No Foundry world is online now."), text);
    }

    @Test
    void aPairingDropsTheUserBindingOfThePreviousKey() throws Exception {
        GuildConfig guild = new GuildConfig();
        guild.guildId = "900";
        boundKeys.record("900", new ObjectMapper().readTree("{\"userBinding\":{\"userId\":\"gmUser0000000001\"}}"));
        assertTrue(boundKeys.refuses(guild));

        approve("https://relay.example", "https://relay.example");

        assertFalse(boundKeys.refuses(guild), "the Link button of the pairing message must not get the bound key text");
    }

    @Test
    void aPairingOnTheSameRelayDeletesTheLinksAndSaysSo() throws Exception {
        when(links.deleteGuild("900")).thenReturn(2L);

        MessageEmbed card = approve("https://relay.example", "https://relay.example");

        verify(links).deleteGuild("900");
        verify(linkVerification).dropUserLists("900");
        assertTrue(card.getDescription().contains(Texts.LINKS_REMOVED), card.getDescription());
    }

    @Test
    void aFailureAfterTheKeyStoreStillSaysThatTheKeyIsSavedAndThatTheLinksAreGone() throws Exception {
        when(links.deleteGuild("900")).thenReturn(2L);
        org.mockito.Mockito.doThrow(new IllegalStateException("database")).when(linkVerification).endRequests("900");

        MessageEmbed card = approve("https://relay.example", "https://relay.example");

        assertEquals("The bot saved the relay key.\n\n" + Texts.LINKS_REMOVED + "\n\nA later step of the setup "
            + "failed, thus the bot stopped the streams. The relay connection is good. Open `/settings`, use "
            + "Choose world, then turn Streaming off and on.", card.getDescription());
        verify(sse).unsubscribe("900");
    }

    @Test
    void aPairingWithNoLinksSaysNothingAboutLinks() throws Exception {
        when(links.deleteGuild("900")).thenReturn(0L);

        MessageEmbed card = approve("https://relay.example", "https://other.example");

        verify(linkVerification).dropUserLists("900");
        assertFalse(card.getDescription().contains(Texts.LINKS_REMOVED), card.getDescription());
    }

    @Test
    void aFirstPairingSaysNothingAboutLinks() throws Exception {
        MessageEmbed card = approve(null, "https://relay.example");

        assertFalse(card.getDescription().contains(Texts.LINKS_REMOVED), card.getDescription());
    }

    @Test
    void aPairingEndsTheOpenLinkRequestsOfTheGuildAfterItLocksTheGuildRow() throws Exception {
        approve("https://relay.example", "https://relay.example");

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(guilds, links, linkVerification);
        order.verify(guilds).findById("900", jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        order.verify(links).deleteGuild("900");
        order.verify(linkVerification).endRequests("900");
    }

    @Test
    void aPairingWhileALinkRequestIsOpenEndsThatRequestWithNoLink() throws Exception {
        FoundryRelayClient previousRelay = mock(FoundryRelayClient.class);
        FoundryCoreClient core = new FoundryCoreClient();
        Field client = FoundryCoreClient.class.getDeclaredField("client");
        client.setAccessible(true);
        client.set(core, previousRelay);
        LinkVerificationService service = new LinkVerificationService(core, links, java.time.Clock.systemUTC());
        service.vertx = mock(Vertx.class);
        when(service.vertx.setPeriodic(anyLong(), any())).thenReturn(7L);
        inject("linkVerification", service);
        GuildConfig asRead = new GuildConfig();
        asRead.guildId = "900";
        asRead.clientId = "fvtt_aaaa";
        asRead.relayUrl = "https://relay.example";
        when(previousRelay.post(org.mockito.ArgumentMatchers.same(asRead),
            org.mockito.ArgumentMatchers.eq("/players/prompt"), org.mockito.ArgumentMatchers.anyMap()))
            .thenReturn(new ObjectMapper().readTree("{\"id\":\"p1\"}"));
        LinkVerificationService.PendingLink pending = service.start(asRead, "222222222222222222", "Mallory",
            "mallory", new LinkVerificationService.FoundryUser("GmUser", "Gamemaster", 4)).pending();
        List<LinkVerificationService.Outcome> outcomes = new ArrayList<>();
        service.watch(pending, outcomes::add);

        approve("https://relay.example", "https://relay.example");

        assertEquals(1, outcomes.size());
        assertEquals(LinkVerificationService.Result.GUILD_CHANGED, outcomes.get(0).result());
        verify(service.vertx).cancelTimer(7L);
        verify(links, never()).saveCodeLinkOfPairing(any(), any(), any(), any(), any());
    }

    @Test
    void theMemberWhoPairedGetsThePairingGrantAfterTheDelete() throws Exception {
        when(links.deleteGuild("900")).thenReturn(1L);

        approve("https://relay.example", "https://relay.example");

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(links, linkVerification);
        order.verify(links).deleteGuild("900");
        order.verify(linkVerification).allowPairingLink(any(), org.mockito.ArgumentMatchers.eq(ADMIN), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aLateAnswerOfAnEarlierPairingChangesNothing() throws Exception {
        Vertx vertx = mock(Vertx.class);
        when(vertx.setPeriodic(anyLong(), any(Handler.class))).thenAnswer(call -> {
            tick.set(call.getArgument(1));
            return 1L;
        });
        List<io.vertx.core.Promise<Object>> inFlight = new ArrayList<>();
        when(vertx.executeBlocking(any(Callable.class))).thenAnswer(call -> {
            io.vertx.core.Promise<Object> promise = io.vertx.core.Promise.promise();
            inFlight.add(promise);
            return promise.future();
        });
        inject("vertx", vertx);
        RecordingHook first = new RecordingHook();
        RecordingHook second = new RecordingHook();
        poller.startPolling("900", "https://first.example", "CODE-A", ADMIN, first,
            Instant.now().plusSeconds(600), jda);
        tick.get().handle(1L);
        poller.startPolling("900", "https://second.example", "CODE-B", "222222222222222222", second,
            Instant.now().plusSeconds(600), jda);

        inFlight.get(0).complete(new ObjectMapper().readTree(
            "{\"status\":\"approved\",\"apiKey\":\"KEY-A\",\"clientIds\":[\"fvtt_aaaa\"]}"));

        assertEquals(1, inFlight.size(), "no store of the key of the first relay");
        assertTrue(first.sent.isEmpty());
        verify(guilds, never()).findByGuildId(any());
        verify(linkVerification, never()).allowPairingLink(any(), any(), any());
        when(relay.pollKeyStatus("https://second.example", "CODE-B")).thenReturn(
            new ObjectMapper().readTree("{\"status\":\"denied\"}"));
        tick.get().handle(1L);
        inFlight.get(1).complete(relay.pollKeyStatus("https://second.example", "CODE-B"));
        assertEquals("Connection denied", second.sent.get(0).getTitle(), "the second pairing still polls");
    }

    @Test
    void anApprovalWithNoKeyKeepsTheStoredKey() throws Exception {
        when(relay.pollKeyStatus("https://relay.example", "PAIR-CODE"))
            .thenReturn(new ObjectMapper().readTree("{\"status\":\"approved\"}"));

        MessageEmbed card = outcome(Instant.now().plusSeconds(600));

        assertEquals("Connection failed", card.getTitle());
        assertEquals(KeyRequestPoller.NO_KEY, card.getDescription());
        verify(guilds, never()).findByGuildId(any());
        verify(guilds, never()).upsert(any());
        verify(relay, never()).revokeKey(any(), any());
        verify(linkVerification, never()).allowPairingLink(any(), any(), any());
        tick.get().handle(1L);
        verify(relay).pollKeyStatus("https://relay.example", "PAIR-CODE");
    }

    @Test
    void theRelayCannotMakeThePollLongerThanTheLimit() {
        Instant now = Instant.parse("2026-12-01T10:00:00Z");

        assertEquals(now.plus(KeyRequestPoller.MAX_POLL), KeyRequestPoller.pollEnd("9999-12-31T23:59:59Z", now));
        assertEquals(Instant.parse("2026-12-01T10:10:00Z"), KeyRequestPoller.pollEnd("2026-12-01T10:10:00Z", now));
        assertEquals(Instant.parse("2026-12-01T10:10:00Z"), KeyRequestPoller.pollEnd("", now));
        assertEquals(java.time.Duration.ofMinutes(15), KeyRequestPoller.MAX_POLL);
    }

    @Test
    void anExpiryOfTheRelayWithStatus410EndsThePoll() {
        when(relay.pollKeyStatus("https://relay.example", "PAIR-CODE"))
            .thenThrow(new RelayException("Request failed", 410));

        MessageEmbed card = outcome(Instant.now().plusSeconds(600));

        assertEquals("Connection expired", card.getTitle());
        assertEquals(KeyRequestPoller.EXPIRED, card.getDescription());
        tick.get().handle(1L);
        verify(relay).pollKeyStatus("https://relay.example", "PAIR-CODE");
    }

    @Test
    void aKeyThatTheRelayAlreadyGaveOutEndsThePoll() throws Exception {
        when(relay.pollKeyStatus("https://relay.example", "PAIR-CODE"))
            .thenThrow(new RelayException("API key has already been retrieved", 409));
        MessageEmbed byStatus = outcome(Instant.now().plusSeconds(600));
        tick.get().handle(1L);
        verify(relay).pollKeyStatus("https://relay.example", "PAIR-CODE");

        org.mockito.Mockito.doReturn(new ObjectMapper().readTree("{\"status\":\"exchanged\"}"))
            .when(relay).pollKeyStatus("https://relay.example", "PAIR-CODE");
        MessageEmbed byBody = outcome(Instant.now().plusSeconds(600));

        assertEquals("Connection failed", byStatus.getTitle());
        assertEquals(KeyRequestPoller.EXCHANGED, byStatus.getDescription());
        assertEquals(KeyRequestPoller.EXCHANGED, byBody.getDescription());
    }

    @Test
    void aFailureThatCanPassKeepsThePollOn() {
        when(relay.pollKeyStatus("https://relay.example", "PAIR-CODE"))
            .thenThrow(new RelayException("Bad gateway", 502));
        RecordingHook hook = new RecordingHook();
        poller.startPolling("900", "https://relay.example", "PAIR-CODE", ADMIN, hook,
            Instant.now().plusSeconds(600), jda);

        tick.get().handle(1L);
        tick.get().handle(1L);

        assertTrue(hook.sent.isEmpty());
        verify(relay, org.mockito.Mockito.times(2)).pollKeyStatus("https://relay.example", "PAIR-CODE");
    }
}
