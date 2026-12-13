package io.github.threehats.portal.test;

import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.service.KeyCipher;
import io.quarkus.arc.profile.IfBuildProfile;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

@ApplicationScoped
@IfBuildProfile(anyOf = {"test", "dev"})
public class TestEndpointSetup {

    @Inject GuildConfigRepository guildConfigRepo;
    @Inject UserMappingRepository userMappingRepo;
    @Inject KeyCipher keyCipher;
    @Inject BotConfig botConfig;

    @Transactional
    public void ensureGuildConfig(String guildId, String relayUrl, String apiKey, String clientId) {
        requireTestMode();
        GuildConfig config = new GuildConfig();
        config.guildId = guildId;
        config.relayUrl = relayUrl;
        config.storeApiKey(keyCipher, apiKey);
        config.clientId = clientId;
        guildConfigRepo.upsert(config);
    }

    @Transactional
    public void ensureUserMapping(String guildId, String clientId, String discordUserId, String foundryUserId) {
        requireTestMode();
        String world = clientId != null ? clientId
            : guildConfigRepo.findByGuildId(guildId).map(g -> g.clientId).orElse(null);
        userMappingRepo.saveCodeLink(guildId, world, discordUserId, foundryUserId, null, null);
    }

    private void requireTestMode() {
        if (!botConfig.testMode()) {
            throw new IllegalStateException("bot.test.mode is off");
        }
    }
}
