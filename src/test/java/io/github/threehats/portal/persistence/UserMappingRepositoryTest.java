package io.github.threehats.portal.persistence;

import io.quarkus.test.TestTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Proves that only a verified link of the current world reads as a link. */
@QuarkusTest
@TestProfile(DbTestProfile.class)
@Tag("db")
@TestTransaction
class UserMappingRepositoryTest {

    private static final String WORLD_A = "world-a";
    private static final String WORLD_B = "world-b";
    private static final String GM = "100000000000000001";

    @Inject UserMappingRepository repo;
    @Inject GuildConfigRepository guilds;

    private static String guild() {
        return UUID.randomUUID().toString().substring(0, 18);
    }

    @Test
    @DisplayName("a code link reads as a link in its own world only")
    void worldSwitchGivesNoLink() {
        String guild = guild();
        repo.saveCodeLink(guild, WORLD_A, "d1", "fooUserA", "Alice", 1);

        assertTrue(repo.findVerified(guild, WORLD_A, "d1").isPresent());
        assertTrue(repo.findVerified(guild, WORLD_B, "d1").isEmpty());
        assertTrue(repo.findVerifiedByFoundryUser(guild, WORLD_B, "fooUserA").isEmpty());
    }

    @Test
    @DisplayName("a row with no verified_at reads as unlinked")
    void oldRowGivesNoLink() {
        String guild = guild();
        UserMapping old = new UserMapping();
        old.guildId = guild;
        old.discordUserId = "d1";
        old.foundryUserName = "Alice";
        repo.persist(old);

        UserMapping unproved = new UserMapping();
        unproved.guildId = guild;
        unproved.clientId = WORLD_A;
        unproved.discordUserId = "d2";
        unproved.foundryUserId = "fooUserB";
        repo.persist(unproved);

        assertTrue(repo.findVerifiedInWorld(guild, WORLD_A).isEmpty());
        assertTrue(repo.findVerified(guild, WORLD_A, "d2").isEmpty());
        assertTrue(repo.findVerifiedByFoundryUser(guild, WORLD_A, "fooUserB").isEmpty());
    }

    /** A guild row in the database, and a copy of it as a link request holds it. */
    private GuildConfig[] storedAndCopy(String guild) {
        GuildConfig stored = new GuildConfig();
        stored.guildId = guild;
        stored.relayUrl = "https://relay.example";
        stored.clientId = WORLD_A;
        stored.storedApiKey = "v1:key-of-the-first-pairing";
        guilds.persist(stored);
        GuildConfig copy = new GuildConfig();
        copy.guildId = guild;
        copy.relayUrl = stored.relayUrl;
        copy.clientId = stored.clientId;
        copy.storedApiKey = stored.storedApiKey;
        return new GuildConfig[] {stored, copy};
    }

    @Test
    @DisplayName("a code link of the pairing that the guild has is stored")
    void codeLinkOfTheCurrentPairingIsStored() {
        String guild = guild();
        GuildConfig asRead = storedAndCopy(guild)[1];

        assertTrue(repo.saveCodeLinkOfPairing(asRead, "d1", "fooUserA", "Alice", 4));

        assertEquals("fooUserA", repo.findVerified(guild, WORLD_A, "d1").orElseThrow().foundryUserId);
    }

