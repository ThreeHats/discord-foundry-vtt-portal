package io.github.threehats.portal.bot;

import io.github.threehats.portal.config.BotConfig;
import net.dv8tion.jda.api.JDA;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class JdaHealthCheckTest {

    @Test
    void connectedIsUp() {
        HealthCheckResponse response = JdaHealthCheck.check(JDA.Status.CONNECTED);

        assertEquals(HealthCheckResponse.Status.UP, response.getStatus());
        assertEquals("CONNECTED", response.getData().orElseThrow().get("status"));
    }

    @ParameterizedTest
    @EnumSource(value = JDA.Status.class, names = "CONNECTED", mode = EnumSource.Mode.EXCLUDE)
    void everyOtherStatusIsDown(JDA.Status status) {
        HealthCheckResponse response = JdaHealthCheck.check(status);

        assertEquals(HealthCheckResponse.Status.DOWN, response.getStatus());
        assertEquals(status.name(), response.getData().orElseThrow().get("status"));
    }

    @Test
    void noJdaIsDown() {
        HealthCheckResponse response = JdaHealthCheck.check(null);

        assertEquals(HealthCheckResponse.Status.DOWN, response.getStatus());
        assertEquals("NOT_STARTED", response.getData().orElseThrow().get("status"));
    }

    @Test
    void callReadsTheStatusOfTheRunningJda() {
        JDA jda = mock(JDA.class);
        when(jda.getStatus()).thenReturn(JDA.Status.ATTEMPTING_TO_RECONNECT, JDA.Status.CONNECTED);
        JdaHealthCheck check = new JdaHealthCheck();
        check.botService = mock(DiscordBotService.class);
        check.config = mock(BotConfig.class);
        when(check.botService.getJda()).thenReturn(jda);

        assertEquals(HealthCheckResponse.Status.DOWN, check.call().getStatus());
        assertEquals(HealthCheckResponse.Status.UP, check.call().getStatus());
    }

    @Test
    void testModeIsUpWithoutJda() {
        JdaHealthCheck check = new JdaHealthCheck();
        check.botService = mock(DiscordBotService.class);
        check.config = mock(BotConfig.class);
        when(check.config.testMode()).thenReturn(true);
        when(check.config.discordOff()).thenReturn(true);

        HealthCheckResponse response = check.call();

        assertEquals(HealthCheckResponse.Status.UP, response.getStatus());
        assertEquals("TEST_MODE", response.getData().orElseThrow().get("status"));
        verifyNoInteractions(check.botService);
    }
}
