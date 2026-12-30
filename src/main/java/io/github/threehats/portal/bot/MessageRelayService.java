package io.github.threehats.portal.bot;

import io.github.threehats.portal.capability.CallerLink;
import io.github.threehats.portal.config.BotConfig;
import io.github.threehats.portal.format.FoundryHtml;
import io.github.threehats.portal.interaction.WorldScope;
import io.github.threehats.portal.menu.feed.FeedCache;
import io.github.threehats.portal.persistence.GuildConfig;
import io.github.threehats.portal.persistence.GuildConfigRepository;
import io.github.threehats.portal.persistence.UserMappingRepository;
import io.github.threehats.portal.relay.FoundryCoreClient;
import io.github.threehats.portal.service.ActiveActorService;
import io.github.threehats.portal.service.GuildContextService;
import io.github.threehats.portal.sse.SseSubscriptionManager;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Sends the messages of a guild's chat channel to Foundry.
 *
 * <p>The gateway listener only checks the channel, the limits and the link of the sender,
 * then puts the message in the queue of its guild. One worker for each guild sends the queue in order, thus a slow
 * relay holds up only its own guild.
 */
@ApplicationScoped
public class MessageRelayService {

    private static final Logger log = Logger.getLogger(MessageRelayService.class);

    /** Messages of one guild that can wait for the worker. */
    private static final int QUEUE_SIZE = 50;

    /** How long the link state of a sender over the user limit stays known. */
    private static final Duration LINK_TTL = Duration.ofSeconds(60);

    /** What became of a Discord message. */
    public enum Outcome {
        /** The message is not in the chat channel of its guild, or its sender has no link. */
        IGNORED,
        /** The message waits in the queue of its guild. */
        QUEUED,
        /** A limit or a full queue refused the message. */
        REFUSED
    }

    @Inject GuildConfigRepository guildConfigRepo;
    @Inject UserMappingRepository userMappingRepo;
    @Inject GuildContextService guildCtx;
    @Inject FoundryCoreClient coreClient;
    @Inject SseSubscriptionManager sseManager;
    @Inject ChatChannelCache chatChannels;
    @Inject BotConfig config;
    @Inject ActiveActorService activeActors;

    private RateWindows userLimits;
    private RateWindows guildLimits;
    private KeyedQueues queues;
    private ExecutorService workers;
    private final FeedCache<Boolean> limitedLinks = new FeedCache<>(LINK_TTL);

    @PostConstruct
    void start() {
        Duration window = Duration.ofSeconds(config.chatRelayWindowSeconds());
        userLimits = new RateWindows(config.chatRelayUserLimit(), window, Clock.systemUTC());
        guildLimits = new RateWindows(config.chatRelayGuildLimit(), window, Clock.systemUTC());
        AtomicInteger count = new AtomicInteger();
        workers = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "chat-relay-" + count.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        queues = new KeyedQueues(QUEUE_SIZE, workers);
    }

    @PreDestroy
    void stop() {
        if (workers != null) workers.shutdownNow();
    }

    /**
     * Puts a message of the chat channel in the queue of its guild. A message in another
     * channel reads no database row after the first message of a guild. The method waits for
     * no relay call.
     *
     * <p>A sender over the user limit gets {@link Outcome#REFUSED} only when the sender has a
     * link, because the bot relays nothing for a member with no link. That link state comes
     * from a store that holds it for {@link #LINK_TTL}, thus one user cannot cause more link
     * reads than the user limit and one read each minute.
     *
     * <p>The guild limit counts only messages of linked users, thus unlinked members cannot
     * use up the guild limit of the linked players. A GM link whose role copy is old also
     * goes in the queue, because the worker reads the role again before it sends.
     */
    public Outcome submit(String guildId, String channelId, String discordUserId, String content) {
        if (!chatChannels.isChatChannel(guildId, channelId)) return Outcome.IGNORED;
        String serverId = WorldScope.guildId(guildId);
        String sender = serverId + ":" + discordUserId;
        if (!userLimits.tryAcquire(sender)) {
            boolean linked = limitedLinks.get(guildId + ":" + discordUserId, () -> isLinked(guildId, discordUserId));
            return linked ? Outcome.REFUSED : Outcome.IGNORED;
        }
        if (!isLinked(guildId, discordUserId)) return Outcome.IGNORED;
        if (!guildLimits.tryAcquire(serverId)) return Outcome.REFUSED;
        boolean queued = queues.offer(guildId,
            () -> relayMessageToFoundry(guildId, channelId, discordUserId, content));
        return queued ? Outcome.QUEUED : Outcome.REFUSED;
    }

    /**
     * The text that goes to Foundry for one Discord message: the content, then the URL of each
     * attachment on its own line. Blank when the message has neither.
     */
    public static String messageText(String content, List<String> attachmentUrls) {
        String text = content == null || content.isBlank() ? "" : content;
        for (String url : attachmentUrls) {
            text = text.isEmpty() ? url : text + "\n" + url;
        }
        return text;
    }

    @ActivateRequestContext
    boolean isLinked(String guildId, String discordUserId) {
        return guildConfigRepo.findShared(guildId)
            .flatMap(guild -> guildCtx.callerLink(guild, discordUserId, false))
            .isPresent();
    }

    /**
     * Sends one Discord message to Foundry.
     *
     * <p>The method has no database transaction. Each read below takes a connection only for
     * its own time, thus a slow relay does not hold a connection of the pool.
     */
    @ActivateRequestContext
    public void relayMessageToFoundry(String guildId, String channelId, String discordUserId, String content) {
        Optional<GuildConfig> guildOpt = guildConfigRepo.findShared(guildId);
        if (guildOpt.isEmpty()) return;
        GuildConfig guild = guildOpt.get();

        if (!channelId.equals(guild.chatChannelId)) return;

        // A message with no userId would run with GM authority, thus an unlinked user's
        // message stays in Discord.
        String foundryUserId = guildCtx.callerLink(guild, discordUserId, true)
            .filter(CallerLink::valid)
            .map(CallerLink::foundryUserId)
            .orElse(null);
        if (foundryUserId == null) return;
        // The active actor is the speaker, so Foundry shows its name. There is no alias,
        // because the module refuses an alias from a user who is not a GM.
        String actorUuid;
        try {
            actorUuid = activeActors.uuid(guild, discordUserId);
        } catch (RuntimeException e) {
            actorUuid = null;
        }

        String html = FoundryHtml.escape(content);
        // Prevent the SSE echo. Foundry fires createChatMessage, and the relay then re-broadcasts it.
        sseManager.suppressNextEcho(guildId, html);

        try {
            coreClient.sendChatMessage(guild, html, null, null, foundryUserId, actorUuid);
        } catch (Exception e) {
            log.warnf("Failed to relay the Discord message to Foundry: %s", e.getMessage());
        }
    }
}