    @Test
    @DisplayName("a code link is not stored when the key, the relay or the world of the guild changed, or the guild is gone")
    void codeLinkOfAPreviousPairingIsNotStored() {
        String guild = guild();
        GuildConfig[] rows = storedAndCopy(guild);
        GuildConfig stored = rows[0];
        GuildConfig asRead = rows[1];

        stored.storedApiKey = "v1:key-of-the-second-pairing";
        assertFalse(repo.saveCodeLinkOfPairing(asRead, "d1", "fooUserA", "Alice", 4), "a new key");
        stored.storedApiKey = asRead.storedApiKey;
        stored.relayUrl = "https://other.example";
        assertFalse(repo.saveCodeLinkOfPairing(asRead, "d1", "fooUserA", "Alice", 4), "a new relay");
        stored.relayUrl = asRead.relayUrl;
        stored.clientId = WORLD_B;
        assertFalse(repo.saveCodeLinkOfPairing(asRead, "d1", "fooUserA", "Alice", 4), "a new world");
        stored.clientId = asRead.clientId;
        GuildConfig gone = new GuildConfig();
        gone.guildId = guild();
        gone.clientId = WORLD_A;
        assertFalse(repo.saveCodeLinkOfPairing(gone, "d1", "fooUserA", "Alice", 4), "no row");

        assertEquals(0, repo.count("guildId", guild));
        assertTrue(repo.saveCodeLinkOfPairing(asRead, "d1", "fooUserA", "Alice", 4), "the row of the request again");
    }

    @Test
    @DisplayName("a GM link and a pairing link of the pairing that the guild has are stored, and a held user is refused")
    void gmAndPairingLinkOfTheCurrentPairingAreStored() {
        String guild = guild();
        GuildConfig asRead = storedAndCopy(guild)[1];

        assertEquals(UserMappingRepository.Stored.SAVED,
            repo.saveGmLinkOfPairing(asRead, "d1", "fooUserA", "Alice", 1, GM));
        assertEquals(UserMappingRepository.Stored.SAVED,
            repo.savePairingLinkOfPairing(asRead, "d2", "fooUserB", "Gamemaster", 4));
        assertEquals(UserMappingRepository.Stored.HELD,
            repo.saveGmLinkOfPairing(asRead, "d3", "fooUserA", "Alice", 1, GM));
        assertEquals(UserMappingRepository.Stored.HELD,
            repo.savePairingLinkOfPairing(asRead, "d3", "fooUserB", "Gamemaster", 4));

        assertEquals(LinkMethod.GM, repo.findVerified(guild, WORLD_A, "d1").orElseThrow().method);
        assertEquals(LinkMethod.PAIRING, repo.findVerified(guild, WORLD_A, "d2").orElseThrow().method);
        assertTrue(repo.findVerified(guild, WORLD_A, "d3").isEmpty());
    }

    @Test
    @DisplayName("a GM link and a pairing link are not stored when the key, the relay or the world of the guild changed, or the guild is gone")
    void gmAndPairingLinkOfAPreviousPairingAreNotStored() {
        String guild = guild();
        GuildConfig[] rows = storedAndCopy(guild);
        GuildConfig stored = rows[0];
        GuildConfig asRead = rows[1];
        GuildConfig gone = new GuildConfig();
        gone.guildId = guild();
        gone.clientId = WORLD_A;

        stored.storedApiKey = "v1:key-of-the-second-pairing";
        assertNotStored(asRead, "a new key");
        stored.storedApiKey = asRead.storedApiKey;
        stored.relayUrl = "https://other.example";
        assertNotStored(asRead, "a new relay");
        stored.relayUrl = asRead.relayUrl;
        stored.clientId = WORLD_B;
        assertNotStored(asRead, "a new world");
        stored.clientId = asRead.clientId;
        assertNotStored(gone, "no row");

        assertEquals(0, repo.count("guildId", guild));
        assertEquals(UserMappingRepository.Stored.SAVED,
            repo.saveGmLinkOfPairing(asRead, "d1", "fooUserA", "Alice", 1, GM), "the row of the request again");
    }

    private void assertNotStored(GuildConfig asRead, String why) {
        assertEquals(UserMappingRepository.Stored.GUILD_CHANGED,
            repo.saveGmLinkOfPairing(asRead, "d1", "fooUserA", "Alice", 1, GM), why);
        assertEquals(UserMappingRepository.Stored.GUILD_CHANGED,
            repo.savePairingLinkOfPairing(asRead, "d2", "fooUserB", "Gamemaster", 4), why);
    }

