package io.github.threehats.portal.bot;

import io.github.threehats.portal.config.BotConfig;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import net.dv8tion.jda.api.JDA;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Readiness;

/**
 * Reports the bot as ready only while its Discord gateway connection is up.
 *
 * <p>The status is DOWN during login, during a reconnect and after a failed start, because the
 * bot cannot answer an interaction in those states. In test mode JDA does not start, thus the
 * status is UP with the data {@code status=TEST_MODE}.
 */
@Readiness
@ApplicationScoped
public class JdaHealthCheck implements HealthCheck {

    static final String NAME = "discord-gateway";

    @Inject DiscordBotService botService;
    @Inject BotConfig config;

    @Override
    public HealthCheckResponse call() {
        if (config.discordOff()) {
            return HealthCheckResponse.named(NAME).withData("status", "TEST_MODE").up().build();
        }
        JDA jda = botService.getJda();
        return check(jda == null ? null : jda.getStatus());
    }

    static HealthCheckResponse check(JDA.Status status) {
        return HealthCheckResponse.named(NAME)
            .withData("status", status == null ? "NOT_STARTED" : status.name())
            .status(status == JDA.Status.CONNECTED)
            .build();
    }
}
