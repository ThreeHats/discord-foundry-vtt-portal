package io.github.threehats.portal.persistence;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** After V10, a row that V4 left with NULL values loads into GuildConfig. */
@QuarkusTest
@TestProfile(DbTestProfile.class)
@Tag("db")
class GuildConfigNotNullMigrationTest {

    private static final String SCHEMA = "v10_not_null_check";

    @Inject DataSource dataSource;
    @Inject EntityManager em;

    private Flyway flyway(String target) {
        return Flyway.configure()
            .dataSource(dataSource)
            .schemas(SCHEMA)
            .locations("classpath:db/migration")
            .target(target)
            .load();
    }

    private void execute(String sql) throws SQLException {
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    @AfterEach
    void dropSchema() throws SQLException {
        execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
    }

    @Test
    @DisplayName("a row with NULL V4 columns loads after V10 with the defaults")
    void nullRowsLoadWithDefaults() throws SQLException {
        execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        flyway("8").migrate();
        execute("INSERT INTO " + SCHEMA + ".guild_config"
            + " (guild_id, relay_url, api_key, hp_alert_percent, whisper_sync)"
            + " VALUES ('g-null', 'http://relay.test', 'k', NULL, NULL),"
            + " ('g-set', 'http://relay.test', 'k', 40, true)");

        flyway("latest").migrate();

        @SuppressWarnings("unchecked")
        List<GuildConfig> rows = QuarkusTransaction.requiringNew().call(() -> em.createNativeQuery(
                "SELECT * FROM " + SCHEMA + ".guild_config ORDER BY guild_id", GuildConfig.class)
            .getResultList());
        assertEquals(2, rows.size());
        GuildConfig empty = rows.get(0);
        assertEquals("g-null", empty.guildId);
        assertEquals(25, empty.hpAlertPercent);
        assertFalse(empty.whisperSync);
        GuildConfig set = rows.get(1);
        assertEquals(40, set.hpAlertPercent);
        assertEquals(true, set.whisperSync);

        @SuppressWarnings("unchecked")
        List<String> nullable = QuarkusTransaction.requiringNew().call(() -> em.createNativeQuery(
                "SELECT is_nullable FROM information_schema.columns WHERE table_schema = ?1"
                    + " AND table_name = 'guild_config'"
                    + " AND column_name IN ('hp_alert_percent', 'whisper_sync')")
            .setParameter(1, SCHEMA).getResultList());
        assertEquals(List.of("NO", "NO"), nullable);
    }
}