    @Test
    @DisplayName("a code link of a second Discord user replaces the first link")
    void codeLinkReplacesTheOldHolder() {
        String guild = guild();
        repo.saveCodeLink(guild, WORLD_A, "d1", "fooUserA", "Alice", 1);
        repo.saveCodeLink(guild, WORLD_A, "d2", "fooUserA", "Alice", 1);

        assertTrue(repo.findVerified(guild, WORLD_A, "d1").isEmpty());
        assertEquals("d2", repo.findVerifiedByFoundryUser(guild, WORLD_A, "fooUserA").orElseThrow().discordUserId);
    }

    @Test
    @DisplayName("a GM link to a Foundry user that another Discord user holds is refused")
    void gmLinkRefusesAHeldUser() {
        String guild = guild();
        repo.saveCodeLink(guild, WORLD_A, "d1", "fooUserA", "Alice", 1);

        assertFalse(repo.saveGmLink(guild, WORLD_A, "d2", "fooUserA", "Alice", 1, GM));
        assertTrue(repo.findVerified(guild, WORLD_A, "d2").isEmpty());
        assertEquals("d1", repo.findVerifiedByFoundryUser(guild, WORLD_A, "fooUserA").orElseThrow().discordUserId);
    }

    @Test
    @DisplayName("each save stores its method, and only a GM link stores the GM")
    void eachSaveStoresItsMethod() {
        String guild = guild();
        assertTrue(repo.saveGmLink(guild, WORLD_A, "d1", "fooUserA", "Alice", 2, GM));
        repo.saveCodeLink(guild, WORLD_A, "d2", "fooUserB", "Bob", 1);
        assertTrue(repo.savePairingLink(guild, WORLD_A, "d3", "fooUserC", "Gamemaster", 4));

        UserMapping gmLink = repo.findVerified(guild, WORLD_A, "d1").orElseThrow();
        assertEquals(LinkMethod.GM, gmLink.method);
        assertEquals(GM, gmLink.linkedBy);
        assertEquals((short) 2, gmLink.foundryRole);
        UserMapping codeLink = repo.findVerified(guild, WORLD_A, "d2").orElseThrow();
        assertEquals(LinkMethod.CODE, codeLink.method);
        assertNull(codeLink.linkedBy);
        UserMapping pairingLink = repo.findVerified(guild, WORLD_A, "d3").orElseThrow();
        assertEquals(LinkMethod.PAIRING, pairingLink.method);
        assertNull(pairingLink.linkedBy);
    }

    @Test
    @DisplayName("a pairing link to a Foundry user that another member holds changes nothing")
    void pairingLinkToAHeldUserRefuses() {
        String guild = guild();
        repo.saveCodeLink(guild, WORLD_A, "d1", "fooUserA", "Alice", 4);

        assertFalse(repo.savePairingLink(guild, WORLD_A, "d2", "fooUserA", "Alice", 4));
        assertTrue(repo.findVerified(guild, WORLD_A, "d2").isEmpty());
    }

    @Test
    @DisplayName("a new Foundry user on the same link forgets the chosen actor")
    void relinkClearsTheActiveActor() {
        String guild = guild();
        repo.saveCodeLink(guild, WORLD_A, "d1", "fooUserA", "Alice", 1).activeActorUuid = "Actor.a";
        repo.saveCodeLink(guild, WORLD_A, "d1", "fooUserA", "Alice", 1);
        assertEquals("Actor.a", repo.findVerified(guild, WORLD_A, "d1").orElseThrow().activeActorUuid);

        repo.saveCodeLink(guild, WORLD_A, "d1", "fooUserB", "Bob", 1);
        assertNull(repo.findVerified(guild, WORLD_A, "d1").orElseThrow().activeActorUuid);
    }

