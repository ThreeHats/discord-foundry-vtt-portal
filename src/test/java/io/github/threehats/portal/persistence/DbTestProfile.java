package io.github.threehats.portal.persistence;

import io.quarkus.test.junit.QuarkusTestProfile;

import java.util.Map;

/**
 * Boots the bot for a database test with no Discord login.
 *
 * <p>Quarkus reads {@code application-test.properties} only next to the main
 * {@code application.properties}, and a {@code .env} file in the repo root can hold a real
 * token. These overrides win over both. Pass {@code -Dquarkus.datasource.jdbc.url=...} to
 * use a database other than the compose one on port 5433.
 */
public class DbTestProfile implements QuarkusTestProfile {

    static final String TEST_KEY = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Override
    public Map<String, String> getConfigOverrides() {
        return Map.of(
            "bot.test.mode", "true",
            "bot.emoji.upload", "false",
            "discord.bot.token", "test-not-used",
            "bot.credentials.encryption-key", TEST_KEY,
            "quarkus.datasource.jdbc.url", System.getProperty("quarkus.datasource.jdbc.url",
                "jdbc:postgresql://localhost:5433/portal"),
            "quarkus.datasource.username", "portal",
            "quarkus.datasource.password", "portal");
    }
}
