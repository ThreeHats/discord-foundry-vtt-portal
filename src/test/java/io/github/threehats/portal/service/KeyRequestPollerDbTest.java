package io.github.threehats.portal.service;

import io.github.threehats.portal.persistence.DbTestProfile;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.quarkus.test.TestTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves that the links of a guild do not move to a new pairing. */
@QuarkusTest
@TestProfile(DbTestProfile.class)
@Tag("db")
@TestTransaction
class KeyRequestPollerDbTest {

    private static final String WORLD = "fvtt_aaaa";
    private static final String OTHER_WORLD = "fvtt_bbbb";
    private static final String ADMIN = "100000000000000001";
    private static final String PLANTER = "100000000000000002";

    @Inject KeyRequestPoller poller;
    @Inject UserMappingRepository links;
    @Inject LinkVerificationService linkVerification;

    private static String guild() {
        return UUID.randomUUID().toString().substring(0, 18);
    }

    @Test
    @DisplayName("a pairing on the same relay deletes the links of the guild, in each world")
    void aPairingDeletesTheLinks() {
        String guild = guild();
        String otherGuild = guild();
        KeyRequestPoller.StoredKey first =
            poller.storeApprovedKey(guild, "https://relay.example", "KEY-A", WORLD, null);
        links.saveCodeLink(guild, WORLD, PLANTER, "gmUser", "Gamemaster", 4);
        links.saveCodeLink(guild, OTHER_WORLD, "d3", "playerUser", "Bob", 1);
        links.saveCodeLink(otherGuild, WORLD, "d4", "gmUser", "Gamemaster", 4);

        KeyRequestPoller.StoredKey second =
            poller.storeApprovedKey(guild, "https://relay.example", "KEY-B", WORLD, null);

        assertFalse(first.linksRemoved(), "a first pairing has no links");
        assertTrue(second.linksRemoved());
        assertEquals(0, links.count("guildId", guild));
        assertTrue(links.findVerified(otherGuild, WORLD, "d4").isPresent());
    }

    @Test
    @DisplayName("after the delete, the member who paired can use the pairing link again")
    void thePairingLinkOpensAgain() {
        String guild = guild();
        GuildConfig before = poller.storeApprovedKey(guild, "https://relay.example", "KEY-A", WORLD, null).guild();
        links.saveCodeLink(guild, WORLD, PLANTER, "gmUser", "Gamemaster", 4);
        linkVerification.allowPairingLink(before, ADMIN, Instant.now().plusSeconds(600));
        assertFalse(linkVerification.pairingLinkOpen(before, ADMIN));

        GuildConfig after = poller.storeApprovedKey(guild, "https://relay.example", "KEY-B", WORLD, null).guild();
        linkVerification.allowPairingLink(after, ADMIN, Instant.now().plusSeconds(600));

        assertTrue(linkVerification.pairingLinkOpen(after, ADMIN));
    }
}
