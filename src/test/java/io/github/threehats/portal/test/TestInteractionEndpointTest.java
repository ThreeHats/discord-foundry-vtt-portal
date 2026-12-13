package io.github.threehats.portal.test;

import io.github.threehats.portal.bot.SlashCommandRouter;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.UserMappingRepository;
import jakarta.ws.rs.NotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestInteractionEndpointTest {

    private TestInteractionEndpoint endpoint;
    private TestEndpointSetup setup;

    @BeforeEach
    void setUp() {
        BotConfig config = mock(BotConfig.class);
        when(config.testMode()).thenReturn(false);

        setup = new TestEndpointSetup();
        setup.guildConfigRepo = mock(GuildConfigRepository.class);
        setup.userMappingRepo = mock(UserMappingRepository.class);
        setup.botConfig = config;

        endpoint = new TestInteractionEndpoint();
        endpoint.router = mock(SlashCommandRouter.class);
        endpoint.setup = setup;
        endpoint.config = config;
    }

    @Test
    void interactGivesNotFoundWhenTestModeIsOff() {
        TestInteractionRequest req = new TestInteractionRequest();
        req.command = "help";
        req.guildId = "1";
        req.userId = "1";

        assertThrows(NotFoundException.class, () -> endpoint.interact(req));
        verifyNoInteractions(endpoint.router);
    }

    @Test
    void setupRefusesWritesWhenTestModeIsOff() {
        assertThrows(IllegalStateException.class,
            () -> setup.ensureGuildConfig("1", "http://localhost:3010", "key", "client"));
        assertThrows(IllegalStateException.class,
            () -> setup.ensureUserMapping("1", "client", "2", "foundry"));
        verifyNoInteractions(setup.guildConfigRepo, setup.userMappingRepo);
    }
}
