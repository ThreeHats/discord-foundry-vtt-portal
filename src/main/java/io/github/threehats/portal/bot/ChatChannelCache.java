package io.github.threehats.portal.bot;

import io.github.threehats.portal.persistence.GuildConfigChanged;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.TransactionPhase;
import jakarta.inject.Inject;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * The chat channel of each guild, read from the database once and kept until the settings of
 * that guild change. Every message in a guild asks for it, thus a message in another channel
 * costs no database read.
 */
@ApplicationScoped
public class ChatChannelCache {

    @Inject GuildConfigRepository guildConfigRepo;

    private Function<String, Optional<String>> loader;
    private final Map<String, Optional<String>> channels = new ConcurrentHashMap<>();

    public ChatChannelCache() {
    }

    /** Builds a cache around a loader, for a test that needs no container. */
    ChatChannelCache(Function<String, Optional<String>> loader) {
        this.loader = loader;
    }

    @PostConstruct
    void start() {
        loader = this::load;
    }

    public boolean isChatChannel(String guildId, String channelId) {
        return channels.computeIfAbsent(guildId, loader)
            .map(channelId::equals)
            .orElse(false);
    }

    /** Runs after the transaction that changed the guild ends, thus the next read sees the new row. */
    void onConfigChanged(@Observes(during = TransactionPhase.AFTER_COMPLETION) GuildConfigChanged change) {
        channels.remove(change.guildId());
    }

    @ActivateRequestContext
    Optional<String> load(String guildId) {
        return guildConfigRepo.findByGuildId(guildId)
            .map(guild -> guild.chatChannelId)
            .filter(id -> !id.isBlank());
    }
}