    @Test
    @DisplayName("the delete of a guild removes its rows of each world and its rows with no world, and no row of a different guild")
    void deleteGuildRemovesEachRowOfTheGuild() {
        String guild = guild();
        String otherGuild = guild();
        repo.saveCodeLink(guild, WORLD_A, "d1", "fooUserA", "Alice", 4);
        repo.saveCodeLink(guild, WORLD_B, "d2", "fooUserB", "Bob", 1);
        UserMapping noWorld = new UserMapping();
        noWorld.guildId = guild;
        noWorld.discordUserId = "d3";
        noWorld.foundryUserName = "Carol";
        repo.persist(noWorld);
        repo.saveCodeLink(otherGuild, WORLD_A, "d1", "fooUserA", "Alice", 4);

        assertEquals(3, repo.deleteGuild(guild));

        assertEquals(0, repo.count("guildId", guild));
        assertEquals(1, repo.count("guildId", otherGuild));
        assertEquals(0, repo.deleteGuild(guild), "a guild with no link");
    }

    @Test
    @DisplayName("unlink removes only the row of the given world")
    void unlinkKeepsOtherWorlds() {
        String guild = guild();
        repo.saveCodeLink(guild, WORLD_A, "d1", "fooUserA", "Alice", 1);
        repo.saveCodeLink(guild, WORLD_B, "d1", "fooUserA", "Alice", 1);

        assertTrue(repo.unlink(guild, WORLD_A, "d1"));
        assertTrue(repo.findVerified(guild, WORLD_A, "d1").isEmpty());
        assertTrue(repo.findVerified(guild, WORLD_B, "d1").isPresent());
    }

    @Test
    @DisplayName("the active actor reads only from a verified link of the same world")
    void activeActorIsPerWorldAndVerified() {
        String guild = guild();
        repo.saveCodeLink(guild, WORLD_A, "d1", "fooUserA", "Alice", 1);
        repo.saveCodeLink(guild, WORLD_B, "d1", "fooUserA", "Alice", 1);
        UserMapping unproved = new UserMapping();
        unproved.guildId = guild;
        unproved.clientId = WORLD_A;
        unproved.discordUserId = "d2";
        unproved.foundryUserId = "fooUserB";
        unproved.activeActorUuid = "Actor.b";
        repo.persist(unproved);

        repo.setActiveActor(guild, WORLD_A, "d1", "Actor.a");
        repo.setActiveActor(guild, WORLD_A, "d2", "Actor.c");

        assertEquals("Actor.a", repo.findActiveActorUuid(guild, WORLD_A, "d1").orElseThrow());
        assertTrue(repo.findActiveActorUuid(guild, WORLD_B, "d1").isEmpty());
        assertTrue(repo.findActiveActorUuid(guild, WORLD_A, "d2").isEmpty());
        assertEquals("d1", repo.findByActiveActorUuid(guild, WORLD_A, "Actor.a").orElseThrow().discordUserId);
        assertTrue(repo.findByActiveActorUuid(guild, WORLD_B, "Actor.a").isEmpty());
        assertTrue(repo.findByActiveActorUuid(guild, WORLD_A, "Actor.b").isEmpty());
        assertEquals(1, repo.findVerifiedInWorld(guild, WORLD_A).size());

        repo.clearActiveActor(guild, WORLD_A, "d1");
        assertTrue(repo.findActiveActorUuid(guild, WORLD_A, "d1").isEmpty());
    }

    @Test
    @DisplayName("a new role goes to the link of that Foundry user in that world only")
    void savesTheRoleOfOneLink() {
        String guild = guild();
        repo.saveCodeLink(guild, WORLD_A, "d1", "fooUserA", "Alice", 4);
        repo.saveCodeLink(guild, WORLD_A, "d2", "fooUserB", "Bob", 4);
        repo.saveCodeLink(guild, WORLD_B, "d1", "fooUserA", "Alice", 4);

        assertEquals(1, repo.saveFoundryRole(guild, WORLD_A, "fooUserA", 1));
        repo.getEntityManager().clear();

        assertEquals((short) 1, repo.findVerified(guild, WORLD_A, "d1").orElseThrow().foundryRole);
        assertEquals((short) 4, repo.findVerified(guild, WORLD_A, "d2").orElseThrow().foundryRole);
        assertEquals((short) 4, repo.findVerified(guild, WORLD_B, "d1").orElseThrow().foundryRole);
    }
}
