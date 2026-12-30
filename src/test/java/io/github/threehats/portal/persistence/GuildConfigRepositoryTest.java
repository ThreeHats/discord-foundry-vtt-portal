package io.github.threehats.portal.persistence;

import io.github.threehats.portal.service.KeyCipher;
import io.quarkus.test.TestTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@QuarkusTest
@TestProfile(DbTestProfile.class)
@Tag("db")
@TestTransaction
class GuildConfigRepositoryTest {

    private static final String PLAIN = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90";

    @Inject GuildConfigRepository repo;
    @Inject KeyCipher cipher;
    @Inject EntityManager em;
    @Inject UserMappingRepository users;
    @Inject ActorMessageRepository actors;

    @Test
    void categoriesKeepSeparateSettingsLinksAndSheetsEvenWithTheSameClientId() {
        String guild = "10000000000000000000";
        String[] keys = {guild, guild + "/10000000000000000001", guild + "/10000000000000000002"};
        for (int i = 0; i < keys.length; i++) {
            GuildConfig row = new GuildConfig();
            row.guildId = keys[i];
            row.relayUrl = "http://relay-" + i + ".test";
            row.foundryServer = "foundry0" + i;
            row.clientId = "client";
            row.storeApiKey(cipher, PLAIN);
            repo.persist(row);
            users.saveCodeLink(keys[i], "client", "42", "user", "Player " + i, 1);
            actors.upsertMessageId(keys[i], "Actor.one", "70" + i);
        }
        em.flush();
        em.clear();
        for (int i = 0; i < keys.length; i++) {
            assertEquals("http://relay-" + i + ".test", repo.findById(keys[i]).relayUrl);
            assertEquals("foundry0" + i, repo.findById(keys[i]).foundryServer);
            assertEquals("Player " + i, users.findVerified(keys[i], "client", "42").orElseThrow().foundryUserName);
            assertEquals("70" + i, actors.findByGuildAndActor(keys[i], "Actor.one").orElseThrow().messageId);
        }
    }

    private static String guild() {
        return UUID.randomUUID().toString().substring(0, 18);
    }

    private String storedValue(String guildId) {
        return (String) em.createNativeQuery("SELECT api_key FROM guild_config WHERE guild_id = ?1")
            .setParameter(1, guildId).getSingleResult();
    }

    @Test
    @DisplayName("the start-up pass encrypts a plaintext key and leaves an encrypted one")
    void plaintextRowBecomesEncrypted() {
        String plainGuild = guild();
        String sealedGuild = guild();
        em.createNativeQuery("INSERT INTO guild_config (guild_id, relay_url, api_key) VALUES (?1, 'http://relay.test', ?2)")
            .setParameter(1, plainGuild).setParameter(2, PLAIN).executeUpdate();
        String sealed = cipher.encrypt(PLAIN);
        em.createNativeQuery("INSERT INTO guild_config (guild_id, relay_url, api_key) VALUES (?1, 'http://relay.test', ?2)")
            .setParameter(1, sealedGuild).setParameter(2, sealed).executeUpdate();
        em.clear();

        repo.encryptPlainKeys();
        em.flush();
        em.clear();

        String stored = storedValue(plainGuild);
        assertTrue(stored.startsWith("v1:"));
        assertEquals(PLAIN, repo.findById(plainGuild).apiKey(cipher));
        assertEquals(sealed, storedValue(sealedGuild));
    }

    @Test
    @DisplayName("the start-up count finds a key that a different encryption key wrote")
    void keyOfADifferentEncryptionKeyIsCounted() {
        int before = repo.countUnreadableKeys();
        KeyCipher previous = new KeyCipher("f".repeat(64));
        em.createNativeQuery("INSERT INTO guild_config (guild_id, relay_url, api_key) VALUES (?1, 'http://relay.test', ?2)")
            .setParameter(1, guild()).setParameter(2, previous.encrypt(PLAIN)).executeUpdate();
        em.createNativeQuery("INSERT INTO guild_config (guild_id, relay_url, api_key) VALUES (?1, 'http://relay.test', ?2)")
            .setParameter(1, guild()).setParameter(2, cipher.encrypt(PLAIN)).executeUpdate();
        em.clear();

        assertEquals(before + 1, repo.countUnreadableKeys());
    }

    @Test
    @DisplayName("the start-up pass adds the scheme to a stored relay URL that has none")
    void relayUrlWithNoSchemeGetsOne() {
        String bareGuild = guild();
        String fullGuild = guild();
        em.createNativeQuery("INSERT INTO guild_config (guild_id, relay_url, api_key) VALUES (?1, 'localhost:3010', ?2)")
            .setParameter(1, bareGuild).setParameter(2, cipher.encrypt(PLAIN)).executeUpdate();
        em.createNativeQuery("INSERT INTO guild_config (guild_id, relay_url, api_key) VALUES (?1, 'https://relay.test', ?2)")
            .setParameter(1, fullGuild).setParameter(2, cipher.encrypt(PLAIN)).executeUpdate();
        em.clear();

        repo.completeRelayUrls();
        em.flush();
        em.clear();

        assertEquals("http://localhost:3010", repo.findById(bareGuild).relayUrl);
        assertEquals("https://relay.test", repo.findById(fullGuild).relayUrl);
    }

    @Test
    @DisplayName("a new key is stored encrypted")
    void newKeyStoredEncrypted() {
        String guildId = guild();
        GuildConfig cfg = new GuildConfig();
        cfg.guildId = guildId;
        cfg.relayUrl = "http://relay.test";
        cfg.storeApiKey(cipher, PLAIN);
        repo.upsert(cfg);
        em.flush();
        em.clear();

        assertTrue(storedValue(guildId).startsWith("v1:"));
        assertEquals(PLAIN, repo.findById(guildId).apiKey(cipher));
    }

    @Test
    @DisplayName("an upsert over an existing row stores the new key when nothing else changes")
    void upsertReplacesKeyOnExistingRow() {
        String guildId = guild();
        GuildConfig first = new GuildConfig();
        first.guildId = guildId;
        first.relayUrl = "http://relay.test";
        first.clientId = "client-1";
        first.storeApiKey(cipher, PLAIN);
        repo.upsert(first);
        em.flush();
        em.clear();

        String newKey = "f".repeat(64);
        GuildConfig second = new GuildConfig();
        second.guildId = guildId;
        second.relayUrl = "http://relay.test";
        second.clientId = "client-1";
        second.storeApiKey(cipher, newKey);
        repo.upsert(second);
        em.flush();
        em.clear();

        assertTrue(storedValue(guildId).startsWith("v1:"));
        assertEquals(newKey, cipher.decrypt(storedValue(guildId)));
    }
}
