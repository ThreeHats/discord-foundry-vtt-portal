package io.github.threehats.portal.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.threehats.portal.persistence.DbTestProfile;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.relay.FoundryRelayClient;
import io.github.threehats.portal.service.LinkVerificationService.FoundryUser;
import io.github.threehats.portal.service.LinkVerificationService.PendingLink;
import io.github.threehats.portal.service.LinkVerificationService.Result;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Proves that a link request of a previous pairing stores no link, also when the request ends
 * while the pairing runs. Each test commits its transactions, thus it deletes its rows.
 */
@QuarkusTest
@TestProfile(DbTestProfile.class)
@Tag("db")
class LinkPairingRaceDbTest {

    private static final String RELAY = "https://relay.example";
    private static final String WORLD = "fvtt_aaaa";
    private static final String PLANTER = "100000000000000002";

    /** The second transaction of a test starts this long before the first one commits. */
    private static final long HOLD_MS = 700;

    @Inject KeyRequestPoller poller;
    @Inject UserMappingRepository links;
    @Inject GuildConfigRepository guilds;

    private static String guild() {
        return UUID.randomUUID().toString().substring(0, 18);
    }

    private long linkCount(String guild) {
        return QuarkusTransaction.requiringNew().call(() -> links.count("guildId", guild));
    }

    private void remove(String guild) {
        QuarkusTransaction.requiringNew().run(() -> {
            links.deleteGuild(guild);
            guilds.deleteById(guild);
        });
    }

    @Test
    @DisplayName("a link request that started before a pairing stores no link, also for the same relay and key")
    void aRequestOfThePreviousPairingStoresNoLink() {
        String guild = guild();
        try {
            GuildConfig asRead = poller.storeApprovedKey(guild, RELAY, "KEY-A", WORLD, null).guild();
            assertTrue(links.saveCodeLinkOfPairing(asRead, "d1", "playerUser", "Bob", 1), "the pairing of the request");

            poller.storeApprovedKey(guild, RELAY, "KEY-A", WORLD, null);

            assertFalse(links.saveCodeLinkOfPairing(asRead, PLANTER, "gmUser", "Gamemaster", 4));
            assertEquals(0, linkCount(guild));
        } finally {
            remove(guild);
        }
    }

    @Test
    @DisplayName("the relay of the previous pairing answers an open link request after the pairing, and proves no link")
    void theRelayOfThePreviousPairingProvesNoLinkAfterThePairing() throws Exception {
        String guild = guild();
        try {
            FoundryRelayClient previousRelay = mock(FoundryRelayClient.class);
            FoundryCoreClient core = new FoundryCoreClient();
            Field client = FoundryCoreClient.class.getDeclaredField("client");
            client.setAccessible(true);
            client.set(core, previousRelay);
            LinkVerificationService service = new LinkVerificationService(core, links, Clock.systemUTC());
            ObjectMapper mapper = new ObjectMapper();

            GuildConfig asRead = poller.storeApprovedKey(guild, "https://previous.example", "KEY-M", WORLD, null).guild();
            when(previousRelay.post(same(asRead), eq("/players/prompt"), anyMap()))
                .thenReturn(mapper.readTree("{\"id\":\"p1\"}"));
            PendingLink pending = service.start(asRead, PLANTER, "Mallory", "mallory",
                new FoundryUser("GmUser", "Gamemaster", 4)).pending();

            poller.storeApprovedKey(guild, RELAY, "KEY-A", WORLD, null);

            when(previousRelay.get(same(asRead), eq("/players/prompt/p1"), anyMap())).thenReturn(mapper.readTree(
                "{\"id\":\"p1\",\"status\":\"answered\",\"responses\":[{\"targetId\":\"GmUser\",\"responded\":true,"
                    + "\"respondedById\":\"GmUser\",\"value\":\"" + pending.code() + "\"}]}"));
            when(previousRelay.get(same(asRead), eq("/user"), anyMap())).thenReturn(mapper.readTree(
                "{\"data\":{\"id\":\"GmUser\",\"name\":\"Gamemaster\",\"role\":4}}"));

            assertEquals(Result.GUILD_CHANGED, service.check(pending).result());
            assertEquals(0, linkCount(guild));
        } finally {
            remove(guild);
        }
    }

    @Test
    @DisplayName("a link request that ends while a pairing holds the guild row sees the row of that pairing")
    void theSaveWaitsForAPairingThatRuns() throws Exception {
        String guild = guild();
        try {
            GuildConfig asRead = poller.storeApprovedKey(guild, RELAY, "KEY-A", WORLD, null).guild();
            CountDownLatch locked = new CountDownLatch(1);
            CompletableFuture<Void> pairing = CompletableFuture.runAsync(() ->
                QuarkusTransaction.requiringNew().run(() -> {
                    GuildConfig row = guilds.findById(guild, LockModeType.PESSIMISTIC_WRITE);
                    locked.countDown();
                    sleep(HOLD_MS);
                    row.relayUrl = "https://second.example";
                }));
            assertTrue(locked.await(10, TimeUnit.SECONDS));

            boolean saved = links.saveCodeLinkOfPairing(asRead, PLANTER, "gmUser", "Gamemaster", 4);

            pairing.get(10, TimeUnit.SECONDS);
            assertFalse(saved, "the read of the guild row must wait for the pairing");
            assertEquals(0, linkCount(guild));
        } finally {
            remove(guild);
        }
    }

    @Test
    @DisplayName("a pairing that starts while a link request stores its link deletes that link")
    void aPairingWaitsForASaveThatRuns() throws Exception {
        String guild = guild();
        try {
            GuildConfig asRead = poller.storeApprovedKey(guild, RELAY, "KEY-A", WORLD, null).guild();
            CountDownLatch stored = new CountDownLatch(1);
            CompletableFuture<Void> request = CompletableFuture.runAsync(() ->
                QuarkusTransaction.requiringNew().run(() -> {
                    links.saveCodeLinkOfPairing(asRead, PLANTER, "gmUser", "Gamemaster", 4);
                    links.flush();
                    stored.countDown();
                    sleep(HOLD_MS);
                }));
            assertTrue(stored.await(10, TimeUnit.SECONDS));

            KeyRequestPoller.StoredKey second = poller.storeApprovedKey(guild, RELAY, "KEY-B", WORLD, null);

            request.get(10, TimeUnit.SECONDS);
            assertTrue(second.linksRemoved(), "the delete must wait for the link of the request");
            assertEquals(0, linkCount(guild));
        } finally {
            remove(guild);
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
