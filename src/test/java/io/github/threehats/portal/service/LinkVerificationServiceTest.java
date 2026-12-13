package io.github.threehats.portal.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.UserMapping;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.persistence.UserMappingRepository.Stored;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.relay.RelayException;
import io.github.threehats.portal.service.LinkVerificationService.FoundryUser;
import io.github.threehats.portal.service.LinkVerificationService.Outcome;
import io.github.threehats.portal.service.LinkVerificationService.PendingLink;
import io.github.threehats.portal.service.LinkVerificationService.Result;
import io.github.threehats.portal.service.LinkVerificationService.Start;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Proves that a link needs the right code from the target Foundry user, and that the pairing
 * link with no code is one link, for one member, in its window, to a GM user.
 */
class LinkVerificationServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String TARGET = "TargetUser000001";
    private static final String TWIN = "TwinUser00000002";
    private static final String GM = "GmUser0000000003";
    private static final String DISCORD = "111111111111111111";
    private static final String PROMPT = "prompt_1_abc";

    private FoundryRelayClient relay;
    private UserMappingRepository links;
    private MutableClock clock;
    private LinkVerificationService service;
    private GuildConfig guild;
    private final List<LogRecord> logged = new ArrayList<>();
    private final Handler capture = new Handler() {
        @Override public void publish(LogRecord record) { logged.add(record); }
        @Override public void flush() {}
        @Override public void close() {}
    };

    @BeforeEach
    void setUp() throws Exception {
        relay = mock(FoundryRelayClient.class);
        FoundryCoreClient core = new FoundryCoreClient();
        Field field = FoundryCoreClient.class.getDeclaredField("client");
        field.setAccessible(true);
        field.set(core, relay);
        links = mock(UserMappingRepository.class);
        clock = new MutableClock(Instant.parse("2026-10-04T12:00:00Z"));
        service = new LinkVerificationService(core, links, clock);
        guild = new GuildConfig();
        guild.guildId = "900";
        guild.clientId = "client-a";
        guild.relayUrl = "http://relay.test";

        // GET /user wraps the user in "data", and GET /players/prompt/{id} does not. Both
        // fixtures match the answers of the module.
        when(relay.post(eq(guild), eq("/players/prompt"), anyMap()))
            .thenReturn(json("{\"id\":\"" + PROMPT + "\",\"visibility\":\"gm-only\"}"));
        when(relay.get(eq(guild), eq("/user"), anyMap()))
            .thenReturn(json("{\"type\":\"get-user-result\",\"data\":{\"id\":\"" + TARGET
                + "\",\"name\":\"Alice\",\"role\":1}}"));

        when(links.saveCodeLinkOfPairing(any(), anyString(), anyString(), any(), any())).thenReturn(true);

        Logger logger = Logger.getLogger(LinkVerificationService.class.getName());
        logger.addHandler(capture);
    }

    @AfterEach
    void tearDown() {
        Logger.getLogger(LinkVerificationService.class.getName()).removeHandler(capture);
    }

    // ---------------------------------------------------------------- helpers

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private PendingLink startFor(String foundryUserId) {
        Start start = service.start(guild, DISCORD, "Alice", "alice_real", new FoundryUser(foundryUserId, "Alice", 1));
        assertTrue(start.started(), String.valueOf(start.refusal()));
        return start.pending();
    }

    private void answer(String status, String respondedById, String value) {
        String responder = respondedById == null ? "null" : "\"" + respondedById + "\"";
        when(relay.get(eq(guild), eq("/players/prompt/" + PROMPT), anyMap())).thenReturn(json(
            "{\"id\":\"" + PROMPT + "\",\"status\":\"" + status + "\",\"responses\":["
                + "{\"targetId\":\"" + TARGET + "\",\"targetName\":\"Alice\",\"responded\":true,"
                + "\"respondedBy\":\"Alice\",\"respondedById\":" + responder + ","
                + "\"value\":\"" + value + "\"}]}"));
    }

    private void pending() {
        when(relay.get(eq(guild), eq("/players/prompt/" + PROMPT), anyMap())).thenReturn(json(
            "{\"id\":\"" + PROMPT + "\",\"status\":\"pending\",\"responses\":["
                + "{\"targetId\":\"" + TARGET + "\",\"responded\":false,\"respondedBy\":null,"
                + "\"respondedById\":null,\"value\":null}]}"));
    }

    private void assertNoLink() {
        verify(links, never()).saveCodeLinkOfPairing(any(), anyString(), anyString(), any(), any());
    }

    // ---------------------------------------------------------------- tests

    @Test
    void theRightCodeFromTheTargetLinks() {
        PendingLink link = startFor(TARGET);
        answer("answered", TARGET, "  " + link.code().toLowerCase() + " ");

        Outcome outcome = service.check(link);

        assertEquals(Result.LINKED, outcome.result());
        verify(links).saveCodeLinkOfPairing(guild, DISCORD, TARGET, "Alice", 1);
    }

    @Test
    void aGmAnswerForTheTargetRefusesEvenWithTheRightCode() {
        PendingLink link = startFor(TARGET);
        answer("answered", GM, link.code());

        assertEquals(Result.OTHER_RESPONDER, service.check(link).result());
        assertNoLink();
    }

    @Test
    void aWrongCodeRefuses() {
        PendingLink link = startFor(TARGET);
        answer("answered", TARGET, "WRONG1");

        assertEquals(Result.WRONG_CODE, service.check(link).result());
        assertNoLink();
    }

    @Test
    void aTimeoutRefuses() {
        PendingLink link = startFor(TARGET);
        pending();
        assertEquals(Result.PENDING, service.check(link).result());

        clock.advance(Duration.ofSeconds(LinkVerificationService.PROMPT_TIMEOUT_SECONDS + 31));

        assertEquals(Result.EXPIRED, service.check(link).result());
        assertNoLink();
    }

    @Test
    void anExpiredPromptRefuses() {
        PendingLink link = startFor(TARGET);
        when(relay.get(eq(guild), eq("/players/prompt/" + PROMPT), anyMap())).thenReturn(json(
            "{\"status\":\"expired\",\"responses\":[{\"targetId\":\"" + TARGET + "\",\"responded\":false}]}"));

        assertEquals(Result.EXPIRED, service.check(link).result());
        assertNoLink();
    }

    @Test
    void aStatusWithNoResponderIdRefusesAndAsksForTheNewModule() {
        PendingLink link = startFor(TARGET);
        when(relay.get(eq(guild), eq("/players/prompt/" + PROMPT), anyMap())).thenReturn(json(
            "{\"status\":\"answered\",\"responses\":[{\"targetId\":\"" + TARGET + "\",\"responded\":true,"
                + "\"respondedBy\":\"Alice\",\"value\":\"" + link.code() + "\"}]}"));

        Outcome outcome = service.check(link);

        assertEquals(Result.OLD_MODULE, outcome.result());
        assertTrue(outcome.message().contains("4.0.0"), outcome.message());
        assertNoLink();
    }

    @Test
    void aRequestWhoseGuildRowChangedStoresNoLinkAndSaysSo() {
        when(links.saveCodeLinkOfPairing(any(), anyString(), anyString(), any(), any())).thenReturn(false);
        PendingLink link = startFor(TARGET);
        answer("answered", TARGET, link.code());

        Outcome outcome = service.check(link);

        assertEquals(Result.GUILD_CHANGED, outcome.result());
        assertTrue(outcome.message().contains("did not store a link"), outcome.message());
        clock.advance(Duration.ofSeconds(1));
        assertTrue(service.start(guild, DISCORD, "Alice", "alice_real", new FoundryUser(TARGET, "Alice", 1))
            .started(), "the request is closed");
    }

    @Test
    void aPairingEndsEachWatchedRequestOfTheGuildWithNoLink() {
        service.vertx = mock(io.vertx.core.Vertx.class);
        when(service.vertx.setPeriodic(org.mockito.ArgumentMatchers.anyLong(), any())).thenReturn(7L);
        PendingLink link = startFor(TARGET);
        List<Outcome> outcomes = new ArrayList<>();
        service.watch(link, outcomes::add);

        service.endRequests("9");
        assertTrue(outcomes.isEmpty(), "a different guild keeps its requests");
        service.endRequests(guild.guildId);
        service.endRequests(guild.guildId);

        assertEquals(1, outcomes.size());
        assertEquals(Result.GUILD_CHANGED, outcomes.get(0).result());
        verify(service.vertx).cancelTimer(7L);
        assertNoLink();
        clock.advance(Duration.ofSeconds(1));
        assertTrue(service.start(guild, DISCORD, "Alice", "alice_real", new FoundryUser(TARGET, "Alice", 1))
            .started(), "the request is closed");
    }

    @Test
    void aDroppedUserListIsReadAgain() {
        when(relay.get(eq(guild), eq("/users"), anyMap())).thenReturn(json(
            "{\"data\":[{\"id\":\"" + TARGET + "\",\"name\":\"Alice\",\"role\":1}]}"));
        assertEquals("Alice", service.users(guild).get(0).name());
        when(relay.get(eq(guild), eq("/users"), anyMap())).thenReturn(json(
            "{\"data\":[{\"id\":\"" + TARGET + "\",\"name\":\"Mallory\",\"role\":4}]}"));
        assertEquals("Alice", service.users(guild).get(0).name(), "the copy");

        service.dropUserLists("9");
        assertEquals("Alice", service.users(guild).get(0).name(), "a different guild keeps its copy");
        service.dropUserLists(guild.guildId);

        assertEquals("Mallory", service.users(guild).get(0).name());
    }

    @Test
    void onlyTheTargetIdLinksWhenTwoUsersShareTheName() {
        when(relay.get(eq(guild), eq("/users"), anyMap())).thenReturn(json(
            "{\"data\":[{\"id\":\"" + TARGET + "\",\"name\":\"Alice\",\"role\":1},"
                + "{\"id\":\"" + TWIN + "\",\"name\":\"Alice\",\"role\":1}]}"));
        assertTrue(service.findUser(guild, "Alice").isEmpty(), "a shared name must not pick a user");
        assertEquals(TARGET, service.findUser(guild, TARGET).orElseThrow().id());

        PendingLink link = startFor(TARGET);
        answer("answered", TWIN, link.code());
        assertEquals(Result.OTHER_RESPONDER, service.check(link).result());
        assertNoLink();

        clock.advance(Duration.ofSeconds(1));
        PendingLink again = startFor(TARGET);
        answer("answered", TARGET, again.code());
        assertEquals(Result.LINKED, service.check(again).result());
        verify(links).saveCodeLinkOfPairing(guild, DISCORD, TARGET, "Alice", 1);
    }

    @Test
    void theFourthStartInTenMinutesRefuses() {
        for (int i = 0; i < LinkVerificationService.MAX_STARTS; i++) {
            PendingLink link = startFor(TARGET);
            answer("answered", TARGET, "WRONG1");
            service.check(link);
            clock.advance(Duration.ofMinutes(1));
        }

        Start fourth = service.start(guild, DISCORD, "Alice", "alice_real", new FoundryUser(TARGET, "Alice", 1));
        assertFalse(fourth.started());

        clock.advance(LinkVerificationService.START_WINDOW);
        assertTrue(service.start(guild, DISCORD, "Alice", "alice_real", new FoundryUser(TARGET, "Alice", 1)).started());
    }

    @Test
    void aStartDropsTheStartsOfOtherUsersThatLeftTheWindow() {
        PendingLink first = startFor(TARGET);
        answer("answered", TARGET, "WRONG1");
        service.check(first);
        assertEquals(1, service.trackedStarters());

        clock.advance(LinkVerificationService.START_WINDOW);
        service.start(guild, "222222222222222222", "Eve", "eve", new FoundryUser(TWIN, "Bob", 1));

        assertEquals(1, service.trackedStarters());
    }

    @Test
    void oneOpenRequestPerDiscordUserAndPerFoundryUser() {
        startFor(TARGET);

        Start sameDiscord = service.start(guild, DISCORD, "Alice", "alice_real", new FoundryUser(TWIN, "Bob", 1));
        Start sameTarget = service.start(guild, "222222222222222222", "Eve", "eve", new FoundryUser(TARGET, "Alice", 1));

        assertFalse(sameDiscord.started());
        assertFalse(sameTarget.started());
    }

    @Test
    void aLateCheckOfARequestThatEndedKeepsTheNewRequestOpen() {
        PendingLink first = startFor(TARGET);
        answer("answered", TARGET, "WRONG1");
        assertEquals(Result.WRONG_CODE, service.check(first).result());
        when(relay.post(eq(guild), eq("/players/prompt"), anyMap()))
            .thenReturn(json("{\"id\":\"prompt_2_def\",\"visibility\":\"gm-only\"}"));
        PendingLink second = startFor(TARGET);
        assertEquals("prompt_2_def", second.promptId());

        assertEquals(Result.WRONG_CODE, service.check(first).result(), "a check that was in flight");

        Start sameDiscord = service.start(guild, DISCORD, "Alice", "alice_real", new FoundryUser(TWIN, "Bob", 1));
        Start sameTarget = service.start(guild, "222222222222222222", "Eve", "eve", new FoundryUser(TARGET, "Alice", 1));
        assertFalse(sameDiscord.started(), "the second request of the member is open");
        assertFalse(sameTarget.started(), "the second request holds the target");
    }

    @Test
    void aPromptThatFailsIsNotAStart() {
        when(relay.post(eq(guild), eq("/players/prompt"), anyMap())).thenThrow(new RelayException("no GM", 404));
        for (int i = 0; i < LinkVerificationService.MAX_STARTS; i++) {
            assertEquals(io.github.threehats.portal.format.Texts.FOUNDRY_UNREACHABLE,
                service.start(guild, DISCORD, "Alice", "alice_real", new FoundryUser(TARGET, "Alice", 1)).refusal());
        }
        org.mockito.Mockito.doReturn(json("{\"id\":\" \"}")).when(relay).post(eq(guild), eq("/players/prompt"), anyMap());
        assertEquals("Foundry did not accept the prompt. Try again.",
            service.start(guild, DISCORD, "Alice", "alice_real", new FoundryUser(TARGET, "Alice", 1)).refusal());

        org.mockito.Mockito.doReturn(json("{\"id\":\"" + PROMPT + "\"}"))
            .when(relay).post(eq(guild), eq("/players/prompt"), anyMap());
        for (int i = 0; i < LinkVerificationService.MAX_STARTS; i++) {
            PendingLink link = startFor(TARGET);
            answer("answered", TARGET, "WRONG1");
            service.check(link);
        }
        assertFalse(service.start(guild, DISCORD, "Alice", "alice_real", new FoundryUser(TARGET, "Alice", 1)).started(),
            "three prompts went to Foundry");
    }

    @Test
    @SuppressWarnings("unchecked")
    void thePromptIsGmOnlyFreeTextAndHasNoUserId() {
        PendingLink link = startFor(TARGET);
        ArgumentCaptor<Map<String, Object>> body = ArgumentCaptor.forClass(Map.class);
        verify(relay).post(eq(guild), eq("/players/prompt"), body.capture());

        assertEquals("gm-only", body.getValue().get("visibility"));
        assertEquals(List.of(TARGET), body.getValue().get("users"));
        assertEquals(LinkVerificationService.PROMPT_TIMEOUT_SECONDS, body.getValue().get("timeoutSeconds"));
        assertFalse(body.getValue().containsKey("options"));
        assertFalse(body.getValue().containsKey("userId"));
        String question = String.valueOf(body.getValue().get("question"));
        assertFalse(question.contains(link.code()));
        assertTrue(question.contains("Alice (@alice_real)"), question);

        answer("answered", TARGET, link.code());
        service.check(link);
        ArgumentCaptor<Map<String, String>> query = ArgumentCaptor.forClass(Map.class);
        verify(relay).get(eq(guild), eq("/user"), query.capture());
        assertEquals(Map.of("id", TARGET), query.getValue());
        verify(relay).get(eq(guild), eq("/players/prompt/" + PROMPT), eq(Map.of()));
    }

    @Test
    void theCodeIsSixCharactersWithNoLookAlikes() {
        String code = startFor(TARGET).code();

        assertEquals(LinkVerificationService.CODE_LENGTH, code.length());
        for (char c : code.toCharArray()) {
            assertTrue(LinkVerificationService.CODE_ALPHABET.indexOf(c) >= 0, code);
        }
        assertFalse(LinkVerificationService.CODE_ALPHABET.matches(".*[01ILO].*"));
    }

    @Test
    void theCodeNeverGoesToALogLine() {
        PendingLink link = startFor(TARGET);
        when(relay.get(eq(guild), eq("/players/prompt/" + PROMPT), anyMap()))
            .thenThrow(new RelayException("boom"));
        clock.advance(Duration.ofHours(1));
        service.check(link);

        PendingLink second = startFor(TARGET);
        answer("answered", TARGET, second.code());
        when(relay.get(eq(guild), eq("/user"), anyMap())).thenThrow(new RelayException("down", 500));
        assertEquals(Result.FAILED, service.check(second).result());

        assertFalse(logged.isEmpty(), "the service must log through java.util.logging for this test");
        for (LogRecord record : logged) {
            String text = String.valueOf(record.getMessage()) + " " + List.of(
                record.getParameters() == null ? new Object[0] : record.getParameters());
            assertFalse(text.contains(link.code()), text);
            assertFalse(text.contains(second.code()), text);
        }
        assertFalse(link.toString().contains(link.code()));
    }

    @Test
    void aFailedPromptSendFreesTheRequest() {
        when(relay.post(eq(guild), eq("/players/prompt"), anyMap())).thenThrow(new RelayException("no GM", 404));

        Start start = service.start(guild, DISCORD, "Alice", "alice_real", new FoundryUser(TARGET, "Alice", 1));

        assertFalse(start.started());
        assertNotNull(start.refusal());
        when(relay.post(eq(guild), eq("/players/prompt"), anyMap()))
            .thenReturn(json("{\"id\":\"" + PROMPT + "\"}"));
        assertTrue(service.start(guild, DISCORD, "Alice", "alice_real", new FoundryUser(TARGET, "Alice", 1)).started());
    }

    // ---------------------------------------------------------------- GM link

    private static final String GM_DISCORD = "222222222222222222";

    private void roleIs(int role) {
        when(relay.get(eq(guild), eq("/user"), anyMap())).thenReturn(json(
            "{\"data\":{\"id\":\"" + TARGET + "\",\"name\":\"Alice\",\"role\":" + role + "}}"));
    }

    @Test
    void aGmLinkToATrustedPlayerSavesWithLinkedBy() {
        roleIs(2);
        when(links.saveGmLinkOfPairing(guild, DISCORD, TARGET, "Alice", 2, GM_DISCORD)).thenReturn(Stored.SAVED);

        Outcome outcome = service.gmLink(guild, DISCORD, TARGET, GM_DISCORD);

        assertEquals(Result.LINKED, outcome.result());
        verify(links).saveGmLinkOfPairing(guild, DISCORD, TARGET, "Alice", 2, GM_DISCORD);
    }

    @Test
    void aGmLinkReadsTheRoleAgainAndRefusesAGmUser() {
        for (int role : new int[] {0, 3, 4}) {
            roleIs(role);

            Outcome outcome = service.gmLink(guild, DISCORD, TARGET, GM_DISCORD);

            assertEquals(Result.NOT_A_PLAYER, outcome.result(), "role " + role);
            assertTrue(outcome.message().contains("/link"), outcome.message());
        }
        verify(links, never()).saveGmLinkOfPairing(any(), anyString(), anyString(), any(), any(), any());
    }

    @Test
    void aGmLinkToAUserThatAnotherMemberHoldsRefuses() {
        roleIs(1);
        when(links.saveGmLinkOfPairing(any(), anyString(), anyString(), any(), any(), any())).thenReturn(Stored.HELD);

        assertEquals(Result.HELD, service.gmLink(guild, DISCORD, TARGET, GM_DISCORD).result());
    }

    @Test
    void aGmLinkOfAPreviousPairingIsNotStored() {
        roleIs(1);
        when(links.saveGmLinkOfPairing(any(), anyString(), anyString(), any(), any(), any()))
            .thenReturn(Stored.GUILD_CHANGED);

        Outcome outcome = service.gmLink(guild, DISCORD, TARGET, GM_DISCORD);

        assertEquals(Result.GUILD_CHANGED, outcome.result());
        assertTrue(outcome.message().contains("did not store a link. Link the member again."), outcome.message());
    }

    @Test
    void aPairingLinkOfAPreviousPairingIsNotStoredAndKeepsTheGrant() {
        allowPairing();
        roleIs(4);
        when(links.savePairingLinkOfPairing(any(), anyString(), anyString(), any(), any()))
            .thenReturn(Stored.GUILD_CHANGED);

        Outcome outcome = service.pairingLink(guild, DISCORD, TARGET);

        assertEquals(Result.GUILD_CHANGED, outcome.result());
        assertTrue(outcome.message().contains("did not store a link. Run `/link` again."), outcome.message());
        assertTrue(service.pairingLinkOpen(guild, DISCORD), "the grant of the new pairing stays");
    }

    @Test
    void aGmLinkToAUserThatIsGoneRefuses() {
        when(relay.get(eq(guild), eq("/user"), anyMap())).thenThrow(new RelayException("User not found", 404));

        assertEquals(Result.USER_GONE, service.gmLink(guild, DISCORD, TARGET, GM_DISCORD).result());
        verify(links, never()).saveGmLinkOfPairing(any(), anyString(), anyString(), any(), any(), any());
    }

    // ---------------------------------------------------------------- pairing link

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"Invalid client ID", "No connected Foundry clients found"})
    void aWorldThatIsNotConnectedIsNotAUserThatIsGone(String relayText) {
        when(relay.get(eq(guild), eq("/user"), anyMap())).thenThrow(new RelayException(relayText, 404));

        Outcome gmLink = service.gmLink(guild, DISCORD, TARGET, "222222222222222222");
        assertEquals(Result.FAILED, gmLink.result());
        assertEquals(io.github.threehats.portal.format.Texts.FOUNDRY_UNREACHABLE + " The bot did not store a link.",
            gmLink.message());

        PendingLink pending = startFor(TARGET);
        answer("answered", TARGET, pending.code());
        Outcome codeLink = service.check(pending);
        assertEquals(Result.FAILED, codeLink.result());
        assertFalse(codeLink.message().contains("not in the world"), codeLink.message());
        assertNoLink();
    }

    private void allowPairing() {
        service.allowPairingLink(guild, DISCORD, clock.instant().plus(Duration.ofMinutes(15)));
    }

    private void assertNoPairingLink() {
        verify(links, never()).savePairingLinkOfPairing(any(), anyString(), anyString(), any(), any());
    }

    @Test
    void thePairingMemberLinksToAGmUserWithNoCode() {
        allowPairing();
        roleIs(4);
        when(links.savePairingLinkOfPairing(guild, DISCORD, TARGET, "Alice", 4)).thenReturn(Stored.SAVED);

        assertTrue(service.pairingLinkOpen(guild, DISCORD));
        assertEquals(Result.LINKED, service.pairingLink(guild, DISCORD, TARGET).result());
        verify(links).savePairingLinkOfPairing(guild, DISCORD, TARGET, "Alice", 4);
        verify(relay, never()).post(eq(guild), eq("/players/prompt"), anyMap());
    }

    @Test
    void aPairingLinkOutsideTheWindowRefuses() {
        allowPairing();
        roleIs(4);
        clock.advance(Duration.ofMinutes(15));

        assertFalse(service.pairingLinkOpen(guild, DISCORD));
        assertEquals(Result.PAIRING_CLOSED, service.pairingLink(guild, DISCORD, TARGET).result());
        assertNoPairingLink();
    }

    @Test
    void aSecondPairingLinkRefuses() {
        allowPairing();
        roleIs(4);
        when(links.savePairingLinkOfPairing(any(), anyString(), anyString(), any(), any())).thenReturn(Stored.SAVED);
        assertEquals(Result.LINKED, service.pairingLink(guild, DISCORD, TARGET).result());

        assertEquals(Result.PAIRING_CLOSED, service.pairingLink(guild, DISCORD, TARGET).result());
        verify(links).savePairingLinkOfPairing(any(), anyString(), anyString(), any(), any());
    }

    @Test
    void aPairingLinkWhenTheWorldHasAGmLinkRefuses() {
        allowPairing();
        roleIs(4);
        UserMapping gm = new UserMapping();
        gm.foundryRole = 3;
        when(links.findVerifiedInWorld("900", "client-a")).thenReturn(List.of(gm));

        assertEquals(Result.PAIRING_CLOSED, service.pairingLink(guild, DISCORD, TARGET).result());
        assertNoPairingLink();
    }

    @Test
    void aPairingLinkForAnotherMemberOrWorldRefuses() {
        allowPairing();
        roleIs(4);

        assertEquals(Result.PAIRING_CLOSED, service.pairingLink(guild, GM_DISCORD, TARGET).result());
        guild.clientId = "client-b";
        assertEquals(Result.PAIRING_CLOSED, service.pairingLink(guild, DISCORD, TARGET).result());
        assertNoPairingLink();
    }

    @Test
    void aPairingWithNoWorldBindsToTheFirstChosenWorld() {
        guild.clientId = null;
        allowPairing();
        assertFalse(service.pairingLinkOpen(guild, DISCORD));

        guild.clientId = "client-a";
        service.bindPairingWorld(guild);
        assertTrue(service.pairingLinkOpen(guild, DISCORD));

        guild.clientId = "client-b";
        service.bindPairingWorld(guild);
        roleIs(4);
        assertFalse(service.pairingLinkOpen(guild, DISCORD));
        assertEquals(Result.PAIRING_CLOSED, service.pairingLink(guild, DISCORD, TARGET).result());
        assertNoPairingLink();

        guild.clientId = "client-a";
        assertTrue(service.pairingLinkOpen(guild, DISCORD));
    }

    @Test
    void aPairingLinkToARole2UserRefuses() {
        allowPairing();
        roleIs(2);

        Outcome outcome = service.pairingLink(guild, DISCORD, TARGET);

        assertEquals(Result.NOT_A_GM, outcome.result());
        assertTrue(outcome.message().contains("/link"), outcome.message());
        assertNoPairingLink();
        assertTrue(service.pairingLinkOpen(guild, DISCORD), "a refused pick keeps the grant");
    }

    @Test
    void aRequestWhoseKeyTheRelayRefusesEndsAndFreesTheMember() {
        PendingLink pending = startFor(TARGET);
        when(relay.get(eq(guild), eq("/players/prompt/" + PROMPT), anyMap()))
            .thenThrow(new RelayException("Invalid API key", 401));

        Outcome outcome = service.check(pending);

        assertEquals(Result.GUILD_CHANGED, outcome.result());
        verify(links, never()).saveCodeLinkOfPairing(any(), anyString(), anyString(), any(), any());
        clock.advance(Duration.ofSeconds(1));
        assertTrue(service.start(guild, DISCORD, "Alice", "alice_real", new FoundryUser(TARGET, "Alice", 1)).started(),
            "the member can start a request on the new pairing");
    }

    @Test
    void aRequestWhoseStatusReadFailsForAnotherCauseStaysOpen() {
        PendingLink pending = startFor(TARGET);
        when(relay.get(eq(guild), eq("/players/prompt/" + PROMPT), anyMap()))
            .thenThrow(new RelayException("Bad gateway", 502));

        assertEquals(Result.PENDING, service.check(pending).result());
    }

    /** Holds the answer of {@code GET /user} for the first call until the test lets it go. */
    private CountDownLatch holdTheFirstUserRead(CountDownLatch inRelay) {
        CountDownLatch free = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        when(relay.get(eq(guild), eq("/user"), anyMap())).thenAnswer(call -> {
            if (calls.incrementAndGet() == 1) {
                inRelay.countDown();
                free.await();
            }
            return json("{\"data\":{\"id\":\"" + TARGET + "\",\"name\":\"Alice\",\"role\":4}}");
        });
        return free;
    }

    @Test
    void aPairingLinkThatWaitsForItsRelayDoesNotHoldTheLinkStartOfAnotherGuild() throws Exception {
        allowPairing();
        CountDownLatch inRelay = new CountDownLatch(1);
        CountDownLatch free = holdTheFirstUserRead(inRelay);
        when(links.savePairingLinkOfPairing(any(), anyString(), anyString(), any(), any())).thenReturn(Stored.SAVED);
        GuildConfig other = new GuildConfig();
        other.guildId = "901";
        other.clientId = "client-b";
        when(relay.post(eq(other), eq("/players/prompt"), anyMap())).thenReturn(json("{\"id\":\"prompt_2\"}"));

        CompletableFuture<Outcome> pairing = CompletableFuture.supplyAsync(
            () -> service.pairingLink(guild, DISCORD, TARGET));
        try {
            assertTrue(inRelay.await(5, TimeUnit.SECONDS));
            CompletableFuture<Start> start = CompletableFuture.supplyAsync(
                () -> service.start(other, GM_DISCORD, "Bob", "bob", new FoundryUser(TWIN, "Bob", 1)));

            assertTrue(start.get(5, TimeUnit.SECONDS).started(), "the start does not wait for the other relay");
        } finally {
            free.countDown();
        }
        assertEquals(Result.LINKED, pairing.get(5, TimeUnit.SECONDS).result());
    }

    @Test
    void twoPairingLinksAtTheSameTimeStoreOneLink() throws Exception {
        allowPairing();
        CountDownLatch inRelay = new CountDownLatch(1);
        CountDownLatch free = holdTheFirstUserRead(inRelay);
        when(links.savePairingLinkOfPairing(any(), anyString(), anyString(), any(), any())).thenReturn(Stored.SAVED);

        CompletableFuture<Outcome> first = CompletableFuture.supplyAsync(
            () -> service.pairingLink(guild, DISCORD, TARGET));
        CompletableFuture<Outcome> second;
        try {
            assertTrue(inRelay.await(5, TimeUnit.SECONDS));
            second = CompletableFuture.supplyAsync(() -> service.pairingLink(guild, DISCORD, TARGET));
            try {
                second.get(300, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                // The second call waits for the first call.
            }
        } finally {
            free.countDown();
        }

        assertEquals(Result.LINKED, first.get(5, TimeUnit.SECONDS).result());
        assertEquals(Result.PAIRING_CLOSED, second.get(5, TimeUnit.SECONDS).result());
        verify(links).savePairingLinkOfPairing(any(), anyString(), anyString(), any(), any());
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
