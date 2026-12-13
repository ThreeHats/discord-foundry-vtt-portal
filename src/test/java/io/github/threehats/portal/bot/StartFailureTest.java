package io.github.threehats.portal.bot;

import io.github.threehats.portal.sse.SseSubscriptionManager;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.exceptions.InvalidTokenException;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** Proves what the bot does and says when its start fails. */
class StartFailureTest {

    @Test
    void aFailureAfterTheLoginClosesTheGateway() throws Exception {
        DiscordBotService service = new DiscordBotService();
        JDA jda = mock(JDA.class);
        Field field = DiscordBotService.class.getDeclaredField("jda");
        field.setAccessible(true);
        field.set(service, jda);
        service.sseManager = mock(SseSubscriptionManager.class);

        service.startFailed(new IllegalStateException("no database"), true);

        verify(jda).shutdown();
        verify(service.sseManager).unsubscribeAll();
        assertNull(service.getJda());
    }

    @Test
    void aFailureBeforeAnyConnectionNeedsNoShutdown() {
        DiscordBotService service = new DiscordBotService();

        service.startFailed(new InvalidTokenException(), false);

        assertNull(service.getJda());
    }

    @Test
    void anInterruptDuringTheLoginStaysSetOnTheThread() {
        DiscordBotService service = new DiscordBotService();

        service.startFailed(new InterruptedException("stop"), false);
        // The read also clears the flag, thus the next test starts clean.
        boolean interrupted = Thread.interrupted();
        service.startFailed(new IllegalStateException("no database"), false);

        assertTrue(interrupted);
        assertFalse(Thread.interrupted(), "a different failure sets no flag");
    }

    @Test
    void aRefusedTokenGetsTheTokenAdviceAndNotTheIntentAdvice() {
        String text = DiscordBotService.startFailureText(new InvalidTokenException(), false);

        assertTrue(text.contains("DISCORD_BOT_TOKEN"), text);
        assertFalse(text.contains("MESSAGE_CONTENT"), text);
    }

    @Test
    void aFailureDuringTheLoginGetsTheIntentAdvice() {
        String text = DiscordBotService.startFailureText(new IllegalStateException("shutdown"), false);

        assertTrue(text.contains("MESSAGE_CONTENT"), text);
        assertFalse(text.contains("GUILD_MEMBERS"), text);
        assertFalse(text.contains("DISCORD_BOT_TOKEN"), text);
    }

    @Test
    void aFailureAfterTheLoginGetsNoIntentAdvice() {
        String text = DiscordBotService.startFailureText(new IllegalStateException("no database"), true);

        assertTrue(text.contains("no database"), text);
        assertFalse(text.contains("MESSAGE_CONTENT"), text);
    }
}
