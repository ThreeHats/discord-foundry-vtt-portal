package io.github.threehats.portal.persistence;

import io.github.threehats.portal.service.KeyCipher;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.inject.Inject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Proves that a change in {@link GuildConfigRepository#inTransaction} is stored at the return, and not stored after a fault. */
@QuarkusTest
@TestProfile(DbTestProfile.class)
@Tag("db")
class GuildConfigChangeDbTest {

    @Inject GuildConfigRepository repo;
    @Inject KeyCipher cipher;

    private String newGuild() {
        String guildId = UUID.randomUUID().toString().substring(0, 18);
        repo.inTransaction(() -> {
            GuildConfig row = new GuildConfig();
            row.guildId = guildId;
            row.relayUrl = "http://relay.test";
            row.storeApiKey(cipher, "relay-key");
            repo.persist(row);
            return row;
        });
        return guildId;
    }

    private int storedPercent(String guildId) {
        return repo.inTransaction(() -> repo.findByGuildId(guildId).orElseThrow().hpAlertPercent);
    }

    @Test
    @DisplayName("a change of the row is in the database when the call returns")
    void changeIsStoredAtTheReturn() {
        String guildId = newGuild();
        try {
            GuildConfig after = repo.inTransaction(() -> {
                GuildConfig row = repo.findByGuildId(guildId).orElseThrow();
                row.hpAlertPercent = 33;
                row.clientId = "client-a";
                return row;
            });

            assertEquals(33, after.hpAlertPercent);
            assertEquals(33, storedPercent(guildId));
            assertEquals("client-a", repo.inTransaction(() -> repo.findByGuildId(guildId).orElseThrow().clientId));
        } finally {
            repo.inTransaction(() -> repo.deleteById(guildId));
        }
    }

    @Test
    @ActivateRequestContext
    @DisplayName("a read after a change gives the new row, in the request of one interaction")
    void readAfterAChangeIsFreshInOneRequest() {
        String guildId = newGuild();
        try {
            // An interaction reads the row, changes it in a transaction, and reads it again to
            // draw the panel. The three steps run in one request context.
            assertEquals(false, repo.findByGuildId(guildId).orElseThrow().sseEnabled);
            repo.inTransaction(() -> repo.findByGuildId(guildId).orElseThrow().sseEnabled = true);

            assertEquals(true, repo.findByGuildId(guildId).orElseThrow().sseEnabled);
        } finally {
            repo.inTransaction(() -> repo.deleteById(guildId));
        }
    }

    @Test
    @DisplayName("two changes of different columns at the same time are both stored")
    void twoChangesOfDifferentColumnsAreBothStored() {
        String guildId = newGuild();
        try {
            repo.inTransaction(() -> {
                GuildConfig row = repo.findByGuildId(guildId).orElseThrow();
                QuarkusTransaction.requiringNew().run(
                    () -> repo.findByGuildId(guildId).orElseThrow().rollChannelId = "700");
                row.hpAlertPercent = 44;
                return row;
            });

            assertEquals(44, storedPercent(guildId));
            assertEquals("700", repo.inTransaction(() -> repo.findByGuildId(guildId).orElseThrow().rollChannelId));
        } finally {
            repo.inTransaction(() -> repo.deleteById(guildId));
        }
    }

    @Test
    @DisplayName("a change that throws stores nothing")
    void faultStoresNothing() {
        String guildId = newGuild();
        try {
            int before = storedPercent(guildId);
            assertThrows(IllegalStateException.class, () -> repo.inTransaction(() -> {
                repo.findByGuildId(guildId).orElseThrow().hpAlertPercent = before + 19;
                throw new IllegalStateException("fault");
            }));

            assertEquals(before, storedPercent(guildId));
        } finally {
            repo.inTransaction(() -> repo.deleteById(guildId));
        }
    }
}
